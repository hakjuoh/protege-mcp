package io.github.hakjuoh.protege_mcp.core.auth;

import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Single source of truth for every built-in MCP tool: its wire name, {@link ToolFamily},
 * whether it belongs to the live Protégé plugin catalog, and its required {@link Capability}
 * grants.
 */
public enum BuiltInTool {
    // ---- ONTOLOGY_INSPECT ----
    LIST_ONTOLOGIES("list_ontologies", ToolFamily.ONTOLOGY_INSPECT, true, Capability.ONTOLOGY_READ),
    GET_ACTIVE_ONTOLOGY("get_active_ontology", ToolFamily.ONTOLOGY_INSPECT, true, Capability.ONTOLOGY_READ),
    SUMMARIZE_ONTOLOGY("summarize_ontology", ToolFamily.ONTOLOGY_INSPECT, true, Capability.ONTOLOGY_READ),
    LIST_CLASSES("list_classes", ToolFamily.ONTOLOGY_INSPECT, true, Capability.ONTOLOGY_READ),
    SEARCH_ENTITIES("search_entities", ToolFamily.ONTOLOGY_INSPECT, true, Capability.ONTOLOGY_READ),
    GET_ENTITY("get_entity", ToolFamily.ONTOLOGY_INSPECT, true, Capability.ONTOLOGY_READ),
    GET_AXIOMS_FOR_ENTITY("get_axioms_for_entity", ToolFamily.ONTOLOGY_INSPECT, true, Capability.ONTOLOGY_READ),
    GET_ONTOLOGY_CONTEXT("get_ontology_context", ToolFamily.ONTOLOGY_INSPECT, true, Capability.ONTOLOGY_READ),
    GET_ENTITY_CONTEXT("get_entity_context", ToolFamily.ONTOLOGY_INSPECT, true, Capability.ONTOLOGY_READ),
    GET_MODEL_REVISION("get_model_revision", ToolFamily.ONTOLOGY_INSPECT, true,
            Capability.ONTOLOGY_READ, Capability.FILESYSTEM_PROJECT_READ),

    // ---- ENTITY_AUTHORING ----
    CREATE_CLASS("create_class", ToolFamily.ENTITY_AUTHORING, true, Capability.ONTOLOGY_CURATE),
    CREATE_ENTITY("create_entity", ToolFamily.ENTITY_AUTHORING, true, Capability.ONTOLOGY_CURATE),
    CREATE_TERM("create_term", ToolFamily.ENTITY_AUTHORING, true, Capability.ONTOLOGY_CURATE),
    CREATE_TERMS("create_terms", ToolFamily.ENTITY_AUTHORING, true, Capability.ONTOLOGY_CURATE),
    CREATE_PROPERTY("create_property", ToolFamily.ENTITY_AUTHORING, true, Capability.ONTOLOGY_CURATE),
    CREATE_PROPERTIES("create_properties", ToolFamily.ENTITY_AUTHORING, true, Capability.ONTOLOGY_CURATE),
    SET_LABEL("set_label", ToolFamily.ENTITY_AUTHORING, true, Capability.ONTOLOGY_CURATE),
    ADD_ANNOTATION("add_annotation", ToolFamily.ENTITY_AUTHORING, true, Capability.ONTOLOGY_CURATE),
    DEPRECATE_ENTITY("deprecate_entity", ToolFamily.ENTITY_AUTHORING, true, Capability.ONTOLOGY_CURATE),
    MOVE_CLASS("move_class", ToolFamily.ENTITY_AUTHORING, true, Capability.ONTOLOGY_CURATE),
    RENAME_ENTITY("rename_entity", ToolFamily.ENTITY_AUTHORING, true, Capability.ONTOLOGY_CURATE),
    DELETE_ENTITY("delete_entity", ToolFamily.ENTITY_AUTHORING, true, Capability.ONTOLOGY_CURATE),

    // ---- AXIOM_AND_CHANGE_SETS ----
    ADD_SUBCLASS_OF("add_subclass_of", ToolFamily.AXIOM_AND_CHANGE_SETS, true, Capability.ONTOLOGY_CURATE),
    ADD_AXIOM("add_axiom", ToolFamily.AXIOM_AND_CHANGE_SETS, true, Capability.ONTOLOGY_CURATE),
    REMOVE_AXIOM("remove_axiom", ToolFamily.AXIOM_AND_CHANGE_SETS, true, Capability.ONTOLOGY_CURATE),
    APPLY_CHANGES("apply_changes", ToolFamily.AXIOM_AND_CHANGE_SETS, true, Capability.ONTOLOGY_CURATE),
    UNDO_CHANGE("undo_change", ToolFamily.AXIOM_AND_CHANGE_SETS, true, Capability.ONTOLOGY_CURATE),
    REDO_CHANGE("redo_change", ToolFamily.AXIOM_AND_CHANGE_SETS, true, Capability.ONTOLOGY_CURATE),
    PREVIEW_CHANGES("preview_changes", ToolFamily.AXIOM_AND_CHANGE_SETS, true, Capability.ONTOLOGY_READ),
    PREVIEW_CHANGE_SET("preview_change_set", ToolFamily.AXIOM_AND_CHANGE_SETS, true, Capability.ONTOLOGY_CURATE),
    COMMIT_CHANGE_SET("commit_change_set", ToolFamily.AXIOM_AND_CHANGE_SETS, true, Capability.ONTOLOGY_CURATE),
    DISCARD_CHANGE_SET("discard_change_set", ToolFamily.AXIOM_AND_CHANGE_SETS, true, Capability.ONTOLOGY_CURATE),
    REBASE_CHANGE_SET("rebase_change_set", ToolFamily.AXIOM_AND_CHANGE_SETS, true, Capability.ONTOLOGY_CURATE),

    // ---- BULK_REFACTOR ----
    RENAME_ENTITIES("rename_entities", ToolFamily.BULK_REFACTOR, true, Capability.ONTOLOGY_CURATE),
    REFACTOR_AXIOMS("refactor_axioms", ToolFamily.BULK_REFACTOR, true, Capability.ONTOLOGY_CURATE),
    NORMALIZE_ANNOTATIONS("normalize_annotations", ToolFamily.BULK_REFACTOR, true, Capability.ONTOLOGY_CURATE),

    // ---- WORKSPACE_DOCUMENTS ----
    SAVE_ONTOLOGY("save_ontology", ToolFamily.WORKSPACE_DOCUMENTS, true,
            Capability.ONTOLOGY_ADMIN, Capability.FILESYSTEM_PROJECT_WRITE),
    GATHER_ONTOLOGIES("gather_ontologies", ToolFamily.WORKSPACE_DOCUMENTS, true,
            Capability.ONTOLOGY_ADMIN, Capability.FILESYSTEM_PROJECT_WRITE),
    LOAD_ONTOLOGY("load_ontology", ToolFamily.WORKSPACE_DOCUMENTS, true,
            Capability.ONTOLOGY_ADMIN, Capability.FILESYSTEM_PROJECT_READ),
    CLOSE_ONTOLOGY("close_ontology", ToolFamily.WORKSPACE_DOCUMENTS, true, Capability.ONTOLOGY_ADMIN),
    MERGE_ONTOLOGY_DOCUMENT("merge_ontology_document", ToolFamily.WORKSPACE_DOCUMENTS, true,
            Capability.ONTOLOGY_ADMIN, Capability.FILESYSTEM_PROJECT_READ),
    TRANSFER_AXIOMS("transfer_axioms", ToolFamily.WORKSPACE_DOCUMENTS, true, Capability.ONTOLOGY_ADMIN),
    MERGE_ONTOLOGIES("merge_ontologies", ToolFamily.WORKSPACE_DOCUMENTS, true, Capability.ONTOLOGY_ADMIN),
    SET_ACTIVE_ONTOLOGY("set_active_ontology", ToolFamily.WORKSPACE_DOCUMENTS, true, Capability.ONTOLOGY_ADMIN),
    CREATE_ONTOLOGY("create_ontology", ToolFamily.WORKSPACE_DOCUMENTS, true, Capability.ONTOLOGY_ADMIN),
    EXTRACT_MODULE("extract_module", ToolFamily.WORKSPACE_DOCUMENTS, true, Capability.ONTOLOGY_ADMIN),
    COMPILE_BRIDGE_MODULE("compile_bridge_module", ToolFamily.WORKSPACE_DOCUMENTS, true,
            Capability.ONTOLOGY_ADMIN, Capability.FILESYSTEM_PROJECT_READ, Capability.FILESYSTEM_PROJECT_WRITE),

    // ---- IMPORT_AND_CATALOG ----
    SET_ONTOLOGY_ID("set_ontology_id", ToolFamily.IMPORT_AND_CATALOG, true, Capability.ONTOLOGY_ADMIN),
    ADD_IMPORT("add_import", ToolFamily.IMPORT_AND_CATALOG, true, Capability.ONTOLOGY_ADMIN),
    REMOVE_IMPORT("remove_import", ToolFamily.IMPORT_AND_CATALOG, true, Capability.ONTOLOGY_ADMIN),
    SET_PREFIX("set_prefix", ToolFamily.IMPORT_AND_CATALOG, true, Capability.ONTOLOGY_ADMIN),
    REMOVE_PREFIX("remove_prefix", ToolFamily.IMPORT_AND_CATALOG, true, Capability.ONTOLOGY_ADMIN),
    ADD_ONTOLOGY_ANNOTATION("add_ontology_annotation", ToolFamily.IMPORT_AND_CATALOG, true,
            Capability.ONTOLOGY_ADMIN),
    REMOVE_ONTOLOGY_ANNOTATION("remove_ontology_annotation", ToolFamily.IMPORT_AND_CATALOG, true,
            Capability.ONTOLOGY_ADMIN),
    INSPECT_IMPORTS("inspect_imports", ToolFamily.IMPORT_AND_CATALOG, true, Capability.ONTOLOGY_READ),
    WRITE_IMPORT_LOCK("write_import_lock", ToolFamily.IMPORT_AND_CATALOG, true,
            Capability.ONTOLOGY_ADMIN, Capability.FILESYSTEM_PROJECT_READ, Capability.FILESYSTEM_PROJECT_WRITE),
    VERIFY_IMPORT_LOCK("verify_import_lock", ToolFamily.IMPORT_AND_CATALOG, true,
            Capability.ONTOLOGY_READ, Capability.FILESYSTEM_PROJECT_READ),
    VALIDATE_CATALOG("validate_catalog", ToolFamily.IMPORT_AND_CATALOG, true,
            Capability.ONTOLOGY_READ, Capability.FILESYSTEM_PROJECT_READ),
    WRITE_CATALOG("write_catalog", ToolFamily.IMPORT_AND_CATALOG, true,
            Capability.ONTOLOGY_ADMIN, Capability.FILESYSTEM_PROJECT_WRITE),
    SIMULATE_FRAMEWORK_MERGE("simulate_framework_merge", ToolFamily.IMPORT_AND_CATALOG, true,
            Capability.ONTOLOGY_READ, Capability.FILESYSTEM_PROJECT_READ),

    // ---- REASONING_READ ----
    GET_REASONER_CAPABILITIES("get_reasoner_capabilities", ToolFamily.REASONING_READ, true, Capability.ONTOLOGY_READ),
    RUN_REASONER("run_reasoner", ToolFamily.REASONING_READ, true, Capability.ONTOLOGY_READ),
    GET_UNSATISFIABLE_CLASSES("get_unsatisfiable_classes", ToolFamily.REASONING_READ, true, Capability.ONTOLOGY_READ),
    GET_INFERRED_SUPERCLASSES("get_inferred_superclasses", ToolFamily.REASONING_READ, true, Capability.ONTOLOGY_READ),
    EXPLAIN_ENTAILMENT("explain_entailment", ToolFamily.REASONING_READ, true, Capability.ONTOLOGY_READ),
    GET_EXPLANATIONS("get_explanations", ToolFamily.REASONING_READ, true, Capability.ONTOLOGY_READ),
    EXPLAIN_INCONSISTENCY("explain_inconsistency", ToolFamily.REASONING_READ, true, Capability.ONTOLOGY_READ),
    EXECUTE_DL_QUERY("execute_dl_query", ToolFamily.REASONING_READ, true, Capability.ONTOLOGY_READ),
    LIST_REASONERS("list_reasoners", ToolFamily.REASONING_READ, true, Capability.ONTOLOGY_READ),
    DIAGNOSE_MISSING_INFERENCE("diagnose_missing_inference", ToolFamily.REASONING_READ, true, Capability.ONTOLOGY_READ),

    // ---- REASONING_ADMIN ----
    SET_REASONER("set_reasoner", ToolFamily.REASONING_ADMIN, true, Capability.ONTOLOGY_ADMIN),
    MATERIALIZE_INFERENCES("materialize_inferences", ToolFamily.REASONING_ADMIN, true,
            Capability.ONTOLOGY_READ, Capability.FILESYSTEM_PROJECT_READ),
    COMMIT_MATERIALIZATION("commit_materialization", ToolFamily.REASONING_ADMIN, true,
            Capability.ONTOLOGY_ADMIN, Capability.ONTOLOGY_CURATE, Capability.FILESYSTEM_PROJECT_READ),

    // ---- SPARQL ----
    SPARQL_QUERY("sparql_query", ToolFamily.SPARQL, true, Capability.ONTOLOGY_READ),
    SPARQL_SCHEMA("sparql_schema", ToolFamily.SPARQL, true, Capability.ONTOLOGY_READ),
    SPARQL_VALIDATE("sparql_validate", ToolFamily.SPARQL, true, Capability.ONTOLOGY_READ),

    // ---- RULES ----
    LIST_RULES("list_rules", ToolFamily.RULES, true, Capability.ONTOLOGY_READ),
    ADD_RULE("add_rule", ToolFamily.RULES, true, Capability.ONTOLOGY_CURATE),
    REMOVE_RULE("remove_rule", ToolFamily.RULES, true, Capability.ONTOLOGY_CURATE),
    VALIDATE_RULES("validate_rules", ToolFamily.RULES, true, Capability.ONTOLOGY_READ),

    // ---- QUALITY_AND_DIFF ----
    DIFF_ONTOLOGIES("diff_ontologies", ToolFamily.QUALITY_AND_DIFF, true, Capability.ONTOLOGY_READ),
    SEMANTIC_DIFF("semantic_diff", ToolFamily.QUALITY_AND_DIFF, true, Capability.ONTOLOGY_READ),
    ANALYZE_CHANGE_IMPACT("analyze_change_impact", ToolFamily.QUALITY_AND_DIFF, true, Capability.ONTOLOGY_READ),
    VALIDATE_ONTOLOGY("validate_ontology", ToolFamily.QUALITY_AND_DIFF, true, Capability.ONTOLOGY_READ),
    AUDIT_MODELING_QUALITY("audit_modeling_quality", ToolFamily.QUALITY_AND_DIFF, true, Capability.ONTOLOGY_READ),
    VALIDATE_GOVERNANCE("validate_governance", ToolFamily.QUALITY_AND_DIFF, true, Capability.ONTOLOGY_READ),
    ADD_COMPETENCY_QUESTION("add_competency_question", ToolFamily.QUALITY_AND_DIFF, true, Capability.ONTOLOGY_CURATE),
    LIST_COMPETENCY_QUESTIONS("list_competency_questions", ToolFamily.QUALITY_AND_DIFF, true,
            Capability.ONTOLOGY_READ),
    REMOVE_COMPETENCY_QUESTION("remove_competency_question", ToolFamily.QUALITY_AND_DIFF, true,
            Capability.ONTOLOGY_CURATE),
    RUN_COMPETENCY_QUESTIONS("run_competency_questions", ToolFamily.QUALITY_AND_DIFF, true, Capability.ONTOLOGY_READ),
    VERIFY_ONTOLOGY("verify_ontology", ToolFamily.QUALITY_AND_DIFF, true, Capability.ONTOLOGY_READ),
    SHACL_VALIDATE("shacl_validate", ToolFamily.QUALITY_AND_DIFF, true, Capability.ONTOLOGY_READ),
    VALIDATE_FOL_ALIGNMENT("validate_fol_alignment", ToolFamily.QUALITY_AND_DIFF, true, Capability.ONTOLOGY_READ),
    ANALYZE_CQ_COVERAGE("analyze_cq_coverage", ToolFamily.QUALITY_AND_DIFF, true,
            Capability.ONTOLOGY_READ, Capability.FILESYSTEM_PROJECT_READ),

    // ---- PROJECT_POLICY_AND_QC ----
    GET_PROJECT_POLICY("get_project_policy", ToolFamily.PROJECT_POLICY_AND_QC, true,
            Capability.ONTOLOGY_READ, Capability.FILESYSTEM_PROJECT_READ),
    VALIDATE_PROJECT_POLICY("validate_project_policy", ToolFamily.PROJECT_POLICY_AND_QC, true,
            Capability.ONTOLOGY_READ, Capability.FILESYSTEM_PROJECT_READ),
    RUN_PROJECT_QC("run_project_qc", ToolFamily.PROJECT_POLICY_AND_QC, true,
            Capability.ONTOLOGY_READ, Capability.FILESYSTEM_PROJECT_READ),
    WRITE_PROJECT_POLICY_TEMPLATE("write_project_policy_template", ToolFamily.PROJECT_POLICY_AND_QC, true,
            Capability.ONTOLOGY_ADMIN, Capability.FILESYSTEM_PROJECT_WRITE),
    WRITE_PROJECT_POLICY("write_project_policy", ToolFamily.PROJECT_POLICY_AND_QC, true,
            Capability.ONTOLOGY_ADMIN, Capability.FILESYSTEM_PROJECT_WRITE),
    RUN_QC_SUITE("run_qc_suite", ToolFamily.PROJECT_POLICY_AND_QC, true, Capability.ONTOLOGY_READ),
    RUN_RELEASE_GATE("run_release_gate", ToolFamily.PROJECT_POLICY_AND_QC, true,
            Capability.ONTOLOGY_RELEASE, Capability.FILESYSTEM_PROJECT_READ),
    SCAFFOLD_ABOX_FIXTURE("scaffold_abox_fixture", ToolFamily.PROJECT_POLICY_AND_QC, true,
            Capability.ONTOLOGY_READ, Capability.FILESYSTEM_PROJECT_READ, Capability.FILESYSTEM_PROJECT_WRITE),
    ADD_TEST_SUITE("add_test_suite", ToolFamily.PROJECT_POLICY_AND_QC, true,
            Capability.ONTOLOGY_ADMIN, Capability.FILESYSTEM_PROJECT_READ, Capability.FILESYSTEM_PROJECT_WRITE),
    ADD_CONFLICT_SUITE("add_conflict_suite", ToolFamily.PROJECT_POLICY_AND_QC, true,
            Capability.ONTOLOGY_ADMIN, Capability.FILESYSTEM_PROJECT_READ, Capability.FILESYSTEM_PROJECT_WRITE),

    // ---- MAPPINGS ----
    LIST_MAPPINGS("list_mappings", ToolFamily.MAPPINGS, true,
            Capability.ONTOLOGY_READ, Capability.FILESYSTEM_PROJECT_READ),
    ADD_MAPPING("add_mapping", ToolFamily.MAPPINGS, true,
            Capability.ONTOLOGY_CURATE, Capability.FILESYSTEM_PROJECT_READ, Capability.FILESYSTEM_PROJECT_WRITE),
    UPDATE_MAPPING("update_mapping", ToolFamily.MAPPINGS, true,
            Capability.ONTOLOGY_CURATE, Capability.FILESYSTEM_PROJECT_READ, Capability.FILESYSTEM_PROJECT_WRITE),
    REMOVE_MAPPING("remove_mapping", ToolFamily.MAPPINGS, true,
            Capability.ONTOLOGY_CURATE, Capability.FILESYSTEM_PROJECT_READ, Capability.FILESYSTEM_PROJECT_WRITE),
    UPDATE_MAPPING_SET_METADATA("update_mapping_set_metadata", ToolFamily.MAPPINGS, true,
            Capability.ONTOLOGY_CURATE, Capability.FILESYSTEM_PROJECT_READ, Capability.FILESYSTEM_PROJECT_WRITE),
    EXTRACT_MAPPINGS_FROM_ONTOLOGY("extract_mappings_from_ontology", ToolFamily.MAPPINGS, true,
            Capability.ONTOLOGY_CURATE, Capability.FILESYSTEM_PROJECT_READ, Capability.FILESYSTEM_PROJECT_WRITE),
    IMPORT_SSSOM("import_sssom", ToolFamily.MAPPINGS, true,
            Capability.ONTOLOGY_CURATE, Capability.FILESYSTEM_PROJECT_READ, Capability.FILESYSTEM_PROJECT_WRITE),
    EXPORT_SSSOM("export_sssom", ToolFamily.MAPPINGS, true,
            Capability.ONTOLOGY_READ, Capability.FILESYSTEM_PROJECT_READ, Capability.FILESYSTEM_PROJECT_WRITE),
    VALIDATE_MAPPINGS("validate_mappings", ToolFamily.MAPPINGS, true,
            Capability.ONTOLOGY_READ, Capability.FILESYSTEM_PROJECT_READ),
    STAGE_MAPPING_CANDIDATES("stage_mapping_candidates", ToolFamily.MAPPINGS, true,
            Capability.ONTOLOGY_CURATE, Capability.FILESYSTEM_PROJECT_READ, Capability.FILESYSTEM_PROJECT_WRITE),
    PREVIEW_MAPPING_TRIAGE("preview_mapping_triage", ToolFamily.MAPPINGS, true,
            Capability.ONTOLOGY_READ, Capability.FILESYSTEM_PROJECT_READ),
    COMMIT_MAPPING_TRIAGE("commit_mapping_triage", ToolFamily.MAPPINGS, true,
            Capability.ONTOLOGY_CURATE, Capability.FILESYSTEM_PROJECT_READ, Capability.FILESYSTEM_PROJECT_WRITE),
    PREVIEW_BRIDGE_MODULE("preview_bridge_module", ToolFamily.MAPPINGS, true,
            Capability.ONTOLOGY_READ, Capability.FILESYSTEM_PROJECT_READ),

    // ---- TEMPLATES ----
    INSPECT_ONTOLOGY_TEMPLATE("inspect_ontology_template", ToolFamily.TEMPLATES, true,
            Capability.ONTOLOGY_READ, Capability.FILESYSTEM_PROJECT_READ),
    COMPILE_ONTOLOGY_TEMPLATE("compile_ontology_template", ToolFamily.TEMPLATES, true,
            Capability.ONTOLOGY_READ, Capability.FILESYSTEM_PROJECT_READ, Capability.FILESYSTEM_PROJECT_WRITE),
    PREVIEW_ONTOLOGY_TEMPLATE("preview_ontology_template", ToolFamily.TEMPLATES, true,
            Capability.ONTOLOGY_CURATE, Capability.FILESYSTEM_PROJECT_READ),
    INSTANTIATE_DESIGN_PATTERN("instantiate_design_pattern", ToolFamily.TEMPLATES, true,
            Capability.ONTOLOGY_CURATE, Capability.FILESYSTEM_PROJECT_READ),

    // ---- EXTERNAL_TERMS ----
    SEARCH_EXTERNAL_TERMS("search_external_terms", ToolFamily.EXTERNAL_TERMS, true,
            Capability.ONTOLOGY_READ, Capability.FILESYSTEM_PROJECT_READ, Capability.NETWORK_ACCESS),
    INSPECT_EXTERNAL_TERM("inspect_external_term", ToolFamily.EXTERNAL_TERMS, true,
            Capability.ONTOLOGY_READ, Capability.FILESYSTEM_PROJECT_READ, Capability.NETWORK_ACCESS),
    PROPOSE_TERM_REUSE("propose_term_reuse", ToolFamily.EXTERNAL_TERMS, true,
            Capability.ONTOLOGY_READ, Capability.FILESYSTEM_PROJECT_READ, Capability.NETWORK_ACCESS),
    ACCEPT_REUSE_PROPOSAL("accept_reuse_proposal", ToolFamily.EXTERNAL_TERMS, true,
            Capability.ONTOLOGY_CURATE, Capability.FILESYSTEM_PROJECT_READ, Capability.FILESYSTEM_PROJECT_WRITE),

    // ---- JOBS_AND_RELEASE ----
    START_JOB("start_job", ToolFamily.JOBS_AND_RELEASE, true,
            Capability.ONTOLOGY_READ, Capability.FILESYSTEM_PROJECT_READ),
    GET_JOB("get_job", ToolFamily.JOBS_AND_RELEASE, true, Capability.ONTOLOGY_READ),
    CANCEL_JOB("cancel_job", ToolFamily.JOBS_AND_RELEASE, true, Capability.ONTOLOGY_READ),
    LIST_JOBS("list_jobs", ToolFamily.JOBS_AND_RELEASE, true, Capability.ONTOLOGY_READ),
    EXPORT_JOB_ARTIFACT("export_job_artifact", ToolFamily.JOBS_AND_RELEASE, true,
            Capability.ONTOLOGY_READ, Capability.FILESYSTEM_PROJECT_READ, Capability.FILESYSTEM_PROJECT_WRITE),
    PREPARE_RELEASE("prepare_release", ToolFamily.JOBS_AND_RELEASE, true,
            Capability.ONTOLOGY_RELEASE, Capability.FILESYSTEM_PROJECT_READ, Capability.FILESYSTEM_PROJECT_WRITE),
    EXPORT_AUDIT_LOG("export_audit_log", ToolFamily.JOBS_AND_RELEASE, true,
            Capability.SERVER_ADMIN, Capability.FILESYSTEM_PROJECT_READ, Capability.FILESYSTEM_PROJECT_WRITE),
    EXPORT_GROUNDING_SIGNALS("export_grounding_signals", ToolFamily.JOBS_AND_RELEASE, true,
            Capability.ONTOLOGY_READ, Capability.FILESYSTEM_PROJECT_READ, Capability.FILESYSTEM_PROJECT_WRITE),

    // ---- INTERACTION_AND_SURFACE ----
    ASK_USER_CHOICE("ask_user_choice", ToolFamily.INTERACTION_AND_SURFACE, true, Capability.ONTOLOGY_READ),
    FOCUS_ENTITY_IN_UI("focus_entity_in_ui", ToolFamily.INTERACTION_AND_SURFACE, true, Capability.ONTOLOGY_READ),
    GET_HEADLESS_CAPABILITIES("get_headless_capabilities", ToolFamily.INTERACTION_AND_SURFACE, false);

    private static final Map<String, BuiltInTool> BY_WIRE_NAME;
    private static final Set<BuiltInTool> LIVE_TOOLS;
    private static final Set<String> LIVE_WIRE_NAMES;

    static {
        Map<String, BuiltInTool> byName = new LinkedHashMap<>();
        EnumSet<BuiltInTool> live = EnumSet.noneOf(BuiltInTool.class);
        Set<String> liveNames = new LinkedHashSet<>();
        for (BuiltInTool tool : values()) {
            if (byName.putIfAbsent(tool.wireName, tool) != null) {
                throw new IllegalStateException("Duplicate BuiltInTool wireName: " + tool.wireName);
            }
            if (tool.liveBuiltIn) {
                live.add(tool);
                liveNames.add(tool.wireName);
            }
        }
        BY_WIRE_NAME = Collections.unmodifiableMap(byName);
        LIVE_TOOLS = Collections.unmodifiableSet(live);
        LIVE_WIRE_NAMES = Collections.unmodifiableSet(liveNames);
    }

    private final String wireName;
    private final ToolFamily family;
    private final boolean liveBuiltIn;
    private final Set<String> requiredCapabilities;

    BuiltInTool(String wireName, ToolFamily family, boolean liveBuiltIn, Capability... capabilities) {
        this.wireName = wireName;
        this.family = family;
        this.liveBuiltIn = liveBuiltIn;
        Set<String> caps = new LinkedHashSet<>();
        for (Capability capability : capabilities) {
            caps.add(capability.value());
        }
        this.requiredCapabilities = Collections.unmodifiableSet(caps);
    }

    public String wireName() {
        return wireName;
    }

    public ToolFamily family() {
        return family;
    }

    public boolean isLiveBuiltIn() {
        return liveBuiltIn;
    }

    public Set<String> requiredCapabilities() {
        return requiredCapabilities;
    }

    public static Optional<BuiltInTool> fromWireName(String name) {
        if (name == null || name.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(BY_WIRE_NAME.get(name));
    }

    public static Set<BuiltInTool> liveTools() {
        return LIVE_TOOLS;
    }

    public static Set<String> liveWireNames() {
        return LIVE_WIRE_NAMES;
    }

    public static String familyIdOf(String toolName) {
        BuiltInTool tool = BY_WIRE_NAME.get(toolName);
        return tool == null ? "extension" : tool.family().id();
    }
}
