package io.github.hakjuoh.protege_mcp.resources;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import io.modelcontextprotocol.server.McpServerFeatures.SyncResourceSpecification;
import io.modelcontextprotocol.spec.McpSchema.ReadResourceResult;
import io.modelcontextprotocol.spec.McpSchema.Resource;
import io.modelcontextprotocol.spec.McpSchema.TextResourceContents;

/**
 * Publishes on-demand workflow guides as static MCP Resources ({@code protege://guides/*}) so
 * clients can keep base system instructions compact and load detailed tool guidance only when
 * needed.
 */
public final class GuideResourceCatalog {

    public static final String MIME_TYPE = "text/markdown";

    public record Guide(String uri, String name, String title, String description, String resourcePath) {
        public String content() {
            return loadText(resourcePath);
        }
    }

    private static final List<Guide> GUIDES = List.of(
            new Guide(
                    "protege://guides/exploration",
                    "exploration-guide",
                    "Exploration, Grounding, SPARQL & Competency Questions",
                    "Detailed tool selection guide for ontology orientation, IRI grounding, entity context, UI focus, SPARQL queries, and competency questions.",
                    "/io/github/hakjuoh/protege_mcp/guides/exploration.md"),
            new Guide(
                    "protege://guides/authoring",
                    "authoring-guide",
                    "Authoring, Refactoring, Templates & Transactional Edits",
                    "Detailed tool selection guide for entity/axiom authoring, refactoring, annotation normalization, templates, design patterns, SWRL rules, and transactional change sets.",
                    "/io/github/hakjuoh/protege_mcp/guides/authoring.md"),
            new Guide(
                    "protege://guides/verification",
                    "verification-guide",
                    "Reasoning, Quality Control, FOL Alignment & Test Suites",
                    "Detailed tool selection guide for OWL reasoners, explanations, modeling/governance QC, FOL/CLIF alignment, SHACL, CQ coverage, test suites, and background jobs.",
                    "/io/github/hakjuoh/protege_mcp/guides/verification.md"),
            new Guide(
                    "protege://guides/alignment-release",
                    "alignment-release-guide",
                    "Vocabulary Reuse, SSSOM Alignment, Imports, Policy & Release",
                    "Detailed tool selection guide for external vocabulary reuse, SSSOM mappings, bridge modules, imports/catalogs, project policy, diffs, saving, and release gates.",
                    "/io/github/hakjuoh/protege_mcp/guides/alignment-release.md"));

    private GuideResourceCatalog() {
    }

    public static List<Guide> guides() {
        return GUIDES;
    }

    public static List<SyncResourceSpecification> buildAll() {
        List<SyncResourceSpecification> specs = new ArrayList<>(GUIDES.size());
        for (Guide guide : GUIDES) {
            String text = guide.content();
            Resource resource = Resource.builder()
                    .uri(guide.uri())
                    .name(guide.name())
                    .title(guide.title())
                    .description(guide.description())
                    .mimeType(MIME_TYPE)
                    .size((long) text.getBytes(StandardCharsets.UTF_8).length)
                    .build();
            specs.add(new SyncResourceSpecification(resource, (exchange, request) ->
                    new ReadResourceResult(List.of(
                            new TextResourceContents(guide.uri(), MIME_TYPE, text)))));
        }
        return List.copyOf(specs);
    }

    static String loadText(String resourcePath) {
        InputStream in = GuideResourceCatalog.class.getResourceAsStream(resourcePath);
        if (in == null) {
            throw new IllegalStateException("Guide resource is missing: " + resourcePath);
        }
        try (in) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read guide resource " + resourcePath, e);
        }
    }
}
