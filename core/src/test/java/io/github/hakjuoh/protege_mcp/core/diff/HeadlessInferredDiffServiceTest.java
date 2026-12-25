package io.github.hakjuoh.protege_mcp.core.diff;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticweb.HermiT.ReasonerFactory;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;

class HeadlessInferredDiffServiceTest {

    private static final String NS = "https://example.org/hdiff#";

    @TempDir
    Path temp;

    @Test
    @SuppressWarnings("unchecked")
    void evaluatesInferredAndBothModesWithPolicyStageDeltasAndOwnership() throws Exception {
        OWLOntologyManager lm = OWLManager.createOWLOntologyManager();
        OWLOntologyManager rm = OWLManager.createOWLOntologyManager();
        OWLOntology left = lm.createOntology(IRI.create("https://example.org/hdiff"));
        OWLOntology right = rm.createOntology(IRI.create("https://example.org/hdiff"));
        OWLDataFactory ldf = lm.getOWLDataFactory();
        OWLDataFactory rdf = rm.getOWLDataFactory();
        OWLClass lDog = ldf.getOWLClass(IRI.create(NS + "Dog"));
        OWLClass lAnimal = ldf.getOWLClass(IRI.create(NS + "Animal"));
        lm.addAxiom(left, ldf.getOWLDeclarationAxiom(lDog));
        lm.addAxiom(left, ldf.getOWLDeclarationAxiom(lAnimal));
        OWLClass rDog = rdf.getOWLClass(IRI.create(NS + "Dog"));
        OWLClass rAnimal = rdf.getOWLClass(IRI.create(NS + "Animal"));
        rm.addAxiom(right, rdf.getOWLDeclarationAxiom(rDog));
        rm.addAxiom(right, rdf.getOWLDeclarationAxiom(rAnimal));
        rm.addAxiom(right, rdf.getOWLSubClassOfAxiom(rDog, rAnimal));

        Files.writeString(temp.resolve("root.ttl"), """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                <https://example.org/hdiff> a owl:Ontology .
                """);
        Files.writeString(temp.resolve("ro-crate-metadata.json"),
                "{\"@context\":\"https://w3id.org/ro/crate/1.1/context\",\"@graph\":["
                        + "{\"@id\":\"ro-crate-metadata.json\",\"@type\":\"CreativeWork\","
                        + "\"about\":{\"@id\":\"./\"},"
                        + "\"conformsTo\":{\"@id\":\"https://w3id.org/ro/crate/1.1\"}},"
                        + "{\"@id\":\"./\",\"@type\":\"Dataset\","
                        + "\"name\":\"Diff test\",\"description\":\"Diff test\","
                        + "\"datePublished\":\"2026-07-19\",\"license\":\"https://opensource.org/licenses/MIT\","
                        + "\"identifier\":\"hdiff-test\","
                        + "\"conformsTo\":[{\"@id\":\"https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9\"}],"
                        + "\"mainEntity\":{\"@id\":\"root.ttl\"},\"hasPart\":{\"@id\":\"root.ttl\"}},"
                        + "{\"@id\":\"https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9\","
                        + "\"@type\":\"CreativeWork\",\"name\":\"Profile\"},"
                        + "{\"@id\":\"root.ttl\",\"@type\":\"File\",\"encodingFormat\":\"text/turtle\","
                        + "\"about\":{\"@id\":\"https://example.org/hdiff\"}},"
                        + "{\"@id\":\"https://example.org/hdiff\",\"@type\":\"Dataset\","
                        + "\"conformsTo\":{\"@id\":\"https://www.w3.org/TR/owl2-overview/\"}}]}");
        Files.writeString(temp.resolve("inv.rq"),
                "# id: no-animal-sub\n# include_inferred: false\n"
                        + "SELECT ?s WHERE { ?s <http://www.w3.org/2000/01/rdf-schema#subClassOf> <"
                        + NS + "Animal> }\n");
        Path policyPath = temp.resolve("project.yaml");
        Files.writeString(policyPath, """
                plugin_version: '>=0.9.0'
                project_id: hdiff-test
                root_ontology: https://example.org/hdiff
                interoperability:
                  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9
                  root_artifact: root.ttl
                  metadata: {path: ro-crate-metadata.json, format: ro-crate-1.1}
                  canonicalization: {algorithm: RDFC-1.0, hash: SHA-256, scope: root-ontology}
                modules:
                  - ontology_iri: https://example.org/hdiff
                    path: root.ttl
                    owned_namespaces: ['https://example.org/hdiff#']
                validation:
                  required_stages: [invariants, governance]
                  invariants:
                    paths: [inv.rq]
                """);
        ProjectPolicy policy = ProjectPolicyLoader.load(policyPath, null, null, null, true);
        assertTrue(policy.valid(), policy.issues()::toString);

        Map<String, Object> both = HeadlessInferredDiffService.evaluate(
                left, right, false, "both", new ReasonerFactory(), policy,
                List.of(), false, 60_000, 25);
        assertEquals("both", both.get("mode"));
        assertFalse((Boolean) both.get("identical"));
        Map<String, Object> inferred = (Map<String, Object>) both.get("inferred");
        Map<String, Object> subsumption = (Map<String, Object>) inferred.get("subsumption");
        assertEquals(1, ((Map<String, Object>) subsumption.get("gained")).get("count"));
        Map<String, Object> deltas = (Map<String, Object>) both.get("stage_deltas");
        assertEquals(true, deltas.get("available"));
        Map<String, Object> invDelta = (Map<String, Object>) deltas.get("invariants");
        assertEquals(1, ((Map<String, Object>) invDelta.get("entered")).get("count"));
        Map<String, Object> govDelta = (Map<String, Object>) deltas.get("governance");
        assertEquals("policy_rules_only", govDelta.get("scope"));

        Map<String, Object> truncated = HeadlessInferredDiffService.evaluate(
                left, right, true, "inferred", new ReasonerFactory(), null,
                List.of("https://missing.example/dep.owl"), true, 60_000, 25);
        assertEquals("potentially_breaking",
                ((Map<String, Object>) truncated.get("compatibility")).get("classification"));

        assertThrows(IllegalArgumentException.class, () -> HeadlessInferredDiffService.evaluate(
                left, right, false, "asserted", null, policy, List.of(), false, 60_000, 25));

        Map<String, Object> timedOut = HeadlessInferredDiffService.evaluate(
                left, right, false, "inferred", new ReasonerFactory(), null,
                List.of(), false, -1, 25);
        assertEquals("potentially_breaking",
                ((Map<String, Object>) timedOut.get("compatibility")).get("classification"));
    }
}
