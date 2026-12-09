package io.github.hakjuoh.protege_mcp.ui;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.table.DefaultTableModel;

import org.protege.editor.owl.ui.view.AbstractOWLViewComponent;
import io.github.hakjuoh.protege_mcp.oauth.OAuthStore;
import io.github.hakjuoh.protege_mcp.server.McpServerController;
import io.github.hakjuoh.protege_mcp.server.McpServerRegistry;

/**
 * Status view for the MCP server in this window: shows whether it is running, the bound URL/port,
 * the bearer token, and the read-only state; offers start/stop, token regeneration, and one-click
 * copy of the connection URL and a ready-to-paste {@code claude mcp add} command.
 *
 * <p>It also lists the OAuth clients currently registered with the running server — when each was
 * registered and last seen, and how many active tokens it holds — and lets the user revoke a
 * selected client (dropping all of its tokens immediately). Dead entries disappear on their own:
 * the store supersedes a reconnected client's old registration and sweeps abandoned or long-idle
 * ones (see {@link OAuthStore#sweepInactiveClients()}), so revoking by hand is for kicking out a
 * live client, not list hygiene.
 */
public class McpServerView extends AbstractOWLViewComponent {

    private static final long serialVersionUID = 1L;

    private static final String[] CLIENT_COLUMNS =
            {"Client", "Client ID", "Capabilities", "Registered", "Last seen", "Active tokens", "Expires"};
    private static final int COL_CLIENT_ID = 1;

    private JPanel formPanel;
    private JLabel statusLabel;
    private JLabel connectionLabel;
    private JLabel startupWarningLabel;
    private JTextField urlField;
    private JTextField tokenField;
    private JCheckBox showToken;
    private JLabel readOnlyLabel;
    private JButton startButton;
    private JButton stopButton;
    private javax.swing.JComboBox<String> connectPresetCombo;

    private JLabel clientsLabel;
    private DefaultTableModel clientsModel;
    private JTable clientsTable;
    private JButton revokeButton;
    private JLabel staticUseLabel;
    /** EDT-confined: identifies the management authority that produced the currently shown rows. */
    private boolean clientsFromBroker;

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
        formPanel.add(new JLabel("Auth: OAuth (a browser opens to authorize on first connect)."));
        formPanel.add(labelled("Token (manual fallback):", tokenField));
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

        add(buildClientsPanel(), BorderLayout.CENTER);

        refreshTimer = new Timer(1500, e -> refresh());
        refreshTimer.start();
        refresh();
    }

    private JPanel buildClientsPanel() {
        clientsLabel = new JLabel("Connected clients:");

        clientsModel = new DefaultTableModel(CLIENT_COLUMNS, 0) {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        clientsTable = new JTable(clientsModel);
        clientsTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        clientsTable.getSelectionModel().addListSelectionListener(e -> updateRevokeEnabled());

        revokeButton = new JButton("Revoke selected client");
        revokeButton.setEnabled(false);
        revokeButton.addActionListener(e -> revokeSelected());

        staticUseLabel = new JLabel();

        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        bar.add(revokeButton);
        bar.add(staticUseLabel);

        JPanel panel = new JPanel(new BorderLayout(4, 4));
        panel.setBorder(BorderFactory.createEmptyBorder(0, 8, 8, 8));
        panel.add(clientsLabel, BorderLayout.NORTH);
        panel.add(new JScrollPane(clientsTable), BorderLayout.CENTER);
        panel.add(bar, BorderLayout.SOUTH);
        return panel;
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
            setTextIfChanged(tokenField, "");
            setTextIfChanged(readOnlyLabel, "");
            startButton.setEnabled(false);
            stopButton.setEnabled(false);
            if (clientsModel.getRowCount() > 0) {
                clientsModel.setRowCount(0);
            }
            clientsFromBroker = false;
            setTextIfChanged(clientsLabel, "Connected clients:");
            setTextIfChanged(staticUseLabel, "");
            updateRevokeEnabled();
            return;
        }
        boolean running = c.isRunning();
        String brokerUrl = io.github.hakjuoh.protege_mcp.broker.BrokerLink.get().brokerMcpUrl();
        boolean brokerDown = ServerViewText.brokerDown(running, c.isBrokerManaged(), brokerUrl);
        // Two lines instead of one crammed label (which truncated away the broker state): run state
        // first, connection mode second — each with a tooltip carrying its full text, so nothing is
        // lost when the view is narrow.
        String status = ServerViewText.statusLine(running, c.getLastError());
        setTextIfChanged(statusLabel, status);
        setToolTipIfChanged(statusLabel, status);
        String connection = ServerViewText.connectionLine(running, c.isBrokerManaged(), brokerUrl,
                io.github.hakjuoh.protege_mcp.config.McpConfig.load().isSharedBroker(),
                c.getEndpointUrl(), c.isPortFallback(), c.getConfiguredPort());
        setTextIfChanged(connectionLabel, connection.isEmpty() ? " " : connection);
        setToolTipIfChanged(connectionLabel, connection.isEmpty() ? null : connection);
        String warning = ServerViewText.startupWarningLine(c.getStartupWarnings());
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
        // Reuse the frame's brokerUrl snapshot: a second read could see the heartbeat flip the
        // broker state mid-refresh and render a URL contradicting the status line above it.
        setTextIfChanged(urlField, running ? clientFacingUrl(c, brokerUrl) : "");
        String token = c.getToken();
        setTextIfChanged(tokenField, showToken.isSelected() ? token : mask(token));
        setTextIfChanged(readOnlyLabel, "Mode: " + (c.isReadOnly() ? "READ-ONLY" : "writable")
                + (c.isConfirmWrites() ? ", writes require confirmation" : ""));
        // While the shared broker is down, this window's server keeps serving directly, but the
        // client-facing endpoint is gone — so the actionable button is Start (relaunch the broker),
        // not Stop.
        startButton.setEnabled(!running || brokerDown);
        setToolTipIfChanged(startButton, brokerDown ? "Relaunch the shared broker" : null);
        stopButton.setEnabled(running && !brokerDown);

        if (running && c.isBrokerManaged() && !brokerDown) {
            updateBrokerClientsTable();
            setTextIfChanged(staticUseLabel, "");
        } else {
            // Includes the broker-down shape: the view advertises this window's direct URL then,
            // so a client that connects (and OAuth-registers) during the outage lands in THIS
            // window's in-memory store — it must be visible and revocable here, not hidden behind
            // a "managed by the shared broker" claim about a dead process.
            updateClientsTable(c);
        }
    }

    private void updateClientsTable(McpServerController c) {
        clientsFromBroker = false;
        List<OAuthStore.ClientInfo> clients = c.listClients();
        setTextIfChanged(clientsLabel, "Connected clients (" + clients.size() + "):");
        setToolTipIfChanged(clientsLabel, null);

        List<Object[]> rows = new ArrayList<>(clients.size());
        for (OAuthStore.ClientInfo ci : clients) {
            rows.add(clientRow(ci.clientName, ci.clientId, ci.capabilities,
                    ci.registeredAt, ci.lastSeenAt, ci.activeAccessTokens, ci.latestAccessExpiry));
        }
        syncClientRows(clientsModel, clientsTable, COL_CLIENT_ID, rows);

        long staticSeen = c.getStaticTokenLastSeen();
        setTextIfChanged(staticUseLabel, "Static fallback token last used: "
                + (staticSeen == 0 ? "never" : fmtDateTime(staticSeen)));
        updateRevokeEnabled();
    }

    private void updateBrokerClientsTable() {
        clientsFromBroker = true;
        io.github.hakjuoh.protege_mcp.broker.BrokerLink link =
                io.github.hakjuoh.protege_mcp.broker.BrokerLink.get();
        List<io.github.hakjuoh.protege_mcp.broker.BrokerClient.ClientInfo> clients =
                link.brokerClients();
        int pending = link.pendingBrokerRevocations();
        setTextIfChanged(clientsLabel, link.isBrokerClientManagementAvailable()
                ? "Connected clients via shared broker (" + clients.size() + ")"
                        + (pending == 0 ? ":" : "; " + pending + " revocation(s) need retry:")
                : "Connected clients: shared-broker management is temporarily unavailable");
        setToolTipIfChanged(clientsLabel, "OAuth client state is managed by the shared broker.");

        List<Object[]> rows = new ArrayList<>(clients.size());
        for (io.github.hakjuoh.protege_mcp.broker.BrokerClient.ClientInfo ci : clients) {
            rows.add(clientRow(ci.clientName, ci.clientId, ci.capabilities,
                    ci.registeredAt, ci.lastSeenAt, ci.activeAccessTokens, ci.latestAccessExpiry));
        }
        syncClientRows(clientsModel, clientsTable, COL_CLIENT_ID, rows);
        updateRevokeEnabled();
    }

    private static Object[] clientRow(String clientName, String clientId,
            java.util.Collection<String> capabilities, long registeredAt, long lastSeenAt,
            int activeAccessTokens, long latestAccessExpiry) {
        return new Object[] {
                clientName,
                clientId,
                String.join(", ", capabilities.stream().sorted().toList()),
                fmtDateTime(registeredAt),
                lastSeenAt == 0 ? "—" : fmtDateTime(lastSeenAt),
                String.valueOf(activeAccessTokens),
                latestAccessExpiry == 0 ? "—" : fmtDateTime(latestAccessExpiry),
        };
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

    static void syncClientRows(DefaultTableModel model, JTable table, int idColumn,
            List<Object[]> rows) {
        if (model.getRowCount() == rows.size()) {
            boolean sameOrder = true;
            for (int r = 0; r < rows.size(); r++) {
                if (!Objects.equals(model.getValueAt(r, idColumn), rows.get(r)[idColumn])) {
                    sameOrder = false;
                    break;
                }
            }
            if (sameOrder) {
                for (int r = 0; r < rows.size(); r++) {
                    Object[] next = rows.get(r);
                    for (int c = 0; c < next.length && c < model.getColumnCount(); c++) {
                        if (!Objects.equals(model.getValueAt(r, c), next[c])) {
                            model.setValueAt(next[c], r, c);
                        }
                    }
                }
                return;
            }
        }
        String selectedId = null;
        int selectedRow = table.getSelectedRow();
        if (selectedRow >= 0 && selectedRow < model.getRowCount()) {
            Object value = model.getValueAt(selectedRow, idColumn);
            selectedId = value == null ? null : value.toString();
        }
        model.setRowCount(0);
        for (Object[] row : rows) {
            model.addRow(row);
        }
        if (selectedId != null) {
            for (int row = 0; row < model.getRowCount(); row++) {
                if (selectedId.equals(model.getValueAt(row, idColumn))) {
                    table.setRowSelectionInterval(row, row);
                    return;
                }
            }
        }
    }

    private void updateRevokeEnabled() {
        McpServerController c = controller();
        revokeButton.setEnabled(c != null && c.isRunning() && clientsTable.getSelectedRow() >= 0);
    }

    private void revokeSelected() {
        McpServerController c = controller();
        if (c == null) {
            return;
        }
        String clientId = selectedClientId();
        if (clientId == null) {
            return;
        }
        int row = clientsTable.getSelectedRow();
        String name = row >= 0 ? String.valueOf(clientsModel.getValueAt(row, 0)) : clientId;
        int choice = JOptionPane.showConfirmDialog(this,
                "Revoke client \"" + name + "\"?\nIts tokens stop working immediately; it must "
                        + "re-authorize through the browser to reconnect.",
                "Revoke MCP client", JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE);
        if (choice == JOptionPane.OK_OPTION) {
            revokeButton.setEnabled(false);
            boolean brokerManaged = clientsFromBroker;
            Thread worker = new Thread(() -> {
                try {
                    boolean revoked;
                    if (brokerManaged) {
                        revoked = io.github.hakjuoh.protege_mcp.broker.BrokerLink.get()
                                .revokeBrokerClient(clientId);
                    } else {
                        revoked = c.revokeClient(clientId);
                    }
                    if (!revoked) {
                        throw new java.io.IOException("the client is no longer registered");
                    }
                } catch (Exception ex) {
                    SwingUtilities.invokeLater(() -> BoundedDialogs.showMessageDialog(this,
                            "Could not revoke the client: " + ex.getMessage(),
                            "Revoke MCP client", JOptionPane.ERROR_MESSAGE));
                } finally {
                    SwingUtilities.invokeLater(this::refresh);
                }
            }, "protege-mcp-revoke-client");
            worker.setDaemon(true);
            worker.start();
        }
    }

    private String selectedClientId() {
        int row = clientsTable.getSelectedRow();
        if (row < 0) {
            return null;
        }
        Object value = clientsModel.getValueAt(row, COL_CLIENT_ID);
        return value == null ? null : value.toString();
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
                    // An explicit Start withdraws the user's Stop before anything else — even if
                    // this start attempt then fails, the auto-starts are allowed to try again.
                    c.setUserStopped(false);
                    if (c.isRunning() && c.isBrokerManaged()) {
                        // Start is only enabled while running when the broker is down: relaunch
                        // it now, bypassing the heartbeat's re-spawn throttle. (If several
                        // instances press Start at once, the first bind wins and the others'
                        // heartbeats reconnect to the winner.)
                        io.github.hakjuoh.protege_mcp.broker.BrokerLink.get().reconnectNow();
                    } else {
                        // Same broker-first policy as auto-start and the chat's lazy start.
                        io.github.hakjuoh.protege_mcp.broker.McpBoot.ensureStarted(c);
                    }
                } else {
                    // Latch BEFORE stopping so a chat turn racing this Stop cannot lazily restart
                    // the server the user is in the middle of taking down.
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
        // OAuth: no header needed — Claude opens a browser to authorize on first connect. The
        // static token below remains a manual fallback for clients without OAuth support.
        return ServerViewText.connectCommand(
                clientFacingUrl(c, io.github.hakjuoh.protege_mcp.broker.BrokerLink.get().brokerMcpUrl()),
                selectedConnectPreset());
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

    private static String fmtDateTime(long millis) {
        return ServerViewText.fmtDateTime(millis);
    }

    private static void copy(String text) {
        if (text != null && !text.isEmpty()) {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
        }
    }
}
