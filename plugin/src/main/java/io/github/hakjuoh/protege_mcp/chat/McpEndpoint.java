package io.github.hakjuoh.protege_mcp.chat;

/**
 * The loopback MCP endpoint a chat-provider CLI connects back to: the running Approach A server's
 * URL (e.g. {@code http://127.0.0.1:8123/mcp}) and its static bearer token. Resolved from the
 * window's {@code McpServerController} (see {@link io.github.hakjuoh.protege_mcp.ui.ChatView}).
 */
public record McpEndpoint(String url, String token) {

    /** The MCP server name the CLIs see (so tools render as {@code mcp__protege__<tool>}). */
    public static final String SERVER_NAME = "protege";

    /** The human-facing server label shown in the transcript ({@code protege-mcp / <tool>}). */
    public static final String DISPLAY_SERVER_NAME = "protege-mcp";
}
