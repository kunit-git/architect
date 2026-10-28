package dev.architect.desktop;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.ProfileRuntime;
import dev.architect.diagrams.Pt;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value.*;
import dev.architect.model.generic.ValuePath;
import dev.architect.profiles.*;
import dev.architect.storage.GenericReader;
import dev.architect.testkit.DirectoryContents;
import dev.architect.testkit.TestProfiles;
import java.nio.file.*;
import java.util.*;
import javax.swing.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The independent services profile end to end in the desktop (PLAN_PROFILE.md milestone 3): a new
 * model selecting the profile, palette tools binding their inputs from clicks, nesting drops with
 * their declared ownership effect, generated property forms, undo, SVG export, and the saved model
 * reopened from a copy without the profile folder. No step names a services stereotype in UI code.
 */
class ProfileModelPanelTest {
  @TempDir Path temp;
  final ScriptedDialogs dialogs = new ScriptedDialogs();

  ProfileModelPanel panel() {
    return new ProfileModelPanel(new ProfileModelWorkspace(ProfileRuntime.standard()), dialogs);
  }

  static DiagramType.Tool tool(ProfileModelCanvas canvas, String id) {
    return canvas.scene().type().palette().stream()
        .flatMap(g -> g.tools().stream())
        .filter(t -> t.id().equals(id))
        .findFirst()
        .orElseThrow();
  }

  static UUID itemNamed(ProfileModelPanel panel, String name) {
    return panel.workspace().state().snapshot().items().stream()
        .filter(i -> i.get("name").equals(Optional.of(new Text(name))))
        .map(Item::id)
        .findFirst()
        .orElseThrow(() -> new AssertionError("no item " + name));
  }

  static UUID viewOf(ProfileModelCanvas canvas, UUID item) {
    return canvas.scene().viewsOf(item).getFirst();
  }

  static Pt centre(ProfileModelCanvas canvas, UUID item) {
    return canvas.scene().node(viewOf(canvas, item)).orElseThrow().bounds().center();
  }

  @Test
  void referenceCollectionsPickTargetsAndSupportCancelUndoAndReopen() throws Exception {
    var dir = temp.resolve("references");
    try (var store =
        dev.architect.storage.GenericStore.create(
            dir, dev.architect.testkit.ServicesModel.build())) {}
    var ledger = dev.architect.testkit.ServicesModel.LEDGER;
    var invoices = dev.architect.testkit.ServicesModel.INVOICES;
    Edt.run(
        () -> {
          var panel = panel();
          try {
            assertTrue(panel.open(dir));
            panel.form().show(ledger);
            var before = panel.workspace().state().revision();
            dialogs.then(ScriptedDialogs.NULL);
            ((JButton) panel.form().editor("consumes+").orElseThrow()).doClick();
            assertEquals(before, panel.workspace().state().revision());
            dialogs.then(
                (java.util.function.Function<List<Dialogs.Choice>, UUID>)
                    choices -> {
                      assertEquals(
                          List.of(invoices), choices.stream().map(Dialogs.Choice::id).toList());
                      return invoices;
                    });
            ((JButton) panel.form().editor("consumes+").orElseThrow()).doClick();
            var expected = new Many(List.of(new Ref(invoices)));
            assertEquals(
                Optional.of(expected),
                panel.workspace().state().snapshot().item(ledger).orElseThrow().get("consumes"));
            panel.workspace().undo();
            assertTrue(
                panel
                    .workspace()
                    .state()
                    .snapshot()
                    .item(ledger)
                    .orElseThrow()
                    .get("consumes")
                    .isEmpty());
            panel.workspace().redo();
            assertTrue(panel.save());
            assertTrue(panel.closeModel());
            assertTrue(panel.open(dir));
            assertEquals(
                Optional.of(expected),
                panel.workspace().state().snapshot().item(ledger).orElseThrow().get("consumes"));
          } finally {
            panel.workspace().close();
          }
        });
  }

  @Test
  void aCustomProfileModelIsBuiltDrawnEditedAndReopenedOffline() throws Exception {
    var dir = temp.resolve("landscape");
    var exported = temp.resolve("map.svg");
    var copy = temp.resolve("elsewhere").resolve("landscape");
    Edt.run(
        () -> {
          var panel = panel();
          var titles = new ArrayList<String>();
          panel.setTitleListener(titles::add);
          dialogs.then(TestProfiles.servicesDir(), dir, "Landscape");
          assertTrue(panel.newModel(), dialogs.asked.toString());
          assertFalse(panel.workspace().session().isDirty(), "the new model is saved");
          assertTrue(titles.getLast().contains("Services 1.0.0"), titles.getLast());
          var canvas = panel.activeCanvas().orElseThrow();
          assertEquals("Service map", canvas.scene().diagram().name());

          // Palette tools bind their inputs from clicks; the diagram's owner needs no click.
          canvas.useTool(tool(canvas, "team"));
          canvas.toolClick(new Pt(40, 40));
          var payments = itemNamed(panel, "Team");
          panel.form().set(ValuePath.of("name"), new Text("Payments"));
          canvas.useTool(tool(canvas, "service"));
          canvas.toolClick(new Pt(900, 900));
          assertTrue(panel.status().contains("not accepted"), panel.status());
          canvas.toolClick(new Pt(60, 90));
          var billing = itemNamed(panel, "Service");
          assertEquals(
              payments, panel.workspace().state().snapshot().item(billing).orElseThrow().ownerId());
          assertEquals(
              Optional.of(viewOf(canvas, payments)),
              canvas.scene().parent(viewOf(canvas, billing)),
              "drawn inside the team it was created in");
          panel.form().show(billing);
          panel.form().set(ValuePath.of("name"), new Text("Billing"));
          canvas.useTool(tool(canvas, "service"));
          canvas.toolClick(new Pt(240, 90));
          var ledger = itemNamed(panel, "Service");
          panel.form().show(ledger);
          panel.form().set(ValuePath.of("name"), new Text("Ledger"));

          // A connection tool takes two clicks; its line is drawn between the shapes.
          canvas.useTool(tool(canvas, "dependsOn"));
          assertTrue(panel.status().contains("client"), panel.status());
          canvas.toolClick(centre(canvas, billing));
          canvas.toolClick(centre(canvas, ledger));
          var dependency =
              panel.workspace().state().snapshot().items().stream()
                  .filter(i -> i.stereotype().name().equals("DependsOn"))
                  .findFirst()
                  .orElseThrow();
          assertEquals(billing, dependency.ownerId(), "owned by its client");
          assertEquals(1, canvas.scene().edges().size());

          // Keyboard creation binds the same inputs from the selection.
          canvas.select(List.of(viewOf(canvas, billing), viewOf(canvas, ledger)));
          canvas.createFromSelection(tool(canvas, "bus"));
          var bus =
              panel.workspace().state().snapshot().items().stream()
                  .filter(i -> i.stereotype().name().equals("Bus"))
                  .findFirst()
                  .orElseThrow(() -> new AssertionError(panel.status()));
          assertEquals(1, canvas.scene().viewsOf(bus.id()).size(), "the bus is drawn");
          assertEquals(2, canvas.scene().edges().size());

          // The generated form edits structured members.
          panel.form().show(billing);
          var port = (JTextField) panel.form().editor("endpoints[0].port").orElseThrow();
          assertEquals("8080", port.getText());
          port.setText("9443");
          port.postActionEvent();
          ((JButton) panel.form().editor("endpoints+").orElseThrow()).doClick();
          var endpoints =
              (Many)
                  panel
                      .workspace()
                      .state()
                      .snapshot()
                      .item(billing)
                      .orElseThrow()
                      .get("endpoints")
                      .orElseThrow();
          assertEquals(2, endpoints.values().size());
          assertEquals(Int.of(9443), ((Struct) endpoints.values().getFirst()).fields().get("port"));
          panel.form().set(ValuePath.parse("endpoints[1].port"), Int.of(9443));
          assertTrue(
              panel.form().problemText().contains("DUPLICATE_PORT"),
              "the profile's structural rule rejects a port used twice: "
                  + panel.form().problemText());

          // Dropping a service into another team moves it there, as the nesting declares.
          canvas.select(List.of());
          canvas.useTool(tool(canvas, "team"));
          canvas.toolClick(new Pt(600, 40));
          var platform = itemNamed(panel, "Team");
          var target = centre(canvas, platform);
          var start = centre(canvas, ledger);
          canvas.press(start, false);
          canvas.drag(target);
          canvas.release(target);
          assertEquals(
              platform, panel.workspace().state().snapshot().item(ledger).orElseThrow().ownerId());
          assertEquals(
              Optional.of(viewOf(canvas, platform)), canvas.scene().parent(viewOf(canvas, ledger)));
          panel.workspace().undo();
          assertEquals(
              payments, panel.workspace().state().snapshot().item(ledger).orElseThrow().ownerId());
          panel.workspace().redo();

          // Tree, problems and profile information come from the profile.
          assertTrue(
              panel
                  .tree()
                  .labels()
                  .containsAll(List.of("Landscape", "Payments", "Billing", "Service map")));
          var info = panel.profileText(panel.workspace().state().snapshot());
          assertTrue(info.contains("com.example.services"), info);
          assertTrue(info.contains(panel.workspace().state().environment()), info);
          panel.tree().select(panel.workspace().state().snapshot().modelId());
          var creation = panel.creationItems().stream().map(JMenuItem::getText).toList();
          assertTrue(
              creation.containsAll(List.of("New Team", "New Topic", "New Service map Diagram…")),
              creation.toString());

          dialogs.then(exported);
          panel.exportSvg();
          assertTrue(panel.save());
          assertTrue(panel.closeModel());
        });
    var svg = Files.readString(exported);
    assertTrue(svg.contains("<title>Service Billing, tier core</title>"), svg);

    // Another installation: a copy of the model alone, without the profile folder.
    DirectoryContents.copy(dir, copy);
    Files.walk(copy.resolve(".architect-local"))
        .sorted(Comparator.reverseOrder())
        .forEach(p -> p.toFile().delete());
    var load = GenericReader.load(copy);
    assertTrue(load.writable(), load.diagnostics().toString());
    Edt.run(
        () -> {
          var panel = panel();
          assertTrue(panel.open(copy), dialogs.asked.toString());
          var canvas = panel.activeCanvas().orElseThrow();
          assertEquals(4, canvas.scene().nodes().size());
          assertEquals(2, canvas.scene().edges().size());
          assertEquals(List.of(), canvas.scene().problems());
          assertTrue(panel.tree().labels().contains("Billing"));
          assertTrue(panel.closeModel());
        });
  }

  @Test
  void aDraftProfileIsValidatedAndPreviewedInATemporaryModel() throws Exception {
    Edt.run(
        () -> {
          var panel = panel();
          dialogs.then(TestProfiles.servicesDir());
          panel.validateProfile();
          assertEquals("Profile is valid", dialogs.last().substring("text shown: ".length()));
          assertTrue(dialogs.shownTexts.getLast().contains("is valid"));

          dialogs.then(TestProfiles.servicesDir());
          panel.previewProfile();
          assertTrue(panel.workspace().isOpen());
          var preview = panel.workspace().session().root();
          assertTrue(
              dialogs.shownTexts.getLast().contains("dependsOn: ran"),
              dialogs.shownTexts.getLast());
          assertFalse(panel.activeCanvas().orElseThrow().scene().nodes().isEmpty());
          assertTrue(panel.closeModel());
          assertFalse(Files.exists(preview), "the preview folder is deleted when closed");
        });
  }

  @Test
  void aBrokenProfileIsReportedAndNoModelIsCreated() throws Exception {
    var broken = temp.resolve("broken");
    DirectoryContents.copy(TestProfiles.servicesDir(), broken);
    Files.writeString(
        broken.resolve("assets/cloud.svg"), "<svg viewBox='0 0 1 1'><text>x</text></svg>");
    Edt.run(
        () -> {
          var panel = panel();
          dialogs.then(broken);
          assertFalse(panel.newModel());
          assertTrue(
              dialogs.shownTexts.getLast().contains("UNSUPPORTED_SYMBOL"),
              dialogs.shownTexts.getLast());
          assertFalse(panel.workspace().isOpen());
        });
  }
}
