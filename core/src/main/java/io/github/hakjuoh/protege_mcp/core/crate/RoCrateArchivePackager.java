package io.github.hakjuoh.protege_mcp.core.crate;

import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.Channels;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateDocument;

/**
 * Deterministic, project-confined RO-Crate archive packager supporting standard
 * RO-Crate ZIP ({@code zip}) and RFC 8493 BagIt RO-Crate ZIP ({@code bagit-zip}).
 *
 * <p>Every packaged file is read via {@link LinkOption#NOFOLLOW_LINKS} under the
 * project root, entries are emitted in sorted lexicographical order with a fixed
 * epoch timestamp for reproducible digests, and output is staged as a temporary
 * sibling and atomically moved into place.
 */
public final class RoCrateArchivePackager {

    public static final String FORMAT_ZIP = "zip";
    public static final String FORMAT_BAGIT_ZIP = "bagit-zip";
    private static final long FIXED_ENTRY_TIME_MILLIS = 0L;
    private static final int BUFFER_SIZE = 65_536;

    private RoCrateArchivePackager() {
    }

    /** Metadata describing a written RO-Crate archive. */
    public record ArchiveResult(
            Path path,
            String format,
            long bytes,
            String sha256,
            int entryCount,
            List<String> entries) {

        public Map<String, Object> toMap() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("path", path.toString());
            out.put("format", format);
            out.put("bytes", bytes);
            out.put("sha256", sha256);
            out.put("entry_count", entryCount);
            out.put("entries", entries);
            return out;
        }
    }

    /** Normalize and validate an archive format string ({@code zip} or {@code bagit-zip}). */
    public static String normalizeFormat(String format) {
        if (format == null || format.isBlank()) {
            return FORMAT_ZIP;
        }
        String trimmed = format.trim();
        if (FORMAT_ZIP.equals(trimmed) || FORMAT_BAGIT_ZIP.equals(trimmed)) {
            return trimmed;
        }
        throw new IllegalArgumentException("archive_format must be 'zip' or 'bagit-zip' (got '"
                + format + "')");
    }

    /**
     * Resolve an archive destination path strictly inside {@code projectRoot} (relative path,
     * no {@code ..} traversal, not a symlink or directory).
     */
    public static Path resolveArchivePath(Path projectRoot, String relativeArchivePath)
            throws IOException {
        if (projectRoot == null) {
            throw new IOException("cannot package archive without a project root");
        }
        if (relativeArchivePath == null || relativeArchivePath.isBlank()
                || relativeArchivePath.contains("\\")
                || relativeArchivePath.matches("^[A-Za-z][A-Za-z0-9+.-]*:.*")) {
            throw new IOException("archive_path must be a project-relative path: "
                    + relativeArchivePath);
        }
        Path rel = Path.of(relativeArchivePath);
        if (rel.isAbsolute() || rel.getNameCount() < 1 || !rel.normalize().equals(rel)) {
            throw new IOException("archive_path must be normalized and relative: "
                    + relativeArchivePath);
        }
        for (Path segment : rel) {
            if ("..".equals(segment.toString())) {
                throw new IOException("archive_path must not traverse parent directories: "
                        + relativeArchivePath);
            }
        }
        Path rootReal = projectRoot.toAbsolutePath().normalize();
        Path target = rootReal.resolve(rel).normalize();
        if (!target.startsWith(rootReal) || target.equals(rootReal)) {
            throw new IOException("archive_path escapes the project root: " + relativeArchivePath);
        }
        if (Files.isSymbolicLink(target) || Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("archive_path must not be a symlink or directory: "
                    + relativeArchivePath);
        }
        return target;
    }

    /**
     * Package a validated {@link ProjectCrateService.Generation} together with every local
     * {@code File} Data Entity referenced in its {@code @graph} into {@code archiveTarget}.
     */
    public static ArchiveResult writeArchive(
            ProjectCrateService.Generation generation,
            Path projectRoot,
            Path archiveTarget,
            String format) throws IOException {
        if (generation == null || projectRoot == null || archiveTarget == null) {
            throw new IllegalArgumentException("generation, projectRoot, and archiveTarget are required");
        }
        if (!generation.validation().valid()) {
            throw new IOException("refusing to package an invalid crate: "
                    + generation.validation().issues());
        }
        String normalizedFormat = normalizeFormat(format);
        Path rootNormalized = projectRoot.toAbsolutePath().normalize();
        Path targetNormalized = archiveTarget.toAbsolutePath().normalize();
        if (!targetNormalized.startsWith(rootNormalized) || targetNormalized.equals(rootNormalized)) {
            throw new IOException("archive target escapes the project root: " + archiveTarget);
        }
        if (Files.isSymbolicLink(targetNormalized)
                || Files.isDirectory(targetNormalized, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("archive target must not be a symlink or directory: "
                    + archiveTarget);
        }
        Path parent = targetNormalized.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }

        // Collect deterministic payload entries: crate metadata, preview HTML, and all local Files.
        TreeMap<String, PayloadSource> payload = new TreeMap<>();
        ProjectCrateGenerator.GeneratedCrate crate = generation.crate();
        payload.put(crate.version().metadataFile(),
                PayloadSource.ofBytes(crate.metadataJson().getBytes(StandardCharsets.UTF_8)));
        payload.put(ProjectCrateGenerator.PREVIEW_FILE,
                PayloadSource.ofBytes(crate.previewHtml().getBytes(StandardCharsets.UTF_8)));

        for (ProjectCrateGenerator.AttachedFile file : crate.attachedFiles()) {
            String relPath = file.path();
            if (relPath == null || relPath.isBlank() || relPath.contains("\\")
                    || relPath.startsWith("/") || relPath.startsWith("#")) {
                continue;
            }
            Path resolved = rootNormalized.resolve(relPath).normalize();
            if (!resolved.startsWith(rootNormalized)
                    || !Files.isRegularFile(resolved, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("packaged crate file missing or unsafe: " + relPath);
            }
            if (resolved.equals(targetNormalized)) {
                throw new IOException("archive_path must not collide with a packaged crate file: "
                        + relPath);
            }
            payload.putIfAbsent(relPath, PayloadSource.ofFile(resolved));
        }

        Path temp = Files.createTempFile(parent != null ? parent : rootNormalized,
                ".ro-crate-archive-", ".zip.tmp");
        List<String> writtenEntries = new ArrayList<>();
        try {
            if (FORMAT_BAGIT_ZIP.equals(normalizedFormat)) {
                writeBagItZip(temp, payload, crate, writtenEntries);
            } else {
                writePlainZip(temp, payload, writtenEntries);
            }
            try {
                Files.move(temp, targetNormalized, StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicUnsupported) {
                Files.move(temp, targetNormalized, StandardCopyOption.REPLACE_EXISTING);
            }
            temp = null;
            FileDigest archiveDigest = FileDigest.compute(targetNormalized);
            return new ArchiveResult(targetNormalized, normalizedFormat, archiveDigest.bytes(),
                    archiveDigest.sha256(), writtenEntries.size(), List.copyOf(writtenEntries));
        } finally {
            if (temp != null) {
                Files.deleteIfExists(temp);
            }
        }
    }

    private static void writePlainZip(Path target, TreeMap<String, PayloadSource> payload,
            List<String> writtenEntries) throws IOException {
        try (ZipOutputStream zos = new ZipOutputStream(
                Files.newOutputStream(target, StandardOpenOption.WRITE,
                        StandardOpenOption.TRUNCATE_EXISTING))) {
            for (Map.Entry<String, PayloadSource> entry : payload.entrySet()) {
                writeEntry(zos, entry.getKey(), entry.getValue());
                writtenEntries.add(entry.getKey());
            }
        }
    }

    private static void writeBagItZip(Path target, TreeMap<String, PayloadSource> payload,
            ProjectCrateGenerator.GeneratedCrate crate, List<String> writtenEntries)
            throws IOException {
        StringBuilder manifestSha256 = new StringBuilder();
        long totalPayloadBytes = 0L;
        int payloadCount = 0;

        TreeMap<String, PayloadSource> bagEntries = new TreeMap<>();
        for (Map.Entry<String, PayloadSource> entry : payload.entrySet()) {
            String bagPath = "data/" + entry.getKey();
            FileDigest digest = entry.getValue().digest();
            totalPayloadBytes += digest.bytes();
            payloadCount++;
            manifestSha256.append(stripSha256Prefix(digest.sha256()))
                    .append("  ").append(bagPath).append('\n');
            bagEntries.put(bagPath, entry.getValue());
        }

        byte[] bagitTxt = ("BagIt-Version: 1.0\nTag-File-Character-Encoding: UTF-8\n")
                .getBytes(StandardCharsets.UTF_8);
        String bagDate = Instant.now().toString().substring(0, 10);
        Object graphObj = crate.metadata().get("@graph");
        if (graphObj instanceof List<?> graph) {
            for (Object item : graph) {
                if (item instanceof Map<?, ?> map && "./".equals(map.get("@id"))
                        && map.get("datePublished") instanceof String dp && !dp.isBlank()) {
                    bagDate = dp.length() >= 10 ? dp.substring(0, 10) : dp;
                    break;
                }
            }
        }
        byte[] bagInfoTxt = ("Bag-Software-Agent: protege-mcp\n"
                + "Bagging-Date: " + bagDate + "\n"
                + "Payload-Oxum: " + totalPayloadBytes + "." + payloadCount + "\n"
                + "RO-Crate-Profile: " + crate.profile().profileIri() + "\n")
                .getBytes(StandardCharsets.UTF_8);
        writeBagItEntries(target, bagEntries, bagitTxt, bagInfoTxt, manifestSha256.toString(),
                writtenEntries);
    }

    /** Inspection result from reading an existing RO-Crate ZIP or BagIt-ZIP archive. */
    public record ArchiveInspection(
            String sourceType,
            String metadataEntry,
            byte[] metadataBytes,
            Set<String> payloadEntries,
            Boolean bagitVerified,
            List<String> bagitIssues) {

        public ArchiveInspection(String sourceType, String metadataEntry, byte[] metadataBytes,
                Set<String> payloadEntries) {
            this(sourceType, metadataEntry, metadataBytes, payloadEntries, null, List.of());
        }
    }

    /**
     * Safely inspect a {@code .zip} / {@code .crate.zip} or RFC 8493 BagIt RO-Crate archive
     * without extracting files to disk. Detects {@code ro-crate-metadata.json} (or {@code .jsonld})
     * either at archive root or under {@code data/} (BagIt), and verifies RFC 8493 SHA-256
     * payload and tag manifests for BagIt archives.
     */
    public static ArchiveInspection readArchive(Path archivePath) throws IOException {
        if (archivePath == null) {
            throw new IllegalArgumentException("archivePath must not be null");
        }
        Path normalized = archivePath.toAbsolutePath().normalize();
        if (Files.isSymbolicLink(normalized)
                || !Files.isRegularFile(normalized, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("RO-Crate archive is missing or unsafe: " + archivePath);
        }
        try (ZipFile zf = new ZipFile(normalized.toFile(), StandardCharsets.UTF_8)) {
            List<String> allEntries = new ArrayList<>();
            boolean hasBagIt = false;
            var entries = zf.entries();
            while (entries.hasMoreElements()) {
                ZipEntry ze = entries.nextElement();
                String name = ze.getName();
                if (name.contains("..") || name.startsWith("/") || name.contains("\\")) {
                    throw new IOException("unsafe archive entry path: " + name);
                }
                if ("bagit.txt".equals(name)) {
                    hasBagIt = true;
                }
                allEntries.add(name);
            }
            String chosenMeta = findMetadataEntry(allEntries, hasBagIt);
            if (chosenMeta == null) {
                throw new IOException("archive does not contain ro-crate-metadata.json or "
                        + "ro-crate-metadata.jsonld: " + archivePath);
            }
            ZipEntry metaEntry = zf.getEntry(chosenMeta);
            if (metaEntry.getSize() > RoCrateDocument.MAX_BYTES) {
                throw new IOException("archive metadata entry exceeds maximum size");
            }
            byte[] metaBytes;
            try (InputStream in = zf.getInputStream(metaEntry)) {
                metaBytes = in.readNBytes((int) RoCrateDocument.MAX_BYTES + 1);
            }
            if (metaBytes.length > RoCrateDocument.MAX_BYTES) {
                throw new IOException("archive metadata entry exceeds maximum size");
            }
            String prefix = chosenMeta.contains("/")
                    ? chosenMeta.substring(0, chosenMeta.lastIndexOf('/') + 1) : "";
            Set<String> payload = new LinkedHashSet<>();
            for (String entryName : allEntries) {
                if (!prefix.isEmpty()) {
                    if (entryName.startsWith(prefix) && entryName.length() > prefix.length()) {
                        payload.add(entryName.substring(prefix.length()));
                    }
                } else {
                    payload.add(entryName);
                }
            }
            String sourceType = hasBagIt ? "bagit_zip" : "zip";
            Boolean bagitVerified = null;
            List<String> bagitIssues = List.of();
            if (hasBagIt) {
                bagitIssues = verifyBagItManifests(zf, allEntries);
                bagitVerified = bagitIssues.isEmpty();
            }
            return new ArchiveInspection(sourceType, chosenMeta, metaBytes, Set.copyOf(payload),
                    bagitVerified, List.copyOf(bagitIssues));
        }
    }

    private static List<String> verifyBagItManifests(ZipFile zf, List<String> allEntries)
            throws IOException {
        List<String> issues = new ArrayList<>();
        verifyManifestFile(zf, "manifest-sha256.txt", true, issues);
        if (allEntries.contains("tagmanifest-sha256.txt")) {
            verifyManifestFile(zf, "tagmanifest-sha256.txt", false, issues);
        }
        return issues;
    }

    private static void verifyManifestFile(ZipFile zf, String manifestName, boolean required,
            List<String> issues) throws IOException {
        ZipEntry manifestEntry = zf.getEntry(manifestName);
        if (manifestEntry == null) {
            if (required) {
                issues.add("missing required BagIt manifest: " + manifestName);
            }
            return;
        }
        String text;
        try (InputStream in = zf.getInputStream(manifestEntry)) {
            text = new String(in.readNBytes((int) RoCrateDocument.MAX_BYTES), StandardCharsets.UTF_8);
        }
        for (String rawLine : text.split("\\r?\\n")) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                continue;
            }
            int sp = line.indexOf(' ');
            if (sp <= 0) {
                issues.add("malformed line in " + manifestName);
                continue;
            }
            String expectedHex = line.substring(0, sp).trim();
            String entryPath = line.substring(sp).trim();
            ZipEntry target = zf.getEntry(entryPath);
            if (target == null) {
                issues.add(manifestName + " references missing entry: " + entryPath);
                continue;
            }
            try (InputStream in = zf.getInputStream(target)) {
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                byte[] buf = new byte[BUFFER_SIZE];
                int read;
                while ((read = in.read(buf)) != -1) {
                    md.update(buf, 0, read);
                }
                String actualHex = toHex(md.digest());
                if (!actualHex.equalsIgnoreCase(expectedHex)) {
                    issues.add("BagIt SHA-256 mismatch for " + entryPath + " in " + manifestName);
                }
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException("SHA-256 unavailable", e);
            }
        }
    }

    private static String toHex(byte[] bytes) {
        StringBuilder hex = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            hex.append(Character.forDigit((b >> 4) & 0xF, 16));
            hex.append(Character.forDigit(b & 0xF, 16));
        }
        return hex.toString();
    }

    private static String findMetadataEntry(List<String> entries, boolean hasBagIt) {
        if (hasBagIt) {
            if (entries.contains("data/ro-crate-metadata.json")) return "data/ro-crate-metadata.json";
            if (entries.contains("data/ro-crate-metadata.jsonld")) return "data/ro-crate-metadata.jsonld";
        }
        if (entries.contains("ro-crate-metadata.json")) return "ro-crate-metadata.json";
        if (entries.contains("ro-crate-metadata.jsonld")) return "ro-crate-metadata.jsonld";
        List<String> matches = new ArrayList<>();
        for (String name : entries) {
            if (name.endsWith("/ro-crate-metadata.json")
                    || name.endsWith("/ro-crate-metadata.jsonld")) {
                matches.add(name);
            }
        }
        matches.sort(java.util.Comparator.comparingInt(String::length));
        return matches.isEmpty() ? null : matches.get(0);
    }

    /**
     * Package any {@link RoCrateDocument} together with every local {@code File} and nested local
     * directory {@code Dataset} referenced in {@code @graph}, gracefully skipping remote URI
     * entities and contextual {@code #fragment} entities.
     */
    public static ArchiveResult writeArchive(RoCrateDocument document, String previewHtml,
            Path crateRoot, Path archiveTarget, String format) throws IOException {
        if (document == null || crateRoot == null || archiveTarget == null) {
            throw new IllegalArgumentException("document, crateRoot, and archiveTarget are required");
        }
        String normalizedFormat = normalizeFormat(format);
        Path rootNormalized = crateRoot.toAbsolutePath().normalize();
        Path targetNormalized = archiveTarget.toAbsolutePath().normalize();
        if (!targetNormalized.startsWith(rootNormalized) || targetNormalized.equals(rootNormalized)) {
            throw new IOException("archive target escapes the crate root: " + archiveTarget);
        }
        if (Files.isSymbolicLink(targetNormalized)
                || Files.isDirectory(targetNormalized, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("archive target must not be a symlink or directory: "
                    + archiveTarget);
        }
        Path parent = targetNormalized.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }

        TreeMap<String, PayloadSource> payload = new TreeMap<>();
        payload.put(document.version().metadataFile(),
                PayloadSource.ofBytes(document.toJson().getBytes(StandardCharsets.UTF_8)));
        if (previewHtml != null) {
            payload.put(ProjectCrateGenerator.PREVIEW_FILE,
                    PayloadSource.ofBytes(previewHtml.getBytes(StandardCharsets.UTF_8)));
        }

        for (Map.Entry<String, Map<String, Object>> entry : document.entities().entrySet()) {
            String id = entry.getKey();
            if (id.equals(document.descriptorId()) || id.equals(document.rootId())) {
                continue;
            }
            if (!RoCrateDocument.isLocalRelativeDataId(id)) {
                continue;
            }
            List<String> types = RoCrateDocument.typesOf(entry.getValue());
            boolean isFile = types.contains("File");
            boolean isDataset = types.contains("Dataset");
            if (!isFile && !isDataset) {
                continue;
            }
            String rel = RoCrateValidator.normalizeLocalRelativePath(id);
            if (rel == null) {
                throw new IOException("unsafe local data entity path: " + id);
            }
            String cleanRel = rel.endsWith("/") ? rel.substring(0, rel.length() - 1) : rel;
            Path resolved = rootNormalized.resolve(cleanRel).normalize();
            if (!resolved.startsWith(rootNormalized)) {
                throw new IOException("data entity escapes crate root: " + id);
            }
            if (resolved.equals(targetNormalized)) {
                throw new IOException("archive_path must not collide with a packaged crate file: "
                        + id);
            }
            if (Files.isDirectory(resolved, LinkOption.NOFOLLOW_LINKS)) {
                try (Stream<Path> walk = Files.walk(resolved)) {
                    for (Path child : walk.sorted().toList()) {
                        if (Files.isRegularFile(child, LinkOption.NOFOLLOW_LINKS)
                                && !child.equals(targetNormalized)) {
                            String childRel = rootNormalized.relativize(child)
                                    .toString().replace('\\', '/');
                            payload.putIfAbsent(childRel, PayloadSource.ofFile(child));
                        }
                    }
                }
            } else if (Files.isRegularFile(resolved, LinkOption.NOFOLLOW_LINKS)) {
                payload.putIfAbsent(cleanRel, PayloadSource.ofFile(resolved));
            } else {
                throw new IOException("packaged crate file missing or unsafe: " + id);
            }
        }

        Path temp = Files.createTempFile(parent != null ? parent : rootNormalized,
                ".ro-crate-archive-", ".zip.tmp");
        List<String> writtenEntries = new ArrayList<>();
        try {
            if (FORMAT_BAGIT_ZIP.equals(normalizedFormat)) {
                writeDocumentBagItZip(temp, payload, document, writtenEntries);
            } else {
                writePlainZip(temp, payload, writtenEntries);
            }
            try {
                Files.move(temp, targetNormalized, StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicUnsupported) {
                Files.move(temp, targetNormalized, StandardCopyOption.REPLACE_EXISTING);
            }
            temp = null;
            FileDigest archiveDigest = FileDigest.compute(targetNormalized);
            return new ArchiveResult(targetNormalized, normalizedFormat, archiveDigest.bytes(),
                    archiveDigest.sha256(), writtenEntries.size(), List.copyOf(writtenEntries));
        } finally {
            if (temp != null) {
                Files.deleteIfExists(temp);
            }
        }
    }

    private static void writeDocumentBagItZip(Path target, TreeMap<String, PayloadSource> payload,
            RoCrateDocument document, List<String> writtenEntries) throws IOException {
        StringBuilder manifestSha256 = new StringBuilder();
        long totalPayloadBytes = 0L;
        int payloadCount = 0;

        TreeMap<String, PayloadSource> bagEntries = new TreeMap<>();
        for (Map.Entry<String, PayloadSource> entry : payload.entrySet()) {
            String bagPath = "data/" + entry.getKey();
            FileDigest digest = entry.getValue().digest();
            totalPayloadBytes += digest.bytes();
            payloadCount++;
            manifestSha256.append(stripSha256Prefix(digest.sha256()))
                    .append("  ").append(bagPath).append('\n');
            bagEntries.put(bagPath, entry.getValue());
        }

        byte[] bagitTxt = ("BagIt-Version: 1.0\nTag-File-Character-Encoding: UTF-8\n")
                .getBytes(StandardCharsets.UTF_8);
        String bagDate = Instant.now().toString().substring(0, 10);
        Map<String, Object> root = document.root();
        if (root != null && root.get("datePublished") instanceof String dp && !dp.isBlank()) {
            bagDate = dp.length() >= 10 ? dp.substring(0, 10) : dp;
        }
        StringBuilder bagInfo = new StringBuilder();
        bagInfo.append("Bag-Software-Agent: protege-mcp\n")
                .append("Bagging-Date: ").append(bagDate).append('\n')
                .append("Payload-Oxum: ").append(totalPayloadBytes).append('.').append(payloadCount).append('\n');
        for (String profileIri : document.declaredProfiles()) {
            bagInfo.append("RO-Crate-Profile: ").append(profileIri).append('\n');
        }
        writeBagItEntries(target, bagEntries, bagitTxt,
                bagInfo.toString().getBytes(StandardCharsets.UTF_8),
                manifestSha256.toString(), writtenEntries);
    }

    private static void writeBagItEntries(Path target, TreeMap<String, PayloadSource> bagEntries,
            byte[] bagitTxt, byte[] bagInfoTxt, String manifestSha256,
            List<String> writtenEntries) throws IOException {
        byte[] manifestBytes = manifestSha256.getBytes(StandardCharsets.UTF_8);

        TreeMap<String, byte[]> tagFiles = new TreeMap<>();
        tagFiles.put("bagit.txt", bagitTxt);
        tagFiles.put("bag-info.txt", bagInfoTxt);
        tagFiles.put("manifest-sha256.txt", manifestBytes);

        StringBuilder tagManifest = new StringBuilder();
        for (Map.Entry<String, byte[]> tag : tagFiles.entrySet()) {
            tagManifest.append(sha256Hex(tag.getValue()))
                    .append("  ").append(tag.getKey()).append('\n');
            bagEntries.put(tag.getKey(), PayloadSource.ofBytes(tag.getValue()));
        }
        bagEntries.put("tagmanifest-sha256.txt",
                PayloadSource.ofBytes(tagManifest.toString().getBytes(StandardCharsets.UTF_8)));

        try (ZipOutputStream zos = new ZipOutputStream(
                Files.newOutputStream(target, StandardOpenOption.WRITE,
                        StandardOpenOption.TRUNCATE_EXISTING))) {
            for (Map.Entry<String, PayloadSource> entry : bagEntries.entrySet()) {
                writeEntry(zos, entry.getKey(), entry.getValue());
                writtenEntries.add(entry.getKey());
            }
        }
    }

    private static void writeEntry(ZipOutputStream zos, String name, PayloadSource source)
            throws IOException {
        ZipEntry ze = new ZipEntry(name);
        ze.setTime(FIXED_ENTRY_TIME_MILLIS);
        zos.putNextEntry(ze);
        source.copyTo(zos);
        zos.closeEntry();
    }

    private static String stripSha256Prefix(String digest) {
        return digest.startsWith("sha256:") ? digest.substring(7) : digest;
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private sealed interface PayloadSource {
        FileDigest digest() throws IOException;

        void copyTo(ZipOutputStream out) throws IOException;

        static PayloadSource ofBytes(byte[] bytes) {
            return new BytePayload(bytes);
        }

        static PayloadSource ofFile(Path path) {
            return new FilePayload(path);
        }
    }

    private record BytePayload(byte[] bytes) implements PayloadSource {
        @Override
        public FileDigest digest() {
            return FileDigest.ofBytes(bytes);
        }

        @Override
        public void copyTo(ZipOutputStream out) throws IOException {
            out.write(bytes);
        }
    }

    private record FilePayload(Path path) implements PayloadSource {
        private static final Set<OpenOption> READ_NOFOLLOW =
                Set.of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);

        @Override
        public FileDigest digest() throws IOException {
            return FileDigest.compute(path);
        }

        @Override
        public void copyTo(ZipOutputStream out) throws IOException {
            try (SeekableByteChannel channel = Files.newByteChannel(path, READ_NOFOLLOW);
                    InputStream in = Channels.newInputStream(channel)) {
                byte[] buffer = new byte[BUFFER_SIZE];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
            }
        }
    }
}
