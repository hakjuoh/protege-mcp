package io.github.hakjuoh.protege_mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import io.github.hakjuoh.protege_mcp.catalog.McpCatalog;
import io.github.hakjuoh.protege_mcp.server.AuthenticatedPrincipal;
import io.github.hakjuoh.protege_mcp.server.McpAccessException;
import io.github.hakjuoh.protege_mcp.core.auth.Capability;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpAsyncServerExchange;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;

class ToolRegistryTest {

    @Test
    void resourceBackedToolResolvesMetadataByName() {
        ToolRegistry registry = new ToolRegistry();
        assertSame(registry, registry.tool("list_ontologies",
                (exchange, request) -> Tools.text("ok")));

        var specification = registry.build().get(0);
        assertEquals("list_ontologies", specification.tool().name());
        assertTrue(specification.tool().description().startsWith("List EVERY ontology"));
        assertEquals("object", specification.tool().inputSchema().get("type"));
    }

    @Test
    void nullHandlerFailsAtRegistrationNotAtTheFirstCall() {
        ToolRegistry registry = new ToolRegistry();
        for (org.junit.jupiter.api.function.Executable registration : new org.junit.jupiter.api.function.Executable[] {
                () -> registry.tool("list_ontologies", null),
                () -> registry.tool("t", "d", Map.of("type", "object"), null)}) {
            IllegalArgumentException rejected = org.junit.jupiter.api.Assertions
                    .assertThrows(IllegalArgumentException.class, registration);
            assertTrue(rejected.getMessage().contains("without a handler"), rejected.getMessage());
        }
        assertTrue(registry.build().isEmpty(), "a rejected registration must not add a spec");
    }

    @Test
    void registeredHandlerConvertsExpectedExceptionsAtTheRegistryBoundary() {
        ToolRegistry registry = new ToolRegistry();
        registry.tool("list_ontologies", (exchange, request) -> {
            throw new ToolArgException("invalid request");
        });

        var result = registry.build().get(0).callHandler().apply(
                ToolTestExchange.localAdmin(), null);

        assertEquals(Boolean.TRUE, result.isError());
        @SuppressWarnings("unchecked")
        Map<String, Object> error = (Map<String, Object>) result.structuredContent();
        assertEquals("invalid request", error.get("error"));
        assertEquals("invalid_request", error.get("code"));
        assertEquals(false, error.get("retryable"));
    }

    @Test
    void typedResultContractRejectsHandlerOutputThatDoesNotMatch() {
        ToolRegistry registry = new ToolRegistry();
        registry.tool("typed_test", "typed test",
                Map.of("type", "object", "additionalProperties", false),
                Map.of("type", "object", "properties",
                        Map.of("count", Map.of("type", "integer")),
                        "required", java.util.List.of("count"),
                        "additionalProperties", false),
                io.github.hakjuoh.protege_mcp.contracts.ToolContractSchemas.errorSchema(),
                Set.of(Capability.SERVER_ADMIN.value()),
                (exchange, request) -> Tools.json().put("count", "wrong").result());

        var result = registry.build().get(0).callHandler().apply(
                ToolTestExchange.localAdmin(), null);

        assertEquals(Boolean.TRUE, result.isError());
        assertEquals("result_contract_violation",
                ((Map<?, ?>) result.structuredContent()).get("code"));
        assertFalse(String.valueOf(result.structuredContent()).contains("wrong"));
    }

    @Test
    void liveHandlerRejectsArgumentsThatDoNotMatchItsAdvertisedSchema() {
        ToolRegistry registry = new ToolRegistry();
        registry.tool("get_entity", (exchange, request) ->
                Tools.ok(Map.of("entity", "should not execute")));

        var result = registry.build().get(0).callHandler().apply(
                ToolTestExchange.localAdmin(),
                new CallToolRequest("get_entity", Map.of("entity", 42)));

        assertEquals(Boolean.TRUE, result.isError());
        Map<?, ?> error = (Map<?, ?>) result.structuredContent();
        assertEquals("invalid_request", error.get("code"));
        assertEquals(true, ((Map<?, ?>) error.get("details")).get("effects_prevented"));
    }

    @Test
    void modelAccessOutcomeCodesRespectReadMutationAndPreventionContext() {
        ToolRegistry registry = new ToolRegistry();
        registry.tool("list_ontologies", (exchange, request) -> {
            throw new McpAccessException("read body started");
        });
        registry.tool("create_terms", (exchange, request) -> {
            throw new McpAccessException("write body started");
        });
        registry.tool("create_entity", (exchange, request) -> {
            throw McpAccessException.effectsPrevented("queued body cancelled");
        });

        var admin = ToolTestExchange.localAdmin();
        var read = registry.build().get(0).callHandler().apply(admin, null);
        var mutation = registry.build().get(1).callHandler().apply(admin, null);
        var prevented = registry.build().get(2).callHandler().apply(admin, null);
        assertEquals("model_access_outcome_unknown",
                ((Map<?, ?>) read.structuredContent()).get("code"));
        assertEquals("mutation_outcome_unknown",
                ((Map<?, ?>) mutation.structuredContent()).get("code"));
        assertEquals("model_access_prevented",
                ((Map<?, ?>) prevented.structuredContent()).get("code"));
        assertEquals(false, ((Map<?, ?>) mutation.structuredContent()).get("retryable"));
        assertEquals(true, ((Map<?, ?>) prevented.structuredContent()).get("retryable"));
    }

    @Test
    void explicitExtensionRequiresTypedOutputAndDefensivelyCopiesIt() {
        ToolRegistry rejected = new ToolRegistry();
        assertThrows(IllegalArgumentException.class, () -> rejected.tool(
                "new_extension", "extension",
                Map.of("type", "object", "additionalProperties", false),
                Set.of(Capability.SERVER_ADMIN.value()),
                (exchange, request) -> Tools.ok(Map.of("value", "x"))));

        Map<String, Object> property = new java.util.LinkedHashMap<>(
                Map.of("type", "string"));
        Map<String, Object> output = new java.util.LinkedHashMap<>();
        output.put("type", "object");
        output.put("properties", Map.of("value", property));
        output.put("required", java.util.List.of("value"));
        output.put("additionalProperties", false);
        ToolRegistry registry = new ToolRegistry();
        registry.tool("new_extension", "extension",
                Map.of("type", "object", "additionalProperties", false), output,
                io.github.hakjuoh.protege_mcp.contracts.ToolContractSchemas.errorSchema(),
                Set.of(Capability.SERVER_ADMIN.value()),
                (exchange, request) -> Tools.ok(Map.of("value", "x")));
        property.put("type", "integer");

        assertFalse(Boolean.TRUE.equals(registry.build().get(0).callHandler()
                .apply(ToolTestExchange.localAdmin(), null).isError()));
        @SuppressWarnings("unchecked")
        Map<String, Object> success = (Map<String, Object>) registry.build().get(0).tool().meta()
                .get(io.github.hakjuoh.protege_mcp.contracts.ToolContractSchemas
                        .SUCCESS_SCHEMA_META_KEY);
        assertEquals("string", ((Map<?, ?>) ((Map<?, ?>) success.get("properties"))
                .get("value")).get("type"));
    }

    @Test
    void handcraftedErrorMustBeCanonicalSanitizedAndKeepAliasEquality() {
        ToolRegistry registry = new ToolRegistry();
        registry.tool("list_ontologies", (exchange, request) ->
                io.modelcontextprotocol.spec.McpSchema.CallToolResult.builder()
                        .structuredContent(Map.of("error", "different", "code", "invalid_request",
                                "message", "canonical", "retryable", false))
                        .isError(true).build());
        var result = registry.build().get(0).callHandler().apply(
                ToolTestExchange.localAdmin(), null);
        assertEquals("result_contract_violation",
                ((Map<?, ?>) result.structuredContent()).get("code"));
    }

    @Test
    void registryReturnsACanonicalImmutableSnapshotInsteadOfHandlerOwnedContent() {
        Map<String, Object> nested = new java.util.LinkedHashMap<>(Map.of("value", "before"));
        Map<String, Object> body = new java.util.LinkedHashMap<>(Map.of("nested", nested));
        ToolRegistry registry = new ToolRegistry();
        registry.tool("get_project_policy", (exchange, request) ->
                io.modelcontextprotocol.spec.McpSchema.CallToolResult.builder()
                        .structuredContent(body).addTextContent("mismatched secret text")
                        .isError(false).build());

        var result = registry.build().get(0).callHandler().apply(
                ToolTestExchange.localAdmin(), null);
        nested.put("value", "after");
        body.put("late", true);

        assertEquals("before", ((Map<?, ?>) ((Map<?, ?>) result.structuredContent())
                .get("nested")).get("value"));
        assertFalse(((Map<?, ?>) result.structuredContent()).containsKey("late"));
        assertFalse(String.valueOf(result.content()).contains("mismatched secret text"));
        assertThrows(UnsupportedOperationException.class,
                () -> ((Map<Object, Object>) result.structuredContent()).put("x", true));
    }

    @Test
    void genericMutationFailureRequiresAStateCheckAndInvalidTypedCodesFailSafe() {
        ToolRegistry registry = new ToolRegistry();
        registry.tool("create_entity", (exchange, request) -> {
            throw new IllegalStateException("provider internals");
        });
        registry.tool("list_ontologies", (exchange, request) -> {
            throw new ToolArgException("INVALID-CODE", "must not escape", false);
        });

        var unknown = registry.build().get(0).callHandler().apply(
                ToolTestExchange.localAdmin(), null);
        Map<?, ?> unknownBody = (Map<?, ?>) unknown.structuredContent();
        Map<?, ?> details = (Map<?, ?>) unknownBody.get("details");
        assertEquals("mutation_outcome_unknown", unknownBody.get("code"));
        assertEquals(false, unknownBody.get("retryable"));
        assertEquals(true, details.get("outcome_unknown"));
        assertEquals(true, details.get("retry_requires_state_check"));
        assertFalse(String.valueOf(unknownBody).contains("provider internals"));

        var invalidCode = registry.build().get(1).callHandler().apply(
                ToolTestExchange.localAdmin(), null);
        assertEquals("internal_error", ((Map<?, ?>) invalidCode.structuredContent()).get("code"));
    }

    @Test
    void previewCallFailureIsNotClassifiedAsMutationOutcomeUnknown() {
        ToolRegistry registry = new ToolRegistry();
        registry.tool("transfer_axioms", (exchange, request) -> {
            throw new IllegalStateException("preview failed cleanly");
        });

        var previewRequest = new io.modelcontextprotocol.spec.McpSchema.CallToolRequest(
                "transfer_axioms", Map.of("action", "copy", "preview", true));
        var previewResult = registry.build().get(0).callHandler().apply(
                ToolTestExchange.localAdmin(), previewRequest);
        Map<?, ?> previewBody = (Map<?, ?>) previewResult.structuredContent();
        assertEquals("internal_error", previewBody.get("code"));
        Map<?, ?> previewDetails = previewBody.get("details") instanceof Map<?, ?> m ? m : Map.of();
        assertFalse(Boolean.TRUE.equals(previewDetails.get("mutation_outcome_unknown")));
        assertFalse(Boolean.TRUE.equals(previewDetails.get("retry_requires_state_check")));

        var applyRequest = new io.modelcontextprotocol.spec.McpSchema.CallToolRequest(
                "transfer_axioms", Map.of("action", "copy", "preview", false));
        var applyResult = registry.build().get(0).callHandler().apply(
                ToolTestExchange.localAdmin(), applyRequest);
        Map<?, ?> applyBody = (Map<?, ?>) applyResult.structuredContent();
        assertEquals("mutation_outcome_unknown", applyBody.get("code"));
    }

    @Test
    void dryRunCallFailureIsNotClassifiedAsMutationOutcomeUnknown() {
        ToolRegistry registry = new ToolRegistry();
        registry.tool("prepare_release", (exchange, request) -> {
            throw new IllegalStateException("dry run failed cleanly");
        });
        var handler = registry.build().get(0);

        Map<?, ?> byDefault = (Map<?, ?>) handler.callHandler().apply(ToolTestExchange.localAdmin(),
                new io.modelcontextprotocol.spec.McpSchema.CallToolRequest("prepare_release",
                        Map.of("dry_run", true)))
                .structuredContent();
        assertEquals("internal_error", byDefault.get("code"));
        Map<?, ?> defaultDetails = byDefault.get("details") instanceof Map<?, ?> m ? m : Map.of();
        assertFalse(Boolean.TRUE.equals(defaultDetails.get("retry_requires_state_check")));

        Map<?, ?> real = (Map<?, ?>) handler.callHandler().apply(ToolTestExchange.localAdmin(),
                new io.modelcontextprotocol.spec.McpSchema.CallToolRequest("prepare_release",
                        Map.of("dry_run", false))).structuredContent();
        assertEquals("mutation_outcome_unknown", real.get("code"));
    }

    @Test
    void memoryOnlyPreviewToolsAndPreventedArgRefusalsNeverReportMutationOutcomeUnknown() {
        ToolRegistry registry = new ToolRegistry();
        registry.tool("preview_ontology_template", (exchange, request) -> {
            throw new ToolArgException("template_compilation_failed", "bad template", false);
        });
        registry.tool("preview_change_set", (exchange, request) -> {
            throw new IllegalStateException("preview error");
        });
        registry.tool("create_entity", (exchange, request) -> {
            ToolArgs.reqString(Map.of(), "name");
            return Tools.text("unreachable");
        });
        var specs = registry.build();

        Map<?, ?> templateErr = (Map<?, ?>) specs.get(0).callHandler().apply(
                ToolTestExchange.localAdmin(),
                new io.modelcontextprotocol.spec.McpSchema.CallToolRequest(
                        "preview_ontology_template", Map.of("source", "t.csv")))
                .structuredContent();
        assertEquals("template_compilation_failed", templateErr.get("code"));
        Map<?, ?> templateDetails = templateErr.get("details") instanceof Map<?, ?> m ? m : Map.of();
        assertFalse(Boolean.TRUE.equals(templateDetails.get("mutation_outcome_unknown")));
        assertFalse(Boolean.TRUE.equals(templateDetails.get("retry_requires_state_check")));

        Map<?, ?> previewCsErr = (Map<?, ?>) specs.get(1).callHandler().apply(
                ToolTestExchange.localAdmin(),
                new io.modelcontextprotocol.spec.McpSchema.CallToolRequest(
                        "preview_change_set", Map.of("operations", java.util.List.of())))
                .structuredContent();
        assertEquals("internal_error", previewCsErr.get("code"));
        Map<?, ?> previewCsDetails = previewCsErr.get("details") instanceof Map<?, ?> m ? m : Map.of();
        assertFalse(Boolean.TRUE.equals(previewCsDetails.get("mutation_outcome_unknown")));

        Map<?, ?> missingArg = (Map<?, ?>) specs.get(2).callHandler().apply(
                ToolTestExchange.localAdmin(), null).structuredContent();
        assertEquals("invalid_request", missingArg.get("code"));
        Map<?, ?> argDetails = (Map<?, ?>) missingArg.get("details");
        assertEquals(Boolean.TRUE, argDetails.get("effects_prevented"));
        assertFalse(Boolean.TRUE.equals(argDetails.get("outcome_unknown")));
        assertFalse(Boolean.TRUE.equals(argDetails.get("mutation_outcome_unknown")));
    }

    @Test
    void nonFiniteTypedResultFailsAtTheCanonicalJsonBoundary() {
        ToolRegistry registry = new ToolRegistry();
        registry.tool("typed_number", "typed number",
                Map.of("type", "object", "additionalProperties", false),
                Map.of("type", "object", "properties",
                        Map.of("value", Map.of("type", "number")),
                        "required", java.util.List.of("value"),
                        "additionalProperties", false),
                io.github.hakjuoh.protege_mcp.contracts.ToolContractSchemas.errorSchema(),
                Set.of(Capability.SERVER_ADMIN.value()),
                (exchange, request) -> io.modelcontextprotocol.spec.McpSchema.CallToolResult.builder()
                        .structuredContent(Map.of("value", Double.NaN)).isError(false).build());

        var result = registry.build().get(0).callHandler().apply(
                ToolTestExchange.localAdmin(), null);
        assertEquals(Boolean.TRUE, result.isError());
        assertEquals("internal_error", ((Map<?, ?>) result.structuredContent()).get("code"));
        assertFalse(String.valueOf(result.structuredContent()).contains("NaN"));
    }

    @Test
    void nullExchangeFailsClosedBeforeHandlerExecution() {
        AtomicBoolean invoked = new AtomicBoolean();
        ToolRegistry registry = new ToolRegistry();
        registry.tool("list_ontologies", (exchange, request) -> {
            invoked.set(true);
            return Tools.text("must not run");
        });

        var result = registry.build().get(0).callHandler().apply(null, null);

        assertEquals(Boolean.TRUE, result.isError());
        assertFalse(invoked.get(), "a missing exchange must not reach the handler");
        assertTrue(String.valueOf(result.structuredContent()).contains("missing capabilities"));
    }

    @Test
    void auditFailureCannotHideTheAuthorizationRefusal() {
        ToolContext context = new ToolContext(null, null);
        ToolRegistry registry = new ToolRegistry(context.audit());
        registry.tool("list_ontologies", (exchange, request) -> Tools.text("must not run"));

        var result = registry.build().get(0).callHandler().apply(null, null);

        assertEquals(Boolean.TRUE, result.isError());
        String error = String.valueOf(result.structuredContent());
        assertTrue(error.contains("missing capabilities"), error);
        assertTrue(error.contains("Audit attribution also failed"), error);
        assertEquals("audit_failed_while_denied",
                ((Map<?, ?>) result.structuredContent()).get("code"));
    }

    @Test
    void everyCatalogToolHasExactlyOneNonEmptyKnownCapabilityDeclaration() {
        assertEquals(118, McpCatalog.get().toolNames().size());
        assertEquals(McpCatalog.get().toolNames(), ToolCatalog.buildAll(
                new ToolContext(null, null)).stream()
                        .map(spec -> spec.tool().name())
                        .collect(java.util.stream.Collectors.toCollection(
                                java.util.LinkedHashSet::new)));
        for (String name : McpCatalog.get().toolNames()) {
            Set<String> required = ToolRegistry.requiredCapabilities(name);
            assertFalse(required.isEmpty(), name);
            assertTrue(Capability.valuesSet().containsAll(required), name + ": " + required);
        }
    }

    @Test
    void readScopedPrincipalCanReadButCannotCurateAdminReleaseOrReadFiles() {
        AuthenticatedPrincipal reader = new AuthenticatedPrincipal(
                1, "assistant:claude", "reader", "Reader", Set.of("ontology:read"), "grant-r");
        assertAuthorizationReachedHandler("list_ontologies", reader);
        for (String denied : new String[] {"create_entity", "set_ontology_id",
                "extract_module", "get_project_policy", "run_release_gate", "prepare_release"}) {
            assertDenied(denied, reader);
        }
        assertDenied("export_audit_log", reader);
    }

    @Test
    void explicitCapabilitiesComposeAndMissingProductionPrincipalFailsClosed() {
        AuthenticatedPrincipal policyReader = new AuthenticatedPrincipal(
                1, "assistant:claude", "policy", "Policy reader",
                Set.of("ontology:read", "filesystem:project:read"), "grant-p");
        assertAuthorized("get_project_policy", policyReader);
        assertDenied("get_project_policy", new AuthenticatedPrincipal(
                1, "assistant:claude", "reader", "Reader", Set.of("ontology:read"), "grant-r"));
        assertDenied("list_ontologies", null);

        AuthenticatedPrincipal admin = AuthenticatedPrincipal.localAdmin();
        assertAuthorizationReachedHandler("create_entity", admin);
        for (String tool : new String[] {"set_ontology_id",
                "get_project_policy", "prepare_release"}) {
            assertAuthorized(tool, admin);
        }
    }

    @Test
    void externalTermsScopeIsAcceptedOnlyForTheGovernedProviderTools() {
        AuthenticatedPrincipal terminology = new AuthenticatedPrincipal(
                1, "assistant:claude", "assistant", "Assistant",
                Set.of("ontology:read", "filesystem:project:read", "external-terms:read"),
                "grant-t");

        assertAuthorizationReachedHandler("search_external_terms", terminology);
        assertAuthorizationReachedHandler("inspect_external_term", terminology);
        assertFalse(terminology.allows("network:access"));
        assertDenied("load_ontology", terminology);
    }

    @Test
    void guardedHandlerCannotFinishAfterItsClientRevocationCompletes() throws Exception {
        PrincipalExecutionGate gate = new PrincipalExecutionGate();
        ToolRegistry registry = new ToolRegistry(null, gate);
        AuthenticatedPrincipal principal = new AuthenticatedPrincipal(
                1, "assistant:claude", "commit-client", "Commit client",
                AuthenticatedPrincipal.staticAdmin().capabilities(), "commit-grant");
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch allowCommit = new CountDownLatch(1);
        AtomicInteger commits = new AtomicInteger();
        registry.tool("list_ontologies", (exchange, request) -> {
            entered.countDown();
            try {
                if (!allowCommit.await(2, java.util.concurrent.TimeUnit.SECONDS)) {
                    throw new ToolArgException("test commit gate timed out");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new ToolArgException("test interrupted");
            }
            commits.incrementAndGet();
            return Tools.ok(Map.of("count", 0, "active", "test", "dirty_count", 0,
                    "ontologies", java.util.List.of(), "note", "committed"));
        });
        var handler = registry.build().get(0).callHandler();
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var call = pool.submit(() -> handler.apply(exchange(principal), null));
            assertTrue(entered.await(1, java.util.concurrent.TimeUnit.SECONDS));
            var revoke = pool.submit(() -> gate.revokeClient(principal.clientId()));
            assertThrows(java.util.concurrent.TimeoutException.class,
                    () -> revoke.get(100, java.util.concurrent.TimeUnit.MILLISECONDS));

            allowCommit.countDown();
            assertFalse(Boolean.TRUE.equals(call.get(2, java.util.concurrent.TimeUnit.SECONDS).isError()));
            revoke.get(2, java.util.concurrent.TimeUnit.SECONDS);
            assertEquals(1, commits.get(), "the older handler committed before revocation returned");

            var denied = handler.apply(exchange(principal), null);
            assertEquals(Boolean.TRUE, denied.isError());
            assertEquals(1, commits.get(), "no handler may commit after the revocation boundary");
            assertTrue(String.valueOf(denied.structuredContent()).contains("revoked"));
            assertEquals("authorization_revoked",
                    ((Map<?, ?>) denied.structuredContent()).get("code"));
        } finally {
            pool.shutdownNow();
        }
    }

    private static void assertAuthorized(String tool, AuthenticatedPrincipal principal) {
        AtomicBoolean invoked = new AtomicBoolean();
        ToolRegistry registry = new ToolRegistry();
        registry.tool(tool, (exchange, request) -> {
            invoked.set(true);
            return Tools.text("ok");
        });
        var result = registry.build().get(0).callHandler().apply(exchange(principal), null);
        assertFalse(Boolean.TRUE.equals(result.isError()), () -> tool + ": " + result.structuredContent());
        assertTrue(invoked.get(), tool);
    }

    private static void assertAuthorizationReachedHandler(String tool,
            AuthenticatedPrincipal principal) {
        AtomicBoolean invoked = new AtomicBoolean();
        ToolRegistry registry = new ToolRegistry();
        registry.tool(tool, (exchange, request) -> {
            invoked.set(true);
            return Tools.text("authorization reached handler");
        });
        var result = registry.build().get(0).callHandler().apply(exchange(principal), null);
        assertTrue(invoked.get(), "authorization must reach handler: " + tool);
        assertFalse(String.valueOf(result.structuredContent()).contains("authorization_denied"));
    }

    private static void assertDenied(String tool, AuthenticatedPrincipal principal) {
        AtomicBoolean invoked = new AtomicBoolean();
        ToolRegistry registry = new ToolRegistry();
        registry.tool(tool, (exchange, request) -> {
            invoked.set(true);
            return Tools.text("must not run");
        });
        var result = registry.build().get(0).callHandler().apply(exchange(principal), null);
        assertEquals(Boolean.TRUE, result.isError(), tool);
        assertFalse(invoked.get(), "denied handler must not execute: " + tool);
        assertTrue(String.valueOf(result.structuredContent()).contains("missing capabilities"),
                () -> tool + ": " + result.structuredContent());
    }

    private static McpSyncServerExchange exchange(AuthenticatedPrincipal principal) {
        McpTransportContext context = principal == null ? McpTransportContext.EMPTY
                : McpTransportContext.create(Map.of(
                        AuthenticatedPrincipal.CONTEXT_KEY, principal));
        return new McpSyncServerExchange(new McpAsyncServerExchange(
                "tool-registry-test", null, null, null, context));
    }
}
