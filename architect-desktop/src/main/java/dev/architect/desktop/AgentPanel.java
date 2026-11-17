package dev.architect.desktop;

import dev.architect.commands.CommandException;
import dev.architect.mcp.*;
import java.awt.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.table.AbstractTableModel;

/**
 * The Agents view: enables the local MCP endpoint, authorizes clients with a mode, changes or
 * revokes their access, shows connection instructions and the agents' activity, and undoes an
 * agent's change.
 */
public final class AgentPanel extends JPanel {
  private static final DateTimeFormatter TIME =
      DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());

  private final AgentAccess access;
  private final ProfileModelWorkspace workspace;
  private final Dialogs dialogs;
  private final Consumer<String> status;
  private final JLabel state = new JLabel();
  private final JButton toggle = new JButton();
  private final JButton add = new JButton("Add client…");
  private final JButton readOnly = new JButton("Read-only");
  private final JButton readWrite = new JButton("Read/write");
  private final JButton revoke = new JButton("Revoke");
  private final JButton undo = new JButton("Undo agent change");
  private final ClientTable clientModel = new ClientTable();
  private final ActivityTable activityModel = new ActivityTable();
  private final JTable clients = new JTable(clientModel);
  private final JTable activity = new JTable(activityModel);

  AgentPanel(
      AgentAccess access,
      ProfileModelWorkspace workspace,
      Dialogs dialogs,
      Consumer<String> status) {
    super(new BorderLayout(0, 4));
    this.access = access;
    this.workspace = workspace;
    this.dialogs = dialogs;
    this.status = status;
    setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));

    var top = new JPanel(new BorderLayout(8, 0));
    state.getAccessibleContext().setAccessibleName("Agent access status");
    top.add(state, BorderLayout.CENTER);
    var topButtons = new JPanel(new FlowLayout(FlowLayout.TRAILING, 4, 0));
    toggle.setMnemonic('G');
    add.setMnemonic('A');
    topButtons.add(toggle);
    topButtons.add(add);
    top.add(topButtons, BorderLayout.EAST);
    add(top, BorderLayout.NORTH);

    clients.getAccessibleContext().setAccessibleName("Agent clients");
    clients.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
    clients.setFillsViewportHeight(true);
    activity.getAccessibleContext().setAccessibleName("Agent activity");
    activity.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
    activity.setFillsViewportHeight(true);

    var clientPane = new JPanel(new BorderLayout(0, 2));
    clientPane.add(new JScrollPane(clients), BorderLayout.CENTER);
    var clientButtons = new JPanel(new FlowLayout(FlowLayout.LEADING, 4, 0));
    readOnly.setMnemonic('O');
    readWrite.setMnemonic('W');
    revoke.setMnemonic('K');
    clientButtons.add(readOnly);
    clientButtons.add(readWrite);
    clientButtons.add(revoke);
    clientPane.add(clientButtons, BorderLayout.SOUTH);

    var activityPane = new JPanel(new BorderLayout(0, 2));
    activityPane.add(new JScrollPane(activity), BorderLayout.CENTER);
    var activityButtons = new JPanel(new FlowLayout(FlowLayout.LEADING, 4, 0));
    undo.setMnemonic('N');
    activityButtons.add(undo);
    activityPane.add(activityButtons, BorderLayout.SOUTH);

    var split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, clientPane, activityPane);
    split.setResizeWeight(0.4);
    add(split, BorderLayout.CENTER);

    toggle.addActionListener(e -> toggle());
    add.addActionListener(e -> addClient());
    readOnly.addActionListener(e -> setSelectedMode(AccessMode.READ_ONLY));
    readWrite.addActionListener(e -> setSelectedMode(AccessMode.READ_WRITE));
    revoke.addActionListener(e -> revokeSelected());
    undo.addActionListener(e -> undoSelected());
    clients.getSelectionModel().addListSelectionListener(e -> refresh());
    activity.getSelectionModel().addListSelectionListener(e -> refresh());
    access.addListener(
        new AgentAccess.Listener() {
          @Override
          public void accessChanged() {
            clientModel.reload();
            activityModel.reload();
            refresh();
          }

          @Override
          public void activity(ActivityLog.Entry entry) {
            activityModel.reload();
            refresh();
          }
        });
    workspace.addListener(
        new ProfileModelWorkspace.Listener() {
          @Override
          public void workspaceChanged() {
            refresh();
          }

          @Override
          public void modelChanged(dev.architect.commands.generic.Event event) {
            refresh();
          }
        });
    refresh();
  }

  JTable clientsTable() {
    return clients;
  }

  JTable activityTable() {
    return activity;
  }

  String stateText() {
    return state.getText();
  }

  /** Enables or disables agent access for the open model. */
  void toggle() {
    if (access.isEnabled()) {
      if (!access.clients().isEmpty()
          && !dialogs.confirm(
              "Disable agent access",
              "Disconnect every agent? Their credentials stop working; edits they already made"
                  + " stay in the model and its undo history.")) return;
      access.disable();
      status.accept("Agent access disabled");
      return;
    }
    if (!access.canEnable()) return;
    try {
      access.enable();
      status.accept("Agent access enabled at " + access.endpoint().orElseThrow().url());
    } catch (Exception e) {
      dialogs.error("Agent access", "Could not start the local endpoint: " + e.getMessage());
    }
  }

  /** Authorizes a new client and shows its credential and setup instructions once. */
  void addClient() {
    if (!access.isEnabled()) return;
    var name = dialogs.askText("Add agent client", "Name of the agent or tool:", "Agent");
    if (name == null || name.isBlank()) return;
    var mode =
        dialogs.choose(
            "Add agent client",
            "What may '"
                + name.strip()
                + "' do? Read-only agents can inspect, validate and preview. Read/write agents can"
                + " also edit the open model, undo their own changes and save; their edits appear"
                + " in the undo history.",
            List.of("Read-only", "Read/write", "Cancel"));
    if (mode < 0 || mode > 1) return;
    try {
      var issued = access.addClient(name, mode == 0 ? AccessMode.READ_ONLY : AccessMode.READ_WRITE);
      dialogs.showText(
          "Connect " + issued.client().name(),
          "Configure the agent with this endpoint and credential. The credential is shown only"
              + " now.",
          AgentAccess.instructions(access.endpoint().orElseThrow(), issued));
      status.accept("Agent client '" + issued.client().name() + "' added");
    } catch (RuntimeException e) {
      dialogs.error("Add agent client", e.getMessage());
    }
  }

  private Optional<AgentClient> selectedClient() {
    var row = clients.getSelectedRow();
    if (row < 0) return Optional.empty();
    return Optional.of(clientModel.rows.get(clients.convertRowIndexToModel(row)));
  }

  private Optional<ActivityLog.Entry> selectedActivity() {
    var row = activity.getSelectedRow();
    if (row < 0) return Optional.empty();
    return Optional.of(activityModel.rows.get(activity.convertRowIndexToModel(row)));
  }

  void setSelectedMode(AccessMode mode) {
    selectedClient()
        .filter(c -> !c.isRevoked() && c.mode() != mode)
        .ifPresent(
            c -> {
              access.setMode(c.id(), mode);
              status.accept("'" + c.name() + "' now has " + mode.id() + " access");
            });
  }

  void revokeSelected() {
    selectedClient()
        .filter(c -> !c.isRevoked())
        .ifPresent(
            c -> {
              if (!dialogs.confirm(
                  "Revoke agent access",
                  "Revoke access for '"
                      + c.name()
                      + "'? Its credential stops working at once and pending edits are refused."))
                return;
              access.revoke(c.id());
              status.accept("Access for '" + c.name() + "' revoked");
            });
  }

  void undoSelected() {
    selectedActivity()
        .filter(e -> e.transactionId() != null)
        .ifPresent(
            e -> {
              try {
                access.undo(e);
                status.accept("Undid the agent change");
              } catch (CommandException | IllegalStateException ex) {
                dialogs.error("Undo agent change", ex.getMessage());
              }
            });
  }

  private void refresh() {
    var enabled = access.isEnabled();
    var open = workspace.isOpen();
    toggle.setText(enabled ? "Disable agent access" : "Enable agent access");
    toggle.setEnabled(enabled || access.canEnable());
    add.setEnabled(enabled);
    if (enabled) {
      var endpoint = access.endpoint().orElseThrow();
      var connected =
          access.clients().stream().filter(c -> endpoint.sessionCount(c.id()) > 0).count();
      state.setText(
          "Agent access on: "
              + endpoint.url()
              + " — "
              + access.clients().stream().filter(c -> !c.isRevoked()).count()
              + " client(s), "
              + connected
              + " connected");
    } else
      state.setText(
          workspace.project() != null
              ? "Agent access off. Enable it to let MCP agents open, analyze or edit the"
                  + " project's models."
              : open
                  ? "Agent access off. Enable it to let MCP agents analyze or edit this open model."
                  : "Open a model or a project to enable agent access.");
    var client = selectedClient();
    readOnly.setEnabled(
        client.filter(c -> !c.isRevoked() && c.mode() != AccessMode.READ_ONLY).isPresent());
    readWrite.setEnabled(
        client.filter(c -> !c.isRevoked() && c.mode() != AccessMode.READ_WRITE).isPresent());
    revoke.setEnabled(client.filter(c -> !c.isRevoked()).isPresent());
    undo.setEnabled(
        open
            && workspace.session().status() == dev.architect.commands.generic.Session.Status.OPEN
            && selectedActivity().filter(e -> e.transactionId() != null).isPresent());
    // Session counts and last-request times change without a structural change.
    if (!clientModel.rows.isEmpty())
      clientModel.fireTableRowsUpdated(0, clientModel.rows.size() - 1);
  }

  private final class ClientTable extends AbstractTableModel {
    private List<AgentClient> rows = List.of();

    /** Reloads the rows, keeping the selected client selected. */
    void reload() {
      var selected = selectedClient().map(AgentClient::id).orElse(null);
      rows = access.clients();
      fireTableDataChanged();
      for (int i = 0; i < rows.size(); i++)
        if (rows.get(i).id().equals(selected)) {
          var view = clients.convertRowIndexToView(i);
          clients.setRowSelectionInterval(view, view);
        }
    }

    @Override
    public int getRowCount() {
      return rows.size();
    }

    @Override
    public int getColumnCount() {
      return 4;
    }

    @Override
    public String getColumnName(int column) {
      return List.of("Client", "Access", "Sessions", "Last request").get(column);
    }

    @Override
    public Object getValueAt(int row, int column) {
      var c = rows.get(row);
      return switch (column) {
        case 0 -> c.name();
        case 1 -> c.isRevoked() ? "revoked" : c.mode().id();
        case 2 -> access.endpoint().map(e -> e.sessionCount(c.id())).orElse(0);
        default -> c.lastSeen() == null ? "never" : TIME.format(c.lastSeen());
      };
    }
  }

  private final class ActivityTable extends AbstractTableModel {
    private List<ActivityLog.Entry> rows = List.of();

    /** Reloads the rows (newest first), keeping the selected entry selected. */
    void reload() {
      var selected = selectedActivity().orElse(null);
      rows = access.activity().reversed();
      fireTableDataChanged();
      for (int i = 0; i < rows.size(); i++)
        if (rows.get(i) == selected) {
          var view = activity.convertRowIndexToView(i);
          activity.setRowSelectionInterval(view, view);
        }
    }

    @Override
    public int getRowCount() {
      return rows.size();
    }

    @Override
    public int getColumnCount() {
      return 6;
    }

    @Override
    public String getColumnName(int column) {
      return List.of("Time", "Client", "Tool", "Outcome", "Detail", "Revision").get(column);
    }

    @Override
    public Object getValueAt(int row, int column) {
      var e = rows.get(row);
      return switch (column) {
        case 0 -> TIME.format(e.time());
        case 1 -> e.clientName();
        case 2 -> e.tool();
        case 3 -> e.outcome();
        case 4 ->
            e.detail()
                + (e.changedIds().isEmpty() ? "" : " (" + e.changedIds().size() + " records)");
        default -> e.revision() < 0 ? "" : Long.toString(e.revision());
      };
    }
  }
}
