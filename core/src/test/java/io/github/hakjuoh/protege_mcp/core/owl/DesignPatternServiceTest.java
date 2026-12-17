package io.github.hakjuoh.protege_mcp.core.owl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.core.owl.DesignPatternService.CompiledPattern;

class DesignPatternServiceTest {

    private static final String NS = "https://example.org/odp#";

    @Test
    @SuppressWarnings("unchecked")
    void compilesMultiClassPatternWithEntityReuseAndSimilarityDetection() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology ont = mgr.createOntology(IRI.create("https://example.org/odp"));

        OWLClass quality = df.getOWLClass(IRI.create(NS + "Quality"));
        OWLClass measurementRecord = df.getOWLClass(IRI.create(NS + "MeasurementRecord"));
        OWLObjectProperty inheresIn = df.getOWLObjectProperty(IRI.create(NS + "inheresIn"));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(quality));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(measurementRecord));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(inheresIn));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), quality.getIRI(), df.getOWLLiteral("Quality")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), measurementRecord.getIRI(), df.getOWLLiteral("Measurement Record")));

        String yaml = """
                id: quality-measurement-pattern
                parameters:
                  - name: analyte
                    required: true
                entities:
                  - role: base_quality
                    type: class
                    label: Quality
                    reuse_if_exists: true
                  - role: analyte_quality
                    type: class
                    local_name: "{{analyte}}Quality"
                    label: "{{analyte}} Quality"
                  - role: record
                    type: class
                    local_name: "{{analyte}}MeasurementRecord"
                    label: "{{analyte}} Measurement Record"
                axioms:
                  - axiom_type: subclass_of
                    sub: "{{@analyte_quality}}"
                    super: "{{@base_quality}}"
                  - axiom_type: subclass_of
                    sub: "{{@record}}"
                    super: "https://example.org/odp#inheresIn some {{@analyte_quality}}"
                disjoint_groups:
                  - ["{{@analyte_quality}}", "{{@record}}"]
                """;

        Map<String, Object> pattern = DesignPatternService.parsePatternBytes(
                yaml.getBytes(StandardCharsets.UTF_8), "pattern.yaml");
        CompiledPattern compiled = DesignPatternService.compile(
                ont, pattern, Map.of("analyte", "Moisture"), Map.of(), null);

        assertEquals("quality-measurement-pattern", compiled.patternId());
        assertNotNull(compiled.patternDigest());
        assertEquals(1, compiled.reusedEntities().size());
        assertEquals(NS + "Quality", compiled.reusedEntities().get(0).get("iri"));
        assertEquals(2, compiled.mintedEntities().size());
        assertTrue(compiled.reviewRequired(), "Should flag MeasurementRecord similarity");
        assertTrue(compiled.existingSimilarEntities().stream().anyMatch(s ->
                "record".equals(s.get("slot_role"))
                        && (NS + "MeasurementRecord").equals(s.get("candidate_iri"))));
        assertTrue(compiled.operations().stream().anyMatch(op ->
                "disjoint_classes".equals(op.get("axiom_type"))));
    }

    @Test
    @SuppressWarnings("unchecked")
    void extractsMotifFromSeedEntitiesAndRecompilesCleanly() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology ont = mgr.createOntology(IRI.create("https://example.org/odp-extract"));

        OWLClass sensor = df.getOWLClass(IRI.create(NS + "Sensor"));
        OWLClass reading = df.getOWLClass(IRI.create(NS + "Reading"));
        OWLObjectProperty produces = df.getOWLObjectProperty(IRI.create(NS + "produces"));

        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(sensor));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(reading));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(produces));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(sensor, df.getOWLObjectSomeValuesFrom(produces, reading)));
        mgr.addAxiom(ont, df.getOWLDisjointClassesAxiom(sensor, reading));

        Map<String, Object> extracted = DesignPatternService.extractPattern(
                ont, List.of(sensor, reading), 1);
        assertEquals("extracted-motif", extracted.get("id"));
        List<Map<String, Object>> axioms = (List<Map<String, Object>>) extracted.get("axioms");
        assertFalse(axioms.isEmpty());
        assertTrue(extracted.containsKey("disjoint_groups"));

        CompiledPattern recompiled = DesignPatternService.compile(
                ont, extracted, Map.of("name_1", "Thermometer", "name_2", "TempReading"), Map.of(), null);
        assertEquals(2, recompiled.mintedEntities().size());
        assertFalse(recompiled.operations().isEmpty());
    }

    @Test
    @SuppressWarnings("unchecked")
    void extractReplacesWholeNamesOnlyNotSubstringsOfOtherNames() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology ont = mgr.createOntology(IRI.create("https://example.org/odp-substr"));
        OWLClass car = df.getOWLClass(IRI.create(NS + "Car"));
        OWLClass part = df.getOWLClass(IRI.create(NS + "Part"));
        OWLObjectProperty hasPart = df.getOWLObjectProperty(IRI.create(NS + "hasPart"));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(car));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(part));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(hasPart));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(car, df.getOWLObjectSomeValuesFrom(hasPart, part)));

        Map<String, Object> extracted = DesignPatternService.extractPattern(ont, List.of(car, part), 1);

        List<Map<String, Object>> axioms = (List<Map<String, Object>>) extracted.get("axioms");
        String superExpr = axioms.stream().map(a -> String.valueOf(a.get("super")))
                .filter(x -> x.contains("hasPart")).findFirst().orElseThrow();
        assertTrue(superExpr.contains("hasPart"), "the property name must stay intact: " + superExpr);
        assertFalse(superExpr.contains("has{{@"), superExpr);
        assertTrue(superExpr.contains("{{@"), "the class Part is still a slot: " + superExpr);
    }

    private static OWLOntology emptyOntology() throws Exception {
        return OWLManager.createOWLOntologyManager().createOntology(IRI.create("https://example.org/x"));
    }

    private static Map<String, Object> twoSlotPattern(String labelA, String labelB) {
        return Map.of(
                "id", "p",
                "entities", List.of(
                        Map.of("role", "a", "label", labelA),
                        Map.of("role", "b", "label", labelB)),
                "axioms", List.of(Map.of("axiom_type", "subclass_of", "sub", "{{@a}}", "super", "{{@b}}")));
    }

    @Test
    void nonAsciiLabelsMintDistinctEntitiesInsteadOfTheBareNamespace() throws Exception {
        CompiledPattern compiled = DesignPatternService.compile(emptyOntology(),
                twoSlotPattern("자동차", "바퀴"), Map.of(), Map.of(), null);

        List<String> iris = compiled.mintedEntities().stream().map(e -> (String) e.get("iri")).toList();
        assertEquals(2, iris.size());
        assertEquals(2, iris.stream().distinct().count(), "each slot is its own entity: " + iris);
        for (String iri : iris) {
            assertTrue(iri.startsWith("https://example.org/x#") && iri.length() > "https://example.org/x#".length(),
                    "the IRI must carry a local name, not be the bare namespace: " + iri);
        }
        assertTrue(iris.contains("https://example.org/x#자동차"), iris::toString);
    }

    @Test
    void accentedLabelsAreNotMangled() throws Exception {
        CompiledPattern compiled = DesignPatternService.compile(emptyOntology(),
                twoSlotPattern("Café", "Crème brûlée"), Map.of(), Map.of(), null);

        List<String> iris = compiled.mintedEntities().stream().map(e -> (String) e.get("iri")).toList();
        assertTrue(iris.contains("https://example.org/x#Café"), iris::toString);
        assertTrue(iris.contains("https://example.org/x#Crème_brûlée"), iris::toString);
    }

    @Test
    void slotsThatResolveToTheSameIriOrAnEmptyLocalNameAreRejected() throws Exception {
        IllegalArgumentException same = org.junit.jupiter.api.Assertions.assertThrows(
                IllegalArgumentException.class, () -> DesignPatternService.compile(emptyOntology(),
                        twoSlotPattern("Same Name", "Same  Name"), Map.of(), Map.of(), null));
        assertTrue(same.getMessage().contains("same IRI"), same.getMessage());

        IllegalArgumentException empty = org.junit.jupiter.api.Assertions.assertThrows(
                IllegalArgumentException.class, () -> DesignPatternService.compile(emptyOntology(),
                        twoSlotPattern("!!!", "???"), Map.of(), Map.of(), null));
        assertTrue(empty.getMessage().contains("no local name"), empty.getMessage());
    }
}
