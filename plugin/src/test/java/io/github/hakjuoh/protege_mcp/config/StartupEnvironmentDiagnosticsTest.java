package io.github.hakjuoh.protege_mcp.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.BindException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.osgi.framework.BundleException;

class StartupEnvironmentDiagnosticsTest {

    @Test
    void detectsJavaVersionBelow17InvalidProtegeJavaHomeAndDuplicateSingletonJars(
            @TempDir Path temp) throws Exception {
        Path plugins = Files.createDirectories(temp.resolve("plugins"));
        Path currentJar = Files.writeString(plugins.resolve("protege-mcp-0.8.4.jar"), "x");
        Files.writeString(plugins.resolve("protege-mcp-0.8.3.jar"), "old");
        Files.writeString(plugins.resolve("protege-mcp-cli-0.8.4.jar"), "cli-ignored");

        Path fakeJavaHome = Files.createDirectories(temp.resolve("jdk"));
        Path bin = Files.createDirectories(fakeJavaHome.resolve("bin"));
        Path javaBin = Files.writeString(bin.resolve(
                System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win")
                        ? "java.exe" : "java"), "#!/bin/sh\n");
        javaBin.toFile().setExecutable(true);

        StartupEnvironmentDiagnostics.Report bad = StartupEnvironmentDiagnostics.inspect(
                11,
                currentJar,
                temp.resolve("missing-jdk").toString(),
                javaBin,
                null);
        assertFalse(bad.javaVersionSupported());
        assertEquals(List.of("protege-mcp-0.8.3.jar", "protege-mcp-0.8.4.jar"),
                bad.duplicatePluginJars());
        String summary = bad.summaryText();
        assertTrue(summary.contains("Java 17+"), summary);
        assertTrue(summary.contains("jvm.conf"), summary);
        assertTrue(summary.contains("PROTEGE_JAVA_HOME"), summary);
        assertTrue(summary.contains("singleton"), summary);
        assertFalse(summary.contains("protege-mcp-cli"), summary);

        Files.delete(plugins.resolve("protege-mcp-0.8.3.jar"));
        StartupEnvironmentDiagnostics.Report clean = StartupEnvironmentDiagnostics.inspect(
                17,
                currentJar,
                fakeJavaHome.toString(),
                javaBin,
                null);
        assertTrue(clean.javaVersionSupported());
        assertTrue(clean.duplicatePluginJars().isEmpty());
        assertFalse(clean.hasWarnings(), clean::summaryText);
    }

    @Test
    void formatsActionableRemediationForUnsupportedClassVersionBundleConflictAndBindError() {
        String javaErr = StartupEnvironmentDiagnostics.formatStartupFailure(
                new UnsupportedClassVersionError("class file version 61.0"));
        assertTrue(javaErr.contains("Java 17+ required"));
        assertTrue(javaErr.contains("PROTEGE_JAVA_HOME"));

        String bundleErr = StartupEnvironmentDiagnostics.formatStartupFailure(
                new BundleException("Singleton bundle conflict"));
        assertTrue(bundleErr.contains("OSGi bundle conflict"));
        assertTrue(bundleErr.contains("io.github.hakjuoh.protege-mcp"));

        String bindErr = StartupEnvironmentDiagnostics.formatStartupFailure(
                new BindException("Address already in use"));
        assertTrue(bindErr.contains("Settings"));
    }

    @Test
    void controllerStoresDefensiveImmutableCopyOfStartupWarnings() throws Exception {
        var om = org.semanticweb.owlapi.apibinding.OWLManager.createOWLOntologyManager();
        var ont = om.createOntology(org.semanticweb.owlapi.model.IRI.create("https://example.org/diag"));
        var mm = (org.protege.editor.owl.model.OWLModelManager) java.lang.reflect.Proxy.newProxyInstance(
                org.protege.editor.owl.model.OWLModelManager.class.getClassLoader(),
                new Class<?>[] { org.protege.editor.owl.model.OWLModelManager.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "getActiveOntology" -> ont;
                    case "getOntologies" -> java.util.Set.of(ont);
                    case "getDirtyOntologies" -> java.util.Set.of();
                    case "getOWLDataFactory" -> om.getOWLDataFactory();
                    case "getOWLOntologyManager" -> om;
                    default -> null;
                });
        var controller = new io.github.hakjuoh.protege_mcp.server.McpServerController(
                io.github.hakjuoh.protege_mcp.server.HeadlessAccess.over(mm));
        assertTrue(controller.getStartupWarnings().isEmpty());

        java.util.List<String> mutable = new java.util.ArrayList<>(List.of("warn-1"));
        controller.recordStartupWarnings(mutable);
        mutable.add("warn-2");
        assertEquals(List.of("warn-1"), controller.getStartupWarnings());

        controller.recordStartupWarnings(null);
        assertTrue(controller.getStartupWarnings().isEmpty());
    }
}
