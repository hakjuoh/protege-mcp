package io.github.hakjuoh.protege_mcp.core.headless;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;
import io.github.hakjuoh.protege_mcp.core.auth.ToolCapabilityCatalog;
import io.github.hakjuoh.protege_mcp.core.auth.Capability;
import io.github.hakjuoh.protege_mcp.contracts.api.AuditToolApi;
import io.github.hakjuoh.protege_mcp.contracts.api.ChangeSetToolApi;
import io.github.hakjuoh.protege_mcp.contracts.api.CompetencyQuestionToolApi;
import io.github.hakjuoh.protege_mcp.contracts.api.ContextToolApi;
import io.github.hakjuoh.protege_mcp.contracts.api.CoverageAuditToolApi;
import io.github.hakjuoh.protege_mcp.contracts.api.CrateToolApi;
import io.github.hakjuoh.protege_mcp.contracts.api.CrossFrameworkBridgeToolApi;
import io.github.hakjuoh.protege_mcp.contracts.api.DiffToolApi;
import io.github.hakjuoh.protege_mcp.contracts.api.FolAlignmentToolApi;
import io.github.hakjuoh.protege_mcp.contracts.api.MaterializationToolApi;
import io.github.hakjuoh.protege_mcp.contracts.api.MissingInferenceToolApi;
import io.github.hakjuoh.protege_mcp.contracts.api.ModuleToolApi;
import io.github.hakjuoh.protege_mcp.contracts.api.OntologyLoadToolApi;
import io.github.hakjuoh.protege_mcp.contracts.api.OntologyRefactorToolApi;
import io.github.hakjuoh.protege_mcp.contracts.api.ProjectPolicyToolApi;
import io.github.hakjuoh.protege_mcp.contracts.api.ReadToolApi;
import io.github.hakjuoh.protege_mcp.contracts.api.ReasonerCapabilityToolApi;
import io.github.hakjuoh.protege_mcp.contracts.api.ReasonerExplanationToolApi;
import io.github.hakjuoh.protege_mcp.contracts.api.ReasonerLifecycleToolApi;
import io.github.hakjuoh.protege_mcp.contracts.api.ReasonerQueryToolApi;
import io.github.hakjuoh.protege_mcp.contracts.api.ReleaseToolApi;
import io.github.hakjuoh.protege_mcp.contracts.api.SparqlAuthoringToolApi;
import io.github.hakjuoh.protege_mcp.contracts.api.SparqlQueryToolApi;
import io.github.hakjuoh.protege_mcp.contracts.api.SssomToolApi;
import io.github.hakjuoh.protege_mcp.contracts.api.TemplateToolApi;
import io.github.hakjuoh.protege_mcp.contracts.api.TestSuiteAuthoringToolApi;
import io.github.hakjuoh.protege_mcp.contracts.api.ValidationToolApi;
import io.github.hakjuoh.protege_mcp.contracts.api.WorkspaceEditToolApi;
import io.github.hakjuoh.protege_mcp.contracts.ImmutableJson;
import io.github.hakjuoh.protege_mcp.contracts.ToolContractSchemas;
import io.github.hakjuoh.protege_mcp.contracts.ToolSchemaValidator;
import io.github.hakjuoh.protege_mcp.contracts.UntypedOutputTools;
import io.github.hakjuoh.protege_mcp.contracts.schema.AnnotatedToolScanner;
import io.github.hakjuoh.protege_mcp.contracts.schema.AnnotatedToolSpec;
import io.github.hakjuoh.protege_mcp.contracts.schema.SchemaViews;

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
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(ProjectPolicyToolApi.class,
                        BuiltInTool.GET_PROJECT_POLICY, SchemaViews.Base.class),
                false, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(ReasonerCapabilityToolApi.class,
                        BuiltInTool.GET_REASONER_CAPABILITIES, SchemaViews.Base.class),
                true, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(ReasonerCapabilityToolApi.class,
                        BuiltInTool.VALIDATE_RULES, SchemaViews.Base.class),
                true, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(MaterializationToolApi.class,
                        BuiltInTool.MATERIALIZE_INFERENCES, SchemaViews.Base.class),
                false, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(MaterializationToolApi.class,
                        BuiltInTool.COMMIT_MATERIALIZATION, SchemaViews.Base.class),
                true, true));
        for (BuiltInTool sssomTool : List.of(
                BuiltInTool.LIST_MAPPINGS,
                BuiltInTool.ADD_MAPPING,
                BuiltInTool.UPDATE_MAPPING,
                BuiltInTool.REMOVE_MAPPING,
                BuiltInTool.UPDATE_MAPPING_SET_METADATA,
                BuiltInTool.EXTRACT_MAPPINGS_FROM_ONTOLOGY,
                BuiltInTool.IMPORT_SSSOM,
                BuiltInTool.EXPORT_SSSOM,
                BuiltInTool.VALIDATE_MAPPINGS,
                BuiltInTool.STAGE_MAPPING_CANDIDATES,
                BuiltInTool.PREVIEW_MAPPING_TRIAGE,
                BuiltInTool.COMMIT_MAPPING_TRIAGE)) {
            definitions.add(annotatedDefinition(
                    AnnotatedToolScanner.scanOne(SssomToolApi.class, sssomTool, SchemaViews.Base.class),
                    false, false));
        }
        for (BuiltInTool templateTool : List.of(
                BuiltInTool.EXPORT_ONTOLOGY_TEMPLATE,
                BuiltInTool.INSPECT_ONTOLOGY_TEMPLATE,
                BuiltInTool.PREVIEW_ONTOLOGY_TEMPLATE)) {
            definitions.add(annotatedDefinition(
                    AnnotatedToolScanner.scanOne(TemplateToolApi.class, templateTool, SchemaViews.Base.class),
                    false, false));
        }
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(ProjectPolicyToolApi.class,
                        BuiltInTool.RUN_PROJECT_QC, SchemaViews.Base.class),
                false, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(ReleaseToolApi.class,
                        BuiltInTool.RUN_RELEASE_GATE, SchemaViews.Base.class),
                false, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(ReleaseToolApi.class,
                        BuiltInTool.PREPARE_RELEASE, SchemaViews.Base.class),
                false, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(AuditToolApi.class,
                        BuiltInTool.EXPORT_AUDIT_LOG, SchemaViews.Base.class),
                false, false));
        for (BuiltInTool crateTool : List.of(
                BuiltInTool.INSPECT_CRATE,
                BuiltInTool.MANAGE_CRATE,
                BuiltInTool.VALIDATE_CRATE)) {
            definitions.add(annotatedDefinition(
                    AnnotatedToolScanner.scanOne(CrateToolApi.class, crateTool, SchemaViews.Base.class),
                    false, false));
        }
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(ReadToolApi.class,
                        BuiltInTool.SUMMARIZE_ONTOLOGY, SchemaViews.Base.class),
                false, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(ContextToolApi.class,
                        BuiltInTool.GET_ONTOLOGY_CONTEXT, SchemaViews.Base.class),
                false, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(ReadToolApi.class,
                        BuiltInTool.SEARCH_ENTITIES, SchemaViews.Base.class),
                false, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(ReadToolApi.class,
                        BuiltInTool.GET_ENTITY, SchemaViews.Base.class),
                false, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(ContextToolApi.class,
                        BuiltInTool.GET_ENTITY_CONTEXT, SchemaViews.Base.class),
                false, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(ReadToolApi.class,
                        BuiltInTool.GET_AXIOMS_FOR_ENTITY, SchemaViews.Base.class),
                false, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(SparqlAuthoringToolApi.class,
                        BuiltInTool.SPARQL_SCHEMA, SchemaViews.Base.class),
                false, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(SparqlAuthoringToolApi.class,
                        BuiltInTool.SPARQL_VALIDATE, SchemaViews.Base.class),
                false, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(SparqlQueryToolApi.class,
                        BuiltInTool.SPARQL_QUERY, SchemaViews.Base.class),
                false, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(CompetencyQuestionToolApi.class,
                        BuiltInTool.LIST_COMPETENCY_QUESTIONS, SchemaViews.Base.class),
                true, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(CompetencyQuestionToolApi.class,
                        BuiltInTool.ADD_COMPETENCY_QUESTION, SchemaViews.Base.class),
                true, true));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(CompetencyQuestionToolApi.class,
                        BuiltInTool.REMOVE_COMPETENCY_QUESTION, SchemaViews.Base.class),
                true, true));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(CompetencyQuestionToolApi.class,
                        BuiltInTool.RUN_COMPETENCY_QUESTIONS, SchemaViews.Base.class),
                false, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(ReasonerLifecycleToolApi.class,
                        BuiltInTool.LIST_REASONERS, SchemaViews.Base.class),
                false, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(ReasonerLifecycleToolApi.class,
                        BuiltInTool.SET_REASONER, SchemaViews.Base.class),
                false, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(ReasonerLifecycleToolApi.class,
                        BuiltInTool.RUN_REASONER, SchemaViews.Base.class),
                false, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(ReasonerQueryToolApi.class,
                        BuiltInTool.GET_UNSATISFIABLE_CLASSES, SchemaViews.Base.class),
                false, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(ReasonerExplanationToolApi.class,
                        BuiltInTool.GET_EXPLANATIONS, SchemaViews.Base.class),
                false, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(ValidationToolApi.class,
                        BuiltInTool.VALIDATE_ONTOLOGY, SchemaViews.Base.class),
                false, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(DiffToolApi.class,
                        BuiltInTool.SEMANTIC_DIFF, SchemaViews.Base.class),
                false, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(OntologyLoadToolApi.class,
                        BuiltInTool.LOAD_ONTOLOGY, SchemaViews.Base.class),
                false, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(ChangeSetToolApi.class,
                        BuiltInTool.PREVIEW_CHANGE_SET, SchemaViews.Base.class),
                false, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(ChangeSetToolApi.class,
                        BuiltInTool.COMMIT_CHANGE_SET, SchemaViews.Base.class),
                false, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(ChangeSetToolApi.class,
                        BuiltInTool.DISCARD_CHANGE_SET, SchemaViews.Base.class),
                false, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(ChangeSetToolApi.class,
                        BuiltInTool.REBASE_CHANGE_SET, SchemaViews.Base.class),
                false, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(WorkspaceEditToolApi.class,
                        BuiltInTool.UNDO_CHANGE, SchemaViews.Base.class),
                false, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(WorkspaceEditToolApi.class,
                        BuiltInTool.REDO_CHANGE, SchemaViews.Base.class),
                false, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(WorkspaceEditToolApi.class,
                        BuiltInTool.SAVE_ONTOLOGY, SchemaViews.Base.class),
                false, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(ModuleToolApi.class,
                        BuiltInTool.EXTRACT_MODULE, SchemaViews.Base.class),
                false, true));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(OntologyRefactorToolApi.class,
                        BuiltInTool.TRANSFER_AXIOMS, SchemaViews.Base.class),
                false, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(OntologyRefactorToolApi.class,
                        BuiltInTool.RENAME_ENTITIES, SchemaViews.Base.class),
                false, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(CoverageAuditToolApi.class,
                        BuiltInTool.ANALYZE_CQ_COVERAGE, SchemaViews.Base.class),
                true, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(TestSuiteAuthoringToolApi.class,
                        BuiltInTool.SCAFFOLD_ABOX_FIXTURE, SchemaViews.Base.class),
                true, true));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(TestSuiteAuthoringToolApi.class,
                        BuiltInTool.ADD_TEST_SUITE, SchemaViews.Base.class),
                true, true));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(TestSuiteAuthoringToolApi.class,
                        BuiltInTool.ADD_CONFLICT_SUITE, SchemaViews.Base.class),
                true, true));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(FolAlignmentToolApi.class,
                        BuiltInTool.VALIDATE_FOL_ALIGNMENT, SchemaViews.Base.class),
                false, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(MissingInferenceToolApi.class,
                        BuiltInTool.DIAGNOSE_MISSING_INFERENCE, SchemaViews.Base.class),
                false, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(CrossFrameworkBridgeToolApi.class,
                        BuiltInTool.SIMULATE_FRAMEWORK_MERGE, SchemaViews.Base.class),
                true, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(CrossFrameworkBridgeToolApi.class,
                        BuiltInTool.PREVIEW_BRIDGE_MODULE, SchemaViews.Base.class),
                true, false));
        definitions.add(annotatedDefinition(
                AnnotatedToolScanner.scanOne(CrossFrameworkBridgeToolApi.class,
                        BuiltInTool.COMPILE_BRIDGE_MODULE, SchemaViews.Base.class),
                true, true));
        return Collections.unmodifiableList(definitions);
    }

    private static Definition annotatedDefinition(AnnotatedToolSpec spec,
            boolean projectRead, boolean projectWrite) {
        return typedDefinition(spec.name(), spec.description(), spec.inputSchema(),
                spec.outputSchema(), projectRead, projectWrite);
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

    private static Map<String, Object> immutableMap(Map<String, Object> source) {
        return ImmutableJson.map(source);
    }
}
