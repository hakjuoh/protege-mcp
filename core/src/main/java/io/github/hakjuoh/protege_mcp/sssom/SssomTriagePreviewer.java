package io.github.hakjuoh.protege_mcp.sssom;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.semanticweb.owlapi.model.AxiomType;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLClass;
import org.semanticweb.owlapi.model.OWLEntity;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.parameters.Imports;
import org.semanticweb.owlapi.reasoner.OWLReasonerFactory;
import org.semanticweb.owlapi.search.EntitySearcher;

import io.github.hakjuoh.protege_mcp.contracts.Digests;
import io.github.hakjuoh.protege_mcp.core.impact.SyntacticImpactService;
import io.github.hakjuoh.protege_mcp.core.owl.HeadlessEntitySupport;
import io.github.hakjuoh.protege_mcp.core.owl.PrefixExpansion;

/**
 * Read-only triage preview orchestration, revision-bound cursor pagination, preview filtering,
 * structural ontology conflict checking, and compact entity context enrichment.
 */
final class SssomTriagePreviewer {

    /** Matches the semantic_findings item cap in the published output schema. */
    private static final int MAX_SEMANTIC_FINDINGS = 200;

    private SssomTriagePreviewer() {
    }

    record CursorOffsets(int recommended, int conflicts, int deferred, int blocked) {
    }

    static Map<String, Object> preview(SssomMappingStore canonicalStore,
            SssomMappingStore candidateStore, SssomValidationPolicy policy,
            SssomEntityIndex entities, int limit, int maxConflicts,
            SssomAlignmentTriageService.PreviewOptions options, OWLOntology activeOntology)
            throws IOException {
        return preview(canonicalStore, candidateStore, policy, entities, limit, maxConflicts,
                options, activeOntology, null);
    }

    static Map<String, Object> preview(SssomMappingStore canonicalStore,
            SssomMappingStore candidateStore, SssomValidationPolicy policy,
            SssomEntityIndex entities, int limit, int maxConflicts,
            SssomAlignmentTriageService.PreviewOptions options, OWLOntology activeOntology,
            OWLReasonerFactory reasonerFactory)
            throws IOException {
        int boundedLimit = boundedRange(
                limit, 1, SssomAlignmentTriageService.MAX_PREVIEW_LIMIT, "limit");
        int boundedConflicts = boundedRange(
                maxConflicts, 1, SssomAlignmentTriageService.MAX_CONFLICTS, "max_conflicts");
        SssomAlignmentTriageService.PreviewOptions opts = options == null
                ? SssomAlignmentTriageService.PreviewOptions.defaults() : options;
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

        SssomDocument candidateDoc = candidateSnap.validation().document();
        SssomTriageMatcher.CandidateClassification classified = SssomTriageMatcher.classifyAll(
                canonicalSnap.validation().document(), candidateDoc, rules, entityIndex);
        SssomTriageMatcher.CanonicalIndex canonicalIndex = classified.canonicalIndex();
        Map<String, String> candidatePrefixes = classified.candidatePrefixes();
        Set<String> rowDefined = classified.rowDefined();
        List<SssomTriageMatcher.AnalyzedCandidate> eligible = classified.eligible();
        List<SssomTriageMatcher.DeferredEntry> deferred = classified.deferred();
        List<SssomTriageMatcher.BlockedEntry> blocked = classified.blocked();

        List<Map<String, Object>> structuralFindings = (!"none".equals(semCheck) && activeOntology != null)
                ? checkStructuralOntologyConflicts(activeOntology, eligible, candidatePrefixes, blocked)
                : List.of();
        if (!structuralFindings.isEmpty()) {
            Set<String> blockedIds = blocked.stream()
                    .map(SssomTriageMatcher.BlockedEntry::mappingId)
                    .collect(Collectors.toSet());
            eligible.removeIf(c -> blockedIds.contains(c.mappingId()));
        }

        eligible.sort(SssomTriageMatcher.CANDIDATE_ORDER);
        SssomTriageMatcher.MatchingResult matched = SssomTriageMatcher.resolveStableMatching(
                eligible, canonicalIndex, candidateDoc, rowDefined, candidatePrefixes, rules);

        deferred.addAll(matched.competingDeferred());
        deferred.sort(Comparator.comparing(SssomTriageMatcher.DeferredEntry::mappingId)
                .thenComparing(SssomTriageMatcher.DeferredEntry::reason));
        blocked.sort(Comparator.comparing(SssomTriageMatcher.BlockedEntry::mappingId));

        List<SssomTriageMatcher.AnalyzedCandidate> filteredRecommended = opts.onlyConflicts()
                ? List.of()
                : matched.recommended().stream()
                        .filter(c -> matchesPreviewFilter(c.record(), opts))
                        .toList();
        List<SssomTriageMatcher.ConflictGroup> filteredConflicts = matched.conflictGroups().stream()
                .filter(g -> g.candidates().stream().anyMatch(m -> matchesPreviewFilter(m.record(), opts)))
                .toList();

        int off = Math.min(cursorOffsets.recommended(), filteredRecommended.size());
        int end = Math.min(filteredRecommended.size(), off + boundedLimit);
        List<SssomTriageMatcher.AnalyzedCandidate> pageRecommended = filteredRecommended.subList(off, end);

        int cgOff = Math.min(cursorOffsets.conflicts(), filteredConflicts.size());
        int cgEnd = Math.min(filteredConflicts.size(), cgOff + boundedConflicts);
        List<SssomTriageMatcher.ConflictGroup> pageConflicts = filteredConflicts.subList(cgOff, cgEnd);

        int defOff = Math.min(cursorOffsets.deferred(), deferred.size());
        int defEnd = Math.min(deferred.size(), defOff + boundedLimit);
        List<SssomTriageMatcher.DeferredEntry> pageDeferred = deferred.subList(defOff, defEnd);

        int blkOff = Math.min(cursorOffsets.blocked(), blocked.size());
        int blkEnd = Math.min(blocked.size(), blkOff + boundedLimit);
        List<SssomTriageMatcher.BlockedEntry> pageBlocked = blocked.subList(blkOff, blkEnd);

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
        for (SssomTriageMatcher.AnalyzedCandidate cand : pageRecommended) {
            Map<String, Object> row = new LinkedHashMap<>(cand.toSummaryJson());
            if (opts.includeEntityContext() && activeOntology != null) {
                Map<String, Object> ctx = buildCompactEntityContext(
                        activeOntology, cand.record().subjectId(), candidatePrefixes);
                if (ctx != null) {
                    row.put("subject_context", ctx);
                }
            }
            recommendedJson.add(row);
        }

        List<Map<String, Object>> conflictsJson = new ArrayList<>(pageConflicts.size());
        for (SssomTriageMatcher.ConflictGroup cg : pageConflicts) {
            conflictsJson.add(opts.includeEntityContext() && activeOntology != null
                    ? cg.toJsonWithContext(id -> buildCompactEntityContext(
                            activeOntology, id, candidatePrefixes))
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
        result.put("deferred", pageDeferred.stream().map(SssomTriageMatcher.DeferredEntry::toJson).toList());
        result.put("blocked_invalid", pageBlocked.stream().map(SssomTriageMatcher.BlockedEntry::toJson).toList());
        result.put("truncated", truncated);
        result.put("has_more", hasMore);
        if (nextCursor != null) {
            result.put("next_cursor", nextCursor);
        }
        List<Map<String, Object>> allSemFindings = new ArrayList<>(structuralFindings);
        if ("reasoner".equals(semCheck)) {
            if (activeOntology == null) {
                Map<String, Object> missing = new LinkedHashMap<>();
                missing.put("severity", "error");
                missing.put("kind", "reasoner_check_error");
                missing.put("message",
                        "Active ontology is not loaded; reasoner conflict check could not run.");
                allSemFindings.add(missing);
            } else {
                // Test everything the flow can promote: this page's recommended rows AND every member of the
                // (filtered) conflict groups - the runner-ups a curator may pick, which are not in
                // recommended_accept (and are all that exists with only_conflicts=true). The tested set is capped
                // by the reasoning budget, NOT by max_conflicts (a page size).
                Map<String, MappingRecord> toCheck = new LinkedHashMap<>();
                for (SssomTriageMatcher.AnalyzedCandidate c : pageRecommended) {
                    toCheck.putIfAbsent(c.mappingId(), c.record());
                }
                for (SssomTriageMatcher.ConflictGroup group : filteredConflicts) {
                    for (SssomTriageMatcher.AnalyzedCandidate member : group.candidates()) {
                        toCheck.putIfAbsent(member.mappingId(), member.record());
                    }
                }
                allSemFindings.addAll(SssomReasonerConflictChecker.check(
                        activeOntology, List.copyOf(toCheck.values()), candidatePrefixes,
                        SssomReasonerConflictChecker.MAX_TESTED_CANDIDATES, MAX_SEMANTIC_FINDINGS,
                        reasonerFactory));
            }
        }
        if (!allSemFindings.isEmpty() || "reasoner".equals(semCheck)) {
            result.put("semantic_findings", allSemFindings);
        }
        return result;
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

    private static String cursorRevisionToken(String mappingRev, String candidateRev) {
        String raw = "sha256:" + Digests.sha256Hex((mappingRev == null ? "" : mappingRev) + "|"
                + (candidateRev == null ? "" : candidateRev));
        return raw.substring("sha256:".length(), "sha256:".length() + 16);
    }

    private static int parseNonNegativeInt(String raw) {
        int val = Integer.parseInt(raw.trim());
        if (val < 0) {
            throw new IllegalArgumentException("cursor must be >= 0");
        }
        return val;
    }

    private static int boundedRange(int value, int min, int max, String field) {
        if (value < min || value > max) {
            throw new IllegalArgumentException(field + " must be between " + min + " and " + max);
        }
        return value;
    }

    private static boolean matchesPreviewFilter(MappingRecord r,
            SssomAlignmentTriageService.PreviewOptions opts) {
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

    private static List<Map<String, Object>> checkStructuralOntologyConflicts(
            OWLOntology activeOntology,
            List<SssomTriageMatcher.AnalyzedCandidate> eligible, Map<String, String> prefixes,
            List<SssomTriageMatcher.BlockedEntry> blocked) {
        if (activeOntology == null || eligible == null || eligible.isEmpty()) {
            return List.of();
        }
        Set<OWLOntology> closure = activeOntology.getImportsClosure();
        Map<String, Set<String>> directParents = new LinkedHashMap<>();
        Map<String, Set<String>> disjointPairs = new LinkedHashMap<>();
        for (OWLOntology ont : closure) {
            for (var ax : ont.getAxioms(AxiomType.SUBCLASS_OF)) {
                if (!ax.getSubClass().isAnonymous() && !ax.getSuperClass().isAnonymous()) {
                    String sub = ax.getSubClass().asOWLClass().getIRI().toString();
                    String sup = ax.getSuperClass().asOWLClass().getIRI().toString();
                    if (!sub.equals(sup)) {
                        directParents.computeIfAbsent(sub, k -> new LinkedHashSet<>()).add(sup);
                    }
                }
            }
            for (var dj : ont.getAxioms(AxiomType.DISJOINT_CLASSES)) {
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
        for (SssomTriageMatcher.AnalyzedCandidate cand : eligible) {
            String subjIri = expandCurieOrIri(cand.record().subjectId(), prefixes);
            String objIri = expandCurieOrIri(cand.record().objectId(), prefixes);
            if (subjIri == null || objIri == null) {
                continue;
            }
            Set<OWLEntity> subjEnts = activeOntology.getEntitiesInSignature(
                    IRI.create(subjIri), Imports.INCLUDED);
            Set<OWLEntity> objEnts = activeOntology.getEntitiesInSignature(
                    IRI.create(objIri), Imports.INCLUDED);
            if (!subjEnts.isEmpty() && !objEnts.isEmpty()) {
                boolean subjIsClass = subjEnts.stream().anyMatch(OWLEntity::isOWLClass);
                boolean objIsClass = objEnts.stream().anyMatch(OWLEntity::isOWLClass);
                boolean subjIsProp = subjEnts.stream().anyMatch(e -> e.isOWLObjectProperty() || e.isOWLDataProperty());
                boolean objIsProp = objEnts.stream().anyMatch(e -> e.isOWLObjectProperty() || e.isOWLDataProperty());
                if ((subjIsClass && !subjIsProp && objIsProp && !objIsClass)
                        || (objIsClass && !objIsProp && subjIsProp && !subjIsClass)) {
                    blocked.add(new SssomTriageMatcher.BlockedEntry(
                            cand.record(), List.of("entity_type_mismatch"), List.of()));
                    findings.add(Map.of(
                            "mapping_id", cand.mappingId(),
                            "severity", "error",
                            "kind", "entity_type_mismatch",
                            "subject_id", cand.record().subjectId(),
                            "object_id", cand.record().objectId()));
                    continue;
                }
            }
            if (!SssomTriageMatcher.impliesOverlap(cand.record().predicateId(), prefixes)) {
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
                blocked.add(new SssomTriageMatcher.BlockedEntry(
                        cand.record(), List.of("structural_disjointness_conflict"), List.of()));
                findings.add(Map.of(
                        "mapping_id", cand.mappingId(),
                        "severity", "error",
                        "kind", "structural_disjointness_conflict",
                        "subject_id", cand.record().subjectId(),
                        "object_id", cand.record().objectId(),
                        "conflict", conflictPair));
            }
        }
        return findings;
    }

    private static Set<String> ancestorsInclusive(String start, Map<String, Set<String>> parents) {
        Set<String> visited = new LinkedHashSet<>();
        Deque<String> queue = new ArrayDeque<>();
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
        return PrefixExpansion.expandLenient(raw, prefixes, false);
    }

    static Map<String, Object> buildCompactEntityContext(OWLOntology activeOntology,
            String entityId, Map<String, String> prefixes) {
        String expanded = expandCurieOrIri(entityId, prefixes);
        if (activeOntology == null || expanded == null) {
            return null;
        }
        IRI iri = IRI.create(expanded);
        Set<OWLOntology> closure = activeOntology.getImportsClosure();
        Set<OWLEntity> entities = activeOntology.getEntitiesInSignature(iri, Imports.INCLUDED);
        if (entities.isEmpty()) {
            return null;
        }
        OWLEntity entity = entities.iterator().next();
        Map<String, Object> ctx = new LinkedHashMap<>();
        ctx.put("iri", iri.toString());
        String label = HeadlessEntitySupport.preferredLabel(entity, closure);
        if (label != null) {
            ctx.put("label", label);
        }
        String def = HeadlessEntitySupport.compactDefinition(entity, closure);
        if (def != null) {
            ctx.put("definition", def);
        }
        boolean deprecated = SyntacticImpactService.isDeprecated(entity, closure);
        ctx.put("deprecated", deprecated);
        if (entity.isOWLClass()) {
            OWLClass cls = entity.asOWLClass();
            List<String> parents = new ArrayList<>();
            Set<OWLClass> siblingSet = new LinkedHashSet<>();
            for (var sup : EntitySearcher.getSuperClasses(cls, closure)) {
                if (!sup.isAnonymous() && !sup.asOWLClass().isOWLThing()) {
                    OWLClass p = sup.asOWLClass();
                    parents.add(HeadlessEntitySupport.display(p, closure));
                    for (var sub : EntitySearcher.getSubClasses(p, closure)) {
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
}
