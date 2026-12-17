package io.github.hakjuoh.protege_mcp.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;

import io.github.hakjuoh.protege_mcp.core.auth.ToolProfile;

/**
 * Headless unit tests for the pure text/format helpers in {@link ServerViewText}. This test lives in
 * the same package to reach the package-private class and its static members.
 */
class ServerViewTextTest {

    private static final String SIX_BULLETS = "••••••";

    @Test
    void maskNullReturnsSixBullets() {
        assertEquals(SIX_BULLETS, ServerViewText.mask(null));
        assertEquals(6, ServerViewText.mask(null).length());
    }

    @Test
    void maskEmptyReturnsSixBullets() {
        assertEquals(SIX_BULLETS, ServerViewText.mask(""));
    }

    @Test
    void maskTokenOfLengthSixReturnsSixBullets() {
        // length == 6 is the boundary: still fully masked, no first/last-3 reveal.
        String token = "abcdef";
        assertEquals(6, token.length());
        assertEquals(SIX_BULLETS, ServerViewText.mask(token));
    }

    @Test
    void maskShortTokenReturnsSixBullets() {
        assertEquals(SIX_BULLETS, ServerViewText.mask("ab"));
        assertEquals(SIX_BULLETS, ServerViewText.mask("abcde"));
    }

    @Test
    void maskLongTokenRevealsFirstAndLastThree() {
        assertEquals("abc" + SIX_BULLETS + "hij", ServerViewText.mask("abcdefghij"));
    }

    @Test
    void maskLongTokenMiddleIsAlwaysSixBullets() {
        // Regardless of overall token length (>6), the masked middle is exactly six bullets.
        String masked = ServerViewText.mask("0123456789abcdefghijABCDEFGHIJ");
        assertEquals("012" + SIX_BULLETS + "HIJ", masked);
        String middle = masked.substring(3, masked.length() - 3);
        assertEquals(SIX_BULLETS, middle);
        assertEquals(6, middle.length());
    }

    @Test
    void maskSevenCharTokenIsShortestRevealingCase() {
        // length 7 is the first length that exceeds 6 and thus reveals ends.
        assertEquals("abc" + SIX_BULLETS + "efg", ServerViewText.mask("abcdefg"));
    }

    @Test
    void tsFormatRendersExactPattern() {
        // Literal, timezone-agnostic check on a fixed local date-time: a change to the TS_FORMAT
        // pattern is caught here (a round-trip that reads TS_FORMAT on both sides could not).
        assertEquals("2020-09-13 12:26:40",
                LocalDateTime.of(2020, 9, 13, 12, 26, 40).format(ServerViewText.TS_FORMAT));
    }

    @Test
    void fmtDateTimeProducesNineteenCharPattern() {
        // yyyy-MM-dd HH:mm:ss is exactly 19 chars; timezone-agnostic length check.
        String formatted = ServerViewText.fmtDateTime(1_600_000_000_000L);
        assertEquals(19, formatted.length());
    }

    @Test
    void fmtDateTimeHasSeparatorsAtExpectedPositions() {
        String formatted = ServerViewText.fmtDateTime(1_600_000_000_000L);
        // yyyy-MM-dd HH:mm:ss
        assertEquals('-', formatted.charAt(4));
        assertEquals('-', formatted.charAt(7));
        assertEquals(' ', formatted.charAt(10));
        assertEquals(':', formatted.charAt(13));
        assertEquals(':', formatted.charAt(16));
    }

    @Test
    void fmtDateTimeDigitPositionsAreDigits() {
        String formatted = ServerViewText.fmtDateTime(1_600_000_000_000L);
        int[] digitPositions = {0, 1, 2, 3, 5, 6, 8, 9, 11, 12, 14, 15, 17, 18};
        for (int pos : digitPositions) {
            assertTrue(Character.isDigit(formatted.charAt(pos)),
                    "expected digit at position " + pos + " in \"" + formatted + "\"");
        }
    }

    @Test
    void tsFormatRendersExactPatternAtEpoch() {
        // A second fixed value so the exact pattern is pinned independently of any single date.
        assertEquals("1970-01-01 00:00:00",
                LocalDateTime.of(1970, 1, 1, 0, 0, 0).format(ServerViewText.TS_FORMAT));
    }

    @Test
    void connectCommandBuildsFullCommand() {
        assertEquals("claude mcp add --transport http protege http://localhost:8123/mcp",
                ServerViewText.connectCommand("http://localhost:8123/mcp"));
    }

    @Test
    void connectCommandAlwaysHasFixedPrefix() {
        String prefix = "claude mcp add --transport http protege ";
        assertTrue(ServerViewText.connectCommand("http://example/mcp").startsWith(prefix));
        assertTrue(ServerViewText.connectCommand("").startsWith(prefix));
    }

    @Test
    void connectCommandAppendsUrlVerbatimAndQuotesShellMetacharacters() {
        String prefix = "claude mcp add --transport http protege ";
        // A plain URL is appended verbatim.
        String plain = "https://host:9999/some/path";
        assertEquals(prefix + plain, ServerViewText.connectCommand(plain));
        // A URL with a space, '?' or '&' is quoted, but its text is otherwise untouched.
        String url = "https://host:9999/some/weird path?q=1&x=2";
        String cmd = ServerViewText.connectCommand(url);
        assertEquals(prefix + "\"" + url + "\"", cmd);
        assertEquals(url, cmd.substring(prefix.length() + 1, cmd.length() - 1));
    }

    @Test
    void connectCommandQuotesBracketedIpv6Urls() {
        // zsh (macOS default) treats [::1] as a glob character class and aborts the pasted
        // command with "no matches found" unless the URL is quoted.
        assertEquals("claude mcp add --transport http protege \"http://[::1]:8123/mcp\"",
                ServerViewText.connectCommand("http://[::1]:8123/mcp"));
    }

    // ---- statusLine -----------------------------------------------------------------------------

    @Test
    void statusLineRunningIsPlainRegardlessOfError() {
        // While running, a previous error does not belong in the status: lastError describes why
        // the server is NOT running.
        assertEquals("MCP server: RUNNING", ServerViewText.statusLine(true, null));
        assertEquals("MCP server: RUNNING", ServerViewText.statusLine(true, "old failure"));
    }

    @Test
    void statusLineStoppedIsPlain() {
        // A user-initiated stop reads exactly the same: no "by Stop" attribution, no lecture —
        // the state is simply "stopped".
        assertEquals("MCP server: stopped", ServerViewText.statusLine(false, null));
    }

    @Test
    void statusLineStoppedAppendsLastError() {
        assertEquals("MCP server: stopped  (last error: bind failed)",
                ServerViewText.statusLine(false, "bind failed"));
    }

    // ---- connectionLine -------------------------------------------------------------------------

    private static final String DIRECT = "http://127.0.0.1:54321/mcp";

    @Test
    void connectionLineEmptyWhileStopped() {
        assertEquals("", ServerViewText.connectionLine(false, true, "http://x/mcp", true,
                DIRECT, false, 8123));
        assertEquals("", ServerViewText.connectionLine(false, false, null, false, DIRECT, true, 8123));
    }

    @Test
    void connectionLineBrokerConnectedNamesTheDirectEndpoint() {
        // In broker mode the Endpoint URL field shows the broker's URL, so this line is the only
        // place the window's own (direct) URL is visible.
        assertEquals("Shared broker: connected — this window direct: " + DIRECT,
                ServerViewText.connectionLine(true, true, "http://127.0.0.1:8123/mcp", true,
                        DIRECT, false, 0));
    }

    @Test
    void connectionLineBrokerDownNamesTheOutageAndTheWayBack() {
        String line = ServerViewText.connectionLine(true, true, null, true, DIRECT, false, 0);
        assertTrue(line.contains("Broker is down"), "the outage must be unmissable: " + line);
        assertTrue(line.contains("press Start"), "must point at the relaunch action: " + line);
        assertTrue(line.contains(DIRECT), "must say this window keeps serving directly: " + line);
    }

    // ---- brokerDown -----------------------------------------------------------------------------

    @Test
    void brokerDownOnlyWhileRunningBrokerManagedWithoutAUrl() {
        assertTrue(ServerViewText.brokerDown(true, true, null));
        assertFalse(ServerViewText.brokerDown(true, true, "http://127.0.0.1:8123/mcp"),
                "a reachable broker is not an outage");
        assertFalse(ServerViewText.brokerDown(true, false, null),
                "a standalone window has no broker to lose");
        assertFalse(ServerViewText.brokerDown(false, true, null),
                "a stopped window shows the plain stopped state, not a broker outage");
    }

    @Test
    void connectionLineStandaloneWhenBrokerPreferredNamesTheDetachment() {
        assertEquals("Standalone (not attached to the shared broker)",
                ServerViewText.connectionLine(true, false, null, true, DIRECT, false, 8123));
    }

    @Test
    void connectionLineStandaloneWhenBrokerNotPreferredIsPlain() {
        assertEquals("Standalone",
                ServerViewText.connectionLine(true, false, null, false, DIRECT, false, 8123));
    }

    @Test
    void connectionLineStandaloneNamesThePortFallback() {
        String line = ServerViewText.connectionLine(true, false, null, false, DIRECT, true, 8123);
        assertEquals("Standalone — configured port 8123 was busy; bound an ephemeral port instead",
                line);
    }

    @Test
    void connectionLineStandaloneBrokerPreferredWithPortFallbackShowsBoth() {
        String line = ServerViewText.connectionLine(true, false, null, true, DIRECT, true, 8123);
        assertTrue(line.contains("not attached to the shared broker"), line);
        assertTrue(line.contains("configured port 8123 was busy"), line);
    }

    @Test
    void connectionLineBrokerModeIgnoresThePortFallbackFlag() {
        // A broker backend is ephemeral by design (configuredPort 0), so a fallback note would be
        // noise even if the flag were ever set in that mode.
        String line = ServerViewText.connectionLine(true, true, "http://127.0.0.1:8123/mcp", true,
                DIRECT, true, 8123);
        assertEquals("Shared broker: connected — this window direct: " + DIRECT, line);
    }

    @Test
    void connectionLineBrokerUrlIrrelevantInStandaloneMode() {
        // brokerBaseUrl is process-wide state: another window may be attached while this one runs
        // standalone — the line must describe THIS window's mode only.
        assertEquals("Standalone",
                ServerViewText.connectionLine(true, false, "http://127.0.0.1:8123/mcp", false,
                        DIRECT, false, 8123));
    }

    @Test
    void presetHelpersAppendNonFullQueryParamAndQuoteIpv6Commands() {
        assertEquals("http://127.0.0.1:8123/mcp",
                ServerViewText.endpointUrlWithProfile("http://127.0.0.1:8123/mcp", ToolProfile.FULL));
        assertEquals("http://127.0.0.1:8123/mcp?tool_profile=qc-only",
                ServerViewText.endpointUrlWithProfile("http://127.0.0.1:8123/mcp", ToolProfile.QC_ONLY));
        // '?' is a zsh glob character: an unquoted URL aborts with "no matches found".
        assertEquals("claude mcp add --transport http protege \"http://127.0.0.1:8123/mcp?tool_profile=authoring\"",
                ServerViewText.connectCommand("http://127.0.0.1:8123/mcp", ToolProfile.AUTHORING));
        // The default (full) preset has no query string and stays unquoted.
        assertEquals("claude mcp add --transport http protege http://127.0.0.1:8123/mcp",
                ServerViewText.connectCommand("http://127.0.0.1:8123/mcp", ToolProfile.FULL));
        assertEquals("claude mcp add --transport http protege \"http://[::1]:8123/mcp?tool_profile=read-only\"",
                ServerViewText.connectCommand("http://[::1]:8123/mcp", ToolProfile.READ_ONLY));
    }

    @Test
    void startupWarningLineFormatsNonEmptyWarnings() {
        assertEquals("", ServerViewText.startupWarningLine(null));
        assertEquals("", ServerViewText.startupWarningLine(java.util.List.of()));
        assertEquals("Environment warning: Duplicate JARs.",
                ServerViewText.startupWarningLine(java.util.List.of("Duplicate JARs.")));
        assertEquals("Environment warning: First warning. Second warning.",
                ServerViewText.startupWarningLine(java.util.List.of("First warning.", "Second warning.")));
    }
}
