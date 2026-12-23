package io.github.hakjuoh.protege_mcp.contracts;

import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.arrayWithDesc;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.integerWithDesc;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.hakjuoh.protege_mcp.core.owl.OntologyRefactorService;

/** Strict input/output JSON Schemas for the Protégé Refactor-menu parity tools. */
public final class RefactorToolSchemas {

    public static final Set<String> NAMES = Set.of(
            "rename_entities",
            "refactor_axioms",
            "normalize_annotations",
            "transfer_axioms",
            "merge_ontologies");

    private RefactorToolSchemas() {
    }

    public static Map<String, Object> input(String name) {
        requireName(name);
        Map<String, Object> p = new LinkedHashMap<>();
        List<String> required = List.of();
        switch (name) {
            case "rename_entities" -> {
                p.put("mode", boundedEnum(List.of("explicit", "search_replace", "iris_to_labels"),
                        "Rename mode: explicit (exact {entity, new_iri} pairs; auto-selected when 'renames' is supplied), "
                                + "search_replace (regex/substring IRI rewrite, default when 'find' is supplied), "
                                + "or iris_to_labels (move local names to label annotations and mint opaque IDs)."));
                Map<String, Object> renamePair = new LinkedHashMap<>();
                renamePair.put("entity", stringWithDesc(1, 2048, "Existing entity IRI or display name to rename."));
                renamePair.put("new_iri", stringWithDesc(1, 2048, "New absolute IRI for the entity."));
                p.put("renames", arrayWithDesc(object(renamePair, List.of("entity", "new_iri")), 500,
                        "explicit: one or more {entity, new_iri} pairs to rename (replaces single-entity rename)."));
                p.put("scope", boundedEnum(List.of("active", "imports_closure", "loaded"),
                        "Which ontologies to rewrite: active (default), imports_closure, or loaded."));
                p.put("entity_types", arrayWithDesc(boundedEnum(
                        List.of("class", "object_property", "data_property",
                                "annotation_property", "individual", "datatype"),
                        "Entity type filter."), 16,
                        "Optional list of OWL entity types to rename (defaults to all entity types)."));
                p.put("namespace_filter", stringWithDesc(1, 2048,
                        "Optional IRI prefix filter: only entities whose IRI starts with this string are processed."));
                p.put("find", stringWithDesc(1, 2048,
                        "search_replace: literal substring or regex pattern to match."));
                p.put("replace", stringWithDesc(0, 2048,
                        "search_replace: replacement text (supports $1..$N group backreferences when regex=true)."));
                p.put("regex", bool("search_replace: treat 'find' as a Java regular expression (default false)."));
                p.put("match_target", boundedEnum(List.of("iri", "local_name"),
                        "search_replace: match against full iri (default) or local_name only."));
                p.put("id_prefix", stringWithDesc(1, 2048,
                        "iris_to_labels: base IRI namespace for minted IDs (e.g. 'http://example.org/ont/')."));
                p.put("id_prefix_token", stringWithDesc(0, 128,
                        "iris_to_labels: optional local-name prefix token before the generated ID (e.g. 'ONT_')."));
                p.put("id_generator", boundedEnum(List.of("sequential", "uuid"),
                        "iris_to_labels: ID generator strategy: sequential (default) or uuid."));
                p.put("id_start", integerWithDesc(1, 1_000_000_000,
                        "iris_to_labels: starting integer for sequential IDs (default 1)."));
                p.put("id_digits", integerWithDesc(0, 32,
                        "iris_to_labels: zero-padded digit width for sequential IDs (default 7)."));
                p.put("label_property", stringWithDesc(1, 2048,
                        "iris_to_labels: annotation property IRI/name to write extracted labels (default rdfs:label)."));
                p.put("lang", stringWithDesc(1, 64,
                        "iris_to_labels: optional BCP-47 language tag for generated label literals."));
                p.put("word_separator", boundedEnum(List.of("space", "raw"),
                        "iris_to_labels: convert camelCase/_/dash into space-separated words (space, default) or keep raw."));
                p.put("skip_if_labeled", bool(
                        "iris_to_labels: keep existing label_property annotation without adding another (default false)."));
                p.put("include_already_opaque", bool(
                        "iris_to_labels: also re-mint entities whose local names already look like opaque IDs (default false)."));
                addChangeSetPreviewArgs(p);
            }
            case "refactor_axioms" -> {
                p.put("operation", Map.of("type", "string", "minLength", 1, "maxLength", 64,
                        "enum", OntologyRefactorService.AxiomRefactorOperation.allWireNames(),
                        "description", "Deterministic axiom refactoring operation to apply."));
                p.put("scope", boundedEnum(List.of("active", "imports_closure", "loaded"),
                        "Which ontologies to refactor: active (default), imports_closure, or loaded."));
                p.put("entities", Map.of(
                        "type", "array",
                        "items", string(1, 2048),
                        "maxItems", 500,
                        "description", "Target entity IRIs/names. Required for convert_to_primitive, "
                                + "convert_to_defined, and add_covering_axiom; for remove_disjoint_axioms, "
                                + "pass parent class(es) to remove local subclass disjoints or omit to remove "
                                + "all disjoint axioms; optional filter for all other operations."));
                addChangeSetPreviewArgs(p);
                required = List.of("operation");
            }
            case "normalize_annotations" -> {
                p.put("scope", boundedEnum(List.of("active", "imports_closure", "loaded"),
                        "Which ontologies to normalize: active (default), imports_closure, or loaded."));
                p.put("properties", arrayWithDesc(string(1, 2048), 128,
                        "Optional annotation property IRIs/names to normalize (defaults to all annotation properties)."));
                p.put("entities", arrayWithDesc(string(1, 2048), 500,
                        "Optional entity IRIs/names to restrict normalization to (defaults to all entities in scope)."));
                p.put("lang_filter", stringWithDesc(0, 64,
                        "Optional literal language filter: BCP-47 tag (e.g. 'en') or 'none'/empty for untagged literals."));
                p.put("trim_whitespace", bool(
                        "Trim leading and trailing whitespace on text annotation literals (default false)."));
                p.put("collapse_whitespace", bool(
                        "Trim and collapse internal whitespace runs to single spaces on text literals (default false)."));
                p.put("set_lang", stringWithDesc(1, 64,
                        "Standardize text annotation literals to this BCP-47 language tag (e.g. 'en')."));
                p.put("overwrite_lang", bool(
                        "When set_lang is provided, overwrite differing existing language tags instead of only tagging untagged literals (default false)."));
                p.put("strip_lang", bool(
                        "Remove language tags from text annotation literals, converting them to plain strings (default false)."));
                p.put("from_property", stringWithDesc(1, 2048,
                        "Source annotation property IRI/name to migrate from (requires to_property)."));
                p.put("to_property", stringWithDesc(1, 2048,
                        "Target annotation property IRI/name to migrate to (requires from_property)."));
                addChangeSetPreviewArgs(p);
            }
            case "transfer_axioms" -> {
                p.put("action", boundedEnum(List.of("copy", "move", "delete"),
                        "Axiom transfer action: copy, move, or delete."));
                p.put("source_ontologies", arrayWithDesc(string(1, 2048), 64,
                        "Loaded source ontology IRIs or versions from which axioms are selected (defaults to active ontology)."));
                p.put("target_ontology", stringWithDesc(1, 2048,
                        "Existing loaded target ontology IRI/version for copy or move."));
                p.put("new_ontology_iri", stringWithDesc(1, 2048,
                        "Create a new loaded ontology with this IRI as the copy/move target."));
                p.put("new_version_iri", stringWithDesc(1, 2048,
                        "Optional version IRI when creating a new target ontology."));
                p.put("keep_active", bool(
                        "When creating a new target ontology, keep the previous active ontology selected (default false)."));
                p.put("axiom_types", arrayWithDesc(string(1, 128), 64,
                        "Optional OWLAPI axiom type names to match (e.g., SubClassOf, EquivalentClasses, AnnotationAssertion)."));
                p.put("referenced_entities", arrayWithDesc(string(1, 2048), 500,
                        "Optional entity IRIs/names: match axioms referencing any of these entities."));
                p.put("defined_entities", arrayWithDesc(string(1, 2048), 500,
                        "Optional entity IRIs/names: match defining axioms whose subject is one of these entities."));
                p.put("profile_violations", boundedEnum(List.of("OWL2_EL", "OWL2_QL", "OWL2_RL", "OWL2_DL"),
                        "Match axioms that violate the selected OWL 2 profile."));
                p.put("include_all", bool(
                        "Explicitly allow matching all axioms when no filter is supplied (default false)."));
                addChangeSetPreviewArgs(p);
                required = List.of("action");
            }
            case "merge_ontologies" -> {
                p.put("source_ontologies", arrayWithDesc(string(1, 2048), 64,
                        "Loaded source ontology IRIs or versions to merge into the target ontology."));
                p.put("target_ontology", stringWithDesc(1, 2048,
                        "Existing loaded target ontology IRI/version to merge into."));
                p.put("new_ontology_iri", stringWithDesc(1, 2048,
                        "Create a new loaded ontology with this IRI and merge sources into it."));
                p.put("new_version_iri", stringWithDesc(1, 2048,
                        "Optional version IRI when creating a new target ontology."));
                p.put("keep_active", bool(
                        "When creating a new target ontology, keep the previous active ontology selected (default false)."));
                p.put("copy_ontology_annotations", bool(
                        "Copy ontology header annotations from sources (default true)."));
                p.put("copy_imports", bool(
                        "Copy non-merged owl:imports declarations from sources (default true)."));
                p.put("remove_merged_imports", bool(
                        "Remove owl:imports declarations on the target that point to merged source IRIs (default true)."));
                p.put("preview", bool(
                        "Dry-run: report merge counts and samples without mutating (works in read-only mode). Default false."));
                required = List.of("source_ontologies");
            }
            default -> throw new IllegalArgumentException("Unknown refactor tool " + name);
        }
        return object(p, required);
    }

    public static Map<String, Object> output(String name) {
        requireName(name);
        Map<String, Object> p = new LinkedHashMap<>();
        switch (name) {
            case "rename_entities" -> {
                p.put("preview", boolType());
                p.put("mode", string(1, 64));
                p.put("scope", string(1, 64));
                p.put("renamed_entities", integer(0, 1_000_000));
                p.put("changes", integer(0, 10_000_000));
                p.put("skipped", integer(0, 1_000_000));
                p.put("collisions", array(string(0, 4096), 1000));
                p.put("affected_ontologies", array(string(0, 4096), 256));
                p.put("mappings_sample", array(mappingRowSchema(), 100));
                p.put("note", string(0, 4096));
                addChangeSetOutputFields(p);
            }
            case "refactor_axioms" -> {
                p.put("preview", boolType());
                p.put("operation", string(1, 64));
                p.put("scope", string(1, 64));
                p.put("changes", integer(0, 10_000_000));
                p.put("axioms_removed", integer(0, 10_000_000));
                p.put("axioms_added", integer(0, 10_000_000));
                p.put("affected_ontologies", array(string(0, 4096), 256));
                p.put("warnings", array(string(0, 4096), 256));
                p.put("removed_axioms_sample", array(axiomSummarySchema(), 100));
                p.put("added_axioms_sample", array(axiomSummarySchema(), 100));
                p.put("note", string(0, 4096));
                addChangeSetOutputFields(p);
            }
            case "normalize_annotations" -> {
                p.put("preview", boolType());
                p.put("scope", string(1, 64));
                p.put("normalized_axioms", integer(0, 10_000_000));
                p.put("changes", integer(0, 10_000_000));
                p.put("axioms_removed", integer(0, 10_000_000));
                p.put("axioms_added", integer(0, 10_000_000));
                p.put("affected_ontologies", array(string(0, 4096), 256));
                p.put("warnings", array(string(0, 4096), 256));
                p.put("removed_axioms_sample", array(axiomSummarySchema(), 100));
                p.put("added_axioms_sample", array(axiomSummarySchema(), 100));
                p.put("note", string(0, 4096));
                addChangeSetOutputFields(p);
            }
            case "transfer_axioms" -> {
                p.put("preview", boolType());
                p.put("action", string(1, 32));
                p.put("source_ontologies", array(string(0, 4096), 64));
                p.put("target_ontology", nullableString(0, 4096));
                p.put("created_new_ontology", boolType());
                p.put("matched_axioms", integer(0, 10_000_000));
                p.put("axioms_removed", integer(0, 10_000_000));
                p.put("axioms_added", integer(0, 10_000_000));
                p.put("changes", integer(0, 10_000_000));
                p.put("axioms_sample", array(axiomSummarySchema(), 100));
                p.put("note", string(0, 4096));
                addChangeSetOutputFields(p);
            }
            case "merge_ontologies" -> {
                p.put("preview", boolType());
                p.put("merged", boolType());
                p.put("source_ontologies", array(string(0, 4096), 64));
                p.put("target_ontology", string(0, 4096));
                p.put("created_new_ontology", boolType());
                p.put("axioms_added", integer(0, 10_000_000));
                p.put("annotations_added", integer(0, 1_000_000));
                p.put("imports_added", integer(0, 10_000));
                p.put("imports_removed", integer(0, 10_000));
                p.put("changes", integer(0, 10_000_000));
                p.put("axioms_sample", array(axiomSummarySchema(), 100));
                p.put("note", string(0, 4096));
            }
            default -> throw new IllegalArgumentException("Unknown refactor tool " + name);
        }
        return object(p, List.of());
    }

    public static String description(String name) {
        return switch (name) {
            case "rename_entities" ->
                    "Rename one or more entities across the active ontology, its imports closure, or all loaded "
                            + "ontologies. Supports mode='explicit' (renames: [{entity, new_iri}]), "
                            + "mode='search_replace' (substring or regex IRI rewriting), and "
                            + "mode='iris_to_labels' (converting meaningful IRI local names into label annotations and "
                            + "minting sequential or UUID opaque IRIs). Pass preview=true to inspect mappings, "
                            + "collisions, and a committable ChangeSet without mutating.";
            case "refactor_axioms" ->
                    "Apply deterministic OWL axiom refactorings across the active ontology, imports closure, or all "
                            + "loaded ontologies: convert_pun_assertions_to_annotations, coerce_data_property_values, "
                            + "split_subclass_axioms, amalgamate_subclass_axioms, split_disjoint_classes, "
                            + "amalgamate_disjoint_classes, convert_min1_to_some, convert_to_primitive, "
                            + "convert_to_defined, add_covering_axiom, or remove_disjoint_axioms. Pass preview=true "
                            + "to inspect the exact delta and committable ChangeSet without mutating.";
            case "normalize_annotations" ->
                    "Deterministically normalize annotation assertion axioms in bulk across the active ontology, "
                            + "imports closure, or all loaded ontologies: trim or collapse literal whitespace, "
                            + "standardize or strip BCP-47 language tags, and migrate annotations from one property "
                            + "to another while preserving axiom annotations. Pass preview=true to inspect the "
                            + "exact delta and committable ChangeSet without mutating.";
            case "transfer_axioms" ->
                    "Copy, move, or delete axioms selected by axiom type, referenced entities, defined entities, "
                            + "or OWL 2 profile violations between loaded workspace ontologies (or into a newly created "
                            + "ontology). Pass preview=true for a read-only dry-run (and committable ChangeSet when "
                            + "targeting existing ontologies).";
            case "merge_ontologies" ->
                    "Merge multiple already-loaded workspace ontologies into an existing target ontology or a newly "
                            + "created ontology in a single undoable step (copying axioms, optional ontology annotations, "
                            + "and external imports while optionally removing redundant imports pointing to merged "
                            + "sources). Pass preview=true for a read-only dry-run.";
            default -> throw new IllegalArgumentException("Unknown refactor tool " + name);
        };
    }

    private static void addChangeSetPreviewArgs(Map<String, Object> p) {
        p.put("preview", bool(
                "Dry-run: compute the change plan and isolated preflight gate without mutating (works in read-only mode). Default false."));
        p.put("include_impact", boundedEnum(List.of("none", "asserted"),
                "When preview=true: include asserted per-operation impact detail (default asserted)."));
        p.put("gates", Map.of("type", "array", "maxItems", 64, "items", string(1, 64),
                "description", "When preview=true without policy_path: optional preflight QC stages."));
        p.put("timeout_ms", integerWithDesc(1, 3_600_000,
                "When preview=true: preflight QC budget in milliseconds."));
        p.put("ttl_seconds", integerWithDesc(1, 3600,
                "When preview=true: ChangeSet cache TTL in seconds (default 900)."));
        p.put("policy_path", stringWithDesc(1, 4096,
                "When preview=true: optional project policy path for preflight gating."));
    }

    private static void addChangeSetOutputFields(Map<String, Object> p) {
        p.put("change_set_id", string(1, 128));
        p.put("base_revision", TemplateToolSchemas.revisionSchema());
        p.put("normalized_changes", integer(0, 10_000_000));
        p.put("include_impact", string(1, 64));
        p.put("operations", array(TemplateToolSchemas.operationSchema(), 100_000));
        p.put("summary", TemplateToolSchemas.summarySchema());
        p.put("preflight", TemplateToolSchemas.preflightSchema());
        p.put("committable_reasons", array(string(0, 1024), 1000));
        p.put("expires_at", string(1, 128));
        p.put("committable", boolType());
        p.put("requires_inconsistency_confirmation", boolType());
        p.put("satisfiability_checked", boolType());
        p.put("satisfiability_note", string(0, 4096));
        p.put("policy_loaded", boolType());
        p.put("policy_digest", nullableString(0, 128));
        p.put("preflight_contract_digest", nullableString(0, 128));
        p.put("snapshot_consistent", boolType());
        p.put("live_mutated", boolType());
        p.put("rebased_from", string(1, 128));
        p.put("resolution_verified", boolType());
    }

    private static Map<String, Object> mappingRowSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("old_iri", string(0, 4096));
        props.put("new_iri", string(0, 4096));
        props.put("label", nullableString(0, 4096));
        return Map.of("type", "object", "properties", props, "additionalProperties", false);
    }

    private static Map<String, Object> axiomSummarySchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("axiom_type", string(0, 128));
        props.put("rendering", string(0, 65536));
        return Map.of("type", "object", "properties", props, "additionalProperties", false);
    }

    private static void requireName(String name) {
        if (!NAMES.contains(name)) {
            throw new IllegalArgumentException("Unknown refactor tool " + name);
        }
    }

    private static Map<String, Object> object(Map<String, Object> properties, List<String> required) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", Collections.unmodifiableMap(new LinkedHashMap<>(properties)));
        if (!required.isEmpty()) {
            schema.put("required", List.copyOf(required));
        }
        schema.put("additionalProperties", false);
        return Collections.unmodifiableMap(schema);
    }

    private static Map<String, Object> bool(String description) {
        return Map.of("type", "boolean", "description", description);
    }

    private static Map<String, Object> boolType() {
        return Map.of("type", "boolean");
    }

    private static Map<String, Object> string(int min, int max) {
        return Map.of("type", "string", "minLength", min, "maxLength", max);
    }

    private static Map<String, Object> stringWithDesc(int min, int max, String description) {
        return Map.of("type", "string", "minLength", min, "maxLength", max, "description", description);
    }

    private static Map<String, Object> nullableString(int min, int max) {
        return Map.of("anyOf", List.of(string(min, max), Map.of("type", "null")));
    }

    private static Map<String, Object> boundedEnum(List<String> values, String description) {
        return Map.of("type", "string", "minLength", 1, "maxLength", 64,
                "enum", values, "description", description);
    }

    private static Map<String, Object> integer(int min, int max) {
        return Map.of("type", "integer", "minimum", min, "maximum", max);
    }

    private static Map<String, Object> integerWithDesc(int min, int max, String description) {
        return Map.of("type", "integer", "minimum", min, "maximum", max, "description", description);
    }

    private static Map<String, Object> array(Map<String, Object> itemSchema, int maxItems) {
        return Map.of("type", "array", "items", itemSchema, "maxItems", maxItems);
    }
}
