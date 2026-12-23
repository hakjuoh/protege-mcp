package io.github.hakjuoh.protege_mcp.core.crate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;

import io.github.hakjuoh.protege_mcp.contracts.ContractJson;
import io.github.hakjuoh.protege_mcp.ontology_snapshot.OntologySnapshot;
import io.github.hakjuoh.protege_mcp.ro_crate.RoCrateOntologyExtension;

/**
 * Compares an on-disk crate against a freshly built snapshot and reports drift:
 * ontology IRI, version IRI, counts, and the embedded snapshot hash. A missing crate
 * reports {@code missing} rather than drift; a present-but-unparseable crate reports
 * {@code unreadable}.
 */
public final class CrateDrift {

    private CrateDrift() {
    }

    public record DriftReport(
            String status,
            String storedSnapshotHash,
            String currentSnapshotHash,
            List<String> differences) {

        public boolean drifted() {
            return "drifted".equals(status);
        }

        public Map<String, Object> toMap() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", status);
            out.put("drifted", drifted());
            out.put("stored_snapshot_hash", storedSnapshotHash);
            out.put("current_snapshot_hash", currentSnapshotHash);
            out.put("differences", new ArrayList<>(differences));
            return out;
        }
    }

    public static DriftReport check(Path metadata, OntologySnapshot snapshot) {
        if (metadata == null || snapshot == null) {
            throw new IllegalArgumentException("metadata path and snapshot are required");
        }
        String currentHash = ProjectCrateGenerator.snapshotHash(snapshot);
        if (!Files.isRegularFile(metadata)) {
            return new DriftReport("missing", null, currentHash, List.of("no crate at " + metadata));
        }
        JsonNode document;
        try {
            document = ContractJson.mapper().readTree(Files.newInputStream(metadata));
        } catch (IOException | RuntimeException e) {
            return new DriftReport("unreadable", null, currentHash,
                    List.of("crate is not parseable JSON-LD"));
        }
        JsonNode graph = document == null ? null : document.get("@graph");
        if (graph == null || !graph.isArray()) {
            return new DriftReport("unreadable", null, currentHash, List.of("crate has no @graph"));
        }
        String storedHash = null;
        List<String> differences = new ArrayList<>();
        for (JsonNode entity : graph) {
            if ("./".equals(entity.path("@id").asText())) {
                storedHash = text(entity.get(RoCrateOntologyExtension.SNAPSHOT_HASH));
            }
            if (snapshot.ontologyIri() != null && snapshot.ontologyIri().equals(entity.path("@id").asText())) {
                compareCount(entity, RoCrateOntologyExtension.AXIOM_COUNT, snapshot.axiomCount(),
                        "axiomCount", differences);
                compareCount(entity, RoCrateOntologyExtension.LOGICAL_AXIOM_COUNT,
                        snapshot.logicalAxiomCount(), "logicalAxiomCount", differences);
                compareCount(entity, RoCrateOntologyExtension.SIGNATURE_ENTITY_COUNT,
                        snapshot.signatureEntityCount(), "signatureEntityCount", differences);
                compareCount(entity, RoCrateOntologyExtension.ONTOLOGY_ANNOTATION_COUNT,
                        snapshot.ontologyAnnotationCount(), "ontologyAnnotationCount", differences);
                String storedVersion = text(entity.get(RoCrateOntologyExtension.VERSION_IRI));
                if (storedVersion != null && !storedVersion.equals(snapshot.versionIri())) {
                    differences.add("versionIri stored=" + storedVersion
                            + " current=" + snapshot.versionIri());
                }
            }
        }
        if (storedHash != null && !storedHash.equals(currentHash)) {
            differences.add("snapshotHash stored=" + storedHash + " current=" + currentHash);
        }
        return new DriftReport(differences.isEmpty() ? "clean" : "drifted",
                storedHash, currentHash, List.copyOf(differences));
    }

    private static void compareCount(JsonNode entity, String property, int current,
            String label, List<String> differences) {
        JsonNode value = entity.get(property);
        if (value != null && value.isIntegralNumber() && value.numberValue().intValue() != current) {
            differences.add(label + " stored=" + value.numberValue().intValue()
                    + " current=" + current);
        }
    }

    private static String text(JsonNode value) {
        return value != null && value.isTextual() && !value.textValue().isBlank()
                ? value.textValue() : null;
    }
}
