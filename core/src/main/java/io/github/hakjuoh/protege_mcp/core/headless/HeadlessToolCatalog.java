package io.github.hakjuoh.protege_mcp.core.headless;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.hakjuoh.protege_mcp.core.auth.ToolCapabilityCatalog;
import io.github.hakjuoh.protege_mcp.core.auth.Capability;
import io.github.hakjuoh.protege_mcp.contracts.CoverageAuditToolSchemas;
import io.github.hakjuoh.protege_mcp.contracts.CrossFrameworkBridgeToolSchemas;
import io.github.hakjuoh.protege_mcp.contracts.FolAlignmentToolSchemas;
import io.github.hakjuoh.protege_mcp.contracts.HeadlessParityToolSchemas;
import io.github.hakjuoh.protege_mcp.contracts.ImmutableJson;
import io.github.hakjuoh.protege_mcp.contracts.MissingInferenceToolSchemas;
import io.github.hakjuoh.protege_mcp.contracts.ReasonerToolSchemas;
import io.github.hakjuoh.protege_mcp.contracts.SssomToolSchemas;
import io.github.hakjuoh.protege_mcp.contracts.TemplateToolSchemas;
import io.github.hakjuoh.protege_mcp.contracts.TestSuiteAuthoringToolSchemas;
import io.github.hakjuoh.protege_mcp.contracts.ToolContractSchemas;
import io.github.hakjuoh.protege_mcp.contracts.ToolSchemaValidator;
import io.github.hakjuoh.protege_mcp.contracts.UntypedOutputTools;

/** Public MCP metadata for the deliberately small, project-confined headless subset. */
public final class HeadlessToolCatalog {

    public static final String SURFACE_TOOL = "get_headless_capabilities";
    private static final List<Definition> DEFINITIONS = buildDefinitions();
    private static final Map<String, Definition> BY_NAME = byName();

    private HeadlessToolCatalog() {
    }

    public record Definition(String name, String description, Map<String, Object> inputSchema,
            Map<String, Object> outputSchema, Map<String, Object> errorSchema,
            Set<String> requiredCapabilities) {
        public Definition(String name, String description, Map<String, Object> inputSchema,
                Set<String> requiredCapabilities) {
            this(requireUntypedName(name), description, inputSchema,
                    ToolContractSchemas.openSuccessSchema(),
                    ToolContractSchemas.errorSchema(), requiredCapabilities);
        }

        public Definition {
            if (name == null || name.isBlank() || description == null || description.isBlank()
                    || inputSchema == null || outputSchema == null || errorSchema == null
                    || requiredCapabilities == null
                    || requiredCapabilities.isEmpty() && !SURFACE_TOOL.equals(name)) {
                throw new IllegalArgumentException("headless tool metadata must be complete");
            }
            inputSchema = immutableMap(inputSchema);
            outputSchema = immutableMap(outputSchema);
            errorSchema = immutableMap(errorSchema);
            ToolSchemaValidator.validateInput(inputSchema, "headless tool '" + name + "' input");
            ToolSchemaValidator.validateOutput(outputSchema, "headless tool '" + name + "' output");
            ToolSchemaValidator.validateOutput(errorSchema, "headless tool '" + name + "' error");
            if (!ToolContractSchemas.errorSchema().equals(errorSchema)) {
                throw new IllegalArgumentException("headless tool '" + name
                        + "' must use the shared error schema");
            }
            if (!UntypedOutputTools.headlessTools().contains(name)) {
                requireTypedOutput(name, outputSchema);
            }
            requiredCapabilities = Collections.unmodifiableSet(
                    new LinkedHashSet<>(requiredCapabilities));
        }
    }

    private static String requireUntypedName(String name) {
        if (!UntypedOutputTools.headlessTools().contains(name)) {
            throw new IllegalArgumentException("New headless tool '" + name
                    + "' must declare an explicit typed output schema");
        }
        return name;
    }

    private static void requireTypedOutput(String name, Map<String, Object> schema) {
        ToolSchemaValidator.validateTypedOutput(schema, "headless tool '" + name + "' output");
    }

    public static List<Definition> definitions() {
        return DEFINITIONS;
    }

    public static Definition definition(String name) {
        Definition definition = BY_NAME.get(name);
        if (definition == null) throw new IllegalArgumentException("Unknown headless tool: " + name);
        return definition;
    }

    public static Set<String> supportedNames() {
        return BY_NAME.keySet();
    }

    /** Live plugin tools intentionally absent from stdio, in stable plugin-catalog order. */
    public static List<String> unavailableLiveToolNames() {
        Set<String> supportedPluginNames = new LinkedHashSet<>(supportedNames());
        supportedPluginNames.remove(SURFACE_TOOL);
        return ToolCapabilityCatalog.names().stream()
                .filter(name -> !supportedPluginNames.contains(name)).toList();
    }

    private static List<Definition> buildDefinitions() {
        List<Definition> definitions = new ArrayList<>();
        definitions.add(new Definition(SURFACE_TOOL,
                "Describe the project-confined headless stdio surface, effective capabilities, "
                        + "message bounds, supported tools, and live Prot\u00e9g\u00e9 tools that are unavailable.",
                objectSchema(Map.of(), List.of()), Set.of()));
        definitions.add(definition("get_project_policy",
                "Return and validate the fixed project policy supplied when this stdio server started. "
                        + "Returns structured schema, semantic, and project-containment findings and writes nothing.",
                objectSchema(Map.of(
                        "require_policy", bool("When true, report an error if no policy is loaded (default false).")),
                        List.of())));
        definitions.add(reasonerDefinition("get_reasoner_capabilities"));
        definitions.add(reasonerDefinition("validate_rules"));
        definitions.add(reasonerDefinition("materialize_inferences"));
        definitions.add(reasonerDefinition("commit_materialization"));
        definitions.add(mappingDefinition("list_mappings",
                "List the canonical project's SSSOM mappings with revision-bound cursor pagination."));
        definitions.add(mappingDefinition("add_mapping",
                "Add one SSSOM mapping using an expected mapping revision and explicit confirmation."));
        definitions.add(mappingDefinition("update_mapping",
                "Patch cells or clear optional columns on one existing SSSOM mapping under revision CAS and confirmation."));
        definitions.add(mappingDefinition("remove_mapping",
                "Remove one SSSOM mapping by stable id using an expected revision and confirmation."));
        definitions.add(mappingDefinition("update_mapping_set_metadata",
                "Update SSSOM mapping-set metadata keys and prefix_map entries under revision CAS and confirmation."));
        definitions.add(mappingDefinition("extract_mappings_from_ontology",
                "Extract oboInOwl:hasDbXref and skos:*Match annotations from the active ontology into the isolated candidate store."));
        definitions.add(mappingDefinition("import_sssom",
                "Validate and atomically replace or merge a project-confined SSSOM 1.0 TSV file."));
        definitions.add(mappingDefinition("export_sssom",
                "Atomically export the canonical mapping store with no-clobber and target-digest checks."));
        definitions.add(mappingDefinition("validate_mappings",
                "Validate the canonical mapping store and page through deterministic findings."));
        definitions.add(mappingDefinition("stage_mapping_candidates",
                "Stage external-matcher SSSOM candidates in an isolated project-confined sidecar without mutating canonical mappings."));
        definitions.add(mappingDefinition("preview_mapping_triage",
                "Compute a read-only deterministic 1:1 triage projection and bounded conflict prompts across canonical and staged mappings."));
        definitions.add(mappingDefinition("commit_mapping_triage",
                "Atomically promote accepted staged candidates and discard rejected candidates under dual-revision CAS and project locking."));
        definitions.add(templateDefinition("export_ontology_template"));
        definitions.add(templateDefinition("inspect_ontology_template"));
        definitions.add(templateDefinition("preview_ontology_template"));
        definitions.add(definition("run_project_qc",
                "Run the complete offline project QC gate against one captured, checksum-verified "
                        + "workspace snapshot using the bundled headless reasoner.",
                objectSchema(Map.of(
                        "limit", integer("Maximum findings per stage (default 25)."),
                        "graph_mode", Map.of("type", "string",
                                "enum", List.of("auto", "asserted", "entailed", "both"),
                                "description", "Graph evaluation mode for CQs and SHACL (default auto)."),
                        "obfuscate", bool("Strip private ABox IRIs, literal values, and paths from the report.")),
                        List.of())));
        definitions.add(definition("run_release_gate",
                "Run the complete offline release gate and build a bounded preview without writing. "
                        + "Any baseline manifest must resolve inside the fixed project root.",
                objectSchema(Map.of(
                        "baseline_manifest", path("Optional project-confined baseline manifest."),
                        "limit", integer("Maximum findings and report samples (default 50).")),
                        List.of())));
        definitions.add(definition("prepare_release",
                "Build the verified release bundle. Dry-run is the default; a write publishes the whole "
                        + "project-confined directory failure-atomically after the release gate passes.",
                objectSchema(Map.of(
                        "baseline_manifest", path("Optional project-confined baseline manifest."),
                        "created_at", Map.of("type", "string", "maxLength", 128,
                                "description", "Optional ISO-8601 UTC release timestamp."),
                        "dry_run", bool("When true (default), compute the bundle without writing."),
                        "limit", integer("Maximum findings and report samples (default 50)."),
                        "output_dir", path("Optional project-relative release directory.")),
                        List.of())));
        definitions.add(definition("export_audit_log",
                "Explicitly merge the redacted owner-only project audit streams into one deterministic, "
                        + "bounded JSON Lines artifact. Dry-run is the default.",
                objectSchema(Map.of(
                        "dry_run", bool("When true (default), report the target without writing."),
                        "output", path("Optional project-relative output file.")), List.of())));
        Map<String, Object> crateProps = new LinkedHashMap<>();
        crateProps.put("write", bool("When true, write ro-crate-metadata.json and preview HTML "
                + "under the project root (default false)."));
        crateProps.put("root_artifact", path("Optional root artifact override."));
        crateProps.put("created_at", Map.of("type", "string", "maxLength", 128,
                "description", "Optional ISO-8601 UTC creation timestamp."));
        crateProps.put("description", Map.of("type", "string", "maxLength", 16384,
                "description", "Optional RO-Crate root description (written only to the crate, "
                        + "never modifies ontology or policy files)."));
        crateProps.put("module_descriptions", Map.of("type", "object",
                "additionalProperties", Map.of("type", "string", "maxLength", 16384),
                "description", "Optional map of bound ontology IRI to RO-Crate description."));
        crateProps.put("override_descriptions", bool("When true, caller description and "
                + "module_descriptions take precedence over ontology/policy header descriptions "
                + "(default false)."));
        crateProps.put("qc_mode", Map.of("type", "string", "enum", List.of("auto", "run", "skip"),
                "description", "QC handling mode: 'auto' (default) reuses fresh session QC or "
                        + "pauses with qc_decision_required=true when absent/stale; 'run' runs "
                        + "project QC and embeds verified evidence; 'skip' emits pmcp:qcStatus='not_run'."));
        crateProps.put("attached_files", Map.of("type", "array", "items", Map.of("type", "string"),
                "description", "Optional non-ontology project-relative file paths (e.g., README.md, "
                        + "SHACL shapes, CQ files, SSSOM mappings, docs) to include as File Data Entities."));
        crateProps.put("metadata", Map.of("type", "object", "additionalProperties", true,
                "description", "Optional RO-Crate-layer metadata overrides (license, version, keywords, "
                        + "url, contact_point, doi, publisher, maintainer, citation, funder, is_based_on, "
                        + "same_as) without modifying ontology or policy files."));
        crateProps.put("archive_path", path("Optional project-relative output .zip path for packaging "
                + "the generated RO-Crate when write=true."));
        crateProps.put("archive_format", Map.of("type", "string", "enum", List.of("zip", "bagit-zip"),
                "description", "Archive layout when archive_path is set: 'zip' (default) or "
                        + "'bagit-zip' (RFC 8493 BagIt RO-Crate)."));
        definitions.add(definition("generate_project_crate",
                "Generate a project RO-Crate preview from the active ontology and fixed policy. "
                        + "Preview by default; write=true persists the crate under the project root "
                        + "after self-validation (and optionally writes a ZIP or BagIt-ZIP archive). "
                        + "Supports RO-Crate-layer descriptions, attached non-ontology files, academic "
                        + "metadata overrides, multi-ontology bound files and import DAG, and session "
                        + "QC reuse via qc_mode. Requires interoperability.ro_crate opt-in.",
                objectSchema(crateProps, List.of())));
        for (String parityTool : HeadlessParityToolSchemas.toolNames()) {
            definitions.add(parityDefinition(parityTool));
        }
        definitions.add(typedDefinition("analyze_cq_coverage",
                CoverageAuditToolSchemas.description("analyze_cq_coverage"),
                CoverageAuditToolSchemas.input("analyze_cq_coverage"),
                CoverageAuditToolSchemas.output("analyze_cq_coverage"),
                true, false));
        definitions.add(typedDefinition("scaffold_abox_fixture",
                TestSuiteAuthoringToolSchemas.description("scaffold_abox_fixture"),
                TestSuiteAuthoringToolSchemas.input("scaffold_abox_fixture"),
                TestSuiteAuthoringToolSchemas.output("scaffold_abox_fixture"),
                true, true));
        definitions.add(typedDefinition("add_test_suite",
                TestSuiteAuthoringToolSchemas.description("add_test_suite"),
                TestSuiteAuthoringToolSchemas.input("add_test_suite"),
                TestSuiteAuthoringToolSchemas.output("add_test_suite"),
                true, true));
        definitions.add(typedDefinition("add_conflict_suite",
                TestSuiteAuthoringToolSchemas.description("add_conflict_suite"),
                TestSuiteAuthoringToolSchemas.input("add_conflict_suite"),
                TestSuiteAuthoringToolSchemas.output("add_conflict_suite"),
                true, true));
        definitions.add(typedDefinition("validate_fol_alignment",
                FolAlignmentToolSchemas.description("validate_fol_alignment"),
                FolAlignmentToolSchemas.input("validate_fol_alignment"),
                FolAlignmentToolSchemas.output("validate_fol_alignment"),
                false, false));
        definitions.add(typedDefinition("diagnose_missing_inference",
                MissingInferenceToolSchemas.description("diagnose_missing_inference"),
                MissingInferenceToolSchemas.input("diagnose_missing_inference"),
                MissingInferenceToolSchemas.output("diagnose_missing_inference"),
                false, false));
        definitions.add(typedDefinition("simulate_framework_merge",
                CrossFrameworkBridgeToolSchemas.description("simulate_framework_merge"),
                CrossFrameworkBridgeToolSchemas.input("simulate_framework_merge"),
                CrossFrameworkBridgeToolSchemas.output("simulate_framework_merge"),
                true, false));
        definitions.add(typedDefinition("preview_bridge_module",
                CrossFrameworkBridgeToolSchemas.description("preview_bridge_module"),
                CrossFrameworkBridgeToolSchemas.input("preview_bridge_module"),
                CrossFrameworkBridgeToolSchemas.output("preview_bridge_module"),
                true, false));
        definitions.add(typedDefinition("compile_bridge_module",
                CrossFrameworkBridgeToolSchemas.description("compile_bridge_module"),
                CrossFrameworkBridgeToolSchemas.input("compile_bridge_module"),
                CrossFrameworkBridgeToolSchemas.output("compile_bridge_module"),
                true, true));
        return Collections.unmodifiableList(definitions);
    }

    private static Definition typedDefinition(String name, String description,
            Map<String, Object> inputSchema, Map<String, Object> outputSchema,
            boolean projectRead, boolean projectWrite) {
        LinkedHashSet<String> required = new LinkedHashSet<>(ToolCapabilityCatalog.required(name));
        if (projectRead) {
            required.add(Capability.FILESYSTEM_PROJECT_READ.value());
        }
        if (projectWrite) {
            required.add(Capability.FILESYSTEM_PROJECT_READ.value());
            required.add(Capability.FILESYSTEM_PROJECT_WRITE.value());
        }
        return new Definition(name, description, inputSchema, outputSchema,
                ToolContractSchemas.errorSchema(), Collections.unmodifiableSet(required));
    }

    private static Definition parityDefinition(String name) {
        Set<String> required = ToolCapabilityCatalog.required(name);
        if ("list_competency_questions".equals(name)) {
            LinkedHashSet<String> headless = new LinkedHashSet<>(required);
            headless.add(Capability.FILESYSTEM_PROJECT_READ.value());
            required = Collections.unmodifiableSet(headless);
        } else if ("add_competency_question".equals(name) || "remove_competency_question".equals(name)) {
            LinkedHashSet<String> headless = new LinkedHashSet<>(required);
            headless.add(Capability.FILESYSTEM_PROJECT_READ.value());
            headless.add(Capability.FILESYSTEM_PROJECT_WRITE.value());
            required = Collections.unmodifiableSet(headless);
        }
        return new Definition(name, HeadlessParityToolSchemas.description(name),
                HeadlessParityToolSchemas.input(name),
                HeadlessParityToolSchemas.output(name),
                ToolContractSchemas.errorSchema(),
                required);
    }

    private static Definition definition(String name, String description,
            Map<String, Object> schema) {
        return new Definition(name, description, schema, ToolCapabilityCatalog.required(name));
    }

    private static Definition mappingDefinition(String name, String description) {
        return new Definition(name, description, SssomToolSchemas.input(name, false),
                SssomToolSchemas.output(name), ToolContractSchemas.errorSchema(),
                ToolCapabilityCatalog.required(name));
    }

    private static Definition templateDefinition(String name) {
        return new Definition(name, TemplateToolSchemas.description(name),
                TemplateToolSchemas.input(name, false),
                TemplateToolSchemas.output(name), ToolContractSchemas.errorSchema(),
                ToolCapabilityCatalog.required(name));
    }

    private static Definition reasonerDefinition(String name) {
        Set<String> required = ToolCapabilityCatalog.required(name);
        if (Set.of("get_reasoner_capabilities", "validate_rules").contains(name)) {
            LinkedHashSet<String> headless = new LinkedHashSet<>(required);
            headless.add(Capability.FILESYSTEM_PROJECT_READ.value());
            required = Collections.unmodifiableSet(headless);
        } else if ("commit_materialization".equals(name)) {
            LinkedHashSet<String> headless = new LinkedHashSet<>(required);
            headless.add(Capability.FILESYSTEM_PROJECT_READ.value());
            headless.add(Capability.FILESYSTEM_PROJECT_WRITE.value());
            required = Collections.unmodifiableSet(headless);
        }
        return new Definition(name, ReasonerToolSchemas.description(name),
                ReasonerToolSchemas.input(name),
                ReasonerToolSchemas.output(name), ToolContractSchemas.errorSchema(),
                required);
    }

    private static Map<String, Definition> byName() {
        Map<String, Definition> definitions = new LinkedHashMap<>();
        for (Definition definition : DEFINITIONS) {
            if (definitions.putIfAbsent(definition.name(), definition) != null) {
                throw new IllegalStateException("duplicate headless tool " + definition.name());
            }
        }
        return Collections.unmodifiableMap(definitions);
    }

    private static Map<String, Object> objectSchema(Map<String, Object> properties,
            List<String> required) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", new LinkedHashMap<>(properties));
        if (!required.isEmpty()) schema.put("required", List.copyOf(required));
        schema.put("additionalProperties", false);
        return schema;
    }

    private static Map<String, Object> integer(String description) {
        return Map.of("type", "integer", "minimum", 0, "maximum", 1000,
                "description", description);
    }

    private static Map<String, Object> bool(String description) {
        return Map.of("type", "boolean", "description", description);
    }

    private static Map<String, Object> path(String description) {
        return Map.of("type", "string", "minLength", 1, "maxLength", 4096,
                "description", description);
    }

    private static Map<String, Object> immutableMap(Map<String, Object> source) {
        return ImmutableJson.map(source);
    }
}
