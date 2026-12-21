package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Shared CURIE expansion utilities supporting explicit strict and lenient failure semantics across
 * OWL and SSSOM subsystems.
 */
public final class PrefixExpansion {

    private PrefixExpansion() {
    }

    /**
     * Strictly expand a registered CURIE against {@code prefixes}. Prefix keys may carry a
     * trailing colon or omit it; conflicting declarations for the same prefix throw
     * {@link IllegalArgumentException}. Allows empty prefix ({@code ":local"}) and rejects local
     * parts containing whitespace or starting with {@code "//"}.
     *
     * @return expanded IRI string, or {@code null} when {@code reference} is not a registered CURIE
     */
    public static String expandCurieStrict(String reference, Map<String, String> prefixes) {
        if (reference == null) {
            return null;
        }
        int colon = reference.indexOf(':');
        if (colon < 0 || colon == reference.length() - 1) {
            return null;
        }
        String local = reference.substring(colon + 1);
        if (local.startsWith("//") || local.codePoints().anyMatch(Character::isWhitespace)) {
            return null;
        }
        Map<String, String> normalized = normalizeStrictPrefixes(prefixes);
        String namespace = normalized.get(reference.substring(0, colon));
        return namespace == null ? null : namespace + local;
    }

    /**
     * Leniently expand a CURIE or pass through an already-absolute IRI ({@code http://},
     * {@code https://}, {@code urn:}, and optionally {@code file:}). Never throws.
     *
     * @return expanded/absolute IRI string, or {@code null} when unexpanded
     */
    public static String expandLenient(String raw, Map<String, String> prefixes, boolean allowFileScheme) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")
                || trimmed.startsWith("urn:")
                || (allowFileScheme && trimmed.startsWith("file:"))) {
            return trimmed;
        }
        int colon = trimmed.indexOf(':');
        if (colon > 0 && colon < trimmed.length() - 1 && !trimmed.contains(" ")
                && !trimmed.startsWith("http:") && !trimmed.startsWith("https:")
                && !(allowFileScheme && trimmed.startsWith("file:"))) {
            String ns = lookupPrefix(prefixes, trimmed.substring(0, colon));
            if (ns != null) {
                return ns + trimmed.substring(colon + 1);
            }
        }
        return null;
    }

    /**
     * Look up a prefix namespace, checking both {@code prefix} and {@code prefix + ":"} and
     * ignoring blank values.
     */
    public static String lookupPrefix(Map<String, String> prefixes, String prefix) {
        if (prefixes == null || prefixes.isEmpty() || prefix == null) {
            return null;
        }
        String ns = prefixes.get(prefix);
        if (ns == null || ns.isBlank()) {
            ns = prefixes.get(prefix + ":");
        }
        return (ns == null || ns.isBlank()) ? null : ns;
    }

    private static Map<String, String> normalizeStrictPrefixes(Map<String, String> prefixes) {
        Map<String, String> normalized = new LinkedHashMap<>();
        if (prefixes == null) {
            return normalized;
        }
        prefixes.forEach((key, value) -> {
            if (key == null || value == null || (key.isBlank() && !":".equals(key))
                    || value.isBlank()) {
                return;
            }
            String name = key.endsWith(":") ? key.substring(0, key.length() - 1) : key;
            String prior = normalized.putIfAbsent(name, value);
            if (prior != null && !prior.equals(value)) {
                throw new IllegalArgumentException("ambiguous prefix declaration: " + name);
            }
        });
        return normalized;
    }
}
