package io.github.hakjuoh.protege_mcp.tools;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLAnnotationValue;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLEntity;

/**
 * Builds OWL annotations from tool operands (subject/property/value maps). Depends on
 * {@link EntityResolver} (subject/property/datatype resolution) and {@link ToolArgs} (operand reading).
 * Split out of {@link Tools} as a focused unit; {@code Tools} keeps thin delegators.
 */
public final class AnnotationBuilder {

    private AnnotationBuilder() {
    }

    /** Resolve the subject of an annotation assertion: an existing entity's IRI, a registered-prefix
     *  CURIE, or an absolute IRI. */
    public static IRI annotationSubject(OWLModelManager mm, String ref) {
        return annotationSubject(mm, ref, false);
    }

    public static IRI annotationSubject(OWLModelManager mm, String ref, boolean strict) {
        OWLEntity e = EntityResolver.findEntity(mm, ref, strict);
        if (e != null) {
            return e.getIRI();
        }
        // iriFor (not asIri) so an UNdeclared registered-prefix CURIE subject (e.g. ex:Foo not yet in the
        // ontology) expands to its full IRI instead of being taken as the literal IRI "ex:Foo".
        IRI iri = EntityResolver.iriFor(mm, ref);
        if (iri != null) {
            return iri;
        }
        throw new ToolArgException("Entity not found: '" + ref + "'. Pass a full IRI to annotate it.");
    }

    /** Resolve an annotation property; {@code null}/'rdfs:label' → label, 'rdfs:comment' → comment. */
    public static OWLAnnotationProperty annotationProperty(OWLModelManager mm, String ref) {
        return annotationProperty(mm, ref, false);
    }

    public static OWLAnnotationProperty annotationProperty(OWLModelManager mm, String ref,
            boolean strict) {
        OWLDataFactory df = mm.getOWLDataFactory();
        if (ref == null) {
            return df.getRDFSLabel();
        }
        // Respect active ontology prefix mappings first so an overridden rdfs: prefix is never
        // hijacked, and custom prefixes (e.g. r:label -> RDFS) expand normally.
        if (EntityResolver.expandCurie(mm, ref) != null) {
            return EntityResolver.resolveAnnotationProperty(mm, ref, strict);
        }
        if ("rdfs:label".equalsIgnoreCase(ref) || "label".equalsIgnoreCase(ref)) {
            return df.getRDFSLabel();
        }
        if ("rdfs:comment".equalsIgnoreCase(ref) || "comment".equalsIgnoreCase(ref)) {
            return df.getRDFSComment();
        }
        return EntityResolver.resolveAnnotationProperty(mm, ref, strict);
    }

    /**
     * Build an annotation value from {@code a}: {@code value_iri} → an IRI value; otherwise
     * {@code value} as a literal, typed by {@code datatype} or tagged by {@code lang} if present.
     */
    public static OWLAnnotationValue annotationValue(OWLModelManager mm, Map<String, Object> a) {
        return annotationValue(mm, a, false);
    }

    public static OWLAnnotationValue annotationValue(OWLModelManager mm, Map<String, Object> a,
            boolean strict) {
        OWLDataFactory df = mm.getOWLDataFactory();
        String iriValue = ToolArgs.optString(a, "value_iri");
        if (iriValue != null) {
            return EntityResolver.iriRef(mm, iriValue, strict);
        }
        String value = ToolArgs.reqString(a, "value");
        String datatype = ToolArgs.optString(a, "datatype");
        String lang = ToolArgs.optString(a, "lang");
        if (datatype != null) {
            return df.getOWLLiteral(value, EntityResolver.resolveDatatype(mm, datatype, strict));
        }
        if (lang != null) {
            return df.getOWLLiteral(value, lang);
        }
        return df.getOWLLiteral(value);
    }

    private static final int MAX_ANNOTATION_DEPTH = 4;

    /** Build a single annotation from a map {@code {property, value | value_iri, lang, datatype, annotations?}}. */
    public static OWLAnnotation buildAnnotation(OWLModelManager mm, Map<String, Object> a) {
        return buildAnnotation(mm, a, false);
    }

    public static OWLAnnotation buildAnnotation(OWLModelManager mm, Map<String, Object> a,
            boolean strict) {
        return buildAnnotation(mm, a, strict, 0);
    }

    private static OWLAnnotation buildAnnotation(OWLModelManager mm, Map<String, Object> a,
            boolean strict, int depth) {
        OWLDataFactory df = mm.getOWLDataFactory();
        OWLAnnotationProperty prop = annotationProperty(mm, ToolArgs.optString(a, "property"), strict);
        OWLAnnotationValue val = annotationValue(mm, a, strict);
        Set<OWLAnnotation> nested = annotationSet(mm, a, "annotations", strict, depth + 1);
        return nested.isEmpty() ? df.getOWLAnnotation(prop, val) : df.getOWLAnnotation(prop, val, nested);
    }

    /** Build the (possibly empty) set of axiom/ontology annotations from the {@code key} array operand. */
    public static Set<OWLAnnotation> annotationSet(OWLModelManager mm, Map<String, Object> a, String key) {
        return annotationSet(mm, a, key, false);
    }

    public static Set<OWLAnnotation> annotationSet(OWLModelManager mm, Map<String, Object> a,
            String key, boolean strict) {
        return annotationSet(mm, a, key, strict, 0);
    }

    private static Set<OWLAnnotation> annotationSet(OWLModelManager mm, Map<String, Object> a,
            String key, boolean strict, int depth) {
        java.util.List<Map<String, Object>> items = ToolArgs.objList(a, key);
        if (items.isEmpty()) {
            return Set.of();
        }
        if (depth >= MAX_ANNOTATION_DEPTH) {
            throw new ToolArgException("Nested annotations exceed maximum supported depth ("
                    + MAX_ANNOTATION_DEPTH + ").");
        }
        Set<OWLAnnotation> set = new LinkedHashSet<>();
        for (Map<String, Object> item : items) {
            set.add(buildAnnotation(mm, item, strict, depth));
        }
        return set;
    }
}
