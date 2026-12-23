package io.github.hakjuoh.protege_mcp.contracts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.core.util.DefaultIndenter;
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import io.github.hakjuoh.protege_mcp.prompts.PromptCatalog;
import io.github.hakjuoh.protege_mcp.core.auth.ToolCapabilityCatalog;
import io.github.hakjuoh.protege_mcp.server.McpServerManager;
import io.github.hakjuoh.protege_mcp.tools.ToolCatalog;
import io.github.hakjuoh.protege_mcp.tools.ToolContext;
import io.modelcontextprotocol.server.McpServerFeatures.SyncPromptSpecification;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.GetPromptRequest;
import io.modelcontextprotocol.spec.McpSchema.GetPromptResult;
import io.modelcontextprotocol.spec.McpSchema.PromptArgument;
import io.modelcontextprotocol.spec.McpSchema.PromptMessage;
import io.modelcontextprotocol.spec.McpSchema.TextContent;

/**
 * Drift guard for the current public tool and prompt surface. 0.9.0 deliberately keeps no backward
 * compatibility with earlier releases, so only the golden of the version under development is checked.
 *
 * <p>The MCP SDK does not expose result schemas for these tools, so the snapshot joins the runtime
 * registration (name, description and input schema) with the documented top-level result fields in
 * {@code docs/tools}. Prompt snapshots also render every template with deterministic sentinel arguments.
 *
 * <p>After intentionally changing a public contract, regenerate the golden (the generated files are
 * reviewed and committed like source; normal runs never write files):
 *
 * <pre>
 * mvn -pl plugin -am -Dtest=PublicContractSnapshotTest \
 *     -Dsurefire.failIfNoSpecifiedTests=false \
 *     -Dprotege.contract.snapshot.update=0.9.0 \
 *     -Dprotege.contract.snapshot.overwrite=true test
 * </pre>
 *
 * An already-existing snapshot pair is only rewritten when the overwrite flag is passed, so a committed
 * golden is never clobbered by a copy-pasted command.
 */
class PublicContractSnapshotTest {

    private static final String V090_BASELINE = "0.9.0";
    private static final String UPDATE_PROPERTY = "protege.contract.snapshot.update";
    private static final String OVERWRITE_PROPERTY = "protege.contract.snapshot.overwrite";
    private static final Pattern RELEASE = Pattern.compile("[0-9]+\\.[0-9]+\\.[0-9]+");
    private static final Pattern TOOL_HEADING = Pattern.compile("^## `([^`]+)`$");
    private static final Pattern CODE_SPAN = Pattern.compile("`([a-z][a-z0-9_]*)`");
    private static final Path CONTRACT_DIR = Path.of("plugin", "src", "test", "resources", "contracts");
    private static final Path TOOL_DOCS_DIR = Path.of("docs", "tools");
    private static final Path PROMPT_DOC = Path.of("docs", "prompts.md");

    @SuppressWarnings("deprecation")
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);

    private static Map<String, Object> currentTools;
    private static Map<String, Object> currentPrompts;
    private static Map<String, Object> v090Tools;
    private static Map<String, Object> v090Prompts;

    @BeforeAll
    static void captureAndOptionallyWrite() throws IOException {
        currentTools = captureTools(McpServerManager.SERVER_VERSION);
        currentPrompts = capturePrompts(McpServerManager.SERVER_VERSION);

        String update = System.getProperty(UPDATE_PROPERTY);
        if (update != null && !update.isBlank()) {
            validateUpdateVersion(update);
            Files.createDirectories(CONTRACT_DIR);
            Files.writeString(toolSnapshot(update), canonical(captureTools(update)), StandardCharsets.UTF_8);
            Files.writeString(promptSnapshot(update), canonical(capturePrompts(update)), StandardCharsets.UTF_8);
        }

        if (Files.exists(toolSnapshot(V090_BASELINE))) {
            v090Tools = read(toolSnapshot(V090_BASELINE));
            v090Prompts = read(promptSnapshot(V090_BASELINE));
        }
    }

    @Test
    void existingSnapshotsRequireAnExplicitOverwriteFlag(@TempDir Path contractDir) throws IOException {
        Files.writeString(toolSnapshot(contractDir, "9.9.9"), "{}\n", StandardCharsets.UTF_8);
        // The suite itself may run with -Dprotege.contract.snapshot.overwrite=true (the documented
        // regeneration flow), so pin the property and restore the caller's value afterwards.
        String callerFlag = System.getProperty(OVERWRITE_PROPERTY);
        try {
            System.clearProperty(OVERWRITE_PROPERTY);
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> validateUpdateVersion("9.9.9", contractDir));
            assertTrue(error.getMessage().contains(OVERWRITE_PROPERTY));

            System.setProperty(OVERWRITE_PROPERTY, "true");
            validateUpdateVersion("9.9.9", contractDir);
        } finally {
            if (callerFlag == null) {
                System.clearProperty(OVERWRITE_PROPERTY);
            } else {
                System.setProperty(OVERWRITE_PROPERTY, callerFlag);
            }
        }
    }

    @Test
    void v090GoldensFreezeTheCurrentReleaseCandidateSurface() throws IOException {
        assertNotNull(v090Tools, "0.9.0 tools golden snapshot must exist");
        assertNotNull(v090Prompts, "0.9.0 prompts golden snapshot must exist");
        assertEquals(112, entries(v090Tools, "tools").size(),
                "0.9.0 release candidate exposes 112 tools");
        assertEquals(15, entries(v090Prompts, "prompts").size(),
                "0.9.0 exposes 15 prompts");
        assertEquals(node(v090Tools.get("tools")), node(currentTools.get("tools")),
                "the live tool contract drifted from the 0.9.0 golden");
        assertEquals(node(v090Prompts.get("prompts")), node(currentPrompts.get("prompts")),
                "the live prompt contract drifted from the 0.9.0 golden");
        assertEquals(canonical(v090Tools), Files.readString(toolSnapshot(V090_BASELINE)));
        assertEquals(canonical(v090Prompts), Files.readString(promptSnapshot(V090_BASELINE)));
        assertUnique(entries(v090Tools, "tools"));
        assertUnique(entries(v090Prompts, "prompts"));
    }

    @Test
    void everyCurrentToolHasAUniqueDocumentationSectionWithResultFields() {
        List<Map<String, Object>> tools = entries(currentTools, "tools");
        assertUnique(tools);
        for (Map<String, Object> tool : tools) {
            assertFalse(strings(tool.get("documented_result_fields")).isEmpty(),
                    () -> string(tool, "name") + " has no machine-captured **Returns** contract");
        }
    }

    @Test
    void everyCurrentPromptHasExactlyOneDocumentationSection() throws IOException {
        Set<String> runtime = entries(currentPrompts, "prompts").stream()
                .map(prompt -> string(prompt, "name"))
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Set<String> documented = documentedPromptNames();
        assertEquals(runtime, documented, () -> "prompt documentation mismatch; missing="
                + difference(runtime, documented) + ", extra=" + difference(documented, runtime));
    }

    @Test
    void authorDefinitionQcDocsMatchShippedPreflightGuidance() throws IOException {
        String content = Files.readString(PROMPT_DOC, StandardCharsets.UTF_8);
        int start = content.indexOf("## `author_definition_qc`");
        assertTrue(start >= 0, "author_definition_qc section must exist in docs/prompts.md");
        int end = content.indexOf("\n## `", start + 1);
        String section = end < 0 ? content.substring(start) : content.substring(start, end);
        assertFalse(section.contains("preview_change_set(strict=true, gates=[\"reasoner\"])"),
                "author_definition_qc docs must not prescribe reasoner-only preflight gates");
        assertTrue(section.contains("preview_change_set(strict=true)"),
                "author_definition_qc docs must prescribe default preflight gates");
        assertTrue(section.contains("validate_fol_alignment"),
                "author_definition_qc docs must mention validate_fol_alignment when FOL definitions exist");
        assertTrue(section.contains("inspect only the live ontology"),
                "author_definition_qc docs must note that explanations inspect the live ontology");
    }

    private static Map<String, Object> captureTools(String productVersion) throws IOException {
        List<SyncToolSpecification> specs = ToolCatalog.buildAll(new ToolContext(null, null));
        Set<String> names = specs.stream().map(s -> s.tool().name())
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Map<String, List<String>> resultFields = documentedResultFields(names);

        List<Map<String, Object>> tools = new ArrayList<>();
        for (SyncToolSpecification spec : specs) {
            var tool = spec.tool();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", tool.name());
            row.put("title", tool.title());
            row.put("description", tool.description());
            row.put("input_schema", tool.inputSchema());
            row.put("output_schema", tool.outputSchema());
            row.put("annotations", tool.annotations());
            row.put("meta", tool.meta());
            row.put("icons", tool.icons());
            row.put("required_capabilities",
                    ToolCapabilityCatalog.required(tool.name()).stream().sorted().toList());
            row.put("documented_result_fields", resultFields.get(tool.name()));
            tools.add(row);
        }
        return root(productVersion, "tools", tools);
    }

    private static Map<String, Object> capturePrompts(String productVersion) {
        List<Map<String, Object>> prompts = new ArrayList<>();
        for (SyncPromptSpecification spec : PromptCatalog.buildAll()) {
            var prompt = spec.prompt();
            List<Map<String, Object>> arguments = new ArrayList<>();
            Map<String, Object> sampleArguments = new LinkedHashMap<>();
            if (prompt.arguments() != null) {
                for (PromptArgument argument : prompt.arguments()) {
                    Map<String, Object> arg = new LinkedHashMap<>();
                    arg.put("name", argument.name());
                    arg.put("title", argument.title());
                    arg.put("description", argument.description());
                    arg.put("required", argument.required());
                    arguments.add(arg);
                    sampleArguments.put(argument.name(), "<" + argument.name() + ">");
                }
            }
            GetPromptResult rendered = spec.promptHandler().apply(null,
                    new GetPromptRequest(prompt.name(), sampleArguments));
            List<Map<String, Object>> messages = new ArrayList<>();
            for (PromptMessage message : rendered.messages()) {
                assertTrue(message.content() instanceof TextContent,
                        () -> prompt.name() + " snapshot only supports text prompt messages");
                TextContent content = (TextContent) message.content();
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("role", message.role().name().toLowerCase());
                item.put("type", content.type());
                item.put("text", content.text());
                messages.add(item);
            }

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", prompt.name());
            row.put("title", prompt.title());
            row.put("description", prompt.description());
            row.put("arguments", arguments);
            row.put("meta", prompt.meta());
            row.put("icons", prompt.icons());
            row.put("sample_arguments", sampleArguments);
            row.put("rendered_description", rendered.description());
            row.put("rendered_messages", messages);
            prompts.add(row);
        }
        return root(productVersion, "prompts", prompts);
    }

    private static Map<String, Object> root(String productVersion, String key, Object value) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("snapshot_version", 1);
        root.put("product_version", productVersion);
        root.put(key, value);
        return root;
    }

    /** Extract each tool's documented result-field names from its unique Markdown section. */
    private static Map<String, List<String>> documentedResultFields(Set<String> toolNames)
            throws IOException {
        assertTrue(Files.isDirectory(TOOL_DOCS_DIR),
                () -> "tool documentation directory not found: " + TOOL_DOCS_DIR.toAbsolutePath());
        Map<String, LinkedHashSet<String>> found = new LinkedHashMap<>();
        Set<String> duplicateSections = new LinkedHashSet<>();
        try (Stream<Path> files = Files.list(TOOL_DOCS_DIR)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".md"))
                    .sorted(Comparator.comparing(Path::toString)).collect(Collectors.toList())) {
                String current = null;
                boolean returns = false;
                for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                    Matcher heading = TOOL_HEADING.matcher(line);
                    if (heading.matches()) {
                        current = toolNames.contains(heading.group(1)) ? heading.group(1) : null;
                        returns = false;
                        if (current != null && found.putIfAbsent(current, new LinkedHashSet<>()) != null) {
                            duplicateSections.add(current);
                        }
                        continue;
                    }
                    if (current == null) {
                        continue;
                    }
                    if (line.startsWith("**Returns**")) {
                        returns = true;
                        collectCodeSpans(line.substring("**Returns**".length()), found.get(current));
                        continue;
                    }
                    if (returns && (line.startsWith("## ") || line.startsWith("**Example**"))) {
                        returns = false;
                    }
                    if (returns && line.startsWith("- ")) {
                        int colon = line.indexOf(':');
                        collectCodeSpans(colon >= 0 ? line.substring(0, colon) : line, found.get(current));
                    }
                }
            }
        }
        assertTrue(duplicateSections.isEmpty(), () -> "duplicate tool documentation: " + duplicateSections);
        assertEquals(toolNames, found.keySet(), () -> "tool documentation mismatch; missing="
                + difference(toolNames, found.keySet()) + ", extra=" + difference(found.keySet(), toolNames));

        Map<String, List<String>> result = new LinkedHashMap<>();
        for (String name : toolNames) {
            result.put(name, new ArrayList<>(found.get(name)));
        }
        return result;
    }

    private static void collectCodeSpans(String text, Set<String> target) {
        Matcher matcher = CODE_SPAN.matcher(text);
        while (matcher.find()) {
            target.add(matcher.group(1));
        }
    }

    private static Set<String> documentedPromptNames() throws IOException {
        assertTrue(Files.isRegularFile(PROMPT_DOC),
                () -> "prompt documentation not found: " + PROMPT_DOC.toAbsolutePath());
        Set<String> names = new LinkedHashSet<>();
        for (String line : Files.readAllLines(PROMPT_DOC, StandardCharsets.UTF_8)) {
            Matcher heading = TOOL_HEADING.matcher(line);
            if (heading.matches()) {
                assertTrue(names.add(heading.group(1)),
                        () -> "duplicate prompt documentation: " + heading.group(1));
            }
        }
        return names;
    }

    private static void validateUpdateVersion(String update) {
        validateUpdateVersion(update, CONTRACT_DIR);
    }

    private static void validateUpdateVersion(String update, Path contractDir) {
        if (!RELEASE.matcher(update).matches()) {
            throw new IllegalArgumentException(UPDATE_PROPERTY + " must be a major.minor.patch version");
        }
        if ((Files.exists(toolSnapshot(contractDir, update)) || Files.exists(promptSnapshot(contractDir, update)))
                && !Boolean.getBoolean(OVERWRITE_PROPERTY)) {
            throw new IllegalArgumentException("Snapshots for " + update + " already exist; pass -D"
                    + OVERWRITE_PROPERTY + "=true only to regenerate an unpublished draft");
        }
    }

    private static Path toolSnapshot(String version) {
        return toolSnapshot(CONTRACT_DIR, version);
    }

    private static Path toolSnapshot(Path contractDir, String version) {
        return contractDir.resolve("v" + version + "-tools.json");
    }

    private static Path promptSnapshot(String version) {
        return promptSnapshot(CONTRACT_DIR, version);
    }

    private static Path promptSnapshot(Path contractDir, String version) {
        return contractDir.resolve("v" + version + "-prompts.json");
    }

    private static Map<String, Object> read(Path path) throws IOException {
        assertTrue(Files.isRegularFile(path), () -> "missing contract golden: " + path);
        return JSON.readValue(Files.readString(path), new TypeReference<>() { });
    }

    private static String canonical(Object value) throws IOException {
        DefaultPrettyPrinter printer = new DefaultPrettyPrinter();
        printer.indentObjectsWith(new DefaultIndenter("  ", "\n"));
        return JSON.writer(printer).writeValueAsString(value) + "\n";
    }

    private static JsonNode node(Object value) {
        // Round-trip through text instead of valueToTree: both the parsed-golden and live-SDK
        // sides must yield identical numeric node types (IntNode and LongNode are never equal).
        try {
            return JSON.readTree(JSON.writeValueAsString(value));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> entries(Map<String, Object> root, String key) {
        Object value = root.get(key);
        assertTrue(value instanceof List, () -> key + " snapshot entry must be an array");
        return (List<Map<String, Object>>) value;
    }

    @SuppressWarnings("unchecked")
    private static void assertUnique(List<Map<String, Object>> entries) {
        Set<String> names = new LinkedHashSet<>();
        for (Map<String, Object> entry : entries) {
            assertTrue(names.add(string(entry, "name")),
                    () -> "duplicate public contract name: " + string(entry, "name"));
        }
    }

    private static String string(Map<String, Object> map, String key) {
        return String.valueOf(map.get(key));
    }

    @SuppressWarnings("unchecked")
    private static Set<String> strings(Object value) {
        return value == null ? Collections.emptySet() : new LinkedHashSet<>((List<String>) value);
    }

    private static <T> Set<T> difference(Set<T> left, Set<T> right) {
        Set<T> result = new LinkedHashSet<>(left);
        result.removeAll(right);
        return result;
    }
}

