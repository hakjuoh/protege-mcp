package io.github.hakjuoh.protege_mcp.config;

import java.io.IOException;
import java.net.BindException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.osgi.framework.BundleException;
import org.osgi.framework.FrameworkUtil;

/**
 * Startup environment and OSGi packaging diagnostics for desktop launches and the background
 * broker. Produces actionable remediation for Java &lt; 17 JVMs, {@code PROTEGE_JAVA_HOME} /
 * {@code jvm.conf} misconfigurations, and duplicate singleton plugin JARs.
 */
public final class StartupEnvironmentDiagnostics {

    public static final int REQUIRED_JAVA_FEATURE = 17;
    public static final String BUNDLE_SYMBOLIC_NAME = "io.github.hakjuoh.protege-mcp";

    private static final Pattern PLUGIN_JAR_NAME = Pattern.compile(
            "^(?:io\\.github\\.hakjuoh\\.)?protege-mcp(?:-[^/\\\\]+)?\\.jar$",
            Pattern.CASE_INSENSITIVE);

    private StartupEnvironmentDiagnostics() {
    }

    /** Structured diagnostic report collected at plugin hook initialization. */
    public record Report(
            int javaFeatureVersion,
            boolean javaVersionSupported,
            List<String> duplicatePluginJars,
            String pluginsDirectory,
            List<String> warnings) {

        public boolean hasWarnings() {
            return warnings != null && !warnings.isEmpty();
        }

        public String summaryText() {
            return hasWarnings() ? String.join(" ", warnings) : "";
        }
    }

    /** Inspect the live runtime environment from an anchor class loaded from the plugin bundle. */
    public static Report inspect(Class<?> anchorClass) {
        Path jarPath = codeSourceJarPath(anchorClass);
        BundleContext bundleContext = osgiContext(anchorClass);
        return inspect(
                Runtime.version().feature(),
                jarPath,
                System.getenv("PROTEGE_JAVA_HOME"),
                currentJavaExecutable(),
                bundleContext);
    }

    static Report inspect(
            int javaFeatureVersion,
            Path codeSourceJarPath,
            String protegeJavaHomeEnv,
            Path currentJavaExecutable,
            BundleContext bundleContext) {
        List<String> warnings = new ArrayList<>();
        boolean javaSupported = javaFeatureVersion >= REQUIRED_JAVA_FEATURE;
        if (!javaSupported) {
            warnings.add("Protégé is running on Java " + javaFeatureVersion
                    + ", but protege-mcp requires Java " + REQUIRED_JAVA_FEATURE
                    + "+. Set java_home=/path/to/jdk-17 in ~/.Protege/conf/jvm.conf "
                    + "(or <Protégé install>\\conf\\jvm.conf on Windows) or configure "
                    + "PROTEGE_JAVA_HOME and restart Protégé.");
        }

        if (protegeJavaHomeEnv != null && !protegeJavaHomeEnv.isBlank()) {
            Path envHome = Path.of(protegeJavaHomeEnv.trim());
            Path envJava = javaExecutableUnder(envHome);
            if (!Files.isDirectory(envHome) || !Files.isRegularFile(envJava)) {
                warnings.add("PROTEGE_JAVA_HOME is set to '" + protegeJavaHomeEnv
                        + "', which does not contain a valid bin/java runtime. Fix "
                        + "PROTEGE_JAVA_HOME or set java_home in jvm.conf to a JDK 17+ home.");
            }
        }

        if (currentJavaExecutable != null && !Files.isExecutable(currentJavaExecutable)) {
            warnings.add("The active Java binary '" + currentJavaExecutable
                    + "' is not executable; broker spawning may fail until jvm.conf or "
                    + "PROTEGE_JAVA_HOME points to a valid JDK 17+ installation.");
        }

        Path pluginsDir = codeSourceJarPath != null && Files.isRegularFile(codeSourceJarPath)
                ? codeSourceJarPath.getParent()
                : null;
        List<String> duplicates = pluginsDir != null
                ? findDuplicateSingletonJars(pluginsDir)
                : List.of();
        if (duplicates.size() > 1) {
            warnings.add("Multiple protege-mcp plugin JARs were found in '" + pluginsDir + "': "
                    + String.join(", ", duplicates)
                    + ". The bundle is an OSGi singleton; delete older versions and restart Protégé.");
        }

        List<String> duplicateBundles = findDuplicateOsgiBundles(bundleContext);
        if (duplicateBundles.size() > 1) {
            warnings.add("Multiple OSGi bundles with symbolic name '" + BUNDLE_SYMBOLIC_NAME
                    + "' are installed (" + String.join(", ", duplicateBundles)
                    + "). Remove duplicate plugin JARs and restart Protégé.");
        }

        return new Report(
                javaFeatureVersion,
                javaSupported,
                Collections.unmodifiableList(duplicates),
                pluginsDir == null ? null : pluginsDir.toString(),
                Collections.unmodifiableList(warnings));
    }

    /** Scan {@code pluginsDir} for conflicting sibling protege-mcp plugin JARs (excluding CLI jars). */
    public static List<String> findDuplicateSingletonJars(Path pluginsDir) {
        if (pluginsDir == null || !Files.isDirectory(pluginsDir)) {
            return List.of();
        }
        List<String> matches = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(pluginsDir, "*.jar")) {
            for (Path candidate : stream) {
                if (!Files.isRegularFile(candidate)) {
                    continue;
                }
                String fileName = candidate.getFileName().toString();
                String lower = fileName.toLowerCase(Locale.ROOT);
                if (lower.contains("-cli") || lower.contains("-sources") || lower.contains("-javadoc")) {
                    continue;
                }
                if (PLUGIN_JAR_NAME.matcher(fileName).matches()) {
                    matches.add(fileName);
                }
            }
        } catch (IOException ignored) {
            return List.of();
        }
        Collections.sort(matches);
        return matches.size() > 1 ? matches : List.of();
    }

    /**
     * Format a startup exception with actionable Java 17+, {@code PROTEGE_JAVA_HOME}, OSGi
     * singleton, or port-bind remediation guidance.
     */
    public static String formatStartupFailure(Throwable failure) {
        if (failure == null) {
            return null;
        }
        String raw = rootMessage(failure);
        String lower = raw == null ? "" : raw.toLowerCase(Locale.ROOT);

        if (hasCause(failure, UnsupportedClassVersionError.class)
                || lower.contains("osgi.ee")
                || lower.contains("class file version")) {
            return "Java 17+ required (" + raw + "). Point ~/.Protege/conf/jvm.conf "
                    + "(java_home=/path/to/jdk-17) or PROTEGE_JAVA_HOME at a JDK 17+ home and restart.";
        }
        if (hasCause(failure, BundleException.class)
                || lower.contains("singleton")
                || lower.contains("duplicate")) {
            return "OSGi bundle conflict (" + raw + "). Keep only one " + BUNDLE_SYMBOLIC_NAME
                    + " plugin JAR in Protégé's plugins directory and restart.";
        }
        if (hasCause(failure, BindException.class) || lower.contains("address already in use")) {
            return raw + " — change the MCP port under Settings ▸ MCP or stop the process holding it.";
        }
        return raw;
    }

    private static List<String> findDuplicateOsgiBundles(BundleContext context) {
        if (context == null) {
            return List.of();
        }
        List<String> found = new ArrayList<>();
        for (Bundle bundle : context.getBundles()) {
            if (BUNDLE_SYMBOLIC_NAME.equals(bundle.getSymbolicName())) {
                found.add(bundle.getSymbolicName() + "-" + bundle.getVersion());
            }
        }
        return found.size() > 1 ? found : List.of();
    }

    private static BundleContext osgiContext(Class<?> anchorClass) {
        try {
            Bundle bundle = FrameworkUtil.getBundle(anchorClass);
            return bundle == null ? null : bundle.getBundleContext();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Path codeSourceJarPath(Class<?> anchorClass) {
        if (anchorClass == null) {
            return null;
        }
        try {
            CodeSource cs = anchorClass.getProtectionDomain().getCodeSource();
            if (cs == null || cs.getLocation() == null) {
                return null;
            }
            URL url = cs.getLocation();
            if (!"file".equalsIgnoreCase(url.getProtocol())) {
                return null;
            }
            Path path = Path.of(url.toURI()).toAbsolutePath().normalize();
            return Files.isRegularFile(path) ? path : null;
        } catch (URISyntaxException | SecurityException | IllegalArgumentException ignored) {
            return null;
        }
    }

    private static Path currentJavaExecutable() {
        String javaHome = System.getProperty("java.home");
        return javaHome == null || javaHome.isBlank() ? null : javaExecutableUnder(Path.of(javaHome));
    }

    static Path javaExecutableUnder(Path javaHome) {
        boolean windows = System.getProperty("os.name", "")
                .toLowerCase(Locale.ROOT).contains("win");
        return javaHome.resolve("bin").resolve(windows ? "java.exe" : "java");
    }

    private static boolean hasCause(Throwable failure, Class<? extends Throwable> type) {
        Throwable cur = failure;
        int depth = 0;
        while (cur != null && depth++ < 16) {
            if (type.isInstance(cur)) {
                return true;
            }
            cur = cur.getCause();
        }
        return false;
    }

    private static String rootMessage(Throwable failure) {
        Throwable cur = failure;
        Throwable deepest = failure;
        int depth = 0;
        while (cur != null && depth++ < 16) {
            if (cur.getMessage() != null && !cur.getMessage().isBlank()) {
                deepest = cur;
            }
            cur = cur.getCause();
        }
        String msg = deepest.getMessage();
        return msg == null || msg.isBlank() ? failure.getClass().getSimpleName() : msg;
    }
}
