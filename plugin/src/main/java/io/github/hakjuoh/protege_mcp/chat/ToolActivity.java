package io.github.hakjuoh.protege_mcp.chat;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Structured summary of one assistant tool invocation for the Ontology Assistant transcript.
 * Keeps both a single-line compact summary (tool/target/status/result preview) and bounded,
 * secret-redacted input/output details for on-demand expansion in the UI.
 */
public record ToolActivity(
        String toolName,
        String target,
        Status status,
        Double durationSeconds,
        String inputDetail,
        String outputSummary,
        String outputDetail) {

    public enum Status {
        RUNNING,
        SUCCEEDED,
        FAILED,
        UNKNOWN
    }

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_INLINE_CHARS = 96;
    private static final int MAX_STATUS_SUMMARY_CHARS = 600;
    private static final int MAX_DETAIL_CHARS = 2400;

    public ToolActivity {
        toolName = (toolName == null || toolName.isBlank()) ? "tool call" : toolName.trim();
        target = blankToNull(target);
        status = status == null ? Status.UNKNOWN : status;
        inputDetail = boundDetail(inputDetail);
        outputSummary = boundStatusSummary(outputSummary);
        outputDetail = boundDetail(outputDetail);
    }

    /** Backwards-compatible factory when only a plain label is known. */
    public static ToolActivity simple(String summary) {
        return new ToolActivity(summary, null, Status.UNKNOWN, null, null, null, null);
    }

    /** Formats an MCP tool call label, mapping the internal {@code protege} key to {@code protege-mcp}. */
    public static String formatMcpToolName(String server, String tool) {
        if (tool == null || tool.isBlank()) {
            return "tool call";
        }
        if (server == null || server.isBlank()) {
            return tool;
        }
        String displayServer = McpEndpoint.SERVER_NAME.equals(server)
                ? McpEndpoint.DISPLAY_SERVER_NAME
                : server;
        return displayServer + " / " + tool;
    }

    /**
     * Concise header line shown in the transcript: tool name, optional target, and status badge
     * ({@code ✓}/{@code ✗}) only. Duration and result summary live in the expandable bottom bar.
     */
    public String headerSummary() {
        StringBuilder sb = new StringBuilder();
        sb.append(toolName);
        if (target != null) {
            sb.append('(').append(boundInline(target)).append(')');
        }
        String badge = statusBadge();
        if (!badge.isEmpty()) {
            sb.append(' ').append(badge);
        }
        return sb.toString();
    }

    /** Single-line summary passed to legacy {@link ChatListener}s and plain-text sinks. */
    public String compactSummary() {
        StringBuilder sb = new StringBuilder(headerSummary());
        if (durationSeconds != null && durationSeconds >= 0.0 && Double.isFinite(durationSeconds)) {
            sb.append(' ').append(formatDuration(durationSeconds));
        }
        if (outputSummary != null) {
            sb.append(" — ").append(boundInline(outputSummary));
        }
        return sb.toString();
    }

    public boolean hasDetails() {
        return inputDetail != null
                || outputDetail != null
                || outputSummary != null
                || (durationSeconds != null && durationSeconds >= 0.0 && Double.isFinite(durationSeconds));
    }

    /** Bottom status bar line shown at the footer of an expanded tool-detail block. */
    public String statusBarSummary() {
        StringBuilder sb = new StringBuilder();
        sb.append("Status: ").append(statusLabel());
        if (durationSeconds != null && durationSeconds >= 0.0 && Double.isFinite(durationSeconds)) {
            sb.append("  ·  Duration: ").append(formatDuration(durationSeconds));
        }
        if (outputSummary != null) {
            sb.append("  ·  Summary: ").append(outputSummary);
        }
        return sb.toString();
    }

    /** Multi-line bounded detail shown when the user expands a tool row in the transcript. */
    public String formattedDetails() {
        StringBuilder sb = new StringBuilder();
        if (inputDetail != null) {
            sb.append("Input:\n").append(inputDetail);
        }
        if (outputDetail != null) {
            if (sb.length() > 0) {
                sb.append("\n\n");
            }
            sb.append(status == Status.FAILED ? "Error / Output:\n" : "Result:\n")
                    .append(outputDetail);
        }
        return sb.toString();
    }

    private String statusLabel() {
        return switch (status) {
            case RUNNING -> "Running";
            case SUCCEEDED -> "Succeeded";
            case FAILED -> "Failed";
            case UNKNOWN -> "Completed";
        };
    }

    private String statusBadge() {
        return switch (status) {
            case RUNNING -> "…";
            case SUCCEEDED -> "✓";
            case FAILED -> "✗";
            case UNKNOWN -> "";
        };
    }

    private static String formatDuration(double seconds) {
        if (seconds < 1.0) {
            return String.format(Locale.ROOT, "%.0fms", seconds * 1000.0);
        }
        return String.format(Locale.ROOT, "%.1fs", seconds);
    }

    /** Extract a readable short basename for a file path without throwing on non-path strings. */
    public static String shortPath(String rawPath) {
        if (rawPath == null || rawPath.isBlank()) {
            return null;
        }
        String trimmed = rawPath.trim();
        try {
            Path p = Path.of(trimmed);
            Path name = p.getFileName();
            return name != null ? name.toString() : trimmed;
        } catch (InvalidPathException ignored) {
            int slash = Math.max(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'));
            return (slash >= 0 && slash + 1 < trimmed.length()) ? trimmed.substring(slash + 1) : trimmed;
        }
    }

    /** Pretty-print a JSON node with sensitive keys redacted and total length bounded. */
    public static String prettyRedactedJson(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        if (node.isObject() && node.isEmpty()) {
            return null;
        }
        if (node.isTextual()) {
            return redactPlainText(node.asText());
        }
        try {
            JsonNode sanitized = redactNode(node);
            return boundDetail(MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(sanitized));
        } catch (Exception ignored) {
            return boundDetail(redactPlainText(node.toString()));
        }
    }

    /** Build a concise single-line preview from a tool output or JSON response string. */
    public static String summarizeOutput(String rawOutput, boolean failed) {
        if (rawOutput == null || rawOutput.isBlank()) {
            return failed ? "failed" : null;
        }
        String text = redactPlainText(rawOutput.trim());
        if (text.startsWith("{") && text.endsWith("}")) {
            try {
                JsonNode parsed = MAPPER.readTree(text);
                if (parsed.isObject()) {
                    String errorMsg = firstText(parsed, "error", "message", "code");
                    if (errorMsg != null && (failed || parsed.has("error"))) {
                        return boundStatusSummary(errorMsg);
                    }
                    StringBuilder summary = new StringBuilder();
                    appendField(summary, parsed, "valid");
                    appendField(summary, parsed, "status");
                    appendField(summary, parsed, "committed");
                    appendField(summary, parsed, "plugin_version");
                    appendField(summary, parsed, "count");
                    appendField(summary, parsed, "record_count");
                    appendField(summary, parsed, "policy_loaded");
                    appendField(summary, parsed, "consistent");
                    if (summary.length() > 0) {
                        return boundStatusSummary(summary.toString());
                    }
                }
            } catch (Exception ignored) {
                // Fall back to first-line plain summary below.
            }
        }
        String singleLine = text.replace('\r', ' ').replace('\n', ' ').replaceAll("\\s+", " ").trim();
        return boundStatusSummary(singleLine);
    }

    private static void appendField(StringBuilder sb, JsonNode obj, String key) {
        JsonNode value = obj.get(key);
        if (value == null || value.isNull() || value.isContainerNode()) {
            return;
        }
        if (sb.length() > 0) {
            sb.append(", ");
        }
        sb.append(key).append('=').append(value.asText());
    }

    private static String firstText(JsonNode obj, String... keys) {
        for (String key : keys) {
            JsonNode node = obj.get(key);
            if (node != null && !node.isNull()) {
                if (node.isTextual() && !node.asText().isBlank()) {
                    return node.asText().trim();
                }
                if (node.isObject()) {
                    String nested = firstText(node, "message", "code", "reason");
                    if (nested != null) {
                        return nested;
                    }
                }
            }
        }
        return null;
    }

    private static JsonNode redactNode(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return node;
        }
        if (node.isObject()) {
            ObjectNode copy = MAPPER.createObjectNode();
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                if (isSensitiveKey(entry.getKey())) {
                    copy.put(entry.getKey(), "[REDACTED]");
                } else {
                    copy.set(entry.getKey(), redactNode(entry.getValue()));
                }
            }
            return copy;
        }
        if (node.isArray()) {
            ArrayNode copy = MAPPER.createArrayNode();
            for (JsonNode child : node) {
                copy.add(redactNode(child));
            }
            return copy;
        }
        if (node.isTextual()) {
            return MAPPER.getNodeFactory().textNode(redactPlainText(node.asText()));
        }
        return node;
    }

    private static boolean isSensitiveKey(String key) {
        if (key == null) {
            return false;
        }
        String lower = key.toLowerCase(Locale.ROOT);
        return lower.contains("token")
                || lower.contains("secret")
                || lower.contains("password")
                || lower.contains("authorization")
                || lower.contains("api_key")
                || lower.contains("apikey")
                || lower.contains("cookie");
    }

    public static String redactPlainText(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        return text.replaceAll("(?i)(Bearer\\s+)[A-Za-z0-9._~+/=-]+", "$1[REDACTED]");
    }

    private static String boundInline(String value) {
        String s = blankToNull(value);
        if (s == null) {
            return null;
        }
        String single = s.replace('\r', ' ').replace('\n', ' ').replaceAll("\\s+", " ").trim();
        if (single.length() <= MAX_INLINE_CHARS) {
            return single;
        }
        return single.substring(0, MAX_INLINE_CHARS - 1) + "…";
    }

    private static String boundStatusSummary(String value) {
        String s = blankToNull(value);
        if (s == null) {
            return null;
        }
        String single = s.replace('\r', ' ').replace('\n', ' ').replaceAll("\\s+", " ").trim();
        if (single.length() <= MAX_STATUS_SUMMARY_CHARS) {
            return single;
        }
        return single.substring(0, MAX_STATUS_SUMMARY_CHARS - 1) + "…";
    }

    private static String boundDetail(String value) {
        String s = blankToNull(value);
        if (s == null) {
            return null;
        }
        String redacted = redactPlainText(s);
        if (redacted.length() <= MAX_DETAIL_CHARS) {
            return redacted;
        }
        return redacted.substring(0, MAX_DETAIL_CHARS - 16) + "\n… [truncated]";
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
