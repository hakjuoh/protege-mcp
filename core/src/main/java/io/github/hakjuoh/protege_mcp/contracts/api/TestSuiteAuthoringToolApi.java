package io.github.hakjuoh.protege_mcp.contracts.api;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.github.hakjuoh.protege_mcp.contracts.schema.Items;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;

/** Shared live + headless contract for ABox fixture scaffolding and verification suite authoring. */
public interface TestSuiteAuthoringToolApi {

    @McpTool(
            tool = BuiltInTool.SCAFFOLD_ABOX_FIXTURE,
            title = "Scaffold ABox Fixture",
            description = "Scaffold a project-confined ABox fixture ontology from typed individual "
                    + "specifications, validating TBox term references, optionally enforcing "
                    + "AllDifferent (non-UNA), running isolated reasoner/SHACL checks, and "
                    + "atomically writing a round-trip verified RDF/OWL file when dry_run=false "
                    + "and confirm=true.")
    ScaffoldAboxFixtureOutput scaffoldAboxFixture(ScaffoldAboxFixtureInput input);

    @McpTool(
            tool = BuiltInTool.ADD_TEST_SUITE,
            title = "Add Test Suite",
            description = "Register a positive validation.test_suites entry in "
                    + ".protege-mcp/project.yaml, validating the patched policy against schema "
                    + "rules, optionally running an isolated HermiT/SHACL/CQ dry-run check, and "
                    + "atomically updating project.yaml when dry_run=false and confirm=true.")
    SuiteRegistrationOutput addTestSuite(AddTestSuiteInput input);

    @McpTool(
            tool = BuiltInTool.ADD_CONFLICT_SUITE,
            title = "Add Conflict Suite",
            description = "Register a negative validation.conflict_suites entry in "
                    + ".protege-mcp/project.yaml, validating the patched policy, optionally "
                    + "verifying that the invalid fixture triggers the expected reasoner "
                    + "inconsistency or SHACL violation, and atomically updating project.yaml "
                    + "when dry_run=false and confirm=true.")
    SuiteRegistrationOutput addConflictSuite(AddConflictSuiteInput input);

    // ---- Inputs -------------------------------------------------------------------------------

    record ScaffoldAboxFixtureInput(
            @Param(required = true, maxItems = 200,
                    description = "Individuals to scaffold with their asserted types, property assertions, and annotations.")
            List<IndividualInput> individuals,

            @JsonProperty("extra_assertions")
            @Param(maxItems = 200,
                    description = "Additional ABox assertions (object/data property assertions or negative assertions) linking scaffolded individuals.")
            List<ExtraAssertionSpec> extraAssertions,

            @JsonProperty("ontology_iri")
            @Param(minLength = 1, maxLength = 2048,
                    description = "Optional ontology IRI for the generated ABox fixture.")
            String ontologyIri,

            @JsonProperty("imports_active")
            @Param(description = "Add owl:imports pointing to the active ontology IRI (default true).")
            Boolean importsActive,

            @JsonProperty("all_different")
            @Param(description = "Add owl:AllDifferent across all scaffolded individuals (default true).")
            Boolean allDifferent,

            @JsonProperty("allow_undeclared")
            @Param(description = "Allow referencing TBox classes/properties not yet declared in the active closure (default false).")
            Boolean allowUndeclared,

            @Param(minLength = 1, maxLength = 64,
                    enumValues = {"turtle", "rdf_xml", "owl_xml", "manchester", "functional"},
                    description = "Serialization format for the ABox fixture (default turtle).")
            String format,

            @JsonProperty("shacl_paths")
            @Param(maxItems = 32,
                    description = "Optional project-relative SHACL shape file paths to validate the scaffolded fixture against.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> shaclPaths,

            @Param(minLength = 1, maxLength = 4096,
                    description = "Project-confined output file path (required when dry_run=false).")
            String output,

            @JsonProperty("dry_run")
            @Param(description = "When true (default), return serialized preview and isolated check results without writing.")
            Boolean dryRun,

            @Param(description = "Allow overwriting an existing fixture file (default false).")
            Boolean overwrite,

            @Param(description = "Must be true when dry_run=false to write the fixture file.")
            Boolean confirm,

            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional project policy path for project-root confinement.")
            String policyPath,

            @JsonProperty("timeout_ms")
            @Param(min = 100, max = 300_000,
                    description = "Isolated reasoner/SHACL check budget in milliseconds (default 30000).")
            Integer timeoutMs) {
    }

    record IndividualInput(
            @Param(required = true, minLength = 1, maxLength = 2048, description = "Individual IRI or local identifier.") String id,
            @Param(maxItems = 32, description = "Asserted class IRIs or Manchester expressions.") @Items(minLength = 1, maxLength = 2048) List<String> types,
            @Param(minLength = 1, maxLength = 2048, description = "Optional rdfs:label.") String label,
            @Param(maxItems = 64, description = "Optional annotation assertions.") List<PropertyValue> annotations,
            @JsonProperty("object_properties") @Param(maxItems = 128, description = "Object property assertions.") List<PropertyValue> objectProperties,
            @JsonProperty("data_properties") @Param(maxItems = 128, description = "Data property assertions.") List<PropertyValue> dataProperties) {
    }

    record PropertyValue(
            @Param(required = true, minLength = 1, maxLength = 2048, description = "Property IRI or CURIE.") String property,
            @Param(required = true, minLength = 0, maxLength = 4096, description = "Target individual IRI/id or literal value.") String value,
            @Param(minLength = 1, maxLength = 2048, description = "Optional literal datatype IRI or CURIE.") String datatype,
            @Param(minLength = 1, maxLength = 64, description = "Optional BCP-47 language tag.") String lang) {
    }

    record ExtraAssertionSpec(
            @Param(required = true, minLength = 1, maxLength = 64,
                    enumValues = {"negative_object_property_assertion", "negative_data_property_assertion",
                            "same_individual", "different_individuals"},
                    description = "Assertion kind.")
            String kind,
            @Param(minLength = 1, maxLength = 2048, description = "Property IRI or CURIE for negative assertions.") String property,
            @Param(minLength = 1, maxLength = 2048, description = "Subject individual IRI or id.") String subject,
            @Param(minLength = 1, maxLength = 2048, description = "Object individual IRI or id.") String object,
            @Param(minLength = 0, maxLength = 4096, description = "Literal value for negative data assertions.") String value,
            @Param(minLength = 1, maxLength = 2048, description = "Optional literal datatype.") String datatype,
            @Param(minLength = 1, maxLength = 64, description = "Optional language tag.") String lang,
            @Param(maxItems = 100, description = "Individual IRIs/ids for same_individual or different_individuals.") @Items(minLength = 1, maxLength = 2048) List<String> individuals) {
    }

    record AddTestSuiteInput(
            @Param(required = true, minLength = 1, maxLength = 64, description = "Unique test suite identifier (^[A-Za-z0-9._-]+$).")
            String id,
            @JsonProperty("data_paths")
            @Param(required = true, maxItems = 64, description = "Project-relative paths or glob patterns to positive ABox fixture files.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> dataPaths,
            @Param(minLength = 1, maxLength = 256, description = "Optional domain grouping label.")
            String domain,
            @Param(minLength = 1, maxLength = 2048, description = "Optional suite description.")
            String description,
            @JsonProperty("shacl_paths")
            @Param(maxItems = 32, description = "Optional project-relative SHACL shape file paths evaluated against this test suite.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> shaclPaths,
            @JsonProperty("cq_convention")
            @Param(minLength = 1, maxLength = 64, enumValues = {"robot-sparql-dir"},
                    description = "Optional CQ store convention for suite-scoped CQs (robot-sparql-dir).")
            String cqConvention,
            @JsonProperty("cq_path")
            @Param(minLength = 1, maxLength = 4096, description = "Optional relative path to suite CQs.")
            String cqPath,
            @Param(minLength = 1, maxLength = 64, enumValues = {"release", "provisional"},
                    description = "Gate severity tier (default release).")
            String tier,
            @JsonProperty("graph_mode")
            @Param(minLength = 1, maxLength = 64, enumValues = {"auto", "asserted", "entailed", "both"},
                    description = "Graph evaluation mode (default auto).")
            String graphMode,
            @JsonProperty("private_data")
            @Param(description = "Whether fixture data is private (default true).")
            Boolean privateData,
            @Param(description = "Replace an existing suite with the same id (default false).")
            Boolean overwrite,
            @Param(description = "Run an isolated dry-run verification of the suite before saving (default true).")
            Boolean verify,
            @JsonProperty("require_passing")
            @Param(description = "Refuse writing if verify=true and the suite fails (default true).")
            Boolean requirePassing,
            @JsonProperty("dry_run")
            @Param(description = "When true (default), validate and verify without writing project.yaml.")
            Boolean dryRun,
            @Param(description = "Must be true when dry_run=false to write project.yaml.")
            Boolean confirm,
            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096, description = "Optional explicit project policy path.")
            String policyPath,
            @JsonProperty("timeout_ms")
            @Param(min = 100, max = 300_000, description = "Isolated suite verification budget in milliseconds (default 30000).")
            Integer timeoutMs) {
    }

    record AddConflictSuiteInput(
            @Param(required = true, minLength = 1, maxLength = 64, description = "Unique conflict suite identifier (^[A-Za-z0-9._-]+$).")
            String id,
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Project-relative path to the negative ABox fixture.")
            String path,
            @JsonProperty("expected_failure")
            @Param(required = true, minLength = 1, maxLength = 64,
                    enumValues = {"inconsistent", "shacl_violation", "either"},
                    description = "Expected failure mode proving the negative fixture is rejected.")
            String expectedFailure,
            @Param(minLength = 1, maxLength = 2048, description = "Optional conflict suite description.")
            String description,
            @JsonProperty("shacl_paths")
            @Param(maxItems = 32, description = "Optional project-relative SHACL shape file paths evaluated when expected_failure involves shacl_violation.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> shaclPaths,
            @Param(minLength = 1, maxLength = 64, enumValues = {"release", "provisional"},
                    description = "Gate severity tier (default release).")
            String tier,
            @JsonProperty("private_data")
            @Param(description = "Whether fixture data is private (default true).")
            Boolean privateData,
            @Param(description = "Replace an existing suite with the same id (default false).")
            Boolean overwrite,
            @Param(description = "Run an isolated dry-run verification of the conflict suite before saving (default true).")
            Boolean verify,
            @JsonProperty("require_passing")
            @Param(description = "Refuse writing if verify=true and the bad fixture is accepted (default true).")
            Boolean requirePassing,
            @JsonProperty("dry_run")
            @Param(description = "When true (default), validate and verify without writing project.yaml.")
            Boolean dryRun,
            @Param(description = "Must be true when dry_run=false to write project.yaml.")
            Boolean confirm,
            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096, description = "Optional explicit project policy path.")
            String policyPath,
            @JsonProperty("timeout_ms")
            @Param(min = 100, max = 300_000, description = "Isolated conflict verification budget in milliseconds (default 30000).")
            Integer timeoutMs) {
    }

    // ---- Outputs ------------------------------------------------------------------------------

    record ScaffoldAboxFixtureOutput(
            @JsonProperty("ontology_iri")
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Ontology IRI of the generated ABox fixture.")
            String ontologyIri,
            @Param(required = true, minLength = 1, maxLength = 64, description = "Serialization format used.")
            String format,
            @JsonProperty("individual_count")
            @Param(required = true, min = 0, max = 10_000, description = "Number of scaffolded individuals.")
            int individualCount,
            @JsonProperty("axiom_count")
            @Param(required = true, min = 0, max = 1_000_000, description = "Total axioms emitted in the fixture.")
            int axiomCount,
            @JsonProperty("all_different_applied")
            @Param(required = true, description = "True when owl:AllDifferent was added across individuals.")
            boolean allDifferentApplied,
            @JsonProperty("unresolved_references")
            @Param(required = true, maxItems = 500, description = "Referenced TBox terms not found in the active closure.")
            @Items(minLength = 1, maxLength = 2048)
            List<String> unresolvedReferences,
            @JsonProperty("serialized_preview")
            @Param(required = true, minLength = 0, maxLength = 32_768, description = "Bounded preview of the serialized RDF/OWL fixture.")
            String serializedPreview,
            @JsonProperty("preview_truncated")
            @Param(required = true, description = "True when serialized_preview was truncated.")
            boolean previewTruncated,
            @JsonProperty("round_trip_class")
            @Param(required = true, minLength = 1, maxLength = 64, description = "Round-trip verification equivalence class.")
            String roundTripClass,
            @Param(required = true, minLength = 1, maxLength = 128, description = "SHA-256 digest of the serialized fixture bytes.")
            String sha256,
            @Param(required = true, min = 0, max = 100_000_000, description = "Serialized byte size of the fixture.")
            int bytes,
            @Param(required = true, description = "Isolated reasoner and SHACL validation results.")
            ScaffoldChecks checks,
            @Param(required = true, description = "True when the fixture file was written to disk.")
            boolean written,
            @JsonProperty("output_path")
            @Param(nullable = true, minLength = 0, maxLength = 4096, description = "Written file path when written=true, or null.")
            String outputPath,
            @JsonProperty("review_required")
            @Param(required = true, description = "True when unresolved references or check failures require review.")
            boolean reviewRequired) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ScaffoldChecks(
            @Param(required = true, description = "True when isolated reasoner checks ran.")
            boolean checked,
            @Param(description = "True when the combined TBox+ABox closure was consistent.")
            Boolean consistent,
            @JsonProperty("unsatisfiable_class_count")
            @Param(min = 0, max = 100_000, description = "Count of unsatisfiable classes under the combined closure.")
            Integer unsatisfiableClassCount,
            @JsonProperty("shacl_checked")
            @Param(required = true, description = "True when SHACL validation ran.")
            boolean shaclChecked,
            @JsonProperty("shacl_conforms")
            @Param(description = "True when the scaffolded fixture conformed to all SHACL shapes.")
            Boolean shaclConforms,
            @JsonProperty("shacl_violation_count")
            @Param(min = 0, max = 100_000, description = "Number of SHACL violations detected.")
            Integer shaclViolationCount) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record SuiteRegistrationOutput(
            @JsonProperty("suite_id")
            @Param(required = true, minLength = 1, maxLength = 64, description = "Registered suite identifier.")
            String suiteId,
            @JsonProperty("suite_kind")
            @Param(required = true, minLength = 1, maxLength = 32, description = "Policy section updated: test_suites or conflict_suites.")
            String suiteKind,
            @JsonProperty("policy_path")
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Path to the project policy file.")
            String policyPath,
            @JsonProperty("policy_valid")
            @Param(required = true, description = "True when the patched project policy passed schema and semantic validation.")
            boolean policyValid,
            @JsonProperty("policy_digest")
            @Param(nullable = true, minLength = 0, maxLength = 128, description = "SHA-256 digest of the candidate/written policy, or null.")
            String policyDigest,
            @Param(required = true, description = "True when project.yaml was updated on disk.")
            boolean written,
            @JsonProperty("dry_run")
            @Param(required = true, description = "True when invoked in dry-run preview mode.")
            boolean dryRun,
            @Param(required = true, description = "True when isolated verification ran.")
            boolean verified,
            @JsonProperty("verification_passed")
            @Param(description = "True when isolated suite verification passed.")
            Boolean verificationPassed,
            @JsonProperty("verification_verdict")
            @Param(minLength = 1, maxLength = 32, description = "Normalized verification verdict.")
            String verificationVerdict,
            @JsonProperty("verification_details")
            @Param(description = "Compact structured details from the verification stage.")
            VerificationDetails verificationDetails,
            @JsonProperty("review_required")
            @Param(required = true, description = "True when verification did not pass and requires review.")
            boolean reviewRequired) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record VerificationDetails(
            @Param(nullable = true, minLength = 0, maxLength = 64, description = "Stage status string, or null.")
            String status,
            @Param(description = "True when the suite check passed.")
            Boolean passed,
            @Param(nullable = true, minLength = 0, maxLength = 64, description = "Suite verdict label, or null.")
            String verdict,
            @JsonProperty("detected_by")
            @Param(nullable = true, minLength = 0, maxLength = 64, description = "Detector that caught the conflict (reasoner/shacl), or null.")
            String detectedBy,
            @JsonProperty("shacl_violation_count")
            @Param(min = 0, max = 100_000, description = "SHACL violation count observed.")
            Integer shaclViolationCount,
            @JsonProperty("violation_count")
            @Param(min = 0, max = 100_000, description = "Total violation count observed.")
            Integer violationCount,
            @JsonProperty("rule_id")
            @Param(nullable = true, minLength = 0, maxLength = 128, description = "Primary violated rule identifier, or null.")
            String ruleId,
            @JsonProperty("finding_code")
            @Param(nullable = true, minLength = 0, maxLength = 128, description = "Primary finding code, or null.")
            String findingCode) {
    }
}
