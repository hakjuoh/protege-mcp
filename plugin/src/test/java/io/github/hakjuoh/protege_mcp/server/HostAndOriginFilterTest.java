package io.github.hakjuoh.protege_mcp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.CharArrayWriter;
import java.io.PrintWriter;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.junit.jupiter.api.Test;

final class HostAndOriginFilterTest {

    private static final class ResponseCapture {
        Integer status;
        String contentType;
        final CharArrayWriter body = new CharArrayWriter();
        final PrintWriter writer = new PrintWriter(body);

        String bodyString() {
            writer.flush();
            return body.toString();
        }
    }

    private static HttpServletRequest request(Map<String, String> headers) {
        Map<String, String> lower = new HashMap<>();
        headers.forEach((k, v) -> lower.put(k.toLowerCase(), v));
        return (HttpServletRequest) Proxy.newProxyInstance(
                HostAndOriginFilterTest.class.getClassLoader(),
                new Class<?>[] { HttpServletRequest.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "getHeader" -> lower.get(((String) args[0]).toLowerCase());
                    case "toString" -> "FakeRequest";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static HttpServletResponse response(ResponseCapture cap) {
        return (HttpServletResponse) Proxy.newProxyInstance(
                HostAndOriginFilterTest.class.getClassLoader(),
                new Class<?>[] { HttpServletResponse.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "setStatus" -> { cap.status = (Integer) args[0]; yield null; }
                    case "setContentType" -> { cap.contentType = (String) args[0]; yield null; }
                    case "getWriter" -> cap.writer;
                    case "toString" -> "FakeResponse";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static FilterChain chain(boolean[] invoked) {
        return (req, resp) -> invoked[0] = true;
    }

    private static Map<String, String> headers(String... kv) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            map.put(kv[i], kv[i + 1]);
        }
        return map;
    }

    @Test
    void loopbackAllowsLoopbackHostsWithoutOrigin() throws Exception {
        HostAndOriginFilter filter = new HostAndOriginFilter("127.0.0.1");
        for (String host : new String[] {
                "127.0.0.1:8123", "127.0.0.1.:8123", "localhost:8123", "localhost.:8123",
                "LOCALHOST", "[::1]:8123", "127.0.1.5:9000" }) {
            boolean[] invoked = {false};
            ResponseCapture rc = new ResponseCapture();
            filter.doFilter(request(headers("Host", host)), response(rc), chain(invoked));
            assertTrue(invoked[0], "expected allowed Host: " + host);
            assertNull(rc.status);
        }
    }

    @Test
    void trailingDotLoopbackBindEnforcesLoopbackHostAndOriginChecks() throws Exception {
        for (String bind : new String[] { "localhost.", "127.0.0.1." }) {
            HostAndOriginFilter filter = new HostAndOriginFilter(bind);
            boolean[] invoked = {false};
            ResponseCapture rc = new ResponseCapture();
            filter.doFilter(request(headers("Host", "evil.example:8123")), response(rc), chain(invoked));
            assertFalse(invoked[0], "trailing-dot loopback bind must reject non-loopback Host: " + bind);
            assertEquals(403, rc.status);
            assertEquals("{\"error\":\"forbidden_host\"}", rc.bodyString());

            boolean[] badOriginInvoked = {false};
            ResponseCapture originRc = new ResponseCapture();
            filter.doFilter(
                    request(headers("Host", "localhost.:8123", "Origin", "https://evil.example")),
                    response(originRc),
                    chain(badOriginInvoked));
            assertFalse(badOriginInvoked[0]);
            assertEquals(403, originRc.status);
            assertEquals("{\"error\":\"forbidden_origin\"}", originRc.bodyString());
        }
    }

    @Test
    void loopbackRejectsDnsRebindingAndMalformedHosts() throws Exception {
        HostAndOriginFilter filter = new HostAndOriginFilter("127.0.0.1");
        for (String host : new String[] {
                "evil.example:8123", "127.0.0.1.evil.com:8123", "127.999.0.1:8123",
                "192.168.1.5:8123", "localhost/evil", "user@localhost", "" }) {
            boolean[] invoked = {false};
            ResponseCapture rc = new ResponseCapture();
            filter.doFilter(request(headers("Host", host)), response(rc), chain(invoked));
            assertFalse(invoked[0], "expected rejected Host: " + host);
            assertEquals(403, rc.status);
            assertEquals("{\"error\":\"forbidden_host\"}", rc.bodyString());
        }
    }

    @Test
    void loopbackRejectsMissingHostHeader() throws Exception {
        HostAndOriginFilter filter = new HostAndOriginFilter("127.0.0.1");
        boolean[] invoked = {false};
        ResponseCapture rc = new ResponseCapture();
        filter.doFilter(request(headers()), response(rc), chain(invoked));
        assertFalse(invoked[0]);
        assertEquals(403, rc.status);
        assertEquals("{\"error\":\"forbidden_host\"}", rc.bodyString());
    }

    @Test
    void loopbackAllowsLoopbackOriginAndRejectsCrossOriginBrowserRequests() throws Exception {
        HostAndOriginFilter filter = new HostAndOriginFilter("127.0.0.1");

        boolean[] allowed = {false};
        ResponseCapture ok = new ResponseCapture();
        filter.doFilter(request(headers("Host", "127.0.0.1:8123", "Origin", "http://localhost:3000")),
                response(ok), chain(allowed));
        assertTrue(allowed[0]);
        assertNull(ok.status);

        for (String badOrigin : new String[] {
                "https://evil.example", "http://192.168.1.10:8123", "null", "file:///etc/passwd",
                "http://localhost:8123/path" }) {
            boolean[] invoked = {false};
            ResponseCapture rc = new ResponseCapture();
            filter.doFilter(request(headers("Host", "127.0.0.1:8123", "Origin", badOrigin)),
                    response(rc), chain(invoked));
            assertFalse(invoked[0], "expected rejected Origin: " + badOrigin);
            assertEquals(403, rc.status);
            assertEquals("{\"error\":\"forbidden_origin\"}", rc.bodyString());
        }
    }

    @Test
    void expandedIpv6LoopbackBindEnforcesLoopbackHostAndOriginRules() throws Exception {
        for (String bind : new String[] {
                "0:0:0:0:0:0:0:1", "0::1",
                "0000:0000:0000:0000:0000:0000:0000:0001", "[::1]" }) {
            HostAndOriginFilter filter = new HostAndOriginFilter(bind);

            boolean[] rebinding = {false};
            ResponseCapture denied = new ResponseCapture();
            filter.doFilter(request(headers("Host", "evil.example:8123")),
                    response(denied), chain(rebinding));
            assertFalse(rebinding[0], "expected rejected rebinding Host for bind: " + bind);
            assertEquals(403, denied.status);
            assertEquals("{\"error\":\"forbidden_host\"}", denied.bodyString());

            boolean[] foreignOrigin = {false};
            ResponseCapture originDenied = new ResponseCapture();
            filter.doFilter(request(headers("Host", "[::1]:8123", "Origin", "https://evil.example")),
                    response(originDenied), chain(foreignOrigin));
            assertFalse(foreignOrigin[0], "expected rejected Origin for bind: " + bind);
            assertEquals(403, originDenied.status);
            assertEquals("{\"error\":\"forbidden_origin\"}", originDenied.bodyString());

            boolean[] loopbackOrigin = {false};
            filter.doFilter(request(headers("Host", "[::1]:8123",
                    "Origin", "http://[0:0:0:0:0:0:0:1]:3000")),
                    response(new ResponseCapture()), chain(loopbackOrigin));
            assertTrue(loopbackOrigin[0], "expected allowed loopback Origin for bind: " + bind);
        }
    }

    @Test
    void expandedNonLoopbackIpv6BindKeepsNonLoopbackRules() throws Exception {
        HostAndOriginFilter filter = new HostAndOriginFilter("0:0:0:0:0:0:0:2");
        boolean[] invoked = {false};
        filter.doFilter(request(headers("Host", "10.0.0.5:8123")),
                response(new ResponseCapture()), chain(invoked));
        assertTrue(invoked[0]);
    }

    @Test
    void nonLoopbackBindAllowsMatchingHostOriginAndRejectsForeignOrigin() throws Exception {
        HostAndOriginFilter filter = new HostAndOriginFilter("0.0.0.0");

        boolean[] noOrigin = {false};
        filter.doFilter(request(headers("Host", "10.0.0.5:8123")),
                response(new ResponseCapture()), chain(noOrigin));
        assertTrue(noOrigin[0]);

        boolean[] sameOrigin = {false};
        filter.doFilter(request(headers("Host", "10.0.0.5:8123", "Origin", "http://10.0.0.5:8123")),
                response(new ResponseCapture()), chain(sameOrigin));
        assertTrue(sameOrigin[0]);

        boolean[] foreignOrigin = {false};
        ResponseCapture rc = new ResponseCapture();
        filter.doFilter(request(headers("Host", "10.0.0.5:8123", "Origin", "https://evil.example")),
                response(rc), chain(foreignOrigin));
        assertFalse(foreignOrigin[0]);
        assertEquals(403, rc.status);
        assertEquals("{\"error\":\"forbidden_origin\"}", rc.bodyString());
    }
}
