package io.github.hakjuoh.protege_mcp.prompts;

import java.util.List;
import java.util.function.Supplier;

import io.github.hakjuoh.protege_mcp.core.prompts.PromptDefinitions;
import io.modelcontextprotocol.server.McpServerFeatures.SyncPromptSpecification;

/**
 * Aggregates every {@code @McpPrompt}-annotated prompt provider the server exposes — the
 * prompt-side mirror of {@link io.github.hakjuoh.protege_mcp.tools.ToolCatalog}.
 *
 * <p>Each provider class is declared once in {@link #PROVIDERS}: {@link #annotatedClasses()} feeds
 * {@link io.github.hakjuoh.protege_mcp.catalog.McpCatalog} and {@link #buildAll()} instantiates and
 * registers the same list in declaration order.
 */
public final class PromptCatalog {

    record Entry(Class<?> type, Supplier<Object> factory) {
    }

    private static Entry entry(Class<?> type, Supplier<Object> factory) {
        return new Entry(type, factory);
    }

    private PromptCatalog() {
    }

    /**
     * Every prompt provider, in registration order — the single source of truth for both
     * {@link io.github.hakjuoh.protege_mcp.catalog.McpCatalog} metadata scanning and
     * {@link #buildAll()} renderer registration.
     */
    static final List<Entry> PROVIDERS = List.of(
            entry(PromptDefinitions.class, PromptDefinitions::new));

    /** Prompt provider classes scanned for {@code @McpPrompt} declarations, in registration order. */
    public static List<Class<?>> annotatedClasses() {
        return PROVIDERS.stream().<Class<?>>map(Entry::type).toList();
    }

    /** Build the full registered prompt catalog. */
    public static List<SyncPromptSpecification> buildAll() {
        PromptRegistry registry = new PromptRegistry();
        for (Entry entry : PROVIDERS) {
            registry.registerAnnotated(entry.factory().get());
        }
        return registry.buildComplete();
    }
}
