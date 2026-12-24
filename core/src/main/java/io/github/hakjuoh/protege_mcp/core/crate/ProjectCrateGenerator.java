package io.github.hakjuoh.protege_mcp.core.crate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
 * Dataset entity keyed by ontology IRI with the additive content extension, detached
 * import-closure Dataset entities, creator/license contextual entities, a preview
 * CreativeWork contextual entity, and a CreateAction provenance record. QC properties
 * appear only when the snapshot carries QC evidence.
 */
public final class ProjectCrateGenerator {

    public static final String PREVIEW_FILE = "ro-crate-preview.html";
    public static final String TOOL_ID = "https://github.com/hakjuoh/protege-mcp";
    // Extension properties are emitted in compact prefix:local form, bound by the
    // fixed prefix map appended to @context (see RoCrateOntologyExtension.PREFIX_MAP);
    // full-IRI property keys would be rejected by external validators as unexpected
    // compaction keys. The compact constants are the single source shared with the
    // validator and drift detection.
    private static final String OWL_VERSION_INFO = RoCrateOntologyExtension.OWL_VERSION_INFO_KEY;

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

    /** Default media type for a root artifact by file extension; null when unknown. */
    public static String defaultMediaType(String artifact) {
        if (artifact == null) return null;
        String lower = artifact.toLowerCase(java.util.Locale.ROOT);
        if (lower.endsWith(".ttl")) return "text/turtle";
        if (lower.endsWith(".owl") || lower.endsWith(".rdf")) return "application/rdf+xml";
        if (lower.endsWith(".jsonld")) return "application/ld+json";
        if (lower.endsWith(".nt")) return "application/n-triples";
        if (lower.endsWith(".nq")) return "application/n-quads";
        return null;
    }

    /** The generated crate: metadata graph, preview HTML, and the validation profile it satisfies. */
    public record GeneratedCrate(Map<String, Object> metadata, String previewHtml,
            RoCrateProjectProfile profile, RoCrateVersion version, String snapshotHash) {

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
        return generate(snapshot, options, policy, attached, List.of());
    }

    /** Generate over a root snapshot plus additional bound-ontology snapshots (multi-ontology). */
    public static GeneratedCrate generate(OntologySnapshot snapshot, Options options,
            CrateMetadataMapping.PolicyFallback policy, List<AttachedFile> attached,
            List<OntologySnapshot> extraSnapshots) {
        if (snapshot == null || options == null) {
            throw new IllegalArgumentException("snapshot and options are required");
        }
        List<OntologySnapshot> extras = extraSnapshots == null ? List.of() : extraSnapshots;
        CrateMetadataMapping.PolicyFallback fallback = policy == null
                ? CrateMetadataMapping.PolicyFallback.none() : policy;
        CrateMetadataMapping.MappedMetadata mapped = CrateMetadataMapping.map(snapshot, fallback);
        String hash = snapshotHash(snapshot);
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
        // RO-Crate requires a root description; when no annotation/policy supplies one,
        // state only the factual root identity rather than inventing prose.
        root.put("description", mapped.description() != null ? mapped.description()
                : snapshot.ontologyIri() != null
                        ? "Ontology project rooted at " + snapshot.ontologyIri() + "."
                        : "Ontology project " + options.projectId() + ".");
        root.put("datePublished", options.datePublished());
        if (mapped.license() != null) {
            root.put("license", mapped.license());
        }
        root.put("identifier", options.projectId());
        List<Map<String, Object>> conforms = new ArrayList<>();
        conforms.add(ref(options.profileIri()));
        for (String extra : options.additionalProfiles()) {
            conforms.add(ref(extra));
        }
        root.put("conformsTo", conforms.size() == 1 ? conforms.get(0) : conforms);
        List<Map<String, Object>> hasPart = new ArrayList<>();
        // Ontology IRIs already emitted as graph entities, in emission order. A bound
        // extra ontology that the root also imports must produce one entity and one
        // hasPart entry, not a duplicate @id.
        java.util.LinkedHashSet<String> emittedOntologyIds = new java.util.LinkedHashSet<>();
        hasPart.add(ref(options.rootArtifact()));
        if (snapshot.ontologyIri() != null) {
            hasPart.add(ref(snapshot.ontologyIri()));
            emittedOntologyIds.add(snapshot.ontologyIri());
        }
        for (ImportedOntologyRow row : snapshot.importsClosure()) {
            if (!"root".equals(row.role())) {
                String key = importKey(row);
                if (key != null && emittedOntologyIds.add(key)) {
                    hasPart.add(ref(key));
                }
            }
        }
        for (OntologySnapshot extra : extras) {
            if (extra.ontologyIri() != null && emittedOntologyIds.add(extra.ontologyIri())) {
                hasPart.add(ref(extra.ontologyIri()));
            }
        }
        for (AttachedFile file : attached == null ? List.<AttachedFile>of() : attached) {
            hasPart.add(ref(file.path()));
        }
        // The preview is a Contextual Entity (see below), not a File Data Entity, so
        // it is deliberately NOT listed in root hasPart: hasPart membership would
        // trigger the RECOMMENDED-against preview listing, and omitting a File entity
        // from hasPart would be an orphan-File failure. Provenance linkage stays on
        // the CreateAction result instead.
        root.put("hasPart", hasPart);
        if (!mapped.creatorEntities().isEmpty()) {
            List<Map<String, Object>> authors = new ArrayList<>();
            for (Map<String, Object> creator : mapped.creatorEntities()) {
                authors.add(ref(String.valueOf(creator.get("@id"))));
            }
            root.put("author", authors.size() == 1 ? authors.get(0) : authors);
        }
        root.put("mainEntity", ref(options.rootArtifact()));
        root.put(RoCrateOntologyExtension.SNAPSHOT_HASH_KEY, hash);
        graph.add(root);

        Map<String, Object> profileEntity = new LinkedHashMap<>();
        profileEntity.put("@id", options.profileIri());
        profileEntity.put("@type", version.formalProfiles() ? List.of("CreativeWork", "Profile")
                : "CreativeWork");
        profileEntity.put("name", "Protégé MCP ontology project profile");
        graph.add(profileEntity);
        for (String extra : options.additionalProfiles()) {
            Map<String, Object> extraEntity = new LinkedHashMap<>();
            extraEntity.put("@id", extra);
            extraEntity.put("@type", version.formalProfiles() ? List.of("CreativeWork", "Profile")
                    : "CreativeWork");
            extraEntity.put("name", extra);
            graph.add(extraEntity);
        }
        // Describe the ontology specification the ontology entities conform to, so the
        // conformsTo target resolves inside @graph. Deduped against the profile entities
        // above; the name is the well-known title only for the default OWL 2 IRI, and the
        // IRI itself for a custom one (never invented prose).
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

        // IRIs already emitted as ontology Dataset entities (root + extras).
        // Import-closure rows for these are covered by the fuller entity and
        // must not also emit a detached importEntity under the same @id.
        java.util.LinkedHashSet<String> ontologyEntityIds = new java.util.LinkedHashSet<>();
        if (snapshot.ontologyIri() != null) {
            ontologyEntity(snapshot, mapped, options, hash, graph);
            ontologyEntityIds.add(snapshot.ontologyIri());
        } else {
            // Anonymous ontology: describe it as a Dataset keyed by the root artifact's
            // relative path with a distinct id so the File entity below stays separate.
            anonymousOntologyEntity(snapshot, mapped, options, hash, graph);
        }
        // Contextual entities (creators, license) referenced from extra ontology
        // entities, collected here and appended after the file entities below.
        List<Map<String, Object>> extraContextualEntities = new ArrayList<>();
        for (OntologySnapshot extra : extras) {
            if (extra.ontologyIri() != null && ontologyEntityIds.add(extra.ontologyIri())) {
                CrateMetadataMapping.MappedMetadata extraMapped =
                        CrateMetadataMapping.map(extra, fallback);
                ontologyEntity(extra, extraMapped, options, snapshotHash(extra), graph);
                for (Map<String, Object> creator : extraMapped.creatorEntities()) {
                    extraContextualEntities.add(creator);
                }
                if (extraMapped.licenseEntity() != null) {
                    extraContextualEntities.add(extraMapped.licenseEntity());
                }
            }
        }
        for (ImportedOntologyRow row : snapshot.importsClosure()) {
            if (!"root".equals(row.role()) && !ontologyEntityIds.contains(importKey(row))) {
                graph.add(importEntity(row));
            }
        }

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
                    options.rootArtifactSha256().startsWith("sha256:")
                            ? options.rootArtifactSha256().substring(7)
                            : options.rootArtifactSha256());
        }
        if (snapshot.ontologyIri() != null) {
            artifact.put("about", ref(snapshot.ontologyIri()));
        } else {
            artifact.put("about", ref(options.rootArtifact() + "#ontology"));
        }
        graph.add(artifact);

        for (AttachedFile file : attached == null ? List.<AttachedFile>of() : attached) {
            Map<String, Object> entity = new LinkedHashMap<>();
            entity.put("@id", file.path());
            entity.put("@type", "File");
            entity.put("name", file.path());
            if (file.encodingFormat() != null) {
                entity.put("encodingFormat", file.encodingFormat());
            }
            entity.put("contentSize", Long.toString(file.bytes()));
            if (file.sha256() != null) {
                entity.put(RoCrateOntologyExtension.SHA256_KEY,
                        file.sha256().startsWith("sha256:")
                                ? file.sha256().substring(7) : file.sha256());
            }
            graph.add(entity);
        }

        String preview = RoCratePreview.render(snapshot, mapped, options,
                attached == null ? List.of() : attached);
        // The preview is a Contextual Entity, not a Data Entity: a CreativeWork about
        // the root, linked from provenance (the CreateAction result) rather than from
        // root hasPart. It keeps encodingFormat/contentSize/wfrun:sha256 so digest
        // tracking against the shipped ro-crate-preview.html file still works.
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

        java.util.LinkedHashSet<String> emittedContextualIds = new java.util.LinkedHashSet<>();
        for (Map<String, Object> creator : mapped.creatorEntities()) {
            graph.add(creator);
            emittedContextualIds.add(String.valueOf(creator.get("@id")));
        }
        if (mapped.licenseEntity() != null) {
            graph.add(mapped.licenseEntity());
            emittedContextualIds.add(String.valueOf(mapped.licenseEntity().get("@id")));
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
        results.add(ref(PREVIEW_FILE));
        if (snapshot.ontologyIri() != null) {
            results.add(ref(snapshot.ontologyIri()));
        } else {
            results.add(ref(options.rootArtifact() + "#ontology"));
        }
        action.put("result", results);
        graph.add(action);

        Map<String, Object> tool = new LinkedHashMap<>();
        tool.put("@id", TOOL_ID);
        tool.put("@type", "SoftwareApplication");
        tool.put("name", "protege-mcp");
        tool.put("url", TOOL_ID);
        // Emit a version only when the runtime actually knows one; the "0.0.0"
        // sentinel marks an unknown version and must never be published as fact.
        if (options.toolVersion() != null && !options.toolVersion().isBlank()
                && !"0.0.0".equals(options.toolVersion())) {
            tool.put("version", options.toolVersion());
        }
        graph.add(tool);

        Map<String, Object> crate = new LinkedHashMap<>();
        // @context is the normative version context plus the single fixed prefix map
        // binding pmcp/wfrun/owl, so every extension property key expands through a
        // declared prefix instead of appearing as a full-IRI key.
        crate.put("@context", List.of(version.context(),
                RoCrateOntologyExtension.prefixMapObject()));
        crate.put("@graph", graph);

        RoCrateProjectProfile profile = new RoCrateProjectProfile(options.projectId(),
                options.rootArtifact(), snapshot.ontologyIri() == null
                        ? options.rootArtifact() + "#ontology" : snapshot.ontologyIri(),
                options.profileIri(), options.additionalProfiles(),
                options.ontologySpecificationIri());
        return new GeneratedCrate(crate, preview, profile, version, hash);
    }

    /**
     * Ontology Dataset for an anonymous snapshot, keyed by the root artifact's relative
     * path with a {@code #ontology} fragment so it does not collide with the File entity
     * for the same artifact. Carries the same content extension (counts, snapshot hash,
     * QC evidence) as a named ontology entity.
     */
    private static void anonymousOntologyEntity(OntologySnapshot snapshot,
            CrateMetadataMapping.MappedMetadata mapped, Options options, String hash,
            List<Map<String, Object>> graph) {
        Map<String, Object> entity = new LinkedHashMap<>();
        entity.put("@id", options.rootArtifact() + "#ontology");
        entity.put("@type", "Dataset");
        entity.put("name", mapped.title() != null ? mapped.title() : options.rootArtifact());
        if (mapped.description() != null) {
            entity.put("description", mapped.description());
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
        entity.put(RoCrateOntologyExtension.SNAPSHOT_HASH_KEY, hash);
        if (snapshot.qc() != null) {
            addQc(entity, snapshot.qc(), graph);
        }
        graph.add(entity);
    }

    private static void ontologyEntity(OntologySnapshot snapshot,
            CrateMetadataMapping.MappedMetadata mapped, Options options, String hash,
            List<Map<String, Object>> graph) {
        Map<String, Object> entity = new LinkedHashMap<>();
        entity.put("@id", snapshot.ontologyIri());
        entity.put("@type", "Dataset");
        entity.put("name", mapped.title() != null ? mapped.title() : snapshot.ontologyIri());
        if (mapped.description() != null) {
            entity.put("description", mapped.description());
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
        entity.put(RoCrateOntologyExtension.SNAPSHOT_HASH_KEY, hash);
        if (!mapped.creatorEntities().isEmpty()) {
            List<Map<String, Object>> creators = new ArrayList<>();
            for (Map<String, Object> creator : mapped.creatorEntities()) {
                creators.add(ref(String.valueOf(creator.get("@id"))));
            }
            entity.put("creator", creators.size() == 1 ? creators.get(0) : creators);
        }
        if (snapshot.qc() != null) {
            addQc(entity, snapshot.qc(), graph);
        }
        graph.add(entity);
    }

    /**
     * Hoist per-type counts into {@code PropertyValue} entities so {@code entityTypeCounts}
     * is a reference array, not an inline object graph. One entity per type, in source-map
     * iteration order, appended to the graph after the parent entity. The value is carried
     * under the context-mapped {@code value} term (schema.org/value); the bare {@code count}
     * key is undefined in every normative RO-Crate @context and JSON-LD expansion drops it.
     * Hoisted IDs anchor to the parent @id up to its first {@code #} so a fragment-bearing
     * parent (e.g. the anonymous {@code ontology.ttl#ontology}) yields a single fragment.
     */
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

    /** The hoisting anchor: the parent @id truncated at its first {@code #}. */
    private static String hoistBase(String parentId) {
        int hash = parentId.indexOf('#');
        return hash < 0 ? parentId : parentId.substring(0, hash);
    }

    private static void addQc(Map<String, Object> entity, OntologySnapshot.QcEvidence qc,
            List<Map<String, Object>> graph) {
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
            stageEntity.put("stage", stage.stage());
            stageEntity.put("status", stage.status());
            // findingCount is undefined in the normative RO-Crate @context, so it is
            // emitted in compact pmcp: form bound by the @context prefix map rather
            // than as a bare key that JSON-LD expansion would drop.
            stageEntity.put(RoCrateOntologyExtension.STAGE_FINDING_COUNT_KEY, stage.findingCount());
            graph.add(stageEntity);
        }
        if (!stageRefs.isEmpty()) {
            entity.put(RoCrateOntologyExtension.QC_STAGES_KEY, stageRefs);
        }
        // The profile validator requires qcStagesRan / qcStagesSkipped as arrays of stage
        // names (string arrays), not bare counts; preserve the counts in qcFindingCount.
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
    }

    /** The @id an import-closure row is emitted under: ontology IRI, else version, else document. */
    private static String importKey(ImportedOntologyRow row) {
        return row.ontologyIri() != null ? row.ontologyIri()
                : row.versionIri() != null ? row.versionIri() : row.documentIri();
    }

    private static Map<String, Object> importEntity(ImportedOntologyRow row) {
        Map<String, Object> entity = new LinkedHashMap<>();
        entity.put("@id", row.ontologyIri() != null ? row.ontologyIri()
                : row.versionIri() != null ? row.versionIri() : row.documentIri());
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
     * QC evidence, for drift detection. Annotation values and QC evidence feed crate
     * content (metadata mapping, QC properties), so a value-only edit must change the
     * hash; both sections are appended only when present, keeping the hash of a plain
     * snapshot byte-identical to the pre-0.9.0 form.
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

    private static Map<String, Object> ref(String id) {
        Map<String, Object> ref = new LinkedHashMap<>();
        ref.put("@id", id);
        return ref;
    }
}
