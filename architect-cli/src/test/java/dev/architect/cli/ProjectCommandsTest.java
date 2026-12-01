package dev.architect.cli;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.project.Project;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code project init|import|new|add-profile|list|validate} on the shipped samples. */
class ProjectCommandsTest {
  static final Path SAMPLES = Path.of("..", "samples").toAbsolutePath().normalize();

  @TempDir Path temp;
  final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
  final PrintStream out = new PrintStream(bytes, true, StandardCharsets.UTF_8);

  int run(String... args) {
    bytes.reset();
    return Architect.run(args, out, out);
  }

  String output() {
    return bytes.toString(StandardCharsets.UTF_8);
  }

  @Test
  void aProjectCollectsModelsAndTheProfilesTheyUse() throws Exception {
    var p = temp.resolve("demo");
    assertEquals(0, run("project", "init", p.toString()), output());
    assertTrue(output().contains("Created project 'demo'"), output());

    assertEquals(
        0, run("project", "import", p.toString(), SAMPLES.resolve("shop").toString()), output());
    assertTrue(output().contains("as models/shop"), output());
    assertEquals(
        0,
        run("project", "import", p.toString(), SAMPLES.resolve("services-landscape").toString()),
        output());
    assertTrue(output().contains("Added profile com.example.services@1.0.0"), output());
    assertEquals(1, run("project", "import", p.toString(), SAMPLES.resolve("shop").toString()));
    assertTrue(output().contains("DUPLICATE_MODEL"), output());

    assertEquals(
        0,
        run(
            "project",
            "new",
            p.toString(),
            "--name",
            "Vehicle",
            "--profile",
            "org.architect.sysml1"),
        output());
    assertEquals(
        0,
        run("project", "new", p.toString(), "--name", "Ops", "--profile", "com.example.services"),
        output());
    assertTrue(output().contains("selecting com.example.services@1.0.0 in models/ops"), output());

    assertEquals(0, run("project", "list", p.toString()), output());
    for (var line :
        new String[] {
          "models/ops  Ops  com.example.services@1.0.0",
          "models/shop  Shop  org.architect.uml@",
          "models/vehicle  Vehicle  org.architect.sysml1@",
          "com.example.services@1.0.0  Services"
        }) assertTrue(output().contains(line), line + "\n" + output());

    assertEquals(0, run("project", "validate", p.toString()), output());
    assertTrue(output().contains("Project 'demo': 0 error(s)"), output());
    // Every model is an ordinary model folder for the model commands.
    assertEquals(0, run("validate", p.resolve("models/shop").toString()), output());
  }

  @Test
  void profileVersionsAreAddedOnceAndProblemsFailValidation() throws Exception {
    var p = temp.resolve("p");
    assertEquals(0, run("project", "init", p.toString(), "--name", "P"));
    var services = SAMPLES.resolve("profiles/services").toString();
    assertEquals(0, run("project", "add-profile", p.toString(), services), output());
    assertTrue(output().contains("Added profile com.example.services@1.0.0"), output());
    assertEquals(0, run("project", "add-profile", p.toString(), services), output());
    assertTrue(output().contains("already has"), output());

    assertEquals(
        0,
        run("project", "new", p.toString(), "--name", "Gone", "--profile", "com.example.services"));
    var folder = Project.open(p).models().getFirst();
    try (var walk = Files.walk(p.resolve(folder.path()))) {
      for (var f : walk.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(f);
    }
    assertEquals(1, run("project", "validate", p.toString()));
    assertTrue(output().contains("MISSING_MODEL"), output());

    assertEquals(1, run("mcp", "--project", p.toString(), "--model", "nope"));
    assertTrue(output().contains("No single model 'nope'"), output());

    assertEquals(1, run("project", "list", temp.resolve("nothing").toString()));
    assertTrue(output().contains("NOT_A_PROJECT"), output());
  }

  /** The services profile as version {@code version}, with {@code from} replaced everywhere. */
  Path servicesVersion(String version, String from, String to) throws Exception {
    var dir = temp.resolve("services-" + version);
    dev.architect.testkit.DirectoryContents.copy(SAMPLES.resolve("profiles/services"), dir);
    try (var walk = Files.walk(dir)) {
      for (var f : walk.filter(Files::isRegularFile).toList()) {
        var text = Files.readString(f);
        var next =
            text.replace(
                "\"packageVersion\": \"1.0.0\"", "\"packageVersion\": \"" + version + "\"");
        if (from != null) next = next.replace(from, to);
        if (!next.equals(text)) Files.writeString(f, next);
      }
    }
    return dir;
  }

  @Test
  void everyModelOfAProfileIsUpgradedOrReported() throws Exception {
    var p = temp.resolve("p");
    assertEquals(0, run("project", "init", p.toString()));
    assertEquals(
        0,
        run("project", "import", p.toString(), SAMPLES.resolve("services-landscape").toString()));
    assertEquals(
        0,
        run(
            "project",
            "new",
            p.toString(),
            "--name",
            "Empty",
            "--profile",
            "com.example.services"));

    // 1.1.0 changes a label only: every model takes it.
    assertEquals(
        0,
        run(
            "project",
            "add-profile",
            p.toString(),
            servicesVersion("1.1.0", "\"label\": \"Team\"", "\"label\": \"Squad\"").toString()),
        output());
    assertEquals(
        0,
        run("project", "upgrade", p.toString(), "--profile", "com.example.services", "--dry-run"),
        output());
    assertTrue(output().contains("models/empty  Empty  ready"), output());
    assertEquals(
        0, run("project", "upgrade", p.toString(), "--profile", "com.example.services"), output());
    assertTrue(output().contains("models/shop-landscape  Shop landscape  upgraded"), output());

    // 2.0.0 renames the tier: the landscape (which has tiers) is blocked and unchanged.
    assertEquals(
        0,
        run(
            "project",
            "add-profile",
            p.toString(),
            servicesVersion("2.0.0", "tier", "layer").toString()));
    assertEquals(
        1, run("project", "upgrade", p.toString(), "--profile", "com.example.services"), output());
    assertTrue(output().contains("models/empty  Empty  upgraded"), output());
    assertTrue(output().contains("Shop landscape  blocked"), output());

    // A model of the project finds library versions without --repository.
    assertEquals(
        1, run("profile", "upgrade", p.resolve("models/shop-landscape").toString(), "--dry-run"));
    assertTrue(output().contains("1.1.0 → 2.0.0"), output());
    assertTrue(output().contains("Blocked:"), output());
  }

  @Test
  void anEditedProfileBecomesTheNextLibraryVersionModelsUpgradeTo() throws Exception {
    var p = temp.resolve("p");
    assertEquals(0, run("project", "init", p.toString()));
    assertEquals(
        0,
        run("project", "import", p.toString(), SAMPLES.resolve("services-landscape").toString()));
    var edits = temp.resolve("sla.json");
    Files.writeString(
        edits,
        """
        {"edits": [
          {"op": "putProperty", "stereotype": "Service",
           "property": {"key": "sla", "label": "SLA (%)", "type": "decimal"}}
        ]}
        """);
    var id = "com.example.services";
    assertEquals(
        0,
        run(
            "project",
            "edit-profile",
            p.toString(),
            edits.toString(),
            "--profile",
            id,
            "--dry-run"),
        output());
    assertTrue(output().contains("Edited " + id + " 1.0.0 → 1.1.0 (additive)"), output());
    assertTrue(output().contains("ADDED PROPERTY " + id + ":Service.sla"), output());
    assertTrue(output().contains("nothing was added"), output());
    assertEquals(
        1,
        Project.open(p)
            .profiles()
            .repository()
            .versions(new dev.architect.model.generic.ProfileId(id))
            .size());

    assertEquals(
        0,
        run("project", "edit-profile", p.toString(), edits.toString(), "--profile", id),
        output());
    assertTrue(output().contains("Added profile " + id + "@1.1.0 to the library"), output());
    assertTrue(output().contains("models/shop-landscape  Shop landscape  ready"), output());
    assertTrue(Files.isDirectory(p.resolve("profiles/" + id + "-1.1.0")));

    assertEquals(0, run("project", "upgrade", p.toString(), "--profile", id), output());
    assertTrue(output().contains("upgraded"), output());
    assertEquals(0, run("project", "validate", p.toString()), output());

    // Edits that break the profile add nothing.
    Files.writeString(edits, "[{\"op\": \"remove\", \"kind\": \"stereotype\", \"id\": \"Team\"}]");
    assertEquals(
        1, run("project", "edit-profile", p.toString(), edits.toString(), "--profile", id));
    assertTrue(output().contains("nothing was added"), output());
    Files.writeString(edits, "[{\"op\": \"rename\"}]");
    assertEquals(
        1, run("project", "edit-profile", p.toString(), edits.toString(), "--profile", id));
    assertTrue(output().contains("INVALID_EDIT"), output());
    Files.writeString(edits, "[{\"op\": \"setLabel\", \"label\": \"UML\"}]");
    assertEquals(
        1,
        run(
            "project",
            "edit-profile",
            p.toString(),
            edits.toString(),
            "--profile",
            "org.architect.uml"));
    assertTrue(output().contains("NOT_IN_LIBRARY"), output());
    assertEquals(2, run("project", "edit-profile", p.toString(), edits.toString()));
  }

  @Test
  void validateResolvesReferencesToOtherModelsOfTheProject() throws Exception {
    var p = temp.resolve("p");
    assertEquals(0, run("project", "init", p.toString()));
    assertEquals(
        0,
        run("project", "import", p.toString(), SAMPLES.resolve("services-landscape").toString()));
    assertEquals(
        0,
        run(
            "project",
            "new",
            p.toString(),
            "--name",
            "Search",
            "--profile",
            "com.example.services"));
    var project = Project.open(p);
    var search = project.find("Search").orElseThrow();
    var landscape = project.find("Shop landscape").orElseThrow();
    var payments =
        dev.architect.storage.GenericReader.load(project.folder(landscape))
            .snapshot()
            .items()
            .stream()
            .filter(
                i ->
                    i.get("name")
                        .equals(
                            java.util.Optional.of(
                                new dev.architect.model.generic.Value.Text("Payments"))))
            .findFirst()
            .orElseThrow()
            .id();
    try (var session = dev.architect.commands.generic.Session.open(project.folder(search))) {
      session.setForeignModels(
          new dev.architect.project.ProjectModels(
              project, search.id(), ModelCommands.RUNTIME.capabilities()));
      var root = session.state().snapshot().modelId();
      var team =
          session
              .execute(
                  new dev.architect.commands.generic.CreateItem(
                      new dev.architect.model.generic.StereotypeId("com.example.services", "Team"),
                      root,
                      java.util.Map.of(
                          "name", new dev.architect.model.generic.Value.Text("Search"))))
              .created()
              .getFirst();
      var service =
          session
              .execute(
                  new dev.architect.commands.generic.CreateItem(
                      new dev.architect.model.generic.StereotypeId(
                          "com.example.services", "Service"),
                      team,
                      java.util.Map.of(
                          "name", new dev.architect.model.generic.Value.Text("Indexer"))))
              .created()
              .getFirst();
      session.execute(
          dev.architect.commands.generic.SetValue.of(
              service, "onCall", new dev.architect.model.generic.Value.Ref(payments)));
      var map =
          session
              .execute(
                  new dev.architect.commands.generic.CreateDiagram(
                      new dev.architect.model.generic.DiagramTypeId(
                          "com.example.services", "ServiceMap"),
                      root,
                      "Search map"))
              .created()
              .getFirst();
      session.execute(
          new dev.architect.commands.generic.AddNode(
              map, payments, dev.architect.model.Bounds.of(20, 20, 300, 200)));
      session.save();
    }
    assertEquals(0, run("validate", project.folder(search).toString()), output());
    assertFalse(output().contains("UNRESOLVED_MODEL_REFERENCE"), output());
    assertEquals(0, run("project", "validate", p.toString()), output());
    // The diagram draws the other model's team, marked as foreign.
    var svg = temp.resolve("map.svg");
    assertEquals(
        0,
        run(
            "export",
            project.folder(search).toString(),
            "--diagram",
            "Search map",
            "--output",
            svg.toString()),
        output());
    var drawn = java.nio.file.Files.readString(svg);
    assertTrue(drawn.contains("Payments") && drawn.contains("↗"), drawn);

    // A rename in the owning model reaches the other model's table with refresh-references.
    try (var session = dev.architect.commands.generic.Session.open(project.folder(landscape))) {
      session.execute(
          dev.architect.commands.generic.SetValue.of(
              payments, "name", new dev.architect.model.generic.Value.Text("Billing")));
      session.save();
    }
    assertEquals(0, run("project", "refresh-references", p.toString()), output());
    assertTrue(output().contains("models/search  Search  updated"), output());
    var table =
        dev.architect.profiles.model.ForeignRefs.of(
            dev.architect.storage.GenericReader.load(project.folder(search)).snapshot());
    assertEquals("Billing", table.get(payments).name());
    assertEquals(0, run("project", "refresh-references", p.toString()), output());
    assertTrue(output().contains("models/search  Search  unchanged"), output());

    // A copy outside the project still validates; the reference is an unresolved warning.
    var copy = temp.resolve("copy");
    dev.architect.testkit.DirectoryContents.copy(project.folder(search), copy);
    assertEquals(0, run("validate", copy.toString()), output());
    assertTrue(output().contains("UNRESOLVED_MODEL_REFERENCE"), output());
    assertEquals(
        0,
        run("export", copy.toString(), "--diagram", "Search map", "--output", svg.toString()),
        output());
    assertTrue(output().contains("other model not available"), output());
  }

  /**
   * Importing another model's XMI never takes over its elements: the detail model gets its own
   * copies under new IDs, and the high-level element it specializes stays the other model's,
   * read-only.
   */
  @Test
  void importingAnotherModelsXmiLeavesItsElementsToIt() throws Exception {
    var p = temp.resolve("p");
    assertEquals(0, run("project", "init", p.toString()));
    for (var name : java.util.List.of("High", "Detail"))
      assertEquals(
          0,
          run("project", "new", p.toString(), "--name", name, "--profile", "org.architect.uml"),
          output());
    var project = Project.open(p);
    var high = project.find("High").orElseThrow();
    var detail = project.find("Detail").orElseThrow();
    var caps = ModelCommands.RUNTIME.capabilities();
    java.util.function.Function<String, dev.architect.model.generic.StereotypeId> uml =
        name -> new dev.architect.model.generic.StereotypeId("org.architect.uml", name);
    java.util.function.Function<String, java.util.Map<String, dev.architect.model.generic.Value>>
        named = name -> java.util.Map.of("name", new dev.architect.model.generic.Value.Text(name));
    java.util.UUID payments;
    try (var session =
        dev.architect.commands.generic.Session.open(
            project.folder(high), caps, java.util.UUID::randomUUID, 100)) {
      payments =
          session
              .execute(
                  new dev.architect.commands.generic.CreateItem(
                      uml.apply("Component"),
                      session.state().snapshot().modelId(),
                      named.apply("Payments")))
              .created()
              .getFirst();
      session.save();
    }
    try (var session =
        dev.architect.commands.generic.Session.open(
            project.folder(detail), caps, java.util.UUID::randomUUID, 100)) {
      session.setForeignModels(new dev.architect.project.ProjectModels(project, detail.id(), caps));
      var impl =
          session
              .execute(
                  new dev.architect.commands.generic.CreateItem(
                      uml.apply("Component"),
                      session.state().snapshot().modelId(),
                      named.apply("Payments impl")))
              .created()
              .getFirst();
      session.execute(
          new dev.architect.commands.generic.CreateItem(
              uml.apply("Generalization"),
              impl,
              java.util.Map.of("general", new dev.architect.model.generic.Value.Ref(payments))));
      session.save();
    }
    var xmi = temp.resolve("high.xmi");
    assertEquals(
        0,
        run("export-xmi", project.folder(high).toString(), "--output", xmi.toString()),
        output());
    assertTrue(Files.readString(xmi).contains("_" + payments), "the XMI carries its ID");
    assertEquals(0, run("import-xmi", project.folder(detail).toString(), xmi.toString()), output());

    var saved = dev.architect.storage.GenericReader.load(project.folder(detail), caps).snapshot();
    assertTrue(saved.item(payments).isEmpty(), "no record of the detail model took its ID");
    assertEquals(
        high.id(),
        dev.architect.profiles.model.ForeignRefs.of(saved).get(payments).model(),
        "still the high-level model's element");
    assertEquals(0, run("project", "validate", p.toString()), output());
  }

  @Test
  void aModelIsRemovedUnlessOthersReferenceIt() throws Exception {
    var p = temp.resolve("p");
    assertEquals(0, run("project", "init", p.toString()));
    assertEquals(
        0, run("project", "import", p.toString(), SAMPLES.resolve("shop").toString()), output());
    assertEquals(
        0,
        run("project", "import", p.toString(), SAMPLES.resolve("services-landscape").toString()));
    var out = temp.resolve("out/shop");
    assertEquals(
        0, run("project", "remove", p.toString(), "Shop", "--move-to", out.toString()), output());
    assertTrue(output().contains("Removed model 'Shop' (models/shop); moved to"), output());
    assertFalse(Files.exists(p.resolve("models/shop")));
    assertEquals(0, run("validate", out.toString()), output());
    assertEquals(1, Project.open(p).models().size());
    assertEquals(0, run("project", "validate", p.toString()), output());
    assertFalse(output().contains("UNLISTED_MODEL"), output());

    // A model another model references needs --force.
    assertEquals(
        0,
        run(
            "project",
            "new",
            p.toString(),
            "--name",
            "Search",
            "--profile",
            "com.example.services"));
    var project = Project.open(p);
    var search = project.find("Search").orElseThrow();
    var landscape = project.find("Shop landscape").orElseThrow();
    var payments =
        dev.architect.storage.GenericReader.load(project.folder(landscape))
            .snapshot()
            .items()
            .stream()
            .filter(
                i ->
                    i.get("name")
                        .equals(
                            java.util.Optional.of(
                                new dev.architect.model.generic.Value.Text("Payments"))))
            .findFirst()
            .orElseThrow()
            .id();
    try (var session = dev.architect.commands.generic.Session.open(project.folder(search))) {
      session.setForeignModels(
          new dev.architect.project.ProjectModels(
              project, search.id(), ModelCommands.RUNTIME.capabilities()));
      var map =
          session
              .execute(
                  new dev.architect.commands.generic.CreateDiagram(
                      new dev.architect.model.generic.DiagramTypeId(
                          "com.example.services", "ServiceMap"),
                      session.state().snapshot().modelId(),
                      "Map"))
              .created()
              .getFirst();
      session.execute(
          new dev.architect.commands.generic.AddNode(
              map, payments, dev.architect.model.Bounds.of(0, 0, 200, 100)));
      session.save();
      // Open models are not removed.
      assertEquals(1, run("project", "remove", p.toString(), "Search", "--force"));
      assertTrue(output().contains("MODEL_IN_USE"), output());
    }
    assertEquals(1, run("project", "remove", p.toString(), landscape.id().toString()));
    assertTrue(output().contains("Search (1 element(s))"), output());
    assertTrue(output().contains("Nothing was removed"), output());
    assertEquals(
        0, run("project", "remove", p.toString(), landscape.id().toString(), "--force"), output());
    assertTrue(output().contains("its folder was deleted"), output());
    assertFalse(Files.exists(p.resolve(landscape.path())));
    assertEquals(0, run("project", "validate", p.toString()), output());
    assertTrue(output().contains("models/search: 0 error(s), 1 warning(s)"), output());
    assertEquals(1, run("project", "remove", p.toString(), "nope"));
    assertEquals(2, run("project", "remove", p.toString()));
  }

  @Test
  void usageErrors() {
    assertEquals(2, run("project"));
    assertEquals(2, run("project", "bogus", "x"));
    assertEquals(2, run("project", "import", "x"));
    assertEquals(2, run("project", "new", "x"));
    assertEquals(2, run("project", "list", "x", "--name", "n"));
  }
}
