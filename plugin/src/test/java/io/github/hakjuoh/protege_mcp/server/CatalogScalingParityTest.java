package io.github.hakjuoh.protege_mcp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.protege.editor.core.prefs.Preferences;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.hakjuoh.protege_mcp.config.McpConfig;
import io.github.hakjuoh.protege_mcp.contracts.OutputSchemaProfile;
import io.github.hakjuoh.protege_mcp.core.auth.ToolCapabilityCatalog;
import io.github.hakjuoh.protege_mcp.core.auth.ToolProfile;
import io.github.hakjuoh.protege_mcp.tools.ToolCatalog;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCMessage;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCRequest;
import io.modelcontextprotocol.spec.McpSchema.JSONRPCResponse;
import io.modelcontextprotocol.spec.McpSchema.ListToolsResult;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import io.modelcontextprotocol.spec.McpStreamableServerSession;
import io.modelcontextprotocol.spec.McpStreamableServerTransport;
import io.modelcontextprotocol.spec.McpStreamableServerTransportProvider;
import reactor.core.publisher.Mono;

class CatalogScalingParityTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void outputSchemaProfilesDramaticallyShrinkLiveWireBytesWhilePreservingInputs() throws Exception {
        List<Tool> liveTools = ToolCatalog.buildAll(null, ToolProfile.FULL).stream()
                .map(SyncToolSpecification::tool)
                .toList();
        assertEquals(134, liveTools.size());

        List<Tool> full = liveTools.stream().map(OutputSchemaProfile.FULL::project).toList();
        List<Tool> compact = liveTools.stream().map(OutputSchemaProfile.COMPACT::project).toList();
        List<Tool> off = liveTools.stream().map(OutputSchemaProfile.OFF::project).toList();

        int fullBytes = JSON.writeValueAsBytes(full).length;
        int compactBytes = JSON.writeValueAsBytes(compact).length;
        int offBytes = JSON.writeValueAsBytes(off).length;
        System.out.printf(
                "LIVE_CATALOG_BYTES full=%d compact=%d off=%d%n",
                fullBytes, compactBytes, offBytes);

        assertTrue(compactBytes < fullBytes * 0.50,
                () -> "Expected COMPACT < 50% of FULL: compact=" + compactBytes + " full=" + fullBytes);
        assertTrue(offBytes < fullBytes * 0.30,
                () -> "Expected OFF < 30% of FULL: off=" + offBytes + " full=" + fullBytes);

        for (int i = 0; i < liveTools.size(); i++) {
            assertEquals(liveTools.get(i).inputSchema(), compact.get(i).inputSchema());
            assertEquals(liveTools.get(i).inputSchema(), off.get(i).inputSchema());
            assertNull(off.get(i).outputSchema());
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void profileFilteringTransportServesFullFlatProjectedCatalogAndUnknownToolSuggestions() {
        List<Tool> liveTools = ToolCatalog.buildAll(null, ToolProfile.FULL).stream()
                .map(SyncToolSpecification::tool)
                .toList();

        SessionToolProfileRegistry registry = new SessionToolProfileRegistry(
                ToolProfile.FULL, ToolCapabilityCatalog.names());

        AtomicReference<McpStreamableServerSession.Factory> capturedFactory = new AtomicReference<>();
        McpStreamableServerSession delegateSession = new McpStreamableServerSession(
                "sess-flat-1", null, null, Duration.ofSeconds(30), Map.of(), Map.of()) {
            @Override
            public String getId() {
                return "sess-flat-1";
            }

            @Override
            public Mono<Void> responseStream(JSONRPCRequest req,
                    McpStreamableServerTransport t) {
                if ("tools/list".equals(req.method())) {
                    return t.sendMessage(new JSONRPCResponse(
                            "2.0", req.id(), new ListToolsResult(liveTools, null, null), null));
                }
                return t.sendMessage(new JSONRPCResponse(
                        "2.0", req.id(), CallToolResult.builder().addTextContent("ok").build(), null));
            }
        };

        McpStreamableServerTransportProvider delegateProvider =
                (McpStreamableServerTransportProvider) Proxy.newProxyInstance(
                        McpStreamableServerTransportProvider.class.getClassLoader(),
                        new Class<?>[] {McpStreamableServerTransportProvider.class},
                        (proxy, method, args) -> switch (method.getName()) {
                            case "setSessionFactory" -> {
                                capturedFactory.set((McpStreamableServerSession.Factory) args[0]);
                                yield null;
                            }
                            default -> null;
                        });

        ProfileFilteringTransportProvider provider = new ProfileFilteringTransportProvider(
                delegateProvider, registry, OutputSchemaProfile.OFF, liveTools);
        provider.setSessionFactory(initReq ->
                new McpStreamableServerSession.McpStreamableServerSessionInit(delegateSession, null));
        // Direct factory use has no pending profile, so publish the request principal for the
        // fallback negotiation (the filter does this in production). An assistant principal keeps
        // the full catalog, including the two assistant-only tools this test counts.
        registry.setPendingPrincipalForRequest(new AuthenticatedPrincipal(
                1, "assistant:parity-test", "parity-chat", "Ontology Assistant (parity-test)",
                java.util.Set.of("ontology:read", "ontology:write"), "grant-parity"));
        McpStreamableServerSession session = capturedFactory.get().startSession(null).session();

        // 1. tools/list returns all 123 tools flatly with outputSchema == null and no discover_tools
        List<JSONRPCMessage> sent = new ArrayList<>();
        McpStreamableServerTransport sink = (McpStreamableServerTransport) Proxy.newProxyInstance(
                McpStreamableServerTransport.class.getClassLoader(),
                new Class<?>[] {McpStreamableServerTransport.class},
                (proxy, method, args) -> {
                    if ("sendMessage".equals(method.getName())) {
                        sent.add((JSONRPCMessage) args[0]);
                        return Mono.empty();
                    }
                    return null;
                });

        session.responseStream(new JSONRPCRequest("2.0", "tools/list", "1", Map.of()), sink).block();
        ListToolsResult listed = (ListToolsResult) ((JSONRPCResponse) sent.remove(0)).result();
        Set<String> advertisedNames = new LinkedHashSet<>();
        for (Tool t : listed.tools()) {
            advertisedNames.add(t.name());
            assertNull(t.outputSchema());
        }
        assertEquals(134, advertisedNames.size());
        assertTrue(advertisedNames.contains("get_ontology_context"));
        assertTrue(advertisedNames.contains("gather_ontologies"));
        assertFalse(advertisedNames.contains("discover_tools"));

        // 2. Unknown tool returns -32602 with ranked suggestions
        session.responseStream(new JSONRPCRequest("2.0", "tools/call", "2",
                Map.of("name", "gather_ontology", "arguments", Map.of())), sink).block();
        JSONRPCResponse unknownResp = (JSONRPCResponse) sent.remove(0);
        assertNotNull(unknownResp.error());
        assertEquals(-32602, unknownResp.error().code());
        Map<String, Object> errData = (Map<String, Object>) unknownResp.error().data();
        assertEquals("unknown_tool", errData.get("error"));
        assertTrue(((List<String>) errData.get("suggestions")).contains("gather_ontologies"));
    }

    @Test
    void mcpConfigPersistsOutputSchemaProfileFailClosed(@TempDir Path temp) {
        String prevHome = System.getProperty("user.home");
        Preferences prefs = McpConfig.prefs();
        String prevOutput = prefs.getString(McpConfig.KEY_OUTPUT_SCHEMA_PROFILE, "");
        try {
            System.setProperty("user.home", temp.toString());
            prefs.putString(McpConfig.KEY_OUTPUT_SCHEMA_PROFILE, "compact");
            McpConfig cfg = McpConfig.load();
            assertEquals(OutputSchemaProfile.COMPACT, cfg.getOutputSchemaProfile());

            prefs.putString(McpConfig.KEY_OUTPUT_SCHEMA_PROFILE, "invalid-output");
            assertThrows(IllegalArgumentException.class, McpConfig::load);
        } finally {
            prefs.putString(McpConfig.KEY_OUTPUT_SCHEMA_PROFILE, prevOutput == null ? "" : prevOutput);
            if (prevHome == null) {
                System.clearProperty("user.home");
            } else {
                System.setProperty("user.home", prevHome);
            }
        }
    }
}
