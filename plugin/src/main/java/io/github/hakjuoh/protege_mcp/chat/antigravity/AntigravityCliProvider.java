package io.github.hakjuoh.protege_mcp.chat.antigravity;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import io.github.hakjuoh.protege_mcp.chat.BaseCliProvider;
import io.github.hakjuoh.protege_mcp.chat.ChatAttachment;
import io.github.hakjuoh.protege_mcp.chat.ChatClientProfile;
import io.github.hakjuoh.protege_mcp.chat.ChatListener;
import io.github.hakjuoh.protege_mcp.chat.ChatProcess;
import io.github.hakjuoh.protege_mcp.chat.ChatRequest;
import io.github.hakjuoh.protege_mcp.chat.CliSupport;
import io.github.hakjuoh.protege_mcp.chat.McpEndpoint;

/** Drives Google Antigravity CLI ({@code agy}) in documented headless stream-JSON mode. */
public final class AntigravityCliProvider extends BaseCliProvider {

    public static final String ID = AntigravityClient.ID;
    public static final String EXECUTABLE = AntigravityClient.EXECUTABLE;
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String HOME_ENV = "HOME";
    private static final Pattern VERSION_PATTERN = Pattern.compile("(\\d+)\\.(\\d+)(?:\\.(\\d+))?");
    private static final Map<String, Boolean> SERVER_URL_CACHE = new ConcurrentHashMap<>();

    private final ProcessSpawner spawner;
    private Path managedHome;

    public AntigravityCliProvider() {
        this(AntigravityClient.PROFILE, CliSupport::spawn);
    }

    public AntigravityCliProvider(ChatClientProfile profile) {
        this(profile, CliSupport::spawn);
    }

    AntigravityCliProvider(ChatClientProfile profile, ProcessSpawner spawner) {
        super(profile, AntigravityClient.ADAPTER.id(), "AntigravityCliProvider");
        this.spawner = Objects.requireNonNull(spawner, "spawner");
    }

    @Override
    public ChatProcess startTurn(ChatRequest request, ChatListener listener) throws IOException {
        String executable = resolveExecutable();
        if (executable == null) {
            throw new IOException("The 'agy' CLI was not found. Install Antigravity CLI from "
                    + "https://antigravity.google/docs/cli/install, or set its path in "
                    + "Preferences ▸ Ontology Assistant.");
        }

        Path home = prepareManagedHome(executable, request);
        Path mcpConfig = home.resolve(".gemini/config/mcp_config.json");
        AntigravityEventParser parser = new AntigravityEventParser(listener);
        try {
            return spawner.spawn(buildCommand(executable, request),
                    Map.of(HOME_ENV, home.toString()), CliSupport.neutralWorkingDir(),
                    stdinPayload(request), parser,
                    (exit, stderr) -> {
                        deleteTokenConfig(mcpConfig);
                        CliSupport.finishJsonTurn("agy", exit, stderr,
                                parser.errorReported(), parser.answered(), listener);
                    });
        } catch (IOException | RuntimeException failure) {
            deleteTokenConfig(mcpConfig);
            throw failure;
        }
    }

    private synchronized Path prepareManagedHome(String executable, ChatRequest request) throws IOException {
        if (managedHome == null) {
            managedHome = CliSupport.createOwnerOnlyTempDirectory("protege-mcp-agy-");
            Path userHome = Path.of(System.getProperty("user.home", ""));
            linkMacKeychains(managedHome, userHome, System.getProperty("os.name", ""));
            registerDirectoryForExitCleanup(managedHome.resolve(".gemini"));
            linkUnifiedSessionMarker(managedHome, userHome);
            registerDirectoryForExitCleanup(managedHome.resolve(".gemini/config"));
            registerDirectoryForExitCleanup(managedHome.resolve(".gemini/antigravity-cli"));
        }
        CliSupport.writeOwnerOnlyFile(managedHome.resolve(".gemini/config/mcp_config.json"),
                mcpConfigJson(request.endpoint(), usesServerUrlForHttpMcp(executable)));
        CliSupport.writeOwnerOnlyFile(
                managedHome.resolve(".gemini/antigravity-cli/settings.json"), settingsJson(request));
        return managedHome;
    }

    static boolean usesServerUrlForHttpMcp(String executable) {
        if (executable == null || executable.isBlank()) {
            return true;
        }
        return SERVER_URL_CACHE.computeIfAbsent(executable, AntigravityCliProvider::probeServerUrlSupport);
    }

    private static boolean probeServerUrlSupport(String executable) {
        return probeServerUrlSupport(executable, TimeUnit.SECONDS.toMillis(3), 16 * 1024);
    }

    static boolean probeServerUrlSupport(String executable, long timeoutMillis, int maxOutputBytes) {
        try {
            ProcessBuilder pb = new ProcessBuilder(executable, "--version");
            pb.redirectErrorStream(true);
            io.github.hakjuoh.protege_mcp.core.io.BoundedSubprocess.Result result =
                    io.github.hakjuoh.protege_mcp.core.io.BoundedSubprocess.run(
                            pb, timeoutMillis, maxOutputBytes);
            if (!result.succeeded()) {
                return true;
            }
            return isServerUrlVersion(result.outputUtf8());
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return true;
        }
    }

    /**
     * Antigravity CLI 1.5+ configures HTTP/Streamable-HTTP MCP servers with {@code serverUrl}
     * (and misclassifies {@code httpUrl} as empty stdio); older pre-1.5 releases required
     * {@code httpUrl} because {@code serverUrl} selected legacy SSE.
     */
    static boolean isServerUrlVersion(String versionOutput) {
        if (versionOutput == null || versionOutput.isBlank()) {
            return true;
        }
        Matcher matcher = VERSION_PATTERN.matcher(versionOutput);
        if (!matcher.find()) {
            return true;
        }
        int major = Integer.parseInt(matcher.group(1));
        int minor = Integer.parseInt(matcher.group(2));
        return major > 1 || (major == 1 && minor >= 5);
    }

    /**
     * Antigravity stores its Google OAuth token in the macOS login keychain. The Security framework
     * resolves that keychain relative to {@code HOME}; because this provider intentionally gives the
     * CLI an isolated HOME for MCP and permission settings, expose the same user-owned Keychains
     * directory there. This grants no access the child process did not already have as the same OS user,
     * and leaves every other home-directory path isolated.
     */
    static void linkMacKeychains(Path isolatedHome, Path userHome, String osName) throws IOException {
        if (osName == null || !osName.toLowerCase().contains("mac")
                || userHome == null || userHome.toString().isBlank()) {
            return;
        }
        Path keychains = userHome.resolve("Library/Keychains");
        if (!Files.isDirectory(keychains)) {
            return;
        }
        Path library = isolatedHome.resolve("Library");
        Files.createDirectories(library);
        // deleteOnExit runs in reverse registration order: register the parent before its child link.
        library.toFile().deleteOnExit();
        Path link = library.resolve("Keychains");
        if (!Files.exists(link, LinkOption.NOFOLLOW_LINKS)) {
            Files.createSymbolicLink(link, keychains);
            link.toFile().deleteOnExit();
        }
    }

    /**
     * Antigravity CLI 1.6+ uses {@code ~/.gemini/antigravity-unified-session} as the marker file
     * selecting the unified keyring OAuth token. Expose that marker (when present in the user's real
     * home) inside the isolated home so silent keyring auth succeeds without leaking other files.
     */
    static void linkUnifiedSessionMarker(Path isolatedHome, Path userHome) throws IOException {
        if (userHome == null || userHome.toString().isBlank()) {
            return;
        }
        Path marker = userHome.resolve(".gemini/antigravity-unified-session");
        if (!Files.exists(marker)) {
            return;
        }
        Path geminiDir = isolatedHome.resolve(".gemini");
        Files.createDirectories(geminiDir);
        Path link = geminiDir.resolve("antigravity-unified-session");
        if (!Files.exists(link, LinkOption.NOFOLLOW_LINKS)) {
            Files.createSymbolicLink(link, marker);
            link.toFile().deleteOnExit();
        }
    }

    Path managedMcpConfigPath() {
        return managedHome == null ? null : managedHome.resolve(".gemini/config/mcp_config.json");
    }

    private static void registerDirectoryForExitCleanup(Path directory) throws IOException {
        Files.createDirectories(directory);
        directory.toFile().deleteOnExit();
    }

    private static void deleteTokenConfig(Path mcpConfig) {
        try {
            Files.deleteIfExists(mcpConfig);
        } catch (IOException ignored) {
            // The short-lived bearer token expires; delete-on-exit remains a backstop.
        }
    }

    static List<String> buildCommand(String executable, ChatRequest request) {
        List<String> command = new ArrayList<>();
        command.add(executable);
        command.add("--input-format");
        command.add("stream-json");
        command.add("--output-format");
        command.add("stream-json");
        command.add("--print-timeout");
        command.add("15m");
        String model = request.model() == null ? "" : request.model().trim();
        String effort = request.reasoningEffort() == null ? "" : request.reasoningEffort().trim();
        if (!model.isEmpty()) {
            // Antigravity CLI publishes effort variants as suffixed model IDs (e.g. gemini-4-neon-medium)
            // and rejects --effort for those models. Recombine base model + selected effort unless
            // the model ID already carries an effort suffix.
            String resolvedModel = !effort.isEmpty() && !hasEffortSuffix(model)
                    ? model + "-" + effort
                    : model;
            command.add("--model");
            command.add(resolvedModel);
        } else if (!effort.isEmpty()) {
            command.add("--effort");
            command.add(effort);
        }
        if (request.sessionId() != null && !request.sessionId().isBlank()) {
            command.add("--conversation");
            command.add(request.sessionId().trim());
        }
        return List.copyOf(command);
    }

    private static boolean hasEffortSuffix(String model) {
        String lower = model.toLowerCase(java.util.Locale.ROOT);
        return lower.endsWith("-low") || lower.endsWith("-medium")
                || lower.endsWith("-high") || lower.endsWith("-xhigh");
    }

    static String mcpConfigJson(McpEndpoint endpoint) {
        return mcpConfigJson(endpoint, true);
    }

    static String mcpConfigJson(McpEndpoint endpoint, boolean useServerUrl) {
        ObjectNode root = MAPPER.createObjectNode();
        ObjectNode server = root.putObject("mcpServers").putObject(McpEndpoint.SERVER_NAME);
        if (useServerUrl) {
            // Antigravity CLI 1.5+ (`agy mcp add --type http`) configures HTTP/Streamable-HTTP MCP
            // servers using `serverUrl` + `disabled: false`; `httpUrl` is misclassified as stdio.
            server.put("disabled", false);
            server.put("serverUrl", endpoint.url());
        } else {
            // Pre-1.5 Antigravity CLI treated `serverUrl` as legacy SSE and required `httpUrl`.
            server.put("httpUrl", endpoint.url());
        }
        server.putObject("headers").put("Authorization", "Bearer " + endpoint.token());
        return json(root);
    }

    static String settingsJson(ChatRequest request) {
        ObjectNode root = MAPPER.createObjectNode();
        ObjectNode permissions = root.putObject("permissions");
        ArrayNode deny = permissions.putArray("deny");
        ArrayNode allow = permissions.putArray("allow");
        allow.add("mcp(" + McpEndpoint.SERVER_NAME + "/*)");
        allow.add("command(*)");
        allow.add("write_file(*)");
        allow.add("unsandboxed(*)");
        Set<String> files = new LinkedHashSet<>();
        for (ChatAttachment attachment : request.attachments()) {
            File file = attachment.file();
            if (file != null) {
                files.add(file.getAbsolutePath());
            }
        }
        files.forEach(path -> allow.add("read_file(" + path + ")"));
        return json(root);
    }

    /** Render the single NDJSON user-turn line fed on stdin for {@code --input-format stream-json}. */
    static String stdinPayload(ChatRequest request) {
        ObjectNode root = MAPPER.createObjectNode();
        root.put("event", "user");
        ObjectNode message = root.putObject("message");
        message.put("content", request.providerPrompt());
        return json(root) + "\n";
    }

    private static String json(ObjectNode node) {
        try {
            return MAPPER.writeValueAsString(node);
        } catch (JsonProcessingException impossible) {
            throw new IllegalStateException("Could not render Antigravity configuration", impossible);
        }
    }

    @FunctionalInterface
    interface ProcessSpawner {
        ChatProcess spawn(List<String> command, Map<String, String> environment, File workingDirectory,
                String stdinPayload, Consumer<String> lineHandler,
                BiConsumer<Integer, String> completionHandler)
                throws IOException;
    }
}
