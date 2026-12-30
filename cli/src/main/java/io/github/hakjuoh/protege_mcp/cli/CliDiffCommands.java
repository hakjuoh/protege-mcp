package io.github.hakjuoh.protege_mcp.cli;

import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.util.Locale;
import java.util.regex.Pattern;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.semanticweb.owlapi.io.FileDocumentSource;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.MissingImportHandlingStrategy;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyLoaderConfiguration;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import com.fasterxml.jackson.core.type.TypeReference;

import io.github.hakjuoh.protege_mcp.contracts.ContractJson;
import io.github.hakjuoh.protege_mcp.core.release.ArtifactStore;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;

/** The {@code diff} command and its manifest/operand loading helpers. */
final class CliDiffCommands {

    /** Windows drive-letter absolute path (e.g. {@code C:\\a}); Path.of on POSIX does not flag it. */
    private static final Pattern WINDOWS_ABSOLUTE = Pattern.compile("^[A-Za-z]:[\\\\/].*");

    private CliDiffCommands() {
    }

    static int diff(String[] args, PrintStream out) throws Exception {
        CliSupport.Options opts = CliSupport.parse(args,
                Set.of("--left", "--right", "--mode", "--reasoner", "--policy", "--limit", "--timeout-ms"),
                Set.of("--check", "--no-network", "--include-imports"));
        ResolvedOperand left = resolveOperand(Path.of(CliSupport.required(opts, "--left")));
        ResolvedOperand right = resolveOperand(Path.of(CliSupport.required(opts, "--right")));
        String mode = io.github.hakjuoh.protege_mcp.core.diff.HeadlessInferredDiffService
                .normalizeMode(opts.values.get("--mode"));
        boolean includeImports = opts.flags.contains("--include-imports");
        int limit = opts.values.containsKey("--limit")
                ? parseBoundedInt(opts.values.get("--limit"), "--limit", 0, 10_000) : 100;
        int timeoutMs = opts.values.containsKey("--timeout-ms")
                ? parseBoundedInt(opts.values.get("--timeout-ms"), "--timeout-ms", 1, 3_600_000)
                : 120_000;
        String policyArg = opts.values.get("--policy");
        if (policyArg != null && "asserted".equals(mode)) {
            throw new IllegalArgumentException(
                    "--policy is only supported with --mode inferred or --mode both");
        }
        ProjectPolicy policy = policyArg == null ? null
                : ProjectPolicyLoader.load(Path.of(policyArg), null, null, null, true);

        List<String> leftUnresolved = new ArrayList<>();
        List<String> rightUnresolved = new ArrayList<>();
        OWLOntology leftOntology = loadDocument(left, leftUnresolved, includeImports);
        OWLOntology rightOntology = loadDocument(right, rightUnresolved, includeImports);
        org.semanticweb.owlapi.reasoner.OWLReasonerFactory diffFactory = "asserted".equals(mode)
                ? null
                : io.github.hakjuoh.protege_mcp.core.headless.HeadlessReasonerRegistry
                        .defaultRegistry()
                        .resolveForStartup(opts.values.get("--reasoner"), policy)
                        .factory();
        Map<String, Object> result = new LinkedHashMap<>(
                io.github.hakjuoh.protege_mcp.core.diff.HeadlessInferredDiffService.evaluate(
                        leftOntology, rightOntology, includeImports, mode,
                        diffFactory,
                        policy, rightUnresolved, true, timeoutMs, limit));
        result.put("left_unresolved_imports", List.copyOf(leftUnresolved));
        result.put("right_unresolved_imports", List.copyOf(rightUnresolved));
        if (left.manifest() != null) {
            result.put("left_manifest", left.manifest());
        }
        if (right.manifest() != null) {
            result.put("right_manifest", right.manifest());
        }
        CliSupport.recordNoNetwork(opts, result);
        CliSupport.JSON.writeValue(out, result);
        out.println();
        if (opts.flags.contains("--check") && diffCheckFailed(mode, result)) {
            return 1;
        }
        return 0;
    }

    static int parseBoundedInt(String raw, String option, int min, int max) {
        final int value;
        try {
            value = Integer.parseInt(raw.trim());
        } catch (NumberFormatException bad) {
            throw new IllegalArgumentException(option + " must be an integer between "
                    + min + " and " + max + ", got '" + raw + "'");
        }
        if (value < min || value > max) {
            throw new IllegalArgumentException(option + " must be between "
                    + min + " and " + max + ", got " + value);
        }
        return value;
    }

    private static boolean diffCheckFailed(String mode, Map<String, Object> result) {
        if (!"inferred".equals(mode)) {
            return !Boolean.TRUE.equals(result.get("identical"));
        }
        Object rawCompat = result.get("compatibility");
        if (rawCompat instanceof Map<?, ?> compat
                && "potentially_breaking".equals(compat.get("classification"))) {
            return true;
        }
        return hasNonZeroDelta(result.get("inferred"))
                || hasNonZeroDelta(result.get("stage_deltas"));
    }

    private static boolean hasNonZeroDelta(Object section) {
        if (!(section instanceof Map<?, ?> map)) {
            return false;
        }
        if (map.containsKey("error")) {
            return true;
        }
        for (Object value : map.values()) {
            if (value instanceof Map<?, ?> child) {
                if (Boolean.TRUE.equals(child.get("changed"))) {
                    return true;
                }
                for (String key : List.of("count", "gained", "lost", "gained_pairs", "lost_pairs",
                        "newly_unsatisfiable", "no_longer_unsatisfiable", "entered", "left")) {
                    Object inner = child.get(key);
                    if (inner instanceof Number n && n.intValue() > 0) {
                        return true;
                    }
                    if (inner instanceof Map<?, ?> sub
                            && sub.get("count") instanceof Number n && n.intValue() > 0) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * A diff operand: the ontology document to load, plus optional resolved-from-manifest metadata.
     * For a manifest operand, {@code verifiedBytes} carries the exact byte array the sha256/length
     * verification consumed, and the load parses those bytes -- re-reading the path would let a
     * concurrent writer swap the content between verification and diff.
     */
    record ResolvedOperand(Path document, Map<String, Object> manifest, byte[] verifiedBytes) {
    }

    /**
     * A {@code --left}/{@code --right} operand is a plain ontology document unless it is a {@code .json}
     * file that parses as a release manifest ({@code manifest_version} present). A manifest is resolved
     * to its PRIMARY ontology artifact ({@code artifacts[0]} -- the release manifest always lists the
     * ontology artifact first), whose recorded sha256 is verified against the file on disk and whose
     * path is re-validated for containment before any diff. A non-manifest {@code .json} (e.g. a
     * JSON-LD ontology) is loaded unchanged.
     */
    private static ResolvedOperand resolveOperand(Path path) throws IOException {
        if (!isJsonName(path)) {
            return new ResolvedOperand(path, null, null);
        }
        Map<String, Object> manifest = readManifestOrNull(path);
        if (manifest == null) {
            return new ResolvedOperand(path, null, null);
        }
        return resolveManifest(path, manifest);
    }

    private static boolean isJsonName(Path path) {
        Path name = path.getFileName();
        return name != null && name.toString().toLowerCase(Locale.ROOT).endsWith(".json");
    }

    /**
     * A release manifest is a small metadata file; a multi-gigabyte {@code .json} operand is never a
     * manifest. Cap the pre-read so an untrusted CI operand cannot exhaust the heap through the
     * whole-file buffer this manifest probe would otherwise create -- matching the loader's
     * {@code MAX_POLICY_BYTES} discipline. Oversized {@code .json} operands are simply not treated as
     * manifests and fall through to OWLAPI's streaming document loader.
     */
    static final long MAX_MANIFEST_BYTES = 1_048_576L;

    /** The manifest-verified primary artifact is diffed from ONE in-memory array (JVM array bound). */
    static final long MAX_VERIFIED_ARTIFACT_BYTES = Integer.MAX_VALUE - 8L;

    private static Map<String, Object> readManifestOrNull(Path path) {
        Map<String, Object> parsed;
        try {
            if (!Files.isRegularFile(path)) {
                return null;
            }
            // ONE bounded read: a size-then-read pair would let a concurrently growing .json bypass
            // the manifest-probe cap between the two calls.
            byte[] data;
            try (var in = Files.newInputStream(path)) {
                data = in.readNBytes((int) MAX_MANIFEST_BYTES + 1);
            }
            if (data.length > MAX_MANIFEST_BYTES) {
                return null;
            }
            parsed = ContractJson.mapper().readValue(data,
                    new TypeReference<LinkedHashMap<String, Object>>() { });
        } catch (IOException | RuntimeException notAManifest) {
            // A .json that is not parseable JSON is left to the OWLAPI document loader (e.g. RDF/JSON),
            // which reports its own bounded parse error if it too cannot read it.
            return null;
        }
        return parsed != null && parsed.containsKey("manifest_version") ? parsed : null;
    }

    private static ResolvedOperand resolveManifest(Path manifestPath, Map<String, Object> manifest)
            throws IOException {
        if (!(manifest.get("manifest_version") instanceof Integer version) || version != 1) {
            throw new IllegalStateException(
                    "release manifest_version must be the supported integer value 1: "
                            + manifestPath);
        }
        Path manifestDir = manifestPath.toAbsolutePath().normalize().getParent();
        if (manifestDir == null) {
            throw new IllegalStateException("release manifest has no parent directory: " + manifestPath);
        }
        Object artifactsValue = manifest.get("artifacts");
        if (!(artifactsValue instanceof List<?> artifacts) || artifacts.isEmpty()) {
            throw new IllegalStateException(
                    "release manifest lists no artifact to diff against: " + manifestPath);
        }
        if (!(artifacts.get(0) instanceof Map<?, ?> primary)) {
            throw new IllegalStateException("release manifest artifact entry is malformed: " + manifestPath);
        }
        String artifactPath = CliSupport.str(primary.get("path"));
        String recordedSha = CliSupport.str(primary.get("sha256"));
        Object recordedBytes = primary.get("bytes");
        long recorded = recordedBytes instanceof Integer || recordedBytes instanceof Long
                ? ((Number) recordedBytes).longValue() : -1L;
        if (recorded < 0 || recorded > MAX_VERIFIED_ARTIFACT_BYTES) {
            throw new IllegalStateException("release manifest byte-length mismatch for '"
                    + artifactPath + "': the recorded length (" + recordedBytes
                    + ") is missing, not an integer, or exceeds the in-memory verification bound.");
        }
        Path resolved = authorizeArtifact(manifestDir, artifactPath);
        // ONE bounded read backs the sha256, the byte-length check, AND the diff parse below --
        // hashing the path and re-reading it later would attest a hash for content the diff never
        // saw; one extra byte proves a longer file without buffering it.
        byte[] verifiedBytes;
        try (var in = Files.newInputStream(resolved)) {
            verifiedBytes = in.readNBytes((int) recorded + 1);
        }
        if (verifiedBytes.length != recorded) {
            throw new IllegalStateException("release manifest byte-length mismatch for '"
                    + artifactPath + "': the manifest records " + recorded
                    + " bytes but the file does not match.");
        }
        String actualSha = ArtifactStore.sha256(verifiedBytes);
        if (recordedSha == null || !actualSha.equalsIgnoreCase(recordedSha)) {
            throw new IllegalStateException("release manifest sha256 mismatch for '" + artifactPath
                    + "': the manifest records " + recordedSha + " but the file hashes to " + actualSha
                    + " (a tampered or moved artifact must not be silently diffed).");
        }
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("version_iri", manifest.get("version_iri"));
        metadata.put("artifact_path", artifactPath);
        metadata.put("sha256_verified", true);
        metadata.put("bytes_verified", true);
        return new ResolvedOperand(resolved, metadata, verifiedBytes);
    }

    /**
     * Re-validate an untrusted, manifest-supplied artifact path (the same class of bug fixed in
     * ReleaseGate.compareBaseline): reject an absolute path outright, resolve it against the manifest
     * directory, and require the resolved and real paths to stay strictly beneath the manifest
     * directory's real path. A {@code ..} escape, an absolute path, or a symlink pointing outside is
     * refused before the artifact is diffed.
     */
    private static Path authorizeArtifact(Path manifestDir, String artifactPath) throws IOException {
        if (artifactPath == null || artifactPath.isBlank()) {
            throw new IllegalStateException("release manifest primary artifact has no path");
        }
        if (WINDOWS_ABSOLUTE.matcher(artifactPath).matches() || artifactPath.startsWith("\\\\")) {
            throw new IllegalStateException("release manifest artifact path must be relative to the "
                    + "manifest directory: " + artifactPath);
        }
        Path relative;
        try {
            relative = Path.of(artifactPath);
        } catch (InvalidPathException e) {
            throw new IllegalStateException("release manifest artifact path is invalid: " + artifactPath);
        }
        if (relative.isAbsolute()) {
            throw new IllegalStateException("release manifest artifact path must be relative to the "
                    + "manifest directory: " + artifactPath);
        }
        Path realManifestDir = manifestDir.toRealPath();
        Path resolved = realManifestDir.resolve(relative).normalize();
        if (!resolved.startsWith(realManifestDir)) {
            throw new IllegalStateException("release manifest artifact path escapes the manifest "
                    + "directory: " + artifactPath);
        }
        // Resolve symlinks BEFORE any existence branch and collapse the not-found and
        // symlink-escape outcomes into ONE indistinguishable message: probing isRegularFile first
        // would follow a link to an out-of-tree target and leak, through two distinct errors,
        // whether that target exists on the victim's filesystem.
        Path real;
        try {
            real = resolved.toRealPath();
        } catch (IOException notFound) {
            throw new IllegalStateException(
                    "release manifest artifact could not be resolved beside the manifest: "
                            + artifactPath);
        }
        if (!real.startsWith(realManifestDir) || !Files.isRegularFile(real)) {
            throw new IllegalStateException(
                    "release manifest artifact could not be resolved beside the manifest: "
                            + artifactPath);
        }
        return real;
    }

    static OWLOntology loadDocument(ResolvedOperand operand, List<String> unresolvedOut,
            boolean allowLocalCatalog) throws Exception {
        Path path = operand.document().toAbsolutePath().normalize();
        OWLOntologyManager manager = io.github.hakjuoh.protege_mcp.core.owl.OwlManagers.create();
        Map<String, Path> localMappings = new LinkedHashMap<>();
        Path confinedImportRoot = null;   // file: imports may only resolve inside the operand's folder
        if (allowLocalCatalog) {
            Path parentDir = path.getParent();
            Path realParent = parentDir == null ? null : parentDir.toRealPath();
            confinedImportRoot = realParent;
            if (realParent != null) {
                Path siblingCatalog = realParent.resolve("catalog-v001.xml");
                if (Files.isRegularFile(siblingCatalog, LinkOption.NOFOLLOW_LINKS)
                        && !Files.isSymbolicLink(siblingCatalog)) {
                    var catDoc = io.github.hakjuoh.protege_mcp.core.workspace.OfflineCatalog.read(
                            siblingCatalog.toRealPath());
                    for (var entry : catDoc.entries()) {
                        var resolved = entry.resolved();
                        if (resolved != null && "file".equalsIgnoreCase(resolved.getScheme())) {
                            Path target = Path.of(resolved).toAbsolutePath().normalize();
                            if (!Files.isSymbolicLink(target)
                                    && Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
                                Path realTarget = target.toRealPath();
                                if (realTarget.startsWith(realParent)) {
                                    localMappings.putIfAbsent(entry.name(), realTarget);
                                }
                            }
                        }
                    }
                }
            }
        }
        // Map blocked/network imports to ONE private empty placeholder document so an untrusted
        // checkout cannot contact the network or leak local files; placeholder stays ANONYMOUS.
        Path placeholder = Files.createTempFile("protege-mcp-cli-blocked-imports-", ".ofn");
        try {
            Files.writeString(placeholder, "Ontology()\n", StandardCharsets.UTF_8);
            IRI placeholderIri = IRI.create(placeholder.toUri());
            for (var m : localMappings.entrySet()) {
                manager.getIRIMappers().add(new org.semanticweb.owlapi.util.SimpleIRIMapper(
                        IRI.create(m.getKey()), IRI.create(m.getValue().toUri())));
            }
            if (allowLocalCatalog) {
                final Path importRoot = confinedImportRoot;
                manager.getIRIMappers().add(iri -> {
                    String text = iri.toString();
                    if (localMappings.containsKey(text)) {
                        return null;
                    }
                    // Fail closed for EVERY scheme (file:///elsewhere would load a local file outside the
                    // operand folder; jar:http://...!/x would make the JVM issue the request itself): only a
                    // file: import confined to the operand's folder is followed.
                    if (io.github.hakjuoh.protege_mcp.core.workspace.OfflineImportGuard
                            .isConfinedLocalFile(text, importRoot)) {
                        return null;
                    }
                    return placeholderIri;
                });
            } else {
                manager.getIRIMappers().add(importIri -> placeholderIri);
            }
            OWLOntologyLoaderConfiguration config = new OWLOntologyLoaderConfiguration()
                    .setMissingImportHandlingStrategy(MissingImportHandlingStrategy.SILENT)
                    .setFollowRedirects(false);
            org.semanticweb.owlapi.io.OWLOntologyDocumentSource source =
                    operand.verifiedBytes() != null
                            ? new org.semanticweb.owlapi.io.StreamDocumentSource(
                                    new java.io.ByteArrayInputStream(operand.verifiedBytes()),
                                    IRI.create(path.toUri()))
                            : new FileDocumentSource(path.toFile());
            OWLOntology ontology = manager.loadOntologyFromOntologyDocument(source, config);
            if (!allowLocalCatalog) {
                ontology.getImportsDeclarations().stream()
                        .map(declaration -> declaration.getIRI().toString())
                        .sorted()
                        .forEach(unresolvedOut::add);
            } else {
                for (var decl : ontology.getImportsDeclarations()) {
                    String declIri = decl.getIRI().toString();
                    OWLOntology imp = manager.getImportedOntology(decl);
                    if (imp == null || placeholderIri.equals(manager.getOntologyDocumentIRI(imp))) {
                        if (imp != null && manager.contains(imp)) {
                            manager.removeOntology(imp);
                        }
                        if (!unresolvedOut.contains(declIri)) {
                            unresolvedOut.add(declIri);
                        }
                    }
                }
                java.util.Collections.sort(unresolvedOut);
            }
            return ontology;
        } finally {
            try {
                Files.deleteIfExists(placeholder);
            } catch (IOException bestEffortTempCleanup) {
                // Best-effort temp cleanup.
            }
        }
    }

}
