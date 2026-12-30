package io.github.hakjuoh.protege_mcp.contracts;

import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.array;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.bool;
import static io.github.hakjuoh.protege_mcp.contracts.JsonSchemaBuilders.boolType;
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

/** Strict input/output JSON Schemas for First-Order Logic and CLIF alignment verification tools. */
public final class FolAlignmentToolSchemas {

    public static final Set<String> NAMES = Set.of("validate_fol_alignment");

    private FolAlignmentToolSchemas() {
    }

    public static String description(String name) {
        requireName(name);
        return "Parse and compare First-Order Logic (Unicode/ASCII infix FOL or Common Logic CLIF) "
                + "definitions against the entity's OWL axioms, checking syntax, top-level "
                + "connective alignment (primitive vs. defined), bound/free variables, "
                + "predicate arities, and vocabulary coverage. Pass entity for single-entity "
                + "validation, pass items to validate multiple explicit entities/draft formulas in "
                + "one call, or omit both to scan FOL-annotated entities across the ontology.";
    }

    public static Map<String, Object> input(String name) {
        requireName(name);
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("entity", stringWithDesc(1, 2048,
                "Target entity IRI, CURIE, or label. Omit (along with 'items') to scan FOL-annotated entities."));
        p.put("fol_text", stringWithDesc(1, 32768,
                "Explicit FOL or CLIF formula to validate against 'entity' instead of reading an annotation."));
        Map<String, Object> itemsSchema = new LinkedHashMap<>(array(batchItemInputSchema(), 64));
        itemsSchema.put("minItems", 1);
        itemsSchema.put("description",
                "Explicit batch of 1-64 {entity, fol_text?, annotation_property?} entries to validate in one call "
                        + "(mutually exclusive with 'entity' and 'fol_text').");
        p.put("items", itemsSchema);
        p.put("annotation_property", stringWithDesc(1, 2048,
                "Optional annotation property IRI/name storing the FOL definition."));
        p.put("include_imports", bool(
                "Scan-batch mode: include imported ontologies when scanning FOL-annotated entities (default false)."));
        p.put("limit", integerWithDesc(1, 500,
                "Scan-batch mode: maximum number of entities to validate (default 50, max 500)."));
        return object(p, List.of());
    }

    private static Map<String, Object> batchItemInputSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("entity", stringWithDesc(1, 2048,
                "Target entity IRI, CURIE, or label."));
        props.put("fol_text", stringWithDesc(1, 32768,
                "Optional explicit FOL or CLIF draft formula to validate against this entity instead of reading an annotation."));
        props.put("annotation_property", stringWithDesc(1, 2048,
                "Optional annotation property IRI/name override for this entity."));
        return object(props, List.of("entity"));
    }

    public static Map<String, Object> output(String name) {
        requireName(name);
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("mode", string(1, 32));
        p.put("entity_iri", string(1, 4096));
        p.put("entity_label", nullableString(0, 4096));
        p.put("annotation_property", nullableString(0, 4096));
        p.put("fol_text", string(0, 32768));
        p.put("dialect", string(1, 32));
        p.put("syntax_valid", boolType());
        p.put("syntax_errors", array(string(0, 2048), 100));
        p.put("top_level_connective", string(1, 64));
        p.put("quantifiers", array(string(1, 16), 32));
        p.put("free_variables", array(string(1, 256), 128));
        p.put("uses_equality", boolType());
        p.put("owl_is_primitive", boolType());
        p.put("incoming_referencing_axiom_count", integer(0, 10000000));
        p.put("owl_fol_reference", array(string(0, 32768), 1000));
        p.put("owl_referenced_entities", array(entityRef(), 500));
        p.put("predicates", array(predicateRowSchema(), 500));
        p.put("matched_entities", array(entityRef(), 500));
        p.put("unresolved_predicates", array(unresolvedPredSchema(), 500));
        p.put("owl_entities_missing_from_fol", array(entityRef(), 500));
        p.put("higher_arity_predicates", array(unresolvedPredSchema(), 500));
        p.put("owl_expressibility", string(1, 32));
        p.put("translated_owl_axioms", array(string(0, 32768), 1000));
        p.put("beyond_owl_reasons", array(string(0, 2048), 100));
        p.put("formal_verification", formalVerificationSchema());
        p.put("connective_alignment", string(1, 32));
        p.put("status", string(1, 32));
        p.put("review_required", boolType());
        p.put("annotation_count", integer(1, 10000));
        p.put("additional_fol_annotations", array(folItemSchema(), 100));
        p.put("checked_count", integer(0, 10000));
        p.put("aligned_count", integer(0, 10000));
        p.put("mismatch_count", integer(0, 10000));
        p.put("syntax_error_count", integer(0, 10000));
        p.put("needs_review_count", integer(0, 10000));
        p.put("truncated", boolType());
        p.put("coverage_summary", coverageSummarySchema());
        p.put("items", array(folItemSchema(), 500));
        return object(p, List.of());
    }

    private static Map<String, Object> coverageSummarySchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("total_owned_entities", integer(0, 10000000));
        props.put("annotated_entity_count", integer(0, 10000000));
        props.put("unannotated_entity_count", integer(0, 10000000));
        props.put("fol_annotation_count", integer(0, 10000000));
        props.put("coverage_ratio", Map.of("type", "number", "minimum", 0.0, "maximum", 1.0));
        return object(props, List.of(
                "total_owned_entities", "annotated_entity_count",
                "unannotated_entity_count", "fol_annotation_count", "coverage_ratio"));
    }

    private static Map<String, Object> predicateRowSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("name", string(1, 2048));
        props.put("arity", integer(0, 64));
        props.put("resolved_iri", nullableString(0, 4096));
        props.put("resolved_entity_type", nullableString(0, 64));
        props.put("resolved_label", nullableString(0, 4096));
        return object(props, List.of("name", "arity"));
    }

    private static Map<String, Object> formalVerificationSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("method", string(1, 64));
        props.put("verdict", string(1, 64));
        props.put("owl_entails_fol", boolType());
        props.put("fol_entails_owl", boolType());
        return object(props, List.of("method", "verdict"));
    }

    private static Map<String, Object> unresolvedPredSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("name", string(1, 2048));
        props.put("arity", integer(0, 64));
        return object(props, List.of("name", "arity"));
    }

    private static Map<String, Object> folItemSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("entity_iri", string(1, 4096));
        props.put("entity_label", nullableString(0, 4096));
        props.put("annotation_property", nullableString(0, 4096));
        props.put("fol_text", string(0, 32768));
        props.put("dialect", string(1, 32));
        props.put("syntax_valid", boolType());
        props.put("syntax_errors", array(string(0, 2048), 100));
        props.put("top_level_connective", string(1, 64));
        props.put("quantifiers", array(string(1, 16), 32));
        props.put("free_variables", array(string(1, 256), 128));
        props.put("uses_equality", boolType());
        props.put("owl_is_primitive", boolType());
        props.put("incoming_referencing_axiom_count", integer(0, 10000000));
        props.put("owl_fol_reference", array(string(0, 32768), 1000));
        props.put("owl_referenced_entities", array(entityRef(), 500));
        props.put("predicates", array(predicateRowSchema(), 500));
        props.put("matched_entities", array(entityRef(), 500));
        props.put("unresolved_predicates", array(unresolvedPredSchema(), 500));
        props.put("owl_entities_missing_from_fol", array(entityRef(), 500));
        props.put("higher_arity_predicates", array(unresolvedPredSchema(), 500));
        props.put("owl_expressibility", string(1, 32));
        props.put("translated_owl_axioms", array(string(0, 32768), 1000));
        props.put("beyond_owl_reasons", array(string(0, 2048), 100));
        props.put("formal_verification", formalVerificationSchema());
        props.put("connective_alignment", string(1, 32));
        props.put("status", string(1, 32));
        props.put("review_required", boolType());
        props.put("truncated", boolType());
        return object(props, List.of());
    }

    private static void requireName(String name) {
        if (!NAMES.contains(name)) {
            throw new IllegalArgumentException("Unknown FOL alignment tool: " + name);
        }
    }
}
