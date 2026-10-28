package dev.architect.desktop;

import dev.architect.commands.*;
import dev.architect.interchange.*;
import dev.architect.model.*;
import dev.architect.storage.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * The desktop's user workflows: model lifecycle (new, open, save, close, reload, recovery) and
 * edits started from the tree, menus and property forms. Every edit is a command executed through
 * the {@link Workspace}, so all surfaces share one undo history. Questions go through {@link
 * Dialogs}; short outcomes go to the status consumer. Call on the event dispatch thread.
 */
public final class ModelActions {
  private final Workspace workspace;
  private final UserSettings settings;
  private final Dialogs dialogs;
  private final Consumer<String> status;
  private Consumer<UUID> selector = id -> {};
  private BooleanSupplier commitPendingEdits = () -> true;
  private Function<Path, String> conflictResolver = dir -> null;
  private ProfileWindows profileWindows = ProfileWindows.FRAMES;

  /**
   * Where format-2 (profile) models open: in their own {@link ProfileModelFrame} windows, beside
   * this window's format-1 UML model (profile milestone 3).
   */
  public interface ProfileWindows {
    ProfileWindows FRAMES =
        new ProfileWindows() {
          @Override
          public boolean open(Path dir) {
            return ProfileModelFrame.open(
                    dir, dev.architect.commands.generic.ProfileRuntime.standard())
                != null;
          }

          @Override
          public void newModel() {
            ProfileModelFrame.newModel(dev.architect.commands.generic.ProfileRuntime.standard());
          }

          @Override
          public void preview() {
            ProfileModelFrame.preview(dev.architect.commands.generic.ProfileRuntime.standard());
          }
        };

    boolean open(Path dir);

    void newModel();

    void preview();
  }

  public ModelActions(
      Workspace workspace, UserSettings settings, Dialogs dialogs, Consumer<String> status) {
    this.workspace = workspace;
    this.settings = settings;
    this.dialogs = dialogs;
    this.status = status;
  }

  /** Receives the element or diagram to select after an edit creates it. */
  public void setSelector(Consumer<UUID> selector) {
    this.selector = Objects.requireNonNull(selector);
  }

  /** Commits UI drafts before saving or leaving the model; false cancels the action. */
  public void setCommitPendingEdits(BooleanSupplier commitPendingEdits) {
    this.commitPendingEdits = Objects.requireNonNull(commitPendingEdits);
  }

  /**
   * Resolves Git conflicts of a model directory that is not open; returns what to tell the user
   * when the model was resolved and can be opened, else null.
   */
  public void setConflictResolver(Function<Path, String> conflictResolver) {
    this.conflictResolver = Objects.requireNonNull(conflictResolver);
  }

  public Workspace workspace() {
    return workspace;
  }

  public void setProfileWindows(ProfileWindows windows) {
    this.profileWindows = Objects.requireNonNull(windows);
  }

  /** Asks for a profile folder and creates a model selecting it, in a profile window. */
  public void newProfileModel() {
    profileWindows.newModel();
  }

  /** Previews a draft profile folder in a temporary sample model, in a profile window. */
  public void previewProfile() {
    profileWindows.preview();
  }

  public Dialogs dialogs() {
    return dialogs;
  }

  // Lifecycle.

  /** Asks for an empty directory and a name, then creates and opens a model. */
  public boolean newModel() {
    if (!closeModel()) return false;
    var dir = dialogs.chooseDirectory("New model: choose an empty or new folder", "Create");
    if (dir == null) return false;
    var defaultName = dir.getFileName() == null ? "Model" : dir.getFileName().toString();
    var name = dialogs.askText("New model", "Model name:", defaultName);
    if (name == null) return false;
    try {
      workspace.create(dir, name.strip());
    } catch (IllegalArgumentException | IOException e) {
      dialogs.error("Cannot create model", message(e));
      return false;
    }
    remember(dir);
    status.accept("Created model '" + name.strip() + "' in " + dir);
    return true;
  }

  public boolean openModel() {
    if (!closeModel()) return false;
    var dir = dialogs.chooseDirectory("Open model folder", "Open");
    return dir != null && openPath(dir);
  }

  /**
   * Opens a model directory, offering recovery of an interrupted save. Closes the current one. A
   * format-2 (profile) model opens in its own window instead, and the current model stays open.
   */
  public boolean openPath(Path dir) {
    if (Files.isDirectory(dir) && GenericReader.formatVersion(dir).orElse(1) == 2) {
      if (!profileWindows.open(dir)) return false;
      remember(dir);
      status.accept("Opened profile model " + dir + " in its own window");
      return true;
    }
    if (!closeModel()) return false;
    if (!Files.isDirectory(dir)) {
      dialogs.error("Cannot open model", "The folder does not exist: " + dir);
      settings.removeRecent(dir);
      saveSettings();
      return false;
    }
    try {
      workspace.open(dir);
    } catch (ModelLockedException e) {
      dialogs.error(
          "Model is in use",
          "Another Architect window or process is editing this model. Switch to it, or close it"
              + " first.\n\n"
              + e.getMessage());
      return false;
    } catch (ModelNotWritableException e) {
      return openNotWritable(dir, e);
    } catch (IOException | RuntimeException e) {
      dialogs.error("Cannot open model", message(e));
      return false;
    }
    remember(dir);
    var warnings = workspace.session().storageDiagnostics();
    status.accept(
        "Opened "
            + dir
            + (warnings.isEmpty() ? "" : " · " + warnings.size() + " storage warning(s)"));
    return true;
  }

  private boolean openNotWritable(Path dir, ModelNotWritableException e) {
    var recovery = e.diagnostics().stream().anyMatch(d -> d.code().equals("RECOVERY_PENDING"));
    if (recovery) {
      if (!dialogs.confirm(
          "Interrupted save",
          "The last save of this model was interrupted. Recover it now?\n\n"
              + "Recovery completes the save if it reached its commit point, otherwise restores"
              + " the files as they were before it. No model content is guessed.")) return false;
      try {
        var result = ModelSession.recoverDirectory(dir);
        if (!result.resolved()) {
          dialogs.error(
              "Recovery blocked",
              "Files hold unexpected content, so nothing was changed:\n"
                  + String.join("\n", result.problems()));
          return false;
        }
        status.accept("Recovered interrupted save: " + result.outcomes());
      } catch (IOException ex) {
        dialogs.error("Recovery failed", message(ex));
        return false;
      }
      return openPath(dir);
    }
    if (hasConflictMarkers(e.diagnostics())) {
      int choice =
          dialogs.choose(
              "Unresolved Git conflicts",
              "Model files contain Git conflict markers, so the model cannot be opened for"
                  + " editing. Resolve the conflicts by element, with the values of base, ours and"
                  + " theirs?",
              List.of("Resolve conflicts…", "Cancel"));
      if (choice != 0) return false;
      var resolved = conflictResolver.apply(dir);
      if (resolved == null || !openPath(dir)) return false;
      status.accept(resolved);
      return true;
    }
    var errors = e.diagnostics().stream().filter(Diagnostic::isError).limit(10).toList();
    dialogs.error(
        "Model cannot be edited",
        "The model has storage errors and cannot be opened for editing:\n"
            + String.join("\n", errors.stream().map(Diagnostic::toString).toList())
            + "\n\nRun 'java -jar architect.jar check <folder>' for the full report.");
    return false;
  }

  /**
   * Closes the open model, asking what to do with unsaved changes.
   *
   * @return false if the user cancelled or saving failed; the model then stays open
   */
  public boolean closeModel() {
    if (!workspace.isOpen()) return true;
    if (!commitPendingEdits.getAsBoolean()) return false;
    var session = workspace.session();
    if (session.status() == ModelSession.Status.RECOVERY_REQUIRED || session.isDirty()) {
      switch (dialogs.unsaved(modelName())) {
        case CANCEL -> {
          return false;
        }
        case SAVE -> {
          if (!save()) return false;
        }
        case DISCARD -> {}
      }
    }
    try {
      workspace.close();
    } catch (IOException e) {
      dialogs.error("Close failed", message(e));
    }
    status.accept("Model closed");
    return true;
  }

  /** Saves; on conflicts or failures explains them and offers the safe next steps. */
  public boolean save() {
    if (!workspace.isOpen()) return false;
    if (!commitPendingEdits.getAsBoolean()) return false;
    var session = workspace.session();
    if (session.status() == ModelSession.Status.RECOVERY_REQUIRED) return recover() && save();
    try {
      var result = workspace.save();
      status.accept(
          result.isEmpty()
              ? "Nothing to save"
              : "Saved: "
                  + result.written().size()
                  + " file(s) written, "
                  + result.deleted().size()
                  + " deleted");
      return true;
    } catch (ExternalChangeException e) {
      int choice =
          dialogs.choose(
              "Files changed on disk",
              "The save was stopped because these files changed on disk since they were loaded"
                  + " (for example by Git):\n"
                  + String.join("\n", e.paths())
                  + "\n\nNothing was overwritten.",
              List.of("Reload and merge, then save", "Save a copy…", "Cancel"));
      if (choice == 0) return reload() && reloadThenSave();
      if (choice == 1) saveCopy();
      return false;
    } catch (IOException | RuntimeException e) {
      if (session.status() == ModelSession.Status.RECOVERY_REQUIRED) {
        if (dialogs.confirm(
            "Save failed",
            "The save failed: "
                + message(e)
                + "\n\nEditing is blocked until the interrupted save is recovered. Recover now?"))
          recover();
      } else {
        dialogs.error("Save failed", message(e));
      }
      return false;
    }
  }

  private boolean reloadThenSave() {
    if (workspace.session().status() != ModelSession.Status.OPEN) return false;
    try {
      workspace.save();
      status.accept("Merged external changes and saved");
      return true;
    } catch (IOException | RuntimeException e) {
      dialogs.error("Save failed", message(e));
      return false;
    }
  }

  /**
   * Merges external file changes with unsaved edits. Conflicting records are never resolved
   * silently: the user may save a copy of their work and then reload from disk.
   *
   * @return true if the session now reflects the disk content
   */
  public boolean reload() {
    if (!workspace.isOpen()) return false;
    if (!commitPendingEdits.getAsBoolean()) return false;
    try {
      var result = workspace.reload();
      return handleReload(result);
    } catch (IOException | RuntimeException e) {
      dialogs.error("Reload failed", message(e));
      return false;
    }
  }

  private boolean handleReload(ReloadResult result) throws IOException {
    switch (result.outcome()) {
      case UNCHANGED -> {
        status.accept("No external changes");
        return true;
      }
      case RELOADED -> {
        status.accept(
            "Reloaded " + result.changedPaths().size() + " changed file(s); undo history cleared");
        return true;
      }
      case BLOCKED -> {
        if (hasConflictMarkers(result.diagnostics())) {
          status.accept(
              "Model files on disk have Git conflict markers; use Model > Resolve Git conflicts…");
        }
        dialogs.error(
            "Cannot reload",
            "The files on disk cannot be loaded (for example unresolved Git conflict markers):\n"
                + String.join(
                    "\n",
                    result.diagnostics().stream().limit(10).map(Diagnostic::toString).toList())
                + "\n\nYour edits are kept in memory. Resolve the files, then reload again.");
        return false;
      }
      case CONFLICT -> {
        return resolveConflict(result.conflicts());
      }
    }
    return false;
  }

  private boolean resolveConflict(Collection<UUID> conflicts) throws IOException {
    var names = new ArrayList<String>();
    var state = workspace.state();
    for (var id : conflicts) {
      var name = Labels.name(state, id);
      names.add((name == null ? "" : name + " ") + "(" + id + ")");
    }
    int choice =
        dialogs.choose(
            "Conflicting changes",
            "These records changed both here and on disk:\n"
                + String.join("\n", names.stream().limit(20).toList())
                + "\n\nNothing was changed. You can save a copy of your version as a separate"
                + " model, then load the disk version.",
            List.of(
                "Save a copy, then load from disk",
                "Load from disk, discarding my changes",
                "Cancel"));
    if (choice == 0 && !saveCopy()) return false;
    if (choice != 0 && choice != 1) return false;
    var result = workspace.reloadDiscardingChanges();
    if (result.outcome() == ReloadResult.Outcome.BLOCKED) return handleReload(result);
    status.accept("Loaded the disk version; undo history cleared");
    return true;
  }

  static boolean hasConflictMarkers(Collection<Diagnostic> diagnostics) {
    return diagnostics.stream().anyMatch(d -> d.code().equals("GIT_CONFLICT_MARKERS"));
  }

  /** Recovers after a failed save and reconciles in-memory edits. */
  public boolean recover() {
    try {
      var outcome = workspace.recover();
      if (outcome.resolved()) {
        status.accept("Recovered the interrupted save; your edits are kept");
        return true;
      }
      if (outcome.reload() == null) {
        dialogs.error(
            "Recovery blocked",
            "Files hold unexpected content, so nothing was changed:\n"
                + String.join("\n", outcome.journal().problems()));
        return false;
      }
      return resolveConflict(outcome.reload().conflicts());
    } catch (IOException | RuntimeException e) {
      dialogs.error("Recovery failed", message(e));
      return false;
    }
  }

  /** Writes the current in-memory model to a new folder without changing the open session. */
  public boolean saveCopy() {
    if (!workspace.isOpen()) return false;
    if (!commitPendingEdits.getAsBoolean()) return false;
    var dir = dialogs.chooseDirectory("Save a copy in an empty or new folder", "Save copy");
    if (dir == null) return false;
    try {
      workspace.session().saveCopy(dir);
      status.accept("Saved a copy in " + dir);
      return true;
    } catch (IOException | RuntimeException e) {
      dialogs.error("Cannot save copy", message(e));
      return false;
    }
  }

  // Interchange (ADR 0008 §6).

  /** Larger XMI files are refused before parsing. */
  static final long MAX_XMI_BYTES = 256L * 1024 * 1024;

  /** Writes the current in-memory model as OMG XMI; the model and its files are not changed. */
  public boolean exportXmi() {
    if (!workspace.isOpen()) return false;
    if (!commitPendingEdits.getAsBoolean()) return false;
    var file =
        dialogs.chooseSaveFile(
            "Export model as XMI",
            modelName().replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_"),
            ".xmi");
    if (file == null) return false;
    var result = XmiExport.write(workspace.state().snapshot());
    try {
      Files.write(file, result.bytes());
    } catch (IOException e) {
      dialogs.error("Export failed", e.getMessage());
      return false;
    }
    if (!result.report().isEmpty())
      dialogs.showText(
          "XMI export report",
          "Exported to " + file + ". Review the following limitations:",
          String.join("\n", result.report().stream().map(Loss::toString).toList()));
    status.accept(
        "Exported the model to "
            + file
            + (result.report().stream().anyMatch(l -> l.code().equals("DIAGRAMS_NOT_EXPORTED"))
                ? " (diagrams are not included)"
                : ""));
    return true;
  }

  /**
   * Asks for an XMI file and plans importing it into {@code targetId} (a package or the model root)
   * without changing anything; the user reviews what would be created, updated and not imported,
   * and only then is the plan applied as one undoable transaction. Elements imported before are
   * found again by their XMI ID and updated.
   */
  public boolean importXmi(UUID targetId) {
    if (!workspace.isOpen()) return false;
    if (!commitPendingEdits.getAsBoolean()) return false;
    var file = dialogs.chooseOpenFile("Import XMI", ".xmi");
    if (file == null) return false;
    byte[] bytes;
    try {
      if (Files.size(file) > MAX_XMI_BYTES) {
        dialogs.error("Cannot import", file + " is larger than " + MAX_XMI_BYTES + " bytes.");
        return false;
      }
      bytes = Files.readAllBytes(file);
    } catch (IOException e) {
      dialogs.error("Cannot import", message(e));
      return false;
    }
    var state = workspace.state();
    XmiImport.Plan plan;
    try {
      plan =
          XmiImport.plan(
              state.snapshot(),
              targetId,
              bytes,
              file.toAbsolutePath().normalize().toUri().toString(),
              UUID::randomUUID);
    } catch (XmiException | IllegalArgumentException e) {
      dialogs.error("Cannot import", e.getMessage());
      return false;
    }
    var target = state.snapshot().element(targetId).map(Element::label).orElse("the model");
    var review = new ImportReviewPanel(file.getFileName().toString(), target, plan);
    if (!plan.changesModel()) {
      dialogs.showPanel("Import XMI: nothing to change", review, List.of("Close"));
      status.accept("The model already matches " + file.getFileName());
      return false;
    }
    if (dialogs.showPanel("Import XMI", review, List.of("Import", "Cancel")) != 0) return false;
    try {
      workspace
          .session()
          .execute(
              "Import " + file.getFileName(),
              state.revision(),
              List.of(plan.command("Import " + file.getFileName())));
    } catch (StaleRevisionException e) {
      dialogs.error("Cannot import", "The model changed during the review; import the file again.");
      return false;
    } catch (CommandException e) {
      dialogs.error("Cannot import", explain(e));
      return false;
    }
    status.accept(
        "Imported "
            + file.getFileName()
            + ": "
            + plan.created()
            + " created, "
            + plan.updated()
            + " updated"
            + (plan.report().isEmpty() ? "" : ", " + plan.report().size() + " not imported as is"));
    return true;
  }

  /** Validates the current state; returns all findings (also shown in the problems view). */
  public List<Diagnostic> validate() {
    if (!workspace.isOpen()) return List.of();
    var diagnostics = workspace.state().diagnostics();
    long errors = diagnostics.stream().filter(Diagnostic::isError).count();
    status.accept(
        diagnostics.isEmpty()
            ? "Validation: no problems"
            : "Validation: "
                + errors
                + " error(s), "
                + (diagnostics.size() - errors)
                + " warning(s)");
    return diagnostics;
  }

  public void undo() {
    if (workspace.isOpen())
      run(() -> workspace.undo().ifPresent(r -> status.accept("Undid " + r.transaction().label())));
  }

  public void redo() {
    if (workspace.isOpen())
      run(() -> workspace.redo().ifPresent(r -> status.accept("Redid " + r.transaction().label())));
  }

  // Edits.

  /**
   * Executes commands as one transaction.
   *
   * @return the rejection message, or empty if the transaction was applied
   */
  public Optional<String> tryExecute(String label, List<? extends Command> commands) {
    try {
      var result = workspace.execute(label, commands);
      var snapshot = result.state().snapshot();
      result.created().stream()
          .filter(id -> snapshot.elements().containsKey(id) || snapshot.diagrams().containsKey(id))
          .findFirst()
          .ifPresent(selector);
      return Optional.empty();
    } catch (CommandException e) {
      return Optional.of(explain(e));
    } catch (IllegalStateException | IllegalArgumentException e) {
      return Optional.of(message(e));
    }
  }

  /** Executes commands as one transaction and explains a rejection in a dialog. */
  public boolean execute(String title, String label, List<? extends Command> commands) {
    var problem = tryExecute(label, commands);
    problem.ifPresent(p -> dialogs.error(title, p));
    return problem.isEmpty();
  }

  public boolean rename(UUID id, String name) {
    return execute("Cannot rename", "Rename to '" + name + "'", List.of(new Rename(id, name)));
  }

  /**
   * Asks for a name and creates a child element of {@code kind}; control nodes, regions, final
   * states, pseudostates, lifelines and interaction operands, which are often unnamed or have no
   * name, are created without asking. A combined fragment is created with its first operand. An
   * object's name may be left empty (an anonymous object); a slot asks for its attribute and value
   * ({@link #createSlot}).
   */
  public boolean createElement(UUID ownerId, ElementKind kind) {
    if (kind == ElementKind.PSEUDOSTATE) return createPseudostate(ownerId, PseudostateKind.INITIAL);
    if (kind == ElementKind.INSTANCE_SPECIFICATION) return createObject(ownerId, null);
    if (kind == ElementKind.SLOT) return createSlot(ownerId);
    if (kind == ElementKind.COMBINED_FRAGMENT) {
      var fragment = UUID.randomUUID();
      return execute(
          "Cannot create combined fragment",
          "Create Combined fragment",
          List.of(
              new CreateElement(fragment, kind, ownerId, Map.of(), null),
              new CreateElement(null, ElementKind.INTERACTION_OPERAND, fragment, Map.of(), null)));
    }
    if (!UmlRules.requiresName(kind) && !kind.isRelationship())
      return execute(
          "Cannot create " + Labels.kind(kind).toLowerCase(Locale.ROOT),
          "Create " + Labels.kind(kind),
          List.of(new CreateElement(null, kind, ownerId, Map.of(), null)));
    var name =
        dialogs.askText(
            "New " + Labels.kind(kind).toLowerCase(Locale.ROOT),
            Labels.kind(kind) + " name:",
            defaultName(ownerId, kind));
    if (name == null) return false;
    return execute(
        "Cannot create " + Labels.kind(kind).toLowerCase(Locale.ROOT),
        "Create " + Labels.kind(kind) + " '" + name + "'",
        List.of(CreateElement.named(kind, ownerId, name)));
  }

  /**
   * Asks for a name (empty for an anonymous object) and creates an object in {@code ownerId}, an
   * instance of {@code classifierId} when it is not null (ADR 0008 §13).
   */
  public boolean createObject(UUID ownerId, UUID classifierId) {
    var state = workspace.state();
    var name =
        dialogs.askText(
            "New object",
            "Object name"
                + (classifierId == null ? "" : " (of '" + Labels.ref(state, classifierId) + "')")
                + "; leave empty for an anonymous one:",
            "");
    if (name == null) return false;
    name = name.strip();
    var properties = new LinkedHashMap<String, Object>();
    properties.put("name", name);
    if (classifierId != null) properties.put("classifierId", classifierId);
    return execute(
        "Cannot create object",
        "Create Object" + (name.isEmpty() ? "" : " '" + name + "'"),
        List.of(
            new CreateElement(
                null, ElementKind.INSTANCE_SPECIFICATION, ownerId, properties, null)));
  }

  /**
   * Creates an object of {@code classifierId} in the nearest package (or the model) containing the
   * classifier, after asking for its name.
   */
  public boolean instantiate(UUID classifierId) {
    var state = workspace.state();
    if (state == null || !state.snapshot().elements().containsKey(classifierId)) return false;
    return createObject(enclosingContainer(state, classifierId), classifierId);
  }

  /**
   * Asks which attribute of object {@code instanceId}'s classifier (or of its generals) a new slot
   * gives a value to, offering those without a slot, then asks for the value (ADR 0008 §13).
   */
  public boolean createSlot(UUID instanceId) {
    var state = workspace.state();
    if (!(state.snapshot().elements().get(instanceId) instanceof InstanceSpecification instance))
      return false;
    var lookup = ComponentRules.lookup(state.snapshot(), state.index());
    var used = new HashSet<UUID>();
    for (var slot : Instances.slots(lookup, instanceId)) used.add(slot.definingFeatureId());
    var free = new HashSet<UUID>();
    for (var feature : Instances.features(lookup, instance.classifierId()))
      if (!used.contains(feature.id())) free.add(feature.id());
    if (free.isEmpty()) {
      dialogs.error(
          "Cannot create slot",
          instance.classifierId() == null
              ? "Object '"
                  + instance.label()
                  + "' has no classifier: choose its classifier first, then give values to the"
                  + " classifier's attributes."
              : "Every attribute of '"
                  + Labels.ref(state, instance.classifierId())
                  + "' and its generals has a slot in '"
                  + instance.label()
                  + "' already.");
      return false;
    }
    var feature =
        dialogs.pick(
            "Slot of '" + Labels.summary(state, instance) + "' for…",
            choices(state, e -> free.contains(e.id())));
    if (feature == null) return false;
    var value =
        dialogs.askText(
            "New slot", "Value of '" + Labels.ref(state, feature) + "' (may be empty):", "");
    if (value == null) return false;
    return execute(
        "Cannot create slot",
        "Create Slot '" + Labels.ref(state, feature) + "'",
        List.of(
            new CreateElement(
                null,
                ElementKind.SLOT,
                instanceId,
                Map.of("definingFeatureId", feature, "value", value),
                null)));
  }

  /** Creates an unnamed pseudostate of {@code kind} in region {@code regionId}. */
  public boolean createPseudostate(UUID regionId, PseudostateKind kind) {
    return execute(
        "Cannot create pseudostate",
        "Create " + kind.label(),
        List.of(
            new CreateElement(
                null, ElementKind.PSEUDOSTATE, regionId, Map.of("pseudostateKind", kind), null)));
  }

  /**
   * Asks which stereotype to apply to {@code elementId}, offering those that extend its kind and
   * are not applied yet, and creates the application (ADR 0008).
   */
  public boolean applyStereotype(UUID elementId) {
    var state = workspace.state();
    var element = state.snapshot().elements().get(elementId);
    if (element == null) return false;
    var applicable = new HashSet<UUID>();
    for (var s : Stereotypes.applicable(state.snapshot(), element)) applicable.add(s.id());
    if (applicable.isEmpty()) {
      dialogs.error(
          "Cannot apply stereotype",
          "No stereotype extends "
              + element.kind().jsonName()
              + " elements or every such stereotype is applied already. Add the kind to a"
              + " stereotype's metaclasses first.");
      return false;
    }
    var stereotype =
        dialogs.pick(
            "Apply stereotype to '" + element.label() + "'",
            choices(state, e -> applicable.contains(e.id())));
    if (stereotype == null) return false;
    return execute(
        "Cannot apply stereotype",
        "Apply «" + Labels.ref(state, stereotype) + "»",
        List.of(
            new CreateElement(
                null,
                ElementKind.STEREOTYPE_APPLICATION,
                elementId,
                Map.of("stereotypeId", stereotype),
                null)));
  }

  /** Asks for a name and creates a diagram owned by {@code ownerId}. */
  public boolean createDiagram(UUID ownerId, DiagramKind kind) {
    var name =
        dialogs.askText(
            "New " + Labels.kind(kind).toLowerCase(Locale.ROOT), "Name:", Labels.kind(kind));
    if (name == null) return false;
    return execute(
        "Cannot create diagram",
        "Create diagram '" + name + "'",
        List.of(new CreateDiagram(null, ownerId, kind, name)));
  }

  /** The relationship kinds that can start at {@code source}. */
  public static List<ElementKind> relationshipKinds(Element source) {
    var kinds = new ArrayList<ElementKind>();
    if (UmlRules.CLASSIFIERS.contains(source.kind())) kinds.add(ElementKind.GENERALIZATION);
    if (UmlRules.allowedOwners(ElementKind.INTERFACE_REALIZATION).contains(source.kind()))
      kinds.add(ElementKind.INTERFACE_REALIZATION);
    if (UmlRules.DEPENDENCY_ENDS.contains(source.kind())) kinds.add(ElementKind.DEPENDENCY);
    if (UmlRules.CLASSIFIERS.contains(source.kind())) kinds.add(ElementKind.ASSOCIATION);
    if (UmlRules.allowedOwners(ElementKind.USAGE).contains(source.kind()))
      kinds.add(ElementKind.USAGE);
    if (UmlRules.CONNECTABLE.contains(source.kind())) kinds.add(ElementKind.CONNECTOR);
    if (source.kind() == ElementKind.USE_CASE) {
      kinds.add(ElementKind.INCLUDE);
      kinds.add(ElementKind.EXTEND);
    }
    if (UmlRules.CONTAINERS.contains(source.kind())) {
      kinds.add(ElementKind.PACKAGE_IMPORT);
      kinds.add(ElementKind.PACKAGE_MERGE);
    }
    if (source.kind() == ElementKind.ARTIFACT) {
      kinds.add(ElementKind.DEPLOYMENT);
      kinds.add(ElementKind.MANIFESTATION);
    }
    if (UmlRules.DEPLOYMENT_TARGETS.contains(source.kind()))
      kinds.add(ElementKind.COMMUNICATION_PATH);
    if (UmlRules.FLOW_ENDS.contains(source.kind())) {
      kinds.add(ElementKind.CONTROL_FLOW);
      kinds.add(ElementKind.OBJECT_FLOW);
    }
    if (UmlRules.VERTICES.contains(source.kind())) kinds.add(ElementKind.TRANSITION);
    if (source.kind() == ElementKind.LIFELINE) kinds.add(ElementKind.MESSAGE);
    if (source.kind() == ElementKind.INSTANCE_SPECIFICATION) kinds.add(ElementKind.LINK);
    return kinds;
  }

  /**
   * Creates a relationship from {@code sourceId} after asking for its target. Generalizations,
   * interface realizations and usages are owned by their source; connectors by the component whose
   * ports and parts they join (only targets reachable that way are offered); control and object
   * flows by the source's activity (only its nodes are offered); transitions by the innermost
   * region containing both vertices (only vertices of the source's state machine are offered);
   * messages by the source's interaction, at its end (only its lifelines are offered);
   * dependencies, associations and links by the nearest package (or the model) containing the
   * source. A link between objects is an instance of the only association their classifiers may
   * play, if there is exactly one.
   */
  public boolean createRelationship(UUID sourceId, ElementKind kind) {
    var state = workspace.state();
    var source = state.snapshot().elements().get(sourceId);
    if (source == null || !relationshipKinds(source).contains(kind)) return false;
    Set<ElementKind> targets =
        switch (kind) {
          case GENERALIZATION -> EnumSet.of(source.kind());
          case INTERFACE_REALIZATION, USAGE -> EnumSet.of(ElementKind.INTERFACE);
          case DEPENDENCY -> UmlRules.DEPENDENCY_ENDS;
          case CONNECTOR -> UmlRules.CONNECTABLE;
          case INCLUDE, EXTEND -> EnumSet.of(ElementKind.USE_CASE);
          case PACKAGE_IMPORT, PACKAGE_MERGE -> EnumSet.of(ElementKind.PACKAGE);
          case DEPLOYMENT, COMMUNICATION_PATH -> UmlRules.DEPLOYMENT_TARGETS;
          case MANIFESTATION -> UmlRules.MANIFESTABLE;
          case CONTROL_FLOW, OBJECT_FLOW -> UmlRules.FLOW_ENDS;
          case TRANSITION -> UmlRules.VERTICES;
          case MESSAGE -> EnumSet.of(ElementKind.LIFELINE);
          case LINK -> EnumSet.of(ElementKind.INSTANCE_SPECIFICATION);
          default -> UmlRules.CLASSIFIERS;
        };
    var lookup = ComponentRules.lookup(state.snapshot(), state.index());
    var choices =
        choices(
            state,
            e ->
                targets.contains(e.kind())
                    // Associations, transitions, messages and links may loop back to their source.
                    && (kind == ElementKind.ASSOCIATION
                        || kind == ElementKind.TRANSITION
                        || kind == ElementKind.MESSAGE
                        || kind == ElementKind.LINK
                        || !e.id().equals(sourceId))
                    // Messages join lifelines of one interaction.
                    && (kind != ElementKind.MESSAGE || e.ownerId().equals(source.ownerId()))
                    // Flows join nodes of one activity (or nodes outside activities), transitions
                    // vertices of one state machine.
                    && (kind != ElementKind.CONTROL_FLOW && kind != ElementKind.OBJECT_FLOW
                        || Activities.canConnect(lookup, source, e))
                    && (kind != ElementKind.TRANSITION
                        || StateMachines.transitionOwner(lookup, sourceId, e.id()).isPresent())
                    && (kind != ElementKind.CONNECTOR
                        || ComponentRules.connectorOwner(lookup, sourceId, e.id()).isPresent()));
    if (choices.isEmpty() && kind == ElementKind.CONNECTOR) {
      dialogs.error(
          "Cannot create connector",
          "Nothing can be connected to '"
              + source.label()
              + "': a connector joins the ports of a component, the components it owns and their"
              + " ports.");
      return false;
    }
    var target = dialogs.pick(Labels.kind(kind) + " from '" + source.label() + "' to…", choices);
    if (target == null) return false;
    Map<String, Object> properties = new LinkedHashMap<>();
    UUID owner = sourceId; // Every relationship is owned by its source (ADR 0009).
    switch (kind) {
      case GENERALIZATION -> properties.put("generalId", target);
      case INTERFACE_REALIZATION -> properties.put("contractId", target);
      case USAGE -> properties.put("supplierId", target);
      case INCLUDE -> properties.put("additionId", target);
      case EXTEND -> properties.put("extendedCaseId", target);
      case PACKAGE_IMPORT -> properties.put("importedPackageId", target);
      case PACKAGE_MERGE -> properties.put("mergedPackageId", target);
      case DEPLOYMENT -> properties.put("locationId", target);
      case MANIFESTATION -> properties.put("utilizedElementId", target);
      case CONNECTOR, COMMUNICATION_PATH, CONTROL_FLOW, OBJECT_FLOW, TRANSITION ->
          properties.put("targetId", target);
      case MESSAGE -> {
        properties.put("targetId", target);
        DiagramActions.messageInteraction(state, sourceId, target)
            .ifPresent(i -> properties.put("enclosingId", i));
      }
      case LINK -> {
        properties.put("targetId", target);
        DiagramActions.linkAssociation(state, sourceId, target)
            .ifPresent(a -> properties.put("associationId", a));
      }
      case DEPENDENCY -> properties.put("supplierId", target);
      default -> {
        properties.put("ends[0].typeId", sourceId);
        properties.put("ends[1].typeId", target);
      }
    }
    return execute(
        "Cannot create " + Labels.kind(kind).toLowerCase(Locale.ROOT),
        "Create " + Labels.kind(kind),
        List.of(new CreateElement(null, kind, owner, properties, null)));
  }

  /** The nearest package or model strictly containing {@code id}. */
  static UUID enclosingContainer(ModelState state, UUID id) {
    var elements = state.snapshot().elements();
    var current = elements.get(elements.get(id).ownerId());
    var seen = new HashSet<UUID>();
    while (current != null && seen.add(current.id())) {
      if (UmlRules.CONTAINERS.contains(current.kind())) return current.id();
      current = current.ownerId() == null ? null : elements.get(current.ownerId());
    }
    return state.snapshot().modelId();
  }

  /** Previews what a deletion affects, asks for confirmation and deletes in one transaction. */
  public boolean delete(Collection<TreeRef> refs) {
    if (refs.isEmpty() || !workspace.isOpen()) return false;
    var ids = refs.stream().map(TreeRef::id).toList();
    DeletionImpact impact;
    try {
      impact = workspace.session().previewDelete(ids);
    } catch (CommandException e) {
      dialogs.error("Cannot delete", explain(e));
      return false;
    }
    var state = workspace.state();
    var message = new StringBuilder();
    message.append("Delete ");
    message.append(
        refs.size() == 1 ? "'" + displayName(state, ids.getFirst()) + "'" : refs.size() + " items");
    message.append("?\n\nThis also affects:\n");
    int extraElements =
        impact.elements().size() - (int) ids.stream().filter(impact.elements()::contains).count();
    message.append("• ").append(extraElements).append(" owned or connected element(s)\n");
    message.append("• ").append(impact.diagrams().size()).append(" diagram(s)\n");
    message.append("• ").append(impact.views().size()).append(" diagram view(s)\n");
    message
        .append("• ")
        .append(impact.clearedReferences().size())
        .append(" reference(s) cleared\n");
    message.append("\nDeleting a diagram never deletes the elements it shows. You can undo this.");
    if (!dialogs.confirm("Confirm deletion", message.toString())) return false;
    return execute(
        "Cannot delete",
        new Delete(new HashSet<>(ids)).label(),
        List.of(new Delete(new HashSet<>(ids))));
  }

  public boolean duplicate(TreeRef ref) {
    return execute("Cannot duplicate", "Duplicate", List.of(new Duplicate(ref.id(), null)));
  }

  /** Moves elements or diagrams to a new owner in one transaction, explaining invalid moves. */
  public boolean move(Collection<TreeRef> refs, UUID targetId) {
    if (!workspace.isOpen()) return false;
    var reason = MoveCheck.explain(workspace.state(), refs, targetId);
    if (reason.isPresent()) {
      dialogs.error("Cannot move", reason.get());
      return false;
    }
    var moves = refs.stream().map(r -> Move.to(r.id(), targetId)).toList();
    return execute(
        "Cannot move", refs.size() == 1 ? "Move" : "Move " + refs.size() + " items", moves);
  }

  /** Asks for a new owner among the elements that can own every selected item, then moves. */
  public boolean moveTo(Collection<TreeRef> refs) {
    if (refs.isEmpty() || !workspace.isOpen()) return false;
    var state = workspace.state();
    var target =
        dialogs.pick(
            "Move to…", choices(state, e -> MoveCheck.explain(state, refs, e.id()).isEmpty()));
    return target != null && move(refs, target);
  }

  /**
   * Moves an ordered member (attribute, operation, parameter, message, combined fragment, operand)
   * one place up or down among the siblings it is ordered with.
   */
  public boolean reorder(TreeRef ref, boolean up) {
    if (ref.diagram() || !workspace.isOpen()) return false;
    var state = workspace.state();
    var element = state.snapshot().elements().get(ref.id());
    if (!(element instanceof Element.Ordered)) return false;
    // Messages and combined fragments are ordered among the fragments of an interaction or
    // operand; a message is owned by its lifeline but placed by its enclosingId.
    var siblings =
        UmlRules.FRAGMENTS.contains(element.kind())
            ? Interactions.fragments(
                ComponentRules.lookup(state.snapshot(), state.index()),
                ((Element.Ordered) element).orderScope())
            : state.children(element.ownerId()).stream()
                .filter(e -> UmlRules.orderGroup(element.kind()).contains(e.kind()))
                .toList();
    int index = siblings.indexOf(element);
    int other = up ? index - 1 : index + 1;
    if (other < 0 || other >= siblings.size()) return false;
    var placement =
        up ? Placement.before(siblings.get(other).id()) : Placement.after(siblings.get(other).id());
    return execute(
        "Cannot reorder", up ? "Move up" : "Move down", List.of(Move.reorder(ref.id(), placement)));
  }

  /** Elements matching a filter as picker choices, sorted by label then path. */
  public static List<Dialogs.Choice> choices(
      ModelState state, java.util.function.Predicate<Element> filter) {
    var result = new ArrayList<Dialogs.Choice>();
    for (var e : state.snapshot().elements().values())
      if (filter.test(e))
        result.add(
            new Dialogs.Choice(
                e.id(),
                Labels.summary(state, e),
                Labels.kind(e.kind())
                    + (e.ownerId() == null
                        ? ""
                        : " in " + nonEmpty(Labels.path(state, e.ownerId()), "model")),
                Labels.icon(e.kind())));
    result.sort(
        Comparator.comparing((Dialogs.Choice c) -> c.label().toLowerCase(Locale.ROOT))
            .thenComparing(Dialogs.Choice::detail)
            .thenComparing(Dialogs.Choice::id));
    return result;
  }

  private static String nonEmpty(String value, String fallback) {
    return value.isEmpty() ? fallback : value;
  }

  // Helpers.

  public String modelName() {
    if (!workspace.isOpen()) return "";
    var state = workspace.state();
    return state.snapshot().elements().get(state.snapshot().modelId()).label();
  }

  static String displayName(ModelState state, UUID id) {
    var diagram = state.snapshot().diagrams().get(id);
    if (diagram != null) return diagram.name();
    var element = state.snapshot().elements().get(id);
    return element == null ? id.toString() : Labels.summary(state, element);
  }

  /** "Class1", "Class2", …: the first name of that pattern unused among the owner's children. */
  String defaultName(UUID ownerId, ElementKind kind) {
    var base = Labels.kind(kind).replace(" ", "");
    var taken = new HashSet<String>();
    var state = workspace.state();
    if (state != null)
      for (var e : state.children(ownerId)) {
        var name = Labels.name(state, e.id());
        if (name != null) taken.add(name);
      }
    for (int i = 1; ; i++) if (!taken.contains(base + i)) return base + i;
  }

  /** A rejection in user terms: the first problem's message (and how many more there are). */
  static String explain(CommandException e) {
    var problems = e.problems();
    if (problems.isEmpty()) return "The change was rejected.";
    var text = new StringBuilder(problems.getFirst().message());
    if (problems.size() > 1) text.append(" (and ").append(problems.size() - 1).append(" more)");
    return text.append(" [").append(e.code()).append("]").toString();
  }

  private static String message(Exception e) {
    return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
  }

  private void remember(Path dir) {
    settings.addRecent(dir);
    saveSettings();
  }

  private void saveSettings() {
    try {
      settings.save();
    } catch (IOException e) {
      status.accept("Could not save preferences: " + message(e));
    }
  }

  private void run(Runnable action) {
    try {
      action.run();
    } catch (CommandException e) {
      dialogs.error("Change rejected", explain(e));
    } catch (IllegalStateException e) {
      dialogs.error("Not possible now", message(e));
    }
  }
}
