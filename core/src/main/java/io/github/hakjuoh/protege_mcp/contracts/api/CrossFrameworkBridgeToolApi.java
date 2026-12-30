package io.github.hakjuoh.protege_mcp.contracts.api;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.github.hakjuoh.protege_mcp.contracts.schema.Items;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;

/**
 * Shared live + headless contract for cross-framework merge simulation and standalone OWL bridge
 * module preview/compilation.
 */
public interface CrossFrameworkBridgeToolApi {

    @McpTool(
            tool = BuiltInTool.SIMULATE_FRAMEWORK_MERGE,
            title = "Simulate Framework Merge",
            description = "Simulate importing one or more external or workspace ontologies together "
                    + "with the active ontology in an isolated sandbox before mutating the workspace. "
                    + "Reports framework conflicts, shared IRIs, punning conflicts, property "
                    + "domain/range divergences, and optional isolated reasoner "
                    + "consistency/unsatisfiability deltas.",
            readOnly = true,
            idempotent = true)
    SimulateFrameworkMergeOutput simulateFrameworkMerge(SimulateFrameworkMergeInput input);

    @McpTool(
            tool = BuiltInTool.PREVIEW_BRIDGE_MODULE,
            title = "Preview Bridge Module",
            description = "Dry-run compilation of 1:1 SSSOM mappings and complex Manchester "
                    + "pattern-to-pattern alignments into a standalone OWL bridge module without "
                    + "writing files or mutating source ontologies. Reports generated axioms, "
                    + "skipped/review-flagged mappings, import layering status, and optional "
                    + "isolated reasoner validation.",
            readOnly = true,
            idempotent = true)
    PreviewBridgeModuleOutput previewBridgeModule(PreviewBridgeModuleInput input);

    @McpTool(
            tool = BuiltInTool.COMPILE_BRIDGE_MODULE,
            title = "Compile Bridge Module",
            description = "Compile 1:1 SSSOM mappings and complex Manchester pattern-to-pattern "
                    + "alignments into a standalone OWL bridge module file (atomic round-trip "
                    + "verified) without mutating source ontologies, optionally loading the "
                    + "compiled bridge into the Protégé workspace.")
    CompileBridgeModuleOutput compileBridgeModule(CompileBridgeModuleInput input);

    // ---- Inputs -------------------------------------------------------------------------------

    record SimulateFrameworkMergeInput(
            @Param(maxItems = 16,
                    description = "Project-confined local ontology file paths to merge-simulate alongside the active ontology. "
                            + "Requires a loaded project policy with project_root; when no policy is loaded, load ontologies into Protégé and use loaded_ontologies instead.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> sources,

            @JsonProperty("loaded_ontologies")
            @Param(maxItems = 16,
                    description = "Already-loaded ontology IRIs or labels in the active Protégé workspace to include in the isolated merge simulation (does not require a project policy).")
            @Items(minLength = 1, maxLength = 2048)
            List<String> loadedOntologies,

            @JsonProperty("with_reasoner")
            @Param(description = "Run an isolated reasoner consistency and delta-unsatisfiability check on the merged closure (default true).")
            Boolean withReasoner,

            @JsonProperty("timeout_ms")
            @Param(min = 100, max = 300_000, description = "Reasoner check budget in milliseconds (default 60000).")
            Integer timeoutMs,

            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096, description = "Optional project policy path for project-root confinement.")
            String policyPath) {
    }

    record PreviewBridgeModuleInput(
            @JsonProperty("bridge_ontology_iri")
            @Param(minLength = 1, maxLength = 2048,
                    description = "IRI of the standalone bridge ontology module (required for compile_bridge_module).")
            String bridgeOntologyIri,

            @JsonProperty("bridge_version_iri")
            @Param(minLength = 1, maxLength = 2048, description = "Optional owl:versionIRI for the bridge ontology.")
            String bridgeVersionIri,

            @JsonProperty("import_iris")
            @Param(maxItems = 64, description = "Ontology IRIs to declare as owl:imports in the generated bridge ontology.")
            @Items(minLength = 1, maxLength = 2048)
            List<String> importIris,

            @JsonProperty("context_ontologies")
            @Param(maxItems = 16,
                    description = "Additional loaded ontology IRIs or project-confined file paths included as background context when validating the bridge.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> contextOntologies,

            @JsonProperty("use_sssom_store")
            @Param(description = "Load 1:1 mappings from the project's configured SSSOM mapping store (default false).")
            Boolean useSssomStore,

            @Param(maxItems = 5000, description = "Inline 1:1 entity mapping records to compile into bridge axioms.")
            List<BridgeMappingInput> mappings,

            @Param(maxItems = 1000,
                    description = "Inline complex alignment axioms (e.g., class expression equivalences, subsumptions, or property chains) to include in the bridge.")
            List<BridgeAlignmentInput> alignments,

            @JsonProperty("exact_match_axiom")
            @Param(minLength = 1, maxLength = 64, enumValues = {"equivalent", "subclass", "annotation_only"},
                    description = "How to compile skos:exactMatch: equivalent (default), subclass, or annotation_only.")
            String exactMatchAxiom,

            @JsonProperty("with_reasoner")
            @Param(description = "Validate the compiled bridge in an isolated combined closure using the configured reasoner (default true).")
            Boolean withReasoner,

            @JsonProperty("timeout_ms")
            @Param(min = 100, max = 300_000, description = "Validation reasoner budget in milliseconds (default 30000).")
            Integer timeoutMs,

            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096, description = "Optional project policy path for SSSOM store and file confinement.")
            String policyPath) {
    }

    record CompileBridgeModuleInput(
            @JsonProperty("bridge_ontology_iri")
            @Param(required = true, minLength = 1, maxLength = 2048,
                    description = "IRI of the standalone bridge ontology module (required for compile_bridge_module).")
            String bridgeOntologyIri,

            @JsonProperty("bridge_version_iri")
            @Param(minLength = 1, maxLength = 2048, description = "Optional owl:versionIRI for the bridge ontology.")
            String bridgeVersionIri,

            @JsonProperty("import_iris")
            @Param(maxItems = 64, description = "Ontology IRIs to declare as owl:imports in the generated bridge ontology.")
            @Items(minLength = 1, maxLength = 2048)
            List<String> importIris,

            @JsonProperty("context_ontologies")
            @Param(maxItems = 16,
                    description = "Additional loaded ontology IRIs or project-confined file paths included as background context when validating the bridge.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> contextOntologies,

            @JsonProperty("use_sssom_store")
            @Param(description = "Load 1:1 mappings from the project's configured SSSOM mapping store (default false).")
            Boolean useSssomStore,

            @Param(maxItems = 5000, description = "Inline 1:1 entity mapping records to compile into bridge axioms.")
            List<BridgeMappingInput> mappings,

            @Param(maxItems = 1000,
                    description = "Inline complex alignment axioms (e.g., class expression equivalences, subsumptions, or property chains) to include in the bridge.")
            List<BridgeAlignmentInput> alignments,

            @JsonProperty("exact_match_axiom")
            @Param(minLength = 1, maxLength = 64, enumValues = {"equivalent", "subclass", "annotation_only"},
                    description = "How to compile skos:exactMatch: equivalent (default), subclass, or annotation_only.")
            String exactMatchAxiom,

            @JsonProperty("with_reasoner")
            @Param(description = "Validate the compiled bridge in an isolated combined closure using the configured reasoner (default true).")
            Boolean withReasoner,

            @JsonProperty("timeout_ms")
            @Param(min = 100, max = 300_000, description = "Validation reasoner budget in milliseconds (default 30000).")
            Integer timeoutMs,

            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096, description = "Optional project policy path for SSSOM store and file confinement.")
            String policyPath,

            @Param(required = true, minLength = 1, maxLength = 4096,
                    description = "Project-relative destination file path for the compiled bridge ontology.")
            String output,

            @Param(minLength = 1, maxLength = 64,
                    enumValues = {"rdf_xml", "turtle", "owl_xml", "manchester", "functional", "obo",
                            "json_ld", "n_triples"},
                    description = "Optional serialization format (inferred from 'output' extension if omitted).")
            String format,

            @Param(description = "Overwrite an existing output file (default false).")
            Boolean overwrite,

            @JsonProperty("load_into_workspace")
            @Param(description = "Load the compiled bridge ontology into the live Protégé workspace without switching active ontology (default false).")
            Boolean loadIntoWorkspace,

            @Param(description = "Required confirmation flag (confirm=true) to write the bridge ontology file.")
            Boolean confirm) {
    }

    record BridgeMappingInput(
            @JsonProperty("subject_id") @Param(required = true, minLength = 1, maxLength = 2048, description = "Subject entity IRI or CURIE.") String subjectId,
            @JsonProperty("predicate_id") @Param(required = true, minLength = 1, maxLength = 2048, description = "Mapping predicate IRI or CURIE.") String predicateId,
            @JsonProperty("object_id") @Param(required = true, minLength = 1, maxLength = 2048, description = "Object entity IRI or CURIE.") String objectId,
            @JsonProperty("mapping_justification") @Param(minLength = 0, maxLength = 2048, description = "Optional SEMAPV mapping justification.") String mappingJustification,
            @Param(minNumber = 0.0, maxNumber = 1.0, description = "Optional mapping confidence score (0.0-1.0).") Double confidence,
            @Param(minLength = 0, maxLength = 4096, description = "Optional mapping comment.") String comment) {
    }

    record BridgeAlignmentInput(
            @Param(required = true, minLength = 1, maxLength = 64,
                    enumValues = {"sub_class_of", "equivalent_to", "disjoint_with",
                            "sub_property_of", "equivalent_property", "inverse_of", "property_chain"},
                    description = "OWL alignment axiom kind.")
            String kind,
            @Param(required = true, minLength = 1, maxLength = 8192, description = "Left-hand Manchester expression or entity.") String lhs,
            @Param(required = true, minLength = 1, maxLength = 8192, description = "Right-hand Manchester expression or entity.") String rhs,
            @Param(minLength = 0, maxLength = 4096, description = "Optional alignment comment.") String comment,
            @Param(minLength = 0, maxLength = 2048, description = "Optional provenance source.") String source) {
    }

    // ---- Outputs ------------------------------------------------------------------------------

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record SimulateFrameworkMergeOutput(
            @JsonProperty("simulated_sources")
            @Param(maxItems = 64, description = "Identifiers of external/loaded ontologies included in the merge simulation.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> simulatedSources,
            @JsonProperty("merged_ontology_count")
            @Param(min = 0, max = 10000, description = "Total ontologies in the simulated merged closure.")
            Integer mergedOntologyCount,
            @JsonProperty("framework_conflicts")
            @Param(description = "Detected upper-framework overlaps, hazards, and label collisions.")
            FrameworkConflicts frameworkConflicts,
            @JsonProperty("shared_iris")
            @Param(maxItems = 500, description = "IRIs declared across both active and incoming ontologies.")
            List<SharedIri> sharedIris,
            @JsonProperty("shared_iri_count")
            @Param(min = 0, max = 100000, description = "Total count of shared IRIs.")
            Integer sharedIriCount,
            @JsonProperty("punning_conflicts")
            @Param(maxItems = 500, description = "Shared IRIs typed as incompatible OWL entity kinds.")
            List<PunningConflict> punningConflicts,
            @JsonProperty("domain_range_divergences")
            @Param(maxItems = 500, description = "Shared properties whose domain or range declarations diverge.")
            List<DomainRangeDivergence> domainRangeDivergences,
            @Param(description = "Isolated reasoner consistency and unsatisfiability delta results.")
            MergeReasoning reasoning,
            @JsonProperty("review_required")
            @Param(description = "True when conflicts, divergences, or reasoning regressions require review.")
            Boolean reviewRequired) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record PreviewBridgeModuleOutput(
            @JsonProperty("bridge_ontology_iri")
            @Param(minLength = 1, maxLength = 4096, description = "IRI of the generated bridge ontology.")
            String bridgeOntologyIri,
            @JsonProperty("bridge_version_iri")
            @Param(nullable = true, minLength = 0, maxLength = 4096, description = "Version IRI of the bridge ontology, or null.")
            String bridgeVersionIri,
            @Param(maxItems = 64, description = "Declared owl:imports IRIs on the bridge module.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> imports,
            @JsonProperty("import_layering_ok")
            @Param(description = "True when bridge imports respect acyclic layering without circularity.")
            Boolean importLayeringOk,
            @JsonProperty("import_layering_issues")
            @Param(maxItems = 200, description = "Detected import layering issues, if any.")
            @Items(minLength = 1, maxLength = 2048)
            List<String> importLayeringIssues,
            @JsonProperty("axiom_count")
            @Param(min = 0, max = 1000000, description = "Total axioms compiled into the bridge ontology.")
            Integer axiomCount,
            @JsonProperty("compiled_axioms")
            @Param(maxItems = 5000, description = "Bounded list of compiled bridge axioms.")
            List<CompiledAxiom> compiledAxioms,
            @JsonProperty("compiled_axioms_truncated")
            @Param(min = 0, max = 1000000, description = "Number of compiled axioms omitted due to bounding.")
            Integer compiledAxiomsTruncated,
            @JsonProperty("skipped_mappings")
            @Param(maxItems = 5000, description = "Mappings skipped during compilation with reasons.")
            List<MappingIssue> skippedMappings,
            @JsonProperty("skipped_mappings_truncated")
            @Param(min = 0, max = 1000000, description = "Number of skipped mappings omitted due to bounding.")
            Integer skippedMappingsTruncated,
            @JsonProperty("review_flagged_mappings")
            @Param(maxItems = 5000, description = "Mappings compiled or held with semantic review flags.")
            List<MappingIssue> reviewFlaggedMappings,
            @JsonProperty("review_flagged_mappings_truncated")
            @Param(min = 0, max = 1000000, description = "Number of review-flagged mappings omitted due to bounding.")
            Integer reviewFlaggedMappingsTruncated,
            @Param(description = "Isolated reasoner validation summary for the bridge closure.")
            BridgeValidation validation,
            @JsonProperty("review_required")
            @Param(description = "True when skipped mappings, layering issues, or reasoner findings require review.")
            Boolean reviewRequired) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record CompileBridgeModuleOutput(
            @JsonProperty("bridge_ontology_iri")
            @Param(minLength = 1, maxLength = 4096, description = "IRI of the compiled bridge ontology.")
            String bridgeOntologyIri,
            @JsonProperty("bridge_version_iri")
            @Param(nullable = true, minLength = 0, maxLength = 4096, description = "Version IRI of the bridge ontology, or null.")
            String bridgeVersionIri,
            @Param(maxItems = 64, description = "Declared owl:imports IRIs on the bridge module.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> imports,
            @JsonProperty("import_layering_ok")
            @Param(description = "True when bridge imports respect acyclic layering without circularity.")
            Boolean importLayeringOk,
            @JsonProperty("import_layering_issues")
            @Param(maxItems = 200, description = "Detected import layering issues, if any.")
            @Items(minLength = 1, maxLength = 2048)
            List<String> importLayeringIssues,
            @JsonProperty("axiom_count")
            @Param(min = 0, max = 1000000, description = "Total axioms compiled into the bridge ontology.")
            Integer axiomCount,
            @JsonProperty("compiled_axioms")
            @Param(maxItems = 5000, description = "Bounded list of compiled bridge axioms.")
            List<CompiledAxiom> compiledAxioms,
            @JsonProperty("compiled_axioms_truncated")
            @Param(min = 0, max = 1000000, description = "Number of compiled axioms omitted due to bounding.")
            Integer compiledAxiomsTruncated,
            @JsonProperty("skipped_mappings")
            @Param(maxItems = 5000, description = "Mappings skipped during compilation with reasons.")
            List<MappingIssue> skippedMappings,
            @JsonProperty("skipped_mappings_truncated")
            @Param(min = 0, max = 1000000, description = "Number of skipped mappings omitted due to bounding.")
            Integer skippedMappingsTruncated,
            @JsonProperty("review_flagged_mappings")
            @Param(maxItems = 5000, description = "Mappings compiled or held with semantic review flags.")
            List<MappingIssue> reviewFlaggedMappings,
            @JsonProperty("review_flagged_mappings_truncated")
            @Param(min = 0, max = 1000000, description = "Number of review-flagged mappings omitted due to bounding.")
            Integer reviewFlaggedMappingsTruncated,
            @Param(description = "Isolated reasoner validation summary for the bridge closure.")
            BridgeValidation validation,
            @JsonProperty("review_required")
            @Param(description = "True when skipped mappings, layering issues, or reasoner findings require review.")
            Boolean reviewRequired,
            @JsonProperty("output_path")
            @Param(minLength = 1, maxLength = 4096, description = "Project-relative path where the bridge ontology was written.")
            String outputPath,
            @Param(minLength = 1, maxLength = 64, description = "Serialization format used.")
            String format,
            @Param(minLength = 1, maxLength = 128, description = "SHA-256 digest of the written bridge file.")
            String sha256,
            @Param(min = 0, description = "Byte size of the written bridge file.")
            Long bytes,
            @JsonProperty("round_trip_class")
            @Param(minLength = 1, maxLength = 64, description = "Round-trip verification equivalence class.")
            String roundTripClass,
            @JsonProperty("loaded_into_workspace")
            @Param(description = "True if the compiled bridge was loaded into the live workspace.")
            Boolean loadedIntoWorkspace) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record FrameworkConflicts(
            @JsonProperty("frameworks_detected")
            @Param(maxItems = 200, description = "All framework IRIs detected in the closure.")
            @Items(minLength = 1, maxLength = 2048)
            List<String> frameworksDetected,
            @JsonProperty("upper_frameworks_detected")
            @Param(maxItems = 200, description = "Upper-level ontology frameworks detected.")
            @Items(minLength = 1, maxLength = 2048)
            List<String> upperFrameworksDetected,
            @JsonProperty("auxiliary_standards_detected")
            @Param(maxItems = 200, description = "Auxiliary standard vocabularies detected.")
            @Items(minLength = 1, maxLength = 2048)
            List<String> auxiliaryStandardsDetected,
            @JsonProperty("cross_framework_hazards")
            @Param(maxItems = 500, description = "Structural cross-framework compatibility hazards.")
            List<CrossFrameworkHazard> crossFrameworkHazards,
            @JsonProperty("label_collisions")
            @Param(maxItems = 500, description = "Labels shared by distinct IRIs across merged ontologies.")
            List<LabelCollision> labelCollisions,
            @Param(description = "True when no cross-framework hazards were detected.")
            Boolean clean) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record CrossFrameworkHazard(
            @Param(minLength = 1, maxLength = 128, description = "Hazard classification kind.")
            String kind,
            @JsonProperty("review_required")
            @Param(description = "True when semantic review is required.")
            Boolean reviewRequired,
            @Param(maxItems = 100, description = "Framework IRIs involved in the hazard.")
            @Items(minLength = 1, maxLength = 2048)
            List<String> frameworks,
            @Param(maxItems = 200, description = "Entity or ontology IRIs involved.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> subjects) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record LabelCollision(
            @Param(minLength = 0, maxLength = 2048, description = "Colliding lexical label.")
            String label,
            @Param(maxItems = 100, description = "Distinct entity IRIs sharing this label.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> iris) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record SharedIri(
            @Param(minLength = 1, maxLength = 4096, description = "Shared entity IRI.")
            String iri,
            @JsonProperty("active_types")
            @Param(maxItems = 16, description = "Entity types in the active ontology.")
            @Items(minLength = 1, maxLength = 64)
            List<String> activeTypes,
            @JsonProperty("incoming_types")
            @Param(maxItems = 16, description = "Entity types in incoming ontologies.")
            @Items(minLength = 1, maxLength = 64)
            List<String> incomingTypes,
            @JsonProperty("punning_conflict")
            @Param(description = "True when active and incoming entity types conflict.")
            Boolean punningConflict) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record PunningConflict(
            @Param(minLength = 1, maxLength = 4096, description = "Conflicting entity IRI.")
            String iri,
            @JsonProperty("active_types")
            @Param(maxItems = 16, description = "Entity types in the active ontology.")
            @Items(minLength = 1, maxLength = 64)
            List<String> activeTypes,
            @JsonProperty("incoming_types")
            @Param(maxItems = 16, description = "Entity types in incoming ontologies.")
            @Items(minLength = 1, maxLength = 64)
            List<String> incomingTypes) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record DomainRangeDivergence(
            @JsonProperty("property_iri")
            @Param(minLength = 1, maxLength = 4096, description = "Property IRI with divergent domain or range.")
            String propertyIri,
            @JsonProperty("domain_divergent")
            @Param(description = "True when asserted domains differ between active and incoming ontologies.")
            Boolean domainDivergent,
            @JsonProperty("range_divergent")
            @Param(description = "True when asserted ranges differ between active and incoming ontologies.")
            Boolean rangeDivergent,
            @JsonProperty("active_domains")
            @Param(maxItems = 64, description = "Asserted domains in the active ontology.")
            @Items(minLength = 0, maxLength = 8192)
            List<String> activeDomains,
            @JsonProperty("incoming_domains")
            @Param(maxItems = 64, description = "Asserted domains in incoming ontologies.")
            @Items(minLength = 0, maxLength = 8192)
            List<String> incomingDomains,
            @JsonProperty("active_ranges")
            @Param(maxItems = 64, description = "Asserted ranges in the active ontology.")
            @Items(minLength = 0, maxLength = 8192)
            List<String> activeRanges,
            @JsonProperty("incoming_ranges")
            @Param(maxItems = 64, description = "Asserted ranges in incoming ontologies.")
            @Items(minLength = 0, maxLength = 8192)
            List<String> incomingRanges) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record MergeReasoning(
            @Param(description = "True when isolated reasoning ran.")
            Boolean checked,
            @JsonProperty("baseline_consistent")
            @Param(description = "True when the baseline ontology was consistent.")
            Boolean baselineConsistent,
            @JsonProperty("merged_consistent")
            @Param(description = "True when the simulated merged closure remained consistent.")
            Boolean mergedConsistent,
            @JsonProperty("baseline_unsatisfiable_count")
            @Param(min = 0, max = 1_000_000, description = "Baseline unsatisfiable class count.")
            Integer baselineUnsatisfiableCount,
            @JsonProperty("merged_unsatisfiable_count")
            @Param(min = 0, max = 1_000_000, description = "Merged unsatisfiable class count.")
            Integer mergedUnsatisfiableCount,
            @JsonProperty("new_unsatisfiable_classes")
            @Param(maxItems = 50, description = "Classes newly made unsatisfiable by the simulated merge.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> newUnsatisfiableClasses) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record CompiledAxiom(
            @Param(minLength = 1, maxLength = 64, description = "Origin source of the compiled axiom.")
            String origin,
            @JsonProperty("axiom_type")
            @Param(minLength = 1, maxLength = 128, description = "OWL axiom type name.")
            String axiomType,
            @Param(minLength = 0, maxLength = 65536, description = "Manchester rendering of the compiled axiom.")
            String manchester) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record MappingIssue(
            @JsonProperty("subject_id")
            @Param(minLength = 0, maxLength = 4096, description = "Mapping subject identifier.")
            String subjectId,
            @JsonProperty("predicate_id")
            @Param(minLength = 0, maxLength = 2048, description = "Mapping predicate identifier.")
            String predicateId,
            @JsonProperty("object_id")
            @Param(minLength = 0, maxLength = 4096, description = "Mapping object identifier.")
            String objectId,
            @Param(minLength = 0, maxLength = 4096, description = "Reason the mapping was skipped or flagged for review.")
            String reason) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record BridgeValidation(
            @Param(description = "True when isolated reasoning validated the bridge.")
            Boolean checked,
            @Param(description = "True when the combined bridge closure was consistent.")
            Boolean consistent,
            @JsonProperty("unsatisfiable_classes")
            @Param(maxItems = 50, description = "Unsatisfiable classes detected in the combined bridge closure.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> unsatisfiableClasses) {
    }
}
