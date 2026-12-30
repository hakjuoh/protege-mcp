package io.github.hakjuoh.protege_mcp.core.headless;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;

import org.semanticweb.owlapi.formats.PrefixDocumentFormat;
import org.semanticweb.owlapi.formats.TurtleDocumentFormat;
import org.semanticweb.owlapi.model.OWLDocumentFormat;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.OWLOntologyStorageException;

import io.github.hakjuoh.protege_mcp.core.owl.FormatCompatibility;
import io.github.hakjuoh.protege_mcp.core.owl.OntologySerializationFormat;
import io.github.hakjuoh.protege_mcp.core.owl.VerifiedOntologyRoundTrip;
import io.github.hakjuoh.protege_mcp.core.release.ArtifactStore;
import io.github.hakjuoh.protege_mcp.core.workspace.ConfinedPaths;

/**
 * Project-confined, symlink-safe ontology serializer and atomic file writer shared by headless
 * {@code save_ontology} and standalone CLI {@code template apply}.
 */
public final class HeadlessOntologySaver {

    private HeadlessOntologySaver() {
    }

    public record Options(
            OntologySerializationFormat explicitFormat,
            boolean verifyRoundTrip,
            boolean atomic,
            boolean backup,
            String onLossy) {

        public Options {
            onLossy = (onLossy == null || onLossy.isBlank()) ? "warn" : onLossy.trim().toLowerCase();
            if (!"warn".equals(onLossy) && !"fail".equals(onLossy)) {
                throw new IllegalArgumentException("'on_lossy' must be 'warn' or 'fail'.");
            }
            if (atomic || backup) {
                verifyRoundTrip = true;
            }
        }

        public static Options verifiedAtomic(boolean backup) {
            return new Options(null, true, true, backup, "fail");
        }
    }

    public record SaveOutcome(
            Path path,
            String format,
            long bytes,
            String sha256,
            boolean verifiedRoundTrip,
            String roundTripClass,
            Path backupPath,
            Map<String, Object> lossyWarning,
            Map<String, Object> oboCompatibility) {

        public Map<String, Object> toMap() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("saved", true);
            out.put("path", path.toString());
            out.put("format", format);
            out.put("bytes", bytes);
            out.put("sha256", sha256);
            out.put("verified_round_trip", verifiedRoundTrip);
            if (roundTripClass != null) {
                out.put("round_trip_class", roundTripClass);
            }
            if (backupPath != null) {
                out.put("backup_path", backupPath.toString());
            }
            if (lossyWarning != null) {
                out.put("lossy_format_warning", lossyWarning);
            }
            if (oboCompatibility != null) {
                out.put("obo_compatibility", oboCompatibility);
            }
            return out;
        }
    }

    public static final class LossyFormatException extends IOException {
        private static final long serialVersionUID = 1L;
        private final Map<String, Object> details;

        LossyFormatException(String message, Map<String, Object> details) {
            super(message);
            this.details = details;
        }

        public Map<String, Object> details() {
            return details;
        }
    }

    /**
     * Resolve a writable file destination strictly inside canonical {@code projectRoot},
     * rejecting symlinks anywhere along the path and creating missing subdirectories safely.
     */
    public static Path resolveConfinedDestination(Path projectRoot, String rawPath)
            throws IOException {
        if (projectRoot == null) {
            throw new IOException("Project root is required to save an ontology.");
        }
        if (rawPath == null || rawPath.isBlank()) {
            throw new IOException("Save path must not be blank.");
        }
        Path rootReal = projectRoot.toRealPath();
        Path raw = Path.of(rawPath.trim());
        Path candidate = raw.isAbsolute() ? raw.normalize() : rootReal.resolve(raw).normalize();
        if (!candidate.startsWith(rootReal) || candidate.equals(rootReal)) {
            throw new IOException("Save target escapes canonical project_root: " + rawPath);
        }
        if (Files.isSymbolicLink(candidate)) {
            throw new IOException("Save target must not be a symbolic link: " + rawPath);
        }
        if (Files.isDirectory(candidate, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Save target must be a file, not a directory: " + rawPath);
        }
        Path parent = candidate.getParent();
        if (parent == null) {
            throw new IOException("Save target has no parent directory: " + rawPath);
        }
        Path ancestor = ConfinedPaths.nearestExistingAncestor(parent);
        if (ancestor == null || Files.isSymbolicLink(ancestor)) {
            throw new IOException("Save target has an unsafe parent directory: " + rawPath);
        }
        Path realAncestor = ancestor.toRealPath();
        if (!realAncestor.startsWith(rootReal)) {
            throw new IOException("Save target parent escapes canonical project_root: " + rawPath);
        }
        if (!Files.exists(parent, LinkOption.NOFOLLOW_LINKS)) {
            Files.createDirectories(parent);
        }
        if (Files.isSymbolicLink(parent)) {
            throw new IOException("Save target parent is a symbolic link: " + rawPath);
        }
        Path realParent = parent.toRealPath();
        if (!realParent.startsWith(rootReal)) {
            throw new IOException("Save target parent escapes canonical project_root: " + rawPath);
        }
        Path resolved = realParent.resolve(candidate.getFileName());
        if (Files.isSymbolicLink(resolved) || Files.isDirectory(resolved, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Save target must be a regular file: " + rawPath);
        }
        return resolved;
    }

    /**
     * Serialize and write {@code ontology} to {@code targetPath} (which must already be confined
     * under {@code projectRoot}), honoring format inference, lossy-format policy, optional
     * round-trip verification, optional backup, and atomic replacement.
     */
    public static SaveOutcome save(
            OWLOntologyManager manager,
            OWLOntology ontology,
            Path projectRoot,
            Path targetPath,
            Options options) throws IOException {
        if (manager == null || ontology == null || projectRoot == null || targetPath == null) {
            throw new IllegalArgumentException("manager, ontology, projectRoot, and targetPath are required");
        }
        Options opts = options == null ? new Options(null, false, false, false, "warn") : options;
        Path confined = resolveConfinedDestination(projectRoot, targetPath.toString());

        OWLDocumentFormat currentFormat = manager.getOntologyFormat(ontology);
        OntologySerializationFormat inferred = opts.explicitFormat() != null
                ? opts.explicitFormat()
                : OntologySerializationFormat.fromPathExtension(confined.getFileName().toString());
        OWLDocumentFormat targetFormat;
        String formatName;
        if (inferred != null) {
            targetFormat = inferred.createFormat();
            formatName = inferred.wireName();
        } else if (currentFormat != null) {
            targetFormat = cloneFormatPreservingType(currentFormat);
            formatName = currentFormat.getKey() != null ? currentFormat.getKey() : "turtle";
        } else {
            targetFormat = new TurtleDocumentFormat();
            formatName = OntologySerializationFormat.TURTLE.wireName();
        }
        copyPrefixes(currentFormat, targetFormat);

        boolean isWriteOnly = FormatCompatibility.isWriteOnlyFormat(targetFormat);
        if (opts.verifyRoundTrip() && isWriteOnly) {
            throw new IllegalArgumentException(
                    "Format '" + formatName + "' is write-only and does not support"
                            + " verify_round_trip, atomic, or backup saves.");
        }

        Map<String, Object> oboReport = FormatCompatibility.isOboFormat(targetFormat)
                ? FormatCompatibility.oboCompatibility(ontology).toJson()
                : null;
        FormatCompatibility.LossyWarning lossy = FormatCompatibility.detectLoss(ontology, targetFormat);
        Map<String, Object> lossyJson = lossy == null ? null : lossy.toJson();
        if (lossy != null && "fail".equals(opts.onLossy())) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("error_code", "lossy_format_refused");
            details.put("effects_prevented", true);
            details.put("format", formatName);
            details.put("lossy_format_warning", lossyJson);
            if (oboReport != null) {
                details.put("obo_compatibility", oboReport);
            }
            throw new LossyFormatException(
                    "Refusing to save ontology in lossy format '" + formatName + "': "
                            + String.join("; ", lossy.reasons()),
                    details);
        }

        byte[] bytes;
        String sha256;
        String roundTripClass = null;
        if (opts.verifyRoundTrip()) {
            VerifiedOntologyRoundTrip.Result verified =
                    VerifiedOntologyRoundTrip.serialize(ontology, targetFormat);
            bytes = verified.content();
            sha256 = verified.sha256();
            roundTripClass = verified.roundTripClass();
        } else {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try {
                manager.saveOntology(ontology, targetFormat, out);
            } catch (OWLOntologyStorageException e) {
                throw new IOException("Failed to serialize ontology: " + e.getMessage(), e);
            }
            bytes = out.toByteArray();
            sha256 = ArtifactStore.sha256(bytes);
        }

        Path backupPath = null;
        if (opts.backup() && Files.isRegularFile(confined, LinkOption.NOFOLLOW_LINKS)) {
            Path bakCandidate = resolveConfinedDestination(
                    projectRoot, confined.getParent().resolve(confined.getFileName() + ".bak").toString());
            Files.copy(confined, bakCandidate, StandardCopyOption.REPLACE_EXISTING,
                    LinkOption.NOFOLLOW_LINKS);
            backupPath = bakCandidate;
        }

        Path temp = Files.createTempFile(confined.getParent(), ".protege-mcp-save-", ".tmp");
        try {
            Files.write(temp, bytes);
            try {
                Files.move(temp, confined, StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException nonAtomic) {
                if (opts.atomic()) {
                    throw new IOException("Filesystem does not support atomic move for " + confined,
                            nonAtomic);
                }
                Files.move(temp, confined, StandardCopyOption.REPLACE_EXISTING);
            }
            temp = null;
        } finally {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException ignored) {
                }
            }
        }

        if (!isWriteOnly) {
            manager.setOntologyFormat(ontology, targetFormat);
        }
        return new SaveOutcome(confined, formatName, bytes.length, sha256,
                opts.verifyRoundTrip(), roundTripClass, backupPath, lossyJson, oboReport);
    }

    private static void copyPrefixes(OWLDocumentFormat from, OWLDocumentFormat to) {
        if (from instanceof PrefixDocumentFormat src && to instanceof PrefixDocumentFormat dst) {
            dst.copyPrefixesFrom(src);
        }
    }

    private static OWLDocumentFormat cloneFormatPreservingType(OWLDocumentFormat current) {
        try {
            return current.getClass().getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException fallback) {
            return new TurtleDocumentFormat();
        }
    }
}
