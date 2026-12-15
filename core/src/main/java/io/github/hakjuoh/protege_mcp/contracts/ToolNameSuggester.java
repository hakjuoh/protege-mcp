package io.github.hakjuoh.protege_mcp.contracts;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;
import io.modelcontextprotocol.spec.McpSchema.Tool;

/**
 * Deterministic unknown-tool name suggestion ranking and {@code -32602} remediation messages
 * for full-flat MCP tool catalogs.
 */
public final class ToolNameSuggester {

    public static final int DEFAULT_MAX_SUGGESTIONS = 5;
    private static final int MAX_UNKNOWN_NAME_LENGTH = 128;
    private static final Pattern SPLIT_TOKENS = Pattern.compile("[\\s_-]+");

    private ToolNameSuggester() {
    }

    public record Candidate(String name, String familyId, String description) {
    }

    private record Ranked(Candidate candidate, int matchedWords, int nameMatches,
            int familyMatch, int leadMatch) {
    }

    public static List<Candidate> fromTools(Collection<Tool> tools) {
        if (tools == null || tools.isEmpty()) {
            return List.of();
        }
        List<Candidate> candidates = new ArrayList<>(tools.size());
        for (Tool tool : tools) {
            if (tool != null && tool.name() != null) {
                candidates.add(new Candidate(
                        tool.name(),
                        BuiltInTool.familyIdOf(tool.name()),
                        tool.description()));
            }
        }
        return List.copyOf(candidates);
    }

    public static List<String> suggest(String requestedName, Collection<Candidate> candidates,
            int maxSuggestions) {
        if (requestedName == null || candidates == null || maxSuggestions <= 0) {
            return List.of();
        }
        String trimmed = requestedName.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_UNKNOWN_NAME_LENGTH) {
            return List.of();
        }
        List<String> words = tokenize(trimmed);
        if (words.isEmpty()) {
            return List.of();
        }
        List<Ranked> scored = new ArrayList<>();
        for (Candidate candidate : candidates) {
            if (candidate == null || candidate.name() == null) {
                continue;
            }
            String descLead = (candidate.description() == null ? "" : candidate.description())
                    .trim().toLowerCase(Locale.ROOT);
            String familyId = candidate.familyId() == null ? "" : candidate.familyId();
            String searchBlob = (candidate.name() + " " + candidate.name().replace('_', ' ')
                    + " " + familyId + " " + descLead).toLowerCase(Locale.ROOT);
            int matched = 0;
            int nameHits = 0;
            int familyHit = 0;
            int leadHit = 0;
            String lowerName = candidate.name().toLowerCase(Locale.ROOT);
            String lowerFamily = familyId.toLowerCase(Locale.ROOT);
            for (String word : words) {
                if (searchBlob.contains(word)) {
                    matched++;
                }
                if (lowerName.contains(word)) {
                    nameHits++;
                }
                if (lowerFamily.contains(word)) {
                    familyHit = 1;
                }
                if (descLead.startsWith(word)) {
                    leadHit = 1;
                }
            }
            if (matched > 0) {
                scored.add(new Ranked(candidate, matched, nameHits, familyHit, leadHit));
            }
        }
        scored.sort(Comparator
                .comparingInt(Ranked::matchedWords).reversed()
                .thenComparing(Comparator.comparingInt(Ranked::nameMatches).reversed())
                .thenComparing(Comparator.comparingInt(Ranked::familyMatch).reversed())
                .thenComparing(Comparator.comparingInt(Ranked::leadMatch).reversed())
                .thenComparing(r -> r.candidate().name()));
        List<String> out = new ArrayList<>(Math.min(maxSuggestions, scored.size()));
        for (int i = 0; i < scored.size() && i < maxSuggestions; i++) {
            out.add(scored.get(i).candidate().name());
        }
        return out;
    }

    public static String formatUnknownToolMessage(String requestedName,
            Collection<Candidate> candidates) {
        List<String> suggestions = suggest(requestedName, candidates, DEFAULT_MAX_SUGGESTIONS);
        StringBuilder sb = new StringBuilder("Unknown MCP tool '").append(requestedName).append("'.");
        if (!suggestions.isEmpty()) {
            sb.append(" Did you mean: ").append(String.join(", ", suggestions)).append('?');
        }
        return sb.toString();
    }

    private static List<String> tokenize(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        Set<String> unique = new LinkedHashSet<>();
        for (String token : SPLIT_TOKENS.split(raw.trim().toLowerCase(Locale.ROOT))) {
            if (!token.isBlank()) {
                unique.add(token);
            }
        }
        return List.copyOf(unique);
    }
}
