package io.github.hakjuoh.protege_mcp.server;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.hakjuoh.protege_mcp.core.mcp.McpProtocolRouting;
import io.modelcontextprotocol.modern.McpHttp;
import io.modelcontextprotocol.modern.server.transport.HttpServletMcpTransport;
import io.modelcontextprotocol.server.transport.HttpServletStreamableServerTransportProvider;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletConfig;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Dual-era HTTP transport servlet mounted at {@code /mcp/*} that routes stateless MCP
 * ({@code 2026-07-28}) requests to {@link HttpServletMcpTransport} and legacy session-based
 * ({@code 2025-11-25} and earlier) requests to
 * {@link HttpServletStreamableServerTransportProvider}.
 */
@WebServlet(asyncSupported = true)
final class DualProtocolMcpServlet extends HttpServlet {

    private static final String SESSION_ID_HEADER = "Mcp-Session-Id";
    private static final int MAX_PEEK_BYTES = 16 * 1024 * 1024;

    private final HttpServletMcpTransport statelessTransport;
    private final HttpServletStreamableServerTransportProvider legacyTransport;
    private final ObjectMapper objectMapper;

    DualProtocolMcpServlet(
            HttpServletMcpTransport statelessTransport,
            HttpServletStreamableServerTransportProvider legacyTransport,
            ObjectMapper objectMapper) {
        this.statelessTransport = Objects.requireNonNull(statelessTransport, "statelessTransport");
        this.legacyTransport = Objects.requireNonNull(legacyTransport, "legacyTransport");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
    }

    @Override
    public void init(ServletConfig config) throws ServletException {
        super.init(config);
        statelessTransport.init(config);
        legacyTransport.init(config);
    }

    void closeGracefully() {
        statelessTransport.closeGracefully();
    }

    @Override
    public void destroy() {
        try {
            statelessTransport.destroy();
        } finally {
            try {
                legacyTransport.destroy();
            } finally {
                super.destroy();
            }
        }
    }

    @Override
    protected void service(HttpServletRequest req, HttpServletResponse resp)
            throws ServletException, IOException {
        String method = req.getMethod();
        if ("GET".equalsIgnoreCase(method) || "DELETE".equalsIgnoreCase(method)) {
            if (isExplicitStatelessVersionHeader(req)) {
                statelessTransport.service(req, resp);
            } else {
                legacyTransport.service(req, resp);
            }
            return;
        }
        if (!"POST".equalsIgnoreCase(method)) {
            legacyTransport.service(req, resp);
            return;
        }

        // Fast path: headers unambiguously identify the protocol era without buffering the body.
        String sessionId = req.getHeader(SESSION_ID_HEADER);
        if (sessionId != null && !sessionId.isBlank()) {
            legacyTransport.service(req, resp);
            return;
        }
        String mcpMethod = req.getHeader(McpHttp.Headers.MCP_METHOD);
        if (mcpMethod != null && !mcpMethod.isBlank()) {
            statelessTransport.service(req, resp);
            return;
        }
        String protocolVersion = req.getHeader(McpHttp.Headers.MCP_PROTOCOL_VERSION);
        if (protocolVersion != null && !protocolVersion.isBlank()) {
            if (McpProtocolRouting.isLegacyProtocolVersion(protocolVersion)) {
                legacyTransport.service(req, resp);
            } else {
                statelessTransport.service(req, resp);
            }
            return;
        }

        // Neither session nor routing headers were sent (e.g., legacy initialize or a stateless
        // request that omitted required headers). Buffer the body once and inspect the JSON-RPC
        // envelope to pick the right transport.
        if (req.getContentLengthLong() > MAX_PEEK_BYTES) {
            resp.sendError(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE);
            return;
        }
        byte[] body;
        try {
            body = readBounded(req.getInputStream(), MAX_PEEK_BYTES);
        } catch (BodyTooLargeException tooLarge) {
            resp.sendError(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE);
            return;
        }
        HttpServletRequest replayable = new BufferedBodyHttpServletRequest(req, body);
        if (isStatelessBody(body)) {
            statelessTransport.service(replayable, resp);
        } else {
            legacyTransport.service(replayable, resp);
        }
    }

    private boolean isExplicitStatelessVersionHeader(HttpServletRequest req) {
        String protocolVersion = req.getHeader(McpHttp.Headers.MCP_PROTOCOL_VERSION);
        return protocolVersion != null && !protocolVersion.isBlank()
                && !McpProtocolRouting.isLegacyProtocolVersion(protocolVersion);
    }

    private boolean isStatelessBody(byte[] body) {
        if (body.length == 0) {
            return false;
        }
        try {
            JsonNode node = objectMapper.readTree(body);
            return McpProtocolRouting.isStatelessJsonRpcMessage(node);
        } catch (IOException malformed) {
            return false;
        }
    }

    private static byte[] readBounded(InputStream in, int maxBytes)
            throws IOException, BodyTooLargeException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(maxBytes, 8192));
        byte[] buf = new byte[8192];
        int total = 0;
        int read;
        while ((read = in.read(buf)) != -1) {
            total += read;
            if (total > maxBytes) {
                throw new BodyTooLargeException();
            }
            out.write(buf, 0, read);
        }
        return out.toByteArray();
    }

    private static final class BodyTooLargeException extends Exception {
    }

    private static final class BufferedBodyHttpServletRequest extends HttpServletRequestWrapper {

        private final byte[] body;

        BufferedBodyHttpServletRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public int getContentLength() {
            return body.length;
        }

        @Override
        public long getContentLengthLong() {
            return body.length;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream bais = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public boolean isFinished() {
                    return bais.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener readListener) {
                    throw new UnsupportedOperationException("async read listener not supported");
                }

                @Override
                public int read() {
                    return bais.read();
                }

                @Override
                public int read(byte[] b, int off, int len) {
                    return bais.read(b, off, len);
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            String encoding = getCharacterEncoding();
            Charset charset = encoding == null ? StandardCharsets.UTF_8 : Charset.forName(encoding);
            return new BufferedReader(new InputStreamReader(getInputStream(), charset));
        }
    }
}
