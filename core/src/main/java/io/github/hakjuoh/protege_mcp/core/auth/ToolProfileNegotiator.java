package io.github.hakjuoh.protege_mcp.core.auth;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Fail-closed per-session {@link ToolProfile} negotiation, server ceiling containment, and OAuth
 * {@code profile:<id>} scope enforcement (ADR 0011 Decision #6).
 */
public final class ToolProfileNegotiator {

    public static final String PROFILE_SCOPE_PREFIX = "profile:";
    public static final String QUERY_PARAM = "tool_profile";
    public static final String HEADER_NAME = "X-Protege-Tool-Profile";
    public static final String META_KEY = "tool_profile";
    public static final String EXPERIMENTAL_CAPABILITY_KEY = "protege-mcp/tool-profile";

    public static final String ERROR_INVALID_TOOL_PROFILE = "invalid_tool_profile";
    public static final String ERROR_CONFLICTING_TOOL_PROFILES = "conflicting_tool_profiles";
    public static final String ERROR_TOOL_PROFILE_EXCEEDS_CEILING = "tool_profile_exceeds_ceiling";
    public static final String ERROR_SESSION_PROFILE_MISMATCH = "session_profile_mismatch";

    private static final Set<String> EXTERNAL_TERM_TOOLS = Set.of(
            "search_external_terms", "inspect_external_term", "propose_term_reuse");

    /**
     * Live interactive UI tools that are advertised and callable only within an active
     * Protégé Ontology Assistant session (excluded from external MCP client sessions).
     */
    public static final Set<String> ASSISTANT_ONLY_TOOLS = Set.of(
            BuiltInTool.ASK_USER_CHOICE.wireName(),
            BuiltInTool.FOCUS_ENTITY_IN_UI.wireName());

    public static boolean isAssistantOnly(String toolName) {
        return toolName != null && ASSISTANT_ONLY_TOOLS.contains(toolName);
    }

    /**
     * Restrict {@code catalogTools} to tools appropriate for the connecting session surface.
     * External MCP clients do not see Ontology Assistant-only UI tools; Ontology Assistant
     * sessions receive them in addition to the standard catalog (still bounded by tool profile).
     */
    public static Set<String> filterCatalogForSession(Set<String> catalogTools, boolean assistantSession) {
        if (catalogTools == null || catalogTools.isEmpty()) {
            return Set.of();
        }
        if (assistantSession) {
            return Collections.unmodifiableSet(new LinkedHashSet<>(catalogTools));
        }
        Set<String> filtered = new LinkedHashSet<>(catalogTools.size());
        for (String tool : catalogTools) {
            if (!ASSISTANT_ONLY_TOOLS.contains(tool)) {
                filtered.add(tool);
            }
        }
        return Collections.unmodifiableSet(filtered);
    }

    private ToolProfileNegotiator() {
    }

    /** Typed fail-closed negotiation rejection carrying HTTP status and structured error code. */
    public static final class NegotiationException extends IllegalArgumentException {

        private final int httpStatus;
        private final String errorCode;

        public NegotiationException(int httpStatus, String errorCode, String message) {
            super(message);
            this.httpStatus = httpStatus;
            this.errorCode = Objects.requireNonNull(errorCode, "errorCode");
        }

        public int httpStatus() {
            return httpStatus;
        }

        public String errorCode() {
            return errorCode;
        }
    }

    /** Profile values carried inside MCP {@code initialize} request parameters. */
    public record InitializeChannels(
            boolean hasMetaProfile,
            Object metaProfileValue,
            boolean hasExperimentalProfile,
            Object experimentalProfileValue) {

        public static InitializeChannels none() {
            return new InitializeChannels(false, null, false, null);
        }

        /** Extract {@code _meta.tool_profile} and {@code capabilities.experimental["protege-mcp/tool-profile"]}. */
        public static InitializeChannels fromMaps(Map<String, Object> meta,
                Map<String, Object> experimental) {
            boolean hasMeta = meta != null && meta.containsKey(META_KEY);
            Object metaValue = hasMeta ? meta.get(META_KEY) : null;
            boolean hasExperimental = experimental != null
                    && experimental.containsKey(EXPERIMENTAL_CAPABILITY_KEY);
            Object experimentalValue = hasExperimental
                    ? experimental.get(EXPERIMENTAL_CAPABILITY_KEY) : null;
            return new InitializeChannels(hasMeta, metaValue, hasExperimental, experimentalValue);
        }

        /** Extract {@code initialize} channels from raw JSON-RPC {@code params}. */
        @SuppressWarnings("unchecked")
        public static InitializeChannels fromInitializeParams(Object params) {
            if (!(params instanceof Map<?, ?> map)) {
                return none();
            }
            Map<String, Object> meta = map.get("_meta") instanceof Map<?, ?> m
                    ? (Map<String, Object>) m : null;
            Map<String, Object> experimental = null;
            if (map.get("capabilities") instanceof Map<?, ?> caps
                    && caps.get("experimental") instanceof Map<?, ?> exp) {
                experimental = (Map<String, Object>) exp;
            }
            return fromMaps(meta, experimental);
        }
    }

    /** Effective negotiated session profile and precomputed allowed tool set on a transport catalog. */
    public record NegotiatedProfile(
            ToolProfile serverCeiling,
            ToolProfile requestedProfile,
            Set<ToolProfile> oauthProfiles,
            Set<String> allowedTools,
            String effectiveId) {

        public boolean allows(String toolName) {
            return toolName != null && !toolName.isBlank() && allowedTools.contains(toolName);
        }
    }

    /** All OAuth profile scopes supported by the embedded authorization server. */
    public static Set<String> oauthProfileScopeStrings() {
        Set<String> scopes = new LinkedHashSet<>();
        for (ToolProfile profile : ToolProfile.values()) {
            scopes.add(PROFILE_SCOPE_PREFIX + profile.id());
        }
        return Collections.unmodifiableSet(scopes);
    }

    /** Parse an optional {@code profile:<id>} token; non-profile tokens yield empty, malformed fails closed. */
    public static Optional<ToolProfile> parseProfileScopeToken(String token) {
        if (token == null || !token.startsWith(PROFILE_SCOPE_PREFIX)) {
            return Optional.empty();
        }
        String rawProfile = token.substring(PROFILE_SCOPE_PREFIX.length());
        if (rawProfile.isBlank()) {
            throw new IllegalArgumentException(
                    "Invalid profile OAuth scope '" + token + "'. Expected profile:full, "
                            + "profile:authoring, profile:qc-only, or profile:read-only.");
        }
        return Optional.of(ToolProfile.parse(rawProfile));
    }

    /** Extract all {@code profile:<id>} constraints from a principal's granted capabilities/scopes. */
    public static Set<ToolProfile> parseOAuthProfileScopes(Collection<String> tokens) {
        if (tokens == null || tokens.isEmpty()) {
            return Set.of();
        }
        Set<ToolProfile> profiles = new LinkedHashSet<>();
        for (String token : tokens) {
            parseProfileScopeToken(token).ifPresent(profiles::add);
        }
        return Collections.unmodifiableSet(profiles);
    }

    /**
     * Minimal capabilities needed when an OAuth client requests only {@code profile:<id>} scopes
     * without explicit {@code mcp}, {@code read}, or {@code ontology:*} tokens. Returns {@code null}
     * when any requested profile includes {@link ToolProfile#FULL}.
     */
    public static Set<String> baselineCapabilitiesForProfile(ToolProfile profile) {
        if (profile == null || profile == ToolProfile.FULL) {
            return null;
        }
        Set<String> capabilities = new LinkedHashSet<>();
        for (String toolName : profile.explicitAllowedTools()) {
            if (!ToolCapabilityCatalog.names().contains(toolName)) {
                continue;
            }
            for (String required : ToolCapabilityCatalog.required(toolName)) {
                if (EXTERNAL_TERM_TOOLS.contains(toolName)
                        && Capability.NETWORK_ACCESS.value().equals(required)) {
                    capabilities.add(Capability.EXTERNAL_TERMS_READ.value());
                } else {
                    capabilities.add(required);
                }
            }
        }
        return Collections.unmodifiableSet(capabilities);
    }

    /** All tools from {@code catalogTools} allowed by {@code profile}. */
    public static Set<String> allowedToolsFor(ToolProfile profile, Set<String> catalogTools) {
        ToolProfile effective = profile == null ? ToolProfile.FULL : profile;
        if (catalogTools == null || catalogTools.isEmpty()) {
            return Set.of();
        }
        if (effective == ToolProfile.FULL) {
            return Collections.unmodifiableSet(new LinkedHashSet<>(catalogTools));
        }
        Set<String> allowed = new LinkedHashSet<>();
        for (String tool : catalogTools) {
            if (effective.allows(tool)) {
                allowed.add(tool);
            }
        }
        return Collections.unmodifiableSet(allowed);
    }

    /** Negotiate a new session's tool profile under {@code serverCeiling} and OAuth scope constraints. */
    public static NegotiatedProfile negotiate(
            ToolProfile serverCeiling,
            Collection<String> principalCapabilities,
            Set<String> catalogTools,
            List<String> queryProfiles,
            List<String> headerProfiles,
            InitializeChannels initChannels) {
        ToolProfile ceiling = serverCeiling == null ? ToolProfile.FULL : serverCeiling;
        Set<String> catalog = catalogTools == null ? Set.of() : catalogTools;
        Set<ToolProfile> oauthProfiles;
        try {
            oauthProfiles = parseOAuthProfileScopes(principalCapabilities);
        } catch (IllegalArgumentException invalid) {
            throw new NegotiationException(403, ERROR_INVALID_TOOL_PROFILE, invalid.getMessage());
        }

        Set<String> ceilingAllowed = new LinkedHashSet<>(allowedToolsFor(ceiling, catalog));
        for (ToolProfile oauthProfile : oauthProfiles) {
            ceilingAllowed.retainAll(allowedToolsFor(oauthProfile, catalog));
        }
        Set<String> unmodifiableCeiling = Collections.unmodifiableSet(ceilingAllowed);

        Map<String, ToolProfile> channelSelections = collectChannelSelections(
                queryProfiles, headerProfiles, initChannels);
        ToolProfile requested = collapseConsistentSelection(channelSelections);

        if (requested == null) {
            return new NegotiatedProfile(ceiling, null, oauthProfiles, unmodifiableCeiling,
                    resolveEffectiveId(ceiling, oauthProfiles, unmodifiableCeiling, catalog));
        }

        Set<String> requestedAllowed = allowedToolsFor(requested, catalog);
        if (!unmodifiableCeiling.containsAll(requestedAllowed)) {
            List<String> disallowed = new ArrayList<>();
            for (String tool : requestedAllowed) {
                if (!unmodifiableCeiling.contains(tool)) {
                    disallowed.add(tool);
                    if (disallowed.size() >= 5) {
                        break;
                    }
                }
            }
            throw new NegotiationException(403, ERROR_TOOL_PROFILE_EXCEEDS_CEILING,
                    "Requested tool profile '" + requested.id()
                            + "' exceeds the permitted server/OAuth ceiling ("
                            + describeCeiling(ceiling, oauthProfiles)
                            + "); disallowed tools include: " + String.join(", ", disallowed) + ".");
        }
        return new NegotiatedProfile(ceiling, requested, oauthProfiles, requestedAllowed,
                requested.id());
    }

    /**
     * Validate query/header profile parameters sent alongside an already-initialized session id.
     * Matching the session's bound effective profile is permitted (e.g. a configured endpoint URL with
     * {@code ?tool_profile=qc-only}); any conflicting or invalid profile fails closed.
     */
    public static void validateFollowUp(NegotiatedProfile bound, List<String> queryProfiles,
            List<String> headerProfiles) {
        if (bound == null) {
            return;
        }
        Map<String, ToolProfile> selections = collectChannelSelections(
                queryProfiles, headerProfiles, InitializeChannels.none());
        ToolProfile supplied = collapseConsistentSelection(selections);
        if (supplied != null && !supplied.id().equals(bound.effectiveId())) {
            throw new NegotiationException(400, ERROR_SESSION_PROFILE_MISMATCH,
                    "Request tool profile '" + supplied.id()
                            + "' conflicts with this session's bound profile '"
                            + bound.effectiveId() + "'. Start a new session to change profiles.");
        }
    }

    private static Map<String, ToolProfile> collectChannelSelections(
            List<String> queryProfiles,
            List<String> headerProfiles,
            InitializeChannels initChannels) {
        Map<String, ToolProfile> selections = new LinkedHashMap<>();
        collectStringChannel("query:" + QUERY_PARAM, queryProfiles, selections);
        collectStringChannel("header:" + HEADER_NAME, headerProfiles, selections);
        if (initChannels != null) {
            if (initChannels.hasMetaProfile()) {
                selections.put("initialize._meta." + META_KEY,
                        parseInitializeObject("initialize._meta." + META_KEY,
                                initChannels.metaProfileValue()));
            }
            if (initChannels.hasExperimentalProfile()) {
                selections.put("initialize.capabilities.experimental[" + EXPERIMENTAL_CAPABILITY_KEY + "]",
                        parseInitializeObject(
                                "initialize.capabilities.experimental[" + EXPERIMENTAL_CAPABILITY_KEY + "]",
                                initChannels.experimentalProfileValue()));
            }
        }
        return selections;
    }

    private static void collectStringChannel(String channelName, List<String> values,
            Map<String, ToolProfile> out) {
        if (values == null || values.isEmpty()) {
            return;
        }
        ToolProfile parsed = null;
        for (String value : values) {
            ToolProfile candidate;
            try {
                candidate = ToolProfile.parse(value);
            } catch (IllegalArgumentException invalid) {
                throw new NegotiationException(400, ERROR_INVALID_TOOL_PROFILE,
                        "Invalid tool profile on " + channelName + ": " + invalid.getMessage());
            }
            if (parsed == null) {
                parsed = candidate;
            } else if (parsed != candidate) {
                throw new NegotiationException(400, ERROR_CONFLICTING_TOOL_PROFILES,
                        "Conflicting tool profiles on " + channelName + ": '" + parsed.id()
                                + "' vs '" + candidate.id() + "'.");
            }
        }
        if (parsed != null) {
            out.put(channelName, parsed);
        }
    }

    private static ToolProfile parseInitializeObject(String channelName, Object raw) {
        if (!(raw instanceof String text)) {
            throw new NegotiationException(400, ERROR_INVALID_TOOL_PROFILE,
                    "Tool profile on " + channelName + " must be a non-empty string.");
        }
        try {
            return ToolProfile.parse(text);
        } catch (IllegalArgumentException invalid) {
            throw new NegotiationException(400, ERROR_INVALID_TOOL_PROFILE,
                    "Invalid tool profile on " + channelName + ": " + invalid.getMessage());
        }
    }

    private static ToolProfile collapseConsistentSelection(Map<String, ToolProfile> selections) {
        if (selections.isEmpty()) {
            return null;
        }
        ToolProfile selected = null;
        String firstChannel = null;
        for (Map.Entry<String, ToolProfile> entry : selections.entrySet()) {
            if (selected == null) {
                selected = entry.getValue();
                firstChannel = entry.getKey();
            } else if (selected != entry.getValue()) {
                throw new NegotiationException(400, ERROR_CONFLICTING_TOOL_PROFILES,
                        "Conflicting tool profiles across request channels: " + firstChannel
                                + "='" + selected.id() + "' vs " + entry.getKey()
                                + "='" + entry.getValue().id() + "'.");
            }
        }
        return selected;
    }

    private static String resolveEffectiveId(ToolProfile ceiling, Set<ToolProfile> oauthProfiles,
            Set<String> effectiveAllowed, Set<String> catalog) {
        if (oauthProfiles.isEmpty()) {
            return ceiling.id();
        }
        if (ceiling == ToolProfile.FULL && oauthProfiles.size() == 1) {
            return oauthProfiles.iterator().next().id();
        }
        for (ToolProfile oauthProfile : oauthProfiles) {
            if (allowedToolsFor(oauthProfile, catalog).equals(effectiveAllowed)) {
                return oauthProfile.id();
            }
        }
        for (ToolProfile candidate : ToolProfile.values()) {
            if (allowedToolsFor(candidate, catalog).equals(effectiveAllowed)) {
                return candidate.id();
            }
        }
        TreeSet<String> parts = new TreeSet<>();
        if (ceiling != ToolProfile.FULL) {
            parts.add(ceiling.id());
        }
        for (ToolProfile p : oauthProfiles) {
            if (p != ToolProfile.FULL) {
                parts.add(p.id());
            }
        }
        return parts.isEmpty() ? ToolProfile.FULL.id() : String.join("+", parts);
    }

    private static String describeCeiling(ToolProfile ceiling, Set<ToolProfile> oauthProfiles) {
        List<String> parts = new ArrayList<>();
        parts.add("server=" + ceiling.id());
        if (!oauthProfiles.isEmpty()) {
            List<String> scopeIds = oauthProfiles.stream().map(p -> PROFILE_SCOPE_PREFIX + p.id()).toList();
            parts.add("oauth=" + String.join(",", scopeIds));
        }
        return String.join(", ", parts);
    }
}
