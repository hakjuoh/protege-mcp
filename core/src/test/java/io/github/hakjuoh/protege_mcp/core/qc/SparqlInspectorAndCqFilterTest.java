package io.github.hakjuoh.protege_mcp.core.qc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

class SparqlInspectorAndCqFilterTest {

    private static OWLOntology sampleOntology() throws Exception {
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = manager.getOWLDataFactory();
        OWLOntology ontology = manager.createOntology(IRI.create("http://example.org/test"));
        manager.addAxiom(ontology, df.getOWLDeclarationAxiom(df.getOWLClass(IRI.create("http://example.org/test#A"))));
        return ontology;
    }

    @Test
    void headlessSparqlValidateDetectsNestedServiceInsideExistsAndBind() throws Exception {
        OWLOntology ontology = sampleOntology();
        List<String> queries = List.of(
                "SELECT ?s WHERE { ?s ?p ?o . FILTER EXISTS { SERVICE <http://example.org/ep> { ?s a <http://example.org/test#A> } } }",
                "SELECT ?s WHERE { ?s ?p ?o . FILTER NOT EXISTS { SERVICE <http://example.org/ep> { ?s a <http://example.org/test#A> } } }",
                "SELECT ?s WHERE { ?s ?p ?o . BIND(EXISTS { SERVICE <http://example.org/ep> { ?s a <http://example.org/test#A> } } AS ?ok) }");

        for (String query : queries) {
            Map<String, Object> result = HeadlessSparqlService.sparqlValidate(
                    ontology, Set.of(ontology), query, false, 5, 5_000);
            assertEquals(true, result.get("valid"), "query should parse: " + query);
            assertEquals(true, result.get("uses_service"), "nested SERVICE must be detected: " + query);
            assertEquals(false, result.get("executable"), "nested SERVICE must not be executable: " + query);
        }
    }

    @Test
    void headlessSparqlValidateDoesNotMisclassifyCommentOnlyQueryAsUpdate() throws Exception {
        OWLOntology ontology = sampleOntology();
        Map<String, Object> result = HeadlessSparqlService.sparqlValidate(
                ontology, Set.of(ontology), "# only a comment\n", false, 5, 5_000);
        assertEquals(false, result.get("valid"));
        assertEquals("INVALID", result.get("query_type"));
        assertEquals(false, result.get("executable"));
    }

    @Test
    void competencyQuestionFilterAndDefaultStatusMatchAcrossSurfaces() {
        assertEquals("draft", CompetencyQuestionFilter.defaultStatus(null, "", "Scoping"));
        assertEquals("active", CompetencyQuestionFilter.defaultStatus(null, "", "Functional"));
        assertEquals("active", CompetencyQuestionFilter.defaultStatus(null, "SELECT ?x WHERE { ?x a ?c }", "Scoping"));
        assertEquals("retired", CompetencyQuestionFilter.defaultStatus("RETIRED", "", "Functional"));

        assertTrue(CompetencyQuestionFilter.matches(
                List.of("Core", "Bio"), "release", "Functional", "s1", "dom", null,
                List.of("core", "bio"), "release", "functional", "s1", "dom", "active"));
        assertFalse(CompetencyQuestionFilter.matches(
                List.of("Core"), "release", "Functional", "s1", "dom", null,
                List.of("core", "bio"), null, null, null, null, null));
        assertFalse(CompetencyQuestionFilter.matches(
                List.of("Core"), "release", "Functional", "s1", "dom", "retired",
                null, null, null, null, null, "active"));
    }
}
