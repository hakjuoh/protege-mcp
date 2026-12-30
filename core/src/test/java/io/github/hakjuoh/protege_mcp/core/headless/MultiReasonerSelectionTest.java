package io.github.hakjuoh.protege_mcp.core.headless;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticweb.HermiT.ReasonerFactory;

import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;

class MultiReasonerSelectionTest {

    @Test
    void registryDiscoversBundledReasonersAndRespectsStartupPrecedence(@TempDir Path temp) throws Exception {
        HeadlessReasonerRegistry registry = HeadlessReasonerRegistry.defaultRegistry();
        List<String> names = registry.installedNames();
        assertTrue(names.contains("HermiT"), () -> names.toString());
        assertTrue(names.contains("ELK"), () -> names.toString());
        assertTrue(names.contains("Structural Reasoner"), () -> names.toString());

        assertEquals("ELK", registry.resolve("ELK").name());
        assertEquals("ELK", registry.resolve(HeadlessReasonerRegistry.ELK_CLASS).name());
        assertEquals("Structural Reasoner", registry.resolve("Structural").name());
        assertEquals("Structural Reasoner", registry.resolve("Structural Reasoner").name());
        assertThrows(IllegalArgumentException.class, () -> registry.resolve("Pellet"));

        Path elkProject = writeProject(temp.resolve("elk-proj"), "ELK", false);
        ProjectPolicy elkPolicy = ProjectPolicyLoader.load(elkProject.resolve("project.yaml"),
                null, null, null, true);
        assertEquals("ELK", registry.resolveForStartup(null, elkPolicy).name());
        assertEquals("Structural Reasoner", registry.resolveForStartup("Structural", elkPolicy).name());

        // Unbundled policy reasoner falls back to default when --reasoner is omitted so QC gates report cleanly.
        Path pelletProject = writeProject(temp.resolve("pellet-proj"), "Pellet", false);
        ProjectPolicy pelletPolicy = ProjectPolicyLoader.load(pelletProject.resolve("project.yaml"),
                null, null, null, true);
        assertEquals("HermiT", registry.resolveForStartup(null, pelletPolicy).name());
    }

    @Test
    @SuppressWarnings("unchecked")
    void headlessSessionSupportsProfileDiscoveryCapabilityInspectionAndReasonerSwitching(
            @TempDir Path temp) throws Exception {
        Path projectDir = writeProject(temp.resolve("session-proj"), "ELK", false);
        Path policyPath = projectDir.resolve("project.yaml");

        HeadlessToolService service = new HeadlessToolService(
                policyPath, new ReasonerFactory(), Clock.systemUTC());

        // 1. Validate all four OWL 2 profiles in one call (EL-conforming ontology)
        Map<String, Object> val = service.execute("validate_ontology",
                Map.of("check_profile", true, "owl_profile", "all"),
                HeadlessToolService.DEFAULT_CAPABILITIES, 1024 * 1024, 1024 * 1024);
        List<String> conforming = (List<String>) val.get("conforming_profiles");
        assertNotNull(conforming);
        assertTrue(conforming.contains("EL"), () -> conforming.toString());
        assertTrue(conforming.contains("DL"), () -> conforming.toString());
        Map<String, Object> profiles = (Map<String, Object>) val.get("profiles");
        assertEquals(4, profiles.size());

        // 2. List bundled reasoners with structured capability summaries
        Map<String, Object> listed = service.execute("list_reasoners", Map.of(),
                HeadlessToolService.DEFAULT_CAPABILITIES, 1024 * 1024, 1024 * 1024);
        assertEquals(3, ((Number) listed.get("count")).intValue());
        List<Map<String, Object>> reasoners = (List<Map<String, Object>>) listed.get("reasoners");
        Map<String, Object> elkRow = reasoners.stream()
                .filter(r -> "ELK".equals(r.get("name"))).findFirst().orElseThrow();
        assertEquals(false, elkRow.get("current"));
        Map<String, Object> elkCaps = (Map<String, Object>) elkRow.get("capabilities");
        assertEquals("reviewed", elkCaps.get("profile_status"));
        assertEquals(List.of("EL"), elkCaps.get("owl_profiles_supported"));
        assertEquals("supported", elkCaps.get("incremental_reasoning"));

        // 3. Inspect ELK capabilities without switching the active HermiT selection
        Map<String, Object> inspectedElk = service.execute("get_reasoner_capabilities",
                Map.of("reasoner", "ELK"),
                HeadlessToolService.DEFAULT_CAPABILITIES, 1024 * 1024, 1024 * 1024);
        assertEquals("reviewed", inspectedElk.get("profile_status"));
        assertEquals("ELK", ((Map<String, Object>) inspectedElk.get("identity")).get("reasoner_name"));
        Map<String, Object> stillCurrent = service.execute("get_reasoner_capabilities", Map.of(),
                HeadlessToolService.DEFAULT_CAPABILITIES, 1024 * 1024, 1024 * 1024);
        assertEquals("HermiT", ((Map<String, Object>) stillCurrent.get("identity")).get("reasoner_name"));

        // 4. Switch to ELK with set_reasoner and verify run_reasoner + run_project_qc use ELK
        Map<String, Object> switched = service.execute("set_reasoner", Map.of("reasoner", "ELK"),
                HeadlessToolService.DEFAULT_CAPABILITIES, 1024 * 1024, 1024 * 1024);
        assertEquals("HermiT", switched.get("previous_name"));
        assertEquals("ELK", switched.get("current_name"));
        assertEquals("REASONER_NOT_INITIALIZED", switched.get("status"));

        Map<String, Object> ran = service.execute("run_reasoner", Map.of(),
                HeadlessToolService.DEFAULT_CAPABILITIES, 1024 * 1024, 1024 * 1024);
        assertEquals("ELK", ran.get("reasoner"));
        assertEquals("INITIALIZED", ran.get("status"));
        assertEquals(false, ran.get("inconsistent"));

        Map<String, Object> qc = service.execute("run_project_qc", Map.of(),
                HeadlessToolService.DEFAULT_CAPABILITIES, 1024 * 1024, 1024 * 1024);
        assertEquals("pass", qc.get("gate"), () -> qc.toString());
        assertEquals("ELK", qc.get("reasoner"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void validateOntologyAllProfilesDistinguishesNonElOntologies(@TempDir Path temp) throws Exception {
        Path projectDir = writeProject(temp.resolve("dl-only-proj"), null, true);
        HeadlessToolService service = new HeadlessToolService(
                projectDir.resolve("project.yaml"), new ReasonerFactory(), Clock.systemUTC());
        Map<String, Object> val = service.execute("validate_ontology",
                Map.of("check_profile", true, "owl_profile", "all"),
                HeadlessToolService.DEFAULT_CAPABILITIES, 1024 * 1024, 1024 * 1024);
        List<String> conforming = (List<String>) val.get("conforming_profiles");
        assertTrue(conforming.contains("DL"), () -> conforming.toString());
        assertFalse(conforming.contains("EL"), () -> conforming.toString());
    }

    private static Path writeProject(Path dir, String reasonerName, boolean nonElUnion) throws Exception {
        Files.createDirectories(dir);
        String extra = nonElUnion
                ? "ex:C rdfs:subClassOf [ a owl:Class ; owl:unionOf ( ex:A ex:B ) ] .\n"
                : "ex:C rdfs:subClassOf ex:A .\n";
        Files.writeString(dir.resolve("ontology.ttl"), """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                @prefix ex: <https://example.org/ont#> .
                <https://example.org/ont> a owl:Ontology .
                ex:A a owl:Class ; rdfs:label "A"@en .
                ex:B a owl:Class ; rdfs:label "B"@en .
                ex:C a owl:Class ; rdfs:label "C"@en .
                """ + extra);
        String reasoningBlock = reasonerName == null
                ? "reasoning:\n  owl_profile: DL\n"
                : "reasoning:\n  owl_profile: EL\n  required: true\n  reasoner: " + reasonerName + "\n";
        String stages = reasonerName == null ? "[profile]" : "[reasoner, profile]";
        Files.writeString(dir.resolve("project.yaml"),
                "plugin_version: '>=0.9.0'\n"
                        + "project_id: test-multi-reasoner\n"
                        + "root_ontology: https://example.org/ont\n"
                        + "project_root: .\n"
                        + "workspace:\n"
                        + "  files: [ontology.ttl]\n"
                        + "  ontologies:\n"
                        + "    - iri: https://example.org/ont\n"
                        + "      documents: [ontology.ttl]\n"
                        + reasoningBlock
                        + "validation:\n"
                        + "  required_stages: " + stages + "\n");
        return dir;
    }
}
