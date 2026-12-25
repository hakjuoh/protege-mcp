package io.github.hakjuoh.protege_mcp.core.qc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;

class ValidationSupportTest {

    @Test
    void normalizeOwlProfileAcceptsDecidableProfilesAndFailsClosed() {
        assertEquals("DL", ValidationSupport.normalizeOwlProfile(null));
        assertEquals("DL", ValidationSupport.normalizeOwlProfile("   "));
        assertEquals("EL", ValidationSupport.normalizeOwlProfile("owl 2 el"));
        assertEquals("QL", ValidationSupport.normalizeOwlProfile("OWL2_QL"));
        assertEquals("RL", ValidationSupport.normalizeOwlProfile("rl"));

        assertThrows(IllegalArgumentException.class,
                () -> ValidationSupport.normalizeOwlProfile("none"));
        assertThrows(IllegalArgumentException.class,
                () -> ValidationSupport.normalizeOwlProfile("Full"));
        assertThrows(IllegalArgumentException.class,
                () -> ValidationSupport.normalizeOwlProfile("unknown"));
    }

    @Test
    void recommendedNextStepSwitchesBetweenPolicyAndSuite(@TempDir Path temp) throws Exception {
        Map<String, Object> noPolicy = ValidationSupport.recommendedNextStep(null);
        assertEquals("run_project_qc", noPolicy.get("tool"));
        assertEquals(false, noPolicy.get("policy_present"));

        Path ont = temp.resolve("ont.ttl");
        Files.writeString(ont, "<https://example.org/ont> a <http://www.w3.org/2002/07/owl#Ontology> .\n");
        Files.writeString(temp.resolve("ro-crate-metadata.json"), """
                {
                  "@context": "https://w3id.org/ro/crate/1.1/context",
                  "@graph": [
                    { "@id": "ro-crate-metadata.json", "@type": "CreativeWork",
                      "about": { "@id": "./" },
                      "conformsTo": { "@id": "https://w3id.org/ro/crate/1.1" } },
                    { "@id": "./", "@type": "Dataset",
                      "name": "Validation support test",
                      "description": "Test policy",
                      "datePublished": "2026-07-19",
                      "license": "https://www.apache.org/licenses/LICENSE-2.0",
                      "identifier": "val-support",
                      "conformsTo": [{ "@id": "https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9" }],
                      "mainEntity": { "@id": "ont.ttl" },
                      "hasPart": { "@id": "ont.ttl" } },
                    { "@id": "https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9",
                      "@type": "CreativeWork", "name": "Project profile" },
                    { "@id": "ont.ttl", "@type": "File", "encodingFormat": "text/turtle",
                      "about": { "@id": "https://example.org/ont" } },
                    { "@id": "https://example.org/ont", "@type": "Dataset",
                      "conformsTo": { "@id": "https://www.w3.org/TR/owl2-overview/" } }
                  ]
                }
                """);
        Path policyFile = temp.resolve(".protege-mcp/project.yaml");
        Files.createDirectories(policyFile.getParent());
        Files.writeString(policyFile, """
                plugin_version: '>=0.9.0'
                project_id: val-support
                root_ontology: https://example.org/ont
                interoperability:
                  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9
                  additional_profiles: []
                  root_artifact: ont.ttl
                  metadata:
                    path: ro-crate-metadata.json
                    format: ro-crate-1.1
                  canonicalization:
                    algorithm: RDFC-1.0
                    hash: SHA-256
                    scope: root-ontology
                validation:
                  required_stages: [structural]
                reasoning:
                  owl_profile: EL
                """);
        ProjectPolicy policy = ProjectPolicyLoader.load(null, ont, "https://example.org/ont", List.of());
        assertTrue(policy.loaded() && policy.valid(), () -> "issues: " + policy.issues());
        assertEquals("EL", ValidationSupport.policyOwlProfile(policy));

        Map<String, Object> withPolicy = ValidationSupport.recommendedNextStep(policy);
        assertEquals("run_project_qc", withPolicy.get("tool"));
        assertEquals(true, withPolicy.get("policy_present"));
        assertFalse(withPolicy.containsKey("policy_valid"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void batchRemediationHintRespectsThresholdsAndSuggestsBatchTools() {
        assertNull(ValidationSupport.batchRemediationHint(List.of(
                new ValidationSupport.CheckCount("missing_label", 2,
                        List.of("http://example.org/A", "http://example.org/B")),
                new ValidationSupport.CheckCount("isolated_class", 10,
                        List.of("http://example.org/C")))));

        Map<String, Object> hint = ValidationSupport.batchRemediationHint(List.of(
                new ValidationSupport.CheckCount("missing_label", 4, List.of(
                        "http://example.org/A", "http://example.org/B",
                        "http://example.org/C", "http://example.org/D")),
                new ValidationSupport.CheckCount("undeclared_entity", 2, List.of(
                        "http://example.org/U1", "http://example.org/U2"))));
        assertNotNull(hint);
        assertEquals(6, hint.get("total_mechanical_issues"));
        assertEquals(25, hint.get("recommended_batch_size"));
        assertEquals(List.of(20, 50), hint.get("batch_size_range"));
        Map<String, Integer> grouped = (Map<String, Integer>) hint.get("grouped_counts");
        assertEquals(4, grouped.get("missing_label"));
        assertEquals(2, grouped.get("undeclared_entity"));
        List<String> tools = (List<String>) hint.get("suggested_tools");
        assertTrue(tools.contains("apply_changes"));
        assertTrue(tools.contains("create_terms"));
        assertTrue(tools.contains("create_properties"));
    }
}
