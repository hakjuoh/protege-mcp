package io.github.hakjuoh.protege_mcp.core.workspace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.github.hakjuoh.protege_mcp.core.owl.IriNames;

class WorkspaceUtilsTest {

    @Test
    void atomicFilesAndPortablePathsAndIriNamesWork(@TempDir Path temp) throws Exception {
        Path target = temp.resolve("sub/data.txt");
        AtomicFiles.writeBytes(target, "hello".getBytes(StandardCharsets.UTF_8), ".test-");
        assertEquals("hello", Files.readString(target));
        AtomicFiles.writeBytes(target, "world".getBytes(StandardCharsets.UTF_8), null);
        assertEquals("world", Files.readString(target));

        assertEquals("sub/data.txt", PortablePaths.relativize(temp, target));
        assertNull(PortablePaths.relativize(temp, null));

        assertEquals("Thing", IriNames.localName("http://www.w3.org/2002/07/owl#Thing"));
        assertEquals("Person", IriNames.localName("https://example.org/Person"));
        assertEquals("", IriNames.localName(null));
    }
}
