package io.github.hakjuoh.protege_mcp.core.net;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetAddress;

import org.junit.jupiter.api.Test;

class NetworkAddressPolicyTest {

    @Test
    void blocksLoopbackLinkLocalPrivateAndSpecialUseAddresses() throws Exception {
        assertFalse(NetworkAddressPolicy.allowed(InetAddress.getByAddress(new byte[]{127, 0, 0, 1}), false));
        assertFalse(NetworkAddressPolicy.allowed(InetAddress.getByAddress(new byte[]{10, 0, 0, 1}), false));
        assertFalse(NetworkAddressPolicy.allowed(InetAddress.getByAddress(new byte[]{(byte) 172, 16, 0, 1}), false));
        assertFalse(NetworkAddressPolicy.allowed(InetAddress.getByAddress(new byte[]{(byte) 192, (byte) 168, 1, 1}), false));
        assertFalse(NetworkAddressPolicy.allowed(InetAddress.getByAddress(new byte[]{(byte) 169, (byte) 254, (byte) 169, (byte) 254}), false));
        assertFalse(NetworkAddressPolicy.allowed(InetAddress.getByName("::1"), false));
        assertFalse(NetworkAddressPolicy.allowed(InetAddress.getByName("fe80::1"), false));
        assertFalse(NetworkAddressPolicy.allowed(InetAddress.getByName("fc00::1"), false));
        assertFalse(NetworkAddressPolicy.allowed(null, false));
    }

    @Test
    void allowsPublicAddressesAndForbiddenLocalHostnameDetection() throws Exception {
        assertTrue(NetworkAddressPolicy.allowed(
                InetAddress.getByAddress("example.org", new byte[]{93, (byte) 184, (byte) 216, 34}), false));
        assertTrue(NetworkAddressPolicy.allowed(
                InetAddress.getByName("2606:2800:220:1:248:1893:25c8:1946"), false));
        assertTrue(NetworkAddressPolicy.isForbiddenLocalHostname("localhost"));
        assertTrue(NetworkAddressPolicy.isForbiddenLocalHostname("sub.localhost."));
        assertTrue(NetworkAddressPolicy.isForbiddenLocalHostname("printer.local"));
        assertFalse(NetworkAddressPolicy.isForbiddenLocalHostname("example.org"));
    }
}
