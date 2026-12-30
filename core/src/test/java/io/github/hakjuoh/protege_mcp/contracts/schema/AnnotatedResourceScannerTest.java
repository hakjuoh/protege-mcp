package io.github.hakjuoh.protege_mcp.contracts.schema;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

class AnnotatedResourceScannerTest {

    static final class SampleResources {
        @McpResource(
                uri = "protege://sample/second",
                name = "second-resource",
                title = "Second Resource",
                description = "Second.",
                mimeType = "text/markdown",
                order = 2,
                headless = true)
        public String second() {
            return "# Second";
        }

        @McpResource(
                uri = "protege://sample/first",
                name = "first-resource",
                description = "First.",
                order = 1)
        public String first() {
            return "hello";
        }
    }

    static final class DuplicateUriResources {
        @McpResource(uri = "protege://sample/dup", name = "dup-a", description = "A.")
        public String a() {
            return "a";
        }

        @McpResource(uri = "protege://sample/dup", name = "dup-b", description = "B.")
        public String b() {
            return "b";
        }
    }

    static final class DuplicateNameResources {
        @McpResource(uri = "protege://sample/a", name = "same-name", description = "A.")
        public String a() {
            return "a";
        }

        @McpResource(uri = "protege://sample/b", name = "same-name", description = "B.")
        public String b() {
            return "b";
        }
    }

    static final class BadParamResources {
        @McpResource(uri = "protege://sample/bad", name = "bad-param", description = "Bad.")
        public String bad(String unexpected) {
            return unexpected;
        }
    }

    static final class BadReturnResources {
        @McpResource(uri = "protege://sample/bad", name = "bad-return", description = "Bad.")
        public int bad() {
            return 1;
        }
    }

    static final class BadUriResources {
        @McpResource(uri = "no-scheme", name = "bad-uri", description = "Bad.")
        public String bad() {
            return "";
        }
    }

    @Test
    void scansResourcesInOrderAndInvokesContentMethods() {
        SampleResources provider = new SampleResources();
        List<AnnotatedResourceSpec> specs = AnnotatedResourceScanner.scan(SampleResources.class);
        assertEquals(2, specs.size());

        AnnotatedResourceSpec first = specs.get(0);
        assertEquals("protege://sample/first", first.uri());
        assertEquals("first-resource", first.name());
        assertEquals("", first.title());
        assertEquals("First.", first.description());
        assertEquals("text/plain", first.mimeType());
        assertFalse(first.headless());
        assertEquals("hello", AnnotatedResourceScanner.invoke(provider, first));

        AnnotatedResourceSpec second = specs.get(1);
        assertEquals("protege://sample/second", second.uri());
        assertEquals("second-resource", second.name());
        assertEquals("Second Resource", second.title());
        assertEquals("text/markdown", second.mimeType());
        assertTrue(second.headless());
        assertEquals("# Second", AnnotatedResourceScanner.invoke(provider, second));
    }

    @Test
    void rejectsMalformedOrDuplicateResourcesFailClosed() {
        assertThrows(IllegalStateException.class,
                () -> AnnotatedResourceScanner.scan(DuplicateUriResources.class));
        assertThrows(IllegalStateException.class,
                () -> AnnotatedResourceScanner.scan(DuplicateNameResources.class));
        assertThrows(IllegalArgumentException.class,
                () -> AnnotatedResourceScanner.scan(BadParamResources.class));
        assertThrows(IllegalArgumentException.class,
                () -> AnnotatedResourceScanner.scan(BadReturnResources.class));
        assertThrows(IllegalArgumentException.class,
                () -> AnnotatedResourceScanner.scan(BadUriResources.class));
    }
}
