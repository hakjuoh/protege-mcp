package io.github.hakjuoh.protege_mcp.policy;

import java.util.List;
import java.util.Map;

/**
 * Schema-validated declarative policy starter preset loaded by {@link PolicyPresetRegistry}.
 */
public record PolicyPreset(
        int presetVersion,
        String id,
        String displayName,
        String description,
        String defaultRootArtifact,
        String owlProfile,
        String defaultReasoner,
        Map<String, String> prefixes,
        Map<String, Object> annotations,
        Map<String, Object> iriPolicy,
        Map<String, Object> lifecycle,
        Map<String, Object> validationDefaults,
        List<RecommendedInvariant> recommendedInvariants,
        List<String> guidanceNotes,
        String optionalYamlComments,
        String sourceKind,
        String sourceLocation) {

    public PolicyPreset {
        prefixes = prefixes == null ? Map.of() : Map.copyOf(prefixes);
        annotations = annotations == null ? Map.of() : Map.copyOf(annotations);
        iriPolicy = iriPolicy == null ? Map.of() : Map.copyOf(iriPolicy);
        lifecycle = lifecycle == null ? Map.of() : Map.copyOf(lifecycle);
        validationDefaults = validationDefaults == null ? Map.of() : Map.copyOf(validationDefaults);
        recommendedInvariants = recommendedInvariants == null
                ? List.of() : List.copyOf(recommendedInvariants);
        guidanceNotes = guidanceNotes == null ? List.of() : List.copyOf(guidanceNotes);
    }

    public record RecommendedInvariant(String id, String description, String query) {
    }
}
