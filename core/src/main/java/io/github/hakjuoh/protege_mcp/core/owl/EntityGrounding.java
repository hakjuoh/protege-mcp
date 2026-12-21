package io.github.hakjuoh.protege_mcp.core.owl;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.LinkedHashMap;
import java.util.Map;

import org.semanticweb.owlapi.model.IRI;

/** Surface-neutral, deterministic normalization of full-IRI and policy-prefix entity operands. */
public final class EntityGrounding {

    private EntityGrounding() {
    }

    /**
     * Expand a registered CURIE before interpreting the input as an absolute IRI. Prefix keys may
     * carry a trailing colon (OWLAPI format maps) or omit it (project-policy maps).
     */
    public static IRI iri(String reference, Map<String, String> prefixes) {
        if (reference == null || reference.isBlank()) {
            throw new IllegalArgumentException("entity reference must not be blank");
        }
        IRI expanded = expandCurie(reference, prefixes);
        if (expanded != null) return expanded;
        try {
            URI candidate = new URI(reference);
            if (candidate.isAbsolute()) return IRI.create(reference);
        } catch (URISyntaxException invalid) {
            throw new IllegalArgumentException("invalid entity IRI: " + reference, invalid);
        }
        throw new IllegalArgumentException(
                "entity reference is neither a registered CURIE nor an absolute IRI: " + reference);
    }

    /** Return the expansion of a registered CURIE, or {@code null} for every other operand. */
    public static IRI expandCurie(String reference, Map<String, String> prefixes) {
        String expanded = PrefixExpansion.expandCurieStrict(reference, prefixes);
        return expanded == null ? null : IRI.create(expanded);
    }
}
