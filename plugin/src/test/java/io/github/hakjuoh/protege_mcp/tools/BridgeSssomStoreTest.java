package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.github.hakjuoh.protege_mcp.core.owl.CrossFrameworkBridgeService;
import io.github.hakjuoh.protege_mcp.sssom.SssomEntityIndex;
import io.github.hakjuoh.protege_mcp.sssom.SssomMappingStore;
import io.github.hakjuoh.protege_mcp.sssom.SssomToolService;
import io.github.hakjuoh.protege_mcp.sssom.SssomValidationPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;
import io.github.hakjuoh.protege_mcp.testing.ProjectPolicyFixtures;

/** use_sssom_store must read the store's rows (items + cells), not an always-empty "mappings" key. */
class BridgeSssomStoreTest {

    private static final String ONTOLOGY = "https://example.org/bridge-store";
    private static final String LICENSE = "https://creativecommons.org/licenses/by/4.0/";

    @Test
    void loadsEveryStoredMappingWithJustificationConfidenceAndComment(@TempDir Path temp) throws Exception {
        Path project = Files.createDirectories(temp.resolve("project"));
        String policyYaml = ProjectPolicyFixtures.minimalPolicy("bridge-store", ONTOLOGY)
                + "prefixes:\n  skos: http://www.w3.org/2004/02/skos/core#\n"
                + "mappings:\n"
                + "  path: .protege-mcp/mappings.sssom.tsv\n"
                + "  allowed_predicates: [skos:exactMatch]\n"
                + "  allowed_sources: []\n"
                + "  allowed_licenses: [" + LICENSE + "]\n"
                + "  require_license: true\n"
                + "  required_findings: []\n"
                + "validation:\n  required_stages: [structural]\n";
        Path policyFile = project.resolve(".protege-mcp/project.yaml");
        ProjectPolicyFixtures.writePolicy(policyFile, policyYaml);
        Files.writeString(project.resolve("ontology.ttl"), "# fixture\n");

        Path storePath = project.resolve(".protege-mcp/mappings.sssom.tsv");
        SssomMappingStore store = new SssomMappingStore(project, storePath);
        SssomValidationPolicy structural = SssomValidationPolicy.structural();
        String revision = store.read(structural, SssomEntityIndex.unavailable()).mappingRevision();
        for (int i = 0; i < 3; i++) {
            Map<String, String> cells = new LinkedHashMap<>();
            cells.put("mapping_id", "");
            cells.put("subject_id", "https://example.org/S" + i);
            cells.put("predicate_id", "skos:exactMatch");
            cells.put("object_id", "https://example.org/O" + i);
            cells.put("mapping_justification", "semapv:ManualMappingCuration");
            if (i == 0) {
                cells.put("confidence", "0.9");
                cells.put("comment", "checked by hand");
            }
            Map<String, Object> added = SssomToolService.add(store, revision, cells,
                    Map.of("mapping_set_id", "https://example.org/mappings", "license", LICENSE),
                    Map.of(), structural, SssomEntityIndex.unavailable(),
                    SssomMappingStore.MutationGuard.none());
            revision = (String) added.get("mapping_revision");
        }

        ProjectPolicy policy = ProjectPolicyLoader.load(policyFile, project.resolve("ontology.ttl"),
                ONTOLOGY, List.of());
        List<CrossFrameworkBridgeService.MappingInput> loaded = BridgeTools.loadMappingsFromSssomStore(project, policy);

        assertEquals(3, loaded.size(), "all stored mappings are read, not an empty list");
        CrossFrameworkBridgeService.MappingInput first = loaded.stream()
                .filter(m -> m.subjectId().endsWith("S0")).findFirst().orElseThrow();
        assertEquals("semapv:ManualMappingCuration", first.justification());
        assertNotNull(first.confidence());
        assertEquals(0.9, first.confidence(), 1e-9);
        assertEquals("checked by hand", first.comment());
    }
}
