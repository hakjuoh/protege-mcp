package io.github.hakjuoh.protege_mcp.grounding;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Redacted, revision-bound grounding or class-minting training signal record.
 */
public record GroundingSignalRecord(
        int schemaVersion,
        String signalType,
        String decision,
        String subjectId,
        String predicateId,
        String objectId,
        String mintedEntityIri,
        String mintedLabel,
        List<String> chosenParents,
        String sssomRevision,
        String candidateRevision,
        String changeSetDigest,
        String ontologyRevision,
        String proposalFingerprint,
        String providerId,
        String sourceOntology,
        Double confidence,
        Map<String, Object> metadata) {

    public GroundingSignalRecord {
        schemaVersion = schemaVersion <= 0 ? 1 : schemaVersion;
        chosenParents = chosenParents == null ? List.of() : List.copyOf(chosenParents);
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
    }

    public Map<String, Object> toMap() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("schema_version", schemaVersion);
        out.put("signal_type", signalType);
        out.put("decision", decision);
        putIfNotBlank(out, "subject_id", subjectId);
        putIfNotBlank(out, "predicate_id", predicateId);
        putIfNotBlank(out, "object_id", objectId);
        putIfNotBlank(out, "minted_entity_iri", mintedEntityIri);
        putIfNotBlank(out, "minted_label", mintedLabel);
        if (!chosenParents.isEmpty()) {
            out.put("chosen_parents", chosenParents);
        }
        putIfNotBlank(out, "sssom_revision", sssomRevision);
        putIfNotBlank(out, "candidate_revision", candidateRevision);
        putIfNotBlank(out, "change_set_digest", changeSetDigest);
        putIfNotBlank(out, "ontology_revision", ontologyRevision);
        putIfNotBlank(out, "proposal_fingerprint", proposalFingerprint);
        putIfNotBlank(out, "provider_id", providerId);
        putIfNotBlank(out, "source_ontology", sourceOntology);
        if (confidence != null && Double.isFinite(confidence)) {
            out.put("confidence", confidence);
        }
        if (!metadata.isEmpty()) {
            out.put("metadata", metadata);
        }
        return out;
    }

    private static void putIfNotBlank(Map<String, Object> out, String key, String value) {
        if (value != null && !value.isBlank()) {
            out.put(key, value);
        }
    }
}
