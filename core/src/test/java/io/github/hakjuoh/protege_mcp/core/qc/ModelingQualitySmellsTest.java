package io.github.hakjuoh.protege_mcp.core.qc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
}
