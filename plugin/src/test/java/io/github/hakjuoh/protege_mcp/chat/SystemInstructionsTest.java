package io.github.hakjuoh.protege_mcp.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import io.github.hakjuoh.protege_mcp.catalog.McpCatalog;
import io.github.hakjuoh.protege_mcp.core.guides.GuideResources;
import io.github.hakjuoh.protege_mcp.resources.ResourceCatalog;
import io.modelcontextprotocol.server.McpServerFeatures.SyncResourceSpecification;
import io.modelcontextprotocol.spec.McpSchema.ReadResourceRequest;
import io.modelcontextprotocol.spec.McpSchema.ReadResourceResult;
import io.modelcontextprotocol.spec.McpSchema.TextResourceContents;

class SystemInstructionsTest {

    @Test
    void loadsCompactSystemInstructionWithCorePrinciplesAndGuideIndex() {
        String instruction = SystemInstructions.get();
        assertNotNull(instruction, "global system instruction must be loaded");
        assertFalse(instruction.isBlank(), "global system instruction must not be empty");
        assertTrue(instruction.lines().count() <= 80,
                "base system-instruction.md should stay compact (was " + instruction.lines().count() + " lines)");

        assertTrue(instruction.contains("Treat the Active Ontology Model as the Single Source of Truth"));
        assertTrue(instruction.contains("Ground Identifiers Before Reading or Creating"));
        assertTrue(instruction.contains("search_entities"));
        assertTrue(instruction.contains("get_ui_context"));
        assertTrue(instruction.contains("Stage, Preflight, and Commit Atomically"));
        assertTrue(instruction.contains("Verify Logic, Structure, and Requirements"));
        assertTrue(instruction.contains("Stay Ontology-Agnostic and Policy-Driven"));

        for (String uri : McpCatalog.get().resourceUris()) {
            assertTrue(instruction.contains(uri),
                    () -> "system-instruction.md must reference guide resource " + uri);
        }
    }

    @Test
    void guideResourcesCoverEveryCatalogToolWithWhenAndRelated() {
        String combinedGuides = ResourceCatalog.buildAll().stream()
                .map(spec -> ((TextResourceContents) spec.readHandler()
                        .apply(null, new ReadResourceRequest(spec.resource().uri()))
                        .contents().get(0)).text())
                .collect(Collectors.joining("\n\n"));

        Set<String> tools = McpCatalog.get().toolNames();
        List<String> missing = tools.stream()
                .filter(tool -> !combinedGuides.contains("#### `" + tool + "`"))
                .sorted()
                .toList();
        assertTrue(missing.isEmpty(), () -> "guide resources are missing tools: " + missing);

        for (String tool : tools) {
            String heading = "#### `" + tool + "`";
            int index = combinedGuides.indexOf(heading);
            assertTrue(index >= 0, () -> "missing heading " + heading + " in guide resources");

            int nextHeading = combinedGuides.indexOf("#### `", index + heading.length());
            String section = nextHeading >= 0
                    ? combinedGuides.substring(index, nextHeading)
                    : combinedGuides.substring(index);

            assertFalse(section.contains("- **Purpose:**"),
                    () -> tool + " should not have redundant Purpose (present in MCP catalog description)");
            assertTrue(section.contains("- **When to Use:**"),
                    () -> tool + " is missing When to Use in guide resources");
            assertTrue(section.contains("- **Related Tools:**"),
                    () -> tool + " is missing Related Tools in guide resources");
        }
    }

    @Test
    void resourceCatalogBuildsReadableMcpResources() {
        List<SyncResourceSpecification> specs = ResourceCatalog.buildAll();
        assertEquals(McpCatalog.get().resourceUris().size(), specs.size());
        for (SyncResourceSpecification spec : specs) {
            String uri = spec.resource().uri();
            ReadResourceResult result = spec.readHandler().apply(null, new ReadResourceRequest(uri));
            assertEquals(1, result.contents().size());
            TextResourceContents text = (TextResourceContents) result.contents().get(0);
            assertEquals(uri, text.uri());
            assertEquals(GuideResources.MIME_TYPE, text.mimeType());
            assertFalse(text.text().isBlank());
        }
    }

    @Test
    void loadThrowsWhenStreamIsNull() {
        assertThrows(IllegalStateException.class, () -> SystemInstructions.load(null));
    }

    @Test
    void loadReadsValidStreamContent() {
        InputStream stream = new ByteArrayInputStream("custom instruction".getBytes(StandardCharsets.UTF_8));
        String result = SystemInstructions.load(stream);
        assertEquals("custom instruction", result);
    }

    @Test
    void loadThrowsWhenStreamFails() {
        InputStream failingStream = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("simulated read error");
            }
        };
        assertThrows(IllegalStateException.class, () -> SystemInstructions.load(failingStream));
    }
}
