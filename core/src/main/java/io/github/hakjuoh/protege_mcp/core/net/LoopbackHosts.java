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
     * True when {@code host} is a literal loopback host: {@code localhost}, any textual spelling of
     * the IPv6 loopback address {@code ::1} (compressed, expanded, zero-padded, optionally
     * bracketed), or a strict 4-octet IPv4 address in {@code 127.0.0.0/8} with no leading zeros.
     */
    public static boolean isLiteralLoopback(String host) {
        if (host == null || host.isEmpty()) {
            return false;
        }
        String normalized = host.toLowerCase(Locale.ROOT);
        if ("localhost".equals(normalized)) {
            return true;
        }
        if (normalized.indexOf(':') >= 0) {
            return isIpv6Loopback(normalized);
        }
        return isStrictLoopbackIpv4(normalized);
    }

    /**
     * True when {@code host} is a textual IPv6 spelling of the loopback address: seven zero groups
     * followed by a final group of {@code 1}, in any RFC 4291 form (including {@code ::}
     * compression and zero-padded groups), optionally enclosed in a single pair of square brackets.
     * Purely literal: no DNS lookup and no {@link java.net.InetAddress} parsing, so zone IDs,
     * embedded-IPv4 forms, and malformed literals are rejected rather than resolved.
     */
    private static boolean isIpv6Loopback(String host) {
        String literal = host;
        if (literal.startsWith("[") || literal.endsWith("]")) {
            if (literal.length() < 3 || !literal.startsWith("[") || !literal.endsWith("]")
                    || literal.indexOf(']') != literal.length() - 1) {
                return false;
            }
            literal = literal.substring(1, literal.length() - 1);
        }
        if (literal.isEmpty() || literal.indexOf('%') >= 0 || literal.indexOf('.') >= 0) {
            return false;
        }
        int compression = literal.indexOf("::");
        String head;
        String tail;
        if (compression >= 0) {
            if (literal.indexOf("::", compression + 2) >= 0) {
                return false;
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
            return false;
        }
        int explicit = headGroups.length + tailGroups.length;
        if (tail == null) {
            if (explicit != 8) {
                return false;
            }
        } else if (explicit > 7) {
            // "::" must stand for at least one omitted zero group.
            return false;
        }
        int[] groups = new int[8];
        System.arraycopy(headGroups, 0, groups, 0, headGroups.length);
        System.arraycopy(tailGroups, 0, groups, 8 - tailGroups.length, tailGroups.length);
        for (int i = 0; i < 7; i++) {
            if (groups[i] != 0) {
                return false;
            }
        }
        return groups[7] == 1;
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
