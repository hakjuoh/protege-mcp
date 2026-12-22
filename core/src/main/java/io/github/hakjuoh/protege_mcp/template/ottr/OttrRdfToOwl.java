package io.github.hakjuoh.protege_mcp.template.ottr;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.apache.jena.graph.Graph;
import org.apache.jena.graph.Node;
import org.apache.jena.graph.NodeFactory;
import org.apache.jena.graph.Triple;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;
import org.apache.jena.sparql.graph.GraphFactory;
import org.semanticweb.owlapi.formats.TurtleDocumentFormat;
import org.semanticweb.owlapi.io.RDFParserMetaData;
import org.semanticweb.owlapi.io.StringDocumentSource;
import org.semanticweb.owlapi.manchestersyntax.renderer.ManchesterOWLSyntaxOWLObjectRendererImpl;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotation;
import org.semanticweb.owlapi.model.OWLAnnotationAssertionAxiom;
import org.semanticweb.owlapi.model.OWLAnnotationValue;
import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLClassAssertionAxiom;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLDataPropertyAssertionAxiom;
import org.semanticweb.owlapi.model.OWLDatatypeDefinitionAxiom;
import org.semanticweb.owlapi.model.OWLDisjointUnionAxiom;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLHasKeyAxiom;
import org.semanticweb.owlapi.model.OWLIndividual;
import org.semanticweb.owlapi.model.OWLLiteral;
import org.semanticweb.owlapi.model.OWLNegativeDataPropertyAssertionAxiom;
import org.semanticweb.owlapi.model.OWLNegativeObjectPropertyAssertionAxiom;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLObjectPropertyAssertionAxiom;
import org.semanticweb.owlapi.model.OWLObjectPropertyExpression;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.model.OWLPropertyExpression;
import org.semanticweb.owlapi.model.OWLSubPropertyChainOfAxiom;
import org.semanticweb.owlapi.model.parameters.Imports;
import org.semanticweb.owlapi.util.ShortFormProvider;

import io.github.hakjuoh.protege_mcp.core.owl.OwlManagers;
import io.github.hakjuoh.protege_mcp.template.TemplateDiagnostic;
import io.github.hakjuoh.protege_mcp.template.codec.OntologyVocabularyContext;

/**
 * Interprets the RDF produced by an OTTR expansion exactly like the same triples in a Turtle ontology document
 * (the W3C RDF-to-OWL mapping as implemented by the OWL API) and converts the resulting axioms to the structured
 * change operations used by the planner. Anything the mapping cannot represent faithfully is reported, never
 * dropped: unmapped triples, malformed OWL structures, anonymous individuals and axiom kinds without a structured
 * operation all fail the conversion.
 */
public final class OttrRdfToOwl {

    private static final String OWLAPI_ERROR_NS = "http://org.semanticweb.owlapi/error#";
    private static final String XSD_STRING = "http://www.w3.org/2001/XMLSchema#string";
    private static final String RDF_LANG_STRING = "http://www.w3.org/1999/02/22-rdf-syntax-ns#langString";

    /** Converted operations plus the entities they declare. */
    public record Converted(List<Map<String, Object>> operations, Map<String, String> declaredEntityTypes,
            boolean success) {
    }

    private OttrRdfToOwl() {
    }

    public static Converted convert(List<Triple> triples, List<TemplateDiagnostic> diagnostics) {
        return convert(triples, OntologyVocabularyContext.empty(), diagnostics);
    }

    public static Converted convert(List<Triple> triples, OntologyVocabularyContext vocabulary,
            List<TemplateDiagnostic> diagnostics) {
        if (triples == null || triples.isEmpty()) {
            return new Converted(List.of(), Map.of(), true);
        }
        OntologyVocabularyContext vocab = vocabulary == null ? OntologyVocabularyContext.empty() : vocabulary;
        Graph graph = GraphFactory.createDefaultGraph();
        Set<String> explicitDeclarations = new LinkedHashSet<>();
        Set<String> referencedIris = new LinkedHashSet<>();
        for (Triple t : triples) {
            graph.add(t);
            if (t.getSubject().isURI()) referencedIris.add(t.getSubject().getURI());
            if (t.getPredicate().isURI()) referencedIris.add(t.getPredicate().getURI());
            if (t.getObject().isURI()) referencedIris.add(t.getObject().getURI());
            if (t.getSubject().isURI()
                    && "http://www.w3.org/1999/02/22-rdf-syntax-ns#type".equals(t.getPredicate().getURI())
                    && t.getObject().isURI()) {
                String explicitType = owlTypeToWireName(t.getObject().getURI());
                if (explicitType != null) {
                    explicitDeclarations.add(explicitType + "|" + t.getSubject().getURI());
                }
            }
        }
        // Seed read-only vocabulary declarations from the active ontology + imports closure for referenced IRIs
        // so OWL API resolves pre-declared object/data/annotation properties without emitting redundant declarations.
        Set<String> seededOnlyDeclarations = new LinkedHashSet<>();
        if (!vocab.isEmpty()) {
            Node rdfType = NodeFactory.createURI("http://www.w3.org/1999/02/22-rdf-syntax-ns#type");
            for (String iri : referencedIris) {
                for (String kind : vocab.typesOf(iri)) {
                    String owlType = wireNameToOwlType(kind);
                    String key = kind + "|" + iri;
                    if (owlType != null && !explicitDeclarations.contains(key)) {
                        graph.add(Triple.create(NodeFactory.createURI(iri), rdfType, NodeFactory.createURI(owlType)));
                        seededOnlyDeclarations.add(key);
                    }
                }
            }
        }

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        RDFDataMgr.write(bytes, graph, Lang.NTRIPLES);
        String nt = bytes.toString(StandardCharsets.UTF_8);

        OWLOntologyManager manager = OwlManagers.createWithoutImportResolution();
        OWLOntology ontology;
        try {
            ontology = manager.loadOntologyFromOntologyDocument(new StringDocumentSource(nt,
                    IRI.create("urn:ottr:expansion"), new TurtleDocumentFormat(), null));
        } catch (Exception e) {
            diagnostics.add(TemplateDiagnostic.error("ottr_owl_mapping_failed",
                    "The expanded OTTR triples are not valid OWL: " + e.getMessage(), 1, 1));
            return new Converted(List.of(), Map.of(), false);
        }

        boolean ok = true;
        var format = manager.getOntologyFormat(ontology);
        if (format != null && format.getOntologyLoaderMetaData() instanceof RDFParserMetaData meta
                && !meta.getUnparsedTriples().isEmpty()) {
            ok = false;
            List<String> shown = new ArrayList<>();
            for (var t : meta.getUnparsedTriples()) {
                if (shown.size() >= 5) {
                    break;
                }
                shown.add(t.toString());
            }
            diagnostics.add(TemplateDiagnostic.error("ottr_unmapped_triples",
                    meta.getUnparsedTriples().size() + " expanded triple(s) have no OWL meaning and would be dropped,"
                            + " for example " + shown + ". Declare the vocabulary (class, property, datatype) so the"
                            + " triples map to axioms.", 1, 1));
        }

        Renderer renderer = new Renderer();
        Map<String, Map<String, Object>> sorted = new TreeMap<>();
        Map<String, String> declared = new LinkedHashMap<>();
        Map<String, Set<String>> kinds = new TreeMap<>();
        for (OWLAxiom axiom : ontology.getAxioms(Imports.EXCLUDED)) {
            if (axiom instanceof org.semanticweb.owlapi.model.OWLDeclarationAxiom declAxiom) {
                OWLEntity e = declAxiom.getEntity();
                String wire = entityTypeToWireName(e);
                if (wire != null && seededOnlyDeclarations.contains(wire + "|" + e.getIRI())) {
                    continue;
                }
            }
            String problem = null;
            Map<String, Object> op = null;
            try {
                op = toOperation(axiom, renderer, declared, kinds);
            } catch (Unsupported u) {
                problem = u.getMessage();
            }
            if (op == null) {
                ok = false;
                diagnostics.add(TemplateDiagnostic.error("unsupported_owl_axiom", problem == null
                        ? "The OTTR output maps to an OWL axiom with no structured operation: " + axiom + "."
                        : problem + " (axiom " + axiom + ")", 1, 1));
                continue;
            }
            sorted.put(axiom.toString(), op);
        }
        for (var e : kinds.entrySet()) {
            Set<String> k = e.getValue();
            int properties = (k.contains("object_property") ? 1 : 0) + (k.contains("data_property") ? 1 : 0)
                    + (k.contains("annotation_property") ? 1 : 0);
            if (properties > 1 || (k.contains("class") && k.contains("datatype"))) {
                ok = false;
                diagnostics.add(TemplateDiagnostic.error("conflicting_entity_type", "Entity '" + e.getKey()
                        + "' is declared as " + k + ", which OWL 2 DL does not allow for one IRI.",
                        1, 1, null, null, e.getKey()));
            }
        }
        return new Converted(new ArrayList<>(sorted.values()), declared, ok);
    }

    private static final class Unsupported extends RuntimeException {
        private static final long serialVersionUID = 1L;

        Unsupported(String message) {
            super(message);
        }
    }

    private static final class Renderer {
        private final ManchesterOWLSyntaxOWLObjectRendererImpl impl = new ManchesterOWLSyntaxOWLObjectRendererImpl();

        Renderer() {
            impl.setShortFormProvider(new ShortFormProvider() {
                @Override
                public String getShortForm(OWLEntity entity) {
                    return "<" + entity.getIRI() + ">";
                }

                @Override
                public void dispose() {
                }
            });
        }

        String render(org.semanticweb.owlapi.model.OWLObject o) {
            String s = impl.render(o);
            if (s.contains(OWLAPI_ERROR_NS)) {
                throw new Unsupported("The expanded triples contain a malformed OWL structure");
            }
            return s;
        }
    }

    private static String iri(IRI i) {
        if (i.toString().startsWith(OWLAPI_ERROR_NS)) {
            throw new Unsupported("The expanded triples contain a malformed OWL structure");
        }
        return i.toString();
    }

    private static String namedIndividual(OWLIndividual ind) {
        if (ind.isAnonymous()) {
            throw new Unsupported("Anonymous (blank node) individuals cannot be expressed as structured operations");
        }
        return iri(ind.asOWLNamedIndividual().getIRI());
    }

    private static String objectPropertyExpr(OWLObjectPropertyExpression p) {
        if (p.isAnonymous()) {
            return "inverse(<" + iri(p.getNamedProperty().getIRI()) + ">)";
        }
        return iri(p.asOWLObjectProperty().getIRI());
    }

    private static String namedProperty(OWLPropertyExpression p) {
        if (p instanceof OWLObjectPropertyExpression ope) {
            return objectPropertyExpr(ope);
        }
        if (p instanceof OWLDataProperty dp) {
            return iri(dp.getIRI());
        }
        throw new Unsupported("Unsupported property expression");
    }

    private static String owlTypeToWireName(String owlTypeIri) {
        return switch (owlTypeIri) {
            case "http://www.w3.org/2002/07/owl#Class" -> "class";
            case "http://www.w3.org/2002/07/owl#ObjectProperty" -> "object_property";
            case "http://www.w3.org/2002/07/owl#DatatypeProperty" -> "data_property";
            case "http://www.w3.org/2002/07/owl#AnnotationProperty" -> "annotation_property";
            case "http://www.w3.org/2002/07/owl#NamedIndividual" -> "individual";
            case "http://www.w3.org/2000/01/rdf-schema#Datatype" -> "datatype";
            default -> null;
        };
    }

    private static String wireNameToOwlType(String wireName) {
        return switch (wireName) {
            case "class" -> "http://www.w3.org/2002/07/owl#Class";
            case "object_property" -> "http://www.w3.org/2002/07/owl#ObjectProperty";
            case "data_property" -> "http://www.w3.org/2002/07/owl#DatatypeProperty";
            case "annotation_property" -> "http://www.w3.org/2002/07/owl#AnnotationProperty";
            case "individual" -> "http://www.w3.org/2002/07/owl#NamedIndividual";
            case "datatype" -> "http://www.w3.org/2000/01/rdf-schema#Datatype";
            default -> null;
        };
    }

    private static String entityTypeToWireName(OWLEntity e) {
        return switch (e.getEntityType().getName()) {
            case "Class" -> "class";
            case "ObjectProperty" -> "object_property";
            case "DataProperty" -> "data_property";
            case "AnnotationProperty" -> "annotation_property";
            case "NamedIndividual" -> "individual";
            case "Datatype" -> "datatype";
            default -> null;
        };
    }

    private static Map<String, Object> op(String axiomType) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("op", "add");
        m.put("axiom_type", axiomType);
        return m;
    }

    private static void literal(Map<String, Object> m, OWLLiteral lit) {
        m.put("value", lit.getLiteral());
        if (lit.hasLang()) {
            m.put("lang", lit.getLang());
        } else {
            String dt = lit.getDatatype().getIRI().toString();
            if (!lit.isRDFPlainLiteral() && !XSD_STRING.equals(dt) && !RDF_LANG_STRING.equals(dt)) {
                m.put("datatype", dt);
            }
        }
    }

    private static void annotationValue(Map<String, Object> m, OWLAnnotationValue v) {
        if (v instanceof OWLLiteral lit) {
            literal(m, lit);
        } else if (v instanceof IRI i) {
            m.put("value_iri", iri(i));
        } else {
            throw new Unsupported("Anonymous (blank node) annotation values cannot be expressed as structured operations");
        }
    }

    private static List<String> expressions(Renderer r, Iterable<? extends org.semanticweb.owlapi.model.OWLObject> items) {
        List<String> out = new ArrayList<>();
        for (var o : items) {
            out.add(r.render(o));
        }
        out.sort(String::compareTo);
        return out;
    }

    private static Map<String, Object> toOperation(OWLAxiom axiom, Renderer r, Map<String, String> declared,
            Map<String, Set<String>> kinds) {
        Map<String, Object> m;
        switch (axiom.getAxiomType().getName()) {
            case "Declaration" -> {
                OWLEntity e = ((org.semanticweb.owlapi.model.OWLDeclarationAxiom) axiom).getEntity();
                String type = switch (e.getEntityType().getName()) {
                    case "Class" -> "class";
                    case "ObjectProperty" -> "object_property";
                    case "DataProperty" -> "data_property";
                    case "AnnotationProperty" -> "annotation_property";
                    case "NamedIndividual" -> "individual";
                    case "Datatype" -> "datatype";
                    default -> throw new Unsupported("Unsupported declaration kind " + e.getEntityType());
                };
                m = op("declaration");
                m.put("entity_type", type);
                m.put("entity", iri(e.getIRI()));
                declared.putIfAbsent(iri(e.getIRI()), type);
                kinds.computeIfAbsent(iri(e.getIRI()), k -> new java.util.TreeSet<>()).add(type);
            }
            case "SubClassOf" -> {
                var a = (org.semanticweb.owlapi.model.OWLSubClassOfAxiom) axiom;
                m = op("subclass_of");
                m.put("sub", r.render(a.getSubClass()));
                m.put("super", r.render(a.getSuperClass()));
            }
            case "EquivalentClasses" -> {
                m = op("equivalent_classes");
                m.put("classes", expressions(r, ((org.semanticweb.owlapi.model.OWLEquivalentClassesAxiom) axiom)
                        .getClassExpressions()));
            }
            case "DisjointClasses" -> {
                m = op("disjoint_classes");
                m.put("classes", expressions(r, ((org.semanticweb.owlapi.model.OWLDisjointClassesAxiom) axiom)
                        .getClassExpressions()));
            }
            case "DisjointUnion" -> {
                OWLDisjointUnionAxiom a = (OWLDisjointUnionAxiom) axiom;
                m = op("disjoint_union");
                m.put("class", iri(a.getOWLClass().getIRI()));
                m.put("classes", expressions(r, a.getClassExpressions()));
            }
            case "ClassAssertion" -> {
                OWLClassAssertionAxiom a = (OWLClassAssertionAxiom) axiom;
                m = op("class_assertion");
                m.put("class", r.render(a.getClassExpression()));
                m.put("individual", namedIndividual(a.getIndividual()));
            }
            case "ObjectPropertyAssertion" -> {
                OWLObjectPropertyAssertionAxiom a = (OWLObjectPropertyAssertionAxiom) axiom;
                m = op("object_property_assertion");
                m.put("property", objectPropertyExpr(a.getProperty()));
                m.put("subject", namedIndividual(a.getSubject()));
                m.put("object", namedIndividual(a.getObject()));
            }
            case "DataPropertyAssertion" -> {
                OWLDataPropertyAssertionAxiom a = (OWLDataPropertyAssertionAxiom) axiom;
                m = op("data_property_assertion");
                m.put("property", namedProperty(a.getProperty()));
                m.put("subject", namedIndividual(a.getSubject()));
                literal(m, a.getObject());
            }
            case "NegativeObjectPropertyAssertion" -> {
                OWLNegativeObjectPropertyAssertionAxiom a = (OWLNegativeObjectPropertyAssertionAxiom) axiom;
                m = op("negative_object_property_assertion");
                m.put("property", objectPropertyExpr(a.getProperty()));
                m.put("subject", namedIndividual(a.getSubject()));
                m.put("object", namedIndividual(a.getObject()));
            }
            case "NegativeDataPropertyAssertion" -> {
                OWLNegativeDataPropertyAssertionAxiom a = (OWLNegativeDataPropertyAssertionAxiom) axiom;
                m = op("negative_data_property_assertion");
                m.put("property", namedProperty(a.getProperty()));
                m.put("subject", namedIndividual(a.getSubject()));
                literal(m, a.getObject());
            }
            case "AnnotationAssertion" -> {
                OWLAnnotationAssertionAxiom a = (OWLAnnotationAssertionAxiom) axiom;
                if (!a.getSubject().isIRI()) {
                    throw new Unsupported("Annotations on blank nodes cannot be expressed as structured operations");
                }
                m = op("annotation_assertion");
                m.put("subject", iri((IRI) a.getSubject()));
                m.put("property", iri(a.getProperty().getIRI()));
                annotationValue(m, a.getValue());
            }
            case "SubObjectPropertyOf" -> {
                var a = (org.semanticweb.owlapi.model.OWLSubObjectPropertyOfAxiom) axiom;
                m = op("sub_object_property_of");
                m.put("property", objectPropertyExpr(a.getSubProperty()));
                m.put("super_property", objectPropertyExpr(a.getSuperProperty()));
            }
            case "SubPropertyChainOf" -> {
                OWLSubPropertyChainOfAxiom a = (OWLSubPropertyChainOfAxiom) axiom;
                List<String> chain = new ArrayList<>();
                for (OWLObjectPropertyExpression link : a.getPropertyChain()) {
                    chain.add(objectPropertyExpr(link));
                }
                m = op("sub_property_chain_of");
                m.put("chain", chain);
                m.put("super_property", objectPropertyExpr(a.getSuperProperty()));
            }
            case "SubDataPropertyOf" -> {
                var a = (org.semanticweb.owlapi.model.OWLSubDataPropertyOfAxiom) axiom;
                m = op("sub_data_property_of");
                m.put("property", namedProperty(a.getSubProperty()));
                m.put("super_property", namedProperty(a.getSuperProperty()));
            }
            case "SubAnnotationPropertyOf" -> {
                var a = (org.semanticweb.owlapi.model.OWLSubAnnotationPropertyOfAxiom) axiom;
                m = op("sub_annotation_property_of");
                m.put("property", iri(a.getSubProperty().getIRI()));
                m.put("super_property", iri(a.getSuperProperty().getIRI()));
            }
            case "EquivalentObjectProperties", "DisjointObjectProperties", "EquivalentDataProperties",
                    "DisjointDataProperties" -> {
                String type = axiom.getAxiomType().getName().replaceAll("([a-z])([A-Z])", "$1_$2").toLowerCase();
                m = op(type);
                Set<String> props = new LinkedHashSet<>();
                for (var p : axiom.getObjectPropertiesInSignature()) {
                    props.add(iri(p.getIRI()));
                }
                for (var p : axiom.getDataPropertiesInSignature()) {
                    props.add(iri(p.getIRI()));
                }
                List<String> list = new ArrayList<>(props);
                list.sort(String::compareTo);
                m.put("properties", list);
            }
            case "InverseObjectProperties" -> {
                var a = (org.semanticweb.owlapi.model.OWLInverseObjectPropertiesAxiom) axiom;
                m = op("inverse_object_properties");
                m.put("property", objectPropertyExpr(a.getFirstProperty()));
                m.put("inverse_property", objectPropertyExpr(a.getSecondProperty()));
            }
            case "FunctionalObjectProperty", "InverseFunctionalObjectProperty", "TransitiveObjectProperty",
                    "SymmetricObjectProperty", "AsymmetricObjectProperty", "ReflexiveObjectProperty",
                    "IrrefexiveObjectProperty", "IrreflexiveObjectProperty", "FunctionalDataProperty" -> {
                String name = axiom.getAxiomType().getName();
                String type = (name.equals("IrrefexiveObjectProperty") ? "IrreflexiveObjectProperty" : name)
                        .replaceAll("([a-z])([A-Z])", "$1_$2").toLowerCase();
                m = op(type);
                OWLPropertyExpression p = axiom.getObjectPropertiesInSignature().isEmpty()
                        ? axiom.getDataPropertiesInSignature().iterator().next()
                        : axiom.getObjectPropertiesInSignature().iterator().next();
                m.put("property", namedProperty(p));
            }
            case "HasKey" -> {
                OWLHasKeyAxiom a = (OWLHasKeyAxiom) axiom;
                m = op("has_key");
                m.put("class", r.render(a.getClassExpression()));
                List<String> props = new ArrayList<>();
                for (OWLPropertyExpression p : a.getPropertyExpressions()) {
                    props.add(namedProperty(p));
                }
                props.sort(String::compareTo);
                m.put("properties", props);
            }
            case "ObjectPropertyDomain" -> {
                var a = (org.semanticweb.owlapi.model.OWLObjectPropertyDomainAxiom) axiom;
                m = op("object_property_domain");
                m.put("property", objectPropertyExpr(a.getProperty()));
                m.put("domain", r.render(a.getDomain()));
            }
            case "ObjectPropertyRange" -> {
                var a = (org.semanticweb.owlapi.model.OWLObjectPropertyRangeAxiom) axiom;
                m = op("object_property_range");
                m.put("property", objectPropertyExpr(a.getProperty()));
                m.put("range", r.render(a.getRange()));
            }
            case "DatatypeDefinition" -> {
                OWLDatatypeDefinitionAxiom a = (OWLDatatypeDefinitionAxiom) axiom;
                m = op("datatype_definition");
                m.put("datatype", iri(a.getDatatype().getIRI()));
                m.put("range", r.render(a.getDataRange()));
            }
            case "DataPropertyDomain" -> {
                var a = (org.semanticweb.owlapi.model.OWLDataPropertyDomainAxiom) axiom;
                m = op("data_property_domain");
                m.put("property", namedProperty(a.getProperty()));
                m.put("domain", r.render(a.getDomain()));
            }
            case "DataPropertyRange" -> {
                var a = (org.semanticweb.owlapi.model.OWLDataPropertyRangeAxiom) axiom;
                m = op("data_property_range");
                m.put("property", namedProperty(a.getProperty()));
                m.put("range", r.render(a.getRange()));
            }
            case "AnnotationPropertyDomain" -> {
                var a = (org.semanticweb.owlapi.model.OWLAnnotationPropertyDomainAxiom) axiom;
                m = op("annotation_property_domain");
                m.put("property", iri(a.getProperty().getIRI()));
                m.put("domain", iri(a.getDomain()));
            }
            case "AnnotationPropertyRangeOf" -> {
                var a = (org.semanticweb.owlapi.model.OWLAnnotationPropertyRangeAxiom) axiom;
                m = op("annotation_property_range");
                m.put("property", iri(a.getProperty().getIRI()));
                m.put("range", iri(a.getRange()));
            }
            case "SameIndividual", "DifferentIndividuals" -> {
                m = op(axiom.getAxiomType().getName().equals("SameIndividual") ? "same_individual"
                        : "different_individuals");
                List<String> inds = new ArrayList<>();
                var items = axiom instanceof org.semanticweb.owlapi.model.OWLSameIndividualAxiom s
                        ? s.getIndividuals() : ((org.semanticweb.owlapi.model.OWLDifferentIndividualsAxiom) axiom)
                                .getIndividuals();
                for (OWLIndividual i : items) {
                    inds.add(namedIndividual(i));
                }
                inds.sort(String::compareTo);
                m.put("individuals", inds);
            }
            default -> {
                return null;
            }
        }
        if (!axiom.getAnnotations().isEmpty()) {
            List<Map<String, Object>> anns = new ArrayList<>();
            for (OWLAnnotation a : axiom.getAnnotations()) {
                if (!a.getAnnotations().isEmpty()) {
                    throw new Unsupported("Nested annotations are not supported");
                }
                Map<String, Object> am = new LinkedHashMap<>();
                am.put("property", iri(a.getProperty().getIRI()));
                annotationValue(am, a.getValue());
                anns.add(am);
            }
            m.put("annotations", anns);
        }
        return m;
    }
}
