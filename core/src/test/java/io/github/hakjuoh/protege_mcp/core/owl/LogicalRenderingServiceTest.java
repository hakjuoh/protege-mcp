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
}
