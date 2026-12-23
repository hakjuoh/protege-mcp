package io.github.hakjuoh.protege_mcp.ro_crate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

class RoCrateExtensionValidationTest {

    private static final String PROFILE = "https://example.org/profiles/project-v1/";
    private static final String ONT = "https://example.org/ontology";
    private static final String OWL2 = "https://www.w3.org/TR/owl2-overview/";
    private static final String EXT = RoCrateOntologyExtension.NAMESPACE;
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void identityOnlyCrateStillValidates(@TempDir Path temp) throws Exception {
        Path manifest = write(temp, crate(false));
        var result = RoCrateProjectProfileValidator.validate(
                manifest, RoCrateVersion.V1_1, profile());
        assertTrue(result.valid(), () -> result.issues().toString());
    }

    @Test
    void extensionFieldsValidate(@TempDir Path temp) throws Exception {
        Path manifest = write(temp, crate(true));
        var result = RoCrateProjectProfileValidator.validate(
                manifest, RoCrateVersion.V1_1, profile());
        assertTrue(result.valid(), () -> result.issues().toString());
    }

    @Test
    void malformedExtensionCountsRejected(@TempDir Path temp) throws Exception {
        Map<String, Object> crate = crate(true);
        ontologyEntity(crate).put(EXT + "axiomCount", -1);
        Path manifest = write(temp, crate);
        var result = RoCrateProjectProfileValidator.validate(
                manifest, RoCrateVersion.V1_1, profile());
        assertFalse(result.valid());
        assertTrue(result.issues().stream().anyMatch(i -> i.code().equals("extension_count")),
                () -> result.issues().toString());
    }

    @Test
    void detachedEntityWithDigestRejected(@TempDir Path temp) throws Exception {
        Map<String, Object> crate = crate(true);
        List<Object> graph = (List<Object>) crate.get("@graph");
        Map<String, Object> detached = new LinkedHashMap<>();
        detached.put("@id", "https://example.org/imported");
        detached.put("@type", "Dataset");
        detached.put(EXT + "detached", true);
        detached.put("contentSize", "10");
        graph.add(detached);
        Path manifest = write(temp, crate);
        var result = RoCrateProjectProfileValidator.validate(
                manifest, RoCrateVersion.V1_1, profile());
        assertTrue(result.issues().stream()
                .anyMatch(i -> i.code().equals("extension_detached_digests")));
    }

    @Test
    void unknownExtensionPropertiesTolerated(@TempDir Path temp) throws Exception {
        Map<String, Object> crate = crate(true);
        ontologyEntity(crate).put(EXT + "futureField", "anything");
        Path manifest = write(temp, crate);
        var result = RoCrateProjectProfileValidator.validate(
                manifest, RoCrateVersion.V1_1, profile());
        assertTrue(result.valid(), () -> result.issues().toString());
    }

    private static Map<String, Object> crate(boolean extension) {
        List<Object> graph = new ArrayList<>();
        graph.add(entity("ro-crate-metadata.json", "CreativeWork",
                "about", ref("./"), "conformsTo", ref("https://w3id.org/ro/crate/1.1")));
        graph.add(entity("./", "Dataset", "name", "Example", "identifier", "example",
                "description", "Example project.", "datePublished", "2026-12-23",
                "license", "https://www.apache.org/licenses/LICENSE-2.0",
                "conformsTo", ref(PROFILE), "mainEntity", ref("ontology.ttl"),
                "hasPart", ref("ontology.ttl")));
        graph.add(entity(PROFILE, "CreativeWork", "name", "Example profile"));
        graph.add(entity("ontology.ttl", "File", "encodingFormat", "text/turtle",
                "about", ref(ONT)));
        Map<String, Object> ontology = entity(ONT, "Dataset", "conformsTo", ref(OWL2));
        if (extension) {
            ontology.put(EXT + "axiomCount", 12);
            ontology.put(EXT + "logicalAxiomCount", 5);
            ontology.put(EXT + "signatureEntityCount", 3);
            ontology.put(EXT + "ontologyAnnotationCount", 1);
            ontology.put(EXT + "entityTypeCounts", Map.of("Class", 3));
            ontology.put(EXT + "versionIri", ONT + "/1.0.0");
            ontology.put(EXT + "qcGate", "pass");
            ontology.put(EXT + "qcStages", List.of(Map.of("stage", "structural",
                    "status", "pass", "findingCount", 0)));
            ontology.put(EXT + "semanticFingerprint", "sha256:" + "a".repeat(64));
        }
        graph.add(ontology);
        return Map.of("@context", "https://w3id.org/ro/crate/1.1/context", "@graph", graph);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> ontologyEntity(Map<String, Object> crate) {
        for (Object entity : (List<Object>) crate.get("@graph")) {
            if (ONT.equals(((Map<String, Object>) entity).get("@id"))) {
                return (Map<String, Object>) entity;
            }
        }
        throw new AssertionError("ontology entity missing");
    }

    private static RoCrateProjectProfile profile() {
        return new RoCrateProjectProfile("example", "ontology.ttl", ONT, PROFILE,
                List.of(), OWL2);
    }

    private static Path write(Path temp, Map<String, Object> crate) throws Exception {
        Path manifest = temp.resolve("ro-crate-metadata.json");
        Files.writeString(manifest, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(crate));
        return manifest;
    }

    private static Map<String, Object> entity(String id, Object type, Object... properties) {
        Map<String, Object> entity = new LinkedHashMap<>();
        entity.put("@id", id);
        entity.put("@type", type);
        for (int i = 0; i < properties.length; i += 2) {
            entity.put((String) properties[i], properties[i + 1]);
        }
        return entity;
    }

    private static Map<String, String> ref(String id) {
        return Map.of("@id", id);
    }
}
