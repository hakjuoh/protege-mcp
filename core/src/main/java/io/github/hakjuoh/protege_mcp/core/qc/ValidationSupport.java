package io.github.hakjuoh.protege_mcp.core.qc;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;

/**
 * Shared Protégé-free validation helpers for {@code validate_ontology} across live and headless runtimes.
 */
public final class ValidationSupport {

    public static final String DEFAULT_OWL_PROFILE = "DL";
    public static final String OWL_PROFILE_ALL = "ALL";
    public static final List<String> DECIDABLE_OWL_PROFILES = List.of("EL", "QL", "RL", "DL");
    public static final int DEFAULT_BATCH_SIZE = 25;
    public static final List<Integer> BATCH_SIZE_RANGE = List.of(20, 50);
    public static final int MECHANICAL_SINGLE_CHECK_THRESHOLD = 3;
    public static final int MECHANICAL_TOTAL_THRESHOLD = 5;

    private static final Map<String, String> MECHANICAL_PRIMARY_TOOLS = Map.of(
            "undeclared_entity", "create_terms",
            "missing_label", "apply_changes",
            "missing_definition", "apply_changes",
            "duplicate_label", "apply_changes",
            "multiple_labels", "apply_changes",
            "property_missing_domain", "apply_changes",
            "property_missing_range", "apply_changes",
            "self_subclass", "apply_changes");

    private static final Map<String, List<String>> MECHANICAL_ALTERNATIVE_TOOLS = Map.of(
            "undeclared_entity", List.of("create_properties", "apply_changes"),
            "missing_label", List.of("create_terms"),
            "missing_definition", List.of("create_terms"),
            "property_missing_domain", List.of("create_properties"),
            "property_missing_range", List.of("create_properties"));

    private ValidationSupport() {
    }

    /** Compact summary of one structural check used to derive bounded batch remediation guidance. */
    public record CheckCount(String id, int count, List<String> sampleIris) {
        public CheckCount {
            sampleIris = sampleIris == null ? List.of() : List.copyOf(sampleIris);
        }
    }

    /**
     * Normalize an explicit {@code owl_profile} argument for {@code validate_ontology}. Only decidable OWL 2
     * profile identifiers ({@code DL}, {@code EL}, {@code QL}, {@code RL}) are accepted; unknown or disabling
     * values fail closed with {@link IllegalArgumentException}.
     */
    public static String normalizeOwlProfile(String raw) {
        return normalizeOwlProfile(raw, false);
    }

    /**
     * Normalize an explicit {@code owl_profile} argument for {@code validate_ontology}, permitting
     * {@code all} (returned as {@link #OWL_PROFILE_ALL}) in addition to {@code DL}, {@code EL},
     * {@code QL}, and {@code RL}.
     */
    public static String normalizeOwlProfileForValidation(String raw) {
        if (raw == null || raw.isBlank()) {
            return DEFAULT_OWL_PROFILE;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT)
                .replace("OWL2_", "")
                .replace("OWL2", "")
                .replace("OWL 2 ", "")
                .replace("-", "")
                .replace(" ", "");
        if ("ALL".equals(normalized)) {
            return OWL_PROFILE_ALL;
        }
        return normalizeOwlProfile(raw, false);
    }

    public static String normalizeOwlProfile(String raw, boolean allowNone) {
        if (raw == null || raw.isBlank()) {
            return DEFAULT_OWL_PROFILE;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT)
                .replace("OWL2_", "")
                .replace("OWL2", "")
                .replace("OWL 2 ", "")
                .replace("-", "")
                .replace(" ", "");
        return switch (normalized) {
            case "DL", "EL", "QL", "RL" -> normalized;
            case "NONE", "FULL" -> {
                if (allowNone) {
                    yield "none";
                }
                throw new IllegalArgumentException(
                        "Unknown owl_profile '" + raw + "'. Use DL, EL, QL, or RL.");
            }
            default -> throw new IllegalArgumentException(
                    "Unknown owl_profile '" + raw + "'. Use DL, EL, QL, or RL"
                            + (allowNone ? ", or 'none' to skip." : "."));
        };
    }

    /**
     * Resolve the default OWL 2 profile from a discovered {@link ProjectPolicy}, falling back to {@code DL}
     * when no valid policy is active or the policy disables profile gating ({@code none}/{@code Full}).
     */
    public static String policyOwlProfile(ProjectPolicy policy) {
        if (policy == null || !policy.loaded() || !policy.valid()) {
            return DEFAULT_OWL_PROFILE;
        }
        Object reasoningObj = policy.effective().get("reasoning");
        if (!(reasoningObj instanceof Map<?, ?> reasoning)) {
            return DEFAULT_OWL_PROFILE;
        }
        Object raw = reasoning.get("owl_profile");
        if (raw == null) {
            return DEFAULT_OWL_PROFILE;
        }
        try {
            return normalizeOwlProfile(String.valueOf(raw));
        } catch (IllegalArgumentException ignored) {
            return DEFAULT_OWL_PROFILE;
        }
    }

    /**
     * Build the structured {@code recommended_next_step} pointer surfaced by {@code validate_ontology} so a clean
     * structural report is never conflated with a full profile, reasoner, governance, and policy QC pass.
     */
    public static Map<String, Object> recommendedNextStep(ProjectPolicy policy) {
        boolean policyPresent = policy != null && policy.loaded();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("tool", "run_project_qc");
        out.put("policy_present", policyPresent);
        if (policyPresent && !policy.valid()) {
            out.put("policy_valid", false);
        }
        out.put("reason", policyPresent
                ? "Structural checks do not establish logical consistency, OWL 2 profile conformance, "
                        + "governance compliance, or project invariants; run run_project_qc against the "
                        + "active project policy."
                : "Structural checks do not establish logical consistency, OWL 2 profile conformance, or "
                        + "governance compliance; run run_project_qc with explicit stages (or configure "
                        + "project.yaml for policy-backed QC).");
        return out;
    }

    /**
     * Build a bounded, non-mutating {@code batch_remediation_hint} when structural checks report high-volume
     * mechanical findings, or {@code null} when below threshold.
     */
    public static Map<String, Object> batchRemediationHint(List<CheckCount> checks) {
        if (checks == null || checks.isEmpty()) {
            return null;
        }
        int totalMechanical = 0;
        int maxSingleCheck = 0;
        Map<String, Integer> groupedCounts = new LinkedHashMap<>();
        List<Map<String, Object>> groups = new ArrayList<>();
        Set<String> suggestedTools = new LinkedHashSet<>();

        for (CheckCount check : checks) {
            if (check == null || check.count() <= 0) {
                continue;
            }
            String primaryTool = MECHANICAL_PRIMARY_TOOLS.get(check.id());
            if (primaryTool == null) {
                continue;
            }
            totalMechanical += check.count();
            if (check.count() > maxSingleCheck) {
                maxSingleCheck = check.count();
            }
            groupedCounts.put(check.id(), check.count());
            suggestedTools.add(primaryTool);
            List<String> alternatives = MECHANICAL_ALTERNATIVE_TOOLS.getOrDefault(check.id(), List.of());
            suggestedTools.addAll(alternatives);

            Map<String, Object> group = new LinkedHashMap<>();
            group.put("check_id", check.id());
            group.put("count", check.count());
            group.put("recommended_tool", primaryTool);
            if (!alternatives.isEmpty()) {
                group.put("alternative_tools", alternatives);
            }
            List<String> boundedIris = check.sampleIris().size() > 10
                    ? new ArrayList<>(check.sampleIris().subList(0, 10))
                    : check.sampleIris();
            group.put("sample_iris", boundedIris);
            groups.add(group);
        }

        if (maxSingleCheck < MECHANICAL_SINGLE_CHECK_THRESHOLD
                && totalMechanical < MECHANICAL_TOTAL_THRESHOLD) {
            return null;
        }

        Map<String, Object> hint = new LinkedHashMap<>();
        hint.put("total_mechanical_issues", totalMechanical);
        hint.put("recommended_batch_size", DEFAULT_BATCH_SIZE);
        hint.put("batch_size_range", BATCH_SIZE_RANGE);
        hint.put("grouped_counts", groupedCounts);
        hint.put("suggested_tools", new ArrayList<>(suggestedTools));
        hint.put("groups", groups);
        hint.put("note", "Group mechanical fixes into batches of 20-50 operations with create_terms, "
                + "create_properties, or apply_changes (and preview_change_set before committing) "
                + "instead of issuing one tool call per entity.");
        return hint;
    }
}
