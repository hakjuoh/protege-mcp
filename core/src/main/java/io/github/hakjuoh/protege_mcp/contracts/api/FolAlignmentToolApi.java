package io.github.hakjuoh.protege_mcp.contracts.api;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.github.hakjuoh.protege_mcp.contracts.schema.Items;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;

/** Shared live + headless contract for First-Order Logic and CLIF alignment verification. */
public interface FolAlignmentToolApi {

    @McpTool(
            tool = BuiltInTool.VALIDATE_FOL_ALIGNMENT,
            title = "Validate FOL Alignment",
            description = "Parse and compare First-Order Logic (Unicode/ASCII infix FOL or Common "
                    + "Logic CLIF) definitions against the entity's OWL axioms, checking syntax, "
                    + "top-level connective alignment (primitive vs. defined), bound/free variables, "
                    + "predicate arities, and vocabulary coverage. Pass entity for single-entity "
                    + "validation, pass items to validate multiple explicit entities/draft formulas "
                    + "in one call, or omit both to scan FOL-annotated entities across the ontology.",
            readOnly = true,
            idempotent = true)
    ValidateFolAlignmentOutput validateFolAlignment(ValidateFolAlignmentInput input);

    record ValidateFolAlignmentInput(
            @Param(minLength = 1, maxLength = 2048,
                    description = "Target entity IRI, CURIE, or label. Omit (along with 'items') to scan FOL-annotated entities.")
            String entity,

            @JsonProperty("fol_text")
            @Param(minLength = 1, maxLength = 32768,
                    description = "Explicit FOL or CLIF formula to validate against 'entity' instead of reading an annotation.")
            String folText,

            @Param(minItems = 1, maxItems = 64,
                    description = "Explicit batch of 1-64 {entity, fol_text?, annotation_property?} entries to validate in one call "
                            + "(mutually exclusive with 'entity' and 'fol_text').")
            List<BatchItem> items,

            @JsonProperty("annotation_property")
            @Param(minLength = 1, maxLength = 2048,
                    description = "Optional annotation property IRI/name storing the FOL definition.")
            String annotationProperty,

            @JsonProperty("include_imports")
            @Param(description = "Scan-batch mode: include imported ontologies when scanning FOL-annotated entities (default false).")
            Boolean includeImports,

            @Param(min = 1, max = 500,
                    description = "Scan-batch mode: maximum number of entities to validate (default 50, max 500).")
            Integer limit) {
    }

    record BatchItem(
            @Param(required = true, minLength = 1, maxLength = 2048,
                    description = "Target entity IRI, CURIE, or label.")
            String entity,

            @JsonProperty("fol_text")
            @Param(minLength = 1, maxLength = 32768,
                    description = "Optional explicit FOL or CLIF draft formula to validate against this entity instead of reading an annotation.")
            String folText,

            @JsonProperty("annotation_property")
            @Param(minLength = 1, maxLength = 2048,
                    description = "Optional annotation property IRI/name override for this entity.")
            String annotationProperty) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ValidateFolAlignmentOutput(
            @Param(minLength = 1, maxLength = 32, description = "Execution mode: single, explicit_batch, or batch.")
            String mode,
            @Param(minLength = 1, maxLength = 32, description = "Overall alignment status.")
            String status,
            @JsonProperty("review_required")
            @Param(description = "True when semantic review is required.")
            Boolean reviewRequired,
            @JsonProperty("entity_iri")
            @Param(minLength = 1, maxLength = 4096, description = "Validated entity IRI in single mode.")
            String entityIri,
            @JsonProperty("entity_label")
            @Param(nullable = true, minLength = 0, maxLength = 4096, description = "Preferred entity label, or null.")
            String entityLabel,
            @JsonProperty("annotation_property")
            @Param(nullable = true, minLength = 0, maxLength = 4096, description = "Annotation property IRI supplying the formula, or null.")
            String annotationProperty,
            @JsonProperty("fol_text")
            @Param(minLength = 0, maxLength = 32768, description = "Evaluated FOL or CLIF formula text.")
            String folText,
            @Param(minLength = 1, maxLength = 32, description = "Detected formula dialect (e.g. infix_fol or clif).")
            String dialect,
            @JsonProperty("syntax_valid")
            @Param(description = "True when the formula parsed without syntax errors.")
            Boolean syntaxValid,
            @JsonProperty("syntax_errors")
            @Param(maxItems = 100, description = "Parser syntax diagnostics, if any.")
            @Items(minLength = 0, maxLength = 2048)
            List<String> syntaxErrors,
            @JsonProperty("top_level_connective")
            @Param(minLength = 1, maxLength = 64, description = "Detected top-level logical connective (e.g. biconditional, implication).")
            String topLevelConnective,
            @Param(maxItems = 32, description = "Quantifiers used in the formula.")
            @Items(minLength = 1, maxLength = 16)
            List<String> quantifiers,
            @JsonProperty("free_variables")
            @Param(maxItems = 128, description = "Unbound variables found in the formula.")
            @Items(minLength = 1, maxLength = 256)
            List<String> freeVariables,
            @JsonProperty("uses_equality")
            @Param(description = "True when the formula contains equality atoms.")
            Boolean usesEquality,
            @JsonProperty("owl_is_primitive")
            @Param(description = "True when the OWL entity has no EquivalentClasses/EquivalentProperties definition.")
            Boolean owlIsPrimitive,
            @JsonProperty("incoming_referencing_axiom_count")
            @Param(min = 0, max = 10000000, description = "Count of axioms referencing this entity.")
            Integer incomingReferencingAxiomCount,
            @JsonProperty("owl_fol_reference")
            @Param(maxItems = 1000, description = "Reference FOL renderings derived from the entity's OWL axioms.")
            @Items(minLength = 0, maxLength = 32768)
            List<String> owlFolReference,
            @JsonProperty("owl_referenced_entities")
            @Param(maxItems = 500, description = "Entities referenced by the target entity's OWL axioms.")
            List<EntityRef> owlReferencedEntities,
            @Param(maxItems = 500, description = "Predicates extracted from the FOL formula with ontology resolution.")
            List<PredicateRow> predicates,
            @JsonProperty("matched_entities")
            @Param(maxItems = 500, description = "Ontology entities matched by formula predicates.")
            List<EntityRef> matchedEntities,
            @JsonProperty("unresolved_predicates")
            @Param(maxItems = 500, description = "Formula predicates not resolved to any ontology entity.")
            List<UnresolvedPredicate> unresolvedPredicates,
            @JsonProperty("owl_entities_missing_from_fol")
            @Param(maxItems = 500, description = "Entities in OWL axioms absent from the FOL formula.")
            List<EntityRef> owlEntitiesMissingFromFol,
            @JsonProperty("higher_arity_predicates")
            @Param(maxItems = 500, description = "Predicates of arity >= 3 beyond binary OWL expressivity.")
            List<UnresolvedPredicate> higherArityPredicates,
            @JsonProperty("owl_expressibility")
            @Param(minLength = 1, maxLength = 32, description = "Classification of whether the formula is OWL-expressible.")
            String owlExpressibility,
            @JsonProperty("translated_owl_axioms")
            @Param(maxItems = 1000, description = "OWL axioms translated from the FOL formula when expressible.")
            @Items(minLength = 0, maxLength = 32768)
            List<String> translatedOwlAxioms,
            @JsonProperty("beyond_owl_reasons")
            @Param(maxItems = 100, description = "Reasons why the formula exceeds OWL 2 DL expressivity.")
            @Items(minLength = 0, maxLength = 2048)
            List<String> beyondOwlReasons,
            @JsonProperty("formal_verification")
            @Param(description = "Isolated reasoner bidirectional entailment check between OWL and translated FOL.")
            FormalVerification formalVerification,
            @JsonProperty("connective_alignment")
            @Param(minLength = 1, maxLength = 32, description = "Alignment verdict between FOL connective and OWL primitive/defined status.")
            String connectiveAlignment,
            @JsonProperty("annotation_count")
            @Param(min = 1, max = 10000, description = "Number of FOL annotations found on the entity.")
            Integer annotationCount,
            @JsonProperty("additional_fol_annotations")
            @Param(maxItems = 100, description = "Validation results for additional FOL annotations on the same entity.")
            List<FolItem> additionalFolAnnotations,
            @JsonProperty("checked_count")
            @Param(min = 0, max = 10000, description = "Batch mode: number of entities checked.")
            Integer checkedCount,
            @JsonProperty("aligned_count")
            @Param(min = 0, max = 10000, description = "Batch mode: number of aligned items.")
            Integer alignedCount,
            @JsonProperty("mismatch_count")
            @Param(min = 0, max = 10000, description = "Batch mode: number of mismatched items.")
            Integer mismatchCount,
            @JsonProperty("syntax_error_count")
            @Param(min = 0, max = 10000, description = "Batch mode: number of items with syntax errors.")
            Integer syntaxErrorCount,
            @JsonProperty("needs_review_count")
            @Param(min = 0, max = 10000, description = "Batch mode: number of items requiring review.")
            Integer needsReviewCount,
            @Param(description = "True when batch results were truncated at 'limit'.")
            Boolean truncated,
            @JsonProperty("coverage_summary")
            @Param(description = "Batch mode: FOL annotation coverage summary across owned entities.")
            CoverageSummary coverageSummary,
            @Param(maxItems = 500, description = "Batch mode: per-entity FOL alignment results.")
            List<FolItem> items) {
    }

    record EntityRef(
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Full entity IRI.")
            String iri,
            @JsonProperty("entity_type")
            @Param(required = true, minLength = 1, maxLength = 64, description = "OWL entity type wire name.")
            String entityType,
            @Param(nullable = true, minLength = 0, maxLength = 4096, description = "Preferred rdfs:label, or null.")
            String label) {
    }

    record CoverageSummary(
            @JsonProperty("total_owned_entities")
            @Param(required = true, min = 0, max = 10000000, description = "Total owned entities inspected.")
            int totalOwnedEntities,
            @JsonProperty("annotated_entity_count")
            @Param(required = true, min = 0, max = 10000000, description = "Owned entities carrying at least one FOL annotation.")
            int annotatedEntityCount,
            @JsonProperty("unannotated_entity_count")
            @Param(required = true, min = 0, max = 10000000, description = "Owned entities lacking FOL annotations.")
            int unannotatedEntityCount,
            @JsonProperty("fol_annotation_count")
            @Param(required = true, min = 0, max = 10000000, description = "Total FOL annotations discovered.")
            int folAnnotationCount,
            @JsonProperty("coverage_ratio")
            @Param(required = true, minNumber = 0.0, maxNumber = 1.0, description = "Fraction of owned entities with FOL annotations (0.0-1.0).")
            double coverageRatio) {
    }

    record PredicateRow(
            @Param(required = true, minLength = 1, maxLength = 2048, description = "Predicate symbol appearing in the formula.")
            String name,
            @Param(required = true, min = 0, max = 64, description = "Predicate arity.")
            int arity,
            @JsonProperty("resolved_iri")
            @Param(nullable = true, minLength = 0, maxLength = 4096, description = "Resolved ontology entity IRI, or null.")
            String resolvedIri,
            @JsonProperty("resolved_entity_type")
            @Param(nullable = true, minLength = 0, maxLength = 64, description = "Resolved OWL entity type, or null.")
            String resolvedEntityType,
            @JsonProperty("resolved_label")
            @Param(nullable = true, minLength = 0, maxLength = 4096, description = "Resolved entity label, or null.")
            String resolvedLabel) {
    }

    record FormalVerification(
            @Param(required = true, minLength = 1, maxLength = 64, description = "Verification method used.")
            String method,
            @Param(required = true, minLength = 1, maxLength = 64, description = "Formal verification verdict.")
            String verdict,
            @JsonInclude(JsonInclude.Include.NON_NULL)
            @JsonProperty("owl_entails_fol")
            @Param(description = "True when existing OWL axioms entail the translated FOL axioms.")
            Boolean owlEntailsFol,
            @JsonInclude(JsonInclude.Include.NON_NULL)
            @JsonProperty("fol_entails_owl")
            @Param(description = "True when the translated FOL axioms entail the existing OWL axioms.")
            Boolean folEntailsOwl) {
    }

    record UnresolvedPredicate(
            @Param(required = true, minLength = 1, maxLength = 2048, description = "Predicate symbol name.")
            String name,
            @Param(required = true, min = 0, max = 64, description = "Predicate arity.")
            int arity) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record FolItem(
            @JsonProperty("entity_iri")
            @Param(minLength = 1, maxLength = 4096, description = "Target entity IRI.")
            String entityIri,
            @JsonProperty("entity_label")
            @Param(nullable = true, minLength = 0, maxLength = 4096, description = "Preferred entity label, or null.")
            String entityLabel,
            @JsonProperty("annotation_property")
            @Param(nullable = true, minLength = 0, maxLength = 4096, description = "Annotation property IRI, or null.")
            String annotationProperty,
            @JsonProperty("fol_text")
            @Param(minLength = 0, maxLength = 32768, description = "Evaluated FOL or CLIF formula text.")
            String folText,
            @Param(minLength = 1, maxLength = 32, description = "Detected formula dialect.")
            String dialect,
            @JsonProperty("syntax_valid")
            @Param(description = "True when the formula parsed without syntax errors.")
            Boolean syntaxValid,
            @JsonProperty("syntax_errors")
            @Param(maxItems = 100, description = "Parser syntax diagnostics.")
            @Items(minLength = 0, maxLength = 2048)
            List<String> syntaxErrors,
            @JsonProperty("top_level_connective")
            @Param(minLength = 1, maxLength = 64, description = "Detected top-level logical connective.")
            String topLevelConnective,
            @Param(maxItems = 32, description = "Quantifiers used in the formula.")
            @Items(minLength = 1, maxLength = 16)
            List<String> quantifiers,
            @JsonProperty("free_variables")
            @Param(maxItems = 128, description = "Unbound variables found in the formula.")
            @Items(minLength = 1, maxLength = 256)
            List<String> freeVariables,
            @JsonProperty("uses_equality")
            @Param(description = "True when equality atoms appear in the formula.")
            Boolean usesEquality,
            @JsonProperty("owl_is_primitive")
            @Param(description = "True when the OWL entity is primitive.")
            Boolean owlIsPrimitive,
            @JsonProperty("incoming_referencing_axiom_count")
            @Param(min = 0, max = 10000000, description = "Count of axioms referencing this entity.")
            Integer incomingReferencingAxiomCount,
            @JsonProperty("owl_fol_reference")
            @Param(maxItems = 1000, description = "Reference FOL renderings from OWL axioms.")
            @Items(minLength = 0, maxLength = 32768)
            List<String> owlFolReference,
            @JsonProperty("owl_referenced_entities")
            @Param(maxItems = 500, description = "Entities referenced by the entity's OWL axioms.")
            List<EntityRef> owlReferencedEntities,
            @Param(maxItems = 500, description = "Extracted formula predicates.")
            List<PredicateRow> predicates,
            @JsonProperty("matched_entities")
            @Param(maxItems = 500, description = "Ontology entities matched by predicates.")
            List<EntityRef> matchedEntities,
            @JsonProperty("unresolved_predicates")
            @Param(maxItems = 500, description = "Predicates not resolved to ontology entities.")
            List<UnresolvedPredicate> unresolvedPredicates,
            @JsonProperty("owl_entities_missing_from_fol")
            @Param(maxItems = 500, description = "OWL-referenced entities missing from the FOL formula.")
            List<EntityRef> owlEntitiesMissingFromFol,
            @JsonProperty("higher_arity_predicates")
            @Param(maxItems = 500, description = "Predicates of arity >= 3.")
            List<UnresolvedPredicate> higherArityPredicates,
            @JsonProperty("owl_expressibility")
            @Param(minLength = 1, maxLength = 32, description = "OWL expressibility classification.")
            String owlExpressibility,
            @JsonProperty("translated_owl_axioms")
            @Param(maxItems = 1000, description = "Translated OWL axioms.")
            @Items(minLength = 0, maxLength = 32768)
            List<String> translatedOwlAxioms,
            @JsonProperty("beyond_owl_reasons")
            @Param(maxItems = 100, description = "Reasons exceeding OWL 2 DL expressivity.")
            @Items(minLength = 0, maxLength = 2048)
            List<String> beyondOwlReasons,
            @JsonProperty("formal_verification")
            @Param(description = "Isolated reasoner bidirectional entailment verdict.")
            FormalVerification formalVerification,
            @JsonProperty("connective_alignment")
            @Param(minLength = 1, maxLength = 32, description = "Connective alignment verdict.")
            String connectiveAlignment,
            @Param(minLength = 1, maxLength = 32, description = "Item alignment status.")
            String status,
            @JsonProperty("review_required")
            @Param(description = "True when semantic review is required.")
            Boolean reviewRequired,
            @Param(description = "True when item lists were bounded/truncated.")
            Boolean truncated) {
    }
}
