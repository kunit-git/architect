package dev.architect.desktop;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.profile.uml.UmlSamples;
import dev.architect.project.Project;
import dev.architect.storage.ModelLayout;
import dev.architect.testkit.DirectoryContents;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The window works on projects (docs/projects.md): a new project, models created in it or imported
 * into it, a model folder outside any project offered for import, and models opened from the
 * project.
 */
class ProjectWindowTest {
  @TempDir Path temp;
  ScriptedDialogs dialogs;
  UserSettings settings;
  ProfileModelPanel panel;
  final List<String> titles = new ArrayList<>();

  @BeforeEach
  void setUp() throws Exception {
    dialogs = new ScriptedDialogs();
    settings = UserSettings.load(temp.resolve("config"));
    Edt.run(
        () -> {
          panel = UmlWindows.panel(dialogs, settings);
          panel.projectsOnly = true;
          panel.setTitleListener(titles::add);
        });
  }

  @AfterEach
  void tearDown() throws Exception {
    Edt.run(() -> panel.workspace().close());
  }

  /** The agent settings the window keeps, beside the user's other settings. */
  dev.architect.mcp.AgentStore agentStore() {
    return dev.architect.mcp.AgentStore.at(settings.file().getParent());
  }

  String storedAgentSettings() throws java.io.IOException {
    var text = new StringBuilder();
    try (var files = Files.list(settings.file().getParent().resolve("agents"))) {
      for (var f : files.toList()) text.append(Files.readString(f));
    }
    return text.toString();
  }

  /** Settings as an earlier version left them in the project folder, with access on. */
  static void legacyAgentSettings(Path root, int port, String client) throws java.io.IOException {
    var file = dev.architect.mcp.ProjectAgents.legacyFile(root);
    Files.createDirectories(file.getParent());
    Files.writeString(
        file,
        """
        {"formatVersion": 1, "port": %d, "enabled": true, "clients": [{"id": "0a1b2c3d",
         "name": "%s", "mode": "read-write", "active": true, "credentialSha256": "%s",
         "added": "2026-11-17T10:00:00Z"}]}
        """
            .formatted(port, client, "b".repeat(64)));
  }

  static Path real(Path p) throws java.io.IOException {
    return p.toRealPath();
  }

  String modelName() {
    var s = panel.workspace().state().snapshot();
    return UmlWindows.name(s, s.modelId());
  }

  @Test
  void aProjectCollectsNewAndImportedModels() throws Exception {
    var dir = temp.resolve("demo");
    dialogs.then(dir, "Demo");
    Edt.run(() -> assertTrue(panel.newProject(), dialogs.asked.toString()));
    assertEquals("Demo", panel.project().name());
    assertFalse(panel.workspace().isOpen(), "a new project has no model yet");
    assertEquals(dir.toAbsolutePath().normalize(), settings.recentProjects().getFirst());

    // New model: a name and the bundled UML from the drop-down, in one dialog.
    dialogs.then(
        (java.util.function.Function<List<String>, Dialogs.NewModel>)
            profiles -> {
              assertEquals("Profile folder…", profiles.getLast(), profiles.toString());
              assertEquals(
                  profiles.subList(0, profiles.size() - 1).stream()
                      .sorted(String.CASE_INSENSITIVE_ORDER)
                      .toList(),
                  profiles.subList(0, profiles.size() - 1),
                  "bundled profiles are alphabetical");
              for (int i = 0; i < profiles.size(); i++)
                if (profiles.get(i).startsWith("UML")) return new Dialogs.NewModel("Orders", i);
              throw new AssertionError("no bundled UML: " + profiles);
            });
    Edt.run(() -> assertTrue(panel.newModel(), dialogs.asked.toString()));
    assertEquals("Orders", modelName());
    assertFalse(panel.workspace().session().isDirty(), "the new model is saved");
    assertTrue(titles.getLast().endsWith("— Demo — Architect"), titles.getLast());
    assertTrue(real(panel.workspace().session().root()).startsWith(real(dir.resolve("models"))));

    // A model folder outside the project is offered for import, never opened in place.
    var outside = UmlWindows.shop(temp.resolve("outside/shop"));
    dialogs.then(-1);
    Edt.run(() -> assertFalse(panel.open(outside)));
    assertTrue(dialogs.last().startsWith("choose: Model outside a project"), dialogs.last());
    dialogs.then(0);
    Edt.run(() -> assertTrue(panel.open(outside), dialogs.asked.toString()));
    assertEquals("Shop", modelName());
    assertEquals(real(dir.resolve("models/shop")), real(panel.workspace().session().root()));
    assertEquals(2, Project.open(dir).models().size());

    Edt.run(
        () -> {
          var rows = panel.projectPanel().rowsText();
          assertTrue(rows.contains("Models (2)"), rows.toString());
          assertTrue(rows.stream().anyMatch(r -> r.startsWith("Orders  —  UML")), rows.toString());
        });

    // Open Model lists the project's models (by name).
    dialogs.then(0);
    Edt.run(() -> assertTrue(panel.openModel()));
    assertTrue(dialogs.last().startsWith("choose: Open model"), dialogs.last());
    assertEquals("Orders", modelName());
  }

  @Test
  void aModelIsRemovedFromTheProjectDeletedOrMovedOut() throws Exception {
    var project = Project.create(temp.resolve("p"), "P");
    var shop =
        project.importModel(UmlWindows.shop(temp.resolve("src/shop")), UmlSamples.capabilities());
    shop.project().createModel("Orders", UmlSamples.environment());
    var shopFolder = shop.project().folder(shop.model());
    Edt.run(() -> assertTrue(panel.open(shopFolder)));
    assertTrue(panel.workspace().isOpen());

    int shopIndex = Project.open(project.root()).models().indexOf(shop.model());
    // Cancelled at the second question: nothing changes.
    dialogs.then(List.of(shopIndex), 2);
    Edt.run(() -> assertFalse(panel.removeModelFromProject()));
    assertEquals(2, Project.open(project.root()).models().size());

    // The open model is closed and its folder deleted.
    dialogs.then(List.of(shopIndex), 0);
    Edt.run(() -> assertTrue(panel.removeModelFromProject(), dialogs.asked.toString()));
    assertTrue(dialogs.asked.stream().anyMatch(q -> q.startsWith("choose many: Remove models")));
    assertFalse(panel.workspace().isOpen());
    assertFalse(Files.exists(shopFolder));
    assertEquals(1, panel.project().models().size());
    Edt.run(() -> assertTrue(panel.projectPanel().rowsText().contains("Models (1)")));

    // The other is moved out of the project.
    var out = temp.resolve("moved");
    Files.createDirectories(out);
    var left = panel.project().models().getFirst();
    dialogs.then(List.of(0), 1, out);
    Edt.run(() -> assertTrue(panel.removeModelFromProject(), dialogs.asked.toString()));
    assertTrue(panel.project().models().isEmpty());
    assertTrue(
        Files.isRegularFile(
            out.resolve(Path.of(left.path()).getFileName().toString())
                .resolve(dev.architect.storage.ModelLayout.MANIFEST)));
    assertFalse(Files.exists(project.root().resolve(left.path())));
  }

  /** The labels of the containment tree's context menu, with "-" for disabled ones. */
  List<String> treeMenuItems() {
    var out = new ArrayList<String>();
    for (var c : panel.treeMenu().getComponents())
      if (c instanceof javax.swing.JMenuItem i) out.add((i.isEnabled() ? "" : "-") + i.getText());
    return out;
  }

  @Test
  void aModelRowInTheTreeOffersModelCommandsNotElementOnes() throws Exception {
    var project = Project.create(temp.resolve("p"), "P");
    var shop =
        project.importModel(UmlWindows.shop(temp.resolve("src/shop")), UmlSamples.capabilities());
    var shopFolder = shop.project().folder(shop.model());
    Edt.run(() -> assertTrue(panel.open(shopFolder)));
    Edt.run(
        () -> {
          var snapshot = panel.workspace().state().snapshot();
          panel.navigate(snapshot.modelId());
          assertEquals(List.of("Close Model", "Export Model…", "Delete Model…"), treeMenuItems());

          // An element row keeps the editing commands.
          panel.navigate(snapshot.children(snapshot.modelId()).getFirst().id());
          var items = treeMenuItems();
          assertTrue(items.contains("Rename…"), items.toString());
          assertFalse(items.contains("Close Model"), items.toString());
        });

    // Deleting from the model row removes that model, asking only how.
    dialogs.then(0);
    Edt.run(
        () -> {
          panel.navigate(panel.workspace().state().snapshot().modelId());
          for (var c : panel.treeMenu().getComponents())
            if (c instanceof javax.swing.JMenuItem i && i.getText().equals("Delete Model…"))
              i.doClick();
        });
    assertFalse(dialogs.asked.stream().anyMatch(q -> q.startsWith("choose many:")));
    assertFalse(panel.workspace().isOpen());
    assertFalse(Files.exists(shopFolder));
    assertTrue(panel.project().models().isEmpty());
  }

  @Test
  void severalModelsAreRemovedAtOnce() throws Exception {
    var project = Project.create(temp.resolve("p"), "P");
    var shop =
        project.importModel(UmlWindows.shop(temp.resolve("src/shop")), UmlSamples.capabilities());
    shop.project().createModel("Orders", UmlSamples.environment());
    shop.project().createModel("Billing", UmlSamples.environment());
    var shopFolder = shop.project().folder(shop.model());
    Edt.run(() -> assertTrue(panel.open(shopFolder)));
    var models = Project.open(project.root()).models();
    assertEquals(3, models.size());
    int shopIndex = models.indexOf(shop.model());
    int other = shopIndex == 0 ? 1 : 0;

    // Nothing checked: nothing happens.
    dialogs.then(List.of());
    Edt.run(() -> assertFalse(panel.removeModelFromProject()));
    assertEquals(3, Project.open(project.root()).models().size());

    dialogs.then(List.of(Math.min(shopIndex, other), Math.max(shopIndex, other)), 0);
    Edt.run(() -> assertTrue(panel.removeModelFromProject(), dialogs.asked.toString()));
    assertTrue(
        dialogs.asked.stream().anyMatch(q -> q.contains("Delete Their Folders")),
        dialogs.asked.toString());
    assertFalse(panel.workspace().isOpen());
    assertFalse(Files.exists(shopFolder));
    assertEquals(1, panel.project().models().size());
    assertEquals(1, Project.open(project.root()).models().size());
  }

  @Test
  void aBlockedUpgradeIsMappedByAnsweringQuestions() throws Exception {
    var caps = UmlSamples.capabilities();
    var source = temp.resolve("outside/landscape");
    try (var store =
        dev.architect.storage.GenericStore.create(
            source, dev.architect.testkit.ServicesModel.build())) {}
    var project = Project.create(temp.resolve("p"), "P").importModel(source, caps).project();
    // 2.0.0 renames the tier to layer: the landscape's services block the upgrade.
    var v2 = temp.resolve("services-2.0.0");
    dev.architect.testkit.DirectoryContents.copy(
        dev.architect.testkit.TestProfiles.servicesDir(), v2);
    try (var walk = Files.walk(v2)) {
      for (var f : walk.filter(Files::isRegularFile).toList()) {
        var text = Files.readString(f);
        var next =
            text.replace("\"packageVersion\": \"1.0.0\"", "\"packageVersion\": \"2.0.0\"")
                .replace("tier", "layer");
        if (!next.equals(text)) Files.writeString(f, next);
      }
    }
    project.addProfile(v2, caps);
    var model = project.folder(project.models().getFirst());
    Edt.run(() -> assertTrue(panel.open(model)));
    Edt.run(() -> assertTrue(panel.bannerText().contains("version 2.0.0 is available")));

    var shown = new ArrayList<List<String>>();
    dialogs.then(
        (java.util.function.Function<javax.swing.JComponent, Integer>)
            c -> {
              var mapping = (MappingPanel) c;
              shown.add(mapping.questions());
              assertTrue(
                  mapping.answer("of Service.tier", "layer"), mapping.questions().toString());
              return 0; // Check
            },
        (java.util.function.Function<javax.swing.JComponent, Integer>)
            c -> {
              shown.add(((MappingPanel) c).questions());
              return 0; // Upgrade, now offered first
            });
    Edt.run(() -> panel.reviewUpgrade());
    assertTrue(
        dialogs.asked.contains("panel: Upgrade needs a mapping [Check, Save Mapping…, Cancel]"),
        dialogs.asked.toString());
    assertEquals(
        "panel: Upgrade needs a mapping [Upgrade, Check, Save Mapping…, Cancel]", dialogs.last());
    assertTrue(
        shown.getFirst().stream().anyMatch(q -> q.contains("value(s) of Service.tier")),
        shown.toString());
    var s = panel.workspace().state().snapshot();
    assertEquals("2.0.0", s.manifest().version().toString());
    assertEquals(
        new dev.architect.model.generic.Value.Literal("core"),
        s.item(dev.architect.testkit.ServicesModel.BILLING)
            .orElseThrow()
            .get("layer")
            .orElseThrow());
    assertTrue(panel.workspace().session().isDirty(), "saved only when the user saves");
  }

  @Test
  void openingAProjectOrAModelInsideItSetsTheProject() throws Exception {
    var project = Project.create(temp.resolve("p"), "Shop project");
    var imported =
        project.importModel(UmlWindows.shop(temp.resolve("src/shop")), UmlSamples.capabilities());
    var model = imported.project().folder(imported.model());

    Edt.run(() -> assertTrue(panel.open(project.root())));
    assertEquals("Shop project", panel.project().name());
    assertFalse(panel.workspace().isOpen());
    Edt.run(() -> assertTrue(panel.projectPanel().rowsText().contains("Models (1)")));

    Edt.run(() -> assertTrue(panel.workspace().isOpen() || panel.open(model)));
    assertEquals("Shop", modelName());
    assertEquals(project.root(), panel.project().root());

    // From a fresh window, opening the model folder opens it within its project.
    Edt.run(() -> panel.workspace().close());
    Edt.run(
        () -> {
          panel = UmlWindows.panel(dialogs, settings);
          panel.projectsOnly = true;
          assertTrue(panel.open(model));
          assertEquals("Shop project", panel.project().name());
        });

    assertEquals(project.root(), settings.recentProjects().getFirst(), "the project is remembered");
  }

  @Test
  void importingIntoANewProjectFromAStandaloneFolder() throws Exception {
    var outside = UmlWindows.orders(temp.resolve("orders"));
    var dir = temp.resolve("new");
    // "Import into a new project…", then the new project's folder and name.
    dialogs.then(0, dir, "Fresh");
    Edt.run(() -> assertTrue(panel.open(outside), dialogs.asked.toString()));
    assertEquals("Fresh", panel.project().name());
    assertTrue(real(panel.workspace().session().root()).startsWith(real(dir)));
    assertTrue(Files.exists(outside.resolve("architect-model.json")), "the source stays");
  }

  @Test
  void aNewProfileVersionIsAddedAndEveryModelOfItUpgraded() throws Exception {
    var caps = UmlSamples.capabilities();
    var source = temp.resolve("outside/landscape");
    try (var store =
        dev.architect.storage.GenericStore.create(
            source, dev.architect.testkit.ServicesModel.build())) {}
    var project = Project.create(temp.resolve("p"), "Services");
    project = project.importModel(source, caps).project();
    project = project.createModel("Empty", dev.architect.testkit.TestProfiles.services()).project();
    var v11 = temp.resolve("services-1.1.0");
    dev.architect.testkit.DirectoryContents.copy(
        dev.architect.testkit.TestProfiles.servicesDir(), v11);
    var manifest = v11.resolve("profile.json");
    Files.writeString(
        manifest,
        Files.readString(manifest)
            .replace("\"packageVersion\": \"1.0.0\"", "\"packageVersion\": \"1.1.0\""));
    var root = project.root();
    var landscape = root.resolve("models/shop-landscape");

    Edt.run(() -> assertTrue(panel.open(landscape)));
    dialogs.then(v11);
    Edt.run(() -> assertTrue(panel.addProfileVersion()));
    assertEquals(2, panel.project().profiles().repository().all().size());
    Edt.run(
        () -> assertTrue(panel.bannerText().contains("1.1.0 is available"), panel.bannerText()));

    // The only profile, then the Upgrade button.
    dialogs.then(0, 0);
    Edt.run(() -> assertTrue(panel.upgradeProfileModels(), dialogs.asked.toString()));
    assertTrue(
        dialogs.asked.stream()
            .anyMatch(q -> q.startsWith("panel: Upgrade models [Upgrade 2 model(s)")),
        dialogs.asked.toString());
    for (var m : Project.open(root).models())
      assertEquals(
          "1.1.0",
          dev.architect.storage.GenericReader.load(Project.open(root).folder(m), caps)
              .snapshot()
              .manifest()
              .version()
              .toString(),
          m.path());
    assertEquals("Shop landscape", modelName(), "the open model is reopened");
    assertEquals("1.1.0", panel.workspace().state().snapshot().manifest().version().toString());
  }

  /** A model adopts an extension of its profile from the library and drops it (PX1). */
  @Test
  void changeProfileAdoptsAndDropsAnExtensionFromTheLibrary() throws Exception {
    var caps = UmlSamples.capabilities();
    var source = temp.resolve("outside/landscape");
    try (var store =
        dev.architect.storage.GenericStore.create(
            source, dev.architect.testkit.ServicesModel.build())) {}
    var project = Project.create(temp.resolve("p"), "Services");
    project = project.importModel(source, caps).project();
    var plus = temp.resolve("services-plus");
    Files.createDirectories(plus.resolve("stereotypes"));
    Files.writeString(
        plus.resolve("profile.json"),
        """
        {"id": "com.example.servicesplus", "label": "Services plus", "packageVersion": "1.0.0",
         "schemaVersion": 1, "license": "CC0-1.0", "description": "An extension of services.",
         "dependencies": [{"id": "com.example.services", "version": "1.0.0"}],
         "rootStereotype": "com.example.services:Landscape",
         "files": {"stereotypes": ["stereotypes/microservice.json"], "diagrams": [],
                   "rules": [], "notation": [], "assets": [], "examples": []}}
        """);
    Files.writeString(
        plus.resolve("stereotypes/microservice.json"),
        """
        {"id": "Microservice", "label": "Microservice",
         "specializes": ["com.example.services:Service"]}
        """);
    project.addProfile(plus, caps);
    var landscape = project.root().resolve("models/shop-landscape");
    Edt.run(() -> assertTrue(panel.open(landscape)));

    dialogs.then(0, 0);
    Edt.run(() -> panel.changeProfile());
    assertTrue(
        dialogs.asked.stream().anyMatch(q -> q.contains("extends this model's profile")),
        dialogs.asked.toString());
    assertEquals(
        "com.example.servicesplus",
        panel.workspace().state().snapshot().manifest().profile().value());

    dialogs.then(0, 0);
    Edt.run(() -> panel.changeProfile());
    assertTrue(
        dialogs.asked.stream().anyMatch(q -> q.contains("this model's profile extends it")),
        dialogs.asked.toString());
    assertEquals(
        "com.example.services", panel.workspace().state().snapshot().manifest().profile().value());
  }

  @Test
  void aModelReferencesAnotherModelsElementAndItsDeletionShowsTheImpact() throws Exception {
    var caps = UmlSamples.capabilities();
    var source = temp.resolve("outside/landscape");
    try (var store =
        dev.architect.storage.GenericStore.create(
            source, dev.architect.testkit.ServicesModel.build())) {}
    var project = Project.create(temp.resolve("p"), "Services");
    project = project.importModel(source, caps).project();
    var b = project.createModel("Search", dev.architect.testkit.TestProfiles.services());
    project = b.project();
    UUID service;
    try (var session = dev.architect.commands.generic.Session.open(project.folder(b.model()))) {
      var root = session.state().snapshot().modelId();
      var team =
          session
              .execute(
                  new dev.architect.commands.generic.CreateItem(
                      dev.architect.testkit.ServicesModel.stereotype("Team"),
                      root,
                      Map.of("name", new dev.architect.model.generic.Value.Text("Search"))))
              .created()
              .getFirst();
      service =
          session
              .execute(
                  new dev.architect.commands.generic.CreateItem(
                      dev.architect.testkit.ServicesModel.stereotype("Service"),
                      team,
                      Map.of("name", new dev.architect.model.generic.Value.Text("Indexer"))))
              .created()
              .getFirst();
      session.save();
    }
    var payments = dev.architect.testkit.ServicesModel.PAYMENTS;
    var search = project.folder(b.model());
    var landscape = project.root().resolve("models/shop-landscape");

    Edt.run(() -> assertTrue(panel.open(search)));
    Edt.run(
        () -> {
          panel.navigate(service);
          var targets =
              panel.form().foreignTargets(dev.architect.model.generic.ValuePath.of("onCall"));
          assertTrue(
              targets.stream()
                  .anyMatch(
                      t ->
                          t.id().equals(payments)
                              && t.label().equals("Payments — Shop landscape ↗")),
              targets.toString());
          assertTrue(
              targets.stream().noneMatch(t -> t.label().startsWith("Billing")),
              "only teams fit the on-call reference");
          panel
              .form()
              .set(
                  dev.architect.model.generic.ValuePath.of("onCall"),
                  new dev.architect.model.generic.Value.Ref(payments));
          assertEquals(
              List.of(),
              panel.workspace().state().structuralFindings(),
              "valid against the other model");
          assertTrue(panel.save());
        });

    Edt.run(() -> assertTrue(panel.open(landscape)));
    dialogs.then(false);
    Edt.run(
        () -> {
          panel.navigate(payments);
          panel.deleteSelection();
        });
    assertTrue(
        dialogs
            .last()
            .contains("Other models of the project reference it (1):\n  Search › Indexer (onCall)"),
        dialogs.last());
    Edt.run(
        () ->
            assertTrue(
                panel.workspace().state().snapshot().item(payments).isPresent(), "cancelled"));
  }

  /** The labels of the Project tab's context menu, with "-" for disabled ones. */
  List<String> menuItems() {
    var out = new ArrayList<String>();
    for (var c : panel.projectPanel().menu().getComponents())
      if (c instanceof javax.swing.JMenuItem i) out.add((i.isEnabled() ? "" : "-") + i.getText());
    return out;
  }

  void click(String label) {
    for (var c : panel.projectPanel().menu().getComponents())
      if (c instanceof javax.swing.JMenuItem i && i.getText().equals(label)) {
        assertTrue(i.isEnabled(), label);
        i.doClick();
        return;
      }
    fail("no menu item " + label);
  }

  @Test
  void theProjectTabsContextMenuOpensClosesAndExportsModels() throws Exception {
    var project = Project.create(temp.resolve("p"), "P");
    var shop =
        project.importModel(UmlWindows.shop(temp.resolve("src/shop")), UmlSamples.capabilities());
    shop.project().createModel("Orders", UmlSamples.environment());
    var xmi = temp.resolve("shop.xmi");
    Edt.run(() -> assertTrue(panel.open(shop.project().root())));
    Edt.run(
        () -> {
          assertFalse(panel.workspace().isOpen());
          assertEquals(
              List.of("New Model…", "Import Model…", "Open All Models", "-Close All Models"),
              menuItems());
          assertTrue(panel.projectPanel().selectRow("Models ("));
          assertEquals(
              List.of("New Model…", "Import Model…", "Open All Models", "-Close All Models"),
              menuItems());

          // The Profiles row and its profiles offer profile commands, not model ones.
          assertTrue(panel.projectPanel().selectRow("Profiles ("));
          assertEquals(
              List.of("Add Profile Version…", "Upgrade Models of a Profile…"), menuItems());

          // A closed model exports from its folder without being opened.
          assertTrue(panel.projectPanel().selectModel("Shop"));
          assertEquals(
              List.of(
                  "Open Model",
                  "-Close Model",
                  "Export Model…",
                  "New Model…",
                  "Import Model…",
                  "Open All Models",
                  "-Close All Models"),
              menuItems());
          dialogs.then(xmi);
          click("Export Model…");
          assertTrue(panel.status().startsWith("Exported the model to"), panel.status());
          assertFalse(panel.workspace().isOpen(), "exporting does not open the model");

          click("Open All Models");
          assertEquals(2, panel.workspace().models().size());
          assertEquals(
              List.of("New Model…", "Import Model…", "-Open All Models", "Close All Models"),
              menuItems());

          assertTrue(panel.projectPanel().selectModel("Orders"));
          click("Close Model");
          assertEquals(1, panel.workspace().models().size());
          assertEquals("Shop", modelName());

          click("Close All Models");
          assertFalse(panel.workspace().isOpen());

          assertTrue(panel.projectPanel().selectModel("Orders"));
          click("Open Model");
          assertEquals("Orders", modelName());
        });
    assertArrayEquals(
        dev.architect.interchange.uml.UmlXmi.INSTANCE.export(UmlSamples.shop()).bytes(),
        Files.readAllBytes(xmi));
  }

  /** A project of the services landscape and an empty Search model; returns their folders. */
  List<Path> twoModelProject() throws Exception {
    var caps = UmlSamples.capabilities();
    var source = temp.resolve("outside/landscape");
    try (var store =
        dev.architect.storage.GenericStore.create(
            source, dev.architect.testkit.ServicesModel.build())) {}
    var project = Project.create(temp.resolve("p"), "Services");
    var imported = project.importModel(source, caps);
    var b = imported.project().createModel("Search", dev.architect.testkit.TestProfiles.services());
    return List.of(b.project().folder(imported.model()), b.project().folder(b.model()));
  }

  UUID addTeam(String name) {
    return panel
        .workspace()
        .execute(
            new dev.architect.commands.generic.CreateItem(
                dev.architect.testkit.ServicesModel.stereotype("Team"),
                panel.workspace().state().snapshot().modelId(),
                Map.of("name", new dev.architect.model.generic.Value.Text(name))))
        .created()
        .getFirst();
  }

  @Test
  void openingAProjectModelReadsOnlyTheOtherClosedModelsOnce() throws Exception {
    var folders = twoModelProject();
    Edt.run(
        () -> {
          // The opened model's row comes from its session; the closed one is read once.
          int before = panel.projectPanel().reads();
          assertTrue(panel.open(folders.get(0)), dialogs.asked.toString());
          assertEquals(1, panel.projectPanel().reads() - before);
          var rows = panel.projectPanel().rowsText();
          assertTrue(
              rows.stream().anyMatch(r -> r.startsWith("Shop landscape  —  ")), rows.toString());
          assertTrue(rows.stream().anyMatch(r -> r.startsWith("Search  —  ")), rows.toString());

          // With both open, nothing is read from disk.
          before = panel.projectPanel().reads();
          assertTrue(panel.open(folders.get(1)), dialogs.asked.toString());
          assertEquals(0, panel.projectPanel().reads() - before);
          assertEquals(rows, panel.projectPanel().rowsText(), "the rows read the same");
        });
  }

  @Test
  void modelsOfTheProjectOpenSideBySideAndCloseOneByOne() throws Exception {
    var folders = twoModelProject();
    var payments = dev.architect.testkit.ServicesModel.PAYMENTS;
    Edt.run(
        () -> {
          assertTrue(panel.open(folders.get(0)));
          assertTrue(panel.open(folders.get(1)), dialogs.asked.toString());
          assertEquals(2, panel.workspace().models().size(), "the first model stays open");
          assertEquals("Search", modelName());
          assertTrue(titles.getLast().startsWith("Search (+1) — Services"), titles.getLast());

          // About lists the project and every open model, marking the active one.
          var window = panel.aboutWindow();
          var about = AboutInfo.text(window, List.of());
          assertTrue(about.contains("Project: "), about);
          assertTrue(about.contains("Models: 2, open: 2\n"), about);
          assertTrue(about.contains("\nShop landscape  "), about);
          assertTrue(about.contains("\nSearch (active)  "), about);
          assertTrue(about.contains("\nTotal  "), about);
          assertEquals("Project " + window.project().name() + " · 2 models open", window.summary());

          // Each model is a top-level row of the tree.
          var labels = panel.tree().labels();
          assertTrue(labels.contains("Shop landscape"), labels.toString());
          assertTrue(labels.contains("Search"), labels.toString());
          assertTrue(labels.contains("Payments"), "the other model's contents too");

          // An unsaved element is not seen by the other model until saved.
          var team = addTeam("Search team");
          assertTrue(panel.tree().labels().contains("* Search"), "unsaved models are marked");
          var landscape = panel.workspace().models().getFirst();
          assertTrue(landscape.state().foreign().find(team).isEmpty());
          assertTrue(panel.save());
          assertEquals("Search", landscape.state().foreign().find(team).orElseThrow().modelName());

          // Selecting an element of the other model makes that model active.
          assertTrue(panel.tree().select(payments));
          assertEquals("Shop landscape", modelName());

          // Opening an open model again only activates it.
          assertTrue(panel.open(folders.get(1)));
          assertEquals("Search", modelName());
          assertEquals(2, panel.workspace().models().size());

          // Closing the active model asks about its own unsaved changes and keeps the other one.
          addTeam("Unsaved");
          dialogs.then(Dialogs.Unsaved.DISCARD);
          assertTrue(panel.closeModel());
          assertEquals("unsaved: Search", dialogs.last());
          assertEquals(1, panel.workspace().models().size());
          assertEquals("Shop landscape", modelName());
          assertFalse(panel.tree().labels().contains("Search"), panel.tree().labels().toString());
        });
  }

  @Test
  void findUsagesListsTheUnsavedUsagesOfTheOtherOpenModels() throws Exception {
    var folders = twoModelProject();
    var payments = dev.architect.testkit.ServicesModel.PAYMENTS;
    Edt.run(
        () -> {
          assertTrue(panel.open(folders.get(0)));
          assertTrue(panel.open(folders.get(1)), dialogs.asked.toString());
          assertEquals("Search", modelName());
          // Search references the landscape's Payments, not saved yet.
          var team = addTeam("Search team");
          var indexer =
              panel
                  .workspace()
                  .execute(
                      new dev.architect.commands.generic.CreateItem(
                          dev.architect.testkit.ServicesModel.stereotype("Service"),
                          team,
                          Map.of("name", new dev.architect.model.generic.Value.Text("Indexer"))))
                  .created()
                  .getFirst();
          panel
              .workspace()
              .execute(
                  dev.architect.commands.generic.SetValue.of(
                      indexer, "onCall", new dev.architect.model.generic.Value.Ref(payments)));

          // Find Usages from the landscape lists it, as the open Search holds it now.
          assertTrue(panel.tree().select(payments));
          assertEquals("Shop landscape", modelName());
          panel.findUsages();
          var listed = listedUsages();
          var use = listed.get(indexer);
          assertNotNull(use, listed.toString());
          assertEquals("Search › Indexer ↗", use.label());
          assertEquals("refers to it as on-call team (another model)", use.detail());
          // Opening it goes to the unsaved element in Search.
          panel.navigate(indexer);
          assertEquals("Search", modelName());
          assertEquals(indexer, panel.form().item());
        });
  }

  @Test
  void closingTheProjectClosesItsModelsAndCancelKeepsItOpen() throws Exception {
    var folders = twoModelProject();
    Edt.run(
        () -> {
          assertTrue(panel.open(folders.get(0)));
          assertTrue(panel.open(folders.get(1)));
          addTeam("Unsaved");
          assertTrue(panel.action("closeProject").isEnabled());

          // Cancelled at the unsaved model: the project and that model stay open.
          dialogs.then(Dialogs.Unsaved.CANCEL);
          assertFalse(panel.closeProject());
          assertNotNull(panel.project());
          assertTrue(panel.workspace().isOpen());

          dialogs.then(Dialogs.Unsaved.DISCARD);
          assertTrue(panel.closeProject(), dialogs.asked.toString());
          assertNull(panel.project());
          assertNull(panel.workspace().project());
          assertFalse(panel.workspace().isOpen());
          assertEquals(List.of("No project"), panel.projectPanel().rowsText());
          assertEquals("Architect", titles.getLast());
          assertFalse(panel.action("closeProject").isEnabled());
          assertFalse(panel.closeProject(), "no project is open");
        });
  }

  @Test
  void quittingAsksAboutEveryUnsavedModelAndCancelKeepsThemOpen() throws Exception {
    var folders = twoModelProject();
    Edt.run(
        () -> {
          assertTrue(panel.open(folders.get(0)));
          addTeam("A");
          assertTrue(panel.open(folders.get(1)));
          addTeam("B");
          dialogs.then(Dialogs.Unsaved.DISCARD, Dialogs.Unsaved.CANCEL);
          assertFalse(panel.prepareExit());
          assertEquals(
              List.of("unsaved: Shop landscape", "unsaved: Search"),
              dialogs.asked.subList(dialogs.asked.size() - 2, dialogs.asked.size()));
          assertEquals(1, panel.workspace().models().size(), "the cancelled one stays open");
          assertTrue(panel.workspace().session().isDirty());
        });
  }

  @Test
  void quittingStopsAgentAccessButKeepsItOnForTheProject() throws Exception {
    twoModelProject();
    var root = temp.resolve("p");
    var port = AgentAccess.freePort();
    dialogs.then(Integer.toString(port));
    Edt.run(
        () -> {
          assertTrue(panel.openProject(root));
          panel.agents().toggle();
          assertTrue(panel.agentAccess().isEnabled());
        });
    var issued =
        Edt.call(
            () -> panel.agentAccess().addClient("Agent", dev.architect.mcp.AccessMode.READ_WRITE));
    var agent =
        WindowWorkflowTest.connect("http://127.0.0.1:" + port + "/mcp", issued.credential());
    try {
      Edt.run(
          () -> {
            assertTrue(panel.prepareExit());
            assertFalse(panel.agentAccess().isEnabled(), "no server threads outlive the window");
          });
      assertThrows(Exception.class, () -> new java.net.Socket("127.0.0.1", port).close());
      assertTrue(
          agentStore().find(root).orElseThrow().agents().enabled(),
          "access left on starts again when the project is reopened");
    } finally {
      // Access is off, so the endpoint has stopped: a graceful close would wait for it in vain.
      agent.close();
    }
  }

  @Test
  void agentsOpenTheProjectsModelsIntoTheWindowAndKeepAccessWhileItIsOpen() throws Exception {
    var folders = twoModelProject();
    dialogs.then(Integer.toString(AgentAccess.freePort()));
    Edt.run(
        () -> {
          assertTrue(panel.open(folders.get(0)));
          panel.agents().toggle();
          assertTrue(panel.agentAccess().isEnabled());
        });
    var agent =
        Edt.call(
            () -> panel.agentAccess().addClient("Agent", dev.architect.mcp.AccessMode.READ_WRITE));
    var tools = Edt.call(() -> panel.agentAccess().endpoint().orElseThrow().tools());
    var names =
        tools.specs(dev.architect.mcp.AccessMode.READ_WRITE).stream()
            .map(dev.architect.mcp.McpTools.Spec::id)
            .toList();
    assertTrue(names.contains("open_model"), names.toString());

    // Called from a server thread: the model opens in the window, the user's model stays active.
    var opened = tools.call(agent.client(), "open_model", Map.of("model", "Search"));
    assertEquals("Search", ((Map<?, ?>) opened.get("model")).get("name"));
    Edt.run(
        () -> {
          assertEquals(2, panel.workspace().models().size());
          assertEquals("Shop landscape", modelName());
          assertTrue(panel.tree().labels().contains("Search"));
        });

    // A model the agent creates is listed in the Project tab.
    tools.call(
        agent.client(),
        "create_model",
        Map.of("name", "Billing", "profile", dev.architect.testkit.TestProfiles.SERVICES));
    Edt.run(
        () -> {
          var rows = panel.projectPanel().rowsText();
          assertTrue(rows.contains("Models (3)"), rows.toString());
          assertTrue(rows.stream().anyMatch(r -> r.startsWith("Billing")), rows.toString());
          assertEquals("Shop landscape", modelName());
          assertEquals(3, panel.project().models().size());
        });
    tools.call(agent.client(), "close_model", Map.of("model", "Billing"));
    Edt.run(() -> assertEquals(2, panel.workspace().models().size()));
    assertEquals(
        "MODEL_REQUIRED",
        assertThrows(
                dev.architect.mcp.ToolError.class,
                () -> tools.call(agent.client(), "get_model_info", Map.of()))
            .code());

    // The user's unsaved edits are never closed by an agent.
    Edt.run(() -> addTeam("Unsaved"));
    assertEquals(
        "UNSAVED_CHANGES",
        assertThrows(
                dev.architect.mcp.ToolError.class,
                () -> tools.call(agent.client(), "close_model", Map.of("model", "Shop landscape")))
            .code());

    // Closing a model keeps access; opening another project ends it.
    Edt.run(
        () -> {
          dialogs.then(Dialogs.Unsaved.DISCARD);
          assertTrue(panel.closeModel());
          assertTrue(panel.agentAccess().isEnabled(), "the endpoint serves the project");
          assertEquals(1, panel.workspace().models().size());
          assertTrue(panel.closeAllModels());
          assertTrue(panel.agentAccess().isEnabled());
        });
    var other = temp.resolve("other");
    Project.create(other, "Other");
    Edt.run(
        () -> {
          assertTrue(panel.openProject(other));
          assertFalse(panel.agentAccess().isEnabled(), "another project ends access");
        });
  }

  @Test
  void theProjectKeepsItsAgentClientsAndPortAndResumesAccessWhenReopened() throws Exception {
    var folders = twoModelProject();
    var root = temp.resolve("p");
    var port = AgentAccess.freePort();
    dialogs.then(Integer.toString(port));
    Edt.run(
        () -> {
          assertTrue(panel.openProject(root));
          assertTrue(panel.agentAccess().needsPort());
          panel.agents().toggle();
          assertTrue(panel.agentAccess().isEnabled());
        });
    assertEquals(
        "http://127.0.0.1:" + port + "/mcp",
        Edt.call(() -> panel.agentAccess().endpoint().orElseThrow().url()));
    dialogs.then("Claude", 1);
    Edt.run(() -> panel.agents().addClient());
    var instructions = dialogs.shownTexts.getLast();
    var matcher =
        java.util.regex.Pattern.compile("Bearer (arch_[A-Za-z0-9_-]+)").matcher(instructions);
    assertTrue(matcher.find(), instructions);
    var credential = matcher.group(1);
    assertTrue(instructions.contains("This project keeps the client"), instructions);
    dialogs.then("Reader", 0);
    Edt.run(() -> panel.agents().addClient());

    // Only hashes are kept, in the user's settings and never in the project.
    var stored = storedAgentSettings();
    assertFalse(stored.contains(credential));
    assertTrue(stored.contains("\"enabled\": true"), stored);
    assertFalse(Files.exists(dev.architect.mcp.ProjectAgents.legacyFile(root)));

    // Deactivate the reader; leave access on and close the project.
    Edt.run(
        () -> {
          panel.agents().clientsTable().setRowSelectionInterval(1, 1);
          panel.agents().toggleSelectedActive();
        });
    var other = temp.resolve("other");
    Project.create(other, "Other");
    Edt.run(
        () -> {
          assertTrue(panel.openProject(other));
          assertFalse(panel.agentAccess().isEnabled());
        });
    assertThrows(Exception.class, () -> new java.net.Socket("127.0.0.1", port).close());

    // Reopening resumes access on the same port; the same credential works again.
    Edt.run(
        () -> {
          assertTrue(panel.openProject(root));
          assertTrue(panel.agentAccess().isEnabled(), "access left on starts again");
          assertEquals(2, panel.agents().clientsTable().getRowCount());
          assertEquals("inactive", panel.agents().clientsTable().getValueAt(1, 2));
        });
    var agent = WindowWorkflowTest.connect("http://127.0.0.1:" + port + "/mcp", credential);
    try {
      var models =
          agent.callTool(
              new io.modelcontextprotocol.spec.McpSchema.CallToolRequest("list_models", Map.of()));
      assertFalse(Boolean.TRUE.equals(models.isError()), models.toString());
    } finally {
      // Before access goes off: once the endpoint stops, closing waits for it in vain.
      agent.closeGracefully();
    }

    // Turning access off is remembered; the clients stay and can be managed while it is off.
    dialogs.then(true);
    Edt.run(() -> panel.agents().toggle());
    Edt.run(
        () -> {
          assertFalse(panel.agentAccess().isEnabled());
          assertEquals(2, panel.agents().clientsTable().getRowCount());
          assertTrue(
              panel.agents().stateText().contains("Port " + port), panel.agents().stateText());
          panel.agents().clientsTable().setRowSelectionInterval(1, 1);
        });
    dialogs.then(true);
    Edt.run(() -> panel.agents().removeSelected());
    Edt.run(() -> assertEquals(1, panel.agents().clientsTable().getRowCount()));
    Edt.run(() -> assertTrue(panel.openProject(other)));
    Edt.run(
        () -> {
          assertTrue(panel.openProject(root));
          assertFalse(panel.agentAccess().isEnabled(), "access turned off stays off");
          assertEquals(1, panel.agents().clientsTable().getRowCount());
          assertFalse(panel.agentAccess().needsPort(), "the port stays chosen");
        });
    // Enabling again asks nothing: the port is fixed.
    Edt.run(
        () -> {
          panel.agents().toggle();
          assertEquals(
              "http://127.0.0.1:" + port + "/mcp",
              panel.agentAccess().endpoint().orElseThrow().url());
        });
    assertTrue(dialogs.answers.isEmpty());
    var again = WindowWorkflowTest.connect("http://127.0.0.1:" + port + "/mcp", credential);
    again.closeGracefully();
  }

  @Test
  void agentSettingsInACopiedProjectNeverApplyByThemselves() throws Exception {
    twoModelProject();
    var root = temp.resolve("p");
    var port = AgentAccess.freePort();
    legacyAgentSettings(root, port, "Planted");
    Edt.run(
        () -> {
          assertTrue(panel.openProject(root));
          assertFalse(panel.agentAccess().isEnabled(), "settings in the folder never start access");
          assertEquals(0, panel.agents().clientsTable().getRowCount());
          assertTrue(panel.agentAccess().needsPort());
          var offer = panel.agentAccess().offer().orElseThrow();
          assertEquals(AgentAccess.Offer.Kind.LEGACY, offer.kind());
          assertTrue(
              panel.agents().stateText().contains("review them"), panel.agents().stateText());
        });
    assertThrows(Exception.class, () -> new java.net.Socket("127.0.0.1", port).close());

    // Discarding deletes them from the folder; they are not offered again.
    dialogs.then(1);
    Edt.run(() -> panel.agents().reviewOffer());
    assertTrue(dialogs.asked.getLast().contains("Planted"), dialogs.asked.toString());
    assertFalse(Files.exists(dev.architect.mcp.ProjectAgents.legacyFile(root)));
    var other = temp.resolve("other");
    Project.create(other, "Other");
    Edt.run(() -> assertTrue(panel.openProject(other)));
    Edt.run(
        () -> {
          assertTrue(panel.openProject(root));
          assertTrue(panel.agentAccess().offer().isEmpty());
          assertFalse(panel.agentAccess().isEnabled());
        });
  }

  @Test
  void settingsTheUserImportsMoveToTheirSettingsAndStartAccess() throws Exception {
    twoModelProject();
    var root = temp.resolve("p");
    var port = AgentAccess.freePort();
    legacyAgentSettings(root, port, "Claude");
    Edt.run(() -> assertTrue(panel.openProject(root)));

    // Deciding later changes nothing.
    dialogs.then(2);
    Edt.run(() -> panel.agents().reviewOffer());
    Edt.run(() -> assertTrue(panel.agentAccess().offer().isPresent()));
    assertTrue(Files.exists(dev.architect.mcp.ProjectAgents.legacyFile(root)));

    dialogs.then(0);
    Edt.run(
        () -> {
          panel.agents().reviewOffer();
          assertTrue(panel.agentAccess().isEnabled(), "access was on in the imported settings");
          assertEquals(port, panel.agentAccess().port());
          assertEquals(1, panel.agents().clientsTable().getRowCount());
          assertTrue(panel.agentAccess().offer().isEmpty());
        });
    assertFalse(Files.exists(dev.architect.mcp.ProjectAgents.legacyFile(root)));
    assertEquals(port, agentStore().find(root).orElseThrow().agents().port());
    Edt.run(() -> panel.agentAccess().disable());
  }

  @Test
  void settingsForAnotherProjectInTheSameFolderAreOffered() throws Exception {
    twoModelProject();
    var root = temp.resolve("p");
    agentStore()
        .save(
            new dev.architect.mcp.AgentStore.Entry(
                root,
                UUID.randomUUID(),
                new dev.architect.mcp.ProjectAgents(AgentAccess.freePort(), true, List.of())));
    Edt.run(
        () -> {
          assertTrue(panel.openProject(root));
          assertFalse(panel.agentAccess().isEnabled());
          assertEquals(
              AgentAccess.Offer.Kind.OTHER_PROJECT,
              panel.agentAccess().offer().orElseThrow().kind());
        });
    dialogs.then(1);
    Edt.run(() -> panel.agents().reviewOffer());
    assertTrue(agentStore().find(root).isEmpty());
  }

  @Test
  void aMovedProjectsSettingsAreOfferedButAClonesAreNot() throws Exception {
    twoModelProject();
    var root = temp.resolve("p");
    var id = Project.open(root).manifest().id();
    var port = AgentAccess.freePort();
    var agents = new dev.architect.mcp.ProjectAgents(port, false, List.of());
    agentStore().save(new dev.architect.mcp.AgentStore.Entry(root, id, agents));

    // A copy of the project beside it: the original still holds it, so nothing is offered.
    var copy = temp.resolve("copy");
    copyTree(root, copy);
    Edt.run(
        () -> {
          assertTrue(panel.openProject(copy));
          assertTrue(panel.agentAccess().offer().isEmpty());
          assertTrue(panel.agentAccess().needsPort());
        });

    // The project moved: its settings are offered for the new folder.
    var moved = temp.resolve("moved");
    Files.move(root, moved);
    Edt.run(
        () -> {
          assertTrue(panel.openProject(moved));
          var offer = panel.agentAccess().offer().orElseThrow();
          assertEquals(AgentAccess.Offer.Kind.MOVED, offer.kind());
          assertTrue(panel.agentAccess().needsPort(), "nothing applies before the user accepts");
        });
    dialogs.then(0);
    Edt.run(
        () -> {
          panel.agents().reviewOffer();
          assertEquals(port, panel.agentAccess().port());
        });
    assertTrue(agentStore().find(root).isEmpty());
    assertEquals(agents, agentStore().find(moved).orElseThrow().agents());
  }

  static void copyTree(Path from, Path to) throws java.io.IOException {
    try (var walk = Files.walk(from)) {
      for (var p : walk.toList()) {
        var target = to.resolve(from.relativize(p).toString());
        if (Files.isDirectory(p)) Files.createDirectories(target);
        else Files.copy(p, target);
      }
    }
  }

  @Test
  void aboutCountsEveryModelOfTheProjectOpenOrNot() throws Exception {
    var folders = twoModelProject();
    Edt.run(
        () -> {
          assertTrue(panel.open(folders.get(0)));
          addTeam("Unsaved team");
        });
    var about = Edt.call(() -> panel.aboutPanel());
    // The closed model is read in the background and fills in its row.
    for (int i = 0; i < 200 && Edt.call(about::pending) > 0; i++) Thread.sleep(20);
    var rows = Edt.call(about::projectRowsText);
    assertEquals(3, rows.size(), rows.toString());
    var landscape = rows.stream().filter(r -> r.startsWith("Shop landscape |")).findFirst();
    assertTrue(landscape.orElseThrow().contains(" | open, active, unsaved | "), rows.toString());
    var search = rows.stream().filter(r -> r.startsWith("Search |")).findFirst();
    assertTrue(search.orElseThrow().contains(" | closed | "), rows.toString());
    assertFalse(search.get().contains("…"), "counted once read");
    assertTrue(rows.getLast().startsWith("Total |  |  | "), rows.getLast());

    // Help ▸ About shows it in the dialog with one Close button.
    dialogs.then(
        (java.util.function.Function<javax.swing.JComponent, Integer>)
            c -> {
              assertInstanceOf(AboutPanel.class, c);
              return 0;
            });
    Edt.run(() -> panel.about());
    assertEquals("panel: About Architect [Close]", dialogs.last());
  }

  @Test
  void aBusyFixedPortIsReportedAndNeverReplaced() throws Exception {
    twoModelProject();
    var root = temp.resolve("p");
    try (var blocker = new java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())) {
      var port = blocker.getLocalPort();
      agentStore()
          .save(
              new dev.architect.mcp.AgentStore.Entry(
                  root,
                  Project.open(root).manifest().id(),
                  new dev.architect.mcp.ProjectAgents(port, true, List.of())));
      Edt.run(
          () -> {
            assertTrue(panel.openProject(root));
            assertFalse(panel.agentAccess().isEnabled());
            assertTrue(
                panel.agents().stateText().contains("port " + port), panel.agents().stateText());
            panel.agents().toggle();
            assertFalse(panel.agentAccess().isEnabled());
            assertTrue(dialogs.errors.getLast().contains("in use"), dialogs.errors.toString());
            assertEquals(port, panel.agentAccess().port());
          });
    }
  }

  @Test
  void aServicesDiagramShowsAUmlClassAcrossSaveAndReopen() throws Exception {
    var landscape = twoModelProject().getFirst();
    var imported =
        Project.open(temp.resolve("p"))
            .importModel(UmlWindows.orders(temp.resolve("src/orders")), UmlSamples.capabilities());
    var sourceFolder = imported.project().folder(imported.model());
    var beforeSource = DirectoryContents.read(sourceFolder);
    var beforeDiagram = DirectoryContents.read(landscape);
    var map = dev.architect.testkit.ServicesModel.MAP;
    dialogs.then(
        (java.util.function.Function<List<Dialogs.Choice>, UUID>)
            choices ->
                choices.stream()
                    .filter(
                        c ->
                            c.id().equals(UmlSamples.ORDER)
                                && c.label().equals("Order — Class")
                                && c.detail().equals("Orders"))
                    .findFirst()
                    .orElseThrow()
                    .id());
    Edt.run(
        () -> {
          assertTrue(panel.open(landscape));
          panel.openDiagram(map);
          assertTrue(panel.save());
          assertEquals(
              Set.of(),
              DirectoryContents.changedPaths(beforeDiagram, DirectoryContents.read(landscape)));
          panel.showFromAnotherModel();
          assertTrue(panel.save(), dialogs.errors.toString());
          panel.workspace().close();
          assertTrue(panel.open(landscape));
          panel.openDiagram(map);
          var state = panel.workspace().state();
          assertFalse(state.snapshot().contains(UmlSamples.ORDER));
          assertEquals(
              UmlSamples.MODEL, state.snapshot().foreignRefs().get(UmlSamples.ORDER).model());
          assertTrue(state.structuralFindings().isEmpty(), state.structuralFindings().toString());
          var scene = panel.activeCanvas().orElseThrow().scene();
          var node =
              scene.nodes().stream()
                  .filter(n -> n.itemId().equals(UmlSamples.ORDER))
                  .findFirst()
                  .orElseThrow();
          assertEquals(
              Set.of(
                  ModelLayout.element(state.snapshot().modelId()),
                  ModelLayout.node(map, node.id())),
              DirectoryContents.changedPaths(beforeDiagram, DirectoryContents.read(landscape)));
          assertEquals(
              Set.of(),
              DirectoryContents.changedPaths(beforeSource, DirectoryContents.read(sourceFolder)));
          assertTrue(node.known());
          assertEquals("Class Order (from another model)", node.accessibility());
          assertTrue(panel.openForeign(UmlSamples.ORDER));
          assertEquals("Orders", modelName());
        });
  }

  /**
   * A project of the services landscape and a Search model whose Indexer is on call by Payments.
   */
  record Search(Path folder, UUID map, UUID indexer) {}

  Search searchReferencingPayments() throws Exception {
    var caps = UmlSamples.capabilities();
    var source = temp.resolve("outside/landscape");
    try (var store =
        dev.architect.storage.GenericStore.create(
            source, dev.architect.testkit.ServicesModel.build())) {}
    var project = Project.create(temp.resolve("p"), "Services");
    project = project.importModel(source, caps).project();
    var b = project.createModel("Search", dev.architect.testkit.TestProfiles.services());
    project = b.project();
    UUID map;
    UUID indexer;
    try (var session = dev.architect.commands.generic.Session.open(project.folder(b.model()))) {
      map =
          session
              .execute(
                  new dev.architect.commands.generic.CreateDiagram(
                      new dev.architect.model.generic.DiagramTypeId(
                          dev.architect.testkit.TestProfiles.SERVICES, "ServiceMap"),
                      session.state().snapshot().modelId(),
                      "Search map"))
              .created()
              .getFirst();
      session.setForeignModels(
          new dev.architect.project.ProjectModels(project, b.model().id(), caps));
      var team =
          session
              .execute(
                  new dev.architect.commands.generic.CreateItem(
                      dev.architect.testkit.ServicesModel.stereotype("Team"),
                      session.state().snapshot().modelId(),
                      Map.of("name", new dev.architect.model.generic.Value.Text("Search"))))
              .created()
              .getFirst();
      indexer =
          session
              .execute(
                  new dev.architect.commands.generic.CreateItem(
                      dev.architect.testkit.ServicesModel.stereotype("Service"),
                      team,
                      Map.of("name", new dev.architect.model.generic.Value.Text("Indexer"))))
              .created()
              .getFirst();
      session.execute(
          dev.architect.commands.generic.SetValue.of(
              indexer,
              "onCall",
              new dev.architect.model.generic.Value.Ref(
                  dev.architect.testkit.ServicesModel.PAYMENTS)));
      session.save();
    }
    return new Search(project.folder(b.model()), map, indexer);
  }

  @Test
  void aDiagramShowsAnotherModelsElementAndOpensItsModel() throws Exception {
    var fixture = searchReferencingPayments();
    var payments = dev.architect.testkit.ServicesModel.PAYMENTS;
    var search = fixture.folder();
    var shownMap = fixture.map();
    var offered = new ArrayList<Dialogs.Choice>();
    dialogs.then(
        (java.util.function.Function<List<Dialogs.Choice>, UUID>)
            choices -> {
              offered.addAll(choices);
              return payments;
            });
    Edt.run(
        () -> {
          assertTrue(panel.open(search));
          panel.openDiagram(shownMap);
          panel.showFromAnotherModel();
        });
    assertTrue(
        offered.stream()
            .anyMatch(
                c ->
                    c.id().equals(payments)
                        && c.label().equals("Payments — Team")
                        && c.detail().equals("Shop landscape")),
        offered.toString());
    Edt.run(
        () -> {
          var scene = panel.activeCanvas().orElseThrow().scene();
          var node =
              scene.nodes().stream()
                  .filter(n -> n.itemId().equals(payments))
                  .findFirst()
                  .orElseThrow();
          assertTrue(node.accessibility().endsWith("(from another model)"), node.accessibility());
          // With what the team owns, nested, and the dependency between them.
          var drawn = scene.nodes().stream().map(n -> n.itemId()).toList();
          assertTrue(
              drawn.containsAll(
                  List.of(
                      dev.architect.testkit.ServicesModel.BILLING,
                      dev.architect.testkit.ServicesModel.LEDGER)),
              drawn.toString());
          assertTrue(
              scene.edges().stream()
                  .anyMatch(
                      e ->
                          e.itemId().equals(dev.architect.testkit.ServicesModel.BILLING_TO_LEDGER)),
              scene.edges().toString());
          assertTrue(
              node.marks().stream()
                  .anyMatch(
                      m ->
                          m instanceof dev.architect.diagrams.profile.Mark.Label l
                              && l.text()
                                  .equals(
                                      dev.architect.diagrams.profile.ProfileScene.FOREIGN_MARK)));
          assertEquals(List.of(), scene.problems());
          assertEquals(List.of(), panel.workspace().state().structuralFindings());
          assertFalse(panel.workspace().state().snapshot().contains(payments), "shown, not copied");
          assertTrue(panel.save());
          // Opening it from the diagram opens the model it belongs to, at the element.
          assertTrue(panel.openForeign(payments));
          assertEquals("Shop landscape", modelName());
          assertTrue(panel.workspace().state().snapshot().item(payments).isPresent());

          // Its usages include the other model's diagram, which opens that model there.
          panel.showUsages(payments);
          var listed = panel.usages().usageList().getModel();
          var elsewhere =
              java.util.stream.IntStream.range(0, listed.getSize())
                  .mapToObj(listed::getElementAt)
                  .filter(c -> c.id().equals(shownMap))
                  .findFirst()
                  .orElseThrow(() -> new AssertionError(panel.usages().title()));
          assertEquals("Search › Diagram Search map ↗", elsewhere.label());
          assertEquals(
              "shows it; shows it as the on-call team of service 'Billing' (another model)",
              elsewhere.detail());
          assertTrue(
              panel.usages().title().endsWith(", 2 in other models"), panel.usages().title());
          var reference =
              java.util.stream.IntStream.range(0, listed.getSize())
                  .mapToObj(listed::getElementAt)
                  .filter(c -> c.label().equals("Search › Indexer ↗"))
                  .findFirst()
                  .orElseThrow(() -> new AssertionError(panel.usages().title()));
          assertEquals("refers to it as on-call team (another model)", reference.detail());
          panel.navigate(shownMap);
          assertEquals("Search", modelName());
          assertEquals(shownMap, panel.activeCanvas().orElseThrow().diagramId());
        });
  }

  /** Every component inside {@code root}, depth first. */
  static void collect(java.awt.Container root, List<java.awt.Component> out) {
    for (var c : root.getComponents()) {
      out.add(c);
      if (c instanceof java.awt.Container k && !(c instanceof javax.swing.JComboBox<?>))
        collect(k, out);
    }
  }

  /** The Usages panel's rows, by ID. */
  Map<UUID, Dialogs.Choice> listedUsages() {
    var listed = panel.usages().usageList().getModel();
    var out = new LinkedHashMap<UUID, Dialogs.Choice>();
    for (int i = 0; i < listed.getSize(); i++)
      out.put(listed.getElementAt(i).id(), listed.getElementAt(i));
    return out;
  }

  @Test
  void anotherModelsElementOnADiagramShowsItsPropertiesAndAllItsUsages() throws Exception {
    var fixture = searchReferencingPayments();
    var payments = dev.architect.testkit.ServicesModel.PAYMENTS;
    dialogs.then((java.util.function.Function<List<Dialogs.Choice>, UUID>) choices -> payments);
    Edt.run(
        () -> {
          assertTrue(panel.open(fixture.folder()));
          var canvas = panel.openDiagram(fixture.map());
          panel.showFromAnotherModel();
          var view =
              canvas.scene().nodes().stream()
                  .filter(n -> n.itemId().equals(payments))
                  .findFirst()
                  .orElseThrow()
                  .id();
          canvas.select(List.of(view));

          // The secondary panel shows the element read-only, as its own model holds it.
          var form = panel.form();
          assertEquals(payments, form.item());
          assertTrue(form.readOnly());
          var name = (javax.swing.JTextField) form.editor("name").orElseThrow();
          assertEquals("Payments", name.getText());
          assertFalse(name.isEditable());
          var email = (javax.swing.JTextField) form.editor("email").orElseThrow();
          assertEquals("pay@example.com", email.getText());
          assertFalse(email.isEditable());
          var open = (javax.swing.JButton) form.editor("architect:open-model").orElseThrow();
          assertEquals("Open in Shop landscape", open.getText());
          assertTrue(open.isEnabled());
          // View only: nothing to type into, choose from or press, except opening its model.
          var controls = new ArrayList<java.awt.Component>();
          collect(form, controls);
          for (var c : controls) {
            if (c instanceof javax.swing.text.JTextComponent t)
              assertFalse(t.isEditable(), "editable " + t.getText());
            assertFalse(c instanceof javax.swing.JComboBox<?>, "a choice: " + c);
            if (c instanceof javax.swing.JCheckBox b) assertFalse(b.isEnabled(), "a check box");
            else if (c instanceof javax.swing.AbstractButton b
                && !(c instanceof javax.swing.JToggleButton)
                && !(c.getParent() instanceof javax.swing.JScrollBar))
              assertSame(open, b, "a button: " + b.getText());
          }

          // Find Usages lists this model's usages, then the other models', its own included.
          panel.findUsages();
          assertEquals(payments, panel.usages().subject());
          var title = panel.usages().title();
          assertTrue(title.contains("of team 'Payments' of Shop landscape"), title);
          assertTrue(title.endsWith(", 2 in other models"), title);
          var listed = listedUsages();
          assertEquals("refers to it as on-call team", listed.get(fixture.indexer()).detail());
          assertEquals(
              "shows it; shows it as the on-call team of service 'Billing'",
              listed.get(fixture.map()).detail());
          var billing = listed.get(dev.architect.testkit.ServicesModel.BILLING);
          assertNotNull(billing, listed.toString());
          assertEquals("Shop landscape › Billing ↗", billing.label());
          assertEquals("refers to it as on-call team (another model)", billing.detail());
          var map = listed.get(dev.architect.testkit.ServicesModel.MAP);
          assertNotNull(map, listed.toString());
          assertEquals("Shop landscape › Diagram Service map ↗", map.label());
          assertEquals(4, listed.size(), listed.toString());

          // Opening the model from the form opens it at the element, now editable.
          open.doClick();
          assertEquals("Shop landscape", modelName());
          assertEquals(payments, panel.form().item());
          assertFalse(panel.form().readOnly());
          assertTrue(
              ((javax.swing.JTextField) panel.form().editor("name").orElseThrow()).isEditable());
        });
  }
}
