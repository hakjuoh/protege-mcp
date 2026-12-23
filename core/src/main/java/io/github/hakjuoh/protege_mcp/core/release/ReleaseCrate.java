package io.github.hakjuoh.protege_mcp.core.release;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.SerializationFeature;

import io.github.hakjuoh.protege_mcp.contracts.ContractJson;

/**
 * RO-Crate 1.1 {@code ro-crate-metadata.json} for a release bundle. There is no core RO-Crate
 * checksum property, so file digests use the precedented Workflow-Run-Crate term
 * {@code https://w3id.org/ro/terms/workflow-run#sha256}, declared in the crate's local
 * {@code @context}. Provenance is one schema.org {@code CreateAction} (inputs as {@code object}, the
 * tool as {@code instrument}, artifacts as {@code result}) — the RO-Crate idiom, not PROV terms. The
 * metadata descriptor's {@code conformsTo} names only the base spec; the self-describing
 * protege-mcp release profile is declared on the root {@code ./} entity, so a standard
 * RO-Crate reader accepts the crate and a protege-mcp reader can key off the profile.
 */
public final class ReleaseCrate {

    public static final String RO_CRATE_CONTEXT = "https://w3id.org/ro/crate/1.1/context";
    public static final String RO_CRATE_SPEC = "https://w3id.org/ro/crate/1.1";
    public static final String RELEASE_PROFILE =
            "https://hakjuoh.github.io/protege-mcp/crate/release/1.0";
    public static final String SHA256_TERM = "https://w3id.org/ro/terms/workflow-run#sha256";
    private static final String TOOL_ID = "https://github.com/hakjuoh/protege-mcp";

    private ReleaseCrate() {
    }

    /** One bundled file: its crate-relative path, media type, digest, and byte length. */
    public record CrateFile(String path, String encodingFormat, String sha256, long bytes) { }

    /**
     * Build the crate metadata graph. {@code rootArtifactPath} is the primary ontology artifact
     * (the crate's {@code mainEntity}); {@code createdAt} is the CreateAction end time and
     * {@code license} is copied from reviewed project metadata when known (omitted otherwise).
     * The descriptor lists only the base RO-Crate spec; the release profile sits on the root
     * entity. The ontology Dataset entity carries gate, fingerprint, and policy evidence.
     * Deterministic except for the caller-supplied timestamp.
     */
    public static Map<String, Object> build(String projectId, String description, String versionIri,
            String createdAt, Object license, String rootArtifactPath, List<CrateFile> files) {
        return build(projectId, description, versionIri, createdAt, license, rootArtifactPath,
                files, null);
    }

    /**
     * Full release-crate build with ontology identity and QC evidence. {@code evidence}
     * supplies the ontology IRI, gate status, fingerprints, and policy digest; the ontology
     * entity is emitted when {@code ontologyIri} is present.
     */
    public static Map<String, Object> build(String projectId, String description, String versionIri,
            String createdAt, Object license, String rootArtifactPath, List<CrateFile> files,
            Evidence evidence) {
        return build(projectId, description, versionIri, createdAt, license, rootArtifactPath,
                files, evidence, List.of());
    }

    /** Full build with detached import-closure entities from the imports closure. */
    public static Map<String, Object> build(String projectId, String description, String versionIri,
            String createdAt, Object license, String rootArtifactPath, List<CrateFile> files,
            Evidence evidence,
            List<io.github.hakjuoh.protege_mcp.ontology_snapshot.ImportedOntologyRow> importsClosure) {
        List<Map<String, Object>> graph = new ArrayList<>();

        // Metadata descriptor: base RO-Crate spec only. Profile conformance lives on the root.
        Map<String, Object> descriptor = new LinkedHashMap<>();
        descriptor.put("@id", "ro-crate-metadata.json");
        descriptor.put("@type", "CreativeWork");
        descriptor.put("conformsTo", idRef(RO_CRATE_SPEC));
        descriptor.put("about", idRef("./"));
        graph.add(descriptor);

        // Root data entity.
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("@id", "./");
        root.put("@type", "Dataset");
        root.put("name", projectId + " release");
        root.put("description", description == null
                ? "protege-mcp verified ontology release" : description);
        root.put("datePublished", createdAt);
        root.put("identifier", projectId);
        if (license != null) {
            // Preserve reviewed project metadata. Inventing a default license would create a
            // syntactically valid crate containing a false legal assertion.
            root.put("license", license);
        }
        root.put("conformsTo", idRef(RELEASE_PROFILE));
        if (versionIri != null) {
            root.put("version", versionIri);
        }
        List<Map<String, Object>> hasPart = new ArrayList<>();
        for (CrateFile file : files) {
            hasPart.add(idRef(file.path()));
        }
        if (evidence != null && evidence.ontologyIri() != null) {
            hasPart.add(idRef(evidence.ontologyIri()));
        }
        for (io.github.hakjuoh.protege_mcp.ontology_snapshot.ImportedOntologyRow row : importsClosure) {
            if ("root".equals(row.role())) continue;
            String key = row.ontologyIri() != null ? row.ontologyIri()
                    : row.versionIri() != null ? row.versionIri() : row.documentIri();
            if (key != null) hasPart.add(idRef(key));
        }
        root.put("hasPart", hasPart);
        if (rootArtifactPath != null) {
            root.put("mainEntity", idRef(rootArtifactPath));
        }
        if (evidence != null && evidence.ontologyIri() != null) {
            root.put("mentions", idRef(evidence.ontologyIri()));
        } else {
            root.put("mentions", idRef("#release-action"));
        }
        graph.add(root);

        // Ontology entity keyed by ontology IRI with QC/fingerprint evidence.
        if (evidence != null && evidence.ontologyIri() != null) {
            Map<String, Object> ontology = new LinkedHashMap<>();
            ontology.put("@id", evidence.ontologyIri());
            ontology.put("@type", "Dataset");
            ontology.put("name", evidence.ontologyIri());
            if (versionIri != null) {
                ontology.put("version", versionIri);
            }
            ontology.put("conformsTo", idRef("https://www.w3.org/TR/owl2-overview/"));
            if (evidence.gate() != null) {
                ontology.put("https://hakjuoh.github.io/protege-mcp/profiles/project-v1#qcGate",
                        evidence.gate());
            }
            if (evidence.semanticFingerprint() != null) {
                ontology.put("https://hakjuoh.github.io/protege-mcp/profiles/project-v1#semanticFingerprint",
                        evidence.semanticFingerprint());
            }
            if (evidence.policySha256() != null) {
                ontology.put("https://hakjuoh.github.io/protege-mcp/profiles/project-v1#policySha256",
                        evidence.policySha256());
            }
            if (evidence.rdfDatasetFingerprint() != null) {
                ontology.put("https://hakjuoh.github.io/protege-mcp/profiles/project-v1#rdfDatasetFingerprint",
                        String.valueOf(evidence.rdfDatasetFingerprint()));
            }
            if (evidence.releaseStable() != null) {
                ontology.put("https://hakjuoh.github.io/protege-mcp/profiles/project-v1#releaseStable",
                        evidence.releaseStable());
            }
            if (evidence.reasoner() != null) {
                ontology.put("https://hakjuoh.github.io/protege-mcp/profiles/project-v1#reasoner",
                        evidence.reasoner());
            }
            graph.add(ontology);
        }

        // Detached import-closure entities.
        for (io.github.hakjuoh.protege_mcp.ontology_snapshot.ImportedOntologyRow row : importsClosure) {
            if ("root".equals(row.role())) continue;
            String id = row.ontologyIri() != null ? row.ontologyIri()
                    : row.versionIri() != null ? row.versionIri() : row.documentIri();
            if (id == null) continue;
            Map<String, Object> detached = new LinkedHashMap<>();
            detached.put("@id", id);
            detached.put("@type", "Dataset");
            detached.put("name", id);
            if (row.versionIri() != null) {
                detached.put("version", row.versionIri());
                detached.put("https://hakjuoh.github.io/protege-mcp/profiles/project-v1#versionIri",
                        row.versionIri());
            }
            detached.put("https://hakjuoh.github.io/protege-mcp/profiles/project-v1#importRole",
                    row.role());
            detached.put("https://hakjuoh.github.io/protege-mcp/profiles/project-v1#importDepth",
                    row.depth());
            detached.put("https://hakjuoh.github.io/protege-mcp/profiles/project-v1#detached", true);
            graph.add(detached);
        }

        // File entities with contentSize + wfrun#sha256.
        for (CrateFile file : files) {
            Map<String, Object> entity = new LinkedHashMap<>();
            entity.put("@id", file.path());
            entity.put("@type", "File");
            entity.put("name", file.path());
            if (file.encodingFormat() != null) {
                entity.put("encodingFormat", file.encodingFormat());
            }
            entity.put("contentSize", Long.toString(file.bytes()));
            entity.put(SHA256_TERM, stripPrefix(file.sha256()));
            if (rootArtifactPath != null && rootArtifactPath.equals(file.path())
                    && evidence != null && evidence.ontologyIri() != null) {
                entity.put("about", idRef(evidence.ontologyIri()));
            }
            graph.add(entity);
        }

        // Provenance: one schema.org CreateAction.
        Map<String, Object> action = new LinkedHashMap<>();
        action.put("@id", "#release-action");
        action.put("@type", "CreateAction");
        action.put("name", "protege-mcp release preparation");
        action.put("endTime", createdAt);
        action.put("instrument", idRef(TOOL_ID));
        List<Map<String, Object>> results = new ArrayList<>();
        for (CrateFile file : files) {
            results.add(idRef(file.path()));
        }
        if (evidence != null && evidence.ontologyIri() != null) {
            results.add(idRef(evidence.ontologyIri()));
        }
        action.put("result", results);
        graph.add(action);

        // The tool as a SoftwareApplication.
        Map<String, Object> tool = new LinkedHashMap<>();
        tool.put("@id", TOOL_ID);
        tool.put("@type", "SoftwareApplication");
        tool.put("name", "protege-mcp");
        graph.add(tool);

        // The self-describing release profile entity.
        Map<String, Object> profile = new LinkedHashMap<>();
        profile.put("@id", RELEASE_PROFILE);
        profile.put("@type", List.of("CreativeWork", "Profile"));
        profile.put("name", "protege-mcp release crate profile");
        profile.put("version", "1.0");
        graph.add(profile);

        // String-only @context: the checksum term is written as its full IRI on entities.
        Map<String, Object> crate = new LinkedHashMap<>();
        crate.put("@context", RO_CRATE_CONTEXT);
        crate.put("@graph", graph);
        return crate;
    }

    /** Ontology identity and QC evidence embedded in the release crate. */
    public record Evidence(String ontologyIri, String gate, String semanticFingerprint,
            Object rdfDatasetFingerprint, String policySha256, Boolean releaseStable,
            String reasoner) { }

    /** Canonical pretty JSON of a crate map. */
    public static String toJson(Map<String, Object> crate) {
        try {
            return ContractJson.mapper().copy()
                    .enable(SerializationFeature.INDENT_OUTPUT)
                    .writeValueAsString(crate);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("could not render release crate", e);
        }
    }

    private static Map<String, Object> idRef(String id) {
        Map<String, Object> ref = new LinkedHashMap<>();
        ref.put("@id", id);
        return ref;
    }

    private static String stripPrefix(String sha256) {
        return sha256 != null && sha256.startsWith("sha256:") ? sha256.substring(7) : sha256;
    }
}
