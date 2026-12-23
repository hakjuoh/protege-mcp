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
                  profile: https://hakjuoh.github.io/protege-mcp/profiles/project-v1/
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
                  entailment_cache:
                    enabled: true
                    path: .protege-mcp/cache/entailments
                    key_env: PROTEGE_MCP_TEST_CACHE_KEY
                """;
    }

    private static String roCrate() {
        return """
                {
                  "@context": "https://w3id.org/ro/crate/1.1/context",
                  "@graph": [
                    {"@id": "ro-crate-metadata.json", "@type": "CreativeWork", "about": {"@id": "./"}, "conformsTo": {"@id": "https://w3id.org/ro/crate/1.1"}},
                    {"@id": "./", "@type": "Dataset", "name": "Dual CQ", "description": "Dual CQ", "datePublished": "2026-12-09", "license": "https://creativecommons.org/licenses/by/4.0/", "identifier": "dual-cq-cache", "conformsTo": [{"@id": "https://hakjuoh.github.io/protege-mcp/profiles/project-v1/"}], "mainEntity": {"@id": "ontology.ttl"}, "hasPart": [{"@id": "ontology.ttl"}]},
                    {"@id": "https://hakjuoh.github.io/protege-mcp/profiles/project-v1/", "@type": "CreativeWork", "name": "Profile"},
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
    void dualCqComputesInferredDeltaAndEncryptedCacheHitsInvalidatesAndDetectsTamper(@TempDir Path dir)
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
        EntailmentCacheKeyProvider keyProvider = EntailmentCacheKeyProvider.fromLookup(
                name -> "PROTEGE_MCP_TEST_CACHE_KEY".equals(name) ? KEY_HEX : null, null);
        HeadlessProjectQcService.Options opts = new HeadlessProjectQcService.Options(
                GraphMode.BOTH, false, keyProvider);

        // 1. Cold run: invokes reasoner, asserts asserted_count=0, entailed_count=1, delta=+1
        HeadlessProjectQcService.Result cold = HeadlessProjectQcService.run(
                new FilesystemProjectWorkspace(policyPath), countingHermiT, 25,
                LocalDate.now(ZoneOffset.UTC), opts);
        assertEquals(GateStatus.PASS, cold.report().gate(), () -> String.valueOf(cold.output()));
        assertEquals(1, reasonerCalls.get());
        assertEquals(false, cold.output().get("cache_hit"));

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

        // Byte-scan cache directory: zero plaintext secrets or ontology/entailment strings on disk
        Path cacheDir = dir.resolve(".protege-mcp/cache/entailments");
        List<Path> cacheFiles;
        try (Stream<Path> s = Files.list(cacheDir)) {
            cacheFiles = s.filter(p -> p.getFileName().toString().endsWith(".enc")).toList();
        }
        assertEquals(1, cacheFiles.size());
        String rawDisk = new String(Files.readAllBytes(cacheFiles.get(0)), StandardCharsets.ISO_8859_1);
        assertFalse(rawDisk.contains(KEY_HEX));
        assertFalse(rawDisk.contains("CompliantBatch"));
        assertFalse(rawDisk.contains("batchA"));

        // 2. Warm run: cache hit skips reasoner completely
        HeadlessProjectQcService.Result warm = HeadlessProjectQcService.run(
                new FilesystemProjectWorkspace(policyPath), countingHermiT, 25,
                LocalDate.now(ZoneOffset.UTC), opts);
        assertEquals(GateStatus.PASS, warm.report().gate());
        assertEquals(1, reasonerCalls.get(), "Warm cache hit must not re-invoke reasoner");
        assertEquals(true, warm.output().get("cache_hit"));

        // 3. Wrong key fails closed with GCM tag mismatch (GateStatus.ERROR)
        HeadlessProjectQcService.Options wrongKeyOpts = new HeadlessProjectQcService.Options(
                GraphMode.BOTH, false, EntailmentCacheKeyProvider.fromLookup(
                        name -> "PROTEGE_MCP_TEST_CACHE_KEY".equals(name) ? WRONG_KEY_HEX : null, null));
        HeadlessProjectQcService.Result wrongKeyRes = HeadlessProjectQcService.run(
                new FilesystemProjectWorkspace(policyPath), countingHermiT, 25,
                LocalDate.now(ZoneOffset.UTC), wrongKeyOpts);
        assertEquals(GateStatus.ERROR, wrongKeyRes.report().gate());

        // 4. Ontology drift invalidates cache -> misses and re-runs reasoner (count becomes 2)
        Files.writeString(dir.resolve("ontology.ttl"),
                ontologyTtl(":batchB a :Batch ; :satisfiesRequirement :spec1 .\n"));
        HeadlessProjectQcService.Result drifted = HeadlessProjectQcService.run(
                new FilesystemProjectWorkspace(policyPath), countingHermiT, 25,
                LocalDate.now(ZoneOffset.UTC), opts);
        assertEquals(GateStatus.PASS, drifted.report().gate());
        assertEquals(false, drifted.output().get("cache_hit"));
        assertEquals(2, reasonerCalls.get());

        // 5. 1-byte tamper in encrypted cache file fails closed with EntailmentCacheException
        List<Path> updatedFiles;
        try (Stream<Path> s = Files.list(cacheDir)) {
            updatedFiles = s.filter(p -> p.getFileName().toString().endsWith(".enc")).toList();
        }
        Path newest = updatedFiles.get(0);
        byte[] bytes = Files.readAllBytes(newest);
        bytes[bytes.length - 1] ^= 0x01;
        Files.write(newest, bytes);

        EncryptedEntailmentCache directCache = new EncryptedEntailmentCache(
                dir, EntailmentCacheConfig.fromPolicy(
                        io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader.load(
                                policyPath, null, null, null, true)),
                keyProvider);
        String keyName = newest.getFileName().toString().replace(".enc", "");
        EntailmentCacheException tamper = assertThrows(EntailmentCacheException.class,
                () -> directCache.get(keyName));
        assertEquals("cache_integrity_error", tamper.code());

        // 6. Oversized cache entry exceeding max_total_bytes fails closed without allocating heap
        EntailmentCacheConfig smallCap = new EntailmentCacheConfig(
                true, cacheDir, "PROTEGE_MCP_TEST_CACHE_KEY", null, 64, 65_536L);
        EncryptedEntailmentCache cappedCache = new EncryptedEntailmentCache(dir, smallCap, keyProvider);
        try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(newest.toFile(), "rw")) {
            raf.setLength(smallCap.maxTotalBytes() + 1L);
        }
        EntailmentCacheException oversized = assertThrows(EntailmentCacheException.class,
                () -> cappedCache.get(keyName));
        assertEquals("cache_entry_too_large", oversized.code());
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
