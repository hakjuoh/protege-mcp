package io.github.hakjuoh.protege_mcp.contracts.schema;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.annotation.JsonProperty;

class AnnotatedPromptScannerTest {

    record SampleArgs(
            @JsonProperty("target_class")
            @Param(required = true, description = "Class IRI or label.")
            String targetClass,
            @Param(description = "Optional scope.")
            String scope) {
    }

    static final class SamplePrompts {
        @McpPrompt(name = "second_prompt", description = "Second.", order = 2, headless = true)
        public String second(SampleArgs args) {
            return (args.targetClass() == null ? "none" : args.targetClass())
                    + ":" + (args.scope() == null ? "default" : args.scope());
        }

        @McpPrompt(name = "first_prompt", description = "First.", order = 1)
        public String first() {
            return "hello";
        }
    }

    static final class DuplicatePrompts {
        @McpPrompt(name = "dup", description = "A")
        public String a() {
            return "a";
        }

        @McpPrompt(name = "dup", description = "B")
        public String b() {
            return "b";
        }
    }

    record NonStringArg(@Param(description = "Bad.") int count) {}

    static final class BadArgPrompts {
        @McpPrompt(name = "bad", description = "Bad.")
        public String bad(NonStringArg args) {
            return "";
        }
    }

    @Test
    void scansPromptsInOrderExtractsArgumentsAndBindsInvocation() {
        SamplePrompts provider = new SamplePrompts();
        List<AnnotatedPromptSpec> specs = AnnotatedPromptScanner.scan(SamplePrompts.class);
        assertEquals(2, specs.size());

        AnnotatedPromptSpec first = specs.get(0);
        assertEquals("first_prompt", first.name());
        assertEquals(List.of(), first.arguments());
        assertNull(first.inputType());
        assertFalse(first.headless());
        assertEquals("hello", AnnotatedPromptScanner.invoke(provider, first, Map.of()));

        AnnotatedPromptSpec second = specs.get(1);
        assertEquals("second_prompt", second.name());
        assertTrue(second.headless());
        assertEquals(2, second.arguments().size());
        assertEquals("target_class", second.arguments().get(0).name());
        assertTrue(second.arguments().get(0).required());
        assertEquals("scope", second.arguments().get(1).name());
        assertFalse(second.arguments().get(1).required());

        assertEquals("Dog:active", AnnotatedPromptScanner.invoke(
                provider, second, Map.of("target_class", "  Dog  ", "scope", "active")));
        assertEquals("none:default", AnnotatedPromptScanner.invoke(
                provider, second, Map.of("target_class", "   ")));
    }

    @Test
    void rejectsMalformedPromptsFailClosed() {
        assertThrows(IllegalStateException.class,
                () -> AnnotatedPromptScanner.scan(DuplicatePrompts.class));
        assertThrows(IllegalArgumentException.class,
                () -> AnnotatedPromptScanner.scan(BadArgPrompts.class));
    }
}
