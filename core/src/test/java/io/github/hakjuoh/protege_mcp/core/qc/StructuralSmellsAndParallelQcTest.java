package io.github.hakjuoh.protege_mcp.core.qc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.semanticweb.HermiT.ReasonerFactory;

import io.github.hakjuoh.protege_mcp.core.release.ReleaseReports;
import io.github.hakjuoh.protege_mcp.core.workspace.FilesystemProjectWorkspace;

class StructuralSmellsAndParallelQcTest {

    @TempDir
    Path temp;

    @Test
    @SuppressWarnings("unchecked")
    void policyIncludeQualitySmellsEvaluatesAllSmellsAndRespectsDisabledAndOverrides() throws Exception {
        Path project = temp.resolve("smells-project");
        Files.createDirectories(project.resolve(".protege-mcp"));

        // Ontology intentionally triggers placeholder_definition and vacuous_axiom
        Files.writeString(project.resolve("onto.ttl"), """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                @prefix skos: <http://www.w3.org/2004/02/skos/core#> .
                @prefix ex: <https://example.org/smells#> .

                <https://example.org/smells> a owl:Ontology .

                ex:Widget a owl:Class ;
                    rdfs:label "Widget"@en ;
                    skos:definition "TODO"@en .

                ex:relates a owl:ObjectProperty ;
                    rdfs:label "relates"@en ;
                    skos:definition "Relates two entities."@en ;
                    rdfs:domain owl:Thing ;
                    rdfs:range owl:Thing .
                """);

        Path policyFile = project.resolve(".protege-mcp/project.yaml");
        Files.writeString(policyFile, """
                plugin_version: ">=0.9.0"
                project_id: smells-test
                root_ontology: https://example.org/smells
                project_root: .
                workspace:
                  files: [onto.ttl]
                  ontologies:
                    - iri: https://example.org/smells
                      documents: [onto.ttl]
                validation:
                  required_stages: [structural]
                  fail_on: warning
                  structural:
                    include_quality_smells: true
                    disabled:
                      - missing_ontology_metadata
                    severity_overrides:
                      placeholder_definition: error
                """);

        FilesystemProjectWorkspace workspace = new FilesystemProjectWorkspace(policyFile);
        HeadlessProjectQcService.Result res = HeadlessProjectQcService.run(
                workspace, new ReasonerFactory(), 25, LocalDate.of(2026, 12, 29));

        Map<String, Object> out = res.output();
        assertEquals("fail", out.get("gate"));

        List<Map<String, Object>> stages = (List<Map<String, Object>>) out.get("stages");
        Map<String, Object> structural = stages.stream()
                .filter(s -> "structural".equals(s.get("stage")))
                .findFirst().orElseThrow();
        Map<String, Object> details = (Map<String, Object>) structural.get("details");
        List<Map<String, Object>> checks = (List<Map<String, Object>>) details.get("checks");

        // placeholder_definition ran via include_quality_smells and was promoted to error
        assertTrue(checks.stream().anyMatch(c ->
                "placeholder_definition".equals(c.get("id")) && "error".equals(c.get("severity"))));
        // vacuous_axiom ran automatically at its default 'info' severity (not coerced to 'warn')
        assertTrue(checks.stream().anyMatch(c ->
                "vacuous_axiom".equals(c.get("id")) && "info".equals(c.get("severity"))));
        // disabled smell was skipped
        assertFalse(checks.stream().anyMatch(c -> "missing_ontology_metadata".equals(c.get("id"))));

        // policy_effects records validation.structural.include_quality_smells
        List<Map<String, Object>> effects = (List<Map<String, Object>>) out.get("policy_effects");
        assertNotNull(effects);
        assertTrue(effects.stream().anyMatch(e ->
                "validation.structural.include_quality_smells".equals(e.get("rule"))));

        // Explicit call-level override includeQualitySmells=false suppresses non-overridden smells
        HeadlessProjectQcService.Result suppressed = HeadlessProjectQcService.run(
                workspace, new ReasonerFactory(), 25, LocalDate.of(2026, 12, 29),
                new HeadlessProjectQcService.Options(GraphMode.AUTO, false, 1, false));
        List<Map<String, Object>> supStages = (List<Map<String, Object>>) suppressed.output().get("stages");
        Map<String, Object> supStruct = supStages.stream()
                .filter(s -> "structural".equals(s.get("stage")))
                .findFirst().orElseThrow();
        List<Map<String, Object>> supChecks =
                (List<Map<String, Object>>) ((Map<String, Object>) supStruct.get("details")).get("checks");
        assertFalse(supChecks.stream().anyMatch(c -> "vacuous_axiom".equals(c.get("id"))));
    }

    @Test
    @SuppressWarnings("unchecked")
    void parallelStageExecutionMatchesSequentialDeterministicallyAndRendersAllReportFormats() throws Exception {
        Path project = temp.resolve("parallel-project");
        Files.createDirectories(project.resolve(".protege-mcp"));
        Files.createDirectories(project.resolve("quality/invariants"));
        Files.createDirectories(project.resolve("cqs"));
        Files.createDirectories(project.resolve("tests/pos"));
        Files.createDirectories(project.resolve("tests/neg"));

        Files.writeString(project.resolve("onto.ttl"), """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
                @prefix skos: <http://www.w3.org/2004/02/skos/core#> .
                @prefix ex: <https://example.org/par#> .

                <https://example.org/par> a owl:Ontology .
                skos:definition a owl:AnnotationProperty .

                ex:Widget a owl:Class ;
                    rdfs:label "Widget"@en ;
                    skos:definition "A physical widget."@en ;
                    owl:disjointWith ex:Batch .

                ex:Batch a owl:Class ;
                    rdfs:label "Batch"@en ;
                    skos:definition "A production batch."@en .

                ex:w1 a owl:NamedIndividual, ex:Widget ;
                    rdfs:label "Widget 1"@en .
                """);

        Files.writeString(project.resolve("quality/invariants/no-deprecated.rq"), """
                # id: no-deprecated
                # severity: error
                # message: No deprecated classes allowed
                PREFIX owl: <http://www.w3.org/2002/07/owl#>
                SELECT ?s WHERE { ?s owl:deprecated true }
                """);

        Files.writeString(project.resolve("quality/shapes.ttl"), """
                @prefix sh: <http://www.w3.org/ns/shacl#> .
                @prefix ex: <https://example.org/par#> .
                ex:WidgetShape a sh:NodeShape ;
                    sh:targetClass ex:Widget .
                """);

        Files.writeString(project.resolve("cqs/CQ-01.rq"), """
                # id: CQ-01
                # text: Find widgets
                # expected: nonEmpty
                PREFIX ex: <https://example.org/par#>
                SELECT ?w WHERE { ?w a ex:Widget }
                """);

        Files.writeString(project.resolve("tests/pos/data.ttl"), """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                @prefix ex: <https://example.org/par#> .
                ex:w2 a owl:NamedIndividual, ex:Widget .
                """);
        Files.writeString(project.resolve("tests/pos/CQ-P1.rq"), """
                # id: CQ-P1
                # text: Positive fixture widget present
                # expected: nonEmpty
                PREFIX ex: <https://example.org/par#>
                SELECT ?w WHERE { ?w a ex:Widget }
                """);

        Files.writeString(project.resolve("tests/neg/conflict.ttl"), """
                @prefix owl: <http://www.w3.org/2002/07/owl#> .
                @prefix ex: <https://example.org/par#> .
                ex:bad a owl:NamedIndividual, ex:Widget, ex:Batch .
                """);

        Path policyFile = project.resolve(".protege-mcp/project.yaml");
        Files.writeString(policyFile, """
                plugin_version: ">=0.9.0"
                project_id: parallel-test
                root_ontology: https://example.org/par
                project_root: .
                workspace:
                  files: [onto.ttl]
                  ontologies:
                    - iri: https://example.org/par
                      documents: [onto.ttl]
                reasoning:
                  reasoner: HermiT
                  owl_profile: DL
                validation:
                  required_stages: [reasoner, profile, structural, invariants, cqs, shacl, test_suites, conflict_suites]
                  fail_on: error
                  invariants:
                    paths: [quality/invariants/*.rq]
                  shacl:
                    paths: [quality/shapes.ttl]
                  competency_questions:
                    convention: robot-sparql-dir
                    path: cqs
                  test_suites:
                    suites:
                      - id: pos-1
                        data_paths: [tests/pos/data.ttl]
                        cq_convention: robot-sparql-dir
                        cq_path: tests/pos
                        tier: release
                  conflict_suites:
                    suites:
                      - id: neg-1
                        path: tests/neg/conflict.ttl
                        expected_failure: inconsistent
                        tier: release
                """);

        FilesystemProjectWorkspace workspace = new FilesystemProjectWorkspace(policyFile);
        HeadlessProjectQcService.Result seq = HeadlessProjectQcService.run(
                workspace, new ReasonerFactory(), 25, LocalDate.of(2026, 12, 29),
                new HeadlessProjectQcService.Options(GraphMode.AUTO, false, 1));
        HeadlessProjectQcService.Result par = HeadlessProjectQcService.run(
                workspace, new ReasonerFactory(), 25, LocalDate.of(2026, 12, 29),
                new HeadlessProjectQcService.Options(GraphMode.AUTO, false, 4));

        assertEquals("pass", seq.output().get("gate"), () -> seq.output().toString());
        assertEquals("pass", par.output().get("gate"), () -> par.output().toString());

        List<String> seqStageOrder = ((List<Map<String, Object>>) seq.output().get("stages")).stream()
                .map(s -> String.valueOf(s.get("stage"))).toList();
        List<String> parStageOrder = ((List<Map<String, Object>>) par.output().get("stages")).stream()
                .map(s -> String.valueOf(s.get("stage"))).toList();
        assertEquals(seqStageOrder, parStageOrder);
        assertEquals(seq.output().get("findings"), par.output().get("findings"));

        // Single-run multi-format report projection
        Map<String, String> reports = ReleaseReports.renderProjectReports(
                par.report(), par.output(),
                List.of("json", "markdown", "junit", "sarif"),
                "onto.ttl", 100);
        assertEquals(List.of("json", "markdown", "junit", "sarif"), List.copyOf(reports.keySet()));
        assertTrue(reports.get("json").contains("\"gate\""));
        assertTrue(reports.get("markdown").contains("# Project QC: pass"));
        assertTrue(reports.get("junit").contains("<testsuites"));
        assertTrue(reports.get("sarif").contains("sarif-2.1.0"));

        assertThrows(IllegalArgumentException.class, () ->
                ReleaseReports.normalizeProjectReportFormats(List.of("xml")));
    }
}
