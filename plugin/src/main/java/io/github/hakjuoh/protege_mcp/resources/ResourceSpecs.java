package io.github.hakjuoh.protege_mcp.resources;

import java.nio.charset.StandardCharsets;
import java.util.List;

import io.modelcontextprotocol.server.McpServerFeatures.SyncResourceSpecification;
import io.modelcontextprotocol.spec.McpSchema.ReadResourceResult;
import io.modelcontextprotocol.spec.McpSchema.Resource;
import io.modelcontextprotocol.spec.McpSchema.TextResourceContents;

/**
 * Factory for {@link SyncResourceSpecification}s (metadata {@link Resource} plus the
 * {@link ResourceContentSupplier} that supplies its text content) — the resource-side mirror of
 * {@link io.github.hakjuoh.protege_mcp.prompts.PromptSpecs}.
 */
public final class ResourceSpecs {

    private ResourceSpecs() {
    }

    public static SyncResourceSpecification of(String uri, String name, String title,
            String description, String mimeType, ResourceContentSupplier supplier) {
        if (supplier == null) {
            throw new IllegalArgumentException("Resource content supplier must not be null.");
        }
        String initial = supplier.read();
        String safeInitial = initial == null ? "" : initial;
        Resource.Builder resourceBuilder = Resource.builder()
                .uri(uri)
                .name(name)
                .description(description)
                .mimeType(mimeType)
                .size((long) safeInitial.getBytes(StandardCharsets.UTF_8).length);
        if (title != null && !title.isBlank()) {
            resourceBuilder.title(title);
        }
        Resource resource = resourceBuilder.build();
        return new SyncResourceSpecification(resource, (exchange, request) -> {
            String text = supplier.read();
            return new ReadResourceResult(List.of(
                    new TextResourceContents(uri, mimeType, text == null ? "" : text)));
        });
    }
}
