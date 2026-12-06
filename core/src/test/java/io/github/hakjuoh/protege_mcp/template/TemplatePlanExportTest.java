package io.github.hakjuoh.protege_mcp.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

class TemplatePlanExportTest {

    @Test
    void computesDeterministicPlanFingerprintAndBoundsInlineOperationsWhenArtifactWritten()
            throws Exception {
        StringBuilder tsv = new StringBuilder("ID\tLabel\nID\tLABEL\n");
        for (int i = 0; i < 120; i++) {
            tsv.append("ex:C").append(i).append("\tLabel ").append(i).append('\n');
        }
        TemplateDocument doc = RobotTemplateParser.parse(tsv.toString(), "terms.tsv");
        TemplateCompiler.Result compiled = TemplateCompiler.compile(doc, Map.of("ex", "http://example.org/"));
        assertTrue(compiled.success());
        assertTrue(compiled.operations().size() > TemplatePlanExport.MAX_INLINE_OPERATIONS_WITH_ARTIFACT);

        TemplatePlanExport.Prepared first = TemplatePlanExport.prepare(
                "terms.tsv", doc.profile(), doc.templateDigest(), compiled, true);
        TemplatePlanExport.Prepared second = TemplatePlanExport.prepare(
                "terms.tsv", doc.profile(), doc.templateDigest(), compiled, true);
        assertEquals(first.planFingerprint(), second.planFingerprint());
        assertEquals(64, first.planFingerprint().length());
        assertTrue(first.operationsTruncated());
        assertEquals(TemplatePlanExport.MAX_INLINE_OPERATIONS_WITH_ARTIFACT, first.inlineOperations().size());
        assertNotNull(first.artifactBytes());

        JsonNode artifact = new ObjectMapper().readTree(first.artifactBytes());
        assertEquals(first.planFingerprint(), artifact.get("plan_fingerprint").asText());
        assertEquals(compiled.operations().size(), artifact.get("operations").size());

        TemplatePlanExport.Prepared dryRun = TemplatePlanExport.prepare(
                "terms.tsv", doc.profile(), doc.templateDigest(), compiled, false);
        assertFalse(dryRun.operationsTruncated());
        assertEquals(compiled.operations().size(), dryRun.inlineOperations().size());
    }
}
