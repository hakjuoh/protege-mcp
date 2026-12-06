package io.github.hakjuoh.protege_mcp.server;

import java.io.IOException;
import java.util.Locale;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Flushes {@code text/event-stream} response headers as soon as an async {@code GET /mcp}
 * listening stream starts. The MCP Java SDK's {@code HttpServletStreamableServerTransportProvider}
 * opens an {@code AsyncContext} without committing the response, which leaves Jetty buffering the
 * HTTP 200 status line and headers until the first server-initiated event arrives — stalling
 * Streamable HTTP clients and the shared broker proxy during connection setup.
 */
final class SseHeaderFlushFilter implements Filter {

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        chain.doFilter(request, response);
        if (request instanceof HttpServletRequest httpReq
                && response instanceof HttpServletResponse httpResp
                && "GET".equalsIgnoreCase(httpReq.getMethod())
                && httpReq.isAsyncStarted()
                && !httpResp.isCommitted()) {
            String contentType = httpResp.getContentType();
            if (contentType != null
                    && contentType.toLowerCase(Locale.ROOT).contains("text/event-stream")) {
                httpResp.flushBuffer();
            }
        }
    }
}
