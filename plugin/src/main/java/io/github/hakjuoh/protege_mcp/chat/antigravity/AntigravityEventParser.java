package io.github.hakjuoh.protege_mcp.chat.antigravity;

import java.io.IOException;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.MappingIterator;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.hakjuoh.protege_mcp.chat.ChatListener;
import io.github.hakjuoh.protege_mcp.chat.ChatUsage;
import io.github.hakjuoh.protege_mcp.chat.ToolActivity;

/** Parses Antigravity CLI {@code --output-format stream-json} events. */
final class AntigravityEventParser implements Consumer<String> {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ChatListener listener;
    private final StringBuilder streamedResponse = new StringBuilder();
    /** Documented step indexes whose assistant response has emitted visible text. */
    private final Set<String> startedResponseSteps = new HashSet<>();
    /** Step indexes whose terminal tool activity has already been emitted. */
    private final Set<String> reportedToolSteps = new HashSet<>();
    /** Fallback state for older/malformed streams that omit the documented step_index. */
    private boolean anonymousResponseStarted;
    private boolean answered;
    private boolean errorReported;

    AntigravityEventParser(ChatListener listener) {
        this.listener = listener;
    }

    @Override
    public void accept(String line) {
        if (line == null || line.isBlank()) {
            return;
        }
        try (MappingIterator<JsonNode> events = MAPPER.readerFor(JsonNode.class).readValues(line)) {
            while (events.hasNextValue()) {
                handle(events.nextValue());
            }
        } catch (IOException ignored) {
            // A diagnostic on stdout is not an event; stderr remains available to the exit handler.
        }
    }

    private void handle(JsonNode event) {
        switch (event.path("event").asText()) {
            case "init" -> emitSessionId(event.path("conversation_id").asText(""));
            case "step_update" -> handleStep(event.path("step_update"));
            case "result" -> handleResult(event.path("result"));
            default -> {
                // Forward-compatible: ignore event types added by newer CLI releases.
            }
        }
    }

    private void handleStep(JsonNode step) {
        String type = step.path("step_type").asText("");
        String text = step.path("text_delta").asText("");
        if ("agent_response".equals(type)) {
            emitAssistantStep(step, text);
            return;
        }
        anonymousResponseStarted = false;
        if ("reasoning".equals(type) || "thinking".equals(type)) {
            if (!text.isEmpty()) {
                listener.onThinking(text);
            }
            return;
        }
        if (type.contains("tool")) {
            String state = step.path("state").asText("");
            if (isTerminalToolState(state)) {
                JsonNode stepIndex = step.path("step_index");
                if (stepIndex.isMissingNode() || stepIndex.isNull()
                        || reportedToolSteps.add(stepIndex.asText())) {
                    listener.onToolActivity(buildToolActivity(step, state));
                }
            }
        }
    }

    private static boolean isTerminalToolState(String state) {
        return "DONE".equals(state)
                || "FAILED".equals(state)
                || "ERROR".equals(state)
                || "CANCELLED".equals(state);
    }

    private static ToolActivity buildToolActivity(JsonNode step, String state) {
        JsonNode toolInfo = step.path("tool_info");
        String rawName = firstNonBlank(
                toolInfo.path("name").asText(""),
                step.path("tool_name").asText(""),
                step.path("name").asText(""),
                step.path("title").asText(""));
        if (rawName.isEmpty()) {
            rawName = "tool call";
        }

        JsonNode params = !toolInfo.path("parameters").isMissingNode()
                ? toolInfo.path("parameters")
                : (!step.path("parameters").isMissingNode()
                        ? step.path("parameters")
                        : step.path("arguments"));

        String displayName = rawName;
        String target = null;
        JsonNode inputNode = params;

        if ("call_mcp_tool".equals(rawName) && params.isObject()) {
            String server = firstNonBlank(params.path("ServerName").asText(""),
                    params.path("server_name").asText(""));
            String mcpTool = firstNonBlank(params.path("ToolName").asText(""),
                    params.path("tool_name").asText(""));
            if (!mcpTool.isEmpty()) {
                displayName = ToolActivity.formatMcpToolName(server, mcpTool);
            }
            if (!params.path("Arguments").isMissingNode()) {
                inputNode = params.path("Arguments");
            } else if (!params.path("arguments").isMissingNode()) {
                inputNode = params.path("arguments");
            }
        } else if (params.isObject()) {
            String path = firstNonBlank(
                    params.path("Path").asText(""),
                    params.path("path").asText(""),
                    params.path("AbsolutePath").asText(""),
                    params.path("TargetFile").asText(""));
            if (!path.isEmpty()) {
                String shortName = ToolActivity.shortPath(path);
                int startLine = params.path("StartLine").asInt(-1);
                int endLine = params.path("EndLine").asInt(-1);
                if (startLine > 0 && endLine >= startLine) {
                    target = shortName + " L" + startLine + "-" + endLine;
                } else if (startLine > 0) {
                    target = shortName + " L" + startLine;
                } else {
                    target = shortName;
                }
            } else {
                String cmd = firstNonBlank(params.path("CommandLine").asText(""),
                        params.path("command").asText(""));
                if (!cmd.isEmpty()) {
                    String summary = firstNonBlank(
                            params.path("toolSummary").asText(""),
                            params.path("tool_summary").asText(""),
                            params.path("Summary").asText(""),
                            params.path("summary").asText(""),
                            params.path("Description").asText(""),
                            params.path("description").asText(""));
                    if (summary.isEmpty()) {
                        String title = firstNonBlank(
                                toolInfo.path("title").asText(""),
                                step.path("title").asText(""));
                        if (!title.isEmpty() && !title.equals(rawName)) {
                            summary = title;
                        }
                    }
                    target = summary.isEmpty() ? "..." : summary;
                }
            }
        }

        String rawOutput = firstNonBlank(
                textValue(toolInfo.path("output")),
                textValue(toolInfo.path("result")),
                textValue(step.path("output")));
        String rawError = firstNonBlank(
                textValue(toolInfo.path("error")),
                textValue(step.path("error")));
        boolean explicitError = !"DONE".equals(state)
                || toolInfo.path("is_error").asBoolean(false)
                || !rawError.isEmpty()
                || looksLikeErrorPayload(rawOutput);

        ToolActivity.Status status = explicitError ? ToolActivity.Status.FAILED : ToolActivity.Status.SUCCEEDED;
        Double duration = step.hasNonNull("duration_seconds")
                ? step.path("duration_seconds").asDouble() : null;

        String effectiveOutput = !rawError.isEmpty() ? rawError : rawOutput;
        String inputDetail = ToolActivity.prettyRedactedJson(inputNode);
        String outputSummary = ToolActivity.summarizeOutput(effectiveOutput, explicitError);
        String outputDetail = effectiveOutput.isEmpty()
                ? null
                : ToolActivity.redactPlainText(effectiveOutput);

        // Preserve simple legacy output when no tool_info metadata is present (e.g., minimal stream).
        if (toolInfo.isMissingNode() && inputDetail == null && outputDetail == null
                && duration == null && !explicitError) {
            return ToolActivity.simple(displayName);
        }
        return new ToolActivity(displayName, target, status, duration,
                inputDetail, outputSummary, outputDetail);
    }

    private static boolean looksLikeErrorPayload(String output) {
        if (output == null || output.isBlank()) {
            return false;
        }
        String trimmed = output.trim();
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) {
            return false;
        }
        try {
            JsonNode parsed = MAPPER.readTree(trimmed);
            if (!parsed.isObject()) {
                return false;
            }
            if (parsed.path("isError").asBoolean(false) || parsed.path("is_error").asBoolean(false)) {
                return true;
            }
            JsonNode err = parsed.get("error");
            return err != null && !err.isNull()
                    && !(err.isTextual() && err.asText().isBlank());
        } catch (Exception ignored) {
            return false;
        }
    }

    private static String textValue(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return "";
        }
        if (node.isTextual()) {
            return node.asText("");
        }
        return node.toString();
    }

    private void emitAssistantStep(JsonNode step, String text) {
        if (text == null || text.isEmpty()) {
            if ("DONE".equals(step.path("state").asText(""))
                    && !step.hasNonNull("step_index")) {
                anonymousResponseStarted = false;
            }
            return;
        }
        JsonNode index = step.path("step_index");
        if (!index.isMissingNode() && !index.isNull()) {
            if (startedResponseSteps.add(index.asText())) {
                listener.onAssistantMessageStart();
            }
        } else if (!anonymousResponseStarted) {
            listener.onAssistantMessageStart();
            anonymousResponseStarted = true;
        }
        emitAssistant(text);
        if ("DONE".equals(step.path("state").asText(""))
                && !step.hasNonNull("step_index")) {
            anonymousResponseStarted = false;
        }
    }

    private void handleResult(JsonNode result) {
        emitSessionId(result.path("conversation_id").asText(""));
        String response = result.path("response").asText("");
        if (!response.isEmpty()) {
            String streamed = streamedResponse.toString();
            if (streamed.isEmpty()) {
                listener.onAssistantMessageStart();
                emitAssistant(response);
            } else if (response.startsWith(streamed) && response.length() > streamed.length()) {
                emitAssistant(response.substring(streamed.length()));
            }
        }

        JsonNode usage = result.path("usage");
        listener.onResult(new ChatUsage(
                usage.path("input_tokens").asInt(-1),
                usage.path("output_tokens").asInt(-1),
                usage.path("cache_read_tokens").asInt(-1),
                null));

        String status = result.path("status").asText("");
        if (!"SUCCESS".equals(status)) {
            String message = result.path("error").asText("");
            errorReported = true;
            listener.onError(message.isBlank()
                    ? "Antigravity ended the turn with status "
                            + (status.isBlank() ? "UNKNOWN" : status) + "."
                    : message);
        }
    }

    private void emitAssistant(String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        streamedResponse.append(text);
        answered |= !text.isBlank();
        listener.onAssistantText(text);
    }

    private void emitSessionId(String id) {
        if (id != null && !id.isBlank()) {
            listener.onSessionId(id);
        }
    }

    boolean answered() {
        return answered;
    }

    boolean errorReported() {
        return errorReported;
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return "";
    }
}
