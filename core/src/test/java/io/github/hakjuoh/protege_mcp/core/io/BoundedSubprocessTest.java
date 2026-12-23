package io.github.hakjuoh.protege_mcp.core.io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

class BoundedSubprocessTest {

    private static boolean posix() {
        return !System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    private static Path script(Path dir, String name, String content) throws IOException {
        Path file = dir.resolve(name);
        Files.writeString(file, content);
        assertTrue(file.toFile().setExecutable(true));
        return file;
    }

    @Test
    @Timeout(10)
    void timesOutWhenChildHangsWithoutPrinting(@TempDir Path dir) throws Exception {
        Assumptions.assumeTrue(posix());
        Path exe = script(dir, "hang.sh", "#!/bin/sh\nsleep 30\n");

        BoundedSubprocess.Result result = BoundedSubprocess.run(
                new ProcessBuilder(exe.toString()).redirectErrorStream(true), 300L, 4_096);

        assertTrue(result.timedOut(), "silent hanging process must time out");
        assertFalse(result.succeeded());
    }

    @Test
    @Timeout(10)
    void timesOutPromptlyWhenDescendantHoldsStdoutAfterParentExits(@TempDir Path dir)
            throws Exception {
        Assumptions.assumeTrue(posix());
        Path exe = script(dir, "orphan-pipe.sh",
                "#!/bin/sh\nsleep 30 &\necho \"1.5.0\"\nexit 0\n");

        long startNanos = System.nanoTime();
        BoundedSubprocess.Result result = BoundedSubprocess.run(
                new ProcessBuilder(exe.toString()).redirectErrorStream(true), 400L, 4_096);
        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;

        assertTrue(result.timedOut(), "descendant keeping stdout open must trigger bounded timeout");
        assertFalse(result.succeeded());
        assertTrue(elapsedMs < 5_000L, "must return promptly after deadline, took " + elapsedMs + "ms");
    }

    @Test
    @Timeout(10)
    void terminatesFloodingChildWhenOutputExceedsLimit(@TempDir Path dir) throws Exception {
        Assumptions.assumeTrue(posix());
        Path exe = script(dir, "flood.sh",
                "#!/bin/sh\nwhile true; do printf '0123456789abcdef0123456789abcdef'; done\n");

        BoundedSubprocess.Result result = BoundedSubprocess.run(
                new ProcessBuilder(exe.toString()).redirectErrorStream(true), 5_000L, 512);

        assertTrue(result.oversized(), "flooding output must be rejected as oversized");
        assertFalse(result.succeeded());
        assertTrue(result.output().length <= 512);
    }

    @Test
    @Timeout(10)
    void capturesNormalOutputWithinLimits(@TempDir Path dir) throws Exception {
        Assumptions.assumeTrue(posix());
        Path exe = script(dir, "ok.sh", "#!/bin/sh\nprintf 'hello\\nworld\\n'\n");

        BoundedSubprocess.Result result = BoundedSubprocess.run(
                new ProcessBuilder(exe.toString()).redirectErrorStream(true), 5_000L, 4_096);

        assertTrue(result.succeeded());
        assertEquals(0, result.exitCode());
        assertEquals("hello\nworld\n", result.outputUtf8());
    }
}
