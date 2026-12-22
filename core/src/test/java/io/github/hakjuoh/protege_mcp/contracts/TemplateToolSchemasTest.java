package io.github.hakjuoh.protege_mcp.contracts;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class TemplateToolSchemasTest {

    @Test
    void templateSchemasPassValidation() {
        for (String name : TemplateToolSchemas.NAMES) {
            Map<String, Object> input = TemplateToolSchemas.input(name, false);
            assertNotNull(input);
            assertDoesNotThrow(() -> ToolSchemaValidator.compile(input));

            Map<String, Object> inputWithPolicy = TemplateToolSchemas.input(name, true);
            assertNotNull(inputWithPolicy);
            assertDoesNotThrow(() -> ToolSchemaValidator.compile(inputWithPolicy));

            Map<String, Object> output = TemplateToolSchemas.output(name);
            assertNotNull(output);
            assertDoesNotThrow(() -> ToolSchemaValidator.validateTypedOutput(output, name + " output"));
            assertDoesNotThrow(() -> ToolSchemaValidator.compile(output));

            String desc = TemplateToolSchemas.description(name);
            assertNotNull(desc);
            assertTrue(desc.length() > 20);
        }
    }

    @Test
    void refactorPreflightSchemaAcceptsNegativeHermitTimeoutAndUnsatisfiableClassObjects() {
        for (String tool : List.of("normalize_annotations", "refactor_axioms", "transfer_axioms",
                "rename_entities")) {
            Map<String, Object> schema = RefactorToolSchemas.output(tool);
            ToolSchemaValidator.validateTypedOutput(schema, tool + " output");
            ToolSchemaValidator.Compiled compiled = ToolSchemaValidator.compile(schema);

            for (long timeout : new long[] {-1L, Long.MAX_VALUE}) {
                Map<String, Object> reasonerSummary = Map.of(
                        "status", "ISOLATED",
                        "consistent", true,
                        "unsatisfiable_count", 1,
                        "unsatisfiable_classes", Map.of(
                                "count", 1,
                                "items", List.of(Map.of(
                                        "iri", "http://example.org/C",
                                        "display", "C",
                                        "type", "Class"))),
                        "reasoner_configuration", Map.of(
                                "reasoner_id", "org.semanticweb.hermit.HermiT.reasoner.factory",
                                "configuration_timeout_ms", timeout,
                                "caveats", List.of()));
                Map<String, Object> stage = Map.of(
                        "stage", "reasoner",
                        "ran", true,
                        "verdict", "fail",
                        "findings_summary", reasonerSummary,
                        "required", true,
                        "status", "fail",
                        "findings", List.of(Map.of(
                                "id", "reasoner.finding",
                                "source", "reasoner",
                                "severity", "error",
                                "message", "reasoner reported fail",
                                "details", reasonerSummary)));
                Map<String, Object> payload = Map.of(
                        "preview", true,
                        "preflight", Map.of(
                                "gate", "error",
                                "policy_loaded", true,
                                "stages", List.of(stage)));
                assertEquals(List.of(), compiled.violations(payload),
                        () -> "unexpected violations for " + tool + " timeout=" + timeout);
            }
        }
    }

    @Test
    void operationSchemaCoversEveryKeyTheCompilerEmits() {
        String properties = """
                # prefix ex: <http://example.org/>
                ID\tType\tDomain\tRange
                ID\tTYPE\tDOMAIN\tRANGE
                ex:p\tobject_property\tex:A\tex:B
                """;
        String annotated = """
                ID\tSC %\t>A rdfs:comment
                ID\tSC %\t>A rdfs:comment
                ex:B\tex:A\tsome source
                """;
        List<Map<String, Object>> operations = new java.util.ArrayList<>();
        Map<String, String> prefixes = Map.of("ex", "http://example.org/",
                "rdfs", "http://www.w3.org/2000/01/rdf-schema#");
        for (String tsv : List.of(properties, annotated)) {
            var result = io.github.hakjuoh.protege_mcp.template.TemplateCompiler.compile(
                    io.github.hakjuoh.protege_mcp.template.RobotTemplateParser.parse(tsv, "t.tsv"),
                    prefixes);
            operations.addAll(result.operations());
        }
        assertTrue(operations.stream().anyMatch(op -> op.containsKey("domain")), "a DOMAIN op is emitted");
        assertTrue(operations.stream().anyMatch(op -> op.containsKey("range")), "a RANGE op is emitted");
        assertTrue(operations.stream().anyMatch(op -> op.containsKey("annotations")),
                "an axiom-annotation op is emitted");

        ToolSchemaValidator.Compiled compiled =
                ToolSchemaValidator.compile(TemplateToolSchemas.operationSchema());
        for (Map<String, Object> op : operations) {
            assertEquals(List.of(), compiled.violations(op), () -> "schema rejects compiler op " + op);
        }
    }

    @Test
    void preflightSchemaAcceptsGovernanceByAnnotationExamplesAxiomsAndPolicyEffects() {
        Map<String, Object> governanceSummary = Map.of(
                "violations", 2,
                "warnings", 2,
                "errors", 0,
                "audited_entities", Map.of(
                        "total", 3,
                        "by_entity_type", Map.of("Class", 3),
                        "classes", Map.of("total", 3, "defined", 1, "primitive", 2,
                                "partition_basis", "asserted_owl_equivalent_class"),
                        "basis", Map.of("ownership", "owl_declarations_in_active_ontology",
                                "axioms", "asserted_in_scope", "filtered_by_entity_types", false, "exact", true)),
                "checks", List.of(Map.ofEntries(
                        Map.entry("id", "required_annotations"),
                        Map.entry("severity", "warning"),
                        Map.entry("title", "Missing required annotations"),
                        Map.entry("count", 2),
                        Map.entry("identity_digest", "a".repeat(64)),
                        Map.entry("suggestion", "Add required annotations."),
                        Map.entry("by_entity_type", Map.of("Class", 1)),
                        Map.entry("by_annotation", List.of(Map.of(
                                "annotation", "rdfs:label",
                                "iri", "http://www.w3.org/2000/01/rdf-schema#label",
                                "audited_count", 3,
                                "present_count", 2,
                                "missing_count", 1,
                                "missing_by_entity_type", Map.of("Class", 1)))),
                        Map.entry("examples", List.of(Map.of(
                                "iri", "http://example.org/GradientBoostingAlgorithm",
                                "type", "Class",
                                "display", "GradientBoostingAlgorithm"))),
                        Map.entry("axioms", List.of(Map.of(
                                "axiom_type", "SubClassOf",
                                "rendering", "A SubClassOf B"))),
                        Map.entry("details", List.of("GradientBoostingAlgorithm missing rdfs:label")))));
        Map<String, Object> governanceStage = Map.of(
                "stage", "governance",
                "ran", true,
                "verdict", "warn",
                "findings_summary", governanceSummary,
                "required", true,
                "status", "warning",
                "findings", List.of(),
                "details", governanceSummary);
        Map<String, Object> preflight = Map.of(
                "gate", "pass",
                "policy_loaded", true,
                "graph_mode", "auto",
                "stages", List.of(governanceStage),
                "findings", List.of(),
                "artifacts", List.of(),
                "policy_effects", List.of(Map.of(
                        "rule", "validation.structural.disabled",
                        "effect", "skipped",
                        "items", List.of("redundant_subclass_axiom"),
                        "reason", "Disabled in project.yaml")));

        ToolSchemaValidator.Compiled preflightSchema =
                ToolSchemaValidator.compile(TemplateToolSchemas.preflightSchema());
        assertEquals(List.of(), preflightSchema.violations(preflight));

        ToolSchemaValidator.Compiled refactorSchema =
                ToolSchemaValidator.compile(RefactorToolSchemas.output("refactor_axioms"));
        assertEquals(List.of(), refactorSchema.violations(Map.of(
                "preview", true,
                "preflight", preflight)));
    }
}
