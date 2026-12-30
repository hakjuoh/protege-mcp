package io.github.hakjuoh.protege_mcp.contracts.api;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.github.hakjuoh.protege_mcp.contracts.schema.Items;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;

/** Shared live + headless contract for isolated missing-inference abduction diagnostics. */
public interface MissingInferenceToolApi {

    @McpTool(
            tool = BuiltInTool.DIAGNOSE_MISSING_INFERENCE,
            title = "Diagnose Missing Inference",
            description = "Run isolated what-if abduction and counter-model checks against the "
                    + "configured reasoner when an expected axiom is not entailed. Reports whether "
                    + "a counter-model exists, static structural gaps, and bounded minimal candidate "
                    + "axiom repairs tested in isolated ontology copies without mutating the workspace.",
            readOnly = true,
            idempotent = true)
    DiagnoseMissingInferenceOutput diagnoseMissingInference(DiagnoseMissingInferenceInput input);

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record DiagnoseMissingInferenceInput(
            @JsonProperty("axiom_type")
            @Param(required = true, minLength = 1, maxLength = 64,
                    enumValues = {"subclass_of", "equivalent_classes", "disjoint_classes",
                            "class_assertion", "object_property_assertion", "data_property_assertion"},
                    description = "Structured axiom type to diagnose.")
            String axiomType,

            @Param(minLength = 1, maxLength = 4096, description = "Subject class expression for subclass_of.")
            String sub,

            @JsonProperty("super")
            @Param(minLength = 1, maxLength = 4096, description = "Superclass expression for subclass_of.")
            String superClass,

            @Param(maxItems = 64, description = "Class expressions for equivalent_classes or disjoint_classes target axioms.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> classes,

            @JsonProperty("class")
            @Param(minLength = 1, maxLength = 4096, description = "Class expression for class_assertion.")
            String targetClass,

            @Param(minLength = 1, maxLength = 2048, description = "Individual IRI/name for class_assertion.")
            String individual,

            @Param(minLength = 1, maxLength = 2048, description = "Property IRI/name for property assertions.")
            String property,

            @Param(minLength = 1, maxLength = 2048, description = "Subject individual IRI/name.")
            String subject,

            @Param(minLength = 1, maxLength = 2048, description = "Object individual IRI/name.")
            String object,

            @Param(minLength = 0, maxLength = 4096, description = "Literal value for data_property_assertion.")
            String value,

            @Param(minLength = 1, maxLength = 2048, description = "Optional datatype IRI/name.")
            String datatype,

            @Param(minLength = 1, maxLength = 64, description = "Optional BCP-47 language tag.")
            String lang,

            @JsonProperty("max_candidates")
            @Param(min = 1, max = 15,
                    description = "Maximum candidate repairs to test in isolated reasoners (default 6, max 15).")
            Integer maxCandidates,

            @JsonProperty("timeout_ms")
            @Param(min = 100, max = 300_000,
                    description = "Isolated abduction budget in milliseconds (default 60000).")
            Integer timeoutMs) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record DiagnoseMissingInferenceOutput(
            @JsonProperty("target_axiom")
            @Param(minLength = 0, maxLength = 65536, description = "Manchester rendering of the diagnosed target axiom.")
            String targetAxiom,
            @JsonProperty("target_axiom_type")
            @Param(minLength = 1, maxLength = 128, description = "OWL axiom type of the target axiom.")
            String targetAxiomType,
            @Param(description = "True when the target axiom is already entailed.")
            Boolean entailed,
            @JsonProperty("baseline_consistent")
            @Param(description = "True when the baseline ontology closure is consistent.")
            Boolean baselineConsistent,
            @JsonProperty("counter_model_exists")
            @Param(description = "True when a counter-model witness satisfies the negated target.")
            Boolean counterModelExists,
            @JsonProperty("counter_model_witness")
            @Param(description = "Constructive counter-model witness showing why the entailment fails.")
            CounterModelWitness counterModelWitness,
            @JsonProperty("static_diagnosis")
            @Param(description = "Static OWL structural gap diagnosis (OWA blockers, missing conjuncts, property gaps).")
            StaticDiagnosis staticDiagnosis,
            @JsonProperty("abduction_candidates")
            @Param(maxItems = 32, description = "Candidate axiom additions tested in isolated reasoners.")
            List<AbductionCandidate> abductionCandidates,
            @JsonProperty("tested_candidates")
            @Param(min = 0, max = 100, description = "Number of abduction candidates tested.")
            Integer testedCandidates,
            @Param(description = "True when candidate search was bounded/truncated.")
            Boolean truncated,
            @JsonProperty("timed_out")
            @Param(description = "True when isolated abduction exceeded timeout_ms.")
            Boolean timedOut,
            @JsonProperty("review_required")
            @Param(description = "True when candidate repairs require semantic review.")
            Boolean reviewRequired) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record CounterModelWitness(
            @JsonProperty("witness_kind")
            @Param(required = true, minLength = 1, maxLength = 64, description = "Kind of counter-model witness.")
            String witnessKind,
            @JsonProperty("failing_direction")
            @Param(minLength = 1, maxLength = 32, description = "Failing implication direction for equivalence targets.")
            String failingDirection,
            @Param(minLength = 1, maxLength = 4096, description = "Witness individual IRI.")
            String individual,
            @JsonProperty("witness_condition")
            @Param(minLength = 0, maxLength = 65536, description = "Manchester condition satisfied by the witness.")
            String witnessCondition,
            @JsonProperty("negated_target")
            @Param(minLength = 0, maxLength = 65536, description = "Manchester rendering of the negated target.")
            String negatedTarget,
            @JsonProperty("entailed_types")
            @Param(required = true, maxItems = 50, description = "Named classes entailed for the witness individual.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> entailedTypes) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record StaticDiagnosis(
            @Param(description = "True when static diagnosis completed.")
            Boolean diagnosed,
            @JsonProperty("review_required")
            @Param(description = "True when findings require semantic review.")
            Boolean reviewRequired,
            @JsonProperty("target_axiom_type")
            @Param(minLength = 1, maxLength = 128, description = "OWL axiom type analyzed.")
            String targetAxiomType,
            @JsonProperty("nearest_common_ancestors")
            @Param(maxItems = 200, description = "Nearest common asserted/inferred ancestor classes.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> nearestCommonAncestors,
            @JsonProperty("nearest_common_ancestors_truncated")
            @Param(description = "True when nearest_common_ancestors was truncated.")
            Boolean nearestCommonAncestorsTruncated,
            @JsonProperty("lacks_equivalent_definition")
            @Param(description = "True when the target class lacks an EquivalentClasses definition.")
            Boolean lacksEquivalentDefinition,
            @JsonProperty("owa_blockers")
            @Param(maxItems = 100, description = "Open-World Assumption constructs blocking the expected inference.")
            List<OwaBlocker> owaBlockers,
            @JsonProperty("owa_blockers_truncated")
            @Param(description = "True when owa_blockers was truncated.")
            Boolean owaBlockersTruncated,
            @JsonProperty("missing_conjuncts")
            @Param(maxItems = 100, description = "Required conjuncts of a defined target class not entailed for the subject.")
            List<MissingConjunct> missingConjuncts,
            @JsonProperty("missing_conjuncts_truncated")
            @Param(description = "True when missing_conjuncts was truncated.")
            Boolean missingConjunctsTruncated,
            @JsonProperty("property_gaps")
            @Param(maxItems = 100, description = "Missing property hierarchy or characteristic links.")
            List<PropertyGap> propertyGaps,
            @JsonProperty("property_gaps_truncated")
            @Param(description = "True when property_gaps was truncated.")
            Boolean propertyGapsTruncated,
            @JsonProperty("missing_superclass_conditions")
            @Param(maxItems = 100, description = "Missing superclass conditions needed to trigger subsumption.")
            @Items(minLength = 0, maxLength = 65536)
            List<String> missingSuperclassConditions,
            @JsonProperty("missing_superclass_conditions_truncated")
            @Param(description = "True when missing_superclass_conditions was truncated.")
            Boolean missingSuperclassConditionsTruncated) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record OwaBlocker(
            @Param(minLength = 1, maxLength = 128, description = "OWL construct causing OWA blocking.")
            String construct,
            @Param(minLength = 0, maxLength = 65536, description = "Manchester rendering of the blocking expression.")
            String manchester,
            @JsonProperty("owa_effect")
            @Param(minLength = 1, maxLength = 128, description = "Effect under Open-World semantics.")
            String owaEffect) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record MissingConjunct(
            @Param(minLength = 0, maxLength = 65536, description = "Manchester rendering of the unsatisfied conjunct.")
            String manchester,
            @JsonProperty("semi_formal")
            @Param(nullable = true, minLength = 0, maxLength = 65536, description = "Semi-formal rendering, or null.")
            String semiFormal) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record PropertyGap(
            @Param(minLength = 1, maxLength = 4096, description = "Property IRI.")
            String property,
            @Param(minLength = 1, maxLength = 128, description = "Missing property characteristic or axiom kind.")
            String gap) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record AbductionCandidate(
            @Param(required = true, minLength = 1, maxLength = 64, description = "Candidate repair category.")
            String kind,
            @JsonProperty("added_axioms")
            @Param(required = true, maxItems = 32, description = "Candidate OWL axioms added in the isolated test.")
            @Items(minLength = 0, maxLength = 65536)
            List<String> addedAxioms,
            @JsonProperty("axiom_count")
            @Param(required = true, min = 0, max = 32, description = "Number of axioms in this candidate repair.")
            int axiomCount,
            @JsonProperty("achieves_entailment")
            @Param(required = true, description = "True when adding these axioms causes the target axiom to be entailed.")
            boolean achievesEntailment,
            @JsonProperty("preserves_consistency")
            @Param(required = true, description = "True when the isolated ontology remains consistent.")
            boolean preservesConsistency,
            @JsonProperty("new_unsatisfiable_classes")
            @Param(maxItems = 50, description = "Classes newly made unsatisfiable by this candidate.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> newUnsatisfiableClasses,
            @JsonProperty("additional_inferred_superclasses_count")
            @Param(min = 0, max = 100000, description = "Side-effect count of additional inferred superclass edges.")
            Integer additionalInferredSuperclassesCount) {
    }
}
