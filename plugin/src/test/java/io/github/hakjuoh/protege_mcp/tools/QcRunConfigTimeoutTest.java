package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;

import io.github.hakjuoh.protege_mcp.core.qc.GraphMode;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;

/** Tightening the budget (apply_changes verify, preview_change_set timeout_ms) must change only the budget. */
class QcRunConfigTimeoutTest {

    @Test
    void withTimeoutKeepsPolicyGraphModeCqTierAndObfuscation() {
        ProjectPolicy policy = ProjectPolicy.notFound();
        QcRunConfig governed = QcRunConfig.legacy(Map.of())
                .withPipelineOptions(GraphMode.ENTAILED, "provisional", true, policy);

        QcRunConfig tightened = governed.withTimeout(1_000);

        assertEquals(1_000, tightened.timeout);
        assertSame(policy, tightened.policy, "test_suites/conflict_suites need the policy");
        assertEquals("provisional", tightened.cqTier);
        assertEquals(GraphMode.ENTAILED, tightened.graphMode, "the policy graph mode is not reset to AUTO");
        assertTrue(tightened.obfuscate);
    }

    @Test
    void withTimeoutKeepsImportReportCapture() {
        QcRunConfig captured = QcRunConfig.legacy(Map.of()).withImportReportCapture();
        assertTrue(captured.withTimeout(500).captureImportReport);
    }
}
