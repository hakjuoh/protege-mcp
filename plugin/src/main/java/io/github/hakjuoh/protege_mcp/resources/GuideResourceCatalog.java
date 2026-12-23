package io.github.hakjuoh.protege_mcp.resources;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import io.github.hakjuoh.protege_mcp.core.guides.GuideResources;
import io.modelcontextprotocol.server.McpServerFeatures.SyncResourceSpecification;
import io.modelcontextprotocol.spec.McpSchema.ReadResourceResult;
import io.modelcontextprotocol.spec.McpSchema.Resource;
import io.modelcontextprotocol.spec.McpSchema.TextResourceContents;

/**
 * Publishes on-demand workflow guides as static MCP Resources ({@code protege://guides/*}) so
 * clients can keep base system instructions compact and load detailed tool guidance only when
 * needed. Backed by the shared Protégé-free {@link GuideResources} catalog in {@code core}.
 */
public final class GuideResourceCatalog {

    public static final String MIME_TYPE = GuideResources.MIME_TYPE;

    public record Guide(String uri, String name, String title, String description, String resourcePath) {
        public String content() {
            return GuideResources.loadText(resourcePath);
        }
    }

    private static final List<Guide> GUIDES = GuideResources.guides().stream()
            .map(g -> new Guide(g.uri(), g.name(), g.title(), g.description(), g.resourcePath()))
            .toList();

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
        return GuideResources.loadText(resourcePath);
    }
}
