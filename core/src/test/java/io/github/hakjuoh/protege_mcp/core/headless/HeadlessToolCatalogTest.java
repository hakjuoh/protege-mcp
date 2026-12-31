package io.github.hakjuoh.protege_mcp.core.headless;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

import io.github.hakjuoh.protege_mcp.core.auth.ToolCapabilityCatalog;
import io.github.hakjuoh.protege_mcp.core.auth.Capability;

class HeadlessToolCatalogTest {

    @Test
    void supportedAndUnavailableNamesPartitionTheLiveCatalogExactly() {
        assertEquals(68, HeadlessToolCatalog.definitions().size());
        assertTrue(HeadlessToolCatalog.supportedNames().contains("list_reasoners"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("set_reasoner"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("extract_module"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("transfer_axioms"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("rename_entities"));
        assertFalse(HeadlessToolCatalog.supportedNames().contains("generate_project_crate"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("commit_change_set"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("discard_change_set"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("rebase_change_set"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("undo_change"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("redo_change"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("save_ontology"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("inspect_crate"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("manage_crate"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("validate_crate"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("analyze_cq_coverage"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("scaffold_abox_fixture"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("add_test_suite"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("add_conflict_suite"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("validate_fol_alignment"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("diagnose_missing_inference"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("simulate_framework_merge"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("preview_bridge_module"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("compile_bridge_module"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("semantic_diff"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("update_mapping"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("update_mapping_set_metadata"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("extract_mappings_from_ontology"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("run_competency_questions"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("stage_mapping_candidates"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("preview_mapping_triage"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("commit_mapping_triage"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("export_ontology_template"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("inspect_ontology_template"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("preview_ontology_template"));
        assertFalse(HeadlessToolCatalog.supportedNames().contains("compile_ontology_template"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("materialize_inferences"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("commit_materialization"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("load_ontology"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("preview_change_set"));
        assertTrue(HeadlessToolCatalog.supportedNames().contains("validate_ontology"));
        Set<String> headlessReasonerRead = Set.of(Capability.ONTOLOGY_READ.value(),
                Capability.FILESYSTEM_PROJECT_READ.value());
        assertEquals(headlessReasonerRead, HeadlessToolCatalog.definition(
                "get_reasoner_capabilities").requiredCapabilities());
        assertEquals(headlessReasonerRead, HeadlessToolCatalog.definition(
                "validate_rules").requiredCapabilities());
        assertEquals(Set.of(Capability.ONTOLOGY_ADMIN.value(),
                        Capability.ONTOLOGY_CURATE.value(),
                        Capability.FILESYSTEM_PROJECT_READ.value(),
                        Capability.FILESYSTEM_PROJECT_WRITE.value()),
                HeadlessToolCatalog.definition("commit_materialization")
                        .requiredCapabilities());
        assertTrue(HeadlessToolCatalog.supportedNames().contains(
                HeadlessToolCatalog.SURFACE_TOOL));
        assertTrue(HeadlessToolCatalog.definition(
                HeadlessToolCatalog.SURFACE_TOOL).requiredCapabilities().isEmpty());
        HeadlessToolCatalog.definitions().stream()
                .filter(definition -> !HeadlessToolCatalog.SURFACE_TOOL.equals(definition.name()))
                .forEach(definition -> assertFalse(definition.requiredCapabilities().isEmpty(),
                        definition.name()));
        assertFalse(HeadlessToolCatalog.unavailableLiveToolNames().contains(
                "validate_project_policy"));
        assertTrue(HeadlessToolCatalog.unavailableLiveToolNames().contains("create_entity"));

        Set<String> headlessLiveNames = new LinkedHashSet<>(HeadlessToolCatalog.supportedNames());
        headlessLiveNames.remove(HeadlessToolCatalog.SURFACE_TOOL);
        Set<String> partition = new LinkedHashSet<>(headlessLiveNames);
        partition.addAll(HeadlessToolCatalog.unavailableLiveToolNames());
        assertEquals(ToolCapabilityCatalog.names(), partition);
    }
}
