package io.github.hakjuoh.protege_mcp.core.qc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

class GovernanceSummaryTest {

    @Test
    void normalizeEntityTypesHandlesCanonicalAliasesAndRejectsUnknown() {
        assertEquals(Set.of(), GovernanceSummary.normalizeEntityTypes(null));
        assertEquals(Set.of(), GovernanceSummary.normalizeEntityTypes(List.of()));
        assertEquals(
                Set.of("Class", "ObjectProperty", "DataProperty", "AnnotationProperty", "NamedIndividual"),
                GovernanceSummary.normalizeEntityTypes(List.of(
                        "class", "object_property", "DataProperty", "annotation-property", "individual")));
        assertThrows(IllegalArgumentException.class,
                () -> GovernanceSummary.normalizeEntityTypes(List.of("UnknownType")));
    }

    @Test
    @SuppressWarnings("unchecked")
    void summarizeAuditedEntitiesReportsEntityTypesAndDefinedVsPrimitiveClasses() throws Exception {
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = manager.getOWLDataFactory();
        OWLOntology ontology = manager.createOntology(IRI.create("https://example.org/ont"));
        OWLClass defined = df.getOWLClass(IRI.create("https://example.org/Defined"));
        OWLClass primitive = df.getOWLClass(IRI.create("https://example.org/Primitive"));
        OWLObjectProperty prop = df.getOWLObjectProperty(IRI.create("https://example.org/rel"));
        manager.addAxiom(ontology, df.getOWLDeclarationAxiom(defined));
        manager.addAxiom(ontology, df.getOWLDeclarationAxiom(primitive));
        manager.addAxiom(ontology, df.getOWLDeclarationAxiom(prop));
        manager.addAxiom(ontology, df.getOWLEquivalentClassesAxiom(
                defined, df.getOWLObjectSomeValuesFrom(prop, primitive)));

        Set<OWLEntity> all = Set.of(defined, primitive, prop);
        Map<String, Object> summary = GovernanceSummary.summarizeAuditedEntities(all, Set.of(ontology));
        assertEquals(3, summary.get("total"));
        assertEquals(Map.of("Class", 2, "ObjectProperty", 1), summary.get("by_entity_type"));
        Map<String, Object> classes = (Map<String, Object>) summary.get("classes");
        assertEquals(2, classes.get("total"));
        assertEquals(1, classes.get("defined"));
        assertEquals(1, classes.get("primitive"));
        assertEquals("asserted_owl_equivalent_class", classes.get("partition_basis"));
        Map<String, Object> basis = (Map<String, Object>) summary.get("basis");
        assertEquals("owl_declarations_in_active_ontology", basis.get("ownership"));
        assertEquals("asserted_in_scope", basis.get("axioms"));
        assertEquals(false, basis.get("filtered_by_entity_types"));
        assertEquals(true, basis.get("exact"));

        Map<String, Object> closureSummary = GovernanceSummary.summarizeAuditedEntities(
                all, Set.of(ontology), true, true);
        Map<String, Object> closureBasis = (Map<String, Object>) closureSummary.get("basis");
        assertEquals("owl_declarations_in_imports_closure", closureBasis.get("ownership"));
        assertEquals(true, closureBasis.get("filtered_by_entity_types"));

        Set<OWLEntity> classesOnly = GovernanceSummary.filterByEntityTypes(all, Set.of("Class"));
        assertEquals(Set.of(defined, primitive), classesOnly);

        Map<String, Object> propOnlySummary = GovernanceSummary.summarizeAuditedEntities(
                GovernanceSummary.filterByEntityTypes(all, Set.of("ObjectProperty")), Set.of(ontology));
        assertEquals(1, propOnlySummary.get("total"));
        assertFalse(propOnlySummary.containsKey("classes"));
    }

    @Test
    void annotationCoverageReportsCountsAndMissingByEntityType() {
        OWLDataFactory df = OWLManager.getOWLDataFactory();
        OWLClass cls = df.getOWLClass(IRI.create("https://example.org/C"));
        OWLObjectProperty prop = df.getOWLObjectProperty(IRI.create("https://example.org/p"));

        Map<String, Object> withMissing = GovernanceSummary.annotationCoverage(
                "skos:example", "http://www.w3.org/2004/02/skos/core#example",
                5, 3, List.of(cls, prop));
        assertEquals("skos:example", withMissing.get("annotation"));
        assertEquals("http://www.w3.org/2004/02/skos/core#example", withMissing.get("iri"));
        assertEquals(5, withMissing.get("audited_count"));
        assertEquals(3, withMissing.get("present_count"));
        assertEquals(2, withMissing.get("missing_count"));
        assertEquals(Map.of("Class", 1, "ObjectProperty", 1), withMissing.get("missing_by_entity_type"));

        Map<String, Object> complete = GovernanceSummary.annotationCoverage(
                "definition", null, 5, 5, List.of());
        assertFalse(complete.containsKey("iri"));
        assertFalse(complete.containsKey("missing_by_entity_type"));
        assertTrue(Integer.valueOf(0).equals(complete.get("missing_count")));
    }
}
