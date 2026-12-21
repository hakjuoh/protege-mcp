package io.github.hakjuoh.protege_mcp.sssom;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import io.github.hakjuoh.protege_mcp.grounding.GroundingSignalRecord;
import io.github.hakjuoh.protege_mcp.grounding.GroundingSignalStore;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;

/**
 * Isolated external-matcher SSSOM candidate staging, deterministic 1:1 triage projection preview,
 * and dual-CAS promotion into the canonical mapping store.
 */
public final class SssomAlignmentTriageService {

    public static final int DEFAULT_PREVIEW_LIMIT = 50;
    public static final int MAX_PREVIEW_LIMIT = 200;
    public static final int DEFAULT_MAX_CONFLICTS = 20;
    public static final int MAX_CONFLICTS = 50;
    private static final int MAX_CHOICE_CANDIDATES = 9;
    private static final String DEFAULT_CANONICAL_NAME = "mappings.sssom.tsv";
    private static final String DEFAULT_CANDIDATES_NAME = "mapping-candidates.sssom.tsv";

    private static final Map<String, Integer> PREDICATE_SPECIFICITY = Map.ofEntries(
            Map.entry("owl:equivalentClass", 5),
            Map.entry("owl:equivalentProperty", 5),
            Map.entry("owl:sameAs", 5),
            Map.entry("skos:exactMatch", 4),
            Map.entry("semapv:crossSpeciesExactMatch", 4),
            Map.entry("skos:closeMatch", 3),
            Map.entry("semapv:crossSpeciesCloseMatch", 3),
            Map.entry("skos:broadMatch", 2),
            Map.entry("skos:narrowMatch", 2),
            Map.entry("semapv:crossSpeciesBroadMatch", 2),
            Map.entry("semapv:crossSpeciesNarrowMatch", 2),
            Map.entry("rdfs:subClassOf", 2),
            Map.entry("rdfs:subPropertyOf", 2),
            Map.entry("sssom:superClassOf", 2),
            Map.entry("skos:relatedMatch", 1),
            Map.entry("oboInOwl:hasDbXref", 1),
            Map.entry("rdfs:seeAlso", 1));

    private SssomAlignmentTriageService() {
    }

    /**
     * Resolve the configured candidate sidecar path string from policy, or derive a deterministic
     * sibling alongside {@code canonicalTarget} without touching policy defaults or digest.
     */
    public static String configuredCandidateRelativePath(ProjectPolicy policy,
            Path canonicalTarget) {
        if (policy != null && policy.loaded()) {
            Object mappings = policy.effective().get("mappings");
            if (mappings instanceof Map<?, ?> map
                    && map.get("candidates_path") instanceof String configured
                    && !configured.isBlank()) {
                return configured;
            }
        }
        return deriveSiblingPath(canonicalTarget);
    }

    /** Derive the default sibling candidate file alongside a canonical mapping file. */
    public static String deriveSiblingPath(Path canonicalTarget) {
        if (canonicalTarget == null || canonicalTarget.getFileName() == null) {
            throw new IllegalArgumentException("canonical mapping path is required");
        }
        String fileName = canonicalTarget.getFileName().toString();
        String candidateName;
        if (DEFAULT_CANONICAL_NAME.equals(fileName)) {
            candidateName = DEFAULT_CANDIDATES_NAME;
        } else if (fileName.endsWith(".sssom.tsv")) {
            String stem = fileName.substring(0, fileName.length() - ".sssom.tsv".length());
            candidateName = stem + ".candidates.sssom.tsv";
        } else {
            candidateName = fileName + ".candidates.sssom.tsv";
        }
        Path parent = canonicalTarget.getParent();
        return parent == null ? candidateName : parent.resolve(candidateName).toString();
    }

    /** Stage external matcher candidates from a project-confined TSV file or inline record list. */
    public static Map<String, Object> stage(SssomMappingStore candidateStore,
            String expectedCandidateRevision, Path source, List<Map<String, String>> records,
            Map<String, Object> initialMetadata, Map<String, String> initialPrefixes,
            SssomMappingStore.ImportMode mode, SssomValidationPolicy policy,
            SssomEntityIndex entities, SssomMappingStore.MutationGuard guard) throws IOException {
        return stage(candidateStore, expectedCandidateRevision, source, records, List.of(),
                initialMetadata, initialPrefixes, mode, policy, entities, guard);
    }

    public static Map<String, Object> stage(SssomMappingStore candidateStore,
            String expectedCandidateRevision, Path source, List<Map<String, String>> records,
            List<MintCandidateRecord> mintCandidates,
            Map<String, Object> initialMetadata, Map<String, String> initialPrefixes,
            SssomMappingStore.ImportMode mode, SssomValidationPolicy policy,
            SssomEntityIndex entities, SssomMappingStore.MutationGuard guard) throws IOException {
        if (candidateStore == null) {
            throw new IllegalArgumentException("candidate mapping store is required");
        }
        if (mode == null) {
            throw new IllegalArgumentException("mode must be replace or merge");
        }
        boolean hasSource = source != null;
        boolean hasRecords = records != null && !records.isEmpty();
        boolean hasMints = mintCandidates != null && !mintCandidates.isEmpty();
        if (hasSource && hasRecords) {
            throw new IllegalArgumentException(
                    "Exactly one of source or non-empty records must be provided");
        }
        if (!hasSource && !hasRecords && !hasMints) {
            throw new IllegalArgumentException(
                    "Provide source, non-empty records, or non-empty mint_candidates");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        SssomMappingStore.MintStageAction mintAction = hasMints
                ? () -> MintCandidateStore.stage(candidateStore.projectRoot(), mintCandidates,
                        mode == SssomMappingStore.ImportMode.REPLACE)
                : null;
        if (hasSource || hasRecords) {
            java.util.concurrent.atomic.AtomicReference<List<MintCandidateRecord>> stagedMintsRef =
                    new java.util.concurrent.atomic.AtomicReference<>();
            SssomMappingStore.MintStageAction capturingMint = mintAction == null ? null : () -> {
                List<MintCandidateRecord> list = mintAction.run();
                stagedMintsRef.set(list);
                return list;
            };
            SssomMappingStore.FileImport staged = hasSource
                    ? candidateStore.stageFile(expectedCandidateRevision, source, mode, policy,
                            entities, guard, capturingMint)
                    : candidateStore.stageDocument(expectedCandidateRevision,
                            documentFromRecords(records, initialMetadata, initialPrefixes),
                            mode, policy, entities, guard, capturingMint);
            putStageMutationFields(result, staged.mutation(), mode);
            result.put("source_records", staged.sourceRecords());
            if (stagedMintsRef.get() != null) {
                result.put("mint_candidate_count", stagedMintsRef.get().size());
            }
        } else {
            SssomMappingStore.MintOnlyStage staged = candidateStore.stageMintsOnly(
                    expectedCandidateRevision,
                    policy == null ? SssomValidationPolicy.structural() : policy,
                    entities == null ? SssomEntityIndex.unavailable() : entities,
                    guard, mintAction);
            SssomMappingStore.Snapshot snap = staged.snapshot();
            result.put("committed", true);
            result.put("path", snap.path().toString());
            result.put("previous_candidate_revision", staged.previousCandidateRevision());
            result.put("candidate_revision", staged.candidateRevision());
            result.put("record_count", snap.validation().document().records().size());
            result.put("bytes", 0);
            result.put("mode", mode.name().toLowerCase(Locale.ROOT));
            result.put("source_records", 0);
            SssomToolService.putValidation(result, snap.validation());
            result.put("mint_candidate_count", staged.stagedMints().size());
        }
        return result;
    }

    /** Stage ontology-extracted candidate mappings into the isolated candidate sidecar. */
    public static Map<String, Object> stageExtracted(SssomMappingStore candidateStore,
            String expectedCandidateRevision, SssomOntologyExtractor.ExtractionResult extracted,
            SssomMappingStore.ImportMode mode, SssomValidationPolicy policy,
            SssomEntityIndex entities, SssomMappingStore.MutationGuard guard) throws IOException {
        if (candidateStore == null || extracted == null || mode == null) {
            throw new IllegalArgumentException("candidateStore, extracted, and mode are required");
        }
        SssomMappingStore.FileImport staged = candidateStore.stageDocument(
                expectedCandidateRevision, extracted.document(), mode, policy, entities, guard);
        Map<String, Object> result = new LinkedHashMap<>();
        putStageMutationFields(result, staged.mutation(), mode);
        result.put("extracted_count", extracted.extractedCount());
        result.put("skipped_count", extracted.skippedCount());
        result.put("truncated", extracted.truncated());
        result.put("unresolved_prefixes", extracted.unresolvedPrefixes());
        return result;
    }

    private static void putStageMutationFields(Map<String, Object> result,
            SssomMappingStore.Mutation mutation, SssomMappingStore.ImportMode mode) {
        result.put("committed", mutation.committed());
        result.put("path", mutation.path().toString());
        result.put("previous_candidate_revision", mutation.previousRevision());
        result.put("candidate_revision", mutation.mappingRevision());
        result.put("record_count", mutation.recordCount());
        result.put("bytes", mutation.bytes());
        if (mutation.backupPath() != null) {
            result.put("backup_path", mutation.backupPath().toString());
        }
        result.put("mode", mode.name().toLowerCase(Locale.ROOT));
        SssomToolService.putValidation(result, mutation.validation());
    }

    public record PreviewOptions(
            String cursor,
            Double minConfidence,
            Double maxConfidence,
            String subjectPrefix,
            String objectPrefix,
            String predicateId,
            boolean onlyConflicts,
            boolean includeEntityContext,
            String semanticCheck) {

        public static PreviewOptions defaults() {
            return new PreviewOptions(null, null, null, null, null, null, false, false, "structural");
        }
    }

    /** Compute a read-only deterministic 1:1 triage projection and bounded conflict prompts. */
    public static Map<String, Object> preview(SssomMappingStore canonicalStore,
            SssomMappingStore candidateStore, SssomValidationPolicy policy,
            SssomEntityIndex entities, int limit, int maxConflicts) throws IOException {
        return preview(canonicalStore, candidateStore, policy, entities, limit, maxConflicts,
                PreviewOptions.defaults(), null);
    }

    public static Map<String, Object> preview(SssomMappingStore canonicalStore,
            SssomMappingStore candidateStore, SssomValidationPolicy policy,
            SssomEntityIndex entities, int limit, int maxConflicts,
            PreviewOptions options, org.semanticweb.owlapi.model.OWLOntology activeOntology)
            throws IOException {
        int boundedLimit = boundedRange(limit, 1, MAX_PREVIEW_LIMIT, "limit");
        int boundedConflicts = boundedRange(maxConflicts, 1, MAX_CONFLICTS, "max_conflicts");
        PreviewOptions opts = options == null ? PreviewOptions.defaults() : options;
        if (canonicalStore == null || candidateStore == null) {
            throw new IllegalArgumentException("canonical and candidate stores are required");
        }
        String semCheck = opts.semanticCheck() == null || opts.semanticCheck().isBlank()
                ? "structural" : opts.semanticCheck().trim().toLowerCase(Locale.ROOT);
        if (!Set.of("structural", "reasoner", "none").contains(semCheck)) {
            throw new IllegalArgumentException(
                    "semantic_check must be 'structural', 'reasoner', or 'none'");
        }
        SssomValidationPolicy rules = policy == null
                ? SssomValidationPolicy.structural() : policy;
        SssomEntityIndex entityIndex = entities == null
                ? SssomEntityIndex.unavailable() : entities;
        SssomMappingStore.Snapshot canonicalSnap = canonicalStore.read(rules, entityIndex);
        SssomMappingStore.Snapshot candidateSnap = candidateStore.read(rules, entityIndex);
        String effectiveCandidateRev = SssomMappingStore.candidateRevision(
                candidateSnap.mappingRevision(), candidateStore.projectRoot());
        String revToken = cursorRevisionToken(canonicalSnap.mappingRevision(), effectiveCandidateRev);
        CursorOffsets cursorOffsets = parseCursor(opts.cursor(), revToken);

        CanonicalIndex canonicalIndex = CanonicalIndex.build(
                canonicalSnap.validation().document(), rules, entityIndex);
        SssomDocument candidateDoc = candidateSnap.validation().document();
        SssomValidator.Findings docPrefixFindings = new SssomValidator.Findings();
        Map<String, String> candidatePrefixes = SssomValidator.prefixes(
                candidateDoc, rules, docPrefixFindings);
        boolean docPrefixErrors = docPrefixFindings.hasErrors();
        Set<String> rowDefined = candidateDoc.rowDefinedColumns();
        Map<String, List<MappingRecord>> byId = new LinkedHashMap<>();
        for (MappingRecord record : candidateDoc.records()) {
            byId.computeIfAbsent(record.mappingId(), ignored -> new ArrayList<>()).add(record);
        }

        List<AnalyzedCandidate> eligible = new ArrayList<>();
        List<DeferredEntry> deferred = new ArrayList<>();
        List<BlockedEntry> blocked = new ArrayList<>();
        for (MappingRecord record : candidateDoc.records()) {
            classifyCandidate(record, candidateDoc, rowDefined, candidatePrefixes,
                    rules, entityIndex, canonicalIndex, byId, docPrefixErrors,
                    docPrefixFindings.values, eligible, deferred, blocked);
        }

        List<Map<String, Object>> structuralFindings = (!"none".equals(semCheck) && activeOntology != null)
                ? checkStructuralOntologyConflicts(activeOntology, eligible, candidatePrefixes, blocked)
                : List.of();
        if (!structuralFindings.isEmpty()) {
            Set<String> blockedIds = blocked.stream()
                    .map(BlockedEntry::mappingId)
                    .collect(java.util.stream.Collectors.toSet());
            eligible.removeIf(c -> blockedIds.contains(c.mappingId));
        }

        eligible.sort(CANDIDATE_ORDER);
        MatchingResult matched = resolveStableMatching(
                eligible, canonicalIndex, candidateDoc, rowDefined, candidatePrefixes, rules);

        deferred.addAll(matched.competingDeferred);
        deferred.sort(Comparator.comparing(DeferredEntry::mappingId)
                .thenComparing(DeferredEntry::reason));
        blocked.sort(Comparator.comparing(BlockedEntry::mappingId));

        List<AnalyzedCandidate> filteredRecommended = opts.onlyConflicts()
                ? List.of()
                : matched.recommended.stream()
                        .filter(c -> matchesPreviewFilter(c.record, opts))
                        .toList();
        List<ConflictGroup> filteredConflicts = matched.conflictGroups.stream()
                .filter(g -> g.candidates().stream().anyMatch(m -> matchesPreviewFilter(m.record, opts)))
                .toList();

        int off = Math.min(cursorOffsets.recommended(), filteredRecommended.size());
        int end = Math.min(filteredRecommended.size(), off + boundedLimit);
        List<AnalyzedCandidate> pageRecommended = filteredRecommended.subList(off, end);

        int cgOff = Math.min(cursorOffsets.conflicts(), filteredConflicts.size());
        int cgEnd = Math.min(filteredConflicts.size(), cgOff + boundedConflicts);
        List<ConflictGroup> pageConflicts = filteredConflicts.subList(cgOff, cgEnd);

        int defOff = Math.min(cursorOffsets.deferred(), deferred.size());
        int defEnd = Math.min(deferred.size(), defOff + boundedLimit);
        List<DeferredEntry> pageDeferred = deferred.subList(defOff, defEnd);

        int blkOff = Math.min(cursorOffsets.blocked(), blocked.size());
        int blkEnd = Math.min(blocked.size(), blkOff + boundedLimit);
        List<BlockedEntry> pageBlocked = blocked.subList(blkOff, blkEnd);

        boolean hasMore = end < filteredRecommended.size()
                || cgEnd < filteredConflicts.size()
                || defEnd < deferred.size()
                || blkEnd < blocked.size();
        String nextCursor = hasMore ? encodeNextCursor(revToken,
                end, end < filteredRecommended.size(),
                cgEnd, cgEnd < filteredConflicts.size(),
                defEnd, defEnd < deferred.size(),
                blkEnd, blkEnd < blocked.size()) : null;
        boolean truncated = hasMore;

        List<Map<String, Object>> recommendedJson = new ArrayList<>(pageRecommended.size());
        for (AnalyzedCandidate cand : pageRecommended) {
            Map<String, Object> row = new LinkedHashMap<>(cand.toSummaryJson());
            if (opts.includeEntityContext() && activeOntology != null) {
                Map<String, Object> ctx = buildCompactEntityContext(
                        activeOntology, cand.record.subjectId(), candidatePrefixes);
                if (ctx != null) {
                    row.put("subject_context", ctx);
                }
            }
            recommendedJson.add(row);
        }

        List<Map<String, Object>> conflictsJson = new ArrayList<>(pageConflicts.size());
        for (ConflictGroup cg : pageConflicts) {
            conflictsJson.add(opts.includeEntityContext() && activeOntology != null
                    ? cg.toJsonWithContext(activeOntology, candidatePrefixes)
                    : cg.toJson());
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("mapping_path", canonicalSnap.path().toString());
        result.put("candidates_path", candidateSnap.path().toString());
        result.put("mapping_exists", canonicalSnap.exists());
        result.put("candidates_exists", candidateSnap.exists());
        result.put("mapping_revision", canonicalSnap.mappingRevision());
        result.put("candidate_revision", effectiveCandidateRev);
        result.put("canonical_valid", canonicalSnap.validation().valid());
        result.put("candidate_valid", candidateSnap.validation().valid());
        result.put("total_candidates", candidateDoc.records().size());
        result.put("filtered_candidates", filteredRecommended.size());
        result.put("recommended_accept_count", filteredRecommended.size());
        result.put("conflict_group_count", filteredConflicts.size());
        result.put("deferred_count", deferred.size());
        result.put("blocked_invalid_count", blocked.size());
        result.put("recommended_accept", recommendedJson);
        result.put("conflict_groups", conflictsJson);
        result.put("deferred", pageDeferred.stream().map(DeferredEntry::toJson).toList());
        result.put("blocked_invalid", pageBlocked.stream().map(BlockedEntry::toJson).toList());
        result.put("truncated", truncated);
        result.put("has_more", hasMore);
        if (nextCursor != null) {
            result.put("next_cursor", nextCursor);
        }
        List<Map<String, Object>> allSemFindings = new ArrayList<>(structuralFindings);
        if ("reasoner".equals(semCheck) && activeOntology != null) {
            // Test everything the flow can promote: this page's recommended rows AND every member of the
            // (filtered) conflict groups - the runner-ups a curator may pick, which are not in
            // recommended_accept (and are all that exists with only_conflicts=true). The tested set is capped
            // by the reasoning budget, NOT by max_conflicts (a page size).
            Map<String, MappingRecord> toCheck = new LinkedHashMap<>();
            for (AnalyzedCandidate c : pageRecommended) {
                toCheck.putIfAbsent(c.mappingId, c.record);
            }
            for (ConflictGroup group : filteredConflicts) {
                for (AnalyzedCandidate member : group.candidates()) {
                    toCheck.putIfAbsent(member.mappingId, member.record);
                }
            }
            allSemFindings.addAll(SssomReasonerConflictChecker.check(
                    activeOntology, List.copyOf(toCheck.values()), candidatePrefixes,
                    SssomReasonerConflictChecker.MAX_TESTED_CANDIDATES, MAX_SEMANTIC_FINDINGS));
        }
        if (!allSemFindings.isEmpty() || "reasoner".equals(semCheck)) {
            result.put("semantic_findings", allSemFindings);
        }
        List<MintCandidateRecord> stagedMints = MintCandidateStore.read(canonicalStore.projectRoot());
        if (!stagedMints.isEmpty()) {
            result.put("mint_candidates", stagedMints.stream()
                    .limit(boundedLimit).map(MintCandidateRecord::toJson).toList());
        }
        return result;
    }

    /** Atomically promote accepted staged candidates and discard rejected candidates under dual CAS. */
    public static Map<String, Object> commit(SssomMappingStore canonicalStore,
            SssomMappingStore candidateStore, String expectedMappingRevision,
            String expectedCandidateRevision, List<String> acceptMappingIds,
            List<String> rejectMappingIds, Map<String, Object> initialMetadata,
            Map<String, String> initialPrefixes, SssomValidationPolicy policy,
            SssomEntityIndex entities, SssomMappingStore.MutationGuard guard) throws IOException {
        return commit(canonicalStore, candidateStore, expectedMappingRevision,
                expectedCandidateRevision, acceptMappingIds, rejectMappingIds, Map.of(),
                List.of(), List.of(), initialMetadata, initialPrefixes, policy, entities, guard);
    }

    public static final Set<String> ALLOWED_REJECT_REASON_CODES = Set.of(
            "homonym_cross_domain", "wrong_bfo_category", "too_broad", "too_narrow",
            "needs_mint", "deprecated_target", "other");

    public static Map<String, Object> commit(SssomMappingStore canonicalStore,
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
        SssomMappingStore.DualPlanner planner = (!acceptIds.isEmpty() || !rejectIds.isEmpty())
                ? (canonical, canonicalExists, staged, stagedExists, rules, entityIndex) -> {
                    Map<String, MappingRecord> stagedById = new LinkedHashMap<>();
                    for (MappingRecord record : staged.records()) {
                        stagedById.put(record.mappingId(), record);
                    }
                    List<MappingRecord> promoted = new ArrayList<>(acceptIds.size());
                    for (String id : acceptIds) {
                        MappingRecord record = stagedById.get(id);
                        if (record == null) {
                            throw new SssomStoreException("triage_mapping_not_found",
                                    "Accepted mapping_id not found in staged candidates: " + id,
                                    true);
                        }
                        promoted.add(record);
                    }
                    List<MappingRecord> rejected = new ArrayList<>(rejectIds.size());
                    for (String id : rejectIds) {
                        MappingRecord record = stagedById.get(id);
                        if (record == null) {
                            throw new SssomStoreException("triage_mapping_not_found",
                                    "Rejected mapping_id not found in staged candidates: " + id,
                                    true);
                        }
                        rejected.add(record);
                    }
                    acceptedRecords.clear();
                    acceptedRecords.addAll(promoted);
                    rejectedRecords.clear();
                    rejectedRecords.addAll(rejected);

                    SssomDocument nextCanonical = buildNextCanonical(
                            canonical, canonicalExists, staged, promoted, metadataArg, prefixArg);
                    List<MappingRecord> remaining = new ArrayList<>();
                    for (MappingRecord record : staged.records()) {
                        String id = record.mappingId();
                        if (!acceptIds.contains(id) && !rejectIds.contains(id)) {
                            remaining.add(record);
                        }
                    }
                    SssomDocument nextStaged = new SssomDocument(staged.metadata(),
                            staged.prefixMap(), staged.columns(), remaining);
                    return new SssomMappingStore.DualPlan(
                            nextCanonical, nextStaged, acceptIds.size(), rejectIds.size());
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

    private static String cursorRevisionToken(String mappingRev, String candidateRev) {
        String raw = sha256((mappingRev == null ? "" : mappingRev) + "|"
                + (candidateRev == null ? "" : candidateRev));
        return raw.substring("sha256:".length(), "sha256:".length() + 16);
    }

    /** Matches the semantic_findings item cap in the published output schema. */
    private static final int MAX_SEMANTIC_FINDINGS = 200;

    record CursorOffsets(int recommended, int conflicts, int deferred, int blocked) {
    }

    static String encodeNextCursor(String revToken,
            int end, boolean recMore,
            int cgEnd, boolean cgMore,
            int defEnd, boolean defMore,
            int blkEnd, boolean blkMore) {
        Integer common = null;
        boolean same = true;
        int[] vals = { end, cgEnd, defEnd, blkEnd };
        boolean[] more = { recMore, cgMore, defMore, blkMore };
        for (int i = 0; i < 4; i++) {
            if (!more[i]) {
                continue;
            }
            if (common == null) {
                common = vals[i];
            } else if (common != vals[i]) {
                same = false;
                break;
            }
        }
        if (same && common != null) {
            // parseCursor applies the one value to EVERY section as min(value, size), so a section that is
            // already finished (end == its size) only stays finished when value >= its size; otherwise it
            // would restart at the value and repeat rows that were already returned.
            for (int i = 0; i < 4; i++) {
                if (!more[i] && vals[i] > common) {
                    same = false;
                    break;
                }
            }
        }
        if (same && common != null) {
            return "rev:" + revToken + ":" + common;
        }
        return "rev:" + revToken + ":" + end + "," + cgEnd + "," + defEnd + "," + blkEnd;
    }

    static CursorOffsets parseCursor(String cursor, String expectedRevToken) {
        if (cursor == null || cursor.isBlank()) {
            return new CursorOffsets(0, 0, 0, 0);
        }
        String trimmed = cursor.trim();
        if (trimmed.startsWith("rev:")) {
            int secondColon = trimmed.indexOf(':', 4);
            if (secondColon <= 4) {
                throw new IllegalArgumentException("Invalid pagination cursor: " + cursor);
            }
            String token = trimmed.substring(4, secondColon);
            if (!token.equals(expectedRevToken)) {
                throw new IllegalArgumentException(
                        "triage_cursor_revision_mismatch: cursor does not match current mapping/candidate revisions");
            }
            trimmed = trimmed.substring(secondColon + 1);
        }
        try {
            if (trimmed.contains(",")) {
                String[] parts = trimmed.split(",", -1);
                if (parts.length != 4) {
                    throw new IllegalArgumentException("Invalid pagination cursor: " + cursor);
                }
                int rec = parseNonNegativeInt(parts[0]);
                int cg = parseNonNegativeInt(parts[1]);
                int def = parseNonNegativeInt(parts[2]);
                int blk = parseNonNegativeInt(parts[3]);
                return new CursorOffsets(rec, cg, def, blk);
            }
            int val = parseNonNegativeInt(trimmed);
            return new CursorOffsets(val, val, val, val);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Invalid pagination cursor: " + cursor);
        }
    }

    private static int parseNonNegativeInt(String raw) {
        int val = Integer.parseInt(raw.trim());
        if (val < 0) {
            throw new IllegalArgumentException("cursor must be >= 0");
        }
        return val;
    }

    private static boolean matchesPreviewFilter(MappingRecord r, PreviewOptions opts) {
        if (opts.subjectPrefix() != null && !opts.subjectPrefix().isBlank()) {
            if (r.subjectId() == null || !r.subjectId().startsWith(opts.subjectPrefix().trim())) {
                return false;
            }
        }
        if (opts.objectPrefix() != null && !opts.objectPrefix().isBlank()) {
            if (r.objectId() == null || !r.objectId().startsWith(opts.objectPrefix().trim())) {
                return false;
            }
        }
        if (opts.predicateId() != null && !opts.predicateId().isBlank()) {
            if (r.predicateId() == null || !r.predicateId().equalsIgnoreCase(opts.predicateId().trim())) {
                return false;
            }
        }
        if (opts.minConfidence() != null || opts.maxConfidence() != null) {
            Double conf = null;
            String cs = r.cells().get("confidence");
            if (cs != null && !cs.isBlank()) {
                try {
                    conf = Double.parseDouble(cs.trim());
                } catch (NumberFormatException ignored) {
                }
            }
            if (conf == null) {
                return false;
            }
            if (opts.minConfidence() != null && conf < opts.minConfidence()) {
                return false;
            }
            if (opts.maxConfidence() != null && conf > opts.maxConfidence()) {
                return false;
            }
        }
        return true;
    }

    /** Predicates that assert the two ends overlap, so asserted disjointness between them contradicts. */
    private static final Set<String> OVERLAP_PREDICATES = Set.of(
            "skos:exactMatch", "skos:closeMatch", "skos:broadMatch", "skos:narrowMatch",
            "owl:equivalentClass", "owl:equivalentProperty", "owl:sameAs", "rdfs:subClassOf",
            "rdfs:subPropertyOf", "sssom:superClassOf", "semapv:crossSpeciesExactMatch",
            "semapv:crossSpeciesCloseMatch", "semapv:crossSpeciesBroadMatch",
            "semapv:crossSpeciesNarrowMatch");

    static boolean impliesOverlap(String rawPredicate, Map<String, String> prefixes) {
        if (rawPredicate == null || rawPredicate.isBlank()) {
            return true;                                   // unknown predicate: keep the conservative check
        }
        String compact = SssomValidator.compactPredicate(rawPredicate,
                SssomValidator.predicate(rawPredicate, prefixes));
        return compact == null || OVERLAP_PREDICATES.contains(compact);
    }

    private static List<Map<String, Object>> checkStructuralOntologyConflicts(
            org.semanticweb.owlapi.model.OWLOntology activeOntology,
            List<AnalyzedCandidate> eligible, Map<String, String> prefixes,
            List<BlockedEntry> blocked) {
        if (activeOntology == null || eligible == null || eligible.isEmpty()) {
            return List.of();
        }
        Set<org.semanticweb.owlapi.model.OWLOntology> closure = activeOntology.getImportsClosure();
        Map<String, Set<String>> directParents = new LinkedHashMap<>();
        Map<String, Set<String>> disjointPairs = new LinkedHashMap<>();
        for (org.semanticweb.owlapi.model.OWLOntology ont : closure) {
            for (var ax : ont.getAxioms(org.semanticweb.owlapi.model.AxiomType.SUBCLASS_OF)) {
                if (!ax.getSubClass().isAnonymous() && !ax.getSuperClass().isAnonymous()) {
                    String sub = ax.getSubClass().asOWLClass().getIRI().toString();
                    String sup = ax.getSuperClass().asOWLClass().getIRI().toString();
                    if (!sub.equals(sup)) {
                        directParents.computeIfAbsent(sub, k -> new LinkedHashSet<>()).add(sup);
                    }
                }
            }
            for (var dj : ont.getAxioms(org.semanticweb.owlapi.model.AxiomType.DISJOINT_CLASSES)) {
                List<String> named = new ArrayList<>();
                for (var ce : dj.getClassExpressions()) {
                    if (!ce.isAnonymous()) {
                        named.add(ce.asOWLClass().getIRI().toString());
                    }
                }
                for (int i = 0; i < named.size(); i++) {
                    for (int j = i + 1; j < named.size(); j++) {
                        disjointPairs.computeIfAbsent(named.get(i), k -> new LinkedHashSet<>()).add(named.get(j));
                        disjointPairs.computeIfAbsent(named.get(j), k -> new LinkedHashSet<>()).add(named.get(i));
                    }
                }
            }
        }
        List<Map<String, Object>> findings = new ArrayList<>();
        for (AnalyzedCandidate cand : eligible) {
            String subjIri = expandCurieOrIri(cand.record.subjectId(), prefixes);
            String objIri = expandCurieOrIri(cand.record.objectId(), prefixes);
            if (subjIri == null || objIri == null) {
                continue;
            }
            Set<org.semanticweb.owlapi.model.OWLEntity> subjEnts = activeOntology.getEntitiesInSignature(
                    org.semanticweb.owlapi.model.IRI.create(subjIri),
                    org.semanticweb.owlapi.model.parameters.Imports.INCLUDED);
            Set<org.semanticweb.owlapi.model.OWLEntity> objEnts = activeOntology.getEntitiesInSignature(
                    org.semanticweb.owlapi.model.IRI.create(objIri),
                    org.semanticweb.owlapi.model.parameters.Imports.INCLUDED);
            if (!subjEnts.isEmpty() && !objEnts.isEmpty()) {
                boolean subjIsClass = subjEnts.stream().anyMatch(e -> e.isOWLClass());
                boolean objIsClass = objEnts.stream().anyMatch(e -> e.isOWLClass());
                boolean subjIsProp = subjEnts.stream().anyMatch(e -> e.isOWLObjectProperty() || e.isOWLDataProperty());
                boolean objIsProp = objEnts.stream().anyMatch(e -> e.isOWLObjectProperty() || e.isOWLDataProperty());
                if ((subjIsClass && !subjIsProp && objIsProp && !objIsClass)
                        || (objIsClass && !objIsProp && subjIsProp && !subjIsClass)) {
                    blocked.add(new BlockedEntry(cand.record, List.of("entity_type_mismatch"), List.of()));
                    findings.add(Map.of(
                            "mapping_id", cand.mappingId,
                            "severity", "error",
                            "kind", "entity_type_mismatch",
                            "subject_id", cand.record.subjectId(),
                            "object_id", cand.record.objectId()));
                    continue;
                }
            }
            if (!impliesOverlap(cand.record.predicateId(), prefixes)) {
                // relatedMatch / hasDbXref / seeAlso between disjoint branches are legitimate.
                continue;
            }
            Set<String> subjAnc = ancestorsInclusive(subjIri, directParents);
            Set<String> objAnc = ancestorsInclusive(objIri, directParents);
            String conflictPair = null;
            for (String sa : subjAnc) {
                Set<String> djs = disjointPairs.getOrDefault(sa, Set.of());
                for (String oa : objAnc) {
                    if (djs.contains(oa)) {
                        conflictPair = sa + " disjointWith " + oa;
                        break;
                    }
                }
                if (conflictPair != null) break;
            }
            if (conflictPair != null) {
                blocked.add(new BlockedEntry(cand.record, List.of("structural_disjointness_conflict"), List.of()));
                findings.add(Map.of(
                        "mapping_id", cand.mappingId,
                        "severity", "error",
                        "kind", "structural_disjointness_conflict",
                        "subject_id", cand.record.subjectId(),
                        "object_id", cand.record.objectId(),
                        "conflict", conflictPair));
            }
        }
        return findings;
    }

    private static Set<String> ancestorsInclusive(String start, Map<String, Set<String>> parents) {
        Set<String> visited = new LinkedHashSet<>();
        java.util.Deque<String> queue = new java.util.ArrayDeque<>();
        visited.add(start);
        queue.add(start);
        while (!queue.isEmpty() && visited.size() < 256) {
            String cur = queue.poll();
            for (String p : parents.getOrDefault(cur, Set.of())) {
                if (visited.add(p)) {
                    queue.add(p);
                }
            }
        }
        return visited;
    }

    private static String expandCurieOrIri(String raw, Map<String, String> prefixes) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://") || trimmed.startsWith("urn:")) {
            return trimmed;
        }
        int idx = trimmed.indexOf(':');
        if (idx > 0 && prefixes != null) {
            String ns = prefixes.get(trimmed.substring(0, idx));
            if (ns != null) {
                return ns + trimmed.substring(idx + 1);
            }
        }
        return null;
    }

    private static Map<String, Object> buildCompactEntityContext(
            org.semanticweb.owlapi.model.OWLOntology activeOntology,
            String entityId, Map<String, String> prefixes) {
        String expanded = expandCurieOrIri(entityId, prefixes);
        if (activeOntology == null || expanded == null) {
            return null;
        }
        org.semanticweb.owlapi.model.IRI iri = org.semanticweb.owlapi.model.IRI.create(expanded);
        Set<org.semanticweb.owlapi.model.OWLOntology> closure = activeOntology.getImportsClosure();
        Set<org.semanticweb.owlapi.model.OWLEntity> entities =
                activeOntology.getEntitiesInSignature(iri,
                        org.semanticweb.owlapi.model.parameters.Imports.INCLUDED);
        if (entities.isEmpty()) {
            return null;
        }
        org.semanticweb.owlapi.model.OWLEntity entity = entities.iterator().next();
        Map<String, Object> ctx = new LinkedHashMap<>();
        ctx.put("iri", iri.toString());
        String label = io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport
                .preferredLabel(entity, closure);
        if (label != null) {
            ctx.put("label", label);
        }
        String def = io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport
                .compactDefinition(entity, closure);
        if (def != null) {
            ctx.put("definition", def);
        }
        boolean deprecated = io.github.hakjuoh.protege_mcp.core.impact.SyntacticImpactService
                .isDeprecated(entity, closure);
        ctx.put("deprecated", deprecated);
        if (entity.isOWLClass()) {
            org.semanticweb.owlapi.model.OWLClass cls = entity.asOWLClass();
            List<String> parents = new ArrayList<>();
            Set<org.semanticweb.owlapi.model.OWLClass> siblingSet = new LinkedHashSet<>();
            for (var sup : org.semanticweb.owlapi.search.EntitySearcher.getSuperClasses(cls, closure)) {
                if (!sup.isAnonymous() && !sup.asOWLClass().isOWLThing()) {
                    org.semanticweb.owlapi.model.OWLClass p = sup.asOWLClass();
                    parents.add(io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport.display(p, closure));
                    for (var sub : org.semanticweb.owlapi.search.EntitySearcher.getSubClasses(p, closure)) {
                        if (!sub.isAnonymous() && !sub.asOWLClass().equals(cls) && !sub.asOWLClass().isOWLNothing()) {
                            siblingSet.add(sub.asOWLClass());
                        }
                    }
                }
            }
            ctx.put("direct_parents", parents.stream().distinct().limit(5).toList());
            ctx.put("sibling_count", siblingSet.size());
        }
        return ctx;
    }

    private static SssomDocument documentFromRecords(List<Map<String, String>> rows,
            Map<String, Object> initialMetadata, Map<String, String> initialPrefixes) {
        if (rows.size() > SssomParser.MAX_ROWS) {
            throw new IllegalArgumentException("candidate row count exceeds limit");
        }
        Set<String> columns = new LinkedHashSet<>(SssomDocument.REQUIRED_COLUMNS);
        List<MappingRecord> records = new ArrayList<>(rows.size());
        for (Map<String, String> row : rows) {
            if (row == null) throw new IllegalArgumentException("candidate record must not be null");
            MappingRecord record = new MappingRecord(row);
            columns.addAll(record.cells().keySet());
            records.add(record);
        }
        Map<String, Object> metadata = initialMetadata == null ? Map.of() : initialMetadata;
        Map<String, String> prefixes = initialPrefixes == null ? Map.of() : initialPrefixes;
        return new SssomDocument(metadata, prefixes, List.copyOf(columns), records);
    }

    private static SssomDocument buildNextCanonical(SssomDocument canonical,
            boolean canonicalExists, SssomDocument staged, List<MappingRecord> promoted,
            Map<String, Object> metadataArg, Map<String, String> prefixArg)
            throws SssomStoreException {
        if (promoted.isEmpty() && !canonicalExists) {
            return canonical;
        }
        Map<String, Object> nextMetadata;
        if (!canonicalExists) {
            nextMetadata = new LinkedHashMap<>(staged.metadata());
            nextMetadata.putAll(metadataArg);
        } else {
            nextMetadata = canonical.metadata();
        }
        Map<String, String> nextPrefixes = new LinkedHashMap<>(canonical.prefixMap());
        for (Map.Entry<String, String> entry : staged.prefixMap().entrySet()) {
            String previous = nextPrefixes.putIfAbsent(entry.getKey(), entry.getValue());
            // Promoted rows are copied verbatim, CURIEs included: if the canonical store binds the prefix to
            // a DIFFERENT namespace, a promoted "ex:Y" would silently mean another IRI than the matcher
            // (and the approved preview) produced. Fail closed, like the merge path, when a promoted row
            // actually uses the conflicting prefix.
            if (previous != null && !previous.equals(entry.getValue())
                    && promotedUsesPrefix(promoted, entry.getKey())) {
                throw new SssomStoreException("mapping_prefix_conflict",
                        "staged prefix '" + entry.getKey() + "' is bound to <" + entry.getValue()
                                + "> in the candidate store but to <" + previous
                                + "> in the canonical store; a promoted row would be retargeted",
                        true);
            }
        }
        for (Map.Entry<String, String> entry : prefixArg.entrySet()) {
            String prev = nextPrefixes.putIfAbsent(entry.getKey(), entry.getValue());
            if (prev != null && !prev.equals(entry.getValue())) {
                throw new SssomStoreException("mapping_prefix_conflict",
                        "prefix_map conflicts with existing mapping store prefix " + entry.getKey(),
                        true);
            }
        }
        Set<String> nextColumns = new LinkedHashSet<>(canonical.columns());
        if (nextColumns.isEmpty()) nextColumns.addAll(SssomDocument.REQUIRED_COLUMNS);
        List<MappingRecord> nextRecords = new ArrayList<>(canonical.records());
        for (MappingRecord raw : promoted) {
            MappingRecord materialized = materializePropagatedMetadata(
                    raw, staged.metadata(), nextMetadata);
            nextColumns.addAll(materialized.cells().keySet());
            nextRecords.add(materialized);
        }
        return new SssomDocument(nextMetadata, nextPrefixes, List.copyOf(nextColumns), nextRecords);
    }

    private static boolean promotedUsesPrefix(List<MappingRecord> promoted, String prefix) {
        String head = (prefix.endsWith(":") ? prefix : prefix + ":");
        for (MappingRecord record : promoted) {
            for (String value : record.cells().values()) {
                if (value != null && value.startsWith(head)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static MappingRecord materializePropagatedMetadata(MappingRecord row,
            Map<String, Object> stagedMeta, Map<String, Object> canonicalMeta) {
        if (stagedMeta.isEmpty()) return row;
        Map<String, String> cells = new LinkedHashMap<>(row.cells());
        for (String col : SssomDocument.PROPAGATABLE_COLUMNS) {
            materializeSlot(cells, col, stagedMeta, canonicalMeta);
        }
        materializeSlot(cells, "license", stagedMeta, canonicalMeta);
        return cells.equals(row.cells()) ? row : new MappingRecord(cells);
    }

    private static void materializeSlot(Map<String, String> cells, String column,
            Map<String, Object> stagedMeta, Map<String, Object> canonicalMeta) {
        if (!cells.getOrDefault(column, "").isBlank()) return;
        Object stagedVal = stagedMeta.get(column);
        if (!(stagedVal instanceof String text) || text.isBlank()) return;
        Object canonicalVal = canonicalMeta.get(column);
        if (canonicalVal instanceof String existing && existing.equals(text)) return;
        cells.put(column, text.trim());
    }

    private static void classifyCandidate(MappingRecord record, SssomDocument candidateDoc,
            Set<String> rowDefined, Map<String, String> candidatePrefixes,
            SssomValidationPolicy rules, SssomEntityIndex entities,
            CanonicalIndex canonicalIndex, Map<String, List<MappingRecord>> byId,
            boolean docPrefixErrors, List<SssomFinding> docPrefixFindings,
            List<AnalyzedCandidate> eligible, List<DeferredEntry> deferred,
            List<BlockedEntry> blocked) {
        SssomValidator.Findings recFindings = new SssomValidator.Findings();
        List<SssomValidator.Edge> recDirectional = new ArrayList<>();
        if (docPrefixErrors) {
            for (SssomFinding finding : docPrefixFindings) {
                if ("error".equals(finding.severity())) {
                    recFindings.add(finding.severity(), finding.code(),
                            record.mappingId(), finding.column(), finding.message());
                }
            }
        }
        SssomValidator.validateRecord(candidateDoc, rowDefined, record, rules, entities,
                candidatePrefixes, recDirectional, recFindings);

        List<SssomFinding> rowErrors = new ArrayList<>();
        for (SssomFinding finding : recFindings.values) {
            if ("error".equals(finding.severity())) rowErrors.add(finding);
        }
        List<String> reasons = new ArrayList<>();
        List<MappingRecord> idCollisions = byId.get(record.mappingId());
        if (idCollisions != null && idCollisions.stream().skip(1).anyMatch(other -> !other.equals(idCollisions.get(0)))) {
            reasons.add("mapping_id_conflict");
        }

        String subject = SssomValidator.endpointKey(
                candidateDoc, rowDefined, record, true, candidatePrefixes);
        String object = SssomValidator.endpointKey(
                candidateDoc, rowDefined, record, false, candidatePrefixes);
        String predicate = SssomValidator.predicate(record.predicateId(), candidatePrefixes);
        String compact = SssomValidator.compactPredicate(record.predicateId(), predicate);
        boolean exactPredicate = SssomValidator.EXACT.contains(compact);
        boolean negated = SssomValidator.negated(record);

        if (negated) {
            reasons.add("negated_mapping_cannot_auto_promote");
        }
        if (SssomValidator.specialEndpoint(subject) || SssomValidator.specialEndpoint(object)) {
            reasons.add("special_endpoint_not_promotable");
        }
        if (!negated && subject != null && subject.equals(object)) {
            reasons.add("self_mapping");
        }
        for (SssomFinding error : rowErrors) {
            if (!reasons.contains(error.code())) reasons.add(error.code());
        }

        if (!reasons.isEmpty() || !rowErrors.isEmpty()) {
            blocked.add(new BlockedEntry(record, reasons, rowErrors));
            return;
        }

        TripleKey key = new TripleKey(subject, predicate, object, false);
        String existingCanonicalId = canonicalIndex.activeTriples.get(key);
        if (existingCanonicalId != null) {
            deferred.add(new DeferredEntry(record, "already_in_canonical", existingCanonicalId));
            return;
        }

        if (exactPredicate) {
            boolean subjectConflict = canonicalIndex.exactSubjectsToObjects
                    .getOrDefault(subject, Set.of()).stream().anyMatch(other -> !other.equals(object));
            boolean objectConflict = canonicalIndex.exactObjectsToSubjects
                    .getOrDefault(object, Set.of()).stream().anyMatch(other -> !other.equals(subject));
            if (subjectConflict || objectConflict) {
                reasons.add("canonical_exact_conflict");
            }
        }
        if (!recDirectional.isEmpty()) {
            List<SssomValidator.Edge> withCanonical = new ArrayList<>(canonicalIndex.directionalEdges);
            withCanonical.addAll(recDirectional);
            SssomValidator.Findings cycleFindings = new SssomValidator.Findings();
            SssomValidator.validateCycles(withCanonical, rules, cycleFindings);
            if (cycleFindings.hasErrors()) {
                reasons.add("canonical_directional_cycle");
            }
        }
        if (!rules.manyToOneRules().isEmpty()) {
            SssomValidator.Findings m2oFindings = new SssomValidator.Findings();
            SssomDocument synthetic = appendToCanonical(
                    canonicalIndex.document, candidatePrefixes, record);
            SssomValidator.validateManyToOne(
                    synthetic, synthetic.rowDefinedColumns(), rules,
                    mergedPrefixes(canonicalIndex.prefixes, candidatePrefixes), m2oFindings);
            if (m2oFindings.hasErrors()) {
                reasons.add("canonical_many_to_one_conflict");
            }
        }

        if (!reasons.isEmpty()) {
            blocked.add(new BlockedEntry(record, reasons, List.of()));
            return;
        }

        BigDecimal confidence = parseConfidence(record.value("confidence"));
        int specificity = PREDICATE_SPECIFICITY.getOrDefault(compact, 0);
        int deprecationScore = deprecationScore(subject, object, entities);
        String rowSha = sha256(canonicalRowString(candidateDoc.columns(), record));
        SssomValidator.Edge directionalEdge = recDirectional.isEmpty() ? null : recDirectional.get(0);
        eligible.add(new AnalyzedCandidate(record, record.mappingId(), subject, object,
                predicate, compact, exactPredicate, confidence, specificity,
                deprecationScore, rowSha, directionalEdge));
    }

    private static MatchingResult resolveStableMatching(List<AnalyzedCandidate> sortedEligible,
            CanonicalIndex canonicalIndex, SssomDocument candidateDoc,
            Set<String> candidateRowDefined, Map<String, String> candidatePrefixes,
            SssomValidationPolicy rules) {
        Map<String, AnalyzedCandidate> winnerBySubject = new LinkedHashMap<>();
        Map<String, AnalyzedCandidate> winnerByObject = new LinkedHashMap<>();
        List<AnalyzedCandidate> recommended = new ArrayList<>();
        List<DeferredEntry> competingDeferred = new ArrayList<>();
        List<SssomValidator.Edge> runningDirectional = new ArrayList<>(canonicalIndex.directionalEdges);
        SssomDocument runningCanonical = canonicalIndex.document;

        UnionFind unionFind = new UnionFind(sortedEligible.size());
        Map<String, List<Integer>> bySubjectIdx = new LinkedHashMap<>();
        Map<String, List<Integer>> byObjectIdx = new LinkedHashMap<>();
        for (int i = 0; i < sortedEligible.size(); i++) {
            AnalyzedCandidate candidate = sortedEligible.get(i);
            bySubjectIdx.computeIfAbsent(candidate.subjectKey, ignored -> new ArrayList<>()).add(i);
            byObjectIdx.computeIfAbsent(candidate.objectKey, ignored -> new ArrayList<>()).add(i);
        }
        Map<Integer, String> decisionReason = new LinkedHashMap<>();

        List<Integer> acceptedDirectionalSourceIndices = new ArrayList<>();
        List<Integer> acceptedRecordIndices = new ArrayList<>();

        for (int i = 0; i < sortedEligible.size(); i++) {
            AnalyzedCandidate candidate = sortedEligible.get(i);
            AnalyzedCandidate subjectWinner = winnerBySubject.get(candidate.subjectKey);
            AnalyzedCandidate objectWinner = winnerByObject.get(candidate.objectKey);
            if (subjectWinner != null) {
                competingDeferred.add(new DeferredEntry(
                        candidate.record, "competing_subject", subjectWinner.mappingId));
                decisionReason.put(i, "competing_subject");
                linkEndpoint(bySubjectIdx.get(candidate.subjectKey), unionFind);
                continue;
            }
            if (objectWinner != null) {
                competingDeferred.add(new DeferredEntry(
                        candidate.record, "competing_object", objectWinner.mappingId));
                decisionReason.put(i, "competing_object");
                linkEndpoint(byObjectIdx.get(candidate.objectKey), unionFind);
                continue;
            }
            if (candidate.directionalEdge != null) {
                List<SssomValidator.Edge> trial = new ArrayList<>(runningDirectional.size() + 1);
                trial.addAll(runningDirectional);
                trial.add(candidate.directionalEdge);
                SssomValidator.Findings cycleFindings = new SssomValidator.Findings();
                SssomValidator.validateCycles(trial, rules, cycleFindings);
                if (cycleFindings.hasErrors()) {
                    Integer conflictAnchor = linkCycleConflict(
                            i, candidate.directionalEdge, canonicalIndex.directionalEdges.size(),
                            runningDirectional, acceptedDirectionalSourceIndices, unionFind);
                    String protector = conflictAnchor != null
                            ? sortedEligible.get(conflictAnchor).mappingId
                            : findBlockingWinnerId(recommended);
                    competingDeferred.add(new DeferredEntry(
                            candidate.record, "competing_directional_cycle", protector));
                    decisionReason.put(i, "competing_directional_cycle");
                    continue;
                }
            }
            if (!rules.manyToOneRules().isEmpty()) {
                SssomDocument trialDoc = appendToCanonical(
                        runningCanonical, candidatePrefixes, candidate.record);
                SssomValidator.Findings m2oFindings = new SssomValidator.Findings();
                SssomValidator.validateManyToOne(trialDoc, trialDoc.rowDefinedColumns(), rules,
                        mergedPrefixes(canonicalIndex.prefixes, candidatePrefixes), m2oFindings);
                if (m2oFindings.hasErrors()) {
                    Integer anchor = acceptedRecordIndices.isEmpty()
                            ? null : acceptedRecordIndices.get(acceptedRecordIndices.size() - 1);
                    for (int accIdx : acceptedRecordIndices) {
                        if (sortedEligible.get(accIdx).objectKey.equals(candidate.objectKey)) {
                            unionFind.union(accIdx, i);
                            anchor = accIdx;
                        }
                    }
                    String protector = anchor != null
                            ? sortedEligible.get(anchor).mappingId
                            : findBlockingWinnerId(recommended);
                    competingDeferred.add(new DeferredEntry(
                            candidate.record, "competing_many_to_one", protector));
                    decisionReason.put(i, "competing_many_to_one");
                    continue;
                }
                runningCanonical = trialDoc;
            }

            winnerBySubject.put(candidate.subjectKey, candidate);
            winnerByObject.put(candidate.objectKey, candidate);
            if (candidate.directionalEdge != null) {
                runningDirectional.add(candidate.directionalEdge);
                acceptedDirectionalSourceIndices.add(i);
            }
            acceptedRecordIndices.add(i);
            recommended.add(candidate);
            decisionReason.put(i, "recommended");
        }

        // Link all endpoint-sharing candidates whenever any candidate sharing a subject or object was deferred.
        for (int i = 0; i < sortedEligible.size(); i++) {
            AnalyzedCandidate candidate = sortedEligible.get(i);
            List<Integer> sPeers = bySubjectIdx.get(candidate.subjectKey);
            if (sPeers.size() > 1) linkEndpoint(sPeers, unionFind);
            List<Integer> oPeers = byObjectIdx.get(candidate.objectKey);
            if (oPeers.size() > 1) linkEndpoint(oPeers, unionFind);
        }

        Map<Integer, List<Integer>> components = new LinkedHashMap<>();
        for (int i = 0; i < sortedEligible.size(); i++) {
            int root = unionFind.find(i);
            components.computeIfAbsent(root, ignored -> new ArrayList<>()).add(i);
        }

        List<ConflictGroup> groups = new ArrayList<>();
        for (List<Integer> memberIndices : components.values()) {
            if (memberIndices.size() < 2) continue;
            List<AnalyzedCandidate> members = memberIndices.stream()
                    .map(sortedEligible::get).toList();
            List<String> memberStatuses = memberIndices.stream()
                    .map(idx -> decisionReason.getOrDefault(idx, "deferred")).toList();
            groups.add(ConflictGroup.from(members, memberStatuses));
        }

        // A conflict group's top-ranked candidate is only the DEFAULT of a choice the curator still has to
        // make (accept it, pick a competitor, or defer the group). Listing it in recommended_accept as well
        // — with no conflict marker, and paginated separately from the groups — let a caller that promotes
        // "recommended_accept" commit a candidate the curator deferred or lost. recommended_accept therefore
        // holds ONLY uncontested candidates; contested winners are surfaced inside their conflict group.
        Set<String> contested = new LinkedHashSet<>();
        for (ConflictGroup group : groups) {
            for (AnalyzedCandidate member : group.candidates()) {
                contested.add(member.mappingId);
            }
        }
        List<AnalyzedCandidate> uncontested = recommended.stream()
                .filter(candidate -> !contested.contains(candidate.mappingId))
                .toList();
        return new MatchingResult(uncontested, groups, competingDeferred);
    }

    private static Integer linkCycleConflict(int candidateIdx, SssomValidator.Edge added,
            int canonicalCount, List<SssomValidator.Edge> runningDirectional,
            List<Integer> acceptedDirectionalSourceIndices, UnionFind unionFind) {
        // Connect the rejected cycle edge to the accepted staged edges participating in its path.
        Integer anchor = null;
        for (int k = 0; k < acceptedDirectionalSourceIndices.size(); k++) {
            SssomValidator.Edge edge = runningDirectional.get(canonicalCount + k);
            if (edge.from().equals(added.to()) || edge.to().equals(added.from())) {
                int acceptedIdx = acceptedDirectionalSourceIndices.get(k);
                unionFind.union(acceptedIdx, candidateIdx);
                if (anchor == null) anchor = acceptedIdx;
            }
        }
        if (anchor == null && !acceptedDirectionalSourceIndices.isEmpty()) {
            anchor = acceptedDirectionalSourceIndices.get(acceptedDirectionalSourceIndices.size() - 1);
            unionFind.union(anchor, candidateIdx);
        }
        return anchor;
    }

    private static void linkEndpoint(List<Integer> indices, UnionFind unionFind) {
        if (indices == null || indices.size() < 2) return;
        int head = indices.get(0);
        for (int i = 1; i < indices.size(); i++) {
            unionFind.union(head, indices.get(i));
        }
    }

    private static String findBlockingWinnerId(List<AnalyzedCandidate> recommended) {
        return recommended.isEmpty() ? null : recommended.get(recommended.size() - 1).mappingId;
    }

    private static SssomDocument appendToCanonical(SssomDocument base,
            Map<String, String> extraPrefixes, MappingRecord record) {
        Map<String, String> prefixes = mergedPrefixes(base.prefixMap(), extraPrefixes);
        Set<String> cols = new LinkedHashSet<>(base.columns());
        cols.addAll(record.cells().keySet());
        List<MappingRecord> records = new ArrayList<>(base.records().size() + 1);
        records.addAll(base.records());
        records.add(record);
        return new SssomDocument(base.metadata(), prefixes, List.copyOf(cols), records);
    }

    private static Map<String, String> mergedPrefixes(Map<String, String> first,
            Map<String, String> second) {
        Map<String, String> merged = new LinkedHashMap<>(first);
        second.forEach(merged::putIfAbsent);
        return merged;
    }

    private static BigDecimal parseConfidence(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            BigDecimal val = new BigDecimal(raw.trim());
            if (val.compareTo(BigDecimal.ZERO) >= 0 && val.compareTo(BigDecimal.ONE) <= 0) {
                return val;
            }
        } catch (NumberFormatException ignored) {
            // Invalid confidence is already reported cleanly by SssomValidator.
        }
        return null;
    }

    private static int deprecationScore(String subject, String object, SssomEntityIndex entities) {
        if (entities == null || !entities.available()) return 2;
        int deprecated = 0;
        if (subject != null && entities.deprecated().contains(subject)) deprecated++;
        if (object != null && entities.deprecated().contains(object)) deprecated++;
        return 2 - deprecated;
    }

    private static String canonicalRowString(List<String> columns, MappingRecord record) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < columns.size(); i++) {
            if (i > 0) sb.append('\t');
            sb.append(record.value(columns.get(i)));
        }
        return sb.toString();
    }

    private static String sha256(String input) {
        return "sha256:" + io.github.hakjuoh.protege_mcp.contracts.Digests.sha256Hex(input);
    }

    private static int boundedRange(int value, int min, int max, String field) {
        if (value < min || value > max) {
            throw new IllegalArgumentException(field + " must be between " + min + " and " + max);
        }
        return value;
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

    private static final Comparator<AnalyzedCandidate> CANDIDATE_ORDER = (left, right) -> {
        int cmp = compareConfidenceDesc(left.confidence, right.confidence);
        if (cmp != 0) return cmp;
        cmp = Integer.compare(right.specificityRank, left.specificityRank);
        if (cmp != 0) return cmp;
        cmp = left.predicateExpanded.compareTo(right.predicateExpanded);
        if (cmp != 0) return cmp;
        cmp = Integer.compare(right.deprecationScore, left.deprecationScore);
        if (cmp != 0) return cmp;
        cmp = left.subjectKey.compareTo(right.subjectKey);
        if (cmp != 0) return cmp;
        cmp = left.objectKey.compareTo(right.objectKey);
        if (cmp != 0) return cmp;
        cmp = left.mappingId.compareTo(right.mappingId);
        if (cmp != 0) return cmp;
        return left.rowSha256.compareTo(right.rowSha256);
    };

    private static int compareConfidenceDesc(BigDecimal left, BigDecimal right) {
        if (left == null && right == null) return 0;
        if (left == null) return 1;
        if (right == null) return -1;
        return right.compareTo(left);
    }

    private record TripleKey(String subject, String predicate, String object, boolean negated) {
    }

    private record AnalyzedCandidate(MappingRecord record, String mappingId, String subjectKey,
            String objectKey, String predicateExpanded, String predicateCompact,
            boolean exactPredicate, BigDecimal confidence, int specificityRank,
            int deprecationScore, String rowSha256, SssomValidator.Edge directionalEdge) {

        Map<String, Object> toSummaryJson() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("mapping_id", mappingId);
            map.put("subject_id", record.subjectId());
            map.put("predicate_id", record.predicateId());
            map.put("object_id", record.objectId());
            if (confidence != null) {
                map.put("confidence", confidence.toPlainString());
            }
            map.put("specificity_rank", specificityRank);
            map.put("deprecation_score", deprecationScore);
            return map;
        }
    }

    private record DeferredEntry(MappingRecord record, String reason, String supersededBy) {
        String mappingId() {
            return record.mappingId();
        }

        Map<String, Object> toJson() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("mapping_id", record.mappingId());
            map.put("subject_id", record.subjectId());
            map.put("predicate_id", record.predicateId());
            map.put("object_id", record.objectId());
            map.put("reason", reason);
            if (supersededBy != null) map.put("superseded_by", supersededBy);
            return map;
        }
    }

    private record BlockedEntry(MappingRecord record, List<String> reasons,
            List<SssomFinding> findings) {
        String mappingId() {
            return record.mappingId();
        }

        Map<String, Object> toJson() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("mapping_id", record.mappingId());
            map.put("subject_id", record.subjectId());
            map.put("predicate_id", record.predicateId());
            map.put("object_id", record.objectId());
            map.put("reasons", List.copyOf(reasons));
            map.put("findings", findings.stream().map(SssomToolService::findingJson).toList());
            return map;
        }
    }

    private record ConflictGroup(String groupId, List<String> subjectIds, List<String> objectIds,
            String winnerMappingId, List<AnalyzedCandidate> candidates, List<String> statuses,
            Map<String, Object> askUserChoicePrompt) {

        static ConflictGroup from(List<AnalyzedCandidate> members, List<String> statuses) {
            Set<String> subjects = new LinkedHashSet<>();
            Set<String> objects = new LinkedHashSet<>();
            List<String> sortedIds = members.stream().map(AnalyzedCandidate::mappingId).sorted().toList();
            String groupId = "cg:" + sha256(String.join("|", sortedIds))
                    .substring("sha256:".length(), "sha256:".length() + 12);
            String winnerId = null;
            for (int i = 0; i < members.size(); i++) {
                AnalyzedCandidate member = members.get(i);
                subjects.add(member.record.subjectId());
                objects.add(member.record.objectId());
                if (winnerId == null && "recommended".equals(statuses.get(i))) {
                    winnerId = member.mappingId;
                }
            }
            Map<String, Object> prompt = buildChoicePrompt(subjects, members, statuses, winnerId);
            return new ConflictGroup(groupId, List.copyOf(subjects), List.copyOf(objects),
                    winnerId, members, statuses, prompt);
        }

        private static Map<String, Object> buildChoicePrompt(Set<String> subjects,
                List<AnalyzedCandidate> members, List<String> statuses, String winnerId) {
            String focus = String.join(", ", subjects.stream().limit(3).toList());
            if (subjects.size() > 3) focus += " (+" + (subjects.size() - 3) + " more)";
            String question = "Resolve competing SSSOM candidate mappings for " + focus
                    + " (" + members.size() + " candidates):";
            if (question.length() > 500) {
                question = question.substring(0, 497) + "...";
            }
            List<Map<String, Object>> options = new ArrayList<>();
            int shown = Math.min(members.size(), MAX_CHOICE_CANDIDATES);
            for (int i = 0; i < shown; i++) {
                AnalyzedCandidate member = members.get(i);
                String status = statuses.get(i);
                String conf = member.confidence == null ? "none" : member.confidence.toPlainString();
                String label = member.record.subjectId() + " [" + member.record.predicateId() + "] "
                        + member.record.objectId() + " (conf=" + conf + ")";
                if (label.length() > 140) label = label.substring(0, 137) + "...";
                Map<String, Object> option = new LinkedHashMap<>();
                option.put("id", member.mappingId);
                option.put("label", label);
                option.put("description", "Rank #" + (i + 1) + " | status=" + status
                        + " | specificity=" + member.specificityRank
                        + " | dep_score=" + member.deprecationScore);
                options.add(option);
            }
            Map<String, Object> defer = new LinkedHashMap<>();
            defer.put("id", "defer");
            defer.put("label", "Defer group");
            defer.put("description", "Keep candidates staged without promoting or rejecting.");
            options.add(defer);

            Map<String, Object> prompt = new LinkedHashMap<>();
            prompt.put("question", question);
            prompt.put("options", List.copyOf(options));
            prompt.put("default_option", winnerId != null ? winnerId : "defer");
            return prompt;
        }

        Map<String, Object> toJson() {
            return toJsonWithContext(null, Map.of());
        }

        Map<String, Object> toJsonWithContext(
                org.semanticweb.owlapi.model.OWLOntology activeOntology,
                Map<String, String> prefixes) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("group_id", groupId);
            map.put("subject_ids", subjectIds);
            map.put("object_ids", objectIds);
            if (winnerMappingId != null) map.put("winner_mapping_id", winnerMappingId);
            List<Map<String, Object>> memberList = new ArrayList<>(candidates.size());
            Map<String, String> hintByMappingId = new LinkedHashMap<>();
            for (int i = 0; i < candidates.size(); i++) {
                AnalyzedCandidate member = candidates.get(i);
                String status = statuses.get(i);
                Map<String, Object> item = member.toSummaryJson();
                item.put("recommended", "recommended".equals(status));
                item.put("status", "recommended".equals(status) ? "recommended" : "deferred");
                item.put("reason", status);
                if (activeOntology != null) {
                    Map<String, Object> sCtx = buildCompactEntityContext(
                            activeOntology, member.record.subjectId(), prefixes);
                    Map<String, Object> oCtx = buildCompactEntityContext(
                            activeOntology, member.record.objectId(), prefixes);
                    if (sCtx != null) item.put("subject_context", sCtx);
                    if (oCtx != null) item.put("object_context", oCtx);
                    StringBuilder hint = new StringBuilder();
                    Map<String, Object> hintCtx = oCtx != null ? oCtx : sCtx;
                    if (hintCtx != null) {
                        if (hintCtx.get("label") instanceof String l) hint.append("label=").append(l);
                        if (hintCtx.get("direct_parents") instanceof List<?> ps && !ps.isEmpty()) {
                            if (!hint.isEmpty()) hint.append(" | ");
                            hint.append("parents=").append(ps.stream().map(Object::toString).limit(2).toList());
                        }
                        if (hintCtx.get("definition") instanceof String d) {
                            if (!hint.isEmpty()) hint.append(" | ");
                            hint.append(d.length() > 80 ? d.substring(0, 77) + "..." : d);
                        }
                    }
                    if (!hint.isEmpty()) {
                        hintByMappingId.put(member.mappingId, hint.toString());
                    }
                }
                memberList.add(item);
            }
            map.put("candidates", List.copyOf(memberList));
            if (hintByMappingId.isEmpty()) {
                map.put("ask_user_choice_prompt", askUserChoicePrompt);
            } else {
                Map<String, Object> enrichedPrompt = new LinkedHashMap<>(askUserChoicePrompt);
                if (askUserChoicePrompt.get("options") instanceof List<?> opts) {
                    List<Map<String, Object>> newOpts = new ArrayList<>(opts.size());
                    for (Object o : opts) {
                        if (o instanceof Map<?, ?> om) {
                            Map<String, Object> copy = new LinkedHashMap<>();
                            om.forEach((k, v) -> copy.put(String.valueOf(k), v));
                            String id = String.valueOf(copy.get("id"));
                            String hint = hintByMappingId.get(id);
                            if (hint != null) {
                                copy.put("description", copy.get("description") + " | " + hint);
                            }
                            newOpts.add(copy);
                        }
                    }
                    enrichedPrompt.put("options", List.copyOf(newOpts));
                }
                map.put("ask_user_choice_prompt", enrichedPrompt);
            }
            return map;
        }
    }

    private record MatchingResult(List<AnalyzedCandidate> recommended,
            List<ConflictGroup> conflictGroups, List<DeferredEntry> competingDeferred) {
    }

    private static final class CanonicalIndex {
        final SssomDocument document;
        final Map<String, String> prefixes;
        final Map<TripleKey, String> activeTriples;
        final Map<String, Set<String>> exactSubjectsToObjects;
        final Map<String, Set<String>> exactObjectsToSubjects;
        final List<SssomValidator.Edge> directionalEdges;

        private CanonicalIndex(SssomDocument document, Map<String, String> prefixes,
                Map<TripleKey, String> activeTriples,
                Map<String, Set<String>> exactSubjectsToObjects,
                Map<String, Set<String>> exactObjectsToSubjects,
                List<SssomValidator.Edge> directionalEdges) {
            this.document = document;
            this.prefixes = prefixes;
            this.activeTriples = activeTriples;
            this.exactSubjectsToObjects = exactSubjectsToObjects;
            this.exactObjectsToSubjects = exactObjectsToSubjects;
            this.directionalEdges = directionalEdges;
        }

        static CanonicalIndex build(SssomDocument canonicalDoc, SssomValidationPolicy rules,
                SssomEntityIndex entities) {
            SssomValidator.Findings findings = new SssomValidator.Findings();
            Map<String, String> prefixes = SssomValidator.prefixes(canonicalDoc, rules, findings);
            Set<String> rowDefined = canonicalDoc.rowDefinedColumns();
            Map<TripleKey, String> activeTriples = new LinkedHashMap<>();
            Map<String, Set<String>> exactSubjects = new LinkedHashMap<>();
            Map<String, Set<String>> exactObjects = new LinkedHashMap<>();
            List<SssomValidator.Edge> directional = new ArrayList<>();
            for (MappingRecord record : canonicalDoc.records()) {
                SssomValidator.validateRecord(canonicalDoc, rowDefined, record, rules,
                        entities, prefixes, directional, findings);
                if (SssomValidator.negated(record)) continue;
                String subject = SssomValidator.endpointKey(
                        canonicalDoc, rowDefined, record, true, prefixes);
                String object = SssomValidator.endpointKey(
                        canonicalDoc, rowDefined, record, false, prefixes);
                String predicate = SssomValidator.predicate(record.predicateId(), prefixes);
                if (subject == null || object == null || predicate == null) continue;
                activeTriples.putIfAbsent(
                        new TripleKey(subject, predicate, object, false), record.mappingId());
                String compact = SssomValidator.compactPredicate(record.predicateId(), predicate);
                if (SssomValidator.EXACT.contains(compact)
                        && !SssomValidator.NO_TERM_FOUND.equals(subject)
                        && !SssomValidator.NO_TERM_FOUND.equals(object)
                        && !subject.equals(object)) {
                    exactSubjects.computeIfAbsent(subject, ignored -> new LinkedHashSet<>())
                            .add(object);
                    exactObjects.computeIfAbsent(object, ignored -> new LinkedHashSet<>())
                            .add(subject);
                }
            }
            return new CanonicalIndex(canonicalDoc, prefixes, activeTriples,
                    exactSubjects, exactObjects, directional);
        }
    }

    private static final class UnionFind {
        private final int[] parent;

        UnionFind(int size) {
            this.parent = new int[size];
            for (int i = 0; i < size; i++) parent[i] = i;
        }

        int find(int index) {
            while (parent[index] != index) {
                parent[index] = parent[parent[index]];
                index = parent[index];
            }
            return index;
        }

        void union(int left, int right) {
            int r1 = find(left);
            int r2 = find(right);
            if (r1 != r2) parent[r2] = r1;
        }
    }
}
