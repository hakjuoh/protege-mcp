package io.github.hakjuoh.protege_mcp.core.qc;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.semanticweb.owlapi.model.IRI;

import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;

/**
 * Shared immutable extraction of governance settings (IRI policy, required annotations,
 * lifecycle/waiver rules, and prefix map) from a validated {@link ProjectPolicy}.
 */
public record PolicyGovernanceConfig(
        Pattern iriPattern,
        List<String> requiredNamespaces,
        List<String> requiredAnnotations,
        PolicyGovernanceService.Rules rules,
        Map<String, String> prefixes) {

    public PolicyGovernanceConfig {
        requiredNamespaces = requiredNamespaces == null ? List.of() : List.copyOf(requiredNamespaces);
        requiredAnnotations = requiredAnnotations == null ? List.of() : List.copyOf(requiredAnnotations);
        rules = rules == null ? PolicyGovernanceService.Rules.empty() : rules;
        prefixes = prefixes == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(prefixes));
    }

    public static PolicyGovernanceConfig empty() {
        return new PolicyGovernanceConfig(null, List.of(), List.of(),
                PolicyGovernanceService.Rules.empty(), Map.of());
    }

    /** Shared extraction of {@code validation.structural} settings (smell toggle, disabled checks, reasons, and severity overrides). */
    public record StructuralSettings(Set<String> disabled, Map<String, String> severityOverrides,
            Map<String, String> disabledReasons, boolean includeQualitySmells) {

        public static final StructuralSettings EMPTY =
                new StructuralSettings(Set.of(), Map.of(), Map.of(), false);

        public StructuralSettings(Set<String> disabled, Map<String, String> severityOverrides) {
            this(disabled, severityOverrides, Map.of(), false);
        }

        public StructuralSettings(Set<String> disabled, Map<String, String> severityOverrides,
                Map<String, String> disabledReasons) {
            this(disabled, severityOverrides, disabledReasons, false);
        }

        public StructuralSettings {
            disabled = disabled == null
                    ? Set.of() : Collections.unmodifiableSet(new LinkedHashSet<>(disabled));
            severityOverrides = severityOverrides == null
                    ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(severityOverrides));
            disabledReasons = disabledReasons == null
                    ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(disabledReasons));
        }

        public boolean isDisabled(String checkId) {
            return checkId != null && disabled.contains(checkId);
        }

        /** Configured reason for a disabled check, or a factual default when none was authored. */
        public String disabledReason(String checkId) {
            if (checkId != null) {
                String configured = disabledReasons.get(checkId);
                if (configured != null && !configured.isBlank()) {
                    return configured;
                }
            }
            return "Disabled in project.yaml (validation.structural.disabled)";
        }

        public String effectiveSeverity(String checkId, String defaultSeverity) {
            if (checkId != null && severityOverrides.containsKey(checkId)) {
                return normalizeSeverity(severityOverrides.get(checkId));
            }
            return defaultSeverity;
        }

        public Map<String, Object> withSeverityOverride(Map<String, Object> findingRow) {
            if (findingRow == null || severityOverrides.isEmpty()) {
                return findingRow;
            }
            Object rawId = findingRow.get("id");
            if (rawId instanceof String id && severityOverrides.containsKey(id)) {
                Map<String, Object> copy = new LinkedHashMap<>(findingRow);
                copy.put("severity", normalizeSeverity(severityOverrides.get(id)));
                return copy;
            }
            return findingRow;
        }
    }

    /** Extract {@code validation.structural} settings from a validated policy (or {@link StructuralSettings#EMPTY}). */
    public static StructuralSettings structuralSettings(ProjectPolicy policy) {
        if (policy == null || !policy.loaded() || policy.effective().isEmpty()) {
            return StructuralSettings.EMPTY;
        }
        return structuralSettingsFromMap(policy.effective());
    }

    /** Extract {@code validation.structural} settings from an effective policy map. */
    public static StructuralSettings structuralSettingsFromMap(Map<String, Object> root) {
        if (root == null || root.isEmpty()) {
            return StructuralSettings.EMPTY;
        }
        Map<String, Object> validation = object(root.get("validation"));
        Map<String, Object> structural = object(validation.get("structural"));
        Set<String> disabled = new LinkedHashSet<>();
        Map<String, String> disabledReasons = new LinkedHashMap<>();
        Object rawDisabled = structural.get("disabled");
        if (rawDisabled instanceof Iterable<?> iterable) {
            for (Object item : iterable) {
                if (item instanceof String s && !s.isBlank()) {
                    disabled.add(s.trim());
                } else if (item instanceof Map<?, ?> map) {
                    Object rawId = map.get("id");
                    if (rawId instanceof String id && !id.isBlank()) {
                        String trimmedId = id.trim();
                        disabled.add(trimmedId);
                        Object rawReason = map.get("reason");
                        if (rawReason instanceof String reason && !reason.isBlank()) {
                            disabledReasons.put(trimmedId, reason.trim());
                        }
                    }
                }
            }
        }
        Map<String, String> rawOverrides = stringMap(object(structural.get("severity_overrides")));
        Map<String, String> normalizedOverrides = new LinkedHashMap<>();
        rawOverrides.forEach((id, sev) -> normalizedOverrides.put(id, normalizeSeverity(sev)));
        boolean includeQualitySmells = Boolean.TRUE.equals(structural.get("include_quality_smells"));
        return new StructuralSettings(disabled, normalizedOverrides, disabledReasons, includeQualitySmells);
    }

    public static String normalizeSeverity(String raw) {
        if (raw == null) {
            return "warn";
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "error" -> "error";
            case "warn", "warning" -> "warn";
            case "info" -> "info";
            default -> raw.trim().toLowerCase(Locale.ROOT);
        };
    }

    /** Extract governance settings from a policy (returns {@link #empty()} if absent/unloaded). */
    public static PolicyGovernanceConfig fromPolicy(ProjectPolicy policy) {
        if (policy == null || !policy.loaded() || policy.effective().isEmpty()) {
            return empty();
        }
        return fromEffectiveMap(policy.effective(), false);
    }

    /** Extract label/definition/language hints from a policy for structural & smell QC. */
    public static EntityVocabulary.PolicyHints policyHints(ProjectPolicy policy) {
        if (policy == null || !policy.loaded() || policy.effective().isEmpty()) {
            return EntityVocabulary.PolicyHints.NONE;
        }
        Map<String, Object> root = policy.effective();
        Map<String, String> prefixes = stringMap(object(root.get("prefixes")));
        Map<String, Object> annotations = object(root.get("annotations"));
        Set<String> labelProps = new LinkedHashSet<>();
        Set<String> defProps = new LinkedHashSet<>();
        List<String> reqLangs = new ArrayList<>();

        Object rawLabels = annotations.get("labels");
        if (rawLabels instanceof List<?>) {
            for (String ref : strings(rawLabels)) {
                labelProps.add(expandReference(ref, prefixes, false));
            }
        } else {
            Map<String, Object> labels = object(rawLabels);
            for (String ref : strings(labels.get("properties"))) {
                labelProps.add(expandReference(ref, prefixes, false));
            }
            reqLangs.addAll(strings(labels.get("required_languages")));
        }

        Object rawDefs = annotations.get("definitions");
        if (rawDefs instanceof List<?>) {
            for (String ref : strings(rawDefs)) {
                defProps.add(expandReference(ref, prefixes, false));
            }
        } else {
            Map<String, Object> defs = object(rawDefs);
            for (String ref : strings(defs.get("properties"))) {
                defProps.add(expandReference(ref, prefixes, false));
            }
            if (reqLangs.isEmpty()) {
                reqLangs.addAll(strings(defs.get("required_languages")));
            }
        }
        if (reqLangs.isEmpty()) {
            reqLangs.addAll(strings(annotations.get("required_languages")));
        }
        return new EntityVocabulary.PolicyHints(labelProps, defProps, reqLangs);
    }

    /** Extract governance settings from an effective policy map. */
    public static PolicyGovernanceConfig fromEffectiveMap(Map<String, Object> root,
            boolean strictPrefixes) {
        if (root == null || root.isEmpty()) {
            return empty();
        }
        Map<String, String> prefixes = stringMap(object(root.get("prefixes")));
        Map<String, Object> iri = object(root.get("iri_policy"));
        String patternRaw = string(iri, "pattern");
        Pattern iriPattern = patternRaw == null ? null : Pattern.compile(patternRaw);
        List<String> requiredNamespaces = strings(iri.get("required_namespaces"));

        Map<String, Object> annotations = object(root.get("annotations"));
        Map<String, Object> labels = object(annotations.get("labels"));
        Map<String, Object> definitions = object(annotations.get("definitions"));
        // Only explicit annotations.required entries are individually mandatory (AND semantics).
        // annotations.labels.properties and annotations.definitions.properties are evaluated as
        // annotation families (OR semantics) by PolicyGovernanceService (annotation.label.* and
        // annotation.definition.* checks).
        List<String> reqAnn = new ArrayList<>(strings(annotations.get("required")));
        List<String> expandedReq = new ArrayList<>();
        for (String requirement : new LinkedHashSet<>(reqAnn)) {
            expandedReq.add(expandReference(requirement, prefixes, strictPrefixes));
        }

        Map<String, Object> lifecycle = object(root.get("lifecycle"));
        Map<String, Object> validation = object(root.get("validation"));
        String status = string(lifecycle, "status_property");
        List<PolicyGovernanceService.Waiver> waivers = new ArrayList<>();
        for (Map<String, Object> waiver : objects(validation.get("waivers"))) {
            String expires = string(waiver, "expires");
            waivers.add(new PolicyGovernanceService.Waiver(
                    string(waiver, "rule_id"),
                    string(waiver, "focus_iri"),
                    string(waiver, "reason"),
                    string(waiver, "owner"),
                    expires == null ? null : LocalDate.parse(expires)));
        }
        PolicyGovernanceService.Rules rules = new PolicyGovernanceService.Rules(
                iris(strings(labels.get("properties")), prefixes, strictPrefixes),
                new LinkedHashSet<>(strings(labels.get("required_languages"))),
                Boolean.TRUE.equals(labels.get("one_preferred_per_language")),
                iris(strings(definitions.get("properties")), prefixes, strictPrefixes),
                Boolean.TRUE.equals(definitions.get("required")),
                new LinkedHashSet<>(strings(definitions.get("required_languages"))),
                status == null ? null : IRI.create(expandReference(status, prefixes, strictPrefixes)),
                new LinkedHashSet<>(strings(lifecycle.get("allowed_values"))),
                new LinkedHashSet<>(strings(lifecycle.get("deprecated_values"))),
                iris(strings(lifecycle.get("replaced_by_properties")), prefixes, strictPrefixes),
                !Boolean.FALSE.equals(lifecycle.get("require_replacement")),
                waivers);
        return new PolicyGovernanceConfig(iriPattern, requiredNamespaces, expandedReq, rules, prefixes);
    }

    private static List<IRI> iris(List<String> refs, Map<String, String> prefixes,
            boolean strictPrefixes) {
        List<IRI> out = new ArrayList<>(refs.size());
        for (String ref : refs) {
            out.add(IRI.create(expandReference(ref, prefixes, strictPrefixes)));
        }
        return out;
    }

    private static String expandReference(String reference, Map<String, String> prefixes,
            boolean strictPrefixes) {
        int colon = reference.indexOf(':');
        if (colon > 0 && !Set.of("http", "https", "urn", "file")
                .contains(reference.substring(0, colon).toLowerCase(Locale.ROOT))) {
            String namespace = prefixes.get(reference.substring(0, colon));
            if (namespace != null) {
                return namespace + reference.substring(colon + 1);
            }
            if (strictPrefixes) {
                throw new IllegalArgumentException("unknown policy prefix in " + reference);
            }
        }
        return reference;
    }

    private static Map<String, Object> object(Object value) {
        return io.github.hakjuoh.protege_mcp.contracts.JsonMaps.asObjectMap(value);
    }

    private static List<Map<String, Object>> objects(Object value) {
        return io.github.hakjuoh.protege_mcp.contracts.JsonMaps.objects(value);
    }

    private static String string(Map<String, Object> map, String key) {
        Object value = map.get(key);
        return value instanceof String s && !s.isBlank() ? s.trim() : null;
    }

    private static List<String> strings(Object value) {
        return io.github.hakjuoh.protege_mcp.contracts.JsonMaps.strings(value);
    }

    private static Map<String, String> stringMap(Map<String, Object> raw) {
        if (raw.isEmpty()) {
            return Map.of();
        }
        Map<String, String> out = new LinkedHashMap<>();
        raw.forEach((key, value) -> {
            if (key != null && value instanceof String s && !s.isBlank()) {
                out.put(key, s.trim());
            }
        });
        return out;
    }
}
