package io.github.hakjuoh.protege_mcp.core.qc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.reasoner.structural.StructuralReasonerFactory;

class ModelingQualitySmellsTest {

    @Test
    void detectsAllEightCanonicalModelingSmellsWhenOptedIn() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        String ns = "http://example.org/smell#";
        OWLOntology ont = mgr.createOntology(IRI.create("http://example.org/smell"));

        OWLClass a = df.getOWLClass(IRI.create(ns + "A"));
        OWLClass b = df.getOWLClass(IRI.create(ns + "B"));
        OWLClass c = df.getOWLClass(IRI.create(ns + "C"));
        OWLClass part = df.getOWLClass(IRI.create(ns + "WidgetPart"));
        OWLClass dup1 = df.getOWLClass(IRI.create(ns + "DataQualityAssessment"));
        OWLClass dup2 = df.getOWLClass(IRI.create(ns + "DataQualityAssesment"));
        OWLObjectProperty pUpper = df.getOWLObjectProperty(IRI.create(ns + "upperRel"));
        OWLObjectProperty pChild = df.getOWLObjectProperty(IRI.create(ns + "childRel"));
        OWLObjectProperty pTop = df.getOWLObjectProperty(IRI.create(ns + "topRel"));
        OWLAnnotationProperty iofDef = df.getOWLAnnotationProperty(IRI.create(
                "https://spec.industrialontologies.org/ontology/core/meta/AnnotationVocabulary/naturalLanguageDefinition"));
        OWLAnnotationProperty dcDesc = df.getOWLAnnotationProperty(IRI.create(
                "http://purl.org/dc/terms/description"));

        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(part));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(dup1));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(dup2));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(a, b));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(b, c));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(a, c)); // redundant_subclass_axiom

        // Sibling pattern asymmetry + missing sibling disjointness
        OWLClass parent = df.getOWLClass(IRI.create(ns + "Process"));
        OWLClass s1 = df.getOWLClass(IRI.create(ns + "S1"));
        OWLClass s2 = df.getOWLClass(IRI.create(ns + "S2"));
        OWLClass s3 = df.getOWLClass(IRI.create(ns + "S3"));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(s1, parent));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(s2, parent));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(s3, parent));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(s1, df.getOWLObjectSomeValuesFrom(pChild, part)));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(s2, df.getOWLObjectSomeValuesFrom(pChild, part)));
        mgr.addAxiom(ont, df.getOWLDisjointClassesAxiom(s1, s2)); // s3 missing

        // Top property attachment
        mgr.addAxiom(ont, df.getOWLSubObjectPropertyOfAxiom(pChild, pUpper));
        mgr.addAxiom(ont, df.getOWLSubObjectPropertyOfAxiom(pTop, df.getOWLTopObjectProperty()));

        // Inconsistent annotation properties & language tags & near duplicate + unformalized mention
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), part.getIRI(), df.getOWLLiteral("widget part", "en")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), dup1.getIRI(), df.getOWLLiteral("data quality assessment", "en")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), dup2.getIRI(), df.getOWLLiteral("data quality assesment")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                iofDef, dup1.getIRI(), df.getOWLLiteral("assessment of a widget part", "en")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                iofDef, s1.getIRI(), df.getOWLLiteral("process one", "en")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                dcDesc, dup2.getIRI(), df.getOWLLiteral("alternate description", "en")));

        assertEquals(List.of(), ModelingQualitySmells.run(ont, false, Set.of(), 25));

        OWLReasoner reasoner = new StructuralReasonerFactory().createReasoner(ont);
        try {
            List<Map<String, Object>> smells = ModelingQualitySmells.run(
                    ont, false, ModelingQualitySmells.SMELL_IDS, 25, reasoner);
            Set<String> foundIds = smells.stream()
                    .map(m -> String.valueOf(m.get("id")))
                    .collect(Collectors.toSet());
            assertTrue(foundIds.contains("redundant_subclass_axiom"));
            assertTrue(foundIds.contains("inconsistent_annotation_property"));
            assertTrue(foundIds.contains("inconsistent_language_tags"));
            assertTrue(foundIds.contains("sibling_pattern_asymmetry"));
            assertTrue(foundIds.contains("missing_sibling_disjointness"));
            assertTrue(foundIds.contains("top_property_attachment"));
            assertTrue(foundIds.contains("near_duplicate_concepts"));
            assertTrue(foundIds.contains("unformalized_definition_mention"));
        } finally {
            reasoner.dispose();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void detectsAllElevenNewUniversalSmellsAndRespectsFalsePositiveGuards() throws Exception {
        assertEquals(28, ModelingQualitySmells.SMELL_IDS.size());

        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        String ns = "http://example.org/u#";
        OWLOntology imp = mgr.createOntology(IRI.create("http://example.org/imp"));
        OWLClass impCls = df.getOWLClass(IRI.create("http://example.org/imp#UpstreamTerm"));
        mgr.addAxiom(imp, df.getOWLDeclarationAxiom(impCls));
        mgr.addAxiom(imp, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), impCls.getIRI(), df.getOWLLiteral("shared term", "en")));

        OWLOntology ont = mgr.createOntology(IRI.create("http://example.org/u"));
        mgr.applyChange(new org.semanticweb.owlapi.model.AddImport(
                ont, df.getOWLImportsDeclaration(IRI.create("http://example.org/imp"))));

        OWLClass agent = df.getOWLClass(IRI.create(ns + "Agent"));
        OWLClass person = df.getOWLClass(IRI.create(ns + "Person"));
        OWLClass org = df.getOWLClass(IRI.create(ns + "Organization"));
        OWLClass part = df.getOWLClass(IRI.create(ns + "Part"));
        OWLClass parent = df.getOWLClass(IRI.create(ns + "Parent"));
        OWLClass child = df.getOWLClass(IRI.create(ns + "Child"));
        OWLClass dupA = df.getOWLClass(IRI.create(ns + "DupA"));
        OWLClass dupB = df.getOWLClass(IRI.create(ns + "DupB"));
        OWLClass punned = df.getOWLClass(IRI.create(ns + "Punned"));
        OWLClass unionParent = df.getOWLClass(IRI.create(ns + "UnionParent"));
        OWLClass unionLeft = df.getOWLClass(IRI.create(ns + "UnionLeft"));
        OWLClass unionRight = df.getOWLClass(IRI.create(ns + "UnionRight"));

        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(person, agent));
        // DisjointUnion (must NOT trigger missing_sibling_disjointness)
        mgr.addAxiom(ont, df.getOWLDisjointUnionAxiom(unionParent, Set.of(unionLeft, unionRight)));

        // Punning
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(punned));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(df.getOWLNamedIndividual(punned.getIRI())));

        // Inverse asymmetry + multiple domain/range + symmetric mismatch + subproperty mismatch
        OWLObjectProperty p = df.getOWLObjectProperty(IRI.create(ns + "hasPart"));
        OWLObjectProperty q = df.getOWLObjectProperty(IRI.create(ns + "partOf"));
        OWLObjectProperty sym = df.getOWLObjectProperty(IRI.create(ns + "connectedTo"));
        OWLObjectProperty superRel = df.getOWLObjectProperty(IRI.create(ns + "superRel"));
        OWLObjectProperty subRel = df.getOWLObjectProperty(IRI.create(ns + "subRel"));

        mgr.addAxiom(ont, df.getOWLInverseObjectPropertiesAxiom(p, q));
        mgr.addAxiom(ont, df.getOWLObjectPropertyDomainAxiom(p, person));
        mgr.addAxiom(ont, df.getOWLObjectPropertyDomainAxiom(p, org)); // multiple_domain_or_range
        mgr.addAxiom(ont, df.getOWLObjectPropertyRangeAxiom(p, part));
        mgr.addAxiom(ont, df.getOWLObjectPropertyDomainAxiom(q, part));
        // q omits range -> asymmetric_inverse_property

        mgr.addAxiom(ont, df.getOWLSymmetricObjectPropertyAxiom(sym));
        mgr.addAxiom(ont, df.getOWLObjectPropertyDomainAxiom(sym, person));
        mgr.addAxiom(ont, df.getOWLObjectPropertyRangeAxiom(sym, org)); // symmetric_property_domain_range_mismatch

        mgr.addAxiom(ont, df.getOWLSubObjectPropertyOfAxiom(subRel, superRel));
        mgr.addAxiom(ont, df.getOWLObjectPropertyDomainAxiom(superRel, person));
        mgr.addAxiom(ont, df.getOWLObjectPropertyDomainAxiom(subRel, agent)); // subproperty_domain_range_mismatch

        // Redundant restriction + cardinality >= 1 vs min 0 guard
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(parent, df.getOWLObjectSomeValuesFrom(p, part)));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(child, parent));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(child, df.getOWLObjectSomeValuesFrom(p, part)));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(child, df.getOWLObjectMinCardinality(2, p, part)));

        OWLClass minZeroOnly = df.getOWLClass(IRI.create(ns + "MinZeroOnly"));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(minZeroOnly, df.getOWLObjectSomeValuesFrom(p, part)));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(minZeroOnly, df.getOWLObjectMinCardinality(0, p, part)));

        // Duplicate definition, multiple definitions, circular definition, whitespace, imported label collision
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(dupA));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(dupB));
        OWLAnnotationProperty skosDef = df.getOWLAnnotationProperty(IRI.create(EntityVocabulary.SKOS_DEFINITION));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), dupA.getIRI(), df.getOWLLiteral("  Shared Term  ", "en")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), dupA.getIRI(), df.getOWLLiteral("Shared Term", "en-gb"))); // valid multilingualism
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), dupB.getIRI(), df.getOWLLiteral("Dup B", "en")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                skosDef, dupA.getIRI(), df.getOWLLiteral("A Shared Term is a kind of Shared Term.", "en")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                skosDef, dupA.getIRI(), df.getOWLLiteral("Second same-language definition.", "en")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                skosDef, dupB.getIRI(), df.getOWLLiteral("A Shared Term is a kind of Shared Term.", "en")));

        // Valid genus-differentia / elucidation opening must NOT trigger circular_definition
        OWLClass continuant = df.getOWLClass(IRI.create(ns + "Continuant"));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(continuant));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), continuant.getIRI(), df.getOWLLiteral("Continuant", "en")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                skosDef, continuant.getIRI(), df.getOWLLiteral("A Continuant is an entity that persists through time.", "en")));

        // Partially formalized class: has >=1 restriction on p/part, yet definition also mentions Organization
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), org.getIRI(), df.getOWLLiteral("Organization", "en")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                skosDef, child.getIRI(), df.getOWLLiteral("A child maintained by an Organization.", "en")));

        List<Map<String, Object>> smells = ModelingQualitySmells.run(
                ont, false, ModelingQualitySmells.SMELL_IDS, 25);
        Set<String> ids = smells.stream().map(m -> String.valueOf(m.get("id"))).collect(Collectors.toSet());

        assertTrue(ids.contains("asymmetric_inverse_property"));
        assertTrue(ids.contains("redundant_restriction_or_equivalence"));
        assertTrue(ids.contains("duplicate_definition"));
        assertTrue(ids.contains("multiple_definitions"));
        assertTrue(ids.contains("imported_label_collision"));
        assertTrue(ids.contains("annotation_whitespace"));
        assertTrue(ids.contains("circular_definition"));
        assertTrue(ids.contains("subproperty_domain_range_mismatch"));
        assertTrue(ids.contains("multiple_domain_or_range"));
        assertTrue(ids.contains("symmetric_property_domain_range_mismatch"));
        assertTrue(ids.contains("punning_usage"));
        assertTrue(ids.contains("unformalized_definition_mention"));
        // Standalone/root properties in this ontology must NOT trigger top_property_attachment
        assertTrue(!ids.contains("top_property_attachment"));
        // DisjointUnion must NOT trigger missing_sibling_disjointness
        assertTrue(!ids.contains("missing_sibling_disjointness"));
        // Multilingual @en + @en-gb on dupA must NOT trigger inconsistent_language_tags
        assertTrue(!ids.contains("inconsistent_language_tags"));

        Map<String, Object> unformalized = smells.stream()
                .filter(m -> "unformalized_definition_mention".equals(m.get("id")))
                .findFirst().orElseThrow();
        List<Map<String, Object>> unExamples = (List<Map<String, Object>>) unformalized.get("examples");
        assertTrue(unExamples.stream().anyMatch(e -> "partially_formalized".equals(e.get("status"))));
        Map<String, Object> circ = smells.stream()
                .filter(m -> "circular_definition".equals(m.get("id")))
                .findFirst().orElseThrow();
        List<Map<String, Object>> circExamples = (List<Map<String, Object>>) circ.get("examples");
        assertTrue(circExamples.stream().noneMatch(e -> continuant.getIRI().toString().equals(e.get("entity"))));
    }

    @Test
    void circularDefinitionIgnoresBfoElucidationsAndDolceExamplesAndRestatements() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        String ns = "http://example.org/circ#";
        OWLOntology ont = mgr.createOntology(IRI.create(ns + "onto"));
        var skosDef = df.getOWLAnnotationProperty(IRI.create(EntityVocabulary.SKOS_DEFINITION));

        OWLClass disposition = df.getOWLClass(IRI.create(ns + "Disposition"));
        OWLClass region = df.getOWLClass(IRI.create(ns + "Region"));
        OWLClass interval = df.getOWLClass(IRI.create(ns + "TimeInterval"));
        OWLClass widget = df.getOWLClass(IRI.create(ns + "Widget"));
        for (OWLClass c : List.of(disposition, region, interval, widget)) {
            mgr.addAxiom(ont, df.getOWLDeclarationAxiom(c));
        }
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), disposition.getIRI(), df.getOWLLiteral("disposition", "en")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                skosDef, disposition.getIRI(),
                df.getOWLLiteral("(Elucidation) A disposition b is a realizable entity such that if b ceases to exist then its bearer is physically changed.", "en")));

        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), region.getIRI(), df.getOWLLiteral("Region", "en")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                skosDef, region.getIRI(),
                df.getOWLLiteral("A Region is an abstract entity (examples: the color red is a region in color space, the red of a rose is a (sub)region of the red region).", "en")));

        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), interval.getIRI(), df.getOWLLiteral("Time Interval", "en")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                skosDef, interval.getIRI(),
                df.getOWLLiteral("A Time Interval is a temporal region. A Time Interval can be atomic.", "en")));

        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), widget.getIRI(), df.getOWLLiteral("Widget", "en")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                skosDef, widget.getIRI(),
                df.getOWLLiteral("A Widget is a widget that is manufactured.", "en")));

        List<Map<String, Object>> smells = ModelingQualitySmells.run(
                ont, false, Set.of("circular_definition"), 25);
        assertEquals(1, smells.size());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> examples = (List<Map<String, Object>>) smells.get(0).get("examples");
        assertEquals(1, examples.size());
        assertEquals(widget.getIRI().toString(), examples.get(0).get("entity"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void detectsAllNineNewUniversalSmellsWithLowFalsePositiveGuardsAndWarnSeverity() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        String ns = "https://example.org/u9#";

        OWLOntology usedImp = mgr.createOntology(IRI.create("https://example.org/used-imp"));
        OWLClass usedImpCls = df.getOWLClass(IRI.create("https://example.org/used-imp#Parent"));
        mgr.addAxiom(usedImp, df.getOWLDeclarationAxiom(usedImpCls));

        OWLOntology unusedImp = mgr.createOntology(IRI.create("https://example.org/unused-imp"));
        OWLClass unusedImpCls = df.getOWLClass(IRI.create("https://example.org/unused-imp#Orphan"));
        mgr.addAxiom(unusedImp, df.getOWLDeclarationAxiom(unusedImpCls));

        OWLOntology ont = mgr.createOntology(IRI.create("https://example.org/u9"));
        mgr.applyChange(new org.semanticweb.owlapi.model.AddImport(
                ont, df.getOWLImportsDeclaration(usedImp.getOntologyID().getOntologyIRI().get())));
        mgr.applyChange(new org.semanticweb.owlapi.model.AddImport(
                ont, df.getOWLImportsDeclaration(unusedImp.getOntologyID().getOntologyIRI().get())));

        // 1. skos_label_disjointness (S13)
        OWLAnnotationProperty skosPref = df.getOWLAnnotationProperty(IRI.create(EntityVocabulary.SKOS_PREF_LABEL));
        OWLAnnotationProperty skosAlt = df.getOWLAnnotationProperty(IRI.create(EntityVocabulary.SKOS_ALT_LABEL));
        OWLAnnotationProperty skosDef = df.getOWLAnnotationProperty(IRI.create(EntityVocabulary.SKOS_DEFINITION));
        OWLAnnotationProperty replacedBy = df.getOWLAnnotationProperty(IRI.create(EntityVocabulary.DCTERMS_IS_REPLACED_BY));

        OWLClass s13Bad = df.getOWLClass(IRI.create(ns + "S13Bad"));
        OWLClass s13Ok = df.getOWLClass(IRI.create(ns + "S13Ok"));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(s13Bad));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(s13Ok));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(skosPref, s13Bad.getIRI(), df.getOWLLiteral("Pump", "en")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(skosAlt, s13Bad.getIRI(), df.getOWLLiteral("Pump", "en")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(skosPref, s13Ok.getIRI(), df.getOWLLiteral("Valve", "en")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(skosAlt, s13Ok.getIRI(), df.getOWLLiteral("Valve", "de")));

        // 2. universal_without_existential
        OWLObjectProperty hasPart = df.getOWLObjectProperty(IRI.create(ns + "hasPart"));
        OWLObjectProperty hasDirectPart = df.getOWLObjectProperty(IRI.create(ns + "hasDirectPart"));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(hasPart));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(hasDirectPart));
        mgr.addAxiom(ont, df.getOWLSubObjectPropertyOfAxiom(hasDirectPart, hasPart));

        OWLClass defBad = df.getOWLClass(IRI.create(ns + "OnlyBad"));
        OWLClass defOkSubProp = df.getOWLClass(IRI.create(ns + "OnlyOkSubProp"));
        OWLClass subLocalRangeOk = df.getOWLClass(IRI.create(ns + "SubLocalRangeOk"));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(defBad));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(defOkSubProp));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(subLocalRangeOk));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(defBad, usedImpCls));
        mgr.addAxiom(ont, df.getOWLEquivalentClassesAxiom(defBad,
                df.getOWLObjectIntersectionOf(usedImpCls, df.getOWLObjectAllValuesFrom(hasPart, s13Ok))));
        mgr.addAxiom(ont, df.getOWLEquivalentClassesAxiom(defOkSubProp,
                df.getOWLObjectIntersectionOf(
                        df.getOWLObjectSomeValuesFrom(hasDirectPart, s13Ok),
                        df.getOWLObjectAllValuesFrom(hasPart, s13Ok))));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(subLocalRangeOk, df.getOWLObjectAllValuesFrom(hasPart, s13Ok)));

        // 3. property_characteristic_conflict (+ guard: Symmetric + Irreflexive is valid)
        OWLObjectProperty conflictProp = df.getOWLObjectProperty(IRI.create(ns + "conflictProp"));
        OWLObjectProperty siblingProp = df.getOWLObjectProperty(IRI.create(ns + "siblingProp"));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(conflictProp));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(siblingProp));
        mgr.addAxiom(ont, df.getOWLInverseObjectPropertiesAxiom(conflictProp, conflictProp));
        mgr.addAxiom(ont, df.getOWLTransitiveObjectPropertyAxiom(conflictProp));
        mgr.addAxiom(ont, df.getOWLFunctionalObjectPropertyAxiom(conflictProp));
        mgr.addAxiom(ont, df.getOWLSymmetricObjectPropertyAxiom(siblingProp));
        mgr.addAxiom(ont, df.getOWLIrreflexiveObjectPropertyAxiom(siblingProp));

        // 4. placeholder_definition & 5. dangling_replacement
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(skosDef, defBad.getIRI(), df.getOWLLiteral("TODO", "en")));
        OWLClass oldTerm = df.getOWLClass(IRI.create(ns + "OldTerm"));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(oldTerm));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                replacedBy, oldTerm.getIRI(), IRI.create(ns + "DoesNotExist")));

        // 6. vacuous_axiom (+ guard: min 0 is NOT vacuous)
        OWLObjectProperty vacuousProp = df.getOWLObjectProperty(IRI.create(ns + "vacuousProp"));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(vacuousProp));
        mgr.addAxiom(ont, df.getOWLObjectPropertyDomainAxiom(vacuousProp, df.getOWLThing()));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(s13Ok, df.getOWLObjectMinCardinality(0, hasPart, s13Ok)));

        // 7. unused_property (vacuousProp has only domain owl:Thing -> unused; siblingProp has characteristics only -> unused;
        //    hasDirectPart is in SubObjectPropertyOf -> used)
        // 8. unused_import (unusedImp is never referenced; usedImp is referenced)
        // 9. missing_ontology_metadata (version_iri, title, description, license all missing)

        List<Map<String, Object>> smells = ModelingQualitySmells.run(
                ont, false, ModelingQualitySmells.SMELL_IDS, 25);
        Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
        for (Map<String, Object> row : smells) {
            assertFalse("warning".equals(row.get("severity")), "Smells must use 'warn', not 'warning'");
            byId.put(String.valueOf(row.get("id")), row);
        }

        assertEquals(1, byId.get("skos_label_disjointness").get("count"));
        List<Map<String, Object>> uwe = (List<Map<String, Object>>) byId.get("universal_without_existential").get("examples");
        assertEquals(1, uwe.size());
        assertEquals(defBad.getIRI().toString(), uwe.get(0).get("class"));

        List<Map<String, Object>> pcc = (List<Map<String, Object>>) byId.get("property_characteristic_conflict").get("examples");
        assertTrue(pcc.stream().allMatch(e -> conflictProp.getIRI().toString().equals(e.get("property"))));
        assertTrue(pcc.size() >= 2);

        assertEquals(1, byId.get("placeholder_definition").get("count"));
        assertEquals(1, byId.get("dangling_replacement").get("count"));
        assertEquals(1, byId.get("vacuous_axiom").get("count"));

        List<Map<String, Object>> unusedProps = (List<Map<String, Object>>) byId.get("unused_property").get("examples");
        Set<String> unusedPropIris = unusedProps.stream().map(e -> String.valueOf(e.get("property"))).collect(Collectors.toSet());
        assertTrue(unusedPropIris.contains(vacuousProp.getIRI().toString()));
        assertFalse(unusedPropIris.contains(hasDirectPart.getIRI().toString()));

        List<Map<String, Object>> unusedImports = (List<Map<String, Object>>) byId.get("unused_import").get("examples");
        assertEquals(1, unusedImports.size());
        assertEquals("https://example.org/unused-imp", unusedImports.get(0).get("imported_iri"));

        assertEquals(4, byId.get("missing_ontology_metadata").get("count"));

        // Umbrella 0-logical-axiom ontology must not trigger unused_import
        OWLOntology umbrella = mgr.createOntology(IRI.create("https://example.org/umbrella"));
        mgr.applyChange(new org.semanticweb.owlapi.model.AddImport(
                umbrella, df.getOWLImportsDeclaration(unusedImp.getOntologyID().getOntologyIRI().get())));
        assertTrue(ModelingQualitySmells.run(umbrella, false, Set.of("unused_import"), 25).isEmpty());
    }

    @Test
    @SuppressWarnings("unchecked")
    void crossEcosystemHardeningGuardsSuppressFalsePositivesAcrossBfoIofDolceEmmoAllotrope() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        String impNs = "https://example.org/upstream#";
        OWLOntology imp = mgr.createOntology(IRI.create("https://example.org/upstream"));
        OWLAnnotationProperty skosDef = df.getOWLAnnotationProperty(IRI.create(EntityVocabulary.SKOS_DEFINITION));
        OWLAnnotationProperty semiFormal = df.getOWLAnnotationProperty(
                IRI.create("https://example.org/av/semiFormalNaturalLanguageDefinition"));
        OWLAnnotationProperty folDef = df.getOWLAnnotationProperty(
                IRI.create("https://example.org/av/firstOrderLogicDefinition"));
        OWLAnnotationProperty dcDesc = df.getOWLAnnotationProperty(IRI.create(EntityVocabulary.DCTERMS_DESCRIPTION));

        // Imported classes that should NOT be audited when includeImports=false
        OWLClass impProc = df.getOWLClass(IRI.create(impNs + "ComputingProcess"));
        OWLClass impIce = df.getOWLClass(IRI.create(impNs + "InformationContentEntity"));
        OWLClass impDirIce = df.getOWLClass(IRI.create(impNs + "DirectiveInformationContentEntity"));
        for (OWLClass c : List.of(impProc, impIce, impDirIce)) {
            mgr.addAxiom(imp, df.getOWLDeclarationAxiom(c));
        }
        mgr.addAxiom(imp, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), impProc.getIRI(), df.getOWLLiteral("computing process", "en")));
        mgr.addAxiom(imp, df.getOWLAnnotationAssertionAxiom(
                skosDef, impProc.getIRI(),
                df.getOWLLiteral("A computing process is a planned process.", "en")));
        mgr.addAxiom(imp, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), impIce.getIRI(), df.getOWLLiteral("information content entity", "en")));
        mgr.addAxiom(imp, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), impDirIce.getIRI(), df.getOWLLiteral("directive information content entity", "en")));

        OWLOntology ont = mgr.createOntology(IRI.create("https://example.org/local/"));
        mgr.applyChange(new org.semanticweb.owlapi.model.AddImport(
                ont, df.getOWLImportsDeclaration(imp.getOntologyID().getOntologyIRI().get())));
        // Local stub declaration of impProc
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(impProc));

        // 1. Formal/semi-formal definitions and BFO 2.0 '= Def.' / 'if' / DOLCE '(' must NOT trigger circular_definition
        OWLClass pipeline = df.getOWLClass(IRI.create("https://example.org/local/DataPipeline"));
        OWLClass fiatPart = df.getOWLClass(IRI.create("https://example.org/local/FiatObjectPart"));
        OWLClass atom = df.getOWLClass(IRI.create("https://example.org/local/Atom"));
        for (OWLClass c : List.of(pipeline, fiatPart, atom)) {
            mgr.addAxiom(ont, df.getOWLDeclarationAxiom(c));
        }
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), pipeline.getIRI(), df.getOWLLiteral("data pipeline", "en")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                semiFormal, pipeline.getIRI(),
                df.getOWLLiteral("every instance of 'data pipeline' is defined as exactly a process", "en")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                folDef, pipeline.getIRI(),
                df.getOWLLiteral("DataPipeline(x) <-> Process(x)", "en")));

        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), fiatPart.getIRI(), df.getOWLLiteral("fiat object part", "en")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                skosDef, fiatPart.getIRI(),
                df.getOWLLiteral("b is a fiat object part = Def. b is a material entity.", "en")));

        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), atom.getIRI(), df.getOWLLiteral("Atom", "en")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                skosDef, atom.getIRI(),
                df.getOWLLiteral("Atom (atomic Abstract or Perdurant)", "en")));

        // 2. near_duplicate_concepts guards:
        //    (a) opaque IDs (AFC_0000021 vs AFC_0000050),
        //    (b) disjoint opposites (material entity vs immaterial entity),
        //    (c) polarity/role pairs (Agentive Physical Object vs Non-Agentive Physical Object, Assigned vs Assigner),
        //    (d) ancestor-descendant,
        //    (e) property-linked twin classes (EncodedAlgorithm -prescribedBy-> Algorithm).
        OWLClass afc1 = df.getOWLClass(IRI.create("https://example.org/local/AFC_0000021"));
        OWLClass afc2 = df.getOWLClass(IRI.create("https://example.org/local/AFC_0000050"));
        OWLClass mat = df.getOWLClass(IRI.create("https://example.org/local/MaterialEntity"));
        OWLClass immat = df.getOWLClass(IRI.create("https://example.org/local/ImmaterialEntity"));
        OWLClass agObj = df.getOWLClass(IRI.create("https://example.org/local/AgentivePhysicalObject"));
        OWLClass nonAgObj = df.getOWLClass(IRI.create("https://example.org/local/NonAgentivePhysicalObject"));
        OWLClass assigned = df.getOWLClass(IRI.create("https://example.org/local/Assigned"));
        OWLClass assigner = df.getOWLClass(IRI.create("https://example.org/local/Assigner"));
        OWLClass algo = df.getOWLClass(IRI.create("https://example.org/local/DataCleaningAlgorithm"));
        OWLClass encAlgo = df.getOWLClass(IRI.create("https://example.org/local/EncodedDataCleaningAlgorithm"));
        OWLObjectProperty prescribedBy = df.getOWLObjectProperty(IRI.create("https://example.org/local/prescribedBy"));
        for (OWLClass c : List.of(afc1, afc2, mat, immat, agObj, nonAgObj, assigned, assigner, algo, encAlgo)) {
            mgr.addAxiom(ont, df.getOWLDeclarationAxiom(c));
        }
        mgr.addAxiom(ont, df.getOWLDisjointClassesAxiom(mat, immat));
        mgr.addAxiom(ont, df.getOWLDisjointClassesAxiom(agObj, nonAgObj));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(fiatPart, mat));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(df.getRDFSLabel(), mat.getIRI(), df.getOWLLiteral("material entity", "en")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(df.getRDFSLabel(), immat.getIRI(), df.getOWLLiteral("immaterial entity", "en")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(df.getRDFSLabel(), agObj.getIRI(), df.getOWLLiteral("Agentive Physical Object", "en")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(df.getRDFSLabel(), nonAgObj.getIRI(), df.getOWLLiteral("Non-Agentive Physical Object", "en")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(df.getRDFSLabel(), assigned.getIRI(), df.getOWLLiteral("Assigned", "en")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(df.getRDFSLabel(), assigner.getIRI(), df.getOWLLiteral("Assigner", "en")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(skosDef, assigned.getIRI(), df.getOWLLiteral("An item allocated by an agent.", "en")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(skosDef, assigner.getIRI(), df.getOWLLiteral("An agent that allocates an item.", "en")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(df.getRDFSLabel(), algo.getIRI(), df.getOWLLiteral("data cleaning algorithm", "en")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(df.getRDFSLabel(), encAlgo.getIRI(), df.getOWLLiteral("encoded data cleaning algorithm", "en")));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(encAlgo, df.getOWLObjectSomeValuesFrom(prescribedBy, algo)));

        // 3. Individual with dcterms:description must NOT pollute TBox inconsistent_annotation_property
        var licInd = df.getOWLNamedIndividual(IRI.create("https://example.org/local/cc-by-4"));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(licInd));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                dcDesc, licInd.getIRI(), df.getOWLLiteral("Creative Commons License", "en")));

        List<Map<String, Object>> smells = ModelingQualitySmells.run(
                ont, false, Set.of(
                        "circular_definition",
                        "near_duplicate_concepts",
                        "unformalized_definition_mention",
                        "inconsistent_annotation_property"),
                25, null, new EntityVocabulary.PolicyHints(
                        Set.of(EntityVocabulary.RDFS_LABEL),
                        Set.of(skosDef.getIRI().toString(), semiFormal.getIRI().toString(), folDef.getIRI().toString()),
                        List.of("en")));
        // Only Assigned vs Assigner (no OWL DisjointClasses) should surface as an LLM-review candidate
        assertEquals(1, smells.size(), () -> "Expected only near_duplicate_concepts review candidate, got: " + smells);
        Map<String, Object> ndc = smells.get(0);
        assertEquals("near_duplicate_concepts", ndc.get("id"));
        assertEquals(Boolean.TRUE, ndc.get("review_required"));
        assertFalse(ndc.containsKey("review_guidance"));
        List<Map<String, Object>> ndcExamples = (List<Map<String, Object>>) ndc.get("examples");
        assertEquals(1, ndcExamples.size());
        assertTrue(ndcExamples.get(0).containsKey("definitions"));
        assertTrue(ndcExamples.get(0).containsKey("parents"));
        assertTrue(ndcExamples.get(0).containsKey("structural_relations"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void semanticReviewSmellsIncludeReviewGuidanceAndStructuredContext() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        String ns = "https://example.org/rev#";
        OWLOntology ont = mgr.createOntology(IRI.create("https://example.org/rev"));
        OWLAnnotationProperty skosDef = df.getOWLAnnotationProperty(IRI.create(EntityVocabulary.SKOS_DEFINITION));

        OWLClass parent = df.getOWLClass(IRI.create(ns + "Process"));
        OWLClass s1 = df.getOWLClass(IRI.create(ns + "Training"));
        OWLClass s2 = df.getOWLClass(IRI.create(ns + "Testing"));
        OWLClass s3 = df.getOWLClass(IRI.create(ns + "Outlier"));
        OWLClass target = df.getOWLClass(IRI.create(ns + "Dataset"));
        OWLObjectProperty uses = df.getOWLObjectProperty(IRI.create(ns + "uses"));
        for (OWLClass c : List.of(parent, s1, s2, s3, target)) {
            mgr.addAxiom(ont, df.getOWLDeclarationAxiom(c));
        }
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(df.getRDFSLabel(), parent.getIRI(), df.getOWLLiteral("process", "en")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(df.getRDFSLabel(), target.getIRI(), df.getOWLLiteral("dataset", "en")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(df.getRDFSLabel(), s3.getIRI(), df.getOWLLiteral("outlier", "en")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(df.getRDFSLabel(), uses.getIRI(), df.getOWLLiteral("uses", "en")));

        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(s1, parent));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(s2, parent));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(s3, parent));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(s1, df.getOWLObjectSomeValuesFrom(uses, target)));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(s2, df.getOWLObjectSomeValuesFrom(uses, target)));
        mgr.addAxiom(ont, df.getOWLDisjointClassesAxiom(s1, s2));

        // Circular + unformalized mention on s3
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                skosDef, s3.getIRI(), df.getOWLLiteral("An outlier that involves a dataset and an outlier.", "en")));

        List<Map<String, Object>> smells = ModelingQualitySmells.run(
                ont, false, Set.of(
                        "circular_definition",
                        "unformalized_definition_mention",
                        "sibling_pattern_asymmetry",
                        "missing_sibling_disjointness"),
                25);
        Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
        for (Map<String, Object> m : smells) {
            byId.put(String.valueOf(m.get("id")), m);
            assertEquals(Boolean.TRUE, m.get("review_required"));
            assertFalse(m.containsKey("review_guidance"));
        }
        Map<String, Object> circEx = ((List<Map<String, Object>>) byId.get("circular_definition").get("examples")).get(0);
        assertTrue(circEx.containsKey("property"));
        assertTrue(circEx.containsKey("parents"));
        assertTrue(circEx.containsKey("formal_axioms"));

        Map<String, Object> unfEx = ((List<Map<String, Object>>) byId.get("unformalized_definition_mention").get("examples")).get(0);
        assertTrue(unfEx.containsKey("label"));
        assertTrue(unfEx.containsKey("existing_logical_axioms"));
        assertTrue(unfEx.containsKey("mentioned_entities"));

        Map<String, Object> sibEx = ((List<Map<String, Object>>) byId.get("sibling_pattern_asymmetry").get("examples")).get(0);
        assertTrue(sibEx.containsKey("parent_label"));
        assertTrue(sibEx.containsKey("outlier_label"));
        assertTrue(sibEx.containsKey("missing_property_label"));
        assertTrue(sibEx.containsKey("outlier_definition"));
        assertTrue(sibEx.containsKey("outlier_axioms"));

        Map<String, Object> djEx = ((List<Map<String, Object>>) byId.get("missing_sibling_disjointness").get("examples")).get(0);
        assertTrue(djEx.containsKey("parent_label"));
        assertTrue(djEx.containsKey("missing_disjoint_labels"));
    }
}
