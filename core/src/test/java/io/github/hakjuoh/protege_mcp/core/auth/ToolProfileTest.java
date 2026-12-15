package io.github.hakjuoh.protege_mcp.core.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import io.github.hakjuoh.protege_mcp.core.headless.HeadlessToolCatalog;

class ToolProfileTest {

    @Test
    void parseAndFromConfigFailClosedOnUnknownProfiles() {
        assertEquals(ToolProfile.FULL, ToolProfile.parse("full"));
        assertEquals(ToolProfile.AUTHORING, ToolProfile.parse(" AUTHORING "));
        assertEquals(ToolProfile.QC_ONLY, ToolProfile.parse("qc-only"));
        assertEquals(ToolProfile.READ_ONLY, ToolProfile.parse("Read-Only"));

        assertThrows(IllegalArgumentException.class, () -> ToolProfile.parse(null));
        assertThrows(IllegalArgumentException.class, () -> ToolProfile.parse("   "));
        assertThrows(IllegalArgumentException.class, () -> ToolProfile.parse("invalid"));

        assertEquals(ToolProfile.FULL, ToolProfile.fromConfig(null));
        assertEquals(ToolProfile.FULL, ToolProfile.fromConfig(""));
        assertEquals(ToolProfile.QC_ONLY, ToolProfile.fromConfig("qc-only"));
        assertThrows(IllegalArgumentException.class, () -> ToolProfile.fromConfig("legacy-bogus"));
    }

    @Test
    void everyExplicitProfileContainsOnlyKnownToolsAndRespectsSubsetInvariants() {
        for (ToolProfile profile : new ToolProfile[] {
                ToolProfile.AUTHORING, ToolProfile.QC_ONLY, ToolProfile.READ_ONLY}) {
            for (String tool : profile.explicitAllowedTools()) {
                assertTrue(ToolCapabilityCatalog.names().contains(tool)
                                || HeadlessToolCatalog.SURFACE_TOOL.equals(tool),
                        () -> "Unknown tool '" + tool + "' in profile " + profile.id());
            }
        }
        assertTrue(ToolProfile.READ_ONLY.explicitAllowedTools()
                .containsAll(ToolProfile.QC_ONLY.explicitAllowedTools()),
                "qc-only must be a strict subset of read-only");
        assertTrue(ToolProfile.READ_ONLY.explicitAllowedTools().size()
                > ToolProfile.QC_ONLY.explicitAllowedTools().size());
        assertFalse(ToolProfile.QC_ONLY.allows("apply_changes"));
        assertFalse(ToolProfile.READ_ONLY.allows("commit_change_set"));
        assertFalse(ToolProfile.AUTHORING.allows("prepare_release"));
        assertTrue(ToolProfile.AUTHORING.allows("apply_changes"));
        assertTrue(ToolProfile.FULL.allows("prepare_release"));

        for (BuiltInTool tool : BuiltInTool.liveTools()) {
            assertTrue(ToolCapabilityCatalog.names().contains(tool.wireName()),
                    () -> "Missing live tool in ToolCapabilityCatalog: " + tool.wireName());
            assertEquals(tool, BuiltInTool.fromWireName(tool.wireName()).orElseThrow());
        }
        for (ToolFamily family : ToolFamily.values()) {
            assertFalse(family.tools().isEmpty(),
                    () -> "Empty ToolFamily: " + family.id());
            assertEquals(family, ToolFamily.parse(family.id()));
        }
    }
}
