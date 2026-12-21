package io.github.hakjuoh.protege_mcp.policy;

import static io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader.error;
import static io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader.message;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

/** Path confinement, filesystem type checks, and symlink-safe resolution for project policy assets. */
final class ProjectPolicyPaths {

    private static final Pattern WINDOWS_ABSOLUTE = Pattern.compile("^[A-Za-z]:[\\\\/].*");
    private static final Pattern URI_SCHEME = Pattern.compile("^[A-Za-z][A-Za-z0-9+.-]*:.*");

    private ProjectPolicyPaths() {
    }

    static boolean requireRegularFile(Path path, String field, List<PolicyIssue> issues) {
        if (Files.isRegularFile(path)) {
            return true;
        }
        issues.add(error("asset_not_file", field,
                "Policy asset must resolve to a regular file: " + path));
        return false;
    }

    static boolean requireDirectory(Path path, String field, List<PolicyIssue> issues) {
        if (Files.isDirectory(path)) {
            return true;
        }
        issues.add(error("asset_not_directory", field,
                "Policy path must resolve to a directory: " + path));
        return false;
    }

    /**
     * Relative asset paths anchor at the effective project root (see
     * {@link ProjectPolicyDiscovery#resolveProjectRoot}), so a discovered
     * {@code .protege-mcp/project.yaml} reaches the sources beside that directory.
     */
    static Path resolveAsset(String configured, Path projectRoot,
            boolean allowExternal, boolean mustExist, String field, List<PolicyIssue> issues) {
        if (configured == null) {
            return null;
        }
        if (!WINDOWS_ABSOLUTE.matcher(configured).matches() && URI_SCHEME.matcher(configured).matches()) {
            issues.add(error("path_scheme_forbidden", field,
                    "Policy asset paths must be local filesystem paths, not URLs: " + configured));
            return null;
        }
        Path path;
        try {
            path = isPortableAbsolute(configured) ? Path.of(configured).normalize()
                    : projectRoot.resolve(configured).normalize();
        } catch (InvalidPathException e) {
            issues.add(error("path_invalid", field, "Invalid path '" + configured + "': " + message(e)));
            return null;
        }
        if (!allowExternal && !path.startsWith(projectRoot)) {
            issues.add(error("path_outside_project", field, "Path escapes project_root: " + configured));
            return null;
        }
        String shownPath = displayPath(projectRoot, path, configured);
        if (mustExist && !Files.exists(path)) {
            issues.add(error("asset_missing", field,
                    "Required policy asset '" + shownPath + "' does not exist under project_root."));
            return null;
        }
        try {
            if (!projectRoot.equals(projectRoot.toRealPath())) {
                issues.add(error("project_root_changed", field,
                        "project_root changed while policy assets were being resolved."));
                return null;
            }
            if (!mustExist && symbolicComponent(path) != null) {
                issues.add(error("symlink_escape", field,
                        "Writable policy output path '" + shownPath + "' must not contain symbolic links."));
                return null;
            }
            if (!mustExist && Files.isSymbolicLink(path)) {
                issues.add(error("symlink_escape", field,
                        "Writable policy output path '" + shownPath + "' must not be a symbolic link."));
                return null;
            }
            if (Files.exists(path)) {
                Path real = path.toRealPath();
                boolean authoredInside = path.startsWith(projectRoot);
                if (authoredInside && !real.startsWith(projectRoot)
                        || !allowExternal && !real.startsWith(projectRoot)) {
                    issues.add(error("symlink_escape", field,
                            "Path '" + shownPath + "' resolves outside project_root through a symbolic link."));
                    return null;
                }
                return real;
            }
            Path parent = nearestExistingParent(path);
            if (parent == null) {
                issues.add(error("path_parent_missing", field,
                        "No existing parent directory for path '" + shownPath + "'."));
                return null;
            }
            if (!Files.isDirectory(parent)) {
                issues.add(error("path_parent_not_directory", field,
                        "Nearest existing ancestor for path '" + shownPath + "' is not a directory."));
                return null;
            }
            Path realParent = parent.toRealPath();
            if (!allowExternal && !realParent.startsWith(projectRoot)) {
                issues.add(error("symlink_escape", field,
                        "Parent directory of path '" + shownPath + "' resolves outside project_root."));
                return null;
            }
            Path suffix = parent.relativize(path.toAbsolutePath().normalize());
            return realParent.resolve(suffix).normalize();
        } catch (IOException e) {
            issues.add(error("path_unresolvable", field,
                    "Could not resolve path '" + shownPath + "': " + message(e)));
            return null;
        }
    }

    static String displayPath(Path projectRoot, Path resolved, String configured) {
        if (configured != null && !configured.isBlank() && !isPortableAbsolute(configured)) {
            return configured;
        }
        if (projectRoot != null && resolved != null && resolved.startsWith(projectRoot)) {
            Path rel = projectRoot.relativize(resolved);
            return rel.toString().isEmpty() ? "." : rel.toString().replace('\\', '/');
        }
        return configured != null && !configured.isBlank() ? configured : String.valueOf(resolved);
    }

    static Path nearestExistingParent(Path path) {
        for (Path current = path.toAbsolutePath().normalize(); current != null; current = current.getParent()) {
            if (Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
                return current;
            }
        }
        return null;
    }

    static Path symbolicComponent(Path path) {
        Path absolute = path.toAbsolutePath().normalize();
        Path current = absolute.getRoot();
        for (Path name : absolute) {
            current = current == null ? name : current.resolve(name);
            if (Files.isSymbolicLink(current)) return current;
            if (!Files.exists(current, LinkOption.NOFOLLOW_LINKS)) return null;
        }
        return null;
    }

    static boolean isPortableAbsolute(String value) {
        return Path.of(value).isAbsolute() || WINDOWS_ABSOLUTE.matcher(value).matches()
                || value.startsWith("\\\\");
    }
}
