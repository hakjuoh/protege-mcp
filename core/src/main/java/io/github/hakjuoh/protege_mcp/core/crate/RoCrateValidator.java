package io.github.hakjuoh.protege_mcp.core.crate;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.Year;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.apache.jena.rdf.model.Model;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;

import io.github.hakjuoh.protege_mcp.core.qc.ShaclValidationService;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateDocument;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateOntologyExtension;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateVersion;

/**
 * General-purpose, offline, ontology-agnostic validator for RO-Crate 1.0–1.3 documents.
 *
 * <p>Validates in clean, composable layers without hardcoding domain-specific profile rules:
 * <ol>
 *   <li>Base RO-Crate specification rules (context, descriptor, root Dataset, unique entity IDs,
 *       type declarations, ISO-8601 dates, reference integrity, SHOULD-level warnings such as
 *       missing license).</li>
 *   <li>Optional filesystem/archive integrity (verifying local File and nested Dataset directory
 *       existence and SHA-256 digests while gracefully skipping remote URI entities).</li>
 *   <li>Optional offline SHACL profile validation over the expanded RDF graph (supporting any
 *       community profile such as WRROC, DataPLANT ARC, Five Safes, OME, LDaCA, or custom).</li>
 * </ol>
 */
public final class RoCrateValidator {

    private static final Pattern ISO_8601_DATE = Pattern.compile(
            "^\\d{4}(-\\d{2}(-\\d{2}(T\\d{2}:\\d{2}(:\\d{2}(\\.\\d+)?)?(Z|[+-]\\d{2}:\\d{2})?)?)?)?$");
    private static final long DEFAULT_SHACL_TIMEOUT_MS = 30_000L;

    private RoCrateValidator() {
    }

    /** Structured validation finding (error or warning). */
    public record Finding(String severity, String code, String path, String message) {
        public Map<String, Object> toMap() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("severity", severity);
            out.put("code", code);
            out.put("path", path);
            out.put("message", message);
            return out;
        }
    }

    /** Filesystem/archive integrity check summary for local Data Entities. */
    public record FileIntegrityReport(
            boolean checked,
            int checkedFiles,
            int directories,
            int remoteEntities,
            List<String> missingFiles,
            List<String> checksumMismatches,
            Boolean bagitVerified) {

        public FileIntegrityReport(
                boolean checked,
                int checkedFiles,
                int directories,
                int remoteEntities,
                List<String> missingFiles,
                List<String> checksumMismatches) {
            this(checked, checkedFiles, directories, remoteEntities, missingFiles,
                    checksumMismatches, null);
        }

        public FileIntegrityReport {
            missingFiles = missingFiles == null ? List.of() : List.copyOf(missingFiles);
            checksumMismatches = checksumMismatches == null
                    ? List.of() : List.copyOf(checksumMismatches);
        }

        public static FileIntegrityReport notChecked() {
            return new FileIntegrityReport(false, 0, 0, 0, List.of(), List.of(), null);
        }

        public boolean valid() {
            return missingFiles.isEmpty() && checksumMismatches.isEmpty()
                    && !Boolean.FALSE.equals(bagitVerified);
        }

        public Map<String, Object> toMap() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("checked", checked);
            out.put("checked_files", checkedFiles);
            out.put("directories", directories);
            out.put("remote_entities", remoteEntities);
            out.put("missing_files", missingFiles);
            out.put("checksum_mismatches", checksumMismatches);
            if (bagitVerified != null) {
                out.put("bagit_verified", bagitVerified);
            }
            return out;
        }
    }

    /** SHACL profile validation summary over the crate's expanded RDF graph. */
    public record ShaclReport(
            boolean ran,
            boolean conforms,
            int violationCount,
            int warningCount,
            List<Map<String, Object>> findings,
            String error) {

        public ShaclReport {
            findings = findings == null ? List.of() : List.copyOf(findings);
        }

        public static ShaclReport notRun() {
            return new ShaclReport(false, true, 0, 0, List.of(), null);
        }

        public Map<String, Object> toMap() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("ran", ran);
            out.put("conforms", conforms);
            out.put("violation_count", violationCount);
            out.put("warning_count", warningCount);
            out.put("findings", findings);
            if (error != null) {
                out.put("error", error);
            }
            return out;
        }
    }

    /** Complete multi-layer validation outcome. */
    public record Report(
            boolean valid,
            RoCrateVersion version,
            String rootId,
            boolean detached,
            List<String> profiles,
            List<Finding> errors,
            List<Finding> warnings,
            FileIntegrityReport fileIntegrity,
            ShaclReport shacl) {

        public Report {
            profiles = profiles == null ? List.of() : List.copyOf(profiles);
            errors = errors == null ? List.of() : List.copyOf(errors);
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
            fileIntegrity = fileIntegrity == null ? FileIntegrityReport.notChecked() : fileIntegrity;
            shacl = shacl == null ? ShaclReport.notRun() : shacl;
        }

        public Map<String, Object> toBaseValidationMap() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("valid", errors.isEmpty());
            out.put("issue_count", errors.size());
            out.put("issues", errors.stream().map(Finding::toMap).toList());
            return out;
        }
    }

    /** Validation options controlling optional filesystem, SHACL, and version override checks. */
    public record Options(
            RoCrateVersion expectedVersion,
            Path crateRootDir,
            Set<String> archiveEntries,
            boolean strictFiles,
            String shaclShapesText,
            String shaclShapesPath,
            int findingLimit,
            Boolean bagitVerified,
            List<String> bagitIssues) {

        public Options(
                RoCrateVersion expectedVersion,
                Path crateRootDir,
                Set<String> archiveEntries,
                boolean strictFiles,
                String shaclShapesText,
                String shaclShapesPath,
                int findingLimit) {
            this(expectedVersion, crateRootDir, archiveEntries, strictFiles,
                    shaclShapesText, shaclShapesPath, findingLimit, null, List.of());
        }

        public Options {
            archiveEntries = archiveEntries == null ? null : Set.copyOf(archiveEntries);
            bagitIssues = bagitIssues == null ? List.of() : List.copyOf(bagitIssues);
            if (findingLimit <= 0) {
                findingLimit = 50;
            }
        }

        public static Options baseOnly() {
            return new Options(null, null, null, false, null, null, 50, null, List.of());
        }
    }

    /** Validate a parsed {@link RoCrateDocument} with the supplied options. */
    public static Report validate(RoCrateDocument document, Options options) {
        if (document == null) {
            throw new IllegalArgumentException("document must not be null");
        }
        Options opts = options == null ? Options.baseOnly() : options;
        RoCrateVersion effectiveVersion = opts.expectedVersion() != null
                ? opts.expectedVersion() : document.version();

        List<Finding> errors = new ArrayList<>();
        List<Finding> warnings = new ArrayList<>();

        validateContext(document, effectiveVersion, errors, warnings);
        validateDescriptor(document, effectiveVersion, errors, warnings);
        validateRoot(document, effectiveVersion, errors, warnings);
        validateGraphEntities(document, effectiveVersion, errors, warnings);

        FileIntegrityReport fileIntegrity = opts.strictFiles()
                ? validateFiles(document, opts.crateRootDir(), opts.archiveEntries(),
                        opts.bagitVerified(), opts.bagitIssues(), errors, warnings)
                : (opts.bagitVerified() != null
                        ? new FileIntegrityReport(false, 0, 0, 0, List.of(), List.of(),
                                opts.bagitVerified())
                        : FileIntegrityReport.notChecked());

        ShaclReport shacl = ShaclReport.notRun();
        boolean hasShacl = (opts.shaclShapesText() != null && !opts.shaclShapesText().isBlank())
                || (opts.shaclShapesPath() != null && !opts.shaclShapesPath().isBlank());
        if (hasShacl) {
            shacl = validateShacl(document, opts.shaclShapesText(), opts.shaclShapesPath(),
                    opts.findingLimit());
        }

        boolean overallValid = errors.isEmpty()
                && (!opts.strictFiles() || fileIntegrity.valid())
                && (!shacl.ran() || (shacl.conforms() && shacl.error() == null));
        return new Report(overallValid, effectiveVersion, document.rootId(), document.isDetached(),
                document.declaredProfiles(), errors, warnings, fileIntegrity, shacl);
    }

    private static void validateContext(RoCrateDocument doc, RoCrateVersion version,
            List<Finding> errors, List<Finding> warnings) {
        List<Object> contexts = doc.contextEntries();
        if (contexts.isEmpty()) {
            errors.add(new Finding("error", "context_missing", "@context",
                    "RO-Crate metadata must declare @context."));
            return;
        }
        boolean hasNormative = false;
        for (Object entry : contexts) {
            if (entry instanceof String s && (s.contains("/crate/") || s.contains("/ro-crate/"))) {
                hasNormative = true;
                if (version != null && !s.contains(version.version())) {
                    warnings.add(new Finding("warning", "context_version_mismatch", "@context",
                            "Context URI '" + s + "' differs from expected RO-Crate "
                                    + version.version() + " context '" + version.context() + "'."));
                }
            }
        }
        if (!hasNormative) {
            warnings.add(new Finding("warning", "normative_context_absent", "@context",
                    "RO-Crate @context does not reference a standard w3id.org/ro/crate context URI."));
        }
    }

    private static void validateDescriptor(RoCrateDocument doc, RoCrateVersion version,
            List<Finding> errors, List<Finding> warnings) {
        Map<String, Object> desc = doc.descriptor();
        if (desc == null) {
            errors.add(new Finding("error", "descriptor_missing", "@graph",
                    "RO-Crate @graph must contain a metadata descriptor entity ("
                            + version.metadataFile() + ")."));
            return;
        }
        if (!RoCrateDocument.typesOf(desc).contains("CreativeWork")) {
            errors.add(new Finding("error", "descriptor_type", doc.descriptorId(),
                    "Metadata descriptor must include @type CreativeWork."));
        }
        List<String> about = RoCrateDocument.refIds(desc.get("about"));
        if (about.isEmpty()) {
            errors.add(new Finding("error", "descriptor_about_missing", doc.descriptorId(),
                    "Metadata descriptor must link to the root Dataset via about."));
        }
        List<String> conforms = RoCrateDocument.refIds(desc.get("conformsTo"));
        if (conforms.isEmpty()) {
            warnings.add(new Finding("warning", "descriptor_conforms_to_missing", doc.descriptorId(),
                    "Metadata descriptor SHOULD declare conformsTo referencing the RO-Crate spec."));
        } else if (conforms.stream().noneMatch(RoCrateDocument::isBaseRoCrateSpecIri)) {
            errors.add(new Finding("error", "descriptor_conforms_to_invalid", doc.descriptorId(),
                    "Metadata descriptor conformsTo should reference a RO-Crate specification URI."));
        }
    }

    private static void validateRoot(RoCrateDocument doc, RoCrateVersion version,
            List<Finding> errors, List<Finding> warnings) {
        Map<String, Object> root = doc.root();
        if (root == null) {
            errors.add(new Finding("error", "root_missing", doc.rootId(),
                    "RO-Crate @graph must contain the root Dataset entity '" + doc.rootId() + "'."));
            return;
        }
        if (!RoCrateDocument.typesOf(root).contains("Dataset")) {
            errors.add(new Finding("error", "root_type", doc.rootId(),
                    "Root entity must include @type Dataset."));
        }
        if (RoCrateDocument.stringValues(root.get("name")).isEmpty()) {
            warnings.add(new Finding("warning", "root_name_missing", doc.rootId(),
                    "Root Dataset SHOULD declare a non-empty name."));
        }
        if (RoCrateDocument.stringValues(root.get("description")).isEmpty()) {
            warnings.add(new Finding("warning", "root_description_missing", doc.rootId(),
                    "Root Dataset SHOULD declare a non-empty description."));
        }
        Object datePublished = root.get("datePublished");
        if (datePublished == null) {
            warnings.add(new Finding("warning", "root_date_published_missing", doc.rootId(),
                    "Root Dataset SHOULD declare an ISO-8601 datePublished."));
        } else {
            List<String> dates = RoCrateDocument.stringValues(datePublished);
            if (dates.isEmpty() || !isValidIso8601Date(dates.get(0))) {
                errors.add(new Finding("error", "root_date_published_invalid", doc.rootId(),
                        "Root Dataset datePublished must be a calendar-valid ISO-8601 date."));
            }
        }
        Object license = root.get("license");
        if (license == null || (RoCrateDocument.refIds(license).isEmpty()
                && RoCrateDocument.stringValues(license).isEmpty())) {
            warnings.add(new Finding("warning", "license_missing", doc.rootId(),
                    "Root Dataset has no license (RO-Crate SHOULD-level; required by strict "
                            + "external validators such as rocrate-validator)."));
        }

        // Check declared profiles have contextual entities in @graph (warning if omitted).
        for (String profileIri : doc.declaredProfiles()) {
            Map<String, Object> prof = doc.entity(profileIri);
            if (prof == null) {
                warnings.add(new Finding("warning", "profile_entity_missing", profileIri,
                        "Declared profile '" + profileIri
                                + "' has no matching contextual entity in @graph."));
            } else if (version.formalProfiles() && !RoCrateDocument.typesOf(prof).contains("Profile")) {
                warnings.add(new Finding("warning", "profile_entity_type", profileIri,
                        "RO-Crate " + version.version() + " profile entity '" + profileIri
                                + "' SHOULD include @type Profile."));
            }
        }
    }

    private static void validateGraphEntities(RoCrateDocument doc, RoCrateVersion version,
            List<Finding> errors, List<Finding> warnings) {
        for (int i = 0; i < doc.missingIdCount(); i++) {
            errors.add(new Finding("error", "entity_id_missing", "@graph",
                    "Every RO-Crate @graph entity must declare a non-empty @id."));
        }
        for (String dup : doc.duplicateIds()) {
            errors.add(new Finding("error", "entity_id_duplicate", dup,
                    "Duplicate @graph entity @id: " + dup));
        }
        Set<String> allIds = doc.entities().keySet();
        for (Map.Entry<String, Map<String, Object>> entry : doc.entities().entrySet()) {
            String id = entry.getKey();
            Map<String, Object> entity = entry.getValue();
            if (RoCrateDocument.typesOf(entity).isEmpty()) {
                errors.add(new Finding("error", "entity_type_missing", id,
                        "Entity '" + id + "' must declare a non-empty @type."));
            }
            // Check local hasPart/mainEntity references resolve inside @graph.
            for (String refProp : List.of("hasPart", "mainEntity")) {
                for (String target : RoCrateDocument.refIds(entity.get(refProp))) {
                    if (!allIds.contains(target)) {
                        warnings.add(new Finding("warning", "dangling_reference",
                                id + "." + refProp,
                                "Reference '" + target + "' in " + id + "." + refProp
                                        + " has no entity in @graph."));
                    }
                }
            }
        }
    }

    private static FileIntegrityReport validateFiles(RoCrateDocument doc, Path crateRootDir,
            Set<String> archiveEntries, Boolean bagitVerified, List<String> bagitIssues,
            List<Finding> errors, List<Finding> warnings) {
        if (bagitIssues != null && !bagitIssues.isEmpty()) {
            for (String issue : bagitIssues) {
                errors.add(new Finding("error", "bagit_manifest_invalid", "bagit", issue));
            }
        }
        if (crateRootDir == null && archiveEntries == null) {
            return new FileIntegrityReport(false, 0, 0, 0, List.of(), List.of(), bagitVerified);
        }
        Path rootNormalized = crateRootDir == null ? null : crateRootDir.toAbsolutePath().normalize();
        int checkedFiles = 0;
        int directories = 0;
        int remoteEntities = 0;
        List<String> missing = new ArrayList<>();
        List<String> mismatches = new ArrayList<>();

        for (Map.Entry<String, Map<String, Object>> entry : doc.entities().entrySet()) {
            String id = entry.getKey();
            if (id.equals(doc.descriptorId()) || id.equals(doc.rootId())) {
                continue;
            }
            List<String> types = RoCrateDocument.typesOf(entry.getValue());
            boolean isFile = types.contains("File");
            boolean isDataset = types.contains("Dataset");
            if (!isFile && !isDataset) {
                continue;
            }
            if (RoCrateDocument.isRemoteOrAbsoluteIri(id)) {
                remoteEntities++;
                continue;
            }
            if (id.startsWith("#") || id.startsWith("_:")) {
                continue;
            }
            String rel = normalizeLocalRelativePath(id);
            if (rel == null) {
                errors.add(new Finding("error", "unsafe_data_entity_path", id,
                        "Local data entity path escapes crate root or is invalid: " + id));
                missing.add(id);
                continue;
            }
            if (archiveEntries != null) {
                if (isDataset && id.endsWith("/")) {
                    directories++;
                    String prefix = rel.endsWith("/") ? rel : rel + "/";
                    boolean hasAny = archiveEntries.stream()
                            .anyMatch(e -> e.equals(prefix) || e.startsWith(prefix));
                    if (!hasAny) {
                        missing.add(id);
                        errors.add(new Finding("error", "missing_directory", id,
                                "Dataset directory not found in archive: " + id));
                    }
                } else {
                    checkedFiles++;
                    if (!archiveEntries.contains(rel)) {
                        missing.add(id);
                        errors.add(new Finding("error", "missing_file", id,
                                "Data entity file not found in archive: " + id));
                    }
                }
                continue;
            }
            Path resolved = rootNormalized.resolve(rel).normalize();
            if (!resolved.startsWith(rootNormalized)) {
                errors.add(new Finding("error", "unsafe_data_entity_path", id,
                        "Data entity path escapes crate root: " + id));
                missing.add(id);
                continue;
            }
            if (isDataset && !isFile) {
                if (Files.isDirectory(resolved, LinkOption.NOFOLLOW_LINKS)) {
                    directories++;
                } else if (Files.isRegularFile(resolved, LinkOption.NOFOLLOW_LINKS)) {
                    checkedFiles++;
                } else {
                    missing.add(id);
                    errors.add(new Finding("error", "missing_directory", id,
                            "Local Dataset directory not found on disk: " + id));
                }
                continue;
            }
            if (!Files.isRegularFile(resolved, LinkOption.NOFOLLOW_LINKS)) {
                missing.add(id);
                errors.add(new Finding("error", "missing_file", id,
                        "Local File entity not found on disk: " + id));
                continue;
            }
            checkedFiles++;
            String expectedSha = extractSha256(entry.getValue());
            if (expectedSha != null) {
                try {
                    FileDigest actual = FileDigest.compute(resolved);
                    String actualHex = stripSha256Prefix(actual.sha256());
                    if (!actualHex.equalsIgnoreCase(stripSha256Prefix(expectedSha))) {
                        mismatches.add(id);
                        errors.add(new Finding("error", "checksum_mismatch", id,
                                "SHA-256 mismatch for '" + id + "': expected " + expectedSha
                                        + ", actual " + actualHex));
                    }
                } catch (IOException unreadable) {
                    warnings.add(new Finding("warning", "file_unreadable", id,
                            "Could not hash file '" + id + "': " + unreadable.getMessage()));
                }
            }
        }
        return new FileIntegrityReport(true, checkedFiles, directories, remoteEntities,
                missing, mismatches, bagitVerified);
    }

    @SuppressWarnings("unchecked")
    private static ShaclReport validateShacl(RoCrateDocument doc, String shapesText,
            String shapesPath, int limit) {
        try {
            Model model = RoCrateRdfConverter.toModel(doc);
            ByteArrayOutputStream turtleOut = new ByteArrayOutputStream();
            RDFDataMgr.write(turtleOut, model, Lang.TURTLE);
            ShaclValidationService.Validation validation = ShaclValidationService.validate(
                    turtleOut.toByteArray(), shapesText, shapesPath, limit, DEFAULT_SHACL_TIMEOUT_MS);
            Map<String, Object> report = validation.report();
            boolean conforms = Boolean.TRUE.equals(report.get("conforms"));
            int violations = report.containsKey("violations")
                    ? toInt(report.get("violations"))
                    : toInt(report.get("violation_count"));
            int warningCount = report.containsKey("warnings")
                    ? toInt(report.get("warnings"))
                    : toInt(report.get("warning_count"));
            List<Map<String, Object>> findings = new ArrayList<>();
            if (report.get("results") instanceof List<?> rows) {
                for (Object row : rows) {
                    if (row instanceof Map<?, ?> map) {
                        findings.add((Map<String, Object>) map);
                    }
                }
            }
            return new ShaclReport(true, conforms, violations, warningCount, findings, null);
        } catch (RuntimeException failure) {
            return new ShaclReport(true, false, 0, 0, List.of(),
                    failure.getMessage() == null ? failure.getClass().getSimpleName()
                            : failure.getMessage());
        }
    }

    public static String normalizeLocalRelativePath(String rawId) {
        if (rawId == null || rawId.isBlank() || rawId.contains("\\")
                || RoCrateDocument.isRemoteOrAbsoluteIri(rawId)) {
            return null;
        }
        String trimmed = rawId.startsWith("./") ? rawId.substring(2) : rawId;
        boolean trailingSlash = trimmed.endsWith("/");
        String withoutTrailing = trailingSlash ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
        if (withoutTrailing.isBlank() || withoutTrailing.startsWith("/")) {
            return null;
        }
        try {
            Path p = Path.of(withoutTrailing);
            if (p.isAbsolute()) {
                return null;
            }
            Path norm = p.normalize();
            for (Path seg : norm) {
                if ("..".equals(seg.toString())) {
                    return null;
                }
            }
            String result = norm.toString().replace('\\', '/');
            return trailingSlash ? result + "/" : result;
        } catch (RuntimeException invalid) {
            return null;
        }
    }

    private static String extractSha256(Map<String, Object> entity) {
        for (String key : List.of(RoCrateOntologyExtension.SHA256_KEY, "sha256")) {
            if (entity.get(key) instanceof String s && !s.isBlank()) {
                return s.trim();
            }
        }
        return null;
    }

    private static String stripSha256Prefix(String digest) {
        return digest.startsWith("sha256:") ? digest.substring(7) : digest;
    }

    private static boolean isValidIso8601Date(String raw) {
        if (raw == null || !ISO_8601_DATE.matcher(raw).matches()) {
            return false;
        }
        try {
            if (raw.length() == 4) {
                Year.parse(raw);
            } else if (raw.length() == 7) {
                YearMonth.parse(raw);
            } else if (raw.length() == 10) {
                LocalDate.parse(raw);
            } else if (raw.endsWith("Z") || raw.matches(".*[+-]\\d{2}:\\d{2}$")) {
                OffsetDateTime.parse(raw);
            } else {
                LocalDateTime.parse(raw);
            }
            return true;
        } catch (DateTimeParseException invalid) {
            return false;
        }
    }

    private static int toInt(Object value) {
        return value instanceof Number n ? n.intValue() : 0;
    }
}
