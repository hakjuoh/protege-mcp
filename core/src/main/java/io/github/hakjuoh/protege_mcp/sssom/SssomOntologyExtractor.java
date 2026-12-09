package io.github.hakjuoh.protege_mcp.sssom;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLAnnotationValue;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.vocab.OWLRDFVocabulary;

/**
 * Extracts {@code oboInOwl:hasDbXref} and {@code skos:*Match} annotations from OWL ontologies into
 * an {@link SssomDocument} for isolated candidate staging and governed triage.
 */
public final class SssomOntologyExtractor {

    public static final int DEFAULT_MAX_MAPPINGS = 5_000;
    public static final String DEFAULT_JUSTIFICATION = "semapv:UnspecifiedMatching";
    private static final String OBO_IN_OWL_NS = "http://www.geneontology.org/formats/oboInOwl#";
    private static final String SKOS_NS = "http://www.w3.org/2004/02/skos/core#";
    private static final String SKOS_PREF_LABEL = SKOS_NS + "prefLabel";

    private static final Map<String, String> ANNOTATION_TO_PREDICATE = Map.of(
            OBO_IN_OWL_NS + "hasDbXref", "oboInOwl:hasDbXref",
            SKOS_NS + "exactMatch", "skos:exactMatch",
            SKOS_NS + "closeMatch", "skos:closeMatch",
            SKOS_NS + "broadMatch", "skos:broadMatch",
            SKOS_NS + "narrowMatch", "skos:narrowMatch",
            SKOS_NS + "relatedMatch", "skos:relatedMatch");

    private static final java.util.regex.Pattern VALID_PREFIX =
            java.util.regex.Pattern.compile("^[A-Za-z][A-Za-z0-9_.-]{0,63}$");

    private SssomOntologyExtractor() {
    }

    public record ExtractionResult(SssomDocument document, int extractedCount, int skippedCount,
            boolean truncated, List<String> unresolvedPrefixes) {
    }

    public static ExtractionResult extract(OWLOntology active, Collection<OWLOntology> closure,
            boolean includeImports, Map<String, String> configuredPrefixes,
            String justification, int maxMappings,
            Map<String, Object> metadata, Map<String, String> extraPrefixMap) {
        if (active == null) {
            throw new IllegalArgumentException("active ontology is required");
        }
        int cap = maxMappings <= 0 ? DEFAULT_MAX_MAPPINGS : Math.min(maxMappings, DEFAULT_MAX_MAPPINGS);
        String resolvedJustification = justification == null || justification.isBlank()
                ? DEFAULT_JUSTIFICATION : justification.trim();

        List<OWLOntology> scope = new ArrayList<>();
        if (includeImports && closure != null && !closure.isEmpty()) {
            scope.addAll(closure);
        } else {
            scope.add(active);
        }

        Map<String, String> prefixes = new LinkedHashMap<>();
        putValidPrefixes(prefixes, configuredPrefixes);
        putValidPrefixes(prefixes, extraPrefixMap);

        Map<String, String> labels = collectLabels(scope);
        List<MappingRecord> rawRows = new ArrayList<>();
        int skipped = 0;
        Set<String> unresolved = new TreeSet<>();
        boolean usedOboInOwl = false;

        for (OWLOntology ont : scope) {
            String sourceOnt = ont.getOntologyID().getOntologyIRI()
                    .transform(IRI::toString).orNull();
            for (OWLAnnotationAssertionAxiom ax : ont.getAxioms(AxiomType.ANNOTATION_ASSERTION)) {
                String predicate = ANNOTATION_TO_PREDICATE.get(
                        ax.getProperty().getIRI().toString());
                if (predicate == null) {
                    continue;
                }
                if (!(ax.getSubject() instanceof IRI subjectIri)) {
                    skipped++;
                    continue;
                }
                String objectId = resolveObjectValue(ax.getValue(), prefixes, unresolved);
                if (objectId == null) {
                    skipped++;
                    continue;
                }
                if ("oboInOwl:hasDbXref".equals(predicate)) {
                    usedOboInOwl = true;
                }
                Map<String, String> cells = new LinkedHashMap<>();
                cells.put("subject_id", subjectIri.toString());
                String subjectLabel = labels.get(subjectIri.toString());
                if (subjectLabel != null && !subjectLabel.isBlank()) {
                    cells.put("subject_label", subjectLabel);
                }
                cells.put("predicate_id", predicate);
                cells.put("object_id", objectId);
                cells.put("mapping_justification", resolvedJustification);
                if (sourceOnt != null) {
                    cells.put("mapping_source", sourceOnt);
                }
                rawRows.add(new MappingRecord(cells));
            }
        }

        if (usedOboInOwl) {
            prefixes.putIfAbsent("oboInOwl", OBO_IN_OWL_NS);
        }
        rawRows.sort(Comparator.comparing(MappingRecord::subjectId)
                .thenComparing(MappingRecord::predicateId)
                .thenComparing(MappingRecord::objectId)
                .thenComparing(r -> r.value("mapping_source")));

        boolean truncated = rawRows.size() > cap;
        List<MappingRecord> bounded = truncated ? rawRows.subList(0, cap) : rawRows;

        Set<String> cols = new LinkedHashSet<>(List.of(
                "mapping_id", "subject_id", "subject_label", "predicate_id",
                "object_id", "mapping_justification", "mapping_source"));
        SssomDocument doc = new SssomDocument(
                metadata == null ? Map.of() : metadata,
                prefixes,
                List.copyOf(cols),
                bounded).canonical(prefixes);

        return new ExtractionResult(doc, doc.records().size(), skipped, truncated,
                List.copyOf(unresolved));
    }

    private static Map<String, String> collectLabels(List<OWLOntology> scope) {
        Map<String, String> labels = new LinkedHashMap<>();
        String rdfsLabel = OWLRDFVocabulary.RDFS_LABEL.getIRI().toString();
        for (OWLOntology ont : scope) {
            for (OWLAnnotationAssertionAxiom ax : ont.getAxioms(AxiomType.ANNOTATION_ASSERTION)) {
                String prop = ax.getProperty().getIRI().toString();
                if (!rdfsLabel.equals(prop) && !SKOS_PREF_LABEL.equals(prop)) {
                    continue;
                }
                if (ax.getSubject() instanceof IRI subjectIri
                        && ax.getValue() instanceof OWLLiteral lit
                        && !lit.getLiteral().isBlank()) {
                    labels.putIfAbsent(subjectIri.toString(), lit.getLiteral().trim());
                }
            }
        }
        return labels;
    }

    private static String resolveObjectValue(OWLAnnotationValue value, Map<String, String> prefixes,
            Set<String> unresolved) {
        if (value instanceof IRI iri) {
            return iri.toString();
        }
        if (value instanceof OWLLiteral lit) {
            String raw = lit.getLiteral().trim();
            if (raw.isEmpty() || containsWhitespaceOrControl(raw)) {
                unresolved.add("malformed_literal");
                return null;
            }
            int colon = raw.indexOf(':');
            if (colon > 0 && colon < raw.length() - 1) {
                String prefix = raw.substring(0, colon);
                if (prefixes.containsKey(prefix) || SssomParser.BUILTIN_PREFIXES.containsKey(prefix)) {
                    return raw;
                }
                if (!raw.contains("://") && !prefix.equals("urn")) {
                    unresolved.add(prefix);
                    return null;
                }
            }
            try {
                URI uri = URI.create(raw);
                if (uri.isAbsolute()) {
                    return raw;
                }
            } catch (IllegalArgumentException ignored) {
                // fall through
            }
            unresolved.add("unrecognized_xref");
            return null;
        }
        return null;
    }

    private static boolean containsWhitespaceOrControl(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c) || Character.isISOControl(c)) {
                return true;
            }
        }
        return false;
    }

    private static void putValidPrefixes(Map<String, String> out, Map<String, String> source) {
        if (source == null || source.isEmpty()) {
            return;
        }
        for (Map.Entry<String, String> entry : source.entrySet()) {
            String rawKey = entry.getKey();
            String rawVal = entry.getValue();
            if (rawKey == null || rawVal == null) {
                continue;
            }
            String key = rawKey.endsWith(":") ? rawKey.substring(0, rawKey.length() - 1) : rawKey;
            key = key.trim();
            String val = rawVal.trim();
            if (!VALID_PREFIX.matcher(key).matches() || val.isEmpty()) {
                continue;
            }
            try {
                if (!URI.create(val).isAbsolute()) {
                    continue;
                }
            } catch (IllegalArgumentException ignored) {
                continue;
            }
            String builtin = SssomParser.BUILTIN_PREFIXES.get(key);
            if (builtin != null && !builtin.equals(val)) {
                continue;
            }
            out.put(key, val);
        }
    }
}
