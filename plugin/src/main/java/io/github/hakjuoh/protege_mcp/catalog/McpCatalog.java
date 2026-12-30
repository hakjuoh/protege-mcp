package io.github.hakjuoh.protege_mcp.catalog;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import io.github.hakjuoh.protege_mcp.contracts.ToolContractSchemas;
import io.github.hakjuoh.protege_mcp.contracts.schema.AnnotatedPromptScanner;
import io.github.hakjuoh.protege_mcp.contracts.schema.AnnotatedPromptSpec;
import io.github.hakjuoh.protege_mcp.contracts.schema.AnnotatedResourceScanner;
import io.github.hakjuoh.protege_mcp.contracts.schema.AnnotatedResourceSpec;
import io.github.hakjuoh.protege_mcp.contracts.schema.AnnotatedToolScanner;
import io.github.hakjuoh.protege_mcp.contracts.schema.AnnotatedToolSpec;
import io.github.hakjuoh.protege_mcp.contracts.schema.SchemaViews;
import io.github.hakjuoh.protege_mcp.prompts.PromptCatalog;
import io.github.hakjuoh.protege_mcp.resources.ResourceCatalog;
import io.github.hakjuoh.protege_mcp.tools.ToolCatalog;
import io.modelcontextprotocol.spec.McpSchema.PromptArgument;
import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;

/**
 * The annotation-backed source of truth for MCP tool, prompt, and resource metadata.
 *
 * <p>Every built-in tool, prompt, and resource provider class is registered through the same
 * unified {@link Builder#register(Class)} entry point: {@code @McpTool} methods contribute tool
 * descriptions, behavior hints, and validated input/output JSON Schemas; {@code @McpPrompt}
 * methods contribute prompt descriptions and typed arguments; and {@code @McpResource} methods
 * contribute static resource URIs, names, titles, descriptions, and MIME types. Malformed,
 * duplicate, or internal-reference-leaking declarations fail fast at startup.
 */
public final class McpCatalog {

    private static final Pattern INTERNAL_REFERENCE = Pattern.compile(
            "(?i)(?:\\bADR(?:\\s+|-)0*\\d+\\b|PLAN(?:\\.md)?\\s*\u00A7|"
                    + "\u00A7\\s*\\d+|\\bM\\d+[A-Z]?\\s+milestone\\b|"
                    + "\\bmilestone\\s+M\\d+[A-Z]?\\b)");

    private final Map<String, ToolDefinition> tools;
    private final Map<String, PromptDefinition> prompts;
    private final Map<String, ResourceDefinition> resources;

    private McpCatalog(Map<String, ToolDefinition> tools,
            Map<String, PromptDefinition> prompts,
            Map<String, ResourceDefinition> resources) {
        this.tools = Collections.unmodifiableMap(new LinkedHashMap<>(tools));
        this.prompts = Collections.unmodifiableMap(new LinkedHashMap<>(prompts));
        this.resources = Collections.unmodifiableMap(new LinkedHashMap<>(resources));
    }

    /** Return the shared, validated catalog assembled from all built-in annotated providers. */
    public static McpCatalog get() {
        return Holder.INSTANCE;
    }

    /** Create a fresh builder that registers {@code @McpTool}, {@code @McpPrompt}, and {@code @McpResource} classes uniformly. */
    public static Builder builder() {
        return new Builder();
    }

    /** Look up tool metadata by the stable name used by its handler registration. */
    public ToolDefinition tool(String name) {
        ToolDefinition definition = tools.get(name);
        if (definition == null) {
            throw new IllegalArgumentException("No tool metadata named '" + name + "' in MCP catalog");
        }
        return definition;
    }

    /** Look up prompt metadata by the stable name used by its renderer registration. */
    public PromptDefinition prompt(String name) {
        PromptDefinition definition = prompts.get(name);
        if (definition == null) {
            throw new IllegalArgumentException("No prompt metadata named '" + name + "' in MCP catalog");
        }
        return definition;
    }

    /** Look up resource metadata by the stable URI used by its supplier registration. */
    public ResourceDefinition resource(String uri) {
        ResourceDefinition definition = resources.get(uri);
        if (definition == null) {
            throw new IllegalArgumentException("No resource metadata for URI '" + uri + "' in MCP catalog");
        }
        return definition;
    }

    /** Tool names in provider registration order. */
    public Set<String> toolNames() {
        return tools.keySet();
    }

    /** Prompt names in provider registration order. */
    public Set<String> promptNames() {
        return prompts.keySet();
    }

    /** Resource URIs in provider registration order. */
    public Set<String> resourceUris() {
        return resources.keySet();
    }

    /** Immutable metadata used to construct one MCP tool specification. */
    public record ToolDefinition(String name, String description, ToolAnnotations annotations,
            Map<String, Object> inputSchema, Map<String, Object> outputSchema,
            Map<String, Object> errorSchema) {
    }

    /** Immutable metadata used to construct one MCP prompt specification. */
    public record PromptDefinition(String name, String description,
            List<PromptArgument> arguments) {
    }

    /** Immutable metadata used to construct one MCP resource specification. */
    public record ResourceDefinition(String uri, String name, String title,
            String description, String mimeType) {
    }

    /** Unified FastMCP-style builder that discovers {@code @McpTool}, {@code @McpPrompt}, and {@code @McpResource} declarations. */
    public static final class Builder {

        private final Map<String, ToolDefinition> tools = new LinkedHashMap<>();
        private final Map<String, PromptDefinition> prompts = new LinkedHashMap<>();
        private final Map<String, ResourceDefinition> resources = new LinkedHashMap<>();
        private final Set<String> resourceNames = new LinkedHashSet<>();

        private Builder() {
        }

        /** Scan {@code providerClass} for {@code @McpTool}, {@code @McpPrompt}, and/or {@code @McpResource} methods and register them. */
        public Builder register(Class<?> providerClass) {
            if (providerClass == null) {
                throw invalid("provider class must not be null");
            }
            List<AnnotatedToolSpec> discoveredTools = AnnotatedToolScanner.scan(
                    providerClass, SchemaViews.DynamicPolicy.class);
            List<AnnotatedPromptSpec> discoveredPrompts = AnnotatedPromptScanner.scan(providerClass);
            List<AnnotatedResourceSpec> discoveredResources = AnnotatedResourceScanner.scan(providerClass);
            if (discoveredTools.isEmpty() && discoveredPrompts.isEmpty() && discoveredResources.isEmpty()) {
                throw invalid("provider class " + providerClass.getName()
                        + " declares no @McpTool, @McpPrompt, or @McpResource methods");
            }
            for (AnnotatedToolSpec spec : discoveredTools) {
                addTool(spec);
            }
            for (AnnotatedPromptSpec spec : discoveredPrompts) {
                addPrompt(spec);
            }
            for (AnnotatedResourceSpec spec : discoveredResources) {
                addResource(spec);
            }
            return this;
        }

        /** Scan and register every annotated provider class in order. */
        public Builder registerAll(Collection<Class<?>> providerClasses) {
            if (providerClasses == null) {
                return this;
            }
            for (Class<?> providerClass : providerClasses) {
                register(providerClass);
            }
            return this;
        }

        /** Build an immutable {@link McpCatalog} from all registered providers. */
        public McpCatalog build() {
            return new McpCatalog(tools, prompts, resources);
        }

        private void addTool(AnnotatedToolSpec spec) {
            String path = "tool." + spec.name();
            rejectInternalReference(spec.description(), path + ".description");
            rejectInternalReferences(spec.inputSchema(), path + ".input_schema");
            rejectInternalReferences(spec.outputSchema(), path + ".output_schema");
            ToolAnnotations annotations = ToolAnnotations.builder()
                    .title(spec.title())
                    .readOnlyHint(spec.readOnly())
                    .destructiveHint(spec.destructive())
                    .idempotentHint(spec.idempotent())
                    .openWorldHint(spec.openWorld())
                    .build();
            ToolDefinition definition = new ToolDefinition(
                    spec.name(),
                    spec.description(),
                    annotations,
                    spec.inputSchema(),
                    spec.outputSchema(),
                    ToolContractSchemas.errorSchema());
            if (tools.putIfAbsent(spec.name(), definition) != null) {
                throw invalid("duplicate tool name '" + spec.name() + "'");
            }
        }

        private void addPrompt(AnnotatedPromptSpec spec) {
            String path = "prompt." + spec.name();
            rejectInternalReference(spec.description(), path + ".description");
            List<PromptArgument> args = new ArrayList<>(spec.arguments().size());
            for (AnnotatedPromptSpec.ArgumentSpec arg : spec.arguments()) {
                rejectInternalReference(arg.description(), path + ".arguments." + arg.name());
                args.add(new PromptArgument(arg.name(), arg.description(), arg.required()));
            }
            PromptDefinition definition = new PromptDefinition(
                    spec.name(), spec.description(), Collections.unmodifiableList(args));
            if (prompts.putIfAbsent(spec.name(), definition) != null) {
                throw invalid("duplicate prompt name '" + spec.name() + "'");
            }
        }

        private void addResource(AnnotatedResourceSpec spec) {
            String path = "resource." + spec.uri();
            rejectInternalReference(spec.title(), path + ".title");
            rejectInternalReference(spec.description(), path + ".description");
            ResourceDefinition definition = new ResourceDefinition(
                    spec.uri(), spec.name(), spec.title(), spec.description(), spec.mimeType());
            if (resources.putIfAbsent(spec.uri(), definition) != null) {
                throw invalid("duplicate resource uri '" + spec.uri() + "'");
            }
            if (!resourceNames.add(spec.name())) {
                resources.remove(spec.uri());
                throw invalid("duplicate resource name '" + spec.name() + "'");
            }
        }
    }

    private static void rejectInternalReference(String value, String path) {
        if (value != null && INTERNAL_REFERENCE.matcher(value).find()) {
            throw invalid(path + " must describe public behavior without internal roadmap identifiers");
        }
    }

    private static void rejectInternalReferences(Object value, String path) {
        if (value instanceof String text) {
            rejectInternalReference(text, path);
        } else if (value instanceof Map<?, ?> map) {
            map.forEach((key, entryValue) ->
                    rejectInternalReferences(entryValue, path + "." + key));
        } else if (value instanceof List<?> list) {
            for (int index = 0; index < list.size(); index++) {
                rejectInternalReferences(list.get(index), path + "[" + index + "]");
            }
        }
    }

    private static IllegalStateException invalid(String message) {
        return new IllegalStateException("Invalid MCP catalog: " + message);
    }

    private static final class Holder {
        private static final McpCatalog INSTANCE = load();

        private static McpCatalog load() {
            McpCatalog catalog = builder()
                    .registerAll(ToolCatalog.annotatedClasses())
                    .registerAll(PromptCatalog.annotatedClasses())
                    .registerAll(ResourceCatalog.annotatedClasses())
                    .build();
            if (catalog.tools.isEmpty()) {
                throw invalid("catalog.tools must not be empty");
            }
            if (catalog.prompts.isEmpty()) {
                throw invalid("catalog.prompts must not be empty");
            }
            if (catalog.resources.isEmpty()) {
                throw invalid("catalog.resources must not be empty");
            }
            return catalog;
        }
    }
}
