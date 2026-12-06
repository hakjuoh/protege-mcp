package io.github.hakjuoh.protege_mcp.external;

import java.net.InetAddress;

import io.github.hakjuoh.protege_mcp.core.net.NetworkAddressPolicy;

/** Rejects special-use network destinations before a provider socket is opened. */
final class ProviderAddressPolicy {

    private ProviderAddressPolicy() { }

    static boolean allowed(InetAddress address, boolean testOnlyLoopback) {
        return NetworkAddressPolicy.allowed(address, testOnlyLoopback);
    }
}
