package io.github.hakjuoh.protege_mcp.external;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Semantic sink check for credentials, authorization material, and opaque URLs. */
final class ProviderCacheSafety {

    private static final int MAX_PERCENT_DECODE_ROUNDS = 4;
    /**
     * An HTTP auth-scheme header value ({@code Bearer opaque-token}, {@code Basic dXNlcjpw==})
     * occupying the entire string value. Anchoring to start/end keeps natural-language definitions
     * ending with {@code "... mutual information."} or {@code "... basic oxide."} from tripping the
     * fence; embedded {@code Authorization: Bearer ...} headers are caught by {@link #AUTHORIZATION},
     * and owner-configured secrets are always caught by {@link #containsCanary}.
     */
    private static final Pattern BARE_AUTH_SCHEME = Pattern.compile(
            "(?i)^\\s*(basic|bearer|concealed|digest|dpop|gnap|hawk|hoba|mutual|"
            + "negotiate|ntlm|oauth|privatetoken|scram|scram-sha-1|scram-sha-256|"
            + "vapid|aws4-hmac-sha256)\\s+([^\\s,}\"']+)\\s*$");
    /** RFC 7617 Basic credentials are Base64 (no hyphens/dots); exclude plain lowercase/Title-Case words. */
    private static final Pattern BASIC_BASE64_CHARS = Pattern.compile("^[A-Za-z0-9+/]{4,}={0,2}$");
    private static final Pattern BASIC_NON_WORD_SIGNAL = Pattern.compile(
            "(?:.*[0-9+/=].*|.*[a-z].*[A-Z].*|^[A-Z]{2,}.*[a-z].*|^[A-Za-z]{20,}$)");
    /** Opaque-token credential signal: digits or - _ + / =, an INTERNAL dot (e.g. JWT), or 20+ letters. */
    private static final Pattern OPAQUE_CREDENTIAL_SIGNAL = Pattern.compile(
            "(?:.*[0-9\\-_+/=].*|.+\\..+|^[A-Za-z]{20,}$)");
    private static final Pattern AUTHORIZATION = Pattern.compile(
            "(?i)(?:(?:authorization|proxy-authorization|api[_-]?key|"
            + "access[_-]?token|client[_-]?secret|cookie|set-cookie|password|credential|"
            + "secret|x-amz-signature|x-goog-signature|signature)\\s*[\"']?\\s*[:=]|"
            + "(?:^|[?&#;/\\s])(?:auth|authorization|credential|password|secret|sig|signature|"
            + "token|access_token|api_key|key|x-amz-signature|x-goog-signature)"
            + "\\s*[\"']?\\s*=)");
    private static final Pattern HIERARCHICAL_URI = Pattern.compile(
            "(?i)(?:(?:[a-z][a-z0-9+.-]*:)?//[^\\s\"'<>]+|"
            + "[a-z][a-z0-9+.-]*:/[^/\\s\"'<>][^\\s\"'<>]*)");

    private ProviderCacheSafety() { }

    static boolean safe(byte[] payload, byte[] credentialCanary, byte[] queryCanary) {
        String credential = credentialCanary == null ? null
                : new String(credentialCanary, StandardCharsets.UTF_8);
        String query = queryCanary == null ? null
                : new String(queryCanary, StandardCharsets.UTF_8);
        try {
            return !ProviderJsonCanary.anyTextMatches(payload, value ->
                    containsCanary(value, credential) || containsCanary(value, query)
                    || sensitive(value));
        } catch (java.io.IOException invalidJson) {
            return false;
        }
    }

    private static boolean sensitive(String value) {
        String candidate = value;
        for (int round = 0; round <= MAX_PERCENT_DECODE_ROUNDS; round++) {
            if (sensitiveDecoded(candidate)) return true;
            String decoded = percentDecode(candidate);
            if (decoded.equals(candidate)) return false;
            if (round == MAX_PERCENT_DECODE_ROUNDS) return true;
            candidate = decoded;
        }
        return false;
    }

    private static boolean sensitiveDecoded(String value) {
        if (matchesAuthSchemeCredential(value)
                || AUTHORIZATION.matcher(value).find()
                || value.toLowerCase(Locale.ROOT).contains("set-cookie")) return true;
        Matcher candidates = HIERARCHICAL_URI.matcher(value);
        while (candidates.find()) {
            String uri = candidates.group();
            int separator = uri.indexOf("//");
            if (separator >= 0) {
                int authorityStart = separator + 2;
                int authorityEnd = uri.length();
                for (char delimiter : new char[] {'/', '?', '#'}) {
                    int index = uri.indexOf(delimiter, authorityStart);
                    if (index >= 0) authorityEnd = Math.min(authorityEnd, index);
                }
                if (uri.substring(authorityStart, authorityEnd).contains("@")) return true;
            }
            if (AUTHORIZATION.matcher(uri).find()) return true;
        }
        return false;
    }

    private static boolean matchesAuthSchemeCredential(String value) {
        Matcher matcher = BARE_AUTH_SCHEME.matcher(value);
        if (!matcher.matches()) return false;
        String scheme = matcher.group(1).toLowerCase(Locale.ROOT);
        String token = matcher.group(2);
        if ("basic".equals(scheme)) {
            return BASIC_BASE64_CHARS.matcher(token).matches()
                    && BASIC_NON_WORD_SIGNAL.matcher(token).matches();
        }
        return OPAQUE_CREDENTIAL_SIGNAL.matcher(token).matches();
    }

    static boolean containsCanary(String value, String canary) {
        if (value == null || canary == null || canary.isEmpty()) return false;
        String candidate = value;
        for (int round = 0; round <= MAX_PERCENT_DECODE_ROUNDS; round++) {
            if (candidate.contains(canary)) return true;
            String decoded = percentDecode(candidate);
            if (decoded.equals(candidate)) return false;
            if (round == MAX_PERCENT_DECODE_ROUNDS) return true;
            candidate = decoded;
        }
        return false;
    }

    /** Decode valid percent-byte runs only; malformed escapes remain literal and cannot hide peers. */
    private static String percentDecode(String value) {
        StringBuilder decoded = new StringBuilder(value.length());
        for (int index = 0; index < value.length();) {
            if (value.charAt(index) != '%' || index + 2 >= value.length()
                    || hex(value.charAt(index + 1)) < 0 || hex(value.charAt(index + 2)) < 0) {
                decoded.append(value.charAt(index++));
                continue;
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            while (index + 2 < value.length() && value.charAt(index) == '%') {
                int high = hex(value.charAt(index + 1));
                int low = hex(value.charAt(index + 2));
                if (high < 0 || low < 0) break;
                bytes.write((high << 4) | low);
                index += 3;
            }
            decoded.append(bytes.toString(StandardCharsets.UTF_8));
        }
        return decoded.toString();
    }

    private static int hex(char value) {
        if (value >= '0' && value <= '9') return value - '0';
        if (value >= 'a' && value <= 'f') return value - 'a' + 10;
        if (value >= 'A' && value <= 'F') return value - 'A' + 10;
        return -1;
    }
}
