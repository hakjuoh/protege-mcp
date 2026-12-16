package io.github.hakjuoh.protege_mcp.core.workspace;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class OfflineImportGuardTest {

    @Test
    void onlyARegularNonSymlinkFileInsideTheRootIsFollowed(@TempDir Path temp) throws Exception {
        Path root = Files.createDirectories(temp.resolve("root")).toRealPath();
        Path outside = Files.writeString(temp.resolve("outside.ttl"), "x");
        Path inside = Files.writeString(root.resolve("ok.ttl"), "x");

        assertTrue(OfflineImportGuard.isConfinedLocalFile(inside.toUri().toString(), root));
        assertFalse(OfflineImportGuard.isConfinedLocalFile(outside.toUri().toString(), root),
                "a file: import outside the root");
        assertFalse(OfflineImportGuard.isConfinedLocalFile(root.resolve("missing.ttl").toUri().toString(), root),
                "a missing file is not followed");
        assertFalse(OfflineImportGuard.isConfinedLocalFile(root.toUri().toString(), root), "a directory");
    }

    @Test
    void aSymlinkInsideTheRootPointingOutsideIsRefused(@TempDir Path temp) throws Exception {
        Path root = Files.createDirectories(temp.resolve("root")).toRealPath();
        Path outside = Files.writeString(temp.resolve("outside.ttl"), "x");
        Path link = root.resolve("link.ttl");
        try {
            Files.createSymbolicLink(link, outside);
        } catch (UnsupportedOperationException | java.io.IOException noSymlinks) {
            return;   // platform without symlink support: nothing to assert
        }
        assertFalse(OfflineImportGuard.isConfinedLocalFile(link.toUri().toString(), root));
    }

    @Test
    void everyNonFileSchemeAndMalformedIriIsRefused(@TempDir Path temp) throws Exception {
        Path root = Files.createDirectories(temp.resolve("root")).toRealPath();
        for (String iri : new String[] {
                "http://example.org/a.owl", "https://example.org/a.owl", "ftp://example.org/a.owl",
                "jar:http://127.0.0.1:1/x.jar!/a.ttl", "jar:file:///etc/x.jar!/a.ttl",
                "urn:example:thing", "file://remote-host/share/a.ttl", "not a uri", "", null}) {
            assertFalse(OfflineImportGuard.isConfinedLocalFile(iri, root), String.valueOf(iri));
        }
        assertFalse(OfflineImportGuard.isConfinedLocalFile("file:///tmp/a.ttl", null), "no root: fail closed");
    }
}
