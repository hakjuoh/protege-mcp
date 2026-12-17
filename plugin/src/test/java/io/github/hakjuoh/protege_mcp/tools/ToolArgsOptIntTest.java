package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;

import org.junit.jupiter.api.Test;

/** {@link ToolArgs#optInt} must never wrap an out-of-range integer into a different value. */
class ToolArgsOptIntTest {

    @Test
    void outOfRangeValuesSaturateInsteadOfWrapping() {
        assertEquals(Integer.MAX_VALUE, ToolArgs.optInt(Map.of("v", 3_000_000_000L), "v", 7));
        assertEquals(Integer.MAX_VALUE, ToolArgs.optInt(Map.of("v", 4_294_967_296L), "v", 7));
        assertEquals(Integer.MAX_VALUE, ToolArgs.optInt(Map.of("v", 4_294_967_297L), "v", 7));
        assertEquals(Integer.MIN_VALUE, ToolArgs.optInt(Map.of("v", -3_000_000_000L), "v", 7));
        assertEquals(Integer.MAX_VALUE, ToolArgs.optInt(Map.of("v", "4294967297"), "v", 7));
        assertEquals(Integer.MAX_VALUE, ToolArgs.optInt(Map.of("v", 1e20), "v", 7));
    }

    @Test
    void inRangeAndMissingValuesAreUnchanged() {
        assertEquals(42, ToolArgs.optInt(Map.of("v", 42), "v", 7));
        assertEquals(42, ToolArgs.optInt(Map.of("v", 42L), "v", 7));
        assertEquals(42, ToolArgs.optInt(Map.of("v", " 42 "), "v", 7));
        assertEquals(-5, ToolArgs.optInt(Map.of("v", -5), "v", 7));
        assertEquals(7, ToolArgs.optInt(Map.of(), "v", 7));
        assertEquals(7, ToolArgs.optInt(Map.of("v", "abc"), "v", 7));
    }
}
