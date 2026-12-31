package io.github.hakjuoh.protege_mcp.core.headless;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticweb.HermiT.ReasonerFactory;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.formats.PrefixDocumentFormat;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.core.auth.Capability;

/**
 * End-to-end headless parity tests for {@code extract_module}, {@code transfer_axioms},
 * {@code rename_entities}, {@code save_ontology(ontology_iri=...)},
 * {@code semantic_diff(counts_by_axiom_type)}, and {@code validate_mappings(entity_check_side=...)}.
 */
class HeadlessRefactorAndModuleParityTest {

    private static final int MAX_IN = 2_000_000;
    private static final int MAX_OUT = 2_000_000;

    private static Set<String> allCaps() {
        Set<String> caps = new LinkedHashSet<>(HeadlessToolService.DEFAULT_CAPABILITIES);
        caps.add(Capability.ONTOLOGY_ADMIN.value());
        caps.add(Capability.ONTOLOGY_CURATE.value());
        caps.add(Capability.FILESYSTEM_PROJECT_READ.value());
        caps.add(Capability.FILESYSTEM_PROJECT_WRITE.value());
        return caps;
    }

    @Test
    @SuppressWarnings("unchecked")
    void endToEndModuleExtractTransferRenameTargetSaveDiffAndMappingValidation(@TempDir Path tempDir)
            throws Exception {
        Path policy = writeProject(tempDir);
        HeadlessToolService service = new HeadlessToolService(
                policy, new ReasonerFactory(), Clock.systemUTC());
        Set<String> caps = allCaps();

        // 1. extract_module into file with copy_prefixes=true preserves custom prefix
        Map<String, Object> exportedMod = service.execute("extract_module", Map.of(
                "signature", List.of("https://example.org/dom#Pump"),
                "module_type", "BOT",
                "iri", "https://example.org/mod-file",
                "path", "out/mod.ttl",
                "copy_prefixes", true),
                caps, MAX_IN, MAX_OUT);
        assertEquals(Boolean.TRUE, exportedMod.get("saved"));
        assertTrue(((Number) exportedMod.get("prefixes_copied")).intValue() >= 1);
        String modTtl = Files.readString(tempDir.resolve("out/mod.ttl"));
        assertTrue(modTtl.contains("https://example.org/dom#"),
                "exported module should contain source prefix bindings: " + modTtl);

        // 2. extract_module into workspace (becomes active, inherits prefixes)
        Map<String, Object> loadedMod = service.execute("extract_module", Map.of(
                "signature", List.of("https://example.org/dom#Pump"),
                "module_type", "BOT",
                "iri", "https://example.org/mod-ws",
                "copy_prefixes", true),
                caps, MAX_IN, MAX_OUT);
        assertEquals("workspace", loadedMod.get("loaded"));
        assertTrue(((Number) loadedMod.get("prefixes_copied")).intValue() >= 1);

        // 3. transfer_axioms with union filters[] + include_all_source_declarations into new ontology (keep_active=true)
        Map<String, Object> transferred = service.execute("transfer_axioms", Map.of(
                "action", "copy",
                "source_ontologies", List.of("https://example.org/root"),
                "new_ontology_iri", "https://example.org/ablation-c1",
                "keep_active", true,
                "filters", List.of(
                        Map.of("axiom_types", List.of("SubClassOf"), "class_expression_kind", "named_only"),
                        Map.of("annotation_properties", List.of("rdfs:label"))),
                "include_all_source_declarations", true,
                "copy_prefixes", true),
                caps, MAX_IN, MAX_OUT);
        assertEquals(Boolean.TRUE, transferred.get("created_new_ontology"));
        assertEquals("https://example.org/ablation-c1", transferred.get("target_ontology"));
        assertTrue(((Number) transferred.get("declarations_added")).intValue() >= 4,
                "all source declarations including IsolatedClass must be preserved");
        assertTrue(((Number) transferred.get("prefixes_copied")).intValue() >= 1);

        // 4. save_ontology(ontology_iri=...) saves non-active ablation ontology without switching active
        Map<String, Object> savedAblation = service.execute("save_ontology", Map.of(
                "ontology_iri", "https://example.org/ablation-c1",
                "path", "out/ablation-c1.ttl",
                "verify_round_trip", true),
                caps, MAX_IN, MAX_OUT);
        assertEquals(Boolean.TRUE, savedAblation.get("saved"));
        assertEquals("https://example.org/ablation-c1", savedAblation.get("ontology"));
        assertEquals(Boolean.TRUE, savedAblation.get("verified_round_trip"));
        // Verify reloaded file has IsolatedClass declaration and prefixes
        OWLOntologyManager verifyMgr = OWLManager.createOWLOntologyManager();
        OWLOntology reloaded = verifyMgr.loadOntologyFromOntologyDocument(
                tempDir.resolve("out/ablation-c1.ttl").toFile());
        assertTrue(reloaded.containsClassInSignature(IRI.create("https://example.org/dom#IsolatedClass")));
        assertTrue(verifyMgr.getOntologyFormat(reloaded) instanceof PrefixDocumentFormat pfx
                && "https://example.org/dom#".equals(pfx.getPrefix("dom:")));

        // Reject combining all=true with ontology_iri
        assertThrows(HeadlessExecutionException.class, () -> service.execute("save_ontology", Map.of(
                "all", true,
                "ontology_iri", "https://example.org/ablation-c1"),
                caps, MAX_IN, MAX_OUT));

        // 5. semantic_diff with limit=1 still returns exact untruncated counts_by_axiom_type
        Map<String, Object> diff = service.execute("semantic_diff", Map.of(
                "left", "https://example.org/root",
                "right", "https://example.org/ablation-c1",
                "limit", 1),
                caps, MAX_IN, MAX_OUT);
        Map<String, Object> removed = (Map<String, Object>)
                ((Map<String, Object>) diff.get("asserted_axioms")).get("removed");
        assertEquals(Boolean.TRUE, removed.get("truncated"));
        Map<String, Number> countsByType = (Map<String, Number>) removed.get("counts_by_axiom_type");
        assertNotNull(countsByType);
        int sumCounts = countsByType.values().stream().mapToInt(Number::intValue).sum();
        assertEquals(((Number) removed.get("count")).intValue(), sumCounts,
                "counts_by_axiom_type must sum to exact untruncated count");
        assertTrue(countsByType.containsKey("SubClassOf"));
        assertTrue(countsByType.containsKey("AnnotationAssertion"));

        // 6. rename_entities (mode=iris_to_labels, add_labels=false, include_all_mappings=true)
        //    First preview -> commit_change_set -> undo_change on active workspace module
        Map<String, Object> previewRename = service.execute("rename_entities", Map.of(
                "mode", "iris_to_labels",
                "id_prefix", "https://example.org/opaque/",
                "id_prefix_token", "ID_",
                "id_digits", 4,
                "namespace_filter", "https://example.org/dom#",
                "add_labels", false,
                "include_all_mappings", true,
                "preview", true),
                caps, MAX_IN, MAX_OUT);
        assertEquals(Boolean.TRUE, previewRename.get("committable"), () -> previewRename.toString());
        assertEquals(Boolean.FALSE, previewRename.get("mappings_truncated"));
        List<Map<String, Object>> previewMappings =
                (List<Map<String, Object>>) previewRename.get("mappings_sample");
        assertEquals(((Number) previewRename.get("renamed_entities")).intValue(), previewMappings.size());
        for (Map<String, Object> row : previewMappings) {
            assertNull(row.get("label"), "add_labels=false should not produce synthetic labels");
        }

        Map<String, Object> committed = service.execute("commit_change_set", Map.of(
                "change_set_id", previewRename.get("change_set_id"),
                "expected_revision", previewRename.get("base_revision")),
                caps, MAX_IN, MAX_OUT);
        assertEquals(Boolean.TRUE, committed.get("committed"));

        Map<String, Object> undone = service.execute("undo_change", Map.of(), caps, MAX_IN, MAX_OUT);
        assertEquals(Boolean.TRUE, undone.get("undone"));

        // 7. validate_mappings with entity_check_side=target_only vs both
        Map<String, Object> valBoth = service.execute("validate_mappings", Map.of(
                "entity_check_side", "both"),
                caps, MAX_IN, MAX_OUT);
        assertEquals("both", valBoth.get("entity_check_side"));
        assertEquals(Boolean.FALSE, valBoth.get("valid"),
                "external subject_id should fail missing_source under entity_check_side=both");

        Map<String, Object> valTargetOnly = service.execute("validate_mappings", Map.of(
                "entity_check_side", "target_only"),
                caps, MAX_IN, MAX_OUT);
        assertEquals("target_only", valTargetOnly.get("entity_check_side"));
        assertEquals(Boolean.TRUE, valTargetOnly.get("valid"), () -> valTargetOnly.toString());
    }

    private static Path writeProject(Path root) throws Exception {
        Path policy = root.resolve("project.yaml");
        Files.writeString(policy, """
                plugin_version: '>=0.9.0'
                project_id: parity-suite
                root_ontology: https://example.org/root
                interoperability:
                  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9
                  root_artifact: ontology.ttl
                  metadata: {path: ro-crate-metadata.json, format: ro-crate-1.3}
                  canonicalization: {algorithm: RDFC-1.0, hash: SHA-256, scope: root-ontology}
                reasoning:
                  reasoner: HermiT
                  owl_profile: DL
                mappings:
                  path: mappings.sssom.tsv
                  required_findings: [missing_source, missing_target]
                """, StandardCharsets.UTF_8);
        Files.writeString(root.resolve("ontology.ttl"), """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                @prefix dom: <https://example.org/dom#> .
                <https://example.org/root> a owl:Ontology .
                dom:Equipment a owl:Class ;
                  rdfs:label "Equipment"@en ;
                  rdfs:comment "General equipment."@en .
                dom:Component a owl:Class ;
                  rdfs:label "Component"@en .
                dom:IsolatedClass a owl:Class ;
                  rdfs:comment "Only a comment, no label or subclass."@en .
                dom:hasPart a owl:ObjectProperty ;
                  rdfs:label "has part"@en .
                dom:Pump a owl:Class ;
                  rdfs:label "Pump"@en ;
                  rdfs:comment "Fluid mover."@en ;
                  rdfs:subClassOf dom:Equipment ;
                  rdfs:subClassOf [ a owl:Restriction ;
                    owl:onProperty dom:hasPart ;
                    owl:someValuesFrom dom:Component ] .
                """, StandardCharsets.UTF_8);
        Files.writeString(root.resolve("mappings.sssom.tsv"), """
                #curie_map:
                #  dom: https://example.org/dom#
                #  ext: https://example.org/external-schema#
                #  semapv: https://w3id.org/semapv/vocab/
                #  skos: http://www.w3.org/2004/02/skos/core#
                #mapping_set_id: https://example.org/mappings/external-to-dom
                #license: https://creativecommons.org/licenses/by/4.0/
                mapping_id\tsubject_id\tpredicate_id\tobject_id\tmapping_justification
                urn:map:1\text:pump_table\tskos:exactMatch\tdom:Pump\tsemapv:ManualMappingCuration
                """, StandardCharsets.UTF_8);
        Files.writeString(root.resolve("ro-crate-metadata.json"), """
                {
                  "@context": "https://w3id.org/ro/crate/1.3/context",
                  "@graph": [
                    {"@id":"ro-crate-metadata.json","@type":"CreativeWork",
                     "about":{"@id":"./"},"conformsTo":{"@id":"https://w3id.org/ro/crate/1.3"}},
                    {"@id":"./","@type":"Dataset","name":"Headless parity test project",
                     "description":"Test project.","datePublished":"2026-07-15",
                     "license":"https://www.apache.org/licenses/LICENSE-2.0","identifier":"parity-suite",
                     "conformsTo":{"@id":"https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9"},
                     "mainEntity":{"@id":"ontology.ttl"},"hasPart":{"@id":"ontology.ttl"}},
                    {"@id":"https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9",
                     "@type":["CreativeWork","Profile"],"name":"Protégé MCP project profile"},
                    {"@id":"ontology.ttl","@type":"File","encodingFormat":"text/turtle",
                     "about":{"@id":"https://example.org/root"}},
                    {"@id":"https://example.org/root","@type":"Dataset",
                     "conformsTo":{"@id":"https://www.w3.org/TR/owl2-overview/"}}
                  ]
                }
                """, StandardCharsets.UTF_8);
        return policy;
    }
}
