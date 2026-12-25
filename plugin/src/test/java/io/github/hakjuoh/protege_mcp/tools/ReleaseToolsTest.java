package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.protege.editor.core.prefs.Preferences;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.formats.TurtleDocumentFormat;
import org.semanticweb.owlapi.model.AddImport;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyID;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.hakjuoh.protege_mcp.config.McpConfig;
import io.github.hakjuoh.protege_mcp.contracts.Finding;
import io.github.hakjuoh.protege_mcp.contracts.FindingSeverity;
import io.github.hakjuoh.protege_mcp.contracts.GateResult;
import io.github.hakjuoh.protege_mcp.contracts.GateStatus;
import io.github.hakjuoh.protege_mcp.core.release.ArtifactStore;
import io.github.hakjuoh.protege_mcp.core.release.ReleaseGateService;
import io.github.hakjuoh.protege_mcp.server.HeadlessAccess;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.OntologyAccess;
import io.github.hakjuoh.protege_mcp.testing.ProjectPolicyFixtures;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/** End-to-end tests for run_release_gate and prepare_release over the headless Protégé adapter. */
class ReleaseToolsTest {

    private static final String ONTOLOGY_IRI = "https://example.org/project";
    private static final String VERSION_IRI = ONTOLOGY_IRI + "/1.0.0";

    private Preferences prefs;
    private boolean savedReadOnly;
    private boolean savedConfirm;

    @BeforeEach
    void savePreferences() {
        prefs = McpConfig.prefs();
        savedReadOnly = prefs.getBoolean(McpConfig.KEY_READ_ONLY, false);
        savedConfirm = prefs.getBoolean(McpConfig.KEY_CONFIRM_WRITES, false);
        prefs.putBoolean(McpConfig.KEY_READ_ONLY, false);
        prefs.putBoolean(McpConfig.KEY_CONFIRM_WRITES, false);
    }

    @AfterEach
    void restorePreferences() {
        prefs.putBoolean(McpConfig.KEY_READ_ONLY, savedReadOnly);
        prefs.putBoolean(McpConfig.KEY_CONFIRM_WRITES, savedConfirm);
    }

    // ------------------------------------------------------------------ run_release_gate

    @Test
    void gatePassesEndToEndWithReleaseBlockVersionIriAndLocalImport(@TempDir Path temp)
            throws Exception {
        Path policy = writeReleasePolicy(temp, "turtle", "[structural]", "");
        ToolContext ctx = ctx(temp, VERSION_IRI, "file://" + temp.resolve("imported.ttl"), null);

        Map<String, Object> result = structured(callGate(ctx,
                Map.of("policy_path", policy.toString())));

        assertEquals("pass", result.get("gate"), () -> result.toString());
        assertEquals(VERSION_IRI, result.get("version_iri"));
        @SuppressWarnings("unchecked")
        Map<String, Object> roundTrip = (Map<String, Object>) result.get("round_trip");
        assertEquals(true, roundTrip.get("clean"));
        assertEquals("turtle", roundTrip.get("format"));
        List<?> imports = (List<?>) result.get("resolved_imports");
        assertEquals(1, imports.size(), () -> imports.toString());
        @SuppressWarnings("unchecked")
        Map<String, Object> member = (Map<String, Object>) imports.get(0);
        assertEquals("local_file", member.get("backed_by"), () -> member.toString());
        @SuppressWarnings("unchecked")
        Map<String, Object> manifest = (Map<String, Object>) result.get("manifest_preview");
        assertEquals(1, manifest.get("manifest_version"));
        assertEquals(VERSION_IRI, manifest.get("version_iri"));
        assertTrue(((List<?>) manifest.get("artifacts")).size() >= 6, () -> manifest.toString());
    }

    @Test
    void missingVersionIriIsAReleaseGateError(@TempDir Path temp) throws Exception {
        Path policy = writeReleasePolicy(temp, "turtle", "[structural]", "");
        ToolContext ctx = ctx(temp, null, null, null);

        Map<String, Object> result = structured(callGate(ctx,
                Map.of("policy_path", policy.toString())));

        assertEquals("error", result.get("gate"), () -> result.toString());
        assertTrue(String.valueOf(result.get("findings")).contains("release.version_iri_missing"),
                () -> result.toString());
        // resolved_imports must be present even when the gate errors.
        assertNotNull(result.get("resolved_imports"));
        @SuppressWarnings("unchecked")
        Map<String, Object> manifest = (Map<String, Object>) result.get("manifest_preview");
        // A version-IRI error still leaves a stable, serializable ontology, so a preview can render;
        // the gate is what refuses. (Manifest availability tracks fingerprint stability, not the gate.)
        assertEquals(1, manifest.get("manifest_version"), () -> manifest.toString());
    }

    @Test
    void qcFailurePropagatesToTheReleaseGate(@TempDir Path temp) throws Exception {
        // A governance warning under fail_on=warn fails the QC governance stage, which the release
        // gate must surface as gate=fail (not error): a policy violation, not an unproducible verdict.
        Path policy = temp.resolve("policy.yaml");
        ProjectPolicyFixtures.writePolicy(policy,
                ProjectPolicyFixtures.minimalPolicy("test", ONTOLOGY_IRI)
                        + "release:\n  output_dir: out\n  format: turtle\n"
                        + "iri_policy:\n  required_namespaces: [https://example.org/allowed/]\n"
                        + "validation:\n  required_stages: [governance]\n  fail_on: warning\n");
        ToolContext ctx = ctx(temp, VERSION_IRI, null, null);

        Map<String, Object> result = structured(callGate(ctx,
                Map.of("policy_path", policy.toString())));

        assertEquals("fail", result.get("gate"), () -> result.toString());
    }

    @Test
    void remoteBackedClosureMemberUnderDefaultDenyIsAGateError(@TempDir Path temp) throws Exception {
        Path policy = writeReleasePolicy(temp, "turtle", "[structural]", "");
        ToolContext ctx = ctx(temp, VERSION_IRI, "http://example.org/remote/b.ttl", null);

        Map<String, Object> result = structured(callGate(ctx,
                Map.of("policy_path", policy.toString())));

        assertEquals("error", result.get("gate"), () -> result.toString());
        assertTrue(String.valueOf(result.get("findings")).contains("imports.remote_backed"),
                () -> result.toString());
        List<?> imports = (List<?>) result.get("resolved_imports");
        assertEquals(1, imports.size());
        @SuppressWarnings("unchecked")
        Map<String, Object> member = (Map<String, Object>) imports.get(0);
        assertEquals("remote", member.get("backed_by"), () -> member.toString());
    }

    @Test
    void networkAllowDowngradesRemoteBackedToACaveat(@TempDir Path temp) throws Exception {
        Path policy = temp.resolve("policy.yaml");
        ProjectPolicyFixtures.writePolicy(policy,
                ProjectPolicyFixtures.minimalPolicy("test", ONTOLOGY_IRI)
                        + "release:\n  output_dir: out\n  format: turtle\n"
                        + "network:\n  default: allow\n"
                        + "validation:\n  required_stages: [structural]\n  fail_on: error\n");
        ToolContext ctx = ctx(temp, VERSION_IRI, "http://example.org/remote/b.ttl", null);

        Map<String, Object> result = structured(callGate(ctx,
                Map.of("policy_path", policy.toString(), "network", "allow")));

        assertFalse(String.valueOf(result.get("findings")).contains("imports.remote_backed"),
                () -> result.toString());
        assertNotNull(result.get("network_caveat"), () -> result.toString());
        assertEquals("pass", result.get("gate"), () -> result.toString());
    }

    @Test
    void omittedReleaseNetworkStillDeniesWhenInteractivePolicyAllows(@TempDir Path temp)
            throws Exception {
        Path policy = temp.resolve("policy.yaml");
        ProjectPolicyFixtures.writePolicy(policy,
                ProjectPolicyFixtures.minimalPolicy("test", ONTOLOGY_IRI)
                        + "release:\n  output_dir: out\n  format: turtle\n"
                        + "network:\n  default: allow\n"
                        + "validation:\n  required_stages: [structural]\n  fail_on: error\n");
        ToolContext ctx = ctx(temp, VERSION_IRI, "http://example.org/remote/b.ttl", null);

        Map<String, Object> result = structured(callGate(ctx,
                Map.of("policy_path", policy.toString())));

        assertEquals("error", result.get("gate"), () -> result.toString());
        assertTrue(String.valueOf(result.get("findings")).contains("imports.remote_backed"),
                "release-level network=deny must be materialized when the argument is omitted");
        assertFalse(result.containsKey("network_caveat"));
    }

    @Test
    void blankReleaseNetworkCannotBypassTheDefaultDeny(@TempDir Path temp) throws Exception {
        Path policy = temp.resolve("policy.yaml");
        ProjectPolicyFixtures.writePolicy(policy,
                ProjectPolicyFixtures.minimalPolicy("test", ONTOLOGY_IRI)
                        + "release:\n  output_dir: out\n  format: turtle\n"
                        + "network:\n  default: allow\n"
                        + "validation:\n  required_stages: [structural]\n  fail_on: error\n");
        ToolContext ctx = ctx(temp, VERSION_IRI, "http://example.org/remote/b.ttl", null);

        Map<String, Object> result = structured(callGate(ctx,
                Map.of("policy_path", policy.toString(), "network", "   ")));

        assertEquals("invalid_request", result.get("code"));
        assertEquals(true, result.get("details") instanceof Map, () -> result.toString());
    }

    @Test
    void gateFailsClosedWhenAPolicyAssetChangesWhileTheGateRuns(@TempDir Path temp) throws Exception {
        // Pins the releaseInputsAligned snapshot envelope end-to-end: the project RO-Crate (a
        // preflight-digested policy asset) rewritten between the gate's initial digest and its
        // post-capture recheck must surface release.snapshot_changed, skip the round trip, and
        // refuse a stable release — trailing whitespace keeps the crate byte-different but
        // JSON/profile-identical, so ONLY the snapshot envelope can notice the drift.
        Path policy = writeReleasePolicy(temp, "turtle", "[structural]", "");
        Path crate = temp.resolve("ro-crate-metadata.json");
        assertTrue(Files.isRegularFile(crate), "the policy fixture materializes the project crate");
        AtomicInteger dispatches = new AtomicInteger();
        // Append-only growth on EVERY model hop: wherever the gate's before-digest lands in the hop
        // sequence, the QC and capture hops that follow it grow the file again, so the after-digest
        // is guaranteed to differ — no fragile hop-index pinning.
        Runnable appendWhitespace = () -> {
            try {
                Files.writeString(crate, Files.readString(crate) + "\n");
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        };
        ToolContext ctx = new ToolContext(HeadlessAccess.overHookedDispatches(
                FakeModelManager.over(activeOntology(temp, VERSION_IRI, null)),
                appendWhitespace, 1, dispatches), null);

        Map<String, Object> result = structured(callGate(ctx,
                Map.of("policy_path", policy.toString())));

        assertTrue(dispatches.get() > 2, "the gate must have taken model hops after its preflight");
        assertEquals("error", result.get("gate"), () -> result.toString());
        assertTrue(String.valueOf(result.get("findings")).contains("release.snapshot_changed"),
                () -> result.toString());
        @SuppressWarnings("unchecked")
        Map<String, Object> roundTrip = (Map<String, Object>) result.get("round_trip");
        assertEquals(Boolean.TRUE, roundTrip.get("skipped"), () -> roundTrip.toString());
    }

    @Test
    void roundTripFailureIsAReleaseGateError(@TempDir Path temp) throws Exception {
        // OBO cannot faithfully round-trip a generic https-IRI ontology, so the verified serialization
        // is not exact and require_clean_round_trip (default true) turns that into a gate error.
        Path policy = writeReleasePolicy(temp, "obo", "[structural]", "");
        ToolContext ctx = ctx(temp, VERSION_IRI, null, null);

        Map<String, Object> result = structured(callGate(ctx,
                Map.of("policy_path", policy.toString())));

        @SuppressWarnings("unchecked")
        Map<String, Object> roundTrip = (Map<String, Object>) result.get("round_trip");
        assertEquals(false, roundTrip.get("clean"), () -> roundTrip.toString());
        assertEquals("error", result.get("gate"), () -> result.toString());
        assertTrue(String.valueOf(result.get("findings")).contains("release.round_trip_failed"),
                () -> result.toString());
    }

    @Test
    void oboReleaseFormatWithIncompatibleOntologyIsAGateErrorViaTheOboReport(@TempDir Path temp)
            throws Exception {
        // A multi-label entity is not representable in the OBO frame model. With release.format=obo the
        // gate must surface an obo_compatibility report, a lossy_format warning, and a release.lossy_format
        // finding (a gate error under require_clean_round_trip).
        Path policy = writeReleasePolicy(temp, "obo", "[structural]", "");
        ToolContext ctx = oboMultiLabelCtx(temp);

        Map<String, Object> result = structured(callGate(ctx,
                Map.of("policy_path", policy.toString())));

        assertEquals("error", result.get("gate"), () -> result.toString());
        assertTrue(String.valueOf(result.get("findings")).contains("release.lossy_format"),
                () -> result.toString());
        @SuppressWarnings("unchecked")
        Map<String, Object> roundTrip = (Map<String, Object>) result.get("round_trip");
        @SuppressWarnings("unchecked")
        Map<String, Object> obo = (Map<String, Object>) roundTrip.get("obo_compatibility");
        assertNotNull(obo, () -> roundTrip.toString());
        assertEquals(false, obo.get("compatible"), () -> obo.toString());
        assertNotNull(roundTrip.get("lossy_format"), () -> roundTrip.toString());
    }

    private ToolContext oboMultiLabelCtx(Path temp) throws Exception {
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLOntology active = manager.createOntology(
                new OWLOntologyID(IRI.create(ONTOLOGY_IRI), IRI.create(VERSION_IRI)));
        manager.setOntologyFormat(active, new TurtleDocumentFormat());
        manager.setOntologyDocumentIRI(active, IRI.create(temp.resolve("ontology.ttl").toUri()));
        OWLDataFactory df = manager.getOWLDataFactory();
        IRI thing = IRI.create(ONTOLOGY_IRI + "#Thing");
        manager.addAxiom(active, df.getOWLDeclarationAxiom(df.getOWLClass(thing)));
        manager.addAxiom(active, df.getOWLAnnotationAssertionAxiom(df.getRDFSLabel(), thing,
                df.getOWLLiteral("Thing", "en")));
        manager.addAxiom(active, df.getOWLAnnotationAssertionAxiom(df.getRDFSLabel(), thing,
                df.getOWLLiteral("Ding", "de")));
        return new ToolContext(HeadlessAccess.over(FakeModelManager.over(active)), null);
    }

    @Test
    void resolvedImportsPresentEvenWithNoPolicy(@TempDir Path temp) throws Exception {
        ToolContext ctx = ctx(temp, VERSION_IRI, null, null);

        Map<String, Object> result = structured(callGate(ctx, Map.of()));

        assertEquals("error", result.get("gate"), () -> result.toString());
        assertTrue(String.valueOf(result.get("findings")).contains("policy_not_found"),
                () -> result.toString());
        assertNotNull(result.get("resolved_imports"));
    }

    @Test
    void baselineManifestArtifactPathsCannotEscapeProjectConfinement(@TempDir Path temp)
            throws Exception {
        // A baseline manifest that lives INSIDE the project but names artifacts OUTSIDE it (an absolute
        // path and a ../ escape) must never be read: no presence/sha256 oracle, no content diff. The
        // policy confines the filesystem (allow_external_paths defaults to false).
        Path policy = writeReleasePolicy(temp, "turtle", "[structural]", "");
        Path secret = Files.createTempFile("release-secret-", ".ttl");
        Files.writeString(secret, "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                + "<https://example.org/secret> a owl:Ontology .\n");
        Path escapeSibling = temp.getParent().resolve("secret-sibling.ttl");
        Files.writeString(escapeSibling, Files.readString(secret));
        try {
            Path baseline = temp.resolve("baseline/manifest.json");
            Files.createDirectories(baseline.getParent());
            // manifestDir is temp/baseline, so "../../secret-sibling.ttl" resolves ABOVE project_root
            // (temp); the absolute path escapes outright.
            Files.writeString(baseline, "{\"manifest_version\":1,"
                    + "\"version_iri\":\"https://example.org/project/0.9.0\","
                    + "\"artifacts\":[{\"path\":\"" + secret.toAbsolutePath() + "\",\"sha256\":\"x\","
                    + "\"bytes\":1},{\"path\":\"../../secret-sibling.ttl\",\"sha256\":\"y\","
                    + "\"bytes\":1}]}");
            ToolContext ctx = ctx(temp, VERSION_IRI, null, null);

            Map<String, Object> result = structured(callGate(ctx, Map.of(
                    "policy_path", policy.toString(), "baseline_manifest", baseline.toString())));

            @SuppressWarnings("unchecked")
            Map<String, Object> baselineSummary = (Map<String, Object>) result.get("baseline");
            // Every escaping entry was refused before any disk access — no presence/hash leak.
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> checks =
                    (List<Map<String, Object>>) baselineSummary.get("artifact_checks");
            for (Map<String, Object> check : checks) {
                assertEquals(false, check.get("authorized"), () -> check.toString());
                assertFalse(check.containsKey("present"), () -> "presence oracle leaked: " + check);
                assertFalse(check.containsKey("sha256_match"), () -> "hash oracle leaked: " + check);
            }
            // The primary artifact was refused, so nothing was diffed and no diff.json is produced.
            assertEquals(false, baselineSummary.get("compared"), () -> baselineSummary.toString());
            assertEquals("primary_artifact_refused", baselineSummary.get("status"),
                    () -> baselineSummary.toString());
            assertFalse(String.valueOf(result).contains("example.org/secret"),
                    "the out-of-project document content must never be exfiltrated");
        } finally {
            Files.deleteIfExists(secret);
            Files.deleteIfExists(escapeSibling);
        }
    }

    @Test
    void baselineChecksumMismatchFailsClosedWithoutDiffing(@TempDir Path temp) throws Exception {
        Path policy = writeReleasePolicy(temp, "turtle", "[structural]", "");
        Path baselineDir = temp.resolve("baseline");
        Files.createDirectories(baselineDir);
        Path ontology = baselineDir.resolve("ontology.ttl");
        Files.writeString(ontology, "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                + "<https://example.org/project> a owl:Ontology .\n");
        Path manifest = baselineDir.resolve("manifest.json");
        Files.writeString(manifest, "{\"manifest_version\":1,\"artifacts\":[{"
                + "\"path\":\"ontology.ttl\",\"sha256\":\"sha256:" + "0".repeat(64)
                + "\",\"bytes\":" + Files.size(ontology) + "}]}");
        ToolContext ctx = ctx(temp, VERSION_IRI, null, null);

        Map<String, Object> result = structured(callGate(ctx, Map.of(
                "policy_path", policy.toString(), "baseline_manifest", manifest.toString())));

        assertEquals("error", result.get("gate"), () -> result.toString());
        @SuppressWarnings("unchecked")
        Map<String, Object> baseline = (Map<String, Object>) result.get("baseline");
        assertEquals("artifact_verification_failed", baseline.get("status"));
        assertEquals(false, baseline.get("compared"));
        assertTrue(String.valueOf(result.get("findings")).contains("release.baseline_invalid"));
    }

    @Test
    void baselineManifestVersionMustBeTheExactIntegerContractVersion(@TempDir Path temp)
            throws Exception {
        Path policy = writeReleasePolicy(temp, "turtle", "[structural]", "");
        Path manifest = temp.resolve("manifest.json");
        Files.writeString(manifest, "{\"manifest_version\":1.0,\"artifacts\":[]}");
        ToolContext ctx = ctx(temp, VERSION_IRI, null, null);

        Map<String, Object> result = structured(callGate(ctx, Map.of(
                "policy_path", policy.toString(), "baseline_manifest", manifest.toString())));

        assertEquals("error", result.get("gate"), () -> result.toString());
        @SuppressWarnings("unchecked")
        Map<String, Object> baseline = (Map<String, Object>) result.get("baseline");
        assertEquals("manifest_version_unsupported", baseline.get("status"));
    }

    @Test
    void baselineManifestArtifactCountIsBoundedBeforeAnyArtifactHashing(@TempDir Path temp)
            throws Exception {
        Path policy = writeReleasePolicy(temp, "turtle", "[structural]", "");
        StringBuilder json = new StringBuilder("{\"manifest_version\":1,\"artifacts\":[");
        for (int i = 0; i <= ReleaseGate.MAX_BASELINE_ARTIFACTS; i++) {
            if (i > 0) {
                json.append(',');
            }
            json.append("{\"path\":\"missing-").append(i)
                    .append(".ttl\",\"sha256\":\"sha256:")
                    .append("0".repeat(64)).append("\",\"bytes\":0}");
        }
        json.append("]}");
        Path manifest = temp.resolve("manifest.json");
        Files.writeString(manifest, json);
        ToolContext ctx = ctx(temp, VERSION_IRI, null, null);

        Map<String, Object> result = structured(callGate(ctx, Map.of(
                "policy_path", policy.toString(), "baseline_manifest", manifest.toString())));

        assertEquals("error", result.get("gate"), () -> result.toString());
        @SuppressWarnings("unchecked")
        Map<String, Object> baseline = (Map<String, Object>) result.get("baseline");
        assertEquals("too_many_artifacts", baseline.get("status"));
    }

    @Test
    void baselineDiffDirectionIsPriorReleaseToCurrentRelease(@TempDir Path temp) throws Exception {
        Path policy = writeReleasePolicy(temp, "turtle", "[structural]", "");
        Path baselineDir = temp.resolve("baseline");
        Files.createDirectories(baselineDir);
        Path ontology = baselineDir.resolve("ontology.ttl");
        Files.writeString(ontology, "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                + "<https://example.org/project> a owl:Ontology .\n"
                + "<https://example.org/project#Old> a owl:Class .\n");
        Path manifest = baselineDir.resolve("manifest.json");
        Files.writeString(manifest, "{\"manifest_version\":1,"
                + "\"version_iri\":\"https://example.org/project/0.9.0\","
                + "\"artifacts\":[{\"path\":\"ontology.ttl\",\"sha256\":\""
                + ArtifactStore.sha256(ontology) + "\",\"bytes\":" + Files.size(ontology) + "}]}");
        ToolContext ctx = ctx(temp, VERSION_IRI, null, null);

        Map<String, Object> result = structured(callPrepare(ctx, Map.of(
                "policy_path", policy.toString(), "baseline_manifest", manifest.toString(),
                "dry_run", true)));

        assertEquals("pass", result.get("gate"), () -> result.toString());
        @SuppressWarnings("unchecked")
        Map<String, Object> reports = (Map<String, Object>) result.get("reports");
        @SuppressWarnings("unchecked")
        Map<String, Object> bounded = (Map<String, Object>) reports.get("reports/diff.json");
        JsonNode diff = new ObjectMapper().readTree(String.valueOf(bounded.get("content")));
        assertTrue(diff.at("/entities/added/class").toString().contains("#Thing"), diff::toString);
        assertTrue(diff.at("/entities/removed/class").toString().contains("#Old"), diff::toString);
    }

    @Test
    void baselineUnresolvedImportsAreDisclosedInSummaryAndDiffReport(@TempDir Path temp)
            throws Exception {
        // A remote baseline import fails the network-denied load closed (separately covered by the
        // status=error path); a LOCAL import whose document is missing stays SILENT-unresolved —
        // that incompleteness must surface on the baseline summary AND in reports/diff.json under a
        // baseline-side (left) key, never vanish and never masquerade as a candidate-side gap.
        Path policy = writeReleasePolicy(temp, "turtle", "[structural]", "");
        Path baselineDir = temp.resolve("baseline");
        Files.createDirectories(baselineDir);
        Path ontology = baselineDir.resolve("ontology.ttl");
        String missingImport = baselineDir.resolve("never-resolves.ttl").toUri().toString();
        Files.writeString(ontology, "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                + "<https://example.org/project> a owl:Ontology ;\n"
                + "  owl:imports <" + missingImport + "> .\n");
        Path manifest = baselineDir.resolve("manifest.json");
        Files.writeString(manifest, "{\"manifest_version\":1,"
                + "\"version_iri\":\"https://example.org/project/0.9.0\","
                + "\"artifacts\":[{\"path\":\"ontology.ttl\",\"sha256\":\""
                + ArtifactStore.sha256(ontology) + "\",\"bytes\":" + Files.size(ontology) + "}]}");
        ToolContext ctx = ctx(temp, VERSION_IRI, null, null);

        Map<String, Object> gateResult = structured(callGate(ctx, Map.of(
                "policy_path", policy.toString(), "baseline_manifest", manifest.toString())));
        assertEquals("pass", gateResult.get("gate"), () -> gateResult.toString());
        @SuppressWarnings("unchecked")
        Map<String, Object> baseline = (Map<String, Object>) gateResult.get("baseline");
        assertEquals("compared", baseline.get("status"), () -> baseline.toString());
        assertEquals(List.of(missingImport), baseline.get("unresolved_imports"),
                () -> baseline.toString());

        Map<String, Object> prepared = structured(callPrepare(ctx, Map.of(
                "policy_path", policy.toString(), "baseline_manifest", manifest.toString(),
                "dry_run", true)));
        assertEquals("pass", prepared.get("gate"), () -> prepared.toString());
        @SuppressWarnings("unchecked")
        Map<String, Object> reports = (Map<String, Object>) prepared.get("reports");
        @SuppressWarnings("unchecked")
        Map<String, Object> bounded = (Map<String, Object>) reports.get("reports/diff.json");
        JsonNode diff = new ObjectMapper().readTree(String.valueOf(bounded.get("content")));
        assertTrue(diff.at("/left_document_unresolved_imports").toString().contains(missingImport),
                diff::toString);
    }

    @Test
    void prepareReleaseRejectsANonUtcCreatedAt(@TempDir Path temp) throws Exception {
        Path policy = writeReleasePolicy(temp, "turtle", "[structural]", "");
        ToolContext ctx = ctx(temp, VERSION_IRI, null, null);

        CallToolResult result = callPrepare(ctx, Map.of("policy_path", policy.toString(),
                "created_at", "2026-07-18T12:00:00-04:00"));

        assertEquals(Boolean.TRUE, result.isError());
        assertTrue(String.valueOf(structured(result).get("error")).contains("ending in Z"));
    }

    @Test
    void sarifReportUsesARepoRootRelativeUriNotTheAbsolutePolicyPath(@TempDir Path temp)
            throws Exception {
        // A governance namespace warning under fail_on=error is a pass-with-warning: the gate passes
        // but the SARIF report carries the warning result, whose artifactLocation.uri must be the
        // repo-root-relative ontology name — never the absolute policy path (which would leak layout).
        Path policy = temp.resolve("policy.yaml");
        ProjectPolicyFixtures.writePolicy(policy,
                ProjectPolicyFixtures.minimalPolicy("test", ONTOLOGY_IRI)
                        + "release:\n  output_dir: out\n  format: turtle\n"
                        + "iri_policy:\n  required_namespaces: [https://example.org/allowed/]\n"
                        + "validation:\n  required_stages: [governance]\n  fail_on: error\n");
        ToolContext ctx = ctx(temp, VERSION_IRI, null,
                new McpServerController(new OntologyAccess(null)));

        Map<String, Object> result = structured(callPrepare(ctx,
                Map.of("policy_path", policy.toString(), "dry_run", true)));

        assertEquals("pass", result.get("gate"), () -> result.toString());
        @SuppressWarnings("unchecked")
        Map<String, Object> reports = (Map<String, Object>) result.get("reports");
        @SuppressWarnings("unchecked")
        Map<String, Object> sarifBounded = (Map<String, Object>) reports.get("reports/qc.sarif");
        JsonNode root = new ObjectMapper().readTree(String.valueOf(sarifBounded.get("content")));
        JsonNode results = root.get("runs").get(0).get("results");
        assertTrue(results.size() >= 1, () -> String.valueOf(sarifBounded));
        for (JsonNode r : results) {
            String uri = r.get("locations").get(0).get("physicalLocation")
                    .get("artifactLocation").get("uri").asText();
            assertEquals("ontology.ttl", uri, () -> "SARIF uri must be repo-root-relative: " + uri);
            assertFalse(uri.startsWith("/"), () -> "SARIF uri must not be absolute: " + uri);
            assertFalse(uri.contains(temp.toString()),
                    () -> "SARIF uri must not leak the absolute policy path: " + uri);
        }
    }

    // ------------------------------------------------------------------ prepare_release

    @Test
    void prepareReleaseDryRunByDefaultWritesNothing(@TempDir Path temp) throws Exception {
        Path policy = writeReleasePolicy(temp, "turtle", "[structural]", "");
        Files.createDirectories(temp.resolve("out"));
        ToolContext ctx = ctx(temp, VERSION_IRI, null,
                new McpServerController(new OntologyAccess(null)));

        Map<String, Object> result = structured(callPrepare(ctx,
                Map.of("policy_path", policy.toString())));

        assertEquals(true, result.get("dry_run"), () -> result.toString());
        assertEquals("pass", result.get("gate"));
        assertNotNull(result.get("manifest"));
        assertNotNull(result.get("reports"));
        try (var files = Files.list(temp.resolve("out"))) {
            assertEquals(0, files.count(), "dry run must write nothing into the output directory");
        }
    }

    @Test
    void licenseLessCrateOptInDryRunCarriesWarningFindingAndWarnings(@TempDir Path temp)
            throws Exception {
        Path policy = writeReleasePolicy(temp, "turtle", "[structural]", "");
        // writePolicy materializes a licensed crate; strip the license so the gate
        // resolves no release license while ro_crate stays opted in.
        Path manifest = temp.resolve("ro-crate-metadata.json");
        String crateJson = Files.readString(manifest);
        Files.writeString(manifest, crateJson.replace(
                "\"license\" : \"https://www.apache.org/licenses/LICENSE-2.0\",\n", ""));
        Files.createDirectories(temp.resolve("out"));
        ToolContext ctx = ctx(temp, VERSION_IRI, null,
                new McpServerController(new OntologyAccess(null)));

        Map<String, Object> result = structured(callPrepare(ctx,
                Map.of("policy_path", policy.toString(), "dry_run", true)));

        assertEquals("pass", result.get("gate"), () -> result.toString());
        Map<String, Object> gateResult = structured(callGate(ctx,
                Map.of("policy_path", policy.toString())));
        assertEquals("pass", gateResult.get("gate"), () -> gateResult.toString());
        assertTrue(String.valueOf(gateResult.get("findings")).contains("release.license_missing"),
                "gate must surface the non-blocking license warning finding: " + gateResult);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> warnings = (List<Map<String, Object>>) result.get("warnings");
        assertNotNull(warnings, "dry run must carry structured crate warnings");
        assertEquals(1, warnings.size());
        assertEquals("license_missing", warnings.get(0).get("code"));
        assertTrue(String.valueOf(warnings.get(0).get("message")).contains("REQUIRED"));
    }

    @Test
    void prepareReleaseRefusesAFailingGateWithNoWrites(@TempDir Path temp) throws Exception {
        Path policy = writeReleasePolicy(temp, "turtle", "[structural]", "");
        Files.createDirectories(temp.resolve("out"));
        ToolContext ctx = ctx(temp, null, null,
                new McpServerController(new OntologyAccess(null)));

        Map<String, Object> result = structured(callPrepare(ctx,
                Map.of("policy_path", policy.toString(), "dry_run", false)));

        assertEquals(false, result.get("prepared"), () -> result.toString());
        assertEquals("error", result.get("gate"));
        assertTrue(String.valueOf(result.get("findings")).contains("release.version_iri_missing"));
        try (var files = Files.list(temp.resolve("out"))) {
            assertEquals(0, files.count(), "a refused release must not write anything");
        }
    }

    @Test
    void prepareReleaseCommitsEveryArtifactWithDigestsMatchingRecomputation(@TempDir Path temp)
            throws Exception {
        Path policy = writeReleasePolicy(temp, "turtle", "[structural]", "");
        ToolContext ctx = ctx(temp, VERSION_IRI, null,
                new McpServerController(new OntologyAccess(null)));

        Map<String, Object> result = structured(callPrepare(ctx, Map.of(
                "policy_path", policy.toString(), "dry_run", false,
                "created_at", "2026-07-18T00:00:00Z")));

        assertEquals(true, result.get("prepared"), () -> result.toString());
        Path out = temp.resolve("out");
        assertTrue(Files.isRegularFile(out.resolve("ontology.ttl")));
        assertTrue(Files.isRegularFile(out.resolve("manifest.json")));
        assertTrue(Files.isRegularFile(out.resolve("reports/qc.json")));
        assertTrue(Files.isRegularFile(out.resolve("reports/qc.md")));
        assertTrue(Files.isRegularFile(out.resolve("reports/qc.xml")));
        assertTrue(Files.isRegularFile(out.resolve("reports/qc.sarif")));
        assertTrue(Files.isRegularFile(out.resolve("ro-crate-metadata.json")));

        // Every artifact digest recorded in the manifest must match a fresh hash of the written file.
        ObjectMapper mapper = new ObjectMapper();
        JsonNode manifest = mapper.readTree(out.resolve("manifest.json").toFile());
        for (JsonNode artifact : manifest.get("artifacts")) {
            Path file = out.resolve(artifact.get("path").asText());
            assertTrue(Files.isRegularFile(file), () -> "missing artifact " + file);
            assertEquals(ArtifactStore.sha256(file), artifact.get("sha256").asText(),
                    () -> "digest drift for " + file);
        }
        // A second identical run is byte-identical (deterministic given the same created_at).
        String first = Files.readString(out.resolve("manifest.json"));
        structured(callPrepare(ctx, Map.of("policy_path", policy.toString(), "dry_run", false,
                "created_at", "2026-07-18T00:00:00Z")));
        assertEquals(first, Files.readString(out.resolve("manifest.json")));
    }

    @Test
    void prepareReleaseRefusesAnOutputDirectoryOutsideTheProject(@TempDir Path temp) throws Exception {
        Path policy = writeReleasePolicy(temp, "turtle", "[structural]", "");
        Path escape = Files.createTempDirectory("release-escape-");
        try {
            ToolContext ctx = ctx(temp, VERSION_IRI, null,
                    new McpServerController(new OntologyAccess(null)));

            CallToolResult result = callPrepare(ctx, Map.of(
                    "policy_path", policy.toString(), "dry_run", false,
                    "output_dir", escape.toString()));

            assertEquals(Boolean.TRUE, result.isError(), () -> String.valueOf(result.structuredContent()));
            assertTrue(String.valueOf(structured(result).get("error")).contains("project_root"));
            try (var files = Files.list(escape)) {
                assertEquals(0, files.count(), "nothing may be written outside the project");
            }
        } finally {
            Files.deleteIfExists(escape);
        }
    }

    @Test
    void prepareReleaseIsRefusedInReadOnlyMode(@TempDir Path temp) throws Exception {
        Path policy = writeReleasePolicy(temp, "turtle", "[structural]", "");
        Files.createDirectories(temp.resolve("out"));
        prefs.putBoolean(McpConfig.KEY_READ_ONLY, true);
        ToolContext ctx = ctx(temp, VERSION_IRI, null,
                new McpServerController(new OntologyAccess(null)));

        CallToolResult result = callPrepare(ctx,
                Map.of("policy_path", policy.toString(), "dry_run", false));

        assertEquals(Boolean.TRUE, result.isError(), () -> String.valueOf(result.structuredContent()));
        assertTrue(String.valueOf(structured(result).get("error")).toLowerCase().contains("read-only"));
        try (var files = Files.list(temp.resolve("out"))) {
            assertEquals(0, files.count(), "read-only mode must write nothing");
        }
    }

    // ------------------------------------------------------------------ unit pins

    @Test
    void qcMapToGateResultAdapterReproducesTheQcVerdict() {
        String fp = "sha256:" + "a".repeat(64);
        // Passing QC → a passing release gate (the added required "release" stage is clean).
        GateResult pass = ReleaseGateService.aggregate(qcMap(fp, "pass",
                stage("structural", "pass")), List.of(), "pass");
        assertEquals(GateStatus.PASS, pass.gate());

        // Failing QC stage propagates to gate=fail.
        GateResult fail = ReleaseGateService.aggregate(qcMap(fp, "fail",
                stage("structural", "fail")), List.of(), "fail");
        assertEquals(GateStatus.FAIL, fail.gate());

        // The released project-QC gate lets a completed optional stage fail the overall gate. The
        // common GateResult contract only gates required stages, so the synthetic release stage must
        // carry that legacy verdict instead of silently turning it back into PASS.
        Map<String, Object> optionalFailure = qcMap(fp, "fail", stage("structural", "pass"),
                stage("cqs", "fail"));
        optionalFailure.put("required_stages", List.of("structural"));
        GateResult optionalFail = ReleaseGateService.aggregate(optionalFailure, List.of(), "fail");
        assertEquals(GateStatus.FAIL, optionalFail.gate());

        // A release-specific ERROR finding forces gate=error even over a passing QC map.
        GateResult error = ReleaseGateService.aggregate(qcMap(fp, "pass", stage("structural", "pass")),
                List.of(new Finding("release.version_iri_missing", "release", FindingSeverity.ERROR,
                        "no version IRI", null, null, null, "release.version_iri_missing", null,
                        Map.of())),
                "pass");
        assertEquals(GateStatus.ERROR, error.gate());
    }

    @Test
    void provenanceClassifierLabelsLocalRemoteAndMemoryMembers() {
        Map<String, Object> root = member("root", "root", "local", ONTOLOGY_IRI);
        List<Map<String, Object>> ontologies = new ArrayList<>();
        ontologies.add(root);
        ontologies.add(member("direct", "local", "local", "https://example.org/local"));
        ontologies.add(member("direct", "remote", "remote", "https://example.org/remote"));
        ontologies.add(member("transitive", "memory", "memory", "https://example.org/memory"));
        ImportTools.ImportReport report = new ImportTools.ImportReport(root, ontologies, List.of(),
                List.of(), List.of(), List.of(), List.of(), Map.of());

        List<Map<String, Object>> members = ReleaseGate.provenance(report);

        assertEquals(3, members.size(), "the root ontology is excluded from the closure members");
        assertEquals("local_file", members.get(0).get("backed_by"));
        assertEquals("remote", members.get(1).get("backed_by"));
        assertEquals("memory", members.get(2).get("backed_by"));
    }

    // ------------------------------------------------------------------ fixtures / helpers

    private static Map<String, Object> member(String role, String ref, String sourceType,
            String iri) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("role", role);
        row.put("ontology_iri", iri);
        row.put("version_iri", null);
        row.put("document_iri", sourceType.equals("local") ? "file:///tmp/" + ref + ".ttl"
                : "http://example.org/" + ref);
        row.put("source_type", sourceType);
        return row;
    }

    private static Map<String, Object> stage(String name, String status) {
        Map<String, Object> stage = new LinkedHashMap<>();
        stage.put("stage", name);
        stage.put("status", status);
        List<Map<String, Object>> findings = new ArrayList<>();
        if (!"pass".equals(status)) {
            Map<String, Object> f = new LinkedHashMap<>();
            f.put("id", name + ".finding");
            f.put("source", name);
            f.put("severity", "error");
            f.put("message", name + " reported " + status);
            f.put("rule_id", name + ".finding");
            f.put("details", Map.of());
            findings.add(f);
        }
        stage.put("findings", findings);
        stage.put("details", Map.of());
        return stage;
    }

    @SafeVarargs
    private static Map<String, Object> qcMap(String fingerprint, String gate,
            Map<String, Object>... stages) {
        Map<String, Object> qc = new LinkedHashMap<>();
        qc.put("gate", gate);
        qc.put("plugin_version", 1);
        qc.put("semantic_fingerprint", fingerprint);
        List<String> required = new ArrayList<>();
        List<Map<String, Object>> stageList = new ArrayList<>();
        for (Map<String, Object> stage : stages) {
            required.add(String.valueOf(stage.get("stage")));
            stageList.add(stage);
        }
        qc.put("required_stages", required);
        qc.put("stages", stageList);
        List<Map<String, Object>> findings = new ArrayList<>();
        for (Map<String, Object> stage : stages) {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> sf = (List<Map<String, Object>>) stage.get("findings");
            findings.addAll(sf);
        }
        qc.put("findings", findings);
        qc.put("details", Map.of("fail_on", "error"));
        return qc;
    }

    /** minimalPolicy + a release block, with the given format and required stages. */
    private static Path writeReleasePolicy(Path temp, String format, String stages, String extra)
            throws Exception {
        Path policy = temp.resolve("policy.yaml");
        ProjectPolicyFixtures.writePolicy(policy,
                ProjectPolicyFixtures.minimalPolicy("test", ONTOLOGY_IRI)
                        + "release:\n  output_dir: out\n  format: " + format + "\n"
                        + "validation:\n  required_stages: " + stages + "\n  fail_on: error\n"
                        + extra);
        return policy;
    }

    private ToolContext ctx(Path temp, String versionIri, String importDocumentIri,
            McpServerController controller) throws Exception {
        return new ToolContext(HeadlessAccess.over(
                FakeModelManager.over(activeOntology(temp, versionIri, importDocumentIri))),
                controller);
    }

    private static OWLOntology activeOntology(Path temp, String versionIri, String importDocumentIri)
            throws Exception {
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLOntologyID id = versionIri == null
                ? new OWLOntologyID(IRI.create(ONTOLOGY_IRI))
                : new OWLOntologyID(IRI.create(ONTOLOGY_IRI), IRI.create(versionIri));
        OWLOntology active = manager.createOntology(id);
        manager.setOntologyFormat(active, new TurtleDocumentFormat());
        manager.setOntologyDocumentIRI(active, IRI.create(temp.resolve("ontology.ttl").toUri()));
        OWLDataFactory df = manager.getOWLDataFactory();
        manager.addAxiom(active, df.getOWLDeclarationAxiom(
                df.getOWLClass(IRI.create(ONTOLOGY_IRI + "#Thing"))));
        manager.addAxiom(active, df.getOWLAnnotationAssertionAxiom(df.getRDFSLabel(),
                IRI.create(ONTOLOGY_IRI + "#Thing"), df.getOWLLiteral("Thing")));
        if (importDocumentIri != null) {
            String importIri = "https://example.org/imported";
            OWLOntology imported = manager.createOntology(IRI.create(importIri));
            manager.setOntologyDocumentIRI(imported, IRI.create(importDocumentIri));
            manager.applyChange(new AddImport(active,
                    df.getOWLImportsDeclaration(IRI.create(importIri))));
        }
        return active;
    }

    private static CallToolResult callGate(ToolContext ctx, Map<String, Object> args) {
        return call(ctx, "run_release_gate", args);
    }

    private static CallToolResult callPrepare(ToolContext ctx, Map<String, Object> args) {
        return call(ctx, "prepare_release", args);
    }

    private static CallToolResult call(ToolContext ctx, String name, Map<String, Object> args) {
        ToolRegistry registry = new ToolRegistry();
        ReleaseTools.register(registry, ctx);
        for (SyncToolSpecification spec : registry.build()) {
            if (spec.tool().name().equals(name)) {
                return spec.callHandler().apply(ToolTestExchange.localAdmin(),
                        new CallToolRequest(name, args));
            }
        }
        throw new AssertionError("no tool named " + name);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> structured(CallToolResult result) {
        return (Map<String, Object>) result.structuredContent();
    }

    @Test
    void prepareReleaseReplacesBundleAtomicallyWithoutStaleArtifactsAndBacksUpPrevious(@TempDir Path temp)
            throws Exception {
        Path policyTurtle = writeReleasePolicy(temp, "turtle", "[structural]", "");
        var access = HeadlessAccess.over(FakeModelManager.over(activeOntology(temp, VERSION_IRI, null)));
        ToolContext ctx = new ToolContext(access, new McpServerController(access));
        Map<String, Object> first = structured(callPrepare(ctx, Map.of(
                "policy_path", policyTurtle.toString(),
                "dry_run", false)));
        assertEquals(true, first.get("prepared"), first::toString);
        Path outDir = temp.resolve("out");
        assertTrue(Files.isRegularFile(outDir.resolve("ontology.ttl")));

        // Switch format to rdfxml and publish again: stale ontology.ttl must be gone and backed up.
        Path policyRdfXml = writeReleasePolicy(temp, "rdfxml", "[structural]", "");
        Map<String, Object> second = structured(callPrepare(ctx, Map.of(
                "policy_path", policyRdfXml.toString(),
                "dry_run", false)));
        assertEquals(true, second.get("prepared"), second::toString);
        assertTrue(Files.isRegularFile(outDir.resolve("ontology.owl")));
        assertFalse(Files.exists(outDir.resolve("ontology.ttl")),
                "stale ontology.ttl from previous release must not remain in output_dir");
        String backup = (String) second.get("backup_path");
        assertTrue(backup != null && Files.isRegularFile(Path.of(backup).resolve("ontology.ttl")),
                "previous release bundle should be preserved in backup_path: " + backup);

        // Mid-write failure during staged publish must leave the existing bundle completely intact.
        byte[] manifestBefore = Files.readAllBytes(outDir.resolve("manifest.json"));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () ->
                io.github.hakjuoh.protege_mcp.core.release.ArtifactStore.publishBundle(outDir, List.of(
                        new io.github.hakjuoh.protege_mcp.core.release.ArtifactStore.BundleEntry(
                                "ontology.owl", "NEW".getBytes()),
                        new io.github.hakjuoh.protege_mcp.core.release.ArtifactStore.BundleEntry(
                                "../escape.txt", "BAD".getBytes()))));
        org.junit.jupiter.api.Assertions.assertArrayEquals(manifestBefore,
                Files.readAllBytes(outDir.resolve("manifest.json")),
                "failed bundle publish must not corrupt the existing release");
        org.junit.jupiter.api.Assertions.assertNotEquals("NEW",
                Files.readString(outDir.resolve("ontology.owl")));
    }

    @Test
    void prepareReleaseWithoutInteroperabilityBlockPassesAndOmitsRoCrate(@TempDir Path temp)
            throws Exception {
        Path policyDir = temp.resolve(".protege-mcp");
        Files.createDirectories(policyDir);
        Path policy = policyDir.resolve("project.yaml");
        Path ontologyFile = temp.resolve("ontology.ttl");
        Files.writeString(ontologyFile,
                "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                        + "<" + ONTOLOGY_IRI + "> a owl:Ontology ;\n"
                        + "  owl:versionIRI <" + VERSION_IRI + "> .\n");
        Files.writeString(policy, """
                plugin_version: ">=0.9.0"
                project_id: live-opt-in-release
                root_ontology: %s
                workspace:
                  files: [ontology.ttl]
                  ontologies:
                    - iri: %s
                      documents: [ontology.ttl]
                validation:
                  required_stages: [structural]
                  fail_on: error
                release:
                  format: turtle
                  output_dir: out
                  require_version_iri: true
                  require_clean_round_trip: true
                """.formatted(ONTOLOGY_IRI, ONTOLOGY_IRI));
        var access = HeadlessAccess.over(FakeModelManager.over(activeOntology(temp, VERSION_IRI, null)));
        ToolContext ctx = new ToolContext(access, new McpServerController(access));

        Map<String, Object> prepared = structured(callPrepare(ctx, Map.of(
                "policy_path", policy.toString(),
                "dry_run", false)));

        assertEquals(true, prepared.get("prepared"), prepared::toString);
        assertEquals("pass", prepared.get("gate"), prepared::toString);
        assertTrue(Files.isRegularFile(temp.resolve("out/ontology.ttl")));
        assertTrue(Files.isRegularFile(temp.resolve("out/manifest.json")));
        assertFalse(Files.exists(temp.resolve("out/ro-crate-metadata.json")),
                "opt-in RO-Crate must be omitted when policy has no interoperability block");
    }
}
