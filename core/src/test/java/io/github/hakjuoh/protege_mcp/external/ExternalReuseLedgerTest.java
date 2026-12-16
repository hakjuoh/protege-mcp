package io.github.hakjuoh.protege_mcp.external;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicyLoader;

class ExternalReuseLedgerTest {

    private static final String SHA =
            "sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    @TempDir
    Path temp;

    @Test
    void recordsAndVerifiesEnabledProviderAndOntologyDeterministically() throws Exception {
        Path policyPath = writeProviderPolicy(true, "[uberon]", "");
        ProjectPolicy policy = ProjectPolicyLoader.load(policyPath, null, null, null, true);
        assertTrue(policy.valid(), policy.issues()::toString);

        ExternalReuseLedger.recordAcceptance(policy, new ExternalReuseLedger.Entry(
                "http://purl.obolibrary.org/obo/UBERON_0000955",
                "ols", "UBERON", SHA, policy.digest(), SHA, "2026-12-08T00:00:00Z"));

        ExternalReuseLedger.Verification ok = ExternalReuseLedger.verify(policy);
        assertTrue(ok.valid(), ok::toString);
        assertEquals(Set.of("http://purl.obolibrary.org/obo/UBERON_0000955"), ok.verifiedIris());
    }

    @Test
    void rejectsDisallowedOntologySymlinkAndCorruptLedgerFailClosed() throws Exception {
        Path policyPath = writeProviderPolicy(true, "[chebi]", "");
        ProjectPolicy policy = ProjectPolicyLoader.load(policyPath, null, null, null, true);

        ExternalReuseLedger.recordAcceptance(policy, new ExternalReuseLedger.Entry(
                "http://purl.obolibrary.org/obo/UBERON_0000955",
                "ols", "uberon", SHA, null, null, null));

        ExternalReuseLedger.Verification badOnt = ExternalReuseLedger.verify(policy);
        assertFalse(badOnt.valid());
        assertTrue(badOnt.verifiedIris().isEmpty());
        Map<String, Object> row = ExternalReuseLedger.ledgerFailureRow(badOnt, 10, false);
        assertEquals("external_reuse_ledger", row.get("id"));
        assertEquals("error", row.get("severity"));

        // Corrupt JSON fails closed.
        Path ledger = temp.resolve(".protege-mcp/external-reuse.json");
        Files.writeString(ledger, "{not-json");
        ExternalReuseLedger.Verification corrupt = ExternalReuseLedger.verify(policy);
        assertFalse(corrupt.valid());

        // Symlink ledger fails closed.
        Files.delete(ledger);
        Path outside = Files.writeString(temp.resolve("outside.json"),
                "{\"schema_version\":1,\"entries\":[]}");
        try {
            Files.createSymbolicLink(ledger, outside);
        } catch (UnsupportedOperationException | IOException unavailable) {
            Assumptions.assumeTrue(false, "symlinks unavailable");
        }
        ExternalReuseLedger.Verification symlinked = ExternalReuseLedger.verify(policy);
        assertFalse(symlinked.valid());
    }

    @Test
    void policyRejectsEscapingOrCollidingReceiptsAndCandidatesPaths() throws Exception {
        Path escaped = temp.resolve("escaped/project.yaml");
        Files.createDirectories(escaped.getParent());
        writeMinimalAssets(escaped.getParent());
        Files.writeString(escaped, policyText(true, "[uberon]",
                "  receipts_path: ../escape.json\n"));
        ProjectPolicy escapedPolicy = ProjectPolicyLoader.load(escaped, null, null, null, true);
        assertFalse(escapedPolicy.valid());
        assertTrue(escapedPolicy.issues().stream()
                        .anyMatch(issue -> "schema_invalid".equals(issue.code())),
                escapedPolicy.issues()::toString);

        Path collision = temp.resolve("collision/project.yaml");
        Files.createDirectories(collision.getParent());
        writeMinimalAssets(collision.getParent());
        Files.writeString(collision, policyText(true, "[uberon]",
                "  receipts_path: .protege-mcp/shared.tsv\n")
                + "mappings:\n"
                + "  path: .protege-mcp/shared.tsv\n"
                + "  candidates_path: .protege-mcp/shared.tsv\n");
        ProjectPolicy colliding = ProjectPolicyLoader.load(collision, null, null, null, true);
        assertFalse(colliding.valid());
        assertTrue(colliding.issues().stream()
                        .anyMatch(issue -> "mapping_candidates_path_collision".equals(issue.code())),
                colliding.issues()::toString);
        assertTrue(colliding.issues().stream()
                        .anyMatch(issue -> "external_reuse_path_collision".equals(issue.code())),
                colliding.issues()::toString);
    }

    private Path writeProviderPolicy(boolean enabled, String ontologies, String extExtra)
            throws IOException {
        writeMinimalAssets(temp);
        Path policyPath = temp.resolve("project.yaml");
        Files.writeString(policyPath, policyText(enabled, ontologies, extExtra));
        return policyPath;
    }

    private static void writeMinimalAssets(Path dir) throws IOException {
        Files.writeString(dir.resolve("root.ttl"),
                "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                        + "<https://example.org/root> a owl:Ontology .\n");
        Files.writeString(dir.resolve("ro-crate-metadata.json"),
                "{\"@context\":\"https://w3id.org/ro/crate/1.1/context\",\"@graph\":["
                        + "{\"@id\":\"ro-crate-metadata.json\",\"@type\":\"CreativeWork\","
                        + "\"about\":{\"@id\":\"./\"},"
                        + "\"conformsTo\":{\"@id\":\"https://w3id.org/ro/crate/1.1\"}},"
                        + "{\"@id\":\"./\",\"@type\":\"Dataset\","
                        + "\"name\":\"Ledger test\",\"description\":\"Ledger test\","
                        + "\"datePublished\":\"2026-07-19\",\"license\":\"https://opensource.org/licenses/MIT\","
                        + "\"identifier\":\"ledger-test\","
                        + "\"conformsTo\":[{\"@id\":\"https://hakjuoh.github.io/protege-mcp/profiles/project-v1/\"}],"
                        + "\"mainEntity\":{\"@id\":\"root.ttl\"},\"hasPart\":{\"@id\":\"root.ttl\"}},"
                        + "{\"@id\":\"https://hakjuoh.github.io/protege-mcp/profiles/project-v1/\","
                        + "\"@type\":\"CreativeWork\",\"name\":\"Project profile\"},"
                        + "{\"@id\":\"root.ttl\",\"@type\":\"File\",\"encodingFormat\":\"text/turtle\","
                        + "\"about\":{\"@id\":\"https://example.org/root\"}},"
                        + "{\"@id\":\"https://example.org/root\",\"@type\":\"Dataset\","
                        + "\"conformsTo\":{\"@id\":\"https://www.w3.org/TR/owl2-overview/\"}}]}");
    }

    private static String policyText(boolean enabled, String ontologies, String extExtra) {
        return "plugin_version: '>=0.9.0'\n"
                + "project_id: ledger-test\n"
                + "root_ontology: https://example.org/root\n"
                + "project_root: .\n"
                + "interoperability:\n"
                + "  profile: https://hakjuoh.github.io/protege-mcp/profiles/project-v1/\n"
                + "  additional_profiles: []\n"
                + "  root_artifact: root.ttl\n"
                + "  metadata:\n"
                + "    path: ro-crate-metadata.json\n"
                + "    format: ro-crate-1.1\n"
                + "  canonicalization:\n"
                + "    algorithm: RDFC-1.0\n"
                + "    hash: SHA-256\n"
                + "    scope: root-ontology\n"
                + "    timeout_ms: 120000\n"
                + "external_terms:\n"
                + extExtra
                + "  providers:\n"
                + "    - id: ols\n"
                + "      profile: ols4\n"
                + "      enabled: " + enabled + "\n"
                + "      origin_alias: ebi\n"
                + "      ontologies: " + ontologies + "\n"
                + "reasoning:\n"
                + "  reasoner: Structural Reasoner\n"
                + "validation:\n"
                + "  required_stages: [structural]\n"
                + "  fail_on: error\n";
    }
}
