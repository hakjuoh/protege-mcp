package io.github.hakjuoh.protege_mcp.grounding;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.github.hakjuoh.protege_mcp.external.ExternalReuseLedger;

class GroundingSignalStoreTest {

    @Test
    void appendAndExportAreDeterministicAndRedactSecretsAndCanaries(@TempDir Path dir) throws Exception {
        Path realRoot = dir.toRealPath();
        Path store = realRoot.resolve(".protege-mcp/grounding-signals.jsonl");

        String digest = GroundingSignalStore.computeChangeSetDigest(
                List.of("AddAxiom(SubClassOf(:A :B))", "AddAxiom(Declaration(Class(:A)))"));
        GroundingSignalRecord mint = new GroundingSignalRecord(
                1, "term_minted", "mint",
                null, null, null,
                "https://example.org/ont#CatalogEntry",
                "Catalog Entry LOT-SECRET-9991",
                List.of("https://example.org/ont#CatalogItem"),
                null, null, digest, "rev:ont:1",
                null, null, null, null,
                Map.of(
                        "note", "Authorization: Bearer super-secret-token-12345",
                        "site", "PrivateSiteX",
                        "value", "0.04219",
                        "path", "/private/vault/records.ttl",
                        "api_key", "sk-secretkeyvalue999999999999"));
        GroundingSignalRecord accepted = new GroundingSignalRecord(
                1, "mapping_triage_accepted", "accept",
                "ex:ItemA", "skos:exactMatch", "ext:CatalogItem",
                null, null, List.of(),
                "sssom-rev-1", "cand-rev-1", null, null,
                null, null, null, 0.96,
                Map.of("mapping_id", "cand-1"));
        GroundingSignalRecord rejected = new GroundingSignalRecord(
                1, "mapping_triage_rejected", "reject",
                "ex:ItemA", "skos:closeMatch", "ext:DeprecatedItem",
                null, null, List.of(),
                "sssom-rev-1", "cand-rev-1", null, null,
                null, null, null, 0.41,
                Map.of("mapping_id", "cand-2"));

        GroundingSignalStore.append(realRoot, store, List.of(rejected, mint, accepted));

        List<ExternalReuseLedger.Entry> reuseEntries = List.of(
                new ExternalReuseLedger.Entry(
                        "http://purl.obolibrary.org/obo/CHEBI_17716",
                        "ols", "chebi", "sha256:" + "a".repeat(64),
                        "sha256:" + "b".repeat(64), "sha256:" + "c".repeat(64),
                        "2026-12-09T00:00:00Z"));

        Path out1 = realRoot.resolve("exports/signals-1.jsonl");
        Path out2 = realRoot.resolve("exports/signals-2.jsonl");
        GroundingSignalStore.ExportResult first = GroundingSignalStore.export(
                realRoot, store, out1, false, false, null, reuseEntries);
        GroundingSignalStore.ExportResult second = GroundingSignalStore.export(
                realRoot, store, out2, false, false, null, reuseEntries);

        assertTrue(first.written());
        assertEquals(4, first.recordCount());
        assertEquals(first.exportDigest(), second.exportDigest());
        assertEquals(first.jsonl(), second.jsonl());
        assertEquals(Files.readString(out1), Files.readString(out2));

        String jsonl = first.jsonl();
        assertTrue(jsonl.contains("sssom-rev-1"));
        assertTrue(jsonl.contains(digest));
        assertTrue(jsonl.contains("reuse_proposal_accepted"));
        assertTrue(jsonl.contains("mapping_triage_accepted"));
        assertTrue(jsonl.contains("mapping_triage_rejected"));
        assertTrue(jsonl.contains("term_minted"));

        for (String forbidden : List.of(
                "super-secret-token-12345",
                "sk-secretkeyvalue999999999999",
                "LOT-SECRET-9991",
                "PrivateSiteX",
                "0.04219",
                "/private/vault/records.ttl")) {
            assertFalse(jsonl.contains(forbidden), "Redacted JSONL leaked: " + forbidden);
        }
    }

    @Test
    void exportRejectsPathEscapeAndSymlinks(@TempDir Path dir) throws Exception {
        Path realRoot = dir.resolve("project");
        Files.createDirectories(realRoot.resolve(".protege-mcp"));
        Path store = realRoot.resolve(".protege-mcp/grounding-signals.jsonl");
        Files.writeString(store, "");

        assertThrows(IOException.class, () -> GroundingSignalStore.export(
                realRoot, store, dir.resolve("outside.jsonl"), false, false, null, List.of()));

        Path link = realRoot.resolve("escape-link.jsonl");
        Path outside = dir.resolve("outside.jsonl");
        Files.writeString(outside, "x");
        try {
            Files.createSymbolicLink(link, outside);
            assertThrows(IOException.class, () -> GroundingSignalStore.export(
                    realRoot, store, link, false, true, null, List.of()));
        } catch (UnsupportedOperationException | IOException ignored) {
            // Symlink creation disabled on platform.
        }
    }

    @Test
    void incrementalSequenceFilterDigestAndReconcileActiveWorkEndToEnd(@TempDir Path dir)
            throws Exception {
        Path root = dir.toRealPath().resolve("project");
        Files.createDirectories(root.resolve(".protege-mcp"));
        Path store = root.resolve(".protege-mcp/grounding-signals.jsonl");

        GroundingSignalRecord r1 = new GroundingSignalRecord(
                1, "mapping_triage_accepted", "accept",
                "http://ex.org/A", "skos:exactMatch", "http://ex.org/B",
                null, null, List.of(), null, null, null, null, null, null, null, 0.9,
                Map.of("mapping_id", "m1"));
        GroundingSignalRecord r2 = new GroundingSignalRecord(
                1, "mapping_triage_accepted", "accept",
                "http://ex.org/C", "skos:exactMatch", "http://ex.org/D",
                null, null, List.of(), null, null, null, null, null, null, null, 0.85,
                Map.of("mapping_id", "m2"));
        GroundingSignalRecord r3 = new GroundingSignalRecord(
                1, "term_deprecated", "retract",
                "http://ex.org/A", null, null,
                null, null, List.of(), null, null, null, null, null, null, null, null,
                Map.of("action", "deprecate_entity"));

        GroundingSignalStore.append(root, store, List.of(r1, r2));
        var first = GroundingSignalStore.export(root, store, null, true, false, null, List.of());
        assertEquals(2, first.recordCount());
        assertEquals(2L, first.latestSequence());

        // Digest short-circuit
        var unchanged = GroundingSignalStore.export(root, store, null, true, false, null, List.of(),
                new GroundingSignalStore.ExportOptions(List.of(), null, first.exportDigest(), false));
        assertEquals(0, unchanged.recordCount());

        GroundingSignalStore.append(root, store, List.of(r3));
        var delta = GroundingSignalStore.export(root, store, null, true, false, null, List.of(),
                new GroundingSignalStore.ExportOptions(List.of(), 2L, null, false));
        assertEquals(1, delta.recordCount());
        assertEquals(3L, delta.latestSequence());

        // Reconcile active annotates r1 (deprecated subject A) with still_active:false and r2 (C) with still_active:true
        var reconciled = GroundingSignalStore.export(root, store, null, true, false, null, List.of(),
                new GroundingSignalStore.ExportOptions(
                        List.of("mapping_triage_accepted"), null, null, true));
        assertEquals(2, reconciled.recordCount());
        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        Map<String, Map<String, Object>> bySubject = new java.util.LinkedHashMap<>();
        for (String line : reconciled.jsonl().trim().split("\n")) {
            @SuppressWarnings("unchecked")
            Map<String, Object> row = mapper.readValue(line, Map.class);
            bySubject.put(String.valueOf(row.get("subject_id")), row);
        }
        assertEquals(2, bySubject.size());
        Map<String, Object> rowA = bySubject.get("http://ex.org/A");
        Map<String, Object> rowC = bySubject.get("http://ex.org/C");
        assertEquals(Boolean.FALSE, rowA.get("still_active"));
        assertEquals("superseded_by_term_deprecated", rowA.get("inactive_reason"));
        assertEquals(Boolean.TRUE, rowC.get("still_active"));
        assertEquals(null, rowC.get("inactive_reason"));

        // Live ontology + SSSOM reconciliation catches entities removed via Undo/UI and restored entities.
        var om = org.semanticweb.owlapi.apibinding.OWLManager.createOWLOntologyManager();
        var df = om.getOWLDataFactory();
        var ont = om.createOntology(org.semanticweb.owlapi.model.IRI.create("http://ex.org/ont"));
        var presentCls = df.getOWLClass(org.semanticweb.owlapi.model.IRI.create("http://ex.org/Restored"));
        om.addAxiom(ont, df.getOWLDeclarationAxiom(presentCls));
        GroundingSignalRecord mintedRemoved = new GroundingSignalRecord(
                1, "term_minted", "mint", null, null, null,
                "http://ex.org/Undone", "Undone", List.of(), null, null, null, null, null, null, null, null, Map.of());
        GroundingSignalRecord mintedRestored = new GroundingSignalRecord(
                1, "term_minted", "mint", null, null, null,
                "http://ex.org/Restored", "Restored", List.of(), null, null, null, null, null, null, null, null, Map.of());
        GroundingSignalRecord deletedThenUndone = new GroundingSignalRecord(
                1, "term_deleted", "retract", "http://ex.org/Restored", null, null,
                "http://ex.org/Restored", null, List.of(), null, null, null, null, null, null, null, null, Map.of());
        GroundingSignalStore.append(root, store, List.of(mintedRemoved, mintedRestored, deletedThenUndone));

        var liveCtx = GroundingSignalStore.ReconciliationContext.fromOntology(ont);
        var liveReconciled = GroundingSignalStore.export(root, store, null, true, false, null, List.of(),
                new GroundingSignalStore.ExportOptions(
                        List.of("term_minted"), null, null, true, liveCtx));
        assertEquals(2, liveReconciled.recordCount());
        String undoneLine = java.util.Arrays.stream(liveReconciled.jsonl().trim().split("\n"))
                .filter(l -> l.contains("http://ex.org/Undone")).findFirst().orElseThrow();
        String restoredLine = java.util.Arrays.stream(liveReconciled.jsonl().trim().split("\n"))
                .filter(l -> l.contains("http://ex.org/Restored")).findFirst().orElseThrow();
        assertTrue(undoneLine.contains("\"still_active\":false")
                && undoneLine.contains("\"inactive_reason\":\"entity_absent_from_ontology\""), undoneLine);
        assertTrue(restoredLine.contains("\"still_active\":true")
                && !restoredLine.contains("inactive_reason"), restoredLine);
    }

    @Test
    void aFilteredExportCanNeverOverwriteTheDurableStore(@TempDir Path dir) throws Exception {
        Path root = dir.toRealPath().resolve("project");
        Files.createDirectories(root.resolve(".protege-mcp"));
        Path store = root.resolve(".protege-mcp/grounding-signals.jsonl");
        GroundingSignalRecord accepted = new GroundingSignalRecord(
                1, "mapping_triage_accepted", "accept",
                "http://ex.org/A", "skos:exactMatch", "http://ex.org/B",
                null, null, List.of(), null, null, null, null, null, null, null, 0.9,
                Map.of("mapping_id", "m1"));
        GroundingSignalRecord deprecated = new GroundingSignalRecord(
                1, "term_deprecated", "retract",
                "http://ex.org/A", null, null,
                null, null, List.of(), null, null, null, null, null, null, null, null,
                Map.of("action", "deprecate_entity"));
        GroundingSignalStore.append(root, store, List.of(accepted, deprecated));
        String before = Files.readString(store);

        // No 'output' (destination == the store itself) and an explicit path equal to the store.
        for (Path destination : new Path[] {null, store}) {
            IOException refused = assertThrows(IOException.class, () -> GroundingSignalStore.export(
                    root, store, destination, false, true, null, List.of(),
                    new GroundingSignalStore.ExportOptions(List.of("term_deprecated"), null, null, false)));
            assertTrue(refused.getMessage().contains("durable grounding-signal store"), refused.getMessage());
        }
        assertEquals(before, Files.readString(store), "the durable store must be untouched");

        // A distinct output is still fine, and a dry run against the store path stays allowed.
        Path out = root.resolve("exports/term-deprecated.jsonl");
        Files.createDirectories(out.getParent());
        var written = GroundingSignalStore.export(root, store, out, false, false, null, List.of(),
                new GroundingSignalStore.ExportOptions(List.of("term_deprecated"), null, null, false));
        assertEquals(1, written.recordCount());
        assertEquals(before, Files.readString(store));
        assertEquals(2, GroundingSignalStore.export(root, store, null, true, false, null, List.of())
                .recordCount());
    }

    @Test
    void overwritingAnExistingFileRequiresItsCurrentDigest(@TempDir Path dir) throws Exception {
        Path root = dir.toRealPath().resolve("project");
        Files.createDirectories(root.resolve(".protege-mcp"));
        Path store = root.resolve(".protege-mcp/grounding-signals.jsonl");
        GroundingSignalRecord accepted = new GroundingSignalRecord(
                1, "mapping_triage_accepted", "accept",
                "http://ex.org/A", "skos:exactMatch", "http://ex.org/B",
                null, null, List.of(), null, null, null, null, null, null, null, 0.9,
                Map.of("mapping_id", "m1"));
        GroundingSignalStore.append(root, store, List.of(accepted));
        Path victim = root.resolve("ontology.ttl");
        Files.writeString(victim, "# precious ontology source\n");

        // No digest: the existing file must be left alone (it used to be replaced with JSONL).
        IOException missing = assertThrows(IOException.class, () -> GroundingSignalStore.export(
                root, store, victim, false, true, null, List.of()));
        assertTrue(missing.getMessage().contains("expected_target_digest is required"), missing.getMessage());
        assertThrows(IOException.class, () -> GroundingSignalStore.export(
                root, store, victim, false, true, " ", List.of()));
        assertEquals("# precious ontology source\n", Files.readString(victim));

        // A wrong digest still fails; the right one succeeds.
        assertThrows(IOException.class, () -> GroundingSignalStore.export(
                root, store, victim, false, true, "0".repeat(64), List.of()));
        String digest = io.github.hakjuoh.protege_mcp.core.release.ArtifactStore.sha256(victim);
        GroundingSignalStore.export(root, store, victim, false, true, digest, List.of());
        assertTrue(Files.readString(victim).contains("http://ex.org/A"));
    }

    @Test
    void realTermIrisAndLabelsAreStoredUnchanged(@TempDir Path dir) throws Exception {
        Path root = dir.toRealPath().resolve("project");
        Files.createDirectories(root.resolve(".protege-mcp"));
        Path store = root.resolve(".protege-mcp/grounding-signals.jsonl");
        String a = "http://example.org/home/Person";
        String b = "http://example.org/home/Animal";
        String batch = "http://ex.org/mfg#batch-process";
        GroundingSignalRecord minted = new GroundingSignalRecord(
                1, "term_minted", "mint", null, null, null, batch, "Serial-number / input / output",
                List.of(a), null, null, null, null, null, null, null, null, Map.of());
        GroundingSignalRecord accepted = new GroundingSignalRecord(
                1, "mapping_triage_accepted", "accept", a, "skos:exactMatch", b,
                null, null, List.of(), null, null, null, null, null, null, null, 0.9,
                Map.of("mapping_id", "m1"));

        GroundingSignalStore.append(root, store, List.of(minted, accepted));

        String jsonl = Files.readString(store);
        assertTrue(jsonl.contains(a), jsonl);
        assertTrue(jsonl.contains(b), jsonl);
        assertTrue(jsonl.contains(batch), jsonl);
        assertTrue(jsonl.contains("Serial-number / input / output"), jsonl);
        assertFalse(jsonl.contains("[REDACTED]"), jsonl);
        assertFalse(jsonl.contains("[PATH]"), jsonl);
    }

    @Test
    void exportRefusesSymlinkedAncestorWhenLeafSubdirectoryDoesNotExist(@TempDir Path dir)
            throws Exception {
        Path root = dir.toRealPath().resolve("project");
        Path outside = dir.toRealPath().resolve("outside");
        Files.createDirectories(root.resolve(".protege-mcp"));
        Files.createDirectories(outside);
        Path store = root.resolve(".protege-mcp/grounding-signals.jsonl");
        GroundingSignalRecord accepted = new GroundingSignalRecord(
                1, "mapping_triage_accepted", "accept",
                "http://ex.org/A", "skos:exactMatch", "http://ex.org/B",
                null, null, List.of(), null, null, null, null, null, null, null, 0.9,
                Map.of("mapping_id", "m1"));
        GroundingSignalStore.append(root, store, List.of(accepted));

        Files.createSymbolicLink(root.resolve("data"), outside);
        Path escaped = root.resolve("data/newdir/signals.jsonl");

        assertThrows(IOException.class, () -> GroundingSignalStore.export(
                root, store, escaped, false, false, null, List.of()));
        assertFalse(Files.exists(outside.resolve("newdir")),
                "symlinked ancestor must not allow creating subdirectories outside project root");
    }
}
