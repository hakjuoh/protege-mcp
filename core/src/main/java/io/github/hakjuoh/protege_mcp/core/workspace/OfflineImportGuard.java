package io.github.hakjuoh.protege_mcp.core.workspace;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/**
 * The fail-closed rule for dereferencing {@code owl:imports} while loading an untrusted document offline: an
 * import is followed ONLY when a catalog/local mapping already resolved it, or it is a {@code file:} IRI naming a
 * regular, non-symlink file whose real path is inside the allowed root. Every other IRI - {@code http:},
 * {@code https:}, {@code ftp:}, but also {@code jar:http://...!/x}, {@code file:} outside the root, and any other
 * scheme - must be redirected to an inert placeholder, because OWLAPI would otherwise dereference it itself
 * (leaking local files into results, or issuing network requests).
 */
public final class OfflineImportGuard {

    private OfflineImportGuard() {
    }

    /**
     * Whether {@code importIri} is a {@code file:} IRI for a regular, non-symlink file whose real path is
     * inside {@code realRoot}. {@code realRoot} must already be a real (symlink-resolved) path.
     */
    public static boolean isConfinedLocalFile(String importIri, Path realRoot) {
        if (importIri == null || realRoot == null) {
            return false;
        }
        final URI uri;
        try {
            uri = new URI(importIri);
        } catch (URISyntaxException invalid) {
            return false;
        }
        if (!"file".equalsIgnoreCase(uri.getScheme())) {
            return false;
        }
        if (uri.getRawAuthority() != null && !uri.getRawAuthority().isEmpty()) {
            return false;                                   // file://host/share (UNC / remote host)
        }
        final Path path;
        try {
            path = Path.of(uri);
        } catch (RuntimeException invalid) {
            return false;
        }
        try {
            if (Files.isSymbolicLink(path) || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                return false;
            }
            return path.toRealPath().startsWith(realRoot);
        } catch (IOException | RuntimeException unreadable) {
            return false;
        }
    }
}
