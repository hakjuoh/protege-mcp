package io.github.hakjuoh.protege_mcp.tools;

import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import io.github.hakjuoh.protege_mcp.policy.ProjectInteroperability;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;

/** Renders a policy starter and its matching minimal RO-Crate from live project coordinates. */
final class ProjectPolicyScaffold {

    static final String RO_CRATE_METADATA = "ro-crate-metadata.json";
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(SerializationFeature.INDENT_OUTPUT);

    private ProjectPolicyScaffold() {
    }

    static Scaffold prepare(Path target, Path documentPath, String ontologyIri,
            List<String> installedReasoners, String selectedReasoner,
            String configuredProjectId) {
        return prepare(target, documentPath, ontologyIri, installedReasoners, selectedReasoner,
                configuredProjectId, null, io.github.hakjuoh.protege_mcp.ro_crate.RoCrateVersion.V1_1);
    }

    static Scaffold prepare(Path target, Path documentPath, String ontologyIri,
            List<String> installedReasoners, String selectedReasoner,
            String configuredProjectId,
            io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot snapshot) {
        return prepare(target, documentPath, ontologyIri, installedReasoners, selectedReasoner,
                configuredProjectId, snapshot,
                io.github.hakjuoh.protege_mcp.ro_crate.RoCrateVersion.V1_1);
    }

    /** Format-aware scaffold: generated metadata honors the requested RO-Crate version. */
    static Scaffold prepare(Path target, Path documentPath, String ontologyIri,
            List<String> installedReasoners, String selectedReasoner,
            String configuredProjectId,
            io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot snapshot,
            io.github.hakjuoh.protege_mcp.ro_crate.RoCrateVersion crateVersion) {
        return prepare(target, documentPath, ontologyIri, installedReasoners, selectedReasoner,
                configuredProjectId, snapshot, crateVersion,
                io.github.hakjuoh.protege_mcp.ontology_snapshot.CrateMetadataMapping.PolicyFallback.none());
    }

    /** Format- and fallback-aware scaffold: honors both RO-Crate version and policy metadata fallbacks. */
    static Scaffold prepare(Path target, Path documentPath, String ontologyIri,
            List<String> installedReasoners, String selectedReasoner,
            String configuredProjectId,
            io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot snapshot,
            io.github.hakjuoh.protege_mcp.ro_crate.RoCrateVersion crateVersion,
            io.github.hakjuoh.protege_mcp.ontology_snapshot.CrateMetadataMapping.PolicyFallback fallback) {
        io.github.hakjuoh.protege_mcp.ro_crate.RoCrateVersion version = crateVersion == null
                ? io.github.hakjuoh.protege_mcp.ro_crate.RoCrateVersion.V1_1 : crateVersion;
        io.github.hakjuoh.protege_mcp.ontology_snapshot.CrateMetadataMapping.PolicyFallback effectiveFallback =
                fallback == null
                        ? io.github.hakjuoh.protege_mcp.ontology_snapshot.CrateMetadataMapping.PolicyFallback.none()
                        : fallback;
        if (documentPath == null || !Files.isRegularFile(documentPath)) {
            throw new ToolArgException("The active ontology must be saved to a regular local file "
                    + "before a valid project policy can be generated.");
        }
        if (ontologyIri == null) {
            throw new ToolArgException("The active ontology must have an ontology IRI before a "
                    + "valid project policy can be generated.");
        }
        Path canonicalTarget = DirectAccessPolicy.canonicalCandidate(
                target.toAbsolutePath().normalize());
        Path projectRoot = ProjectPolicyLoader.canonicalProjectAnchor(canonicalTarget);
        Path document = DirectAccessPolicy.canonicalCandidate(documentPath);
        if (!document.startsWith(projectRoot)) {
            throw new ToolArgException("The active ontology document is outside the selected "
                    + "policy's project root: " + document);
        }
        String projectId = configuredProjectId != null && !configuredProjectId.isBlank()
                ? configuredProjectId.trim()
                : ProjectPolicyTemplate.deriveProjectId(projectRoot, ontologyIri);
        String rootArtifact = portableRelative(projectRoot.relativize(document));
        String reasoner = reasoner(installedReasoners, selectedReasoner);
        ProjectPolicyTemplate.Template template = ProjectPolicyTemplate.render(projectId,
                ontologyIri, rootArtifact, reasoner);
        byte[] policyBytes = template.yaml().getBytes(StandardCharsets.UTF_8);
        byte[] metadataBytes;
        byte[] previewHtmlBytes = null;
        if (snapshot != null) {
            io.github.hakjuoh.protege_mcp.core.crate.FileDigest rootDigest = null;
            try {
                rootDigest = io.github.hakjuoh.protege_mcp.core.crate.FileDigest.compute(document);
            } catch (java.io.IOException unreadable) {
                // Leave digest absent when the document cannot be hashed at scaffold time.
            }
            io.github.hakjuoh.protege_mcp.core.crate.ProjectCrateGenerator.GeneratedCrate generated =
                    snapshotCrate(snapshot, projectId, rootArtifact, version, effectiveFallback,
                            rootDigest);
            metadataBytes = generated.metadataJson().getBytes(StandardCharsets.UTF_8);
            previewHtmlBytes = generated.previewHtml().getBytes(StandardCharsets.UTF_8);
        } else {
            metadataBytes = metadata(projectId, rootArtifact, ontologyIri, version);
        }
        CatalogBoundaryHint catalogBoundary = inspectCatalogBoundary(document.getParent(), projectRoot);
        return new Scaffold(projectRoot, projectId, ProjectPolicyTemplate.GENERAL, template.pluginVersion(),
                rootArtifact, template, policyBytes, projectRoot.resolve(version.metadataFile()),
                metadataBytes, catalogBoundary, previewHtmlBytes);
    }

    private static String reasoner(List<String> installed, String selected) {
        if (installed == null || installed.isEmpty()) return null;
        if (selected != null && !"none".equalsIgnoreCase(selected.trim())
                && installed.stream().filter(selected::equals).count() == 1) {
            return selected;
        }
        for (String candidate : installed) {
            if (candidate != null && candidate.toLowerCase(Locale.ROOT).contains("hermit")
                    && installed.stream().filter(candidate::equals).count() == 1) {
                return candidate;
            }
        }
        return installed.size() == 1 ? installed.get(0) : null;
    }

    /**
     * Identity-only fallback metadata used only when no live ontology is available to
     * snapshot. License is omitted rather than placeholdered; new-project scaffolds with
     * a live ontology go through {@link #metadata(io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot, String, String)}.
     */
    private static byte[] metadata(String projectId, String rootArtifact, String ontologyIri,
            io.github.hakjuoh.protege_mcp.ro_crate.RoCrateVersion version) {
        Map<String, Object> descriptor = entity(version.metadataFile(), "CreativeWork");
        descriptor.put("about", ref("./"));
        descriptor.put("conformsTo", ref(version.specification()));

        Map<String, Object> root = entity("./", "Dataset");
        root.put("name", projectId + " ontology project");
        root.put("description", "Ontology project scaffold generated by Protégé MCP.");
        root.put("datePublished", LocalDate.now(ZoneOffset.UTC).toString());
        root.put("identifier", ref(io.github.hakjuoh.protege_mcp.core.crate.ProjectCrateGenerator.PROJECT_IDENTIFIER_ID));
        root.put("conformsTo", ref(ProjectInteroperability.PROFILE_IRI));
        root.put("mainEntity", ref(rootArtifact));
        root.put("hasPart", ref(rootArtifact));

        Map<String, Object> identifier = entity(
                io.github.hakjuoh.protege_mcp.core.crate.ProjectCrateGenerator.PROJECT_IDENTIFIER_ID,
                "PropertyValue");
        identifier.put("propertyID", "project_id");
        identifier.put("name", "project_id");
        identifier.put("value", projectId);

        Map<String, Object> profile = new LinkedHashMap<>();
        profile.put("@id", ProjectInteroperability.PROFILE_IRI);
        profile.put("@type", version.formalProfiles() ? List.of("CreativeWork", "Profile")
                : "CreativeWork");
        profile.put("name", ProjectInteroperability.PROFILE_NAME);
        profile.put("version", ProjectInteroperability.PROFILE_VERSION);

        Map<String, Object> artifact = entity(rootArtifact, "File");
        artifact.put("encodingFormat", mediaType(rootArtifact));
        artifact.put("about", ref(ontologyIri));

        Map<String, Object> ontology = entity(ontologyIri, "Dataset");
        ontology.put("conformsTo", ref(ProjectInteroperability.OWL2_SPEC));

        Map<String, Object> crate = new LinkedHashMap<>();
        // Same @context shape as the shared generator: normative string plus the fixed
        // prefix map, so identity-only fallback crates stay compact-key compatible.
        crate.put("@context", List.of(version.context(),
                io.github.hakjuoh.protege_mcp.ro_crate.RoCrateOntologyExtension.prefixMapObject()));
        crate.put("@graph", List.of(descriptor, root, identifier, profile, artifact, ontology));
        try {
            return (JSON.writeValueAsString(crate) + "\n").getBytes(StandardCharsets.UTF_8);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not render RO-Crate metadata", e);
        }
    }

    /** Content-describing scaffold metadata built from a live snapshot via the shared generator. */
    static byte[] metadata(io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot snapshot,
            String projectId, String rootArtifact) {
        return snapshotCrate(snapshot, projectId, rootArtifact,
                io.github.hakjuoh.protege_mcp.ro_crate.RoCrateVersion.V1_1,
                io.github.hakjuoh.protege_mcp.ontology_snapshot.CrateMetadataMapping.PolicyFallback.none(),
                null)
                .metadataJson().getBytes(StandardCharsets.UTF_8);
    }

    private static io.github.hakjuoh.protege_mcp.core.crate.ProjectCrateGenerator.GeneratedCrate
            snapshotCrate(io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot snapshot,
                    String projectId, String rootArtifact,
                    io.github.hakjuoh.protege_mcp.ro_crate.RoCrateVersion version,
                    io.github.hakjuoh.protege_mcp.ontology_snapshot.CrateMetadataMapping.PolicyFallback fallback,
                    io.github.hakjuoh.protege_mcp.core.crate.FileDigest rootDigest) {
        io.github.hakjuoh.protege_mcp.core.crate.ProjectCrateGenerator.Options options =
                new io.github.hakjuoh.protege_mcp.core.crate.ProjectCrateGenerator.Options(
                        projectId, rootArtifact, mediaType(rootArtifact),
                        LocalDate.now(ZoneOffset.UTC).toString(), null, null, null,
                        List.of(), null, null, version,
                        rootDigest == null ? null : rootDigest.bytes(),
                        rootDigest == null ? null : rootDigest.sha256(),
                        io.github.hakjuoh.protege_mcp.policy.PolicyVersionRange.runtimeVersion());
        return io.github.hakjuoh.protege_mcp.core.crate.ProjectCrateGenerator.generate(
                snapshot, options, fallback, List.of());
    }

    private static Map<String, Object> entity(String id, Object type) {
        Map<String, Object> entity = new LinkedHashMap<>();
        entity.put("@id", id);
        entity.put("@type", type);
        return entity;
    }

    private static Map<String, Object> ref(String id) {
        return Map.of("@id", id);
    }

    private static String mediaType(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".ttl")) return "text/turtle";
        if (lower.endsWith(".json") || lower.endsWith(".jsonld")) return "application/ld+json";
        if (lower.endsWith(".obo")) return "text/obo";
        return "application/rdf+xml";
    }

    private static String portableRelative(Path relative) {
        return relative.toString().replace(File.separatorChar, '/');
    }

    /**
     * Checks a sibling {@code catalog-v001.xml} for local relative {@code ../} import mappings
     * that resolve outside {@code projectRoot} (common in multi-module repositories such as IOF).
     */
    static CatalogBoundaryHint inspectCatalogBoundary(Path documentDir, Path projectRoot) {
        if (documentDir == null || projectRoot == null) {
            return CatalogBoundaryHint.NONE;
        }
        Path catalog = documentDir.resolve("catalog-v001.xml");
        if (!Files.isRegularFile(catalog)) {
            return CatalogBoundaryHint.NONE;
        }
        Set<String> externalUris = new LinkedHashSet<>();
        Path commonRoot = projectRoot.toAbsolutePath().normalize();
        try (InputStream in = Files.newInputStream(catalog)) {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            DocumentBuilder builder = factory.newDocumentBuilder();
            Document doc = builder.parse(in);
            NodeList uris = doc.getElementsByTagName("uri");
            for (int i = 0; i < uris.getLength(); i++) {
                if (!(uris.item(i) instanceof Element element)) {
                    continue;
                }
                String rawUri = element.getAttribute("uri");
                if (rawUri == null || rawUri.isBlank() || rawUri.contains(":")) {
                    continue;
                }
                Path resolved = DirectAccessPolicy.canonicalCandidate(
                        documentDir.resolve(rawUri).normalize());
                if (!resolved.startsWith(projectRoot) && Files.isRegularFile(resolved)) {
                    if (externalUris.size() < 20) {
                        externalUris.add(rawUri.trim());
                    }
                    Path parent = resolved.getParent();
                    if (parent != null) {
                        commonRoot = commonAncestor(commonRoot, parent);
                    }
                }
            }
        } catch (Exception ignored) {
            return CatalogBoundaryHint.NONE;
        }
        if (externalUris.isEmpty()) {
            return CatalogBoundaryHint.NONE;
        }
        Path recommended = (commonRoot != null && commonRoot.getParent() != null
                && !commonRoot.equals(projectRoot)) ? commonRoot : null;
        return new CatalogBoundaryHint(List.copyOf(externalUris), recommended);
    }

    private static Path commonAncestor(Path a, Path b) {
        if (a == null || b == null) {
            return null;
        }
        Path normA = a.toAbsolutePath().normalize();
        Path normB = b.toAbsolutePath().normalize();
        if (!java.util.Objects.equals(normA.getRoot(), normB.getRoot())) {
            return null;
        }
        int limit = Math.min(normA.getNameCount(), normB.getNameCount());
        int matched = 0;
        while (matched < limit && normA.getName(matched).equals(normB.getName(matched))) {
            matched++;
        }
        Path result = normA.getRoot();
        for (int i = 0; i < matched; i++) {
            result = result.resolve(normA.getName(i));
        }
        return result;
    }

    record CatalogBoundaryHint(List<String> externalCatalogImports, Path recommendedProjectRoot) {
        static final CatalogBoundaryHint NONE = new CatalogBoundaryHint(List.of(), null);

        boolean hasExternalImports() {
            return externalCatalogImports != null && !externalCatalogImports.isEmpty();
        }

        String guidanceMessage() {
            if (!hasExternalImports()) {
                return null;
            }
            String sample = externalCatalogImports.get(0);
            String countText = externalCatalogImports.size() == 1
                    ? "1 local import"
                    : externalCatalogImports.size() + " local imports";
            if (recommendedProjectRoot != null) {
                Path recommendedPolicy = recommendedProjectRoot.resolve(
                        ProjectPolicyLoader.DEFAULT_RELATIVE_PATH);
                return "Sibling catalog-v001.xml maps " + countText + " outside project_root (e.g., '"
                        + sample + "'). To load sibling/parent local imports with "
                        + "filesystem.allow_external_paths: false, place the policy at '"
                        + recommendedPolicy + "' (or set project_root to cover '"
                        + recommendedProjectRoot + "').";
            }
            return "Sibling catalog-v001.xml maps " + countText + " outside project_root (e.g., '"
                    + sample + "'). Place the policy at a common parent project_root or set "
                    + "filesystem.allow_external_paths: true to load those local imports.";
        }
    }

    record Scaffold(Path projectRoot, String projectId, String profile, String pluginVersion,
            String rootArtifact, ProjectPolicyTemplate.Template template, byte[] policyBytes,
            Path metadataPath, byte[] metadataBytes, CatalogBoundaryHint catalogBoundary,
            byte[] previewHtmlBytes) {

        Scaffold(Path projectRoot, String projectId, String profile, String pluginVersion,
                String rootArtifact, ProjectPolicyTemplate.Template template, byte[] policyBytes,
                Path metadataPath, byte[] metadataBytes, CatalogBoundaryHint catalogBoundary) {
            this(projectRoot, projectId, profile, pluginVersion, rootArtifact, template,
                    policyBytes, metadataPath, metadataBytes, catalogBoundary, null);
        }
    }
}
