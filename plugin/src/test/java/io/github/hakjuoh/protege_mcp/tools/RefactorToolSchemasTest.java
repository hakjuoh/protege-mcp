package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.github.hakjuoh.protege_mcp.contracts.ToolSchemaValidator;
import io.github.hakjuoh.protege_mcp.contracts.schema.AnnotatedToolScanner;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;

class RefactorToolSchemasTest {

    @Test
    void refactorPreflightSchemaAcceptsNegativeHermitTimeoutAndUnsatisfiableClassObjects() {
        for (BuiltInTool tool : List.of(
                BuiltInTool.NORMALIZE_ANNOTATIONS,
                BuiltInTool.REFACTOR_AXIOMS,
                BuiltInTool.TRANSFER_AXIOMS,
                BuiltInTool.RENAME_ENTITIES)) {
            Map<String, Object> schema = AnnotatedToolScanner.scanOne(RefactorTools.class, tool).outputSchema();
            ToolSchemaValidator.validateTypedOutput(schema, tool.wireName() + " output");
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
                        "required", true,
                        "status", "fail",
                        "details", reasonerSummary,
                        "findings", List.of(Map.of(
                                "id", "reasoner.finding",
                                "source", "reasoner",
                                "severity", "error",
                                "message", "reasoner reported fail",
                                "details", Map.of("consistent", true, "unsatisfiable_count", 1))));
                Map<String, Object> payload = Map.of(
                        "preview", true,
                        "preflight", Map.of(
                                "gate", "error",
                                "policy_loaded", true,
                                "stages", List.of(stage)));
                assertEquals(List.of(), compiled.violations(payload),
                        () -> "unexpected violations for " + tool.wireName() + " timeout=" + timeout);
            }
        }
    }

    @Test
    void refactorPreflightSchemaAcceptsGovernanceDetailsAndPolicyEffects() {
        Map<String, Object> governanceStage = Map.of(
                "stage", "governance",
                "ran", true,
                "verdict", "warn",
                "required", true,
                "status", "warning",
                "findings", List.of(),
                "details", Map.of("violations", 2, "warnings", 2, "errors", 0));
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

        Map<String, Object> schema = AnnotatedToolScanner.scanOne(
                RefactorTools.class, BuiltInTool.REFACTOR_AXIOMS).outputSchema();
        ToolSchemaValidator.Compiled compiled = ToolSchemaValidator.compile(schema);
        assertEquals(List.of(), compiled.violations(Map.of(
                "preview", true,
                "preflight", preflight)));
    }
}
