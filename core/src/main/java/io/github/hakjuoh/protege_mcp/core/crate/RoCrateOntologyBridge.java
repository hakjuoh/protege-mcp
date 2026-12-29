package io.github.hakjuoh.protege_mcp.core.crate;

import java.io.ByteArrayInputStream;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.jena.query.Query;
import org.apache.jena.query.QueryExecution;
import org.apache.jena.query.QueryExecutionFactory;
import org.apache.jena.query.QueryFactory;
import org.apache.jena.query.Syntax;
import org.apache.jena.rdf.model.Literal;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.Property;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.rdf.model.Statement;
import org.apache.jena.rdf.model.StmtIterator;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;
import org.apache.jena.vocabulary.OWL2;
import org.apache.jena.vocabulary.RDF;
import org.semanticweb.owlapi.formats.PrefixDocumentFormat;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassAssertionAxiom;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLDataPropertyAssertionAxiom;
import org.semanticweb.owlapi.model.OWLDocumentFormat;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLObjectPropertyAssertionAxiom;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.parameters.Imports;

import io.github.hakjuoh.protege_mcp.core.qc.RdfQueryService;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.CrateMetadataMapping;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot;
import io.github.hakjuoh.protege_mcp.policy.ProjectInteroperability;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateDocument;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateOntologyExtension;

/**
 * Strictly ontology-agnostic OWL ↔ RO-Crate semantic bridge.
 *
 * <p>Provides four composable, opt-in capabilities on top of {@link RoCrateDocument}:
 * <ol>
 *   <li><b>Vocabulary binding</b>: binds declared OWL ontology prefixes (and optionally selected
 *       class/property IRIs) into the crate's {@code @context} without redefining core terms.</li>
 *   <li><b>Ontology packaging overlay</b>: projects OWL header metadata, ontology metrics
 *       ({@code pmcp:*}), import DAG, bound modules, and QC {@code AssessAction} onto any crate
 *       (standalone or layered with an optional {@link ProjectPolicy}).</li>
 *   <li><b>ABox / SPARQL projection</b>: projects OWL named individuals or offline SPARQL
 *       {@code CONSTRUCT} graphs into flattened RO-Crate {@code @graph} entities.</li>
 *   <li><b>Ontology term validation</b>: verifies that {@code @graph} types and properties in
 *       ontology-owned namespaces are declared in the active ontology closure.</li>
 * </ol>
 */
public final class RoCrateOntologyBridge {

    private static final int DEFAULT_PROJECTION_LIMIT = 200;
    private static final int MAX_PROJECTION_LIMIT = 2_000;
    private static final Set<String> RESERVED_PREFIXES = Set.of(
            "schema", "dct", "dc", "foaf", "prov", "rdf", "rdfs", "owl", "xsd", "xml");
    private static final Set<String> STANDARD_SKIP_NAMESPACES = Set.of(
            "http://www.w3.org/1999/02/22-rdf-syntax-ns#",
            "http://www.w3.org/2000/01/rdf-schema#",
            "http://www.w3.org/2002/07/owl#",
            "http://www.w3.org/2001/XMLSchema#",
            "http://www.w3.org/XML/1998/namespace",
            "http://schema.org/",
            "https://schema.org/",
            "http://purl.org/dc/terms/",
            "http://purl.org/dc/elements/1.1/");

    private RoCrateOntologyBridge() {
    }

    /** Options for binding OWL ontology prefixes/terms into {@code @context}. */
    public record VocabularyBindingOptions(
            List<String> requestedPrefixes,
            boolean includeImports,
            boolean includeTerms,
            int termLimit) {

        public VocabularyBindingOptions {
            requestedPrefixes = requestedPrefixes == null ? List.of() : List.copyOf(requestedPrefixes);
            if (termLimit <= 0) {
                termLimit = 200;
            }
        }

        public static VocabularyBindingOptions defaults() {
            return new VocabularyBindingOptions(List.of(), false, false, 200);
        }
    }

    /** Result of binding OWL vocabulary into {@code @context}. */
    public record VocabularyBindingResult(
            Map<String, String> boundPrefixes,
            Map<String, String> boundTerms) {
    }

    /** Options for applying the Ontology Project / Release packaging overlay. */
    public record OverlayOptions(
            String projectId,
            String rootArtifact,
            String datePublished,
            String profileMode,
            boolean setMainEntity,
            ProjectCrateGenerator.DescriptionOverrides descriptions,
            CrateMetadataMapping.PolicyFallback metadataOverrides,
            List<ProjectCrateGenerator.BoundOntology> boundOntologies,
            FileDigest rootArtifactDigest) {

        public OverlayOptions {
            profileMode = (profileMode == null || profileMode.isBlank()) ? "project" : profileMode.trim();
            descriptions = descriptions == null
                    ? ProjectCrateGenerator.DescriptionOverrides.none() : descriptions;
            metadataOverrides = metadataOverrides == null
                    ? CrateMetadataMapping.PolicyFallback.none() : metadataOverrides;
            boundOntologies = boundOntologies == null ? List.of() : List.copyOf(boundOntologies);
        }
    }

    /** Result of applying the ontology packaging overlay onto a {@link RoCrateDocument}. */
    public record OverlayResult(
            String snapshotHash,
            String qcStatus,
            List<ProjectCrateGenerator.MetadataGap> metadataGaps) {
    }

    /** Options for projecting OWL ABox individuals or SPARQL CONSTRUCT triples into {@code @graph}. */
    public record AboxProjectionOptions(
            List<String> individualIris,
            String classIri,
            String sparqlConstruct,
            boolean includeImports,
            String linkToRoot,
            int limit) {

        public AboxProjectionOptions {
            individualIris = individualIris == null ? List.of() : List.copyOf(individualIris);
            linkToRoot = (linkToRoot == null || linkToRoot.isBlank()) ? "mentions" : linkToRoot.trim();
            if (limit <= 0) {
                limit = DEFAULT_PROJECTION_LIMIT;
            }
            if (limit > MAX_PROJECTION_LIMIT) {
                limit = MAX_PROJECTION_LIMIT;
            }
        }
    }

    /** Result of ABox / SPARQL projection. */
    public record AboxProjectionResult(
            int projectedEntityCount,
            List<String> projectedEntityIds,
            boolean truncated) {
    }

    /** Result of validating crate terms against the active OWL ontology closure. */
    public record OntologyTermValidationResult(
            boolean ran,
            boolean valid,
            int checkedTermCount,
            List<String> undeclaredTerms,
            List<Map<String, Object>> issues) {

        public static OntologyTermValidationResult notRun() {
            return new OntologyTermValidationResult(false, true, 0, List.of(), List.of());
        }

        public Map<String, Object> toMap() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("ran", ran);
            out.put("valid", valid);
            out.put("checked_term_count", checkedTermCount);
            out.put("undeclared_terms", undeclaredTerms);
            out.put("issues", issues);
            return out;
        }
    }

    /**
     * Bind declared prefixes (and optionally class/property local terms) from {@code ontology}
     * into {@code document}'s {@code @context}.
     */
    public static VocabularyBindingResult bindVocabulary(RoCrateDocument document,
            OWLOntology ontology, VocabularyBindingOptions options) {
        if (document == null || ontology == null) {
            throw new IllegalArgumentException("document and ontology are required");
        }
        VocabularyBindingOptions opts = options == null
                ? VocabularyBindingOptions.defaults() : options;
        Set<String> filter = new LinkedHashSet<>(opts.requestedPrefixes());

        Map<String, String> collectedPrefixes = collectPrefixes(ontology, opts.includeImports());
        Map<String, String> boundPrefixes = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : collectedPrefixes.entrySet()) {
            String prefix = entry.getKey();
            String ns = entry.getValue();
            if (RESERVED_PREFIXES.contains(prefix) || STANDARD_SKIP_NAMESPACES.contains(ns)) {
                continue;
            }
            if (!filter.isEmpty() && !filter.contains(prefix)) {
                continue;
            }
            boundPrefixes.put(prefix, ns);
        }

        Map<String, String> boundTerms = new LinkedHashMap<>();
        if (opts.includeTerms()) {
            Imports scope = opts.includeImports() ? Imports.INCLUDED : Imports.EXCLUDED;
            List<OWLEntity> entities = new ArrayList<>();
            entities.addAll(ontology.getClassesInSignature(scope));
            entities.addAll(ontology.getObjectPropertiesInSignature(scope));
            entities.addAll(ontology.getDataPropertiesInSignature(scope));
            entities.addAll(ontology.getAnnotationPropertiesInSignature(scope));
            entities.sort(java.util.Comparator.comparing(e -> e.getIRI().toString()));
            Map<String, Object> existingTerms = document.inlineTermDefinitions();
            for (OWLEntity entity : entities) {
                if (boundTerms.size() >= opts.termLimit()) {
                    break;
                }
                String iri = entity.getIRI().toString();
                if (isStandardVocabularyIri(iri)) {
                    continue;
                }
                String local = localName(iri);
                if (local == null || local.isBlank() || existingTerms.containsKey(local)
                        || boundPrefixes.containsKey(local) || boundTerms.containsKey(local)) {
                    continue;
                }
                if (local.matches("[A-Za-z][A-Za-z0-9_-]*")) {
                    boundTerms.put(local, iri);
                }
            }
        }

        Map<String, Object> toAdd = new LinkedHashMap<>();
        toAdd.putAll(boundPrefixes);
        toAdd.putAll(boundTerms);
        if (!toAdd.isEmpty()) {
            document.addContext(toAdd);
        }
        return new VocabularyBindingResult(boundPrefixes, boundTerms);
    }

    /**
     * Apply the Ontology Project / Release packaging overlay onto {@code document} without
     * overwriting unrelated custom entities, contexts, or profiles already authored in the crate.
     */
    @SuppressWarnings("unchecked")
    public static OverlayResult applyOntologyOverlay(RoCrateDocument document,
            OntologySnapshot snapshot, OverlayOptions opts, ProjectPolicy policy) {
        if (document == null || snapshot == null || opts == null) {
            throw new IllegalArgumentException("document, snapshot, and options are required");
        }
        String projectId = opts.projectId();
        if (projectId == null || projectId.isBlank()) {
            projectId = policy != null && policy.loaded()
                    && policy.effective().get("project_id") instanceof String pid && !pid.isBlank()
                    ? pid
                    : deriveProjectId(snapshot, opts.rootArtifact());
        }
        String rootArtifact = opts.rootArtifact();
        if (rootArtifact == null || rootArtifact.isBlank()) {
            rootArtifact = "ontology.ttl";
        }
        String datePublished = (opts.datePublished() == null || opts.datePublished().isBlank())
                ? LocalDate.now(ZoneOffset.UTC).toString()
                : opts.datePublished();

        String profileIri = switch (opts.profileMode()) {
            case "release" -> ProjectInteroperability.RELEASE_PROFILE;
            case "none" -> ProjectInteroperability.PROFILE_IRI;
            default -> ProjectInteroperability.PROFILE_IRI;
        };
        boolean declareOverlayProfile = !"none".equalsIgnoreCase(opts.profileMode());

        CrateMetadataMapping.PolicyFallback policyFallback = CrateMetadataMapping.PolicyFallback.none();
        if (policy != null && policy.loaded()
                && policy.effective().get("interoperability") instanceof Map<?, ?> interop
                && interop.get("metadata") instanceof Map<?, ?> metaMap) {
            policyFallback = CrateMetadataMapping.PolicyFallback.fromMetadataMap(metaMap);
        }
        CrateMetadataMapping.PolicyFallback effectiveFallback =
                CrateMetadataMapping.PolicyFallback.merge(policyFallback, opts.metadataOverrides());

        ProjectCrateGenerator.Options genOptions = new ProjectCrateGenerator.Options(
                projectId,
                rootArtifact,
                ProjectCrateGenerator.defaultMediaType(rootArtifact),
                datePublished,
                "release".equalsIgnoreCase(opts.profileMode()) ? "#release-action" : "#crate-action",
                "release".equalsIgnoreCase(opts.profileMode())
                        ? "protege-mcp release preparation" : "protege-mcp crate generation",
                datePublished,
                List.of(),
                profileIri,
                ProjectInteroperability.OWL2_SPEC,
                document.version(),
                opts.rootArtifactDigest() == null ? null : opts.rootArtifactDigest().bytes(),
                opts.rootArtifactDigest() == null ? null : opts.rootArtifactDigest().sha256(),
                io.github.hakjuoh.protege_mcp.policy.PolicyVersionRange.runtimeVersion());

        ProjectCrateGenerator.GeneratedCrate overlayCrate = ProjectCrateGenerator.generateBound(
                snapshot, genOptions, effectiveFallback, List.of(),
                opts.boundOntologies(), opts.descriptions());

        // Bind pmcp/wfrun/owl prefixes into @context without disturbing existing context entries.
        document.addContext(RoCrateOntologyExtension.prefixMapObject());

        // Merge generated entities cleanly into the target RoCrateDocument.
        Object rawGraph = overlayCrate.metadata().get("@graph");
        if (rawGraph instanceof List<?> nodes) {
            for (Object item : nodes) {
                if (!(item instanceof Map<?, ?> rawMap)) {
                    continue;
                }
                Map<String, Object> entity = (Map<String, Object>) rawMap;
                String id = entity.get("@id") instanceof String s ? s : null;
                if (id == null || id.equals(document.descriptorId())
                        || "ro-crate-metadata.json".equals(id)
                        || "ro-crate-metadata.jsonld".equals(id)) {
                    continue;
                }
                if (!declareOverlayProfile && id.equals(profileIri)) {
                    continue;
                }
                if ("./".equals(id)) {
                    mergeOverlayRoot(document, entity, declareOverlayProfile, opts.setMainEntity(),
                            opts.descriptions().overrideExisting());
                    continue;
                }
                if (ProjectCrateGenerator.PREVIEW_FILE.equals(id)) {
                    continue;
                }
                document.upsertEntity(entity, true);
            }
        }
        return new OverlayResult(overlayCrate.snapshotHash(), overlayCrate.qcStatus(),
                overlayCrate.metadataGaps());
    }

    private static void mergeOverlayRoot(RoCrateDocument document, Map<String, Object> overlayRoot,
            boolean declareOverlayProfile, boolean setMainEntity, boolean overrideExisting) {
        Map<String, Object> targetRoot = document.root();
        if (targetRoot == null) {
            return;
        }
        for (Map.Entry<String, Object> kv : overlayRoot.entrySet()) {
            String key = kv.getKey();
            Object val = kv.getValue();
            if ("@id".equals(key) || "@type".equals(key) || val == null) {
                continue;
            }
            if ("hasPart".equals(key)) {
                for (String partId : RoCrateDocument.refIds(val)) {
                    document.addHasPart(document.rootId(), partId);
                }
                continue;
            }
            if ("conformsTo".equals(key)) {
                if (declareOverlayProfile) {
                    for (String profId : RoCrateDocument.refIds(val)) {
                        RoCrateDocument.addReferenceValue(targetRoot, "conformsTo", profId);
                    }
                }
                continue;
            }
            if ("mainEntity".equals(key)) {
                if (setMainEntity && (!targetRoot.containsKey("mainEntity") || overrideExisting)) {
                    targetRoot.put("mainEntity", val);
                }
                continue;
            }
            if (RoCrateOntologyExtension.SNAPSHOT_HASH_KEY.equals(key)) {
                targetRoot.put(key, val);
                continue;
            }
            if (!targetRoot.containsKey(key) || overrideExisting) {
                targetRoot.put(key, val);
            }
        }
    }

    /**
     * Project OWL ABox individuals or a SPARQL {@code CONSTRUCT} subgraph from {@code ontology}
     * into flattened RO-Crate {@code @graph} entities.
     */
    public static AboxProjectionResult projectAbox(RoCrateDocument document, OWLOntology ontology,
            AboxProjectionOptions options) {
        if (document == null || ontology == null || options == null) {
            throw new IllegalArgumentException("document, ontology, and options are required");
        }
        if (options.sparqlConstruct() != null && !options.sparqlConstruct().isBlank()) {
            return projectViaSparqlConstruct(document, ontology, options);
        }
        return projectViaIndividuals(document, ontology, options);
    }

    private static AboxProjectionResult projectViaSparqlConstruct(RoCrateDocument document,
            OWLOntology ontology, AboxProjectionOptions options) {
        Query query = QueryFactory.create(options.sparqlConstruct(), Syntax.syntaxSPARQL_11);
        if (!query.isConstructType()) {
            throw new IllegalArgumentException(
                    "project_abox.sparql_construct must be a SPARQL CONSTRUCT query");
        }
        Model source = loadOntologyAsJenaModel(ontology, options.includeImports());
        Model constructed;
        try (QueryExecution qe = QueryExecutionFactory.create(query, source)) {
            constructed = qe.execConstruct();
        }
        return ingestJenaModelIntoCrate(document, constructed, options);
    }

    private static AboxProjectionResult projectViaIndividuals(RoCrateDocument document,
            OWLOntology ontology, AboxProjectionOptions options) {
        Imports scope = options.includeImports() ? Imports.INCLUDED : Imports.EXCLUDED;
        Set<OWLNamedIndividual> targets = new LinkedHashSet<>();

        if (!options.individualIris().isEmpty()) {
            for (String rawIri : options.individualIris()) {
                if (rawIri != null && !rawIri.isBlank()) {
                    OWLNamedIndividual ind = ontology.getOWLOntologyManager()
                            .getOWLDataFactory().getOWLNamedIndividual(IRI.create(rawIri.trim()));
                    targets.add(ind);
                }
            }
        } else if (options.classIri() != null && !options.classIri().isBlank()) {
            IRI clsIri = IRI.create(options.classIri().trim());
            for (OWLOntology ont : scope == Imports.INCLUDED
                    ? ontology.getImportsClosure() : Set.of(ontology)) {
                for (OWLClassAssertionAxiom ax : ont.getAxioms(
                        org.semanticweb.owlapi.model.AxiomType.CLASS_ASSERTION)) {
                    if (!ax.getClassExpression().isAnonymous()
                            && ax.getClassExpression().asOWLClass().getIRI().equals(clsIri)
                            && ax.getIndividual().isNamed()) {
                        targets.add(ax.getIndividual().asOWLNamedIndividual());
                    }
                }
            }
        } else {
            targets.addAll(ontology.getIndividualsInSignature(scope));
        }

        List<OWLNamedIndividual> sorted = new ArrayList<>(targets);
        sorted.sort(java.util.Comparator.comparing(i -> i.getIRI().toString()));
        boolean truncated = sorted.size() > options.limit();
        if (truncated) {
            sorted = sorted.subList(0, options.limit());
        }

        Map<String, String> prefixes = mergeCompactionPrefixes(document, ontology, options.includeImports());
        List<String> projectedIds = new ArrayList<>();
        Set<OWLOntology> onts = scope == Imports.INCLUDED
                ? ontology.getImportsClosure() : Set.of(ontology);

        for (OWLNamedIndividual ind : sorted) {
            String id = ind.getIRI().toString();
            Map<String, Object> entity = new LinkedHashMap<>();
            entity.put("@id", id);

            Set<String> types = new LinkedHashSet<>();
            Map<String, List<Object>> props = new LinkedHashMap<>();
            for (OWLOntology ont : onts) {
                for (OWLClassAssertionAxiom ax : ont.getClassAssertionAxioms(ind)) {
                    if (!ax.getClassExpression().isAnonymous()) {
                        types.add(compactTerm(ax.getClassExpression().asOWLClass().getIRI().toString(),
                                prefixes));
                    }
                }
                for (OWLAnnotationAssertionAxiom ax : ont.getAnnotationAssertionAxioms(ind.getIRI())) {
                    String propKey = compactProperty(ax.getProperty().getIRI().toString(), prefixes);
                    if (ax.getValue().asLiteral().isPresent()) {
                        OWLLiteral lit = ax.getValue().asLiteral().get();
                        props.computeIfAbsent(propKey, k -> new ArrayList<>())
                                .add(convertOwlLiteral(lit));
                    } else if (ax.getValue().asIRI().isPresent()) {
                        props.computeIfAbsent(propKey, k -> new ArrayList<>())
                                .add(RoCrateDocument.ref(ax.getValue().asIRI().get().toString()));
                    }
                }
                for (OWLDataPropertyAssertionAxiom ax : ont.getDataPropertyAssertionAxioms(ind)) {
                    if (!ax.getProperty().isAnonymous()) {
                        String propKey = compactProperty(
                                ax.getProperty().asOWLDataProperty().getIRI().toString(), prefixes);
                        props.computeIfAbsent(propKey, k -> new ArrayList<>())
                                .add(convertOwlLiteral(ax.getObject()));
                    }
                }
                for (OWLObjectPropertyAssertionAxiom ax : ont.getObjectPropertyAssertionAxioms(ind)) {
                    if (!ax.getProperty().isAnonymous() && ax.getObject().isNamed()) {
                        String propKey = compactProperty(
                                ax.getProperty().asOWLObjectProperty().getIRI().toString(), prefixes);
                        props.computeIfAbsent(propKey, k -> new ArrayList<>())
                                .add(RoCrateDocument.ref(
                                        ax.getObject().asOWLNamedIndividual().getIRI().toString()));
                    }
                }
            }
            Map<String, Object> existing = document.entity(id);
            if (existing != null) {
                Set<String> mergedTypes = new LinkedHashSet<>(RoCrateDocument.typesOf(existing));
                mergedTypes.addAll(types);
                types = mergedTypes;
            }
            if (types.isEmpty()) {
                types.add("Thing");
            }
            List<String> typeList = new ArrayList<>(types);
            entity.put("@type", typeList.size() == 1 ? typeList.get(0) : typeList);
            if (!props.containsKey("name")) {
                String fallbackName = localName(id);
                if (fallbackName != null && !fallbackName.isBlank()) {
                    entity.put("name", fallbackName);
                }
            }
            for (Map.Entry<String, List<Object>> kv : props.entrySet()) {
                List<Object> deduped = dedupeValues(kv.getValue());
                if (!deduped.isEmpty()) {
                    entity.put(kv.getKey(), deduped.size() == 1 ? deduped.get(0) : deduped);
                }
            }
            document.upsertEntity(entity, true);
            linkProjected(document, id, options.linkToRoot());
            projectedIds.add(id);
        }
        return new AboxProjectionResult(projectedIds.size(), projectedIds, truncated);
    }

    private static AboxProjectionResult ingestJenaModelIntoCrate(RoCrateDocument document,
            Model constructed, AboxProjectionOptions options) {
        Map<String, String> prefixes = new LinkedHashMap<>(document.inlinePrefixBindings());
        prefixes.putAll(constructed.getNsPrefixMap());

        Map<String, Map<String, Object>> bySubject = new LinkedHashMap<>();
        Map<String, Set<String>> typesBySubject = new LinkedHashMap<>();
        Map<String, Map<String, List<Object>>> propsBySubject = new LinkedHashMap<>();

        StmtIterator it = constructed.listStatements();
        while (it.hasNext()) {
            Statement st = it.nextStatement();
            Resource subj = st.getSubject();
            String subjId = subj.isURIResource() ? subj.getURI() : "_:" + subj.getId().getLabelString();
            bySubject.computeIfAbsent(subjId, k -> new LinkedHashMap<>());
            Property pred = st.getPredicate();
            RDFNode obj = st.getObject();

            if (RDF.type.equals(pred) && obj.isURIResource()) {
                String typeUri = obj.asResource().getURI();
                if (!OWL2.NamedIndividual.getURI().equals(typeUri)) {
                    typesBySubject.computeIfAbsent(subjId, k -> new LinkedHashSet<>())
                            .add(compactTerm(typeUri, prefixes));
                }
                continue;
            }
            String propKey = compactProperty(pred.getURI(), prefixes);
            Object val;
            if (obj.isURIResource()) {
                val = RoCrateDocument.ref(obj.asResource().getURI());
            } else if (obj.isAnon()) {
                val = RoCrateDocument.ref("_:" + obj.asResource().getId().getLabelString());
            } else {
                val = convertJenaLiteral(obj.asLiteral());
            }
            propsBySubject.computeIfAbsent(subjId, k -> new LinkedHashMap<>())
                    .computeIfAbsent(propKey, k -> new ArrayList<>())
                    .add(val);
        }

        List<String> subjectIds = new ArrayList<>(bySubject.keySet());
        subjectIds.sort(java.util.Comparator.naturalOrder());
        boolean truncated = subjectIds.size() > options.limit();
        if (truncated) {
            subjectIds = subjectIds.subList(0, options.limit());
        }

        List<String> projectedIds = new ArrayList<>();
        for (String id : subjectIds) {
            Map<String, Object> entity = new LinkedHashMap<>();
            entity.put("@id", id);
            Set<String> types = new LinkedHashSet<>();
            Map<String, Object> existing = document.entity(id);
            if (existing != null) {
                types.addAll(RoCrateDocument.typesOf(existing));
            }
            types.addAll(typesBySubject.getOrDefault(id, Set.of()));
            List<String> typeList = types.isEmpty() ? List.of("Thing") : new ArrayList<>(types);
            entity.put("@type", typeList.size() == 1 ? typeList.get(0) : typeList);
            for (Map.Entry<String, List<Object>> kv : propsBySubject
                    .getOrDefault(id, Map.of()).entrySet()) {
                List<Object> deduped = dedupeValues(kv.getValue());
                if (!deduped.isEmpty()) {
                    entity.put(kv.getKey(), deduped.size() == 1 ? deduped.get(0) : deduped);
                }
            }
            document.upsertEntity(entity, true);
            linkProjected(document, id, options.linkToRoot());
            projectedIds.add(id);
        }
        return new AboxProjectionResult(projectedIds.size(), projectedIds, truncated);
    }

    /**
     * Validate that any {@code @type} or property key in {@code document} whose expanded IRI falls
     * under an ontology-owned namespace in {@code ontology} is actually declared in the ontology.
     */
    public static OntologyTermValidationResult validateOntologyTerms(RoCrateDocument document,
            OWLOntology ontology, boolean includeImports) {
        if (document == null || ontology == null) {
            return OntologyTermValidationResult.notRun();
        }
        Imports scope = includeImports ? Imports.INCLUDED : Imports.EXCLUDED;
        Set<String> declaredIris = new LinkedHashSet<>();
        for (OWLClass c : ontology.getClassesInSignature(scope)) {
            declaredIris.add(c.getIRI().toString());
        }
        for (OWLObjectProperty p : ontology.getObjectPropertiesInSignature(scope)) {
            declaredIris.add(p.getIRI().toString());
        }
        for (OWLDataProperty p : ontology.getDataPropertiesInSignature(scope)) {
            declaredIris.add(p.getIRI().toString());
        }
        for (OWLAnnotationProperty p : ontology.getAnnotationPropertiesInSignature(scope)) {
            declaredIris.add(p.getIRI().toString());
        }
        for (OWLNamedIndividual i : ontology.getIndividualsInSignature(scope)) {
            declaredIris.add(i.getIRI().toString());
        }

        Set<String> ownedNamespaces = collectOwnedNamespaces(ontology, includeImports);
        RoCrateRdfConverter.ExpansionContext ctx = RoCrateRdfConverter.buildContext(document);

        Set<String> checked = new LinkedHashSet<>();
        Set<String> undeclared = new LinkedHashSet<>();
        List<Map<String, Object>> issues = new ArrayList<>();

        for (Map.Entry<String, Map<String, Object>> entry : document.entities().entrySet()) {
            String entityId = entry.getKey();
            Map<String, Object> entity = entry.getValue();
            for (String type : RoCrateDocument.typesOf(entity)) {
                String expanded = ctx.expandTerm(type);
                if (expanded != null && isInOwnedNamespaces(expanded, ownedNamespaces)) {
                    checked.add(expanded);
                    if (!declaredIris.contains(expanded) && undeclared.add(expanded)) {
                        issues.add(Map.of(
                                "severity", "error",
                                "code", "undeclared_ontology_type",
                                "path", entityId + ".@type",
                                "term", type,
                                "expanded_iri", expanded,
                                "message", "RO-Crate @type '" + type + "' expands to '" + expanded
                                        + "', which is not declared in the active ontology."));
                    }
                }
            }
            for (String key : entity.keySet()) {
                if (key.startsWith("@")) {
                    continue;
                }
                String expanded = ctx.expandTerm(key);
                if (expanded != null && isInOwnedNamespaces(expanded, ownedNamespaces)) {
                    checked.add(expanded);
                    if (!declaredIris.contains(expanded) && undeclared.add(expanded)) {
                        issues.add(Map.of(
                                "severity", "error",
                                "code", "undeclared_ontology_property",
                                "path", entityId + "." + key,
                                "term", key,
                                "expanded_iri", expanded,
                                "message", "RO-Crate property '" + key + "' expands to '" + expanded
                                        + "', which is not declared in the active ontology."));
                    }
                }
            }
        }
        return new OntologyTermValidationResult(true, undeclared.isEmpty(), checked.size(),
                List.copyOf(undeclared), List.copyOf(issues));
    }

    private static Map<String, String> collectPrefixes(OWLOntology ontology, boolean includeImports) {
        Map<String, String> out = new LinkedHashMap<>();
        Set<OWLOntology> onts = includeImports ? ontology.getImportsClosure() : Set.of(ontology);
        OWLOntologyManager manager = ontology.getOWLOntologyManager();
        for (OWLOntology ont : onts) {
            if (manager != null) {
                OWLDocumentFormat fmt = manager.getOntologyFormat(ont);
                if (fmt instanceof PrefixDocumentFormat pf) {
                    for (Map.Entry<String, String> entry : pf.getPrefixName2PrefixMap().entrySet()) {
                        String rawPrefix = entry.getKey();
                        String ns = entry.getValue();
                        if (rawPrefix == null || ns == null || ns.isBlank()) {
                            continue;
                        }
                        String prefix = rawPrefix.endsWith(":")
                                ? rawPrefix.substring(0, rawPrefix.length() - 1) : rawPrefix;
                        if (!prefix.isBlank() && prefix.matches("[A-Za-z][A-Za-z0-9_-]*")
                                && (ns.endsWith("#") || ns.endsWith("/"))) {
                            out.putIfAbsent(prefix, ns);
                        }
                    }
                }
            }
            var ontIriOpt = ont.getOntologyID().getOntologyIRI();
            if (ontIriOpt.isPresent()) {
                String raw = ontIriOpt.get().toString();
                String ns = (raw.endsWith("#") || raw.endsWith("/")) ? raw : raw + "#";
                if (!out.containsValue(ns) && !STANDARD_SKIP_NAMESPACES.contains(ns)) {
                    String candidate = derivePrefixFromOntologyIri(raw);
                    if (candidate != null && !out.containsKey(candidate)
                            && !RESERVED_PREFIXES.contains(candidate)) {
                        out.put(candidate, ns);
                    }
                }
            }
        }
        return out;
    }

    private static Set<String> collectOwnedNamespaces(OWLOntology ontology, boolean includeImports) {
        Set<String> namespaces = new LinkedHashSet<>();
        Set<OWLOntology> onts = includeImports ? ontology.getImportsClosure() : Set.of(ontology);
        for (OWLOntology ont : onts) {
            var ontIriOpt = ont.getOntologyID().getOntologyIRI();
            if (ontIriOpt.isPresent()) {
                String raw = ontIriOpt.get().toString();
                if (!STANDARD_SKIP_NAMESPACES.contains(raw)) {
                    namespaces.add(raw.endsWith("#") || raw.endsWith("/") ? raw : raw + "#");
                    namespaces.add(raw.endsWith("/") ? raw : raw + "/");
                }
            }
        }
        for (String ns : collectPrefixes(ontology, includeImports).values()) {
            if (!STANDARD_SKIP_NAMESPACES.contains(ns)) {
                namespaces.add(ns);
            }
        }
        return namespaces;
    }

    private static boolean isInOwnedNamespaces(String iri, Set<String> namespaces) {
        for (String ns : namespaces) {
            if (iri.startsWith(ns) && iri.length() > ns.length()) {
                return true;
            }
        }
        return false;
    }

    private static Model loadOntologyAsJenaModel(OWLOntology ontology, boolean includeImports) {
        Model model = ModelFactory.createDefaultModel();
        Set<OWLOntology> onts = includeImports ? ontology.getImportsClosure() : Set.of(ontology);
        for (OWLOntology ont : onts) {
            byte[] ttl = RdfQueryService.toTurtleBytes(ont);
            RDFDataMgr.read(model, new ByteArrayInputStream(ttl), Lang.TURTLE);
        }
        return model;
    }

    private static Map<String, String> mergeCompactionPrefixes(RoCrateDocument document,
            OWLOntology ontology, boolean includeImports) {
        Map<String, String> prefixes = new LinkedHashMap<>(document.inlinePrefixBindings());
        for (Map.Entry<String, String> kv : collectPrefixes(ontology, includeImports).entrySet()) {
            if (!RESERVED_PREFIXES.contains(kv.getKey())) {
                prefixes.putIfAbsent(kv.getKey(), kv.getValue());
            }
        }
        return prefixes;
    }

    private static String compactProperty(String iri, Map<String, String> prefixes) {
        if ("http://www.w3.org/2000/01/rdf-schema#label".equals(iri)
                || "http://purl.org/dc/terms/title".equals(iri)
                || "http://schema.org/name".equals(iri)
                || "https://schema.org/name".equals(iri)) {
            return "name";
        }
        if ("http://www.w3.org/2000/01/rdf-schema#comment".equals(iri)
                || "http://purl.org/dc/terms/description".equals(iri)
                || "http://schema.org/description".equals(iri)
                || "https://schema.org/description".equals(iri)) {
            return "description";
        }
        return compactTerm(iri, prefixes);
    }

    private static String compactTerm(String iri, Map<String, String> prefixes) {
        if (iri.startsWith("http://schema.org/")) {
            return iri.substring("http://schema.org/".length());
        }
        if (iri.startsWith("https://schema.org/")) {
            return iri.substring("https://schema.org/".length());
        }
        String bestPrefix = null;
        String bestNs = null;
        for (Map.Entry<String, String> kv : prefixes.entrySet()) {
            String ns = kv.getValue();
            if (iri.startsWith(ns) && iri.length() > ns.length()
                    && (bestNs == null || ns.length() > bestNs.length())) {
                bestPrefix = kv.getKey();
                bestNs = ns;
            }
        }
        if (bestPrefix != null) {
            return bestPrefix + ":" + iri.substring(bestNs.length());
        }
        return iri;
    }

    private static void linkProjected(RoCrateDocument document, String id, String linkToRoot) {
        if ("hasPart".equalsIgnoreCase(linkToRoot)) {
            document.addHasPart(document.rootId(), id);
        } else if ("mentions".equalsIgnoreCase(linkToRoot)) {
            document.addMention(document.rootId(), id);
        }
    }

    private static Object convertOwlLiteral(OWLLiteral lit) {
        if (lit.isBoolean()) {
            return lit.parseBoolean();
        }
        if (lit.isInteger()) {
            try {
                return Integer.parseInt(lit.getLiteral());
            } catch (NumberFormatException ignored) {
                return lit.getLiteral();
            }
        }
        if (lit.isDouble()) {
            try {
                return Double.parseDouble(lit.getLiteral());
            } catch (NumberFormatException ignored) {
                return lit.getLiteral();
            }
        }
        return lit.getLiteral();
    }

    private static Object convertJenaLiteral(Literal lit) {
        Object val = lit.getValue();
        if (val instanceof Boolean || val instanceof Integer || val instanceof Long
                || val instanceof Double || val instanceof Float) {
            return val;
        }
        return lit.getLexicalForm();
    }

    private static List<Object> dedupeValues(List<Object> values) {
        List<Object> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (Object v : values) {
            if (seen.add(String.valueOf(v))) {
                out.add(v);
            }
        }
        return out;
    }

    private static String deriveProjectId(OntologySnapshot snapshot, String rootArtifact) {
        if (snapshot.ontologyIri() != null) {
            String local = localName(snapshot.ontologyIri());
            if (local != null && !local.isBlank()) {
                return local.replaceAll("[^A-Za-z0-9._-]", "-");
            }
        }
        if (rootArtifact != null && !rootArtifact.isBlank()) {
            String fileName = Path.of(rootArtifact).getFileName().toString();
            int dot = fileName.lastIndexOf('.');
            return dot > 0 ? fileName.substring(0, dot) : fileName;
        }
        return "ontology-crate";
    }

    private static String derivePrefixFromOntologyIri(String rawIri) {
        String local = localName(rawIri);
        if (local == null || local.isBlank()) {
            return null;
        }
        int dot = local.lastIndexOf('.');
        String stem = dot > 0 ? local.substring(0, dot) : local;
        String cleaned = stem.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9_-]", "");
        return !cleaned.isEmpty() && Character.isLetter(cleaned.charAt(0)) ? cleaned : null;
    }

    private static String localName(String iri) {
        if (iri == null || iri.isBlank()) {
            return null;
        }
        String trimmed = (iri.endsWith("/") || iri.endsWith("#"))
                ? iri.substring(0, iri.length() - 1) : iri;
        int hash = trimmed.lastIndexOf('#');
        int slash = trimmed.lastIndexOf('/');
        int cut = Math.max(hash, slash);
        return cut >= 0 && cut + 1 < trimmed.length() ? trimmed.substring(cut + 1) : trimmed;
    }

    private static boolean isStandardVocabularyIri(String iri) {
        for (String ns : STANDARD_SKIP_NAMESPACES) {
            if (iri.startsWith(ns)) {
                return true;
            }
        }
        return false;
    }
}
