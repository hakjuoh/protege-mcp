package io.github.hakjuoh.protege_mcp.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TemplateCommandTest {

    @TempDir
    Path temp;

    @Test
    void inspectRobotTsv() throws Exception {
        Path project = Files.createDirectories(temp.resolve("robot-inspect"));
        Path policy = writeProject(project, "robot-inspect");
        Path tsv = project.resolve("terms.tsv");
        Files.writeString(tsv, """
                # prefix ex: <http://example.org/>
                # prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#>
                ID\tLabel\tParent
                ID\tA rdfs:label\tSC %
                ex:T1\tTerm One\towl:Thing
                ex:T2\tTerm Two\tex:T1
                """);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code = Main.run(new String[] {
                "template", "inspect", "--source", tsv.toString(), "--project", policy.toString()
        }, new PrintStream(out), new PrintStream(err));

        assertEquals(0, code, "stderr: " + err);
        String json = out.toString();
        assertTrue(json.contains("\"valid\" : true"));
        assertTrue(json.contains("\"row_count\" : 2"));
        assertTrue(json.contains("\"format\" : \"robot\""));
    }

    @Test
    void compileRobotTsvToArtifact() throws Exception {
        Path project = Files.createDirectories(temp.resolve("robot-compile"));
        Path policy = writeProject(project, "robot-compile");
        Path tsv = project.resolve("terms.tsv");
        Files.writeString(tsv, """
                # prefix ex: <http://example.org/>
                # prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#>
                ID\tLabel\tParent
                ID\tA rdfs:label\tSC %
                ex:T1\tTerm One\towl:Thing
                ex:T2\tTerm Two\tex:T1
                """);
        Path output = project.resolve("ops.json");

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code = Main.run(new String[] {
                "template", "compile", "--source", tsv.toString(), "--project", policy.toString(),
                "--output", output.toString()
        }, new PrintStream(out), new PrintStream(err));

        assertEquals(0, code, "stderr: " + err);
        String json = out.toString();
        assertTrue(json.contains("\"compiled\" : true"));
        assertTrue(json.contains("\"axiom_count\" : 4"));
        assertTrue(Files.exists(output));
        assertTrue(Files.readString(output).contains("subclass_of"));
    }

    @Test
    void inspectAndCompileDotOttrWithAutoFormat() throws Exception {
        Path project = Files.createDirectories(temp.resolve("dot-ottr-auto"));
        Path policy = writeProject(project, "dot-ottr-auto");
        Path ottr = project.resolve("terms.ottr");
        Files.writeString(ottr, """
                @prefix ax: <http://tpl.ottr.xyz/owl/axiom/0.1/> .
                @prefix ex: <http://example.org/> .
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                @prefix ottr: <http://ns.ottr.xyz/0.4/> .

                ax:SubClassOf(ex:Car, owl:Thing) .
                """);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code = Main.run(new String[] {
                "template", "compile", "--source", ottr.toString(), "--project", policy.toString()
        }, new PrintStream(out), new PrintStream(err));

        assertEquals(0, code, "stderr: " + err);
        String json = out.toString();
        assertTrue(json.contains("\"compiled\" : true"));
        assertTrue(json.contains("\"format\" : \"ottr\""));
        assertTrue(json.contains("\"axiom_count\" : 1"));
    }

    @Test
    void nonUtf8TemplateFailsClosedInCli(@TempDir Path dir) throws Exception {
        Path project = Files.createDirectories(dir.resolve("latin1-cli"));
        Path policy = writeProject(project, "latin1-cli");
        Path tsv = project.resolve("latin1.tsv");
        Files.write(tsv, "ID\tLabel\nID\tA rdfs:label\nex:Cafe\tCaf\u00e9\n"
                .getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code = Main.run(new String[] {
                "template", "inspect", "--source", tsv.toString(), "--project", policy.toString()
        }, new PrintStream(out), new PrintStream(err));

        assertEquals(1, code);
        assertTrue(out.toString().contains("\"invalid_encoding\""));
    }

    @Test
    void inspectOttr() throws Exception {
        Path project = Files.createDirectories(temp.resolve("ottr-inspect"));
        Path policy = writeProject(project, "ottr-inspect");
        Path stottr = project.resolve("terms.stottr");
        Files.writeString(stottr, """
                @prefix ex: <http://example.org/> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                @prefix ottr: <http://ns.ottr.xyz/0.4/> .

                ex:NamedClass [ ?iri, ?label, ?parent ] :: {
                  ottr:Triple(?iri, rdfs:label, ?label),
                  ottr:Triple(?iri, rdfs:subClassOf, ?parent)
                } .

                ex:NamedClass(ex:T1, "Term One", owl:Thing) .
                """);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code = Main.run(new String[] {
                "template", "inspect", "--source", stottr.toString(), "--format", "ottr",
                "--project", policy.toString()
        }, new PrintStream(out), new PrintStream(err));

        assertEquals(0, code, "stderr: " + err);
        String json = out.toString();
        assertTrue(json.contains("\"valid\" : true"));
        assertTrue(json.contains("\"format\" : \"ottr\""));
    }

    @Test
    void exportRobotToOttrAndCompileWithExternalLibrary() throws Exception {
        Path project = Files.createDirectories(temp.resolve("export-and-lib"));
        Path policy = writeProject(project, "export-and-lib");
        Path tsv = project.resolve("terms.tsv");
        Files.writeString(tsv, """
                # prefix ex: <http://example.org/>
                # prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#>
                ID\tLabel\tParent
                ID\tA rdfs:label\tSC %
                ex:T1\tTerm One\towl:Thing
                """);
        Path exportedOttr = project.resolve("exported.stottr");

        ByteArrayOutputStream exportOut = new ByteArrayOutputStream();
        ByteArrayOutputStream exportErr = new ByteArrayOutputStream();
        int exportCode = Main.run(new String[] {
                "template", "export", "--source", tsv.toString(), "--format", "ottr",
                "--output", exportedOttr.toString(), "--project", policy.toString()
        }, new PrintStream(exportOut), new PrintStream(exportErr));
        assertEquals(0, exportCode, "stderr: " + exportErr);
        assertTrue(Files.exists(exportedOttr));
        assertTrue(exportOut.toString().contains("\"format\" : \"ottr\""));

        Path lib = project.resolve("lib.stottr");
        Files.writeString(lib, """
                @prefix ex: <http://example.org/> .
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                @prefix ax: <http://tpl.ottr.xyz/owl/axiom/0.1/> .
                @prefix o-rdf: <http://tpl.ottr.xyz/rdf/0.1/> .
                @prefix o-rdfs: <http://tpl.ottr.xyz/rdfs/0.2/> .
                ex:NamedSub [ owl:Class ?c, rdfs:Literal ?label, owl:Class ?parent ] :: {
                  o-rdf:Type(?c, owl:Class),
                  o-rdfs:Label(?c, ?label),
                  ax:SubClassOf(?c, ?parent)
                } .
                """);
        Path inst = project.resolve("inst.stottr");
        Files.writeString(inst, """
                @prefix ex: <http://example.org/> .
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                ex:NamedSub(ex:Device, "Device", owl:Thing) .
                """);

        ByteArrayOutputStream compileOut = new ByteArrayOutputStream();
        ByteArrayOutputStream compileErr = new ByteArrayOutputStream();
        int compileCode = Main.run(new String[] {
                "template", "compile", "--source", inst.toString(),
                "--library", lib.toString(), "--project", policy.toString()
        }, new PrintStream(compileOut), new PrintStream(compileErr));
        assertEquals(0, compileCode, "stderr: " + compileErr);
        String compiledJson = compileOut.toString();
        assertTrue(compiledJson.contains("\"compiled\" : true"), compiledJson);
        assertTrue(compiledJson.contains("\"axiom_count\" : 2"), compiledJson);
        assertTrue(compiledJson.contains("\"entity_count\" : 1"), compiledJson);
    }

    @Test
    void compileReturnsExit1OnSyntaxErrors() throws Exception {
        Path project = Files.createDirectories(temp.resolve("invalid-compile"));
        Path policy = writeProject(project, "invalid-compile");
        Path tsv = project.resolve("invalid.tsv");
        Files.writeString(tsv, """
                ID\tLabel
                ID\tINVALID %
                ex:T1\tTerm One
                """);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code = Main.run(new String[] {
                "template", "compile", "--source", tsv.toString(), "--project", policy.toString()
        }, new PrintStream(out), new PrintStream(err));

        assertEquals(1, code);
        String json = out.toString();
        assertTrue(json.contains("\"compiled\" : false"));
    }

    @Test
    void previewAndApplyTemplateWithPreflightGatesAndBackup() throws Exception {
        Path project = Files.createDirectories(temp.resolve("preview-apply"));
        Path policy = writeReasonerProject(project, "preview-apply");
        Path tsv = project.resolve("devices.tsv");
        Files.writeString(tsv, """
                # prefix ex: <https://example.org/root#>
                # prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#>
                ID\tLabel\tParent
                ID\tA rdfs:label\tSC %
                ex:Sensor\tSensor\tex:Device
                """, StandardCharsets.UTF_8);

        // 1. Preview passes isolated preflight gates without mutating ontology.ttl.
        String beforeDisk = Files.readString(project.resolve("ontology.ttl"));
        ByteArrayOutputStream prevOut = new ByteArrayOutputStream();
        ByteArrayOutputStream prevErr = new ByteArrayOutputStream();
        int prevCode = Main.run(new String[] {
                "template", "preview", "--source", tsv.toString(),
                "--project", policy.toString(), "--no-network"
        }, new PrintStream(prevOut), new PrintStream(prevErr));
        assertEquals(0, prevCode, "stderr: " + prevErr + "\nstdout: " + prevOut);
        assertTrue(prevOut.toString().contains("\"committable\" : true"), prevOut.toString());
        assertEquals(beforeDisk, Files.readString(project.resolve("ontology.ttl")));

        // 2. Dry-run apply validates without writing.
        ByteArrayOutputStream dryOut = new ByteArrayOutputStream();
        ByteArrayOutputStream dryErr = new ByteArrayOutputStream();
        int dryCode = Main.run(new String[] {
                "template", "apply", "--source", tsv.toString(),
                "--project", policy.toString(), "--dry-run"
        }, new PrintStream(dryOut), new PrintStream(dryErr));
        assertEquals(0, dryCode, "stderr: " + dryErr);
        assertTrue(dryOut.toString().contains("\"applied\" : false"));
        assertTrue(dryOut.toString().contains("\"dry_run\" : true"));
        assertEquals(beforeDisk, Files.readString(project.resolve("ontology.ttl")));

        // 3. Real apply with --backup writes verified ontology + .bak.
        ByteArrayOutputStream applyOut = new ByteArrayOutputStream();
        ByteArrayOutputStream applyErr = new ByteArrayOutputStream();
        int applyCode = Main.run(new String[] {
                "template", "apply", "--source", tsv.toString(),
                "--project", policy.toString(), "--backup", "--no-network"
        }, new PrintStream(applyOut), new PrintStream(applyErr));
        assertEquals(0, applyCode, "stderr: " + applyErr + "\nstdout: " + applyOut);
        assertTrue(applyOut.toString().contains("\"applied\" : true"), applyOut.toString());
        assertTrue(Files.exists(project.resolve("ontology.ttl.bak")));
        String afterDisk = Files.readString(project.resolve("ontology.ttl"));
        assertTrue(afterDisk.contains("Sensor"), afterDisk);

        // 4. Inspect with --verify verifies round-trip against the updated ontology.
        ByteArrayOutputStream verifyOut = new ByteArrayOutputStream();
        ByteArrayOutputStream verifyErr = new ByteArrayOutputStream();
        int verifyCode = Main.run(new String[] {
                "template", "inspect", "--source", tsv.toString(),
                "--project", policy.toString(), "--verify"
        }, new PrintStream(verifyOut), new PrintStream(verifyErr));
        assertEquals(0, verifyCode, "stderr: " + verifyErr);
        assertTrue(verifyOut.toString().contains("\"verification\""), verifyOut.toString());
        assertTrue(verifyOut.toString().contains("\"verified_entities\" : 1"), verifyOut.toString());
    }

    @Test
    void applyRefusesWhenPreflightFailsAndLeavesOntologyUnchanged() throws Exception {
        Path project = Files.createDirectories(temp.resolve("apply-refuse"));
        Path policy = writeReasonerProject(project, "apply-refuse");
        // Subclass of two disjoint classes makes ex:Broken unsatisfiable -> reasoner fails.
        Path badTsv = project.resolve("bad.tsv");
        Files.writeString(badTsv, """
                # prefix ex: <https://example.org/root#>
                # prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#>
                ID\tLabel\tParent1\tParent2
                ID\tA rdfs:label\tSC %\tSC %
                ex:Broken\tBroken\tex:Device\tex:Process
                """, StandardCharsets.UTF_8);

        String beforeDisk = Files.readString(project.resolve("ontology.ttl"));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code = Main.run(new String[] {
                "template", "apply", "--source", badTsv.toString(),
                "--project", policy.toString()
        }, new PrintStream(out), new PrintStream(err));

        assertEquals(1, code, "expected preflight failure, stdout: " + out);
        assertTrue(out.toString().contains("\"applied\" : false"), out.toString());
        assertTrue(out.toString().contains("\"effects_prevented\" : true"), out.toString());
        assertEquals(beforeDisk, Files.readString(project.resolve("ontology.ttl")));
    }

    @Test
    void exportExtractsOntologyInstancesAndVerifiesRoundTrip() throws Exception {
        Path project = Files.createDirectories(temp.resolve("export-extract"));
        Path policy = writeReasonerProject(project, "export-extract");
        Path seedTsv = project.resolve("seed.tsv");
        Files.writeString(seedTsv, """
                # prefix ex: <https://example.org/root#>
                # prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#>
                ID\tLabel\tParent
                ID\tA rdfs:label\tSC %
                ex:Camera\tCamera\tex:Device
                """, StandardCharsets.UTF_8);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code = Main.run(new String[] {
                "template", "export", "--source", seedTsv.toString(),
                "--format", "robot", "--project", policy.toString(),
                "--root-class", "https://example.org/root#Device", "--verify"
        }, new PrintStream(out), new PrintStream(err));

        assertEquals(0, code, "stderr: " + err + "\nstdout: " + out);
        String json = out.toString();
        assertTrue(json.contains("\"exported\" : true"), json);
        assertTrue(json.contains("\"extraction_summary\""), json);
        assertTrue(json.contains("\"verification\""), json);
        assertTrue(json.contains("Thermometer"), json);
    }

    private static Path writeReasonerProject(Path root, String projectId) throws Exception {
        Path policy = root.resolve("project.yaml");
        Files.writeString(policy, """
                plugin_version: '>=0.9.0'
                project_id: %s
                root_ontology: https://example.org/root
                interoperability:
                  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9
                  root_artifact: ontology.ttl
                  metadata: {path: ro-crate-metadata.json, format: ro-crate-1.3}
                  canonicalization: {algorithm: RDFC-1.0, hash: SHA-256, scope: root-ontology}
                reasoning:
                  reasoner: HermiT
                  owl_profile: DL
                validation:
                  required_stages: [reasoner, profile, governance, structural]
                  fail_on: error
                """.formatted(projectId), StandardCharsets.UTF_8);
        Files.writeString(root.resolve("ontology.ttl"), """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                @prefix ex: <https://example.org/root#> .
                <https://example.org/root> a owl:Ontology .
                ex:Device a owl:Class ;
                  rdfs:label "Device" ;
                  owl:disjointWith ex:Process .
                ex:Process a owl:Class ;
                  rdfs:label "Process" .
                ex:Thermometer a owl:Class ;
                  rdfs:label "Thermometer" ;
                  rdfs:subClassOf ex:Device .
                """, StandardCharsets.UTF_8);
        Files.writeString(root.resolve("ro-crate-metadata.json"), """
                {
                  "@context": "https://w3id.org/ro/crate/1.3/context",
                  "@graph": [
                    {"@id":"ro-crate-metadata.json","@type":"CreativeWork",
                     "about":{"@id":"./"},"conformsTo":{"@id":"https://w3id.org/ro/crate/1.3"}},
                    {"@id":"./","@type":"Dataset","name":"Template CLI reasoner project",
                     "description":"Template command reasoner test project.","datePublished":"2026-07-15",
                     "license":"https://www.apache.org/licenses/LICENSE-2.0","identifier":"%s",
                     "conformsTo":{"@id":"https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9"},
                     "mainEntity":{"@id":"ontology.ttl"},"hasPart":{"@id":"ontology.ttl"}},
                    {"@id":"https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9",
                     "@type":["CreativeWork","Profile"],"name":"Protégé MCP project profile"},
                    {"@id":"ontology.ttl","@type":"File","encodingFormat":"text/turtle",
                     "about":{"@id":"https://example.org/root"}},
                    {"@id":"https://example.org/root","@type":"Dataset",
                     "conformsTo":{"@id":"https://www.w3.org/TR/owl2-overview/"}}
                  ]
                }
                """.formatted(projectId), StandardCharsets.UTF_8);
        return policy;
    }

    private static Path writeProject(Path root, String projectId) throws Exception {
        Path policy = root.resolve("project.yaml");
        Files.writeString(policy, """
                plugin_version: '>=0.9.0'
                project_id: %s
                root_ontology: https://example.org/root
                interoperability:
                  profile: https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9
                  root_artifact: ontology.ttl
                  metadata: {path: ro-crate-metadata.json, format: ro-crate-1.3}
                  canonicalization: {algorithm: RDFC-1.0, hash: SHA-256, scope: root-ontology}
                validation:
                  required_stages: [profile, governance, structural]
                """.formatted(projectId), StandardCharsets.UTF_8);
        Files.writeString(root.resolve("ontology.ttl"),
                "@prefix owl: <http://www.w3.org/2002/07/owl#> .\n"
                        + "<https://example.org/root> a owl:Ontology .\n");
        Files.writeString(root.resolve("ro-crate-metadata.json"), """
                {
                  "@context": "https://w3id.org/ro/crate/1.3/context",
                  "@graph": [
                    {"@id":"ro-crate-metadata.json","@type":"CreativeWork",
                     "about":{"@id":"./"},"conformsTo":{"@id":"https://w3id.org/ro/crate/1.3"}},
                    {"@id":"./","@type":"Dataset","name":"Template CLI project",
                     "description":"Template command test project.","datePublished":"2026-07-15",
                     "license":"https://www.apache.org/licenses/LICENSE-2.0","identifier":"%s",
                     "conformsTo":{"@id":"https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9"},
                     "mainEntity":{"@id":"ontology.ttl"},"hasPart":{"@id":"ontology.ttl"}},
                    {"@id":"https://hakjuoh.github.io/protege-mcp/profiles/ontology-project/0.9",
                     "@type":["CreativeWork","Profile"],"name":"Protégé MCP project profile"},
                    {"@id":"ontology.ttl","@type":"File","encodingFormat":"text/turtle",
                     "about":{"@id":"https://example.org/root"}},
                    {"@id":"https://example.org/root","@type":"Dataset",
                     "conformsTo":{"@id":"https://www.w3.org/TR/owl2-overview/"}}
                  ]
                }
                """.formatted(projectId), StandardCharsets.UTF_8);
        return policy;
    }
}
