package io.github.hakjuoh.protege_mcp.core.qc;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.Property;
import org.apache.jena.rdf.model.RDFList;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.rdf.model.Statement;
import org.apache.jena.rdf.model.StmtIterator;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;
import org.apache.jena.riot.RDFLanguages;
import org.apache.jena.riot.RiotException;
import org.semanticweb.owlapi.model.MissingImportHandlingStrategy;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyCreationException;
import org.semanticweb.owlapi.model.OWLOntologyLoaderConfiguration;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;
import io.github.hakjuoh.protege_mcp.core.owl.IriNames;
import io.github.hakjuoh.protege_mcp.core.owl.OwlManagers;

/**
 * Ontology-agnostic requirements and verification traceability audit across the owned TBox
 * signature (classes, object properties, data properties) versus competency questions, SHACL
 * shapes, positive test suites, and negative conflict suites.
 */
public final class CoverageAuditService {

    public static final int DEFAULT_LIMIT = 100;
    public static final int MAX_LIMIT = 500;
    private static final int MAX_LIST_SAMPLE = 200;

    private static final String SH_NS = "http://www.w3.org/ns/shacl#";
    private static final Pattern SPARQL_PREFIX_PATTERN = Pattern.compile(
            "(?i)\\bPREFIX\\s+([A-Za-z0-9_-]*):\\s*<([^>\\s]+)>");
    private static final Pattern IRI_BRACKET_PATTERN = Pattern.compile("<([^>\\s]+)>");
    /**
     * A prefixed name in a query. The prefix may be empty (the default prefix, {@code :Process}), and the
     * local name never ends in '.' so a triple-terminating dot ({@code ex:Process.}) is not swallowed.
     */
    private static final Pattern CURIE_PATTERN = Pattern.compile(
            "(?<![A-Za-z0-9_/:])([A-Za-z][A-Za-z0-9_-]*)?:([A-Za-z0-9_](?:[A-Za-z0-9_.-]*[A-Za-z0-9_-])?)");
    private static final Pattern DL_TOKEN_PATTERN = Pattern.compile(
            "'([^']+)'|\"([^\"]+)\"|([A-Za-z0-9_.:-]+)");

    private CoverageAuditService() {
    }

    public record CqInput(
            String id,
            String status,
            String text,
            String queryLang,
            String query,
            List<String> relatedEntities) {
    }

    public record SuiteFixtureInput(
            String suiteId,
            List<Path> fixturePaths) {
    }

    public record Options(
            boolean includeImports,
            String entityType,
            boolean onlyUncovered,
            int limit,
            int offset) {

        public Options {
            entityType = normalizeEntityTypeFilter(entityType);
            limit = limit <= 0 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);
            offset = Math.max(0, offset);
        }

        public static Options defaults() {
            return new Options(false, "all", false, DEFAULT_LIMIT, 0);
        }
    }

    public static Map<String, Object> analyze(
            OWLOntology active,
            List<CqInput> cqs,
            Map<String, String> prefixMap,
            List<Path> shaclPaths,
            List<SuiteFixtureInput> testSuites,
            List<SuiteFixtureInput> conflictSuites,
            Options options) {
        if (active == null) {
            throw new IllegalArgumentException("active ontology must not be null");
        }
        Options opts = options == null ? Options.defaults() : options;
        Set<OWLOntology> closure = active.getImportsClosure();
        Set<OWLOntology> scope = opts.includeImports() ? closure : Set.of(active);

        OwnedSignature signature = OwnedSignature.of(scope, closure);
        Map<String, OWLEntity> ownedByIri = new LinkedHashMap<>();
        for (OWLClass c : signature.ownedClasses) {
            ownedByIri.put(c.getIRI().toString(), c);
        }
        for (OWLObjectProperty op : signature.objectProperties) {
            ownedByIri.put(op.getIRI().toString(), op);
        }
        for (OWLDataProperty dp : signature.dataProperties) {
            ownedByIri.put(dp.getIRI().toString(), dp);
        }

        EntityIndex closureIndex = EntityIndex.build(closure, prefixMap);

        Map<String, Set<String>> cqHits = new LinkedHashMap<>();
        Map<String, Set<String>> shaclHits = new LinkedHashMap<>();
        Map<String, Set<String>> testSuiteHits = new LinkedHashMap<>();
        Map<String, Set<String>> conflictSuiteHits = new LinkedHashMap<>();

        int listSampleCap = Math.min(opts.limit(), MAX_LIST_SAMPLE);
        List<Map<String, Object>> draftCqs = new ArrayList<>();
        List<Map<String, Object>> orphanedRefs = new ArrayList<>();
        int activeCqCount = 0;
        int draftCqCount = 0;

        if (cqs != null) {
            for (CqInput cq : cqs) {
                if ("retired".equalsIgnoreCase(cq.status())) {
                    continue;
                }
                String cqId = cq.id() == null ? "CQ" : cq.id();
                boolean isDraft = "draft".equalsIgnoreCase(cq.status())
                        || cq.query() == null || cq.query().isBlank();
                if (isDraft) {
                    draftCqCount++;
                    if (draftCqs.size() < listSampleCap) {
                        Map<String, Object> row = new LinkedHashMap<>();
                        row.put("id", cqId);
                        row.put("status", cq.status() == null ? "draft" : cq.status());
                        if (cq.text() != null && !cq.text().isBlank()) {
                            row.put("text", cq.text());
                        }
                        draftCqs.add(row);
                    }
                } else {
                    activeCqCount++;
                }

                if (cq.relatedEntities() != null) {
                    for (String ref : cq.relatedEntities()) {
                        if (ref == null || ref.isBlank()) {
                            continue;
                        }
                        OWLEntity resolved = closureIndex.resolve(ref);
                        if (resolved == null) {
                            if (orphanedRefs.size() < listSampleCap) {
                                orphanedRefs.add(Map.of("cq_id", cqId, "reference", ref));
                            }
                        } else {
                            String iri = resolved.getIRI().toString();
                            if (ownedByIri.containsKey(iri)) {
                                cqHits.computeIfAbsent(iri, k -> new LinkedHashSet<>()).add(cqId);
                            }
                        }
                    }
                }

                if (cq.query() != null && !cq.query().isBlank()) {
                    if ("dl".equalsIgnoreCase(cq.queryLang())) {
                        scanDlQuery(cq.query(), cqId, closureIndex, ownedByIri, cqHits);
                    } else {
                        scanSparqlQuery(cq.query(), cqId, prefixMap, ownedByIri, cqHits);
                    }
                }
            }
        }

        int shaclFilesScanned = 0;
        if (shaclPaths != null) {
            for (Path shaclPath : shaclPaths) {
                if (shaclPath != null && Files.isRegularFile(shaclPath)) {
                    shaclFilesScanned++;
                    scanShaclFile(shaclPath, ownedByIri, shaclHits);
                }
            }
        }

        int testSuitesScanned = scanSuites(testSuites, ownedByIri, testSuiteHits);
        int conflictSuitesScanned = scanSuites(conflictSuites, ownedByIri, conflictSuiteHits);

        List<OWLEntity> allSorted = new ArrayList<>(ownedByIri.values());
        allSorted.sort(Comparator.comparing(e -> e.getIRI().toString()));

        int totalClasses = signature.ownedClasses.size();
        int totalObjectProps = signature.objectProperties.size();
        int totalDataProps = signature.dataProperties.size();
        int coveredClasses = 0;
        int coveredProps = 0;
        int cqCoveredClasses = 0;
        int shaclCoveredClasses = 0;
        int testCoveredClasses = 0;
        int conflictCoveredClasses = 0;

        List<Map<String, Object>> uncoveredClasses = new ArrayList<>();
        List<Map<String, Object>> uncoveredProperties = new ArrayList<>();
        int uncoveredClassesTotal = 0;
        int uncoveredPropertiesTotal = 0;
        List<Map<String, Object>> matchingRows = new ArrayList<>();

        for (OWLEntity entity : allSorted) {
            String iri = entity.getIRI().toString();
            String entityType = entityTypeName(entity);
            Set<String> cqsFor = cqHits.getOrDefault(iri, Set.of());
            Set<String> shaclFor = shaclHits.getOrDefault(iri, Set.of());
            Set<String> testsFor = testSuiteHits.getOrDefault(iri, Set.of());
            Set<String> conflictsFor = conflictSuiteHits.getOrDefault(iri, Set.of());
            boolean covered = !cqsFor.isEmpty() || !shaclFor.isEmpty()
                    || !testsFor.isEmpty() || !conflictsFor.isEmpty();

            if (entity.isOWLClass()) {
                if (covered) coveredClasses++;
                if (!cqsFor.isEmpty()) cqCoveredClasses++;
                if (!shaclFor.isEmpty()) shaclCoveredClasses++;
                if (!testsFor.isEmpty()) testCoveredClasses++;
                if (!conflictsFor.isEmpty()) conflictCoveredClasses++;
                if (!covered) {
                    uncoveredClassesTotal++;
                    if (uncoveredClasses.size() < listSampleCap) {
                        uncoveredClasses.add(entityRefMap(entity, entityType, closure));
                    }
                }
            } else {
                if (covered) coveredProps++;
                if (!covered) {
                    uncoveredPropertiesTotal++;
                    if (uncoveredProperties.size() < listSampleCap) {
                        uncoveredProperties.add(entityRefMap(entity, entityType, closure));
                    }
                }
            }

            if (!"all".equals(opts.entityType()) && !opts.entityType().equals(entityType)) {
                continue;
            }
            if (opts.onlyUncovered() && covered) {
                continue;
            }

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("iri", iri);
            row.put("entity_type", entityType);
            String label = HeadlessEntitySupport.preferredLabel(entity, closure);
            if (label != null) {
                row.put("label", label);
            }
            row.put("covered", covered);
            row.put("covered_by_cqs", List.copyOf(cqsFor));
            row.put("covered_by_shacl", List.copyOf(shaclFor));
            row.put("covered_by_test_suites", List.copyOf(testsFor));
            row.put("covered_by_conflict_suites", List.copyOf(conflictsFor));
            matchingRows.add(row);
        }

        int totalMatching = matchingRows.size();
        int from = Math.min(opts.offset(), totalMatching);
        int to = Math.min(from + opts.limit(), totalMatching);
        List<Map<String, Object>> page = matchingRows.subList(from, to);
        boolean truncated = to < totalMatching;

        TboxAxiomCoverageAnalyzer.Result axiomCoverage = TboxAxiomCoverageAnalyzer.analyze(
                scope, closure, ownedByIri, cqHits, shaclHits, testSuiteHits, conflictSuiteHits,
                listSampleCap);

        int totalProps = totalObjectProps + totalDataProps;
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("total_classes", totalClasses);
        summary.put("total_object_properties", totalObjectProps);
        summary.put("total_data_properties", totalDataProps);
        summary.put("covered_classes", coveredClasses);
        summary.put("covered_properties", coveredProps);
        summary.put("cq_covered_classes", cqCoveredClasses);
        summary.put("shacl_covered_classes", shaclCoveredClasses);
        summary.put("test_suite_covered_classes", testCoveredClasses);
        summary.put("conflict_suite_covered_classes", conflictCoveredClasses);
        summary.put("class_coverage_ratio", round4(totalClasses == 0 ? 1.0 : (double) coveredClasses / totalClasses));
        summary.put("property_coverage_ratio", round4(totalProps == 0 ? 1.0 : (double) coveredProps / totalProps));
        summary.put("total_cqs", cqs == null ? 0 : cqs.size());
        summary.put("active_cqs", activeCqCount);
        summary.put("draft_cq_count", draftCqCount);
        summary.put("shacl_files_scanned", shaclFilesScanned);
        summary.put("test_suites_scanned", testSuitesScanned);
        summary.put("conflict_suites_scanned", conflictSuitesScanned);
        summary.put("orphaned_related_entity_count", orphanedRefs.size());
        axiomCoverage.appendToSummary(summary);

        boolean reviewRequired = !uncoveredClasses.isEmpty() || !uncoveredProperties.isEmpty()
                || !draftCqs.isEmpty() || !orphanedRefs.isEmpty() || axiomCoverage.hasReviewGaps();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("summary", summary);
        out.put("axiom_coverage", axiomCoverage.toAxiomCoverageMap());
        out.put("entity_matrix", page);
        out.put("total_matching_entities", totalMatching);
        out.put("offset", from);
        out.put("limit", opts.limit());
        out.put("truncated", truncated);
        out.put("uncovered_classes", uncoveredClasses);
        if (uncoveredClassesTotal > uncoveredClasses.size()) {
            out.put("uncovered_classes_truncated", true);
        }
        out.put("uncovered_properties", uncoveredProperties);
        if (uncoveredPropertiesTotal > uncoveredProperties.size()) {
            out.put("uncovered_properties_truncated", true);
        }
        out.put("draft_cqs", draftCqs);
        out.put("orphaned_related_entities", orphanedRefs);
        out.put("review_required", reviewRequired);
        return out;
    }

    private static void scanSparqlQuery(String query, String cqId, Map<String, String> globalPrefixes,
            Map<String, OWLEntity> ownedByIri, Map<String, Set<String>> cqHits) {
        Map<String, String> effectivePrefixes = new LinkedHashMap<>();
        if (globalPrefixes != null) {
            for (Map.Entry<String, String> e : globalPrefixes.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    String k = e.getKey().endsWith(":")
                            ? e.getKey().substring(0, e.getKey().length() - 1)
                            : e.getKey();
                    effectivePrefixes.put(k, e.getValue());
                }
            }
        }
        Matcher pm = SPARQL_PREFIX_PATTERN.matcher(query);
        while (pm.find()) {
            effectivePrefixes.put(pm.group(1), pm.group(2));
        }

        Matcher bm = IRI_BRACKET_PATTERN.matcher(query);
        while (bm.find()) {
            String iri = bm.group(1);
            if (ownedByIri.containsKey(iri)) {
                cqHits.computeIfAbsent(iri, k -> new LinkedHashSet<>()).add(cqId);
            }
        }

        Matcher cm = CURIE_PATTERN.matcher(query);
        while (cm.find()) {
            String ns = effectivePrefixes.get(cm.group(1) == null ? "" : cm.group(1));
            if (ns != null) {
                String expanded = ns + cm.group(2);
                if (ownedByIri.containsKey(expanded)) {
                    cqHits.computeIfAbsent(expanded, k -> new LinkedHashSet<>()).add(cqId);
                }
            }
        }
    }

    private static void scanDlQuery(String query, String cqId, EntityIndex index,
            Map<String, OWLEntity> ownedByIri, Map<String, Set<String>> cqHits) {
        Matcher m = DL_TOKEN_PATTERN.matcher(query);
        while (m.find()) {
            String tok = m.group(1) != null ? m.group(1)
                    : (m.group(2) != null ? m.group(2) : m.group(3));
            if (tok == null || tok.isBlank()) {
                continue;
            }
            OWLEntity resolved = index.resolve(tok);
            if (resolved != null) {
                String iri = resolved.getIRI().toString();
                if (ownedByIri.containsKey(iri)) {
                    cqHits.computeIfAbsent(iri, k -> new LinkedHashSet<>()).add(cqId);
                }
            }
        }
    }

    private static void scanShaclFile(Path shaclPath, Map<String, OWLEntity> ownedByIri,
            Map<String, Set<String>> shaclHits) {
        String sourceName = shaclPath.getFileName() == null ? shaclPath.toString() : shaclPath.getFileName().toString();
        Model model = ModelFactory.createDefaultModel();
        try {
            byte[] bytes = Files.readAllBytes(shaclPath);
            Lang lang = RDFLanguages.filenameToLang(sourceName, Lang.TURTLE);
            RDFDataMgr.read(model, new ByteArrayInputStream(bytes), lang);
        } catch (IOException | RiotException ignored) {
            return;
        }

        List<Property> directProps = List.of(
                model.createProperty(SH_NS, "targetClass"),
                model.createProperty(SH_NS, "class"),
                model.createProperty(SH_NS, "path"),
                model.createProperty(SH_NS, "inversePath"),
                model.createProperty(SH_NS, "zeroOrMorePath"),
                model.createProperty(SH_NS, "oneOrMorePath"),
                model.createProperty(SH_NS, "zeroOrOnePath"));
        for (Property prop : directProps) {
            StmtIterator it = model.listStatements(null, prop, (RDFNode) null);
            while (it.hasNext()) {
                Statement stmt = it.next();
                collectShaclNode(stmt.getObject(), sourceName, ownedByIri, shaclHits, new LinkedHashSet<>());
            }
        }

        Property altPath = model.createProperty(SH_NS, "alternativePath");
        StmtIterator altIt = model.listStatements(null, altPath, (RDFNode) null);
        while (altIt.hasNext()) {
            RDFNode obj = altIt.next().getObject();
            collectShaclNode(obj, sourceName, ownedByIri, shaclHits, new LinkedHashSet<>());
        }
    }

    private static void collectShaclNode(RDFNode node, String sourceName, Map<String, OWLEntity> ownedByIri,
            Map<String, Set<String>> shaclHits, Set<Resource> visited) {
        if (node == null) {
            return;
        }
        if (node.isURIResource()) {
            String uri = node.asResource().getURI();
            if (ownedByIri.containsKey(uri)) {
                shaclHits.computeIfAbsent(uri, k -> new LinkedHashSet<>()).add(sourceName);
            }
            return;
        }
        if (node.isAnon()) {
            Resource res = node.asResource();
            if (!visited.add(res)) {
                return;
            }
            if (res.canAs(RDFList.class)) {
                for (RDFNode item : res.as(RDFList.class).asJavaList()) {
                    collectShaclNode(item, sourceName, ownedByIri, shaclHits, visited);
                }
            }
        }
    }

    private static int scanSuites(List<SuiteFixtureInput> suites, Map<String, OWLEntity> ownedByIri,
            Map<String, Set<String>> suiteHits) {
        if (suites == null || suites.isEmpty()) {
            return 0;
        }
        int scanned = 0;
        for (SuiteFixtureInput suite : suites) {
            if (suite == null || suite.fixturePaths() == null || suite.fixturePaths().isEmpty()) {
                continue;
            }
            boolean anyLoaded = false;
            for (Path fixturePath : suite.fixturePaths()) {
                if (fixturePath == null || !Files.isRegularFile(fixturePath)) {
                    continue;
                }
                // Coverage only needs the fixture's own signature: never follow its owl:imports.
                OWLOntologyManager mgr = OwlManagers.createWithoutImportResolution();
                OWLOntologyLoaderConfiguration cfg = new OWLOntologyLoaderConfiguration()
                        .setMissingImportHandlingStrategy(MissingImportHandlingStrategy.SILENT)
                        .setFollowRedirects(false);
                try {
                    OWLOntology ont = mgr.loadOntologyFromOntologyDocument(
                            new org.semanticweb.owlapi.io.FileDocumentSource(fixturePath.toFile()), cfg);
                    anyLoaded = true;
                    for (OWLEntity e : ont.getSignature()) {
                        String iri = e.getIRI().toString();
                        if (ownedByIri.containsKey(iri)) {
                            suiteHits.computeIfAbsent(iri, k -> new LinkedHashSet<>()).add(suite.suiteId());
                        }
                    }
                } catch (OWLOntologyCreationException ignored) {
                    // Non-fatal: continue scanning remaining fixtures
                }
            }
            if (anyLoaded) {
                scanned++;
            }
        }
        return scanned;
    }

    private static Map<String, Object> entityRefMap(OWLEntity entity, String entityType,
            Set<OWLOntology> closure) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("iri", entity.getIRI().toString());
        m.put("entity_type", entityType);
        String label = HeadlessEntitySupport.preferredLabel(entity, closure);
        if (label != null) {
            m.put("label", label);
        }
        return m;
    }

    private static String entityTypeName(OWLEntity entity) {
        if (entity.isOWLClass()) return "class";
        if (entity.isOWLObjectProperty()) return "object_property";
        if (entity.isOWLDataProperty()) return "data_property";
        return "entity";
    }

    private static String normalizeEntityTypeFilter(String raw) {
        if (raw == null || raw.isBlank()) {
            return "all";
        }
        String norm = raw.trim().toLowerCase(Locale.ROOT);
        return switch (norm) {
            case "all", "class", "object_property", "data_property" -> norm;
            default -> throw new IllegalArgumentException(
                    "entity_type must be one of all, class, object_property, data_property (got '" + raw + "').");
        };
    }

    private static double round4(double val) {
        return Math.round(val * 10000.0) / 10000.0;
    }

    private static final class EntityIndex {
        private final Map<String, OWLEntity> exactIri = new LinkedHashMap<>();
        private final Map<String, OWLEntity> byKey = new LinkedHashMap<>();
        private final Set<String> ambiguous = new LinkedHashSet<>();
        private final Map<String, String> prefixes = new LinkedHashMap<>();

        static EntityIndex build(Set<OWLOntology> closure, Map<String, String> prefixMap) {
            EntityIndex idx = new EntityIndex();
            if (prefixMap != null) {
                for (Map.Entry<String, String> e : prefixMap.entrySet()) {
                    if (e.getKey() != null && e.getValue() != null) {
                        String k = e.getKey().endsWith(":")
                                ? e.getKey().substring(0, e.getKey().length() - 1)
                                : e.getKey();
                        idx.prefixes.put(k, e.getValue());
                    }
                }
            }
            for (OWLOntology ont : closure) {
                for (OWLEntity e : ont.getSignature()) {
                    if (e.isBuiltIn()) {
                        continue;
                    }
                    String iri = e.getIRI().toString();
                    idx.exactIri.putIfAbsent(iri, e);
                    idx.register(IriNames.localName(iri), e);
                    String label = HeadlessEntitySupport.preferredLabel(e, closure);
                    if (label != null && !label.isBlank()) {
                        idx.register(label, e);
                    }
                }
            }
            return idx;
        }

        private void register(String rawKey, OWLEntity entity) {
            if (rawKey == null || rawKey.isBlank()) {
                return;
            }
            String norm = rawKey.trim().toLowerCase(Locale.ROOT);
            OWLEntity existing = byKey.get(norm);
            if (existing == null) {
                if (!ambiguous.contains(norm)) {
                    byKey.put(norm, entity);
                }
            } else if (!existing.getIRI().equals(entity.getIRI())) {
                byKey.remove(norm);
                ambiguous.add(norm);
            }
        }

        OWLEntity resolve(String ref) {
            if (ref == null || ref.isBlank()) {
                return null;
            }
            String trimmed = ref.trim();
            OWLEntity direct = exactIri.get(trimmed);
            if (direct != null) {
                return direct;
            }
            int colon = trimmed.indexOf(':');
            if (colon > 0 && !trimmed.contains("://")) {
                String pfx = trimmed.substring(0, colon);
                String local = trimmed.substring(colon + 1);
                String ns = prefixes.get(pfx);
                if (ns != null) {
                    OWLEntity curieHit = exactIri.get(ns + local);
                    if (curieHit != null) {
                        return curieHit;
                    }
                }
            }
            return byKey.get(trimmed.toLowerCase(Locale.ROOT));
        }
    }
}
