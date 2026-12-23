package io.github.hakjuoh.protege_mcp.core.io;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BoundedFilesTest {

    @Test
    void readsUpToExactLimitAndRejectsOneByteOver(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("exact.bin");
        byte[] content = "hello-world".getBytes(StandardCharsets.UTF_8);
        Files.write(file, content);

        assertArrayEquals(content, BoundedFiles.readBounded(file, content.length, false, "Test file"));
        assertThrows(BoundedFiles.FileTooLargeException.class,
                () -> BoundedFiles.readBounded(file, content.length - 1L, false, "Test file"));
    }

    @Test
    void rejectsSparseOversizedFileWithoutAllocating(@TempDir Path dir) throws Exception {
        Path sparse = dir.resolve("sparse.bin");
        try (RandomAccessFile raf = new RandomAccessFile(sparse.toFile(), "rw")) {
            raf.setLength(16L * 1024L * 1024L + 1L);
        }

        BoundedFiles.FileTooLargeException thrown = assertThrows(
                BoundedFiles.FileTooLargeException.class,
                () -> BoundedFiles.readBounded(sparse, 16L * 1024L * 1024L, false, "Sparse file"));
        assertEquals(16L * 1024L * 1024L, thrown.maxBytes());
    }

    @Test
    void boundedStreamEnforcesCapEvenIfFileGrowsAfterOpen(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("growing.bin");
        Files.write(file, new byte[8]);

        try (InputStream in = BoundedFiles.openBoundedStream(file, 10L, false, "Growing file")) {
            assertEquals(8, in.read(new byte[8]));
            // Append beyond the 10-byte limit while stream is open.
            Files.write(file, new byte[16]);
            assertThrows(BoundedFiles.FileTooLargeException.class, () -> {
                byte[] buf = new byte[16];
                while (in.read(buf) != -1) {
                    // consume
                }
            });
        }
    }

    @Test
    void rejectsDirectoriesAndSymlinksWhenFollowLinksIsFalse(@TempDir Path dir) throws Exception {
        assertThrows(IOException.class,
                () -> BoundedFiles.readBounded(dir, 1024L, false, "Directory"));

        Path target = Files.writeString(dir.resolve("real.txt"), "ok");
        Path link = dir.resolve("link.txt");
        try {
            Files.createSymbolicLink(link, target);
        } catch (UnsupportedOperationException | IOException ignored) {
            return;
        }
        assertThrows(IOException.class,
                () -> BoundedFiles.readBounded(link, 1024L, false, "Symlink"));
        assertArrayEquals("ok".getBytes(StandardCharsets.UTF_8),
                BoundedFiles.readBounded(link, 1024L, true, "Symlink"));
    }
}
