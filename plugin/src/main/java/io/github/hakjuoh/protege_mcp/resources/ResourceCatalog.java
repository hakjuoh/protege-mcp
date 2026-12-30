package io.github.hakjuoh.protege_mcp.resources;

import java.util.List;
import java.util.function.Supplier;

import io.github.hakjuoh.protege_mcp.core.guides.GuideResources;
import io.modelcontextprotocol.server.McpServerFeatures.SyncResourceSpecification;

/**
 * Aggregates every {@code @McpResource}-annotated resource provider the server exposes — the
 * resource-side mirror of {@link io.github.hakjuoh.protege_mcp.prompts.PromptCatalog}.
 *
 * <p>Each provider class is declared once in {@link #PROVIDERS}: {@link #annotatedClasses()} feeds
 * {@link io.github.hakjuoh.protege_mcp.catalog.McpCatalog} and {@link #buildAll()} instantiates and
 * registers the same list in declaration order.
 */
public final class ResourceCatalog {

    record Entry(Class<?> type, Supplier<Object> factory) {
    }

    private static Entry entry(Class<?> type, Supplier<Object> factory) {
        return new Entry(type, factory);
    }

    private ResourceCatalog() {
    }

    /**
     * Every resource provider, in registration order — the single source of truth for both
     * {@link io.github.hakjuoh.protege_mcp.catalog.McpCatalog} metadata scanning and
     * {@link #buildAll()} handler registration.
     */
    static final List<Entry> PROVIDERS = List.of(
            entry(GuideResources.class, GuideResources::new));

    /** Resource provider classes scanned for {@code @McpResource} declarations, in registration order. */
    public static List<Class<?>> annotatedClasses() {
        return PROVIDERS.stream().<Class<?>>map(Entry::type).toList();
    }

    /** Build the full registered resource catalog. */
    public static List<SyncResourceSpecification> buildAll() {
        ResourceRegistry registry = new ResourceRegistry();
        for (Entry entry : PROVIDERS) {
            registry.registerAnnotated(entry.factory().get());
        }
        return registry.buildComplete();
    }
}
