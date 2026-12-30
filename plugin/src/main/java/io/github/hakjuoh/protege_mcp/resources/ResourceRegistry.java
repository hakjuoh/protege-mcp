package io.github.hakjuoh.protege_mcp.resources;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.hakjuoh.protege_mcp.catalog.McpCatalog;
import io.github.hakjuoh.protege_mcp.contracts.schema.AnnotatedResourceScanner;
import io.github.hakjuoh.protege_mcp.contracts.schema.AnnotatedResourceSpec;
import io.modelcontextprotocol.server.McpServerFeatures.SyncResourceSpecification;

/**
 * Collects the {@link SyncResourceSpecification}s contributed by {@code @McpResource}-annotated
 * providers during catalog assembly — the resource-side mirror of
 * {@link io.github.hakjuoh.protege_mcp.prompts.PromptRegistry}.
 *
 * <p>A registry is single-use per {@link ResourceCatalog#buildAll}: each provider registers into
 * one shared instance in declaration order and {@link #buildComplete()} verifies parity against
 * {@link McpCatalog} before yielding the accumulated list.
 */
public final class ResourceRegistry {

    private final List<SyncResourceSpecification> specs = new ArrayList<>();
    private final Set<String> registeredUris = new LinkedHashSet<>();
    private final Set<String> registeredNames = new LinkedHashSet<>();
    private final Map<String, McpCatalog.ResourceDefinition> registeredDefinitions = new LinkedHashMap<>();

    /** Register every {@code @McpResource}-annotated method on {@code provider}. */
    public ResourceRegistry registerAnnotated(Object provider) {
        if (provider == null) {
            throw new IllegalArgumentException("Annotated resource provider must not be null.");
        }
        List<AnnotatedResourceSpec> discovered = AnnotatedResourceScanner.scan(provider.getClass());
        if (discovered.isEmpty()) {
            throw new IllegalArgumentException("No @McpResource-annotated methods found on "
                    + provider.getClass().getName());
        }
        for (AnnotatedResourceSpec spec : discovered) {
            resource(spec.uri(), spec.name(), spec.title(), spec.description(), spec.mimeType(),
                    () -> AnnotatedResourceScanner.invoke(provider, spec));
        }
        return this;
    }

    /**
     * Register a resource supplier by URI, resolving its metadata from {@link McpCatalog}.
     */
    public ResourceRegistry resource(String uri, ResourceContentSupplier supplier) {
        McpCatalog.ResourceDefinition definition = McpCatalog.get().resource(uri);
        return resource(definition.uri(), definition.name(), definition.title(),
                definition.description(), definition.mimeType(), supplier);
    }

    /**
     * Register explicitly supplied metadata. Retained for focused factory tests and extensions that
     * are not part of the built-in catalog.
     */
    public ResourceRegistry resource(String uri, String name, String title, String description,
            String mimeType, ResourceContentSupplier supplier) {
        if (!registeredUris.add(uri)) {
            throw new IllegalArgumentException("Resource '" + uri + "' registered more than once.");
        }
        if (!registeredNames.add(name)) {
            registeredUris.remove(uri);
            throw new IllegalArgumentException("Resource name '" + name + "' registered more than once.");
        }
        String safeTitle = title == null ? "" : title.trim();
        registeredDefinitions.put(uri,
                new McpCatalog.ResourceDefinition(uri, name, safeTitle, description, mimeType));
        specs.add(ResourceSpecs.of(uri, name, safeTitle, description, mimeType, supplier));
        return this;
    }

    /** The specifications collected so far, in registration order (the registry's own mutable list). */
    public List<SyncResourceSpecification> build() {
        return specs;
    }

    List<SyncResourceSpecification> buildComplete() {
        Set<String> catalog = McpCatalog.get().resourceUris();
        if (!registeredUris.equals(catalog)) {
            throw new IllegalStateException("Registered resources do not match the MCP catalog; missing="
                    + difference(catalog, registeredUris) + ", extra="
                    + difference(registeredUris, catalog));
        }
        for (String uri : catalog) {
            McpCatalog.ResourceDefinition expected = McpCatalog.get().resource(uri);
            McpCatalog.ResourceDefinition actual = registeredDefinitions.get(uri);
            if (!expected.equals(actual)) {
                throw new IllegalStateException("Registered contract for resource '" + uri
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
