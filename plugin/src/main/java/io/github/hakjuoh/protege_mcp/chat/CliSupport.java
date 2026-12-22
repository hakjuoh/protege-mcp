package io.github.hakjuoh.protege_mcp.chat;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Shared plumbing for driving a coding-agent CLI as a subprocess:
 * resolving the executable's absolute path (a Finder/Dock-launched Protégé has a minimal {@code PATH}),
 * probing its version, and spawning it with its stdout pumped line-by-line off the EDT.
 */
public final class CliSupport {

    private CliSupport() {
    }

    /**
     * Resolve the absolute path of executable {@code name}. Tries (1) an explicit {@code override}
     * (a full path, or a directory to search), (2) {@code $PATH}, (3) well-known install dirs that a
     * GUI-launched process often misses. Returns {@code null} if not found.
     */
    public static String resolveExecutable(String name, String override) {
        return resolveExecutable(name, override, System.getenv("PATH"), System.getProperty("user.home"));
    }

    /** Deterministic executable-resolution seam for tests with an explicit PATH and home. */
    static String resolveExecutable(String name, String override, String path, String home) {
        return resolveExecutable(name, override, path, home, System.getProperty("os.name", ""),
                System.getenv("PATHEXT"));
    }

    /**
     * Windows installs {@code claude.exe} and npm's {@code codex.cmd}/{@code opencode.cmd}, never a bare
     * {@code claude}, and CreateProcess cannot run npm's extension-less sh shim. On Windows each candidate
     * is therefore also tried with every {@code PATHEXT} extension, and a bare name is not accepted at all.
     * POSIX resolution is unchanged.
     */
    static String resolveExecutable(String name, String override, String path, String home,
            String osName, String pathExt) {
        boolean windows = osName != null && osName.toLowerCase(java.util.Locale.ROOT).contains("win");
        List<String> names = executableNames(name, windows, pathExt);
        if (override != null && !override.isBlank()) {
            File direct = new File(override.trim());
            if (direct.isFile() && direct.canExecute() && (!windows || hasRunnableExtension(direct, pathExt))) {
                return direct.getAbsolutePath();
            }
            String inOverrideDir = findExecutableInDir(direct, names, windows);
            if (inOverrideDir != null) {
                return inOverrideDir;
            }
        }
        List<String> dirs = new ArrayList<>();
        if (path != null) {
            Collections.addAll(dirs, path.split(File.pathSeparator));
        }
        if (home != null && !home.isBlank()) {
            dirs.add(home + "/.local/bin");
            dirs.add(home + "/.opencode/bin");
            dirs.add(home + "/.npm-global/bin");
            dirs.add(home + "/.bun/bin");
            dirs.add(home + "/bin");
        }
        dirs.add("/opt/homebrew/bin");
        dirs.add("/usr/local/bin");
        dirs.add("/usr/bin");
        for (String d : dirs) {
            if (d == null || d.isBlank()) {
                continue;
            }
            String found = findExecutableInDir(new File(d), names, windows);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private static String findExecutableInDir(File dir, List<String> names, boolean windows) {
        for (String candidate : names) {
            File exact = new File(dir, candidate);
            if (exact.isFile() && exact.canExecute()) {
                return exact.getAbsolutePath();
            }
            if (!windows) {
                continue;
            }
            // PATHEXT entries are conventionally uppercase (e.g. .EXE, .CMD) while installed shims
            // use lowercase extensions. Try lowercase extension / name variants so case-sensitive
            // filesystems (Linux CI tests and per-directory case-sensitive NTFS folders) resolve too.
            int dot = candidate.lastIndexOf('.');
            String lowerExt = dot >= 0
                    ? candidate.substring(0, dot) + candidate.substring(dot).toLowerCase(java.util.Locale.ROOT)
                    : candidate;
            if (!lowerExt.equals(candidate)) {
                File f = new File(dir, lowerExt);
                if (f.isFile() && f.canExecute()) {
                    return f.getAbsolutePath();
                }
            }
            String lowerAll = candidate.toLowerCase(java.util.Locale.ROOT);
            if (!lowerAll.equals(candidate) && !lowerAll.equals(lowerExt)) {
                File f = new File(dir, lowerAll);
                if (f.isFile() && f.canExecute()) {
                    return f.getAbsolutePath();
                }
            }
        }
        return null;
    }

    private static final String DEFAULT_PATHEXT = ".COM;.EXE;.BAT;.CMD";

    /** The file names to try for {@code name}: just {@code name} on POSIX, {@code name + PATHEXT} on Windows. */
    static List<String> executableNames(String name, boolean windows, String pathExt) {
        if (!windows) {
            return List.of(name);
        }
        List<String> out = new ArrayList<>();
        for (String ext : windowsExtensions(pathExt)) {
            out.add(name + ext);
        }
        return out;
    }

    private static boolean hasRunnableExtension(File file, String pathExt) {
        String lower = file.getName().toLowerCase(java.util.Locale.ROOT);
        for (String ext : windowsExtensions(pathExt)) {
            if (lower.endsWith(ext.toLowerCase(java.util.Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    private static List<String> windowsExtensions(String pathExt) {
        String raw = pathExt == null || pathExt.isBlank() ? DEFAULT_PATHEXT : pathExt;
        List<String> out = new ArrayList<>();
        for (String ext : raw.split(";")) {
            String trimmed = ext.trim();
            if (!trimmed.isEmpty()) {
                out.add(trimmed.startsWith(".") ? trimmed : "." + trimmed);
            }
        }
        return out;
    }

    /** Run {@code exe --version} and return its first output line, or {@code null} on failure. */
    public static String probeVersion(String exe) {
        if (exe == null) {
            return null;
        }
        try {
            ProcessBuilder pb = new ProcessBuilder(exe, "--version");
            pb.redirectErrorStream(true);
            ensureHome(pb.environment());
            ensurePath(pb.environment());
            Process p = pb.start();
            String line;
            try (BufferedReader r = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                line = r.readLine();
            }
            if (!p.waitFor(5, TimeUnit.SECONDS)) {
                p.destroyForcibly();
            }
            return line;
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return null;
        }
    }

    /**
     * Runs an installed CLI's non-interactive {@code models} command with strict time/output bounds.
     * Intended for a background worker, never the Swing event thread. A missing executable, timeout,
     * non-zero exit, oversized output, or malformed line contributes no models. Standard input is
     * closed immediately because discovery has no interactive phase.
     */
    public static List<String> discoverModelIds(String executableName, String override) {
        return discoverModelIds(executableName, override, TimeUnit.SECONDS.toMillis(10));
    }

    static List<String> discoverModelIds(
            String executableName, String override, long timeoutMillis) {
        final int maxOutputBytes = 64 * 1024;
        Optional<String> output = runDiscoveryCommand(
                executableName, override, List.of("models"), timeoutMillis, maxOutputBytes);
        if (output.isEmpty()) {
            return List.of();
        }
        java.util.LinkedHashSet<String> models = new java.util.LinkedHashSet<>();
        for (String line : output.orElseThrow().split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            String model = trimmed.split("\\s+", 2)[0];
            if (ChatModelCatalog.isAcceptableModelId(model)) {
                models.add(model);
                if (models.size() == ChatModelCatalog.maxModels()) {
                    break;
                }
            }
        }
        return List.copyOf(models);
    }

    /** Runs a bounded model-metadata command for an installed CLI. */
    public static Optional<String> runDiscoveryCommand(
            String executableName, String override, List<String> arguments) {
        return runDiscoveryCommand(executableName, override, arguments,
                TimeUnit.SECONDS.toMillis(15), 1024 * 1024);
    }

    static Optional<String> runDiscoveryCommand(String executableName, String override,
            List<String> arguments, long timeoutMillis, int maxOutputBytes) {
        String executable = resolveExecutable(executableName, override);
        if (executable == null || timeoutMillis <= 0 || maxOutputBytes <= 0
                || arguments == null || arguments.isEmpty()) {
            return Optional.empty();
        }
        try {
            List<String> command = new ArrayList<>();
            command.add(executable);
            command.addAll(arguments);
            ProcessBuilder builder = new ProcessBuilder(command);
            // Warnings and authentication diagnostics belong on stderr and must never become
            // persistent model ids. Discard them while allowing stdout to remain authoritative.
            builder.redirectError(ProcessBuilder.Redirect.DISCARD);
            ensureHome(builder.environment());
            ensurePath(builder.environment());
            Process process = builder.start();
            // Model discovery is a non-interactive CLI operation. Close stdin immediately so a
            // client that waits for EOF before finalizing its output (notably `agy models`) cannot
            // sit behind an open ProcessBuilder pipe until the discovery timeout expires.
            process.getOutputStream().close();
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            AtomicBoolean oversized = new AtomicBoolean();
            Thread reader = new Thread(() -> {
                byte[] buffer = new byte[4096];
                try (InputStream stream = process.getInputStream()) {
                    int count;
                    while ((count = stream.read(buffer)) >= 0) {
                        if (output.size() + count <= maxOutputBytes) {
                            output.write(buffer, 0, count);
                        } else {
                            oversized.set(true);
                        }
                    }
                } catch (IOException ignored) {
                    // A killed or failed discovery process contributes no catalog entries.
                }
            }, "protege-chat-model-discovery");
            reader.setDaemon(true);
            reader.start();
            try {
                if (!process.waitFor(timeoutMillis, TimeUnit.MILLISECONDS)) {
                    terminateProcessTree(process);
                    process.waitFor(2, TimeUnit.SECONDS);
                    reader.join(1500);
                    return Optional.empty();
                }
                reader.join(1500);
            } catch (InterruptedException interrupted) {
                terminateProcessTree(process);
                Thread.currentThread().interrupt();
                return Optional.empty();
            }
            if (reader.isAlive() || process.exitValue() != 0 || oversized.get()) {
                return Optional.empty();
            }
            return Optional.of(output.toString(StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException failure) {
            return Optional.empty();
        }
    }

    private static void terminateProcessTree(Process process) {
        try {
            // Snapshot first: destroying the parent can detach descendants from its ProcessHandle.
            List<ProcessHandle> descendants = process.descendants().toList();
            for (ProcessHandle descendant : descendants) {
                descendant.destroyForcibly();
            }
        } catch (RuntimeException ignored) {
            // The parent is still terminated below even if the platform cannot enumerate children.
        }
        process.destroyForcibly();
        try {
            process.getInputStream().close();
        } catch (IOException ignored) {
            // Closing only unblocks the bounded reader after termination.
        }
    }

    /**
     * Spawn {@code command}, returning immediately with a {@link ChatProcess} handle. The child's
     * stdin is closed (so a prompt-on-stdin CLI sees EOF), its stdout is read line-by-line on a daemon
     * worker (each line passed to {@code lineHandler}), and its stderr is drained into a buffer. When
     * the process exits, {@code completionHandler} is called with the exit code and captured stderr.
     */
    public static ChatProcess spawn(List<String> command, Map<String, String> extraEnv, File workingDir,
            Consumer<String> lineHandler, BiConsumer<Integer, String> completionHandler) throws IOException {
        return spawn(command, extraEnv, workingDir, null, lineHandler, completionHandler);
    }

    /**
     * Spawn {@code command} and asynchronously feed {@code stdinPayload} (UTF-8) to the child's stdin
     * before closing it (EOF). Passing prompts on stdin keeps argv tiny on every OS, avoiding Windows
     * {@code CreateProcess} (32,767-char) and {@code cmd.exe} (8,191-char) command-line limits.
     */
    public static ChatProcess spawn(List<String> command, Map<String, String> extraEnv, File workingDir,
            String stdinPayload, Consumer<String> lineHandler,
            BiConsumer<Integer, String> completionHandler) throws IOException {
        return spawnProcess(loginShellWrap(command), extraEnv, workingDir, stdinPayload,
                lineHandler, completionHandler);
    }

    /**
     * Spawn without a login-shell wrapper. Use this when security-critical environment overrides must
     * not be replaced by assignments in the user's shell profile. The executable must already be
     * resolved; standard system paths are still added for helpers it launches.
     */
    public static ChatProcess spawnDirect(List<String> command, Map<String, String> extraEnv,
            File workingDir, Consumer<String> lineHandler,
            BiConsumer<Integer, String> completionHandler) throws IOException {
        return spawnDirect(command, extraEnv, workingDir, null, lineHandler, completionHandler);
    }

    /** Direct-spawn variant that feeds {@code stdinPayload} (UTF-8) to the child's stdin before EOF. */
    public static ChatProcess spawnDirect(List<String> command, Map<String, String> extraEnv,
            File workingDir, String stdinPayload, Consumer<String> lineHandler,
            BiConsumer<Integer, String> completionHandler) throws IOException {
        return spawnProcess(command, extraEnv, workingDir, stdinPayload,
                lineHandler, completionHandler);
    }

    private static ChatProcess spawnProcess(List<String> command, Map<String, String> extraEnv,
            File workingDir, String stdinPayload, Consumer<String> lineHandler,
            BiConsumer<Integer, String> completionHandler) throws IOException {
        ProcessBuilder pb = new ProcessBuilder(command);
        if (workingDir != null) {
            pb.directory(workingDir);
        }
        Map<String, String> env = pb.environment();
        ensureHome(env);
        ensurePath(env);
        if (extraEnv != null) {
            env.putAll(extraEnv);
        }
        pb.redirectErrorStream(false);
        Process p = pb.start();

        StringBuilder errBuf = new StringBuilder();
        Thread errThread = new Thread(() -> drain(p.getErrorStream(), errBuf), "protege-chat-stderr");
        errThread.setDaemon(true);
        errThread.start();

        if (stdinPayload == null) {
            try {
                p.getOutputStream().close();
            } catch (IOException ignored) {
                // stdin already closed
            }
        } else {
            byte[] payloadBytes = stdinPayload.getBytes(StandardCharsets.UTF_8);
            Thread stdinThread = new Thread(() -> {
                try (java.io.OutputStream out = p.getOutputStream()) {
                    out.write(payloadBytes);
                    out.flush();
                } catch (IOException ignored) {
                    // Child may exit or close stdin early (e.g. Broken pipe) or be cancelled.
                }
            }, "protege-chat-stdin");
            stdinThread.setDaemon(true);
            stdinThread.start();
        }

        Thread worker = new Thread(() -> {
            try (BufferedReader r = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    try {
                        lineHandler.accept(line);
                    } catch (RuntimeException ex) {
                        // a single malformed/unexpected line must not kill the stream
                    }
                }
            } catch (IOException ignored) {
                // stream closed (e.g. process killed)
            } finally {
                int exit = -1;
                try {
                    exit = p.waitFor();
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                }
                try {
                    errThread.join(2000);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                // Read under the same lock the drain appends with: that join can time out (a grandchild
                // inheriting stderr keeps the stream open), and reading a StringBuilder mid-append can
                // throw. A throw here would skip the completion handler entirely, leaving the turn
                // spinning with its input disabled until Protégé restarts.
                String stderr;
                synchronized (errBuf) {
                    stderr = errBuf.toString();
                }
                completionHandler.accept(exit, stderr);
            }
        }, "protege-chat-agent");
        worker.setDaemon(true);
        worker.start();
        return new ChatProcess(p, worker);
    }

    /**
     * Run {@code command} through the user's non-interactive login shell ({@code $SHELL -lc 'exec …'})
     * so it inherits login-profile environment variables without running interactive prompts or banners
     * that could corrupt the CLI's structured output stream. This is load-bearing on macOS: a
     * Finder/Dock-launched Protégé never sources login profiles, so an agent CLI authenticated via a
     * profile-exported variable (e.g. {@code export ANTHROPIC_API_KEY=…} in {@code ~/.zprofile} or
     * {@code ~/.zshenv} for zsh, or {@code ~/.bash_profile}/{@code ~/.profile} for bash; note that
     * interactive rc files such as {@code ~/.zshrc} are not sourced by {@code -lc}) would otherwise
     * report "Not logged in". {@code exec} replaces the shell in-place (same PID, so cancel/kill still
     * targets the CLI). Each argv element is single-quote-escaped so the JSON config and free-text
     * prompt cannot break the command line. On Windows (no POSIX login shell) the command runs directly.
     */
    static List<String> loginShellWrap(List<String> command) {
        return loginShellWrap(command, System.getProperty("os.name", ""), System.getenv("SHELL"));
    }

    /**
     * Threshold above which {@link #loginShellWrap} switches from concatenating quoted arguments
     * into one {@code -lc} script string to forwarding them as separate positional parameters via
     * {@code exec "$@"}. Keeps every individual argv element well under Linux's 131,072-byte
     * {@code MAX_ARG_STRLEN}.
     */
    static final int MAX_INLINE_SCRIPT_UTF8_BYTES = 100_000;

    /**
     * OS/env-parametrized core of {@link #loginShellWrap(List)}, split out so the platform branch,
     * shell resolution and argv quoting can be exercised headless without touching the real
     * {@code os.name} / {@code $SHELL}. On Windows the command is returned unwrapped.
     */
    static List<String> loginShellWrap(List<String> command, String osName, String shellEnv) {
        if (osName != null && osName.toLowerCase().contains("win")) {
            return command;
        }
        String shell = resolveLoginShell(shellEnv);
        StringBuilder script = new StringBuilder("exec");
        for (String arg : command) {
            script.append(' ').append(shellQuote(arg));
        }
        String scriptText = script.toString();
        if (!command.isEmpty()
                && scriptText.getBytes(StandardCharsets.UTF_8).length > MAX_INLINE_SCRIPT_UTF8_BYTES) {
            List<String> forwarded = new ArrayList<>(command.size() + 4);
            forwarded.add(shell);
            forwarded.add("-lc");
            forwarded.add("exec \"$@\"");
            forwarded.add("_");
            forwarded.addAll(command);
            return List.copyOf(forwarded);
        }
        return List.of(shell, "-lc", scriptText);
    }

    private static final java.util.Set<String> POSIX_LOGIN_SHELLS = java.util.Set.of(
            "sh", "bash", "zsh", "dash", "ash", "ksh", "ksh93", "mksh", "pdksh", "yash");

    /**
     * Resolve a POSIX-compatible login shell to wrap with: {@code shellEnv} (the caller's
     * {@code $SHELL}) only when it is both executable and a POSIX Bourne-family shell (so
     * {@code -lc} and strict POSIX single-quoting work without mangling backslashes, newlines, or
     * history expansion as fish/tcsh/csh do), else {@code /bin/bash}, else {@code /bin/sh}.
     */
    static String resolveLoginShell(String shellEnv) {
        String shell = shellEnv == null ? null : shellEnv.trim();
        if (!isPosixLoginShell(shell) || !new File(shell).canExecute()) {
            shell = "/bin/bash";
        }
        if (!new File(shell).canExecute()) {
            shell = "/bin/sh";
        }
        return shell;
    }

    static boolean isPosixLoginShell(String shellPath) {
        if (shellPath == null || shellPath.isBlank()) {
            return false;
        }
        String name = new File(shellPath.trim()).getName().toLowerCase(java.util.Locale.ROOT);
        return POSIX_LOGIN_SHELLS.contains(name);
    }

    /** POSIX single-quote escaping: wrap in {@code '…'}, turning each embedded quote into {@code '\''}. */
    static String shellQuote(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    private static void drain(InputStream in, StringBuilder sink) {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                synchronized (sink) {
                    if (sink.length() < 8000) {
                        sink.append(line).append('\n');
                    }
                }
            }
        } catch (IOException ignored) {
            // stream closed
        }
    }

    /**
     * Write {@code content} to a fresh temp file created owner-only (POSIX {@code rw-------} where the
     * filesystem supports it, best-effort owner-restricted elsewhere), and return it. Used to keep a
     * secret — e.g. an MCP bearer token — OFF the process command line: the caller passes the file PATH
     * as an argument instead of the secret itself, so it is not exposed to {@code ps} / other local
     * users. The file is created with the restricted permissions <em>before</em> any content is written.
     * The caller owns its lifecycle (delete it when the child process exits).
     */
    public static File writeOwnerOnlyTempFile(String prefix, String suffix, String content)
            throws IOException {
        Path path;
        try {
            path = Files.createTempFile(prefix, suffix,
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        } catch (UnsupportedOperationException notPosix) {
            // Non-POSIX filesystem (e.g. Windows): create, then best-effort restrict to the owner.
            File f = File.createTempFile(prefix, suffix);
            f.setReadable(false, false);
            f.setReadable(true, true);
            f.setWritable(false, false);
            f.setWritable(true, true);
            path = f.toPath();
        }
        Files.write(path, content.getBytes(StandardCharsets.UTF_8));
        return path.toFile();
    }

    /** Creates an owner-only temporary directory for a CLI's managed per-session configuration. */
    public static Path createOwnerOnlyTempDirectory(String prefix) throws IOException {
        Path path;
        try {
            path = Files.createTempDirectory(prefix,
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        } catch (UnsupportedOperationException notPosix) {
            path = Files.createTempDirectory(prefix);
            File directory = path.toFile();
            directory.setReadable(false, false);
            directory.setReadable(true, true);
            directory.setWritable(false, false);
            directory.setWritable(true, true);
            directory.setExecutable(false, false);
            directory.setExecutable(true, true);
        }
        path.toFile().deleteOnExit();
        return path;
    }

    /** Writes an exact managed config path with owner-only permissions and registers exit cleanup. */
    public static void writeOwnerOnlyFile(Path path, String content) throws IOException {
        Files.createDirectories(path.getParent());
        if (!Files.exists(path)) {
            try {
                Files.createFile(path,
                        PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
            } catch (UnsupportedOperationException notPosix) {
                Files.createFile(path);
                File file = path.toFile();
                file.setReadable(false, false);
                file.setReadable(true, true);
                file.setWritable(false, false);
                file.setWritable(true, true);
            }
        }
        Files.writeString(path, content, StandardCharsets.UTF_8);
        path.toFile().deleteOnExit();
    }

    /**
     * A private, process-random neutral directory so a CLI cannot discover repository instructions or
     * another local user's planted project configuration. Creation fails closed; the user's home is
     * never used as a fallback working directory.
     */
    public static File neutralWorkingDir() {
        return NeutralWorkingDirectory.PATH;
    }

    private static final class NeutralWorkingDirectory {
        private static final File PATH = create();

        private static File create() {
            try {
                return createOwnerOnlyTempDirectory("protege-mcp-chat-").toFile();
            } catch (IOException failure) {
                throw new IllegalStateException("Could not create a private CLI working directory", failure);
            }
        }
    }

    /** A concise one-line failure message from a non-zero exit + captured stderr (last bytes). */
    public static String describeFailure(String name, int exit, String stderr) {
        String tail = stderr == null ? "" : stderr.trim();
        if (tail.length() > 600) {
            tail = "…" + tail.substring(tail.length() - 600);
        }
        String base = name + " exited with code " + exit;
        return tail.isEmpty() ? base + "." : base + ": " + tail;
    }

    /**
     * The account of a turn that had none: the CLI exited cleanly, said nothing anywhere, and produced no
     * reply. Nothing else in the transcript describes such a turn — there is no exit code to report, no
     * stream error to quote, no reply to read — so without this the user is left with a blank exchange and
     * no reason for it. It names the CLI, because which one went quiet is the first thing worth knowing,
     * and points at the one place that can say more than the plugin can see.
     */
    public static String describeSilentTurn(String name) {
        return "The '" + name + "' CLI exited without an answer and without reporting why. Send the "
                + "message again; if it keeps happening, run " + name + " in a terminal to see what it "
                + "reports.";
    }

    /** Shared completion semantics for JSON-streaming CLIs with no provider-specific warning policy. */
    public static void finishJsonTurn(String name, int exit, String stderr,
            boolean errorReported, boolean answered, ChatListener listener) {
        if (exit != 0 && !errorReported) {
            listener.onError(describeFailure(name, exit, stderr));
        } else if (exit == 0 && !errorReported && !answered) {
            listener.onError(describeSilentTurn(name));
        }
        listener.onComplete(exit);
    }

    private static void ensureHome(Map<String, String> env) {
        if (!env.containsKey("HOME")) {
            String home = System.getProperty("user.home");
            if (home != null && !home.isBlank()) {
                env.put("HOME", home);
            }
        }
    }

    /**
     * Guarantee the child sees a usable {@code PATH}. A Finder/Dock-launched Protégé inherits a stripped
     * {@code PATH} (often without {@code /usr/bin}), and the agent CLIs shell out to helpers by bare name
     * — notably {@code claude} runs {@code security find-generic-password} to read its keychain login, so
     * a missing {@code /usr/bin} makes it report "Not logged in" with no prompt. Keep any inherited entries
     * (the user's tool choices) and append the standard system + common install dirs that must be present.
     */
    private static void ensurePath(Map<String, String> env) {
        java.util.LinkedHashSet<String> dirs = new java.util.LinkedHashSet<>();
        String existing = env.get("PATH");
        if (existing != null) {
            for (String d : existing.split(File.pathSeparator)) {
                if (!d.isBlank()) {
                    dirs.add(d);
                }
            }
        }
        for (String d : new String[] {"/usr/bin", "/bin", "/usr/sbin", "/sbin",
                "/usr/local/bin", "/opt/homebrew/bin"}) {
            dirs.add(d);
        }
        String home = System.getProperty("user.home");
        if (home != null && !home.isBlank()) {
            dirs.add(home + "/.local/bin");
            dirs.add(home + "/.opencode/bin");
        }
        env.put("PATH", String.join(File.pathSeparator, dirs));
    }
}
