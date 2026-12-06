package io.github.hakjuoh.protege_mcp.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

class TemplateDiagnosticsTest {

    @Test
    void renderBoundedCapsCountAndTruncatesOversizedFields() {
        List<TemplateDiagnostic> small = List.of(
                TemplateDiagnostic.error("bad_id", "Bad ID", 2, 1, "ID", "ID", "foo"));
        TemplateDiagnostics.Rendered ok = TemplateDiagnostics.renderBounded(small);
        assertFalse(ok.truncated());
        assertEquals(1, ok.diagnostics().size());

        List<TemplateDiagnostic> many = new ArrayList<>();
        for (int i = 0; i < TemplateLimits.MAX_DIAGNOSTICS + 50; i++) {
            many.add(TemplateDiagnostic.error("e" + i, "msg", i + 1, 1, "H", "D", "v"));
        }
        TemplateDiagnostics.Rendered capped = TemplateDiagnostics.renderBounded(many);
        assertTrue(capped.truncated());
        assertEquals(TemplateLimits.MAX_DIAGNOSTICS, capped.diagnostics().size());

        String longValue = "x".repeat(TemplateDiagnostics.MAX_TEXT_CHARS + 500);
        TemplateDiagnostics.Rendered longField = TemplateDiagnostics.renderBounded(List.of(
                TemplateDiagnostic.error("long_val", longValue, 2, 1, longValue, longValue, longValue)));
        assertTrue(longField.truncated());
        assertEquals(TemplateDiagnostics.MAX_TEXT_CHARS,
                String.valueOf(longField.diagnostics().get(0).get("message")).length());
        assertEquals(TemplateDiagnostics.MAX_TEXT_CHARS,
                String.valueOf(longField.diagnostics().get(0).get("raw_value")).length());
    }
}
