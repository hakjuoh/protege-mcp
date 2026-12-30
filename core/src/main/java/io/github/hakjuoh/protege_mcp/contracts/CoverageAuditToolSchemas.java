package io.github.hakjuoh.protege_mcp.contracts;

import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.arrayWithDesc;

import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.array;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.bool;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.boolType;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.boundedEnum;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.entityRef;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.integer;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.integerWithDesc;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.nullableString;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.object;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.string;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.stringWithDesc;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Strict input/output JSON Schemas for requirements and verification coverage auditing. */
public final class CoverageAuditToolSchemas {

    public static final Set<String> NAMES = Set.of("analyze_cq_coverage");

    private CoverageAuditToolSchemas() {
    }

    public static String description(String name) {
        requireName(name);
        return "Compute a bounded traceability and TBox axiom coverage audit across the owned TBox "
                + "signature (classes, object properties, and data properties) and owned logical "
                + "TBox/RBox axioms versus competency questions, SHACL shapes, positive test suites, "
                + "and negative conflict suites. Surfaces uncovered classes and properties, untested "
                + "defined classes and negative constraints, draft competency questions, and orphaned "
                + "related_entities.";
    }

    public static Map<String, Object> input(String name) {
        requireName(name);
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("include_imports", bool(
                "Include imported ontologies when collecting owned TBox entities (default false)."));
        p.put("entity_type", boundedEnum(
                List.of("all", "class", "object_property", "data_property"),
                "Filter matrix rows by entity type (default all)."));
        p.put("only_uncovered", bool(
                "When true, return only uncovered entities in entity_matrix (default false)."));
        p.put("shacl_paths", arrayWithDesc(string(1, 4096), 64,
                "Optional project-relative SHACL shape file paths or glob patterns to include in coverage scanning."));
        p.put("policy_path", stringWithDesc(1, 4096,
                "Optional project policy path for locating SHACL shapes, test suites, and conflict suites."));
        p.put("limit", integerWithDesc(1, 500,
                "Maximum entity_matrix rows to return per page (default 100, max 500)."));
        p.put("offset", integerWithDesc(0, 100_000,
                "Zero-based pagination offset for entity_matrix (default 0)."));
        return object(p, List.of());
    }

    public static Map<String, Object> output(String name) {
        requireName(name);
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("summary", summarySchema());
        p.put("axiom_coverage", axiomCoverageSchema());
        p.put("entity_matrix", array(matrixRowSchema(), 500));
        p.put("total_matching_entities", integer(0, 100_000));
        p.put("offset", integer(0, 100_000));
        p.put("limit", integer(1, 500));
        p.put("truncated", boolType());
        p.put("uncovered_classes", array(entityRef(), 200));
        p.put("uncovered_classes_truncated", boolType());
        p.put("uncovered_properties", array(entityRef(), 200));
        p.put("uncovered_properties_truncated", boolType());
        p.put("draft_cqs", array(draftCqSchema(), 200));
        p.put("orphaned_related_entities", array(orphanedRefSchema(), 200));
        p.put("review_required", boolType());
        return object(p, List.of(
                "summary", "axiom_coverage", "entity_matrix", "total_matching_entities", "offset", "limit",
                "truncated", "uncovered_classes", "uncovered_properties",
                "draft_cqs", "orphaned_related_entities", "review_required"));
    }

    private static Map<String, Object> summarySchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("total_classes", integer(0, 100_000));
        props.put("total_object_properties", integer(0, 100_000));
        props.put("total_data_properties", integer(0, 100_000));
        props.put("covered_classes", integer(0, 100_000));
        props.put("covered_properties", integer(0, 100_000));
        props.put("cq_covered_classes", integer(0, 100_000));
        props.put("shacl_covered_classes", integer(0, 100_000));
        props.put("test_suite_covered_classes", integer(0, 100_000));
        props.put("conflict_suite_covered_classes", integer(0, 100_000));
        props.put("class_coverage_ratio", Map.of("type", "number", "minimum", 0.0, "maximum", 1.0));
        props.put("property_coverage_ratio", Map.of("type", "number", "minimum", 0.0, "maximum", 1.0));
        props.put("total_cqs", integer(0, 100_000));
        props.put("active_cqs", integer(0, 100_000));
        props.put("draft_cq_count", integer(0, 100_000));
        props.put("shacl_files_scanned", integer(0, 1000));
        props.put("test_suites_scanned", integer(0, 1000));
        props.put("conflict_suites_scanned", integer(0, 1000));
        props.put("orphaned_related_entity_count", integer(0, 100_000));
        props.put("total_tbox_axioms", integer(0, 1_000_000));
        props.put("covered_tbox_axioms", integer(0, 1_000_000));
        props.put("tbox_axiom_coverage_ratio", Map.of("type", "number", "minimum", 0.0, "maximum", 1.0));
        props.put("defined_class_axioms_total", integer(0, 1_000_000));
        props.put("defined_class_axioms_covered", integer(0, 1_000_000));
        props.put("negative_constraint_axioms_total", integer(0, 1_000_000));
        props.put("negative_constraint_axioms_covered", integer(0, 1_000_000));
        props.put("schema_axioms_total", integer(0, 1_000_000));
        props.put("schema_axioms_covered", integer(0, 1_000_000));
        return object(props, List.of(
                "total_classes", "total_object_properties", "total_data_properties",
                "covered_classes", "covered_properties", "class_coverage_ratio",
                "property_coverage_ratio", "total_cqs", "active_cqs", "draft_cq_count",
                "total_tbox_axioms", "covered_tbox_axioms", "tbox_axiom_coverage_ratio",
                "defined_class_axioms_total", "defined_class_axioms_covered",
                "negative_constraint_axioms_total", "negative_constraint_axioms_covered",
                "schema_axioms_total", "schema_axioms_covered"));
    }

    private static Map<String, Object> axiomCoverageSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("by_axiom_type", array(axiomTypeCoverageSchema(), 100));
        props.put("untested_defined_classes", array(axiomGapSchema(), 200));
        props.put("untested_defined_classes_truncated", boolType());
        props.put("untested_negative_constraints", array(axiomGapSchema(), 200));
        props.put("untested_negative_constraints_truncated", boolType());
        return object(props, List.of(
                "by_axiom_type", "untested_defined_classes", "untested_negative_constraints"));
    }

    private static Map<String, Object> axiomTypeCoverageSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("axiom_type", string(1, 128));
        props.put("total", integer(0, 1_000_000));
        props.put("covered", integer(0, 1_000_000));
        props.put("coverage_ratio", Map.of("type", "number", "minimum", 0.0, "maximum", 1.0));
        return object(props, List.of("axiom_type", "total", "covered", "coverage_ratio"));
    }

    private static Map<String, Object> axiomGapSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("axiom_type", string(1, 128));
        props.put("manchester", string(1, 4096));
        props.put("entities", array(entityRef(), 32));
        return object(props, List.of("axiom_type", "manchester", "entities"));
    }

    private static Map<String, Object> matrixRowSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("iri", string(1, 4096));
        props.put("entity_type", string(1, 64));
        props.put("label", nullableString(0, 4096));
        props.put("covered", boolType());
        props.put("covered_by_cqs", array(string(1, 256), 500));
        props.put("covered_by_shacl", array(string(1, 512), 500));
        props.put("covered_by_test_suites", array(string(1, 256), 500));
        props.put("covered_by_conflict_suites", array(string(1, 256), 500));
        return object(props, List.of(
                "iri", "entity_type", "covered",
                "covered_by_cqs", "covered_by_shacl",
                "covered_by_test_suites", "covered_by_conflict_suites"));
    }

    private static Map<String, Object> draftCqSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("id", string(1, 256));
        props.put("status", string(1, 64));
        props.put("text", nullableString(0, 4096));
        return object(props, List.of("id", "status"));
    }

    private static Map<String, Object> orphanedRefSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("cq_id", string(1, 256));
        props.put("reference", string(1, 4096));
        return object(props, List.of("cq_id", "reference"));
    }

    private static void requireName(String name) {
        if (!NAMES.contains(name)) {
            throw new IllegalArgumentException("Unknown coverage audit tool: " + name);
        }
    }
}
