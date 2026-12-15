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
        List<String> reqAnn = new ArrayList<>(strings(annotations.get("required")));
        if (!strings(labels.get("required_languages")).isEmpty()
                || Boolean.TRUE.equals(labels.get("one_preferred_per_language"))) {
            reqAnn.addAll(strings(labels.get("properties")));
        }
        if (Boolean.TRUE.equals(definitions.get("required"))
                || !strings(definitions.get("required_languages")).isEmpty()) {
            reqAnn.addAll(strings(definitions.get("properties")));
        }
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

    @SuppressWarnings("unchecked")
    private static Map<String, Object> object(Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : Collections.emptyMap();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> objects(Object value) {
        if (!(value instanceof List<?> list)) {
            return Collections.emptyList();
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> map) {
                out.add((Map<String, Object>) map);
            }
        }
        return out;
    }

    private static String string(Map<String, Object> map, String key) {
        Object value = map.get(key);
        return value instanceof String s && !s.isBlank() ? s.trim() : null;
    }

    private static List<String> strings(Object value) {
        if (!(value instanceof List<?> list)) {
            return Collections.emptyList();
        }
        List<String> out = new ArrayList<>(list.size());
        for (Object item : list) {
            if (item instanceof String s && !s.isBlank()) {
                out.add(s.trim());
            }
        }
        return out;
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
