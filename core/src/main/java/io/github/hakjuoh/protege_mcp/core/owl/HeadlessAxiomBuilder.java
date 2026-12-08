package io.github.hakjuoh.protege_mcp.core.owl;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.semanticweb.owlapi.model.EntityType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLAnnotationSubject;
import org.semanticweb.owlapi.model.OWLAnnotationValue;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLDataRange;
import org.semanticweb.owlapi.model.OWLDatatype;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLNamedIndividual;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLObjectPropertyExpression;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLPropertyExpression;
import org.semanticweb.owlapi.vocab.OWL2Datatype;

/**
 * Protégé-free structured OWL axiom builder shared across headless {@code get_explanations} and
 * {@code preview_change_set}, matching {@code plugin}'s {@code Axioms} operation schema 1:1.
 */
public final class HeadlessAxiomBuilder {

    private static final Pattern INVERSE_PATTERN = Pattern.compile(
            "^(?:inverse|ObjectInverseOf)\\s*\\(\\s*(.+?)\\s*\\)$", Pattern.CASE_INSENSITIVE);

    private HeadlessAxiomBuilder() {
    }

    /** Build an {@link OWLAxiom} from a structured operation map, honoring {@code strict=true} ambiguity checks. */
    public static OWLAxiom build(OWLOntology active, Set<OWLOntology> closure,
            Map<String, Object> args, boolean strict) {
        String axiomType = reqString(args, "axiom_type").toLowerCase(Locale.ROOT);
        OWLDataFactory df = active.getOWLOntologyManager().getOWLDataFactory();
        Set<OWLAnnotation> annotations = buildAnnotations(active, closure, args, strict, df);
        OWLAxiom base = buildBaseAxiom(active, closure, args, axiomType, strict, df);
        return annotations.isEmpty() ? base : base.getAnnotatedAxiom(annotations);
    }

    private static OWLAxiom buildBaseAxiom(OWLOntology active, Set<OWLOntology> closure,
            Map<String, Object> a, String axiomType, boolean strict, OWLDataFactory df) {
        return switch (axiomType) {
            case "subclass_of" -> df.getOWLSubClassOfAxiom(
                    clsExpr(active, closure, reqString(a, "sub"), strict),
                    clsExpr(active, closure, reqString(a, "super"), strict));
            case "equivalent_classes" -> df.getOWLEquivalentClassesAxiom(
                    clsExprList(active, closure, stringList(a, "classes"), strict, 2));
            case "disjoint_classes" -> df.getOWLDisjointClassesAxiom(
                    clsExprList(active, closure, stringList(a, "classes"), strict, 2));
            case "disjoint_union" -> df.getOWLDisjointUnionAxiom(
                    clsExpr(active, closure, reqString(a, "class"), strict).asOWLClass(),
                    clsExprList(active, closure, stringList(a, "classes"), strict, 2));
            case "class_assertion" -> df.getOWLClassAssertionAxiom(
                    clsExpr(active, closure, reqString(a, "class"), strict),
                    ind(active, closure, reqString(a, "individual"), strict));
            case "object_property_assertion" -> df.getOWLObjectPropertyAssertionAxiom(
                    objPropExpr(active, closure, reqString(a, "property"), strict),
                    ind(active, closure, reqString(a, "subject"), strict),
                    ind(active, closure, reqString(a, "object"), strict));
            case "data_property_assertion" -> df.getOWLDataPropertyAssertionAxiom(
                    dataProp(active, closure, reqString(a, "property"), strict),
                    ind(active, closure, reqString(a, "subject"), strict),
                    literal(active, closure, a, df));
            case "negative_object_property_assertion" -> df.getOWLNegativeObjectPropertyAssertionAxiom(
                    objPropExpr(active, closure, reqString(a, "property"), strict),
                    ind(active, closure, reqString(a, "subject"), strict),
                    ind(active, closure, reqString(a, "object"), strict));
            case "negative_data_property_assertion" -> df.getOWLNegativeDataPropertyAssertionAxiom(
                    dataProp(active, closure, reqString(a, "property"), strict),
                    ind(active, closure, reqString(a, "subject"), strict),
                    literal(active, closure, a, df));
            case "same_individual" -> df.getOWLSameIndividualAxiom(
                    indList(active, closure, stringList(a, "individuals"), strict, 2));
            case "different_individuals" -> df.getOWLDifferentIndividualsAxiom(
                    indList(active, closure, stringList(a, "individuals"), strict, 2));
            case "sub_object_property_of" -> df.getOWLSubObjectPropertyOfAxiom(
                    objPropExpr(active, closure, reqString(a, "property"), strict),
                    objPropExpr(active, closure, reqString(a, "super_property"), strict));
            case "sub_data_property_of" -> df.getOWLSubDataPropertyOfAxiom(
                    dataProp(active, closure, reqString(a, "property"), strict),
                    dataProp(active, closure, reqString(a, "super_property"), strict));
            case "sub_property_chain_of" -> {
                List<String> chainRefs = stringList(a, "chain");
                if (chainRefs.size() < 2) {
                    throw new HeadlessEntitySupport.ResolutionException("invalid_request",
                            "sub_property_chain_of requires 'chain' with at least 2 properties.",
                            Map.of("axiom_type", axiomType), false);
                }
                List<OWLObjectPropertyExpression> chain = new ArrayList<>();
                for (String link : chainRefs) {
                    chain.add(objPropExpr(active, closure, link, strict));
                }
                yield df.getOWLSubPropertyChainOfAxiom(chain,
                        objPropExpr(active, closure, reqString(a, "super_property"), strict));
            }
            case "equivalent_object_properties" -> df.getOWLEquivalentObjectPropertiesAxiom(
                    objPropList(active, closure, stringList(a, "properties"), strict, 2));
            case "disjoint_object_properties" -> df.getOWLDisjointObjectPropertiesAxiom(
                    objPropList(active, closure, stringList(a, "properties"), strict, 2));
            case "equivalent_data_properties" -> df.getOWLEquivalentDataPropertiesAxiom(
                    dataPropList(active, closure, stringList(a, "properties"), strict, 2));
            case "disjoint_data_properties" -> df.getOWLDisjointDataPropertiesAxiom(
                    dataPropList(active, closure, stringList(a, "properties"), strict, 2));
            case "inverse_object_properties" -> df.getOWLInverseObjectPropertiesAxiom(
                    objPropExpr(active, closure, reqString(a, "property"), strict),
                    objPropExpr(active, closure, reqString(a, "inverse_property"), strict));
            case "transitive_object_property" -> df.getOWLTransitiveObjectPropertyAxiom(
                    objPropExpr(active, closure, reqString(a, "property"), strict));
            case "functional_object_property" -> df.getOWLFunctionalObjectPropertyAxiom(
                    objPropExpr(active, closure, reqString(a, "property"), strict));
            case "inverse_functional_object_property" -> df.getOWLInverseFunctionalObjectPropertyAxiom(
                    objPropExpr(active, closure, reqString(a, "property"), strict));
            case "symmetric_object_property" -> df.getOWLSymmetricObjectPropertyAxiom(
                    objPropExpr(active, closure, reqString(a, "property"), strict));
            case "asymmetric_object_property" -> df.getOWLAsymmetricObjectPropertyAxiom(
                    objPropExpr(active, closure, reqString(a, "property"), strict));
            case "reflexive_object_property" -> df.getOWLReflexiveObjectPropertyAxiom(
                    objPropExpr(active, closure, reqString(a, "property"), strict));
            case "irreflexive_object_property" -> df.getOWLIrreflexiveObjectPropertyAxiom(
                    objPropExpr(active, closure, reqString(a, "property"), strict));
            case "functional_data_property" -> df.getOWLFunctionalDataPropertyAxiom(
                    dataProp(active, closure, reqString(a, "property"), strict));
            case "has_key" -> {
                OWLClassExpression ce = clsExpr(active, closure, reqString(a, "class"), strict);
                List<OWLPropertyExpression> keyProps = new ArrayList<>();
                for (String ref : stringList(a, "properties")) {
                    keyProps.add(anyProperty(active, closure, ref, strict));
                }
                if (keyProps.isEmpty()) {
                    throw new HeadlessEntitySupport.ResolutionException("invalid_request",
                            "has_key requires a non-empty 'properties' array.",
                            Map.of("axiom_type", axiomType), false);
                }
                yield df.getOWLHasKeyAxiom(ce, new LinkedHashSet<>(keyProps));
            }
            case "object_property_domain" -> df.getOWLObjectPropertyDomainAxiom(
                    objPropExpr(active, closure, reqString(a, "property"), strict),
                    clsExpr(active, closure, reqString(a, "domain"), strict));
            case "object_property_range" -> df.getOWLObjectPropertyRangeAxiom(
                    objPropExpr(active, closure, reqString(a, "property"), strict),
                    clsExpr(active, closure, reqString(a, "range"), strict));
            case "data_property_domain" -> df.getOWLDataPropertyDomainAxiom(
                    dataProp(active, closure, reqString(a, "property"), strict),
                    clsExpr(active, closure, reqString(a, "domain"), strict));
            case "data_property_range" -> df.getOWLDataPropertyRangeAxiom(
                    dataProp(active, closure, reqString(a, "property"), strict),
                    HeadlessEntitySupport.parseDataRange(active, closure, reqString(a, "range")));
            case "annotation_assertion" -> df.getOWLAnnotationAssertionAxiom(
                    annProp(active, closure, optString(a, "property", "rdfs:label"), strict),
                    annotationSubject(active, closure, reqString(a, "subject"), strict),
                    annotationValue(active, closure, a, strict, df));
            case "sub_annotation_property_of" -> df.getOWLSubAnnotationPropertyOfAxiom(
                    annProp(active, closure, reqString(a, "property"), strict),
                    annProp(active, closure, reqString(a, "super_property"), strict));
            case "annotation_property_domain" -> df.getOWLAnnotationPropertyDomainAxiom(
                    annProp(active, closure, reqString(a, "property"), strict),
                    iriRef(active, closure, reqString(a, "domain"), strict));
            case "annotation_property_range" -> df.getOWLAnnotationPropertyRangeAxiom(
                    annProp(active, closure, reqString(a, "property"), strict),
                    iriRef(active, closure, reqString(a, "range"), strict));
            case "declaration" -> df.getOWLDeclarationAxiom(
                    declarationEntity(active, closure, reqString(a, "entity"),
                            reqString(a, "entity_type"), strict));
            case "datatype_definition" -> df.getOWLDatatypeDefinitionAxiom(
                    datatype(active, closure, reqString(a, "datatype"), strict),
                    HeadlessEntitySupport.parseDataRange(active, closure, reqString(a, "range")));
            default -> throw new HeadlessEntitySupport.ResolutionException("invalid_request",
                    "Unknown axiom_type '" + axiomType + "'.",
                    Map.of("axiom_type", axiomType), false);
        };
    }

    private static Set<OWLAnnotation> buildAnnotations(OWLOntology active, Set<OWLOntology> closure,
            Map<String, Object> a, boolean strict, OWLDataFactory df) {
        Object raw = a.get("annotations");
        if (!(raw instanceof List<?> list) || list.isEmpty()) {
            return Set.of();
        }
        Set<OWLAnnotation> out = new LinkedHashSet<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> map)) {
                continue;
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> annMap = (Map<String, Object>) map;
            OWLAnnotationProperty prop = annProp(active, closure,
                    optString(annMap, "property", "rdfs:label"), strict);
            OWLAnnotationValue val = annotationValue(active, closure, annMap, strict, df);
            out.add(df.getOWLAnnotation(prop, val));
        }
        return out;
    }

    private static OWLAnnotationValue annotationValue(OWLOntology active, Set<OWLOntology> closure,
            Map<String, Object> a, boolean strict, OWLDataFactory df) {
        String valueIri = optString(a, "value_iri", null);
        if (valueIri != null && !valueIri.isBlank()) {
            return iriRef(active, closure, valueIri, strict);
        }
        return literal(active, closure, a, df);
    }

    private static OWLLiteral literal(OWLOntology active, Set<OWLOntology> closure,
            Map<String, Object> a, OWLDataFactory df) {
        String value = reqString(a, "value");
        String lang = optString(a, "lang", null);
        String dtRef = optString(a, "datatype", null);
        if (lang != null && !lang.isBlank()) {
            return df.getOWLLiteral(value, lang.trim());
        }
        if (dtRef != null && !dtRef.isBlank()) {
            OWLDataRange range = HeadlessEntitySupport.parseDataRange(active, closure, dtRef);
            if (range instanceof OWLDatatype dt) {
                return df.getOWLLiteral(value, dt);
            }
            throw new HeadlessEntitySupport.ResolutionException("invalid_request",
                    "datatype must resolve to a named datatype: " + dtRef, Map.of(), false);
        }
        return df.getOWLLiteral(value);
    }

    private static OWLClassExpression clsExpr(OWLOntology active, Set<OWLOntology> closure,
            String ref, boolean strict) {
        return HeadlessEntitySupport.parseClassExpression(active, closure, ref, strict);
    }

    private static Set<OWLClassExpression> clsExprList(OWLOntology active, Set<OWLOntology> closure,
            List<String> refs, boolean strict, int min) {
        if (refs.size() < min) {
            throw new HeadlessEntitySupport.ResolutionException("invalid_request",
                    "Expected at least " + min + " class expressions.", Map.of(), false);
        }
        Set<OWLClassExpression> out = new LinkedHashSet<>();
        for (String ref : refs) {
            out.add(clsExpr(active, closure, ref, strict));
        }
        return out;
    }

    private static OWLObjectPropertyExpression objPropExpr(OWLOntology active, Set<OWLOntology> closure,
            String ref, boolean strict) {
        Matcher inv = INVERSE_PATTERN.matcher(ref.trim());
        if (inv.matches()) {
            OWLObjectProperty base = HeadlessEntitySupport.resolveEntity(active, closure,
                    inv.group(1), EntityType.OBJECT_PROPERTY, strict, true);
            return active.getOWLOntologyManager().getOWLDataFactory().getOWLObjectInverseOf(base);
        }
        return HeadlessEntitySupport.resolveEntity(active, closure, ref,
                EntityType.OBJECT_PROPERTY, strict, true);
    }

    private static Set<OWLObjectPropertyExpression> objPropList(OWLOntology active,
            Set<OWLOntology> closure, List<String> refs, boolean strict, int min) {
        if (refs.size() < min) {
            throw new HeadlessEntitySupport.ResolutionException("invalid_request",
                    "Expected at least " + min + " object properties.", Map.of(), false);
        }
        Set<OWLObjectPropertyExpression> out = new LinkedHashSet<>();
        for (String ref : refs) {
            out.add(objPropExpr(active, closure, ref, strict));
        }
        return out;
    }

    private static OWLDataProperty dataProp(OWLOntology active, Set<OWLOntology> closure,
            String ref, boolean strict) {
        return HeadlessEntitySupport.resolveEntity(active, closure, ref,
                EntityType.DATA_PROPERTY, strict, true);
    }

    private static Set<OWLDataProperty> dataPropList(OWLOntology active, Set<OWLOntology> closure,
            List<String> refs, boolean strict, int min) {
        if (refs.size() < min) {
            throw new HeadlessEntitySupport.ResolutionException("invalid_request",
                    "Expected at least " + min + " data properties.", Map.of(), false);
        }
        Set<OWLDataProperty> out = new LinkedHashSet<>();
        for (String ref : refs) {
            out.add(dataProp(active, closure, ref, strict));
        }
        return out;
    }

    private static OWLPropertyExpression anyProperty(OWLOntology active, Set<OWLOntology> closure,
            String ref, boolean strict) {
        Set<OWLEntity> matches = HeadlessEntitySupport.findEntities(active, closure, ref);
        for (OWLEntity e : matches) {
            if (e.isOWLDataProperty()) {
                return dataProp(active, closure, ref, strict);
            }
            if (e.isOWLObjectProperty()) {
                return objPropExpr(active, closure, ref, strict);
            }
        }
        return objPropExpr(active, closure, ref, strict);
    }

    private static OWLNamedIndividual ind(OWLOntology active, Set<OWLOntology> closure,
            String ref, boolean strict) {
        return HeadlessEntitySupport.resolveEntity(active, closure, ref,
                EntityType.NAMED_INDIVIDUAL, strict, true);
    }

    private static Set<OWLNamedIndividual> indList(OWLOntology active, Set<OWLOntology> closure,
            List<String> refs, boolean strict, int min) {
        if (refs.size() < min) {
            throw new HeadlessEntitySupport.ResolutionException("invalid_request",
                    "Expected at least " + min + " individuals.", Map.of(), false);
        }
        Set<OWLNamedIndividual> out = new LinkedHashSet<>();
        for (String ref : refs) {
            out.add(ind(active, closure, ref, strict));
        }
        return out;
    }

    private static OWLAnnotationProperty annProp(OWLOntology active, Set<OWLOntology> closure,
            String ref, boolean strict) {
        OWLDataFactory df = active.getOWLOntologyManager().getOWLDataFactory();
        if ("rdfs:label".equalsIgnoreCase(ref) || "label".equalsIgnoreCase(ref)) {
            return df.getRDFSLabel();
        }
        if ("rdfs:comment".equalsIgnoreCase(ref) || "comment".equalsIgnoreCase(ref)) {
            return df.getRDFSComment();
        }
        return HeadlessEntitySupport.resolveEntity(active, closure, ref,
                EntityType.ANNOTATION_PROPERTY, strict, true);
    }

    private static OWLAnnotationSubject annotationSubject(OWLOntology active, Set<OWLOntology> closure,
            String ref, boolean strict) {
        return iriRef(active, closure, ref, strict);
    }

    private static OWLDatatype datatype(OWLOntology active, Set<OWLOntology> closure,
            String ref, boolean strict) {
        OWLDataFactory df = active.getOWLOntologyManager().getOWLDataFactory();
        IRI explicit = HeadlessEntitySupport.expandIriOrCurie(ref, HeadlessEntitySupport.prefixes(active));
        if (explicit != null) {
            return df.getOWLDatatype(explicit);
        }
        for (OWL2Datatype dt : OWL2Datatype.values()) {
            if (dt.getShortForm().equalsIgnoreCase(ref.trim())) {
                return df.getOWLDatatype(dt.getIRI());
            }
        }
        return HeadlessEntitySupport.resolveEntity(active, closure, ref,
                EntityType.DATATYPE, strict, true);
    }

    private static OWLEntity declarationEntity(OWLOntology active, Set<OWLOntology> closure,
            String ref, String entityTypeRaw, boolean strict) {
        EntityType<?> type = switch (entityTypeRaw.toLowerCase(Locale.ROOT)) {
            case "class" -> EntityType.CLASS;
            case "object_property" -> EntityType.OBJECT_PROPERTY;
            case "data_property" -> EntityType.DATA_PROPERTY;
            case "annotation_property" -> EntityType.ANNOTATION_PROPERTY;
            case "individual", "named_individual" -> EntityType.NAMED_INDIVIDUAL;
            case "datatype" -> EntityType.DATATYPE;
            default -> throw new HeadlessEntitySupport.ResolutionException("invalid_request",
                    "Unknown entity_type '" + entityTypeRaw + "'.",
                    Map.of("entity_type", entityTypeRaw), false);
        };
        return HeadlessEntitySupport.resolveEntity(active, closure, ref, type, strict, true);
    }

    private static IRI iriRef(OWLOntology active, Set<OWLOntology> closure, String ref,
            boolean strict) {
        IRI expanded = HeadlessEntitySupport.expandIriOrCurie(ref,
                HeadlessEntitySupport.prefixes(active));
        if (expanded != null) {
            return expanded;
        }
        return HeadlessEntitySupport.resolveEntity(active, closure, ref, null, strict, false)
                .getIRI();
    }

    private static String reqString(Map<String, Object> a, String key) {
        Object raw = a.get(key);
        if (!(raw instanceof String s) || s.isBlank()) {
            throw new HeadlessEntitySupport.ResolutionException("invalid_request",
                    "Required field '" + key + "' is missing or blank.",
                    Map.of("field", key), false);
        }
        return s.trim();
    }

    private static String optString(Map<String, Object> a, String key, String fallback) {
        Object raw = a.get(key);
        return raw instanceof String s && !s.isBlank() ? s.trim() : fallback;
    }

    private static List<String> stringList(Map<String, Object> a, String key) {
        Object raw = a.get(key);
        if (!(raw instanceof List<?> list)) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof String s && !s.isBlank()) {
                out.add(s.trim());
            }
        }
        return out;
    }
}
