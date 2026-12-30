package io.github.hakjuoh.protege_mcp.tools;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.protege.editor.owl.model.OWLModelManager;
import org.semanticweb.owlapi.model.EntityType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClassExpression;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLDataPropertyExpression;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLIndividual;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLObjectPropertyExpression;
import org.semanticweb.owlapi.model.OWLPropertyExpression;

import io.github.hakjuoh.protege_mcp.core.owl.StructuredAxiomType;
import io.github.hakjuoh.protege_mcp.core.owl.StructuredEntityType;

/**
 * Builds an {@link OWLAxiom} from a structured {@code axiom_type} + operand arguments. Used by both
 * {@code add_axiom} (wrap in {@code AddAxiom}) and {@code remove_axiom} (wrap in {@code RemoveAxiom})
 * so the two are exactly symmetric. Entity operands are IRIs or display names; class operands may
 * additionally be Manchester-syntax class expressions (e.g. {@code Animal and (hasOwner some Person)}).
 *
 * <p>Every axiom may carry an optional {@code annotations} operand (an array of
 * {@code {property, value | value_iri, lang, datatype}}); these become axiom annotations via
 * {@link OWLAxiom#getAnnotatedAxiom}, so reified {@code owl:Axiom} blocks are reconstructable.
 */
public final class Axioms {

    private Axioms() {
    }

    public static final String SUPPORTED = StructuredAxiomType.supportedCsv();

    public static OWLAxiom build(OWLModelManager mm, Map<String, Object> a) {
        return build(mm, a, false);
    }

    public static OWLAxiom build(OWLModelManager mm, Map<String, Object> a, boolean strict) {
        return build(mm, a, strict, Map.of());
    }

    public static OWLAxiom build(OWLModelManager mm, Map<String, Object> a, boolean strict,
            Map<IRI, Set<EntityType<?>>> batchDeclared) {
        OWLAxiom base = buildBase(mm, a, strict, batchDeclared == null ? Map.of() : batchDeclared);
        Set<OWLAnnotation> annotations = Tools.annotationSet(mm, a, "annotations", strict);
        return annotations.isEmpty() ? base : base.getAnnotatedAxiom(annotations);
    }

    private static OWLAxiom buildBase(OWLModelManager mm, Map<String, Object> a, boolean strict,
            Map<IRI, Set<EntityType<?>>> batchDeclared) {
        OWLDataFactory df = mm.getOWLDataFactory();
        String rawType = Tools.reqString(a, "axiom_type").toLowerCase();
        StructuredAxiomType type = StructuredAxiomType.parse(rawType);
        if (type == null) {
            throw new ToolArgException("Unsupported axiom_type '" + rawType + "'. Supported: " + SUPPORTED + ".");
        }
        switch (type) {
            case SUBCLASS_OF:
                return df.getOWLSubClassOfAxiom(
                        EntityResolver.resolveClassExpression(mm, Tools.reqString(a, "sub"), strict, batchDeclared),
                        EntityResolver.resolveClassExpression(mm, Tools.reqString(a, "super"), strict, batchDeclared));
            case EQUIVALENT_CLASSES:
                return df.getOWLEquivalentClassesAxiom(classSet(mm, a, strict, batchDeclared));
            case DISJOINT_CLASSES:
                return df.getOWLDisjointClassesAxiom(classSet(mm, a, strict, batchDeclared));
            case DISJOINT_UNION:
                return df.getOWLDisjointUnionAxiom(
                        Tools.resolveClass(mm, Tools.reqString(a, "class"), strict),
                        classSet(mm, a, strict, batchDeclared));
            case CLASS_ASSERTION:
                return df.getOWLClassAssertionAxiom(
                        EntityResolver.resolveClassExpression(mm, Tools.reqString(a, "class"), strict, batchDeclared),
                        Tools.resolveIndividual(mm, Tools.reqString(a, "individual"), strict));
            case OBJECT_PROPERTY_ASSERTION:
                return df.getOWLObjectPropertyAssertionAxiom(
                        objectPropertyExpression(mm, Tools.reqString(a, "property"), strict),
                        Tools.resolveIndividual(mm, Tools.reqString(a, "subject"), strict),
                        Tools.resolveIndividual(mm, Tools.reqString(a, "object"), strict));
            case DATA_PROPERTY_ASSERTION:
                return df.getOWLDataPropertyAssertionAxiom(
                        Tools.resolveDataProperty(mm, Tools.reqString(a, "property"), strict),
                        Tools.resolveIndividual(mm, Tools.reqString(a, "subject"), strict),
                        literal(mm, a, strict));
            case NEGATIVE_OBJECT_PROPERTY_ASSERTION:
                return df.getOWLNegativeObjectPropertyAssertionAxiom(
                        objectPropertyExpression(mm, Tools.reqString(a, "property"), strict),
                        Tools.resolveIndividual(mm, Tools.reqString(a, "subject"), strict),
                        Tools.resolveIndividual(mm, Tools.reqString(a, "object"), strict));
            case NEGATIVE_DATA_PROPERTY_ASSERTION:
                return df.getOWLNegativeDataPropertyAssertionAxiom(
                        Tools.resolveDataProperty(mm, Tools.reqString(a, "property"), strict),
                        Tools.resolveIndividual(mm, Tools.reqString(a, "subject"), strict),
                        literal(mm, a, strict));
            case SAME_INDIVIDUAL:
                return df.getOWLSameIndividualAxiom(individualSet(mm, a, strict));
            case DIFFERENT_INDIVIDUALS:
                return df.getOWLDifferentIndividualsAxiom(individualSet(mm, a, strict));
            case SUB_OBJECT_PROPERTY_OF:
                return df.getOWLSubObjectPropertyOfAxiom(
                        objectPropertyExpression(mm, Tools.reqString(a, "property"), strict),
                        objectPropertyExpression(mm, Tools.reqString(a, "super_property"),
                                strict));
            case SUB_DATA_PROPERTY_OF:
                return df.getOWLSubDataPropertyOfAxiom(
                        Tools.resolveDataProperty(mm, Tools.reqString(a, "property"), strict),
                        Tools.resolveDataProperty(mm, Tools.reqString(a, "super_property"),
                                strict));
            case SUB_PROPERTY_CHAIN_OF:
                return df.getOWLSubPropertyChainOfAxiom(
                        objectPropertyChain(mm, a, strict),
                        objectPropertyExpression(mm, Tools.reqString(a, "super_property"),
                                strict));
            case EQUIVALENT_OBJECT_PROPERTIES:
                return df.getOWLEquivalentObjectPropertiesAxiom(objectPropertySet(mm, a, strict));
            case DISJOINT_OBJECT_PROPERTIES:
                return df.getOWLDisjointObjectPropertiesAxiom(objectPropertySet(mm, a, strict));
            case EQUIVALENT_DATA_PROPERTIES:
                return df.getOWLEquivalentDataPropertiesAxiom(dataPropertySet(mm, a, strict));
            case DISJOINT_DATA_PROPERTIES:
                return df.getOWLDisjointDataPropertiesAxiom(dataPropertySet(mm, a, strict));
            case INVERSE_OBJECT_PROPERTIES:
                return df.getOWLInverseObjectPropertiesAxiom(
                        objectPropertyExpression(mm, Tools.reqString(a, "property"), strict),
                        objectPropertyExpression(mm, Tools.reqString(a, "inverse_property"),
                                strict));
            case TRANSITIVE_OBJECT_PROPERTY:
                return df.getOWLTransitiveObjectPropertyAxiom(
                        objectPropertyExpression(mm, Tools.reqString(a, "property"), strict));
            case FUNCTIONAL_OBJECT_PROPERTY:
                return df.getOWLFunctionalObjectPropertyAxiom(
                        objectPropertyExpression(mm, Tools.reqString(a, "property"), strict));
            case INVERSE_FUNCTIONAL_OBJECT_PROPERTY:
                return df.getOWLInverseFunctionalObjectPropertyAxiom(
                        objectPropertyExpression(mm, Tools.reqString(a, "property"), strict));
            case SYMMETRIC_OBJECT_PROPERTY:
                return df.getOWLSymmetricObjectPropertyAxiom(
                        objectPropertyExpression(mm, Tools.reqString(a, "property"), strict));
            case ASYMMETRIC_OBJECT_PROPERTY:
                return df.getOWLAsymmetricObjectPropertyAxiom(
                        objectPropertyExpression(mm, Tools.reqString(a, "property"), strict));
            case REFLEXIVE_OBJECT_PROPERTY:
                return df.getOWLReflexiveObjectPropertyAxiom(
                        objectPropertyExpression(mm, Tools.reqString(a, "property"), strict));
            case IRREFLEXIVE_OBJECT_PROPERTY:
                return df.getOWLIrreflexiveObjectPropertyAxiom(
                        objectPropertyExpression(mm, Tools.reqString(a, "property"), strict));
            case FUNCTIONAL_DATA_PROPERTY:
                return df.getOWLFunctionalDataPropertyAxiom(
                        Tools.resolveDataProperty(mm, Tools.reqString(a, "property"), strict));
            case HAS_KEY:
                return df.getOWLHasKeyAxiom(
                        EntityResolver.resolveClassExpression(mm, Tools.reqString(a, "class"), strict, batchDeclared),
                        propertyExpressionSet(mm, a, strict));
            case OBJECT_PROPERTY_DOMAIN:
                return df.getOWLObjectPropertyDomainAxiom(
                        objectPropertyExpression(mm, Tools.reqString(a, "property"), strict),
                        EntityResolver.resolveClassExpression(mm, Tools.reqString(a, "domain"), strict, batchDeclared));
            case OBJECT_PROPERTY_RANGE:
                return df.getOWLObjectPropertyRangeAxiom(
                        objectPropertyExpression(mm, Tools.reqString(a, "property"), strict),
                        EntityResolver.resolveClassExpression(mm, Tools.reqString(a, "range"), strict, batchDeclared));
            case DATA_PROPERTY_DOMAIN:
                return df.getOWLDataPropertyDomainAxiom(
                        Tools.resolveDataProperty(mm, Tools.reqString(a, "property"), strict),
                        EntityResolver.resolveClassExpression(mm, Tools.reqString(a, "domain"), strict, batchDeclared));
            case DATA_PROPERTY_RANGE:
                return df.getOWLDataPropertyRangeAxiom(
                        Tools.resolveDataProperty(mm, Tools.reqString(a, "property"), strict),
                        Tools.resolveDataRange(mm, Tools.reqString(a, "range"), strict));
            case ANNOTATION_ASSERTION:
                return df.getOWLAnnotationAssertionAxiom(
                        Tools.annotationProperty(mm, Tools.optString(a, "property"), strict),
                        Tools.annotationSubject(mm, Tools.reqString(a, "subject"), strict),
                        Tools.annotationValue(mm, a, strict));
            case SUB_ANNOTATION_PROPERTY_OF:
                return df.getOWLSubAnnotationPropertyOfAxiom(
                        Tools.resolveAnnotationProperty(mm, Tools.reqString(a, "property"), strict),
                        Tools.resolveAnnotationProperty(mm, Tools.reqString(a, "super_property"),
                                strict));
            case ANNOTATION_PROPERTY_DOMAIN:
                return df.getOWLAnnotationPropertyDomainAxiom(
                        Tools.resolveAnnotationProperty(mm, Tools.reqString(a, "property"), strict),
                        Tools.iriRef(mm, Tools.reqString(a, "domain"), strict));
            case ANNOTATION_PROPERTY_RANGE:
                return df.getOWLAnnotationPropertyRangeAxiom(
                        Tools.resolveAnnotationProperty(mm, Tools.reqString(a, "property"), strict),
                        Tools.iriRef(mm, Tools.reqString(a, "range"), strict));
            case DECLARATION:
                return df.getOWLDeclarationAxiom(declarationEntity(mm, a, strict));
            case DATATYPE_DEFINITION:
                return df.getOWLDatatypeDefinitionAxiom(
                        Tools.resolveDatatype(mm, Tools.reqString(a, "datatype"), strict),
                        Tools.resolveDataRange(mm, Tools.reqString(a, "range"), strict));
            case SWRL_RULE:
                return RuleTools.buildRule(mm, a, Set.of(), strict, batchDeclared);
            default:
                throw new ToolArgException("Unsupported axiom_type '" + rawType + "'. Supported: " + SUPPORTED + ".");
        }
    }

    private static OWLEntity declarationEntity(OWLModelManager mm, Map<String, Object> a,
            boolean strict) {
        String ref = Tools.reqString(a, "entity");
        StructuredEntityType entityType = StructuredEntityType.parseStrict(
                Tools.reqString(a, "entity_type"));
        if (entityType == null) {
            throw new ToolArgException("declaration: entity_type must be one of class, "
                    + "object_property, data_property, annotation_property, individual, datatype.");
        }
        return switch (entityType) {
            case CLASS -> Tools.resolveClass(mm, ref, strict);
            case OBJECT_PROPERTY -> Tools.resolveObjectProperty(mm, ref, strict);
            case DATA_PROPERTY -> Tools.resolveDataProperty(mm, ref, strict);
            case ANNOTATION_PROPERTY -> Tools.resolveAnnotationProperty(mm, ref, strict);
            case INDIVIDUAL -> Tools.resolveIndividual(mm, ref, strict);
            case DATATYPE -> Tools.resolveDatatype(mm, ref, strict);
        };
    }

    private static List<OWLObjectPropertyExpression> objectPropertyChain(OWLModelManager mm,
            Map<String, Object> a, boolean strict) {
        List<String> refs = Tools.stringList(a, "chain");
        if (refs.size() < 2) {
            throw new ToolArgException("'chain' must list at least two object properties.");
        }
        List<OWLObjectPropertyExpression> chain = new ArrayList<>();
        for (String ref : refs) {
            chain.add(objectPropertyExpression(mm, ref, strict));
        }
        return chain;
    }

    /**
     * Resolve an OWL 2 object property expression: a named object property, or an inverse
     * expression {@code inverse(P)}, {@code inverse P}, or {@code ObjectInverseOf(P)} returning
     * {@code OWLObjectInverseOf}.
     */
    private static OWLObjectPropertyExpression objectPropertyExpression(OWLModelManager mm,
            String ref, boolean strict) {
        String inner = inverseOperand(ref);
        if (inner != null) {
            return mm.getOWLDataFactory().getOWLObjectInverseOf(
                    Tools.resolveObjectProperty(mm, inner, strict));
        }
        return Tools.resolveObjectProperty(mm, ref, strict);
    }

    /** If {@code ref} is inverse(X) / "inverse X" / ObjectInverseOf(X), return X (trimmed); else null. */
    private static String inverseOperand(String ref) {
        String s = ref.trim();
        String lower = s.toLowerCase(java.util.Locale.ROOT);
        if (lower.startsWith("inverse(") && s.endsWith(")")) {
            return s.substring("inverse(".length(), s.length() - 1).trim();
        }
        if (lower.startsWith("objectinverseof(") && s.endsWith(")")) {
            return s.substring("objectinverseof(".length(), s.length() - 1).trim();
        }
        if (lower.startsWith("inverse ")) {
            return s.substring("inverse ".length()).trim();
        }
        return null;
    }

    private static Set<OWLClassExpression> classSet(OWLModelManager mm, Map<String, Object> a,
            boolean strict, Map<IRI, Set<EntityType<?>>> batchDeclared) {
        List<String> refs = Tools.stringList(a, "classes");
        if (refs.size() < 2) {
            throw new ToolArgException("'classes' must list at least two classes (names, IRIs or "
                    + "Manchester-syntax class expressions).");
        }
        Set<OWLClassExpression> set = new LinkedHashSet<>();
        for (String ref : refs) {
            set.add(EntityResolver.resolveClassExpression(mm, ref, strict, batchDeclared));
        }
        return set;
    }

    private static Set<OWLIndividual> individualSet(OWLModelManager mm, Map<String, Object> a,
            boolean strict) {
        List<String> refs = Tools.stringList(a, "individuals");
        if (refs.size() < 2) {
            throw new ToolArgException("'individuals' must list at least two individuals (names or IRIs).");
        }
        Set<OWLIndividual> set = new LinkedHashSet<>();
        for (String ref : refs) {
            set.add(Tools.resolveIndividual(mm, ref, strict));
        }
        return set;
    }

    private static Set<OWLObjectPropertyExpression> objectPropertySet(OWLModelManager mm,
            Map<String, Object> a, boolean strict) {
        List<String> refs = Tools.stringList(a, "properties");
        if (refs.size() < 2) {
            throw new ToolArgException("'properties' must list at least two object properties.");
        }
        Set<OWLObjectPropertyExpression> set = new LinkedHashSet<>();
        for (String ref : refs) {
            set.add(objectPropertyExpression(mm, ref, strict));
        }
        return set;
    }

    private static Set<OWLDataPropertyExpression> dataPropertySet(OWLModelManager mm,
            Map<String, Object> a, boolean strict) {
        List<String> refs = Tools.stringList(a, "properties");
        if (refs.size() < 2) {
            throw new ToolArgException("'properties' must list at least two data properties.");
        }
        Set<OWLDataPropertyExpression> set = new LinkedHashSet<>();
        for (String ref : refs) {
            set.add(Tools.resolveDataProperty(mm, ref, strict));
        }
        return set;
    }

    /** has_key key properties: each resolved as an object property, falling back to a data property. */
    private static Set<OWLPropertyExpression> propertyExpressionSet(OWLModelManager mm,
            Map<String, Object> a, boolean strict) {
        List<String> refs = Tools.stringList(a, "properties");
        if (refs.isEmpty()) {
            throw new ToolArgException("'properties' must list at least one key property.");
        }
        Set<OWLPropertyExpression> set = new LinkedHashSet<>();
        for (String ref : refs) {
            set.add(resolveObjectOrDataProperty(mm, ref, strict));
        }
        return set;
    }

    private static OWLPropertyExpression resolveObjectOrDataProperty(OWLModelManager mm, String ref,
            boolean strict) {
        if (inverseOperand(ref) != null) {
            return objectPropertyExpression(mm, ref, strict);
        }
        OWLEntity e = Tools.findEntity(mm, ref, strict);
        if (e instanceof OWLDataPropertyExpression) {
            return (OWLPropertyExpression) e;
        }
        // Default to object property (and let it mint from an IRI when not yet declared).
        return Tools.resolveObjectProperty(mm, ref, strict);
    }

    /** Build a literal from {@code value} + optional {@code lang} / {@code datatype}. */
    public static OWLLiteral literal(OWLModelManager mm, Map<String, Object> a) {
        return literal(mm, a, false);
    }

    public static OWLLiteral literal(OWLModelManager mm, Map<String, Object> a, boolean strict) {
        OWLDataFactory df = mm.getOWLDataFactory();
        String value = Tools.reqString(a, "value");
        String datatype = Tools.optString(a, "datatype");
        String lang = Tools.optString(a, "lang");
        if (datatype != null) {
            return df.getOWLLiteral(value, Tools.resolveDatatype(mm, datatype, strict));
        }
        if (lang != null) {
            return df.getOWLLiteral(value, lang);
        }
        return df.getOWLLiteral(value);
    }
}
