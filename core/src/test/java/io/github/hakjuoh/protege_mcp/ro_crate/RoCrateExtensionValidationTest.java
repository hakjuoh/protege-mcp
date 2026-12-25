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
    void qcStatusNotRunWithQcEvidenceRejected(@TempDir Path temp) throws Exception {
        Map<String, Object> crate = crate(true);
        ontologyEntity(crate).put(RoCrateOntologyExtension.QC_STATUS_KEY,
                RoCrateOntologyExtension.QC_STATUS_NOT_RUN);
        Path manifest = write(temp, crate);
        var result = RoCrateProjectProfileValidator.validate(
                manifest, RoCrateVersion.V1_1, profile());
        assertFalse(result.valid());
        assertTrue(result.issues().stream()
                .anyMatch(i -> i.code().equals("extension_qc_status_conflict")),
                () -> result.issues().toString());
    }

    @Test
    void qcStatusVerifiedWithoutGateRejected(@TempDir Path temp) throws Exception {
        Map<String, Object> crate = crate(false);
        ontologyEntity(crate).put(RoCrateOntologyExtension.QC_STATUS_KEY,
                RoCrateOntologyExtension.QC_STATUS_VERIFIED);
        Path manifest = write(temp, crate);
        var result = RoCrateProjectProfileValidator.validate(
                manifest, RoCrateVersion.V1_1, profile());
        assertFalse(result.valid());
        assertTrue(result.issues().stream()
                .anyMatch(i -> i.code().equals("extension_qc_status_incomplete")),
                () -> result.issues().toString());
    }

    @Test
    void danglingImportsExtensionRejected(@TempDir Path temp) throws Exception {
        Map<String, Object> crate = crate(true);
        ontologyEntity(crate).put(RoCrateOntologyExtension.IMPORTS_KEY,
                List.of(ref("https://example.org/missing-import")));
        Path manifest = write(temp, crate);
        var result = RoCrateProjectProfileValidator.validate(
                manifest, RoCrateVersion.V1_1, profile());
        assertFalse(result.valid());
        assertTrue(result.issues().stream()
                .anyMatch(i -> i.code().equals("extension_imports")),
                () -> result.issues().toString());
    }

    @Test
    void malformedExtensionCountsRejected(@TempDir Path temp) throws Exception {
        Map<String, Object> crate = crate(true);
        ontologyEntity(crate).put(RoCrateOntologyExtension.AXIOM_COUNT_KEY, -1);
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
        detached.put(RoCrateOntologyExtension.DETACHED_KEY, true);
        detached.put("contentSize", "10");
        graph.add(detached);
        Path manifest = write(temp, crate);
        var result = RoCrateProjectProfileValidator.validate(
                manifest, RoCrateVersion.V1_1, profile());
        assertTrue(result.issues().stream()
                .anyMatch(i -> i.code().equals("extension_detached_digests")));
    }

    @Test
    void inlineEntityTypeCountsRejected(@TempDir Path temp) throws Exception {
        Map<String, Object> crate = crate(true);
        ontologyEntity(crate).put(RoCrateOntologyExtension.ENTITY_TYPE_COUNTS_KEY, Map.of("Class", 3));
        Path manifest = write(temp, crate);
        var result = RoCrateProjectProfileValidator.validate(
                manifest, RoCrateVersion.V1_1, profile());
        assertFalse(result.valid());
        assertTrue(result.issues().stream()
                .anyMatch(i -> i.code().equals("extension_entity_type_counts")),
                () -> result.issues().toString());
    }

    @Test
    void inlineQcStagesRejected(@TempDir Path temp) throws Exception {
        Map<String, Object> crate = crate(true);
        ontologyEntity(crate).put(RoCrateOntologyExtension.QC_STAGES_KEY, List.of(Map.of("stage", "structural",
                "status", "pass", "findingCount", 0)));
        Path manifest = write(temp, crate);
        var result = RoCrateProjectProfileValidator.validate(
                manifest, RoCrateVersion.V1_1, profile());
        assertFalse(result.valid());
        assertTrue(result.issues().stream()
                .anyMatch(i -> i.code().equals("extension_qc_stages")),
                () -> result.issues().toString());
    }

    @Test
    void nullQcStagesRejectedCleanly(@TempDir Path temp) throws Exception {
        Map<String, Object> crate = crate(true);
        ontologyEntity(crate).put(RoCrateOntologyExtension.QC_STAGES_KEY, null);
        Path manifest = write(temp, crate);
        var result = RoCrateProjectProfileValidator.validate(
                manifest, RoCrateVersion.V1_1, profile());
        assertFalse(result.valid());
        assertTrue(result.issues().stream()
                .anyMatch(i -> i.code().equals("extension_qc_stages")),
                () -> result.issues().toString());
    }

    @Test
    void danglingHoistedRefRejected(@TempDir Path temp) throws Exception {
        Map<String, Object> crate = crate(true);
        ontologyEntity(crate).put(RoCrateOntologyExtension.QC_STAGES_KEY, List.of(ref(ONT + "#qc-stage-99")));
        Path manifest = write(temp, crate);
        var result = RoCrateProjectProfileValidator.validate(
                manifest, RoCrateVersion.V1_1, profile());
        assertFalse(result.valid());
        assertTrue(result.issues().stream()
                .anyMatch(i -> i.code().equals("extension_qc_stages")),
                () -> result.issues().toString());
    }

    @Test
    void hoistedStageMissingValueRejected(@TempDir Path temp) throws Exception {
        Map<String, Object> crate = crate(true);
        for (Object node : (List<Object>) crate.get("@graph")) {
            @SuppressWarnings("unchecked")
            Map<String, Object> entity = (Map<String, Object>) node;
            if ((ONT + "#qc-stage-0").equals(entity.get("@id"))) {
                entity.remove("value");
            }
        }
        Path manifest = write(temp, crate);
        var result = RoCrateProjectProfileValidator.validate(
                manifest, RoCrateVersion.V1_1, profile());
        assertFalse(result.valid());
        assertTrue(result.issues().stream()
                .anyMatch(i -> i.code().equals("extension_qc_stages")),
                () -> result.issues().toString());
    }

    @Test
    void legacyBareStageStatusKeysWithoutNameValueRejected(@TempDir Path temp) throws Exception {
        Map<String, Object> crate = crate(true);
        for (Object node : (List<Object>) crate.get("@graph")) {
            @SuppressWarnings("unchecked")
            Map<String, Object> entity = (Map<String, Object>) node;
            if ((ONT + "#qc-stage-0").equals(entity.get("@id"))) {
                entity.remove("name");
                entity.remove("value");
                entity.put("stage", "structural");
                entity.put("status", "pass");
            }
        }
        Path manifest = write(temp, crate);
        var result = RoCrateProjectProfileValidator.validate(
                manifest, RoCrateVersion.V1_1, profile());
        assertFalse(result.valid());
        assertTrue(result.issues().stream()
                .anyMatch(i -> i.code().equals("extension_qc_stages")),
                () -> result.issues().toString());
    }

    @Test
    void countTargetOfWrongTypeRejected(@TempDir Path temp) throws Exception {
        Map<String, Object> crate = crate(true);
        for (Object node : (List<Object>) crate.get("@graph")) {
            @SuppressWarnings("unchecked")
            Map<String, Object> entity = (Map<String, Object>) node;
            if ((ONT + "#entity-type-count-Class").equals(entity.get("@id"))) {
                entity.put("@type", "File");
            }
        }
        Path manifest = write(temp, crate);
        var result = RoCrateProjectProfileValidator.validate(
                manifest, RoCrateVersion.V1_1, profile());
        assertFalse(result.valid());
        assertTrue(result.issues().stream()
                .anyMatch(i -> i.code().equals("extension_entity_type_counts")),
                () -> result.issues().toString());
    }

    @Test
    void stageTargetOfWrongTypeRejected(@TempDir Path temp) throws Exception {
        Map<String, Object> crate = crate(true);
        for (Object node : (List<Object>) crate.get("@graph")) {
            @SuppressWarnings("unchecked")
            Map<String, Object> entity = (Map<String, Object>) node;
            if ((ONT + "#qc-stage-0").equals(entity.get("@id"))) {
                entity.put("@type", "Dataset");
            }
        }
        Path manifest = write(temp, crate);
        var result = RoCrateProjectProfileValidator.validate(
                manifest, RoCrateVersion.V1_1, profile());
        assertFalse(result.valid());
        assertTrue(result.issues().stream()
                .anyMatch(i -> i.code().equals("extension_qc_stages")),
                () -> result.issues().toString());
    }

    @Test
    void countTargetWithArrayTypeContainingPropertyValueAccepted(@TempDir Path temp)
            throws Exception {
        Map<String, Object> crate = crate(true);
        for (Object node : (List<Object>) crate.get("@graph")) {
            @SuppressWarnings("unchecked")
            Map<String, Object> entity = (Map<String, Object>) node;
            if ((ONT + "#entity-type-count-Class").equals(entity.get("@id"))) {
                entity.put("@type", List.of("PropertyValue", "Thing"));
            }
        }
        Path manifest = write(temp, crate);
        var result = RoCrateProjectProfileValidator.validate(
                manifest, RoCrateVersion.V1_1, profile());
        assertTrue(result.valid(), () -> result.issues().toString());
    }

    @Test
    void legacyBareCountKeyRejected(@TempDir Path temp) throws Exception {
        Map<String, Object> crate = crate(true);
        for (Object node : (List<Object>) crate.get("@graph")) {
            @SuppressWarnings("unchecked")
            Map<String, Object> entity = (Map<String, Object>) node;
            if ((ONT + "#entity-type-count-Class").equals(entity.get("@id"))) {
                entity.remove("value");
                entity.put("count", 3);
            }
        }
        Path manifest = write(temp, crate);
        var result = RoCrateProjectProfileValidator.validate(
                manifest, RoCrateVersion.V1_1, profile());
        assertFalse(result.valid());
        assertTrue(result.issues().stream()
                .anyMatch(i -> i.code().equals("extension_entity_type_counts")),
                () -> result.issues().toString());
    }

    @Test
    void unknownExtensionPropertiesTolerated(@TempDir Path temp) throws Exception {
        Map<String, Object> crate = crate(true);
        ontologyEntity(crate).put("pmcp:futureField", "anything");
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
            ontology.put(RoCrateOntologyExtension.AXIOM_COUNT_KEY, 12);
            ontology.put(RoCrateOntologyExtension.LOGICAL_AXIOM_COUNT_KEY, 5);
            ontology.put(RoCrateOntologyExtension.SIGNATURE_ENTITY_COUNT_KEY, 3);
            ontology.put(RoCrateOntologyExtension.ONTOLOGY_ANNOTATION_COUNT_KEY, 1);
            // Hoisted shape: reference arrays to PropertyValue entities in @graph.
            ontology.put(RoCrateOntologyExtension.ENTITY_TYPE_COUNTS_KEY, List.of(ref(ONT + "#entity-type-count-Class")));
            ontology.put(RoCrateOntologyExtension.VERSION_IRI_KEY, ONT + "/1.0.0");
            ontology.put(RoCrateOntologyExtension.QC_GATE_KEY, "pass");
            ontology.put(RoCrateOntologyExtension.QC_STAGES_KEY, List.of(ref(ONT + "#qc-stage-0")));
            ontology.put(RoCrateOntologyExtension.SEMANTIC_FINGERPRINT_KEY, "sha256:" + "a".repeat(64));
            graph.add(entity(ONT + "#entity-type-count-Class", "PropertyValue",
                    "name", "Class", "value", 3));
            graph.add(entity(ONT + "#qc-stage-0", "PropertyValue",
                    "name", "structural", "value", "pass",
                    RoCrateOntologyExtension.STAGE_FINDING_COUNT_KEY, 0));
        }
        graph.add(ontology);
        return Map.of("@context", List.of("https://w3id.org/ro/crate/1.1/context",
                RoCrateOntologyExtension.prefixMapObject()), "@graph", graph);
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
