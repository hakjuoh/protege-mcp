package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import javax.swing.JComboBox;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.protege.editor.core.prefs.Preferences;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.catalog.McpCatalog;
import io.github.hakjuoh.protege_mcp.config.McpConfig;
import io.github.hakjuoh.protege_mcp.contracts.HeadlessParityToolSchemas;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfile;
import io.github.hakjuoh.protege_mcp.core.headless.HeadlessToolCatalog;
import io.github.hakjuoh.protege_mcp.server.HeadlessAccess;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.OntologyAccess;
import io.github.hakjuoh.protege_mcp.ui.McpPreferencesPanel;

class ToolProfileCatalogTest {

    @TempDir
    Path temp;

    private String originalHome;
    private String savedProfile;

    @BeforeEach
    void setup() {
        originalHome = System.getProperty("user.home");
        System.setProperty("user.home", temp.toString());
        savedProfile = McpConfig.prefs().getString(McpConfig.KEY_TOOL_PROFILE, "");
    }

    @AfterEach
    void teardown() {
        McpConfig.prefs().putString(McpConfig.KEY_TOOL_PROFILE, savedProfile == null ? "" : savedProfile);
        if (originalHome == null) {
            System.clearProperty("user.home");
        } else {
            System.setProperty("user.home", originalHome);
        }
    }

    @Test
    void toolCatalogFiltersByProfileAndEnforcesReadOnlySafety() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLOntology ont = mgr.createOntology(IRI.create("https://example.org/profile-catalog"));
        OntologyAccess access = HeadlessAccess.over(FakeModelManager.withNoReasonerSelected(ont));
        ToolContext ctx = new ToolContext(access, new McpServerController(access));

        Set<String> full = ToolCatalog.buildAll(ctx, ToolProfile.FULL).stream()
                .map(s -> s.tool().name()).collect(Collectors.toSet());
        Set<String> authoring = ToolCatalog.buildAll(ctx, ToolProfile.AUTHORING).stream()
                .map(s -> s.tool().name()).collect(Collectors.toSet());
        Set<String> qcOnly = ToolCatalog.buildAll(ctx, ToolProfile.QC_ONLY).stream()
                .map(s -> s.tool().name()).collect(Collectors.toSet());
        Set<String> readOnly = ToolCatalog.buildAll(ctx, ToolProfile.READ_ONLY).stream()
                .map(s -> s.tool().name()).collect(Collectors.toSet());

        assertEquals(McpCatalog.get().toolNames(), full);
        assertEquals(123, full.size());
        assertEquals(89, authoring.size());
        assertEquals(46, qcOnly.size());
        assertEquals(52, readOnly.size());

        assertTrue(full.contains("gather_ontologies"));
        assertFalse(authoring.contains("gather_ontologies"));
        assertFalse(readOnly.contains("gather_ontologies"));
        assertTrue(full.contains("close_ontology"));
        assertFalse(authoring.contains("close_ontology"));
        assertFalse(authoring.contains("load_ontology"));
        assertTrue(authoring.contains("apply_changes"));
        assertTrue(authoring.contains("create_terms"));
        assertTrue(authoring.contains("rename_entities"));
        assertTrue(authoring.contains("refactor_axioms"));
        assertTrue(authoring.contains("normalize_annotations"));
        assertFalse(authoring.contains("transfer_axioms"));
        assertFalse(authoring.contains("merge_ontologies"));
        assertTrue(full.contains("transfer_axioms"));
        assertTrue(full.contains("merge_ontologies"));
        assertFalse(readOnly.contains("preview_change_set"));
        assertFalse(readOnly.contains("materialize_inferences"));
        assertTrue(readOnly.contains("preview_changes"));
        assertFalse(qcOnly.contains("preview_changes"));
        assertTrue(qcOnly.contains("run_project_qc"));

        // Every read-only & qc-only live tool must declare readOnlyHint == true.
        for (String name : readOnly) {
            assertTrue(McpCatalog.get().tool(name).annotations().readOnlyHint(),
                    () -> "Tool '" + name + "' in read-only profile lacks readOnlyHint=true");
        }
        for (String name : qcOnly) {
            assertTrue(McpCatalog.get().tool(name).annotations().readOnlyHint(),
                    () -> "Tool '" + name + "' in qc-only profile lacks readOnlyHint=true");
        }
    }

    @Test
    void mcpConfigAndPreferencesPanelPersistToolProfileAndFailClosed() throws Exception {
        Preferences prefs = McpConfig.prefs();
        prefs.putString(McpConfig.KEY_TOOL_PROFILE, "");
        assertEquals(ToolProfile.FULL, McpConfig.load().getToolProfile());

        McpPreferencesPanel panel = new McpPreferencesPanel();
        panel.initialise();
        JComboBox<?> combo = findProfileCombo(panel);
        org.junit.jupiter.api.Assertions.assertNotNull(combo, "toolProfileCombo not found in McpPreferencesPanel");
        assertEquals("full", combo.getSelectedItem());
        combo.setSelectedItem("qc-only");
        panel.applyChanges();
        assertEquals("qc-only", prefs.getString(McpConfig.KEY_TOOL_PROFILE, ""));
        assertEquals(ToolProfile.QC_ONLY, McpConfig.load().getToolProfile());
        panel.dispose();

        prefs.putString(McpConfig.KEY_TOOL_PROFILE, "not-a-profile");
        assertThrows(IllegalArgumentException.class, McpConfig::load);
    }

    @Test
    void assistantDefaultPresetClampsToServerCeilingAndFormatsQueryParam() {
        assertEquals(ToolProfile.AUTHORING,
                McpConfig.defaultAssistantToolProfile(true, false, ToolProfile.FULL));
        assertEquals(ToolProfile.READ_ONLY,
                McpConfig.defaultAssistantToolProfile(false, false, ToolProfile.FULL));
        assertEquals(ToolProfile.QC_ONLY,
                McpConfig.defaultAssistantToolProfile(true, false, ToolProfile.QC_ONLY));
        assertEquals(ToolProfile.AUTHORING,
                McpConfig.clampProfileToCeiling(ToolProfile.QC_ONLY, ToolProfile.AUTHORING));
        assertEquals("http://127.0.0.1:8123/mcp?tool_profile=qc-only",
                McpConfig.appendToolProfileParam("http://127.0.0.1:8123/mcp", ToolProfile.QC_ONLY));
    }

    @Test
    @SuppressWarnings("unchecked")
    void headlessParityToolsMatchLiveCatalogInputSchemas() {
        McpCatalog catalog = McpCatalog.get();
        for (String name : HeadlessParityToolSchemas.NAMES) {
            Map<String, Object> liveInput = catalog.tool(name).inputSchema();
            Map<String, Object> headlessInput = HeadlessToolCatalog.definition(name).inputSchema();
            Map<String, Object> liveProps = (Map<String, Object>) liveInput.getOrDefault("properties", Map.of());
            Map<String, Object> headlessProps =
                    (Map<String, Object>) headlessInput.getOrDefault("properties", Map.of());
            assertEquals(liveProps.keySet(), headlessProps.keySet(),
                    () -> "Input schema property keys drifted for headless parity tool: " + name);
            List<String> liveReq = (List<String>) liveInput.getOrDefault("required", List.of());
            List<String> headlessReq = (List<String>) headlessInput.getOrDefault("required", List.of());
            assertEquals(liveReq, headlessReq,
                    () -> "Input schema required fields drifted for headless parity tool: " + name);
        }
    }

    private static JComboBox<?> findProfileCombo(Container root) {
        for (Component child : root.getComponents()) {
            if (child instanceof JComboBox<?> combo && combo.getItemCount() == 4
                    && "full".equals(combo.getItemAt(0))) {
                return combo;
            }
            if (child instanceof Container nested) {
                JComboBox<?> found = findProfileCombo(nested);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
