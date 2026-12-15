package io.github.hakjuoh.protege_mcp.core.workspace;

import java.nio.file.Path;

/** Portable forward-slash repository-relative path formatting. */
public final class PortablePaths {

    private PortablePaths() {
    }

    public static String relativize(Path root, Path target) {
        if (target == null) {
            return null;
        }
        Path normalizedTarget = target.toAbsolutePath().normalize();
        if (root == null) {
            return normalizedTarget.toString().replace('\\', '/');
        }
        Path normalizedRoot = root.toAbsolutePath().normalize();
        return normalizedRoot.relativize(normalizedTarget).toString().replace('\\', '/');
    }
}
