package io.github.hakjuoh.protege_mcp.policy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.Arrays;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import io.github.hakjuoh.protege_mcp.contracts.ContractRedactor;

/** Secure discovery, version dispatch, normalization, and validation for project policy. */
public final class ProjectPolicyLoader {

    public static final String DEFAULT_RELATIVE_PATH = ".protege-mcp/project.yaml";
    public static final long MAX_POLICY_BYTES = 1_048_576L;
    static final int MAX_ASSET_FILES = 10_000;
    static final int MAX_POLICY_NODES = 10_000;
    public static final int MAX_POLICY_ISSUES = 128;
    static final long MAX_EXPANDED_SCALAR_BYTES = MAX_POLICY_BYTES;

    private ProjectPolicyLoader() {
    }

    /**
     * Discover an explicit policy first, otherwise walk from the ontology document's directory toward
     * the filesystem root. A missing implicit policy is a normal unloaded result; a bad explicit path is
     * a loaded-invalid result so callers cannot silently fall back to another file.
     */
    public static ProjectPolicy load(Path explicitPolicy, Path ontologyDocument,
            String activeOntologyIri, Collection<String> installedReasoners) {
        return load(explicitPolicy, ontologyDocument, activeOntologyIri, installedReasoners, false);
    }

    /**
     * Load a policy with an optional caller-enforced external-path denial. This is used by untrusted
     * CI/headless surfaces: a candidate policy must not grant itself access outside its checkout by
     * setting {@code filesystem.allow_external_paths: true}. The authored policy is left unchanged
     * (and therefore keeps the same digest), but the constrained validation fails closed before any
     * external asset is opened.
     */
    public static ProjectPolicy load(Path explicitPolicy, Path ontologyDocument,
            String activeOntologyIri, Collection<String> installedReasoners,
            boolean forbidExternalPaths) {
        return load(explicitPolicy, ontologyDocument, activeOntologyIri, installedReasoners,
                forbidExternalPaths, () -> { }, () -> { });
    }

    /**
     * Bootstrap-tolerant load for first-run crate generation: skips only the
     * interoperability-manifest existence check so generation can create the
     * manifest. All other validation is unchanged.
     */
    public static ProjectPolicy loadForCrateBootstrap(Path explicitPolicy, Path ontologyDocument,
            String activeOntologyIri, Collection<String> installedReasoners,
            boolean forbidExternalPaths) {
        Discovery discovery = ProjectPolicyDiscovery.discover(explicitPolicy, ontologyDocument);
        if (discovery.path() == null) {
            if (discovery.issue() == null) {
                return ProjectPolicy.notFound();
            }
            return ProjectPolicyDiscovery.invalidDiscovery(discovery);
        }
        return ProjectPolicyDiscovery.read(discovery, activeOntologyIri, installedReasoners,
                forbidExternalPaths, true, () -> { }, () -> { });
    }

    /** Test seam for a deterministic directory-swap immediately after the stable source read. */
    static ProjectPolicy load(Path explicitPolicy, Path ontologyDocument,
            String activeOntologyIri, Collection<String> installedReasoners,
            boolean forbidExternalPaths, ReadInterlock beforeParse) {
        return load(explicitPolicy, ontologyDocument, activeOntologyIri, installedReasoners,
                forbidExternalPaths, beforeParse, () -> { });
    }

    /** Test seam for a deterministic replacement after semantic asset validation. */
    static ProjectPolicy load(Path explicitPolicy, Path ontologyDocument,
            String activeOntologyIri, Collection<String> installedReasoners,
            boolean forbidExternalPaths, ReadInterlock beforeParse,
            ReadInterlock afterSemanticValidation) {
        Discovery discovery = ProjectPolicyDiscovery.discover(explicitPolicy, ontologyDocument);
        if (discovery.path() == null) {
            if (discovery.issue() == null) {
                return ProjectPolicy.notFound();
            }
            return ProjectPolicyDiscovery.invalidDiscovery(discovery);
        }
        return ProjectPolicyDiscovery.read(discovery, activeOntologyIri, installedReasoners,
                forbidExternalPaths,
                Objects.requireNonNull(beforeParse, "beforeParse"),
                Objects.requireNonNull(afterSemanticValidation, "afterSemanticValidation"));
    }

    public static ProjectPolicy load(Path explicitPolicy, Path ontologyDocument) {
        return load(explicitPolicy, ontologyDocument, null, null);
    }

    /**
     * Capture bytes together with the discovery-time source and anchor identities. The returned
     * object is the only accepted input to the hardened captured-policy parser, preventing callers
     * from re-anchoring stale or unrelated bytes after capture.
     */
    public static CapturedPolicy captureStablePolicy(PolicySourcePin pin) throws IOException {
        return new CapturedPolicy(pin, ProjectPolicyDiscovery.captureStablePolicyBytes(pin));
    }

    /**
     * Compatibility entry point for callers that captured bytes themselves. It now recaptures the
     * canonical source and accepts the supplied bytes only when they exactly match the current,
     * identity-pinned policy; stale bytes are never interpreted against a replacement project.
     */
    public static ProjectPolicy loadCaptured(Path source, byte[] bytes,
            String activeOntologyIri, Collection<String> installedReasoners,
            boolean forbidExternalPaths) {
        if (source == null || bytes == null) {
            throw new IllegalArgumentException("source and bytes must not be null");
        }
        try {
            Path normalized = source.toAbsolutePath().normalize();
            CapturedPolicy captured = captureStablePolicy(pinCanonicalPolicy(normalized,
                    canonicalProjectAnchor(normalized)));
            if (!Arrays.equals(bytes, captured.bytes)) {
                return ProjectPolicyDiscovery.invalidCapturedPolicy(normalized,
                        "Captured policy bytes no longer match the pinned source.");
            }
            return loadCaptured(captured,
                    activeOntologyIri, installedReasoners, forbidExternalPaths);
        } catch (IOException unsafeSource) {
            return ProjectPolicyDiscovery.invalidCapturedPolicy(source.toAbsolutePath().normalize(),
                    "Captured policy source is not safely pinned: " + message(unsafeSource));
        }
    }

    /** Parse exactly the bytes and identities produced by {@link #captureStablePolicy}. */
    public static ProjectPolicy loadCaptured(CapturedPolicy captured,
            String activeOntologyIri, Collection<String> installedReasoners,
            boolean forbidExternalPaths) {
        return loadCaptured(captured, activeOntologyIri, installedReasoners, forbidExternalPaths,
                false);
    }

    /** Bootstrap-tolerant captured-policy load: defers only interoperability manifest existence. */
    public static ProjectPolicy loadCapturedForCrateBootstrap(CapturedPolicy captured,
            String activeOntologyIri, Collection<String> installedReasoners,
            boolean forbidExternalPaths) {
        return loadCaptured(captured, activeOntologyIri, installedReasoners, forbidExternalPaths,
                true);
    }

    private static ProjectPolicy loadCaptured(CapturedPolicy captured,
            String activeOntologyIri, Collection<String> installedReasoners,
            boolean forbidExternalPaths, boolean deferInteropManifest) {
        if (captured == null) {
            throw new IllegalArgumentException("captured policy must not be null");
        }
        PolicySourcePin pin = captured.pin;
        return ProjectPolicyDiscovery.parse(
                new Discovery("explicit", pin.source(), null, pin.trustedProjectAnchor(), pin),
                pin.source(), captured.bytes, activeOntologyIri, installedReasoners,
                forbidExternalPaths, deferInteropManifest, () -> { });
    }

    /** Pin a canonical policy source and its exact project-anchor directory identity. */
    public static PolicySourcePin pinCanonicalPolicy(Path source, Path trustedProjectAnchor)
            throws IOException {
        return ProjectPolicyDiscovery.pinCanonicalPolicy(source, trustedProjectAnchor);
    }

    /**
     * Return the lexical project anchor for an already-canonical policy source. No filesystem
     * lookup is performed, so callers can carry the pinned anchor across a later stable capture.
     */
    public static Path canonicalProjectAnchor(Path canonicalSource) {
        return ProjectPolicyDiscovery.canonicalProjectAnchor(canonicalSource);
    }

    static byte[] readStablePolicyBytes(Path path, Set<OpenOption> readOptions,
            ReadInterlock interlock) throws IOException {
        return ProjectPolicyDiscovery.readStablePolicyBytes(path, readOptions, interlock);
    }

    static PolicyIssue error(String code, String path, String message) {
        String safe = ContractRedactor.sanitize(message == null ? code : message);
        if (safe.length() > 2_048) safe = safe.substring(0, 2_048);
        return new PolicyIssue("error", code, path, safe);
    }

    static String message(Throwable error) {
        String message = error.getMessage();
        return message == null || message.isBlank() ? error.getClass().getSimpleName() : message;
    }

    static String rawString(Map<?, ?> map, String key) {
        Object value = map == null ? null : map.get(key);
        return value instanceof String ? (String) value : null;
    }

    /** Immutable policy bytes inseparably paired with their discovery-time identity pin. */
    public static final class CapturedPolicy {
        private final PolicySourcePin pin;
        private final byte[] bytes;

        private CapturedPolicy(PolicySourcePin pin, byte[] bytes) {
            this.pin = Objects.requireNonNull(pin, "pin");
            this.bytes = bytes.clone();
        }

        public Path source() {
            return pin.source();
        }

        /** A defensive copy suitable for a private workspace snapshot. */
        public byte[] bytes() {
            return bytes.clone();
        }

        /** True only while the source and project anchor still match this capture. */
        public boolean isCurrent() {
            return pin.isCurrent();
        }
    }

    /** Opaque discovery-time identity pin carried through capture and semantic validation. */
    public static final class PolicySourcePin {
        private final Path source;
        private final Path trustedProjectAnchor;
        private final PathIdentity sourceIdentity;
        private final PathIdentity anchorIdentity;

        PolicySourcePin(Path source, Path trustedProjectAnchor,
                PathIdentity sourceIdentity, PathIdentity anchorIdentity) {
            this.source = source;
            this.trustedProjectAnchor = trustedProjectAnchor;
            this.sourceIdentity = sourceIdentity;
            this.anchorIdentity = anchorIdentity;
        }

        public Path source() {
            return source;
        }

        public Path trustedProjectAnchor() {
            return trustedProjectAnchor;
        }

        /** True only while both lexical paths still name the originally pinned filesystem objects. */
        public boolean isCurrent() {
            try {
                return source.equals(source.toRealPath())
                        && trustedProjectAnchor.equals(trustedProjectAnchor.toRealPath())
                        && source.startsWith(trustedProjectAnchor)
                        && sourceIdentity.matches(source)
                        && anchorIdentity.matches(trustedProjectAnchor);
            } catch (IOException unavailableOrReplaced) {
                return false;
            }
        }
    }

    static record PathIdentity(Object fileKey, long size, FileTime modifiedTime,
            boolean directory, boolean contentSensitive) {
        static PathIdentity source(Path path) throws IOException {
            return capture(path, false, true);
        }

        static PathIdentity directory(Path path) throws IOException {
            return capture(path, true, false);
        }

        private static PathIdentity capture(Path path, boolean directory,
                boolean contentSensitive) throws IOException {
            BasicFileAttributes attributes = Files.readAttributes(path,
                    BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (attributes.fileKey() == null
                    || directory && !attributes.isDirectory()
                    || !directory && !attributes.isRegularFile()) {
                throw new IOException("filesystem identity is unavailable for policy source");
            }
            return new PathIdentity(attributes.fileKey(), attributes.size(),
                    attributes.lastModifiedTime(), directory, contentSensitive);
        }

        boolean matches(Path path) throws IOException {
            BasicFileAttributes current = Files.readAttributes(path,
                    BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            return Objects.equals(fileKey, current.fileKey())
                    && (directory ? current.isDirectory() : current.isRegularFile())
                    && (!contentSensitive || size == current.size()
                            && modifiedTime.equals(current.lastModifiedTime()));
        }
    }

    static record Discovery(String kind, Path path, PolicyIssue issue, Path trustedRoot,
            PolicySourcePin sourcePin) {
        Discovery(String kind, Path path, PolicyIssue issue) {
            this(kind, path, issue, null, null);
        }

        Discovery(String kind, Path path, PolicyIssue issue, Path trustedRoot) {
            this(kind, path, issue, trustedRoot, null);
        }
    }

    @FunctionalInterface
    interface ReadInterlock {
        void run() throws IOException;
    }

    static final class PolicyChangedDuringReadException extends IOException {
        private static final long serialVersionUID = 1L;

        PolicyChangedDuringReadException(String message) {
            super(message);
        }
    }
}
