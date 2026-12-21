package io.github.hakjuoh.protege_mcp.policy;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.fasterxml.jackson.core.type.TypeReference;

import io.github.hakjuoh.protege_mcp.contracts.JsonMaps;

/** Effective policy normalization and default-value merging. */
final class ProjectPolicyDefaults {

    private ProjectPolicyDefaults() {
    }

    static Map<String, Object> defaults(Map<String, Object> parsed) {
        Map<String, Object> out = baseDefaults(parsed);
        applyGovernanceDefaults(out);
        return out;
    }

    private static Map<String, Object> baseDefaults(Map<String, Object> parsed) {
        Map<String, Object> out = ProjectPolicyDiscovery.JSON.convertValue(parsed,
                new TypeReference<LinkedHashMap<String, Object>>() { });
        out.putIfAbsent("project_root", ".");
        out.putIfAbsent("prefixes", new LinkedHashMap<>());
        out.putIfAbsent("modules", new ArrayList<>());

        Map<String, Object> interoperability = ensureObject(out, "interoperability");
        interoperability.putIfAbsent("additional_profiles", new ArrayList<>());
        Map<String, Object> metadata = ensureObject(interoperability, "metadata");
        metadata.putIfAbsent("format", ProjectInteroperability.DEFAULT_RO_CRATE_FORMAT);
        metadata.putIfAbsent("path", "ro-crate-1.0".equals(metadata.get("format"))
                ? "ro-crate-metadata.jsonld" : "ro-crate-metadata.json");
        Map<String, Object> canonicalization = ensureObject(interoperability, "canonicalization");
        canonicalization.putIfAbsent("timeout_ms", 120_000);

        Map<String, Object> filesystem = ensureObject(out, "filesystem");
        filesystem.putIfAbsent("allow_external_paths", false);
        Map<String, Object> network = ensureObject(out, "network");
        network.putIfAbsent("default", "deny");
        network.putIfAbsent("allowed_hosts", new ArrayList<>());
        Map<String, Object> imports = ensureObject(out, "imports");
        imports.putIfAbsent("mode", "unlocked");
        imports.putIfAbsent("fail_on_missing", false);
        imports.putIfAbsent("network", network.get("default"));
        Map<String, Object> reasoning = ensureObject(out, "reasoning");
        reasoning.putIfAbsent("owl_profile", "DL");
        reasoning.putIfAbsent("required", false);
        reasoning.putIfAbsent("timeout_ms", 120_000);
        Map<String, Object> annotations = ensureObject(out, "annotations");
        annotations.putIfAbsent("required", new ArrayList<>());
        Map<String, Object> labels = ensureObject(annotations, "labels");
        labels.putIfAbsent("properties", new ArrayList<>());
        labels.putIfAbsent("required_languages", new ArrayList<>());
        labels.putIfAbsent("one_preferred_per_language", false);
        Map<String, Object> definitions = ensureObject(annotations, "definitions");
        definitions.putIfAbsent("properties", new ArrayList<>());
        definitions.putIfAbsent("required", false);
        definitions.putIfAbsent("required_languages", new ArrayList<>());
        if (out.get("lifecycle") instanceof Map) {
            Map<String, Object> lifecycle = ensureObject(out, "lifecycle");
            // Defaults must never manufacture a contradiction the author did not write: the
            // OBO-style "deprecated" status is only defaulted when allowed_values can actually
            // carry it, and replacement properties are only demanded by default when there are
            // deprecated values to replace. A schema-minimal {status_property, allowed_values}
            // block therefore stays valid on its own.
            Set<String> allowedValues = JsonMaps.rawStrings(lifecycle.get("allowed_values")).stream()
                    .map(v -> v.trim().toLowerCase(Locale.ROOT))
                    .collect(Collectors.toSet());
            lifecycle.putIfAbsent("deprecated_values", allowedValues.contains("deprecated")
                    ? new ArrayList<>(List.of("deprecated")) : new ArrayList<>());
            lifecycle.putIfAbsent("replaced_by_properties", new ArrayList<>());
            lifecycle.putIfAbsent("require_replacement",
                    !JsonMaps.rawStrings(lifecycle.get("deprecated_values")).isEmpty());
        }
        Map<String, Object> validation = ensureObject(out, "validation");
        validation.putIfAbsent("required_stages", new ArrayList<>(
                List.of("interoperability", "reasoner", "profile", "governance", "structural")));
        List<String> configuredStages = JsonMaps.rawStrings(validation.get("required_stages"));
        if (!configuredStages.contains("interoperability")) {
            List<String> required = new ArrayList<>();
            required.add("interoperability");
            required.addAll(configuredStages);
            validation.put("required_stages", required);
        }
        if (JsonMaps.optBool(reasoning, "required", false)) {
            List<String> configured = JsonMaps.rawStrings(validation.get("required_stages"));
            if (!configured.contains("reasoner")) {
                List<String> required = new ArrayList<>();
                required.add("reasoner");
                required.addAll(configured);
                validation.put("required_stages", required);
            }
        }
        validation.putIfAbsent("fail_on", "warning");
        validation.putIfAbsent("waivers", new ArrayList<>());
        Map<String, Object> structural = ensureObject(validation, "structural");
        structural.putIfAbsent("disabled", new ArrayList<>());
        structural.putIfAbsent("severity_overrides", new LinkedHashMap<>());
        return out;
    }

    private static void applyGovernanceDefaults(Map<String, Object> out) {
        Map<String, Object> audit = ensureObject(out, "audit");
        audit.putIfAbsent("retention_days", 90);
        audit.putIfAbsent("max_file_bytes", 10_485_760);
        audit.putIfAbsent("max_files", 10);

        Map<String, Object> external = ensureObject(out, "external_terms");
        external.putIfAbsent("providers", new ArrayList<>());
        for (Map<String, Object> provider : mutableObjects(external.get("providers"))) {
            provider.putIfAbsent("ontologies", new ArrayList<>());
            provider.putIfAbsent("languages", new ArrayList<>());
            provider.putIfAbsent("ttl_seconds", 900);
            provider.putIfAbsent("freshness", "cache_ok");
            provider.putIfAbsent("required_evidence_for", new ArrayList<>());
            provider.putIfAbsent("max_results", 25);
        }

        Map<String, Object> validation = ensureObject(out, "validation");
        Map<String, Object> providerEvidence = mutableObject(validation, "provider_evidence");
        if (!providerEvidence.isEmpty()) {
            providerEvidence.putIfAbsent("freshness", "fresh_required");
        }
        Map<String, Object> cqs = mutableObject(validation, "competency_questions");
        if (!cqs.isEmpty()) {
            List<Map<String, Object>> cqSuites = mutableObjects(cqs.get("suites"));
            if (!cqSuites.isEmpty()) {
                for (Map<String, Object> suite : cqSuites) {
                    suite.putIfAbsent("tier", "release");
                    suite.putIfAbsent("graph_mode", "auto");
                }
            } else {
                cqs.putIfAbsent("tier", "release");
                cqs.putIfAbsent("graph_mode", "auto");
            }
        }
        Map<String, Object> testSuites = mutableObject(validation, "test_suites");
        if (!testSuites.isEmpty()) {
            for (Map<String, Object> suite : mutableObjects(testSuites.get("suites"))) {
                suite.putIfAbsent("tier", "release");
                suite.putIfAbsent("graph_mode", "auto");
                suite.putIfAbsent("private_data", true);
            }
        }
        Map<String, Object> conflictSuites = mutableObject(validation, "conflict_suites");
        if (!conflictSuites.isEmpty()) {
            for (Map<String, Object> suite : mutableObjects(conflictSuites.get("suites"))) {
                suite.putIfAbsent("tier", "release");
                suite.putIfAbsent("private_data", true);
            }
        }
        Map<String, Object> entailmentCache = mutableObject(validation, "entailment_cache");
        if (!entailmentCache.isEmpty()) {
            entailmentCache.putIfAbsent("enabled", false);
            entailmentCache.putIfAbsent("path", ".protege-mcp/cache/entailments");
            entailmentCache.putIfAbsent("max_entries", 16);
            entailmentCache.putIfAbsent("max_total_bytes", 134_217_728);
        }

        Map<String, Object> groundingSignals = mutableObject(out, "grounding_signals");
        if (!groundingSignals.isEmpty()) {
            groundingSignals.putIfAbsent("path", ".protege-mcp/grounding-signals.jsonl");
        }

        Map<String, Object> mappings = ensureObject(out, "mappings");
        mappings.putIfAbsent("path", ".protege-mcp/mappings.sssom.tsv");
        mappings.putIfAbsent("allowed_predicates", new ArrayList<>());
        mappings.putIfAbsent("allowed_sources", new ArrayList<>());
        mappings.putIfAbsent("allowed_licenses", new ArrayList<>());
        mappings.putIfAbsent("require_license", false);
        mappings.putIfAbsent("required_findings", new ArrayList<>());
        Map<String, Object> cycle = ensureObject(mappings, "directional_cycle_policy");
        cycle.putIfAbsent("skos:broadMatch", "error");
        cycle.putIfAbsent("skos:narrowMatch", "error");
        mappings.putIfAbsent("many_to_one_rules", new ArrayList<>());

        Map<String, Object> jobs = ensureObject(out, "jobs");
        jobs.putIfAbsent("allowed_types", new ArrayList<>(List.of(
                "classification", "project_qc", "semantic_diff", "inference_materialization")));
        jobs.putIfAbsent("workers", 2);
        jobs.putIfAbsent("queue_capacity", 32);
        jobs.putIfAbsent("active_per_principal", 8);
        jobs.putIfAbsent("retained_per_principal", 32);
        jobs.putIfAbsent("retained_per_backend", 128);
        jobs.putIfAbsent("retention_seconds", 3_600);

        Map<String, Object> materialization = ensureObject(out, "materialization");
        materialization.putIfAbsent("allowed_reasoners", new ArrayList<>());
        materialization.putIfAbsent("allowed_categories", new ArrayList<>(List.of(
                "subclass_axioms", "equivalent_class_axioms", "class_assertions",
                "property_hierarchy_axioms", "object_property_assertions",
                "data_property_assertions")));
        materialization.putIfAbsent("allowed_destinations",
                new ArrayList<>(List.of("new_ontology", "project_file")));
        materialization.putIfAbsent("allow_source_write", false);
        materialization.putIfAbsent("max_axioms_per_category", 50_000);
        materialization.putIfAbsent("max_axioms_total", 50_000);
        materialization.putIfAbsent("max_bytes", 67_108_864);
        materialization.putIfAbsent("timeout_ms", 120_000);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> ensureObject(Map<String, Object> map, String key) {
        Object value = map.get(key);
        if (value instanceof Map) {
            return (Map<String, Object>) value;
        }
        Map<String, Object> made = new LinkedHashMap<>();
        map.put(key, made);
        return made;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> mutableObject(Map<String, Object> map, String key) {
        if (map == null) {
            return Collections.emptyMap();
        }
        Object value = map.get(key);
        return value instanceof Map ? (Map<String, Object>) value : Collections.emptyMap();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> mutableObjects(Object value) {
        return value instanceof List ? (List<Map<String, Object>>) value : Collections.emptyList();
    }
}
