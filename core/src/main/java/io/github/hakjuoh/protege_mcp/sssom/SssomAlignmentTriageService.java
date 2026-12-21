package io.github.hakjuoh.protege_mcp.sssom;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.semanticweb.owlapi.model.OWLOntology;

import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;

/**
 * Isolated external-matcher SSSOM candidate staging, deterministic 1:1 triage projection preview,
 * and dual-CAS promotion into the canonical mapping store.
 */
public final class SssomAlignmentTriageService {

    public static final int DEFAULT_PREVIEW_LIMIT = 50;
    public static final int MAX_PREVIEW_LIMIT = 200;
    public static final int DEFAULT_MAX_CONFLICTS = 20;
    public static final int MAX_CONFLICTS = 50;
    public static final Set<String> ALLOWED_REJECT_REASON_CODES =
            SssomTriageCommitter.ALLOWED_REJECT_REASON_CODES;

    private static final String DEFAULT_CANONICAL_NAME = "mappings.sssom.tsv";
    private static final String DEFAULT_CANDIDATES_NAME = "mapping-candidates.sssom.tsv";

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
            AtomicReference<List<MintCandidateRecord>> stagedMintsRef = new AtomicReference<>();
            SssomMappingStore.MintStageAction capturingMint = mintAction == null ? null : () -> {
                List<MintCandidateRecord> list = mintAction.run();
                stagedMintsRef.set(list);
                return list;
            };
            SssomMappingStore.FileImport staged = hasSource
                    ? candidateStore.stageFile(expectedCandidateRevision, source, mode, policy,
                            entities, guard, capturingMint)
                    : candidateStore.stageDocument(expectedCandidateRevision,
                            SssomTriagePromoter.documentFromRecords(
                                    records, initialMetadata, initialPrefixes),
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
            PreviewOptions options, OWLOntology activeOntology)
            throws IOException {
        return SssomTriagePreviewer.preview(canonicalStore, candidateStore, policy, entities,
                limit, maxConflicts, options, activeOntology);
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

    public static Map<String, Object> commit(SssomMappingStore canonicalStore,
            SssomMappingStore candidateStore, String expectedMappingRevision,
            String expectedCandidateRevision, List<String> acceptMappingIds,
            List<String> rejectMappingIds, Map<String, String> rejectReasons,
            List<String> acceptMintIds, List<String> rejectMintIds,
            Map<String, Object> initialMetadata,
            Map<String, String> initialPrefixes, SssomValidationPolicy policy,
            SssomEntityIndex entities, SssomMappingStore.MutationGuard guard) throws IOException {
        return SssomTriageCommitter.commit(canonicalStore, candidateStore, expectedMappingRevision,
                expectedCandidateRevision, acceptMappingIds, rejectMappingIds, rejectReasons,
                acceptMintIds, rejectMintIds, initialMetadata, initialPrefixes, policy, entities,
                guard);
    }

    record CursorOffsets(int recommended, int conflicts, int deferred, int blocked) {
    }

    static String encodeNextCursor(String revToken,
            int end, boolean recMore,
            int cgEnd, boolean cgMore,
            int defEnd, boolean defMore,
            int blkEnd, boolean blkMore) {
        return SssomTriagePreviewer.encodeNextCursor(revToken,
                end, recMore, cgEnd, cgMore, defEnd, defMore, blkEnd, blkMore);
    }

    static CursorOffsets parseCursor(String cursor, String expectedRevToken) {
        SssomTriagePreviewer.CursorOffsets parsed =
                SssomTriagePreviewer.parseCursor(cursor, expectedRevToken);
        return new CursorOffsets(parsed.recommended(), parsed.conflicts(),
                parsed.deferred(), parsed.blocked());
    }

    static boolean impliesOverlap(String rawPredicate, Map<String, String> prefixes) {
        return SssomTriageMatcher.impliesOverlap(rawPredicate, prefixes);
    }
}
