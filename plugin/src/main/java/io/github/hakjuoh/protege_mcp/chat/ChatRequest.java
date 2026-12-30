package io.github.hakjuoh.protege_mcp.chat;

import java.io.File;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * One user turn to run through a {@link ChatProvider}.
 *
 * @param model     provider model id/alias, or blank to use the CLI's own default model
 * @param prompt    the user's composer message (keeps attachment placeholders compact; pasted text
 *                  is expanded for transcript display via {@link #transcriptText})
 * @param sessionId the provider session/thread id to resume, or {@code null} to start a new one
 * @param endpoint  the loopback MCP server the CLI should attach to
 * @param attachments hidden prompt context represented by placeholders in {@code prompt}
 * @param showReasoning ask the CLI to emit the model's reasoning so the transcript can show it.
 *        Current CLIs send no reasoning text unless explicitly asked (Claude 5-era models default
 *        their thinking display to "omitted"; Codex defaults its summary off), so each provider
 *        adds its opt-in flag only when this is set — display-side filtering alone would never
 *        see any reasoning.
 * @param handoffContext provider-neutral conversation turns this CLI session has not seen
 * @param reasoningEffort provider-specific effort, or blank to use the CLI's configured default
 * @param systemInstruction provider-level or global system instruction framing the assistant's role
 */
public record ChatRequest(String model, String prompt, String sessionId, McpEndpoint endpoint,
        List<ChatAttachment> attachments, boolean showReasoning, String handoffContext,
        String reasoningEffort, String systemInstruction) {

    public ChatRequest(String model, String prompt, String sessionId, McpEndpoint endpoint) {
        this(model, prompt, sessionId, endpoint, List.of(), false, "", "", "");
    }

    public ChatRequest(String model, String prompt, String sessionId, McpEndpoint endpoint,
            List<ChatAttachment> attachments) {
        this(model, prompt, sessionId, endpoint, attachments, false, "", "", "");
    }

    public ChatRequest(String model, String prompt, String sessionId, McpEndpoint endpoint,
            List<ChatAttachment> attachments, boolean showReasoning) {
        this(model, prompt, sessionId, endpoint, attachments, showReasoning, "", "", "");
    }

    public ChatRequest(String model, String prompt, String sessionId, McpEndpoint endpoint,
            List<ChatAttachment> attachments, boolean showReasoning, String handoffContext) {
        this(model, prompt, sessionId, endpoint, attachments, showReasoning, handoffContext, "", "");
    }

    public ChatRequest(String model, String prompt, String sessionId, McpEndpoint endpoint,
            List<ChatAttachment> attachments, boolean showReasoning, String handoffContext,
            String reasoningEffort) {
        this(model, prompt, sessionId, endpoint, attachments, showReasoning, handoffContext,
                reasoningEffort, "");
    }

    public ChatRequest {
        prompt = prompt == null ? "" : prompt;
        attachments = attachments == null ? List.of() : List.copyOf(attachments);
        handoffContext = handoffContext == null ? "" : handoffContext;
        reasoningEffort = reasoningEffort == null ? "" : reasoningEffort.trim();
        systemInstruction = systemInstruction == null ? "" : systemInstruction.trim();
    }

    /**
     * The actual prompt passed to the provider CLI. The composer prompt keeps placeholders compact,
     * while large pasted text and attached file paths are appended here so the model can resolve the
     * placeholders it sees in the user's message.
     */
    public String providerPrompt() {
        if (attachments.isEmpty() && handoffContext.isBlank() && systemInstruction.isBlank()) {
            return prompt;
        }
        StringBuilder sb = new StringBuilder();
        if (!systemInstruction.isBlank()) {
            sb.append(systemInstruction).append("\n\n");
        }
        if (!handoffContext.isBlank()) {
            sb.append(handoffContext).append("\n\n");
        }
        sb.append(prompt);
        if (attachments.isEmpty()) {
            return sb.toString();
        }
        sb.append("\n\nAttached context follows. The user's message above may refer to these placeholders; ")
                .append("use the full pasted text or local file paths below when answering.\n");
        for (ChatAttachment a : attachments) {
            sb.append("\n").append(a.placeholder()).append("\n");
            switch (a.kind()) {
                case PASTED_TEXT -> {
                    if (a.file() != null) {
                        sb.append("Full pasted text saved to local file: ")
                                .append(a.file().getAbsolutePath())
                                .append(" — read it for the complete content.\n");
                    } else {
                        sb.append("Full pasted text:\n")
                                .append(a.text())
                                .append("\nEnd pasted text.\n");
                    }
                }
                case IMAGE -> sb.append("Image file path: ")
                        .append(a.file().getAbsolutePath())
                        .append(mediaSuffix(a))
                        .append("\n");
                case FILE -> sb.append("Attached file path: ")
                        .append(a.file().getAbsolutePath())
                        .append(mediaSuffix(a))
                        .append("\n");
                default -> {
                }
            }
        }
        return sb.toString();
    }

    /**
     * Render a user turn for the main chat transcript by expanding
     * {@link ChatAttachment.Kind#PASTED_TEXT} placeholders inline to their actual text while
     * leaving image and file placeholders intact.
     *
     * <p>Expansion runs in a single left-to-right pass over the original {@code prompt}, so a
     * pasted body that happens to contain another placeholder's literal text is never re-expanded.
     */
    public static String transcriptText(String prompt, List<ChatAttachment> attachments) {
        String base = prompt == null ? "" : prompt;
        if (base.isEmpty() || attachments == null || attachments.isEmpty()) {
            return base;
        }
        List<ChatAttachment> pasted = attachments.stream()
                .filter(a -> a != null && a.kind() == ChatAttachment.Kind.PASTED_TEXT)
                .toList();
        if (pasted.isEmpty()) {
            return base;
        }
        StringBuilder sb = new StringBuilder(base.length());
        int pos = 0;
        boolean replaced = false;
        while (pos < base.length()) {
            int earliest = -1;
            ChatAttachment match = null;
            for (ChatAttachment attachment : pasted) {
                String placeholder = attachment.placeholder();
                int idx = base.indexOf(placeholder, pos);
                if (idx >= 0 && (earliest < 0 || idx < earliest
                        || (idx == earliest
                                && placeholder.length() > match.placeholder().length()))) {
                    earliest = idx;
                    match = attachment;
                }
            }
            if (match == null) {
                sb.append(base, pos, base.length());
                break;
            }
            sb.append(base, pos, earliest);
            sb.append(normalizeLineEndings(match.text()));
            pos = earliest + match.placeholder().length();
            replaced = true;
        }
        if (!replaced) {
            return base;
        }
        String trimmed = sb.toString().trim();
        return trimmed.isEmpty() ? base : trimmed;
    }

    private static String normalizeLineEndings(String text) {
        return text.replace("\r\n", "\n").replace('\r', '\n');
    }

    /** Maximum characters of a single pasted attachment retained in cross-provider history. */
    static final int MAX_HISTORY_PASTE_CHARS = 16_000;

    /**
     * Render a user turn for {@link ChatHistory} so a later provider switch sees the full pasted
     * text (bounded) rather than opaque placeholders, and explicitly flags file/image attachments
     * whose temporary files do not survive across turns.
     */
    public static String historyText(String prompt, List<ChatAttachment> attachments) {
        String base = prompt == null ? "" : prompt;
        if (attachments == null || attachments.isEmpty()) {
            return base;
        }
        StringBuilder sb = new StringBuilder(base);
        for (ChatAttachment a : attachments) {
            sb.append("\n\n").append(a.placeholder()).append('\n');
            if (a.kind() == ChatAttachment.Kind.PASTED_TEXT) {
                String body = a.text();
                if (body.length() > MAX_HISTORY_PASTE_CHARS) {
                    body = body.substring(0, MAX_HISTORY_PASTE_CHARS)
                            + "\n[... truncated for history handoff ...]";
                }
                sb.append("Full pasted text:\n").append(body).append("\nEnd pasted text.");
            } else {
                sb.append("[Attachment from an earlier turn is no longer available after switching "
                        + "provider; ask the user to re-attach if needed.]");
            }
        }
        return sb.toString();
    }

    /** Image files that providers with native image flags can pass outside the text prompt. */
    public List<File> imageFiles() {
        return attachments.stream()
                .filter(a -> a.kind() == ChatAttachment.Kind.IMAGE)
                .map(ChatAttachment::file)
                .toList();
    }

    /** Parent folders for local file attachments, deduplicated in prompt order. */
    public List<File> attachmentDirectories() {
        Set<File> dirs = new LinkedHashSet<>();
        for (ChatAttachment a : attachments) {
            File file = a.file();
            if (file != null) {
                File parent = file.getAbsoluteFile().getParentFile();
                if (parent != null) {
                    dirs.add(parent);
                }
            }
        }
        return List.copyOf(dirs);
    }

    private static String mediaSuffix(ChatAttachment a) {
        return a.mediaType() == null ? "" : " (" + a.mediaType() + ")";
    }
}
