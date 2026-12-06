package io.github.hakjuoh.protege_mcp.template;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

import io.github.hakjuoh.protege_mcp.core.workspace.SecureProjectFileWriter;

/** Symlink-resistant, no-clobber atomic publication for compiled template artifacts. */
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
        write(parent, destination, bytes);
    }

    public static void write(Path projectRoot, Path destination, byte[] bytes) throws IOException {
        if (projectRoot == null || destination == null) {
            throw new IOException("artifact root and destination are required");
        }
        if (Files.isSymbolicLink(destination)) {
            throw new IOException("artifact destination must not be a symbolic link");
        }
        SecureProjectFileWriter.writeNewFile(projectRoot, destination, bytes);
    }
}
