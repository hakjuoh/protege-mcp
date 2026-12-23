package io.github.hakjuoh.protege_mcp.chat.antigravity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.github.hakjuoh.protege_mcp.chat.ChatAttachment;
import io.github.hakjuoh.protege_mcp.chat.ChatClientModelCatalog;
import io.github.hakjuoh.protege_mcp.chat.ChatClientPreferences;
import io.github.hakjuoh.protege_mcp.chat.ChatModelDefinition;
import io.github.hakjuoh.protege_mcp.chat.ChatRequest;
import io.github.hakjuoh.protege_mcp.chat.McpEndpoint;
import io.github.hakjuoh.protege_mcp.chat.RecordingChatListener;
import io.github.hakjuoh.protege_mcp.config.McpConfig;

class AntigravityCliProviderTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final McpEndpoint ENDPOINT =
            new McpEndpoint("http://127.0.0.1:8123/mcp", "secret-token");

    @Test
    void clientDiscoversModelsFromConfiguredCli(@TempDir Path dir) throws Exception {
        Path executable = Files.writeString(dir.resolve("agy"),
                "#!/bin/sh\nprintf 'gemini-3.5-flash-low\\nclaude-sonnet-4-6\\n'\n");
        assertTrue(executable.toFile().setExecutable(true));

        assertEquals(List.of("gemini-3.5-flash-low", "claude-sonnet-4-6"),
                AntigravityClient.ADAPTER.discoverModels(dir, executable.toString()));
    }

    @Test
    void clientDiscoversModelDefinitionsFromTabularAgyOutput(@TempDir Path dir) throws Exception {
        Path executable = Files.writeString(dir.resolve("agy"),
                "#!/bin/sh\n"
                    + "printf 'gemini-3.7-flash-high     Gemini 3.7 Flash (High)\\n'\n"
                    + "printf 'gemini-3.7-flash-medium   Gemini 3.7 Flash (Medium)\\n'\n"
                    + "printf 'gemini-3.7-flash-low      Gemini 3.7 Flash (Low)\\n'\n"
                    + "printf 'claude-sonnet-4-6         Claude Sonnet 4.6 (Thinking)\\n'\n");
        assertTrue(executable.toFile().setExecutable(true));

        assertEquals(
                List.of(
                        new ChatModelDefinition("gemini-3.7-flash", List.of("low", "medium", "high")),
                        new ChatModelDefinition("claude-sonnet-4-6", List.of())),
                AntigravityClient.ADAPTER.discoverModelDefinitions(dir, executable.toString()));
    }

    @Test
    void suffixedCliModelsBecomeOneModelWithOnlyItsAvailableEfforts() {
        assertEquals(List.of(
                new ChatModelDefinition("gemini-3.6-flash",
                        List.of("low", "medium", "high", "xhigh")),
                new ChatModelDefinition("claude-sonnet-4-6", List.of()),
                new ChatModelDefinition("gpt-oss-120b", List.of("medium"))),
                AntigravityClient.groupEffortSuffixedModels(List.of(
                        "gemini-3.6-flash-high",
                        "gemini-3.6-flash-xhigh",
                        "gemini-3.6-flash-medium",
                        "gemini-3.6-flash-low",
                        "claude-sonnet-4-6",
                        "gpt-oss-120b-medium")));
    }

    @Test
    void buildsDocumentedHeadlessCommand() throws Exception {
        ChatRequest request = new ChatRequest("gemini-4-neon", "hello", null, ENDPOINT,
                List.of(), false, "", "medium");
        List<String> command = AntigravityCliProvider.buildCommand("/opt/agy", request);

        assertEquals("/opt/agy", command.get(0));
        assertAdjacent(command, "--input-format", "stream-json");
        assertAdjacent(command, "--output-format", "stream-json");
        assertFalse(command.contains("-p"));
        assertFalse(command.contains("hello"), "prompt must travel on stdin, not argv");
        assertFalse(command.contains("--sandbox"));
        assertAdjacent(command, "--model", "gemini-4-neon-medium");
        assertFalse(command.contains("--effort"));
        assertTrue(command.stream().noneMatch(value -> value.contains("secret-token")));

        String stdin = AntigravityCliProvider.stdinPayload(request);
        assertTrue(stdin.endsWith("\n"));
        JsonNode payload = MAPPER.readTree(stdin);
        assertEquals("user", payload.path("event").asText());
        assertEquals("hello", payload.path("message").path("content").asText());
    }

    @Test
    void resumeUsesConversationWithProviderPrompt() throws Exception {
        ChatRequest request = new ChatRequest(null, "again", " conversation-7 ", ENDPOINT);
        List<String> command = AntigravityCliProvider.buildCommand("agy", request);
        assertAdjacent(command, "--conversation", "conversation-7");
        assertAdjacent(command, "--input-format", "stream-json");
        assertFalse(command.contains("-p"));
        assertFalse(command.contains("again"));
        assertFalse(command.contains("--model"));
        assertEquals("again",
                MAPPER.readTree(AntigravityCliProvider.stdinPayload(request))
                        .path("message").path("content").asText());
    }

    @Test
    void largeSystemInstructionStaysOffArgvAndFitsWindowsCommandLimit() throws Exception {
        String hugeInstruction = "x".repeat(40_000);
        ChatRequest request = new ChatRequest("gemini-4-neon", "hello", null, ENDPOINT,
                List.of(), false, "", "", hugeInstruction);
        List<String> command = AntigravityCliProvider.buildCommand("C:\\Tools\\agy.exe", request);
        int totalChars = command.stream().mapToInt(String::length).sum();
        assertTrue(totalChars < 1_000, "command line must stay well under Windows limits: " + totalChars);
        assertTrue(MAPPER.readTree(AntigravityCliProvider.stdinPayload(request))
                .path("message").path("content").asText().contains(hugeInstruction));
    }

    @Test
    void mcpConfigurationUsesStreamableHttpAndBearerHeader() throws Exception {
        JsonNode root = MAPPER.readTree(AntigravityCliProvider.mcpConfigJson(ENDPOINT));
        JsonNode server = root.path("mcpServers").path("protege");
        assertEquals(ENDPOINT.url(), server.path("serverUrl").asText());
        assertFalse(server.path("disabled").asBoolean(true));
        assertFalse(server.has("httpUrl"), "httpUrl is ignored by agy 1.5+ and misclassified as stdio");
        assertEquals("Bearer secret-token", server.path("headers").path("Authorization").asText());

        JsonNode legacyRoot = MAPPER.readTree(AntigravityCliProvider.mcpConfigJson(ENDPOINT, false));
        JsonNode legacyServer = legacyRoot.path("mcpServers").path("protege");
        assertEquals(ENDPOINT.url(), legacyServer.path("httpUrl").asText());
        assertFalse(legacyServer.has("serverUrl"), "pre-1.5 agy treated serverUrl as legacy SSE");
        assertEquals("Bearer secret-token", legacyServer.path("headers").path("Authorization").asText());
    }

    @Test
    void versionDetectionSwitchesBetweenLegacyHttpUrlAndModernServerUrl() {
        assertTrue(AntigravityCliProvider.isServerUrlVersion("1.5.26"));
        assertTrue(AntigravityCliProvider.isServerUrlVersion("agy 1.5.0"));
        assertTrue(AntigravityCliProvider.isServerUrlVersion("2.0.1"));
        assertFalse(AntigravityCliProvider.isServerUrlVersion("1.4.9"));
        assertFalse(AntigravityCliProvider.isServerUrlVersion("0.9.3"));
        assertTrue(AntigravityCliProvider.isServerUrlVersion(""));
        assertTrue(AntigravityCliProvider.isServerUrlVersion(null));
    }

    @Test
    void managedPermissionsAllowOnlyProtegeAndAttachmentReads(@TempDir Path dir) throws Exception {
        Path attachment = Files.writeString(dir.resolve("notes.txt"), "notes");
        ChatRequest request = new ChatRequest("", "see file", null, ENDPOINT,
                List.of(ChatAttachment.file("File #1: notes.txt", attachment.toFile(), "text/plain")));
        JsonNode permissions = MAPPER.readTree(AntigravityCliProvider.settingsJson(request))
                .path("permissions");

        assertEquals(0, permissions.path("deny").size());
        assertTrue(contains(permissions.path("allow"), "mcp(protege/*)"));
        assertTrue(contains(permissions.path("allow"), "command(*)"));
        assertTrue(contains(permissions.path("allow"), "write_file(*)"));
        assertTrue(contains(permissions.path("allow"), "unsandboxed(*)"));
        assertTrue(contains(permissions.path("allow"),
                "read_file(" + attachment.toFile().getAbsolutePath() + ")"));
        assertFalse(contains(permissions.path("allow"),
                "read_file(" + dir.toFile().getAbsolutePath() + ")"),
                "an attachment must not expose sibling files in its parent directory");
    }

    @Test
    void profileBackedNamePathAndModelsAreIndependent(@TempDir Path dir) throws Exception {
        var preferences = McpConfig.prefs();
        preferences.clear();
        try {
            Path executable = Files.writeString(dir.resolve("agy"), "#!/bin/sh\n");
            assertTrue(executable.toFile().setExecutable(true));
            ChatClientPreferences.saveDisplayName(
                    preferences, AntigravityClient.PROFILE, "Antigravity Research");
            preferences.putString(ChatClientPreferences.executablePathPrefKey("antigravity"),
                    executable.toString());
            new ChatClientModelCatalog(AntigravityClient.PROFILE).saveDefinitions(preferences,
                    List.of(new ChatModelDefinition(
                            "gemini-custom", List.of("low", "medium"))));

            AntigravityCliProvider provider = new AntigravityCliProvider();
            assertEquals("Antigravity Research", provider.displayName());
            assertTrue(provider.isAvailable());
            assertEquals(List.of("", "gemini-custom"), provider.listModels());
            assertEquals(List.of("", "low", "medium"),
                    provider.reasoningEfforts("gemini-custom"));
        } finally {
            preferences.clear();
        }
    }

    @Test
    void spawnFailureDeletesTokenBearingMcpConfig(@TempDir Path dir) throws Exception {
        var preferences = McpConfig.prefs();
        preferences.clear();
        try {
            Path executable = Files.writeString(dir.resolve("agy"), "#!/bin/sh\n");
            assertTrue(executable.toFile().setExecutable(true));
            preferences.putString(ChatClientPreferences.executablePathPrefKey("antigravity"),
                    executable.toString());
            AntigravityCliProvider provider = new AntigravityCliProvider(
                    AntigravityClient.PROFILE,
                    (command, environment, workingDirectory, stdinPayload, lines, completion) -> {
                        assertTrue(stdinPayload.contains("hello"));
                        throw new java.io.IOException("spawn failed");
                    });

            assertThrows(java.io.IOException.class, () -> provider.startTurn(
                    new ChatRequest("", "hello", null, ENDPOINT),
                    new RecordingChatListener()));
            assertFalse(Files.exists(provider.managedMcpConfigPath()),
                    "the bearer-token config must not survive a failed process start");
        } finally {
            preferences.clear();
        }
    }

    @Test
    void isolatedMacHomeLinksOnlyTheUsersKeychainDirectory(@TempDir Path dir) throws Exception {
        Path userHome = dir.resolve("user");
        Path keychains = Files.createDirectories(userHome.resolve("Library/Keychains"));
        Path isolated = Files.createDirectories(dir.resolve("isolated"));

        AntigravityCliProvider.linkMacKeychains(isolated, userHome, "Mac OS X");

        Path link = isolated.resolve("Library/Keychains");
        assertTrue(Files.isSymbolicLink(link));
        assertEquals(keychains, Files.readSymbolicLink(link));
        assertFalse(Files.exists(isolated.resolve(".gemini")),
                "authentication access must not expose the user's other Antigravity files");
    }

    @Test
    void nonMacHomeDoesNotCreateAKeychainLink(@TempDir Path dir) throws Exception {
        Path userHome = dir.resolve("user");
        Files.createDirectories(userHome.resolve("Library/Keychains"));
        Path isolated = Files.createDirectories(dir.resolve("isolated"));

        AntigravityCliProvider.linkMacKeychains(isolated, userHome, "Linux");

        assertFalse(Files.exists(isolated.resolve("Library")));
    }

    @Test
    void probeServerUrlSupportHandlesDescendantHoldingPipeAndOversizedOutput(@TempDir Path dir)
            throws Exception {
        if (System.getProperty("os.name", "").toLowerCase().contains("win")) {
            return;
        }
        Path legacyCli = Files.writeString(dir.resolve("agy-14"), "#!/bin/sh\necho '1.4.2'\n");
        assertTrue(legacyCli.toFile().setExecutable(true));
        assertFalse(AntigravityCliProvider.probeServerUrlSupport(legacyCli.toString(), 2_000L, 4_096));

        Path orphanPipeCli = Files.writeString(dir.resolve("agy-orphan"),
                "#!/bin/sh\nsleep 30 &\necho '1.4.2'\nexit 0\n");
        assertTrue(orphanPipeCli.toFile().setExecutable(true));
        long start = System.nanoTime();
        boolean orphanResult = AntigravityCliProvider.probeServerUrlSupport(
                orphanPipeCli.toString(), 400L, 4_096);
        long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
        assertTrue(orphanResult, "descendant keeping stdout open must fail closed to true");
        assertTrue(elapsedMs < 5_000L, "probe must not hang on descendant pipe, took " + elapsedMs + "ms");

        Path floodCli = Files.writeString(dir.resolve("agy-flood"),
                "#!/bin/sh\nawk 'BEGIN{for(i=0;i<5000;i++) printf \"1.4.0 \"}'\n");
        assertTrue(floodCli.toFile().setExecutable(true));
        assertTrue(AntigravityCliProvider.probeServerUrlSupport(floodCli.toString(), 3_000L, 512),
                "oversized version output must fail closed to true without unbounded buffering");
    }

    private static boolean contains(JsonNode array, String value) {
        for (JsonNode element : array) {
            if (value.equals(element.asText())) {
                return true;
            }
        }
        return false;
    }

    private static void assertAdjacent(List<String> command, String flag, String value) {
        int index = command.indexOf(flag);
        assertTrue(index >= 0, "missing " + flag + " in " + command);
        assertEquals(value, command.get(index + 1));
    }
}
