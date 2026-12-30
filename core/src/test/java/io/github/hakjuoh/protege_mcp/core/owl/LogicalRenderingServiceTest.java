package io.github.hakjuoh.protege_mcp.core.owl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

class LogicalRenderingServiceTest {

    @Test
    void rendersSubClassOfWithExistentialRestrictionToManchesterSemiFormalAndFol() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        String ns = "http://example.org/iof#";
        OWLOntology ont = mgr.createOntology(IRI.create("http://example.org/iof"));

        OWLClass machining = df.getOWLClass(IRI.create(ns + "MachiningProcess"));
        OWLClass process = df.getOWLClass(IRI.create(ns + "PlannedProcess"));
        OWLClass tool = df.getOWLClass(IRI.create(ns + "CuttingTool"));
        OWLObjectProperty uses = df.getOWLObjectProperty(IRI.create(ns + "uses"));

        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(machining,
                df.getOWLObjectIntersectionOf(process, df.getOWLObjectSomeValuesFrom(uses, tool))));

        List<Map<String, Object>> rendered = LogicalRenderingService.renderForEntity(
                machining, ont.getImportsClosure(), ont.getImportsClosure(), 10);
        assertEquals(1, rendered.size());
        Map<String, Object> entry = rendered.get(0);
        assertNotNull(entry.get("manchester"));
        String semiFormal = String.valueOf(entry.get("semi_formal"));
        String fol = String.valueOf(entry.get("fol"));
        assertTrue(semiFormal.contains("Every MachiningProcess is"), semiFormal);
        assertTrue(semiFormal.contains("uses some CuttingTool"), semiFormal);
        assertTrue(fol.startsWith("∀x (MachiningProcess(x) →"), fol);
        assertTrue(fol.contains("∃y (uses(x, y) ∧ CuttingTool(y))"), fol);
        assertEquals(List.of(), entry.get("unsupported_constructs"));
        assertNotNull(entry.get("referenced_entities"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void rendersFullOwl2DlConstructsWithoutUnsupportedAndSupportsDefinitionBodyStyle() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        String ns = "http://example.org/dl#";
        OWLOntology ont = mgr.createOntology(IRI.create("http://example.org/dl"));

        OWLClass clsA = df.getOWLClass(IRI.create(ns + "Component"));
        OWLClass clsB = df.getOWLClass(IRI.create(ns + "Part"));
        OWLClass clsC = df.getOWLClass(IRI.create(ns + "Whole"));
        OWLClass clsD = df.getOWLClass(IRI.create(ns + "LeftHalf"));
        OWLClass clsE = df.getOWLClass(IRI.create(ns + "RightHalf"));
        OWLObjectProperty hasPart = df.getOWLObjectProperty(IRI.create(ns + "hasPart"));
        OWLObjectProperty partOf = df.getOWLObjectProperty(IRI.create(ns + "partOf"));
        OWLDataProperty score = df.getOWLDataProperty(IRI.create(ns + "score"));
        OWLDataProperty code = df.getOWLDataProperty(IRI.create(ns + "code"));
        var ind1 = df.getOWLNamedIndividual(IRI.create(ns + "item1"));
        var ind2 = df.getOWLNamedIndividual(IRI.create(ns + "item2"));

        // 1. EquivalentClasses with inverseOf, min 0, max 2, HasSelf, OneOf, and boolean facet data range
        var scoreRange = df.getOWLDataIntersectionOf(
                df.getOWLDatatypeMinInclusiveRestriction(0),
                df.getOWLDatatypeMaxInclusiveRestriction(100));
        var defExpr = df.getOWLObjectIntersectionOf(
                df.getOWLObjectSomeValuesFrom(hasPart.getInverseProperty(), clsC),
                df.getOWLObjectMinCardinality(0, hasPart, clsB),
                df.getOWLObjectMaxCardinality(2, hasPart, clsB),
                df.getOWLObjectHasSelf(partOf),
                df.getOWLObjectOneOf(ind1, ind2),
                df.getOWLDataSomeValuesFrom(score, scoreRange));
        var eqAx = df.getOWLEquivalentClassesAxiom(clsA, defExpr);

        // 2. SubObjectPropertyOf with inverseOf, SubPropertyChainOf with inverseOf, DisjointUnion, HasKey
        var subInv = df.getOWLSubObjectPropertyOfAxiom(partOf, hasPart.getInverseProperty());
        var chainAx = df.getOWLSubPropertyChainOfAxiom(List.of(hasPart.getInverseProperty(), partOf), partOf);
        var duAx = df.getOWLDisjointUnionAxiom(clsC, Set.of(clsD, clsE));
        var keyAx = df.getOWLHasKeyAxiom(clsA, Set.of(code));

        // 3. Property hierarchy/eq/disjoint + ABox + GCI
        var subData = df.getOWLSubDataPropertyOfAxiom(score, code);
        var eqProp = df.getOWLEquivalentObjectPropertiesAxiom(partOf, hasPart);
        var djProp = df.getOWLDisjointObjectPropertiesAxiom(partOf, hasPart);
        var ca = df.getOWLClassAssertionAxiom(clsA, ind1);
        var opa = df.getOWLObjectPropertyAssertionAxiom(hasPart, ind1, ind2);
        var nopa = df.getOWLNegativeObjectPropertyAssertionAxiom(hasPart, ind2, ind1);
        var same = df.getOWLSameIndividualAxiom(ind1, ind2);
        var gci = df.getOWLSubClassOfAxiom(
                df.getOWLObjectIntersectionOf(clsB, df.getOWLDataHasValue(code, df.getOWLLiteral("X"))),
                clsC);

        for (var ax : List.of(eqAx, subInv, chainAx, duAx, keyAx, subData, eqProp, djProp, ca, opa, nopa, same, gci)) {
            mgr.addAxiom(ont, ax);
        }
        var closure = ont.getImportsClosure();

        for (var ax : List.of(eqAx, subInv, chainAx, duAx, keyAx, subData, eqProp, djProp, ca, opa, nopa, same, gci)) {
            Map<String, Object> r = LogicalRenderingService.renderAxiom(ax, closure);
            assertEquals(List.of(), r.get("unsupported_constructs"),
                    () -> "Unexpected unsupported on " + ax + ": " + r.get("unsupported_constructs"));
            assertNotNull(r.get("semi_formal"));
            assertNotNull(r.get("fol"));
            assertFalse(((List<?>) r.get("referenced_entities")).isEmpty());
        }

        Map<String, Object> eqDefBody = LogicalRenderingService.renderAxiom(
                eqAx, closure, LogicalRenderingService.FOL_STYLE_DEFINITION_BODY);
        String bodyFol = String.valueOf(eqDefBody.get("fol"));
        assertFalse(bodyFol.startsWith("∀x (Component(x) ↔"));
        assertTrue(bodyFol.contains("hasPart(y, x)"));
        assertTrue(bodyFol.contains("∃≥0 y"));
        assertTrue(bodyFol.contains("∃≤2 y"));
        assertTrue(bodyFol.contains("partOf(x, x)"));

        Map<String, Object> gciRendered = LogicalRenderingService.renderAxiom(gci, closure);
        assertEquals(true, gciRendered.get("is_gci"));
        assertFalse(gciRendered.containsKey("is_primitive"));

        // SWRLRule rendering (transitivity + SameAs)
        var vx = df.getSWRLVariable(IRI.create(ns + "x"));
        var vy = df.getSWRLVariable(IRI.create(ns + "y"));
        var vz = df.getSWRLVariable(IRI.create(ns + "z"));
        var swrlTrans = df.getSWRLRule(
                Set.of(df.getSWRLObjectPropertyAtom(hasPart, vx, vy),
                        df.getSWRLObjectPropertyAtom(hasPart, vy, vz)),
                Set.of(df.getSWRLObjectPropertyAtom(hasPart, vx, vz)));
        var swrlSame = df.getSWRLRule(
                Set.of(df.getSWRLObjectPropertyAtom(partOf, vx, vy)),
                Set.of(df.getSWRLSameIndividualAtom(vx, vy)));
        for (var rAx : List.of(swrlTrans, swrlSame)) {
            Map<String, Object> rendered = LogicalRenderingService.renderAxiom(rAx, closure);
            assertEquals(List.of(), rendered.get("unsupported_constructs"));
            assertNotNull(rendered.get("semi_formal"));
            assertNotNull(rendered.get("fol"));
        }
        assertTrue(String.valueOf(LogicalRenderingService.renderAxiom(swrlTrans, closure).get("fol"))
                .contains("→ hasPart(x, z)"));
        assertTrue(String.valueOf(LogicalRenderingService.renderAxiom(swrlSame, closure).get("fol"))
                .contains("x = y"));
    }

    @Test
    void rendersPairwiseDisjointnessForThreeOrMoreEntitiesAndDatatypeDefinitions() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        String ns = "http://example.org/disjoint#";
        OWLOntology ont = mgr.createOntology(IRI.create("http://example.org/disjoint"));

        OWLClass a = df.getOWLClass(IRI.create(ns + "A"));
        OWLClass b = df.getOWLClass(IRI.create(ns + "B"));
        OWLClass c = df.getOWLClass(IRI.create(ns + "C"));
        OWLObjectProperty p1 = df.getOWLObjectProperty(IRI.create(ns + "p1"));
        OWLObjectProperty p2 = df.getOWLObjectProperty(IRI.create(ns + "p2"));
        OWLObjectProperty p3 = df.getOWLObjectProperty(IRI.create(ns + "p3"));
        OWLDataProperty d1 = df.getOWLDataProperty(IRI.create(ns + "d1"));
        OWLDataProperty d2 = df.getOWLDataProperty(IRI.create(ns + "d2"));
        OWLDataProperty d3 = df.getOWLDataProperty(IRI.create(ns + "d3"));
        var adultAge = df.getOWLDatatype(IRI.create(ns + "AdultAge"));

        var dj2 = df.getOWLDisjointClassesAxiom(a, b);
        var dj3 = df.getOWLDisjointClassesAxiom(a, b, c);
        var djp3 = df.getOWLDisjointObjectPropertiesAxiom(p1, p2, p3);
        var djd3 = df.getOWLDisjointDataPropertiesAxiom(d1, d2, d3);
        var dtDef = df.getOWLDatatypeDefinitionAxiom(adultAge,
                df.getOWLDatatypeMinInclusiveRestriction(18));

        for (var ax : List.of(dj2, dj3, djp3, djd3, dtDef)) {
            mgr.addAxiom(ont, ax);
        }
        var closure = ont.getImportsClosure();

        // 2-class disjointness stays compact
        Map<String, Object> r2 = LogicalRenderingService.renderAxiom(dj2, closure);
        assertEquals("∀x ¬(A(x) ∧ B(x))", r2.get("fol"));
        assertEquals("No entity is simultaneously A and B.", r2.get("semi_formal"));

        // 3-class disjointness uses pairwise negation (not ¬(A ∧ B ∧ C))
        Map<String, Object> r3 = LogicalRenderingService.renderAxiom(dj3, closure);
        assertEquals("∀x (¬(A(x) ∧ B(x)) ∧ ¬(A(x) ∧ C(x)) ∧ ¬(B(x) ∧ C(x)))", r3.get("fol"));
        assertTrue(String.valueOf(r3.get("semi_formal")).contains("pairwise disjoint"));

        // 3-property disjointness uses pairwise negation for both object and data properties
        Map<String, Object> rp3 = LogicalRenderingService.renderAxiom(djp3, closure);
        assertEquals("∀x ∀y (¬(p1(x, y) ∧ p2(x, y)) ∧ ¬(p1(x, y) ∧ p3(x, y)) ∧ ¬(p2(x, y) ∧ p3(x, y)))",
                rp3.get("fol"));
        assertTrue(String.valueOf(rp3.get("semi_formal")).contains("pairwise disjoint"));

        Map<String, Object> rd3 = LogicalRenderingService.renderAxiom(djd3, closure);
        assertEquals("∀x ∀v (¬(d1(x, v) ∧ d2(x, v)) ∧ ¬(d1(x, v) ∧ d3(x, v)) ∧ ¬(d2(x, v) ∧ d3(x, v)))",
                rd3.get("fol"));
        assertTrue(String.valueOf(rd3.get("semi_formal")).contains("pairwise disjoint"));

        // DatatypeDefinition renders cleanly in both quantified and definition_body styles
        Map<String, Object> rdt = LogicalRenderingService.renderAxiom(dtDef, closure);
        assertEquals(List.of(), rdt.get("unsupported_constructs"));
        assertEquals("∀v (AdultAge(v) ↔ (integer(v) ∧ v ≥ 18))", rdt.get("fol"));
        assertTrue(String.valueOf(rdt.get("semi_formal")).contains("AdultAge is defined as"));

        Map<String, Object> rdtBody = LogicalRenderingService.renderAxiom(
                dtDef, closure, LogicalRenderingService.FOL_STYLE_DEFINITION_BODY);
        assertEquals("(integer(v) ∧ v ≥ 18)", rdtBody.get("fol"));
    }

    @Test
    void boundsLargeDisjointFolExpansionAndSanitizesSymbolicPredicates() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        String ns = "http://example.org/large#";
        OWLOntology ont = mgr.createOntology(IRI.create("http://example.org/large"));

        // 8-class DisjointClasses uses O(n) pairwise_disjoint(...) notation instead of 28-term O(n^2) expansion
        java.util.Set<OWLClass> eight = new java.util.LinkedHashSet<>();
        for (int i = 1; i <= 8; i++) {
            eight.add(df.getOWLClass(IRI.create(ns + "C" + i)));
        }
        var dj8 = df.getOWLDisjointClassesAxiom(eight);
        mgr.addAxiom(ont, dj8);

        // Symbolic operator labels (e.g. SUMO "<=", "!=") never collapse into identical "__"
        OWLObjectProperty leProp = df.getOWLObjectProperty(IRI.create(ns + "op_le"));
        OWLObjectProperty neqProp = df.getOWLObjectProperty(IRI.create(ns + "op_neq"));
        OWLClass entity = df.getOWLClass(IRI.create(ns + "Entity"));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), leProp.getIRI(), df.getOWLLiteral("<=")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), neqProp.getIRI(), df.getOWLLiteral("!=")));
        var domLe = df.getOWLObjectPropertyDomainAxiom(leProp, entity);
        var domNeq = df.getOWLObjectPropertyDomainAxiom(neqProp, entity);
        mgr.addAxiom(ont, domLe);
        mgr.addAxiom(ont, domNeq);

        var closure = ont.getImportsClosure();
        Map<String, Object> r8 = LogicalRenderingService.renderAxiom(dj8, closure);
        String fol8 = String.valueOf(r8.get("fol"));
        assertTrue(fol8.startsWith("∀x pairwise_disjoint("), fol8);
        assertTrue(fol8.contains("C1(x)") && fol8.contains("C8(x)"), fol8);

        String folLe = String.valueOf(LogicalRenderingService.renderAxiom(domLe, closure).get("fol"));
        String folNeq = String.valueOf(LogicalRenderingService.renderAxiom(domNeq, closure).get("fol"));
        assertEquals("∀x ∀y (le(x, y) → Entity(x))", folLe);
        assertEquals("∀x ∀y (neq(x, y) → Entity(x))", folNeq);
    }
}
