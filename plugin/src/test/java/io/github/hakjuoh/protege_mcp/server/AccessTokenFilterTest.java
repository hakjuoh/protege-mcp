package io.github.hakjuoh.protege_mcp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.CharArrayWriter;
import java.io.PrintWriter;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.junit.jupiter.api.Test;

/** Method-level tests for {@link AccessTokenFilter}. */
final class AccessTokenFilterTest {

    private static final String VALID_TOKEN = "static-bearer-secret";
    private static final String EXPECTED_CHALLENGE =
            "Bearer realm=\"protege-mcp\", error=\"invalid_token\"";

    private static LocalTokenStore storeAcceptingValidToken() {
        return new LocalTokenStore(() -> VALID_TOKEN);
    }

    private static LocalTokenStore storeAcceptingNothing() {
        return new LocalTokenStore(() -> null);
    }

    private static final class ResponseCapture {
        Integer status;
        final Map<String, String> headers = new LinkedHashMap<>();
        String contentType;
        final CharArrayWriter body = new CharArrayWriter();
        final PrintWriter writer = new PrintWriter(body);

        String bodyString() {
            writer.flush();
            return body.toString();
        }
    }

    private static final class ChainCapture {
        boolean invoked;
        ServletRequest passedRequest;
        ServletResponse passedResponse;
    }

    private static HttpServletRequest request(Map<String, String> headers) {
        return request(headers, new HashMap<>());
    }

    private static HttpServletRequest request(Map<String, String> headers,
            Map<String, Object> attributes) {
        Map<String, String> lower = new HashMap<>();
        for (Map.Entry<String, String> e : headers.entrySet()) {
            lower.put(e.getKey().toLowerCase(), e.getValue());
        }
        InvocationHandler h = (proxy, method, args) -> {
            switch (method.getName()) {
                case "getHeader":
                    return lower.get(((String) args[0]).toLowerCase());
                case "setAttribute":
                    attributes.put((String) args[0], args[1]);
                    return null;
                case "getAttribute":
                    return attributes.get((String) args[0]);
                case "toString":
                    return "FakeHttpServletRequest";
                case "hashCode":
                    return System.identityHashCode(proxy);
                case "equals":
                    return proxy == args[0];
                default:
                    throw new UnsupportedOperationException("unexpected request call: " + method.getName());
            }
        };
        return (HttpServletRequest) Proxy.newProxyInstance(
                AccessTokenFilterTest.class.getClassLoader(),
                new Class<?>[] { HttpServletRequest.class }, h);
    }

    private static HttpServletResponse response(ResponseCapture cap) {
        InvocationHandler h = (proxy, method, args) -> {
            switch (method.getName()) {
                case "setStatus":
                    cap.status = (Integer) args[0];
                    return null;
                case "setHeader":
                    cap.headers.put((String) args[0], (String) args[1]);
                    return null;
                case "setContentType":
                    cap.contentType = (String) args[0];
                    return null;
                case "getWriter":
                    return cap.writer;
                case "toString":
                    return "FakeHttpServletResponse";
                case "hashCode":
                    return System.identityHashCode(proxy);
                case "equals":
                    return proxy == args[0];
                default:
                    throw new UnsupportedOperationException("unexpected response call: " + method.getName());
            }
        };
        return (HttpServletResponse) Proxy.newProxyInstance(
                AccessTokenFilterTest.class.getClassLoader(),
                new Class<?>[] { HttpServletResponse.class }, h);
    }

    private static FilterChain chain(ChainCapture cap) {
        InvocationHandler h = (proxy, method, args) -> {
            if ("doFilter".equals(method.getName())) {
                cap.invoked = true;
                cap.passedRequest = (ServletRequest) args[0];
                cap.passedResponse = (ServletResponse) args[1];
                return null;
            }
            if ("toString".equals(method.getName())) {
                return "FakeFilterChain";
            }
            if ("hashCode".equals(method.getName())) {
                return System.identityHashCode(proxy);
            }
            if ("equals".equals(method.getName())) {
                return proxy == args[0];
            }
            throw new UnsupportedOperationException("unexpected chain call: " + method.getName());
        };
        return (FilterChain) Proxy.newProxyInstance(
                AccessTokenFilterTest.class.getClassLoader(),
                new Class<?>[] { FilterChain.class }, h);
    }

    private static Map<String, String> headers(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }

    @Test
    void constructorRejectsNullStore() {
        assertThrows(NullPointerException.class, () -> new AccessTokenFilter(null));
    }

    @Test
    void validBearerTokenInvokesChainAndSetsStaticPrincipal() throws Exception {
        AccessTokenFilter filter = new AccessTokenFilter(storeAcceptingValidToken());
        ChainCapture cc = new ChainCapture();
        ResponseCapture rc = new ResponseCapture();
        Map<String, Object> attrs = new HashMap<>();
        HttpServletRequest req = request(headers("Authorization", "Bearer " + VALID_TOKEN), attrs);

        filter.doFilter(req, response(rc), chain(cc));

        assertTrue(cc.invoked);
        assertNull(rc.status);
        assertTrue(rc.headers.isEmpty());
        assertEquals(AuthenticatedPrincipal.staticAdmin(),
                attrs.get(AuthenticatedPrincipal.REQUEST_ATTRIBUTE));
    }

    @Test
    void loopbackNoAuthModeAllowsMissingAuthorizationHeaderAsLocalAdmin() throws Exception {
        AccessTokenFilter filter = new AccessTokenFilter(
                storeAcceptingValidToken(), () -> null, () -> false);
        ChainCapture cc = new ChainCapture();
        ResponseCapture rc = new ResponseCapture();
        Map<String, Object> attrs = new HashMap<>();
        HttpServletRequest req = request(headers(), attrs);

        filter.doFilter(req, response(rc), chain(cc));

        assertTrue(cc.invoked);
        assertNull(rc.status);
        assertEquals(AuthenticatedPrincipal.localAdmin(),
                attrs.get(AuthenticatedPrincipal.REQUEST_ATTRIBUTE));
    }

    @Test
    void loopbackNoAuthModeStillRejectsInvalidOrRevokedBearerToken() throws Exception {
        LocalTokenStore store = storeAcceptingValidToken();
        AuthenticatedPrincipal assistant = new AuthenticatedPrincipal(1, "assistant:claude",
                "assistant-window-turn-1", "Ontology Assistant (claude)",
                Set.of("ontology:read"), "assistant-grant-1");
        LocalTokenStore.EphemeralToken token = store.issueEphemeralToken(assistant, 60_000L);
        assertTrue(store.revokeEphemeralToken(token.token()));

        AccessTokenFilter filter = new AccessTokenFilter(store, () -> null, () -> false);
        ChainCapture cc = new ChainCapture();
        ResponseCapture rc = new ResponseCapture();
        filter.doFilter(request(headers("Authorization", "Bearer " + token.token())),
                response(rc), chain(cc));

        assertUnauthorized(rc, cc);
    }

    @Test
    void ephemeralAssistantTokenPropagatesItsExactPrincipalEvenWhenLoopbackAuthIsOptional()
            throws Exception {
        LocalTokenStore store = storeAcceptingNothing();
        AuthenticatedPrincipal assistant = new AuthenticatedPrincipal(1, "assistant:claude",
                "assistant-window-turn-3", "Ontology Assistant (claude)",
                Set.of("ontology:read"), "assistant-grant-3");
        LocalTokenStore.EphemeralToken token = store.issueEphemeralToken(assistant, 60_000L);
        Map<String, Object> attributes = new HashMap<>();
        HttpServletRequest req = request(headers("Authorization", "Bearer " + token.token()),
                attributes);
        ChainCapture accepted = new ChainCapture();

        new AccessTokenFilter(store, () -> null, () -> false)
                .doFilter(req, response(new ResponseCapture()), chain(accepted));

        assertTrue(accepted.invoked);
        assertEquals(assistant, attributes.get(AuthenticatedPrincipal.REQUEST_ATTRIBUTE));
    }

    @Test
    void brokerSecretRequiresAValidTrustedPrincipalEnvelope() throws Exception {
        AuthenticatedPrincipal principal = AuthenticatedPrincipal.staticAdmin();
        AccessTokenFilter filter = new AccessTokenFilter(
                storeAcceptingNothing(), () -> "broker-secret", () -> true);
        ChainCapture accepted = new ChainCapture();
        ResponseCapture acceptedResponse = new ResponseCapture();
        HttpServletRequest valid = request(headers("X-Protege-Mcp-Broker", "broker-secret",
                AuthenticatedPrincipal.BROKER_HEADER, principal.encode()));

        filter.doFilter(valid, response(acceptedResponse), chain(accepted));
        assertTrue(accepted.invoked);

        for (String envelope : new String[] {"not-base64", ""}) {
            ChainCapture rejected = new ChainCapture();
            ResponseCapture rejectedResponse = new ResponseCapture();
            HttpServletRequest invalid = request(headers("X-Protege-Mcp-Broker", "broker-secret",
                    AuthenticatedPrincipal.BROKER_HEADER, envelope));
            filter.doFilter(invalid, response(rejectedResponse), chain(rejected));
            assertUnauthorized(rejectedResponse, rejected);
        }
    }

    @Test
    void legacyBrokerSecretWithoutPrincipalHeaderIsAcceptedAsLegacyBroker() throws Exception {
        AccessTokenFilter filter = new AccessTokenFilter(
                storeAcceptingNothing(), () -> "broker-secret", () -> true);
        ChainCapture cc = new ChainCapture();
        ResponseCapture rc = new ResponseCapture();
        HttpServletRequest req = request(headers("X-Protege-Mcp-Broker", "broker-secret"));

        filter.doFilter(req, response(rc), chain(cc));

        assertTrue(cc.invoked);
        assertNull(rc.status);
    }

    @Test
    void wrongBrokerSecretWithForgedPrincipalIsRejected() throws Exception {
        AuthenticatedPrincipal forged = AuthenticatedPrincipal.staticAdmin();
        AccessTokenFilter filter = new AccessTokenFilter(
                storeAcceptingNothing(), () -> "broker-secret", () -> true);
        ChainCapture cc = new ChainCapture();
        ResponseCapture rc = new ResponseCapture();
        HttpServletRequest req = request(headers("X-Protege-Mcp-Broker", "wrong-secret",
                AuthenticatedPrincipal.BROKER_HEADER, forged.encode()));

        filter.doFilter(req, response(rc), chain(cc));

        assertUnauthorized(rc, cc);
    }

    @Test
    void missingOrMalformedAuthorizationReturns401WhenTokenRequired() throws Exception {
        AccessTokenFilter filter = new AccessTokenFilter(storeAcceptingValidToken());
        for (Map<String, String> hdrs : java.util.List.of(
                headers(),
                headers("Authorization", "Bearer wrong-token"),
                headers("Authorization", "Basic " + VALID_TOKEN),
                headers("Authorization", "Bearer"),
                headers("Authorization", "Bearer "),
                headers("Authorization", "bearer " + VALID_TOKEN),
                headers("Authorization", "Bearer " + VALID_TOKEN.toUpperCase()))) {
            ChainCapture cc = new ChainCapture();
            ResponseCapture rc = new ResponseCapture();
            filter.doFilter(request(hdrs), response(rc), chain(cc));
            assertUnauthorized(rc, cc);
        }
    }

    private void assertUnauthorized(ResponseCapture rc, ChainCapture cc) {
        assertFalse(cc.invoked);
        assertEquals(Integer.valueOf(HttpServletResponse.SC_UNAUTHORIZED), rc.status);
        assertEquals("application/json", rc.contentType);
        assertEquals("{\"error\":\"invalid_token\"}", rc.bodyString());
        assertEquals(EXPECTED_CHALLENGE, rc.headers.get("WWW-Authenticate"));
        assertNotNull(rc.headers.get("WWW-Authenticate"));
    }
}
