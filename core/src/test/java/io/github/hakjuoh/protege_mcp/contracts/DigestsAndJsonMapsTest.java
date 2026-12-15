package io.github.hakjuoh.protege_mcp.contracts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DigestsAndJsonMapsTest {

    @Test
    void digestsProduceLowercaseSha256AcrossInputs(@TempDir Path temp) throws Exception {
        String empty = Digests.sha256Hex("");
        assertEquals(64, empty.length());
        assertEquals(empty, Digests.sha256Hex((String) null));
        assertEquals(empty, Digests.sha256Hex(new byte[0]));
        assertEquals("", Digests.hex(null));
        assertEquals(Digests.sha256Hex("abc"), Digests.sha256Hex("abc".getBytes()));

        Path file = temp.resolve("sample.txt");
        Files.writeString(file, "abc");
        assertEquals(Digests.sha256Hex("abc"), Digests.sha256Hex(file));
    }

    @Test
    void jsonMapsCoerceSafelyWithoutUncheckedCasts() {
        Map<String, Object> nested = Map.of("k", "v", "n", 42, "b", true, "d", 1.5);
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("obj", nested);
        root.put("objs", List.of(Map.of("a", 1), "skip"));
        root.put("strs", List.of(" x ", "  ", 99, "y"));
        root.put("smap", Map.of("p", "http://example.org/", "bad", 123));
        root.put("blank", "   ");

        assertEquals(nested, JsonMaps.object(root, "obj"));
        assertTrue(JsonMaps.object(null, "obj").isEmpty());
        assertEquals(1, JsonMaps.objects(root, "objs").size());
        assertTrue(JsonMaps.objects(root, "missing").isEmpty());
        assertEquals(List.of("x", "y"), JsonMaps.strings(root, "strs"));
        assertTrue(JsonMaps.strings(null, "strs").isEmpty());
        assertEquals(Map.of("p", "http://example.org/"), JsonMaps.stringMap(root, "smap"));
        assertTrue(JsonMaps.stringMap(root, "missing").isEmpty());

        assertEquals("v", JsonMaps.optString(nested, "k"));
        assertNull(JsonMaps.optString(root, "blank"));
        assertNull(JsonMaps.optString(null, "k"));
        assertEquals("v", JsonMaps.reqString(nested, "k"));
        assertThrows(IllegalArgumentException.class, () -> JsonMaps.reqString(root, "blank"));

        assertTrue(JsonMaps.optBool(nested, "b", false));
        assertFalse(JsonMaps.optBool(null, "b", false));
        assertEquals(42, JsonMaps.optInt(nested, "n", 0));
        assertEquals(7, JsonMaps.optInt(null, "n", 7));
        assertEquals(1.5, JsonMaps.optDouble(nested, "d", 0.0));
        assertEquals(2.5, JsonMaps.optDouble(null, "d", 2.5));

        assertTrue(JsonMaps.immutableCopy(null).isEmpty());
        assertThrows(UnsupportedOperationException.class,
                () -> JsonMaps.immutableCopy(nested).put("z", 1));
    }
}
