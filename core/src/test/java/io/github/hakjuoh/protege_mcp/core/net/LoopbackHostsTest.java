package io.github.hakjuoh.protege_mcp.core.net;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class LoopbackHostsTest {

    @Test
    void recognizesAllTextualSpellingsOfIpv6Loopback() {
        for (String host : new String[] {
                "::1", "[::1]", "0::1", "[0::1]", "0000::0001", "::0001",
                "0:0:0:0:0:0:0:1", "[0:0:0:0:0:0:0:1]",
                "0000:0000:0000:0000:0000:0000:0000:0001",
                "[0000:0000:0000:0000:0000:0000:0000:0001]",
                "0:0:0:0:0:0:0:0001", "0:0::1" }) {
            assertTrue(LoopbackHosts.isLiteralLoopback(host), "expected loopback: " + host);
        }
    }

    @Test
    void rejectsNonLoopbackAndMalformedIpv6Literals() {
        for (String host : new String[] {
                "::", "::2", "::ffff:127.0.0.1", "0:0:0:0:0:0:0:2", "0:0:0:0:0:0:0:0",
                "0:0:0:0:0:0:1", "1::1", "fe80::1", "2001:db8::1", "::1%lo0", "[::1",
                "::1]", "[]", "[::1]x", ":::1", "0:::1", "0:0:0:0:0:0:0:0:1",
                "gggg::1", "12345::1", "0:0:0:0:0:0:0:1:1" }) {
            assertFalse(LoopbackHosts.isLiteralLoopback(host), "expected non-loopback: " + host);
        }
    }

    @Test
    void preservesLocalhostAndStrictIpv4LoopbackBehavior() {
        assertTrue(LoopbackHosts.isLiteralLoopback("localhost"));
        assertTrue(LoopbackHosts.isLiteralLoopback("LOCALHOST"));
        assertTrue(LoopbackHosts.isLiteralLoopback("127.0.0.1"));
        assertTrue(LoopbackHosts.isLiteralLoopback("127.255.255.255"));
        assertFalse(LoopbackHosts.isLiteralLoopback("127.00.0.1"));
        assertFalse(LoopbackHosts.isLiteralLoopback("127.0.0.256"));
        assertFalse(LoopbackHosts.isLiteralLoopback("128.0.0.1"));
        assertFalse(LoopbackHosts.isLiteralLoopback(null));
        assertFalse(LoopbackHosts.isLiteralLoopback(""));
        assertFalse(LoopbackHosts.isLiteralLoopback("example.com"));
    }

    @Test
    void recognizesTrailingRootDotLoopbackSpellingsAndRejectsMalformedDots() {
        assertTrue(LoopbackHosts.isLiteralLoopback("localhost."));
        assertTrue(LoopbackHosts.isLiteralLoopback("LOCALHOST."));
        assertTrue(LoopbackHosts.isLiteralLoopback("127.0.0.1."));
        assertTrue(LoopbackHosts.isLiteralLoopback("127.255.255.255."));

        assertFalse(LoopbackHosts.isLiteralLoopback("localhost.."));
        assertFalse(LoopbackHosts.isLiteralLoopback("127.0.0.1.."));
        assertFalse(LoopbackHosts.isLiteralLoopback("127.0.0."));
        assertFalse(LoopbackHosts.isLiteralLoopback("127.00.0.1."));
        assertFalse(LoopbackHosts.isLiteralLoopback("."));
        assertFalse(LoopbackHosts.isLiteralLoopback(".."));
        assertFalse(LoopbackHosts.isLiteralLoopback("::1."));
        assertFalse(LoopbackHosts.isLiteralLoopback("example.com."));
    }

    @Test
    void recognizesAllTextualSpellingsOfWildcardAddresses() {
        for (String host : new String[] {
                "0.0.0.0", "::", "[::]", "0::", "[0::]", "::0", "0::0",
                "0:0:0:0:0:0:0:0", "[0:0:0:0:0:0:0:0]",
                "0000:0000:0000:0000:0000:0000:0000:0000",
                "[0000:0000:0000:0000:0000:0000:0000:0000]",
                "0:0::0:0" }) {
            assertTrue(LoopbackHosts.isWildcard(host), "expected wildcard: " + host);
        }
        for (String host : new String[] {
                null, "", "127.0.0.1", "localhost", "::1", "0:0:0:0:0:0:0:1",
                "0:0:0:0:0:0:0", "0:0:0:0:0:0:0:0:0", ":::0", "::%lo0", "[::", "::]" }) {
            assertFalse(LoopbackHosts.isWildcard(host), "expected non-wildcard: " + host);
        }
    }
}
