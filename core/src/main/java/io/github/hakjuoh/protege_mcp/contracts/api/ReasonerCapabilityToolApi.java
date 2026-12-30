package io.github.hakjuoh.protege_mcp.contracts.api;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import io.github.hakjuoh.protege_mcp.contracts.ImmutableJson;
import io.github.hakjuoh.protege_mcp.contracts.schema.Items;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.contracts.schema.SchemaCustomizer;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;
import io.github.hakjuoh.protege_mcp.reasoner.ReasonerCapabilityReport;

/**
 * Shared Live + Headless MCP tool contracts for exact reasoner capability reporting and
 * non-executing SWRL rule validation ({@code get_reasoner_capabilities}, {@code validate_rules}).
 */
public interface ReasonerCapabilityToolApi {

    String SHA256_PATTERN = "^sha256:[0-9a-f]{64}$";
    String CODE_PATTERN = "^[a-z][a-z0-9_]{0,63}$";

    @McpTool(
            tool = BuiltInTool.GET_REASONER_CAPABILITIES,
            title = "Get Reasoner Capabilities",
            description = "Report the selected (or explicitly named) reasoner identity and fail-closed "
                    + "OWL/SWRL capabilities for an exact reviewed runtime-code and semantic "
                    + "configuration tuple.",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = false
    )
    ReasonerCapabilityReportOutput getReasonerCapabilities(GetReasonerCapabilitiesInput input);

    @McpTool(
            tool = BuiltInTool.VALIDATE_RULES,
            title = "Validate Rules",
            description = "Validate every captured SWRL atom and built-in without executing rules. "
                    + "Reports body-variable safety separately from reasoner-profile DL-safety "
                    + "evidence with bounded snapshot-bound pagination.",
            readOnly = true,
            destructive = false,
            idempotent = true,
            openWorld = false
    )
    ValidateRulesOutput validateRules(ValidateRulesInput input);

    // ---- Inputs ----

    record GetReasonerCapabilitiesInput(
            @Param(minLength = 1, maxLength = 512,
                    description = "Optional reasoner id or display name (see list_reasoners). "
                            + "When omitted, reports the currently selected reasoner without switching.")
            String reasoner) {
    }

    record ValidateRulesInput(
            @JsonProperty("include_imports")
            @Param(description = "Include SWRL rules from imported ontologies (default false).")
            Boolean includeImports,

            @Param(min = 0, max = 2_000,
                    description = "Zero-based pagination offset into the rule list (default 0).")
            Integer offset,

            @Param(min = 1, max = 10,
                    description = "Maximum rules to validate per page (1-10).")
            Integer limit,

            @JsonProperty("snapshot_fingerprint")
            @Param(pattern = SHA256_PATTERN,
                    description = "Optional snapshot fingerprint from a prior page to ensure pagination consistency.")
            String snapshotFingerprint) {
    }

    // ---- Shared outputs ----

    record ReasonerIdentityOutput(
            @JsonProperty("factory_id")
            @Param(required = true, minLength = 1, maxLength = 4096,
                    description = "Reasoner factory identifier registered with the host.")
            String factoryId,

            @JsonProperty("factory_class")
            @Param(required = true, minLength = 1, maxLength = 4096,
                    description = "Fully qualified Java class name of the reasoner factory.")
            String factoryClass,

            @JsonProperty("factory_binary_digest")
            @Param(required = true,
                    description = "SHA-256 digest of the reasoner factory binary, or 'unknown'.")
            @SchemaCustomizer.Use(DigestOrUnknownCustomizer.class)
            String factoryBinaryDigest,

            @JsonProperty("reviewed_code_digest")
            @Param(required = true,
                    description = "SHA-256 digest across reviewed runtime code scopes, or 'unknown'.")
            @SchemaCustomizer.Use(DigestOrUnknownCustomizer.class)
            String reviewedCodeDigest,

            @JsonProperty("reviewed_code_scopes")
            @Param(required = true, minItems = 0, maxItems = 16, uniqueItems = true,
                    description = "Package/resource scopes hashed into reviewed_code_digest.")
            @Items(minLength = 1, maxLength = 4096)
            List<String> reviewedCodeScopes,

            @JsonProperty("reviewed_code_class_count")
            @Param(required = true, min = 0, max = 6_000,
                    description = "Number of class files hashed within the reviewed code scopes.")
            int reviewedCodeClassCount,

            @JsonProperty("reasoner_name")
            @Param(required = true, minLength = 1, maxLength = 4096,
                    description = "Human-readable reasoner display name.")
            String reasonerName,

            @JsonProperty("implementation_version")
            @Param(required = true, minLength = 1, maxLength = 128,
                    description = "Reasoner implementation version string.")
            String implementationVersion,

            @JsonProperty("configuration_class")
            @Param(required = true, minLength = 1, maxLength = 4096,
                    description = "Fully qualified Java class name of the OWLReasonerConfiguration.")
            String configurationClass,

            @JsonProperty("configuration_binary_digest")
            @Param(required = true,
                    description = "SHA-256 digest of the configuration class binary, or 'unknown'.")
            @SchemaCustomizer.Use(DigestOrUnknownCustomizer.class)
            String configurationBinaryDigest,

            @JsonProperty("configuration_profile")
            @Param(required = true,
                    enumValues = {"owlapi_standard", "factory_default", "custom", "unrecognized"},
                    description = "Classified configuration profile category.")
            String configurationProfile,

            @JsonProperty("configuration_digest")
            @Param(required = true, pattern = SHA256_PATTERN,
                    description = "SHA-256 digest of the full captured reasoner configuration.")
            String configurationDigest,

            @JsonProperty("semantic_configuration_digest")
            @Param(required = true, pattern = SHA256_PATTERN,
                    description = "SHA-256 digest of semantically relevant configuration options.")
            String semanticConfigurationDigest,

            @JsonProperty("timeout_ms")
            @Param(required = true, min = -2, max = Long.MAX_VALUE,
                    description = "Configured reasoner timeout in milliseconds (-1/0 unlimited, -2 unavailable).")
            long timeoutMs,

            @JsonProperty("progress_monitor_class")
            @Param(required = true, minLength = 1, maxLength = 4096,
                    description = "Configured progress monitor class name or 'none'.")
            String progressMonitorClass,

            @JsonProperty("fresh_entity_policy")
            @Param(required = true, minLength = 1, maxLength = 128,
                    description = "OWLAPI FreshEntityPolicy configured for this reasoner.")
            String freshEntityPolicy,

            @JsonProperty("individual_node_set_policy")
            @Param(required = true, minLength = 1, maxLength = 128,
                    description = "OWLAPI IndividualNodeSetPolicy configured for this reasoner.")
            String individualNodeSetPolicy,

            @JsonProperty("buffering_mode")
            @Param(required = true, enumValues = {"buffering", "non_buffering"},
                    description = "OWLAPI buffering mode for this reasoner.")
            String bufferingMode,

            @JsonProperty("configuration_source")
            @Param(required = true, minLength = 1, maxLength = 128,
                    description = "Origin of the captured reasoner configuration.")
            String configurationSource,

            @JsonProperty("profile_key")
            @Param(required = true, pattern = SHA256_PATTERN,
                    description = "SHA-256 key uniquely identifying this runtime reasoner profile tuple.")
            String profileKey) {
    }

    record CapabilityEntry(
            @Param(required = true,
                    description = "Capability identifier within the closed vocabulary.")
            String id,

            @Param(required = true,
                    enumValues = {"supported", "unsupported", "unknown", "untested"},
                    description = "Support status for this capability.")
            String status,

            @Param(required = true, minLength = 1, maxLength = 1024,
                    description = "Evidence basis for the reported support status.")
            String evidence) {
    }

    record BuiltinCapabilityEntry(
            @Param(required = true,
                    description = "SWRL built-in IRI within the closed pure built-in vocabulary.")
            String iri,

            @Param(required = true,
                    enumValues = {"supported", "unsupported", "unknown", "untested"},
                    description = "Support status for this built-in IRI.")
            String status,

            @Param(required = true, minLength = 1, maxLength = 1024,
                    description = "Evidence basis for the reported built-in status.")
            String evidence) {
    }

    record ReasonerCapabilityReportOutput(
            @JsonProperty("vocabulary_version")
            @Param(required = true, constString = ReasonerCapabilityReport.VOCABULARY_VERSION,
                    description = "Closed capability vocabulary version.")
            String vocabularyVersion,

            @JsonProperty("profile_status")
            @Param(required = true, enumValues = {"reviewed", "unknown"},
                    description = "Whether the reasoner matched an exact reviewed profile or fell back to unknown.")
            String profileStatus,

            @JsonProperty("exact_profile_match")
            @Param(required = true,
                    description = "True when runtime binaries and configuration exactly match a reviewed profile.")
            boolean exactProfileMatch,

            @JsonProperty("capability_digest")
            @Param(required = true, pattern = SHA256_PATTERN,
                    description = "SHA-256 digest binding every advertised capability status and evidence row.")
            String capabilityDigest,

            @Param(required = true,
                    description = "Exact captured runtime identity of the evaluated reasoner.")
            ReasonerIdentityOutput identity,

            @JsonProperty("owl_capabilities")
            @Param(required = true,
                    description = "Complete status table for every OWL reasoning capability in the vocabulary.")
            @SchemaCustomizer.Use(OwlCapabilitiesCustomizer.class)
            List<CapabilityEntry> owlCapabilities,

            @JsonProperty("rule_capabilities")
            @Param(required = true,
                    description = "Complete status table for every SWRL rule-execution capability.")
            @SchemaCustomizer.Use(RuleCapabilitiesCustomizer.class)
            List<CapabilityEntry> ruleCapabilities,

            @JsonProperty("swrl_atom_capabilities")
            @Param(required = true,
                    description = "Complete status table for every SWRL atom category.")
            @SchemaCustomizer.Use(AtomCapabilitiesCustomizer.class)
            List<CapabilityEntry> swrlAtomCapabilities,

            @JsonProperty("swrl_builtin_capabilities")
            @Param(required = true,
                    description = "Complete status table for every pure SWRL built-in IRI.")
            @SchemaCustomizer.Use(BuiltinCapabilitiesCustomizer.class)
            List<BuiltinCapabilityEntry> swrlBuiltinCapabilities,

            @JsonProperty("known_incompatibilities")
            @Param(required = true, maxItems = 64,
                    description = "Known incompatibilities or profile mismatch explanations.")
            @Items(minLength = 1, maxLength = 1024)
            List<String> knownIncompatibilities,

            @JsonProperty("absence_means_supported")
            @Param(required = true, constBoolean = Param.BooleanConst.FALSE,
                    description = "Always false: unlisted capabilities are never assumed supported.")
            boolean absenceMeansSupported) {
    }

    // ---- Validate Rules Outputs ----

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ValidateRulesOutput(
            @JsonProperty("vocabulary_version")
            @Param(required = true, constString = ReasonerCapabilityReport.VOCABULARY_VERSION,
                    description = "Closed capability vocabulary version.")
            String vocabularyVersion,

            @JsonProperty("profile_status")
            @Param(required = true, enumValues = {"reviewed", "unknown"},
                    description = "Whether the reasoner matched an exact reviewed profile or is unknown.")
            String profileStatus,

            @JsonProperty("reasoner_identity")
            @Param(required = true,
                    description = "Captured runtime identity of the reasoner used for compatibility evaluation.")
            ReasonerIdentityOutput reasonerIdentity,

            @JsonProperty("snapshot_fingerprint")
            @Param(required = true, pattern = SHA256_PATTERN,
                    description = "SHA-256 fingerprint of the captured rule corpus snapshot.")
            String snapshotFingerprint,

            @JsonProperty("fingerprint_stability")
            @Param(required = true, enumValues = {"cross_restart", "session_only"},
                    description = "Whether snapshot fingerprints are stable across restarts or session-only.")
            String fingerprintStability,

            @JsonProperty("fingerprint_warnings")
            @Param(required = true, maxItems = 4,
                    description = "Warnings affecting rule fingerprint determinism.")
            @Items(minLength = 1, maxLength = 512)
            List<String> fingerprintWarnings,

            @JsonProperty("executed_rules")
            @Param(required = true, constBoolean = Param.BooleanConst.FALSE,
                    description = "Always false: validate_rules never executes SWRL rules.")
            boolean executedRules,

            @JsonProperty("parsed_every_atom")
            @Param(required = true, constBoolean = Param.BooleanConst.TRUE,
                    description = "Always true when validation succeeds: every atom in the corpus was parsed.")
            boolean parsedEveryAtom,

            @Param(required = true,
                    description = "True when all rules are compatible with the evaluated reasoner profile.")
            boolean compatible,

            @JsonProperty("coverage_complete")
            @Param(required = true,
                    description = "True when no rule has unknown or untested capability status.")
            boolean coverageComplete,

            @JsonProperty("total_rules")
            @Param(required = true, min = 0, max = 2_000,
                    description = "Total unique SWRL rules captured in the snapshot.")
            int totalRules,

            @JsonProperty("supported_rules")
            @Param(required = true, min = 0, max = 2_000,
                    description = "Count of unique rules classified as supported.")
            int supportedRules,

            @JsonProperty("unsupported_rules")
            @Param(required = true, min = 0, max = 2_000,
                    description = "Count of unique rules classified as unsupported.")
            int unsupportedRules,

            @JsonProperty("unknown_rules")
            @Param(required = true, min = 0, max = 2_000,
                    description = "Count of unique rules classified as unknown.")
            int unknownRules,

            @JsonProperty("untested_rules")
            @Param(required = true, min = 0, max = 2_000,
                    description = "Count of unique rules classified as untested.")
            int untestedRules,

            @JsonProperty("incompatible_rule_count")
            @Param(required = true, min = 0, max = 2_000,
                    description = "Total count of rules that are not supported.")
            int incompatibleRuleCount,

            @JsonProperty("incompatible_rule_summaries")
            @Param(required = true, maxItems = 2_000,
                    description = "Compact summaries for every incompatible rule across the entire corpus.")
            List<IncompatibleRuleSummary> incompatibleRuleSummaries,

            @JsonProperty("source_ontology_count")
            @Param(required = true, min = 0, max = 128,
                    description = "Number of source ontologies captured.")
            int sourceOntologyCount,

            @JsonProperty("rule_occurrence_count")
            @Param(required = true, min = 0, max = 2_000,
                    description = "Total rule occurrences before deduplication across source ontologies.")
            int ruleOccurrenceCount,

            @JsonProperty("parsed_atom_count")
            @Param(required = true, min = 0, max = 20_000,
                    description = "Total SWRL atoms parsed across the corpus.")
            int parsedAtomCount,

            @JsonProperty("parsed_argument_count")
            @Param(required = true, min = 0, max = 100_000,
                    description = "Total SWRL atom arguments parsed across the corpus.")
            int parsedArgumentCount,

            @JsonProperty("canonical_utf8_bytes")
            @Param(required = true, min = 0, max = 2_000_000,
                    description = "Canonical serialized UTF-8 byte count of the captured rule corpus.")
            int canonicalUtf8Bytes,

            @JsonProperty("capture_limits")
            @Param(required = true,
                    description = "Hard resource bounds enforced during rule corpus capture.")
            CaptureLimitsOutput captureLimits,

            @Param(required = true, min = 0, max = 2_000,
                    description = "Zero-based pagination offset of this response page.")
            int offset,

            @Param(required = true, min = 0, max = 10,
                    description = "Number of detailed rule records returned in this page.")
            int returned,

            @JsonProperty("next_offset")
            @Param(min = 1, max = 2_000,
                    description = "Next pagination offset when additional rules remain.")
            Integer nextOffset,

            @Param(required = true, maxItems = 10,
                    description = "Detailed per-rule validation entries for this page.")
            List<RuleValidationEntry> rules) {
    }

    record IncompatibleRuleSummary(
            @JsonProperty("rule_id")
            @Param(required = true, pattern = SHA256_PATTERN,
                    description = "Deterministic SHA-256 fingerprint of the incompatible rule.")
            String ruleId,

            @Param(required = true,
                    enumValues = {"supported", "unsupported", "unknown", "untested"},
                    description = "Overall compatibility status of the rule.")
            String status,

            @JsonProperty("source_ontology_count")
            @Param(required = true, min = 0, max = 128,
                    description = "Number of source ontologies containing this rule.")
            int sourceOntologyCount,

            @JsonProperty("finding_count")
            @Param(required = true, min = 0, max = 515,
                    description = "Total validation findings reported for this rule.")
            int findingCount,

            @JsonProperty("finding_codes")
            @Param(required = true, maxItems = 16,
                    description = "Distinct machine-readable finding codes on this rule.")
            @Items(pattern = CODE_PATTERN)
            List<String> findingCodes,

            @JsonProperty("incompatible_predicates")
            @Param(required = true, maxItems = 2,
                    description = "Sample predicates or built-ins causing incompatibility.")
            @Items(minLength = 1, maxLength = 128)
            List<String> incompatiblePredicates) {
    }

    record CaptureLimitsOutput(
            @JsonProperty("source_ontologies")
            @Param(required = true, min = 128, max = 128, description = "Max source ontologies captured.")
            int sourceOntologies,

            @JsonProperty("source_identifier_characters")
            @Param(required = true, min = 4_096, max = 4_096, description = "Max characters per ontology identifier.")
            int sourceIdentifierCharacters,

            @JsonProperty("rule_occurrences")
            @Param(required = true, min = 2_000, max = 2_000, description = "Max total rule occurrences.")
            int ruleOccurrences,

            @JsonProperty("unique_rules")
            @Param(required = true, min = 2_000, max = 2_000, description = "Max deduplicated unique rules.")
            int uniqueRules,

            @JsonProperty("atoms_per_rule")
            @Param(required = true, min = 512, max = 512, description = "Max combined body+head atoms per rule.")
            int atomsPerRule,

            @JsonProperty("total_atoms")
            @Param(required = true, min = 20_000, max = 20_000, description = "Max total atoms across corpus.")
            int totalAtoms,

            @JsonProperty("total_arguments")
            @Param(required = true, min = 100_000, max = 100_000, description = "Max total atom arguments across corpus.")
            int totalArguments,

            @JsonProperty("rule_annotations")
            @Param(required = true, min = 256, max = 256, description = "Max annotations per rule.")
            int ruleAnnotations,

            @JsonProperty("canonical_object_characters")
            @Param(required = true, min = 262_144, max = 262_144, description = "Max canonicalized string characters.")
            int canonicalObjectCharacters,

            @JsonProperty("canonical_object_nodes")
            @Param(required = true, min = 4_096, max = 4_096, description = "Max canonicalized AST nodes.")
            int canonicalObjectNodes,

            @JsonProperty("canonical_object_depth")
            @Param(required = true, min = 128, max = 128, description = "Max canonicalized AST nesting depth.")
            int canonicalObjectDepth,

            @JsonProperty("canonical_utf8_bytes")
            @Param(required = true, min = 2_000_000, max = 2_000_000, description = "Max canonical UTF-8 bytes.")
            int canonicalUtf8Bytes,

            @JsonProperty("capture_millis")
            @Param(required = true, min = 10_000, max = 10_000, description = "Max capture wall-clock budget in ms.")
            int captureMillis) {
    }

    record RuleValidationEntry(
            @JsonProperty("rule_id")
            @Param(required = true, pattern = SHA256_PATTERN,
                    description = "Deterministic SHA-256 fingerprint of this SWRL rule.")
            String ruleId,

            @JsonProperty("fingerprint_stability")
            @Param(required = true, enumValues = {"cross_restart", "session_only"},
                    description = "Stability classification of rule_id.")
            String fingerprintStability,

            @JsonProperty("source_ontology_count")
            @Param(required = true, min = 0, max = 128,
                    description = "Number of source ontologies declaring this rule.")
            int sourceOntologyCount,

            @JsonProperty("sources_truncated")
            @Param(required = true, description = "True when source_ontologies list was truncated.")
            boolean sourcesTruncated,

            @JsonProperty("source_ontologies")
            @Param(required = true, maxItems = 32,
                    description = "Sample source ontology identifiers declaring this rule.")
            @Items(minLength = 1, maxLength = 512)
            List<String> sourceOntologies,

            @Param(required = true,
                    enumValues = {"supported", "unsupported", "unknown", "untested"},
                    description = "Overall support status for this rule.")
            String status,

            @JsonProperty("dl_safety_status")
            @Param(required = true,
                    enumValues = {"supported", "unsupported", "unknown", "untested"},
                    description = "Reasoner-profile DL-safety capability status.")
            String dlSafetyStatus,

            @JsonProperty("dl_safety_basis")
            @Param(required = true, enumValues = {"reasoner_profile_engine_semantics"},
                    description = "Basis for dl_safety_status.")
            String dlSafetyBasis,

            @JsonProperty("dl_safety_note")
            @Param(required = true, minLength = 1, maxLength = 512,
                    description = "Explanation clarifying engine DL-safety vs. syntactic proofs.")
            String dlSafetyNote,

            @JsonProperty("body_variable_safe")
            @Param(required = true,
                    description = "True when every head variable is bound in a non-builtin body atom.")
            boolean bodyVariableSafe,

            @JsonProperty("body_variable_criterion")
            @Param(required = true, minLength = 1, maxLength = 256,
                    description = "Criterion applied to determine body_variable_safe.")
            String bodyVariableCriterion,

            @JsonProperty("missing_body_variable_count")
            @Param(required = true, min = 0, max = 100_000,
                    description = "Count of head variables missing from binding body atoms.")
            int missingBodyVariableCount,

            @JsonProperty("missing_body_variables_truncated")
            @Param(required = true, description = "True when missing_body_variables was truncated.")
            boolean missingBodyVariablesTruncated,

            @JsonProperty("missing_body_variables")
            @Param(required = true, maxItems = 8,
                    description = "Sample head variables not bound in body atoms.")
            @Items(minLength = 1, maxLength = 512)
            List<String> missingBodyVariables,

            @JsonProperty("variable_count")
            @Param(required = true, min = 0, max = 100_000,
                    description = "Total distinct SWRL variables in this rule.")
            int variableCount,

            @JsonProperty("atom_count")
            @Param(required = true, min = 0, max = 512,
                    description = "Total body and head atoms in this rule.")
            int atomCount,

            @JsonProperty("atoms_truncated")
            @Param(required = true, description = "True when atoms list was truncated.")
            boolean atomsTruncated,

            @JsonProperty("finding_count")
            @Param(required = true, min = 0, max = 515,
                    description = "Total validation findings on this rule.")
            int findingCount,

            @JsonProperty("findings_truncated")
            @Param(required = true, description = "True when findings list was truncated.")
            boolean findingsTruncated,

            @Param(required = true, maxItems = 32,
                    description = "Sample parsed SWRL atoms and their compatibility statuses.")
            List<RuleAtomEntry> atoms,

            @Param(required = true, maxItems = 64,
                    description = "Sample validation findings for this rule.")
            List<RuleFindingEntry> findings) {
    }

    record RuleAtomEntry(
            @Param(required = true, enumValues = {"body", "head"},
                    description = "Whether the atom appears in the rule body or head.")
            String position,

            @Param(required = true, min = 0, max = 511,
                    description = "Zero-based atom index within its body/head section.")
            int index,

            @Param(required = true,
                    enumValues = {"class", "object_property", "data_property", "data_range",
                            "same_individual", "different_individuals", "built_in", "unknown"},
                    description = "SWRL atom category.")
            String type,

            @Param(required = true, minLength = 1, maxLength = 512,
                    description = "Predicate IRI or canonical rendering.")
            String predicate,

            @Param(required = true,
                    enumValues = {"supported", "unsupported", "unknown", "untested"},
                    description = "Support status of this atom under the evaluated reasoner profile.")
            String status,

            @JsonProperty("argument_count")
            @Param(required = true, min = 0, max = 100_000,
                    description = "Total arguments on this atom.")
            int argumentCount,

            @JsonProperty("arguments_truncated")
            @Param(required = true, description = "True when arguments list was truncated.")
            boolean argumentsTruncated,

            @Param(required = true, maxItems = 8,
                    description = "Sample canonicalized atom arguments.")
            @Items(minLength = 1, maxLength = 512)
            List<String> arguments,

            @JsonProperty("variable_count")
            @Param(required = true, min = 0, max = 100_000,
                    description = "Total distinct SWRL variables referenced by this atom.")
            int variableCount,

            @JsonProperty("variables_truncated")
            @Param(required = true, description = "True when variables list was truncated.")
            boolean variablesTruncated,

            @Param(required = true, maxItems = 8,
                    description = "Sample SWRL variable IRIs referenced by this atom.")
            @Items(minLength = 1, maxLength = 512)
            List<String> variables) {
    }

    record RuleFindingEntry(
            @Param(required = true, enumValues = {"error", "warning"},
                    description = "Finding severity.")
            String severity,

            @Param(required = true, pattern = CODE_PATTERN,
                    description = "Machine-readable finding code.")
            String code,

            @Param(required = true, minLength = 1, maxLength = 512,
                    description = "Human-readable finding message.")
            String message) {
    }

    // ---- Exact Schema Customizers ----

    final class DigestOrUnknownCustomizer implements SchemaCustomizer {
        @Override
        public Map<String, Object> customize(Map<String, Object> generated) {
            return Map.of("anyOf", List.of(
                    Map.of("type", "string", "pattern", SHA256_PATTERN),
                    Map.of("type", "string", "const", "unknown")));
        }
    }

    final class OwlCapabilitiesCustomizer implements SchemaCustomizer {
        @Override
        public Map<String, Object> customize(Map<String, Object> generated) {
            return exactIdentifierArray(generated, ReasonerCapabilityReport.OWL_CAPABILITY_IDS, "id");
        }
    }

    final class RuleCapabilitiesCustomizer implements SchemaCustomizer {
        @Override
        public Map<String, Object> customize(Map<String, Object> generated) {
            return exactIdentifierArray(generated, ReasonerCapabilityReport.RULE_CAPABILITY_IDS, "id");
        }
    }

    final class AtomCapabilitiesCustomizer implements SchemaCustomizer {
        @Override
        public Map<String, Object> customize(Map<String, Object> generated) {
            return exactIdentifierArray(generated, ReasonerCapabilityReport.ATOM_CAPABILITY_IDS, "id");
        }
    }

    final class BuiltinCapabilitiesCustomizer implements SchemaCustomizer {
        @Override
        public Map<String, Object> customize(Map<String, Object> generated) {
            return exactIdentifierArray(generated, ReasonerCapabilityReport.PURE_BUILTIN_IRIS, "iri");
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> exactIdentifierArray(Map<String, Object> generated,
            List<String> identifiers, String field) {
        Map<String, Object> schema = new LinkedHashMap<>(generated);
        if (schema.get("items") instanceof Map<?, ?> rawItems) {
            Map<String, Object> items = new LinkedHashMap<>((Map<String, Object>) rawItems);
            if (items.get("properties") instanceof Map<?, ?> rawProps) {
                Map<String, Object> props = new LinkedHashMap<>((Map<String, Object>) rawProps);
                if (props.get(field) instanceof Map<?, ?> rawField) {
                    Map<String, Object> fieldSchema = new LinkedHashMap<>((Map<String, Object>) rawField);
                    fieldSchema.put("enum", List.copyOf(identifiers));
                    props.put(field, fieldSchema);
                }
                items.put("properties", props);
            }
            schema.put("items", items);
        }
        schema.put("minItems", identifiers.size());
        schema.put("maxItems", identifiers.size());
        schema.put("uniqueItems", true);
        List<Map<String, Object>> requirements = identifiers.stream()
                .map(identifier -> Map.<String, Object>of("contains", Map.of(
                        "type", "object",
                        "properties", Map.of(field,
                                Map.of("type", "string", "const", identifier)),
                        "required", List.of(field),
                        "additionalProperties", Map.of("type", "string"))))
                .toList();
        schema.put("allOf", requirements);
        return ImmutableJson.map(schema);
    }
}
