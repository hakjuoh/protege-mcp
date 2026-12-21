package io.github.hakjuoh.protege_mcp.sssom;

/**
 * Immutable parameter bundle for locked single-store SSSOM mutations executed by
 * {@link SssomMappingStore}.
 */
record SssomStoreTransaction(
        String expectedRevision,
        String revisionConflictCode,
        SssomValidationPolicy policy,
        SssomEntityIndex entities,
        SssomMappingStore.MutationGuard guard,
        boolean allowInvalidCurrent,
        Boolean expectedExists,
        boolean requireValidCandidate,
        boolean includeMintDigest,
        SssomMappingStore.MintStageAction mintAction,
        SssomMappingStore.Candidate candidate) {

    static SssomStoreTransaction canonical(String expectedRevision,
            SssomValidationPolicy policy, SssomEntityIndex entities,
            SssomMappingStore.MutationGuard guard, boolean allowInvalidCurrent,
            Boolean expectedExists, SssomMappingStore.Candidate candidate) {
        return new SssomStoreTransaction(expectedRevision, "mapping_revision_conflict",
                policy, entities, guard, allowInvalidCurrent, expectedExists,
                true, false, null, candidate);
    }

    static SssomStoreTransaction staging(String expectedRevision,
            SssomValidationPolicy policy, SssomEntityIndex entities,
            SssomMappingStore.MutationGuard guard,
            SssomMappingStore.MintStageAction mintAction,
            SssomMappingStore.Candidate candidate) {
        return new SssomStoreTransaction(expectedRevision, "candidate_revision_conflict",
                policy, entities, guard, true, null,
                false, true, mintAction, candidate);
    }
}
