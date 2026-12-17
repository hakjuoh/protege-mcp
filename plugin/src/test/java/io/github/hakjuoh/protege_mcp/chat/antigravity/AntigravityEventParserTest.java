package io.github.hakjuoh.protege_mcp.chat.antigravity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import io.github.hakjuoh.protege_mcp.chat.RecordingChatListener;

class AntigravityEventParserTest {

    @Test
    void parsesDocumentedStreamingSequence() {
        RecordingChatListener listener = new RecordingChatListener();
        AntigravityEventParser parser = new AntigravityEventParser(listener);
        parser.accept("{\"event\":\"init\",\"conversation_id\":\"conv-1\",\"init\":{}}");
        parser.accept("{\"event\":\"step_update\",\"step_update\":{"
                + "\"state\":\"RUNNING\",\"step_type\":\"agent_response\","
                + "\"text_delta\":\"Hello \"}}");
        parser.accept("{\"event\":\"result\",\"result\":{"
                + "\"conversation_id\":\"conv-1\",\"status\":\"SUCCESS\","
                + "\"response\":\"Hello world\",\"usage\":{"
                + "\"input_tokens\":4,\"output_tokens\":2,\"cache_read_tokens\":1}}}");

        assertEquals("conv-1", listener.sessionId);
        assertEquals("Hello world", listener.text.toString());
        assertEquals(4, listener.usage.inputTokens());
        assertEquals(2, listener.usage.outputTokens());
        assertEquals(1, listener.usage.cachedInputTokens());
        assertTrue(parser.answered());
        assertFalse(parser.errorReported());
        assertEquals(java.util.List.of(0), listener.assistantMessageStarts,
                "result reconciliation extends the streamed message instead of starting another");
    }

    @Test
    void stepIndexesSeparateResponsesButNotTheirDeltas() {
        RecordingChatListener listener = new RecordingChatListener();
        AntigravityEventParser parser = new AntigravityEventParser(listener);
        parser.accept("{\"event\":\"step_update\",\"step_update\":{"
                + "\"step_index\":3,\"state\":\"ACTIVE\",\"step_type\":\"agent_response\","
                + "\"text_delta\":\"one\"}}"
                + "{\"event\":\"step_update\",\"step_update\":{"
                + "\"step_index\":3,\"state\":\"DONE\",\"step_type\":\"agent_response\","
                + "\"text_delta\":\".\"}}");
        parser.accept("{\"event\":\"step_update\",\"step_update\":{"
                + "\"step_index\":7,\"state\":\"DONE\",\"step_type\":\"agent_response\","
                + "\"text_delta\":\"Two.\"}}");

        assertEquals("one.Two.", listener.text.toString());
        assertEquals(java.util.List.of(0, 4), listener.assistantMessageStarts);
    }

    @Test
    void missingStepIndexFallsBackToDoneStateBoundaries() {
        RecordingChatListener listener = new RecordingChatListener();
        AntigravityEventParser parser = new AntigravityEventParser(listener);
        parser.accept("{\"event\":\"step_update\",\"step_update\":{"
                + "\"state\":\"ACTIVE\",\"step_type\":\"agent_response\",\"text_delta\":\"a\"}}"
                + "{\"event\":\"step_update\",\"step_update\":{"
                + "\"state\":\"DONE\",\"step_type\":\"agent_response\",\"text_delta\":\"b\"}}"
                + "{\"event\":\"step_update\",\"step_update\":{"
                + "\"state\":\"DONE\",\"step_type\":\"agent_response\",\"text_delta\":\"c\"}}");

        assertEquals("abc", listener.text.toString());
        assertEquals(java.util.List.of(0, 2), listener.assistantMessageStarts);
    }

    @Test
    void emitsThinkingToolAndFailure() {
        RecordingChatListener listener = new RecordingChatListener();
        AntigravityEventParser parser = new AntigravityEventParser(listener);
        parser.accept("{\"event\":\"step_update\",\"step_update\":{"
                + "\"step_type\":\"thinking\",\"text_delta\":\"checking\"}}"
                + "{\"event\":\"step_update\",\"step_update\":{"
                + "\"step_type\":\"tool_call\",\"state\":\"DONE\","
                + "\"tool_name\":\"protege_search\"}}");
        parser.accept("{\"event\":\"result\",\"result\":{\"status\":\"FAILED\","
                + "\"error\":\"permission denied\",\"usage\":{}}}");

        assertEquals("checking", listener.thinking.toString());
        assertEquals(java.util.List.of("protege_search"), listener.tools);
        assertEquals(java.util.List.of("permission denied"), listener.errors);
        assertTrue(parser.errorReported());
    }

    @Test
    void failedResultWithoutDetailStillExplainsFailure() {
        RecordingChatListener listener = new RecordingChatListener();
        AntigravityEventParser parser = new AntigravityEventParser(listener);
        parser.accept("{\"event\":\"result\",\"result\":{\"status\":\"CANCELLED\"}}");
        assertTrue(listener.errors.get(0).contains("CANCELLED"));
    }

    @Test
    void parsesDetailedToolInfoForReadFileAndMcpCallsWithRedaction() {
        java.util.List<io.github.hakjuoh.protege_mcp.chat.ToolActivity> activities = new java.util.ArrayList<>();
        io.github.hakjuoh.protege_mcp.chat.ChatListener listener = new io.github.hakjuoh.protege_mcp.chat.ChatListener() {
            @Override
            public void onToolActivity(io.github.hakjuoh.protege_mcp.chat.ToolActivity activity) {
                activities.add(activity);
            }
        };
        AntigravityEventParser parser = new AntigravityEventParser(listener);

        // ACTIVE should not emit; DONE emits once with basename, line range, duration, and output.
        parser.accept("{\"event\":\"step_update\",\"step_update\":{"
                + "\"step_index\":3,\"state\":\"ACTIVE\",\"step_type\":\"tool\","
                + "\"tool_name\":\"read_file\",\"tool_info\":{\"name\":\"read_file\","
                + "\"parameters\":{\"Path\":\"/tmp/demo/.protege-mcp/project.yaml\",\"StartLine\":1,\"EndLine\":10}}}}");
        parser.accept("{\"event\":\"step_update\",\"step_update\":{"
                + "\"step_index\":3,\"state\":\"DONE\",\"step_type\":\"tool\","
                + "\"tool_name\":\"read_file\",\"duration_seconds\":0.142,"
                + "\"tool_info\":{\"name\":\"read_file\","
                + "\"parameters\":{\"Path\":\"/tmp/demo/.protege-mcp/project.yaml\",\"StartLine\":1,\"EndLine\":10},"
                + "\"output\":\"204 lines, 7295 bytes\"}}}");

        // MCP tool call unwraps ServerName/ToolName, redacts secret fields, and summarizes JSON result.
        parser.accept("{\"event\":\"step_update\",\"step_update\":{"
                + "\"step_index\":4,\"state\":\"DONE\",\"step_type\":\"tool\","
                + "\"tool_name\":\"call_mcp_tool\",\"duration_seconds\":0.45,"
                + "\"tool_info\":{\"name\":\"call_mcp_tool\","
                + "\"parameters\":{\"ServerName\":\"protege\",\"ToolName\":\"write_project_policy\","
                + "\"Arguments\":{\"confirm\":true,\"api_token\":\"top-secret-123\"}},"
                + "\"output\":\"{\\\"valid\\\":true,\\\"plugin_version\\\":3}\"}}}");

        // Failed MCP tool call marks status FAILED and surfaces error reason.
        parser.accept("{\"event\":\"step_update\",\"step_update\":{"
                + "\"step_index\":5,\"state\":\"DONE\",\"step_type\":\"tool\","
                + "\"tool_name\":\"call_mcp_tool\","
                + "\"tool_info\":{\"name\":\"call_mcp_tool\","
                + "\"parameters\":{\"ServerName\":\"protege\",\"ToolName\":\"write_project_policy\",\"Arguments\":{}},"
                + "\"output\":\"{\\\"error\\\":{\\\"code\\\":\\\"schema_invalid\\\",\\\"message\\\":\\\"Policy invalid\\\"}}\"}}}");

        assertEquals(3, activities.size());

        var read = activities.get(0);
        assertEquals("read_file", read.toolName());
        assertEquals("project.yaml L1-10", read.target());
        assertEquals(io.github.hakjuoh.protege_mcp.chat.ToolActivity.Status.SUCCEEDED, read.status());
        assertTrue(read.compactSummary().contains("read_file(project.yaml L1-10) ✓ 142ms — 204 lines, 7295 bytes"));
        assertTrue(read.hasDetails());

        var mcp = activities.get(1);
        assertEquals("protege-mcp / write_project_policy", mcp.toolName());
        assertEquals(io.github.hakjuoh.protege_mcp.chat.ToolActivity.Status.SUCCEEDED, mcp.status());
        assertTrue(mcp.compactSummary().contains("valid=true, plugin_version=3"));
        assertFalse(mcp.formattedDetails().contains("top-secret-123"));
        assertTrue(mcp.formattedDetails().contains("[REDACTED]"));

        var failed = activities.get(2);
        assertEquals(io.github.hakjuoh.protege_mcp.chat.ToolActivity.Status.FAILED, failed.status());
        assertTrue(failed.compactSummary().contains("✗"));
        assertTrue(failed.compactSummary().contains("Policy invalid"));
    }

    @Test
    void runCommandHeaderUsesSummaryOrEllipsisWhileKeepingCommandInDetails() {
        java.util.List<io.github.hakjuoh.protege_mcp.chat.ToolActivity> activities = new java.util.ArrayList<>();
        io.github.hakjuoh.protege_mcp.chat.ChatListener listener = new io.github.hakjuoh.protege_mcp.chat.ChatListener() {
            @Override
            public void onToolActivity(io.github.hakjuoh.protege_mcp.chat.ToolActivity activity) {
                activities.add(activity);
            }
        };
        AntigravityEventParser parser = new AntigravityEventParser(listener);

        // With toolSummary: header shows concise summary; expanded input retains full CommandLine.
        parser.accept("{\"event\":\"step_update\",\"step_update\":{"
                + "\"step_index\":10,\"state\":\"DONE\",\"step_type\":\"tool\","
                + "\"tool_name\":\"run_command\",\"duration_seconds\":0.2,"
                + "\"tool_info\":{\"name\":\"run_command\","
                + "\"parameters\":{\"CommandLine\":\"python3 -c 'import json\\nprint(1)'\","
                + "\"toolSummary\":\"Parse JSON output\"},"
                + "\"output\":\"1\"}}}");

        // Without any summary/description/title: header falls back to '...'; details still show CommandLine.
        parser.accept("{\"event\":\"step_update\",\"step_update\":{"
                + "\"step_index\":11,\"state\":\"DONE\",\"step_type\":\"tool\","
                + "\"tool_name\":\"run_command\",\"duration_seconds\":0.1,"
                + "\"tool_info\":{\"name\":\"run_command\","
                + "\"parameters\":{\"CommandLine\":\"python3 -c 'import json\\nprint(2)'\"},"
                + "\"output\":\"2\"}}}");

        assertEquals(2, activities.size());

        var withSummary = activities.get(0);
        assertEquals("run_command(Parse JSON output) ✓", withSummary.headerSummary());
        assertTrue(withSummary.formattedDetails().contains("python3 -c"));

        var withoutSummary = activities.get(1);
        assertEquals("run_command(...) ✓", withoutSummary.headerSummary());
        assertTrue(withoutSummary.formattedDetails().contains("python3 -c"));
    }
}
