package io.github.hakjuoh.protege_mcp.core.headless;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.semanticweb.owlapi.model.OWLAxiom;
import org.semanticweb.owlapi.model.OWLOntologyChange;
import org.semanticweb.owlapi.model.OWLOntologyID;

import io.github.hakjuoh.protege_mcp.contracts.ModelRevision;
import io.github.hakjuoh.protege_mcp.core.workspace.SecureProjectFileReader;
import io.github.hakjuoh.protege_mcp.template.TemplateLimits;

/**
 * Bounded, TTL-evicted in-memory store for headless {@code preview_change_set} and
 * {@code preview_ontology_template} entries supporting single-use atomic commits,
 * deterministic rebasing, and template file-drift detection.
 */
final class HeadlessChangeSetStore {

    static final int MAX_ENTRIES = 64;
    static final String KIND_OPERATIONS = "operations";
    static final String KIND_TEMPLATE = "template";
    static final String KIND_REFACTOR = "refactor";

    private final Clock clock;
    private final Map<String, Entry> entries = new LinkedHashMap<>();

    HeadlessChangeSetStore(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Pinned project-confined file digests for file-backed template previews. */
    record TemplateSourcePin(
            Path sourcePath,
            String sourceLabel,
            String templateDigest,
            Map<Path, String> fileLibraryDigests,
            String format,
            String compilerVersion) {

        TemplateSourcePin {
            fileLibraryDigests = fileLibraryDigests == null
                    ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(fileLibraryDigests));
        }

        boolean hasPinnedFiles() {
            return sourcePath != null || !fileLibraryDigests.isEmpty();
        }

        /**
         * Re-hash pinned template source and library files under {@code projectRoot}.
         * Returns {@code null} when every file matches its preview digest, or a structured
         * conflict map when any file changed, disappeared, or became unreadable.
         */
        Map<String, Object> verifyUnchanged(Path projectRoot) {
            if (!hasPinnedFiles()) {
                return null;
            }
            if (projectRoot == null) {
                return conflictDetails("Project root is unavailable to verify template source files.",
                        List.of());
            }
            List<Map<String, Object>> changed = new ArrayList<>();
            if (sourcePath != null && templateDigest != null) {
                checkOne(projectRoot, sourcePath, sourceLabel != null ? sourceLabel : sourcePath.toString(),
                        templateDigest, changed);
            }
            for (Map.Entry<Path, String> lib : fileLibraryDigests.entrySet()) {
                checkOne(projectRoot, lib.getKey(), lib.getKey().toString(), lib.getValue(), changed);
            }
            if (changed.isEmpty()) {
                return null;
            }
            return conflictDetails(
                    "Template source or library file changed since preview; re-preview before committing.",
                    changed);
        }

        private static void checkOne(Path projectRoot, Path path, String label,
                String expectedDigest, List<Map<String, Object>> changed) {
            try {
                String current = SecureProjectFileReader.digest(
                        projectRoot, path, TemplateLimits.MAX_SOURCE_BYTES);
                if (!expectedDigest.equals(current)) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("path", label);
                    row.put("expected_digest", expectedDigest);
                    row.put("current_digest", current);
                    row.put("reason", "digest_changed");
                    changed.add(row);
                }
            } catch (IOException | RuntimeException e) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("path", label);
                row.put("expected_digest", expectedDigest);
                row.put("current_digest", null);
                row.put("reason", e.getMessage() == null ? "unreadable" : e.getMessage());
                changed.add(row);
            }
        }

        private static Map<String, Object> conflictDetails(String reason,
                List<Map<String, Object>> changed) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("error_code", "template_source_conflict");
            details.put("reason", reason);
            details.put("changed_files", changed);
            details.put("effects_prevented", true);
            return details;
        }
    }

    /** Cached change-set preview entry with immutable delta and replay metadata. */
    static final class Entry {
        final String id;
        final String kind;
        final Instant createdAt;
        final Instant expiresAt;
        final int ttlSeconds;
        final OWLOntologyID targetOntologyId;
        final ModelRevision baseRevision;
        final String policyDigest;
        final boolean committable;
        final List<String> committableReasons;
        final boolean requiresInconsistencyConfirmation;
        final List<OWLAxiom> addedAxioms;
        final List<OWLAxiom> removedAxioms;
        final List<OWLOntologyChange> stagedChanges;
        final List<Map<String, Object>> replayOperations;
        final boolean strict;
        final List<String> requestedGates;
        final Integer requestedTimeout;
        final String includeImpact;
        final List<String> resolvedSignature;
        final TemplateSourcePin templatePin;
        final Map<String, Object> extraTemplateFields;
        boolean committed;
        boolean discarded;

        Entry(String id, String kind, Instant createdAt, Instant expiresAt, int ttlSeconds,
                OWLOntologyID targetOntologyId, ModelRevision baseRevision, String policyDigest,
                boolean committable, List<String> committableReasons,
                boolean requiresInconsistencyConfirmation,
                List<OWLAxiom> addedAxioms, List<OWLAxiom> removedAxioms,
                List<OWLOntologyChange> stagedChanges,
                List<Map<String, Object>> replayOperations, boolean strict,
                List<String> requestedGates, Integer requestedTimeout, String includeImpact,
                List<String> resolvedSignature, TemplateSourcePin templatePin,
                Map<String, Object> extraTemplateFields) {
            this.id = id;
            this.kind = kind;
            this.createdAt = createdAt;
            this.expiresAt = expiresAt;
            this.ttlSeconds = ttlSeconds;
            this.targetOntologyId = targetOntologyId;
            this.baseRevision = baseRevision;
            this.policyDigest = policyDigest;
            this.committable = committable;
            this.committableReasons = List.copyOf(committableReasons);
            this.requiresInconsistencyConfirmation = requiresInconsistencyConfirmation;
            this.addedAxioms = List.copyOf(addedAxioms);
            this.removedAxioms = List.copyOf(removedAxioms);
            this.stagedChanges = stagedChanges == null ? List.of() : List.copyOf(stagedChanges);
            this.replayOperations = List.copyOf(replayOperations);
            this.strict = strict;
            this.requestedGates = List.copyOf(requestedGates);
            this.requestedTimeout = requestedTimeout;
            this.includeImpact = includeImpact;
            this.resolvedSignature = List.copyOf(resolvedSignature);
            this.templatePin = templatePin;
            this.extraTemplateFields = extraTemplateFields == null
                    ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(extraTemplateFields));
        }

        boolean isExpired(Instant now) {
            return !now.isBefore(expiresAt);
        }
    }

    synchronized Entry store(String kind, int ttlSeconds, OWLOntologyID targetOntologyId,
            ModelRevision baseRevision, String policyDigest, boolean committable,
            List<String> committableReasons, boolean requiresInconsistencyConfirmation,
            List<OWLAxiom> addedAxioms, List<OWLAxiom> removedAxioms,
            List<Map<String, Object>> replayOperations, boolean strict,
            List<String> requestedGates, Integer requestedTimeout, String includeImpact,
            List<String> resolvedSignature, TemplateSourcePin templatePin,
            Map<String, Object> extraTemplateFields) {
        return store(kind, ttlSeconds, targetOntologyId, baseRevision, policyDigest, committable,
                committableReasons, requiresInconsistencyConfirmation, addedAxioms, removedAxioms,
                List.of(), replayOperations, strict, requestedGates, requestedTimeout,
                includeImpact, resolvedSignature, templatePin, extraTemplateFields);
    }

    synchronized Entry store(String kind, int ttlSeconds, OWLOntologyID targetOntologyId,
            ModelRevision baseRevision, String policyDigest, boolean committable,
            List<String> committableReasons, boolean requiresInconsistencyConfirmation,
            List<OWLAxiom> addedAxioms, List<OWLAxiom> removedAxioms,
            List<OWLOntologyChange> stagedChanges,
            List<Map<String, Object>> replayOperations, boolean strict,
            List<String> requestedGates, Integer requestedTimeout, String includeImpact,
            List<String> resolvedSignature, TemplateSourcePin templatePin,
            Map<String, Object> extraTemplateFields) {
        Instant now = Instant.now(clock);
        purgeExpiredLocked(now);
        while (entries.size() >= MAX_ENTRIES) {
            Iterator<String> it = entries.keySet().iterator();
            if (it.hasNext()) {
                it.next();
                it.remove();
            } else {
                break;
            }
        }
        String id = "headless-cs-" + UUID.randomUUID();
        Entry entry = new Entry(id, kind, now, now.plusSeconds(ttlSeconds), ttlSeconds,
                targetOntologyId, baseRevision, policyDigest, committable, committableReasons,
                requiresInconsistencyConfirmation, addedAxioms, removedAxioms, stagedChanges,
                replayOperations, strict, requestedGates, requestedTimeout, includeImpact,
                resolvedSignature, templatePin, extraTemplateFields);
        entries.put(id, entry);
        return entry;
    }

    synchronized Entry lookup(String id) {
        if (id == null || id.isBlank()) {
            return null;
        }
        return entries.get(id.trim());
    }

    synchronized boolean discard(String id) {
        if (id == null || id.isBlank()) {
            return false;
        }
        Entry entry = entries.get(id.trim());
        if (entry == null || entry.committed || entry.discarded || entry.isExpired(Instant.now(clock))) {
            entries.remove(id.trim());
            return false;
        }
        entry.discarded = true;
        entries.remove(id.trim());
        return true;
    }

    synchronized void clear() {
        entries.clear();
    }

    Instant now() {
        return Instant.now(clock);
    }

    private void purgeExpiredLocked(Instant now) {
        entries.values().removeIf(e -> e.discarded || (e.isExpired(now) && !e.committed));
    }
}
