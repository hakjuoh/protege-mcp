package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.protege.editor.core.prefs.Preferences;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.formats.TurtleDocumentFormat;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLDataFactory;
import org.semanticweb.owlapi.model.OWLOntology;
import org.semanticweb.owlapi.model.OWLOntologyManager;

import io.github.hakjuoh.protege_mcp.config.McpConfig;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;
import io.github.hakjuoh.protege_mcp.server.HeadlessAccess;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.OntologyAccess;
import io.github.hakjuoh.protege_mcp.testing.ProjectPolicyFixtures;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/** End-to-end tests for write_project_policy over the headless Protégé adapter. */
class WriteProjectPolicyTest {

    private static final String ONTOLOGY_IRI = "https://example.org/project";
    private static final String POLICY_RELATIVE = ".protege-mcp/project.yaml";
    private static final String HEADLESS_VALIDATION = "validation:\n"
            + "  required_stages: [interoperability, profile, governance, structural]\n";

    private Preferences prefs;
    private boolean savedReadOnly;
    private boolean savedConfirm;
    private boolean savedNoPolicyCompatibility;

    @BeforeEach
    void savePreferences() {
        prefs = McpConfig.prefs();
        savedReadOnly = prefs.getBoolean(McpConfig.KEY_READ_ONLY, false);
        savedConfirm = prefs.getBoolean(McpConfig.KEY_CONFIRM_WRITES, false);
        savedNoPolicyCompatibility = prefs.getBoolean(
                McpConfig.KEY_ALLOW_UNRESTRICTED_NO_POLICY_PATHS, true);
        prefs.putBoolean(McpConfig.KEY_READ_ONLY, false);
        prefs.putBoolean(McpConfig.KEY_CONFIRM_WRITES, false);
    }

    @AfterEach
    void restorePreferences() {
        prefs.putBoolean(McpConfig.KEY_READ_ONLY, savedReadOnly);
        prefs.putBoolean(McpConfig.KEY_CONFIRM_WRITES, savedConfirm);
        prefs.putBoolean(McpConfig.KEY_ALLOW_UNRESTRICTED_NO_POLICY_PATHS,
                savedNoPolicyCompatibility);
    }

    @Test
    void writePolicyWritesYamlAndValidatesImmediately(@TempDir Path temp) throws Exception {
        ToolContext ctx = ctx(temp, ONTOLOGY_IRI);
        String yaml = "plugin_version: '>=0.9.0'\n"
                + "project_id: my-project\n"
                + "root_ontology: https://example.org/project\n"
                + "external_terms:\n"
                + "  providers:\n"
                + "    - id: embl-ebi\n"
                + "      profile: ols4\n"
                + "      enabled: true\n"
                + "      origin_alias: embl-ebi\n"
                + "    - id: bioportal\n"
                + "      profile: ontoportal\n"
                + "      enabled: true\n"
                + "      origin_alias: bioportal\n"
                + "      credential_id: bioportal-key\n"
                + ProjectPolicyFixtures.interoperabilityYaml("ontology.ttl", "ro-crate-1.1")
                + HEADLESS_VALIDATION;
        ProjectPolicyFixtures.materialize(temp.resolve(POLICY_RELATIVE), yaml);

        Map<String, Object> result = structured(call(ctx, Map.of("yaml", yaml)));

        assertEquals(true, result.get("written"), () -> result.toString());
        assertEquals(true, result.get("policy_loaded"), () -> result.toString());
        assertEquals(">=0.9.0", result.get("plugin_version"), () -> result.toString());
        Path policyPath = Path.of((String) result.get("path"));
        assertTrue(policyPath.endsWith(POLICY_RELATIVE), () -> "path: " + policyPath);
        assertEquals(yaml, Files.readString(policyPath));

        ProjectPolicy policy = ProjectPolicyLoader.load(policyPath, null);
        assertTrue(policy.valid(), () -> "issues: " + policy.issues());
        @SuppressWarnings("unchecked")
        Map<String, Object> ext = (Map<String, Object>) policy.effective().get("external_terms");
        assertNotNull(ext);
        List<?> providers = (List<?>) ext.get("providers");
        assertEquals(2, providers.size());
    }

    @Test
    void writePolicyOverwritesExistingByDefault(@TempDir Path temp) throws Exception {
        ToolContext ctx = ctx(temp, ONTOLOGY_IRI);
        String yaml1 = "plugin_version: '>=0.9.0'\n"
                + "project_id: my-project\n"
                + "root_ontology: https://example.org/project\n"
                + ProjectPolicyFixtures.interoperabilityYaml("ontology.ttl", "ro-crate-1.1")
                + HEADLESS_VALIDATION;
        ProjectPolicyFixtures.materialize(temp.resolve(POLICY_RELATIVE), yaml1);
        call(ctx, Map.of("yaml", yaml1));

        String yaml2 = yaml1 + """
                external_terms:
                  providers:
                    - id: embl-ebi
                      profile: ols4
                      enabled: true
                      origin_alias: embl-ebi
                """;
        Map<String, Object> result = structured(call(ctx, Map.of("yaml", yaml2)));

        assertEquals(true, result.get("written"), result::toString);
        Path policyPath = temp.resolve(POLICY_RELATIVE);
        assertEquals(yaml2, Files.readString(policyPath));
    }

    @Test
    void patchOnFreshProjectScaffoldsAndAddsProvidersInOneOperation(@TempDir Path temp)
            throws Exception {
        prefs.putBoolean(McpConfig.KEY_ALLOW_UNRESTRICTED_NO_POLICY_PATHS, false);
        ToolContext ctx = ctx(temp, ONTOLOGY_IRI);
        Map<String, Object> providers = Map.of("providers", List.of(
                Map.of("id", "bioportal", "profile", "ontoportal", "enabled", true,
                        "origin_alias", "bioportal", "credential_id", "bioportal"),
                Map.of("id", "argoportal", "profile", "ontoportal", "enabled", true,
                        "origin_alias", "argoportal", "credential_id", "argoportal"),
                Map.of("id", "embl-ebi", "profile", "ols4", "enabled", true,
                        "origin_alias", "embl-ebi")));

        Map<String, Object> result = structured(call(ctx,
                Map.of("patch", Map.of("external_terms", providers))));

        assertEquals(true, result.get("written"), result::toString);
        assertEquals(true, result.get("valid"), result::toString);
        assertEquals(io.github.hakjuoh.protege_mcp.policy.PolicyVersionRange.currentRange(), result.get("plugin_version"));
        assertEquals("patch", result.get("update_mode"));
        assertEquals(true, result.get("created_from_template"));
        assertEquals(false, result.get("preserved_existing_content"));
        assertEquals(false, result.get("metadata_created"));
        Path policyPath = temp.resolve(POLICY_RELATIVE);
        String yaml = Files.readString(policyPath);
        assertTrue(yaml.startsWith("# Protégé MCP project policy (plugin >=0.9.0)"), yaml);
        assertTrue(yaml.contains("id: \"bioportal\""), yaml);
        assertTrue(yaml.contains("id: \"argoportal\""), yaml);
        assertTrue(yaml.contains("id: \"embl-ebi\""), yaml);
        assertFalse(Files.exists(temp.resolve("ro-crate-metadata.json")));

        ProjectPolicy policy = ProjectPolicyLoader.load(policyPath, temp.resolve("ontology.ttl"),
                ONTOLOGY_IRI, List.of());
        assertTrue(policy.valid(), () -> policy.issues().toString());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> effectiveProviders = (List<Map<String, Object>>)
                ((Map<String, Object>) policy.effective().get("external_terms")).get("providers");
        assertEquals(List.of("bioportal", "argoportal", "embl-ebi"),
                effectiveProviders.stream().map(row -> row.get("id")).toList());
    }

    @Test
    void invalidFreshPatchLeavesNeitherPolicyNorGeneratedMetadata(@TempDir Path temp)
            throws Exception {
        ToolContext ctx = ctx(temp, ONTOLOGY_IRI);

        Map<String, Object> result = structured(call(ctx,
                Map.of("patch", Map.of("project_id", ""))));

        assertEquals(false, result.get("written"), result::toString);
        assertEquals("policy_invalid", result.get("error_code"));
        assertEquals(true, result.get("created_from_template"));
        assertFalse(Files.exists(temp.resolve(POLICY_RELATIVE)));
        assertFalse(Files.exists(temp.resolve("ro-crate-metadata.json")));
    }

    @Test
    void freshCratePatchScaffoldSurfacesLicenseWarning(@TempDir Path temp) throws Exception {
        ToolContext ctx = ctx(temp, ONTOLOGY_IRI);

        Map<String, Object> result = structured(call(ctx,
                Map.of("patch", Map.of("interoperability", Map.of(
                        "profile", "https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9",
                        "ro_crate", true,
                        "additional_profiles", List.of(),
                        "root_artifact", "ontology.ttl",
                        "metadata", Map.of("path", "ro-crate-metadata.json",
                                "format", "ro-crate-1.1"),
                        "canonicalization", Map.of("algorithm", "RDFC-1.0",
                                "hash", "SHA-256", "scope", "root-ontology",
                                "timeout_ms", 120000))))));

        assertEquals(true, result.get("written"), result::toString);
        assertEquals(true, result.get("metadata_created"), result::toString);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> crateWarnings =
                (List<Map<String, Object>>) result.get("crate_warnings");
        assertNotNull(crateWarnings, "license-less scaffolded crate must surface crate_warnings");
        assertEquals(1, crateWarnings.size());
        assertEquals("license_missing", crateWarnings.get(0).get("code"));
    }

    @Test
    void invalidFreshCratePatchLeavesNeitherPolicyMetadataNorPreview(@TempDir Path temp)
            throws Exception {
        ToolContext ctx = ctx(temp, ONTOLOGY_IRI);

        Map<String, Object> result = structured(call(ctx,
                Map.of("patch", Map.of("project_id", "",
                        "interoperability", Map.of("ro_crate", true)))));

        assertEquals(false, result.get("written"), result::toString);
        assertEquals("policy_invalid", result.get("error_code"));
        assertFalse(Files.exists(temp.resolve(POLICY_RELATIVE)));
        assertFalse(Files.exists(temp.resolve("ro-crate-metadata.json")));
        assertFalse(Files.exists(temp.resolve("ro-crate-preview.html")));
    }

    @Test
    void generalPatchUpdatesMultipleSectionsAndPreservesUnrelatedContent(@TempDir Path temp)
            throws Exception {
        ToolContext ctx = ctx(temp, ONTOLOGY_IRI);
        Map<String, Object> template = structured(call(ctx, Map.of("scaffold", true)));
        assertEquals(true, template.get("valid"), template::toString);
        Path policyPath = temp.resolve(POLICY_RELATIVE);
        String before = Files.readString(policyPath);
        String mappingsSection = before.substring(before.indexOf("# Canonical SSSOM"));

        Map<String, Object> externalTerms = Map.of("providers", List.of(
                Map.of("id", "bioportal", "profile", "ontoportal", "enabled", true,
                        "origin_alias", "bioportal", "credential_id", "bioportal-key"),
                Map.of("id", "agroportal", "profile", "ontoportal", "enabled", true,
                        "origin_alias", "agroportal", "credential_id", "agroportal-key"),
                Map.of("id", "embl-ebi", "profile", "ols4", "enabled", true,
                        "origin_alias", "embl-ebi")));

        Map<String, Object> auditPatch = new LinkedHashMap<>();
        auditPatch.put("retention_days", 30);
        auditPatch.put("max_files", null);
        Map<String, Object> patch = Map.of(
                "external_terms", externalTerms,
                "network", Map.of("allowed_hosts", List.of("data.bioontology.org")),
                "audit", auditPatch);
        Map<String, Object> result = structured(call(ctx, Map.of("patch", patch)));

        assertEquals(true, result.get("written"), result::toString);
        assertEquals(true, result.get("valid"), result::toString);
        assertEquals("patch", result.get("update_mode"));
        assertEquals(true, result.get("preserved_existing_content"));
        String after = Files.readString(policyPath);
        assertTrue(after.startsWith("# Protégé MCP project policy"), after);
        assertTrue(after.contains("# External-term feature policy"), after);
        assertTrue(after.endsWith(mappingsSection), "everything after external_terms is byte-preserved");
        assertTrue(after.contains("credential_id: \"bioportal-key\""), after);
        assertTrue(after.contains("id: \"agroportal\""), after);
        assertTrue(after.contains("profile: \"ols4\""), after);
        ProjectPolicy policy = ProjectPolicyLoader.load(policyPath, temp.resolve("ontology.ttl"),
                ONTOLOGY_IRI, List.of());
        @SuppressWarnings("unchecked")
        Map<String, Object> network = (Map<String, Object>) policy.effective().get("network");
        assertEquals("deny", network.get("default"), "nested merge must retain omitted fields");
        assertEquals(List.of("data.bioontology.org"), network.get("allowed_hosts"));
        @SuppressWarnings("unchecked")
        Map<String, Object> audit = (Map<String, Object>) policy.effective().get("audit");
        assertEquals(30, audit.get("retention_days"));
        assertEquals(10, audit.get("max_files"), "removed authored field receives schema default");
        assertFalse(after.contains("  max_files: 10"), "null removes the authored nested field");
    }

    @Test
    void invalidGeneralPatchLeavesExistingPolicyUnchanged(@TempDir Path temp)
            throws Exception {
        ToolContext ctx = ctx(temp, ONTOLOGY_IRI);
        structured(call(ctx, Map.of("scaffold", true)));
        Path policyPath = temp.resolve(POLICY_RELATIVE);
        String before = Files.readString(policyPath);

        Map<String, Object> result = structured(call(ctx,
                Map.of("patch", Map.of("project_id", ""))));

        assertEquals(false, result.get("written"), result::toString);
        assertEquals(false, result.get("valid"), result::toString);
        assertEquals("policy_invalid", result.get("error_code"));
        assertEquals(before, Files.readString(policyPath));
    }

    @Test
    void patchRejectsOversizedExistingPolicyWithoutReadingItUnbounded(@TempDir Path temp)
            throws Exception {
        ToolContext ctx = ctx(temp, ONTOLOGY_IRI);
        Path policyPath = temp.resolve(POLICY_RELATIVE);
        Files.createDirectories(policyPath.getParent());
        byte[] oversized = new byte[(int) ProjectPolicyLoader.MAX_POLICY_BYTES + 1];
        java.util.Arrays.fill(oversized, (byte) 'x');
        Files.write(policyPath, oversized);

        CallToolResult result = call(ctx, Map.of("patch", Map.of("project_id", "changed")));

        assertTrue(result.isError(), () -> result.toString());
        assertTrue(String.valueOf(result.content()).contains("too large"),
                () -> String.valueOf(result.content()));
        assertEquals(oversized.length, Files.size(policyPath));
    }

    @Test
    void writePolicyRefusesOverwriteWhenFalse(@TempDir Path temp) throws Exception {
        ToolContext ctx = ctx(temp, ONTOLOGY_IRI);
        String yaml = "plugin_version: '>=0.9.0'\n"
                + "project_id: my-project\n"
                + "root_ontology: https://example.org/project\n"
                + ProjectPolicyFixtures.interoperabilityYaml("ontology.ttl", "ro-crate-1.1")
                + HEADLESS_VALIDATION;
        ProjectPolicyFixtures.materialize(temp.resolve(POLICY_RELATIVE), yaml);
        call(ctx, Map.of("yaml", yaml));

        Map<String, Object> result = structured(call(ctx, Map.of("yaml", yaml, "overwrite", false)));

        assertEquals(false, result.get("written"));
        assertEquals("policy_exists", result.get("error_code"));
    }

    @Test
    void readOnlyModeRefusesTheWrite(@TempDir Path temp) throws Exception {
        ToolContext ctx = ctx(temp, ONTOLOGY_IRI);
        prefs.putBoolean(McpConfig.KEY_READ_ONLY, true);

        CallToolResult result = call(ctx, Map.of("yaml", "plugin_version: '>=0.9.0'\n"));

        assertTrue(result.isError());
        assertFalse(Files.exists(temp.resolve(POLICY_RELATIVE)));
    }

    @Test
    void patchWithoutPathUpdatesTheDiscoveredParentPolicyInsteadOfShadowingIt(@TempDir Path temp)
            throws Exception {
        // The governing policy lives at the project root; the ontology is saved two levels below it.
        structured(call(ctx(temp, ONTOLOGY_IRI), Map.of("scaffold", true)));
        Path rootPolicy = temp.resolve(POLICY_RELATIVE);
        Path nestedDir = Files.createDirectories(temp.resolve("src/ontology"));
        ToolContext nested = ctx(nestedDir, ONTOLOGY_IRI);

        Map<String, Object> result = structured(call(nested,
                Map.of("patch", Map.of("network", Map.of("allowed_hosts", List.of("purl.example.org"))))));

        assertEquals(true, result.get("written"), result::toString);
        assertEquals(rootPolicy.toRealPath().toString(),
                Path.of(String.valueOf(result.get("path"))).toRealPath().toString(),
                "the discovered parent policy is the one patched");
        assertTrue(Files.readString(rootPolicy).contains("purl.example.org"));
        assertFalse(Files.exists(nestedDir.resolve(POLICY_RELATIVE)),
                "no second policy may be scaffolded beside the document (it would shadow the parent)");
        assertFalse(Files.exists(nestedDir.resolve("ro-crate-metadata.json")));
    }

    @Test
    void patchAcceptsWarnSeverityAliasInFailOnAndStructuralOverrides(@TempDir Path temp) throws Exception {
        ToolContext ctx = ctx(temp, ONTOLOGY_IRI);
        structured(call(ctx, Map.of("scaffold", true)));

        Map<String, Object> result = structured(call(ctx, Map.of("patch", Map.of(
                "validation", Map.of(
                        "fail_on", "warn",
                        "structural", Map.of(
                                "severity_overrides", Map.of("near_duplicate_concepts", "warn")))))));

        assertEquals(true, result.get("written"), result::toString);
        assertEquals(true, result.get("valid"), result::toString);
        String yaml = Files.readString(temp.resolve(POLICY_RELATIVE));
        assertTrue(yaml.contains("near_duplicate_concepts: warn")
                || yaml.contains("near_duplicate_concepts: \"warn\""), yaml);
    }

    @Test
    void legacyVersionPoliciesUpgradeAtomicallyWithOnePatchAndStayUntouchedOnFailure(@TempDir Path temp)
            throws Exception {
        for (int legacyVersion : List.of(1, 2, 3)) {
            Path projectDir = Files.createDirectories(temp.resolve("v" + legacyVersion));
            ToolContext ctx = ctx(projectDir, ONTOLOGY_IRI);
            String legacyYaml = "# Legacy policy header comment\n"
                    + "version: " + legacyVersion + "\n"
                    + "project_id: legacy-v" + legacyVersion + "\n"
                    + "root_ontology: " + ONTOLOGY_IRI + "\n"
                    + "# Preserved body comment\n"
                    + ProjectPolicyFixtures.interoperabilityYaml("ontology.ttl", "ro-crate-1.1")
                    + HEADLESS_VALIDATION;
            Path policyPath = projectDir.resolve(POLICY_RELATIVE);
            ProjectPolicyFixtures.materialize(policyPath,
                    legacyYaml.replace("version: " + legacyVersion, "plugin_version: '>=0.9.0'"));
            Files.createDirectories(policyPath.getParent());
            Files.writeString(policyPath, legacyYaml);

            // Failed upgrade (e.g. unsatisfied range) must leave original bytes untouched
            Map<String, Object> badPatch = new LinkedHashMap<>();
            badPatch.put("plugin_version", ">=99.0.0");
            badPatch.put("version", null);
            Map<String, Object> rejected = structured(call(ctx, Map.of("patch", badPatch)));
            assertEquals(false, rejected.get("written"), rejected::toString);
            assertEquals("policy_invalid", rejected.get("error_code"));
            assertEquals(legacyYaml, Files.readString(policyPath),
                    "failed upgrade must leave original legacy file byte-identical");

            // Adding plugin_version without removing version must be rejected with stray-key diagnostic
            Map<String, Object> incomplete = structured(call(ctx,
                    Map.of("patch", Map.of("plugin_version", ">=0.9.0"))));
            assertEquals(false, incomplete.get("written"), incomplete::toString);
            assertTrue(String.valueOf(incomplete.get("errors")).contains("Legacy 'version' key"),
                    () -> "expected stray version diagnostic: " + incomplete);
            assertEquals(legacyYaml, Files.readString(policyPath));

            // Documented single-call atomic upgrade: rename version -> plugin_version and remove version
            Map<String, Object> upgradePatch = new LinkedHashMap<>();
            upgradePatch.put("plugin_version", ">=0.9.0");
            upgradePatch.put("version", null);
            Map<String, Object> upgraded = structured(call(ctx, Map.of("patch", upgradePatch)));
            assertEquals(true, upgraded.get("written"), upgraded::toString);
            assertEquals(true, upgraded.get("valid"), upgraded::toString);
            assertEquals(">=0.9.0", upgraded.get("plugin_version"));
            assertEquals(true, upgraded.get("preserved_existing_content"));

            String after = Files.readString(policyPath);
            assertTrue(after.startsWith("# Legacy policy header comment\nplugin_version: \">=0.9.0\"\n"),
                    after);
            assertTrue(after.contains("# Preserved body comment\n"), after);
            assertFalse(after.contains("\nversion:"), after);

            ProjectPolicy validated = ProjectPolicyLoader.load(policyPath, null);
            assertTrue(validated.valid(), () -> validated.issues().toString());
        }
    }

    @Test
    void rawYamlCrateOptInBootstrapsMetadataOnFreshProject(@TempDir Path temp) throws Exception {
        ToolContext ctx = ctx(temp, ONTOLOGY_IRI);
        String yaml = "plugin_version: '>=0.9.0'\n"
                + "project_id: my-project\n"
                + "root_ontology: https://example.org/project\n"
                + ProjectPolicyFixtures.interoperabilityYaml("ontology.ttl", "ro-crate-1.1")
                + HEADLESS_VALIDATION;
        // No policy, no metadata on disk: raw-yaml must pre-create the default crate.
        Map<String, Object> result = structured(call(ctx, Map.of("yaml", yaml)));
        assertEquals(true, result.get("written"), () -> result.toString());
        assertEquals(true, result.get("valid"), () -> result.toString());
        assertEquals(true, result.get("metadata_created"), () -> result.toString());
        assertTrue(Files.isRegularFile(temp.resolve("ro-crate-metadata.json")),
                "bootstrap must create ro-crate-metadata.json");
        assertTrue(Files.isRegularFile(temp.resolve("ro-crate-preview.html")),
                "bootstrap must create ro-crate-preview.html beside the manifest");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> crateWarnings =
                (List<Map<String, Object>>) result.get("crate_warnings");
        assertNotNull(crateWarnings, "license-less bootstrap must surface crate warnings");
        assertEquals(1, crateWarnings.size());
        assertEquals("license_missing", crateWarnings.get(0).get("code"));
        ProjectPolicy policy = ProjectPolicyLoader.load(temp.resolve(POLICY_RELATIVE), null);
        assertTrue(policy.valid(), () -> "issues: " + policy.issues());
    }

    @Test
    void rawYamlCrateOptInWithEmptyMetadataBlockBootstrapsDefaultMetadata(@TempDir Path temp)
            throws Exception {
        ToolContext ctx = ctx(temp, ONTOLOGY_IRI);
        // Empty metadata block: path/format default independently to
        // ro-crate-metadata.json / ro-crate-1.1, so bootstrap must pre-create it.
        String yaml = "plugin_version: '>=0.9.0'\n"
                + "project_id: my-project\n"
                + "root_ontology: https://example.org/project\n"
                + "interoperability:\n"
                + "  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9\n"
                + "  ro_crate: true\n"
                + "  additional_profiles: []\n"
                + "  root_artifact: ontology.ttl\n"
                + "  metadata: {}\n"
                + "  canonicalization:\n"
                + "    algorithm: RDFC-1.0\n"
                + "    hash: SHA-256\n"
                + "    scope: root-ontology\n"
                + "    timeout_ms: 120000\n"
                + HEADLESS_VALIDATION;
        Map<String, Object> result = structured(call(ctx, Map.of("yaml", yaml)));
        assertEquals(true, result.get("written"), () -> result.toString());
        assertEquals(true, result.get("valid"), () -> result.toString());
        assertEquals(true, result.get("metadata_created"), () -> result.toString());
        assertTrue(Files.isRegularFile(temp.resolve("ro-crate-metadata.json")),
                "omitted-metadata opt-in must bootstrap the default manifest");
        ProjectPolicy policy = ProjectPolicyLoader.load(temp.resolve(POLICY_RELATIVE), null);
        assertTrue(policy.valid(), () -> "issues: " + policy.issues());
    }

    @Test
    void rawYamlCrateOptInWithInvalidCandidateRollsBackMetadata(@TempDir Path temp) throws Exception {
        ToolContext ctx = ctx(temp, ONTOLOGY_IRI);
        // Root artifact points at a file that does not exist: strict validation must
        // fail after the bootstrap pre-create, and the metadata must roll back.
        String yaml = "plugin_version: '>=0.9.0'\n"
                + "project_id: my-project\n"
                + "root_ontology: https://example.org/project\n"
                + ProjectPolicyFixtures.interoperabilityYaml("missing.ttl", "ro-crate-1.1")
                + HEADLESS_VALIDATION;
        CallToolResult result = call(ctx, Map.of("yaml", yaml));
        assertFalse(Files.exists(temp.resolve(POLICY_RELATIVE)),
                "invalid candidate must not write a policy");
        assertFalse(Files.exists(temp.resolve("ro-crate-metadata.json")),
                "invalid candidate must roll back bootstrapped metadata");
    }

    @Test
    void rawYamlCustomMetadataPathDoesNotBootstrapDefaultFile(@TempDir Path temp) throws Exception {
        ToolContext ctx = ctx(temp, ONTOLOGY_IRI);
        // ro-crate-1.0 at its own default filename (.jsonld) IS bootable now: the
        // pre-create honors the requested format, and strict validation passes.
        String yaml = "plugin_version: '>=0.9.0'\n"
                + "project_id: my-project\n"
                + "root_ontology: https://example.org/project\n"
                + ProjectPolicyFixtures.interoperabilityYaml("ontology.ttl", "ro-crate-1.0")
                + HEADLESS_VALIDATION;
        Map<String, Object> result = structured(call(ctx, Map.of("yaml", yaml)));
        assertEquals(true, result.get("written"), () -> result.toString());
        assertEquals(true, result.get("metadata_created"), () -> result.toString());
        assertTrue(Files.isRegularFile(temp.resolve("ro-crate-metadata.jsonld")),
                "1.0 opt-in must bootstrap its own .jsonld default");
        assertFalse(Files.exists(temp.resolve("ro-crate-metadata.json")),
                "1.0 opt-in must not receive 1.1 default-format bytes");
    }

    @Test
    void patchEnablingCrateOnExistingPolicyBootstrapsMissingManifest(@TempDir Path temp)
            throws Exception {
        ToolContext ctx = ctx(temp, ONTOLOGY_IRI);
        String base = "plugin_version: '>=0.9.0'\n"
                + "project_id: my-project\n"
                + "root_ontology: https://example.org/project\n"
                + ProjectPolicyFixtures.interoperabilityYaml("ontology.ttl", "ro-crate-1.1")
                        .replace("ro_crate: true", "ro_crate: false")
                + HEADLESS_VALIDATION;
        // Write directly: materialize() would create the manifest, defeating this test.
        Path policyPath = temp.resolve(POLICY_RELATIVE);
        Files.createDirectories(policyPath.getParent());
        Files.writeString(policyPath, base);
        assertFalse(Files.exists(temp.resolve("ro-crate-metadata.json")),
                "precondition: no manifest on disk");
        Map<String, Object> patch = Map.of("interoperability",
                Map.of("ro_crate", true));
        Map<String, Object> result = structured(call(ctx, Map.of("patch", patch)));
        assertEquals(true, result.get("written"), () -> result.toString());
        assertEquals(true, result.get("valid"), () -> result.toString());
        assertEquals(true, result.get("metadata_created"), () -> result.toString());
        assertTrue(Files.isRegularFile(temp.resolve("ro-crate-metadata.json")),
                "patch enabling ro_crate must pre-create the default 1.1 manifest");
        ProjectPolicy policy = ProjectPolicyLoader.load(policyPath, null);
        assertTrue(policy.valid(), () -> "issues: " + policy.issues());
    }

    @Test
    void patchEnablingCrateWithInvalidCandidateRollsBackBootstrappedManifest(@TempDir Path temp)
            throws Exception {
        ToolContext ctx = ctx(temp, ONTOLOGY_IRI);
        String base = "plugin_version: '>=0.9.0'\n"
                + "project_id: my-project\n"
                + "root_ontology: https://example.org/project\n"
                + ProjectPolicyFixtures.interoperabilityYaml("ontology.ttl", "ro-crate-1.1")
                        .replace("ro_crate: true", "ro_crate: false")
                + HEADLESS_VALIDATION;
        Path policyPath = temp.resolve(POLICY_RELATIVE);
        Files.createDirectories(policyPath.getParent());
        Files.writeString(policyPath, base);
        // Patch both enables ro_crate and invalidates the candidate: the bootstrapped
        // manifest must roll back and the existing policy must stay byte-identical.
        Map<String, Object> patch = Map.of("interoperability",
                Map.of("ro_crate", true), "project_id", "");
        Map<String, Object> result = structured(call(ctx, Map.of("patch", patch)));
        assertEquals(false, result.get("written"), () -> result.toString());
        assertEquals("policy_invalid", result.get("error_code"));
        assertFalse(Files.exists(temp.resolve("ro-crate-metadata.json")),
                "invalid patch candidate must roll back the bootstrapped manifest");
        assertEquals(base, Files.readString(policyPath),
                "existing policy must be unchanged");
    }

    @Test
    void rawYamlCrateOptInBootstraps12And13DefaultPaths(@TempDir Path temp) throws Exception {
        for (String format : List.of("ro-crate-1.2", "ro-crate-1.3")) {
            Path projectDir = Files.createDirectories(temp.resolve(format));
            ToolContext ctx = ctx(projectDir, ONTOLOGY_IRI);
            String yaml = "plugin_version: '>=0.9.0'\n"
                    + "project_id: my-project\n"
                    + "root_ontology: https://example.org/project\n"
                    + ProjectPolicyFixtures.interoperabilityYaml("ontology.ttl", format)
                    + HEADLESS_VALIDATION;
            Map<String, Object> result = structured(call(ctx, Map.of("yaml", yaml)));
            assertEquals(true, result.get("written"), () -> format + ": " + result);
            assertEquals(true, result.get("valid"), () -> format + ": " + result);
            assertEquals(true, result.get("metadata_created"), () -> format + ": " + result);
            String manifest = Files.readString(projectDir.resolve("ro-crate-metadata.json"));
            assertTrue(manifest.contains("\"" + format.replace("ro-crate-", "https://w3id.org/ro/crate/")
                    + "/context\""), format + " manifest must use the requested version context");
        }
    }

    @Test
    void rawYamlCustomMetadataPathStillRefused(@TempDir Path temp) throws Exception {
        ToolContext ctx = ctx(temp, ONTOLOGY_IRI);
        String yaml = "plugin_version: '>=0.9.0'\n"
                + "project_id: my-project\n"
                + "root_ontology: https://example.org/project\n"
                + "interoperability:\n"
                + "  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9\n"
                + "  ro_crate: true\n"
                + "  additional_profiles: []\n"
                + "  root_artifact: ontology.ttl\n"
                + "  metadata:\n"
                + "    path: custom/crate.json\n"
                + "    format: ro-crate-1.2\n"
                + HEADLESS_VALIDATION;
        CallToolResult result = call(ctx, Map.of("yaml", yaml));
        assertFalse(Files.exists(temp.resolve("custom/crate.json")),
                "custom metadata path must not be pre-created by bootstrap");
        assertFalse(Files.exists(temp.resolve("ro-crate-metadata.json")),
                "custom path must not receive default-format bytes");
        assertFalse(Files.exists(temp.resolve(POLICY_RELATIVE)),
                "strict validation must reject the missing custom manifest");
    }

    @Test
    void rawYamlCrateOptInNeverOverwritesExistingManifest(@TempDir Path temp) throws Exception {
        ToolContext ctx = ctx(temp, ONTOLOGY_IRI);
        String yaml = "plugin_version: '>=0.9.0'\n"
                + "project_id: my-project\n"
                + "root_ontology: https://example.org/project\n"
                + ProjectPolicyFixtures.interoperabilityYaml("ontology.ttl", "ro-crate-1.1")
                + HEADLESS_VALIDATION;
        Path manifest = temp.resolve("ro-crate-metadata.json");
        // A valid pre-existing manifest: the bootstrap must leave it alone, and the
        // write must report metadata_created=false.
        String preExisting = "{\"@context\": \"https://w3id.org/ro/crate/1.1/context\", \"@graph\": ["
                + "{\"@id\": \"ro-crate-metadata.json\", \"@type\": \"CreativeWork\", \"about\": {\"@id\": \"./\"}, \"conformsTo\": {\"@id\": \"https://w3id.org/ro/crate/1.1\"}},"
                + "{\"@id\": \"./\", \"@type\": \"Dataset\", \"name\": \"my-project ontology project\", \"description\": \"Pre-existing.\", \"datePublished\": \"2026-12-23\", \"identifier\": \"my-project\", \"conformsTo\": {\"@id\": \"https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9\"}, \"mainEntity\": {\"@id\": \"ontology.ttl\"}, \"hasPart\": {\"@id\": \"ontology.ttl\"}},"
                + "{\"@id\": \"https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9\", \"@type\": \"CreativeWork\", \"name\": \"Protégé MCP ontology project profile\"},"
                + "{\"@id\": \"ontology.ttl\", \"@type\": \"File\", \"encodingFormat\": \"text/turtle\", \"about\": {\"@id\": \"https://example.org/project\"}},"
                + "{\"@id\": \"https://example.org/project\", \"@type\": \"Dataset\", \"conformsTo\": {\"@id\": \"https://www.w3.org/TR/owl2-overview/\"}}]}\n";
        Files.writeString(manifest, preExisting);
        Map<String, Object> result = structured(call(ctx, Map.of("yaml", yaml)));
        assertEquals(true, result.get("written"), () -> result.toString());
        assertEquals(true, result.get("valid"), () -> result.toString());
        assertEquals(false, result.get("metadata_created"),
                "a pre-existing manifest must never be overwritten");
        assertEquals(preExisting, Files.readString(manifest),
                "pre-existing manifest bytes must be preserved verbatim");
        assertFalse(Files.exists(temp.resolve("ro-crate-preview.html")),
                "a pre-existing manifest must not receive a fabricated preview file");
        assertEquals(null, result.get("crate_warnings"),
                "pre-existing manifest must not emit scaffold crate_warnings");
    }

    @Test
    void freshCratePatchHonorsProjectIdFormatAndPolicyLicense(@TempDir Path temp) throws Exception {
        ToolContext ctx = ctx(temp, ONTOLOGY_IRI);

        Map<String, Object> result = structured(call(ctx,
                Map.of("patch", Map.of(
                        "project_id", "patched-custom-id",
                        "interoperability", Map.of(
                                "profile", "https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9",
                                "ro_crate", true,
                                "additional_profiles", List.of(),
                                "root_artifact", "ontology.ttl",
                                "metadata", Map.of(
                                        "path", "ro-crate-metadata.json",
                                        "format", "ro-crate-1.2",
                                        "license", "https://www.apache.org/licenses/LICENSE-2.0"),
                                "canonicalization", Map.of("algorithm", "RDFC-1.0",
                                        "hash", "SHA-256", "scope", "root-ontology",
                                        "timeout_ms", 120000))))));

        assertEquals(true, result.get("written"), result::toString);
        assertEquals(true, result.get("valid"), result::toString);
        assertEquals(true, result.get("metadata_created"), result::toString);
        assertEquals(null, result.get("crate_warnings"),
                "policy-supplied license must suppress license_missing crate_warnings");
        String manifest = Files.readString(temp.resolve("ro-crate-metadata.json"));
        assertTrue(manifest.contains("https://w3id.org/ro/crate/1.2/context"), manifest);
        assertTrue(manifest.contains("\"value\" : \"patched-custom-id\""), manifest);
        assertTrue(manifest.contains("https://www.apache.org/licenses/LICENSE-2.0"), manifest);
    }

    private static ToolContext ctx(Path temp, String ontologyIri) throws Exception {
        OWLOntologyManager manager = OWLManager.createOWLOntologyManager();
        OWLOntology ontology = manager.createOntology(IRI.create(ontologyIri));
        manager.setOntologyFormat(ontology, new TurtleDocumentFormat());
        Path document = temp.resolve("ontology.ttl");
        manager.setOntologyDocumentIRI(ontology, IRI.create(document.toUri()));
        OWLDataFactory df = manager.getOWLDataFactory();
        manager.addAxiom(ontology, df.getOWLDeclarationAxiom(
                df.getOWLClass(IRI.create(ontologyIri + "#Thing"))));
        manager.saveOntology(ontology, new TurtleDocumentFormat(), IRI.create(document.toUri()));
        return new ToolContext(HeadlessAccess.over(FakeModelManager.over(ontology)),
                new McpServerController(new OntologyAccess(null)));
    }

    private static CallToolResult call(ToolContext ctx, Map<String, Object> args) {
        return call(ctx, "write_project_policy", args);
    }

    private static CallToolResult call(ToolContext ctx, String tool, Map<String, Object> args) {
        ToolRegistry registry = new ToolRegistry();
        ProjectPolicyTools.register(registry, ctx);
        for (SyncToolSpecification spec : registry.build()) {
            if (spec.tool().name().equals(tool)) {
                return spec.callHandler().apply(ToolTestExchange.localAdmin(),
                        new CallToolRequest(tool, args));
            }
        }
        throw new AssertionError("no tool named " + tool);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> structured(CallToolResult result) {
        assertFalse(result.isError(), () -> "Tool call failed: " + result);
        assertNotNull(result.structuredContent());
        return (Map<String, Object>) result.structuredContent();
    }
}
