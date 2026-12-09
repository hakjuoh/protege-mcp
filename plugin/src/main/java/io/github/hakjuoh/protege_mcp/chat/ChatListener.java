package io.github.hakjuoh.protege_mcp.chat;

/**
 * Streaming callbacks a {@link ChatProvider} fires while a turn runs. Implementations are invoked
 * on the provider's daemon worker thread (never the EDT), so a Swing listener must marshal to the
 * EDT itself (see {@link io.github.hakjuoh.protege_mcp.ui.ChatTurnController}). Every method has a
 * no-op default so a listener only overrides what it needs.
 */
public interface ChatListener {

    /** The provider's session/thread id, for resuming subsequent turns. */
    default void onSessionId(String sessionId) {}

    /**
     * Starts one distinct assistant message. Providers fire this immediately before that message's
     * first non-empty text chunk, not merely when a model response starts: a tool-only response has
     * no visible assistant message to delimit. Text deltas that belong to the same provider message
     * must share one start callback.
     */
    default void onAssistantMessageStart() {}

    /** A chunk of assistant-visible text within the message most recently started above. */
    default void onAssistantText(String text) {}

    /** A chunk of model reasoning ("thinking"); shown only when the panel opts in. */
    default void onThinking(String text) {}

    /**
     * A short note that the assistant invoked a tool / ran an action (e.g. {@code create_class}).
     */
    default void onToolActivity(String summary) {}

    /**
     * Structured tool-call activity (target, status, duration, redacted input/output details).
     * Defaults to delegating its single-line {@link ToolActivity#compactSummary()} to
     * {@link #onToolActivity(String)} for backwards compatibility.
     */
    default void onToolActivity(ToolActivity activity) {
        if (activity != null) {
            onToolActivity(activity.compactSummary());
        }
    }

    /**
     * A live (running) token count emitted while the turn streams; not necessarily final or exact.
     */
    default void onUsage(ChatUsage usage) {}

    /** Final token/cost accounting for the turn. */
    default void onResult(ChatUsage usage) {}

    /** A non-fatal or fatal error message surfaced to the transcript. */
    default void onError(String message) {}

    /**
     * Something the turn should have done but silently did not — the CLI ignoring an option is the
     * case this exists for. Unlike {@link #onError}, the turn itself succeeded, so the note belongs
     * after the reply rather than in the error color; a listener may show it once per turn.
     */
    default void onNotice(String message) {}

    /** The provider process exited; {@code exitCode} is 0 on success ({@code -1} if unknown). */
    default void onComplete(int exitCode) {}
}
