package io.github.hakjuoh.protege_mcp.resources;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import io.modelcontextprotocol.server.McpServerFeatures.SyncResourceSpecification;

/**
 * Method-level tests for {@link ResourceCatalog} — the resource-side mirror of
 * {@code PromptCatalogTest}.
 */
class ResourceCatalogTest {

    private static Set<String> uris(List<SyncResourceSpecification> specs) {
        Set<String> out = new LinkedHashSet<>();
        for (SyncResourceSpecification spec : specs) {
            out.add(spec.resource().uri());
        }
        return out;
    }

    private static List<SyncResourceSpecification> specsOf(ResourceCatalog.Entry entry) {
        ResourceRegistry registry = new ResourceRegistry();
        registry.registerAnnotated(entry.factory().get());
        return registry.build();
    }

    @Test
    void buildAllReturnsNonNullNonEmptyListWithoutNullEntries() {
        List<SyncResourceSpecification> all = ResourceCatalog.buildAll();
        assertNotNull(all);
        assertFalse(all.isEmpty());
        for (SyncResourceSpecification spec : all) {
            assertNotNull(spec);
            assertNotNull(spec.resource());
            assertNotNull(spec.resource().uri());
            assertNotNull(spec.resource().name());
        }
    }

    @Test
    void buildAllReturnsMutableFreshListPerCall() {
        List<SyncResourceSpecification> first = ResourceCatalog.buildAll();
        int baseline = first.size();
        first.add(null);
        assertEquals(baseline + 1, first.size());
        assertNotSame(first, ResourceCatalog.buildAll());
        assertEquals(baseline, ResourceCatalog.buildAll().size());
    }

    @Test
    void buildAllPreservesProviderDeclarationOrderAndUniqueness() {
        List<SyncResourceSpecification> manual = new ArrayList<>();
        for (ResourceCatalog.Entry provider : ResourceCatalog.PROVIDERS) {
            manual.addAll(specsOf(provider));
        }
        List<SyncResourceSpecification> all = ResourceCatalog.buildAll();
        assertEquals(manual.size(), all.size());
        assertEquals(uris(manual), uris(all));
        for (int i = 0; i < manual.size(); i++) {
            assertEquals(manual.get(i).resource().uri(), all.get(i).resource().uri());
        }
    }

    @Test
    void classIsFinalUtilityWithPrivateConstructor() throws Exception {
        assertTrue(Modifier.isFinal(ResourceCatalog.class.getModifiers()));
        Constructor<ResourceCatalog> ctor = ResourceCatalog.class.getDeclaredConstructor();
        assertTrue(Modifier.isPrivate(ctor.getModifiers()));
        ctor.setAccessible(true);
        assertNotNull(ctor.newInstance());
    }
}
