package io.github.hakjuoh.protege_mcp.core.guides;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Shared Protégé-free definitions and classpath loader for the static workflow guides published
 * as MCP Resources ({@code protege://guides/*}) across both live and headless servers.
 */
public final class GuideResources {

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

    private GuideResources() {
    }

    public static List<Guide> guides() {
        return GUIDES;
    }

    public static String loadText(String resourcePath) {
        InputStream in = GuideResources.class.getResourceAsStream(resourcePath);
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
