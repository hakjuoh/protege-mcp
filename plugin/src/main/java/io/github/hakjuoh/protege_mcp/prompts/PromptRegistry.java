package io.github.hakjuoh.protege_mcp.prompts;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.hakjuoh.protege_mcp.catalog.McpCatalog;
import io.github.hakjuoh.protege_mcp.contracts.schema.AnnotatedPromptScanner;
import io.github.hakjuoh.protege_mcp.contracts.schema.AnnotatedPromptSpec;
import io.modelcontextprotocol.server.McpServerFeatures.SyncPromptSpecification;
import io.modelcontextprotocol.spec.McpSchema.PromptArgument;

/**
 * Collects the {@link SyncPromptSpecification}s contributed by {@code @McpPrompt}-annotated
 * providers during catalog assembly — the prompt-side mirror of
 * {@link io.github.hakjuoh.protege_mcp.tools.ToolRegistry}.
 *
 * <p>A registry is single-use per {@link PromptCatalog#buildAll}: each provider registers into one
 * shared instance in declaration order and {@link #buildComplete()} verifies parity against
 * {@link McpCatalog} before yielding the accumulated list.
 */
public final class PromptRegistry {

    private final List<SyncPromptSpecification> specs = new ArrayList<>();
    private final Set<String> registeredNames = new LinkedHashSet<>();
    private final Map<String, McpCatalog.PromptDefinition> registeredDefinitions = new LinkedHashMap<>();

    /** Register every {@code @McpPrompt}-annotated method on {@code provider}. */
    public PromptRegistry registerAnnotated(Object provider) {
        if (provider == null) {
            throw new IllegalArgumentException("Annotated prompt provider must not be null.");
        }
        List<AnnotatedPromptSpec> discovered = AnnotatedPromptScanner.scan(provider.getClass());
        if (discovered.isEmpty()) {
            throw new IllegalArgumentException("No @McpPrompt-annotated methods found on "
                    + provider.getClass().getName());
        }
        for (AnnotatedPromptSpec spec : discovered) {
            List<PromptArgument> args = spec.arguments().stream()
                    .map(arg -> new PromptArgument(arg.name(), arg.description(), arg.required()))
                    .toList();
            prompt(spec.name(), spec.description(), args,
                    rawArgs -> AnnotatedPromptScanner.invoke(provider, spec, rawArgs));
        }
        return this;
    }

    /**
     * Register a renderer by name, resolving its description and arguments from {@link McpCatalog}.
     */
    public PromptRegistry prompt(String name, PromptTemplate template) {
        McpCatalog.PromptDefinition definition = McpCatalog.get().prompt(name);
        return prompt(definition.name(), definition.description(), definition.arguments(), template);
    }

    /**
     * Register explicitly supplied metadata. Retained for focused factory tests and extensions that
     * are not part of the built-in catalog.
     */
    public PromptRegistry prompt(String name, String description,
            List<PromptArgument> arguments, PromptTemplate template) {
        if (!registeredNames.add(name)) {
            throw new IllegalArgumentException("Prompt '" + name + "' registered more than once.");
        }
        List<PromptArgument> safeArguments = arguments == null ? List.of() : List.copyOf(arguments);
        registeredDefinitions.put(name,
                new McpCatalog.PromptDefinition(name, description, safeArguments));
        specs.add(PromptSpecs.of(name, description, safeArguments, template));
        return this;
    }

    /** The specifications collected so far, in registration order (the registry's own mutable list). */
    public List<SyncPromptSpecification> build() {
        return specs;
    }

    List<SyncPromptSpecification> buildComplete() {
        Set<String> catalog = McpCatalog.get().promptNames();
        if (!registeredNames.equals(catalog)) {
            throw new IllegalStateException("Registered prompts do not match the MCP catalog; missing="
                    + difference(catalog, registeredNames) + ", extra="
                    + difference(registeredNames, catalog));
        }
        for (String name : catalog) {
            McpCatalog.PromptDefinition expected = McpCatalog.get().prompt(name);
            McpCatalog.PromptDefinition actual = registeredDefinitions.get(name);
            if (!expected.equals(actual)) {
                throw new IllegalStateException("Registered contract for prompt '" + name
                        + "' does not match the MCP catalog declaration.");
            }
        }
        return specs;
    }

    private static Set<String> difference(Set<String> left, Set<String> right) {
        Set<String> difference = new LinkedHashSet<>(left);
        difference.removeAll(right);
        return difference;
    }
}
