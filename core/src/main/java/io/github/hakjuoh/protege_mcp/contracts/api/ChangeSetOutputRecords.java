package io.github.hakjuoh.protege_mcp.contracts.api;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.github.hakjuoh.protege_mcp.contracts.ImmutableJson;
import io.github.hakjuoh.protege_mcp.contracts.schema.Items;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.contracts.schema.SchemaCustomizer;

/**
 * Shared typed ChangeSet preview, revision, operation, summary, and preflight records reused by
 * refactoring tools, template preview tools, and ChangeSet management tools.
 */
public final class ChangeSetOutputRecords {

    private ChangeSetOutputRecords() {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AxiomSummaryOutput(
            @JsonProperty("axiom_type")
            @Param(minLength = 0, maxLength = 128, description = "OWLAPI axiom type name.")
            String axiomType,

            @Param(minLength = 0, maxLength = 65536, description = "Human-readable rendering of the OWL axiom.")
            String rendering) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record OperationAnnotationOutput(
            @Param(minLength = 0, maxLength = 4096, description = "Annotation property IRI or display name.")
            String property,
            @Param(minLength = 0, maxLength = 65536, description = "Annotation literal value.")
            String value,
            @JsonProperty("value_iri")
            @Param(minLength = 0, maxLength = 4096, description = "Annotation IRI value.")
            String valueIri,
            @Param(minLength = 0, maxLength = 4096, description = "Literal datatype IRI.")
            String datatype,
            @Param(minLength = 0, maxLength = 64, description = "Literal BCP-47 language tag.")
            String lang) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ChangeOperationOutput(
            @Param(min = 0, max = 1_000_000, description = "Zero-based operation index.")
            Integer index,
            @Param(enumValues = {"add", "remove"}, description = "Change operation polarity (add or remove).")
            String op,
            @Param(nullable = true, anyOf = {String.class, AxiomSummaryOutput.class}, minLength = 0, maxLength = 65536,
                    description = "Rendered axiom or structured axiom summary.")
            Object axiom,
            @Param(minLength = 0, maxLength = 128, description = "Effective change classification (added, removed, noop, error).")
            String effect,
            @Param(minLength = 0, maxLength = 4096, description = "Operation error message when applicable.")
            String error,
            @Param(minLength = 0, maxLength = 128, description = "Operation kind.")
            String kind,
            @JsonProperty("entity_type")
            @Param(minLength = 0, maxLength = 64, description = "Target entity type.")
            String entityType,
            @Param(minLength = 0, maxLength = 4096, description = "Target IRI.")
            String iri,
            @JsonProperty("axiom_type")
            @Param(minLength = 0, maxLength = 64, description = "OWL axiom type wire name.")
            String axiomType,
            @Param(minLength = 0, maxLength = 4096, description = "Subject entity IRI or display name.")
            String subject,
            @Param(minLength = 0, maxLength = 4096, description = "Property IRI or display name.")
            String property,
            @JsonProperty("inverse_property")
            @Param(minLength = 0, maxLength = 4096, description = "Inverse property IRI.")
            String inverseProperty,
            @Param(maxItems = 64, description = "Property chain members.")
            @Items(minLength = 0, maxLength = 4096)
            List<String> chain,
            @Param(minLength = 0, maxLength = 4096, description = "Target operand IRI or expression.")
            String target,
            @Param(minLength = 0, maxLength = 65536, description = "Literal value operand.")
            String value,
            @JsonProperty("value_iri")
            @Param(minLength = 0, maxLength = 4096, description = "IRI value operand.")
            String valueIri,
            @Param(minLength = 0, maxLength = 4096, description = "Literal datatype IRI.")
            String datatype,
            @Param(minLength = 0, maxLength = 64, description = "Literal language tag.")
            String lang,
            @Param(minLength = 0, maxLength = 64, description = "Alternate language tag key.")
            String language,
            @Param(minLength = 0, maxLength = 65536, description = "Class or data expression operand.")
            String expression,
            @Param(minLength = 0, maxLength = 4096, description = "Entity operand.")
            String entity,
            @Param(minLength = 0, maxLength = 4096, description = "Target ontology IRI or display name.")
            String ontology,
            @Param(minLength = 0, maxLength = 4096, description = "Sub-class or sub-property operand.")
            String sub,
            @JsonProperty("super")
            @Param(minLength = 0, maxLength = 65536, description = "Super-class or super-property operand.")
            String superOperand,
            @JsonProperty("super_property")
            @Param(minLength = 0, maxLength = 4096, description = "Super-property operand.")
            String superProperty,
            @Param(minLength = 0, maxLength = 4096, description = "Individual operand.")
            String individual,
            @Param(minLength = 0, maxLength = 4096, description = "Object individual operand.")
            String object,
            @JsonProperty("class")
            @Param(minLength = 0, maxLength = 65536, description = "Class expression operand.")
            String owlClass,
            @Param(maxItems = 1000, description = "List of class expression operands.")
            @Items(minLength = 0, maxLength = 65536)
            List<String> classes,
            @Param(maxItems = 1000, description = "List of entity operands.")
            @Items(minLength = 0, maxLength = 4096)
            List<String> entities,
            @Param(maxItems = 1000, description = "List of property operands.")
            @Items(minLength = 0, maxLength = 4096)
            List<String> properties,
            @Param(maxItems = 1000, description = "List of individual operands.")
            @Items(minLength = 0, maxLength = 4096)
            List<String> individuals,
            @Param(maxItems = 64, description = "Property characteristic operands.")
            @Items(minLength = 0, maxLength = 128)
            List<String> characteristics,
            @Param(minLength = 0, maxLength = 65536, description = "Property domain expression.")
            String domain,
            @Param(minLength = 0, maxLength = 65536, description = "Property range expression.")
            String range,
            @Param(maxItems = 1000, description = "Axiom annotations attached to this operation.")
            List<OperationAnnotationOutput> annotations) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record BaseRevisionOutput(
            @JsonProperty("workspace_id")
            @Param(minLength = 0, maxLength = 128, description = "Workspace session UUID.")
            String workspaceId,
            @JsonProperty("session_revision")
            @Param(min = 0, max = 10_000_000, description = "Session revision counter.")
            Long sessionRevision,
            @JsonProperty("semantic_fingerprint")
            @Param(minLength = 0, maxLength = 128, description = "Semantic axiom fingerprint.")
            String semanticFingerprint,
            @JsonProperty("document_fingerprint")
            @Param(minLength = 0, maxLength = 128, description = "Document fingerprint.")
            String documentFingerprint,
            @JsonProperty("model_revision")
            @Param(minLength = 0, maxLength = 128, description = "Model revision identifier.")
            String modelRevision,
            @Param(minLength = 0, maxLength = 512, description = "Revision author.")
            String author,
            @Param(minLength = 0, maxLength = 128, description = "Revision hash.")
            String hash,
            @JsonProperty("source_revision")
            @Param(minLength = 0, maxLength = 128, description = "Source revision identifier.")
            String sourceRevision,
            @JsonProperty("ontology_iri")
            @Param(minLength = 0, maxLength = 4096, description = "Ontology IRI.")
            String ontologyIri,
            @JsonProperty("version_iri")
            @Param(minLength = 0, maxLength = 4096, description = "Ontology version IRI.")
            String versionIri,
            @JsonProperty("axiom_count")
            @Param(min = 0, max = 10_000_000, description = "Axiom count at this revision.")
            Integer axiomCount,
            @JsonProperty("import_closure_hash")
            @Param(minLength = 0, maxLength = 128, description = "Imports closure digest.")
            String importClosureHash,
            @Param(minLength = 0, maxLength = 128, description = "Revision timestamp.")
            String timestamp,
            @JsonProperty("active_ontology")
            @Param(minLength = 0, maxLength = 4096, description = "Active ontology IRI.")
            String activeOntology,
            @JsonProperty("active_version_iri")
            @Param(minLength = 0, maxLength = 4096, description = "Active ontology version IRI.")
            String activeVersionIri) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ChangeSummaryOutput(
            @JsonProperty("requested_operations")
            @Param(min = 0, max = 1_000_000, description = "Total operations requested.")
            Integer requestedOperations,
            @JsonProperty("normalized_changes")
            @Param(min = 0, max = 1_000_000, description = "Normalized effective OWL changes.")
            Integer normalizedChanges,
            @Param(min = 0, max = 1_000_000, description = "Count of axiom additions.")
            Integer adds,
            @Param(min = 0, max = 1_000_000, description = "Count of axiom removals.")
            Integer removes,
            @JsonProperty("no_ops")
            @Param(min = 0, max = 1_000_000, description = "Count of no-op operations.")
            Integer noOps,
            @Param(min = 0, max = 1_000_000, description = "Count of operation errors.")
            Integer errors,
            @JsonProperty("requested_terms")
            @Param(min = 0, max = 1_000_000, description = "Requested term count.")
            Integer requestedTerms,
            @JsonProperty("requested_properties")
            @Param(min = 0, max = 1_000_000, description = "Requested property count.")
            Integer requestedProperties,
            @JsonProperty("operations_count")
            @Param(min = 0, max = 1_000_000, description = "Operations count.")
            Integer operationsCount,
            @JsonProperty("entities_count")
            @Param(min = 0, max = 1_000_000, description = "Entities count.")
            Integer entitiesCount) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record InconsistencyExplanationOutput(
            @Param(description = "True when the justification is minimal.")
            Boolean minimal,
            @JsonProperty("axiom_count")
            @Param(min = 0, max = 1_000_000, description = "Number of axioms in the explanation.")
            Integer axiomCount,
            @Param(maxItems = 200, description = "Rendered axioms in the inconsistency justification.")
            @Items(minLength = 0, maxLength = 65536)
            List<String> axioms,
            @Param(description = "True when the axiom list was truncated.")
            Boolean truncated) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RdfDatasetIdentityOutput(
            @Param(minLength = 0, maxLength = 128, description = "RO-Crate profile name.")
            String profile,
            @JsonProperty("additional_profiles")
            @Param(maxItems = 100, description = "Additional declared RO-Crate profiles.")
            @Items(minLength = 0, maxLength = 4096)
            List<String> additionalProfiles,
            @JsonProperty("ro_crate_format")
            @Param(minLength = 0, maxLength = 128, description = "RO-Crate format identifier.")
            String roCrateFormat,
            @JsonProperty("manifest_path")
            @Param(minLength = 0, maxLength = 4096, description = "Manifest path.")
            String manifestPath,
            @JsonProperty("root_artifact")
            @Param(minLength = 0, maxLength = 4096, description = "Root ontology artifact path.")
            String rootArtifact,
            @JsonProperty("canonicalization_algorithm")
            @Param(minLength = 0, maxLength = 128, description = "RDF dataset canonicalization algorithm.")
            String canonicalizationAlgorithm,
            @JsonProperty("hash_algorithm")
            @Param(minLength = 0, maxLength = 128, description = "Digest hash algorithm.")
            String hashAlgorithm,
            @Param(minLength = 0, maxLength = 128, description = "Dataset scope.")
            String scope,
            @JsonProperty("rdf_dataset_fingerprint")
            @Param(minLength = 0, maxLength = 128, description = "Canonical RDF dataset digest.")
            String rdfDatasetFingerprint,
            @JsonProperty("canonical_nquads_bytes")
            @Param(min = 0, max = 1_000_000_000, description = "Canonical N-Quads UTF-8 byte count.")
            Integer canonicalNquadsBytes,
            @JsonProperty("canonical_nquads_sha256")
            @Param(minLength = 0, maxLength = 128, description = "Canonical N-Quads SHA-256 digest.")
            String canonicalNquadsSha256,
            @JsonProperty("quad_count")
            @Param(min = 0, max = 1_000_000_000, description = "Number of RDF quads in the canonical dataset.")
            Integer quadCount,
            @JsonProperty("ro_crate_version")
            @Param(minLength = 0, maxLength = 64, description = "RO-Crate specification version.")
            String roCrateVersion,
            @JsonProperty("dataset_scope")
            @Param(minLength = 0, maxLength = 128, description = "Dataset identity scope.")
            String datasetScope) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PreflightFindingOutput(
            @Param(minLength = 0, maxLength = 128, description = "Finding identifier.")
            String id,
            @Param(minLength = 0, maxLength = 64, description = "QC stage that emitted this finding.")
            String stage,
            @Param(minLength = 0, maxLength = 128, description = "Finding source component.")
            String source,
            @Param(minLength = 0, maxLength = 32, description = "Finding severity.")
            String severity,
            @Param(minLength = 0, maxLength = 4096, description = "Human-readable finding message.")
            String message,
            @JsonProperty("focus_iri")
            @Param(nullable = true, minLength = 0, maxLength = 4096, description = "Focus entity IRI.")
            String focusIri,
            @Param(nullable = true, minLength = 0, maxLength = 1024, description = "Finding location.")
            String location,
            @JsonProperty("entity_iri")
            @Param(nullable = true, minLength = 0, maxLength = 4096, description = "Affected entity IRI.")
            String entityIri,
            @Param(nullable = true, anyOf = {String.class, AxiomSummaryOutput.class}, minLength = 0, maxLength = 65536,
                    description = "Affected axiom rendering or summary.")
            Object axiom,
            @Param(nullable = true, minLength = 0, maxLength = 4096, description = "Related file or property path.")
            String path,
            @JsonProperty("rule_id")
            @Param(nullable = true, minLength = 0, maxLength = 128, description = "Rule or check identifier.")
            String ruleId,
            @Param(nullable = true, jsonDepth = 3, description = "Applied waiver metadata when waived.")
            Map<String, Object> waiver,
            @Param(nullable = true, jsonDepth = 3, description = "Structured stage-specific finding details.")
            Map<String, Object> details) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PreflightStageOutput(
            @Param(minLength = 0, maxLength = 64, description = "QC stage identifier.")
            String stage,
            @Param(minLength = 0, maxLength = 64, description = "Alternate stage name.")
            String name,
            @Param(description = "True when this stage ran.")
            Boolean ran,
            @Param(minLength = 0, maxLength = 64, description = "Stage verdict (pass, warn, fail, skip).")
            String verdict,
            @Param(description = "True when this stage encountered an execution error.")
            Boolean error,
            @Param(minLength = 0, maxLength = 64, description = "Stage status string.")
            String status,
            @Param(description = "True when this stage is required by project policy.")
            Boolean required,
            @Param(nullable = true, minLength = 0, maxLength = 1024, description = "Reason for skip or failure.")
            String reason,
            @Param(nullable = true, minLength = 0, maxLength = 4096, description = "Human-readable stage message.")
            String message,
            @Param(minLength = 0, maxLength = 4096, description = "Stage summary text.")
            String summary,
            @JsonProperty("duration_ms")
            @Param(min = 0, max = 3_600_000, description = "Stage elapsed time in milliseconds.")
            Long durationMs,
            @Param(maxItems = 1000, description = "Findings emitted by this stage.")
            List<PreflightFindingOutput> findings,
            @Param(nullable = true, description = "Structured stage-specific summary details.")
            @SchemaCustomizer.Use(StageDetailsCustomizer.class)
            Map<String, Object> details) {
    }

    public static final class StageDetailsCustomizer implements SchemaCustomizer {
        @Override
        public Map<String, Object> customize(Map<String, Object> generated) {
            Map<String, Object> detailVal = finiteDetailValue(3);
            Map<String, Object> checkSchema = new java.util.LinkedHashMap<>();
            checkSchema.put("type", "object");
            checkSchema.put("additionalProperties", detailVal);
            Map<String, Object> props = new java.util.LinkedHashMap<>();
            props.put("checks", Map.of("anyOf", List.of(
                    Map.of("type", "array", "items", checkSchema, "maxItems", 1000),
                    Map.of("type", "object", "maxProperties", 64,
                            "additionalProperties", Map.of("type", "integer", "minimum", 0, "maximum", 1_000_000)))));
            Map<String, Object> out = new java.util.LinkedHashMap<>();
            out.put("type", "object");
            out.put("properties", props);
            out.put("additionalProperties", detailVal);
            return ImmutableJson.map(out);
        }

        private static Map<String, Object> finiteDetailValue(int depth) {
            if (depth <= 0) {
                return Map.of("anyOf", List.of(
                        Map.of("type", "string"),
                        Map.of("type", "number"),
                        Map.of("type", "boolean"),
                        Map.of("type", "null")));
            }
            Map<String, Object> child = finiteDetailValue(depth - 1);
            return Map.of("anyOf", List.of(
                    Map.of("type", "string"),
                    Map.of("type", "number"),
                    Map.of("type", "boolean"),
                    Map.of("type", "null"),
                    Map.of("type", "object", "additionalProperties", child),
                    Map.of("type", "array", "items", child)));
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ValidationSnapshotOutput(
            @Param(nullable = true, minLength = 0, maxLength = 64, description = "Validation snapshot mode.")
            String mode,
            @JsonProperty("same_snapshot")
            @Param(description = "True when all stages ran against the identical isolated snapshot.")
            Boolean sameSnapshot,
            @JsonProperty("semantic_fingerprint")
            @Param(nullable = true, minLength = 0, maxLength = 128, description = "Snapshot semantic fingerprint.")
            String semanticFingerprint,
            @JsonProperty("closure_fingerprint")
            @Param(nullable = true, minLength = 0, maxLength = 128, description = "Snapshot imports closure fingerprint.")
            String closureFingerprint,
            @Param(maxItems = 64, description = "Stages evaluated on this snapshot.")
            @Items(minLength = 0, maxLength = 64)
            List<String> stages) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PreflightDetailsOutput(
            @JsonProperty("fail_on")
            @Param(minLength = 0, maxLength = 64, description = "Configured fail_on severity threshold.")
            String failOn,
            @JsonProperty("missing_required_stages")
            @Param(maxItems = 64, description = "Required policy stages that did not run.")
            @Items(minLength = 0, maxLength = 64)
            List<String> missingRequiredStages) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PolicyEffectOutput(
            @Param(required = true, minLength = 1, maxLength = 128, description = "Policy rule path that took effect.")
            String rule,
            @Param(required = true,
                    enumValues = {"skipped", "severity_overridden", "defaulted", "waived", "enforced",
                            "filtered", "configured", "applied"},
                    description = "Effect kind applied by the policy rule.")
            String effect,
            @Param(required = true, maxItems = 256, description = "Items affected by this policy rule.")
            @Items(minLength = 1, maxLength = 512)
            List<String> items,
            @Param(minLength = 1, maxLength = 512, description = "Reason explaining the policy effect.")
            String reason) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PreflightOutput(
            @Param(minLength = 0, maxLength = 64, description = "Overall preflight gate outcome.")
            String gate,
            @JsonProperty("baseline_gate")
            @Param(nullable = true, minLength = 0, maxLength = 64, description = "Baseline gate outcome before candidate changes.")
            String baselineGate,
            @Param(description = "True when candidate changes introduced a regression relative to baseline.")
            Boolean regression,
            @JsonProperty("preexisting_failing_stages")
            @Param(maxItems = 64, description = "Stages already failing before candidate changes.")
            @Items(minLength = 0, maxLength = 64)
            List<String> preexistingFailingStages,
            @JsonProperty("newly_failing_stages")
            @Param(maxItems = 64, description = "Stages newly failing after candidate changes.")
            @Items(minLength = 0, maxLength = 64)
            List<String> newlyFailingStages,
            @JsonProperty("baseline_inconsistent")
            @Param(description = "True when the baseline ontology was already inconsistent.")
            Boolean baselineInconsistent,
            @JsonProperty("inconsistency_explanation")
            @Param(nullable = true, description = "Inconsistency justification when the candidate snapshot is inconsistent.")
            InconsistencyExplanationOutput inconsistencyExplanation,
            @JsonProperty("policy_loaded")
            @Param(description = "True when a project policy governed preflight evaluation.")
            Boolean policyLoaded,
            @JsonProperty("plugin_version")
            @Param(nullable = true, minLength = 0, maxLength = 128, description = "Server version string.")
            String pluginVersion,
            @JsonProperty("policy_digest")
            @Param(nullable = true, minLength = 0, maxLength = 128, description = "SHA-256 digest of the effective project policy.")
            String policyDigest,
            @JsonProperty("project_id")
            @Param(nullable = true, minLength = 0, maxLength = 128, description = "Project identifier from project.yaml.")
            String projectId,
            @JsonProperty("policy_path")
            @Param(nullable = true, minLength = 0, maxLength = 4096, description = "Loaded project policy file path.")
            String policyPath,
            @JsonProperty("project_root")
            @Param(nullable = true, minLength = 0, maxLength = 4096, description = "Resolved project root directory.")
            String projectRoot,
            @JsonProperty("resolved_assets")
            @Param(nullable = true, jsonDepth = 3, description = "Resolved policy-referenced asset paths and digests.")
            Map<String, Object> resolvedAssets,
            @Param(nullable = true, minLength = 0, maxLength = 128, description = "Execution surface identifier.")
            String surface,
            @JsonProperty("graph_mode")
            @Param(nullable = true, minLength = 0, maxLength = 64, description = "Graph evaluation mode used for QC stages.")
            String graphMode,
            @JsonProperty("rule_validation")
            @Param(nullable = true, jsonDepth = 3, description = "SWRL rule validation summary when evaluated.")
            Map<String, Object> ruleValidation,
            @JsonProperty("semantic_fingerprint")
            @Param(nullable = true, minLength = 0, maxLength = 128, description = "Candidate ontology semantic fingerprint.")
            String semanticFingerprint,
            @JsonProperty("rdf_dataset_fingerprint")
            @Param(nullable = true, minLength = 0, maxLength = 128, description = "Canonical RDF dataset fingerprint.")
            String rdfDatasetFingerprint,
            @JsonProperty("rdf_dataset_identity")
            @Param(nullable = true, description = "Full canonical RDF dataset identity metadata.")
            RdfDatasetIdentityOutput rdfDatasetIdentity,
            @JsonProperty("fingerprint_stability")
            @Param(nullable = true, minLength = 0, maxLength = 64, description = "Fingerprint stability classification.")
            String fingerprintStability,
            @JsonProperty("release_stable")
            @Param(description = "True when fingerprints are release-stable across restarts.")
            Boolean releaseStable,
            @JsonProperty("fingerprint_warnings")
            @Param(maxItems = 1000, description = "Warnings affecting fingerprint determinism.")
            @Items(minLength = 0, maxLength = 1024)
            List<String> fingerprintWarnings,
            @Param(nullable = true, minLength = 0, maxLength = 128, description = "Reasoner used during preflight.")
            String reasoner,
            @JsonProperty("required_stages")
            @Param(maxItems = 64, description = "Stages required by policy.")
            @Items(minLength = 0, maxLength = 64)
            List<String> requiredStages,
            @JsonProperty("stages_ran")
            @Param(min = 0, max = 1000, description = "Count of preflight stages executed.")
            Integer stagesRan,
            @JsonProperty("stages_skipped")
            @Param(min = 0, max = 1000, description = "Count of preflight stages skipped.")
            Integer stagesSkipped,
            @JsonProperty("fail_on")
            @Param(minLength = 0, maxLength = 64, description = "Configured severity threshold for failure.")
            String failOn,
            @Param(description = "True when preflight passed.")
            Boolean passed,
            @Param(maxItems = 64, description = "Per-stage preflight reports.")
            List<PreflightStageOutput> stages,
            @Param(maxItems = 1000, description = "Aggregated preflight findings across stages.")
            List<PreflightFindingOutput> findings,
            @JsonProperty("missing_required_stages")
            @Param(maxItems = 64, description = "Required stages that did not execute.")
            @Items(minLength = 0, maxLength = 64)
            List<String> missingRequiredStages,
            @JsonProperty("satisfiability_checked")
            @Param(description = "True when class satisfiability was checked.")
            Boolean satisfiabilityChecked,
            @Param(minLength = 0, maxLength = 64, description = "Preflight status string.")
            String status,
            @JsonProperty("duration_ms")
            @Param(min = 0, max = 3_600_000, description = "Total preflight wall-clock duration in milliseconds.")
            Long durationMs,
            @JsonProperty("findings_truncated")
            @Param(description = "True when findings list was truncated.")
            Boolean findingsTruncated,
            @Param(description = "True when strict validation mode was active.")
            Boolean strict,
            @JsonProperty("snapshot_consistent")
            @Param(description = "True when the candidate snapshot was logically consistent.")
            Boolean snapshotConsistent,
            @Param(jsonDepth = 2, description = "Error count integer or structured error rows.")
            Object errors,
            @Param(min = 0, max = 1_000_000, description = "Warning count.")
            Integer warnings,
            @Param(min = 0, max = 1_000_000, description = "Informational finding count.")
            Integer info,
            @Param(maxItems = 100, description = "Generated artifact paths or summaries.")
            @Items(jsonDepth = 3)
            List<Object> artifacts,
            @JsonProperty("policy_effects")
            @Param(maxItems = 256, description = "Explicit record of policy rules that skipped, filtered, or configured stages.")
            List<PolicyEffectOutput> policyEffects,
            @JsonProperty("validation_snapshot")
            @Param(nullable = true, description = "Metadata identifying the isolated validation snapshot.")
            ValidationSnapshotOutput validationSnapshot,
            @Param(nullable = true, description = "Additional gate threshold details.")
            PreflightDetailsOutput details) {
    }
}
