package io.github.hakjuoh.protege_mcp.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TemplateArtifactWriterTest {

    @Test
    void publicationIsAtomicAndNoClobber(@TempDir Path temp) throws Exception {
        Path output = temp.resolve("compiled.json");
        TemplateArtifactWriter.write(output, "first".getBytes());

        assertThrows(java.io.IOException.class,
                () -> TemplateArtifactWriter.write(output, "second".getBytes()));
        assertEquals("first", Files.readString(output));
    }
}
