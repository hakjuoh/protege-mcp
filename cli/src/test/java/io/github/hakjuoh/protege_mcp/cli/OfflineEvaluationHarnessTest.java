package io.github.hakjuoh.protege_mcp.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

class OfflineEvaluationHarnessTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void offlineEvaluationIsDeterministicAndQuantifiesMcpAndProfileGains(@TempDir Path temp)
            throws Exception {
        Path fixtures = Path.of("evaluation", "fixtures").toAbsolutePath().normalize();
        if (!java.nio.file.Files.isDirectory(fixtures)) {
            fixtures = Path.of("..", "evaluation", "fixtures").toAbsolutePath().normalize();
        }
        Path firstOut = temp.resolve("eval-1.json");
        Path secondOut = temp.resolve("eval-2.json");

        OfflineEvaluationHarness.main(new String[] {
                "--fixtures", fixtures.toString(), "--out", firstOut.toString() });
        OfflineEvaluationHarness.main(new String[] {
                "--fixtures", fixtures.toString(), "--out", secondOut.toString() });

        String json1 = java.nio.file.Files.readString(firstOut);
        String json2 = java.nio.file.Files.readString(secondOut);
        assertEquals(json1, json2, "Repeated offline evaluation runs must be byte-identical");

        @SuppressWarnings("unchecked")
        Map<String, Object> report = JSON.readValue(json1, Map.class);
        assertEquals(true, report.get("offline"));
        @SuppressWarnings("unchecked")
        Map<String, Map<String, Object>> conditions =
                (Map<String, Map<String, Object>>) report.get("conditions");

        Map<String, Object> raw = conditions.get("raw_owl_baseline");
        Map<String, Object> full = conditions.get("mcp_full");
        Map<String, Object> authoring = conditions.get("mcp_authoring");
        Map<String, Object> qcOnly = conditions.get("mcp_qc_only");

        assertTrue(num(full, "accuracy") > num(raw, "accuracy"), report::toString);
        assertTrue(num(full, "f1") > num(raw, "f1"), report::toString);
        assertTrue(num(raw, "eer") > 0.0, report::toString);
        assertTrue(num(raw, "lir") > 0.0, report::toString);

        for (Map<String, Object> mcp : java.util.List.of(full, authoring, qcOnly)) {
            assertEquals(1.0, num(mcp, "accuracy"), 1e-6, report::toString);
            assertEquals(1.0, num(mcp, "f1"), 1e-6, report::toString);
            assertEquals(0.0, num(mcp, "eer"), 1e-6, report::toString);
            assertEquals(0.0, num(mcp, "lir"), 1e-6, report::toString);
            assertEquals(1.0, num(mcp, "qc_pass_rate"), 1e-6, report::toString);
        }

        // Per-session tool-profile negotiation measurably shrinks advertised schema tokens.
        assertTrue(intVal(qcOnly, "advertised_tools") < intVal(authoring, "advertised_tools"));
        assertTrue(intVal(authoring, "advertised_tools") < intVal(full, "advertised_tools"));
        assertTrue(intVal(qcOnly, "schema_token_estimate")
                < intVal(authoring, "schema_token_estimate"));
        assertTrue(intVal(authoring, "schema_token_estimate")
                < intVal(full, "schema_token_estimate"));
    }

    private static double num(Map<String, Object> map, String key) {
        return ((Number) map.get(key)).doubleValue();
    }

    private static int intVal(Map<String, Object> map, String key) {
        return ((Number) map.get(key)).intValue();
    }
}
