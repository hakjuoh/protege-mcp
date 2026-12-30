package io.github.hakjuoh.protege_mcp.contracts;

import java.util.Set;

/**
 * Exact tool-name allowlists of tools that still publish the open (untyped) success schema. Every tool
 * outside these sets must declare an explicit typed output schema; the sets only shrink as tools are typed.
 */
public final class UntypedOutputTools {

    private static final Set<String> LIVE = Set.of(
            "get_model_revision",
            "create_terms", "create_properties",
            "deprecate_entity", "move_class", "delete_entity", "set_ontology_id",
            "add_import", "set_prefix", "remove_prefix", "remove_import",
            "add_ontology_annotation", "remove_ontology_annotation",
            "extract_module",
            "list_rules", "add_rule", "remove_rule", "inspect_imports",
            "validate_catalog", "write_catalog",
            "analyze_change_impact",
            "validate_governance",
            "shacl_validate", "get_project_policy",
            "run_project_qc", "run_release_gate",
            "prepare_release");

    private static final Set<String> HEADLESS = Set.of(
            "get_headless_capabilities", "get_project_policy", "run_project_qc",
            "run_release_gate", "prepare_release");

    private UntypedOutputTools() {
    }

    public static Set<String> liveTools() {
        return LIVE;
    }

    public static Set<String> headlessTools() {
        return HEADLESS;
    }
}
