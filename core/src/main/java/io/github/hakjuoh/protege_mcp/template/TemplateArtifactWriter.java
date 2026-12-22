package io.github.hakjuoh.protege_mcp.template;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

import io.github.hakjuoh.protege_mcp.core.workspace.SecureProjectFileWriter;

/** Symlink-resistant, project-confined atomic publication for template artifacts. */
public final class TemplateArtifactWriter {

    private TemplateArtifactWriter() {
    }

    public static void write(Path destination, byte[] bytes) throws IOException {
        if (destination == null) {
            throw new IOException("artifact destination is required");
        }
        Path parent = destination.toAbsolutePath().normalize().getParent();
        if (parent == null || Files.isSymbolicLink(parent)
                || !Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("artifact parent is not a real directory");
        }
        write(parent, destination, bytes, false);
    }

    public static void write(Path projectRoot, Path destination, byte[] bytes) throws IOException {
        write(projectRoot, destination, bytes, false);
    }

    public static void write(Path projectRoot, Path destination, byte[] bytes, boolean overwrite)
            throws IOException {
        Path normalized = resolveValidatedDestination(projectRoot, destination);
        Path realRoot = projectRoot.toRealPath();
        Path normParent = normalized.getParent();
        if (normParent != null && !normParent.equals(realRoot)) {
            Path rel = realRoot.relativize(normParent);
            Path cur = realRoot;
            for (Path part : rel) {
                cur = cur.resolve(part);
                if (Files.isSymbolicLink(cur)) {
                    throw new IOException("artifact destination parent must not traverse a symbolic link");
                }
                if (Files.exists(cur, LinkOption.NOFOLLOW_LINKS)) {
                    if (!Files.isDirectory(cur, LinkOption.NOFOLLOW_LINKS)) {
                        throw new IOException("artifact parent path component is not a directory: " + part);
                    }
                } else {
                    Files.createDirectory(cur);
                }
            }
        }
        SecureProjectFileWriter.writeFile(realRoot, normalized, bytes, overwrite);
    }

    /**
     * Validates containment and symlink safety without creating directories or modifying disk,
     * returning {@code true} if the resolved destination already exists.
     */
    public static boolean existsAtDestination(Path projectRoot, Path destination) throws IOException {
        Path normalized = resolveValidatedDestination(projectRoot, destination);
        return Files.exists(normalized, LinkOption.NOFOLLOW_LINKS);
    }

    private static Path resolveValidatedDestination(Path projectRoot, Path destination) throws IOException {
        if (projectRoot == null || destination == null) {
            throw new IOException("artifact root and destination are required");
        }
        Path realRoot = projectRoot.toRealPath();
        Path absDest = destination.toAbsolutePath().normalize();
        if (Files.isSymbolicLink(absDest)) {
            throw new IOException("artifact destination must not be a symbolic link");
        }
        Path parent = absDest.getParent();
        if (parent == null) {
            throw new IOException("artifact destination has no parent directory");
        }
        Path ancestor = parent;
        while (ancestor != null && !Files.exists(ancestor, LinkOption.NOFOLLOW_LINKS)) {
            if (Files.isSymbolicLink(ancestor)) {
                throw new IOException("artifact destination parent must not traverse a symbolic link");
            }
            ancestor = ancestor.getParent();
        }
        if (ancestor == null || Files.isSymbolicLink(ancestor)) {
            throw new IOException("artifact destination has no safe parent directory");
        }
        Path realAncestor = ancestor.toRealPath();
        if (!realAncestor.startsWith(realRoot)) {
            throw new IOException("artifact destination is outside project root");
        }
        Path normalized = realAncestor.resolve(ancestor.relativize(absDest)).normalize();
        if (!normalized.startsWith(realRoot) || normalized.equals(realRoot)) {
            throw new IOException("artifact destination is outside project root");
        }
        if (Files.isSymbolicLink(normalized)) {
            throw new IOException("artifact destination must not be a symbolic link");
        }
        return normalized;
    }
}
