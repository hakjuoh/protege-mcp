package io.github.hakjuoh.protege_mcp.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

import org.junit.jupiter.api.Test;

/**
 * Method-level tests for {@link McpServerView}.
 *
 * <p>{@code McpServerView} extends Protégé's {@code AbstractOWLViewComponent} (a Swing component)
 * and every instance method touches Swing fields, so instances cannot be constructed headless
 * without {@link java.awt.HeadlessException}. This test therefore exercises the pure, side-effect
 * free private {@code static} helpers ({@code mask}, {@code fmtDateTime}) and the class-level
 * constants ({@code CLIENT_COLUMNS}, {@code COL_CLIENT_ID}, {@code TS_FORMAT}) via reflection.
 * These are the only parts of the class that are deterministic and safe to run without an AWT
 * display / OSGi runtime; the Swing-lifecycle and controller-interaction methods are runtime-only.
 */
class McpServerViewTest {

    /** The six-bullet mask literal used by {@code McpServerView.mask}. */
    private static final String BULLETS = "••••••";

    // ---- reflection helpers -------------------------------------------------

    private static String invokeMask(String token) throws Exception {
        Method m = McpServerView.class.getDeclaredMethod("mask", String.class);
        m.setAccessible(true);
        return (String) m.invoke(null, token);
    }

    /** Expected rendering of an epoch-millis value using the class's own zone + pattern. */
    private static String expectedFormat(long millis) {
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
        return Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
                .toLocalDateTime().format(fmt);
    }

    // ---- mask() -------------------------------------------------------------

    @Test
    void maskNullReturnsSixBullets() throws Exception {
        assertEquals(BULLETS, invokeMask(null), "null token should mask to six bullets");
    }

    @Test
    void maskEmptyReturnsSixBullets() throws Exception {
        assertEquals(BULLETS, invokeMask(""), "empty token (length 0 <= 6) masks to six bullets");
    }

    @Test
    void maskThreeCharReturnsSixBullets() throws Exception {
        assertEquals(BULLETS, invokeMask("123"), "3-char token (<= 6) masks to six bullets");
    }

    @Test
    void maskExactlySixCharReturnsSixBullets() throws Exception {
        assertEquals(BULLETS, invokeMask("123456"),
                "6-char token is the boundary (length <= 6) and masks to six bullets");
    }

    @Test
    void maskSevenCharShowsFirstThreeAndLastThree() throws Exception {
        assertEquals("123" + BULLETS + "567", invokeMask("1234567"),
                "7-char token is the first length > 6 and keeps first 3 + last 3");
    }

    @Test
    void maskTenCharShowsFirstThreeAndLastThree() throws Exception {
        assertEquals("012" + BULLETS + "789", invokeMask("0123456789"),
                "10-char token keeps first 3 + last 3 around the bullets");
    }

    @Test
    void maskLongTokenKeepsOnlyEndpoints() throws Exception {
        String token = "abcdefghijklmnopqrstuvwxyz";
        assertEquals("abc" + BULLETS + "xyz", invokeMask(token),
                "long token exposes only first and last three characters");
    }

    @Test
    void fmtDateTimeFormattingMatchesSystemZoneRendering() {
        long millis = 1_000_000_000_000L;
        assertEquals(expectedFormat(0L), ServerViewText.fmtDateTime(0L));
        assertEquals(expectedFormat(millis), ServerViewText.fmtDateTime(millis));
        assertTrue(ServerViewText.fmtDateTime(millis).matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}"));
        assertNotNull(ServerViewText.TS_FORMAT);
    }

    @Test
    void setTextIfChangedPreservesTextSelectionWhenUnchanged() {
        javax.swing.JTextField field = new javax.swing.JTextField("http://127.0.0.1:8080/mcp");
        field.select(7, 16);
        assertEquals(false, McpServerView.setTextIfChanged(field, "http://127.0.0.1:8080/mcp"));
        assertEquals(7, field.getSelectionStart());
        assertEquals(16, field.getSelectionEnd());

        assertTrue(McpServerView.setTextIfChanged(field, "http://127.0.0.1:9090/mcp"));
        assertEquals("http://127.0.0.1:9090/mcp", field.getText());
    }

    @Test
    void connectCommandIncludesBearerHeaderOnlyWhenRequired() {
        assertEquals("claude mcp add --transport http protege http://127.0.0.1:8123/mcp",
                ServerViewText.connectCommand("http://127.0.0.1:8123/mcp", null, false, "secret"));
        assertEquals("claude mcp add --transport http protege http://127.0.0.1:8123/mcp"
                        + " --header \"Authorization: Bearer secret\"",
                ServerViewText.connectCommand("http://127.0.0.1:8123/mcp", null, true, "secret"));
    }
}
