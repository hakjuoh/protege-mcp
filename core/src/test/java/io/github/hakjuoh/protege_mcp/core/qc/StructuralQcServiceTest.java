package io.github.hakjuoh.protege_mcp.core.qc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.AddImport;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLOntology;

class StructuralQcServiceTest {

    @Test
    void appliesDisabledRulesSeverityOverridesAndInfoSurfacing() throws Exception {
        Fixture fixture = fixture();
        var unlabeled = fixture.data.getOWLClass(IRI.create("https://example.org/test#Unlabeled"));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLDeclarationAxiom(unlabeled));

        StructuralQcService.Result warning = StructuralQcService.evaluate(
                fixture.root, Set.of(fixture.root), Set.of(), Map.of(), true);
        StructuralQcService.Result error = StructuralQcService.evaluate(
                fixture.root, Set.of(fixture.root), Set.of(),
                Map.of("missing_label", "error"), true);
        StructuralQcService.Result disabled = StructuralQcService.evaluate(
                fixture.root, Set.of(fixture.root), Set.of("missing_label"), Map.of(), false);

        assertEquals(QcStageVerdict.WARNING, warning.execution().verdict());
        assertEquals(QcStageVerdict.FAIL, error.execution().verdict());
        assertEquals(QcStageVerdict.PASS, disabled.execution().verdict());
        assertTrue(warning.gatingIdentities().stream()
                .anyMatch(value -> value.startsWith("missing_label|")));
    }

    @Test
    void rejectsUnknownCheckIdsInsteadOfReportingACleanAudit() throws Exception {
        Fixture fixture = fixture();
        var unlabeled = fixture.data.getOWLClass(IRI.create("https://example.org/test#Unlabeled"));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLDeclarationAxiom(unlabeled));

        IllegalArgumentException typo = org.junit.jupiter.api.Assertions.assertThrows(
                IllegalArgumentException.class,
                () -> StructuralQcService.inspect(fixture.root, Set.of(fixture.root), false,
                        List.of("missing_labels"), 25));
        assertTrue(typo.getMessage().contains("missing_labels"));
        assertTrue(typo.getMessage().contains("missing_label"));

        assertEquals(1, StructuralQcService.inspect(fixture.root, Set.of(fixture.root), false,
                List.of("missing_label"), 25).totalIssues());
    }

    @Test
    void findsCyclesAndProducesDeterministicIdentityEvidence() throws Exception {
        Fixture fixture = fixture();
        var a = fixture.data.getOWLClass(IRI.create("https://example.org/test#A"));
        var b = fixture.data.getOWLClass(IRI.create("https://example.org/test#B"));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLDeclarationAxiom(a));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLDeclarationAxiom(b));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLSubClassOfAxiom(a, b));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLSubClassOfAxiom(b, a));
        label(fixture, a, "A");
        label(fixture, b, "B");

        StructuralQcService.Result result = StructuralQcService.evaluate(
                fixture.root, Set.of(fixture.root), Set.of(), Map.of(), true);

        assertEquals(QcStageVerdict.WARNING, result.execution().verdict());
        Map<String, Object> cycle = checks(result).stream()
                .filter(row -> "subclass_cycle".equals(row.get("id"))).findFirst().orElseThrow();
        assertEquals(2, cycle.get("count"));
        assertTrue(String.valueOf(cycle.get("identity_digest")).startsWith("sha256:"));
    }

    @Test
    void doesNotDemandLabelsFromEntitiesOwnedOnlyByImports() throws Exception {
        Fixture fixture = fixture();
        IRI importIri = IRI.create("https://example.org/upstream");
        OWLOntology imported = fixture.manager.createOntology(importIri);
        var upstream = fixture.data.getOWLClass(IRI.create(importIri + "#Upstream"));
        var local = fixture.data.getOWLClass(IRI.create("https://example.org/test#Local"));
        fixture.manager.addAxiom(imported, fixture.data.getOWLDeclarationAxiom(upstream));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLDeclarationAxiom(local));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLSubClassOfAxiom(local, upstream));
        label(fixture, local, "Local");
        fixture.manager.applyChange(new AddImport(fixture.root,
                fixture.data.getOWLImportsDeclaration(importIri)));

        StructuralQcService.Result result = StructuralQcService.evaluate(
                fixture.root, Set.of(fixture.root, imported), Set.of(), Map.of(), true);

        Map<String, Object> missing = checks(result).stream()
                .filter(row -> "missing_label".equals(row.get("id"))).findFirst().orElse(null);
        assertNull(missing);
    }

    @Test
    void recognizesBooleanDeprecatedAssertionsThroughTheSharedImpactRule() throws Exception {
        Fixture fixture = fixture();
        var old = fixture.data.getOWLClass(IRI.create("https://example.org/test#Old"));
        var current = fixture.data.getOWLClass(IRI.create("https://example.org/test#Current"));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLDeclarationAxiom(old));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLDeclarationAxiom(current));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLSubClassOfAxiom(current, old));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLAnnotationAssertionAxiom(
                fixture.data.getOWLDeprecated(), old.getIRI(), fixture.data.getOWLLiteral(true)));

        StructuralQcService.Result result = StructuralQcService.evaluate(
                fixture.root, Set.of(fixture.root), Set.of(), Map.of(), true);

        Map<String, Object> deprecated = checks(result).stream()
                .filter(row -> "deprecated_in_use".equals(row.get("id"))).findFirst().orElseThrow();
        assertEquals(1, deprecated.get("count"));
        assertEquals(QcStageVerdict.WARNING, result.execution().verdict());
    }

    @Test
    void recognizesSkosPrefLabelIaoDefinitionAndImportedDeprecatedInUse() throws Exception {
        Fixture fixture = fixture();
        IRI importIri = IRI.create("https://example.org/upstream-dep");
        OWLOntology imported = fixture.manager.createOntology(importIri);
        var upstreamOld = fixture.data.getOWLClass(IRI.create(importIri + "#OldUpstream"));
        fixture.manager.addAxiom(imported, fixture.data.getOWLDeclarationAxiom(upstreamOld));
        fixture.manager.addAxiom(imported, fixture.data.getOWLAnnotationAssertionAxiom(
                fixture.data.getOWLDeprecated(), upstreamOld.getIRI(), fixture.data.getOWLLiteral(true)));
        fixture.manager.applyChange(new AddImport(fixture.root,
                fixture.data.getOWLImportsDeclaration(importIri)));

        var local = fixture.data.getOWLClass(IRI.create("https://example.org/test#SkosLocal"));
        var skosPref = fixture.data.getOWLAnnotationProperty(IRI.create(EntityVocabulary.SKOS_PREF_LABEL));
        var opaqueDef = fixture.data.getOWLAnnotationProperty(IRI.create("https://example.org/vocab/TERM_0001"));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLDeclarationAxiom(local));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLDeclarationAxiom(opaqueDef));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLAnnotationAssertionAxiom(
                fixture.data.getRDFSLabel(), opaqueDef.getIRI(), fixture.data.getOWLLiteral("definition")));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLSubClassOfAxiom(local, upstreamOld));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLAnnotationAssertionAxiom(
                skosPref, local.getIRI(), fixture.data.getOWLLiteral("Skos Local", "en")));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLAnnotationAssertionAxiom(
                opaqueDef, local.getIRI(), fixture.data.getOWLLiteral("A self-labeled opaque-ID defined local class.", "en")));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLAnnotationAssertionAxiom(
                opaqueDef, opaqueDef.getIRI(), fixture.data.getOWLLiteral("Textual definition property.", "en")));

        StructuralQcService.InspectionResult inspected = StructuralQcService.inspect(
                fixture.root, Set.of(fixture.root, imported), false, List.of(), 25, false);
        Map<String, Map<String, Object>> byId = new java.util.LinkedHashMap<>();
        for (Map<String, Object> c : inspected.checksJson()) {
            byId.put(String.valueOf(c.get("id")), c);
        }
        assertEquals(0, byId.get("missing_label").get("count"));
        assertEquals(0, byId.get("missing_definition").get("count"));
        assertEquals(1, byId.get("deprecated_in_use").get("count"));
    }

    @Test
    void excludesDeprecatedTopPlacementAndUnresolvedExternalRefsFromNoiseAndHonorsPolicyHints()
            throws Exception {
        Fixture fixture = fixture();
        var obsolete = fixture.data.getOWLClass(IRI.create("https://example.org/test#ObsoleteOnly"));
        var active = fixture.data.getOWLClass(IRI.create("https://example.org/test#Active"));
        var ext = fixture.data.getOWLClass(IRI.create("https://example.org/external#UnresolvedParent"));
        var extStub = fixture.data.getOWLClass(IRI.create("https://example.org/external/StubImported"));
        fixture.manager.applyChange(new AddImport(fixture.root,
                fixture.data.getOWLImportsDeclaration(IRI.create("https://example.org/external/"))));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLDeclarationAxiom(extStub));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLSubClassOfAxiom(active, extStub));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLDeclarationAxiom(obsolete));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLDeclarationAxiom(active));
        // Obsolete class has only owl:deprecated true and trivial SubClassOf owl:Thing, no label/def.
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLSubClassOfAxiom(
                obsolete, fixture.data.getOWLThing()));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLAnnotationAssertionAxiom(
                fixture.data.getOWLDeprecated(), obsolete.getIRI(), fixture.data.getOWLLiteral(true)));
        // Active class references unresolved external parent (undeclared_entity only, no missing_label/def).
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLSubClassOfAxiom(active, ext));
        var customLabel = fixture.data.getOWLAnnotationProperty(IRI.create("https://example.org/meta#prefName"));
        var customDef = fixture.data.getOWLAnnotationProperty(IRI.create("https://example.org/meta#nlDef"));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLDeclarationAxiom(customLabel));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLDeclarationAxiom(customDef));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLAnnotationAssertionAxiom(
                customDef, customLabel.getIRI(), fixture.data.getOWLLiteral("Preferred label.", "en")));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLAnnotationAssertionAxiom(
                customDef, customDef.getIRI(), fixture.data.getOWLLiteral("Natural language definition.", "en")));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLAnnotationAssertionAxiom(
                customLabel, active.getIRI(), fixture.data.getOWLLiteral("Active", "en")));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLAnnotationAssertionAxiom(
                customDef, active.getIRI(), fixture.data.getOWLLiteral("An active class.", "en")));

        var hints = new EntityVocabulary.PolicyHints(
                Set.of(customLabel.getIRI().toString()),
                Set.of(customDef.getIRI().toString()),
                List.of("en"));
        StructuralQcService.Result result = StructuralQcService.evaluate(
                fixture.root, Set.of(fixture.root), Set.of(), Map.of(), true, hints);
        Map<String, Map<String, Object>> byId = new java.util.LinkedHashMap<>();
        for (Map<String, Object> c : checks(result)) {
            byId.put(String.valueOf(c.get("id")), c);
        }
        assertNull(byId.get("deprecated_in_use"));
        assertNull(byId.get("missing_label"));
        assertNull(byId.get("missing_definition"));
        assertNull(byId.get("isolated_class"));
        assertEquals(1, byId.get("undeclared_entity").get("count"));
    }

    @Test
    void multipleLabelsAllowsIdenticalCrossPropertyMirrorButFlagsConflictsOrSamePropertyDuplicates()
            throws Exception {
        Fixture fixture = fixture();
        var skosPref = fixture.data.getOWLAnnotationProperty(IRI.create(EntityVocabulary.SKOS_PREF_LABEL));
        var mirrored = fixture.data.getOWLClass(IRI.create("https://example.org/test#Mirrored"));
        var conflicting = fixture.data.getOWLClass(IRI.create("https://example.org/test#Conflicting"));
        var samePropDup = fixture.data.getOWLClass(IRI.create("https://example.org/test#SamePropDup"));
        for (var c : List.of(mirrored, conflicting, samePropDup)) {
            fixture.manager.addAxiom(fixture.root, fixture.data.getOWLDeclarationAxiom(c));
        }
        // Identical text across rdfs:label and skos:prefLabel in @en -> NOT multiple_labels
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLAnnotationAssertionAxiom(
                fixture.data.getRDFSLabel(), mirrored.getIRI(), fixture.data.getOWLLiteral("Alpha", "en")));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLAnnotationAssertionAxiom(
                skosPref, mirrored.getIRI(), fixture.data.getOWLLiteral("Alpha", "en")));

        // Different text across rdfs:label and skos:prefLabel in @en -> multiple_labels
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLAnnotationAssertionAxiom(
                fixture.data.getRDFSLabel(), conflicting.getIRI(), fixture.data.getOWLLiteral("Beta", "en")));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLAnnotationAssertionAxiom(
                skosPref, conflicting.getIRI(), fixture.data.getOWLLiteral("Beta Alt", "en")));

        // Duplicate assertions on the same property in @en -> multiple_labels
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLAnnotationAssertionAxiom(
                fixture.data.getRDFSLabel(), samePropDup.getIRI(), fixture.data.getOWLLiteral("Gamma", "en")));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLAnnotationAssertionAxiom(
                fixture.data.getRDFSLabel(), samePropDup.getIRI(), fixture.data.getOWLLiteral("Gamma 2", "en")));

        StructuralQcService.Result result = StructuralQcService.evaluate(
                fixture.root, Set.of(fixture.root), Set.of(), Map.of(), true);
        Map<String, Object> multi = checks(result).stream()
                .filter(row -> "multiple_labels".equals(row.get("id"))).findFirst().orElseThrow();
        assertEquals(2, multi.get("count"));
        assertTrue(result.gatingIdentities().stream().noneMatch(id -> id.contains("Mirrored")));
        assertTrue(result.gatingIdentities().stream().anyMatch(id -> id.contains("Conflicting")));
        assertTrue(result.gatingIdentities().stream().anyMatch(id -> id.contains("SamePropDup")));
    }

    @Test
    void excludesSkosAltHiddenLabelsAndNonDefinitionRdfsCommentSubproperties() throws Exception {
        Fixture fixture = fixture();
        var skosPref = fixture.data.getOWLAnnotationProperty(IRI.create(EntityVocabulary.SKOS_PREF_LABEL));
        var skosAlt = fixture.data.getOWLAnnotationProperty(IRI.create(EntityVocabulary.SKOS_ALT_LABEL));
        var skosHidden = fixture.data.getOWLAnnotationProperty(IRI.create(EntityVocabulary.SKOS_HIDDEN_LABEL));
        var contact = fixture.data.getOWLAnnotationProperty(IRI.create("https://example.org/test#contact"));
        var elucidation = fixture.data.getOWLAnnotationProperty(IRI.create("https://example.org/test#elucidation"));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLSubAnnotationPropertyOfAxiom(
                skosAlt, fixture.data.getRDFSLabel()));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLSubAnnotationPropertyOfAxiom(
                skosHidden, fixture.data.getRDFSLabel()));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLSubAnnotationPropertyOfAxiom(
                contact, fixture.data.getRDFSComment()));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLSubAnnotationPropertyOfAxiom(
                elucidation, fixture.data.getRDFSComment()));

        var factory = fixture.data.getOWLClass(IRI.create("https://example.org/test#Factory"));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLDeclarationAxiom(factory));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLAnnotationAssertionAxiom(
                skosPref, factory.getIRI(), fixture.data.getOWLLiteral("Factory", "en")));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLAnnotationAssertionAxiom(
                skosAlt, factory.getIRI(), fixture.data.getOWLLiteral("IndustrialPlant", "en")));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLAnnotationAssertionAxiom(
                elucidation, factory.getIRI(), fixture.data.getOWLLiteral("A manufacturing facility.", "en")));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLAnnotationAssertionAxiom(
                elucidation, contact.getIRI(), fixture.data.getOWLLiteral("Contact metadata.", "en")));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLAnnotationAssertionAxiom(
                elucidation, elucidation.getIRI(), fixture.data.getOWLLiteral("Short elucidation.", "en")));

        Set<OWLOntology> closure = Set.of(fixture.root);
        Set<String> labelProps = EntityVocabulary.resolveLabelProperties(closure, EntityVocabulary.PolicyHints.NONE);
        Set<String> defProps = EntityVocabulary.resolveDefinitionProperties(closure, EntityVocabulary.PolicyHints.NONE);
        assertTrue(labelProps.contains(EntityVocabulary.SKOS_PREF_LABEL));
        assertTrue(!labelProps.contains(EntityVocabulary.SKOS_ALT_LABEL));
        assertTrue(!labelProps.contains(EntityVocabulary.SKOS_HIDDEN_LABEL));
        assertTrue(defProps.contains(elucidation.getIRI().toString()));
        assertTrue(!defProps.contains(contact.getIRI().toString()));

        StructuralQcService.Result result = StructuralQcService.evaluate(
                fixture.root, closure, Set.of(), Map.of(), true);
        assertNull(checks(result).stream().filter(row -> "multiple_labels".equals(row.get("id")))
                .findFirst().orElse(null));
        assertNull(checks(result).stream().filter(row -> "missing_definition".equals(row.get("id")))
                .findFirst().orElse(null));
    }

    @Test
    void discoversSynonymsNotesExamplesPreferredDefinitionAndReplacedByNeutrally() throws Exception {
        Fixture fixture = fixture();
        var synProp = fixture.data.getOWLAnnotationProperty(IRI.create("https://custom.example/meta/TERM_101"));
        var noteProp = fixture.data.getOWLAnnotationProperty(IRI.create("https://custom.example/meta/explanatoryNote"));
        var exProp = fixture.data.getOWLAnnotationProperty(IRI.create("https://custom.example/meta/usageExample"));
        var defProp = fixture.data.getOWLAnnotationProperty(IRI.create("https://custom.example/meta/TERM_202"));
        var repProp = fixture.data.getOWLAnnotationProperty(IRI.create("https://custom.example/meta/TERM_303"));
        for (var p : List.of(synProp, noteProp, exProp, defProp, repProp)) {
            fixture.manager.addAxiom(fixture.root, fixture.data.getOWLDeclarationAxiom(p));
        }
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLAnnotationAssertionAxiom(
                fixture.data.getRDFSLabel(), synProp.getIRI(), fixture.data.getOWLLiteral("exact synonym", "en")));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLAnnotationAssertionAxiom(
                fixture.data.getRDFSLabel(), defProp.getIRI(), fixture.data.getOWLLiteral("natural language definition", "en")));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLAnnotationAssertionAxiom(
                fixture.data.getRDFSLabel(), repProp.getIRI(), fixture.data.getOWLLiteral("term replaced by", "en")));

        Set<OWLOntology> closure = Set.of(fixture.root);
        assertTrue(EntityVocabulary.resolveSynonymProperties(closure, EntityVocabulary.PolicyHints.NONE)
                .contains(synProp.getIRI().toString()));
        assertTrue(EntityVocabulary.resolveNoteProperties(closure).contains(noteProp.getIRI().toString()));
        assertTrue(EntityVocabulary.resolveExampleProperties(closure).contains(exProp.getIRI().toString()));
        assertEquals(defProp.getIRI().toString(),
                EntityVocabulary.preferredDefinitionProperty(closure, EntityVocabulary.PolicyHints.NONE));
        assertEquals(repProp.getIRI().toString(),
                EntityVocabulary.resolveReplacedByProperty(closure, EntityVocabulary.PolicyHints.NONE));

        // Plain ontology without custom replacement property falls back to DCMI dcterms:isReplacedBy
        OWLOntology plain = fixture.manager.createOntology(IRI.create("https://custom.example/plain"));
        assertEquals(EntityVocabulary.DCTERMS_IS_REPLACED_BY,
                EntityVocabulary.resolveReplacedByProperty(Set.of(plain), EntityVocabulary.PolicyHints.NONE));
    }

    @Test
    void emitsWarnSeverityAndSupportsOptInSmellGatingViaSeverityOverrides() throws Exception {
        Fixture fixture = fixture();
        var a = fixture.data.getOWLClass(IRI.create("https://example.org/test#PlaceholderCls"));
        var defProp = fixture.data.getOWLAnnotationProperty(IRI.create(EntityVocabulary.SKOS_DEFINITION));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLDeclarationAxiom(a));
        label(fixture, a, "Placeholder");
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLAnnotationAssertionAxiom(
                defProp, a.getIRI(), fixture.data.getOWLLiteral("TODO", "en")));

        // Default run: opted-out smells do not run
        StructuralQcService.Result baseline = StructuralQcService.evaluate(
                fixture.root, Set.of(fixture.root), Set.of(), Map.of(), false);
        assertEquals(QcStageVerdict.PASS, baseline.execution().verdict());

        // Opt-in smell via severityOverrides -> runs and gates as error
        StructuralQcService.Result gated = StructuralQcService.evaluate(
                fixture.root, Set.of(fixture.root), Set.of(),
                Map.of("placeholder_definition", "error"), false);
        assertEquals(QcStageVerdict.FAIL, gated.execution().verdict());
        assertTrue(gated.gatingIdentities().stream()
                .anyMatch(id -> id.startsWith("placeholder_definition|")));

        // Disabled smell is skipped even if listed in severityOverrides
        StructuralQcService.Result disabledSmell = StructuralQcService.evaluate(
                fixture.root, Set.of(fixture.root), Set.of("placeholder_definition"),
                Map.of("placeholder_definition", "error"), false);
        assertEquals(QcStageVerdict.PASS, disabledSmell.execution().verdict());

        // Structural warning checks emit "warn" severity
        var unlabeled = fixture.data.getOWLClass(IRI.create("https://example.org/test#UnlabeledWarn"));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLDeclarationAxiom(unlabeled));
        StructuralQcService.Result warned = StructuralQcService.evaluate(
                fixture.root, Set.of(fixture.root), Set.of(), Map.of(), false);
        assertEquals("warn", checks(warned).stream()
                .filter(c -> "missing_label".equals(c.get("id")))
                .findFirst().orElseThrow().get("severity"));
    }

    @Test
    void ignoresRedeclaredImportedStubsAndCaseOnlyCrossPropertyLabels() throws Exception {
        Fixture fixture = fixture();
        IRI importIri = IRI.create("https://example.org/upstream-core/");
        OWLOntology imported = fixture.manager.createOntology(importIri);
        var importedCls = fixture.data.getOWLClass(IRI.create(importIri + "PlannedProcess"));
        fixture.manager.addAxiom(imported, fixture.data.getOWLDeclarationAxiom(importedCls));
        fixture.manager.addAxiom(imported, fixture.data.getOWLAnnotationAssertionAxiom(
                fixture.data.getRDFSLabel(), importedCls.getIRI(),
                fixture.data.getOWLLiteral("planned process", "en")));
        fixture.manager.applyChange(new AddImport(fixture.root,
                fixture.data.getOWLImportsDeclaration(importIri)));

        // Redundant local stub declaration of imported entity (like Protégé/MLLO.rdf)
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLDeclarationAxiom(importedCls));

        // Local owned class with case-only cross-property label variants -> NOT multiple_labels
        var local = fixture.data.getOWLClass(IRI.create("https://example.org/test#AbsorbanceUnit"));
        var skosPref = fixture.data.getOWLAnnotationProperty(IRI.create(EntityVocabulary.SKOS_PREF_LABEL));
        var defProp = fixture.data.getOWLAnnotationProperty(IRI.create(EntityVocabulary.SKOS_DEFINITION));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLDeclarationAxiom(local));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLSubClassOfAxiom(local, importedCls));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLAnnotationAssertionAxiom(
                fixture.data.getRDFSLabel(), local.getIRI(),
                fixture.data.getOWLLiteral("Absorbance Unit", "en")));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLAnnotationAssertionAxiom(
                skosPref, local.getIRI(),
                fixture.data.getOWLLiteral("absorbance unit", "en")));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLAnnotationAssertionAxiom(
                defProp, local.getIRI(),
                fixture.data.getOWLLiteral("A unit for absorbance.", "en")));

        // Owned unlabeled class MUST still be flagged
        var localUnlabeled = fixture.data.getOWLClass(IRI.create("https://example.org/test#OwnedUnlabeled"));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLDeclarationAxiom(localUnlabeled));

        StructuralQcService.InspectionResult inspected = StructuralQcService.inspect(
                fixture.root, Set.of(fixture.root, imported), false, List.of(), 25, false);
        Map<String, Map<String, Object>> byId = new java.util.LinkedHashMap<>();
        for (Map<String, Object> c : inspected.checksJson()) {
            byId.put(String.valueOf(c.get("id")), c);
        }
        assertEquals(1, byId.get("missing_label").get("count"));
        assertEquals(1, byId.get("missing_definition").get("count"));
        assertEquals(0, byId.get("multiple_labels").get("count"));
        assertEquals(1, byId.get("isolated_class").get("count"));
    }

    @Test
    void inspectHonorsPolicyDisabledChecksAndSeverityOverrides() throws Exception {
        Fixture fixture = fixture();
        var parent = fixture.data.getOWLClass(IRI.create("https://example.org/test#Parent"));
        var child = fixture.data.getOWLClass(IRI.create("https://example.org/test#Child"));
        var prop = fixture.data.getOWLObjectProperty(IRI.create("https://example.org/test#rel"));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLDeclarationAxiom(parent));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLDeclarationAxiom(child));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLDeclarationAxiom(prop));
        // Redundant SubClassOf alongside EquivalentClass
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLSubClassOfAxiom(child, parent));
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLEquivalentClassesAxiom(
                child,
                fixture.data.getOWLObjectIntersectionOf(
                        parent,
                        fixture.data.getOWLObjectSomeValuesFrom(prop, parent))));

        PolicyGovernanceConfig.StructuralSettings settings = new PolicyGovernanceConfig.StructuralSettings(
                Set.of("missing_label", "redundant_subclass_axiom"),
                Map.of("missing_definition", "error"));

        StructuralQcService.InspectionResult inspected = StructuralQcService.inspect(
                fixture.root, Set.of(fixture.root), false, List.of(), 25, true,
                EntityVocabulary.PolicyHints.NONE, settings);
        Map<String, Map<String, Object>> byId = new java.util.LinkedHashMap<>();
        for (Map<String, Object> c : inspected.checksJson()) {
            byId.put(String.valueOf(c.get("id")), c);
        }
        assertFalse(byId.containsKey("missing_label"),
                "Policy-disabled structural check must be skipped on default inspect");
        assertFalse(byId.containsKey("redundant_subclass_axiom"),
                "Policy-disabled modeling smell must be skipped on default inspect");
        assertEquals("error", byId.get("missing_definition").get("severity"),
                "Policy severity_override must apply to structural check");
        assertEquals(2, inspected.policyEffects().size());
        assertEquals("validation.structural.disabled", inspected.policyEffects().get(0).get("rule"));
        assertEquals("skipped", inspected.policyEffects().get(0).get("effect"));
        assertEquals(List.of("missing_label", "redundant_subclass_axiom"),
                inspected.policyEffects().get(0).get("items"));
        assertEquals("validation.structural.severity_overrides",
                inspected.policyEffects().get(1).get("rule"));
        assertEquals("severity_overridden", inspected.policyEffects().get(1).get("effect"));
        assertEquals(List.of("missing_definition=error"),
                inspected.policyEffects().get(1).get("items"));

        // Even when explicitly listed in checks, policy-disabled checks remain suppressed
        StructuralQcService.InspectionResult explicit = StructuralQcService.inspect(
                fixture.root, Set.of(fixture.root), false, List.of("redundant_subclass_axiom"),
                25, true, EntityVocabulary.PolicyHints.NONE, settings);
        assertEquals(0, explicit.checksJson().size());
        assertEquals(1, explicit.policyEffects().size());
        assertEquals(List.of("redundant_subclass_axiom"), explicit.policyEffects().get(0).get("items"));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> checks(StructuralQcService.Result result) {
        return (List<Map<String, Object>>) result.execution().details().get("checks");
    }

    private static void label(Fixture fixture, org.semanticweb.owlapi.model.OWLEntity entity,
            String value) {
        fixture.manager.addAxiom(fixture.root, fixture.data.getOWLAnnotationAssertionAxiom(
                fixture.data.getRDFSLabel(), entity.getIRI(), fixture.data.getOWLLiteral(value, "en")));
    }

    private static Fixture fixture() throws Exception {
        var manager = OWLManager.createOWLOntologyManager();
        OWLOntology root = manager.createOntology(IRI.create("https://example.org/test"));
        return new Fixture(manager, root, manager.getOWLDataFactory());
    }

    private record Fixture(org.semanticweb.owlapi.model.OWLOntologyManager manager,
            OWLOntology root, org.semanticweb.owlapi.model.OWLDataFactory data) {
    }
}
