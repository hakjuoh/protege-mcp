package io.github.hakjuoh.protege_mcp.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TemplateArtifactWriterTest {

    @Test
    void publicationIsAtomicAndNoClobber(@TempDir Path temp) throws Exception {
        Path output = temp.resolve("compiled.json");
        TemplateArtifactWriter.write(temp, output, "first".getBytes());

        assertThrows(FileAlreadyExistsException.class,
                () -> TemplateArtifactWriter.write(temp, output, "second".getBytes()));
        assertEquals("first", Files.readString(output));

        Set<PosixFilePermission> perms = Files.getPosixFilePermissions(output);
        assertFalse(perms.contains(PosixFilePermission.GROUP_READ));
        assertFalse(perms.contains(PosixFilePermission.GROUP_WRITE));
        assertFalse(perms.contains(PosixFilePermission.OTHERS_READ));
        assertFalse(perms.contains(PosixFilePermission.OTHERS_WRITE));
    }

    @Test
    void rejectsSymlinkDestinationAndAllowsOnlyOneConcurrentWriter(@TempDir Path temp)
            throws Exception {
        Path realTarget = temp.resolve("real.json");
        Files.writeString(realTarget, "original");
        Path link = temp.resolve("link.json");
        try {
            Files.createSymbolicLink(link, realTarget);
            assertThrows(IOException.class,
                    () -> TemplateArtifactWriter.write(temp, link, "overwrite".getBytes()));
        } catch (UnsupportedOperationException | IOException ignored) {
            // Symlinks may be unavailable on some filesystems.
        }

        Path raced = temp.resolve("raced.json");
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger alreadyExists = new AtomicInteger();
        var pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> f1 = pool.submit(() -> {
                ready.countDown();
                go.await();
                try {
                    TemplateArtifactWriter.write(temp, raced, "writer-1".getBytes());
                    successes.incrementAndGet();
                } catch (FileAlreadyExistsException e) {
                    alreadyExists.incrementAndGet();
                }
                return null;
            });
            Future<?> f2 = pool.submit(() -> {
                ready.countDown();
                go.await();
                try {
                    TemplateArtifactWriter.write(temp, raced, "writer-2".getBytes());
                    successes.incrementAndGet();
                } catch (FileAlreadyExistsException e) {
                    alreadyExists.incrementAndGet();
                }
                return null;
            });
            ready.await();
            go.countDown();
            f1.get();
            f2.get();
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, successes.get());
        assertEquals(1, alreadyExists.get());
        String content = Files.readString(raced);
        assertTrue("writer-1".equals(content) || "writer-2".equals(content));
    }

    @Test
    void overwriteReplacesExistingFileAtomicallyAndStillRejectsSymlinks(@TempDir Path temp)
            throws Exception {
        Path nested = temp.resolve("templates/sub/pattern.stottr");
        TemplateArtifactWriter.write(temp, nested, "version-1".getBytes(), false);
        assertEquals("version-1", Files.readString(nested));
        assertTrue(TemplateArtifactWriter.existsAtDestination(temp, nested));

        assertThrows(FileAlreadyExistsException.class,
                () -> TemplateArtifactWriter.write(temp, nested, "version-2".getBytes(), false));

        TemplateArtifactWriter.write(temp, nested, "version-2".getBytes(), true);
        assertEquals("version-2", Files.readString(nested));

        Set<PosixFilePermission> perms = Files.getPosixFilePermissions(nested);
        assertFalse(perms.contains(PosixFilePermission.GROUP_WRITE));
        assertFalse(perms.contains(PosixFilePermission.OTHERS_WRITE));

        Path link = temp.resolve("templates/link.stottr");
        try {
            Files.createSymbolicLink(link, nested);
            assertThrows(IOException.class,
                    () -> TemplateArtifactWriter.write(temp, link, "hijack".getBytes(), true));
        } catch (UnsupportedOperationException | IOException ignored) {
            // Symlinks may be unavailable on some filesystems.
        }
    }
}
