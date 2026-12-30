package io.github.hakjuoh.protege_mcp.tools;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.hakjuoh.protege_mcp.contracts.ContractJson;
import io.github.hakjuoh.protege_mcp.contracts.schema.Items;
import io.github.hakjuoh.protege_mcp.contracts.schema.McpTool;
import io.github.hakjuoh.protege_mcp.contracts.schema.OneOfModes;
import io.github.hakjuoh.protege_mcp.contracts.schema.Param;
import io.github.hakjuoh.protege_mcp.core.auth.BuiltInTool;
import io.github.hakjuoh.protege_mcp.external.ExternalProviderGateway;
import io.github.hakjuoh.protege_mcp.external.ProviderFailure;
import io.github.hakjuoh.protege_mcp.external.ProviderInspectRequest;
import io.github.hakjuoh.protege_mcp.external.ProviderPolicyBindings;
import io.github.hakjuoh.protege_mcp.external.ProviderResult;
import io.github.hakjuoh.protege_mcp.external.ProviderSearchRequest;
import io.github.hakjuoh.protege_mcp.external.ProviderSessionScope;
import io.github.hakjuoh.protege_mcp.policy.ProjectPolicy;
import io.github.hakjuoh.protege_mcp.server.AuthenticatedPrincipal;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/** Public project-governed external term search and inspection tools. */
public final class ExternalTermTools {

    private static final ObjectMapper JSON = ContractJson.mapper();
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};
    private static final String IDENTIFIER_PATTERN = "^[A-Za-z][A-Za-z0-9_.-]{0,63}$";
    private static final String LANGUAGE_PATTERN = "^[A-Za-z]{2,8}(?:-[A-Za-z0-9]{1,8})*$";
    private static final String ABSOLUTE_IRI_PATTERN = "^[A-Za-z][A-Za-z0-9+.-]*:.+$";
    private static final String HTTPS_URL_PATTERN = "^[Hh][Tt][Tt][Pp][Ss]://.+$";
    private static final String DIGEST_PATTERN = "^sha256:[0-9a-f]{64}$";

    private final ToolContext context;

    ExternalTermTools(ToolContext context) {
        this.context = context;
    }

    public static void register(ToolRegistry tools, ToolContext context) {
        tools.registerAnnotated(new ExternalTermTools(context));
    }

    @McpTool(
            tool = BuiltInTool.SEARCH_EXTERNAL_TERMS,
            title = "Search External Terms",
            description = "Search one project-enabled external terminology provider. Call "
                    + "get_project_policy first. If the requested provider is absent and the saved "
                    + "project coordinates plus owner binding are known, call write_project_policy "
                    + "once with patch.external_terms.providers, then get_project_policy once "
                    + "before retrying this search. Each provider row uses id (not provider_id), "
                    + "profile, enabled, origin_alias, and credential_id when profile=ontoportal; "
                    + "the providers array is replaced as a whole, so preserve existing rows. "
                    + "BioPortal and AgroPortal use ontoportal; EMBL-EBI OLS uses ols4. Results "
                    + "are bounded evidence only and never cause automatic reuse or ontology "
                    + "mutation. Continue with the opaque next_cursor without resubmitting search "
                    + "fields.",
            readOnly = true,
            idempotent = true,
            openWorld = true)
    public SearchExternalTermsOutput searchExternalTerms(SearchExternalTermsInput input) {
        McpSyncServerExchange exchange = ToolRegistry.currentExchange();
        Map<String, Object> args = JSON.convertValue(input, MAP_TYPE);
        String cursor = input.cursor();
        ProviderSearchRequest initial = null;
        if (cursor == null) {
            String providerId = identifier(requireNonBlank(input.providerId(), "provider_id"), "provider_id");
            ProviderPolicy provider = resolveProvider(context, exchange, args, providerId);
            List<String> ontologies = normalizeIdentifiers(
                    input.ontologies() == null ? List.of() : input.ontologies(), "ontology");
            if (ontologies.isEmpty() && !provider.ontologies().isEmpty()) {
                if (provider.ontologies().size() > 16) {
                    throw new ToolArgException("provider_ontology_filter_required",
                            "Select at most 16 ontologies from the project provider policy.", false);
                }
                ontologies = provider.ontologies();
            }
            String language = input.language();
            if (language == null) {
                language = provider.languages().isEmpty() ? "en" : provider.languages().get(0);
            }
            int limit = input.limit() != null ? input.limit() : provider.maxResults();
            initial = request(providerId, requireNonBlank(input.query(), "query"), ontologies,
                    language, limit);
            authorizeRequest(provider, initial);
        } else if (hasAny(args, "provider_id", "query", "ontologies", "language", "limit")) {
            throw new ToolArgException("provider_cursor_arguments_conflict",
                    "An opaque cursor must be used without new search arguments.", false);
        }

        try {
            ExternalProviderGateway.SearchOutcome outcome = context.externalProviders().search(
                    scope(context, exchange), initial, cursor,
                    providerId -> resolveProvider(context, exchange, args, providerId)
                            .invocation(context, exchange, args));
            List<ProviderResultOutput> items = outcome.page().items().stream()
                    .map(item -> JSON.convertValue(item.toJson(), ProviderResultOutput.class))
                    .toList();
            return new SearchExternalTermsOutput(
                    outcome.providerId(),
                    outcome.profile(),
                    items,
                    outcome.page().total(),
                    items.size(),
                    outcome.page().fetchedAt().toString(),
                    outcome.page().retries(),
                    outcome.cacheHit(),
                    outcome.nextCursor(),
                    outcome.nextCursor() != null ? 300 : null);
        } catch (ProviderFailure failure) {
            throw providerFailure(failure);
        }
    }

    @McpTool(
            tool = BuiltInTool.INSPECT_EXTERNAL_TERM,
            title = "Inspect External Term",
            description = "Fetch bounded direct evidence for one external term returned by "
                    + "search_external_terms from a project-enabled provider. Preserve the exact "
                    + "provider_id, ontology id, and IRI from the search result; do not infer or "
                    + "normalize them. Set fresh=true to bypass both cache reads and writes. The "
                    + "current project policy, owner endpoint binding, credentials, and network "
                    + "authority are rechecked before use.",
            readOnly = true,
            idempotent = true,
            openWorld = true)
    public InspectExternalTermOutput inspectExternalTerm(InspectExternalTermInput input) {
        McpSyncServerExchange exchange = ToolRegistry.currentExchange();
        Map<String, Object> args = JSON.convertValue(input, MAP_TYPE);
        String providerId = identifier(requireNonBlank(input.providerId(), "provider_id"), "provider_id");
        ProviderPolicy provider = resolveProvider(context, exchange, args, providerId);
        ProviderInspectRequest inspection;
        try {
            String language = input.language();
            if (language == null && !provider.languages().isEmpty()) {
                language = provider.languages().get(0);
            }
            inspection = new ProviderInspectRequest(providerId,
                    requireNonBlank(input.ontology(), "ontology"),
                    requireNonBlank(input.iri(), "iri"),
                    language);
        } catch (IllegalArgumentException invalid) {
            throw new ToolArgException("provider_request_invalid", invalid.getMessage(), false);
        }
        authorizeRequest(provider, inspection);
        boolean fresh = Boolean.TRUE.equals(input.fresh());
        try {
            ExternalProviderGateway.InspectOutcome outcome = context.externalProviders().inspect(
                    inspection, requested -> resolveProvider(context, exchange, args, requested)
                            .invocation(context, exchange, args, fresh));
            return new InspectExternalTermOutput(
                    JSON.convertValue(outcome.result().toJson(), ProviderResultOutput.class),
                    outcome.cacheHit());
        } catch (ProviderFailure failure) {
            throw providerFailure(failure);
        }
    }

    private static String requireNonBlank(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new ToolArgException("Missing required argument: '" + field + "'.");
        }
        return value;
    }

    @OneOfModes({
            @OneOfModes.Mode(required = {"provider_id", "query"}, forbidden = {"cursor"}),
            @OneOfModes.Mode(required = {"cursor"},
                    forbidden = {"provider_id", "query", "ontologies", "language", "limit"})
    })
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SearchExternalTermsInput(
            @JsonProperty("provider_id")
            @Param(pattern = IDENTIFIER_PATTERN,
                    description = "Exact enabled external_terms.providers[].id from project policy. This tool input "
                            + "is named provider_id, but the policy row field is id (not provider_id). If the "
                            + "provider is absent, call get_project_policy, then write_project_policy once with "
                            + "a patch containing the complete replacement providers array; do not infer "
                            + "endpoints, credentials, or provider configuration from local files.")
            String providerId,

            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional explicit project policy path. Normally omit it so project policy is "
                            + "discovered from the active ontology.")
            String policyPath,

            @Param(enumValues = {"deny", "allow"},
                    description = "Per-call network override: 'allow' permits outbound provider requests when policy allows, 'deny' forces offline/cache-only.")
            String network,

            @Param(minLength = 1, maxLength = 512,
                    description = "Literal search text to send to the declared provider; never substitute a locally inferred term.")
            String query,

            @Param(maxItems = 16,
                    description = "Optional provider ontology IDs. Omit to use the provider's configured scope.")
            @Items(pattern = IDENTIFIER_PATTERN)
            List<String> ontologies,

            @Param(maxLength = 64, pattern = LANGUAGE_PATTERN,
                    description = "Optional BCP 47 language preference supported by the provider.")
            String language,

            @Param(min = 1, max = 100,
                    description = "Maximum results requested from this provider call (1-100).")
            Integer limit,

            @Param(minLength = 1, maxLength = 512,
                    description = "Opaque next_cursor from an earlier result. When present, send cursor alone; "
                            + "do not repeat provider_id, query, ontologies, language, or limit.")
            String cursor) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record InspectExternalTermInput(
            @JsonProperty("provider_id")
            @Param(required = true, pattern = IDENTIFIER_PATTERN,
                    description = "Exact enabled external_terms.providers[].id from project policy. This tool input "
                            + "is named provider_id, but the policy row field is id (not provider_id). If the "
                            + "provider is absent, call get_project_policy, then write_project_policy once with "
                            + "a patch containing the complete replacement providers array; do not infer "
                            + "endpoints, credentials, or provider configuration from local files.")
            String providerId,

            @JsonProperty("policy_path")
            @Param(minLength = 1, maxLength = 4096,
                    description = "Optional explicit project policy path. Normally omit it so project policy is "
                            + "discovered from the active ontology.")
            String policyPath,

            @Param(enumValues = {"deny", "allow"},
                    description = "Per-call network override: 'allow' permits outbound provider requests when policy allows, 'deny' forces offline/cache-only.")
            String network,

            @Param(required = true, pattern = IDENTIFIER_PATTERN,
                    description = "Target ontology identifier within the selected external provider.")
            String ontology,

            @Param(required = true, minLength = 3, maxLength = 4096, pattern = ABSOLUTE_IRI_PATTERN,
                    description = "Absolute IRI of the external term to inspect.")
            String iri,

            @Param(maxLength = 64, pattern = LANGUAGE_PATTERN,
                    description = "Optional BCP 47 language preference for term labels and definitions.")
            String language,

            @Param(description = "When true, bypass the local cache and fetch a fresh record from the provider (default false).")
            Boolean fresh) {
    }

    @OneOfModes({
            @OneOfModes.Mode(required = {"next_cursor", "cursor_expires_in_seconds"}),
            @OneOfModes.Mode(forbidden = {"next_cursor", "cursor_expires_in_seconds"})
    })
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SearchExternalTermsOutput(
            @JsonProperty("provider_id")
            @Param(required = true, pattern = IDENTIFIER_PATTERN, description = "Provider identifier that served the query.")
            String providerId,
            @Param(required = true, pattern = IDENTIFIER_PATTERN, description = "Provider protocol profile (e.g. ols4, ontoportal).")
            String profile,
            @Param(required = true, maxItems = 100, description = "Bounded page of external terminology matches.")
            List<ProviderResultOutput> items,
            @Param(required = true, min = 0, max = Integer.MAX_VALUE, description = "Total matching results reported by the provider.")
            long total,
            @Param(required = true, min = 0, max = 100, description = "Number of items returned in this page.")
            int returned,
            @JsonProperty("fetched_at")
            @Param(required = true, minLength = 10, maxLength = 128, description = "ISO-8601 UTC timestamp when the page was fetched.")
            String fetchedAt,
            @Param(required = true, min = 0, max = 2, description = "Number of transient retries performed.")
            int retries,
            @JsonProperty("cache_hit")
            @Param(required = true, description = "True when served from the local cache.")
            boolean cacheHit,
            @JsonProperty("next_cursor")
            @Param(minLength = 1, maxLength = 512, description = "Opaque cursor for fetching the next page.")
            String nextCursor,
            @JsonProperty("cursor_expires_in_seconds")
            @Param(min = 1, max = 300, description = "Remaining lifetime of next_cursor in seconds.")
            Integer cursorExpiresInSeconds) {
    }

    public record InspectExternalTermOutput(
            @Param(required = true, description = "Direct external term evidence record.")
            ProviderResultOutput result,
            @JsonProperty("cache_hit")
            @Param(required = true, description = "True when served from the local cache.")
            boolean cacheHit) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ProviderResultOutput(
            @JsonProperty("provider_id")
            @Param(required = true, pattern = IDENTIFIER_PATTERN, description = "Provider identifier.")
            String providerId,
            @Param(required = true, pattern = IDENTIFIER_PATTERN, description = "Provider protocol profile.")
            String profile,
            @JsonProperty("source_ontology")
            @Param(required = true, pattern = IDENTIFIER_PATTERN, description = "Source ontology identifier within the provider.")
            String sourceOntology,
            @JsonProperty("source_ontology_iri")
            @Param(minLength = 3, maxLength = 4096, pattern = ABSOLUTE_IRI_PATTERN, description = "Source ontology IRI, if reported.")
            String sourceOntologyIri,
            @JsonProperty("entity_iri")
            @Param(required = true, minLength = 3, maxLength = 4096, pattern = ABSOLUTE_IRI_PATTERN, description = "Absolute IRI of the external term.")
            String entityIri,
            @JsonProperty("entity_type")
            @Param(required = true, pattern = IDENTIFIER_PATTERN, description = "OWL entity type reported by the provider.")
            String entityType,
            @Param(required = true, minItems = 1, maxItems = 16, description = "Localized preferred labels.")
            List<LocalizedTextOutput> labels,
            @Param(required = true, maxItems = 512, description = "Localized synonyms.")
            List<LocalizedTextOutput> synonyms,
            @Param(required = true, maxItems = 16, description = "Textual definitions or descriptions.")
            @Items(minLength = 1, maxLength = 8192)
            List<String> descriptions,
            @Param(minLength = 1, maxLength = 4096, description = "License IRI or name, if reported.")
            String license,
            @Param(minLength = 1, maxLength = 4096, description = "Provenance attribution, if reported.")
            String provenance,
            @JsonProperty("match_explanation")
            @Param(required = true, minLength = 1, maxLength = 1024, description = "Explanation of how the result matched the query.")
            String matchExplanation,
            @Param(required = true, minNumber = 0.0, maxNumber = 1.0, description = "Normalized match score (0.0-1.0).")
            double score,
            @JsonProperty("provider_version")
            @Param(minLength = 1, maxLength = 512, description = "Provider version string, if reported.")
            String providerVersion,
            @JsonProperty("provider_timestamp")
            @Param(required = true, minLength = 10, maxLength = 128, description = "Timestamp when the provider produced the record.")
            String providerTimestamp,
            @JsonProperty("source_url")
            @Param(required = true, minLength = 9, maxLength = 16_384, pattern = HTTPS_URL_PATTERN, description = "HTTPS URL of the upstream provider record.")
            String sourceUrl,
            @Param(required = true, min = 0, max = ProviderResult.MAX_RESULT_RETRIES, description = "Retry count for this lookup.")
            int retries,
            @Param(required = true, description = "True if the upstream term is marked deprecated/obsolete.")
            boolean deprecated,
            @JsonProperty("replaced_by")
            @Param(minLength = 3, maxLength = 4096, pattern = ABSOLUTE_IRI_PATTERN, description = "Replacement term IRI if deprecated.")
            String replacedBy,
            @JsonProperty("term_fingerprint")
            @Param(required = true, pattern = DIGEST_PATTERN, description = "SHA-256 fingerprint of the term identity.")
            String termFingerprint,
            @JsonProperty("result_fingerprint")
            @Param(required = true, pattern = DIGEST_PATTERN, description = "SHA-256 fingerprint of the full result record.")
            String resultFingerprint) {
    }

    public record LocalizedTextOutput(
            @Param(required = true, minLength = 1, maxLength = 4096, description = "Localized lexical string.")
            String value,
            @Param(required = true, maxLength = 64, pattern = LANGUAGE_PATTERN, description = "BCP 47 language tag.")
            String language) {
    }

    private static ProviderSearchRequest request(String providerId, String query,
            List<String> ontologies, String language, int limit) {
        try {
            return new ProviderSearchRequest(providerId, query, ontologies, language, limit, null);
        } catch (IllegalArgumentException invalid) {
            throw new ToolArgException("provider_request_invalid", invalid.getMessage(), false);
        }
    }

    private static ProviderPolicy resolveProvider(ToolContext context,
            McpSyncServerExchange exchange, Map<String, Object> args, String providerId) {
        DirectAccessPolicy.Rules rules = DirectAccessPolicy.resolve(context, exchange,
                Tools.optString(args, "policy_path"))
                .forExternalTermsNetwork()
                .withRequestNetwork(Tools.optString(args, "network"));
        ProjectPolicy policy = rules.policy();
        if (!policy.loaded() || !policy.valid()) {
            throw new ToolArgException("provider_policy_required",
                    "External providers require a valid project policy.", false);
        }
        if (!policy.valid()) {
            throw new ToolArgException("invalid_project_policy",
                    "Invalid project policy cannot authorize an external provider.", false);
        }
        Map<String, Object> selected = null;
        for (Map<String, Object> candidate : objects(object(
                policy.effective(), "external_terms").get("providers"))) {
            String id = string(candidate, "id");
            if (id != null && identifier(id, "provider id").equals(providerId)) {
                selected = candidate;
                break;
            }
        }
        if (selected == null) {
            throw new ToolArgException("provider_not_declared",
                    "The requested provider is not declared by project policy.", false);
        }
        if (!Boolean.TRUE.equals(selected.get("enabled"))) {
            throw new ToolArgException("provider_disabled",
                    "The requested provider is disabled by project policy.", false);
        }
        String profile = requiredString(selected, "profile");
        if (!context.externalProviders().supportsProfile(profile)) {
            throw new ToolArgException("provider_profile_unsupported",
                    "The requested provider profile is not supported by this release.", false);
        }
        return new ProviderPolicy(providerId, profile, requiredString(selected, "origin_alias"),
                string(selected, "credential_id"), normalizeIdentifiers(
                        strings(selected.get("ontologies")), "ontology"),
                normalizeLanguages(strings(selected.get("languages"))),
                integer(selected, "ttl_seconds", 900),
                "cache_ok".equals(string(selected, "freshness")),
                integer(selected, "max_results", 25), policy.digest(),
                projectFingerprint(policy), rules);
    }

    private static void authorizeRequest(ProviderPolicy policy, ProviderSearchRequest request) {
        boolean ontologiesAllowed = policy.ontologies().isEmpty()
                || !request.ontologies().isEmpty()
                && policy.ontologies().containsAll(request.ontologies());
        boolean languageAllowed = policy.languages().isEmpty()
                || policy.languages().contains(request.language());
        if (!ontologiesAllowed) {
            throw new ToolArgException("provider_ontology_denied",
                    "Search ontology filters are outside project policy.", false);
        }
        if (!languageAllowed) {
            throw new ToolArgException("provider_language_denied",
                    "Search language is outside project policy.", false);
        }
        if (request.limit() > policy.maxResults()) {
            throw new ToolArgException("provider_limit_denied",
                    "Search limit exceeds the project provider maximum.", false);
        }
    }

    private static void authorizeRequest(ProviderPolicy policy, ProviderInspectRequest request) {
        if (!policy.ontologies().isEmpty()
                && !policy.ontologies().contains(request.ontology())) {
            throw new ToolArgException("provider_ontology_denied",
                    "Inspection ontology is outside project policy.", false);
        }
        if (!policy.languages().isEmpty()
                && !policy.languages().contains(request.language())) {
            throw new ToolArgException("provider_language_denied",
                    "Inspection language is outside project policy.", false);
        }
    }

    static ProviderSessionScope scope(ToolContext context,
            McpSyncServerExchange exchange) {
        AuthenticatedPrincipal principal = principal(exchange);
        if (principal == null) {
            throw new ToolArgException("authorization_denied",
                    "Authenticated principal is required for provider state.", false);
        }
        return new ProviderSessionScope(principal.type(), principal.clientId(),
                principal.grantId(), context.revisions().workspaceId());
    }

    private static AuthenticatedPrincipal principal(McpSyncServerExchange exchange) {
        if (exchange == null) return AuthenticatedPrincipal.staticAdmin();
        Object value = exchange.transportContext() == null ? null
                : exchange.transportContext().get(AuthenticatedPrincipal.CONTEXT_KEY);
        return value instanceof AuthenticatedPrincipal principal ? principal : null;
    }

    private static ToolArgException providerFailure(ProviderFailure failure) {
        return new ToolArgException(failure.code(), failure.getMessage(), failure.details(),
                failure.retryable());
    }

    private static String identifier(String value, String field) {
        if (value == null || !value.matches("[A-Za-z][A-Za-z0-9_.-]{0,63}")) {
            throw new ToolArgException("provider_request_invalid", field + " is invalid.", false);
        }
        return value.toLowerCase(Locale.ROOT);
    }

    private static List<String> normalizeIdentifiers(List<String> values, String field) {
        List<String> result = new ArrayList<>();
        for (String value : values) {
            String normalized = identifier(value, field);
            if (!result.contains(normalized)) result.add(normalized);
        }
        result.sort(String::compareTo);
        return List.copyOf(result);
    }

    private static List<String> normalizeLanguages(List<String> values) {
        List<String> result = new ArrayList<>();
        for (String value : values) {
            if (value == null || value.length() > 64
                    || !value.matches("[A-Za-z]{2,8}(?:-[A-Za-z0-9]{1,8})*")) {
                throw new ToolArgException("provider_request_invalid",
                        "provider language is invalid.", false);
            }
            String normalized = value.toLowerCase(Locale.ROOT);
            if (!result.contains(normalized)) result.add(normalized);
        }
        return List.copyOf(result);
    }

    private static boolean hasAny(Map<String, Object> args, String... names) {
        for (String name : names) if (args.containsKey(name)) return true;
        return false;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> object(Map<String, Object> parent, String field) {
        Object value = parent.get(field);
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> objects(Object value) {
        if (!(value instanceof List<?> list)) return List.of();
        List<Map<String, Object>> result = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> map) result.add((Map<String, Object>) map);
        }
        return result;
    }

    private static List<String> strings(Object value) {
        if (!(value instanceof List<?> list)) return List.of();
        List<String> result = new ArrayList<>();
        for (Object item : list) if (item instanceof String text) result.add(text);
        return result;
    }

    private static String requiredString(Map<String, Object> value, String field) {
        String result = string(value, field);
        if (result == null) {
            throw new ToolArgException("invalid_project_policy",
                    "Project provider field " + field + " is unavailable.", false);
        }
        return result;
    }

    private static String string(Map<String, Object> value, String field) {
        Object result = value.get(field);
        return result instanceof String text ? text : null;
    }

    private static int integer(Map<String, Object> value, String field, int fallback) {
        Object result = value.get(field);
        return result instanceof Number number ? number.intValue() : fallback;
    }

    private static String projectFingerprint(ProjectPolicy policy) {
        String fingerprint = ProviderPolicyBindings.projectFingerprint(policy);
        if (fingerprint == null) {
            throw new ToolArgException("invalid_project_policy",
                    "Project identity is unavailable for provider authorization.", false);
        }
        return fingerprint;
    }

    private record ProviderPolicy(String providerId, String profile, String originAlias,
            String credentialId, List<String> ontologies, List<String> languages,
            int ttlSeconds, boolean cacheReadAllowed, int maxResults, String policyDigest,
            String projectFingerprint, DirectAccessPolicy.Rules rules) {

        ExternalProviderGateway.Invocation invocation(ToolContext context,
                McpSyncServerExchange exchange, Map<String, Object> args) {
            return new ExternalProviderGateway.Invocation(providerId, profile, originAlias,
                    credentialId, projectFingerprint, Duration.ofSeconds(ttlSeconds),
                    cacheReadAllowed && ttlSeconds > 0, ontologies, languages, maxResults,
                    authority -> resolveProvider(context, exchange, args, providerId)
                            .projectFingerprint,
                    exactOrigin -> authorizeNetwork(context, exchange, args, exactOrigin));
        }

        ExternalProviderGateway.Invocation invocation(ToolContext context,
                McpSyncServerExchange exchange, Map<String, Object> args, boolean fresh) {
            return fresh ? freshInvocation(context, exchange, args)
                    : invocation(context, exchange, args);
        }

        ExternalProviderGateway.Invocation freshInvocation(ToolContext context,
                McpSyncServerExchange exchange, Map<String, Object> args) {
            return new ExternalProviderGateway.Invocation(providerId, profile, originAlias,
                    credentialId, projectFingerprint, Duration.ZERO, false,
                    ontologies, languages, maxResults,
                    authority -> resolveProvider(context, exchange, args, providerId)
                            .projectFingerprint,
                    exactOrigin -> authorizeNetwork(context, exchange, args, exactOrigin));
        }

        private void authorizeNetwork(ToolContext context, McpSyncServerExchange exchange,
                Map<String, Object> args, URI exactOrigin) {
            resolveProvider(context, exchange, args, providerId).rules
                    .authorizeExternalProviderOrigin(exactOrigin);
        }
    }
}
