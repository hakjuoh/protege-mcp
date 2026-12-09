package io.github.hakjuoh.protege_mcp;

import org.protege.editor.core.editorkit.EditorKit;
import org.protege.editor.core.editorkit.plugin.EditorKitHook;
import org.protege.editor.owl.OWLEditorKit;
import io.github.hakjuoh.protege_mcp.broker.BrokerLink;
import io.github.hakjuoh.protege_mcp.broker.McpBoot;
import io.github.hakjuoh.protege_mcp.config.McpConfig;
import io.github.hakjuoh.protege_mcp.config.StartupEnvironmentDiagnostics;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.McpServerRegistry;
import io.github.hakjuoh.protege_mcp.server.OntologyAccess;
import io.github.hakjuoh.protege_mcp.ui.SwingOAuthConsentApprover;
import io.github.hakjuoh.protege_mcp.ui.SwingWriteConfirmer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * EditorKit-scoped lifecycle owner for the embedded MCP server.
 *
 * <p>{@code initialise()} / {@code dispose()} may run on the EDT <em>or</em> on the OSGi framework
 * thread depending on Protégé's boot path, and the workspace is not yet initialised when this runs,
 * so we touch no UI here and start the HTTP server on a background thread. {@code dispose()} stops
 * the server off-EDT with a bounded join so closing a window is never blocked by a stuck server.
 */
public class McpServerHook extends EditorKitHook {

    private static final Logger log = LoggerFactory.getLogger(McpServerHook.class);

    private McpServerController controller;

    @Override
    public void initialise() throws Exception {
        OWLEditorKit editorKit = (OWLEditorKit) getEditorKit();
        OntologyAccess access = new OntologyAccess(editorKit);
        // Inject the Swing write-confirmation dialog from here (the composition root) so the tools and
        // server layers stay free of Swing/AWT.
        SwingOAuthConsentApprover swingConsentApprover =
                new SwingOAuthConsentApprover(editorKit::getWorkspace);
        controller = new McpServerController(access,
                new SwingWriteConfirmer(editorKit::getWorkspace),
                req -> !McpConfig.load().isRequireOAuthDialog() || swingConsentApprover.approve(req));
        McpServerRegistry.register(editorKit, controller);

        StartupEnvironmentDiagnostics.Report diagnostics =
                StartupEnvironmentDiagnostics.inspect(McpServerHook.class);
        controller.recordStartupWarnings(diagnostics.warnings());
        if (diagnostics.hasWarnings()) {
            for (String warning : diagnostics.warnings()) {
                log.warn("protege-mcp: startup diagnostic: {}", warning);
            }
        }

        if (McpConfig.load().isAutoStart()) {
            final McpServerController toStart = controller;
            Thread starter = new Thread(() -> {
                try {
                    // Broker-first: attach this window as a backend of the shared cross-process
                    // broker; otherwise defer to a window that already owns the single process-wide
                    // port instead of fighting over the bind (promoteSuccessor() hands the port to
                    // us if it later frees).
                    McpBoot.autoStart(toStart);
                } catch (Exception e) {
                    // non-fatal: a bind failure must not abort EditorKit creation; surface in the view
                    toStart.recordStartupFailure(e);
                    log.error("protege-mcp: MCP server failed to auto-start: {}",
                            StartupEnvironmentDiagnostics.formatStartupFailure(e), e);
                }
            }, "protege-mcp-start");
            starter.setDaemon(true);
            starter.start();
        }
    }

    @Override
    public void dispose() throws Exception {
        EditorKit editorKit = getEditorKit();
        if (editorKit != null) {
            McpServerRegistry.unregister(editorKit);
        }
        final McpServerController toStop = controller;
        controller = null;
        if (toStop != null) {
            Thread stopper = new Thread(() -> {
                boolean wasRunning = toStop.isRunning();
                boolean wasBrokerManaged = toStop.isBrokerManaged();
                BrokerLink.get().detach(toStop);
                toStop.stop();
                if (wasRunning && !wasBrokerManaged) {
                    // This window ran a server (on the configured port, or on an ephemeral fallback).
                    // Hand the configured port to another open window so swapping EditorKits (e.g.
                    // opening a different ontology) doesn't take the server down; promoteSuccessor is
                    // a no-op if a survivor already holds it. Promote on its own daemon thread so
                    // window-close latency stays bounded by stop() and isn't coupled to the
                    // successor's Jetty boot.
                    Thread promoter = new Thread(McpServerRegistry::promoteSuccessor, "protege-mcp-promote");
                    promoter.setDaemon(true);
                    promoter.start();
                }
            }, "protege-mcp-stop");
            stopper.setDaemon(true);
            stopper.start();
            try {
                stopper.join(3_000L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
