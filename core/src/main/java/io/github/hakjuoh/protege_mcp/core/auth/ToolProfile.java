package io.github.hakjuoh.protege_mcp.core.auth;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Named MCP tool-surface profiles filtering advertised and callable tools across live Protégé and
 * headless stdio servers (ADR 0010 decision 1). Unknown profile identifiers fail closed.
 */
public enum ToolProfile {
    FULL("full", Set.of()),
    AUTHORING("authoring", Set.of(
            "list_ontologies", "get_active_ontology", "summarize_ontology", "list_classes",
            "search_entities", "get_entity", "get_axioms_for_entity", "get_ontology_context",
            "get_entity_context", "get_model_revision",
            "create_class", "create_entity", "add_subclass_of", "add_annotation", "add_axiom",
            "remove_axiom", "apply_changes", "set_label", "undo_change", "redo_change",
            "save_ontology", "preview_changes", "preview_change_set", "commit_change_set",
            "discard_change_set", "rebase_change_set", "create_term", "create_terms",
            "create_property", "create_properties", "deprecate_entity", "move_class",
            "rename_entity", "rename_entities", "refactor_axioms", "normalize_annotations", "delete_entity", "set_prefix", "remove_prefix",
            "add_ontology_annotation", "remove_ontology_annotation",
            "run_reasoner", "get_unsatisfiable_classes", "get_inferred_superclasses",
            "explain_entailment", "get_explanations", "explain_inconsistency",
            "execute_dl_query", "list_reasoners", "set_reasoner",
            "sparql_query", "sparql_schema", "sparql_validate",
            "validate_ontology", "validate_governance", "add_competency_question",
            "list_competency_questions", "remove_competency_question",
            "run_competency_questions", "verify_ontology", "shacl_validate",
            "run_project_qc", "run_qc_suite", "diff_ontologies", "semantic_diff",
            "analyze_change_impact",
            "list_mappings", "add_mapping", "update_mapping", "remove_mapping",
            "update_mapping_set_metadata", "extract_mappings_from_ontology", "validate_mappings",
            "stage_mapping_candidates", "preview_mapping_triage", "commit_mapping_triage",
            "export_grounding_signals",
            "search_external_terms", "inspect_external_term", "propose_term_reuse",
            "accept_reuse_proposal",
            "start_job", "get_job", "cancel_job", "list_jobs",
            "inspect_ontology_template", "compile_ontology_template", "preview_ontology_template",
            "ask_user_choice",
            "get_headless_capabilities")),
    QC_ONLY("qc-only", Set.of(
            "list_ontologies", "get_active_ontology", "summarize_ontology", "list_classes",
            "search_entities", "get_entity", "get_axioms_for_entity", "get_ontology_context",
            "get_entity_context", "get_model_revision",
            "run_reasoner", "get_unsatisfiable_classes", "get_inferred_superclasses",
            "explain_entailment", "get_explanations", "explain_inconsistency",
            "execute_dl_query", "list_reasoners", "get_reasoner_capabilities", "validate_rules",
            "sparql_query", "sparql_schema", "sparql_validate",
            "validate_ontology", "validate_governance", "list_competency_questions",
            "run_competency_questions", "verify_ontology", "shacl_validate",
            "get_project_policy", "validate_project_policy", "run_project_qc", "run_qc_suite",
            "run_release_gate", "inspect_imports", "verify_import_lock", "validate_catalog",
            "list_mappings", "validate_mappings", "preview_mapping_triage",
            "inspect_ontology_template",
            "diff_ontologies", "semantic_diff", "analyze_change_impact",
            "get_job", "list_jobs",
            "get_headless_capabilities")),
    READ_ONLY("read-only", Set.of(
            "list_ontologies", "get_active_ontology", "summarize_ontology", "list_classes",
            "search_entities", "get_entity", "get_axioms_for_entity", "get_ontology_context",
            "get_entity_context", "get_model_revision",
            "preview_changes", "inspect_ontology_template", "ask_user_choice",
            "sparql_query", "sparql_schema", "sparql_validate",
            "run_reasoner", "get_unsatisfiable_classes", "get_inferred_superclasses",
            "explain_entailment", "get_explanations", "explain_inconsistency",
            "execute_dl_query", "list_reasoners", "get_reasoner_capabilities",
            "list_rules", "validate_rules",
            "validate_ontology", "validate_governance", "list_competency_questions",
            "run_competency_questions", "verify_ontology", "shacl_validate",
            "get_project_policy", "validate_project_policy", "run_project_qc", "run_qc_suite",
            "run_release_gate", "inspect_imports", "verify_import_lock", "validate_catalog",
            "list_mappings", "validate_mappings", "preview_mapping_triage",
            "diff_ontologies", "semantic_diff", "analyze_change_impact",
            "search_external_terms", "inspect_external_term", "propose_term_reuse",
            "get_job", "list_jobs",
            "get_headless_capabilities"));

    private final String id;
    private final Set<String> allowedTools;

    ToolProfile(String id, Set<String> allowedTools) {
        this.id = id;
        this.allowedTools = Collections.unmodifiableSet(new LinkedHashSet<>(allowedTools));
    }

    /** Stable lowercase wire/CLI identifier ({@code full}, {@code authoring}, {@code qc-only}, {@code read-only}). */
    public String id() {
        return id;
    }

    /** Parse a required CLI/explicit profile identifier; blank or unrecognized values fail closed. */
    public static ToolProfile parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException(
                    "Tool profile is required. Valid profiles: full, authoring, qc-only, read-only.");
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        for (ToolProfile profile : values()) {
            if (profile.id.equals(normalized)) {
                return profile;
            }
        }
        throw new IllegalArgumentException("Unknown tool profile '" + raw
                + "'. Valid profiles: full, authoring, qc-only, read-only.");
    }

    /**
     * Parse a stored config/preference profile value where blank/null defaults to {@link #FULL} for
     * upgrades, while any non-blank unknown value fails closed.
     */
    public static ToolProfile fromConfig(String raw) {
        if (raw == null || raw.isBlank()) {
            return FULL;
        }
        return parse(raw);
    }

    /** Whether {@code toolName} is permitted by this profile. */
    public boolean allows(String toolName) {
        if (toolName == null || toolName.isBlank()) {
            return false;
        }
        return this == FULL || allowedTools.contains(toolName);
    }

    /** Explicit non-full allowlist, or an empty set for {@link #FULL}. */
    public Set<String> explicitAllowedTools() {
        return allowedTools;
    }
}
