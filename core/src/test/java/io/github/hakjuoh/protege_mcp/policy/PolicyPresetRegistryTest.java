package io.github.hakjuoh.protege_mcp.policy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.core.qc.InvariantQcService;
import io.github.hakjuoh.protege_mcp.core.qc.QcStageVerdict;
import io.github.hakjuoh.protege_mcp.core.qc.QuerySnapshot;

class PolicyPresetRegistryTest {

    @Test
    void loadsBuiltinGeneralOboAndIofPresets() {
        PolicyPresetRegistry.RegistrySnapshot snapshot = PolicyPresetRegistry.load(null, null);
        assertTrue(snapshot.warnings().isEmpty(), () -> "warnings: " + snapshot.warnings());
        assertEquals(List.of("general", "obo", "iof"), snapshot.availableIds());

        PolicyPreset obo = snapshot.find("obo").orElseThrow();
        assertEquals("EL", obo.owlProfile());
        assertEquals("ontology-edit.owl", obo.defaultRootArtifact());
        assertEquals(List.of(), obo.annotations().get("required_languages"));
        assertEquals("owl:deprecated", obo.lifecycle().get("deprecated_property"));
        assertEquals("obo:IAO_0100001", obo.lifecycle().get("replaced_by_property"));

        PolicyPreset iof = snapshot.find("iof").orElseThrow();
        assertEquals("DL", iof.owlProfile());
        assertEquals("ontology.rdf", iof.defaultRootArtifact());
        assertEquals("https://spec.industrialontologies.org/ontology/annotation/",
                iof.prefixes().get("iof-av"));
        assertEquals("https://spec.industrialontologies.org/ontology/individual/",
                iof.prefixes().get("iof-ind"));
        assertEquals(List.of("en-US"), iof.annotations().get("required_languages"));
        assertEquals("iof-av:maturity", iof.lifecycle().get("status_property"));
        assertTrue(iof.recommendedInvariants().size() >= 4);
        String nonPrimQuery = iof.recommendedInvariants().stream()
                .filter(i -> "iof-non-primitive-requires-fol-and-semiformal".equals(i.id()))
                .findFirst().orElseThrow().query();
        assertTrue(nonPrimQuery.contains("https://spec.industrialontologies.org/ontology/annotation/"));
        assertTrue(nonPrimQuery.contains("iof-av:firstOrderLogicDefinition"));
        assertTrue(nonPrimQuery.contains("iof-av:semiFormalNaturalLanguageDefinition"));
        String primQuery = iof.recommendedInvariants().stream()
                .filter(i -> "iof-primitive-requires-is-primitive-and-rationale".equals(i.id()))
                .findFirst().orElseThrow().query();
        assertTrue(primQuery.contains("iof-av:isPrimitive"));
        assertTrue(primQuery.contains("iof-av:primitiveRationale"));
        assertTrue(primQuery.contains("iof-av:firstOrderLogicDefinition"));
    }

    @Test
    void iofRecommendedInvariantsPassOfficialIof2ExcerptWithImportedBfoAndCatchViolations()
            throws Exception {
        PolicyPreset iof = PolicyPresetRegistry.load(null, null).find("iof").orElseThrow();
        List<InvariantQcService.Invariant> invariants = iof.recommendedInvariants().stream()
                .map(inv -> new InvariantQcService.Invariant(
                        inv.id(), inv.description(), "error", inv.query(), false))
                .toList();

        String conformantTtl = """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                @prefix xsd: <http://www.w3.org/2001/XMLSchema#> .
                @prefix bfo: <http://purl.obolibrary.org/obo/> .
                @prefix iof-av: <https://spec.industrialontologies.org/ontology/annotation/> .
                @prefix iof-constr: <https://spec.industrialontologies.org/ontology/construct/> .
                @prefix iof-ind: <https://spec.industrialontologies.org/ontology/individual/> .

                <https://spec.industrialontologies.org/ontology/core/Core/> a owl:Ontology ;
                  iof-av:maturity iof-ind:Released .

                # Imported BFO 2020 class without IOF annotations must not trigger false positives.
                bfo:BFO_0000001 a owl:Class ;
                  rdfs:label "entity" .

                # Conformant primitive IOF class
                iof-constr:MaterialArtifact a owl:Class ;
                  rdfs:subClassOf bfo:BFO_0000001 ;
                  rdfs:label "material artifact"@en-US ;
                  iof-av:naturalLanguageDefinition "object that is deliberately created to have a certain function"@en-US ;
                  iof-av:isPrimitive "true"^^xsd:boolean ;
                  iof-av:primitiveRationale "Necessary and sufficient conditions for deliberate creation are not formalizable in OWL." .

                # Conformant non-primitive (defined) IOF class
                iof-constr:Agent a owl:Class ;
                  rdfs:label "agent"@en-US ;
                  owl:equivalentClass [ a owl:Class ; owl:intersectionOf ( bfo:BFO_0000001 iof-constr:MaterialArtifact ) ] ;
                  iof-av:naturalLanguageDefinition "entity that has an agent role"@en-US ;
                  iof-av:semiFormalNaturalLanguageDefinition "every instance of 'agent' is defined as exactly an instance of 'entity' that..." ;
                  iof-av:firstOrderLogicDefinition "Agent(x) <-> Entity(x) & exists r (AgentRole(r) & hasRole(x, r))" .
                """;

        OWLOntologyManager mgr = OWLManager.createOWLOntologyManager();
        OWLOntology okOnt = mgr.loadOntologyFromOntologyDocument(
                new ByteArrayInputStream(conformantTtl.getBytes(StandardCharsets.UTF_8)));
        InvariantQcService.Result okResult = InvariantQcService.evaluate(
                QuerySnapshot.capture(okOnt, java.util.Set.of(okOnt), iof.prefixes()),
                invariants, 20, 10_000);
        assertEquals(QcStageVerdict.PASS, okResult.execution().verdict(),
                () -> "Expected 0 violations on conformant IOF 2.0 excerpt, got: "
                        + okResult.execution().details());

        // Missing primitiveRationale on an owned primitive class must be caught.
        String badTtl = conformantTtl + """
                iof-constr:IncompletePrimitive a owl:Class ;
                  rdfs:label "incomplete primitive"@en-US ;
                  iof-av:naturalLanguageDefinition "missing rationale"@en-US ;
                  iof-av:isPrimitive "true"^^xsd:boolean .
                """;
        OWLOntologyManager badMgr = OWLManager.createOWLOntologyManager();
        OWLOntology badOnt = badMgr.loadOntologyFromOntologyDocument(
                new ByteArrayInputStream(badTtl.getBytes(StandardCharsets.UTF_8)));
        InvariantQcService.Result badResult = InvariantQcService.evaluate(
                QuerySnapshot.capture(badOnt, java.util.Set.of(badOnt), iof.prefixes()),
                invariants, 20, 10_000);
        assertEquals(QcStageVerdict.FAIL, badResult.execution().verdict(),
                () -> "Expected violation for missing primitiveRationale: " + badResult.execution().details());
    }

    @Test
    void projectLocalPresetOverridesUserAndBuiltinAndInvalidFilesFailClosed(
            @TempDir Path temp) throws Exception {
        Path userDir = temp.resolve("user-presets");
        Path projectRoot = temp.resolve("project");
        Path projectDir = projectRoot.resolve(".protege-mcp").resolve("policy-presets");
        Files.createDirectories(userDir);
        Files.createDirectories(projectDir);

        Files.writeString(userDir.resolve("custom.yaml"), """
                preset_version: 1
                id: custom
                display_name: User Custom
                description: From user dir
                default_root_artifact: user.ttl
                owl_profile: EL
                """);

        Files.writeString(projectDir.resolve("custom.yaml"), """
                preset_version: 1
                id: custom
                display_name: Project Custom
                description: From project dir
                default_root_artifact: project.ttl
                owl_profile: QL
                """);

        // Invalid preset should be skipped with warning without breaking valid presets
        Files.writeString(projectDir.resolve("broken.yaml"), """
                preset_version: 1
                id: broken
                unknown_field: true
                """);

        PolicyPresetRegistry.RegistrySnapshot snapshot = PolicyPresetRegistry.load(userDir, projectRoot);
        Optional<PolicyPreset> custom = snapshot.find("custom");
        assertTrue(custom.isPresent());
        assertEquals("Project Custom", custom.get().displayName());
        assertEquals("QL", custom.get().owlProfile());
        assertEquals("project", custom.get().sourceKind());

        assertFalse(snapshot.find("broken").isPresent());
        assertTrue(snapshot.warnings().stream().anyMatch(w -> "preset_invalid".equals(w.code())));
        // Built-in presets remain available
        assertTrue(snapshot.find("general").isPresent());
        assertTrue(snapshot.find("obo").isPresent());
        assertTrue(snapshot.find("iof").isPresent());
    }
}
