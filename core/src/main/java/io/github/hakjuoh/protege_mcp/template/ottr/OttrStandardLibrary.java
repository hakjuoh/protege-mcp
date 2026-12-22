package io.github.hakjuoh.protege_mcp.template.ottr;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.hakjuoh.protege_mcp.template.TemplateDiagnostic;

/**
 * Offline-bundled standard OTTR OWL/RDFS/RDF library matching the official
 * {@code http://tpl.ottr.xyz/} signatures and triple expansions verified against Lutra.
 */
public final class OttrStandardLibrary {

    public static final String OTTR_NS = "http://ns.ottr.xyz/0.4/";
    public static final String O_RDF_NS = "http://tpl.ottr.xyz/rdf/0.1/";
    public static final String O_RDFS_01_NS = "http://tpl.ottr.xyz/rdfs/0.1/";
    public static final String O_RDFS_NS = "http://tpl.ottr.xyz/rdfs/0.2/";
    public static final String O_OWL_AX_NS = "http://tpl.ottr.xyz/owl/axiom/0.1/";
    public static final String O_OWL_RE_NS = "http://tpl.ottr.xyz/owl/restriction/0.1/";
    public static final String O_OWL_DEC_NS = "http://tpl.ottr.xyz/owl/declaration/0.1/";

    /** Immutable core base templates that cannot be redefined by user libraries. */
    private static final Set<String> NON_OVERRIDABLE = Set.of(
            OTTR_NS + "Triple",
            OTTR_NS + "NullableTriple",
            O_OWL_AX_NS + "SubClassOf",
            O_RDF_NS + "Type");

    private static final String SOURCE = """
            @prefix ottr: <http://ns.ottr.xyz/0.4/> .
            @prefix rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#> .
            @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
            @prefix owl: <http://www.w3.org/2002/07/owl#> .
            @prefix xsd: <http://www.w3.org/2001/XMLSchema#> .
            @prefix o-rdf: <http://tpl.ottr.xyz/rdf/0.1/> .
            @prefix o-rdfs1: <http://tpl.ottr.xyz/rdfs/0.1/> .
            @prefix o-rdfs: <http://tpl.ottr.xyz/rdfs/0.2/> .
            @prefix ax: <http://tpl.ottr.xyz/owl/axiom/0.1/> .
            @prefix rstr: <http://tpl.ottr.xyz/owl/restriction/0.1/> .
            @prefix o-owl-dec: <http://tpl.ottr.xyz/owl/declaration/0.1/> .

            # Base templates
            ottr:Triple[ ?subject, ! ?predicate, ?object ] :: BASE .
            ottr:NullableTriple[ ? ?subject, ? ! ?predicate, ? ?object ] :: BASE .

            # RDF & RDFS standard templates (official tpl.ottr.xyz signatures)
            o-rdf:Type[ ottr:IRI ?resource, ottr:IRI ?class ] :: {
                ottr:Triple(?resource, rdf:type, ?class)
            } .
            o-rdfs:Label[ ottr:IRI ?subject, rdfs:Literal ?label ] :: {
                ottr:Triple(?subject, rdfs:label, ?label)
            } .
            o-rdfs1:Label[ ottr:IRI ?subject, rdfs:Literal ?label ] :: {
                ottr:Triple(?subject, rdfs:label, ?label)
            } .
            o-rdfs:Comment[ ottr:IRI ?subject, rdfs:Literal ?comment ] :: {
                ottr:Triple(?subject, rdfs:comment, ?comment)
            } .
            o-rdfs1:Comment[ ottr:IRI ?subject, rdfs:Literal ?comment ] :: {
                ottr:Triple(?subject, rdfs:comment, ?comment)
            } .
            o-rdfs:SubClassOf[ owl:Class ?sub, owl:Class ?super ] :: {
                ottr:Triple(?sub, rdfs:subClassOf, ?super)
            } .
            o-rdfs:SubPropertyOf[ ottr:IRI ?sub, ottr:IRI ?super ] :: {
                ottr:Triple(?sub, rdfs:subPropertyOf, ?super)
            } .
            o-rdfs:Domain[ ottr:IRI ?property, owl:Class ?domain ] :: {
                ottr:Triple(?property, rdfs:domain, ?domain)
            } .
            o-rdfs:Range[ ottr:IRI ?property, rdfs:Resource ?range ] :: {
                ottr:Triple(?property, rdfs:range, ?range)
            } .
            o-rdfs:ResourceDescription[
                ottr:IRI ?resource,
                ? xsd:string ?label,
                ? xsd:string ?comment,
                ? List<rdfs:Resource> ?seeAlso,
                ? rdfs:Resource ?isDefinedBy
            ] :: {
                ottr:Triple(?resource, rdfs:comment, ?comment),
                ottr:Triple(?resource, rdfs:isDefinedBy, ?isDefinedBy),
                cross | ottr:Triple(?resource, rdfs:seeAlso, ++?seeAlso),
                o-rdfs:Label(?resource, ?label)
            } .
            o-rdfs:TypedResourceDescription[
                ottr:IRI ?resource,
                ottr:IRI ?type,
                ? xsd:string ?label,
                ? xsd:string ?comment,
                ? List<rdfs:Resource> ?seeAlso,
                ? rdfs:Resource ?isDefinedBy
            ] :: {
                o-rdf:Type(?resource, ?type),
                o-rdfs:ResourceDescription(?resource, ?label, ?comment, ?seeAlso, ?isDefinedBy)
            } .

            # OWL Declaration templates (official 5-parameter tpl.ottr.xyz signatures)
            o-owl-dec:Class[
                owl:Class ?class,
                !? xsd:string ?label,
                !? xsd:string ?comment,
                ? List<rdfs:Resource> ?seeAlso,
                ? ottr:IRI ?isDefinedBy
            ] :: {
                o-rdfs:TypedResourceDescription(?class, owl:Class, ?label, ?comment, ?seeAlso, ?isDefinedBy)
            } .
            o-owl-dec:ObjectProperty[
                owl:ObjectProperty ?property,
                !? xsd:string ?label,
                !? xsd:string ?comment,
                ? List<rdfs:Resource> ?seeAlso,
                ? ottr:IRI ?isDefinedBy
            ] :: {
                o-rdfs:TypedResourceDescription(?property, owl:ObjectProperty, ?label, ?comment, ?seeAlso, ?isDefinedBy)
            } .
            o-owl-dec:DatatypeProperty[
                owl:DatatypeProperty ?property,
                !? xsd:string ?label,
                !? xsd:string ?comment,
                ? List<rdfs:Resource> ?seeAlso,
                ? ottr:IRI ?isDefinedBy
            ] :: {
                o-rdfs:TypedResourceDescription(?property, owl:DatatypeProperty, ?label, ?comment, ?seeAlso, ?isDefinedBy)
            } .
            o-owl-dec:AnnotationProperty[
                owl:AnnotationProperty ?property,
                !? xsd:string ?label,
                !? xsd:string ?comment,
                ? List<rdfs:Resource> ?seeAlso,
                ? ottr:IRI ?isDefinedBy
            ] :: {
                o-rdfs:TypedResourceDescription(?property, owl:AnnotationProperty, ?label, ?comment, ?seeAlso, ?isDefinedBy)
            } .
            o-owl-dec:NamedIndividual[
                owl:NamedIndividual ?individual,
                !? xsd:string ?label,
                !? xsd:string ?comment,
                ? List<rdfs:Resource> ?seeAlso,
                ? ottr:IRI ?isDefinedBy
            ] :: {
                o-rdfs:TypedResourceDescription(?individual, owl:NamedIndividual, ?label, ?comment, ?seeAlso, ?isDefinedBy)
            } .

            # OWL Restriction / Class Expression templates (official tpl.ottr.xyz expansions)
            rstr:ObjectSomeValuesFrom[ ottr:IRI ?class, owl:ObjectProperty ?property, owl:Class ?filler ] :: {
                ottr:Triple(?class, rdf:type, owl:Restriction),
                ottr:Triple(?class, owl:onProperty, ?property),
                ottr:Triple(?class, owl:someValuesFrom, ?filler),
                o-rdf:Type(?property, owl:ObjectProperty),
                o-rdf:Type(?filler, owl:Class)
            } .
            rstr:ObjectAllValuesFrom[ ottr:IRI ?class, owl:ObjectProperty ?property, owl:Class ?filler ] :: {
                ottr:Triple(?class, rdf:type, owl:Restriction),
                ottr:Triple(?class, owl:onProperty, ?property),
                ottr:Triple(?class, owl:allValuesFrom, ?filler),
                o-rdf:Type(?property, owl:ObjectProperty),
                o-rdf:Type(?filler, owl:Class)
            } .
            rstr:ObjectHasValue[ ottr:IRI ?class, owl:ObjectProperty ?property, owl:NamedIndividual ?value ] :: {
                ottr:Triple(?class, rdf:type, owl:Restriction),
                ottr:Triple(?class, owl:onProperty, ?property),
                ottr:Triple(?class, owl:hasValue, ?value),
                o-rdf:Type(?property, owl:ObjectProperty)
            } .
            rstr:ObjectMinCardinality[ owl:Class ?class, xsd:nonNegativeInteger ?cardinality, owl:ObjectProperty ?property, owl:Class ?filler ] :: {
                ottr:Triple(?class, rdf:type, owl:Restriction),
                ottr:Triple(?class, owl:onProperty, ?property),
                ottr:Triple(?class, owl:minQualifiedCardinality, ?cardinality),
                ottr:Triple(?class, owl:onClass, ?filler),
                o-rdf:Type(?property, owl:ObjectProperty),
                o-rdf:Type(?filler, owl:Class)
            } .
            rstr:ObjectMaxCardinality[ owl:Class ?class, xsd:nonNegativeInteger ?cardinality, owl:ObjectProperty ?property, owl:Class ?filler ] :: {
                ottr:Triple(?class, rdf:type, owl:Restriction),
                ottr:Triple(?class, owl:onProperty, ?property),
                ottr:Triple(?class, owl:maxQualifiedCardinality, ?cardinality),
                ottr:Triple(?class, owl:onClass, ?filler),
                o-rdf:Type(?property, owl:ObjectProperty),
                o-rdf:Type(?filler, owl:Class)
            } .
            rstr:ObjectExactCardinality[ owl:Class ?class, xsd:nonNegativeInteger ?cardinality, owl:ObjectProperty ?property, owl:Class ?filler ] :: {
                ottr:Triple(?class, rdf:type, owl:Restriction),
                ottr:Triple(?class, owl:onProperty, ?property),
                ottr:Triple(?class, owl:qualifiedCardinality, ?cardinality),
                ottr:Triple(?class, owl:onClass, ?filler),
                o-rdf:Type(?property, owl:ObjectProperty),
                o-rdf:Type(?filler, owl:Class)
            } .
            rstr:DataSomeValuesFrom[ ottr:IRI ?class, owl:DatatypeProperty ?property, rdfs:Datatype ?filler ] :: {
                ottr:Triple(?class, rdf:type, owl:Restriction),
                ottr:Triple(?class, owl:onProperty, ?property),
                ottr:Triple(?class, owl:someValuesFrom, ?filler),
                o-rdf:Type(?property, owl:DatatypeProperty),
                o-rdf:Type(?filler, rdfs:Datatype)
            } .
            rstr:DataHasValue[ ottr:IRI ?class, owl:DatatypeProperty ?property, rdfs:Literal ?value ] :: {
                ottr:Triple(?class, rdf:type, owl:Restriction),
                ottr:Triple(?class, owl:onProperty, ?property),
                ottr:Triple(?class, owl:hasValue, ?value),
                o-rdf:Type(?property, owl:DatatypeProperty)
            } .
            rstr:ObjectIntersectionOf[ ottr:IRI ?class, NEList<ottr:IRI> ?operands ] :: {
                ottr:Triple(?class, rdf:type, owl:Class),
                ottr:Triple(?class, owl:intersectionOf, ?operands)
            } .
            rstr:ObjectUnionOf[ owl:Class ?class, NEList<owl:Class> ?operands ] :: {
                ottr:Triple(?class, rdf:type, owl:Class),
                ottr:Triple(?class, owl:unionOf, ?operands)
            } .

            # OWL Axiom templates (official tpl.ottr.xyz expansions)
            ax:SubClassOf[ owl:Class ?sub, owl:Class ?super ] :: {
                ottr:Triple(?sub, rdfs:subClassOf, ?super)
            } .
            ax:EquivalentClass[ owl:Class ?lhs, owl:Class ?rhs ] :: {
                ottr:Triple(?lhs, owl:equivalentClass, ?rhs),
                o-rdf:Type(?lhs, owl:Class),
                o-rdf:Type(?rhs, owl:Class)
            } .
            ax:DisjointClasses[ NEList<owl:Class> ?classes ] :: {
                ottr:Triple(_:dj, rdf:type, owl:AllDisjointClasses),
                ottr:Triple(_:dj, owl:members, ?classes)
            } .
            ax:SubObjectSomeValuesFrom[ owl:Class ?sub, owl:ObjectProperty ?property, owl:Class ?filler ] :: {
                ax:SubClassOf(?sub, _:r),
                rstr:ObjectSomeValuesFrom(_:r, ?property, ?filler)
            } .
            ax:SubObjectAllValuesFrom[ owl:Class ?sub, owl:ObjectProperty ?property, owl:Class ?filler ] :: {
                ax:SubClassOf(?sub, _:r),
                rstr:ObjectAllValuesFrom(_:r, ?property, ?filler)
            } .
            ax:SubObjectHasValue[ owl:Class ?sub, owl:ObjectProperty ?property, owl:NamedIndividual ?value ] :: {
                ax:SubClassOf(?sub, _:r),
                rstr:ObjectHasValue(_:r, ?property, ?value)
            } .
            ax:SubObjectMinCardinality[ owl:Class ?sub, xsd:nonNegativeInteger ?cardinality, owl:ObjectProperty ?property, owl:Class ?filler ] :: {
                ax:SubClassOf(?sub, _:r),
                rstr:ObjectMinCardinality(_:r, ?cardinality, ?property, ?filler)
            } .
            ax:SubObjectMaxCardinality[ owl:Class ?sub, xsd:nonNegativeInteger ?cardinality, owl:ObjectProperty ?property, owl:Class ?filler ] :: {
                ax:SubClassOf(?sub, _:r),
                rstr:ObjectMaxCardinality(_:r, ?cardinality, ?property, ?filler)
            } .
            ax:SubObjectExactCardinality[ owl:Class ?sub, xsd:nonNegativeInteger ?cardinality, owl:ObjectProperty ?property, owl:Class ?filler ] :: {
                ax:SubClassOf(?sub, _:r),
                rstr:ObjectExactCardinality(_:r, ?cardinality, ?property, ?filler)
            } .
            ax:SubDataSomeValuesFrom[ owl:Class ?sub, owl:DatatypeProperty ?property, rdfs:Datatype ?filler ] :: {
                ax:SubClassOf(?sub, _:r),
                rstr:DataSomeValuesFrom(_:r, ?property, ?filler)
            } .
            ax:SubDataHasValue[ owl:Class ?sub, owl:DatatypeProperty ?property, rdfs:Literal ?value ] :: {
                ax:SubClassOf(?sub, _:r),
                rstr:DataHasValue(_:r, ?property, ?value)
            } .
            ax:EquivObjectSomeValuesFrom[ owl:Class ?class, owl:ObjectProperty ?property, owl:Class ?filler ] :: {
                ax:EquivalentClass(?class, _:r),
                rstr:ObjectSomeValuesFrom(_:r, ?property, ?filler)
            } .
            ax:EquivObjectAllValuesFrom[ owl:Class ?class, owl:ObjectProperty ?property, owl:Class ?filler ] :: {
                ax:EquivalentClass(?class, _:r),
                rstr:ObjectAllValuesFrom(_:r, ?property, ?filler)
            } .
            ax:EquivObjectHasValue[ owl:Class ?class, owl:ObjectProperty ?property, owl:NamedIndividual ?value ] :: {
                ax:EquivalentClass(?class, _:r),
                rstr:ObjectHasValue(_:r, ?property, ?value)
            } .
            ax:EquivObjectIntersectionOf[ owl:Class ?class, NEList<ottr:IRI> ?operands ] :: {
                ax:EquivalentClass(?class, _:i),
                rstr:ObjectIntersectionOf(_:i, ?operands)
            } .
            ax:SubPropertyOf[ ottr:IRI ?sub, ottr:IRI ?super ] :: {
                ottr:Triple(?sub, rdfs:subPropertyOf, ?super)
            } .
            ax:SubObjectPropertyOf[ owl:ObjectProperty ?sub, owl:ObjectProperty ?super ] :: {
                ax:SubPropertyOf(?sub, ?super),
                o-rdf:Type(?sub, owl:ObjectProperty),
                o-rdf:Type(?super, owl:ObjectProperty)
            } .
            ax:SubDataPropertyOf[ owl:DatatypeProperty ?sub, owl:DatatypeProperty ?super ] :: {
                ax:SubPropertyOf(?sub, ?super),
                o-rdf:Type(?sub, owl:DatatypeProperty),
                o-rdf:Type(?super, owl:DatatypeProperty)
            } .
            ax:SubObjectPropertyOfChain[ owl:ObjectProperty ?super, NEList<ottr:IRI> ?chain ] :: {
                ottr:Triple(?super, owl:propertyChainAxiom, ?chain),
                o-rdf:Type(?super, owl:ObjectProperty)
            } .
            ax:HasKey[ owl:Class ?class, NEList<ottr:IRI> ?properties ] :: {
                ottr:Triple(?class, owl:hasKey, ?properties),
                o-rdf:Type(?class, owl:Class)
            } .
            """;

    private static final Map<String, OttrModel.Template> TEMPLATES = load();

    private OttrStandardLibrary() {
    }

    private static Map<String, OttrModel.Template> load() {
        List<TemplateDiagnostic> diags = new ArrayList<>();
        OttrModel.Program program = StOttrParser.parse(SOURCE, Map.of(), diags);
        if (!diags.isEmpty()) {
            throw new IllegalStateException("Invalid bundled OTTR standard library: " + diags);
        }
        return Collections.unmodifiableMap(new LinkedHashMap<>(program.templates()));
    }

    public static Map<String, OttrModel.Template> templates() {
        return TEMPLATES;
    }

    public static Set<String> nonOverridableIris() {
        return NON_OVERRIDABLE;
    }

    public static Map<String, String> standardPrefixes() {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("ottr", OTTR_NS);
        p.put("o-rdf", O_RDF_NS);
        p.put("o-rdfs", O_RDFS_NS);
        p.put("ax", O_OWL_AX_NS);
        p.put("rstr", O_OWL_RE_NS);
        p.put("o-owl-dec", O_OWL_DEC_NS);
        return Collections.unmodifiableMap(p);
    }
}
