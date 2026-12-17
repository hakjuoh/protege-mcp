package io.github.hakjuoh.protege_mcp.testing;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/**
 * The forked test JVM must never see the developer's real home: the audit log, locks and broker files
 * live under {@code ~/.protege-mcp}, and tests used to write thousands of streams there.
 */
class TestHomeSandboxGuardTest {

    @Test
    void userHomeIsTheBuildDirectorySandbox() {
        Path home = Path.of(System.getProperty("user.home")).toAbsolutePath().normalize();
        assertTrue(home.endsWith(Path.of("target", "test-home")),
                "surefire must set user.home to target/test-home, but it is " + home);
        assertTrue(Files.isDirectory(home), "the sandbox home must be pre-created: " + home);
    }
}
