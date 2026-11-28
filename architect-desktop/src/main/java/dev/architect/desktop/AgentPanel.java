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
 * The Agents view: turns the local MCP endpoint on or off, chooses a project's fixed port,
 * authorizes clients with a mode, changes their mode, deactivates, activates or removes them, shows
 * connection instructions and the agents' activity, and undoes an agent's change. A project's
 * clients and port are kept in the user's settings for that project, so they can be managed while
 * access is off. Settings found for the project that the user never confirmed here are reviewed
 * first: accepted, discarded, or left for later.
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
  private final JButton changePort = new JButton("Change port…");
  private final JButton review = new JButton("Review agent settings…");
  private final JButton readOnly = new JButton("Read-only");
  private final JButton readWrite = new JButton("Read/write");
  private final JButton activate = new JButton("Deactivate");
  private final JButton remove = new JButton("Remove");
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
    changePort.setMnemonic('T');
    review.setMnemonic('R');
    topButtons.add(review);
    topButtons.add(toggle);
    topButtons.add(add);
    topButtons.add(changePort);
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
    activate.setMnemonic('V');
    remove.setMnemonic('M');
    clientButtons.add(readOnly);
    clientButtons.add(readWrite);
    clientButtons.add(activate);
    clientButtons.add(remove);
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
    changePort.addActionListener(e -> changePort());
    review.addActionListener(e -> reviewOffer());
    activate.addActionListener(e -> toggleSelectedActive());
    remove.addActionListener(e -> removeSelected());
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

  /** Turns agent access for the project or the open model on or off. */
  void toggle() {
    if (access.isEnabled()) {
      if (!access.clients().isEmpty()
          && !dialogs.confirm(
              "Disable agent access",
              access.isProject()
                  ? "Disconnect every agent? The project keeps its clients and port: their"
                      + " credentials work again when you enable agent access. Edits they already"
                      + " made stay in the model and its undo history."
                  : "Disconnect every agent? Their credentials stop working; edits they already"
                      + " made stay in the model and its undo history.")) return;
      access.disable();
      status.accept("Agent access disabled");
      return;
    }
    if (!access.canEnable()) return;
    if (access.needsPort() && !choosePort()) return;
    try {
      access.enable();
      status.accept("Agent access enabled at " + access.endpoint().orElseThrow().url());
    } catch (Exception e) {
      dialogs.error("Agent access", "Could not start the local endpoint: " + e.getMessage());
    }
  }

  /** Lets the user choose the project's port, which stays fixed; false if cancelled or invalid. */
  private boolean choosePort() {
    var current = access.port();
    var text =
        dialogs.askText(
            "Agent access port",
            "Loopback port for this project's agents ("
                + ProjectAgents.MIN_PORT
                + "–"
                + ProjectAgents.MAX_PORT
                + "). It stays fixed, so agents configured once reconnect whenever the project is"
                + " open:",
            Integer.toString(current != 0 ? current : AgentAccess.freePort()));
    if (text == null || text.isBlank()) return false;
    int port;
    try {
      port = Integer.parseInt(text.strip());
    } catch (NumberFormatException e) {
      port = -1;
    }
    if (port < ProjectAgents.MIN_PORT || port > ProjectAgents.MAX_PORT) {
      dialogs.error(
          "Agent access port",
          "Choose a port between "
              + ProjectAgents.MIN_PORT
              + " and "
              + ProjectAgents.MAX_PORT
              + ".");
      return false;
    }
    if (port == current) return true;
    try {
      access.setPort(port);
      return true;
    } catch (Exception e) {
      dialogs.error("Agent access port", "Could not keep the port: " + e.getMessage());
      return false;
    }
  }

  /** Changes the project's fixed port while access is off; configured agents need the new URL. */
  void changePort() {
    if (!access.isProject() || access.isEnabled()) return;
    if (access.port() != 0
        && !access.clients().isEmpty()
        && !dialogs.confirm(
            "Change agent access port",
            "Agents configured for port "
                + access.port()
                + " will not reach the project until you configure them with the new URL."
                + " Change it?")) return;
    if (choosePort()) status.accept("Agents of this project use port " + access.port());
  }

  /**
   * Asks what to do with agent settings found for the project that the user has not confirmed: use
   * them, discard them, or decide later. They grant agents access, so they never apply by
   * themselves.
   */
  void reviewOffer() {
    var found = access.offer().orElse(null);
    if (found == null) return;
    var agents = found.agents();
    var where =
        switch (found.kind()) {
          case LEGACY ->
              "This project folder contains agent settings saved by an earlier version of"
                  + " Architect. A folder copied or cloned from someone else can bring such"
                  + " settings: use them only if you set them up yourself on this computer.";
          case OTHER_PROJECT ->
              "Your agent settings for this folder were made for a different project that was"
                  + " here before.";
          case MOVED ->
              "You made agent settings for this project in "
                  + found.from()
                  + ", which no longer holds it.";
        };
    var current = access.clients().stream().filter(c -> !c.isRevoked()).count();
    var message =
        where
            + "\n\n"
            + describe(agents)
            + (current == 0
                ? ""
                : "\n\nUsing them replaces the "
                    + current
                    + " client(s) configured for this project now; their credentials stop"
                    + " working.");
    var use = found.kind() == AgentAccess.Offer.Kind.MOVED ? "Move them here" : "Use them";
    var choice =
        dialogs.choose("Review agent settings", message, List.of(use, "Discard", "Decide later"));
    try {
      if (choice == 0) {
        access.acceptOffer();
        status.accept(
            access.isEnabled()
                ? "Agent access enabled at " + access.endpoint().orElseThrow().url()
                : "Agent settings applied to this project");
      } else if (choice == 1) {
        access.discardOffer();
        status.accept("Agent settings discarded");
      }
    } catch (Exception e) {
      dialogs.error("Review agent settings", e.getMessage());
    }
  }

  /** The settings in words: the port, whether access was on, and each client with its access. */
  static String describe(ProjectAgents agents) {
    var text = new StringBuilder();
    text.append(
        agents.port() == 0 ? "No port chosen" : "Port " + agents.port() + " on this computer");
    text.append(agents.enabled() ? "; access starts when the project opens." : "; access off.");
    if (agents.clients().isEmpty()) text.append("\nNo clients.");
    else {
      text.append("\nClients:");
      for (var c : agents.clients())
        text.append("\n  ")
            .append(c.name())
            .append(" — ")
            .append(c.mode().id())
            .append(c.active() ? "" : ", inactive");
    }
    return text.toString();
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
          access.instructions(issued));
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
            c ->
                change(
                    "Change agent access",
                    () -> access.setMode(c.id(), mode),
                    "'" + c.name() + "' now has " + mode.id() + " access"));
  }

  /** Deactivates the selected client, keeping its credential, or activates it again. */
  void toggleSelectedActive() {
    selectedClient()
        .filter(c -> !c.isRevoked())
        .ifPresent(
            c -> {
              var active = !c.isActive();
              change(
                  active ? "Activate agent client" : "Deactivate agent client",
                  () -> access.setActive(c.id(), active),
                  "'"
                      + c.name()
                      + (active
                          ? "' is active again"
                          : "' is deactivated; its requests are refused until you activate it"));
            });
  }

  /** Removes the selected client permanently: its credential never works again. */
  void removeSelected() {
    selectedClient()
        .filter(c -> !c.isRevoked())
        .ifPresent(
            c -> {
              if (!dialogs.confirm(
                  "Remove agent client",
                  "Remove '"
                      + c.name()
                      + "' permanently? Its credential stops working at once and for good, and"
                      + " pending edits are refused. To pause it instead, deactivate it.")) return;
              change(
                  "Remove agent client", () -> access.remove(c.id()), "'" + c.name() + "' removed");
            });
  }

  private void change(String title, Runnable action, String done) {
    try {
      action.run();
      status.accept(done);
    } catch (RuntimeException e) {
      dialogs.error(title, e.getMessage());
    }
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
    changePort.setVisible(access.isProject());
    review.setVisible(access.offer().isPresent());
    review.setEnabled(access.offer().isPresent() && !enabled);
    changePort.setEnabled(access.isProject() && !enabled);
    var configured = access.clients().stream().filter(c -> !c.isRevoked()).toList();
    var inactive = configured.stream().filter(c -> !c.isActive()).count();
    var clientCount =
        configured.size() + " client(s)" + (inactive == 0 ? "" : " (" + inactive + " inactive)");
    String text;
    if (enabled) {
      var endpoint = access.endpoint().orElseThrow();
      var connected = configured.stream().filter(c -> endpoint.sessionCount(c.id()) > 0).count();
      text =
          "Agent access on: "
              + endpoint.url()
              + (access.isProject() ? " (port fixed for this project)" : "")
              + " — "
              + clientCount
              + ", "
              + connected
              + " connected";
    } else if (access.isProject())
      text =
          "Agent access off. Enable it to let MCP agents open, analyze or edit the project's"
              + " models."
              + (access.port() == 0 ? "" : " Port " + access.port() + " is kept for this project")
              + (configured.isEmpty()
                  ? ""
                  : (access.port() == 0 ? " " : "; ") + clientCount + " configured")
              + (access.port() == 0 && configured.isEmpty() ? "" : ".");
    else
      text =
          open
              ? "Agent access off. Enable it to let MCP agents analyze or edit this open model."
              : "Open a model or a project to enable agent access.";
    if (access.offer().isPresent())
      text +=
          switch (access.offer().get().kind()) {
                case LEGACY -> " This folder has agent settings from an earlier version";
                case OTHER_PROJECT -> " Agent settings for another project in this folder are kept";
                case MOVED -> " Agent settings for this project's earlier folder are kept";
              }
              + ": review them before they apply"
              + (enabled ? ", after turning access off." : ".");
    if (access.problem() != null) text += " " + access.problem();
    state.setText(text);
    var client = selectedClient();
    readOnly.setEnabled(
        client.filter(c -> !c.isRevoked() && c.mode() != AccessMode.READ_ONLY).isPresent());
    readWrite.setEnabled(
        client.filter(c -> !c.isRevoked() && c.mode() != AccessMode.READ_WRITE).isPresent());
    activate.setText(client.map(c -> !c.isActive()).orElse(false) ? "Activate" : "Deactivate");
    activate.setEnabled(client.filter(c -> !c.isRevoked()).isPresent());
    remove.setEnabled(client.filter(c -> !c.isRevoked()).isPresent());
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
      return 5;
    }

    @Override
    public String getColumnName(int column) {
      return List.of("Client", "Access", "State", "Sessions", "Last request").get(column);
    }

    @Override
    public Object getValueAt(int row, int column) {
      var c = rows.get(row);
      return switch (column) {
        case 0 -> c.name();
        case 1 -> c.mode().id();
        case 2 -> c.isRevoked() ? "revoked" : c.isActive() ? "active" : "inactive";
        case 3 -> access.endpoint().map(e -> e.sessionCount(c.id())).orElse(0);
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
