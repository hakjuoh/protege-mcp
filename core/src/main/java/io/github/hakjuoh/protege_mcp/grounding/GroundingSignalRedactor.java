package io.github.hakjuoh.protege_mcp.grounding;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.hakjuoh.protege_mcp.contracts.ContractRedactor;

/**
 * Strips credentials, file paths, and private ABox payloads from grounding signal records.
 */
public final class GroundingSignalRedactor {

    private static final Set<String> ALLOWED_METADATA_KEYS = Set.of(
            "mapping_justification", "competing_winner_id", "competing_group_size",
            "action", "planner_kind", "tool", "mapping_id",
            "reject_reason", "rejection_reason", "reason", "superseded_by", "sequence",
            "domain", "sheet_section", "source_standard");

    private static final java.util.regex.Pattern TOKEN_PATTERN =
            java.util.regex.Pattern.compile("(?i)\\b(?:sk|pk|ghp|gho|glpat|xox[baprs])-[A-Za-z0-9_-]{8,}\\b");
    private static final java.util.regex.Pattern LOT_SECRET_PATTERN =
            java.util.regex.Pattern.compile("(?i)\\b(?:LOT|BATCH|SERIAL|SECRET)-[A-Za-z0-9_-]{3,}\\b");
    private static final java.util.regex.Pattern ABS_PATH_PATTERN =
            java.util.regex.Pattern.compile("(?<!:)/(?:private|Users|home|var|tmp|etc|opt)/[^\\s\"',}]+");

    private GroundingSignalRedactor() {
    }

    public static GroundingSignalRecord redact(GroundingSignalRecord record) {
        if (record == null) {
            return null;
        }
        Map<String, Object> safeMeta = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : record.metadata().entrySet()) {
            if (ALLOWED_METADATA_KEYS.contains(entry.getKey()) && entry.getValue() != null) {
                safeMeta.put(entry.getKey(), ContractRedactor.redact(entry.getValue(), List.of()));
            }
        }
        return new GroundingSignalRecord(
                record.schemaVersion(),
                sanitizeText(record.signalType()),
                sanitizeText(record.decision()),
                sanitizeText(record.subjectId()),
                sanitizeText(record.predicateId()),
                sanitizeText(record.objectId()),
                sanitizeText(record.mintedEntityIri()),
                sanitizeText(record.mintedLabel()),
                record.chosenParents().stream().map(GroundingSignalRedactor::sanitizeText).toList(),
                sanitizeText(record.sssomRevision()),
                sanitizeText(record.candidateRevision()),
                sanitizeText(record.changeSetDigest()),
                sanitizeText(record.ontologyRevision()),
                sanitizeText(record.proposalFingerprint()),
                sanitizeText(record.providerId()),
                sanitizeText(record.sourceOntology()),
                record.confidence(),
                safeMeta,
                sanitizeText(record.sourceMention()),
                record.rejectedCandidateIris().stream().map(GroundingSignalRedactor::sanitizeText).toList(),
                record.confidenceBeforeReview(),
                sanitizeText(record.subjectLabel()),
                sanitizeText(record.objectLabel()),
                sanitizeText(record.mintedDefinition()),
                record.chosenParentLabels().stream().map(GroundingSignalRedactor::sanitizeText).toList());
    }

    private static String sanitizeText(String raw) {
        if (raw == null) {
            return null;
        }
        String sanitized = ContractRedactor.sanitize(raw);
        sanitized = TOKEN_PATTERN.matcher(sanitized).replaceAll("[REDACTED]");
        sanitized = LOT_SECRET_PATTERN.matcher(sanitized).replaceAll("[REDACTED]");
        sanitized = ABS_PATH_PATTERN.matcher(sanitized).replaceAll("[REDACTED]");
        return sanitized;
    }
}
