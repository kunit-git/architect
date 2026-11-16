package dev.architect.desktop;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.Editor;
import dev.architect.commands.generic.ProfileRuntime;
import dev.architect.commands.generic.SetValue;
import dev.architect.commands.generic.TextEdits;
import dev.architect.diagrams.profile.Layouts;
import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.Value;
import dev.architect.profile.kerml.KermlProfile;
import dev.architect.profiles.*;
import dev.architect.profiles.model.Snapshot;
import dev.architect.storage.GenericStore;
import java.awt.Toolkit;
import java.awt.event.KeyEvent;
import java.nio.file.Path;
import java.util.*;
import javax.swing.KeyStroke;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A text view in the window (ADR 0018, phase 6): it shows a package's members as text, follows the
 * model while unedited, and applies an edited text as one undoable edit that keeps the identity of
 * what it renames; errors are underlined, listed in Problems and refuse the apply.
 */
class TextViewEditorTest {
  @TempDir Path temp;
  final ScriptedDialogs dialogs = new ScriptedDialogs();
  ProfileModelPanel panel;
  UUID pkg;

  static final String TEXT = "package P { class Vehicle; class Car specializes Vehicle; }";

  Path model() throws Exception {
    var capabilities = KermlProfile.install(Capabilities.none());
    var env =
        Profiles.compile(KermlProfile.bundledPackage(), Repository.empty(), capabilities)
            .environment();
    var initial = Snapshot.create(UUID.randomUUID(), "M", env);
    var seed = new Editor(initial, UUID::randomUUID, 10, Map.of());
    var notation = TextEdits.notation(env).orElseThrow();
    seed.execute(
        TextEdits.edit(
            TextEdits.read(notation, initial, initial.modelId(), TEXT, null, UUID::randomUUID)));
    var s = seed.state().snapshot();
    pkg = s.children(s.modelId()).getFirst().id();
    var dir = temp.resolve("m");
    try (var store = GenericStore.create(dir, s)) {}
    var runtime = new ProfileRuntime(capabilities, Map.of(), Layouts.standard());
    Edt.run(
        () -> {
          panel =
              new ProfileModelPanel(
                  new ProfileModelWorkspace(runtime, -1), dialogs, UserSettings.inMemory());
          panel.projectsOnly = false;
          assertTrue(panel.open(dir));
        });
    return dir;
  }

  Snapshot snapshot() {
    return panel.workspace().state().snapshot();
  }

  UUID named(String name) {
    return snapshot().items().stream()
        .filter(i -> i.values().get("name") instanceof Value.Text t && t.value().equals(name))
        .findFirst()
        .orElseThrow()
        .id();
  }

  TextEditor openTextView() {
    var type =
        snapshot()
            .environment()
            .diagramType(new DiagramTypeId(KermlProfile.NS, "TextView"))
            .orElseThrow();
    dialogs.then("P text");
    panel.createDiagram(pkg, type);
    return (TextEditor) panel.activeView().orElseThrow();
  }

  @Test
  void aRenameAppliedFromTheTextKeepsTheIdentityAndIsOneUndoStep() throws Exception {
    model();
    Edt.run(
        () -> {
          var view = openTextView();
          var vehicle = named("Vehicle");
          assertTrue(view.text().contains("class Car specializes Vehicle;"), view.text());
          assertFalse(view.dirty());
          long revision = panel.workspace().state().revision();

          view.setText(view.text().replace("Vehicle", "Auto"));
          assertTrue(view.dirty());
          view.apply();
          assertEquals(vehicle, named("Auto"), "the renamed class keeps its ID");
          assertEquals(revision + 1, panel.workspace().state().revision());
          assertFalse(view.dirty(), "the applied text is the model's text");
          assertTrue(view.text().contains("class Car specializes Auto;"), view.text());

          // Undo is one step, and the unedited text follows the model.
          panel.workspace().undo();
          assertEquals(vehicle, named("Vehicle"));
          assertTrue(view.text().contains("class Vehicle;"), view.text());
        });
  }

  @Test
  void errorsAreUnderlinedListedInProblemsAndRefuseTheApply() throws Exception {
    model();
    Edt.run(
        () -> {
          var view = openTextView();
          long revision = panel.workspace().state().revision();
          view.setText(view.text().replace("specializes Vehicle", "specializes"));
          view.checkNow();
          assertFalse(view.diagnostics().isEmpty());
          var problems = panel.problemsPanel();
          problems.awaitFindings();
          boolean listed = false;
          for (int row = 0; row < problems.shownCount(); row++)
            listed |= problems.category(row) == ProblemsPanel.Category.TEXT;
          assertTrue(listed, problems.summary());

          view.apply();
          assertEquals(revision, panel.workspace().state().revision(), "nothing was applied");
          assertTrue(view.dirty(), "the text is kept for fixing");

          // An unknown name is an error too.
          view.setText(view.text().replace("specializes", "specializes Bus"));
          view.apply();
          assertEquals(revision, panel.workspace().state().revision());
        });
  }

  @Test
  void deletionsAreConfirmedAndTheCaretFollowsTheSelection() throws Exception {
    model();
    Edt.run(
        () -> {
          var view = openTextView();
          var car = named("Car");
          view.reveal(car);
          assertEquals(List.of(car), view.selectedItems());

          var shorter = view.text().replace("class Car specializes Vehicle;", "");
          view.setText(shorter);
          dialogs.then(false);
          view.apply();
          assertTrue(dialogs.asked.getLast().contains("Car"), dialogs.asked.getLast());
          assertTrue(snapshot().item(car).isPresent(), "a declined deletion changes nothing");
          dialogs.then(true);
          view.apply();
          assertTrue(snapshot().item(car).isEmpty());
        });
  }

  @Test
  void aModelChangeUnderEditedTextOffersReloadOrReapply() throws Exception {
    model();
    Edt.run(
        () -> {
          var view = openTextView();
          var car = named("Car");
          view.setText(view.text().replace("class Vehicle;", "class Vehicle;\n    class Bus;"));
          // The model changes elsewhere: the car is renamed.
          panel
              .workspace()
              .execute(
                  "Rename",
                  List.of(
                      new SetValue(
                          car,
                          dev.architect.model.generic.ValuePath.of("name"),
                          new Value.Text("Van"))));
          assertFalse(view.bannerText().isEmpty());
          assertTrue(view.text().contains("class Bus;"), "the edits are kept");

          // Re-apply merges the edits into the new text.
          view.reapply();
          assertEquals("", view.bannerText());
          assertFalse(view.dirty());
          assertTrue(view.text().contains("class Van"), view.text());
          assertTrue(view.text().contains("class Bus;"), view.text());
          named("Bus");
          assertEquals(car, named("Van"));
        });
  }

  @Test
  void applyIsCtrlEnterAndSaveStaysTheModels() throws Exception {
    model();
    Edt.run(
        () -> {
          var view = openTextView();
          int menu = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
          var inputs = view.area.getInputMap();
          assertEquals(
              "architect-apply-text", inputs.get(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, menu)));
          assertNull(inputs.get(KeyStroke.getKeyStroke(KeyEvent.VK_S, menu)));
        });
  }

  @Test
  void theMergeCarriesEditsOverChangesElsewhere() {
    var base = "a\nb\nc\nd\n";
    assertEquals(
        new TextMerge.Result("a\nB\nc\nD\n", List.of()),
        TextMerge.merge(base, "a\nB\nc\nd\n", "a\nb\nc\nD\n"));
    assertEquals(
        new TextMerge.Result("a\nx\nb\nc\nd\ny\n", List.of()),
        TextMerge.merge(base, "a\nx\nb\nc\nd\n", "a\nb\nc\nd\ny\n"));
    var conflict = TextMerge.merge(base, "a\nB\nc\nd\n", "a\nX\nc\nd\n");
    assertEquals(List.of(2), conflict.conflicts());
    assertEquals(new TextMerge.Result("a\nb\n", List.of()), TextMerge.merge(base, base, "a\nb\n"));
    // An insertion next to a change elsewhere merges; two insertions at one place conflict.
    assertEquals(
        new TextMerge.Result("a\nx\nB\nc\nd\n", List.of()),
        TextMerge.merge(base, "a\nx\nb\nc\nd\n", "a\nB\nc\nd\n"));
    assertEquals(
        List.of(2), TextMerge.merge(base, "a\nx\nb\nc\nd\n", "a\ny\nb\nc\nd\n").conflicts());
  }
}
