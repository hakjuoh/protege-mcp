package io.github.hakjuoh.protege_mcp.contracts.api;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.github.hakjuoh.protege_mcp.contracts.schema.Items;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;

/**
 * Shared Live + Headless MCP tool contract for entailment checking and minimal justification
 * explanation ({@code get_explanations}).
 */
public interface ReasonerExplanationToolApi {

    @McpTool(
            tool = BuiltInTool.GET_EXPLANATIONS,
            title = "Get Explanations",
            description = "Explain WHY a structured axiom is entailed: return one or more "
                    + "justifications (minimal sets of asserted axioms that together entail it). "
                    + "Minimal justifications are computed for subclass_of, equivalent_classes, "
                    + "disjoint_classes, class_assertion, object_property_assertion, "
                    + "data_property_assertion, negative_object_property_assertion, "
                    + "negative_data_property_assertion, same_individual, different_individuals, "
                    + "object_property_domain, object_property_range, data_property_domain, and "
                    + "data_property_range. For any other axiom_type it falls back to confirming "
                    + "whether the axiom is entailed and returning the asserted axioms that "
                    + "mention the same entities as structural context (not a minimal "
                    + "justification). Requires a reasoner (see list_reasoners / set_reasoner).",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = false)
    GetExplanationsOutput getExplanations(GetExplanationsInput input);

    // ---- Shared Structured Axiom Annotation Input ----

    record NestedAxiomAnnotationLeafInput(
            @Param(description = "Annotation property: 'rdfs:label', 'rdfs:comment', or an IRI/name (default rdfs:label).")
            String property,

            @Param(description = "Literal text value (omit if value_iri is given).")
            String value,

            @JsonProperty("value_iri")
            @Param(description = "IRI-valued annotation: an entity name/IRI or absolute IRI (alternative to value).")
            String valueIri,

            @Param(description = "Optional language tag for a literal value, e.g. 'en'.")
            String lang,

            @Param(description = "Optional datatype IRI/name for a typed literal value.")
            String datatype) {
    }

    record NestedAxiomAnnotationInput(
            @Param(description = "Annotation property: 'rdfs:label', 'rdfs:comment', or an IRI/name (default rdfs:label).")
            String property,

            @Param(description = "Literal text value (omit if value_iri is given).")
            String value,

            @JsonProperty("value_iri")
            @Param(description = "IRI-valued annotation: an entity name/IRI or absolute IRI (alternative to value).")
            String valueIri,

            @Param(description = "Optional language tag for a literal value, e.g. 'en'.")
            String lang,

            @Param(description = "Optional datatype IRI/name for a typed literal value.")
            String datatype,

            @Param(maxItems = 64, description = "Optional nested annotations on this annotation.")
            List<NestedAxiomAnnotationLeafInput> annotations) {
    }

    record AxiomAnnotationInput(
            @Param(description = "Annotation property: 'rdfs:label', 'rdfs:comment', or an IRI/name (default rdfs:label).")
            String property,

            @Param(description = "Literal text value (omit if value_iri is given).")
            String value,

            @JsonProperty("value_iri")
            @Param(description = "IRI-valued annotation: an entity name/IRI or absolute IRI (alternative to value).")
            String valueIri,

            @Param(description = "Optional language tag for a literal value, e.g. 'en'.")
            String lang,

            @Param(description = "Optional datatype IRI/name for a typed literal value.")
            String datatype,

            @Param(maxItems = 64, description = "Optional nested annotations on this annotation.")
            List<NestedAxiomAnnotationInput> annotations) {
    }

    // ---- Input ----

    record GetExplanationsInput(
            @JsonProperty("axiom_type")
            @Param(required = true,
                    description = "subclass_of, equivalent_classes, disjoint_classes, disjoint_union, class_assertion, object_property_assertion, data_property_assertion, negative_object_property_assertion, negative_data_property_assertion, same_individual, different_individuals, sub_object_property_of, sub_data_property_of, sub_property_chain_of, equivalent_object_properties, equivalent_data_properties, disjoint_object_properties, disjoint_data_properties, inverse_object_properties, transitive_object_property, functional_object_property, inverse_functional_object_property, symmetric_object_property, asymmetric_object_property, reflexive_object_property, irreflexive_object_property, functional_data_property, has_key, object_property_domain, object_property_range, data_property_domain, data_property_range, annotation_assertion, sub_annotation_property_of, annotation_property_domain, annotation_property_range, declaration, datatype_definition, swrl_rule")
            String axiomType,

            @Param(description = "subclass_of: subclass — name, IRI or Manchester class expression")
            String sub,

            @JsonProperty("super")
            @Param(description = "subclass_of: superclass — name, IRI or Manchester class expression")
            String superClass,

            @Param(description = "equivalent_classes / disjoint_classes / disjoint_union: classes — names, IRIs or Manchester class expressions")
            List<String> classes,

            @JsonProperty("class")
            @Param(description = "class_assertion / disjoint_union / has_key: class — name, IRI or Manchester class expression")
            String owlClass,

            @Param(description = "class_assertion: individual IRI/name")
            String individual,

            @Param(description = "same_individual / different_individuals: individual IRI/name list")
            List<String> individuals,

            @Param(description = "*_property_assertion / property characteristic / sub_*_property_of / *_property_domain|range / annotation_* / has_key seed: property IRI/name")
            String property,

            @Param(description = "equivalent_/disjoint_object|data_properties: property IRI/name list; has_key: object/data property IRI/name list")
            List<String> properties,

            @JsonProperty("super_property")
            @Param(description = "sub_object_property_of / sub_data_property_of / sub_property_chain_of / sub_annotation_property_of: super property IRI/name")
            String superProperty,

            @Param(description = "sub_property_chain_of: ordered object property list (each a name/IRI, or an inverse link inverse(P) / ObjectInverseOf(P))")
            List<String> chain,

            @JsonProperty("inverse_property")
            @Param(description = "inverse_object_properties: inverse object property IRI/name")
            String inverseProperty,

            @Param(description = "*_property_assertion / annotation_assertion: subject IRI/name")
            String subject,

            @Param(description = "object_property_assertion / negative_object_property_assertion: object individual IRI/name")
            String object,

            @Param(description = "data_property_assertion / annotation_assertion: literal value")
            String value,

            @JsonProperty("value_iri")
            @Param(description = "annotation_assertion: IRI-valued annotation (entity name/IRI or absolute IRI; alternative to value)")
            String valueIri,

            @Param(description = "data_property_assertion / annotation_assertion: optional language tag")
            String lang,

            @Param(description = "data_property_assertion / annotation_assertion: optional datatype IRI/name; datatype_definition: defined datatype IRI/name")
            String datatype,

            @Param(description = "declaration: entity IRI/name")
            String entity,

            @JsonProperty("entity_type")
            @Param(description = "declaration: class | object_property | data_property | annotation_property | individual | datatype")
            String entityType,

            @Param(description = "object_property_domain / data_property_domain: domain class expression; annotation_property_domain: domain IRI")
            String domain,

            @Param(description = "object_property_range: range class expression; data_property_range / datatype_definition: datatype IRI/name or Manchester data range; annotation_property_range: range IRI")
            String range,

            @Param(description = "swrl_rule: SWRL rule in text syntax (alternative to structured body/head)")
            String rule,

            @Param(description = "swrl_rule: structured body atoms")
            @Items(jsonDepth = 3)
            List<Map<String, Object>> body,

            @Param(description = "swrl_rule: structured head atoms")
            @Items(jsonDepth = 3)
            List<Map<String, Object>> head,

            @JsonProperty("variable_namespace")
            @Param(description = "swrl_rule: namespace for ?name variables (default urn:swrl:var#)")
            String variableNamespace,

            @Param(description = "Optional axiom annotations (array of {property, value | value_iri, lang, datatype}).")
            List<AxiomAnnotationInput> annotations,

            @Param(description = "Maximum number of justifications to compute (default 3; 0 = all).")
            Integer max,

            @JsonProperty("include_justifications")
            @Param(description = "Compute minimal justifications (default true). Set false for a fast entailment check without justification search.")
            Boolean includeJustifications,

            @JsonProperty("timeout_ms")
            @Param(description = "Max wait in ms for the explanation search (default 60000).")
            Integer timeoutMs,

            @JsonProperty("diagnose_missing")
            @Param(description = "When entailed=false, diagnose missing restrictions and open-world gaps (default false).")
            Boolean diagnoseMissing,

            @JsonProperty("include_derivation_steps")
            @Param(description = "Include ordered derivation steps per justification (default false).")
            Boolean includeDerivationSteps,

            @JsonProperty("include_repair_candidates")
            @Param(description = "Include blast-radius-ranked minimal repair candidates (default false).")
            Boolean includeRepairCandidates) {
    }

    // ---- Outputs ----

    record AxiomRefOutput(
            @JsonProperty("axiom_type")
            @Param(required = true, description = "OWLAPI axiom type name.")
            String axiomType,

            @Param(required = true, description = "Human-readable rendering of the OWL axiom.")
            String rendering) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record JustificationOutput(
            @Param(required = true, description = "Number of asserted axioms in this minimal justification.")
            int size,

            @Param(required = true, description = "Asserted axioms forming the minimal justification.")
            List<AxiomRefOutput> axioms,

            @JsonProperty("derivation_steps")
            @Param(description = "Ordered derivation steps when include_derivation_steps=true.")
            @Items(jsonDepth = 4)
            List<Map<String, Object>> derivationSteps) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record GetExplanationsOutput(
            @Param(required = true, description = "Target OWL axiom evaluated for entailment.")
            AxiomRefOutput axiom,

            @Param(required = true, description = "True when the axiom is entailed (or asserted for non-logical axioms).")
            boolean entailed,

            @JsonProperty("justification_count")
            @Param(description = "Number of minimal justifications computed.")
            Integer justificationCount,

            @Param(description = "Computed minimal justifications.")
            List<JustificationOutput> justifications,

            @JsonProperty("justification_available")
            @Param(description = "False when falling back to structural context for an unsupported axiom_type.")
            Boolean justificationAvailable,

            @JsonProperty("non_logical")
            @Param(description = "True when the target axiom is a non-logical annotation or declaration axiom.")
            Boolean nonLogical,

            @Param(description = "Asserted presence in the imports closure for non-logical axioms.")
            Boolean asserted,

            @JsonProperty("related_axioms")
            @Param(jsonDepth = 4, description = "Related asserted axioms when justification_available=false.")
            Map<String, Object> relatedAxioms,

            @JsonProperty("missing_entailment_diagnosis")
            @Param(jsonDepth = 4, description = "Diagnosis of missing restrictions or open-world gaps when entailed=false and diagnose_missing=true.")
            Map<String, Object> missingEntailmentDiagnosis,

            @JsonProperty("repair_candidates")
            @Param(description = "Blast-radius-ranked minimal repair candidates when include_repair_candidates=true.")
            @Items(jsonDepth = 4)
            List<Map<String, Object>> repairCandidates,

            @JsonProperty("reasoner_configuration")
            @Param(jsonDepth = 3, description = "Isolated reasoner configuration metadata used for the explanation search.")
            Map<String, Object> reasonerConfiguration,

            @Param(description = "Optional structural fallback or non-logical caveat note.")
            String note) {
    }
}
