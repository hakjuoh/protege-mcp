package io.github.hakjuoh.protege_mcp.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticweb.owlapi.apibinding.OWLManager;
import org.semanticweb.owlapi.formats.TurtleDocumentFormat;
import org.semanticweb.owlapi.model.IRI;
import org.semanticweb.owlapi.model.OWLAnnotation;

import io.github.hakjuoh.protege_mcp.core.release.ArtifactStore;
import io.github.hakjuoh.protege_mcp.reasoner.RuleValidationService;

class MainTest {

    @TempDir
    Path temp;

    @Test
    void versionAndUsageExitCodesAreStable() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        assertEquals(0, Main.run(new String[] {"--version"}, new PrintStream(out), new PrintStream(err)));
        assertEquals("protege-mcp-cli 0.9.0-dev", out.toString().trim());

        assertEquals(2, Main.run(new String[] {"unknown"}, new PrintStream(out), new PrintStream(err)));
        assertTrue(err.toString().contains("Usage:"));
    }

    @Test
    void workflowsGuideOnlyReferencesSupportedCliSubcommands() throws Exception {
        Path workflows = Files.isRegularFile(Path.of("docs", "workflows.md"))
                ? Path.of("docs", "workflows.md")
                : Path.of("..", "docs", "workflows.md");
        assertTrue(Files.isRegularFile(workflows), () -> "missing " + workflows.toAbsolutePath());
        String content = Files.readString(workflows, StandardCharsets.UTF_8);
        assertFalse(content.contains("protege-mcp-cli qc"),
                "docs/workflows.md must not prescribe the nonexistent qc subcommand");
        Set<String> supported = Set.of("validate-policy", "validate", "release",
                "diff", "crate", "template", "serve", "--version", "--help");
        var matcher = java.util.regex.Pattern.compile("protege-mcp-cli\\s+([a-z0-9-]+)")
                .matcher(content);
        int matches = 0;
        while (matcher.find()) {
            matches++;
            String subcommand = matcher.group(1);
            assertTrue(supported.contains(subcommand),
                    () -> "unsupported CLI subcommand in docs/workflows.md: " + subcommand);
        }
        assertTrue(matches >= 1, "expected at least one CLI invocation in docs/workflows.md");
    }

    @Test
    void helpPrintsUsageOnStdoutAndExitsZero() {
        for (String alias : new String[] {"--help", "-h", "help"}) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ByteArrayOutputStream err = new ByteArrayOutputStream();
            assertEquals(0, Main.run(new String[] {alias}, new PrintStream(out), new PrintStream(err)),
                    () -> alias + " is an explicit help request and must exit 0");
            assertTrue(out.toString().contains("Usage:"),
                    () -> alias + " prints the usage text on STDOUT");
            assertEquals("", err.toString(), () -> alias + " must leave stderr empty");
        }

        // Subcommand --help / -h prints usage on stdout and exits 0.
        for (String cmd : new String[] {"serve", "validate", "validate-policy", "diff", "release", "crate", "template"}) {
            ByteArrayOutputStream subOut = new ByteArrayOutputStream();
            ByteArrayOutputStream subErr = new ByteArrayOutputStream();
            assertEquals(0, Main.run(new String[] {cmd, "--help"},
                    new PrintStream(subOut), new PrintStream(subErr)),
                    () -> cmd + " --help must exit 0");
            assertTrue(subOut.toString().contains("Usage:"),
                    () -> cmd + " --help prints usage on stdout");
            assertEquals("", subErr.toString(), () -> cmd + " --help leaves stderr empty");
        }

        // With an extra argument it is no longer an exact help request: it falls through to the
        // usage-on-stderr configuration error, like any other malformed invocation.
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        assertEquals(2, Main.run(new String[] {"--help", "extra"},
                new PrintStream(out), new PrintStream(err)));
        assertTrue(err.toString().contains("Usage:"), "usage goes to stderr for the malformed form");
    }

    @Test
    void markdownPolicyLoadedMatchesTheJsonHonestyRefinement() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        Path missing = temp.resolve("missing-md.yaml");
        assertEquals(2, Main.run(new String[] {"validate", "--project", missing.toString(),
                "--format", "markdown"}, new PrintStream(out), new PrintStream(err)));
        assertTrue(out.toString(StandardCharsets.UTF_8).contains("Policy loaded: false"),
                "a never-evaluated policy must not read as loaded in the markdown report either");
    }

    @Test
    void validatesPolicyAndDiffsOntologyDocumentsWithoutProtege() throws Exception {
        Path policy = temp.resolve("project.yaml");
        Files.writeString(policy, """
                plugin_version: '>=0.9.0'
                project_id: cli-test
                root_ontology: https://example.org/root
                interoperability:
                  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9
                  root_artifact: ontology.ttl
                  metadata: {path: ro-crate-metadata.json, format: ro-crate-1.3}
                  canonicalization: {algorithm: RDFC-1.0, hash: SHA-256, scope: root-ontology}
                validation:
                  required_stages: [profile, governance, structural]
                """, StandardCharsets.UTF_8);
        materializeRoCrate(policy, "cli-test");
        ByteArrayOutputStream policyOut = new ByteArrayOutputStream();
        assertEquals(0, Main.run(new String[] {"validate-policy", "--project", policy.toString()},
                new PrintStream(policyOut), new PrintStream(new ByteArrayOutputStream())));
        assertTrue(policyOut.toString().contains("\"valid\" : true"));
        assertTrue(policyOut.toString().contains("\"plugin_version\" : \">=0.9.0\""));
        assertFalse(policyOut.toString().contains("\"migration\""));

        Path left = temp.resolve("left.ofn");
        Path right = temp.resolve("right.ofn");
        Files.writeString(left, "Ontology(<https://example.org/o> Declaration(Class(<https://example.org/A>)))");
        Files.writeString(right, "Ontology(<https://example.org/o> Declaration(Class(<https://example.org/B>)))");
        ByteArrayOutputStream diffOut = new ByteArrayOutputStream();
        assertEquals(0, Main.run(new String[] {"diff", "--left", left.toString(), "--right", right.toString()},
                new PrintStream(diffOut), new PrintStream(new ByteArrayOutputStream())));
        assertTrue(diffOut.toString().contains("\"entities\""));
    }

    @Test
    void validatePolicyReportsTheVersionRangeWithoutMigrationRecommendation() throws Exception {
        Path policy = temp.resolve("project-v2.yaml");
        Files.writeString(policy, """
                plugin_version: '>=0.9.0'
                project_id: cli-v2
                root_ontology: https://example.org/root
                interoperability:
                  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9
                  root_artifact: ontology.ttl
                  metadata: {path: ro-crate-metadata.json, format: ro-crate-1.3}
                  canonicalization: {algorithm: RDFC-1.0, hash: SHA-256, scope: root-ontology}
                validation:
                  required_stages: [profile, governance, structural]
                """, StandardCharsets.UTF_8);
        materializeRoCrate(policy, "cli-v2");
        ByteArrayOutputStream out = new ByteArrayOutputStream();

        assertEquals(0, Main.run(new String[] {"validate-policy", "--project", policy.toString()},
                new PrintStream(out), new PrintStream(new ByteArrayOutputStream())));

        String json = out.toString(StandardCharsets.UTF_8);
        assertTrue(json.contains("\"plugin_version\" : \">=0.9.0\""), json);
        assertFalse(json.contains("\"migration\""), json);
    }

    @Test
    void validatePolicyJsonDocumentEndsWithATrailingNewline() throws Exception {
        // The shared mapper disables AUTO_CLOSE_TARGET, so JSON.writeValue must not close the output
        // stream: the out.println() that terminates the JSON document with a newline runs after it
        // and must actually land in the stream.
        Path policy = temp.resolve("project.yaml");
        Files.writeString(policy, """
                plugin_version: '>=0.9.0'
                project_id: cli-newline
                root_ontology: https://example.org/root
                interoperability:
                  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9
                  root_artifact: ontology.ttl
                  metadata: {path: ro-crate-metadata.json, format: ro-crate-1.3}
                  canonicalization: {algorithm: RDFC-1.0, hash: SHA-256, scope: root-ontology}
                validation:
                  required_stages: [profile, governance, structural]
                """, StandardCharsets.UTF_8);
        materializeRoCrate(policy, "cli-newline");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertEquals(0, Main.run(new String[] {"validate-policy", "--project", policy.toString()},
                new PrintStream(out), new PrintStream(new ByteArrayOutputStream())));
        String json = out.toString(StandardCharsets.UTF_8);
        assertTrue(json.endsWith("}\n"),
                "the JSON document must terminate with its closing brace and a trailing newline");
    }

    @Test
    void validatePolicyAcceptsAndReportsFixedCiRestrictions() throws Exception {
        Path policy = temp.resolve("restricted-policy.yaml");
        Files.writeString(policy, """
                plugin_version: '>=0.9.0'
                project_id: cli-policy-restrictions
                root_ontology: https://example.org/root
                interoperability:
                  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9
                  root_artifact: ontology.ttl
                  metadata: {path: ro-crate-metadata.json, format: ro-crate-1.3}
                  canonicalization: {algorithm: RDFC-1.0, hash: SHA-256, scope: root-ontology}
                filesystem:
                  allow_external_paths: true
                validation:
                  required_stages: [profile]
                """, StandardCharsets.UTF_8);
        materializeRoCrate(policy, "cli-policy-restrictions");
        ByteArrayOutputStream out = new ByteArrayOutputStream();

        assertEquals(1, Main.run(new String[] {"validate-policy", "--project",
                policy.toString(), "--no-network", "--no-external"}, new PrintStream(out),
                new PrintStream(new ByteArrayOutputStream())));

        String result = out.toString(StandardCharsets.UTF_8);
        assertTrue(result.contains("\"no_external_paths\" : true"), result);
        assertTrue(result.contains("\"no_network\""), result);
        assertTrue(result.contains("external_paths_forbidden"), result);
    }

    @Test
    void unparsableDocumentsReturnABoundedActionableError() throws Exception {
        Path bad = temp.resolve("not-an-ontology.txt");
        Files.writeString(bad, "this is not OWL");
        ByteArrayOutputStream err = new ByteArrayOutputStream();

        assertEquals(3, Main.run(new String[] {"diff", "--left", bad.toString(),
                "--right", bad.toString()}, new PrintStream(new ByteArrayOutputStream()),
                new PrintStream(err)));

        String message = err.toString(StandardCharsets.UTF_8);
        assertTrue(message.contains("none of") && message.contains("registered parsers"), message);
        assertFalse(message.contains("Detailed logs:"), message);
        assertTrue(message.length() < 2_000, "parser errors must stay bounded, got " + message.length());
    }

    @Test
    void diffToleratesUnresolvableImportsAndReportsThem() throws Exception {
        // The import IRI names a file that is never created, so it cannot resolve -- deterministically
        // and without any network access. The asserted-only diff must survive it, not exit 3.
        String missingIri = temp.resolve("missing-import.ofn").toUri().toString();
        Path left = temp.resolve("left-import.ofn");
        Path right = temp.resolve("right-import.ofn");
        Files.writeString(left, "Ontology(<https://example.org/o>\n"
                + "Import(<" + missingIri + ">)\n"
                + "Declaration(Class(<https://example.org/A>))\n)\n", StandardCharsets.UTF_8);
        Files.writeString(right,
                "Ontology(<https://example.org/o> Declaration(Class(<https://example.org/A>)))",
                StandardCharsets.UTF_8);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        assertEquals(0,
                Main.run(new String[] {"diff", "--left", left.toString(), "--right", right.toString()},
                        new PrintStream(out), new PrintStream(err)),
                () -> "diff must not abort on an unresolvable import: " + err);
        String json = out.toString();
        assertTrue(json.contains("\"left_unresolved_imports\""),
                "the truncated left side is reported under a dedicated key");
        assertTrue(json.contains(missingIri), "the unresolved import IRI is named in the output");
        assertTrue(json.contains("\"right_unresolved_imports\" : [ ]"),
                "the fully resolved right side reports an empty list");
    }

    @Test
    void includeImportsNeverFollowsFileOrJarImportsOutsideTheOperandFolder() throws Exception {
        Path inside = Files.createDirectories(temp.resolve("in"));
        Path outsideDir = Files.createDirectories(temp.resolve("outside"));
        Path secret = outsideDir.resolve("secret.ofn");
        Files.writeString(secret,
                "Ontology(<https://example.org/secret> Declaration(Class(<https://example.org/secret#TopSecretClass>)))",
                StandardCharsets.UTF_8);
        Path sibling = inside.resolve("sibling.ofn");
        Files.writeString(sibling,
                "Ontology(<https://example.org/sibling> Declaration(Class(<https://example.org/sibling#Neighbour>)))",
                StandardCharsets.UTF_8);
        Path left = inside.resolve("left.ofn");
        Path right = inside.resolve("right.ofn");
        Files.writeString(left, "Ontology(<https://example.org/o> Declaration(Class(<https://example.org/A>)))",
                StandardCharsets.UTF_8);
        // The right side imports: a file OUTSIDE the operand folder, a jar:http: URL (the JVM would issue the
        // request itself), and a sibling file inside the folder (legitimate and still followed).
        Files.writeString(right, "Ontology(<https://example.org/o>\n"
                + "Import(<" + secret.toUri() + ">)\n"
                + "Import(<jar:http://127.0.0.1:1/probe.jar!/a.ttl>)\n"
                + "Import(<" + sibling.toUri() + ">)\n"
                + "Declaration(Class(<https://example.org/A>)))\n", StandardCharsets.UTF_8);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code = Main.run(new String[] {"diff", "--left", left.toString(), "--right", right.toString(),
                "--include-imports"}, new PrintStream(out), new PrintStream(err));

        String json = out.toString();
        assertEquals(0, code, () -> "diff must not abort: " + err);
        assertFalse(json.contains("TopSecretClass"),
                "a file: import outside the operand folder must not leak its axioms into the diff: " + json);
        assertTrue(json.contains("Neighbour"), "a sibling file inside the operand folder is still followed");
        assertTrue(json.contains(secret.toUri().toString()),
                "the blocked outside import is reported as unresolved");
        assertTrue(json.contains("jar:http://127.0.0.1:1/probe.jar"),
                "the blocked jar: import is reported as unresolved");
    }

    @Test
    void manchesterDocumentsWithImportsDiffWithoutFetchingThem() throws Exception {
        // OWLAPI's Manchester frame parser dereferences each imported ontology without a null guard,
        // so a blocked import must still RESOLVE (to an empty local placeholder) rather than merely
        // fail under silent missing-import handling -- otherwise every .omn document with an Import:
        // line aborts the whole diff with exit 3. The import target exists and is never read.
        Path imported = temp.resolve("vocab.ofn");
        Files.writeString(imported,
                "Ontology(<https://example.org/vocab> Declaration(Class(<https://example.org/V>)))",
                StandardCharsets.UTF_8);
        String importedIri = imported.toUri().toString();
        Path left = temp.resolve("left.omn");
        Path right = temp.resolve("right.omn");
        Files.writeString(left, "Ontology: <https://example.org/o>\n"
                + "Import: <" + importedIri + ">\n"
                + "Class: <https://example.org/A>\n", StandardCharsets.UTF_8);
        Files.writeString(right, "Ontology: <https://example.org/o>\n"
                + "Class: <https://example.org/B>\n", StandardCharsets.UTF_8);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        assertEquals(0,
                Main.run(new String[] {"diff", "--left", left.toString(), "--right", right.toString()},
                        new PrintStream(out), new PrintStream(err)),
                () -> "Manchester documents with imports must diff, not abort: " + err);
        String json = out.toString();
        assertTrue(json.contains(importedIri), "the skipped import is reported");
        assertFalse(json.contains("https://example.org/V"),
                "axioms of the existing, resolvable import target stay out of the asserted diff");
        assertTrue(json.contains("https://example.org/A") && json.contains("https://example.org/B"),
                "the asserted entity difference is still fully diffed");
    }

    @Test
    void oneSharedPlaceholderSatisfiesEveryImportInADocument() throws Exception {
        // All import IRIs map to ONE placeholder file, so a hostile document declaring arbitrarily
        // many imports cannot amplify temp-file usage. The first import loads the placeholder and
        // the manager must resolve every further import IRI to that same already-loaded anonymous
        // ontology by document IRI -- exercised through the Manchester parser, which dereferences
        // each imported ontology mid-parse and would abort on any import that failed to resolve.
        Path left = temp.resolve("left-two-imports.omn");
        Path right = temp.resolve("right-two-imports.omn");
        Files.writeString(left, "Ontology: <https://example.org/o>\n"
                + "Import: <https://example.org/imports/one>\n"
                + "Import: <https://example.org/imports/two>\n"
                + "Class: <https://example.org/A>\n", StandardCharsets.UTF_8);
        Files.writeString(right, "Ontology: <https://example.org/o>\n"
                + "Class: <https://example.org/A>\n", StandardCharsets.UTF_8);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        assertEquals(0,
                Main.run(new String[] {"diff", "--left", left.toString(), "--right", right.toString()},
                        new PrintStream(out), new PrintStream(err)),
                () -> "every import must resolve to the shared placeholder: " + err);
        assertTrue(out.toString().contains("\"left_unresolved_imports\" : "
                        + "[ \"https://example.org/imports/one\", \"https://example.org/imports/two\" ]"),
                "both declared imports are reported, sorted");
    }

    @Test
    void turtleDocumentsImportingTheirOwnIriStillDiff() throws Exception {
        // Turtle (and RDF/XML) set the root's ontology IRI only at the END of the streaming parse,
        // so a legal self-import resolves the blocked placeholder BEFORE the root claims the IRI.
        // The placeholder must stay anonymous: one that declared the import IRI would collide with
        // the root's trailing SetOntologyID and abort the load with "Ontology already exists".
        Path left = temp.resolve("left-self.ttl");
        Path right = temp.resolve("right-self.ttl");
        Files.writeString(left, "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                + "<https://example.org/self> a owl:Ontology ; owl:imports <https://example.org/self> .\n"
                + "<https://example.org/A> a owl:Class .\n", StandardCharsets.UTF_8);
        Files.writeString(right, "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                + "<https://example.org/self> a owl:Ontology .\n"
                + "<https://example.org/A> a owl:Class .\n", StandardCharsets.UTF_8);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        assertEquals(0,
                Main.run(new String[] {"diff", "--left", left.toString(), "--right", right.toString()},
                        new PrintStream(out), new PrintStream(err)),
                () -> "a self-importing Turtle document must diff, not abort: " + err);
        String json = out.toString();
        assertTrue(json.contains("\"left_unresolved_imports\" : [ \"https://example.org/self\" ]"),
                "the self-import is reported like any other declared import");
        assertTrue(json.contains("\"right_unresolved_imports\" : [ ]"));
    }

    @Test
    void assertedDiffNeverContactsAnImportedHttpDocument() throws Exception {
        AtomicBoolean contacted = new AtomicBoolean(false);
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Thread observer = new Thread(() -> {
                try (Socket ignored = server.accept()) {
                    contacted.set(true);
                } catch (java.io.IOException closedWithoutAConnection) {
                    // Expected after the diff finishes without contacting the listener.
                }
            }, "cli-diff-import-observer");
            observer.setDaemon(true);
            observer.start();

            String importIri = "http://127.0.0.1:" + server.getLocalPort() + "/private-import.ofn";
            Path left = temp.resolve("left-http-import.ofn");
            Path right = temp.resolve("right-http-import.ofn");
            Files.writeString(left, "Ontology(<https://example.org/o>\n"
                    + "Import(<" + importIri + ">)\n"
                    + "Declaration(Class(<https://example.org/A>))\n)\n", StandardCharsets.UTF_8);
            Files.writeString(right,
                    "Ontology(<https://example.org/o> Declaration(Class(<https://example.org/A>)))",
                    StandardCharsets.UTF_8);

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ByteArrayOutputStream err = new ByteArrayOutputStream();
            assertEquals(0,
                    Main.run(new String[] {"diff", "--left", left.toString(), "--right", right.toString()},
                            new PrintStream(out), new PrintStream(err)),
                    () -> "asserted diff failed: " + err);
            server.close();
            observer.join(2_000L);

            assertFalse(contacted.get(), "asserted-only diff must not dereference owl:imports");
            assertTrue(out.toString().contains(importIri),
                    "the blocked import is still reported as unresolved");
        }
    }

    @Test
    void reasonerStageMustNameItsReasonerEvenHeadlessly() throws Exception {
        // Headless validation has no installed-reasoner registry, but a policy that requires the
        // reasoner stage without naming a reasoner is unreproducible and must fail validation.
        Path unnamed = temp.resolve("reasoner-unnamed.yaml");
        Files.writeString(unnamed, """
                plugin_version: '>=0.9.0'
                project_id: cli-reasoner-unnamed
                root_ontology: https://example.org/root
                interoperability:
                  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9
                  root_artifact: ontology.ttl
                  metadata: {path: ro-crate-metadata.json, format: ro-crate-1.3}
                  canonicalization: {algorithm: RDFC-1.0, hash: SHA-256, scope: root-ontology}
                validation:
                  required_stages: [reasoner]
                """, StandardCharsets.UTF_8);
        materializeRoCrate(unnamed, "cli-reasoner-unnamed");
        ByteArrayOutputStream unnamedOut = new ByteArrayOutputStream();
        // Exit-code contract: a loaded-and-evaluated but invalid policy is a gate-style failure
        // (exit 1), not a configuration error (exit 2). This is the documented change from the
        // 0.6.1 mapping.
        assertEquals(1, Main.run(new String[] {"validate-policy", "--project", unnamed.toString()},
                new PrintStream(unnamedOut), new PrintStream(new ByteArrayOutputStream())));
        String unnamedJson = unnamedOut.toString();
        assertTrue(unnamedJson.contains("\"valid\" : false"));
        assertTrue(unnamedJson.contains("reasoner_unspecified"),
                "the missing reasoner name is reported as reasoner_unspecified");

        // Naming the reasoner keeps the policy valid headlessly: availability against the installed
        // registry is deliberately deferred to the adapter that executes project QC.
        Path named = temp.resolve("reasoner-named.yaml");
        Files.writeString(named, """
                plugin_version: '>=0.9.0'
                project_id: cli-reasoner-named
                root_ontology: https://example.org/root
                interoperability:
                  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9
                  root_artifact: ontology.ttl
                  metadata: {path: ro-crate-metadata.json, format: ro-crate-1.3}
                  canonicalization: {algorithm: RDFC-1.0, hash: SHA-256, scope: root-ontology}
                reasoning:
                  reasoner: ELK
                validation:
                  required_stages: [reasoner]
                """, StandardCharsets.UTF_8);
        materializeRoCrate(named, "cli-reasoner-named");
        ByteArrayOutputStream namedOut = new ByteArrayOutputStream();
        assertEquals(0, Main.run(new String[] {"validate-policy", "--project", named.toString()},
                new PrintStream(namedOut), new PrintStream(new ByteArrayOutputStream())));
        String namedJson = namedOut.toString();
        assertTrue(namedJson.contains("\"valid\" : true"));
        assertFalse(namedJson.contains("reasoner_unavailable"),
                "no availability check may run without an installed-reasoner registry");
    }

    @Test
    void loadedButInvalidPolicyExitsOneAndUnloadablePolicyExitsTwo() throws Exception {
        // A schema-valid policy whose semantic checks fail is loaded AND evaluated (a canonical digest
        // was computed): that is a gate-style failure, exit 1.
        Path invalid = temp.resolve("invalid.yaml");
        Files.writeString(invalid, """
                plugin_version: '>=0.9.0'
                project_id: cli-invalid
                root_ontology: https://example.org/root
                interoperability:
                  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9
                  root_artifact: ontology.ttl
                  metadata: {path: ro-crate-metadata.json, format: ro-crate-1.3}
                  canonicalization: {algorithm: RDFC-1.0, hash: SHA-256, scope: root-ontology}
                validation:
                  required_stages: [reasoner]
                """, StandardCharsets.UTF_8);
        materializeRoCrate(invalid, "cli-invalid");
        ByteArrayOutputStream invalidOut = new ByteArrayOutputStream();
        assertEquals(1, Main.run(new String[] {"validate-policy", "--project", invalid.toString()},
                new PrintStream(invalidOut), new PrintStream(new ByteArrayOutputStream())));
        assertTrue(invalidOut.toString().contains("\"valid\" : false"));
        assertTrue(invalidOut.toString().contains("\"policy_loaded\" : true"),
                "a fully evaluated policy (digest present) still reports policy_loaded true");

        // A policy that never parses cleanly has no digest and is a configuration error, exit 2 --
        // and policy_loaded honestly reports false, since the policy never reached evaluation.
        Path missing = temp.resolve("does-not-exist.yaml");
        ByteArrayOutputStream missingOut = new ByteArrayOutputStream();
        assertEquals(2, Main.run(new String[] {"validate-policy", "--project", missing.toString(),
                "--no-network", "--no-external"},
                new PrintStream(missingOut), new PrintStream(new ByteArrayOutputStream())));
        String missingJson = missingOut.toString(StandardCharsets.UTF_8);
        assertTrue(missingJson.contains("\"policy_loaded\" : false"), missingJson);
        assertTrue(missingJson.contains("\"no_external_paths\" : true"), missingJson);
        assertTrue(missingJson.contains("\"no_network\""), missingJson);
        assertTrue(missingJson.endsWith("}\n"), missingJson);

        Path unparseable = temp.resolve("broken.yaml");
        Files.writeString(unparseable, "this: is: not: valid: yaml: {[}\n", StandardCharsets.UTF_8);
        ByteArrayOutputStream unparseableOut = new ByteArrayOutputStream();
        assertEquals(2, Main.run(new String[] {"validate-policy", "--project", unparseable.toString(),
                "--no-network", "--no-external"},
                new PrintStream(unparseableOut), new PrintStream(new ByteArrayOutputStream())));
        String unparseableJson = unparseableOut.toString(StandardCharsets.UTF_8);
        assertTrue(unparseableJson.contains("\"policy_loaded\" : false"), unparseableJson);
        assertTrue(unparseableJson.contains("\"no_external_paths\" : true"), unparseableJson);
        assertTrue(unparseableJson.contains("\"no_network\""), unparseableJson);
        assertTrue(unparseableJson.endsWith("}\n"), unparseableJson);
    }

    @Test
    void validateCanForbidCandidatePolicyExternalPaths() throws Exception {
        Path outside = Files.createTempFile("cli-external-", ".rq");
        try {
            Path policy = temp.resolve("external.yaml");
            Files.writeString(policy, """
                    plugin_version: '>=0.9.0'
                    project_id: cli-external
                    root_ontology: https://example.org/root
                    filesystem:
                      allow_external_paths: true
                    interoperability:
                      profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9
                      root_artifact: ontology.ttl
                      metadata: {path: ro-crate-metadata.json, format: ro-crate-1.3}
                      canonicalization: {algorithm: RDFC-1.0, hash: SHA-256, scope: root-ontology}
                    validation:
                      required_stages: [invariants]
                      invariants:
                        paths: ['%s']
                    """.formatted(outside.toString().replace("'", "''")), StandardCharsets.UTF_8);
            materializeRoCrate(policy, "cli-external");
            ByteArrayOutputStream out = new ByteArrayOutputStream();

            assertEquals(1, Main.run(new String[] {"validate", "--project", policy.toString(),
                    "--no-external"}, new PrintStream(out),
                    new PrintStream(new ByteArrayOutputStream())));

            String json = out.toString(StandardCharsets.UTF_8);
            assertTrue(json.contains("external_paths_forbidden"), json);
            assertTrue(json.contains("\"no_external_paths\" : true"), json);
        } finally {
            Files.deleteIfExists(outside);
        }
    }

    @Test
    void validateAlwaysConfinesExternalPathsAndStillEmitsAStructuredReport() throws Exception {
        Path outside = Files.createTempFile("cli-external-", ".rq");
        try {
            Path policy = temp.resolve("external-default.yaml");
            Files.writeString(policy, """
                    plugin_version: '>=0.9.0'
                    project_id: cli-external-default
                    root_ontology: https://example.org/root
                    filesystem:
                      allow_external_paths: true
                    interoperability:
                      profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9
                      root_artifact: ontology.ttl
                      metadata: {path: ro-crate-metadata.json, format: ro-crate-1.3}
                      canonicalization: {algorithm: RDFC-1.0, hash: SHA-256, scope: root-ontology}
                    validation:
                      required_stages: [invariants]
                      invariants:
                        paths: ['%s']
                    """.formatted(outside.toString().replace("'", "''")), StandardCharsets.UTF_8);
            materializeRoCrate(policy, "cli-external-default");
            ByteArrayOutputStream out = new ByteArrayOutputStream();

            int exit = Main.run(new String[] {"validate", "--project", policy.toString()},
                    new PrintStream(out), new PrintStream(new ByteArrayOutputStream()));

            String json = out.toString(StandardCharsets.UTF_8);
            assertEquals(1, exit, "the workspace confines external paths regardless of the flag, "
                    + "so validate must report that as a structured invalid-policy result, not "
                    + "die during capture with exit 3 and no report: " + json);
            assertTrue(json.contains("external_paths_forbidden"), json);
        } finally {
            Files.deleteIfExists(outside);
        }
    }

    @Test
    void diffCheckGatesOnIdentity() throws Exception {
        Path a = temp.resolve("a.ofn");
        Path b = temp.resolve("b.ofn");
        Files.writeString(a, "Ontology(<https://example.org/o> Declaration(Class(<https://example.org/A>)))");
        Files.writeString(b, "Ontology(<https://example.org/o> Declaration(Class(<https://example.org/B>)))");

        // Without --check, a differing diff still exits 0 (released behavior preserved).
        assertEquals(0, Main.run(new String[] {"diff", "--left", a.toString(), "--right", b.toString()},
                new PrintStream(new ByteArrayOutputStream()), new PrintStream(new ByteArrayOutputStream())));

        // With --check, differing ontologies exit 1.
        assertEquals(1, Main.run(
                new String[] {"diff", "--left", a.toString(), "--right", b.toString(), "--check"},
                new PrintStream(new ByteArrayOutputStream()), new PrintStream(new ByteArrayOutputStream())));

        // With --check, identical ontologies exit 0.
        Path aCopy = temp.resolve("a-copy.ofn");
        Files.writeString(aCopy, Files.readString(a));
        assertEquals(0, Main.run(
                new String[] {"diff", "--left", a.toString(), "--right", aCopy.toString(), "--check"},
                new PrintStream(new ByteArrayOutputStream()), new PrintStream(new ByteArrayOutputStream())));
    }

    @Test
    void manifestDiffResolvesPrimaryArtifactAndVerifiesSha256() throws Exception {
        Path ontology = temp.resolve("ontology.ttl");
        Files.writeString(ontology, "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                + "<https://example.org/o> a owl:Ontology .\n"
                + "<https://example.org/A> a owl:Class .\n", StandardCharsets.UTF_8);
        Path manifest = temp.resolve("manifest.json");
        Files.writeString(manifest, """
                {
                  "manifest_version": 1,
                  "project_id": "cli-manifest",
                  "version_iri": "https://example.org/o/1.0.0",
                  "artifacts": [
                    {"path": "ontology.ttl", "sha256": "%s", "bytes": %d}
                  ]
                }
                """.formatted(ArtifactStore.sha256(ontology), Files.size(ontology)),
                StandardCharsets.UTF_8);
        Path right = temp.resolve("right.ttl");
        Files.writeString(right, "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                + "<https://example.org/o> a owl:Ontology .\n"
                + "<https://example.org/B> a owl:Class .\n", StandardCharsets.UTF_8);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        assertEquals(0,
                Main.run(new String[] {"diff", "--left", manifest.toString(), "--right", right.toString()},
                        new PrintStream(out), new PrintStream(err)),
                () -> "manifest diff must resolve + verify + diff: " + err);
        String json = out.toString();
        assertTrue(json.contains("\"left_manifest\""), json);
        assertTrue(json.contains("\"sha256_verified\" : true"), json);
        assertTrue(json.contains("\"artifact_path\" : \"ontology.ttl\""), json);
        assertTrue(json.contains("https://example.org/o/1.0.0"), "the manifest version IRI is reported");
        assertTrue(json.contains("\"entities\""), "the resolved artifact was actually diffed");
    }

    @Test
    void manifestDiffRejectsSha256MismatchWithoutDiffing() throws Exception {
        Path ontology = temp.resolve("ontology.ttl");
        Files.writeString(ontology, "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                + "<https://example.org/o> a owl:Ontology .\n", StandardCharsets.UTF_8);
        Path manifest = temp.resolve("manifest.json");
        // The recorded byte length is CORRECT so this pins the sha256 check specifically; the
        // bounded read verifies the length first.
        Files.writeString(manifest, """
                {
                  "manifest_version": 1,
                  "version_iri": "https://example.org/o/1.0.0",
                  "artifacts": [
                    {"path": "ontology.ttl", "sha256": "sha256:%s", "bytes": %d}
                  ]
                }
                """.formatted("0".repeat(64), Files.size(ontology)), StandardCharsets.UTF_8);
        Path right = temp.resolve("right.ttl");
        Files.writeString(right, "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                + "<https://example.org/o> a owl:Ontology .\n", StandardCharsets.UTF_8);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        assertEquals(3,
                Main.run(new String[] {"diff", "--left", manifest.toString(), "--right", right.toString()},
                        new PrintStream(out), new PrintStream(err)));
        assertTrue(err.toString().contains("sha256 mismatch"), err.toString());
        assertFalse(out.toString().contains("\"entities\""), "a tampered artifact must not be diffed");
    }

    @Test
    void manifestDiffRejectsUnsupportedOrNonIntegerManifestVersion() throws Exception {
        Path ontology = temp.resolve("ontology.ttl");
        Files.writeString(ontology, "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                + "<https://example.org/o> a owl:Ontology .\n", StandardCharsets.UTF_8);
        Path manifest = temp.resolve("manifest.json");
        Files.writeString(manifest, """
                {"manifest_version": 1.5, "artifacts": [
                  {"path":"ontology.ttl", "sha256":"%s", "bytes":%d}
                ]}
                """.formatted(ArtifactStore.sha256(ontology), Files.size(ontology)));

        ByteArrayOutputStream err = new ByteArrayOutputStream();
        assertEquals(3, Main.run(new String[] {"diff", "--left", manifest.toString(),
                "--right", ontology.toString()}, new PrintStream(new ByteArrayOutputStream()),
                new PrintStream(err)));
        assertTrue(err.toString().contains("manifest_version"), err::toString);
    }

    @Test
    void manifestDiffRejectsByteLengthMismatchEvenWhenShaMatches() throws Exception {
        Path ontology = temp.resolve("ontology.ttl");
        Files.writeString(ontology, "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                + "<https://example.org/o> a owl:Ontology .\n", StandardCharsets.UTF_8);
        Path manifest = temp.resolve("manifest.json");
        Files.writeString(manifest, """
                {"manifest_version": 1, "artifacts": [
                  {"path":"ontology.ttl", "sha256":"%s", "bytes":1}
                ]}
                """.formatted(ArtifactStore.sha256(ontology)));

        ByteArrayOutputStream err = new ByteArrayOutputStream();
        assertEquals(3, Main.run(new String[] {"diff", "--left", manifest.toString(),
                "--right", ontology.toString()}, new PrintStream(new ByteArrayOutputStream()),
                new PrintStream(err)));
        assertTrue(err.toString().contains("byte-length mismatch"), err::toString);
    }

    @Test
    void manifestDiffRejectsArtifactPathEscapingTheManifestDirectory() throws Exception {
        Path subdir = temp.resolve("release");
        Files.createDirectories(subdir);
        // A file outside the manifest directory that a `..` path would reach.
        Files.writeString(temp.resolve("escape.ttl"), "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                + "<https://example.org/o> a owl:Ontology .\n", StandardCharsets.UTF_8);
        Path manifest = subdir.resolve("manifest.json");
        Files.writeString(manifest, """
                {
                  "manifest_version": 1,
                  "artifacts": [
                    {"path": "../escape.ttl", "sha256": "sha256:%s", "bytes": 1}
                  ]
                }
                """.formatted("0".repeat(64)), StandardCharsets.UTF_8);
        Path right = temp.resolve("right.ttl");
        Files.writeString(right, "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                + "<https://example.org/o> a owl:Ontology .\n", StandardCharsets.UTF_8);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        assertEquals(3,
                Main.run(new String[] {"diff", "--left", manifest.toString(), "--right", right.toString()},
                        new PrintStream(out), new PrintStream(err)));
        assertTrue(err.toString().contains("escapes the manifest directory"), err.toString());
        assertFalse(out.toString().contains("\"entities\""), "an escaping artifact must not be diffed");
    }

    @Test
    void manifestDiffRejectsAMissingArtifactWithoutDiffing() throws Exception {
        // The artifact path is well-formed and contained, but the file is absent -> exit 3, no diff.
        Path manifest = temp.resolve("manifest.json");
        Files.writeString(manifest, """
                {
                  "manifest_version": 1,
                  "artifacts": [
                    {"path": "ontology.ttl", "sha256": "sha256:%s", "bytes": 1}
                  ]
                }
                """.formatted("0".repeat(64)), StandardCharsets.UTF_8);
        Path right = temp.resolve("right.ttl");
        Files.writeString(right, "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                + "<https://example.org/o> a owl:Ontology .\n", StandardCharsets.UTF_8);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        assertEquals(3,
                Main.run(new String[] {"diff", "--left", manifest.toString(), "--right", right.toString()},
                        new PrintStream(out), new PrintStream(err)));
        assertTrue(err.toString().contains("could not be resolved beside the manifest"), err.toString());
        assertFalse(out.toString().contains("\"entities\""), "a missing artifact must not be diffed");
    }

    @Test
    void anOversizedJsonOperandIsNotBufferedAsAManifest() throws Exception {
        // A multi-megabyte .json operand must not be whole-file-buffered by the manifest probe; it
        // falls through to the streaming document loader (which reports its own bounded parse error).
        Path big = temp.resolve("big.json");
        byte[] filler = new byte[(int) Main.MAX_MANIFEST_BYTES + 4096];
        java.util.Arrays.fill(filler, (byte) ' ');
        Files.write(big, filler);
        Path right = temp.resolve("right.ofn");
        Files.writeString(right, "Ontology(<https://example.org/o>)");

        ByteArrayOutputStream err = new ByteArrayOutputStream();
        // The oversized json is NOT whole-file-buffered by the manifest probe (no OOM) and is not
        // treated as a manifest -- it falls through to the streaming OWLAPI loader. The parse outcome
        // is OWLAPI's business; what this pins is that the run COMPLETES (returns a code, never an
        // uncaught OutOfMemoryError) and never reaches the sha256/containment manifest path.
        int code = Main.run(new String[] {"diff", "--left", big.toString(), "--right", right.toString()},
                new PrintStream(new ByteArrayOutputStream()), new PrintStream(err));
        assertTrue(code == 0 || code == 3, "diff completed without crashing: exit " + code);
        assertFalse(err.toString().contains("sha256"), "an oversized json is not treated as a manifest");
    }

    @Test
    void validateExitsOneForAnInvalidPolicyAndTwoForAnUnloadableOne() throws Exception {
        // The `validate` command has its own exitFor return site (json AND markdown) -- pin its
        // non-zero verdicts directly, not only transitively through validate-policy.
        Path invalid = temp.resolve("invalid.yaml");
        Files.writeString(invalid, """
                plugin_version: '>=0.9.0'
                project_id: cli-validate-invalid
                root_ontology: https://example.org/root
                interoperability:
                  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9
                  root_artifact: ontology.ttl
                  metadata: {path: ro-crate-metadata.json, format: ro-crate-1.3}
                  canonicalization: {algorithm: RDFC-1.0, hash: SHA-256, scope: root-ontology}
                validation:
                  required_stages: [reasoner]
                """, StandardCharsets.UTF_8);
        materializeRoCrate(invalid, "cli-validate-invalid");

        for (String format : new String[] {"json", "markdown"}) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            assertEquals(1, Main.run(
                    new String[] {"validate", "--project", invalid.toString(), "--format", format},
                    new PrintStream(out), new PrintStream(new ByteArrayOutputStream())),
                    () -> "a loaded-but-invalid policy is a gate failure (exit 1) in " + format);
            if ("json".equals(format)) {
                assertTrue(out.toString().contains("\"policy_loaded\" : true"),
                        "a fully evaluated policy (digest present) still reports policy_loaded true");
            }
        }

        // Unloadable policies (missing or unparseable) never reach evaluation: exit 2 with an honest
        // "policy_loaded" : false, exactly like the validate-policy twin.
        Path missing = temp.resolve("nope.yaml");
        ByteArrayOutputStream missingOut = new ByteArrayOutputStream();
        assertEquals(2, Main.run(new String[] {"validate", "--project", missing.toString()},
                new PrintStream(missingOut), new PrintStream(new ByteArrayOutputStream())));
        assertTrue(missingOut.toString().contains("\"policy_loaded\" : false"), missingOut::toString);

        Path unparseable = temp.resolve("broken-validate.yaml");
        Files.writeString(unparseable, "this: is: not: valid: yaml: {[}\n", StandardCharsets.UTF_8);
        ByteArrayOutputStream unparseableOut = new ByteArrayOutputStream();
        assertEquals(2, Main.run(new String[] {"validate", "--project", unparseable.toString()},
                new PrintStream(unparseableOut), new PrintStream(new ByteArrayOutputStream())));
        assertTrue(unparseableOut.toString().contains("\"policy_loaded\" : false"),
                unparseableOut::toString);
    }

    @Test
    void validateRunsTheFullProjectQcGateWithBundledHermit() throws Exception {
        Path policy = temp.resolve("project.yaml");
        Files.writeString(policy, """
                plugin_version: '>=0.9.0'
                project_id: cli-validate
                root_ontology: https://example.org/root
                interoperability:
                  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9
                  root_artifact: ontology.ttl
                  metadata: {path: ro-crate-metadata.json, format: ro-crate-1.3}
                  canonicalization: {algorithm: RDFC-1.0, hash: SHA-256, scope: root-ontology}
                reasoning:
                  reasoner: HermiT
                  owl_profile: DL
                  timeout_ms: 300000
                validation:
                  required_stages: [interoperability, reasoner, profile]
                  fail_on: error
                """, StandardCharsets.UTF_8);
        materializeRoCrate(policy, "cli-validate");

        ByteArrayOutputStream jsonOut = new ByteArrayOutputStream();
        ByteArrayOutputStream jsonErr = new ByteArrayOutputStream();
        assertEquals(0, Main.run(new String[] {"validate", "--project", policy.toString()},
                new PrintStream(jsonOut), new PrintStream(jsonErr)),
                () -> jsonOut + "\n" + jsonErr);
        String json = jsonOut.toString();
        assertTrue(json.contains("\"scope\" : \"project_qc\""), json);
        assertTrue(json.contains("\"semantic_fingerprint\""), json);
        assertTrue(json.contains("HermiT"), json);
        assertTrue(json.contains("\"gate\" : \"pass\""), json);
        assertTrue(json.contains("\"rule_validation\""), json);
        assertTrue(json.contains("\"parsed_every_atom\" : true"), json);
        assertFalse(json.contains(temp.toString()), "CI JSON must not leak its local project root");
        assertTrue(json.contains("\"policy_path\" : \"project.yaml\""), json);
        assertTrue(json.contains("\"project_root\" : \".\""), json);

        ByteArrayOutputStream mdOut = new ByteArrayOutputStream();
        assertEquals(0, Main.run(
                new String[] {"validate", "--project", policy.toString(), "--format", "markdown"},
                new PrintStream(mdOut), new PrintStream(new ByteArrayOutputStream())));
        String md = mdOut.toString();
        assertTrue(md.contains("# Project QC: pass"), md);
        assertTrue(md.contains("`reasoner`"), md);
    }

    @Test
    void validateEmitsJunitAndSarifAndRejectsUnknownFormats() throws Exception {
        Path policy = temp.resolve("project.yaml");
        Files.writeString(policy, """
                plugin_version: '>=0.9.0'
                project_id: cli-fmt
                root_ontology: https://example.org/root
                interoperability:
                  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9
                  root_artifact: ontology.ttl
                  metadata: {path: ro-crate-metadata.json, format: ro-crate-1.3}
                  canonicalization: {algorithm: RDFC-1.0, hash: SHA-256, scope: root-ontology}
                validation:
                  required_stages: [profile, governance, structural]
                """, StandardCharsets.UTF_8);
        materializeRoCrate(policy, "cli-fmt");
        ByteArrayOutputStream junit = new ByteArrayOutputStream();
        assertEquals(0, Main.run(new String[] {"validate", "--project", policy.toString(),
                "--format", "junit"}, new PrintStream(junit),
                new PrintStream(new ByteArrayOutputStream())));
        assertTrue(junit.toString().contains("<testsuites name=\"protege-mcp-project-qc\""),
                junit::toString);

        ByteArrayOutputStream sarif = new ByteArrayOutputStream();
        assertEquals(0, Main.run(new String[] {"validate", "--project", policy.toString(),
                "--format", "sarif"}, new PrintStream(sarif),
                new PrintStream(new ByteArrayOutputStream())));
        assertTrue(sarif.toString().contains("\"version\" : \"2.1.0\""), sarif::toString);

        ByteArrayOutputStream err = new ByteArrayOutputStream();
        assertEquals(2, Main.run(new String[] {"validate", "--project", policy.toString(),
                "--format", "bogus"}, new PrintStream(new ByteArrayOutputStream()),
                new PrintStream(err)));
        assertTrue(err.toString().contains("configuration error:"), err::toString);
    }

    @Test
    void oneShotValidateFailsClosedOnAnUnsupportedSwrlBuiltin() throws Exception {
        Path policy = temp.resolve("rules-project.yaml");
        Files.writeString(policy, """
                plugin_version: '>=0.9.0'
                project_id: cli-rules
                root_ontology: https://example.org/root
                interoperability:
                  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9
                  root_artifact: ontology.ttl
                  metadata: {path: ro-crate-metadata.json, format: ro-crate-1.3}
                  canonicalization: {algorithm: RDFC-1.0, hash: SHA-256, scope: root-ontology}
                validation:
                  required_stages: [profile]
                """, StandardCharsets.UTF_8);
        materializeRoCrate(policy, "cli-rules");
        var manager = OWLManager.createOWLOntologyManager();
        var ontology = manager.createOntology(IRI.create("https://example.org/root"));
        var data = manager.getOWLDataFactory();
        var x = data.getSWRLVariable(IRI.create("https://example.org/var/x"));
        var y = data.getSWRLVariable(IRI.create("https://example.org/var/y"));
        for (int index = 0; index < 12; index++) {
            manager.addAxiom(ontology, data.getSWRLRule(Set.of(data.getSWRLBuiltInAtom(
                    IRI.create("http://www.w3.org/2003/11/swrlb#add" + index), List.of(x, y))),
                    Set.of(data.getSWRLClassAtom(data.getOWLClass(
                            IRI.create("https://example.org/Result" + index)), x))));
        }
        manager.saveOntology(ontology, new TurtleDocumentFormat(),
                IRI.create(temp.resolve("ontology.ttl").toUri()));

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertEquals(1, Main.run(new String[] {"validate", "--project", policy.toString()},
                new PrintStream(out), new PrintStream(new ByteArrayOutputStream())));
        String json = out.toString(StandardCharsets.UTF_8);
        assertTrue(json.contains("\"rule_validation\""), json);
        assertTrue(json.contains("\"unsupported_rules\" : 12"), json);
        assertTrue(json.contains("\"incompatible_rule_count\" : 12"), json);
        assertTrue(json.contains("\"returned\" : 10"), json);
        assertTrue(json.contains("swrlb#add"), json);

        ByteArrayOutputStream junit = new ByteArrayOutputStream();
        assertEquals(1, Main.run(new String[] {"validate", "--project", policy.toString(),
                "--format", "junit"}, new PrintStream(junit),
                new PrintStream(new ByteArrayOutputStream())));
        assertTrue(junit.toString(StandardCharsets.UTF_8)
                .contains("swrl.rule.incompatible"), junit::toString);

        ByteArrayOutputStream sarif = new ByteArrayOutputStream();
        assertEquals(1, Main.run(new String[] {"validate", "--project", policy.toString(),
                "--format", "sarif"}, new PrintStream(sarif),
                new PrintStream(new ByteArrayOutputStream())));
        assertTrue(sarif.toString(StandardCharsets.UTF_8)
                .contains("swrl.rule.incompatible"), sarif::toString);
    }

    @Test
    void oneShotRuleBudgetFailureUsesTheRequestedReportFormat() throws Exception {
        Path policy = temp.resolve("rule-budget-project.yaml");
        Files.writeString(policy, """
                plugin_version: '>=0.9.0'
                project_id: cli-rule-budget
                root_ontology: https://example.org/root
                interoperability:
                  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9
                  root_artifact: ontology.ttl
                  metadata: {path: ro-crate-metadata.json, format: ro-crate-1.3}
                  canonicalization: {algorithm: RDFC-1.0, hash: SHA-256, scope: root-ontology}
                validation:
                  required_stages: [profile]
                """, StandardCharsets.UTF_8);
        materializeRoCrate(policy, "cli-rule-budget");
        var manager = OWLManager.createOWLOntologyManager();
        var ontology = manager.createOntology(IRI.create("https://example.org/root"));
        var data = manager.getOWLDataFactory();
        var x = data.getSWRLVariable(IRI.create("https://example.org/var/x"));
        java.util.Set<OWLAnnotation> annotations = new java.util.LinkedHashSet<>();
        for (int index = 0; index <= RuleValidationService.MAX_RULE_ANNOTATIONS; index++) {
            annotations.add(data.getOWLAnnotation(data.getRDFSComment(),
                    data.getOWLLiteral("budget-" + index)));
        }
        manager.addAxiom(ontology, data.getSWRLRule(
                Set.of(data.getSWRLClassAtom(data.getOWLClass(
                        IRI.create("https://example.org/BudgetSource")), x)),
                Set.of(data.getSWRLClassAtom(data.getOWLClass(
                        IRI.create("https://example.org/Result")), x)),
                annotations));
        manager.saveOntology(ontology, new TurtleDocumentFormat(),
                IRI.create(temp.resolve("ontology.ttl").toUri()));

        ByteArrayOutputStream json = new ByteArrayOutputStream();
        assertEquals(3, Main.run(new String[] {"validate", "--project", policy.toString()},
                new PrintStream(json), new PrintStream(new ByteArrayOutputStream())));
        assertTrue(json.toString(StandardCharsets.UTF_8)
                .contains("rule_validation_budget_exceeded"), json::toString);
        assertTrue(json.toString(StandardCharsets.UTF_8).contains("\"gate\" : \"error\""),
                json::toString);

        ByteArrayOutputStream junit = new ByteArrayOutputStream();
        assertEquals(3, Main.run(new String[] {"validate", "--project", policy.toString(),
                "--format", "junit"}, new PrintStream(junit),
                new PrintStream(new ByteArrayOutputStream())));
        assertTrue(junit.toString(StandardCharsets.UTF_8)
                .contains("rule_validation_budget_exceeded"), junit::toString);
        assertTrue(junit.toString(StandardCharsets.UTF_8).contains("<error"), junit::toString);
    }

    @Test
    void validateMapsProjectGateFailAndErrorToDocumentedExitCodes() throws Exception {
        Path invariant = temp.resolve("always-violated.rq");
        Files.writeString(invariant, "ASK { ?s a <http://www.w3.org/2002/07/owl#Ontology> }\n");
        Path failing = temp.resolve("failing-project.yaml");
        Files.writeString(failing, """
                plugin_version: '>=0.9.0'
                project_id: cli-gate-fail
                root_ontology: https://example.org/root
                interoperability:
                  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9
                  root_artifact: ontology.ttl
                  metadata: {path: ro-crate-metadata.json, format: ro-crate-1.3}
                  canonicalization: {algorithm: RDFC-1.0, hash: SHA-256, scope: root-ontology}
                validation:
                  required_stages: [invariants]
                  fail_on: error
                  invariants: {paths: [always-violated.rq]}
                """, StandardCharsets.UTF_8);
        materializeRoCrate(failing, "cli-gate-fail");
        ByteArrayOutputStream failedOut = new ByteArrayOutputStream();

        assertEquals(1, Main.run(new String[] {"validate", "--project", failing.toString()},
                new PrintStream(failedOut), new PrintStream(new ByteArrayOutputStream())));
        assertTrue(failedOut.toString().contains("\"gate\" : \"fail\""), failedOut::toString);

        Path errored = temp.resolve("errored-project.yaml");
        Files.writeString(errored, """
                plugin_version: '>=0.9.0'
                project_id: cli-gate-error
                root_ontology: https://example.org/root
                interoperability:
                  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9
                  root_artifact: ontology.ttl
                  metadata: {path: ro-crate-metadata.json, format: ro-crate-1.3}
                  canonicalization: {algorithm: RDFC-1.0, hash: SHA-256, scope: root-ontology}
                reasoning:
                  reasoner: Pellet
                validation:
                  required_stages: [reasoner]
                  fail_on: error
                """, StandardCharsets.UTF_8);
        materializeRoCrate(errored, "cli-gate-error");
        ByteArrayOutputStream erroredOut = new ByteArrayOutputStream();

        assertEquals(3, Main.run(new String[] {"validate", "--project", errored.toString()},
                new PrintStream(erroredOut), new PrintStream(new ByteArrayOutputStream())));
        assertTrue(erroredOut.toString().contains("\"gate\" : \"error\""),
                erroredOut::toString);
        assertTrue(erroredOut.toString().contains("requires reasoner 'Pellet'"),
                erroredOut::toString);
    }

    @Test
    void noNetworkIsAcceptedAsRedundantOnValidateAndDiff() throws Exception {
        Path policy = temp.resolve("project.yaml");
        Files.writeString(policy, """
                plugin_version: '>=0.9.0'
                project_id: cli-nonet
                root_ontology: https://example.org/root
                interoperability:
                  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9
                  root_artifact: ontology.ttl
                  metadata: {path: ro-crate-metadata.json, format: ro-crate-1.3}
                  canonicalization: {algorithm: RDFC-1.0, hash: SHA-256, scope: root-ontology}
                validation:
                  required_stages: [profile, governance, structural]
                """, StandardCharsets.UTF_8);
        materializeRoCrate(policy, "cli-nonet");
        ByteArrayOutputStream validateOut = new ByteArrayOutputStream();
        assertEquals(0, Main.run(
                new String[] {"validate", "--project", policy.toString(), "--no-network"},
                new PrintStream(validateOut), new PrintStream(new ByteArrayOutputStream())));
        assertTrue(validateOut.toString().contains("\"no_network\""), validateOut.toString());

        Path left = temp.resolve("left.ofn");
        Path right = temp.resolve("right.ofn");
        Files.writeString(left, "Ontology(<https://example.org/o> Declaration(Class(<https://example.org/A>)))");
        Files.writeString(right, "Ontology(<https://example.org/o> Declaration(Class(<https://example.org/B>)))");
        ByteArrayOutputStream diffOut = new ByteArrayOutputStream();
        assertEquals(0, Main.run(
                new String[] {"diff", "--left", left.toString(), "--right", right.toString(), "--no-network"},
                new PrintStream(diffOut), new PrintStream(new ByteArrayOutputStream())));
        assertTrue(diffOut.toString().contains("\"no_network\""), diffOut.toString());
    }

    @Test
    void serveRequiresStdioProjectAndExactCapabilitiesWithoutPollutingStdout() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        assertEquals(2, Main.run(new String[] {"serve", "--transport", "http",
                "--project", temp.resolve("project.yaml").toString()},
                new java.io.ByteArrayInputStream(new byte[0]),
                new PrintStream(out), new PrintStream(err)));
        assertTrue(err.toString().contains("expected stdio"), err::toString);
        assertEquals("", out.toString(), "protocol stdout must stay clean on usage failure");

        out.reset();
        err.reset();
        assertEquals(2, Main.run(new String[] {"serve", "--transport", "stdio",
                "--project", temp.resolve("project.yaml").toString(),
                "--capabilities", "local:admin"},
                new java.io.ByteArrayInputStream(new byte[0]),
                new PrintStream(out), new PrintStream(err)));
        assertTrue(err.toString().contains("unknown capability scope"), err::toString);
        assertEquals("", out.toString());
    }

    @Test
    void templateCompileResolvesRelativePathsAndCreatesConfinedOutputSubdir() throws Exception {
        Path project = temp.resolve("tpl-project");
        Files.createDirectories(project.resolve("templates"));
        Path policy = project.resolve("project.yaml");
        Files.writeString(policy, """
                plugin_version: '>=0.9.0'
                project_id: cli-template-test
                root_ontology: https://example.org/root
                interoperability:
                  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9
                  root_artifact: ontology.ttl
                  metadata: {path: ro-crate-metadata.json, format: ro-crate-1.3}
                  canonicalization: {algorithm: RDFC-1.0, hash: SHA-256, scope: root-ontology}
                validation:
                  required_stages: [profile, governance, structural]
                prefixes:
                  ex: http://example.org/
                """, StandardCharsets.UTF_8);
        materializeRoCrate(policy, "cli-template-test");
        Files.writeString(project.resolve("templates/terms.tsv"),
                "ID\tLabel\nID\tLABEL\nex:Term1\tTerm One\n", StandardCharsets.UTF_8);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code = Main.run(new String[] {
                "template", "compile",
                "--project", policy.toString(),
                "--source", "templates/terms.tsv",
                "--output", "out/nested/plan.json"
        }, new java.io.ByteArrayInputStream(new byte[0]), new PrintStream(out), new PrintStream(err));

        assertEquals(0, code, () -> err.toString() + " / " + out.toString());
        assertTrue(Files.isRegularFile(project.resolve("out/nested/plan.json")));
    }

    @Test
    void validateReportsARootParseFailureAsACaptureFailure() throws Exception {
        Path project = temp.resolve("parse-failure-project");
        Files.createDirectories(project);
        Files.writeString(project.resolve("ontology.ttl"), "garbage <<<\n", StandardCharsets.UTF_8);
        Files.writeString(project.resolve("dep.ttl"), """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                <https://example.org/dep> a owl:Ontology .
                """);
        Path policy = project.resolve("project.yaml");
        Files.writeString(policy, """
                plugin_version: '>=0.9.0'
                project_id: cli-parse-failure
                root_ontology: https://example.org/root
                interoperability:
                  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9
                  root_artifact: ontology.ttl
                  metadata: {path: ro-crate-metadata.json, format: ro-crate-1.3}
                  canonicalization: {algorithm: RDFC-1.0, hash: SHA-256, scope: root-ontology}
                modules:
                  - ontology_iri: https://example.org/dep
                    path: dep.ttl
                imports:
                  fail_on_missing: true
                validation:
                  required_stages: [profile, governance, structural]
                """, StandardCharsets.UTF_8);
        materializeRoCrate(policy, "cli-parse-failure");

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code = Main.run(new String[] {
                "validate", "--project", policy.toString(), "--format", "json"
        }, new java.io.ByteArrayInputStream(new byte[0]), new PrintStream(out), new PrintStream(err));

        assertEquals(3, code, () -> err + " / " + out);
        com.fasterxml.jackson.databind.JsonNode parsed = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(out.toString(StandardCharsets.UTF_8));
        assertEquals("workspace_capture_failed", parsed.path("error_code").asText(), parsed.path("error").asText());
        assertEquals("workspace.capture", parsed.path("findings").get(0).path("id").asText());
    }

    @Test
    void diffSupportsInferredAndBothModesWithPolicyAndCheckExitStatus() throws Exception {
        Path left = temp.resolve("inf-left.ofn");
        Path right = temp.resolve("inf-right.ofn");
        Files.writeString(left, """
                Ontology(<https://example.org/inf>
                  Declaration(Class(<https://example.org/inf#Dog>))
                  Declaration(Class(<https://example.org/inf#Mammal>))
                  Declaration(Class(<https://example.org/inf#Animal>))
                )
                """, StandardCharsets.UTF_8);
        Files.writeString(right, """
                Ontology(<https://example.org/inf>
                  Declaration(Class(<https://example.org/inf#Dog>))
                  Declaration(Class(<https://example.org/inf#Mammal>))
                  Declaration(Class(<https://example.org/inf#Animal>))
                  SubClassOf(<https://example.org/inf#Dog> <https://example.org/inf#Mammal>)
                  SubClassOf(<https://example.org/inf#Mammal> <https://example.org/inf#Animal>)
                )
                """, StandardCharsets.UTF_8);
        Path policy = temp.resolve("diff-policy.yaml");
        Files.writeString(temp.resolve("ontology.ttl"), """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                <https://example.org/root> a owl:Ontology .
                """);
        Files.writeString(policy, """
                plugin_version: '>=0.9.0'
                project_id: diff-cli
                root_ontology: https://example.org/root
                interoperability:
                  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9
                  root_artifact: ontology.ttl
                  metadata: {path: ro-crate-metadata.json, format: ro-crate-1.3}
                  canonicalization: {algorithm: RDFC-1.0, hash: SHA-256, scope: root-ontology}
                modules:
                  - ontology_iri: https://example.org/root
                    path: ontology.ttl
                    owned_namespaces: ['https://example.org/inf#']
                validation:
                  required_stages: [governance]
                """, StandardCharsets.UTF_8);
        materializeRoCrate(policy, "diff-cli");

        ByteArrayOutputStream bothOut = new ByteArrayOutputStream();
        int bothExit = Main.run(new String[] {
                "diff", "--left", left.toString(), "--right", right.toString(),
                "--mode", "both", "--policy", policy.toString(), "--check"
        }, new PrintStream(bothOut), new PrintStream(new ByteArrayOutputStream()));
        assertEquals(1, bothExit);
        com.fasterxml.jackson.databind.JsonNode bothJson =
                new com.fasterxml.jackson.databind.ObjectMapper()
                        .readTree(bothOut.toString(StandardCharsets.UTF_8));
        assertEquals("both", bothJson.path("mode").asText());
        assertEquals("HermiT", bothJson.path("reasoner").path("reasoner_name").asText());
        assertEquals(2, bothJson.path("inferred").path("subsumption").path("gained").path("count")
                .asInt());
        assertEquals("policy_rules_only",
                bothJson.path("stage_deltas").path("governance").path("scope").asText());

        ByteArrayOutputStream cleanInferredOut = new ByteArrayOutputStream();
        int cleanExit = Main.run(new String[] {
                "diff", "--left", right.toString(), "--right", right.toString(),
                "--mode", "inferred", "--check"
        }, new PrintStream(cleanInferredOut), new PrintStream(new ByteArrayOutputStream()));
        assertEquals(0, cleanExit, cleanInferredOut::toString);

        ByteArrayOutputStream cfgErr = new ByteArrayOutputStream();
        assertEquals(2, Main.run(new String[] {
                "diff", "--left", left.toString(), "--right", right.toString(),
                "--mode", "asserted", "--policy", policy.toString()
        }, new PrintStream(new ByteArrayOutputStream()), new PrintStream(cfgErr)));
        assertTrue(cfgErr.toString(StandardCharsets.UTF_8).contains("--policy"));
    }

    private static void materializeRoCrate(Path policy, String projectId) throws Exception {
        Path root = policy.getParent();
        Path ontology = root.resolve("ontology.ttl");
        if (!Files.exists(ontology)) {
            Files.writeString(ontology,
                    "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                            + "<https://example.org/root> a owl:Ontology .\n");
        }
        Files.writeString(root.resolve("ro-crate-metadata.json"), """
                {
                  "@context": "https://w3id.org/ro/crate/1.3/context",
                  "@graph": [
                    {"@id":"ro-crate-metadata.json","@type":"CreativeWork",
                     "about":{"@id":"./"},"conformsTo":{"@id":"https://w3id.org/ro/crate/1.3"}},
                    {"@id":"./","@type":"Dataset","name":"CLI test project",
                     "description":"Headless CLI validate-policy test crate.",
                     "datePublished":"2026-07-15",
                     "license":"https://www.apache.org/licenses/LICENSE-2.0",
                     "identifier":"%s",
                     "conformsTo":{"@id":"https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9"},
                     "mainEntity":{"@id":"ontology.ttl"},"hasPart":{"@id":"ontology.ttl"}},
                    {"@id":"https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9",
                     "@type":["CreativeWork","Profile"],"name":"Prot\u00e9g\u00e9 MCP project profile"},
                    {"@id":"ontology.ttl","@type":"File","encodingFormat":"text/turtle",
                     "about":{"@id":"https://example.org/root"}},
                    {"@id":"https://example.org/root","@type":"Dataset",
                     "conformsTo":{"@id":"https://www.w3.org/TR/owl2-overview/"}}
                  ]
                }
                """.formatted(projectId), StandardCharsets.UTF_8);
    }

    @Test
    void validateSupportsGraphModeBothAndObfuscateAcrossJsonJunitAndSarif(@TempDir Path dir)
            throws Exception {
        Files.createDirectories(dir.resolve(".protege-mcp"));
        Files.createDirectories(dir.resolve("cqs"));
        Files.createDirectories(dir.resolve("private-secret-dir"));
        Files.writeString(dir.resolve("ontology.ttl"), """
                @prefix : <https://example.org/root#> .
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                <https://example.org/root> a owl:Ontology ;
                  owl:versionIRI <https://example.org/root/1.0.0> .
                :A a owl:Class .
                :B a owl:Class ; owl:equivalentClass :A .
                :LOT-SECRET-9991 a :A .
                """);
        Files.writeString(dir.resolve("cqs/cq1.rq"), """
                # id: cq-inferred-b
                # text: Count B instances
                # expected: count == 1
                PREFIX ex: <https://example.org/root#>
                SELECT ?x WHERE { ?x a ex:B }
                """);
        materializeRoCrate(dir.resolve("ro-crate-metadata.json"), "cli-obf");
        Path policy = dir.resolve(".protege-mcp/project.yaml");
        String passingPolicy = """
                plugin_version: '>=0.9.0'
                project_id: cli-obf
                root_ontology: https://example.org/root
                interoperability:
                  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9
                  root_artifact: ontology.ttl
                  metadata:
                    format: ro-crate-1.3
                    path: ro-crate-metadata.json
                  canonicalization:
                    algorithm: RDFC-1.0
                    hash: SHA-256
                    scope: root-ontology
                prefixes:
                  ex: https://example.org/root#
                validation:
                  required_stages: [interoperability, cqs]
                  competency_questions:
                    convention: robot-sparql-dir
                    path: cqs
                """;
        Files.writeString(policy, passingPolicy);

        for (String fmt : List.of("json", "junit", "sarif")) {
            java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream();
            int code = Main.run(new String[] {
                    "validate", "--project", policy.toString(),
                    "--format", fmt, "--graph-mode", "both", "--obfuscate"
            }, new java.io.PrintStream(buf, true, StandardCharsets.UTF_8),
                    new java.io.PrintStream(new java.io.ByteArrayOutputStream()));
            assertEquals(0, code);
            String out = buf.toString(StandardCharsets.UTF_8);
            assertFalse(out.contains("LOT-SECRET-9991"), () -> fmt + " leaked LOT-SECRET-9991");
            if ("json".equals(fmt)) {
                assertTrue(out.contains("\"obfuscated\" : true"));
                assertTrue(out.contains("\"inferred_delta\" : 1"));
            }
        }

        // Positive control for --obfuscate across JSON, JUnit, and SARIF: a malformed SHACL file
        // under a private path puts the canary path into unobfuscated JSON/JUnit/SARIF error
        // reports, and --obfuscate must strip it from every format.
        Files.writeString(dir.resolve("private-secret-dir/lot9991.ttl"), "<<< not valid turtle >>>");
        Files.writeString(policy, passingPolicy.replace(
                "required_stages: [interoperability, cqs]",
                "required_stages: [interoperability, cqs, shacl]")
                + "  shacl:\n    paths: [private-secret-dir/lot9991.ttl]\n");

        for (String fmt : List.of("json", "junit", "sarif")) {
            java.io.ByteArrayOutputStream plainBuf = new java.io.ByteArrayOutputStream();
            int plainCode = Main.run(new String[] {
                    "validate", "--project", policy.toString(),
                    "--format", fmt, "--graph-mode", "both"
            }, new java.io.PrintStream(plainBuf, true, StandardCharsets.UTF_8),
                    new java.io.PrintStream(new java.io.ByteArrayOutputStream()));
            assertEquals(3, plainCode);
            String plainOut = plainBuf.toString(StandardCharsets.UTF_8);
            assertTrue(plainOut.contains("private-secret-dir") && plainOut.contains("lot9991.ttl"),
                    () -> "positive control failed — unobfuscated " + fmt + " must contain canary path: " + plainOut);

            java.io.ByteArrayOutputStream obfBuf = new java.io.ByteArrayOutputStream();
            int obfCode = Main.run(new String[] {
                    "validate", "--project", policy.toString(),
                    "--format", fmt, "--graph-mode", "both", "--obfuscate"
            }, new java.io.PrintStream(obfBuf, true, StandardCharsets.UTF_8),
                    new java.io.PrintStream(new java.io.ByteArrayOutputStream()));
            assertEquals(3, obfCode);
            String obfOut = obfBuf.toString(StandardCharsets.UTF_8);
            assertFalse(obfOut.contains("private-secret-dir"), () -> fmt + " leaked private-secret-dir: " + obfOut);
            assertFalse(obfOut.contains("lot9991.ttl"), () -> fmt + " leaked lot9991.ttl: " + obfOut);
        }
    }

    @Test
    void validateWritesAllRequestedOutputFilesInSingleRunAndValidatesParallel() throws Exception {
        Path dir = temp.resolve("multi-out");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("ontology.ttl"), """
                @prefix : <https://example.org/root#> .
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                <https://example.org/root> a owl:Ontology .
                :ThingA a owl:Class .
                """);
        Path policy = dir.resolve("project.yaml");
        Files.writeString(policy, """
                plugin_version: '>=0.9.0'
                project_id: cli-multi-out
                root_ontology: https://example.org/root
                interoperability:
                  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9
                  root_artifact: ontology.ttl
                  metadata: {path: ro-crate-metadata.json, format: ro-crate-1.3}
                  canonicalization: {algorithm: RDFC-1.0, hash: SHA-256, scope: root-ontology}
                validation:
                  required_stages: [interoperability, profile]
                """);
        materializeRoCrate(policy, "cli-multi-out");

        Path outDir = temp.resolve("out");
        Files.createDirectories(outDir);
        Path jsonFile = outDir.resolve("qc.json");
        Path junitFile = outDir.resolve("qc.junit.xml");
        Path sarifFile = outDir.resolve("qc.sarif");
        Path mdFile = outDir.resolve("qc.md");

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code = Main.run(new String[] {
                "validate", "--project", policy.toString(),
                "--output-json", jsonFile.toString(),
                "--output-junit", junitFile.toString(),
                "--output-sarif", sarifFile.toString(),
                "--output-markdown", mdFile.toString(),
                "--parallel", "2"
        }, new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
        assertEquals(0, code, () -> err.toString(StandardCharsets.UTF_8));
        assertTrue(Files.readString(jsonFile).contains("\"scope\" : \"project_qc\""));
        assertTrue(Files.readString(junitFile).contains("<testsuite"));
        assertTrue(Files.readString(sarifFile).contains("\"runs\""));
        assertTrue(Files.readString(mdFile).contains("Project QC"));

        // Invalid --parallel fails closed with exit 2
        assertEquals(2, Main.run(new String[] {
                "validate", "--project", policy.toString(), "--parallel", "0"
        }, new PrintStream(out), new PrintStream(err)));
        assertEquals(2, Main.run(new String[] {
                "validate", "--project", policy.toString(), "--parallel", "65"
        }, new PrintStream(out), new PrintStream(err)));
        // Duplicate output path fails closed with exit 2
        assertEquals(2, Main.run(new String[] {
                "validate", "--project", policy.toString(),
                "--output-json", jsonFile.toString(),
                "--output-sarif", jsonFile.toString()
        }, new PrintStream(out), new PrintStream(err)));
    }

    @Test
    void subcommandHelpAndUnknownCapabilityListValidScopes() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        assertEquals(0, Main.run(new String[] {"serve", "--help"},
                new java.io.ByteArrayInputStream(new byte[0]),
                new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8)));
        String serveHelp = out.toString(StandardCharsets.UTF_8);
        assertTrue(serveHelp.contains("--capabilities"), () -> serveHelp);
        assertTrue(serveHelp.contains("ontology:curate"), () -> serveHelp);
        assertEquals("", err.toString(StandardCharsets.UTF_8));

        out.reset();
        err.reset();
        assertEquals(0, Main.run(new String[] {"validate", "-h"},
                new java.io.ByteArrayInputStream(new byte[0]),
                new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8)));
        assertTrue(out.toString(StandardCharsets.UTF_8).contains("validate --project"),
                () -> out.toString(StandardCharsets.UTF_8));

        out.reset();
        err.reset();
        assertEquals(2, Main.run(new String[] {"serve", "--transport", "stdio",
                "--project", temp.resolve("project.yaml").toString(),
                "--capabilities", "ontology:write"},
                new java.io.ByteArrayInputStream(new byte[0]),
                new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8)));
        String capErr = err.toString(StandardCharsets.UTF_8);
        assertTrue(capErr.contains("unknown capability scope"), () -> capErr);
        assertTrue(capErr.contains("valid scopes:"), () -> capErr);
        assertTrue(capErr.contains("ontology:curate"), () -> capErr);
        assertEquals("", out.toString(StandardCharsets.UTF_8));
    }

    @Test
    void validateAndDiffSupportElkReasonerViaFlagAndPolicy() throws Exception {
        Path project = temp.resolve("elk-cli-project");
        Files.createDirectories(project);
        Path ont = project.resolve("ontology.ttl");
        Files.writeString(ont, """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                @prefix ex: <https://example.org/elk#> .
                <https://example.org/elk> a owl:Ontology .
                ex:Animal a owl:Class ; rdfs:label "Animal"@en .
                ex:Mammal a owl:Class ; rdfs:label "Mammal"@en ; rdfs:subClassOf ex:Animal .
                """);
        Path policy = project.resolve("project.yaml");
        Files.writeString(policy, """
                plugin_version: '>=0.9.0'
                project_id: elk-cli-project
                root_ontology: https://example.org/elk
                project_root: .
                workspace:
                  files: [ontology.ttl]
                  ontologies:
                    - iri: https://example.org/elk
                      documents: [ontology.ttl]
                reasoning:
                  owl_profile: EL
                  required: true
                  reasoner: ELK
                validation:
                  required_stages: [reasoner, profile]
                """);

        // Policy reasoning.reasoner=ELK auto-selects ELK
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        assertEquals(0, Main.run(new String[] {"validate", "--project", policy.toString()},
                new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8)), () -> out + "\n" + err);
        var report = CliSupport.JSON.readTree(out.toString(StandardCharsets.UTF_8));
        assertEquals("pass", report.path("gate").asText());
        assertEquals("ELK", report.path("reasoner").asText());

        // Explicit --reasoner UnknownReasoner fails closed with exit 2 listing bundled reasoners
        out.reset();
        err.reset();
        assertEquals(2, Main.run(new String[] {
                "validate", "--project", policy.toString(), "--reasoner", "UnknownReasoner"
        }, new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8)));
        assertTrue(err.toString(StandardCharsets.UTF_8).contains("ELK"), () -> err.toString());

        // diff --mode inferred --reasoner ELK runs cleanly
        out.reset();
        err.reset();
        assertEquals(0, Main.run(new String[] {
                "diff", "--left", ont.toString(), "--right", ont.toString(),
                "--mode", "inferred", "--reasoner", "ELK"
        }, new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8)), () -> out + "\n" + err);
    }
}
