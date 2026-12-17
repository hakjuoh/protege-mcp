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
                sanitizeIdentifier(record.signalType()),
                sanitizeIdentifier(record.decision()),
                sanitizeIdentifier(record.subjectId()),
                sanitizeIdentifier(record.predicateId()),
                sanitizeIdentifier(record.objectId()),
                sanitizeIdentifier(record.mintedEntityIri()),
                sanitizeLabel(record.mintedLabel()),
                record.chosenParents().stream().map(GroundingSignalRedactor::sanitizeIdentifier).toList(),
                sanitizeIdentifier(record.sssomRevision()),
                sanitizeIdentifier(record.candidateRevision()),
                sanitizeIdentifier(record.changeSetDigest()),
                sanitizeIdentifier(record.ontologyRevision()),
                sanitizeIdentifier(record.proposalFingerprint()),
                sanitizeIdentifier(record.providerId()),
                sanitizeIdentifier(record.sourceOntology()),
                record.confidence(),
                safeMeta,
                sanitizeText(record.sourceMention()),
                record.rejectedCandidateIris().stream().map(GroundingSignalRedactor::sanitizeIdentifier).toList(),
                record.confidenceBeforeReview(),
                sanitizeLabel(record.subjectLabel()),
                sanitizeLabel(record.objectLabel()),
                sanitizeLabel(record.mintedDefinition()),
                record.chosenParentLabels().stream().map(GroundingSignalRedactor::sanitizeLabel).toList());
    }

    /** Upper-case lot/serial markers only; ordinary hyphenated words ("Serial-number") are vocabulary. */
    private static final java.util.regex.Pattern UPPER_LOT_SECRET_PATTERN =
            java.util.regex.Pattern.compile("\\b(?:LOT|BATCH|SERIAL|SECRET)-[A-Za-z0-9_-]{3,}\\b");

    /** A whole absolute filesystem path (not a path segment inside an IRI, and not text around a slash). */
    private static final java.util.regex.Pattern STRICT_ABS_PATH_PATTERN =
            java.util.regex.Pattern.compile(
                    "(?<![\\w:/.#-])/(?:private|Users|home|var|tmp|etc|opt)/[^\\s\"',}]+");

    /**
     * Term IRIs, CURIEs and ids are TBox identifiers, not secrets or paths: scrubbing them rewrote real
     * terms (http://example.org/home/Person, mfg#batch-process) and collapsed distinct terms onto one
     * redacted string. Only credential-shaped tokens and file: URIs are removed.
     */
    private static String sanitizeIdentifier(String raw) {
        if (raw == null) {
            return null;
        }
        if (raw.regionMatches(true, 0, "file:", 0, 5)) {
            return "[REDACTED]";
        }
        return TOKEN_PATTERN.matcher(raw).replaceAll("[REDACTED]");
    }

    /** Labels and definitions: credential tokens, upper-case lot markers and whole absolute paths only. */
    private static String sanitizeLabel(String raw) {
        if (raw == null) {
            return null;
        }
        String sanitized = TOKEN_PATTERN.matcher(raw).replaceAll("[REDACTED]");
        sanitized = UPPER_LOT_SECRET_PATTERN.matcher(sanitized).replaceAll("[REDACTED]");
        return STRICT_ABS_PATH_PATTERN.matcher(sanitized).replaceAll("[REDACTED]");
    }

    /** Free text (source mentions) that can hold anything, so it gets the full scrub. */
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
