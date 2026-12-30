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
            "^(?:(?:inverse|ObjectInverseOf)\\s*\\(\\s*(.+?)\\s*\\)|inverse\\s+(.+))$",
            Pattern.CASE_INSENSITIVE);
    private static final int MAX_ANNOTATION_DEPTH = 4;

    private HeadlessAxiomBuilder() {
    }

    /** Build an {@link OWLAxiom} from a structured operation map, honoring {@code strict=true} ambiguity checks. */
    public static OWLAxiom build(OWLOntology active, Set<OWLOntology> closure,
            Map<String, Object> args, boolean strict) {
        return build(active, closure, args, strict, Map.of());
    }

    /**
     * Build an {@link OWLAxiom} from a structured operation map while also resolving entities
     * declared earlier in the same pending batch inside Manchester class expressions.
     */
    public static OWLAxiom build(OWLOntology active, Set<OWLOntology> closure,
            Map<String, Object> args, boolean strict, Map<IRI, Set<EntityType<?>>> batchDeclared) {
        String axiomType = reqString(args, "axiom_type").toLowerCase(Locale.ROOT);
        OWLDataFactory df = active.getOWLOntologyManager().getOWLDataFactory();
        Set<OWLAnnotation> annotations = buildAnnotations(active, closure, args, strict, df);
        OWLAxiom base = buildBaseAxiom(active, closure, args, axiomType, strict, df,
                batchDeclared == null ? Map.of() : batchDeclared);
        return annotations.isEmpty() ? base : base.getAnnotatedAxiom(annotations);
    }

    private static OWLAxiom buildBaseAxiom(OWLOntology active, Set<OWLOntology> closure,
            Map<String, Object> a, String axiomTypeRaw, boolean strict, OWLDataFactory df,
            Map<IRI, Set<EntityType<?>>> batchDeclared) {
        StructuredAxiomType axiomType = StructuredAxiomType.parse(axiomTypeRaw);
        if (axiomType == null) {
            throw new HeadlessEntitySupport.ResolutionException("invalid_request",
                    "Unknown axiom_type '" + axiomTypeRaw + "'.",
                    Map.of("axiom_type", axiomTypeRaw), false);
        }
        return switch (axiomType) {
            case SUBCLASS_OF -> df.getOWLSubClassOfAxiom(
                    clsExpr(active, closure, reqString(a, "sub"), strict, batchDeclared),
                    clsExpr(active, closure, reqString(a, "super"), strict, batchDeclared));
            case EQUIVALENT_CLASSES -> df.getOWLEquivalentClassesAxiom(
                    clsExprList(active, closure, stringList(a, "classes"), strict, 2, batchDeclared));
            case DISJOINT_CLASSES -> df.getOWLDisjointClassesAxiom(
                    clsExprList(active, closure, stringList(a, "classes"), strict, 2, batchDeclared));
            case DISJOINT_UNION -> df.getOWLDisjointUnionAxiom(
                    clsExpr(active, closure, reqString(a, "class"), strict, batchDeclared).asOWLClass(),
                    clsExprList(active, closure, stringList(a, "classes"), strict, 2, batchDeclared));
            case CLASS_ASSERTION -> df.getOWLClassAssertionAxiom(
                    clsExpr(active, closure, reqString(a, "class"), strict, batchDeclared),
                    ind(active, closure, reqString(a, "individual"), strict));
            case OBJECT_PROPERTY_ASSERTION -> df.getOWLObjectPropertyAssertionAxiom(
                    objPropExpr(active, closure, reqString(a, "property"), strict),
                    ind(active, closure, reqString(a, "subject"), strict),
                    ind(active, closure, reqString(a, "object"), strict));
            case DATA_PROPERTY_ASSERTION -> df.getOWLDataPropertyAssertionAxiom(
                    dataProp(active, closure, reqString(a, "property"), strict),
                    ind(active, closure, reqString(a, "subject"), strict),
                    literal(active, closure, a, df));
            case NEGATIVE_OBJECT_PROPERTY_ASSERTION -> df.getOWLNegativeObjectPropertyAssertionAxiom(
                    objPropExpr(active, closure, reqString(a, "property"), strict),
                    ind(active, closure, reqString(a, "subject"), strict),
                    ind(active, closure, reqString(a, "object"), strict));
            case NEGATIVE_DATA_PROPERTY_ASSERTION -> df.getOWLNegativeDataPropertyAssertionAxiom(
                    dataProp(active, closure, reqString(a, "property"), strict),
                    ind(active, closure, reqString(a, "subject"), strict),
                    literal(active, closure, a, df));
            case SAME_INDIVIDUAL -> df.getOWLSameIndividualAxiom(
                    indList(active, closure, stringList(a, "individuals"), strict, 2));
            case DIFFERENT_INDIVIDUALS -> df.getOWLDifferentIndividualsAxiom(
                    indList(active, closure, stringList(a, "individuals"), strict, 2));
            case SUB_OBJECT_PROPERTY_OF -> df.getOWLSubObjectPropertyOfAxiom(
                    objPropExpr(active, closure, reqString(a, "property"), strict),
                    objPropExpr(active, closure, reqString(a, "super_property"), strict));
            case SUB_DATA_PROPERTY_OF -> df.getOWLSubDataPropertyOfAxiom(
                    dataProp(active, closure, reqString(a, "property"), strict),
                    dataProp(active, closure, reqString(a, "super_property"), strict));
            case SUB_PROPERTY_CHAIN_OF -> {
                List<String> chainRefs = stringList(a, "chain");
                if (chainRefs.size() < 2) {
                    throw new HeadlessEntitySupport.ResolutionException("invalid_request",
                            "sub_property_chain_of requires 'chain' with at least 2 properties.",
                            Map.of("axiom_type", axiomType.wireName()), false);
                }
                List<OWLObjectPropertyExpression> chain = new ArrayList<>();
                for (String link : chainRefs) {
                    chain.add(objPropExpr(active, closure, link, strict));
                }
                yield df.getOWLSubPropertyChainOfAxiom(chain,
                        objPropExpr(active, closure, reqString(a, "super_property"), strict));
            }
            case EQUIVALENT_OBJECT_PROPERTIES -> df.getOWLEquivalentObjectPropertiesAxiom(
                    objPropList(active, closure, stringList(a, "properties"), strict, 2));
            case DISJOINT_OBJECT_PROPERTIES -> df.getOWLDisjointObjectPropertiesAxiom(
                    objPropList(active, closure, stringList(a, "properties"), strict, 2));
            case EQUIVALENT_DATA_PROPERTIES -> df.getOWLEquivalentDataPropertiesAxiom(
                    dataPropList(active, closure, stringList(a, "properties"), strict, 2));
            case DISJOINT_DATA_PROPERTIES -> df.getOWLDisjointDataPropertiesAxiom(
                    dataPropList(active, closure, stringList(a, "properties"), strict, 2));
            case INVERSE_OBJECT_PROPERTIES -> df.getOWLInverseObjectPropertiesAxiom(
                    objPropExpr(active, closure, reqString(a, "property"), strict),
                    objPropExpr(active, closure, reqString(a, "inverse_property"), strict));
            case TRANSITIVE_OBJECT_PROPERTY -> df.getOWLTransitiveObjectPropertyAxiom(
                    objPropExpr(active, closure, reqString(a, "property"), strict));
            case FUNCTIONAL_OBJECT_PROPERTY -> df.getOWLFunctionalObjectPropertyAxiom(
                    objPropExpr(active, closure, reqString(a, "property"), strict));
            case INVERSE_FUNCTIONAL_OBJECT_PROPERTY -> df.getOWLInverseFunctionalObjectPropertyAxiom(
                    objPropExpr(active, closure, reqString(a, "property"), strict));
            case SYMMETRIC_OBJECT_PROPERTY -> df.getOWLSymmetricObjectPropertyAxiom(
                    objPropExpr(active, closure, reqString(a, "property"), strict));
            case ASYMMETRIC_OBJECT_PROPERTY -> df.getOWLAsymmetricObjectPropertyAxiom(
                    objPropExpr(active, closure, reqString(a, "property"), strict));
            case REFLEXIVE_OBJECT_PROPERTY -> df.getOWLReflexiveObjectPropertyAxiom(
                    objPropExpr(active, closure, reqString(a, "property"), strict));
            case IRREFLEXIVE_OBJECT_PROPERTY -> df.getOWLIrreflexiveObjectPropertyAxiom(
                    objPropExpr(active, closure, reqString(a, "property"), strict));
            case FUNCTIONAL_DATA_PROPERTY -> df.getOWLFunctionalDataPropertyAxiom(
                    dataProp(active, closure, reqString(a, "property"), strict));
            case HAS_KEY -> {
                OWLClassExpression ce = clsExpr(active, closure, reqString(a, "class"), strict, batchDeclared);
                List<OWLPropertyExpression> keyProps = new ArrayList<>();
                for (String ref : stringList(a, "properties")) {
                    keyProps.add(anyProperty(active, closure, ref, strict));
                }
                if (keyProps.isEmpty()) {
                    throw new HeadlessEntitySupport.ResolutionException("invalid_request",
                            "has_key requires a non-empty 'properties' array.",
                            Map.of("axiom_type", axiomType.wireName()), false);
                }
                yield df.getOWLHasKeyAxiom(ce, new LinkedHashSet<>(keyProps));
            }
            case OBJECT_PROPERTY_DOMAIN -> df.getOWLObjectPropertyDomainAxiom(
                    objPropExpr(active, closure, reqString(a, "property"), strict),
                    clsExpr(active, closure, reqString(a, "domain"), strict, batchDeclared));
            case OBJECT_PROPERTY_RANGE -> df.getOWLObjectPropertyRangeAxiom(
                    objPropExpr(active, closure, reqString(a, "property"), strict),
                    clsExpr(active, closure, reqString(a, "range"), strict, batchDeclared));
            case DATA_PROPERTY_DOMAIN -> df.getOWLDataPropertyDomainAxiom(
                    dataProp(active, closure, reqString(a, "property"), strict),
                    clsExpr(active, closure, reqString(a, "domain"), strict, batchDeclared));
            case DATA_PROPERTY_RANGE -> df.getOWLDataPropertyRangeAxiom(
                    dataProp(active, closure, reqString(a, "property"), strict),
                    HeadlessEntitySupport.parseDataRange(active, closure, reqString(a, "range")));
            case ANNOTATION_ASSERTION -> df.getOWLAnnotationAssertionAxiom(
                    annProp(active, closure, optString(a, "property", "rdfs:label"), strict),
                    annotationSubject(active, closure, reqString(a, "subject"), strict),
                    annotationValue(active, closure, a, strict, df));
            case SUB_ANNOTATION_PROPERTY_OF -> df.getOWLSubAnnotationPropertyOfAxiom(
                    annProp(active, closure, reqString(a, "property"), strict),
                    annProp(active, closure, reqString(a, "super_property"), strict));
            case ANNOTATION_PROPERTY_DOMAIN -> df.getOWLAnnotationPropertyDomainAxiom(
                    annProp(active, closure, reqString(a, "property"), strict),
                    iriRef(active, closure, reqString(a, "domain"), strict));
            case ANNOTATION_PROPERTY_RANGE -> df.getOWLAnnotationPropertyRangeAxiom(
                    annProp(active, closure, reqString(a, "property"), strict),
                    iriRef(active, closure, reqString(a, "range"), strict));
            case DECLARATION -> df.getOWLDeclarationAxiom(
                    declarationEntity(active, closure, reqString(a, "entity"),
                            reqString(a, "entity_type"), strict));
            case DATATYPE_DEFINITION -> df.getOWLDatatypeDefinitionAxiom(
                    datatype(active, closure, reqString(a, "datatype"), strict),
                    HeadlessEntitySupport.parseDataRange(active, closure, reqString(a, "range")));
            case SWRL_RULE -> SwrlRuleBuilder.build(
                    headlessSwrlResolver(active, closure, df, batchDeclared), a, Set.of(), strict);
        };
    }

    private static Set<OWLAnnotation> buildAnnotations(OWLOntology active, Set<OWLOntology> closure,
            Map<String, Object> a, boolean strict, OWLDataFactory df) {
        return buildAnnotations(active, closure, a, strict, df, 0);
    }

    private static Set<OWLAnnotation> buildAnnotations(OWLOntology active, Set<OWLOntology> closure,
            Map<String, Object> a, boolean strict, OWLDataFactory df, int depth) {
        Object raw = a.get("annotations");
        if (!(raw instanceof List<?> list) || list.isEmpty()) {
            return Set.of();
        }
        if (depth >= MAX_ANNOTATION_DEPTH) {
            throw new HeadlessEntitySupport.ResolutionException("invalid_request",
                    "Nested annotations exceed maximum supported depth (" + MAX_ANNOTATION_DEPTH + ").",
                    Map.of("max_depth", MAX_ANNOTATION_DEPTH), false);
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
            Set<OWLAnnotation> nested = buildAnnotations(active, closure, annMap, strict, df, depth + 1);
            out.add(nested.isEmpty() ? df.getOWLAnnotation(prop, val) : df.getOWLAnnotation(prop, val, nested));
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
            String ref, boolean strict, Map<IRI, Set<EntityType<?>>> batchDeclared) {
        return HeadlessEntitySupport.parseClassExpression(active, closure, Map.of(), ref, strict, batchDeclared);
    }

    private static Set<OWLClassExpression> clsExprList(OWLOntology active, Set<OWLOntology> closure,
            List<String> refs, boolean strict, int min, Map<IRI, Set<EntityType<?>>> batchDeclared) {
        if (refs.size() < min) {
            throw new HeadlessEntitySupport.ResolutionException("invalid_request",
                    "Expected at least " + min + " class expressions.", Map.of(), false);
        }
        Set<OWLClassExpression> out = new LinkedHashSet<>();
        for (String ref : refs) {
            out.add(clsExpr(active, closure, ref, strict, batchDeclared));
        }
        return out;
    }

    private static OWLObjectPropertyExpression objPropExpr(OWLOntology active, Set<OWLOntology> closure,
            String ref, boolean strict) {
        String inner = inverseOperand(ref);
        if (inner != null) {
            OWLObjectProperty base = HeadlessEntitySupport.resolveEntity(active, closure,
                    inner, EntityType.OBJECT_PROPERTY, strict, true);
            return active.getOWLOntologyManager().getOWLDataFactory().getOWLObjectInverseOf(base);
        }
        return HeadlessEntitySupport.resolveEntity(active, closure, ref,
                EntityType.OBJECT_PROPERTY, strict, true);
    }

    private static String inverseOperand(String ref) {
        Matcher inv = INVERSE_PATTERN.matcher(ref.trim());
        if (!inv.matches()) {
            return null;
        }
        String grouped = inv.group(1) != null ? inv.group(1) : inv.group(2);
        return grouped == null ? null : grouped.trim();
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
        if (inverseOperand(ref) != null) {
            return objPropExpr(active, closure, ref, strict);
        }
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
        if (ref == null) {
            return df.getRDFSLabel();
        }
        IRI expanded = HeadlessEntitySupport.expandIriOrCurie(
                ref, HeadlessEntitySupport.prefixes(active));
        if (expanded != null) {
            return df.getOWLAnnotationProperty(expanded);
        }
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
        StructuredEntityType parsed = StructuredEntityType.parseStrict(entityTypeRaw, true);
        if (parsed == null) {
            throw new HeadlessEntitySupport.ResolutionException("invalid_request",
                    "Unknown entity_type '" + entityTypeRaw + "'.",
                    Map.of("entity_type", entityTypeRaw), false);
        }
        return HeadlessEntitySupport.resolveEntity(
                active, closure, ref, parsed.owlEntityType(), strict, true);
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

    private static SwrlRuleBuilder.Resolver headlessSwrlResolver(OWLOntology active,
            Set<OWLOntology> closure, OWLDataFactory df,
            Map<IRI, Set<EntityType<?>>> batchDeclared) {
        return new SwrlRuleBuilder.Resolver() {
            @Override
            public OWLDataFactory dataFactory() {
                return df;
            }

            @Override
            public OWLClassExpression resolveClassExpression(String ref, boolean strict) {
                return clsExpr(active, closure, ref, strict, batchDeclared);
            }

            @Override
            public OWLObjectPropertyExpression resolveObjectProperty(String ref, boolean strict) {
                return objPropExpr(active, closure, ref, strict);
            }

            @Override
            public OWLDataProperty resolveDataProperty(String ref, boolean strict) {
                return dataProp(active, closure, ref, strict);
            }

            @Override
            public OWLDataRange resolveDataRange(String ref, boolean strict) {
                return HeadlessEntitySupport.parseDataRange(active, closure, ref);
            }

            @Override
            public OWLNamedIndividual resolveIndividual(String ref, boolean strict) {
                return ind(active, closure, ref, strict);
            }

            @Override
            public OWLDatatype resolveDatatype(String ref, boolean strict) {
                return datatype(active, closure, ref, strict);
            }

            @Override
            public IRI requireAbsoluteIri(String ref, String what) {
                IRI iri = expandSwrlIri(active, ref);
                if (iri == null) {
                    throw invalidArgument(what + " must be a full absolute IRI or a registered CURIE: '" + ref + "'.");
                }
                return iri;
            }

            @Override
            public IRI variableIri(String arg, String variableNamespace) {
                if (arg == null || arg.isEmpty() || arg.charAt(0) != '?') {
                    return null;
                }
                String name = arg.substring(1).trim();
                if (name.isEmpty()) {
                    throw invalidArgument("Empty variable name in '" + arg + "'.");
                }
                IRI expanded = expandSwrlIri(active, name);
                if (expanded != null) {
                    return expanded;
                }
                if (name.contains(":")) {
                    throw invalidArgument("The prefix of variable '" + arg
                            + "' is not registered in the active ontology. Register it, use a full ?<IRI>, or use a plain ?name.");
                }
                String ns = variableNamespace == null ? SwrlRuleBuilder.DEFAULT_VARIABLE_NS : variableNamespace;
                return IRI.create(ns + name);
            }

            @Override
            public Set<OWLEntity> findEntities(String ref) {
                return HeadlessEntitySupport.findEntities(active, closure, ref);
            }

            @Override
            public RuntimeException invalidArgument(String message) {
                return new HeadlessEntitySupport.ResolutionException("invalid_request", message,
                        Map.of(), false);
            }
        };
    }

    private static IRI expandSwrlIri(OWLOntology active, String ref) {
        if (ref == null || ref.isBlank()) {
            return null;
        }
        String trimmed = ref.trim();
        if (trimmed.startsWith("<") && trimmed.endsWith(">") && trimmed.length() > 2) {
            trimmed = trimmed.substring(1, trimmed.length() - 1).trim();
        }
        IRI expanded = HeadlessEntitySupport.expandIriOrCurie(trimmed,
                HeadlessEntitySupport.prefixes(active));
        if (expanded != null) {
            return expanded;
        }
        IRI swrlKnown = SwrlVocabulary.expandWellKnownCurie(trimmed);
        if (swrlKnown != null) {
            return swrlKnown;
        }
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")
                || trimmed.startsWith("urn:") || trimmed.startsWith("file:")) {
            return IRI.create(trimmed);
        }
        return null;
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
