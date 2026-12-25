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
