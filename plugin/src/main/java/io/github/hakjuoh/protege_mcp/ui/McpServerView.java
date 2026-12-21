package io.github.hakjuoh.protege_mcp.ui;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.util.Objects;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

import org.protege.editor.owl.ui.view.AbstractOWLViewComponent;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.McpServerRegistry;

/**
 * Status view for the MCP server in this window: shows whether it is running, the bound URL/port,
 * the active auth mode, the static bearer token, and the read-only state; offers start/stop, token
 * regeneration, and one-click copy of the connection URL and a ready-to-paste {@code claude mcp add}
 * command.
 */
public class McpServerView extends AbstractOWLViewComponent {

    private static final long serialVersionUID = 1L;

    private JPanel formPanel;
    private JLabel statusLabel;
    private JLabel connectionLabel;
    private JLabel startupWarningLabel;
    private JTextField urlField;
    private JLabel authLabel;
    private JTextField tokenField;
    private JCheckBox showToken;
    private JLabel readOnlyLabel;
    private JButton startButton;
    private JButton stopButton;
    private javax.swing.JComboBox<String> connectPresetCombo;

    private Timer refreshTimer;

    @Override
    protected void initialiseOWLView() throws Exception {
        setLayout(new BorderLayout(8, 8));

        formPanel = new JPanel(new GridLayout(0, 1, 4, 4));
        formPanel.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

        statusLabel = new JLabel();
        connectionLabel = new JLabel();
        startupWarningLabel = new JLabel();
        startupWarningLabel.setForeground(new java.awt.Color(180, 95, 0));
        startupWarningLabel.setVisible(false);
        authLabel = new JLabel();
        readOnlyLabel = new JLabel();

        urlField = new JTextField();
        urlField.setEditable(false);

        tokenField = new JTextField();
        tokenField.setEditable(false);
        showToken = new JCheckBox("Show token", false);
        showToken.addActionListener(e -> refresh());

        formPanel.add(statusLabel);
        formPanel.add(connectionLabel);
        formPanel.add(labelled("Endpoint URL:", urlField));
        formPanel.add(authLabel);
        formPanel.add(labelled("Bearer token:", tokenField));
        formPanel.add(showToken);
        formPanel.add(readOnlyLabel);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        startButton = new JButton("Start");
        stopButton = new JButton("Stop");
        JButton regenerate = new JButton("Regenerate token");
        JButton copyUrl = new JButton("Copy URL");
        JButton copyCmd = new JButton("Copy connect command");
        startButton.addActionListener(e -> startStop(true));
        stopButton.addActionListener(e -> startStop(false));
        regenerate.addActionListener(e -> {
            McpServerController c = controller();
            if (c != null) {
                c.regenerateToken();
                // The broker validates the static token from the last heartbeat's snapshot — push
                // one now so the regenerated token applies there immediately too.
                io.github.hakjuoh.protege_mcp.broker.BrokerLink.get().pokeHeartbeat();
                refresh();
            }
        });
        connectPresetCombo = new javax.swing.JComboBox<>(new String[] {
                io.github.hakjuoh.protege_mcp.core.auth.ToolProfile.FULL.id(),
                io.github.hakjuoh.protege_mcp.core.auth.ToolProfile.AUTHORING.id(),
                io.github.hakjuoh.protege_mcp.core.auth.ToolProfile.QC_ONLY.id(),
                io.github.hakjuoh.protege_mcp.core.auth.ToolProfile.READ_ONLY.id()
        });
        connectPresetCombo.setEditable(false);
        connectPresetCombo.setSelectedItem(
                io.github.hakjuoh.protege_mcp.config.McpConfig.load().getToolProfile().id());
        connectPresetCombo.setToolTipText(
                "Preset appended to copied URL / connect command (?tool_profile=<preset> for non-full)");
        copyUrl.addActionListener(e -> copy(ServerViewText.endpointUrlWithProfile(
                urlField.getText(), selectedConnectPreset())));
        copyCmd.addActionListener(e -> copy(connectCommand()));
        buttons.add(startButton);
        buttons.add(stopButton);
        buttons.add(regenerate);
        buttons.add(new JLabel("Preset:"));
        buttons.add(connectPresetCombo);
        buttons.add(copyUrl);
        buttons.add(copyCmd);

        JPanel top = new JPanel(new BorderLayout(8, 8));
        top.add(formPanel, BorderLayout.NORTH);
        top.add(buttons, BorderLayout.SOUTH);
        add(top, BorderLayout.NORTH);

        refreshTimer = new Timer(1500, e -> refresh());
        refreshTimer.start();
        refresh();
    }

    @Override
    protected void disposeOWLView() {
        if (refreshTimer != null) {
            refreshTimer.stop();
            refreshTimer = null;
        }
    }

    private McpServerController controller() {
        return McpServerRegistry.get(getOWLEditorKit());
    }

    private void refresh() {
        McpServerController c = controller();
        if (c == null) {
            setTextIfChanged(statusLabel, "MCP server: not available in this window.");
            setToolTipIfChanged(statusLabel, null);
            setTextIfChanged(connectionLabel, " ");
            setToolTipIfChanged(connectionLabel, null);
            setTextIfChanged(urlField, "");
            setTextIfChanged(authLabel, "");
            setTextIfChanged(tokenField, "");
            setTextIfChanged(readOnlyLabel, "");
            startButton.setEnabled(false);
            stopButton.setEnabled(false);
            return;
        }
        boolean running = c.isRunning();
        String brokerUrl = io.github.hakjuoh.protege_mcp.broker.BrokerLink.get().brokerMcpUrl();
        boolean brokerDown = ServerViewText.brokerDown(running, c.isBrokerManaged(), brokerUrl);
        String status = ServerViewText.statusLine(running, c.getLastError());
        setTextIfChanged(statusLabel, status);
        setToolTipIfChanged(statusLabel, status);
        String connection = ServerViewText.connectionLine(running, c.isBrokerManaged(), brokerUrl,
                io.github.hakjuoh.protege_mcp.config.McpConfig.load().isSharedBroker(),
                c.getEndpointUrl(), c.isPortFallback(), c.getConfiguredPort());
        setTextIfChanged(connectionLabel, connection.isEmpty() ? " " : connection);
        setToolTipIfChanged(connectionLabel, connection.isEmpty() ? null : connection);
        java.util.List<String> warnings = new java.util.ArrayList<>(c.getStartupWarnings());
        String brokerMismatch = c.isBrokerManaged()
                ? io.github.hakjuoh.protege_mcp.broker.BrokerLink.get().configMismatchWarning()
                : null;
        if (brokerMismatch != null && !brokerMismatch.isEmpty()) {
            warnings.add(brokerMismatch);
        }
        String warning = ServerViewText.startupWarningLine(warnings);
        setTextIfChanged(startupWarningLabel, warning);
        setToolTipIfChanged(startupWarningLabel, warning.isEmpty() ? null : warning);
        boolean showWarning = !warning.isEmpty();
        boolean attached = startupWarningLabel.getParent() == formPanel;
        if (showWarning && !attached) {
            formPanel.add(startupWarningLabel, 2);
            startupWarningLabel.setVisible(true);
            formPanel.revalidate();
            formPanel.repaint();
        } else if (!showWarning && attached) {
            formPanel.remove(startupWarningLabel);
            startupWarningLabel.setVisible(false);
            formPanel.revalidate();
            formPanel.repaint();
        }
        setTextIfChanged(urlField, running ? clientFacingUrl(c, brokerUrl) : "");
        boolean requireToken = c.isBearerTokenEffectivelyRequired();
        setTextIfChanged(authLabel, requireToken
                ? "Auth: Bearer token required (Authorization: Bearer <token>)."
                : "Auth: None required on loopback (single-user desktop; Host/Origin protected).");
        String token = c.getToken();
        setTextIfChanged(tokenField, showToken.isSelected() ? token : mask(token));
        setTextIfChanged(readOnlyLabel, "Mode: " + (c.isReadOnly() ? "READ-ONLY" : "writable")
                + (c.isConfirmWrites() ? ", writes require confirmation" : ""));
        startButton.setEnabled(!running || brokerDown);
        setToolTipIfChanged(startButton, brokerDown ? "Relaunch the shared broker" : null);
        stopButton.setEnabled(running && !brokerDown);
    }

    static boolean setTextIfChanged(javax.swing.text.JTextComponent field, String value) {
        String next = value == null ? "" : value;
        if (Objects.equals(field.getText(), next)) {
            return false;
        }
        field.setText(next);
        return true;
    }

    static boolean setTextIfChanged(JLabel label, String value) {
        String next = value == null ? "" : value;
        if (Objects.equals(label.getText(), next)) {
            return false;
        }
        label.setText(next);
        return true;
    }

    static void setToolTipIfChanged(JComponent component, String tooltip) {
        if (!Objects.equals(component.getToolTipText(), tooltip)) {
            component.setToolTipText(tooltip);
        }
    }

    private void startStop(boolean start) {
        McpServerController c = controller();
        if (c == null) {
            return;
        }
        startButton.setEnabled(false);
        stopButton.setEnabled(false);
        Thread worker = new Thread(() -> {
            try {
                if (start) {
                    c.setUserStopped(false);
                    if (c.isRunning() && c.isBrokerManaged()) {
                        io.github.hakjuoh.protege_mcp.broker.BrokerLink.get().reconnectNow();
                    } else {
                        io.github.hakjuoh.protege_mcp.broker.McpBoot.ensureStarted(c);
                    }
                } else {
                    c.setUserStopped(true);
                    io.github.hakjuoh.protege_mcp.broker.BrokerLink.get().detach(c);
                    c.stop();
                }
            } catch (Exception ex) {
                // surfaced via getLastError() in refresh()
            } finally {
                SwingUtilities.invokeLater(this::refresh);
            }
        }, "protege-mcp-view-" + (start ? "start" : "stop"));
        worker.setDaemon(true);
        worker.start();
    }

    private String connectCommand() {
        McpServerController c = controller();
        if (c == null || !c.isRunning()) {
            return "";
        }
        boolean requireToken = c.isBearerTokenEffectivelyRequired();
        return ServerViewText.connectCommand(
                clientFacingUrl(c, io.github.hakjuoh.protege_mcp.broker.BrokerLink.get().brokerMcpUrl()),
                selectedConnectPreset(),
                requireToken,
                requireToken ? c.getToken() : null);
    }

    private io.github.hakjuoh.protege_mcp.core.auth.ToolProfile selectedConnectPreset() {
        Object selected = connectPresetCombo == null ? null : connectPresetCombo.getSelectedItem();
        return selected == null
                ? io.github.hakjuoh.protege_mcp.core.auth.ToolProfile.FULL
                : io.github.hakjuoh.protege_mcp.core.auth.ToolProfile.fromConfig(selected.toString());
    }

    /** What external clients should connect to: the shared broker when attached, else this window. */
    private String clientFacingUrl(McpServerController c, String brokerUrl) {
        if (c.isBrokerManaged() && brokerUrl != null) {
            return brokerUrl;
        }
        return c.getEndpointUrl();
    }

    private static JPanel labelled(String label, JTextField field) {
        JPanel p = new JPanel(new BorderLayout(6, 0));
        p.add(new JLabel(label), BorderLayout.WEST);
        p.add(field, BorderLayout.CENTER);
        return p;
    }

    private static String mask(String token) {
        return ServerViewText.mask(token);
    }

    private static void copy(String text) {
        if (text != null && !text.isEmpty()) {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
        }
    }
}
