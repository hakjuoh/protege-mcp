package io.github.hakjuoh.protege_mcp.core.guides;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import io.github.hakjuoh.protege_mcp.contracts.schema.AnnotatedResourceScanner;
import io.github.hakjuoh.protege_mcp.contracts.schema.AnnotatedResourceSpec;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpResource;

/**
 * Shared Protégé-free definitions and classpath loader for the static workflow guides declared via
 * {@link McpResource} annotations and published as MCP Resources ({@code protege-mcp://guides/*})
 * across both live and headless servers.
 */
public final class GuideResources {

    public static final String MIME_TYPE = "text/markdown";

    private static final List<AnnotatedResourceSpec> SPECS =
            AnnotatedResourceScanner.scan(GuideResources.class);
    private static final List<AnnotatedResourceSpec> HEADLESS_SPECS = SPECS.stream()
            .filter(AnnotatedResourceSpec::headless)
            .toList();
    private static final Map<String, String> TEXT_CACHE = new ConcurrentHashMap<>();

    public GuideResources() {
    }

    /** All registered {@link McpResource} specifications in canonical order. */
    public static List<AnnotatedResourceSpec> specs() {
        return SPECS;
    }

    /** Subset of {@link McpResource} specifications applicable to the headless stdio server. */
    public static List<AnnotatedResourceSpec> headlessSpecs() {
        return HEADLESS_SPECS;
    }

    @McpResource(
            uri = "protege-mcp://guides/exploration",
            name = "exploration-guide",
            title = "Exploration, Grounding, SPARQL & Competency Questions",
            description = "Detailed tool selection guide for ontology orientation, IRI grounding, entity context, UI focus, SPARQL queries, and competency questions.",
            mimeType = MIME_TYPE,
            order = 1,
            headless = true)
    public String explorationGuide() {
        return loadText("/io/github/hakjuoh/protege_mcp/guides/exploration.md");
    }

    @McpResource(
            uri = "protege-mcp://guides/authoring",
            name = "authoring-guide",
            title = "Authoring, Refactoring, Templates & Transactional Edits",
            description = "Detailed tool selection guide for entity/axiom authoring, refactoring, annotation normalization, templates, design patterns, SWRL rules, and transactional change sets.",
            mimeType = MIME_TYPE,
            order = 2,
            headless = true)
    public String authoringGuide() {
        return loadText("/io/github/hakjuoh/protege_mcp/guides/authoring.md");
    }

    @McpResource(
            uri = "protege-mcp://guides/verification",
            name = "verification-guide",
            title = "Reasoning, Quality Control, FOL Alignment & Test Suites",
            description = "Detailed tool selection guide for OWL reasoners, explanations, modeling/governance QC, FOL/CLIF alignment, SHACL, CQ coverage, test suites, and background jobs.",
            mimeType = MIME_TYPE,
            order = 3,
            headless = true)
    public String verificationGuide() {
        return loadText("/io/github/hakjuoh/protege_mcp/guides/verification.md");
    }

    @McpResource(
            uri = "protege-mcp://guides/alignment-release",
            name = "alignment-release-guide",
            title = "Vocabulary Reuse, SSSOM Alignment, Imports, Policy & Release",
            description = "Detailed tool selection guide for external vocabulary reuse, SSSOM mappings, bridge modules, imports/catalogs, project policy, diffs, saving, and release gates.",
            mimeType = MIME_TYPE,
            order = 4,
            headless = true)
    public String alignmentReleaseGuide() {
        return loadText("/io/github/hakjuoh/protege_mcp/guides/alignment-release.md");
    }

    public static String loadText(String resourcePath) {
        return TEXT_CACHE.computeIfAbsent(resourcePath, GuideResources::readClasspathText);
    }

    private static String readClasspathText(String resourcePath) {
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
