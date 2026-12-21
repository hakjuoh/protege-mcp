package io.github.hakjuoh.protege_mcp.chat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Provider-neutral conversation history plus each CLI provider's resume position.
 *
 * <p>Different clients cannot share a native session id. Instead, each provider keeps its own id and
 * a cursor into this common history. Before a provider's next turn, {@link #handoffFor(String)}
 * supplies the user/assistant turns that happened since that provider last completed a turn. This
 * lets a resumed native session catch up without splitting the visible conversation into branches.
 */
public final class ChatHistory {

    /**
     * Maximum UTF-8 byte budget for the rendered handoff body. Linux enforces a 131,072-byte
     * per-argument limit ({@code MAX_ARG_STRLEN}); capping the handoff in UTF-8 bytes rather than
     * UTF-16 chars keeps Hangul/CJK transcripts plus system instructions and inline pastes safely
     * below that ceiling.
     */
    static final int MAX_HANDOFF_UTF8_BYTES = 48_000;
    static final int MAX_HANDOFF_CHARS = MAX_HANDOFF_UTF8_BYTES;

    public enum Role { USER, ASSISTANT }

    public record Entry(Role role, String providerId, String text) {
        public Entry {
            providerId = providerId == null ? "" : providerId;
            text = text == null ? "" : text;
        }
    }

    private static final class ProviderState {
        private String sessionId;
        private int syncedEntries;
    }

    private final List<Entry> entries = new ArrayList<>();
    private final Map<String, ProviderState> providers = new HashMap<>();

    public synchronized String sessionId(String providerId) {
        ProviderState state = providers.get(key(providerId));
        return state == null ? null : state.sessionId;
    }

    public synchronized void setSessionId(String providerId, String sessionId) {
        state(providerId).sessionId = sessionId;
    }

    public synchronized void addUser(String providerId, String text) {
        entries.add(new Entry(Role.USER, key(providerId), text));
    }

    /**
     * Roll back the trailing user entry when a turn fails before its CLI process ever launches,
     * so repeated launch failures do not accumulate duplicate prompts in the handoff.
     */
    public synchronized boolean removeLastUserEntry(String providerId, String text) {
        if (entries.isEmpty()) {
            return false;
        }
        Entry last = entries.get(entries.size() - 1);
        if (last.role() == Role.USER
                && last.providerId().equals(key(providerId))
                && last.text().equals(text == null ? "" : text)) {
            entries.remove(entries.size() - 1);
            return true;
        }
        return false;
    }

    public synchronized void addAssistant(String providerId, String text) {
        if (text != null && !text.isBlank()) {
            entries.add(new Entry(Role.ASSISTANT, key(providerId), text));
        }
    }

    /** Mark every current entry as already known by this provider's native CLI session. */
    public synchronized void markSynced(String providerId) {
        state(providerId).syncedEntries = entries.size();
    }

    /**
     * Render the turns this provider has not seen. The newest content wins when the safety cap is
     * reached, mirroring context compaction while keeping the command line comfortably bounded.
     *
     * <p>"Has not seen" is what this side can know, and it is deliberately the cautious reading: a turn is
     * only ever counted as seen once it completed and answered, so a turn the user stopped is handed off
     * again even though the native session being resumed alongside it may well hold that question already.
     * The alternative is to claim a session this side cannot read took the question, and be wrong about it
     * — which loses the question from the conversation for good. So the preamble says the overlap is
     * possible and what to do with it, rather than asserting the session missed everything below.
     */
    public synchronized String handoffFor(String providerId) {
        ProviderState state = state(providerId);
        int from = Math.max(0, Math.min(state.syncedEntries, entries.size()));
        if (from == entries.size()) {
            return "";
        }

        StringBuilder transcript = new StringBuilder();
        for (int i = from; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            if (transcript.length() > 0) {
                transcript.append("\n\n");
            }
            if (entry.role() == Role.USER) {
                transcript.append("User");
            } else {
                transcript.append("Assistant");
                if (!entry.providerId().isBlank()) {
                    transcript.append(" (").append(entry.providerId()).append(')');
                }
            }
            transcript.append(":\n").append(entry.text());
        }

        String full = transcript.toString();
        String body = tailWithinUtf8Bytes(full, MAX_HANDOFF_UTF8_BYTES);
        boolean truncated = body.length() < full.length();
        return "The visible conversation continued while this CLI session was not active, or a turn it "
                + "was given was interrupted before it finished - so part of the transcript below may "
                + "already be in this session. Incorporate whatever is missing into the existing "
                + "conversation and answer the user's new message normally. Anything you recognise is the "
                + "same turn rather than a new one, and is not to be answered again. Do not repeat or "
                + "summarize the transcript unless asked.\n\n"
                + "<provider-handoff>\n"
                + (truncated ? "[Earlier handoff content was compacted; the newest content follows.]\n" : "")
                + body
                + "\n</provider-handoff>";
    }

    public synchronized List<Entry> entries() {
        return List.copyOf(entries);
    }

    public synchronized void clear() {
        entries.clear();
        providers.clear();
    }

    private ProviderState state(String providerId) {
        return providers.computeIfAbsent(key(providerId), ignored -> new ProviderState());
    }

    private static String key(String providerId) {
        return providerId == null ? "" : providerId;
    }

    /** Return the longest suffix of {@code text} whose UTF-8 encoding is at most {@code maxBytes}. */
    static String tailWithinUtf8Bytes(String text, int maxBytes) {
        if (text == null || text.isEmpty() || maxBytes <= 0) {
            return "";
        }
        int utf8Bytes = 0;
        int start = text.length();
        while (start > 0) {
            int cp = Character.codePointBefore(text, start);
            int cpBytes = utf8Length(cp);
            if (utf8Bytes + cpBytes > maxBytes) {
                break;
            }
            utf8Bytes += cpBytes;
            start -= Character.charCount(cp);
        }
        return start == 0 ? text : text.substring(start);
    }

    private static int utf8Length(int codePoint) {
        if (codePoint <= 0x7F) {
            return 1;
        }
        if (codePoint <= 0x7FF) {
            return 2;
        }
        if (codePoint <= 0xFFFF) {
            return 3;
        }
        return 4;
    }
}
