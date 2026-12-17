package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** The legacy cqs stage must not pass cleanly over CQs it could not load. */
class QcCqLoadWarningsTest {

    @Test
    void skippedCqsAreReportedAndDowngradeACleanPass() {
        QcStageResult pass = new QcStageResult("cqs", true, "pass", Map.of("total", 1), null);

        QcStageResult out = QcSuiteTools.withCqLoadWarnings(pass,
                List.of("CQ-2.rq: unsupported graph_mode 'x'"));

        assertEquals("warn", out.verdict);
        List<?> skipped = (List<?>) out.summary.get("skipped");
        assertEquals(1, skipped.size());
        assertEquals("CQ-2.rq", ((Map<?, ?>) skipped.get(0)).get("source"));
        assertEquals("unsupported graph_mode 'x'", ((Map<?, ?>) skipped.get(0)).get("reason"));
        assertEquals(1, out.summary.get("total"));
        assertTrue(out.reason.contains("could not be loaded"), out.reason);
    }

    @Test
    void failuresStayFailuresAndNothingSkippedIsUntouched() {
        QcStageResult fail = new QcStageResult("cqs", true, "fail", Map.of(), null);
        assertEquals("fail", QcSuiteTools.withCqLoadWarnings(fail, List.of("a: b")).verdict);
        QcStageResult pass = new QcStageResult("cqs", true, "pass", Map.of(), null);
        assertSame(pass, QcSuiteTools.withCqLoadWarnings(pass, List.of()));
        QcStageResult skippedStage = QcStageResult.skipped("cqs", "none");
        assertSame(skippedStage, QcSuiteTools.withCqLoadWarnings(skippedStage, List.of("a: b")));
    }
}
