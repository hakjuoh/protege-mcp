package io.github.hakjuoh.protege_mcp.contracts;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.github.hakjuoh.protege_mcp.contracts.api.ChangeSetOutputRecords;
import io.github.hakjuoh.protege_mcp.contracts.api.TemplateToolApi;
import io.github.hakjuoh.protege_mcp.contracts.schema.AnnotatedToolScanner;
import io.github.hakjuoh.protege_mcp.contracts.schema.RecordSchemaGenerator;
import io.github.hakjuoh.protege_mcp.contracts.schema.SchemaViews;

class TemplateToolSchemasTest {

    @Test
    void templateSchemasPassValidation() {
        var baseSpecs = AnnotatedToolScanner.scan(TemplateToolApi.class, SchemaViews.Base.class);
        var liveSpecs = AnnotatedToolScanner.scan(TemplateToolApi.class, SchemaViews.DynamicPolicy.class);
        assertEquals(3, baseSpecs.size());
        assertEquals(3, liveSpecs.size());
        for (int i = 0; i < baseSpecs.size(); i++) {
            var base = baseSpecs.get(i);
            var live = liveSpecs.get(i);
            assertNotNull(base.inputSchema());
            assertDoesNotThrow(() -> ToolSchemaValidator.compile(base.inputSchema()));
            assertDoesNotThrow(() -> ToolSchemaValidator.compile(live.inputSchema()));
            assertDoesNotThrow(() -> ToolSchemaValidator.validateTypedOutput(
                    live.outputSchema(), live.name() + " output"));
            assertDoesNotThrow(() -> ToolSchemaValidator.compile(live.outputSchema()));
            assertTrue(live.description().length() > 20);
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

        ToolSchemaValidator.Compiled compiled = ToolSchemaValidator.compile(
                RecordSchemaGenerator.objectSchema(ChangeSetOutputRecords.ChangeOperationOutput.class));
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

        ToolSchemaValidator.Compiled preflightSchema = ToolSchemaValidator.compile(
                RecordSchemaGenerator.objectSchema(ChangeSetOutputRecords.PreflightOutput.class));
        assertEquals(List.of(), preflightSchema.violations(preflight));
    }
}
