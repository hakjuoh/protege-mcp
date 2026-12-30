package io.github.hakjuoh.protege_mcp.resources;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import io.modelcontextprotocol.server.McpServerFeatures.SyncResourceSpecification;
import io.modelcontextprotocol.spec.McpSchema.ReadResourceRequest;
import io.modelcontextprotocol.spec.McpSchema.ReadResourceResult;
import io.modelcontextprotocol.spec.McpSchema.Resource;
import io.modelcontextprotocol.spec.McpSchema.TextResourceContents;

/**
 * Method-level tests for {@link ResourceSpecs} — the resource-side mirror of
 * {@code PromptSpecsTest}.
 */
class ResourceSpecsTest {

    @Test
    void ofBuildsResourceMetadataSizeAndReadHandler() {
        String body = "# Guide — Protégé";
        SyncResourceSpecification spec = ResourceSpecs.of(
                "protege-mcp://guides/sample",
                "sample-guide",
                "Sample Guide",
                "Sample guide description.",
                "text/markdown",
                () -> body);

        Resource resource = spec.resource();
        assertAll(
                () -> assertEquals("protege-mcp://guides/sample", resource.uri()),
                () -> assertEquals("sample-guide", resource.name()),
                () -> assertEquals("Sample Guide", resource.title()),
                () -> assertEquals("Sample guide description.", resource.description()),
                () -> assertEquals("text/markdown", resource.mimeType()),
                () -> assertEquals((long) body.getBytes(StandardCharsets.UTF_8).length, resource.size()));

        ReadResourceResult result = spec.readHandler().apply(
                null, new ReadResourceRequest("protege-mcp://guides/sample"));
        assertEquals(1, result.contents().size());
        TextResourceContents contents = assertInstanceOf(
                TextResourceContents.class, result.contents().get(0));
        assertEquals("protege-mcp://guides/sample", contents.uri());
        assertEquals("text/markdown", contents.mimeType());
        assertEquals(body, contents.text());
    }

    @Test
    void ofOmitsBlankTitleAndNormalizesNullContent() {
        SyncResourceSpecification spec = ResourceSpecs.of(
                "protege-mcp://guides/blank",
                "blank-guide",
                "   ",
                "Blank title.",
                "text/plain",
                () -> null);

        assertNull(spec.resource().title());
        assertEquals(0L, spec.resource().size());
        ReadResourceResult result = spec.readHandler().apply(
                null, new ReadResourceRequest("protege-mcp://guides/blank"));
        TextResourceContents contents = assertInstanceOf(
                TextResourceContents.class, result.contents().get(0));
        assertEquals("", contents.text());
    }

    @Test
    void ofRejectsNullSupplier() {
        assertThrows(IllegalArgumentException.class, () -> ResourceSpecs.of(
                "protege-mcp://guides/null", "null-guide", "Null", "Desc", "text/plain", null));
    }

    @Test
    void classIsFinalUtility() {
        assertTrue(Modifier.isFinal(ResourceSpecs.class.getModifiers()));
    }

    @Test
    void privateConstructorIsInaccessibleButInvocableViaReflection() throws Exception {
        Constructor<ResourceSpecs> ctor = ResourceSpecs.class.getDeclaredConstructor();
        assertTrue(Modifier.isPrivate(ctor.getModifiers()));
        ctor.setAccessible(true);
        assertNotNull(ctor.newInstance());
    }
}
