package io.github.hakjuoh.protege_mcp.core.qc;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLSubAnnotationPropertyOfAxiom;

/**
 * Shared reserved-namespace predicates and 3-tier ontology-agnostic label/definition property
 * resolution for structural, governance, summary, and search services.
 */
public final class EntityVocabulary {

    public static final String RDFS_LABEL = "http://www.w3.org/2000/01/rdf-schema#label";
    public static final String RDFS_COMMENT = "http://www.w3.org/2000/01/rdf-schema#comment";
    public static final String SKOS_PREF_LABEL = "http://www.w3.org/2004/02/skos/core#prefLabel";
    public static final String SKOS_ALT_LABEL = "http://www.w3.org/2004/02/skos/core#altLabel";
    public static final String SKOS_HIDDEN_LABEL = "http://www.w3.org/2004/02/skos/core#hiddenLabel";
    public static final String SKOS_DEFINITION = "http://www.w3.org/2004/02/skos/core#definition";
    public static final String SKOS_NOTE = "http://www.w3.org/2004/02/skos/core#note";
    public static final String SKOS_EXAMPLE = "http://www.w3.org/2004/02/skos/core#example";
    public static final String SKOS_SCOPE_NOTE = "http://www.w3.org/2004/02/skos/core#scopeNote";
    public static final String SKOS_EDITORIAL_NOTE = "http://www.w3.org/2004/02/skos/core#editorialNote";
    public static final String DCTERMS_TITLE = "http://purl.org/dc/terms/title";
    public static final String DC_TITLE = "http://purl.org/dc/elements/1.1/title";
    public static final String DCTERMS_DESCRIPTION = "http://purl.org/dc/terms/description";
    public static final String DC_DESCRIPTION = "http://purl.org/dc/elements/1.1/description";
    public static final String DCTERMS_LICENSE = "http://purl.org/dc/terms/license";
    public static final String DCTERMS_RIGHTS = "http://purl.org/dc/terms/rights";
    public static final String DC_RIGHTS = "http://purl.org/dc/elements/1.1/rights";
    public static final String DCTERMS_IS_REPLACED_BY = "http://purl.org/dc/terms/isReplacedBy";

    private static final Pattern PLACEHOLDER_DEFINITION = Pattern.compile(
            "(?i)^(?:todo|tbd|fixme|placeholder|n/?a|not available|to be (?:defined|determined))$|^\\$\\{.+}$");

    public static final Set<String> STANDARD_LABEL_PROPERTIES = Set.of(
            RDFS_LABEL, SKOS_PREF_LABEL);

    public static final Set<String> DEDICATED_DEFINITION_PROPERTIES = Set.of(
            SKOS_DEFINITION, DCTERMS_DESCRIPTION, DC_DESCRIPTION);

    public static final Set<String> STANDARD_DEFINITION_PROPERTIES = Set.of(
            SKOS_DEFINITION, DCTERMS_DESCRIPTION, DC_DESCRIPTION, RDFS_COMMENT);

    public static final Set<String> STANDARD_SYNONYM_PROPERTIES = Set.of(
            SKOS_ALT_LABEL);

    private static final Set<String> NON_PREFERRED_LABEL_PROPERTIES = Set.of(
            SKOS_ALT_LABEL,
            SKOS_HIDDEN_LABEL);

    private static final String[] RESERVED = {
            "http://www.w3.org/2002/07/owl#",
            "http://www.w3.org/1999/02/22-rdf-syntax-ns#",
            "http://www.w3.org/2000/01/rdf-schema#",
            "http://www.w3.org/2001/XMLSchema#"};

    private static final String[] TOOL_INTERNAL = {
            "https://hakjuoh.github.io/protege-mcp/"};

    private static final String[] WELL_KNOWN = {
            "http://purl.org/dc/terms/", "http://purl.org/dc/elements/1.1/",
            "http://www.w3.org/2004/02/skos/core#", "http://xmlns.com/foaf/0.1/",
            "http://www.w3.org/ns/prov#"};

    /** Optional project-policy annotation preferences for Tier-1 resolution. */
    public record PolicyHints(
            Set<String> labelProperties,
            Set<String> definitionProperties,
            List<String> requiredLanguages) {

        public static final PolicyHints NONE = new PolicyHints(Set.of(), Set.of(), List.of());

        public PolicyHints {
            labelProperties = labelProperties == null ? Set.of() : Set.copyOf(labelProperties);
            definitionProperties = definitionProperties == null ? Set.of() : Set.copyOf(definitionProperties);
            requiredLanguages = requiredLanguages == null ? List.of() : List.copyOf(requiredLanguages);
        }
    }

    private EntityVocabulary() {
    }

    /**
     * Tier-1..3 ontology-agnostic resolution of label annotation property IRIs:
     * (1) loaded {@code project.yaml} label properties + sub-properties;
     * (2) {@code rdfs:subPropertyOf} chains & annotation-property self-labels;
     * (3) W3C standard fallback ({@code rdfs:label}, {@code skos:prefLabel}).
     */
    public static Set<String> resolveLabelProperties(Set<OWLOntology> closure, PolicyHints hints) {
        Set<String> base = new LinkedHashSet<>();
        if (hints != null && !hints.labelProperties().isEmpty()) {
            base.addAll(hints.labelProperties());
            expandSubAnnotationProperties(closure, base, false);
            return Set.copyOf(base);
        }
        base.addAll(STANDARD_LABEL_PROPERTIES);
        if (closure != null) {
            addAnnotatedPropertyBySelfLabel(closure, base, Set.of(
                    "preferred label", "editor preferred term", "editor preferred label",
                    "preferred term", "label"), false);
            expandSubAnnotationProperties(closure, base, true);
        }
        return Set.copyOf(base);
    }

    /**
     * Tier-1..3 ontology-agnostic resolution of definition annotation property IRIs:
     * (1) loaded {@code project.yaml} definition properties + sub-properties;
     * (2) {@code rdfs:subPropertyOf} chains on dedicated definition roots & annotation-property
     * self-labels / local-name cues;
     * (3) W3C/DCMI standard fallback ({@code skos:definition}, {@code dcterms:description},
     * {@code dc:description}, {@code rdfs:comment}).
     */
    public static Set<String> resolveDefinitionProperties(Set<OWLOntology> closure, PolicyHints hints) {
        Set<String> base = new LinkedHashSet<>();
        if (hints != null && !hints.definitionProperties().isEmpty()) {
            base.addAll(hints.definitionProperties());
            expandSubAnnotationProperties(closure, base, false);
            return Set.copyOf(base);
        }
        base.addAll(DEDICATED_DEFINITION_PROPERTIES);
        if (closure != null) {
            addAnnotatedPropertyBySelfLabel(closure, base, Set.of(
                    "definition", "textual definition", "natural language definition",
                    "elucidation", "formal definition"), false);
            for (OWLOntology ont : closure) {
                for (OWLAnnotationProperty ap : ont.getAnnotationPropertiesInSignature()) {
                    String sf = ap.getIRI().getShortForm();
                    if (sf != null) {
                        String lower = sf.toLowerCase(Locale.ROOT);
                        if ("elucidation".equals(lower) || lower.endsWith("definition")) {
                            base.add(ap.getIRI().toString());
                        }
                    }
                }
            }
            expandSubAnnotationProperties(closure, base, false);
        }
        base.add(RDFS_COMMENT);
        return Set.copyOf(base);
    }

    /**
     * Ontology-agnostic resolution of synonym annotation property IRIs:
     * (1) {@code skos:altLabel};
     * (2) {@code rdfs:subPropertyOf} chains, self-labels containing {@code synonym} or matching
     * {@code alternative term}/{@code alternative label}, and local names containing
     * {@code synonym} or {@code altlabel}.
     */
    public static Set<String> resolveSynonymProperties(Set<OWLOntology> closure, PolicyHints hints) {
        Set<String> base = new LinkedHashSet<>(STANDARD_SYNONYM_PROPERTIES);
        if (closure != null) {
            addAnnotatedPropertyBySelfLabel(closure, base, Set.of(
                    "synonym", "alternative term", "alternative label"), true);
            for (OWLOntology ont : closure) {
                for (OWLAnnotationProperty ap : ont.getAnnotationPropertiesInSignature()) {
                    String local = localNameLower(ap.getIRI().toString());
                    if (local.contains("synonym") || local.contains("altlabel")) {
                        base.add(ap.getIRI().toString());
                    }
                }
            }
            expandSubAnnotationProperties(closure, base, false);
        }
        return Set.copyOf(base);
    }

    /** Ontology-agnostic resolution of note annotation property IRIs (SKOS notes + sub-properties/cues). */
    public static Set<String> resolveNoteProperties(Set<OWLOntology> closure) {
        Set<String> base = new LinkedHashSet<>(List.of(SKOS_NOTE, SKOS_SCOPE_NOTE, SKOS_EDITORIAL_NOTE));
        if (closure != null) {
            addAnnotatedPropertyBySelfLabel(closure, base, Set.of(
                    "explanatory note", "usage note", "scope note", "editorial note"), false);
            for (OWLOntology ont : closure) {
                for (OWLAnnotationProperty ap : ont.getAnnotationPropertiesInSignature()) {
                    String local = localNameLower(ap.getIRI().toString());
                    if (local.contains("explanatorynote") || local.contains("usagenote")
                            || local.contains("scopenote") || local.contains("editorialnote")) {
                        base.add(ap.getIRI().toString());
                    }
                }
            }
            expandSubAnnotationProperties(closure, base, false);
        }
        return Set.copyOf(base);
    }

    /** Ontology-agnostic resolution of example annotation property IRIs (SKOS example + sub-properties/cues). */
    public static Set<String> resolveExampleProperties(Set<OWLOntology> closure) {
        Set<String> base = new LinkedHashSet<>(List.of(SKOS_EXAMPLE));
        if (closure != null) {
            addAnnotatedPropertyBySelfLabel(closure, base, Set.of("example", "example of usage"), false);
            for (OWLOntology ont : closure) {
                for (OWLAnnotationProperty ap : ont.getAnnotationPropertiesInSignature()) {
                    if (localNameLower(ap.getIRI().toString()).contains("example")) {
                        base.add(ap.getIRI().toString());
                    }
                }
            }
            expandSubAnnotationProperties(closure, base, false);
        }
        return Set.copyOf(base);
    }

    /**
     * Pick the ontology's preferred dedicated definition property IRI (excluding {@code rdfs:comment}):
     * honors {@code hints} first, then any dedicated definition property present in {@code closure},
     * falling back to {@code skos:definition}.
     */
    public static String preferredDefinitionProperty(Set<OWLOntology> closure, PolicyHints hints) {
        if (hints != null && !hints.definitionProperties().isEmpty()) {
            for (String iri : hints.definitionProperties()) {
                if (!RDFS_COMMENT.equals(iri)) {
                    return iri;
                }
            }
        }
        if (closure != null && !closure.isEmpty()) {
            Set<String> resolved = resolveDefinitionProperties(closure, PolicyHints.NONE);
            Set<OWLAnnotationProperty> inClosure = new LinkedHashSet<>();
            for (OWLOntology ont : closure) {
                inClosure.addAll(ont.getAnnotationPropertiesInSignature());
            }
            for (OWLAnnotationProperty ap : inClosure) {
                String iri = ap.getIRI().toString();
                if (!RDFS_COMMENT.equals(iri) && resolved.contains(iri)) {
                    return iri;
                }
            }
        }
        return SKOS_DEFINITION;
    }

    /** True when a definition literal is blank or matches a known placeholder token. */
    public static boolean isPlaceholderDefinition(String text) {
        if (text == null) {
            return true;
        }
        String trimmed = text.trim();
        return trimmed.isEmpty() || PLACEHOLDER_DEFINITION.matcher(trimmed).matches();
    }

    /**
     * Resolve all replacement-pointer annotation property IRIs in {@code closure},
     * starting from {@code dcterms:isReplacedBy}, self-labels, local names, and sub-properties.
     */
    public static Set<String> resolveReplacedByProperties(Set<OWLOntology> closure) {
        Set<String> ordered = new LinkedHashSet<>();
        ordered.add(DCTERMS_IS_REPLACED_BY);
        if (closure != null) {
            Set<String> selfLabeled = new java.util.TreeSet<>();
            addAnnotatedPropertyBySelfLabel(closure, selfLabeled, Set.of(
                    "term replaced by", "replaced by", "is replaced by"), false);
            ordered.addAll(selfLabeled);

            Set<String> localMatches = new java.util.TreeSet<>();
            Set<String> localTargets = Set.of("replacedby", "isreplacedby", "term_replaced_by", "replaced_by");
            for (OWLOntology ont : closure) {
                for (OWLAnnotationProperty ap : ont.getAnnotationPropertiesInSignature()) {
                    if (localTargets.contains(localNameLower(ap.getIRI().toString()))) {
                        localMatches.add(ap.getIRI().toString());
                    }
                }
            }
            ordered.addAll(localMatches);

            Set<String> expanded = new java.util.TreeSet<>(ordered);
            expandSubAnnotationProperties(closure, expanded, false);
            ordered.addAll(expanded);
        }
        return java.util.Collections.unmodifiableSet(ordered);
    }

    /**
     * Resolve the ontology's replacement-pointer annotation property IRI by inspecting declared
     * annotation properties' self-labels and local names, falling back to DCMI {@code dcterms:isReplacedBy}.
     */
    public static String resolveReplacedByProperty(Set<OWLOntology> closure, PolicyHints hints) {
        for (String iri : resolveReplacedByProperties(closure)) {
            if (!DCTERMS_IS_REPLACED_BY.equals(iri)) {
                return iri;
            }
        }
        return DCTERMS_IS_REPLACED_BY;
    }

    private static void addAnnotatedPropertyBySelfLabel(Set<OWLOntology> closure, Set<String> out,
            Set<String> targetLabels, boolean substringMatch) {
        Set<IRI> knownAnnotationProps = new LinkedHashSet<>();
        for (OWLOntology ont : closure) {
            for (OWLAnnotationProperty ap : ont.getAnnotationPropertiesInSignature()) {
                knownAnnotationProps.add(ap.getIRI());
            }
        }
        for (OWLOntology ont : closure) {
            for (OWLAnnotationAssertionAxiom ax : ont.getAxioms(AxiomType.ANNOTATION_ASSERTION)) {
                if (!(ax.getSubject() instanceof IRI subjIri)) continue;
                if (!knownAnnotationProps.contains(subjIri)) continue;
                String propIri = ax.getProperty().getIRI().toString();
                if (!RDFS_LABEL.equals(propIri) && !SKOS_PREF_LABEL.equals(propIri)) continue;
                if (ax.getValue() instanceof OWLLiteral lit) {
                    String norm = lit.getLiteral().trim().toLowerCase(Locale.ROOT);
                    boolean match = targetLabels.contains(norm);
                    if (!match && substringMatch) {
                        for (String t : targetLabels) {
                            if (norm.contains(t)) {
                                match = true;
                                break;
                            }
                        }
                    }
                    if (match) {
                        out.add(subjIri.toString());
                    }
                }
            }
        }
    }

    private static void expandSubAnnotationProperties(Set<OWLOntology> closure, Set<String> seed,
            boolean skipNonPreferredLabels) {
        if (closure == null || closure.isEmpty()) {
            return;
        }
        Map<String, Set<String>> children = new LinkedHashMap<>();
        for (OWLOntology ont : closure) {
            for (OWLSubAnnotationPropertyOfAxiom ax : ont.getAxioms(AxiomType.SUB_ANNOTATION_PROPERTY_OF)) {
                children.computeIfAbsent(ax.getSuperProperty().getIRI().toString(),
                                ignored -> new LinkedHashSet<>())
                        .add(ax.getSubProperty().getIRI().toString());
            }
        }
        Deque<String> queue = new ArrayDeque<>(seed);
        while (!queue.isEmpty()) {
            String cur = queue.poll();
            for (String child : children.getOrDefault(cur, Set.of())) {
                if (skipNonPreferredLabels && isNonPreferredLabelProperty(child)) {
                    continue;
                }
                if (seed.add(child)) {
                    queue.add(child);
                }
            }
        }
    }

    private static boolean isNonPreferredLabelProperty(String iri) {
        if (NON_PREFERRED_LABEL_PROPERTIES.contains(iri)) {
            return true;
        }
        String local = localNameLower(iri);
        return local.contains("altlabel")
                || local.contains("hiddenlabel")
                || local.contains("synonym")
                || local.contains("alternative_label")
                || local.contains("alternativelabel")
                || local.contains("alternativeterm")
                || local.contains("alternative_term")
                || local.contains("abbreviation")
                || local.contains("acronym")
                || local.equals("symbol");
    }

    private static String localNameLower(String iri) {
        int cut = Math.max(iri.lastIndexOf('#'), iri.lastIndexOf('/'));
        return (cut >= 0 ? iri.substring(cut + 1) : iri).toLowerCase(Locale.ROOT);
    }

    public static boolean isLabelProperty(OWLAnnotationProperty property, Set<String> resolvedLabels) {
        if (property == null) {
            return false;
        }
        if (resolvedLabels != null && !resolvedLabels.isEmpty()) {
            return resolvedLabels.contains(property.getIRI().toString());
        }
        return property.isLabel() || STANDARD_LABEL_PROPERTIES.contains(property.getIRI().toString());
    }

    public static boolean isDefinitionProperty(OWLAnnotationProperty property) {
        return isDefinitionProperty(property, null);
    }

    public static boolean isDefinitionProperty(OWLAnnotationProperty property, Set<String> resolvedDefs) {
        if (property == null) {
            return false;
        }
        String iri = property.getIRI().toString();
        if (resolvedDefs != null && !resolvedDefs.isEmpty()) {
            if (resolvedDefs.contains(iri)) {
                return true;
            }
        } else if (property.isComment() || STANDARD_DEFINITION_PROPERTIES.contains(iri)) {
            return true;
        }
        String shortForm = property.getIRI().getShortForm();
        if (shortForm == null) {
            return false;
        }
        String lower = shortForm.toLowerCase(Locale.ROOT);
        return lower.endsWith("definition") || "elucidation".equals(lower);
    }

    public static boolean isReserved(OWLEntity entity) {
        if (entity == null || entity.isBuiltIn()) {
            return true;
        }
        String iri = entity.getIRI().toString();
        for (String prefix : RESERVED) {
            if (iri.startsWith(prefix)) return true;
        }
        for (String prefix : TOOL_INTERNAL) {
            if (iri.startsWith(prefix)) return true;
        }
        if (entity.isOWLAnnotationProperty()) {
            for (String prefix : WELL_KNOWN) {
                if (iri.startsWith(prefix)) return true;
            }
        }
        return false;
    }
}
