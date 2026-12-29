package io.github.hakjuoh.protege_mcp.core.crate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.SerializationFeature;

import io.github.hakjuoh.protege_mcp.contracts.ContractJson;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.CrateMetadataMapping;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.ImportedOntologyRow;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot;
import io.github.hakjuoh.protege_mcp.policy.ProjectInteroperability;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateOntologyExtension;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateProjectProfile;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateVersion;

/**
 * Builds a content-describing project-v1 {@code ro-crate-metadata.json} from a typed
 * {@link OntologySnapshot} plus policy context. Dependency-clean apart from Jackson and
 * snapshot types; the same code serves live, headless, and CLI paths so outputs are
 * byte-identical for the same inputs.
 *
 * <p>Structure: descriptor (conformsTo base spec only), root Dataset (name, description,
 * datePublished, license when known, conformsTo project-v1, hasPart/mainEntity), ontology
 * Dataset entity keyed by ontology IRI with the additive content extension (including
 * {@code pmcp:qcStatus} and {@code pmcp:imports}), bound module Dataset and File entities,
 * detached import-closure Dataset entities, creator/license contextual entities, a preview
 * CreativeWork contextual entity, a CreateAction provenance record, and an AssessAction
 * ({@code #qc-action}) whenever QC evidence is present.
 */
public final class ProjectCrateGenerator {

    public static final String PREVIEW_FILE = "ro-crate-preview.html";
    public static final String TOOL_ID = "https://github.com/hakjuoh/protege-mcp";
    public static final String QC_ACTION_ID = "#qc-action";
    public static final String PROJECT_IDENTIFIER_ID = "#project-identifier";
    // Extension properties are emitted in compact prefix:local form, bound by the
    // fixed prefix map appended to @context (see RoCrateOntologyExtension.PREFIX_MAP);
    // full-IRI property keys would be rejected by external validators as unexpected
    // compaction keys. The compact constants are the single source shared with the
    // validator and drift detection.
    private static final String OWL_VERSION_INFO = RoCrateOntologyExtension.OWL_VERSION_INFO_KEY;
    private static final List<String> DESCRIPTION_CHECKED_SOURCES = List.of(
            "dcterms:description", "dc:description", "dcterms:abstract", "rdfs:comment",
            "interoperability.metadata.description");

    private ProjectCrateGenerator() {
    }

    /** Inputs the generator needs beyond the snapshot itself. */
    public record Options(
            String projectId,
            String rootArtifact,
            String rootArtifactMediaType,
            String datePublished,
            String actionId,
            String actionName,
            String actionEndTime,
            List<String> additionalProfiles,
            String profileIri,
            String ontologySpecificationIri,
            RoCrateVersion version,
            Long rootArtifactBytes,
            String rootArtifactSha256,
            String toolVersion) {

        public Options {
            if (projectId == null || projectId.isBlank() || rootArtifact == null
                    || rootArtifact.isBlank() || datePublished == null || datePublished.isBlank()) {
                throw new IllegalArgumentException("crate options need projectId, rootArtifact, datePublished");
            }
            if (rootArtifactMediaType == null || rootArtifactMediaType.isBlank()) {
                rootArtifactMediaType = defaultMediaType(rootArtifact);
            }
            if (actionId == null || actionId.isBlank()) actionId = "#crate-action";
            if (actionName == null || actionName.isBlank()) actionName = "protege-mcp crate generation";
            if (actionEndTime == null || actionEndTime.isBlank()) actionEndTime = datePublished;
            additionalProfiles = additionalProfiles == null ? List.of() : List.copyOf(additionalProfiles);
            profileIri = profileIri == null || profileIri.isBlank()
                    ? ProjectInteroperability.PROFILE_IRI : profileIri;
            ontologySpecificationIri = ontologySpecificationIri == null || ontologySpecificationIri.isBlank()
                    ? ProjectInteroperability.OWL2_SPEC : ontologySpecificationIri;
            if (version == null) version = RoCrateVersion.V1_1;
        }

        public static Options project(String projectId, String rootArtifact, String datePublished) {
            return new Options(projectId, rootArtifact, null, datePublished, null, null, null,
                    List.of(), null, null, RoCrateVersion.V1_1, null, null, null);
        }

        /** Convenience constructor without root-artifact size/digest evidence. */
        public Options(String projectId, String rootArtifact, String rootArtifactMediaType,
                String datePublished, String actionId, String actionName, String actionEndTime,
                List<String> additionalProfiles, String profileIri,
                String ontologySpecificationIri, RoCrateVersion version) {
            this(projectId, rootArtifact, rootArtifactMediaType, datePublished, actionId,
                    actionName, actionEndTime, additionalProfiles, profileIri,
                    ontologySpecificationIri, version, null, null, null);
        }

        /** Convenience constructor with size/digest evidence but no known tool version. */
        public Options(String projectId, String rootArtifact, String rootArtifactMediaType,
                String datePublished, String actionId, String actionName, String actionEndTime,
                List<String> additionalProfiles, String profileIri,
                String ontologySpecificationIri, RoCrateVersion version,
                Long rootArtifactBytes, String rootArtifactSha256) {
            this(projectId, rootArtifact, rootArtifactMediaType, datePublished, actionId,
                    actionName, actionEndTime, additionalProfiles, profileIri,
                    ontologySpecificationIri, version, rootArtifactBytes, rootArtifactSha256, null);
        }
    }

    /** One attached (bundled) file: crate-relative path, media type, digest, size. */
    public record AttachedFile(String path, String encodingFormat, String sha256, long bytes) { }

    /**
     * One bound non-root ontology module with optional crate-relative file metadata.
     * When {@code relativePath} is non-blank, a matching {@code File} entity linked via
     * {@code about} to the ontology Dataset is emitted into {@code @graph} and root {@code hasPart}.
     */
    public record BoundOntology(
            OntologySnapshot snapshot,
            String relativePath,
            String encodingFormat,
            Long bytes,
            String sha256) {

        public BoundOntology {
            if (snapshot == null) {
                throw new IllegalArgumentException("bound ontology snapshot must not be null");
            }
            if (relativePath != null && relativePath.isBlank()) {
                relativePath = null;
            }
            if (encodingFormat == null && relativePath != null) {
                encodingFormat = defaultMediaType(relativePath);
            }
        }

        public static BoundOntology snapshotOnly(OntologySnapshot snapshot) {
            return new BoundOntology(snapshot, null, null, null, null);
        }
    }

    /**
     * RO-Crate-layer description authoring inputs (never mutates ontology or policy files).
     * {@code preservedDescriptions} carries existing non-fallback descriptions read from an
     * on-disk crate so regenerating hashes/QC preserves previously authored crate descriptions.
     */
    public record DescriptionOverrides(
            String rootDescription,
            Map<String, String> moduleDescriptions,
            boolean overrideExisting,
            Map<String, String> preservedDescriptions) {

        public DescriptionOverrides {
            rootDescription = blankToNull(rootDescription);
            moduleDescriptions = cleanMap(moduleDescriptions);
            preservedDescriptions = cleanMap(preservedDescriptions);
        }

        public static DescriptionOverrides none() {
            return new DescriptionOverrides(null, Map.of(), false, Map.of());
        }

        private static String blankToNull(String text) {
            return text == null || text.isBlank() ? null : text.trim();
        }

        private static Map<String, String> cleanMap(Map<String, String> input) {
            if (input == null || input.isEmpty()) {
                return Map.of();
            }
            Map<String, String> cleaned = new LinkedHashMap<>();
            for (Map.Entry<String, String> entry : input.entrySet()) {
                if (entry.getKey() != null && !entry.getKey().isBlank()
                        && entry.getValue() != null && !entry.getValue().isBlank()) {
                    cleaned.put(entry.getKey().trim(), entry.getValue().trim());
                }
            }
            return Collections.unmodifiableMap(cleaned);
        }
    }

    /** Structured fact reporting a missing or fallback-generated metadata field. */
    public record MetadataGap(String target, String field, String reason,
            List<String> checkedSources) {

        public MetadataGap {
            checkedSources = checkedSources == null ? List.of() : List.copyOf(checkedSources);
        }

        public Map<String, Object> toMap() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("target", target);
            out.put("field", field);
            out.put("reason", reason);
            if (!checkedSources.isEmpty()) {
                out.put("checked_sources", checkedSources);
            }
            return out;
        }
    }

    /** Default media type for a crate file by extension; null when unknown. */
    public static String defaultMediaType(String artifact) {
        if (artifact == null) return null;
        String lower = artifact.toLowerCase(java.util.Locale.ROOT);
        if (lower.endsWith(".ttl")) return "text/turtle";
        if (lower.endsWith(".owl") || lower.endsWith(".rdf")) return "application/rdf+xml";
        if (lower.endsWith(".jsonld")) return "application/ld+json";
        if (lower.endsWith(".nt")) return "application/n-triples";
        if (lower.endsWith(".nq")) return "application/n-quads";
        if (lower.endsWith(".md") || lower.endsWith(".markdown")) return "text/markdown";
        if (lower.endsWith(".txt") || lower.endsWith(".kif")) return "text/plain";
        if (lower.endsWith(".json") || lower.endsWith("/.zattrs") || ".zattrs".equals(lower)
                || lower.endsWith("/.zgroup") || ".zgroup".equals(lower)
                || lower.endsWith("/.zarray") || ".zarray".equals(lower)
                || lower.endsWith("/.zmetadata") || ".zmetadata".equals(lower)) {
            return "application/json";
        }
        if (lower.endsWith(".yaml") || lower.endsWith(".yml")) return "application/yaml";
        if (lower.endsWith(".csv")) return "text/csv";
        if (lower.endsWith(".tsv")) return "text/tab-separated-values";
        if (lower.endsWith(".rq") || lower.endsWith(".sparql")) return "application/sparql-query";
        if (lower.endsWith(".xml")) return "application/xml";
        if (lower.endsWith(".wav")) return "audio/wav";
        if (lower.endsWith(".parquet")) return "application/vnd.apache.parquet";
        if (lower.endsWith(".nc")) return "application/x-netcdf";
        if (lower.endsWith(".html") || lower.endsWith(".htm")) return "text/html";
        if (lower.endsWith(".pdf")) return "application/pdf";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".svg")) return "image/svg+xml";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".zip")) return "application/zip";
        return null;
    }

    /** True when {@code text} matches the generator's synthetic root fallback description. */
    public static boolean isSyntheticRootFallback(String text, String ontologyIri, String projectId) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String trimmed = text.trim();
        if (ontologyIri != null && trimmed.equals("Ontology project rooted at " + ontologyIri + ".")) {
            return true;
        }
        if (projectId != null && trimmed.equals("Ontology project " + projectId + ".")) {
            return true;
        }
        return trimmed.startsWith("Ontology project rooted at ") && trimmed.endsWith(".");
    }

    /** The generated crate: metadata graph, preview HTML, validation profile, QC status, and gaps. */
    public record GeneratedCrate(
            Map<String, Object> metadata,
            String previewHtml,
            RoCrateProjectProfile profile,
            RoCrateVersion version,
            String snapshotHash,
            String qcStatus,
            List<MetadataGap> metadataGaps,
            Map<String, String> resolvedDescriptions) {

        public GeneratedCrate {
            qcStatus = qcStatus == null ? RoCrateOntologyExtension.QC_STATUS_NOT_RUN : qcStatus;
            metadataGaps = metadataGaps == null ? List.of() : List.copyOf(metadataGaps);
            resolvedDescriptions = resolvedDescriptions == null
                    ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(resolvedDescriptions));
        }

        public GeneratedCrate(Map<String, Object> metadata, String previewHtml,
                RoCrateProjectProfile profile, RoCrateVersion version, String snapshotHash) {
            this(metadata, previewHtml, profile, version, snapshotHash,
                    RoCrateOntologyExtension.QC_STATUS_NOT_RUN, List.of(), Map.of());
        }

        public String metadataJson() {
            return toJson(metadata);
        }

        public List<AttachedFile> attachedFiles() {
            List<AttachedFile> files = new ArrayList<>();
            for (Object entity : (List<?>) metadata.get("@graph")) {
                if (entity instanceof Map<?, ?> map && "File".equals(map.get("@type"))
                        && map.get("@id") instanceof String id && !id.startsWith("#")) {
                    Object size = map.get("contentSize");
                    String digest = map.get(RoCrateOntologyExtension.SHA256_KEY)
                            instanceof String s ? s : null;
                    files.add(new AttachedFile(id,
                            map.get("encodingFormat") instanceof String f ? f : null,
                            digest,
                            size instanceof String t ? Long.parseLong(t) : 0L));
                }
            }
            return files;
        }
    }

    public static GeneratedCrate generate(OntologySnapshot snapshot, Options options,
            CrateMetadataMapping.PolicyFallback policy, List<AttachedFile> attached) {
        return generateBound(snapshot, options, policy, attached, List.of(),
                DescriptionOverrides.none());
    }

    /** Generate over a root snapshot plus additional bound-ontology snapshots (multi-ontology). */
    public static GeneratedCrate generate(OntologySnapshot snapshot, Options options,
            CrateMetadataMapping.PolicyFallback policy, List<AttachedFile> attached,
            List<OntologySnapshot> extraSnapshots) {
        List<BoundOntology> bound = extraSnapshots == null ? List.of()
                : extraSnapshots.stream().map(BoundOntology::snapshotOnly).toList();
        return generateBound(snapshot, options, policy, attached, bound,
                DescriptionOverrides.none());
    }

    /**
     * Full multi-ontology crate generation with bound module files, inter-module import DAG,
     * RO-Crate-layer description overrides/preservation, and explicit Pre-QC/Post-QC status.
     */
    public static GeneratedCrate generateBound(OntologySnapshot snapshot, Options options,
            CrateMetadataMapping.PolicyFallback policy, List<AttachedFile> attached,
            List<BoundOntology> boundOntologies, DescriptionOverrides descriptionOverrides) {
        if (snapshot == null || options == null) {
            throw new IllegalArgumentException("snapshot and options are required");
        }
        List<BoundOntology> bound = boundOntologies == null ? List.of() : boundOntologies;
        DescriptionOverrides overrides = descriptionOverrides == null
                ? DescriptionOverrides.none() : descriptionOverrides;
        CrateMetadataMapping.PolicyFallback fallback = policy == null
                ? CrateMetadataMapping.PolicyFallback.none() : policy;
        CrateMetadataMapping.PolicyFallback moduleFallback = modulePolicyFallback(fallback);
        CrateMetadataMapping.MappedMetadata mapped = CrateMetadataMapping.map(snapshot, fallback);
        String hash = snapshotHash(snapshot);
        String rootOntologyId = snapshot.ontologyIri() != null
                ? snapshot.ontologyIri() : "#ontology";
        String qcStatus = snapshot.qc() != null
                ? RoCrateOntologyExtension.QC_STATUS_VERIFIED
                : RoCrateOntologyExtension.QC_STATUS_NOT_RUN;

        List<MetadataGap> metadataGaps = new ArrayList<>();
        Map<String, String> resolvedDescriptions = new LinkedHashMap<>();
        String syntheticRootFallback = snapshot.ontologyIri() != null
                ? "Ontology project rooted at " + snapshot.ontologyIri() + "."
                : "Ontology project " + options.projectId() + ".";
        ResolvedDescription rootDesc = resolveRootDescription(mapped, overrides,
                syntheticRootFallback, snapshot.ontologyIri(), options.projectId());
        if (rootDesc.fallbackGenerated()) {
            metadataGaps.add(new MetadataGap("./", "description", "fallback_generated",
                    DESCRIPTION_CHECKED_SOURCES));
        } else {
            resolvedDescriptions.put("./", rootDesc.text());
        }
        String rootOntologyDesc = resolveRootOntologyDescription(rootOntologyId, rootDesc,
                mapped, overrides, snapshot.ontologyIri(), options.projectId());
        if (rootOntologyDesc != null) {
            resolvedDescriptions.put(rootOntologyId, rootOntologyDesc);
        }

        // Map versionIri -> canonical ontologyIri so OWL 2 version-IRI owl:imports
        // declarations link directly to the bound/closure ontology entity rather than
        // spawning duplicate detached entries.
        Map<String, String> versionToCanonical = buildVersionToCanonicalMap(snapshot, bound);

        // Pre-compute resolved imports for root and every bound module, and collect any
        // external import targets not already covered by root, bound modules, or closure rows.
        Set<String> boundOntologyIds = new LinkedHashSet<>();
        if (snapshot.ontologyIri() != null) {
            boundOntologyIds.add(snapshot.ontologyIri());
        }
        for (BoundOntology module : bound) {
            if (module.snapshot().ontologyIri() != null) {
                boundOntologyIds.add(module.snapshot().ontologyIri());
            }
        }
        Set<String> closureImportIds = new LinkedHashSet<>();
        for (ImportedOntologyRow row : snapshot.importsClosure()) {
            if (!"root".equals(row.role())) {
                String key = importKey(row);
                if (key != null) {
                    closureImportIds.add(key);
                }
            }
        }

        List<String> rootResolvedImports = resolveDirectImports(
                snapshot, versionToCanonical);
        Map<String, List<String>> moduleResolvedImports = new LinkedHashMap<>();
        Set<String> extraDetachedImportIds = new LinkedHashSet<>();
        collectExtraDetachedImports(rootResolvedImports, boundOntologyIds, closureImportIds,
                extraDetachedImportIds);
        for (BoundOntology module : bound) {
            String moduleId = module.snapshot().ontologyIri();
            if (moduleId == null || moduleResolvedImports.containsKey(moduleId)) {
                continue;
            }
            List<String> imports = resolveDirectImports(module.snapshot(), versionToCanonical);
            moduleResolvedImports.put(moduleId, imports);
            collectExtraDetachedImports(imports, boundOntologyIds, closureImportIds,
                    extraDetachedImportIds);
        }

        List<Map<String, Object>> graph = new ArrayList<>();
        RoCrateVersion version = options.version();

        Map<String, Object> descriptor = new LinkedHashMap<>();
        descriptor.put("@id", version.metadataFile());
        descriptor.put("@type", "CreativeWork");
        descriptor.put("about", ref("./"));
        descriptor.put("conformsTo", ref(version.specification()));
        graph.add(descriptor);

        Map<String, Object> root = new LinkedHashMap<>();
        root.put("@id", "./");
        root.put("@type", "Dataset");
        root.put("name", mapped.title() != null ? mapped.title()
                : options.projectId() + " ontology project");
        root.put("description", rootDesc.text());
        root.put("datePublished", options.datePublished());
        String rootVersion = mapped.versionInfo() != null
                ? mapped.versionInfo() : snapshot.versionIri();
        if (rootVersion != null && !rootVersion.isBlank()) {
            root.put("version", rootVersion);
        }
        if (mapped.license() != null) {
            root.put("license", mapped.license());
        }
        if (mapped.url() != null) {
            root.put("url", mapped.url());
        }
        if (!mapped.keywords().isEmpty()) {
            root.put("keywords", mapped.keywords().size() == 1
                    ? mapped.keywords().get(0) : mapped.keywords());
        }
        List<Map<String, Object>> identifierRefs = new ArrayList<>();
        identifierRefs.add(ref(PROJECT_IDENTIFIER_ID));
        if (mapped.doiEntity() != null) {
            identifierRefs.add(ref(String.valueOf(mapped.doiEntity().get("@id"))));
        }
        root.put("identifier", identifierRefs.size() == 1 ? identifierRefs.get(0) : identifierRefs);
        if (!mapped.citationValues().isEmpty()) {
            root.put("citation", mapped.citationValues().size() == 1
                    ? mapped.citationValues().get(0) : mapped.citationValues());
        }
        if (!mapped.funderEntities().isEmpty()) {
            putAgentRefs(root, "funder", mapped.funderEntities());
        }
        if (!mapped.grantEntities().isEmpty()) {
            putAgentRefs(root, "funding", mapped.grantEntities());
        }
        if (!mapped.isBasedOn().isEmpty()) {
            root.put("isBasedOn", mapped.isBasedOn().size() == 1
                    ? mapped.isBasedOn().get(0) : mapped.isBasedOn());
        }
        if (!mapped.sameAs().isEmpty()) {
            root.put("sameAs", mapped.sameAs().size() == 1
                    ? mapped.sameAs().get(0) : mapped.sameAs());
        }
        List<Map<String, Object>> conforms = new ArrayList<>();
        conforms.add(ref(options.profileIri()));
        for (String extra : options.additionalProfiles()) {
            conforms.add(ref(extra));
        }
        root.put("conformsTo", conforms.size() == 1 ? conforms.get(0) : conforms);

        List<Map<String, Object>> hasPart = new ArrayList<>();
        Set<String> hasPartIds = new LinkedHashSet<>();
        addUniquePart(hasPart, hasPartIds, options.rootArtifact());
        if (snapshot.ontologyIri() != null) {
            addUniquePart(hasPart, hasPartIds, snapshot.ontologyIri());
        }
        for (ImportedOntologyRow row : snapshot.importsClosure()) {
            if (!"root".equals(row.role())) {
                addUniquePart(hasPart, hasPartIds, importKey(row));
            }
        }
        for (BoundOntology module : bound) {
            if (module.snapshot().ontologyIri() != null) {
                addUniquePart(hasPart, hasPartIds, module.snapshot().ontologyIri());
            }
            if (module.relativePath() != null) {
                addUniquePart(hasPart, hasPartIds, module.relativePath());
            }
        }
        for (String extraImportId : extraDetachedImportIds) {
            addUniquePart(hasPart, hasPartIds, extraImportId);
        }
        for (AttachedFile file : attached == null ? List.<AttachedFile>of() : attached) {
            addUniquePart(hasPart, hasPartIds, file.path());
        }
        // The preview is a Contextual Entity (see below), not a File Data Entity, so
        // it is deliberately NOT listed in root hasPart.
        root.put("hasPart", hasPart);
        root.put("mainEntity", ref(options.rootArtifact()));
        root.put(RoCrateOntologyExtension.SNAPSHOT_HASH_KEY, hash);
        graph.add(root);

        Map<String, Object> projectIdentifierEntity = new LinkedHashMap<>();
        projectIdentifierEntity.put("@id", PROJECT_IDENTIFIER_ID);
        projectIdentifierEntity.put("@type", "PropertyValue");
        projectIdentifierEntity.put("propertyID", "project_id");
        projectIdentifierEntity.put("name", "project_id");
        projectIdentifierEntity.put("value", options.projectId());
        graph.add(projectIdentifierEntity);
        if (mapped.doiEntity() != null) {
            graph.add(mapped.doiEntity());
        }

        Map<String, Object> profileEntity = new LinkedHashMap<>();
        profileEntity.put("@id", options.profileIri());
        profileEntity.put("@type", version.formalProfiles() ? List.of("CreativeWork", "Profile")
                : "CreativeWork");
        profileEntity.put("name", profileDisplayName(options.profileIri()));
        String profileVersion = profileVersion(options.profileIri());
        if (profileVersion != null) {
            profileEntity.put("version", profileVersion);
        }
        graph.add(profileEntity);
        for (String extra : options.additionalProfiles()) {
            Map<String, Object> extraEntity = new LinkedHashMap<>();
            extraEntity.put("@id", extra);
            extraEntity.put("@type", version.formalProfiles() ? List.of("CreativeWork", "Profile")
                    : "CreativeWork");
            extraEntity.put("name", extra);
            graph.add(extraEntity);
        }
        boolean specAlreadyEmitted = options.ontologySpecificationIri().equals(options.profileIri())
                || options.additionalProfiles().contains(options.ontologySpecificationIri());
        if (!specAlreadyEmitted) {
            Map<String, Object> specEntity = new LinkedHashMap<>();
            specEntity.put("@id", options.ontologySpecificationIri());
            specEntity.put("@type", "CreativeWork");
            specEntity.put("name", ProjectInteroperability.OWL2_SPEC
                    .equals(options.ontologySpecificationIri())
                    ? "OWL 2 Web Ontology Language" : options.ontologySpecificationIri());
            graph.add(specEntity);
        }

        Set<String> ontologyEntityIds = new LinkedHashSet<>();
        List<Map<String, Object>> qcStageRefs = List.of();
        if (snapshot.ontologyIri() != null) {
            qcStageRefs = ontologyEntity(snapshot, mapped, rootOntologyDesc, options, hash,
                    rootResolvedImports, true, graph);
            ontologyEntityIds.add(snapshot.ontologyIri());
        } else {
            qcStageRefs = anonymousOntologyEntity(snapshot, mapped, rootOntologyDesc, options, hash,
                    rootResolvedImports, graph);
        }

        List<Map<String, Object>> extraContextualEntities = new ArrayList<>();
        List<Map<String, Object>> boundCreatorEntities = new ArrayList<>();
        List<Map<String, Object>> boundContributorEntities = new ArrayList<>();
        List<Map<String, Object>> boundPublisherEntities = new ArrayList<>();
        List<RoCratePreview.ModuleRow> previewModules = new ArrayList<>();
        Map<String, List<String>> previewImportEdges = new LinkedHashMap<>();
        if (!rootResolvedImports.isEmpty()) {
            previewImportEdges.put(rootOntologyId, rootResolvedImports);
        }
        for (BoundOntology module : bound) {
            OntologySnapshot extra = module.snapshot();
            String moduleId = extra.ontologyIri();
            if (moduleId != null && ontologyEntityIds.add(moduleId)) {
                CrateMetadataMapping.MappedMetadata extraMapped =
                        CrateMetadataMapping.map(extra, moduleFallback);
                String moduleDesc = resolveModuleDescription(moduleId, extraMapped, overrides);
                if (moduleDesc == null) {
                    metadataGaps.add(new MetadataGap(moduleId, "description", "absent", List.of()));
                } else {
                    resolvedDescriptions.put(moduleId, moduleDesc);
                }
                List<String> moduleImports = moduleResolvedImports.getOrDefault(moduleId, List.of());
                if (!moduleImports.isEmpty()) {
                    previewImportEdges.put(moduleId, moduleImports);
                }
                ontologyEntity(extra, extraMapped, moduleDesc, options, snapshotHash(extra),
                        moduleImports, false, graph);
                for (Map<String, Object> creator : extraMapped.creatorEntities()) {
                    extraContextualEntities.add(creator);
                    boundCreatorEntities.add(creator);
                }
                for (Map<String, Object> contributor : extraMapped.contributorEntities()) {
                    extraContextualEntities.add(contributor);
                    boundContributorEntities.add(contributor);
                }
                for (Map<String, Object> publisher : extraMapped.publisherEntities()) {
                    extraContextualEntities.add(publisher);
                    boundPublisherEntities.add(publisher);
                }
                if (extraMapped.licenseEntity() != null) {
                    extraContextualEntities.add(extraMapped.licenseEntity());
                }
                previewModules.add(new RoCratePreview.ModuleRow(
                        extraMapped.title() != null ? extraMapped.title() : moduleId,
                        module.relativePath(),
                        moduleId,
                        extra.versionIri(),
                        extra.axiomCount(),
                        extra.logicalAxiomCount(),
                        extra.signatureEntityCount(),
                        moduleDesc));
            }
        }
        // Merge FOAF/schema.org agent labels across root and all bound modules so an IRI
        // referenced in one module (e.g. an ORCID creator or publisher URL) resolves to its
        // human-readable name declared in a sibling contributors module.
        Map<String, String> sharedAgentLabels = new LinkedHashMap<>(snapshot.agentLabels());
        for (BoundOntology module : bound) {
            for (Map.Entry<String, String> entry : module.snapshot().agentLabels().entrySet()) {
                sharedAgentLabels.putIfAbsent(entry.getKey(), entry.getValue());
            }
        }
        enrichAgentEntityNames(mapped.creatorEntities(), sharedAgentLabels);
        enrichAgentEntityNames(mapped.contributorEntities(), sharedAgentLabels);
        enrichAgentEntityNames(mapped.publisherEntities(), sharedAgentLabels);

        // Populate root ./ author, contributor, and publisher: prefer root annotations,
        // falling back to unique bound-module agents for multi-ontology umbrella roots.
        enrichAgentEntityNames(boundCreatorEntities, sharedAgentLabels);
        enrichAgentEntityNames(boundContributorEntities, sharedAgentLabels);
        enrichAgentEntityNames(boundPublisherEntities, sharedAgentLabels);
        enrichAgentEntityNames(extraContextualEntities, sharedAgentLabels);

        List<Map<String, Object>> effectiveRootAuthors = !mapped.creatorEntities().isEmpty()
                ? mapped.creatorEntities() : dedupeEntitiesById(boundCreatorEntities);
        Set<String> rootAuthorIds = new LinkedHashSet<>();
        for (Map<String, Object> author : effectiveRootAuthors) {
            rootAuthorIds.add(String.valueOf(author.get("@id")));
        }
        List<Map<String, Object>> effectiveRootContributors = (!mapped.contributorEntities().isEmpty()
                ? mapped.contributorEntities() : dedupeEntitiesById(boundContributorEntities))
                .stream()
                .filter(e -> !rootAuthorIds.contains(String.valueOf(e.get("@id"))))
                .toList();
        List<Map<String, Object>> effectiveRootPublishers = !mapped.publisherEntities().isEmpty()
                ? mapped.publisherEntities() : dedupeEntitiesById(boundPublisherEntities);
        putAgentRefs(root, "author", effectiveRootAuthors);
        putAgentRefs(root, "contributor", effectiveRootContributors);
        putAgentRefs(root, "publisher", effectiveRootPublishers);
        putAgentRefs(root, "maintainer", mapped.maintainerEntities());
        if (mapped.contactPointEntity() != null) {
            String contactId = String.valueOf(mapped.contactPointEntity().get("@id"));
            root.put("contactPoint", ref(contactId));
            for (Map<String, Object> publisher : effectiveRootPublishers) {
                publisher.putIfAbsent("contactPoint", ref(contactId));
            }
        }
        for (ImportedOntologyRow row : snapshot.importsClosure()) {
            String key = importKey(row);
            if (!"root".equals(row.role()) && key != null && ontologyEntityIds.add(key)) {
                graph.add(importEntity(row));
            }
        }
        for (String extraImportId : extraDetachedImportIds) {
            if (ontologyEntityIds.add(extraImportId)) {
                graph.add(importEntity(new ImportedOntologyRow(
                        extraImportId, null, null, "direct", 1, false)));
            }
        }

        // Root File entity + bound module File entities (deduped by relative path).
        Set<String> emittedFileIds = new LinkedHashSet<>();
        Map<String, Object> artifact = new LinkedHashMap<>();
        artifact.put("@id", options.rootArtifact());
        artifact.put("@type", "File");
        artifact.put("name", options.rootArtifact());
        if (options.rootArtifactMediaType() != null) {
            artifact.put("encodingFormat", options.rootArtifactMediaType());
        }
        if (options.rootArtifactBytes() != null) {
            artifact.put("contentSize", Long.toString(options.rootArtifactBytes()));
        }
        if (options.rootArtifactSha256() != null) {
            artifact.put(RoCrateOntologyExtension.SHA256_KEY,
                    stripSha256Prefix(options.rootArtifactSha256()));
        }
        artifact.put("about", ref(rootOntologyId));
        graph.add(artifact);
        emittedFileIds.add(options.rootArtifact());

        List<String> boundFilePaths = new ArrayList<>();
        for (BoundOntology module : bound) {
            String path = module.relativePath();
            if (path == null || !emittedFileIds.add(path)) {
                continue;
            }
            Map<String, Object> fileEntity = new LinkedHashMap<>();
            fileEntity.put("@id", path);
            fileEntity.put("@type", "File");
            fileEntity.put("name", path);
            if (module.encodingFormat() != null) {
                fileEntity.put("encodingFormat", module.encodingFormat());
            }
            if (module.bytes() != null) {
                fileEntity.put("contentSize", Long.toString(module.bytes()));
            }
            if (module.sha256() != null) {
                fileEntity.put(RoCrateOntologyExtension.SHA256_KEY,
                        stripSha256Prefix(module.sha256()));
            }
            if (module.snapshot().ontologyIri() != null) {
                fileEntity.put("about", ref(module.snapshot().ontologyIri()));
            }
            graph.add(fileEntity);
            boundFilePaths.add(path);
        }

        for (AttachedFile file : attached == null ? List.<AttachedFile>of() : attached) {
            if (!emittedFileIds.add(file.path())) {
                continue;
            }
            Map<String, Object> entity = new LinkedHashMap<>();
            entity.put("@id", file.path());
            entity.put("@type", "File");
            entity.put("name", file.path());
            if (file.encodingFormat() != null) {
                entity.put("encodingFormat", file.encodingFormat());
            }
            entity.put("contentSize", Long.toString(file.bytes()));
            if (file.sha256() != null) {
                entity.put(RoCrateOntologyExtension.SHA256_KEY, stripSha256Prefix(file.sha256()));
            }
            graph.add(entity);
        }

        String preview = RoCratePreview.render(snapshot, mapped, rootDesc.text(),
                agentDisplayNames(effectiveRootAuthors),
                agentDisplayNames(effectiveRootContributors),
                agentDisplayNames(effectiveRootPublishers),
                options, attached == null ? List.of() : attached, previewModules,
                previewImportEdges, boundOntologyIds);
        Map<String, Object> previewEntity = new LinkedHashMap<>();
        previewEntity.put("@id", PREVIEW_FILE);
        previewEntity.put("@type", "CreativeWork");
        previewEntity.put("name", PREVIEW_FILE);
        previewEntity.put("about", ref("./"));
        previewEntity.put("encodingFormat", "text/html");
        previewEntity.put("contentSize",
                Long.toString(preview.getBytes(StandardCharsets.UTF_8).length));
        previewEntity.put(RoCrateOntologyExtension.SHA256_KEY, sha256(preview));
        graph.add(previewEntity);

        Set<String> emittedContextualIds = new LinkedHashSet<>();
        for (Map<String, Object> creator : mapped.creatorEntities()) {
            if (emittedContextualIds.add(String.valueOf(creator.get("@id")))) {
                graph.add(creator);
            }
        }
        for (Map<String, Object> contributor : mapped.contributorEntities()) {
            if (emittedContextualIds.add(String.valueOf(contributor.get("@id")))) {
                graph.add(contributor);
            }
        }
        for (Map<String, Object> publisher : mapped.publisherEntities()) {
            if (emittedContextualIds.add(String.valueOf(publisher.get("@id")))) {
                graph.add(publisher);
            }
        }
        for (Map<String, Object> maintainer : mapped.maintainerEntities()) {
            if (emittedContextualIds.add(String.valueOf(maintainer.get("@id")))) {
                graph.add(maintainer);
            }
        }
        for (Map<String, Object> affiliation : mapped.affiliationEntities()) {
            if (emittedContextualIds.add(String.valueOf(affiliation.get("@id")))) {
                graph.add(affiliation);
            }
        }
        for (Map<String, Object> citation : mapped.citationEntities()) {
            if (emittedContextualIds.add(String.valueOf(citation.get("@id")))) {
                graph.add(citation);
            }
        }
        for (Map<String, Object> funder : mapped.funderEntities()) {
            if (emittedContextualIds.add(String.valueOf(funder.get("@id")))) {
                graph.add(funder);
            }
        }
        for (Map<String, Object> grant : mapped.grantEntities()) {
            if (emittedContextualIds.add(String.valueOf(grant.get("@id")))) {
                graph.add(grant);
            }
        }
        if (mapped.licenseEntity() != null
                && emittedContextualIds.add(String.valueOf(mapped.licenseEntity().get("@id")))) {
            graph.add(mapped.licenseEntity());
        }
        if (mapped.contactPointEntity() != null
                && emittedContextualIds.add(String.valueOf(mapped.contactPointEntity().get("@id")))) {
            graph.add(mapped.contactPointEntity());
        }
        for (Map<String, Object> contextual : extraContextualEntities) {
            if (emittedContextualIds.add(String.valueOf(contextual.get("@id")))) {
                graph.add(contextual);
            }
        }

        Map<String, Object> action = new LinkedHashMap<>();
        action.put("@id", options.actionId());
        action.put("@type", "CreateAction");
        action.put("name", options.actionName());
        action.put("endTime", options.actionEndTime());
        action.put("instrument", ref(TOOL_ID));
        if (!mapped.creatorEntities().isEmpty()) {
            List<Map<String, Object>> agents = new ArrayList<>();
            for (Map<String, Object> creator : mapped.creatorEntities()) {
                agents.add(ref(String.valueOf(creator.get("@id"))));
            }
            action.put("agent", agents.size() == 1 ? agents.get(0) : agents);
        }
        List<Map<String, Object>> results = new ArrayList<>();
        results.add(ref(options.rootArtifact()));
        for (String boundPath : boundFilePaths) {
            results.add(ref(boundPath));
        }
        for (AttachedFile file : attached == null ? List.<AttachedFile>of() : attached) {
            if (!options.rootArtifact().equals(file.path()) && !boundFilePaths.contains(file.path())) {
                results.add(ref(file.path()));
            }
        }
        results.add(ref(PREVIEW_FILE));
        results.add(ref(rootOntologyId));
        action.put("result", results);
        graph.add(action);

        if (snapshot.qc() != null) {
            graph.add(qcActionEntity(snapshot.qc(), options, rootOntologyId, qcStageRefs));
        }

        Map<String, Object> tool = new LinkedHashMap<>();
        tool.put("@id", TOOL_ID);
        tool.put("@type", "SoftwareApplication");
        tool.put("name", "protege-mcp");
        tool.put("url", TOOL_ID);
        if (options.toolVersion() != null && !options.toolVersion().isBlank()
                && !"0.0.0".equals(options.toolVersion())) {
            tool.put("version", options.toolVersion());
        }
        graph.add(tool);

        Map<String, Object> crate = new LinkedHashMap<>();
        crate.put("@context", List.of(version.context(),
                RoCrateOntologyExtension.prefixMapObject()));
        crate.put("@graph", graph);

        RoCrateProjectProfile profile = new RoCrateProjectProfile(options.projectId(),
                options.rootArtifact(), rootOntologyId, options.profileIri(),
                options.additionalProfiles(), options.ontologySpecificationIri());
        return new GeneratedCrate(crate, preview, profile, version, hash, qcStatus,
                metadataGaps, resolvedDescriptions);
    }

    private record ResolvedDescription(String text, String source, boolean fallbackGenerated) {
    }

    private static ResolvedDescription resolveRootDescription(
            CrateMetadataMapping.MappedMetadata mapped, DescriptionOverrides overrides,
            String syntheticFallback, String ontologyIri, String projectId) {
        if (overrides.overrideExisting() && overrides.rootDescription() != null) {
            return new ResolvedDescription(overrides.rootDescription(), "caller_override", false);
        }
        if (mapped.description() != null && isHeaderSource(mapped.descriptionSource())) {
            return new ResolvedDescription(mapped.description(), mapped.descriptionSource(), false);
        }
        if (mapped.description() != null) {
            return new ResolvedDescription(mapped.description(), mapped.descriptionSource(), false);
        }
        if (overrides.rootDescription() != null) {
            return new ResolvedDescription(overrides.rootDescription(), "caller", false);
        }
        String preserved = overrides.preservedDescriptions().get("./");
        if (preserved != null && !isSyntheticRootFallback(preserved, ontologyIri, projectId)) {
            return new ResolvedDescription(preserved, "preserved_crate", false);
        }
        return new ResolvedDescription(syntheticFallback, "fallback_generated", true);
    }

    private static String resolveRootOntologyDescription(String rootOntologyId,
            ResolvedDescription rootDesc, CrateMetadataMapping.MappedMetadata mapped,
            DescriptionOverrides overrides, String ontologyIri, String projectId) {
        String explicitModule = overrides.moduleDescriptions().get(rootOntologyId);
        if (overrides.overrideExisting() && explicitModule != null) {
            return explicitModule;
        }
        if (overrides.overrideExisting() && overrides.rootDescription() != null) {
            return overrides.rootDescription();
        }
        if (mapped.description() != null && isHeaderSource(mapped.descriptionSource())) {
            return mapped.description();
        }
        if (mapped.description() != null) {
            return mapped.description();
        }
        if (explicitModule != null) {
            return explicitModule;
        }
        if (overrides.rootDescription() != null) {
            return overrides.rootDescription();
        }
        String preserved = overrides.preservedDescriptions().get(rootOntologyId);
        if (preserved != null && !isSyntheticRootFallback(preserved, ontologyIri, projectId)) {
            return preserved;
        }
        return rootDesc.fallbackGenerated() ? null : rootDesc.text();
    }

    private static String resolveModuleDescription(String moduleId,
            CrateMetadataMapping.MappedMetadata mapped, DescriptionOverrides overrides) {
        String explicit = overrides.moduleDescriptions().get(moduleId);
        if (overrides.overrideExisting() && explicit != null) {
            return explicit;
        }
        if (mapped.description() != null) {
            return mapped.description();
        }
        if (explicit != null) {
            return explicit;
        }
        return overrides.preservedDescriptions().get(moduleId);
    }

    private static boolean isHeaderSource(String source) {
        return "dcterms:description".equals(source)
                || "dc:description".equals(source)
                || "dcterms:abstract".equals(source)
                || "rdfs:comment".equals(source);
    }

    private static void enrichAgentEntityNames(List<Map<String, Object>> entities,
            Map<String, String> sharedAgentLabels) {
        if (entities == null || sharedAgentLabels.isEmpty()) {
            return;
        }
        for (Map<String, Object> entity : entities) {
            if (entity.get("name") == null && entity.get("@id") instanceof String id) {
                String resolved = sharedAgentLabels.get(id);
                if (resolved != null && !resolved.isBlank()) {
                    entity.put("name", resolved);
                }
            }
        }
    }

    private static List<Map<String, Object>> dedupeEntitiesById(List<Map<String, Object>> list) {
        List<Map<String, Object>> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (Map<String, Object> entity : list) {
            String id = String.valueOf(entity.get("@id"));
            if (seen.add(id)) {
                out.add(entity);
            }
        }
        return out;
    }

    private static void putAgentRefs(Map<String, Object> target, String key,
            List<Map<String, Object>> agents) {
        if (agents == null || agents.isEmpty()) {
            return;
        }
        List<Map<String, Object>> refs = new ArrayList<>();
        for (Map<String, Object> agent : agents) {
            refs.add(ref(String.valueOf(agent.get("@id"))));
        }
        target.put(key, refs.size() == 1 ? refs.get(0) : refs);
    }

    private static List<String> agentDisplayNames(List<Map<String, Object>> agents) {
        List<String> names = new ArrayList<>();
        for (Map<String, Object> agent : agents) {
            Object name = agent.get("name");
            Object id = agent.get("@id");
            if (name instanceof String s && !s.isBlank()) {
                names.add(s);
            } else if (id instanceof String s && !s.isBlank()) {
                names.add(s);
            }
        }
        return names;
    }

    /** Policy fallback for sub-modules: inherit project license/creator, never root title/description. */
    private static CrateMetadataMapping.PolicyFallback modulePolicyFallback(
            CrateMetadataMapping.PolicyFallback rootFallback) {
        if (rootFallback == null || rootFallback.values().isEmpty()) {
            return CrateMetadataMapping.PolicyFallback.none();
        }
        Map<String, Object> filtered = new LinkedHashMap<>();
        if (rootFallback.values().containsKey("license")) {
            filtered.put("license", rootFallback.values().get("license"));
        }
        if (rootFallback.values().containsKey("creator")) {
            filtered.put("creator", rootFallback.values().get("creator"));
        }
        return filtered.isEmpty() ? CrateMetadataMapping.PolicyFallback.none()
                : new CrateMetadataMapping.PolicyFallback(filtered);
    }

    private static Map<String, String> buildVersionToCanonicalMap(OntologySnapshot root,
            List<BoundOntology> bound) {
        Map<String, String> map = new LinkedHashMap<>();
        if (root.ontologyIri() != null && root.versionIri() != null) {
            map.put(root.versionIri(), root.ontologyIri());
        }
        for (ImportedOntologyRow row : root.importsClosure()) {
            if (row.ontologyIri() != null && row.versionIri() != null) {
                map.putIfAbsent(row.versionIri(), row.ontologyIri());
            }
        }
        for (BoundOntology module : bound) {
            OntologySnapshot s = module.snapshot();
            if (s.ontologyIri() != null && s.versionIri() != null) {
                map.put(s.versionIri(), s.ontologyIri());
            }
        }
        return map;
    }

    private static List<String> resolveDirectImports(OntologySnapshot snapshot,
            Map<String, String> versionToCanonical) {
        Set<String> resolved = new LinkedHashSet<>();
        for (String raw : snapshot.directImports()) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String canonical = versionToCanonical.getOrDefault(raw, raw);
            if (!canonical.equals(snapshot.ontologyIri())) {
                resolved.add(canonical);
            }
        }
        List<String> sorted = new ArrayList<>(resolved);
        sorted.sort(java.util.Comparator.naturalOrder());
        return sorted;
    }

    private static void collectExtraDetachedImports(List<String> resolvedImports,
            Set<String> boundOntologyIds, Set<String> closureImportIds, Set<String> out) {
        for (String target : resolvedImports) {
            if (!boundOntologyIds.contains(target) && !closureImportIds.contains(target)) {
                out.add(target);
            }
        }
    }

    private static void addUniquePart(List<Map<String, Object>> hasPart, Set<String> seen, String id) {
        if (id != null && !id.isBlank() && seen.add(id)) {
            hasPart.add(ref(id));
        }
    }

    private static String stripSha256Prefix(String digest) {
        return digest.startsWith("sha256:") ? digest.substring(7) : digest;
    }

    private static Map<String, Object> qcActionEntity(OntologySnapshot.QcEvidence qc,
            Options options, String rootOntologyId, List<Map<String, Object>> stageRefs) {
        Map<String, Object> qcAction = new LinkedHashMap<>();
        qcAction.put("@id", QC_ACTION_ID);
        qcAction.put("@type", "AssessAction");
        qcAction.put("name", "OWL ontology project QC");
        qcAction.put("actionStatus", "pass".equals(qc.gate())
                ? "http://schema.org/CompletedActionStatus"
                : "http://schema.org/FailedActionStatus");
        qcAction.put("endTime", options.actionEndTime());
        qcAction.put("instrument", ref(TOOL_ID));
        qcAction.put("object", ref(rootOntologyId));
        if (!stageRefs.isEmpty()) {
            qcAction.put("result", stageRefs);
        }
        return qcAction;
    }

    /**
     * Ontology Dataset for an anonymous snapshot, keyed by the local contextual identifier
     * {@code #ontology} so it does not collide with the File entity and satisfies RO-Crate
     * local-entity rules (no non-existent local file path in {@code @id}).
     */
    private static List<Map<String, Object>> anonymousOntologyEntity(OntologySnapshot snapshot,
            CrateMetadataMapping.MappedMetadata mapped, String resolvedDescription,
            Options options, String hash, List<String> resolvedImports,
            List<Map<String, Object>> graph) {
        Map<String, Object> entity = new LinkedHashMap<>();
        entity.put("@id", "#ontology");
        entity.put("@type", "Dataset");
        entity.put("name", mapped.title() != null ? mapped.title() : options.rootArtifact());
        if (resolvedDescription != null) {
            entity.put("description", resolvedDescription);
        }
        if (mapped.versionInfo() != null) {
            entity.put(OWL_VERSION_INFO, mapped.versionInfo());
        }
        entity.put("conformsTo", ref(options.ontologySpecificationIri()));
        entity.put(RoCrateOntologyExtension.AXIOM_COUNT_KEY, snapshot.axiomCount());
        entity.put(RoCrateOntologyExtension.LOGICAL_AXIOM_COUNT_KEY, snapshot.logicalAxiomCount());
        entity.put(RoCrateOntologyExtension.SIGNATURE_ENTITY_COUNT_KEY, snapshot.signatureEntityCount());
        entity.put(RoCrateOntologyExtension.ONTOLOGY_ANNOTATION_COUNT_KEY, snapshot.ontologyAnnotationCount());
        entity.put(RoCrateOntologyExtension.ENTITY_TYPE_COUNTS_KEY, hoistEntityTypeCounts(entity, snapshot, graph));
        entity.put(RoCrateOntologyExtension.DIRECT_IMPORT_COUNT_KEY, snapshot.directImports().size());
        if (!resolvedImports.isEmpty()) {
            List<Map<String, Object>> importRefs = resolvedImports.stream()
                    .map(ProjectCrateGenerator::ref).toList();
            entity.put(RoCrateOntologyExtension.IMPORTS_KEY,
                    importRefs.size() == 1 ? importRefs.get(0) : importRefs);
        }
        entity.put(RoCrateOntologyExtension.SNAPSHOT_HASH_KEY, hash);
        List<Map<String, Object>> stageRefs = List.of();
        if (snapshot.qc() != null) {
            entity.put(RoCrateOntologyExtension.QC_STATUS_KEY,
                    RoCrateOntologyExtension.QC_STATUS_VERIFIED);
            stageRefs = addQc(entity, snapshot.qc(), graph);
        } else {
            entity.put(RoCrateOntologyExtension.QC_STATUS_KEY,
                    RoCrateOntologyExtension.QC_STATUS_NOT_RUN);
        }
        graph.add(entity);
        return stageRefs;
    }

    private static List<Map<String, Object>> ontologyEntity(OntologySnapshot snapshot,
            CrateMetadataMapping.MappedMetadata mapped, String resolvedDescription,
            Options options, String hash, List<String> resolvedImports, boolean isRootOntology,
            List<Map<String, Object>> graph) {
        Map<String, Object> entity = new LinkedHashMap<>();
        entity.put("@id", snapshot.ontologyIri());
        entity.put("@type", "Dataset");
        entity.put("name", mapped.title() != null ? mapped.title() : snapshot.ontologyIri());
        if (resolvedDescription != null) {
            entity.put("description", resolvedDescription);
        }
        if (snapshot.versionIri() != null) {
            entity.put("version", snapshot.versionIri());
            entity.put(RoCrateOntologyExtension.VERSION_IRI_KEY, snapshot.versionIri());
        }
        if (mapped.versionInfo() != null) {
            entity.put(OWL_VERSION_INFO, mapped.versionInfo());
        }
        entity.put("conformsTo", ref(options.ontologySpecificationIri()));
        entity.put(RoCrateOntologyExtension.AXIOM_COUNT_KEY, snapshot.axiomCount());
        entity.put(RoCrateOntologyExtension.LOGICAL_AXIOM_COUNT_KEY, snapshot.logicalAxiomCount());
        entity.put(RoCrateOntologyExtension.SIGNATURE_ENTITY_COUNT_KEY, snapshot.signatureEntityCount());
        entity.put(RoCrateOntologyExtension.ONTOLOGY_ANNOTATION_COUNT_KEY, snapshot.ontologyAnnotationCount());
        entity.put(RoCrateOntologyExtension.ENTITY_TYPE_COUNTS_KEY, hoistEntityTypeCounts(entity, snapshot, graph));
        entity.put(RoCrateOntologyExtension.DIRECT_IMPORT_COUNT_KEY, snapshot.directImports().size());
        if (!resolvedImports.isEmpty()) {
            List<Map<String, Object>> importRefs = resolvedImports.stream()
                    .map(ProjectCrateGenerator::ref).toList();
            entity.put(RoCrateOntologyExtension.IMPORTS_KEY,
                    importRefs.size() == 1 ? importRefs.get(0) : importRefs);
        }
        entity.put(RoCrateOntologyExtension.SNAPSHOT_HASH_KEY, hash);
        putAgentRefs(entity, "creator", mapped.creatorEntities());
        putAgentRefs(entity, "contributor", mapped.contributorEntities());
        putAgentRefs(entity, "publisher", mapped.publisherEntities());
        List<Map<String, Object>> stageRefs = List.of();
        if (snapshot.qc() != null) {
            entity.put(RoCrateOntologyExtension.QC_STATUS_KEY,
                    RoCrateOntologyExtension.QC_STATUS_VERIFIED);
            stageRefs = addQc(entity, snapshot.qc(), graph);
        } else if (isRootOntology) {
            entity.put(RoCrateOntologyExtension.QC_STATUS_KEY,
                    RoCrateOntologyExtension.QC_STATUS_NOT_RUN);
        }
        graph.add(entity);
        return stageRefs;
    }

    private static List<Map<String, Object>> hoistEntityTypeCounts(Map<String, Object> parent,
            OntologySnapshot snapshot, List<Map<String, Object>> graph) {
        String parentId = hoistBase(String.valueOf(parent.get("@id")));
        List<Map<String, Object>> refs = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : snapshot.entityTypeCounts().entrySet()) {
            String id = parentId + "#entity-type-count-" + entry.getKey();
            refs.add(ref(id));
            Map<String, Object> countEntity = new LinkedHashMap<>();
            countEntity.put("@id", id);
            countEntity.put("@type", "PropertyValue");
            countEntity.put("name", entry.getKey());
            countEntity.put("value", entry.getValue());
            graph.add(countEntity);
        }
        return refs;
    }

    private static String hoistBase(String parentId) {
        int hash = parentId.indexOf('#');
        return hash < 0 ? parentId : parentId.substring(0, hash);
    }

    private static List<Map<String, Object>> addQc(Map<String, Object> entity,
            OntologySnapshot.QcEvidence qc, List<Map<String, Object>> graph) {
        if (qc.gate() != null) {
            entity.put(RoCrateOntologyExtension.QC_GATE_KEY, qc.gate());
        }
        String parentId = hoistBase(String.valueOf(entity.get("@id")));
        List<Map<String, Object>> stageRefs = new ArrayList<>();
        for (int i = 0; i < qc.stages().size(); i++) {
            OntologySnapshot.QcEvidence.StageEvidence stage = qc.stages().get(i);
            String id = parentId + "#qc-stage-" + i;
            stageRefs.add(ref(id));
            Map<String, Object> stageEntity = new LinkedHashMap<>();
            stageEntity.put("@id", id);
            stageEntity.put("@type", "PropertyValue");
            stageEntity.put("name", stage.stage());
            stageEntity.put("value", stage.status());
            stageEntity.put(RoCrateOntologyExtension.STAGE_FINDING_COUNT_KEY, stage.findingCount());
            if (stage.message() != null) {
                stageEntity.put("description", stage.message());
            }
            graph.add(stageEntity);
        }
        if (!stageRefs.isEmpty()) {
            entity.put(RoCrateOntologyExtension.QC_STAGES_KEY, stageRefs);
        }
        List<String> ran = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        for (OntologySnapshot.QcEvidence.StageEvidence stage : qc.stages()) {
            if ("skipped".equals(stage.status())) {
                skipped.add(stage.stage());
            } else {
                ran.add(stage.stage());
            }
        }
        entity.put(RoCrateOntologyExtension.QC_STAGES_RAN_KEY, ran);
        entity.put(RoCrateOntologyExtension.QC_STAGES_SKIPPED_KEY, skipped);
        entity.put(RoCrateOntologyExtension.QC_FINDING_COUNT_KEY, qc.findingCount());
        if (qc.semanticFingerprint() != null) {
            entity.put(RoCrateOntologyExtension.SEMANTIC_FINGERPRINT_KEY, qc.semanticFingerprint());
        }
        if (qc.rdfDatasetFingerprint() != null) {
            entity.put(RoCrateOntologyExtension.RDF_DATASET_FINGERPRINT_KEY, String.valueOf(qc.rdfDatasetFingerprint()));
        }
        if (qc.policySha256() != null) {
            entity.put(RoCrateOntologyExtension.POLICY_SHA256_KEY, qc.policySha256());
        }
        if (qc.reasoner() != null) {
            entity.put(RoCrateOntologyExtension.REASONER_KEY, qc.reasoner());
        }
        if (qc.releaseStable() != null) {
            entity.put(RoCrateOntologyExtension.RELEASE_STABLE_KEY, qc.releaseStable());
        }
        return stageRefs;
    }

    /** The @id an import-closure row is emitted under: ontology IRI, else version, else document. */
    private static String importKey(ImportedOntologyRow row) {
        return row.ontologyIri() != null ? row.ontologyIri()
                : row.versionIri() != null ? row.versionIri() : row.documentIri();
    }

    private static Map<String, Object> importEntity(ImportedOntologyRow row) {
        Map<String, Object> entity = new LinkedHashMap<>();
        entity.put("@id", importKey(row));
        entity.put("@type", "Dataset");
        entity.put("name", entity.get("@id"));
        if (row.versionIri() != null) {
            entity.put("version", row.versionIri());
            entity.put(RoCrateOntologyExtension.VERSION_IRI_KEY, row.versionIri());
        }
        entity.put(RoCrateOntologyExtension.IMPORT_ROLE_KEY, row.role());
        entity.put(RoCrateOntologyExtension.IMPORT_DEPTH_KEY, row.depth());
        entity.put(RoCrateOntologyExtension.DETACHED_KEY, true);
        return entity;
    }

    /**
     * Hash of the snapshot's identity, counts, ontology-header annotation values, and
     * QC evidence, for drift detection.
     */
    public static String snapshotHash(OntologySnapshot snapshot) {
        StringBuilder material = new StringBuilder();
        material.append(snapshot.ontologyIri()).append('\n')
                .append(snapshot.versionIri()).append('\n')
                .append(snapshot.axiomCount()).append('\n')
                .append(snapshot.logicalAxiomCount()).append('\n')
                .append(snapshot.signatureEntityCount()).append('\n')
                .append(snapshot.ontologyAnnotationCount()).append('\n')
                .append(snapshot.entityTypeCounts()).append('\n')
                .append(snapshot.directImports()).append('\n')
                .append(snapshot.importsClosure().stream().map(ImportedOntologyRow::toMap).toList());
        if (!snapshot.annotations().isEmpty()) {
            material.append('\n').append("annotations=").append(snapshot.annotations());
        }
        if (snapshot.qc() != null) {
            OntologySnapshot.QcEvidence qc = snapshot.qc();
            material.append('\n').append("qc=").append(qc.gate()).append('|')
                    .append(qc.stages()).append('|')
                    .append(qc.stagesRan()).append('|')
                    .append(qc.stagesSkipped()).append('|')
                    .append(qc.findingCount()).append('|')
                    .append(qc.semanticFingerprint()).append('|')
                    .append(qc.rdfDatasetFingerprint()).append('|')
                    .append(qc.policySha256()).append('|')
                    .append(qc.reasoner()).append('|')
                    .append(qc.releaseStable());
        }
        return sha256(material.toString());
    }

    public static String sha256(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : digest) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public static String toJson(Map<String, Object> crate) {
        try {
            return ContractJson.mapper().copy()
                    .enable(SerializationFeature.INDENT_OUTPUT)
                    .writeValueAsString(crate) + "\n";
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("could not render project crate", e);
        }
    }

    private static String profileDisplayName(String profileIri) {
        if (ProjectInteroperability.PROFILE_IRI.equals(profileIri)) {
            return ProjectInteroperability.PROFILE_NAME;
        }
        if (ProjectInteroperability.RELEASE_PROFILE.equals(profileIri)) {
            return ProjectInteroperability.RELEASE_PROFILE_NAME;
        }
        return profileIri;
    }

    private static String profileVersion(String profileIri) {
        if (ProjectInteroperability.PROFILE_IRI.equals(profileIri)) {
            return ProjectInteroperability.PROFILE_VERSION;
        }
        if (ProjectInteroperability.RELEASE_PROFILE.equals(profileIri)) {
            return ProjectInteroperability.RELEASE_PROFILE_VERSION;
        }
        return null;
    }

    private static Map<String, Object> ref(String id) {
        Map<String, Object> ref = new LinkedHashMap<>();
        ref.put("@id", id);
        return ref;
    }
}
