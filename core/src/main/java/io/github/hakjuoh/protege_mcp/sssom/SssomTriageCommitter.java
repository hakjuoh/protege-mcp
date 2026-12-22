package io.github.hakjuoh.protege_mcp.sssom;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.hakjuoh.protege_mcp.grounding.GroundingSignalRecord;
import io.github.hakjuoh.protege_mcp.grounding.GroundingSignalStore;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;

/**
 * Dual-CAS triage commit orchestration, reject reason validation, commit metric formatting, and
 * best-effort post-commit grounding signal recording.
 */
final class SssomTriageCommitter {

    static final Set<String> ALLOWED_REJECT_REASON_CODES = Set.of(
            "homonym_cross_domain", "wrong_bfo_category", "too_broad", "too_narrow",
            "needs_mint", "deprecated_target", "other");

    private SssomTriageCommitter() {
    }

    static Map<String, Object> commit(SssomMappingStore canonicalStore,
            SssomMappingStore candidateStore, String expectedMappingRevision,
            String expectedCandidateRevision, List<String> acceptMappingIds,
            List<String> rejectMappingIds, Map<String, String> rejectReasons,
            List<String> acceptMintIds, List<String> rejectMintIds,
            Map<String, Object> initialMetadata,
            Map<String, String> initialPrefixes, SssomValidationPolicy policy,
            SssomEntityIndex entities, SssomMappingStore.MutationGuard guard) throws IOException {
        Set<String> acceptIds = normalizeIds(acceptMappingIds);
        Set<String> rejectIds = normalizeIds(rejectMappingIds);
        Set<String> acceptMints = normalizeIds(acceptMintIds);
        Set<String> rejectMints = normalizeIds(rejectMintIds);
        Map<String, String> reasons = validateRejectReasons(rejectReasons);
        if (acceptIds.isEmpty() && rejectIds.isEmpty() && acceptMints.isEmpty() && rejectMints.isEmpty()) {
            throw new IllegalArgumentException(
                    "At least one id in accept_mapping_ids, reject_mapping_ids, "
                            + "accept_mint_ids, or reject_mint_ids is required");
        }
        for (String id : acceptIds) {
            if (rejectIds.contains(id)) {
                throw new IllegalArgumentException(
                        "mapping_id cannot appear in both accept_mapping_ids and reject_mapping_ids: "
                                + id);
            }
        }
        for (String id : acceptMints) {
            if (rejectMints.contains(id)) {
                throw new IllegalArgumentException(
                        "mint_id cannot appear in both accept_mint_ids and reject_mint_ids: " + id);
            }
        }
        Map<String, Object> metadataArg = initialMetadata == null
                ? Map.of() : Map.copyOf(initialMetadata);
        Map<String, String> prefixArg = initialPrefixes == null
                ? Map.of() : Map.copyOf(initialPrefixes);

        List<MappingRecord> acceptedRecords = new ArrayList<>();
        List<MappingRecord> rejectedRecords = new ArrayList<>();
        boolean hasCandidateRowChanges = !acceptIds.isEmpty() || !rejectIds.isEmpty();
        SssomMappingStore.DualPlanner planner = (hasCandidateRowChanges || !acceptMints.isEmpty())
                ? (canonical, canonicalExists, staged, stagedExists, rules, entityIndex) -> {
                    List<MappingRecord> promoted = new ArrayList<>(acceptIds.size());
                    List<MappingRecord> rejected = new ArrayList<>(rejectIds.size());
                    SssomDocument nextStaged = staged;
                    if (hasCandidateRowChanges) {
                        Map<String, MappingRecord> stagedById = new LinkedHashMap<>();
                        for (MappingRecord record : staged.records()) {
                            stagedById.put(record.mappingId(), record);
                        }
                        for (String id : acceptIds) {
                            MappingRecord record = stagedById.get(id);
                            if (record == null) {
                                throw new SssomStoreException("triage_mapping_not_found",
                                        "Accepted mapping_id not found in staged candidates: " + id,
                                        true);
                            }
                            promoted.add(record);
                        }
                        for (String id : rejectIds) {
                            MappingRecord record = stagedById.get(id);
                            if (record == null) {
                                throw new SssomStoreException("triage_mapping_not_found",
                                        "Rejected mapping_id not found in staged candidates: " + id,
                                        true);
                            }
                            rejected.add(record);
                        }
                        List<MappingRecord> remaining = new ArrayList<>();
                        for (MappingRecord record : staged.records()) {
                            String id = record.mappingId();
                            if (!acceptIds.contains(id) && !rejectIds.contains(id)) {
                                remaining.add(record);
                            }
                        }
                        nextStaged = new SssomDocument(staged.metadata(),
                                staged.prefixMap(), staged.columns(), remaining);
                    }
                    acceptedRecords.clear();
                    acceptedRecords.addAll(promoted);
                    rejectedRecords.clear();
                    rejectedRecords.addAll(rejected);

                    List<MappingRecord> mintMappings = resolveAcceptedMintMappings(
                            canonicalStore.projectRoot(), acceptMints);
                    SssomDocument nextCanonical = SssomTriagePromoter.buildNextCanonical(
                            canonical, canonicalExists, staged, promoted, mintMappings,
                            metadataArg, prefixArg);
                    if (acceptIds.size() >= 2) {
                        rejectConflictGroupDoubleAccept(
                                canonical, staged, nextCanonical, acceptIds, rules, entityIndex);
                    }
                    boolean canonicalTouched = !promoted.isEmpty() || !mintMappings.isEmpty();
                    return new SssomMappingStore.DualPlan(
                            nextCanonical, nextStaged, acceptIds.size(), rejectIds.size(),
                            canonicalTouched, hasCandidateRowChanges);
                }
                : null;
        SssomMappingStore.MintDecideAction mintAction = (!acceptMints.isEmpty() || !rejectMints.isEmpty())
                ? () -> MintCandidateStore.decide(canonicalStore.projectRoot(), acceptMints, rejectMints)
                : null;
        SssomMappingStore.DualCommitResult committed = SssomMappingStore.commitDual(
                canonicalStore, candidateStore, expectedMappingRevision,
                expectedCandidateRevision, policy, entities, guard, planner, mintAction);
        MintCandidateStore.DecidedMints decidedMints = committed.decidedMints() != null
                ? committed.decidedMints()
                : new MintCandidateStore.DecidedMints(List.of(), List.of(), List.of());

        Map<String, Object> result = new LinkedHashMap<>();
        putCommitMetrics(result, committed.committed(), committed.canonicalPath(),
                committed.candidatePath(), committed.previousMappingRevision(),
                committed.mappingRevision(), committed.previousCandidateRevision(),
                committed.candidateRevision(), committed.promotedCount(),
                committed.rejectedCount(), committed.remainingCandidateCount(),
                committed.canonicalRecordCount(), committed.canonicalBackupPath(),
                committed.candidateBackupPath(), committed.canonicalReport());
        if (committed.committed() && (!acceptedRecords.isEmpty() || !rejectedRecords.isEmpty())) {
            recordTriageSignals(canonicalStore.projectRoot(),
                    committed.mappingRevision(), committed.candidateRevision(),
                    acceptedRecords, rejectedRecords, reasons);
        }
        if (!decidedMints.accepted().isEmpty() || !decidedMints.rejected().isEmpty()) {
            result.put("minted_count", decidedMints.accepted().size());
            result.put("rejected_mint_count", decidedMints.rejected().size());
            result.put("accepted_mints", decidedMints.accepted().stream()
                    .map(MintCandidateRecord::toJson).toList());
        }
        return result;
    }

    private static void putCommitMetrics(Map<String, Object> result, boolean committedFlag,
            Path mappingPath, Path candidatesPath, String prevMapRev, String mapRev,
            String prevCandRev, String candRev, int promoted, int rejected,
            int remainingCandidates, int canonicalCount, Path mapBackup, Path candBackup,
            SssomValidator.Report report) {
        result.put("committed", committedFlag);
        result.put("mapping_path", mappingPath.toString());
        result.put("candidates_path", candidatesPath.toString());
        result.put("previous_mapping_revision", prevMapRev);
        result.put("mapping_revision", mapRev);
        result.put("previous_candidate_revision", prevCandRev);
        result.put("candidate_revision", candRev);
        result.put("promoted_count", promoted);
        result.put("rejected_count", rejected);
        result.put("remaining_candidate_count", remainingCandidates);
        result.put("canonical_record_count", canonicalCount);
        if (mapBackup != null) {
            result.put("mapping_backup_path", mapBackup.toString());
        }
        if (candBackup != null) {
            result.put("candidate_backup_path", candBackup.toString());
        }
        SssomToolService.putValidation(result, report);
    }

    private static void recordTriageSignals(Path projectRoot, String sssomRevision,
            String candidateRevision, List<MappingRecord> accepted, List<MappingRecord> rejected,
            Map<String, String> rejectReasons) {
        if (projectRoot == null || (accepted.isEmpty() && rejected.isEmpty())) {
            return;
        }
        try {
            Path policyPath = projectRoot.resolve(".protege-mcp/project.yaml");
            ProjectPolicy loadedPolicy = Files.isRegularFile(policyPath)
                    ? ProjectPolicyLoader.load(policyPath, null, null, null, true)
                    : null;
            Path storePath = GroundingSignalStore.resolveStorePath(loadedPolicy, projectRoot);
            List<GroundingSignalRecord> signals = new ArrayList<>(accepted.size() + rejected.size());
            for (MappingRecord r : accepted) {
                signals.add(triageSignal("mapping_triage_accepted", "accept",
                        r, sssomRevision, candidateRevision, null));
            }
            for (MappingRecord r : rejected) {
                String reason = rejectReasons.get(r.mappingId());
                signals.add(triageSignal("mapping_triage_rejected", "reject",
                        r, sssomRevision, candidateRevision, reason));
            }
            GroundingSignalStore.append(projectRoot, storePath, signals);
        } catch (IOException | RuntimeException ignored) {
            // Signal recording is best-effort post-commit and never invalidates a committed triage.
        }
    }

    private static GroundingSignalRecord triageSignal(String signalType, String decision,
            MappingRecord record, String sssomRevision, String candidateRevision, String rejectReason) {
        Double conf = null;
        String confStr = record.cells().get("confidence");
        if (confStr != null && !confStr.isBlank()) {
            try {
                conf = Double.parseDouble(confStr.trim());
            } catch (NumberFormatException ignored) {
                conf = null;
            }
        }
        Map<String, Object> meta = new LinkedHashMap<>();
        if (record.mappingId() != null && !record.mappingId().isBlank()) {
            meta.put("mapping_id", record.mappingId());
        }
        if (rejectReason != null && !rejectReason.isBlank()) {
            meta.put("rejection_reason", rejectReason);
            meta.put("reject_reason", rejectReason);
        }
        String subjLabel = record.cells().get("subject_label");
        String objLabel = record.cells().get("object_label");
        return new GroundingSignalRecord(
                1, signalType, decision,
                record.subjectId(), record.predicateId(), record.objectId(),
                null, null, List.of(),
                sssomRevision, candidateRevision, null, null,
                null, null, null, conf, meta,
                null, List.of(), conf, subjLabel, objLabel, null, List.of());
    }

    private static Map<String, String> validateRejectReasons(Map<String, String> raw) {
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        Map<String, String> validated = new LinkedHashMap<>();
        for (var entry : raw.entrySet()) {
            String key = entry.getKey();
            String val = entry.getValue();
            if (key == null || key.isBlank() || val == null || val.isBlank()) {
                throw new IllegalArgumentException("reject_reasons entries must be non-blank");
            }
            String trimmed = val.trim();
            int colonIdx = trimmed.indexOf(':');
            String code = colonIdx > 0 ? trimmed.substring(0, colonIdx).trim() : trimmed;
            if (!ALLOWED_REJECT_REASON_CODES.contains(code)) {
                throw new IllegalArgumentException(
                        "Invalid reject_reasons code '" + code + "'. Allowed: "
                                + String.join(", ", ALLOWED_REJECT_REASON_CODES.stream().sorted().toList()));
            }
            validated.put(key.trim(), trimmed);
        }
        return validated;
    }

    private static void rejectConflictGroupDoubleAccept(SssomDocument canonical,
            SssomDocument staged, SssomDocument nextCanonical, Set<String> acceptIds,
            SssomValidationPolicy rules, SssomEntityIndex entityIndex) throws SssomStoreException {
        List<SssomTriageMatcher.ConflictGroup> groups = SssomTriageMatcher.projectConflictGroups(
                canonical, staged, rules, entityIndex);
        String firstGroupId = null;
        List<String> firstConflicting = List.of();
        List<SssomFinding> findings = new ArrayList<>();
        for (SssomTriageMatcher.ConflictGroup group : groups) {
            List<String> acceptedInGroup = group.candidates().stream()
                    .map(SssomTriageMatcher.AnalyzedCandidate::mappingId)
                    .filter(acceptIds::contains)
                    .toList();
            if (acceptedInGroup.size() >= 2) {
                if (firstGroupId == null) {
                    firstGroupId = group.groupId();
                    firstConflicting = acceptedInGroup;
                }
                for (String id : acceptedInGroup) {
                    findings.add(new SssomFinding("error", "triage_conflict_group_violation", id,
                            "mapping_id", "Accepted alongside competing candidate(s) in conflict group "
                                    + group.groupId() + ": " + String.join(", ", acceptedInGroup) + "."));
                }
            }
        }
        if (firstGroupId == null) {
            return;
        }
        // Preserve canonical validation failures (e.g. conflicting_exact_mapping) when the resulting
        // canonical document is itself invalid under SSSOM validation rules.
        if (!SssomValidator.validate(nextCanonical, rules, entityIndex).valid()) {
            return;
        }
        throw new SssomStoreException("triage_conflict_group_violation",
                "Cannot accept multiple candidates from conflict group " + firstGroupId
                        + " (" + String.join(", ", firstConflicting)
                        + ") in a single commit_mapping_triage call; accept at most one candidate "
                        + "per conflict group per call (commit intentional non-exact overlaps in "
                        + "separate calls or via add_mapping).",
                true, false, findings, null);
    }

    private static List<MappingRecord> resolveAcceptedMintMappings(Path projectRoot,
            Set<String> acceptMints) throws IOException {
        if (acceptMints.isEmpty() || projectRoot == null) {
            return List.of();
        }
        Map<String, MintCandidateRecord> stagedById = new LinkedHashMap<>();
        for (MintCandidateRecord rec : MintCandidateStore.read(projectRoot)) {
            stagedById.put(rec.mintId(), rec);
        }
        List<MappingRecord> rows = new ArrayList<>();
        for (String id : acceptMints) {
            MintCandidateRecord rec = stagedById.get(id);
            if (rec == null) {
                continue;
            }
            if (rec.subjectId() != null && !rec.subjectId().isBlank()
                    && rec.proposedIri() != null && !rec.proposedIri().isBlank()) {
                Map<String, String> row = new LinkedHashMap<>();
                row.put("subject_id", rec.subjectId());
                row.put("predicate_id", rec.predicateId() != null && !rec.predicateId().isBlank()
                        ? rec.predicateId() : "skos:exactMatch");
                row.put("object_id", rec.proposedIri());
                row.put("mapping_justification", "semapv:ManualMappingCuration");
                rows.add(new MappingRecord(row));
            }
        }
        return rows;
    }

    private static Set<String> normalizeIds(List<String> ids) {
        Set<String> result = new LinkedHashSet<>();
        if (ids == null) return result;
        for (String id : ids) {
            if (id == null || id.isBlank()) {
                throw new IllegalArgumentException("mapping_id entries must be non-blank");
            }
            result.add(id.trim());
        }
        return result;
    }
}
