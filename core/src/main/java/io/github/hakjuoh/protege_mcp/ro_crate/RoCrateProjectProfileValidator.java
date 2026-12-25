package io.github.hakjuoh.protege_mcp.ro_crate;

import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.Channels;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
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
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Bounded, network-free validation of the portable ontology project profile. */
public final class RoCrateProjectProfileValidator {

    public static final long MAX_BYTES = 4L * 1024L * 1024L;
    public static final int MAX_ENTITIES = 20_000;

    private static final String PATH = "metadata";
    private static final Pattern ABSOLUTE_IRI = Pattern.compile("^[A-Za-z][A-Za-z0-9+.-]*:\\S+$");
    /** ISO 8601 calendar date (year precision permitted) with an optional T-separated time. */
    private static final Pattern ISO_8601_DATE = Pattern.compile(
            "^\\d{4}(-\\d{2}(-\\d{2}(T\\d{2}:\\d{2}(:\\d{2}(\\.\\d+)?)?(Z|[+-]\\d{2}:\\d{2})?)?)?)?$");
    private static final ObjectMapper JSON = new ObjectMapper(JsonFactory.builder()
            .streamReadConstraints(StreamReadConstraints.builder()
                    .maxNestingDepth(100).maxStringLength((int) MAX_BYTES).build())
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .build()).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private RoCrateProjectProfileValidator() {
    }

    /**
     * Detect one supported Recommendation from the crate's normative {@code @context} without
     * dereferencing it. Invalid, oversized, unknown, or ambiguous metadata has no inferred version;
     * callers can then apply their own default before running normal validation.
     */
    public static Optional<RoCrateVersion> detectVersion(Path manifest) {
        if (manifest == null) throw new IllegalArgumentException("manifest is required");
        try {
            return detectCapturedVersion(capture(manifest));
        } catch (IOException | RuntimeException unavailable) {
            return Optional.empty();
        }
    }

    static Optional<RoCrateVersion> detectVersion(Path manifest, ReadInterlock afterSizeCheck) {
        if (manifest == null) throw new IllegalArgumentException("manifest is required");
        try {
            return detectCapturedVersion(capture(manifest, afterSizeCheck));
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
    }

    /** Detect a version from one identity-stable capture without rereading the path. */
    public static Optional<RoCrateVersion> detectCapturedVersion(CapturedManifest captured) {
        if (captured == null || !captured.isCurrent()) return Optional.empty();
        try {
            JsonNode document = JSON.readTree(captured.bytes);
            if (document == null || !document.isObject() || !captured.isCurrent()) {
                return Optional.empty();
            }
            Set<String> contexts = new LinkedHashSet<>(textValues(document.get("@context")));
            List<RoCrateVersion> matches = new ArrayList<>();
            for (RoCrateVersion candidate : RoCrateVersion.values()) {
                if (contexts.contains(candidate.context())) matches.add(candidate);
            }
            return matches.size() == 1 ? Optional.of(matches.get(0)) : Optional.empty();
        } catch (IOException | RuntimeException invalid) {
            return Optional.empty();
        }
    }

    /** Capture one manifest and its immediate parent identity through a bounded NOFOLLOW read. */
    public static CapturedManifest capture(Path manifest) throws IOException {
        return capture(manifest, () -> { });
    }

    static CapturedManifest capture(Path manifest, ReadInterlock afterSizeCheck)
            throws IOException {
        if (manifest == null) throw new IllegalArgumentException("manifest is required");
        Path path = manifest.toAbsolutePath().normalize();
        if (Files.isSymbolicLink(path)) {
            throw new IOException("RO-Crate metadata must not be a symbolic link");
        }
        Path real = path.toRealPath();
        Path requestedParent = path.getParent();
        Path parent = real.getParent();
        if (requestedParent == null || parent == null) {
            throw new IOException("RO-Crate metadata path has no parent directory");
        }
        PinnedIdentity sourceBefore = PinnedIdentity.file(real);
        PinnedIdentity parentBefore = PinnedIdentity.directory(parent);
        if (sourceBefore.size > MAX_BYTES) throw new ManifestTooLargeException();
        afterSizeCheck.run();
        byte[] bytes = readBounded(real);
        PinnedIdentity sourceAfter = PinnedIdentity.file(real);
        PinnedIdentity parentAfter = PinnedIdentity.directory(parent);
        if (!path.toRealPath().equals(real) || !requestedParent.toRealPath().equals(parent)
                || !real.toRealPath().equals(real) || !parent.toRealPath().equals(parent)
                || !sourceBefore.equals(sourceAfter) || !parentBefore.equals(parentAfter)) {
            throw new IOException("RO-Crate metadata identity changed while it was read");
        }
        return new CapturedManifest(path, requestedParent, real, parent,
                sourceAfter, parentAfter, bytes);
    }

    public static RoCrateValidationResult validate(Path manifest, RoCrateVersion version,
            RoCrateProjectProfile profile) {
        return validate(manifest, version, profile, () -> { });
    }

    static RoCrateValidationResult validate(Path manifest, RoCrateVersion version,
            RoCrateProjectProfile profile, ReadInterlock afterSizeCheck) {
        if (manifest == null || version == null || profile == null) {
            throw new IllegalArgumentException("manifest, version, and profile are required");
        }
        List<RoCrateValidationIssue> issues = new ArrayList<>();
        try {
            return validateCaptured(capture(manifest, afterSizeCheck), version, profile);
        } catch (ManifestTooLargeException tooLarge) {
            issue(issues, "manifest_too_large", "RO-Crate metadata exceeds the maximum of "
                    + MAX_BYTES + " bytes.");
            return new RoCrateValidationResult(issues);
        } catch (IOException e) {
            issue(issues, "manifest_unreadable", "Could not read RO-Crate metadata: " + message(e));
            return new RoCrateValidationResult(issues);
        }
    }

    /** Validate the same capture used for version inference, without a second path read. */
    public static RoCrateValidationResult validateCaptured(CapturedManifest captured,
            RoCrateVersion version, RoCrateProjectProfile profile) {
        if (captured == null || version == null || profile == null) {
            throw new IllegalArgumentException("captured manifest, version, and profile are required");
        }
        List<RoCrateValidationIssue> issues = new ArrayList<>();
        if (!captured.isCurrent()) {
            issue(issues, "manifest_unreadable",
                    "RO-Crate metadata identity changed after capture.");
            return new RoCrateValidationResult(issues);
        }

        JsonNode document;
        try {
            document = JSON.readTree(captured.bytes);
        } catch (IOException | RuntimeException e) {
            issue(issues, "manifest_invalid_json", "RO-Crate metadata is not strict JSON: "
                    + message(e));
            return new RoCrateValidationResult(issues);
        }
        if (document == null || !document.isObject()) {
            issue(issues, "manifest_invalid", "RO-Crate metadata must be one JSON-LD object.");
            return new RoCrateValidationResult(issues);
        }
        Path metadataFileName = captured.path.getFileName();
        if (metadataFileName == null
                || !version.metadataFile().equals(metadataFileName.toString())) {
            issue(issues, "metadata_filename", "RO-Crate " + version.version()
                    + " metadata must be stored as " + version.metadataFile() + ".");
        }
        java.util.Set<String> boundPrefixes = validateContext(document.get("@context"), version, issues);
        JsonNode graph = document.get("@graph");
        if (graph == null || !graph.isArray()) {
            issue(issues, "graph_missing", "RO-Crate metadata must contain a flattened @graph array.");
            return new RoCrateValidationResult(issues);
        }
        if (graph.size() > MAX_ENTITIES) {
            issue(issues, "graph_too_large", "RO-Crate @graph has " + graph.size()
                    + " entities; the maximum is " + MAX_ENTITIES + ".");
            return new RoCrateValidationResult(issues);
        }

        Map<String, JsonNode> entities = index(graph, issues);
        rejectFullIriPropertyKeys(entities, issues);
        rejectUnboundCompactKeys(entities, boundPrefixes, issues);
        validateDescriptor(entities, version, issues);
        validateRoot(entities, version, profile, issues);
        validateOntologyExtension(entities, profile, issues);
        if (!captured.isCurrent()) {
            issues.clear();
            issue(issues, "manifest_unreadable",
                    "RO-Crate metadata identity changed during validation.");
        }
        return new RoCrateValidationResult(issues);
    }

    private static byte[] readBounded(Path manifest) throws IOException {
        Set<OpenOption> options = Set.of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
        try (SeekableByteChannel channel = Files.newByteChannel(manifest, options);
                InputStream input = Channels.newInputStream(channel)) {
            byte[] bytes = input.readNBytes(Math.toIntExact(MAX_BYTES + 1));
            if (bytes.length > MAX_BYTES) {
                throw new ManifestTooLargeException();
            }
            return bytes;
        }
    }

    /** Immutable bytes paired with exact source and parent-directory filesystem identities. */
    public static final class CapturedManifest {
        private final Path requestedPath;
        private final Path requestedParent;
        private final Path path;
        private final Path parent;
        private final PinnedIdentity sourceIdentity;
        private final PinnedIdentity parentIdentity;
        private final byte[] bytes;

        private CapturedManifest(Path requestedPath, Path requestedParent, Path path, Path parent,
                PinnedIdentity sourceIdentity, PinnedIdentity parentIdentity, byte[] bytes) {
            this.requestedPath = requestedPath;
            this.requestedParent = requestedParent;
            this.path = path;
            this.parent = parent;
            this.sourceIdentity = sourceIdentity;
            this.parentIdentity = parentIdentity;
            this.bytes = bytes.clone();
        }

        public Path path() {
            return path;
        }

        public boolean isCurrent() {
            try {
                return requestedPath.toRealPath().equals(path)
                        && requestedParent.toRealPath().equals(parent)
                        && path.equals(path.toRealPath()) && parent.equals(parent.toRealPath())
                        && sourceIdentity.equals(PinnedIdentity.file(path))
                        && parentIdentity.equals(PinnedIdentity.directory(parent));
            } catch (IOException unavailableOrReplaced) {
                return false;
            }
        }
    }

    private record PinnedIdentity(Object fileKey, long size,
            java.nio.file.attribute.FileTime modifiedTime, boolean directory) {
        static PinnedIdentity file(Path path) throws IOException {
            BasicFileAttributes attributes = Files.readAttributes(path,
                    BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!attributes.isRegularFile() || attributes.fileKey() == null) {
                throw new IOException("RO-Crate metadata file identity is unavailable");
            }
            return new PinnedIdentity(attributes.fileKey(), attributes.size(),
                    attributes.lastModifiedTime(), false);
        }

        static PinnedIdentity directory(Path path) throws IOException {
            BasicFileAttributes attributes = Files.readAttributes(path,
                    BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!attributes.isDirectory() || attributes.fileKey() == null) {
                throw new IOException("RO-Crate metadata directory identity is unavailable");
            }
            return new PinnedIdentity(attributes.fileKey(), -1L, null, true);
        }
    }

    @FunctionalInterface
    interface ReadInterlock {
        void run() throws IOException;
    }

    private static final class ManifestTooLargeException extends IOException {
        private static final long serialVersionUID = 1L;

        private ManifestTooLargeException() {
            super("RO-Crate metadata exceeds " + MAX_BYTES + " bytes");
        }
    }

    /**
     * Terms defined by the normative RO-Crate contexts (union across supported
     * Recommendations, including the {@code dct}/{@code schema} aliases the contexts
     * declare). An inline {@code @context} object must not redefine any of them: the
     * profile validates offline, so vocabulary meaning must stay decidable from the
     * declared normative context alone.
     */
    private static final Set<String> CORE_TERMS = Set.of(
            "@vocab", "about", "actionStatus", "additionalType", "affiliation", "agent", "author",
            "citation", "conformsTo", "contactPoint", "contactType", "contentSize", "contributor",
            "creator", "dateCreated", "dateModified", "datePublished", "description", "email",
            "encodingFormat", "endTime", "funder", "funding", "hasPart", "id", "identifier",
            "instrument", "isBasedOn", "keywords", "license", "mainEntity", "maintainer", "name",
            "object", "propertyID", "provider", "publisher", "result", "sameAs", "type", "url",
            "value", "version", "dct", "dc", "schema", "foaf", "prov", "xsd");

    private static final Pattern PREFIX_NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_-]*");
    /** Absolute namespace IRIs for prefix bindings must end in {@code #} or {@code /}. */
    private static final Pattern NAMESPACE_IRI = Pattern.compile("^[A-Za-z][A-Za-z0-9+.-]*://\\S*[#/]$");

    /**
     * The profile validates the crate offline, so vocabulary meaning must be decidable
     * from the declared contexts alone. Accepted shapes: a single normative-context
     * string, or an array of exactly two entries — the normative string plus one inline
     * prefix-only object. The inline object may only bind prefix names (keys without
     * {@code :}) to absolute namespace IRIs ending in {@code #} or {@code /}; it must
     * not define terms (object/array values or non-namespace strings) and must not
     * redefine a core RO-Crate term or a prefix it already bound. A second string
     * context, more than two entries, or any term definition is rejected rather than
     * passed on a guess. The generated crates use exactly this shape with the fixed
     * {@code pmcp}/{@code wfrun}/{@code owl} prefix map.
     */
    /** Returns the prefix names bound by a valid inline prefix map (empty when none). */
    private static java.util.Set<String> validateContext(JsonNode context, RoCrateVersion version,
            List<RoCrateValidationIssue> issues) {
        if (context == null || context.isNull()) {
            issue(issues, "context_missing", "RO-Crate @context must include "
                    + version.context() + ".");
            return Set.of();
        }
        if (context.isTextual()) {
            validateContextStrings(List.of(context.textValue()), version, issues);
            return Set.of();
        }
        if (!context.isArray()) {
            issue(issues, "context_entry_invalid",
                    "RO-Crate @context must be a string or an array of a normative string "
                            + "and at most one prefix-map object.");
            return Set.of();
        }
        if (context.size() > 2) {
            issue(issues, "context_entry_invalid",
                    "RO-Crate @context may hold at most the normative context string and "
                            + "one prefix-map object.");
        }
        List<String> texts = new ArrayList<>();
        JsonNode prefixMap = null;
        for (int index = 0; index < context.size(); index++) {
            JsonNode entry = context.get(index);
            if (entry.isTextual() && !entry.textValue().isBlank()) {
                texts.add(entry.textValue());
            } else if (entry.isObject() && prefixMap == null && index > 0) {
                prefixMap = entry;
            } else {
                issue(issues, "context_entry_invalid",
                        "RO-Crate @context entries must be a non-empty string or a single "
                                + "prefix-map object.");
            }
        }
        if (texts.size() > 1) {
            issue(issues, "context_entry_invalid",
                    "RO-Crate @context may declare exactly one normative context string; "
                            + "additional string contexts are not allowed.");
        }
        validateContextStrings(texts, version, issues);
        if (prefixMap != null) {
            return validatePrefixMap(prefixMap, issues);
        }
        return Set.of();
    }

    private static void validateContextStrings(List<String> texts, RoCrateVersion version,
            List<RoCrateValidationIssue> issues) {
        if (!texts.contains(version.context())) {
            issue(issues, "context_missing", "RO-Crate @context must include "
                    + version.context() + ".");
        }
        for (RoCrateVersion other : RoCrateVersion.values()) {
            if (other != version && texts.contains(other.context())) {
                issue(issues, "context_ambiguous", "RO-Crate @context mixes " + version.context()
                        + " with " + other.context() + "; declare exactly one Recommendation.");
            }
        }
    }

    /** One inline prefix-map object: prefix names only, absolute namespace IRIs only. */
    private static java.util.Set<String> validatePrefixMap(JsonNode prefixMap,
            List<RoCrateValidationIssue> issues) {
        Set<String> seen = new LinkedHashSet<>();
        java.util.Iterator<Map.Entry<String, JsonNode>> fields = prefixMap.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            String prefix = field.getKey();
            JsonNode value = field.getValue();
            boolean ok = !prefix.isBlank() && PREFIX_NAME.matcher(prefix).matches()
                    && !seen.contains(prefix) && !CORE_TERMS.contains(prefix)
                    && value.isTextual() && NAMESPACE_IRI.matcher(value.textValue()).matches();
            seen.add(prefix);
            if (!ok) {
                issue(issues, "context_entry_invalid",
                        "RO-Crate @context prefix map must bind only new prefix names (no "
                                + "term definitions, no core-term redefinitions, no duplicate "
                                + "prefixes) to absolute namespace IRIs ending in '#' or '/'; "
                                + "rejected entry: " + prefix);
            }
        }
        return Set.copyOf(seen);
    }

    /** Compact {@code prefix:local} property keys require the prefix to be bound in @context. */
    private static void rejectUnboundCompactKeys(Map<String, JsonNode> entities,
            java.util.Set<String> boundPrefixes, List<RoCrateValidationIssue> issues) {
        for (JsonNode entity : entities.values()) {
            java.util.Iterator<String> fields = entity.fieldNames();
            while (fields.hasNext()) {
                String key = fields.next();
                int colon = key.indexOf(':');
                if (colon > 0 && !key.startsWith("@") && !boundPrefixes.contains(key.substring(0, colon))) {
                    issue(issues, "unbound_compact_key",
                            "RO-Crate @graph property key '" + key + "' uses a prefix that "
                                    + "@context does not bind; JSON-LD expansion would drop it.");
                }
            }
        }
    }

    private static Map<String, JsonNode> index(JsonNode graph, List<RoCrateValidationIssue> issues) {
        Map<String, JsonNode> entities = new LinkedHashMap<>();
        int index = 0;
        for (JsonNode entity : graph) {
            String path = PATH + ".@graph[" + index + "]";
            if (!entity.isObject()) {
                issues.add(new RoCrateValidationIssue("entity_invalid", path,
                        "Every RO-Crate @graph entry must be an object."));
                index++;
                continue;
            }
            String id = text(entity.get("@id"));
            if (id == null) {
                issues.add(new RoCrateValidationIssue("entity_id_missing", path,
                        "Every RO-Crate entity must have a non-empty @id."));
            } else if (entities.putIfAbsent(id, entity) != null) {
                issues.add(new RoCrateValidationIssue("entity_id_duplicate", path,
                        "RO-Crate entity @id is duplicated: " + id));
            }
            if (textValues(entity.get("@type")).isEmpty()) {
                issues.add(new RoCrateValidationIssue("entity_type_missing", path,
                        "Every RO-Crate entity must have a non-empty @type."));
            }
            index++;
        }
        return entities;
    }

    /**
     * Full-IRI property keys are rejected outright: the compact prefix-map shape is
     * the only accepted one, so a crate in the older full-IRI-key shape fails here
     * instead of silently validating as an identity-only crate. Reserved JSON-LD
     * keys ({@code @...}) are not property keys.
     */
    private static void rejectFullIriPropertyKeys(Map<String, JsonNode> entities,
            List<RoCrateValidationIssue> issues) {
        for (JsonNode entity : entities.values()) {
            java.util.Iterator<String> fields = entity.fieldNames();
            while (fields.hasNext()) {
                String key = fields.next();
                if (!key.startsWith("@") && (key.startsWith("http://")
                        || key.startsWith("https://"))) {
                    issue(issues, "full_iri_property_key",
                            "RO-Crate @graph property keys must use compact prefix:local "
                                    + "form bound by the @context prefix map, not a full IRI: "
                                    + key);
                    break;
                }
            }
        }
    }

    private static void validateDescriptor(Map<String, JsonNode> entities, RoCrateVersion version,
            List<RoCrateValidationIssue> issues) {
        JsonNode descriptor = require(entities, version.metadataFile(), "descriptor_missing", issues);
        if (descriptor == null) return;
        requireType(descriptor, "CreativeWork", "descriptor_type", issues);
        requireReference(descriptor.get("about"), "./", "descriptor_about",
                "RO-Crate metadata descriptor about must reference './'.", issues);
        requireReference(descriptor.get("conformsTo"), version.specification(),
                "descriptor_conformance", "RO-Crate metadata descriptor conformsTo must reference "
                        + version.specification() + ".", issues);
        // Descriptor conformsTo must be exactly the version specification: profile
        // IRIs belong on the root entity, never mixed into the descriptor.
        Set<String> conformance = referenceIds(descriptor.get("conformsTo"));
        if (conformance.size() != 1 || !conformance.contains(version.specification())) {
            issue(issues, "descriptor_conformance_exact",
                    "RO-Crate metadata descriptor conformsTo must be exactly "
                            + version.specification() + " (no profile IRIs).");
        }
    }

    private static void validateRoot(Map<String, JsonNode> entities, RoCrateVersion version,
            RoCrateProjectProfile profile, List<RoCrateValidationIssue> issues) {
        JsonNode root = require(entities, "./", "root_missing", issues);
        if (root == null) return;
        requireType(root, "Dataset", "root_type", issues);
        requireText(root, "name", "root_name", issues);
        // Every supported Recommendation makes description and datePublished root-entity MUSTs;
        // the descriptor asserts spec conformance, so the profile has to enforce them. License is
        // SHOULD-level in this profile: an absent license is valid, but a present one must be a
        // reference or textual statement, never an empty value.
        requireText(root, "description", "root_description", issues);
        validateDatePublished(root, issues);
        JsonNode license = root.get("license");
        if (license != null && !license.isNull()
                && referenceIds(license).isEmpty() && textValues(license).isEmpty()) {
            issue(issues, "root_license", "RO-Crate root license, when present, must be a "
                    + "contextual entity reference or a textual statement.");
        }
        if (!matchesProjectIdentifier(root.get("identifier"), entities, profile.projectId())) {
            issue(issues, "project_id_mismatch", "RO-Crate root identifier must equal project id '"
                    + profile.projectId() + "' (either directly or via a PropertyValue entity).");
        }

        Set<String> requiredProfiles = new LinkedHashSet<>();
        requiredProfiles.add(profile.profileIri());
        requiredProfiles.addAll(profile.additionalProfiles());
        Set<String> declaredProfiles = referenceIds(root.get("conformsTo"));
        for (String profileIri : requiredProfiles) {
            if (!ABSOLUTE_IRI.matcher(profileIri).matches()) {
                issue(issues, "profile_iri_relative",
                        "Declared profiles must be absolute IRIs: " + profileIri);
                continue;
            }
            if (!declaredProfiles.contains(profileIri)) {
                issue(issues, "profile_missing", "RO-Crate root conformsTo must reference profile "
                        + profileIri + ".");
                continue;
            }
            JsonNode entity = entities.get(profileIri);
            if (entity == null) {
                issue(issues, "profile_entity_missing",
                        "RO-Crate must describe each declared profile as a contextual entity: "
                                + profileIri);
            } else {
                // RO-Crate 1.2 introduced the W3C Profiles Vocabulary Profile class. Earlier
                // contexts use an ordinary CreativeWork contextual entity around dct:conformsTo.
                requireType(entity, version.formalProfiles() ? "Profile" : "CreativeWork",
                        "profile_entity_type", issues);
                requireText(entity, "name", "profile_entity_name", issues);
            }
        }

        requireReference(root.get("mainEntity"), profile.rootArtifact(), "main_entity",
                "RO-Crate root mainEntity must reference root artifact '"
                        + profile.rootArtifact() + "'.", issues);
        if (!referenceIds(root.get("hasPart")).contains(profile.rootArtifact())) {
            issue(issues, "root_artifact_not_listed", "RO-Crate root hasPart must list root artifact: "
                    + profile.rootArtifact());
        }

        JsonNode artifact = entities.get(profile.rootArtifact());
        if (artifact == null) {
            issue(issues, "root_artifact_entity_missing",
                    "RO-Crate must describe root artifact as a File entity: "
                            + profile.rootArtifact());
        } else {
            requireType(artifact, "File", "root_artifact_type", issues);
            requireText(artifact, "encodingFormat", "root_artifact_format", issues);
            // Interop tolerance for ro-crate-py-style producers: a single trailing-slash
            // variant of the ontology IRI is accepted, exactly-one-variant only.
            Set<String> aboutIds = referenceIds(artifact.get("about"));
            String variant = slashVariant(profile.ontologyIri());
            boolean aboutOk = aboutIds.contains(profile.ontologyIri())
                    || (variant != null && aboutIds.contains(variant)
                            && !entities.containsKey(profile.ontologyIri())
                            && entities.containsKey(variant));
            if (!aboutOk) {
                issue(issues, "root_artifact_about",
                        "RO-Crate root artifact about must reference the ontology IRI.");
            }
        }

        JsonNode ontology = resolveEntity(entities, profile.ontologyIri());
        if (ontology == null) {
            issue(issues, "ontology_entity_missing",
                    "RO-Crate must describe the ontology IRI as a Dataset entity: "
                            + profile.ontologyIri());
        } else {
            requireType(ontology, "Dataset", "ontology_entity_type", issues);
            requireReference(ontology.get("conformsTo"), profile.ontologySpecificationIri(),
                    "ontology_conformance_missing",
                    "The ontology entity conformsTo must reference the ontology specification.", issues);
        }
    }

    /**
     * Additive ontology-content extension checks. All extension properties are optional;
     * these checks fire only when a producer actually emits extension data, and they
     * reject malformed values (non-integer counts, unknown roles, bad fingerprints)
     * without ever requiring the extension to be present.
     */
    private static void validateOntologyExtension(Map<String, JsonNode> entities,
            RoCrateProjectProfile profile, List<RoCrateValidationIssue> issues) {
        for (JsonNode entity : entities.values()) {
            validateExtensionFields(entity, entities, issues);
        }
    }

    /** Extension-field shape checks on every entity carrying them, not only the ontology entity. */
    private static void validateExtensionFields(JsonNode entity,
            Map<String, JsonNode> entities, List<RoCrateValidationIssue> issues) {
        for (String count : new String[] {
                RoCrateOntologyExtension.AXIOM_COUNT_KEY,
                RoCrateOntologyExtension.LOGICAL_AXIOM_COUNT_KEY,
                RoCrateOntologyExtension.SIGNATURE_ENTITY_COUNT_KEY,
                RoCrateOntologyExtension.ONTOLOGY_ANNOTATION_COUNT_KEY,
                RoCrateOntologyExtension.DIRECT_IMPORT_COUNT_KEY,
                RoCrateOntologyExtension.IMPORT_DEPTH_KEY }) {
            validateNonNegativeInteger(entity, count, "extension_count", issues);
        }
        JsonNode role = entity.get(RoCrateOntologyExtension.IMPORT_ROLE_KEY);
        if (role != null && !role.isNull() && !List.of("root", "direct", "transitive")
                .contains(role.isTextual() ? role.textValue() : null)) {
            issue(issues, "extension_import_role",
                    "Ontology extension importRole must be root, direct, or transitive.");
        }
        validateEntityTypeCounts(entity, entities, issues);
        validateImportsExtension(entity, entities, issues);
        validateVersionIri(entity, issues);
        validateFingerprintFields(entity, issues);
        validateDetached(entity, issues);
        validateQcExtension(entity, entities, issues);
        validateAssessAction(entity, entities, issues);
    }

    private static void validateImportsExtension(JsonNode entity, Map<String, JsonNode> entities,
            List<RoCrateValidationIssue> issues) {
        JsonNode imports = entity.get(RoCrateOntologyExtension.IMPORTS_KEY);
        if (imports == null || imports.isNull()) {
            return;
        }
        List<JsonNode> items = new ArrayList<>();
        if (imports.isArray()) {
            imports.forEach(items::add);
        } else if (imports.isObject()) {
            items.add(imports);
        } else {
            issue(issues, "extension_imports",
                    "Extension property " + RoCrateOntologyExtension.IMPORTS_KEY
                            + " must be an @id reference or array of @id references.");
            return;
        }
        for (JsonNode item : items) {
            String targetId = item.isObject() ? text(item.get("@id")) : null;
            if (targetId == null) {
                issue(issues, "extension_imports",
                        "Extension property " + RoCrateOntologyExtension.IMPORTS_KEY
                                + " entries must be @id reference objects.");
                return;
            }
            if (resolveEntity(entities, targetId) == null) {
                issue(issues, "extension_imports",
                        "Extension property " + RoCrateOntologyExtension.IMPORTS_KEY
                                + " references missing @graph entity: " + targetId);
                return;
            }
        }
    }

    private static void validateQcExtension(JsonNode entity, Map<String, JsonNode> entities,
            List<RoCrateValidationIssue> issues) {
        JsonNode qcStatus = entity.get(RoCrateOntologyExtension.QC_STATUS_KEY);
        String statusValue = null;
        if (qcStatus != null && !qcStatus.isNull()) {
            statusValue = qcStatus.isTextual() ? qcStatus.textValue() : null;
            if (!RoCrateOntologyExtension.QC_STATUS_NOT_RUN.equals(statusValue)
                    && !RoCrateOntologyExtension.QC_STATUS_VERIFIED.equals(statusValue)) {
                issue(issues, "extension_qc_status",
                        "qcStatus must be 'not_run' or 'verified'.");
            }
        }
        boolean hasQcEvidence = entity.has(RoCrateOntologyExtension.QC_GATE_KEY)
                || entity.has(RoCrateOntologyExtension.QC_STAGES_KEY)
                || entity.has(RoCrateOntologyExtension.QC_STAGES_RAN_KEY)
                || entity.has(RoCrateOntologyExtension.QC_STAGES_SKIPPED_KEY)
                || entity.has(RoCrateOntologyExtension.QC_FINDING_COUNT_KEY)
                || entity.has(RoCrateOntologyExtension.SEMANTIC_FINGERPRINT_KEY)
                || entity.has(RoCrateOntologyExtension.RDF_DATASET_FINGERPRINT_KEY)
                || entity.has(RoCrateOntologyExtension.POLICY_SHA256_KEY)
                || entity.has(RoCrateOntologyExtension.REASONER_KEY)
                || entity.has(RoCrateOntologyExtension.RELEASE_STABLE_KEY);
        if (RoCrateOntologyExtension.QC_STATUS_NOT_RUN.equals(statusValue) && hasQcEvidence) {
            issue(issues, "extension_qc_status_conflict",
                    "qcStatus 'not_run' must not be combined with QC verdict or evidence properties.");
        }
        if (RoCrateOntologyExtension.QC_STATUS_VERIFIED.equals(statusValue)
                && !entity.has(RoCrateOntologyExtension.QC_GATE_KEY)) {
            issue(issues, "extension_qc_status_incomplete",
                    "qcStatus 'verified' requires a qcGate property.");
        }
        if (entity.has(RoCrateOntologyExtension.QC_STAGES_KEY)) {
            validateQcStages(entity, entities, issues);
        }
        validateStringArray(entity, RoCrateOntologyExtension.QC_STAGES_RAN_KEY, issues);
        validateStringArray(entity, RoCrateOntologyExtension.QC_STAGES_SKIPPED_KEY, issues);
        validateNonNegativeInteger(entity, RoCrateOntologyExtension.QC_FINDING_COUNT_KEY,
                "extension_qc_finding_count", issues);
        JsonNode reasoner = entity.get(RoCrateOntologyExtension.REASONER_KEY);
        if (reasoner != null && !reasoner.isNull()
                && (!reasoner.isTextual() || reasoner.textValue().isBlank())) {
            issue(issues, "extension_reasoner", "reasoner must be a non-empty string.");
        }
    }

    private static void validateAssessAction(JsonNode entity, Map<String, JsonNode> entities,
            List<RoCrateValidationIssue> issues) {
        if (!textValues(entity.get("@type")).contains("AssessAction")) {
            return;
        }
        JsonNode status = entity.get("actionStatus");
        if (status != null && !status.isNull()) {
            String value = status.isTextual() ? status.textValue() : null;
            if (!"http://schema.org/CompletedActionStatus".equals(value)
                    && !"http://schema.org/FailedActionStatus".equals(value)
                    && !"https://schema.org/CompletedActionStatus".equals(value)
                    && !"https://schema.org/FailedActionStatus".equals(value)) {
                issue(issues, "extension_qc_action",
                        "AssessAction actionStatus must be a schema.org CompletedActionStatus "
                                + "or FailedActionStatus URI.");
            }
        }
        for (String refProp : new String[] { "object", "instrument" }) {
            JsonNode value = entity.get(refProp);
            if (value == null || value.isNull()) {
                continue;
            }
            Set<String> ids = referenceIds(value);
            if (ids.isEmpty()) {
                issue(issues, "extension_qc_action",
                        "AssessAction " + refProp + " must be an @id reference.");
            } else {
                for (String targetId : ids) {
                    if (resolveEntity(entities, targetId) == null) {
                        issue(issues, "extension_qc_action",
                                "AssessAction " + refProp + " references missing @graph entity: "
                                        + targetId);
                    }
                }
            }
        }
    }

    private static void validateStringArray(JsonNode entity, String property,
            List<RoCrateValidationIssue> issues) {
        JsonNode value = entity.get(property);
        if (value == null || value.isNull()) {
            return;
        }
        if (!value.isArray()) {
            issue(issues, "extension_string_array",
                    "Extension property " + property + " must be an array of strings.");
            return;
        }
        for (JsonNode item : value) {
            if (!item.isTextual() || item.textValue().isBlank()) {
                issue(issues, "extension_string_array",
                        "Extension property " + property + " must contain only non-empty strings.");
                return;
            }
        }
    }

    private static void validateNonNegativeInteger(JsonNode entity, String property,
            String code, List<RoCrateValidationIssue> issues) {
        JsonNode value = entity.get(property);
        if (value == null || value.isNull()) {
            return;
        }
        if (!value.isIntegralNumber() || value.numberValue().longValue() < 0) {
            issue(issues, code, "Extension property " + property
                    + " must be a non-negative integer.");
        }
    }

    /**
     * entityTypeCounts must be an array of {@code {"@id"}} references to hoisted
     * PropertyValue entities carrying a non-blank {@code name} and a non-negative
     * integer {@code value} (the context-mapped schema.org/value term). Inline objects
     * (the pre-hoisting shape) are rejected.
     */
    private static void validateEntityTypeCounts(JsonNode entity,
            Map<String, JsonNode> entities, List<RoCrateValidationIssue> issues) {
        JsonNode counts = entity.get(RoCrateOntologyExtension.ENTITY_TYPE_COUNTS_KEY);
        if (counts == null || counts.isNull()) {
            return;
        }
        if (!counts.isArray()) {
            issue(issues, "extension_entity_type_counts",
                    "entityTypeCounts must be an array of @id references to hoisted "
                            + "PropertyValue count entities.");
            return;
        }
        for (JsonNode item : counts) {
            String id = item.isObject() ? text(item.get("@id")) : null;
            if (id == null) {
                issue(issues, "extension_entity_type_counts",
                        "entityTypeCounts entries must be @id references, not inline objects.");
                return;
            }
            JsonNode target = entities.get(id);
            if (target == null || !textValues(target.get("@type")).contains("PropertyValue")
                    || text(target.get("name")) == null
                    || !target.path("value").isIntegralNumber()
                    || target.path("value").numberValue().longValue() < 0) {
                issue(issues, "extension_entity_type_counts",
                        "entityTypeCounts reference '" + id + "' must resolve to a PropertyValue "
                                + "@graph entity with a non-blank name and a non-negative "
                                + "integer value.");
                return;
            }
        }
    }

    private static void validateVersionIri(JsonNode entity, List<RoCrateValidationIssue> issues) {
        JsonNode value = entity.get(RoCrateOntologyExtension.VERSION_IRI_KEY);
        if (value == null || value.isNull()) {
            return;
        }
        if (!value.isTextual() || !ABSOLUTE_IRI.matcher(value.textValue()).matches()) {
            issue(issues, "extension_version_iri", "versionIri must be an absolute IRI string.");
        }
    }

    private static void validateFingerprintFields(JsonNode entity,
            List<RoCrateValidationIssue> issues) {
        for (String property : new String[] {
                RoCrateOntologyExtension.SEMANTIC_FINGERPRINT_KEY,
                RoCrateOntologyExtension.RDF_DATASET_FINGERPRINT_KEY,
                RoCrateOntologyExtension.POLICY_SHA256_KEY,
                RoCrateOntologyExtension.SNAPSHOT_HASH_KEY }) {
            JsonNode value = entity.get(property);
            if (value != null && !value.isNull()
                    && (!value.isTextual() || value.textValue().isBlank())) {
                issue(issues, "extension_fingerprint",
                        "Extension fingerprint property " + property + " must be a non-empty string.");
            }
        }
        JsonNode stable = entity.get(RoCrateOntologyExtension.RELEASE_STABLE_KEY);
        if (stable != null && !stable.isNull() && !stable.isBoolean()) {
            issue(issues, "extension_release_stable", "releaseStable must be a boolean.");
        }
        JsonNode gate = entity.get(RoCrateOntologyExtension.QC_GATE_KEY);
        if (gate != null && !gate.isNull() && !List.of("pass", "fail", "error")
                .contains(gate.isTextual() ? gate.textValue() : null)) {
            issue(issues, "extension_qc_gate", "qcGate must be pass, fail, or error.");
        }
    }

    private static void validateDetached(JsonNode entity, List<RoCrateValidationIssue> issues) {
        JsonNode detached = entity.get(RoCrateOntologyExtension.DETACHED_KEY);
        if (detached != null && !detached.isNull() && !detached.isBoolean()) {
            issue(issues, "extension_detached", "detached must be a boolean.");
        }
        if (detached != null && detached.isBoolean() && detached.booleanValue()
                && (entity.has("contentSize") || entity.has("sha256")
                        || entity.has(RoCrateOntologyExtension.SHA256_KEY))) {
            issue(issues, "extension_detached_digests",
                    "A detached entity must not carry contentSize or sha256 digests.");
        }
    }

    /**
     * qcStages must be an array of {@code {"@id"}} references to hoisted PropertyValue
     * stage entities carrying standard {@code name} (stage name), {@code value}
     * (pass/fail/error/skipped), and a non-negative {@code pmcp:findingCount}
     * (plus optional {@code description}). Inline row objects and legacy bare
     * {@code stage}/{@code status} shapes without {@code name}/{@code value} are rejected.
     */
    private static void validateQcStages(JsonNode entity, Map<String, JsonNode> entities,
            List<RoCrateValidationIssue> issues) {
        JsonNode stages = entity.get(RoCrateOntologyExtension.QC_STAGES_KEY);
        if (stages == null || stages.isNull() || !stages.isArray()) {
            issue(issues, "extension_qc_stages",
                    "qcStages must be an array of @id references to hoisted PropertyValue stage entities.");
            return;
        }
        for (JsonNode item : stages) {
            String id = item.isObject() ? text(item.get("@id")) : null;
            if (id == null) {
                issue(issues, "extension_qc_stages",
                        "qcStages entries must be @id references, not inline row objects.");
                return;
            }
            JsonNode target = entities.get(id);
            String status = target == null ? null : text(target.get("value"));
            JsonNode findingCount = target == null
                    ? null : target.get(RoCrateOntologyExtension.STAGE_FINDING_COUNT_KEY);
            if (target == null || !textValues(target.get("@type")).contains("PropertyValue")
                    || text(target.get("name")) == null
                    || status == null
                    || !List.of("pass", "fail", "error", "skipped").contains(status)
                    || findingCount == null || !findingCount.isIntegralNumber()
                    || findingCount.numberValue().longValue() < 0) {
                issue(issues, "extension_qc_stages",
                        "qcStages reference '" + id + "' must resolve to a PropertyValue @graph "
                                + "entity with a name, a pass/fail/error/skipped value, "
                                + "and a non-negative pmcp:findingCount.");
                return;
            }
        }
    }

    /** The single trailing-slash variant of an IRI: append one '/' or remove exactly one. */
    private static String slashVariant(String iri) {
        if (iri == null) return null;
        if (iri.endsWith("/")) {
            return iri.length() > 1 ? iri.substring(0, iri.length() - 1) : null;
        }
        return iri + "/";
    }

    /**
     * Resolve an entity by exact @id, falling back to the single trailing-slash variant
     * when exactly one variant exists in @graph. Both present is ambiguous and fails
     * closed (returns null, so the caller reports the entity as missing).
     */
    private static JsonNode resolveEntity(Map<String, JsonNode> entities, String id) {
        JsonNode exact = entities.get(id);
        String variant = slashVariant(id);
        if (exact != null) {
            return variant != null && entities.containsKey(variant) ? null : exact;
        }
        return variant != null ? entities.get(variant) : null;
    }

    private static void validateDatePublished(JsonNode root, List<RoCrateValidationIssue> issues) {
        JsonNode value = root.get("datePublished");
        List<String> dates = textValues(value);
        if (dates.isEmpty()) {
            issue(issues, "root_date_published",
                    "RO-Crate root must declare datePublished as an ISO 8601 string.");
            return;
        }
        // Raw cardinality, not just the textual survivors: ["2026-07-15", 42] is not one string.
        int entries = value.isArray() ? value.size() : 1;
        if (entries != 1 || dates.size() != 1 || !ISO_8601_DATE.matcher(dates.get(0)).matches()
                || !calendarValid(dates.get(0))) {
            issue(issues, "root_date_published_invalid",
                    "RO-Crate root datePublished must be one calendar-valid ISO 8601 date string: "
                            + dates);
        }
    }

    /** The shape regex admits out-of-range components (2026-99-99); resolve strictly. */
    private static boolean calendarValid(String value) {
        try {
            if (value.length() == 4) {
                Year.parse(value);
            } else if (value.length() == 7) {
                YearMonth.parse(value);
            } else if (value.indexOf('T') < 0) {
                LocalDate.parse(value);
            } else if (value.endsWith("Z") || value.lastIndexOf('+') > 7
                    || value.lastIndexOf('-') > 7) {
                OffsetDateTime.parse(value);
            } else {
                LocalDateTime.parse(value);
            }
            return true;
        } catch (DateTimeParseException e) {
            return false;
        }
    }

    private static JsonNode require(Map<String, JsonNode> entities, String id, String code,
            List<RoCrateValidationIssue> issues) {
        JsonNode entity = entities.get(id);
        if (entity == null) issue(issues, code, "RO-Crate @graph is missing required entity: " + id);
        return entity;
    }

    private static void requireType(JsonNode entity, String type, String code,
            List<RoCrateValidationIssue> issues) {
        if (!textValues(entity.get("@type")).contains(type)) {
            issue(issues, code, "RO-Crate entity " + text(entity.get("@id"))
                    + " must include @type " + type + ".");
        }
    }

    private static void requireText(JsonNode entity, String field, String code,
            List<RoCrateValidationIssue> issues) {
        if (textValues(entity.get(field)).isEmpty()) {
            issue(issues, code, "RO-Crate entity " + text(entity.get("@id"))
                    + " must declare " + field + ".");
        }
    }

    private static void requireReference(JsonNode value, String expected, String code,
            String message, List<RoCrateValidationIssue> issues) {
        if (!referenceIds(value).contains(expected)) issue(issues, code, message);
    }

    private static Set<String> referenceIds(JsonNode value) {
        if (value == null || value.isNull()) return Collections.emptySet();
        List<JsonNode> values = new ArrayList<>();
        if (value.isArray()) value.forEach(values::add); else values.add(value);
        Set<String> out = new LinkedHashSet<>();
        for (JsonNode item : values) {
            if (item.isObject()) {
                String id = text(item.get("@id"));
                if (id != null) out.add(id);
            }
        }
        return out;
    }

    private static boolean matchesProjectIdentifier(JsonNode identifier,
            Map<String, JsonNode> entities, String projectId) {
        if (textValues(identifier).contains(projectId)) {
            return true;
        }
        for (String refId : referenceIds(identifier)) {
            JsonNode target = entities.get(refId);
            if (target != null && textValues(target.get("@type")).contains("PropertyValue")
                    && projectId.equals(text(target.get("value")))) {
                return true;
            }
        }
        return false;
    }

    private static List<String> textValues(JsonNode value) {
        if (value == null || value.isNull()) return Collections.emptyList();
        List<String> out = new ArrayList<>();
        if (value.isArray()) {
            value.forEach(item -> { String found = text(item); if (found != null) out.add(found); });
        } else {
            String found = text(value);
            if (found != null) out.add(found);
        }
        return out;
    }

    private static String text(JsonNode value) {
        return value != null && value.isTextual() && !value.textValue().isBlank()
                ? value.textValue() : null;
    }

    private static void issue(List<RoCrateValidationIssue> issues, String code, String message) {
        issues.add(new RoCrateValidationIssue(code, PATH, message));
    }

    private static String message(Throwable error) {
        String value = error.getMessage();
        return value == null || value.isBlank() ? error.getClass().getSimpleName() : value;
    }
}
