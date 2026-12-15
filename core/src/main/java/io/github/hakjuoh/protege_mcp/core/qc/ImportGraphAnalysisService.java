package io.github.hakjuoh.protege_mcp.core.qc;

import java.net.URI;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataPropertyDomainAxiom;
import org.semanticweb.owlapi.model.OWLDataPropertyRangeAxiom;
import org.semanticweb.owlapi.model.OWLDeclarationAxiom;
import org.semanticweb.owlapi.model.OWLDisjointClassesAxiom;
import org.semanticweb.owlapi.model.OWLDisjointUnionAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLEquivalentClassesAxiom;
import org.semanticweb.owlapi.model.OWLEquivalentObjectPropertiesAxiom;
import org.semanticweb.owlapi.model.OWLImportsDeclaration;
import org.semanticweb.owlapi.model.OWLObjectIntersectionOf;
import org.semanticweb.owlapi.model.OWLObjectPropertyDomainAxiom;
import org.semanticweb.owlapi.model.OWLObjectPropertyRangeAxiom;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.OWLSubClassOfAxiom;
import org.semanticweb.owlapi.model.OWLSubDataPropertyOfAxiom;
import org.semanticweb.owlapi.model.OWLSubObjectPropertyOfAxiom;

import io.github.hakjuoh.protege_mcp.core.impact.SyntacticImpactService;
import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;

/** Deterministic, read-only analysis of an already-loaded OWL import graph. */
public final class ImportGraphAnalysisService {

    private ImportGraphAnalysisService() {
    }

    /** Analyze the graph reachable from {@code root} without installing mappers or performing I/O. */
    public static Report analyze(OWLOntology root) {
        if (root == null) {
            throw new IllegalArgumentException("root must not be null");
        }
        OWLOntologyManager manager = root.getOWLOntologyManager();
        Map<OWLOntology, Integer> depths = new LinkedHashMap<>();
        Deque<OWLOntology> queue = new ArrayDeque<>();
        List<Map<String, Object>> imports = new ArrayList<>();
        List<Map<String, Object>> resolved = new ArrayList<>();
        List<Map<String, Object>> missing = new ArrayList<>();
        Map<OWLOntology, Set<OWLOntology>> adjacency = new LinkedHashMap<>();

        depths.put(root, 0);
        queue.add(root);
        while (!queue.isEmpty()) {
            OWLOntology source = queue.removeFirst();
            int sourceDepth = depths.get(source);
            adjacency.computeIfAbsent(source, ignored -> new LinkedHashSet<>());
            List<OWLImportsDeclaration> declarations = new ArrayList<>(source.getImportsDeclarations());
            declarations.sort(Comparator.comparing(declaration -> declaration.getIRI().toString()));
            for (OWLImportsDeclaration declaration : declarations) {
                OWLOntology target = resolveImportedOntology(manager, declaration);
                Map<String, Object> row = importRow(manager, root, source, sourceDepth,
                        declaration, target);
                imports.add(row);
                if (target == null) {
                    missing.add(new LinkedHashMap<>(row));
                    continue;
                }
                resolved.add(new LinkedHashMap<>(row));
                adjacency.get(source).add(target);
                adjacency.computeIfAbsent(target, ignored -> new LinkedHashSet<>());
                if (!depths.containsKey(target)) {
                    depths.put(target, sourceDepth + 1);
                    queue.addLast(target);
                }
            }
        }

        Comparator<Map<String, Object>> importOrder = Comparator
                .comparing((Map<String, Object> row) -> string(row.get("source_ref")))
                .thenComparing(row -> string(row.get("import_iri")))
                .thenComparing(row -> string(row.get("target_ref")));
        imports.sort(importOrder);
        resolved.sort(importOrder);
        missing.sort(importOrder);

        List<Map<String, Object>> ontologies = new ArrayList<>();
        List<Map.Entry<OWLOntology, Integer>> nodes = new ArrayList<>(depths.entrySet());
        nodes.sort(Comparator.comparing(entry -> ontologyRef(manager, entry.getKey())));
        for (Map.Entry<OWLOntology, Integer> entry : nodes) {
            ontologies.add(ontologyRow(manager, root, entry.getKey(), entry.getValue()));
        }

        List<Map<String, Object>> cycles = cycles(manager, adjacency);
        List<Map<String, Object>> conflicts = conflicts(manager, depths.keySet());
        Map<String, Object> summary = summary(ontologies, imports, resolved, missing, cycles, conflicts);
        return new Report(ontologyRow(manager, root, root, 0), ontologies, imports,
                resolved, missing, cycles, conflicts, summary);
    }

    private static OWLOntology resolveImportedOntology(OWLOntologyManager manager,
            OWLImportsDeclaration declaration) {
        OWLOntology resolved = manager.getImportedOntology(declaration);
        if (resolved != null) return resolved;
        String imported = declaration.getIRI().toString();
        List<OWLOntology> matches = new ArrayList<>();
        for (OWLOntology ontology : manager.getOntologies()) {
            OWLOntologyID id = ontology.getOntologyID();
            if (imported.equals(ontologyIri(id)) || imported.equals(versionIri(id))
                    || imported.equals(documentIri(manager, ontology))) {
                matches.add(ontology);
            }
        }
        return matches.size() == 1 ? matches.get(0) : null;
    }

    private static Map<String, Object> importRow(OWLOntologyManager manager, OWLOntology root,
            OWLOntology source, int sourceDepth, OWLImportsDeclaration declaration,
            OWLOntology target) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("source_ref", ontologyRef(manager, source));
        row.put("source_ontology_iri", ontologyIri(source.getOntologyID()));
        row.put("source_version_iri", versionIri(source.getOntologyID()));
        row.put("source_document_iri", documentIri(manager, source));
        row.put("import_iri", declaration.getIRI().toString());
        row.put("direct", source.equals(root));
        row.put("depth", sourceDepth + 1);
        row.put("resolved", target != null);
        if (target != null) {
            String document = documentIri(manager, target);
            row.put("target_ref", ontologyRef(manager, target));
            row.put("target_ontology_iri", ontologyIri(target.getOntologyID()));
            row.put("target_version_iri", versionIri(target.getOntologyID()));
            row.put("target_document_iri", document);
            row.put("target_source_type", sourceType(document));
        }
        return row;
    }

    private static Map<String, Object> ontologyRow(OWLOntologyManager manager, OWLOntology root,
            OWLOntology ontology, int depth) {
        OWLOntologyID id = ontology.getOntologyID();
        String document = documentIri(manager, ontology);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("ref", ontologyRef(manager, ontology));
        row.put("ontology_iri", ontologyIri(id));
        row.put("version_iri", versionIri(id));
        row.put("document_iri", document);
        row.put("source_type", sourceType(document));
        row.put("anonymous", id.isAnonymous());
        row.put("depth", depth);
        row.put("role", ontology.equals(root) ? "root" : depth == 1 ? "direct" : "transitive");
        return row;
    }

    private static Map<String, Object> summary(List<Map<String, Object>> ontologies,
            List<Map<String, Object>> imports, List<Map<String, Object>> resolved,
            List<Map<String, Object>> missing, List<Map<String, Object>> cycles,
            List<Map<String, Object>> conflicts) {
        int direct = 0;
        int local = 0;
        int remote = 0;
        for (Map<String, Object> row : imports) {
            if (Boolean.TRUE.equals(row.get("direct"))) direct++;
        }
        for (Map<String, Object> row : ontologies) {
            if ("local".equals(row.get("source_type"))) local++;
            else if ("remote".equals(row.get("source_type"))) remote++;
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("ontology_count", ontologies.size());
        summary.put("declaration_count", imports.size());
        summary.put("direct_import_count", direct);
        summary.put("transitive_import_count", imports.size() - direct);
        summary.put("resolved_import_count", resolved.size());
        summary.put("missing_import_count", missing.size());
        summary.put("local_document_count", local);
        summary.put("remote_document_count", remote);
        summary.put("cycle_count", cycles.size());
        summary.put("conflict_count", conflicts.size());
        return summary;
    }

    private static List<Map<String, Object>> conflicts(OWLOntologyManager manager,
            Set<OWLOntology> ontologies) {
        Map<String, List<OWLOntology>> byLogical = new TreeMap<>();
        Map<String, List<OWLOntology>> byVersion = new TreeMap<>();
        Map<String, List<OWLOntology>> byDocument = new TreeMap<>();
        for (OWLOntology ontology : ontologies) {
            OWLOntologyID id = ontology.getOntologyID();
            add(byLogical, ontologyIri(id), ontology);
            add(byVersion, versionIri(id), ontology);
            add(byDocument, documentIri(manager, ontology), ontology);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        addConflicts(out, manager, "multiple_versions", "ontology_iri", byLogical);
        addConflicts(out, manager, "version_iri_collision", "version_iri", byVersion);
        addConflicts(out, manager, "document_iri_collision", "document_iri", byDocument);
        out.sort(Comparator.comparing(row -> string(row.get("type")) + "\u0000"
                + string(row.get("value"))));
        return List.copyOf(out);
    }

    private static void add(Map<String, List<OWLOntology>> groups, String key,
            OWLOntology ontology) {
        if (key != null) groups.computeIfAbsent(key, ignored -> new ArrayList<>()).add(ontology);
    }

    private static void addConflicts(List<Map<String, Object>> out, OWLOntologyManager manager,
            String type, String field, Map<String, List<OWLOntology>> groups) {
        for (Map.Entry<String, List<OWLOntology>> entry : groups.entrySet()) {
            if (entry.getValue().size() < 2) continue;
            List<String> refs = entry.getValue().stream()
                    .map(ontology -> ontologyRef(manager, ontology)).sorted().toList();
            Map<String, Object> conflict = new LinkedHashMap<>();
            conflict.put("type", type);
            conflict.put("field", field);
            conflict.put("value", entry.getKey());
            conflict.put("ontologies", refs);
            out.add(conflict);
        }
    }

    private static List<Map<String, Object>> cycles(OWLOntologyManager manager,
            Map<OWLOntology, Set<OWLOntology>> adjacency) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Set<OWLOntology> component : new Tarjan(adjacency).components()) {
            OWLOntology only = component.size() == 1 ? component.iterator().next() : null;
            boolean selfLoop = only != null && adjacency.getOrDefault(only, Set.of()).contains(only);
            if (component.size() < 2 && !selfLoop) continue;
            List<String> refs = component.stream()
                    .map(ontology -> ontologyRef(manager, ontology)).sorted().toList();
            Map<String, Object> cycle = new LinkedHashMap<>();
            cycle.put("ontologies", refs);
            cycle.put("size", refs.size());
            cycle.put("self_loop", selfLoop);
            out.add(cycle);
        }
        out.sort(Comparator.comparing(row -> String.join("\u0000", strings(row.get("ontologies")))));
        return List.copyOf(out);
    }

    private static String ontologyRef(OWLOntologyManager manager, OWLOntology ontology) {
        OWLOntologyID id = ontology.getOntologyID();
        String version = versionIri(id);
        if (version != null) return version;
        String logical = ontologyIri(id);
        if (logical != null) return logical;
        String document = documentIri(manager, ontology);
        return document == null ? "(anonymous ontology)" : document;
    }

    private static String ontologyIri(OWLOntologyID id) {
        return id.getOntologyIRI().isPresent() ? id.getOntologyIRI().get().toString() : null;
    }

    private static String versionIri(OWLOntologyID id) {
        return id.getVersionIRI().isPresent() ? id.getVersionIRI().get().toString() : null;
    }

    private static String documentIri(OWLOntologyManager manager, OWLOntology ontology) {
        IRI iri = manager.getOntologyDocumentIRI(ontology);
        return iri == null ? null : iri.toString();
    }

    /** Classify the document location without accessing it. */
    public static String sourceType(String documentIri) {
        if (documentIri == null) return "unknown";
        try {
            String scheme = new URI(documentIri).getScheme();
            if (scheme == null) return "unknown";
            if ("file".equalsIgnoreCase(scheme)) return "local";
            if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) return "remote";
            if ("owlapi".equalsIgnoreCase(scheme)) return "memory";
            return "other";
        } catch (Exception invalid) {
            return "unknown";
        }
    }

    private static String string(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    @SuppressWarnings("unchecked")
    private static List<String> strings(Object value) {
        return value instanceof List<?> ? (List<String>) value : List.of();
    }

    /** Immutable analysis payload. */
    public record Report(Map<String, Object> root, List<Map<String, Object>> ontologies,
            List<Map<String, Object>> imports, List<Map<String, Object>> resolvedImports,
            List<Map<String, Object>> missingImports, List<Map<String, Object>> cycles,
            List<Map<String, Object>> conflicts, Map<String, Object> summary) {
        public Report {
            root = immutableMap(root);
            ontologies = immutableRows(ontologies);
            imports = immutableRows(imports);
            resolvedImports = immutableRows(resolvedImports);
            missingImports = immutableRows(missingImports);
            cycles = immutableRows(cycles);
            conflicts = immutableRows(conflicts);
            summary = immutableMap(summary);
        }

        private static List<Map<String, Object>> immutableRows(List<Map<String, Object>> rows) {
            return rows.stream().map(Report::immutableMap).toList();
        }

        private static Map<String, Object> immutableMap(Map<String, Object> map) {
            return java.util.Collections.unmodifiableMap(new LinkedHashMap<>(map));
        }
    }

    private static final Pattern NUMERIC_ID_SEGMENT = Pattern.compile("^([A-Za-z][A-Za-z0-9-]*)_[0-9]+$");
    private static final Pattern ISO_DATE_TOKEN = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}$");
    private static final Pattern YEAR_TOKEN = Pattern.compile("^(?:19|20)\\d{2}$");
    private static final Pattern YYYYMM_TOKEN = Pattern.compile("^(?:19|20)\\d{4}$");
    private static final Pattern V_VERSION_TOKEN = Pattern.compile("^v\\d+(?:\\.\\d+)*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern SEMVER_TOKEN = Pattern.compile("^\\d+\\.\\d+(?:\\.\\d+)*$");
    private static final Pattern MONTH_TOKEN = Pattern.compile("^(?:0[1-9]|1[0-2])$");
    private static final Pattern FILENAME_VERSION_SUFFIX = Pattern.compile(
            "^(.*?)[-_]((?:19|20)\\d{2}|\\d+-\\d+|v\\d+(?:\\.\\d+)*)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern EXTENSION_SUFFIX = Pattern.compile("\\.(owl|rdf|ttl|ofn|omn|xml)$", Pattern.CASE_INSENSITIVE);
    private static final Set<String> CONTAINER_SEGMENTS = Set.of("obo", "ns", "spec");
    private static final Set<String> WRAPPER_SEGMENTS = Set.of("ontology", "ontologies", "voc", "schema");

    private record StemAndVersion(String stem, String version) {
    }

    /**
     * Ontology-agnostic OWL 2 graph, URI-authority, and version-divergence conflict analysis across
     * {@code root}'s imports closure when {@code check_framework_conflicts=true}.
     */
    public static Map<String, Object> analyzeFrameworkConflicts(OWLOntology root) {
        if (root == null) {
            throw new IllegalArgumentException("root must not be null");
        }
        Set<OWLOntology> closure = root.getImportsClosure();
        OWLOntologyManager manager = root.getOWLOntologyManager();

        Set<String> allAuthorities = new LinkedHashSet<>();
        Set<String> logicalAuthorities = new LinkedHashSet<>();
        Set<String> headerAndImportAuthorities = new LinkedHashSet<>();
        Set<String> rootAuthorities = new LinkedHashSet<>();
        Map<String, Set<String>> stemToVersions = new LinkedHashMap<>();
        Map<String, Set<String>> stemToRawIris = new LinkedHashMap<>();
        Map<String, Set<String>> labelToIris = new LinkedHashMap<>();
        Map<OWLOntology, Set<String>> ontAuthorities = new LinkedHashMap<>();

        for (OWLOntology ont : closure) {
            String ontIri = ontologyIri(ont.getOntologyID());
            String verIri = versionIri(ont.getOntologyID());
            String docIri = documentIri(manager, ont);
            boolean isRoot = ont.equals(root);

            Set<String> thisOntAuths = new LinkedHashSet<>();
            for (String raw : new String[] { verIri, ontIri, docIri }) {
                if (raw == null || raw.isBlank() || isCoreBuiltinNamespace(raw)) continue;
                String auth = canonicalAuthority(raw);
                if (!auth.isEmpty()) {
                    allAuthorities.add(auth);
                    headerAndImportAuthorities.add(auth);
                    thisOntAuths.add(auth);
                    if (isRoot) rootAuthorities.add(auth);
                }
                recordStemVersion(raw, stemToVersions, stemToRawIris);
            }
            for (OWLImportsDeclaration decl : ont.getImportsDeclarations()) {
                String raw = decl.getIRI().toString();
                if (isCoreBuiltinNamespace(raw)) continue;
                String auth = canonicalAuthority(raw);
                if (!auth.isEmpty()) {
                    allAuthorities.add(auth);
                    headerAndImportAuthorities.add(auth);
                }
                recordStemVersion(raw, stemToVersions, stemToRawIris);
            }
            for (OWLEntity entity : ont.getSignature()) {
                if (isCoreBuiltin(entity)) continue;
                String iri = entity.getIRI().toString();
                String auth = canonicalAuthority(iri);
                if (!auth.isEmpty()) {
                    allAuthorities.add(auth);
                    if (!entity.isOWLAnnotationProperty()) {
                        logicalAuthorities.add(auth);
                    }
                }
                String lbl = HeadlessEntitySupport.preferredLabel(entity, closure);
                if (lbl != null && !lbl.isBlank()) {
                    labelToIris.computeIfAbsent(lbl.toLowerCase(Locale.ROOT),
                            ignored -> new LinkedHashSet<>()).add(iri);
                }
            }
            if (isRoot && rootAuthorities.isEmpty()) {
                for (OWLDeclarationAxiom decl : ont.getAxioms(AxiomType.DECLARATION)) {
                    OWLEntity e = decl.getEntity();
                    if (!EntityVocabulary.isReserved(e) && !e.isOWLAnnotationProperty()) {
                        String auth = canonicalAuthority(e.getIRI().toString());
                        if (!auth.isEmpty()) rootAuthorities.add(auth);
                    }
                }
            }
            ontAuthorities.put(ont, thisOntAuths);
        }

        // Build asserted named superclass graph and disjointness participation across closure
        Map<OWLClass, Set<OWLClass>> parents = new LinkedHashMap<>();
        Map<OWLClass, Set<OWLClass>> children = new LinkedHashMap<>();
        Set<OWLClass> allClasses = new LinkedHashSet<>();
        Set<OWLClass> deprecatedClasses = new LinkedHashSet<>();
        Set<OWLClass> disjointParticipants = new LinkedHashSet<>();

        for (OWLOntology ont : closure) {
            for (OWLClass c : ont.getClassesInSignature()) {
                if (!EntityVocabulary.isReserved(c)) {
                    allClasses.add(c);
                }
            }
            for (OWLSubClassOfAxiom ax : ont.getAxioms(AxiomType.SUBCLASS_OF)) {
                if (!ax.getSubClass().isAnonymous()) {
                    OWLClass sub = ax.getSubClass().asOWLClass();
                    if (!EntityVocabulary.isReserved(sub)) {
                        for (OWLClass sup : namedConjuncts(ax.getSuperClass())) {
                            if (!EntityVocabulary.isReserved(sup) && !sup.equals(sub)) {
                                parents.computeIfAbsent(sub, k -> new LinkedHashSet<>()).add(sup);
                                children.computeIfAbsent(sup, k -> new LinkedHashSet<>()).add(sub);
                            }
                        }
                    }
                }
            }
            for (OWLEquivalentClassesAxiom ax : ont.getAxioms(AxiomType.EQUIVALENT_CLASSES)) {
                List<OWLClassExpression> exprs = ax.getClassExpressionsAsList();
                for (OWLClassExpression lhs : exprs) {
                    if (!lhs.isAnonymous()) {
                        OWLClass sub = lhs.asOWLClass();
                        if (!EntityVocabulary.isReserved(sub)) {
                            for (OWLClassExpression rhs : exprs) {
                                if (rhs.equals(lhs)) continue;
                                for (OWLClass sup : namedConjuncts(rhs)) {
                                    if (!EntityVocabulary.isReserved(sup) && !sup.equals(sub)) {
                                        parents.computeIfAbsent(sub, k -> new LinkedHashSet<>()).add(sup);
                                        children.computeIfAbsent(sup, k -> new LinkedHashSet<>()).add(sub);
                                    }
                                }
                            }
                        }
                    }
                }
            }
            for (OWLDisjointClassesAxiom ax : ont.getAxioms(AxiomType.DISJOINT_CLASSES)) {
                for (OWLClassExpression ce : ax.getClassExpressions()) {
                    if (!ce.isAnonymous() && !EntityVocabulary.isReserved(ce.asOWLClass())) {
                        disjointParticipants.add(ce.asOWLClass());
                    }
                }
            }
            for (OWLDisjointUnionAxiom ax : ont.getAxioms(AxiomType.DISJOINT_UNION)) {
                if (!EntityVocabulary.isReserved(ax.getOWLClass())) {
                    disjointParticipants.add(ax.getOWLClass());
                }
                for (OWLClassExpression ce : ax.getClassExpressions()) {
                    if (!ce.isAnonymous() && !EntityVocabulary.isReserved(ce.asOWLClass())) {
                        disjointParticipants.add(ce.asOWLClass());
                    }
                }
            }
        }
        for (OWLClass c : allClasses) {
            if (SyntacticImpactService.isDeprecated(c, closure)) {
                deprecatedClasses.add(c);
            }
        }

        // Identify foundational upper-ontology root trees (subtree >= 3 with disjointness near root)
        Set<String> upperAuthorities = new LinkedHashSet<>();
        for (OWLClass c : allClasses) {
            if (deprecatedClasses.contains(c)) continue;
            boolean hasActiveParent = false;
            for (OWLClass p : parents.getOrDefault(c, Set.of())) {
                if (!deprecatedClasses.contains(p)) {
                    hasActiveParent = true;
                    break;
                }
            }
            if (hasActiveParent) continue;
            Map<OWLClass, Integer> depthMap = new LinkedHashMap<>();
            Deque<OWLClass> queue = new ArrayDeque<>();
            depthMap.put(c, 0);
            queue.add(c);
            boolean hasUpperDisjoint = disjointParticipants.contains(c);
            while (!queue.isEmpty()) {
                OWLClass cur = queue.poll();
                int d = depthMap.get(cur);
                if (d <= 2 && disjointParticipants.contains(cur)) {
                    hasUpperDisjoint = true;
                }
                for (OWLClass ch : children.getOrDefault(cur, Set.of())) {
                    if (!deprecatedClasses.contains(ch) && !depthMap.containsKey(ch)) {
                        depthMap.put(ch, d + 1);
                        queue.add(ch);
                    }
                }
            }
            if (depthMap.size() >= 3 && hasUpperDisjoint) {
                String auth = canonicalAuthority(c.getIRI().toString());
                if (!auth.isEmpty()) {
                    upperAuthorities.add(auth);
                }
            }
        }

        // Authority extension graph: A extends B if A imports B or any class in A subclasses a class in B
        Map<String, Set<String>> extendsAuth = new LinkedHashMap<>();
        for (OWLOntology ont : closure) {
            Set<String> srcAuths = ontAuthorities.getOrDefault(ont, Set.of());
            for (OWLOntology imp : ont.getDirectImports()) {
                Set<String> tgtAuths = ontAuthorities.getOrDefault(imp, Set.of());
                for (String sa : srcAuths) {
                    for (String ta : tgtAuths) {
                        if (!sa.equals(ta)) {
                            extendsAuth.computeIfAbsent(sa, k -> new LinkedHashSet<>()).add(ta);
                        }
                    }
                }
            }
        }
        for (var entry : parents.entrySet()) {
            String subAuth = canonicalAuthority(entry.getKey().getIRI().toString());
            if (subAuth.isEmpty()) continue;
            for (OWLClass sup : entry.getValue()) {
                String supAuth = canonicalAuthority(sup.getIRI().toString());
                if (!supAuth.isEmpty() && !subAuth.equals(supAuth)) {
                    extendsAuth.computeIfAbsent(subAuth, k -> new LinkedHashSet<>()).add(supAuth);
                }
            }
        }

        Set<String> auxiliaryStandards = new LinkedHashSet<>();
        Set<String> frameworksDetected = new LinkedHashSet<>();
        for (String auth : allAuthorities) {
            boolean isLogicalOrHeader = logicalAuthorities.contains(auth)
                    || headerAndImportAuthorities.contains(auth);
            if (!isLogicalOrHeader && !rootAuthorities.contains(auth)) {
                auxiliaryStandards.add(auth);
            } else {
                frameworksDetected.add(auth);
            }
        }

        List<Map<String, Object>> hazards = new ArrayList<>();

        // 1. Version conflicts (multiple loaded versions of same ontology IRI OR version-stem divergence)
        Set<String> versionConflictLabels = new LinkedHashSet<>();
        for (Map<String, Object> c : conflicts(manager, closure)) {
            if ("multiple_versions".equals(c.get("type"))) {
                versionConflictLabels.add(String.valueOf(c.get("value")));
            }
        }
        for (var entry : stemToVersions.entrySet()) {
            if (entry.getValue().size() > 1) {
                versionConflictLabels.add(entry.getKey() + " (" + String.join(" vs ", entry.getValue()) + ")");
            }
        }
        if (versionConflictLabels.isEmpty() && closure.size() > 1) {
            List<OWLOntology> list = new ArrayList<>(closure);
            for (int i = 0; i < list.size(); i++) {
                for (int j = i + 1; j < list.size(); j++) {
                    OWLOntology o1 = list.get(i);
                    OWLOntology o2 = list.get(j);
                    if (o1.getImportsClosure().contains(o2) || o2.getImportsClosure().contains(o1)) {
                        continue;
                    }
                    if (isDuplicateOntologyCopy(o1, o2)) {
                        versionConflictLabels.add(ontologyRef(manager, o1) + " vs " + ontologyRef(manager, o2));
                    }
                }
            }
        }
        if (!versionConflictLabels.isEmpty()) {
            hazards.add(Map.of(
                    "kind", "upper_ontology_version_conflict",
                    "frameworks", List.copyOf(versionConflictLabels),
                    "recommendation", "Standardize the imports closure on a single ontology version "
                            + "or isolate cross-version alignments in a dedicated bridge module."));
        }

        // 2. Incompatible upper frameworks: >= 2 foundational upper authorities with no extension link
        if (upperAuthorities.size() > 1) {
            List<String> upperList = List.copyOf(upperAuthorities);
            Set<String> competing = new LinkedHashSet<>();
            for (int i = 0; i < upperList.size(); i++) {
                for (int j = i + 1; j < upperList.size(); j++) {
                    String a = upperList.get(i);
                    String b = upperList.get(j);
                    if (!reaches(extendsAuth, a, b) && !reaches(extendsAuth, b, a)) {
                        competing.add(a);
                        competing.add(b);
                    }
                }
            }
            if (competing.size() > 1) {
                hazards.add(Map.of(
                        "kind", "incompatible_upper_frameworks",
                        "frameworks", List.copyOf(competing),
                        "recommendation", "Isolate cross-framework alignments in a separate bridge module "
                                + "and govern equivalence/subclass links via SSSOM mapping triage."));
            }
        }

        // 3. Inline cross-framework re-axiomatization or dual-external-authority mixing in root
        Set<OWLOntology> imported = new LinkedHashSet<>(closure);
        imported.remove(root);
        Set<String> reaxiomatizedSubjects = new LinkedHashSet<>();
        Map<OWLClass, Set<String>> localExternalParentAuths = new LinkedHashMap<>();
        for (OWLAxiom ax : root.getLogicalAxioms()) {
            OWLEntity subj = axiomSubject(ax);
            if (subj == null || isCoreBuiltin(subj)) continue;
            String subjIri = subj.getIRI().toString();
            String subjAuth = canonicalAuthority(subjIri);
            boolean subjInImported = !imported.isEmpty()
                    && imported.stream().anyMatch(o -> o.containsEntityInSignature(subj));

            if (subjInImported && !subjAuth.isEmpty() && !rootAuthorities.contains(subjAuth)) {
                if (ax instanceof OWLEquivalentClassesAxiom || ax instanceof OWLDisjointClassesAxiom) {
                    reaxiomatizedSubjects.add(subjIri);
                    continue;
                }
            }

            if (!subjInImported && subj instanceof OWLClass localCls) {
                if (ax instanceof OWLSubClassOfAxiom sc && !sc.getSuperClass().isAnonymous()) {
                    OWLClass sup = sc.getSuperClass().asOWLClass();
                    if (!isCoreBuiltin(sup)) {
                        String supAuth = canonicalAuthority(sup.getIRI().toString());
                        if (!supAuth.isEmpty() && !rootAuthorities.contains(supAuth)) {
                            localExternalParentAuths
                                    .computeIfAbsent(localCls, k -> new LinkedHashSet<>()).add(supAuth);
                        }
                    }
                } else if (ax instanceof OWLEquivalentClassesAxiom eq) {
                    for (OWLClassExpression expr : eq.getClassExpressions()) {
                        if (expr.equals(localCls)) continue;
                        for (OWLClass sup : namedConjuncts(expr)) {
                            if (!isCoreBuiltin(sup)) {
                                String supAuth = canonicalAuthority(sup.getIRI().toString());
                                if (!supAuth.isEmpty() && !rootAuthorities.contains(supAuth)) {
                                    localExternalParentAuths
                                            .computeIfAbsent(localCls, k -> new LinkedHashSet<>()).add(supAuth);
                                }
                            }
                        }
                    }
                }
            }
        }
        for (var entry : localExternalParentAuths.entrySet()) {
            List<String> extAuths = List.copyOf(entry.getValue());
            for (int i = 0; i < extAuths.size(); i++) {
                for (int j = i + 1; j < extAuths.size(); j++) {
                    String a = extAuths.get(i);
                    String b = extAuths.get(j);
                    if (!reaches(extendsAuth, a, b) && !reaches(extendsAuth, b, a)) {
                        reaxiomatizedSubjects.add(entry.getKey().getIRI().toString());
                    }
                }
            }
        }
        if (!reaxiomatizedSubjects.isEmpty()) {
            hazards.add(Map.of(
                    "kind", "inline_cross_framework_reaxiomatization",
                    "subjects", reaxiomatizedSubjects.stream().limit(25).toList(),
                    "recommendation", "Move logical axioms linking or redefining external-framework terms "
                            + "into a dedicated bridge module."));
        }

        List<Map<String, Object>> collisions = new ArrayList<>();
        for (var e : labelToIris.entrySet()) {
            if (e.getValue().size() > 1 && collisions.size() < 25) {
                collisions.add(Map.of("label", e.getKey(), "iris", List.copyOf(e.getValue())));
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("frameworks_detected", List.copyOf(frameworksDetected));
        out.put("upper_frameworks_detected", List.copyOf(upperAuthorities));
        out.put("auxiliary_standards_detected", List.copyOf(auxiliaryStandards));
        out.put("cross_framework_hazards", hazards);
        out.put("label_collisions", collisions);
        out.put("clean", hazards.isEmpty());
        return out;
    }

    private static boolean isCoreBuiltin(OWLEntity entity) {
        return entity == null || entity.isBuiltIn() || isCoreBuiltinNamespace(entity.getIRI().toString());
    }

    private static boolean isCoreBuiltinNamespace(String iri) {
        return iri.startsWith("http://www.w3.org/2002/07/owl#")
                || iri.startsWith("http://www.w3.org/1999/02/22-rdf-syntax-ns#")
                || iri.startsWith("http://www.w3.org/2000/01/rdf-schema#")
                || iri.startsWith("http://www.w3.org/2001/XMLSchema#");
    }

    private static void recordStemVersion(String iri, Map<String, Set<String>> stemToVersions,
            Map<String, Set<String>> stemToRawIris) {
        StemAndVersion sv = stripVersionTokens(iri);
        if (sv.stem().isEmpty() || sv.version().isEmpty()) {
            return;
        }
        stemToVersions.computeIfAbsent(sv.stem(), k -> new LinkedHashSet<>()).add(sv.version());
        stemToRawIris.computeIfAbsent(sv.stem(), k -> new LinkedHashSet<>()).add(iri);
    }

    static StemAndVersion stripVersionTokens(String iri) {
        if (iri == null || iri.isBlank()) {
            return new StemAndVersion("", "");
        }
        try {
            URI uri = new URI(iri);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            String path = uri.getPath() == null ? "" : uri.getPath();
            path = EXTENSION_SUFFIX.matcher(path).replaceFirst("");
            String[] rawSegs = path.split("/");
            List<String> kept = new ArrayList<>();
            List<String> versions = new ArrayList<>();
            boolean prevWasYear = false;
            for (int i = 0; i < rawSegs.length; i++) {
                String seg = rawSegs[i];
                if (seg.isEmpty()) continue;
                String lower = seg.toLowerCase(Locale.ROOT);
                if (ISO_DATE_TOKEN.matcher(lower).matches()
                        || YEAR_TOKEN.matcher(lower).matches()
                        || YYYYMM_TOKEN.matcher(lower).matches()
                        || V_VERSION_TOKEN.matcher(lower).matches()
                        || SEMVER_TOKEN.matcher(lower).matches()
                        || (prevWasYear && MONTH_TOKEN.matcher(lower).matches())) {
                    versions.add(lower);
                    prevWasYear = YEAR_TOKEN.matcher(lower).matches();
                    continue;
                }
                prevWasYear = false;
                if (i == rawSegs.length - 1) {
                    Matcher m = FILENAME_VERSION_SUFFIX.matcher(lower);
                    if (m.matches() && !m.group(1).isEmpty()) {
                        kept.add(m.group(1));
                        versions.add(m.group(2));
                        continue;
                    }
                }
                kept.add(lower);
            }
            String stem = host + (kept.isEmpty() ? "" : "/" + String.join("/", kept));
            return new StemAndVersion(stem, String.join("/", versions));
        } catch (Exception ignored) {
            return new StemAndVersion("", "");
        }
    }

    static String canonicalAuthority(String iri) {
        if (iri == null || iri.isBlank() || isCoreBuiltinNamespace(iri)) {
            return "";
        }
        try {
            URI uri = new URI(iri);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            if (host.isEmpty()) return "";
            String path = uri.getPath() == null ? "" : uri.getPath();
            path = EXTENSION_SUFFIX.matcher(path).replaceFirst("");
            String[] rawSegs = path.split("/");
            List<String> segs = new ArrayList<>();
            boolean skippingLeadingNumbers = true;
            for (String s : rawSegs) {
                if (s.isEmpty()) continue;
                String lower = s.toLowerCase(Locale.ROOT);
                if (skippingLeadingNumbers && lower.matches("\\d+(?:-\\d+)*")) {
                    continue;
                }
                skippingLeadingNumbers = false;
                segs.add(lower);
            }
            if (segs.isEmpty()) {
                return host;
            }
            String s0 = segs.get(0);
            if (CONTAINER_SEGMENTS.contains(s0) && segs.size() > 1) {
                return host + "/" + s0 + "/" + normalizeIdPrefix(segs.get(1));
            }
            if (WRAPPER_SEGMENTS.contains(s0)) {
                return host;
            }
            if (segs.size() >= 2 || uri.getRawFragment() != null || path.endsWith("/")) {
                return host + "/" + normalizeIdPrefix(s0);
            }
            return host;
        } catch (Exception ignored) {
            return "";
        }
    }

    private static String normalizeIdPrefix(String segment) {
        Matcher m = NUMERIC_ID_SEGMENT.matcher(segment);
        if (m.matches()) {
            return m.group(1).toLowerCase(Locale.ROOT);
        }
        return segment;
    }

    private static List<OWLClass> namedConjuncts(OWLClassExpression expr) {
        if (!expr.isAnonymous()) {
            return List.of(expr.asOWLClass());
        }
        if (expr instanceof OWLObjectIntersectionOf inter) {
            List<OWLClass> out = new ArrayList<>();
            for (OWLClassExpression op : inter.getOperands()) {
                if (!op.isAnonymous()) {
                    out.add(op.asOWLClass());
                }
            }
            return out;
        }
        return List.of();
    }

    private static boolean reaches(Map<String, Set<String>> graph, String from, String target) {
        if (from.equals(target)) return true;
        Set<String> visited = new HashSet<>();
        Deque<String> queue = new ArrayDeque<>();
        queue.add(from);
        visited.add(from);
        while (!queue.isEmpty()) {
            String cur = queue.poll();
            for (String next : graph.getOrDefault(cur, Set.of())) {
                if (next.equals(target)) return true;
                if (visited.add(next)) queue.add(next);
            }
        }
        return false;
    }

    private static boolean isDuplicateOntologyCopy(OWLOntology o1, OWLOntology o2) {
        Set<OWLEntity> d1 = new HashSet<>();
        for (OWLDeclarationAxiom ax : o1.getAxioms(AxiomType.DECLARATION)) {
            OWLEntity e = ax.getEntity();
            if (!isCoreBuiltin(e) && !e.isOWLAnnotationProperty()) {
                d1.add(e);
            }
        }
        Set<OWLEntity> d2 = new HashSet<>();
        for (OWLDeclarationAxiom ax : o2.getAxioms(AxiomType.DECLARATION)) {
            OWLEntity e = ax.getEntity();
            if (!isCoreBuiltin(e) && !e.isOWLAnnotationProperty()) {
                d2.add(e);
            }
        }
        int minSize = Math.min(d1.size(), d2.size());
        if (minSize < 10) {
            return false;
        }
        int shared = 0;
        for (OWLEntity e : d2) {
            if (d1.contains(e)) {
                shared++;
            }
        }
        return shared >= 10 && shared * 2 >= minSize;
    }

    private static OWLEntity axiomSubject(OWLAxiom ax) {
        if (ax instanceof OWLSubClassOfAxiom sc) {
            return !sc.getSubClass().isAnonymous() ? sc.getSubClass().asOWLClass() : null;
        }
        if (ax instanceof OWLSubObjectPropertyOfAxiom sp) {
            return !sp.getSubProperty().isAnonymous() ? sp.getSubProperty().asOWLObjectProperty() : null;
        }
        if (ax instanceof OWLSubDataPropertyOfAxiom sdp) {
            return !sdp.getSubProperty().isAnonymous() ? sdp.getSubProperty().asOWLDataProperty() : null;
        }
        if (ax instanceof OWLObjectPropertyDomainAxiom d) {
            return !d.getProperty().isAnonymous() ? d.getProperty().asOWLObjectProperty() : null;
        }
        if (ax instanceof OWLObjectPropertyRangeAxiom r) {
            return !r.getProperty().isAnonymous() ? r.getProperty().asOWLObjectProperty() : null;
        }
        if (ax instanceof OWLDataPropertyDomainAxiom dd) {
            return !dd.getProperty().isAnonymous() ? dd.getProperty().asOWLDataProperty() : null;
        }
        if (ax instanceof OWLDataPropertyRangeAxiom dr) {
            return !dr.getProperty().isAnonymous() ? dr.getProperty().asOWLDataProperty() : null;
        }
        if (ax instanceof OWLEquivalentClassesAxiom eq) {
            var named = eq.getClassExpressionsAsList().stream()
                    .filter(e -> !e.isAnonymous()).map(OWLClassExpression::asOWLClass).toList();
            if (named.size() == 1) {
                return named.get(0);
            }
        }
        if (ax instanceof OWLEquivalentObjectPropertiesAxiom ep) {
            var named = ep.getProperties().stream()
                    .filter(p -> !p.isAnonymous()).map(p -> p.asOWLObjectProperty()).toList();
            if (named.size() == 1) {
                return named.get(0);
            }
        }
        return null;
    }

    private static final class Tarjan {
        private final Map<OWLOntology, Set<OWLOntology>> graph;
        private final Map<OWLOntology, Integer> indexes = new HashMap<>();
        private final Map<OWLOntology, Integer> lowLinks = new HashMap<>();
        private final Deque<OWLOntology> stack = new ArrayDeque<>();
        private final Set<OWLOntology> onStack = new HashSet<>();
        private final List<Set<OWLOntology>> components = new ArrayList<>();
        private int nextIndex;

        Tarjan(Map<OWLOntology, Set<OWLOntology>> graph) {
            this.graph = graph;
        }

        List<Set<OWLOntology>> components() {
            List<OWLOntology> nodes = new ArrayList<>(graph.keySet());
            nodes.sort(Comparator.comparing(Object::toString));
            for (OWLOntology node : nodes) if (!indexes.containsKey(node)) visit(node);
            return components;
        }

        private void visit(OWLOntology node) {
            indexes.put(node, nextIndex);
            lowLinks.put(node, nextIndex++);
            stack.push(node);
            onStack.add(node);
            List<OWLOntology> targets = new ArrayList<>(graph.getOrDefault(node, Set.of()));
            targets.sort(Comparator.comparing(Object::toString));
            for (OWLOntology target : targets) {
                if (!indexes.containsKey(target)) {
                    visit(target);
                    lowLinks.put(node, Math.min(lowLinks.get(node), lowLinks.get(target)));
                } else if (onStack.contains(target)) {
                    lowLinks.put(node, Math.min(lowLinks.get(node), indexes.get(target)));
                }
            }
            if (lowLinks.get(node).equals(indexes.get(node))) {
                Set<OWLOntology> component = new LinkedHashSet<>();
                OWLOntology member;
                do {
                    member = stack.pop();
                    onStack.remove(member);
                    component.add(member);
                } while (!member.equals(node));
                components.add(component);
            }
        }
    }
}
