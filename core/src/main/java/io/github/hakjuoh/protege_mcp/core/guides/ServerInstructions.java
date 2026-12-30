package io.github.hakjuoh.protege_mcp.core.guides;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import io.github.hakjuoh.protege_mcp.contracts.schema.AnnotatedResourceSpec;

/**
 * Single source of truth for compact MCP server {@code initialize.instructions} and shared
 * operating guidance consumed by the live Protégé MCP server, the headless {@code stdio} server,
 * and the in-app Ontology Assistant.
 *
 * <p>The on-demand guide index table is rendered dynamically from {@link AnnotatedResourceSpec}
 * metadata so advertised URIs and descriptions never drift from {@link GuideResources}.
 */
public final class ServerInstructions {

    static final String CORE_RESOURCE = "/io/github/hakjuoh/protege_mcp/guides/core-instructions.md";

    private static final String LIVE_PREAMBLE =
            "Tools to read and edit the ontology currently open in Protégé Desktop. Every tool "
                    + "returns a structured JSON object (also mirrored as text). Edits flow "
                    + "through Protégé's OWLModelManager, so they appear in the GUI immediately "
                    + "and join the shared Undo stack (`undo_change`).";

    private static final String HEADLESS_PREAMBLE =
            "Offline, project-confined ontology authoring, QC, template, RO-Crate, and release "
                    + "tools over stdio. Call `get_headless_capabilities` before assuming a live "
                    + "Protégé Desktop UI or plugin-bridge operation exists.";

    private ServerInstructions() {
    }

    /** MCP {@code initialize.instructions} for the live Protégé Desktop HTTP server. */
    public static String liveServerInstructions() {
        return LiveHolder.INSTANCE;
    }

    /** MCP {@code initialize.instructions} for the headless {@code stdio} server. */
    public static String headlessServerInstructions() {
        return HeadlessHolder.INSTANCE;
    }

    /**
     * Shared core operating principles plus the dynamically generated table of on-demand
     * {@code protege-mcp://guides/*} MCP resources for the supplied specs.
     */
    public static String sharedGuidance(List<AnnotatedResourceSpec> resources) {
        StringBuilder sb = new StringBuilder(corePrinciples());
        if (resources != null && !resources.isEmpty()) {
            sb.append("\n\n## On-Demand Guide Resources (MCP Resources)\n\n");
            sb.append("Individual tool schemas are provided by the MCP server, and detailed "
                    + "per-tool selection guides are published as MCP Resources "
                    + "(`resources/list`, `resources/read`). Read a guide on demand when you need "
                    + "detailed workflow guidance for that domain:\n\n");
            sb.append("| Guide Resource URI | Scope |\n");
            sb.append("| --- | --- |\n");
            for (AnnotatedResourceSpec spec : resources) {
                sb.append("| `").append(spec.uri()).append("` | ")
                        .append(spec.description()).append(" |\n");
            }
        }
        sb.append("\nGuided multi-step recipes are also available as MCP Prompts (`prompts/list`).");
        return sb.toString().trim();
    }

    static String corePrinciples() {
        return CoreHolder.INSTANCE;
    }

    static String load(InputStream input, String resourceName) {
        if (input == null) {
            throw new IllegalStateException("Instruction resource is missing: " + resourceName);
        }
        try (input) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read instruction resource " + resourceName, e);
        }
    }

    private static final class CoreHolder {
        private static final String INSTANCE = load(
                ServerInstructions.class.getResourceAsStream(CORE_RESOURCE), CORE_RESOURCE);
    }

    private static final class LiveHolder {
        private static final String INSTANCE =
                LIVE_PREAMBLE + "\n\n" + sharedGuidance(GuideResources.specs());
    }

    private static final class HeadlessHolder {
        private static final String INSTANCE =
                HEADLESS_PREAMBLE + "\n\n" + sharedGuidance(GuideResources.headlessSpecs());
    }
}
