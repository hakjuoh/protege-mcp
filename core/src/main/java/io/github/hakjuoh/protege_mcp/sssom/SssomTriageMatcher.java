package io.github.hakjuoh.protege_mcp.sssom;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import io.github.hakjuoh.protege_mcp.contracts.Digests;

/**
 * Candidate classification, deterministic ranking, union-find conflict grouping, and stable 1:1
 * matching for SSSOM alignment triage.
 */
final class SssomTriageMatcher {

    private static final int MAX_CHOICE_CANDIDATES = 9;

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

    /** Predicates that assert the two ends overlap, so asserted disjointness between them contradicts. */
    private static final Set<String> OVERLAP_PREDICATES = Set.of(
            "skos:exactMatch", "skos:closeMatch", "skos:broadMatch", "skos:narrowMatch",
            "owl:equivalentClass", "owl:equivalentProperty", "owl:sameAs", "rdfs:subClassOf",
            "rdfs:subPropertyOf", "sssom:superClassOf", "semapv:crossSpeciesExactMatch",
            "semapv:crossSpeciesCloseMatch", "semapv:crossSpeciesBroadMatch",
            "semapv:crossSpeciesNarrowMatch");

    static final Comparator<AnalyzedCandidate> CANDIDATE_ORDER = (left, right) -> {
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

    private SssomTriageMatcher() {
    }

    static boolean impliesOverlap(String rawPredicate, Map<String, String> prefixes) {
        if (rawPredicate == null || rawPredicate.isBlank()) {
            return true;                                   // unknown predicate: keep the conservative check
        }
        String compact = SssomValidator.compactPredicate(rawPredicate,
                SssomValidator.predicate(rawPredicate, prefixes));
        return compact == null || OVERLAP_PREDICATES.contains(compact);
    }

    record CandidateClassification(
            CanonicalIndex canonicalIndex,
            Map<String, String> candidatePrefixes,
            Set<String> rowDefined,
            List<AnalyzedCandidate> eligible,
            List<DeferredEntry> deferred,
            List<BlockedEntry> blocked) {
    }

    static CandidateClassification classifyAll(SssomDocument canonicalDoc,
            SssomDocument candidateDoc, SssomValidationPolicy rules,
            SssomEntityIndex entities) {
        CanonicalIndex canonicalIndex = CanonicalIndex.build(canonicalDoc, rules, entities);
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
                    rules, entities, canonicalIndex, byId, docPrefixErrors,
                    docPrefixFindings.values, eligible, deferred, blocked);
        }
        return new CandidateClassification(canonicalIndex, candidatePrefixes, rowDefined,
                eligible, deferred, blocked);
    }

    static List<ConflictGroup> projectConflictGroups(SssomDocument canonicalDoc,
            SssomDocument candidateDoc, SssomValidationPolicy rules,
            SssomEntityIndex entities) {
        CandidateClassification classified = classifyAll(canonicalDoc, candidateDoc, rules, entities);
        classified.eligible().sort(CANDIDATE_ORDER);
        return resolveStableMatching(classified.eligible(), classified.canonicalIndex(),
                candidateDoc, classified.rowDefined(), classified.candidatePrefixes(), rules)
                .conflictGroups();
    }

    static void classifyCandidate(MappingRecord record, SssomDocument candidateDoc,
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
            SssomDocument synthetic = SssomTriagePromoter.appendToCanonical(
                    canonicalIndex.document, candidatePrefixes, record);
            SssomValidator.validateManyToOne(
                    synthetic, synthetic.rowDefinedColumns(), rules,
                    SssomTriagePromoter.mergedPrefixes(canonicalIndex.prefixes, candidatePrefixes),
                    m2oFindings);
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

    static MatchingResult resolveStableMatching(List<AnalyzedCandidate> sortedEligible,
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
                SssomDocument trialDoc = SssomTriagePromoter.appendToCanonical(
                        runningCanonical, candidatePrefixes, candidate.record);
                SssomValidator.Findings m2oFindings = new SssomValidator.Findings();
                SssomValidator.validateManyToOne(trialDoc, trialDoc.rowDefinedColumns(), rules,
                        SssomTriagePromoter.mergedPrefixes(canonicalIndex.prefixes, candidatePrefixes),
                        m2oFindings);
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
        return "sha256:" + Digests.sha256Hex(input);
    }

    private static int compareConfidenceDesc(BigDecimal left, BigDecimal right) {
        if (left == null && right == null) return 0;
        if (left == null) return 1;
        if (right == null) return -1;
        return right.compareTo(left);
    }

    private record TripleKey(String subject, String predicate, String object, boolean negated) {
    }

    record AnalyzedCandidate(MappingRecord record, String mappingId, String subjectKey,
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

    record DeferredEntry(MappingRecord record, String reason, String supersededBy) {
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

    record BlockedEntry(MappingRecord record, List<String> reasons,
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

    record ConflictGroup(String groupId, List<String> subjectIds, List<String> objectIds,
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
            return toJsonWithContext(null);
        }

        Map<String, Object> toJsonWithContext(Function<String, Map<String, Object>> contextLookup) {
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
                if (contextLookup != null) {
                    Map<String, Object> sCtx = contextLookup.apply(member.record.subjectId());
                    Map<String, Object> oCtx = contextLookup.apply(member.record.objectId());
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

    record MatchingResult(List<AnalyzedCandidate> recommended,
            List<ConflictGroup> conflictGroups, List<DeferredEntry> competingDeferred) {
    }

    static final class CanonicalIndex {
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

    static final class UnionFind {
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
