package io.github.hakjuoh.protege_mcp.core.qc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticweb.HermiT.ReasonerFactory;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.reasoner.OWLReasoner;
import org.semanticweb.owlapi.reasoner.OWLReasonerConfiguration;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;

import io.github.hakjuoh.protege_mcp.contracts.GateStatus;
import io.github.hakjuoh.protege_mcp.core.workspace.FilesystemProjectWorkspace;

class DualCqAndEntailmentCacheTest {

    private static final String KEY_HEX =
            "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff";
    private static final String WRONG_KEY_HEX =
            "ffeeddccbbaa99887766554433221100ffeeddccbbaa99887766554433221100";

    private static String policy() {
        return """
                plugin_version: '>=0.9.0'
                project_id: dual-cq-cache
                root_ontology: https://example.org/ont
                interoperability:
                  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9
                  root_artifact: ontology.ttl
                  metadata:
                    format: ro-crate-1.1
                    path: ro-crate-metadata.json
                  canonicalization:
                    algorithm: RDFC-1.0
                    hash: SHA-256
                    scope: root-ontology
                prefixes:
                  ex: https://example.org/ont#
                validation:
                  required_stages: [interoperability, cqs]
                  competency_questions:
                    convention: robot-sparql-dir
                    path: cqs
                    graph_mode: both
                """;
    }

    private static String roCrate() {
        return """
                {
                  "@context": "https://w3id.org/ro/crate/1.1/context",
                  "@graph": [
                    {"@id": "ro-crate-metadata.json", "@type": "CreativeWork", "about": {"@id": "./"}, "conformsTo": {"@id": "https://w3id.org/ro/crate/1.1"}},
                    {"@id": "./", "@type": "Dataset", "name": "Dual CQ", "description": "Dual CQ", "datePublished": "2026-12-09", "license": "https://creativecommons.org/licenses/by/4.0/", "identifier": "dual-cq-cache", "conformsTo": [{"@id": "https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9"}], "mainEntity": {"@id": "ontology.ttl"}, "hasPart": [{"@id": "ontology.ttl"}]},
                    {"@id": "https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9", "@type": "CreativeWork", "name": "Profile"},
                    {"@id": "ontology.ttl", "@type": "File", "encodingFormat": "text/turtle", "about": {"@id": "https://example.org/ont"}},
                    {"@id": "https://example.org/ont", "@type": "Dataset", "conformsTo": {"@id": "https://www.w3.org/TR/owl2-overview/"}}
                  ]
                }
                """;
    }

    private static String ontologyTtl(String extraBatch) {
        return """
                @prefix : <https://example.org/ont#> .
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                <https://example.org/ont> a owl:Ontology ;
                  owl:versionIRI <https://example.org/ont/1.0.0> .
                :Batch a owl:Class .
                :Spec a owl:Class .
                :satisfiesRequirement a owl:ObjectProperty .
                :CompliantBatch a owl:Class ;
                  owl:equivalentClass [
                    a owl:Class ;
                    owl:intersectionOf ( :Batch [ a owl:Restriction ; owl:onProperty :satisfiesRequirement ; owl:someValuesFrom :Spec ] )
                  ] .
                :spec1 a :Spec .
                :batchA a :Batch ; :satisfiesRequirement :spec1 .
                """ + extraBatch;
    }

    @Test
    void dualCqComputesInferredDeltaAcrossAssertedAndEntailedGraphs(@TempDir Path dir)
            throws Exception {
        Files.createDirectories(dir.resolve(".protege-mcp"));
        Files.createDirectories(dir.resolve("cqs"));
        Files.writeString(dir.resolve("ontology.ttl"), ontologyTtl(""));
        Files.writeString(dir.resolve("ro-crate-metadata.json"), roCrate());
        Files.writeString(dir.resolve("cqs/cq-compliant.rq"), """
                # id: cq-compliant
                # text: Which batches are inferred compliant?
                # expected: count >= 1
                PREFIX ex: <https://example.org/ont#>
                SELECT ?b WHERE { ?b a ex:CompliantBatch }
                """);
        Path policyPath = dir.resolve(".protege-mcp/project.yaml");
        Files.writeString(policyPath, policy());

        AtomicInteger reasonerCalls = new AtomicInteger();
        OWLReasonerFactory countingHermiT = new CountingReasonerFactory(new ReasonerFactory(), reasonerCalls);
        HeadlessProjectQcService.Options opts = new HeadlessProjectQcService.Options(
                GraphMode.BOTH, false);

        HeadlessProjectQcService.Result cold = HeadlessProjectQcService.run(
                new FilesystemProjectWorkspace(policyPath), countingHermiT, 25,
                LocalDate.now(ZoneOffset.UTC), opts);
        assertEquals(GateStatus.PASS, cold.report().gate(), () -> String.valueOf(cold.output()));
        assertEquals(1, reasonerCalls.get());

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> stages = (List<Map<String, Object>>) cold.output().get("stages");
        Map<String, Object> cqsStage = stages.stream()
                .filter(s -> "cqs".equals(s.get("stage"))).findFirst().orElseThrow();
        @SuppressWarnings("unchecked")
        Map<String, Object> cqsDetails = (Map<String, Object>) cqsStage.get("details");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> questions = (List<Map<String, Object>>) cqsDetails.get("questions");
        Map<String, Object> cq = questions.get(0);
        assertEquals(0L, ((Number) cq.get("asserted_count")).longValue());
        assertEquals(1L, ((Number) cq.get("entailed_count")).longValue());
        assertEquals(1L, ((Number) cq.get("inferred_delta")).longValue());
        assertEquals(false, cq.get("asserted_passed"));
        assertEquals(true, cq.get("entailed_passed"));

        // Ontology drift reflects updated entailed count
        Files.writeString(dir.resolve("ontology.ttl"),
                ontologyTtl(":batchB a :Batch ; :satisfiesRequirement :spec1 .\n"));
        HeadlessProjectQcService.Result drifted = HeadlessProjectQcService.run(
                new FilesystemProjectWorkspace(policyPath), countingHermiT, 25,
                LocalDate.now(ZoneOffset.UTC), opts);
        assertEquals(GateStatus.PASS, drifted.report().gate());
        assertEquals(2, reasonerCalls.get());
    }

    private static final class CountingReasonerFactory implements OWLReasonerFactory {
        private final OWLReasonerFactory delegate;
        private final AtomicInteger calls;

        CountingReasonerFactory(OWLReasonerFactory delegate, AtomicInteger calls) {
            this.delegate = delegate;
            this.calls = calls;
        }

        @Override
        public String getReasonerName() {
            return delegate.getReasonerName();
        }

        @Override
        public OWLReasoner createNonBufferingReasoner(OWLOntology ontology) {
            calls.incrementAndGet();
            return delegate.createNonBufferingReasoner(ontology);
        }

        @Override
        public OWLReasoner createReasoner(OWLOntology ontology) {
            calls.incrementAndGet();
            return delegate.createReasoner(ontology);
        }

        @Override
        public OWLReasoner createNonBufferingReasoner(OWLOntology ontology,
                OWLReasonerConfiguration config) {
            calls.incrementAndGet();
            return delegate.createNonBufferingReasoner(ontology, config);
        }

        @Override
        public OWLReasoner createReasoner(OWLOntology ontology, OWLReasonerConfiguration config) {
            calls.incrementAndGet();
            return delegate.createReasoner(ontology, config);
        }
    }
}
