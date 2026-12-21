package io.github.hakjuoh.protege_mcp.core.owl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotationProperty;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLDataProperty;
import org.semanticweb.owlapi.model.OWLObjectProperty;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

class FolAlignmentServiceTest {

    private static final String NS = "https://example.org/fol#";

    @Test
    void validatesAlignedUnicodeInfixAndClifDefinitions() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology ont = mgr.createOntology(IRI.create("https://example.org/fol"));

        OWLClass person = df.getOWLClass(IRI.create(NS + "Person"));
        OWLClass parent = df.getOWLClass(IRI.create(NS + "Parent"));
        OWLObjectProperty hasChild = df.getOWLObjectProperty(IRI.create(NS + "hasChild"));
        OWLAnnotationProperty folProp = df.getOWLAnnotationProperty(
                IRI.create(NS + "firstOrderLogicDefinition"));

        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(person));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(parent));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(hasChild));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(folProp));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                df.getRDFSLabel(), parent.getIRI(), df.getOWLLiteral("Parent", "en")));

        // Defined class: Parent ≡ Person ⊓ ∃hasChild.Person
        mgr.addAxiom(ont, df.getOWLEquivalentClassesAxiom(parent,
                df.getOWLObjectIntersectionOf(person, df.getOWLObjectSomeValuesFrom(hasChild, person))));

        String unicodeFol = "∀x (Parent(x) ↔ (Person(x) ∧ ∃y (hasChild(x, y) ∧ Person(y))))";
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                folProp, parent.getIRI(), df.getOWLLiteral(unicodeFol)));

        Map<String, Object> single = FolAlignmentService.validateSingle(ont, parent, null, null);
        assertEquals("infix", single.get("dialect"));
        assertEquals(true, single.get("syntax_valid"));
        assertEquals("aligned", single.get("connective_alignment"));
        assertEquals("aligned", single.get("status"));
        assertEquals(false, single.get("review_required"));
        assertTrue(((List<?>) single.get("unresolved_predicates")).isEmpty());
        assertTrue(((List<?>) single.get("owl_entities_missing_from_fol")).isEmpty());

        String clifFol = "(forall (x) (iff (Parent x) (and (Person x) (exists (y) (and (hasChild x y) (Person y))))))";
        Map<String, Object> clifResult = FolAlignmentService.validateSingle(ont, parent, clifFol, null);
        assertEquals("clif", clifResult.get("dialect"));
        assertEquals(true, clifResult.get("syntax_valid"));
        assertEquals("aligned", clifResult.get("connective_alignment"));
        assertEquals("aligned", clifResult.get("status"));
        assertEquals(false, clifResult.get("review_required"));
    }

    @Test
    void detectsConnectiveMismatchUnresolvedPredicatesAndHigherArity() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology ont = mgr.createOntology(IRI.create("https://example.org/fol-mismatch"));

        OWLClass vehicle = df.getOWLClass(IRI.create(NS + "Vehicle"));
        OWLClass car = df.getOWLClass(IRI.create(NS + "Car"));
        OWLObjectProperty hasWheel = df.getOWLObjectProperty(IRI.create(NS + "hasWheel"));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(car, vehicle));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(car,
                df.getOWLObjectSomeValuesFrom(hasWheel, df.getOWLThing())));

        // Car is primitive, but FOL claims biconditional + uses unknown predicate + ternary predicate
        String badFol = "forall x (Car(x) <-> (Vehicle(x) and GhostProp(x, y, z)))";
        Map<String, Object> res = FolAlignmentService.validateSingle(ont, car, badFol, null);
        assertEquals(true, res.get("syntax_valid"));
        assertEquals("mismatch", res.get("connective_alignment"));
        assertEquals("mismatch", res.get("status"));
        assertEquals(true, res.get("review_required"));
        assertFalse(((List<?>) res.get("unresolved_predicates")).isEmpty());
        assertFalse(((List<?>) res.get("higher_arity_predicates")).isEmpty());
        assertFalse(((List<?>) res.get("owl_entities_missing_from_fol")).isEmpty());
    }

    @Test
    void reportsSyntaxErrorAndBatchSummary() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology ont = mgr.createOntology(IRI.create("https://example.org/fol-batch"));

        OWLClass item = df.getOWLClass(IRI.create(NS + "Item"));
        OWLAnnotationProperty folProp = df.getOWLAnnotationProperty(IRI.create(NS + "fol"));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(item));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                folProp, item.getIRI(), df.getOWLLiteral("∀x (Item(x) →", "en")));

        Map<String, Object> batch = FolAlignmentService.validateBatch(ont, false, null, 20);
        assertEquals("batch", batch.get("mode"));
        assertEquals(1, batch.get("checked_count"));
        assertEquals(1, batch.get("syntax_error_count"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void parsesCommaSeparatedQuantifiersSpaceQuantifiersAndAxiomLabelPrefixes() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology ont = mgr.createOntology(IRI.create("https://example.org/fol-edge-cases"));

        OWLClass person = df.getOWLClass(IRI.create(NS + "Person"));
        OWLClass parent = df.getOWLClass(IRI.create(NS + "Parent"));
        OWLObjectProperty hasChild = df.getOWLObjectProperty(IRI.create(NS + "hasChild"));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(person));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(parent));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(hasChild));
        mgr.addAxiom(ont, df.getOWLEquivalentClassesAxiom(parent,
                df.getOWLObjectIntersectionOf(person, df.getOWLObjectSomeValuesFrom(hasChild, person))));

        // 1. Comma-separated quantifier variables before a parenthesized body
        String commaVars = "Parent(x) ↔ Person(x) ∧ ∃y, z (hasChild(x, y) ∧ Person(y) ∧ hasChild(x, z))";
        Map<String, Object> r1 = FolAlignmentService.validateSingle(ont, parent, commaVars, null);
        assertEquals(true, r1.get("syntax_valid"));
        assertEquals("biconditional", r1.get("top_level_connective"));
        assertTrue(((List<?>) r1.get("unresolved_predicates")).isEmpty());
        List<String> free1 = (List<String>) r1.get("free_variables");
        assertFalse(free1.contains("y"));
        assertFalse(free1.contains("z"));

        // 2. Space-separated quantifier variables before a parenthesized body
        String spaceVars = "∀x y (hasChild(x, y) → Person(x))";
        Map<String, Object> r2 = FolAlignmentService.validateSingle(ont, parent, spaceVars, null);
        assertEquals(true, r2.get("syntax_valid"));
        assertTrue(((List<?>) r2.get("free_variables")).isEmpty());
        List<Map<String, Object>> preds2 = (List<Map<String, Object>>) r2.get("predicates");
        assertTrue(preds2.stream().anyMatch(p -> "hasChild".equals(p.get("name")) && Integer.valueOf(2).equals(p.get("arity"))));
        assertTrue(preds2.stream().anyMatch(p -> "Person".equals(p.get("name")) && Integer.valueOf(1).equals(p.get("arity"))));

        // 3. Leading axiom label prefix + comma-chained quantifiers
        String labeled = "LA2: Parent(x) → Person(x) ∧ ∃y,∃z (hasChild(x, y) ∧ Person(z))";
        Map<String, Object> r3 = FolAlignmentService.validateSingle(ont, parent, labeled, null);
        assertEquals(true, r3.get("syntax_valid"));
        assertEquals("implication", r3.get("top_level_connective"));
        assertEquals(List.of("x"), r3.get("free_variables"));
        assertTrue(((List<?>) r3.get("unresolved_predicates")).isEmpty());

        // 4. Quantifier immediately followed by unparenthesized predicate
        String unparenthesized = "∀x Parent(x)";
        Map<String, Object> r4 = FolAlignmentService.validateSingle(ont, parent, unparenthesized, null);
        assertEquals(true, r4.get("syntax_valid"));
        assertTrue(((List<?>) r4.get("free_variables")).isEmpty());
        List<Map<String, Object>> preds4 = (List<Map<String, Object>>) r4.get("predicates");
        assertTrue(preds4.stream().anyMatch(p -> "Parent".equals(p.get("name")) && Integer.valueOf(1).equals(p.get("arity"))));
    }

    @Test
    @SuppressWarnings("unchecked")
    void validatesMultipleFolAnnotationsPerEntityAndReportsBatchCoverageSummary() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology ont = mgr.createOntology(IRI.create("https://example.org/fol-multi"));

        OWLClass person = df.getOWLClass(IRI.create(NS + "Person"));
        OWLClass parent = df.getOWLClass(IRI.create(NS + "Parent"));
        OWLObjectProperty hasChild = df.getOWLObjectProperty(IRI.create(NS + "hasChild"));
        OWLAnnotationProperty folProp = df.getOWLAnnotationProperty(
                IRI.create(NS + "firstOrderLogicDefinition"));
        OWLAnnotationProperty folAxProp = df.getOWLAnnotationProperty(
                IRI.create(NS + "firstOrderLogicAxiom"));

        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(person));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(parent));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(hasChild));
        mgr.addAxiom(ont, df.getOWLEquivalentClassesAxiom(parent,
                df.getOWLObjectIntersectionOf(person, df.getOWLObjectSomeValuesFrom(hasChild, person))));

        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                folProp, parent.getIRI(),
                df.getOWLLiteral("∀x (Parent(x) ↔ (Person(x) ∧ ∃y (hasChild(x, y) ∧ Person(y))))")));
        mgr.addAxiom(ont, df.getOWLAnnotationAssertionAxiom(
                folAxProp, parent.getIRI(),
                df.getOWLLiteral("LA1: ∀x, y (hasChild(x, y) → Person(x))")));

        Map<String, Object> single = FolAlignmentService.validateSingle(ont, parent, null, null);
        assertEquals(2, single.get("annotation_count"));
        List<Map<String, Object>> extra = (List<Map<String, Object>>) single.get("additional_fol_annotations");
        assertEquals(1, extra.size());
        assertEquals(true, extra.get(0).get("syntax_valid"));

        Map<String, Object> batch = FolAlignmentService.validateBatch(ont, false, null, 20);
        assertEquals(2, batch.get("checked_count"));
        Map<String, Object> cov = (Map<String, Object>) batch.get("coverage_summary");
        assertEquals(3, cov.get("total_owned_entities"));
        assertEquals(1, cov.get("annotated_entity_count"));
        assertEquals(2, cov.get("unannotated_entity_count"));
        assertEquals(2, cov.get("fol_annotation_count"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void parsesInfixAndClifComparisonOperatorsAndCommaChainedQuantifiers() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology ont = mgr.createOntology(IRI.create("https://example.org/fol-comparisons"));

        OWLClass instant = df.getOWLClass(IRI.create(NS + "TemporalInstant"));
        OWLObjectProperty precedes = df.getOWLObjectProperty(IRI.create(NS + "precedes"));
        OWLObjectProperty hasValue = df.getOWLObjectProperty(IRI.create(NS + "hasValue"));
        OWLDataProperty hasStamp = df.getOWLDataProperty(IRI.create(NS + "hasStamp"));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(instant));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(precedes));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(hasValue));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(hasStamp));

        String infixCmp = "LA5: precedes(i,j) ∧ TemporalInstant(i) ∧ TemporalInstant(j) → "
                + "∃k,l (hasValue(i,k) ∧ hasValue(j,l) ∧ ∃ v1, v2 (hasStamp(k, v1) ∧ hasStamp(l, v2) ∧ (v1 < v2)))";
        Map<String, Object> r1 = FolAlignmentService.validateSingle(ont, precedes, infixCmp, null);
        assertEquals(true, r1.get("syntax_valid"));
        assertEquals(List.of(), r1.get("syntax_errors"));
        assertEquals(false, r1.get("uses_equality"));

        String allOps = "∀a, b ((a <= b) ∧ (b >= a) ∧ (a ≤ b) ∧ (b ≥ a) ∧ (b > a) → TemporalInstant(a))";
        Map<String, Object> r2 = FolAlignmentService.validateSingle(ont, precedes, allOps, null);
        assertEquals(true, r2.get("syntax_valid"));
        assertEquals(List.of(), r2.get("syntax_errors"));

        String chained = "∃c, ∃c1 (TemporalInstant(c) ∧ TemporalInstant(c1))";
        Map<String, Object> r3 = FolAlignmentService.validateSingle(ont, precedes, chained, null);
        assertEquals(true, r3.get("syntax_valid"));
        assertEquals(List.of(), r3.get("free_variables"));

        String clifCmp = "(forall (v1 v2) (if (< v1 v2) (<= v1 v2)))";
        Map<String, Object> r4 = FolAlignmentService.validateSingle(ont, precedes, clifCmp, null);
        assertEquals("clif", r4.get("dialect"));
        assertEquals(true, r4.get("syntax_valid"));
        assertEquals(List.of(), r4.get("syntax_errors"));
        assertEquals(false, r4.get("uses_equality"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void ignoresIncomingReferencesFromOtherClassesWhenCheckingAlignment() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology ont = mgr.createOntology(IRI.create("https://example.org/fol-incoming"));

        OWLClass process = df.getOWLClass(IRI.create(NS + "Process"));
        OWLClass training = df.getOWLClass(IRI.create(NS + "Training"));
        OWLClass dataset = df.getOWLClass(IRI.create(NS + "DataSet"));
        OWLClass pipeline = df.getOWLClass(IRI.create(NS + "Pipeline"));
        OWLClass epoch = df.getOWLClass(IRI.create(NS + "Epoch"));
        OWLObjectProperty hasInput = df.getOWLObjectProperty(IRI.create(NS + "hasInput"));
        OWLObjectProperty hasPart = df.getOWLObjectProperty(IRI.create(NS + "hasPart"));

        // Defining axiom for Training
        mgr.addAxiom(ont, df.getOWLEquivalentClassesAxiom(training,
                df.getOWLObjectIntersectionOf(process, df.getOWLObjectSomeValuesFrom(hasInput, dataset))));
        // Incoming references from other classes (must not pollute Training's FOL alignment)
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(pipeline, df.getOWLObjectSomeValuesFrom(hasPart, training)));
        mgr.addAxiom(ont, df.getOWLSubClassOfAxiom(epoch, df.getOWLObjectSomeValuesFrom(hasPart, training)));

        String fol = "∀x (Training(x) ↔ (Process(x) ∧ ∃d (hasInput(x, d) ∧ DataSet(d))))";
        Map<String, Object> res = FolAlignmentService.validateSingle(ont, training, fol, null);

        assertEquals("aligned", res.get("status"));
        assertEquals(false, res.get("review_required"));
        assertEquals(2, res.get("incoming_referencing_axiom_count"));
        assertEquals(List.of(), res.get("owl_entities_missing_from_fol"));
    }

    @Test
    void deeplyNestedInfixAndClifReturnSyntaxErrorInsteadOfStackOverflow() throws Exception {
        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLDataFactory df = mgr.getOWLDataFactory();
        OWLOntology ont = mgr.createOntology(IRI.create("https://example.org/fol-depth"));
        OWLClass a = df.getOWLClass(IRI.create(NS + "A"));
        mgr.addAxiom(ont, df.getOWLDeclarationAxiom(a));

        String deepInfix = "(".repeat(16_000) + "A(x)" + ")".repeat(16_000);
        Map<String, Object> infixRes = FolAlignmentService.validateSingle(ont, a, deepInfix, null);
        assertEquals("syntax_error", infixRes.get("status"));
        assertEquals(false, infixRes.get("syntax_valid"));
        assertTrue(String.valueOf(infixRes.get("syntax_errors")).contains("nesting depth"));

        String deepClif = "(not ".repeat(1_000) + "(A x)" + ")".repeat(1_000);
        Map<String, Object> clifRes = FolAlignmentService.validateSingle(ont, a, deepClif, null);
        assertEquals("syntax_error", clifRes.get("status"));
        assertEquals(false, clifRes.get("syntax_valid"));
        assertTrue(String.valueOf(clifRes.get("syntax_errors")).contains("nesting depth"));
    }
}
