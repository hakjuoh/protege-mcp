package io.github.hakjuoh.protege_mcp.sssom;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Shared structured error-detail and retryability mapping for {@link SssomStoreException}. */
public final class SssomErrorDetails {

    private static final Set<String> RETRYABLE_CODES = Set.of(
            "mapping_revision_conflict",
            "candidate_revision_conflict",
            "mapping_existence_conflict",
            "proposal_input_changed",
            "project_lock_unavailable",
            "cursor_revision_conflict");

    private SssomErrorDetails() {
    }

    public record Mapped(String code, String message, Map<String, Object> details, boolean retryable) {
    }

    public static Mapped from(SssomStoreException failure) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("effects_prevented", failure.effectsPrevented());
        details.put("outcome_unknown", failure.outcomeUnknown());
        if (failure.outcomeUnknown()) {
            details.put("retry_requires_state_check", true);
        }
        if (!failure.findings().isEmpty()) {
            details.put("findings", failure.findings().stream().limit(25)
                    .map(SssomFinding::toJson).toList());
            details.put("findings_truncated", failure.findings().size() > 25);
        }
        boolean retryable = RETRYABLE_CODES.contains(failure.code());
        return new Mapped(failure.code(), failure.getMessage(), details, retryable);
    }
}
