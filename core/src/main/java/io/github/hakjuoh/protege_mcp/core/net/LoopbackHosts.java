package io.github.hakjuoh.protege_mcp.core.net;

import java.util.Locale;

/**
 * Literal-only (no DNS lookup) loopback host checks for bind-address validation, Host/Origin
 * filtering, and external-provider SSRF guards.
 */
public final class LoopbackHosts {

    private LoopbackHosts() {
    }

    /**
     * True when {@code host} is a literal loopback host: {@code localhost}, {@code ::1},
     * {@code [::1]}, or a strict 4-octet IPv4 address in {@code 127.0.0.0/8} with no leading zeros.
     */
    public static boolean isLiteralLoopback(String host) {
        if (host == null || host.isEmpty()) {
            return false;
        }
        String normalized = host.toLowerCase(Locale.ROOT);
        if ("localhost".equals(normalized) || "::1".equals(normalized) || "[::1]".equals(normalized)) {
            return true;
        }
        return isStrictLoopbackIpv4(normalized);
    }

    /** True for a strict 4-octet {@code 127.0.0.0/8} decimal IPv4 literal without leading zeros. */
    public static boolean isStrictLoopbackIpv4(String host) {
        if (host == null || !host.startsWith("127.")) {
            return false;
        }
        String[] parts = host.split("\\.", -1);
        if (parts.length != 4 || !"127".equals(parts[0])) {
            return false;
        }
        for (int i = 1; i < 4; i++) {
            String part = parts[i];
            if (part.isEmpty() || part.length() > 3) {
                return false;
            }
            for (int j = 0; j < part.length(); j++) {
                char c = part.charAt(j);
                if (c < '0' || c > '9') {
                    return false;
                }
            }
            int octet = Integer.parseInt(part);
            if (octet < 0 || octet > 255 || !part.equals(Integer.toString(octet))) {
                return false;
            }
        }
        return true;
    }
}
