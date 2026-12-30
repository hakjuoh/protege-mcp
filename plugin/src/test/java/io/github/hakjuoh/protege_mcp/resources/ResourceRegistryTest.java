package io.github.hakjuoh.protege_mcp.resources;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import io.modelcontextprotocol.server.McpServerFeatures.SyncResourceSpecification;
import io.modelcontextprotocol.spec.McpSchema.ReadResourceRequest;
import io.modelcontextprotocol.spec.McpSchema.ReadResourceResult;
import io.modelcontextprotocol.spec.McpSchema.TextResourceContents;

/**
 * Method-level tests for {@link ResourceRegistry} — the resource-side mirror of
 * {@code PromptRegistryTest}.
 */
class ResourceRegistryTest {

    @Test
    void resourceReturnsTheSameRegistryForChaining() {
        ResourceRegistry registry = new ResourceRegistry();
        assertSame(registry,
                registry.resource("protege://test/a", "a", "A", "desc", "text/plain", () -> "body"));
    }

    @Test
    void catalogBackedResourceResolvesMetadataByUri() {
        ResourceRegistry registry = new ResourceRegistry();
        assertSame(registry, registry.resource("protege-mcp://guides/exploration", () -> "# Guide"));
        SyncResourceSpecification spec = registry.build().get(0);
        assertEquals("protege-mcp://guides/exploration", spec.resource().uri());
        assertEquals("exploration-guide", spec.resource().name());
        assertEquals("text/markdown", spec.resource().mimeType());
        ReadResourceResult result = spec.readHandler().apply(
                null, new ReadResourceRequest("protege-mcp://guides/exploration"));
        assertEquals("# Guide", ((TextResourceContents) result.contents().get(0)).text());
    }

    @Test
    void buildStartsEmptyAndAccumulatesInRegistrationOrder() {
        ResourceRegistry registry = new ResourceRegistry();
        assertTrue(registry.build().isEmpty());
        registry.resource("protege://test/first", "first", "First", "d1", "text/plain", () -> "t1")
                .resource("protege://test/second", "second", "Second", "d2", "text/plain", () -> "t2");
        List<SyncResourceSpecification> specs = registry.build();
        assertEquals(2, specs.size());
        assertEquals("protege://test/first", specs.get(0).resource().uri());
        assertEquals("protege://test/second", specs.get(1).resource().uri());
    }

    @Test
    void buildReturnsTheRegistrysOwnLiveList() {
        ResourceRegistry registry = new ResourceRegistry();
        List<SyncResourceSpecification> before = registry.build();
        registry.resource("protege://test/late", "late", "Late", "d", "text/plain", () -> "t");
        assertSame(before, registry.build());
        assertEquals(1, before.size());
    }

    @Test
    void duplicateResourceUriOrNameRegistrationIsRejected() {
        ResourceRegistry registry = new ResourceRegistry();
        registry.resource("protege://test/dup", "dup", "Dup", "d1", "text/plain", () -> "t1");
        IllegalArgumentException dupUri = assertThrows(IllegalArgumentException.class,
                () -> registry.resource("protege://test/dup", "other", "Other", "d2", "text/plain", () -> "t2"));
        assertTrue(dupUri.getMessage().contains("registered more than once"));

        IllegalArgumentException dupName = assertThrows(IllegalArgumentException.class,
                () -> registry.resource("protege://test/other", "dup", "Other", "d2", "text/plain", () -> "t2"));
        assertTrue(dupName.getMessage().contains("registered more than once"));
    }

    @Test
    void buildCompleteRejectsMissingBuiltInResources() {
        ResourceRegistry registry = new ResourceRegistry();
        registry.resource("protege-mcp://guides/exploration", () -> "rendered");
        IllegalStateException err = assertThrows(IllegalStateException.class, registry::buildComplete);
        assertTrue(err.getMessage().contains("missing="));
    }
}
