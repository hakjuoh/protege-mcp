package io.github.hakjuoh.protege_mcp.core.crate;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Structured, non-blocking warnings for generated RO-Crates, shared by every path that
 * surfaces a crate to a caller (project-crate generation, release bundles, policy
 * scaffolding). Dependency-clean: pure functions over a generated crate's metadata map,
 * so live, headless, and CLI callers report the same divergence the same way.
 *
 * <p>The only divergence currently warned about is a missing root license: the generator
 * omits the property rather than inventing one, and stricter external validators treat
 * it as required. Warnings never gate generation, validation, or release.
 */
public final class CrateWarnings {

    /** Warning code for a crate whose root Dataset carries no license property. */
    public static final String LICENSE_MISSING = "license_missing";

    private CrateWarnings() {
    }

    /**
     * Warnings for a generated crate's metadata. Empty when the root {@code ./} entity
     * carries a license; one structured {@code license_missing} warning when it does not.
     * Malformed or license-bearing metadata yields no warning (fail-soft).
     */
    public static List<Map<String, Object>> forCrate(ProjectCrateGenerator.GeneratedCrate crate) {
        if (crate == null) {
            return List.of();
        }
        return forMetadata(crate.metadata());
    }

    /** Warnings for a parsed crate metadata map (same shape as {@link #forCrate}). */
    public static List<Map<String, Object>> forMetadata(Map<String, Object> metadata) {
        if (metadata == null || !(metadata.get("@graph") instanceof List<?> graph)) {
            return List.of();
        }
        for (Object node : graph) {
            if (node instanceof Map<?, ?> entity && "./".equals(entity.get("@id"))) {
                return entity.containsKey("license") ? List.of() : List.of(licenseMissing());
            }
        }
        return List.of();
    }

    /**
     * Warnings for crate metadata bytes, parsed leniently. Any parse failure or a root
     * entity without a determinable license state yields an empty list: callers that
     * cannot inspect the metadata simply report no warning rather than a false one.
     */
    public static List<Map<String, Object>> forMetadataBytes(byte[] metadataBytes) {
        if (metadataBytes == null) {
            return List.of();
        }
        try {
            Object parsed = io.github.hakjuoh.protege_mcp.contracts.ContractJson.mapper()
                    .readValue(metadataBytes, Object.class);
            return parsed instanceof Map<?, ?> map ? forMetadata(cast(map)) : List.of();
        } catch (Exception unparsable) {
            return List.of();
        }
    }

    /** The structured license-missing warning, in the shared warning shape. */
    public static Map<String, Object> licenseMissing() {
        Map<String, Object> warning = new LinkedHashMap<>();
        warning.put("code", LICENSE_MISSING);
        warning.put("severity", "warning");
        warning.put("message", "No license was found in the ontology (dcterms:license) or in "
                + "project policy (interoperability.metadata.license), so the generated crate "
                + "omits the root license property rather than inventing one. External validators "
                + "(ro-crate-1.1 rule 8.3, ro-crate-1.2 rule 13.3) treat the root license as "
                + "REQUIRED and will flag this crate until a license is supplied.");
        warning.put("fix", "Add a license to the ontology as a dcterms:license annotation, or set "
                + "interoperability.metadata.license in the project policy, then regenerate the crate.");
        return warning;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cast(Map<?, ?> map) {
        return (Map<String, Object>) map;
    }
}
