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
     * True when {@code host} is a literal loopback host: {@code localhost} (with optional FQDN
     * trailing root dot), any textual spelling of the IPv6 loopback address {@code ::1}
     * (compressed, expanded, zero-padded, optionally bracketed), or a strict 4-octet IPv4 address
     * in {@code 127.0.0.0/8} with no leading zeros (with optional trailing root dot).
     */
    public static boolean isLiteralLoopback(String host) {
        if (host == null || host.isEmpty()) {
            return false;
        }
        String normalized = host.toLowerCase(Locale.ROOT);
        if (normalized.indexOf(':') >= 0) {
            return isIpv6Loopback(normalized);
        }
        if (normalized.endsWith(".")) {
            normalized = normalized.substring(0, normalized.length() - 1);
            if (normalized.isEmpty()) {
                return false;
            }
        }
        if ("localhost".equals(normalized)) {
            return true;
        }
        return isStrictLoopbackIpv4(normalized);
    }

    /**
     * True when {@code host} is a wildcard bind address meaning "every interface": {@code 0.0.0.0}
     * or any textual spelling of the IPv6 unspecified address {@code ::} (compressed, expanded,
     * zero-padded, optionally bracketed). Purely literal with no DNS lookup.
     */
    public static boolean isWildcard(String host) {
        if (host == null || host.isEmpty()) {
            return false;
        }
        String normalized = host.toLowerCase(Locale.ROOT);
        if ("0.0.0.0".equals(normalized)) {
            return true;
        }
        return normalized.indexOf(':') >= 0 && isIpv6Unspecified(normalized);
    }

    /**
     * True when {@code host} is a textual IPv6 spelling of the unspecified address (eight zero
     * groups in any RFC 4291 form, optionally enclosed in square brackets).
     */
    public static boolean isIpv6Unspecified(String host) {
        int[] groups = parseIpv6Groups(host);
        if (groups == null) {
            return false;
        }
        for (int group : groups) {
            if (group != 0) {
                return false;
            }
        }
        return true;
    }

    /**
     * True when {@code host} is a textual IPv6 spelling of the loopback address: seven zero groups
     * followed by a final group of {@code 1}, in any RFC 4291 form (including {@code ::}
     * compression and zero-padded groups), optionally enclosed in a single pair of square brackets.
     */
    private static boolean isIpv6Loopback(String host) {
        int[] groups = parseIpv6Groups(host);
        if (groups == null) {
            return false;
        }
        for (int i = 0; i < 7; i++) {
            if (groups[i] != 0) {
                return false;
            }
        }
        return groups[7] == 1;
    }

    /**
     * Parses a purely literal RFC 4291 IPv6 address (optionally enclosed in a single pair of square
     * brackets) into eight 16-bit group values. No DNS lookup and no {@link java.net.InetAddress}
     * parsing: zone IDs, embedded-IPv4 forms, and malformed literals return {@code null}.
     */
    private static int[] parseIpv6Groups(String host) {
        if (host == null || host.isEmpty()) {
            return null;
        }
        String literal = host.toLowerCase(Locale.ROOT);
        if (literal.startsWith("[") || literal.endsWith("]")) {
            if (literal.length() < 3 || !literal.startsWith("[") || !literal.endsWith("]")
                    || literal.indexOf(']') != literal.length() - 1) {
                return null;
            }
            literal = literal.substring(1, literal.length() - 1);
        }
        if (literal.isEmpty() || literal.indexOf('%') >= 0 || literal.indexOf('.') >= 0) {
            return null;
        }
        int compression = literal.indexOf("::");
        String head;
        String tail;
        if (compression >= 0) {
            if (literal.indexOf("::", compression + 2) >= 0) {
                return null;
            }
            head = literal.substring(0, compression);
            tail = literal.substring(compression + 2);
        } else {
            head = literal;
            tail = null;
        }
        int[] headGroups = parseGroups(head);
        int[] tailGroups = tail == null ? new int[0] : parseGroups(tail);
        if (headGroups == null || tailGroups == null) {
            return null;
        }
        int explicit = headGroups.length + tailGroups.length;
        if (tail == null) {
            if (explicit != 8) {
                return null;
            }
        } else if (explicit > 7) {
            // "::" must stand for at least one omitted zero group.
            return null;
        }
        int[] groups = new int[8];
        System.arraycopy(headGroups, 0, groups, 0, headGroups.length);
        System.arraycopy(tailGroups, 0, groups, 8 - tailGroups.length, tailGroups.length);
        return groups;
    }

    /** Parses colon-separated hex groups (1-4 digits each); empty string yields zero groups. */
    private static int[] parseGroups(String text) {
        if (text.isEmpty()) {
            return new int[0];
        }
        String[] parts = text.split(":", -1);
        int[] groups = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i];
            if (part.isEmpty() || part.length() > 4) {
                return null;
            }
            for (int j = 0; j < part.length(); j++) {
                char c = part.charAt(j);
                boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
                if (!hex) {
                    return null;
                }
            }
            groups[i] = Integer.parseInt(part, 16);
        }
        return groups;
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
