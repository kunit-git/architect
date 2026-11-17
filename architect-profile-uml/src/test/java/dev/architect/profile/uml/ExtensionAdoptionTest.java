package dev.architect.profile.uml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.CommandException;
import dev.architect.commands.generic.*;
import dev.architect.model.generic.ProfileId;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.storage.GenericLayout;
import dev.architect.storage.ModelLayout;
import dev.architect.testkit.DirectoryContents;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Adopting and dropping an extension of the model's profile (PX1 of FIX_ARCH.md): a saved UML model
 * changes to the derived {@code uml-services} profile without touching a record, and back once no
 * record uses what the extension adds.
 */
class ExtensionAdoptionTest {
  static final StereotypeId MICROSERVICE = RetypeTest.MICROSERVICE;

  @TempDir Path temp;

  /** {@code samples/profiles/uml-services}, which depends on the bundled UML version. */
  Path rebasedServices() {
    return UmlDerivedProfileTest.DIR;
  }

  /** The shop sample's OrderService component. */
  static UUID orderService(Session session) {
    return session.state().snapshot().items().stream()
        .filter(
            i ->
                i.get("name").orElse(null) instanceof Value.Text t
                    && t.value().equals("OrderService"))
        .findFirst()
        .orElseThrow()
        .id();
  }

  Session open(Path model) throws Exception {
    return Session.open(
        model, UmlSamples.capabilities(), UUID::randomUUID, Editor.DEFAULT_HISTORY_LIMIT);
  }

  ProfileMigration.Plan plan(Session session, Object profile) {
    var snapshot = session.state().snapshot();
    var target =
        profile instanceof Path folder
            ? ProfileUpgrades.targetFolder(snapshot, UmlSamples.capabilities(), List.of(), folder)
            : ProfileUpgrades.target(
                snapshot, UmlSamples.capabilities(), List.of(), (ProfileId) profile, null);
    assertTrue(target.found(), target.problem());
    return ProfileMigration.plan(
        session.editor(),
        target.loaded().environment(),
        MigrateRecords.Mapping.NONE,
        UmlSamples.capabilities());
  }

  @Test
  void aSavedUmlModelAdoptsTheExtensionWithoutChangingARecord() throws Exception {
    var model = UmlSamples.write(temp.resolve("shop"), UmlSamples.shop());
    var services = rebasedServices();
    var before = DirectoryContents.read(model);
    try (var session = open(model)) {
      var umlDigest = session.state().environment();
      var plan = plan(session, services);
      assertTrue(plan.ok(), plan.blocking().toString());
      ProfileMigration.apply(session.editor(), plan);
      assertEquals(
          UmlDerivedProfileTest.NS,
          session.state().snapshot().manifest().profile().value(),
          "the model now selects the extension");
      session.save();
      var changed = DirectoryContents.changedPaths(before, DirectoryContents.read(model));
      for (var path : changed)
        assertTrue(
            path.equals(ModelLayout.MANIFEST)
                || path.equals(GenericLayout.LOCK)
                || path.startsWith(GenericLayout.PACKAGES + "/"),
            "only the binding is written, not " + path);

      session.editor().undo();
      assertEquals(umlDigest, session.state().environment(), "undo restores the UML binding");
      session.editor().redo();

      // Microservices are now available on existing items.
      session.editor().execute(new Retype(orderService(session), MICROSERVICE));
      session.save();
    }
    try (var session = open(model)) {
      assertEquals(
          MICROSERVICE,
          session.state().snapshot().item(orderService(session)).orElseThrow().stereotype());
    }
  }

  @Test
  void droppingTheExtensionIsRefusedWhileARecordUsesIt() throws Exception {
    var model = UmlSamples.write(temp.resolve("shop"), UmlSamples.shop());
    try (var session = open(model)) {
      ProfileMigration.apply(session.editor(), plan(session, rebasedServices()));
      session.editor().execute(new Retype(orderService(session), MICROSERVICE));

      var blocked = plan(session, UmlProfile.ID);
      assertFalse(blocked.ok());
      assertEquals("PROFILE_IN_USE", blocked.blocking().getFirst().code());
      assertTrue(blocked.blocking().getFirst().ids().contains(orderService(session)));

      session.editor().execute(new Retype(orderService(session), Uml.id("Component")));
      var drop = plan(session, UmlProfile.ID);
      assertTrue(drop.ok(), drop.blocking().toString());
      ProfileMigration.apply(session.editor(), drop);
      assertEquals(UmlProfile.ID, session.state().snapshot().manifest().profile());
    }
  }

  /**
   * PX5 with PX1 and PX2: a microservice drawn from UML's component diagram, as extended, is
   * retyped and the extension dropped; the diagram stays, its view now UML's component box.
   */
  @Test
  void aDiagramDrawnWithTheExtensionsToolsSurvivesDroppingIt() throws Exception {
    var model = UmlSamples.write(temp.resolve("shop"), UmlSamples.shop());
    try (var session = open(model)) {
      ProfileMigration.apply(session.editor(), plan(session, rebasedServices()));
      var root = session.state().snapshot().modelId();
      var component =
          new dev.architect.model.generic.DiagramTypeId(UmlProfile.ID.value(), "ComponentDiagram");
      var diagram =
          session
              .editor()
              .execute(new CreateDiagram(component, root, "Services"))
              .created()
              .getFirst();
      var result =
          session
              .editor()
              .execute(
                  new RunRecipe(
                      diagram,
                      "microservice",
                      Map.of("owner", root),
                      dev.architect.model.Point.of(40, 40)));
      var service =
          result.created().stream()
              .filter(id -> result.state().snapshot().item(id).isPresent())
              .findFirst()
              .orElseThrow();
      assertEquals(UmlDerivedProfileTest.NS + ":Microservice.box", viewOf(session, service));

      session.editor().execute(new Retype(service, Uml.id("Component")));
      assertEquals("org.architect.uml:Component.box", viewOf(session, service));
      var drop = plan(session, UmlProfile.ID);
      assertTrue(drop.ok(), drop.blocking().toString());
      ProfileMigration.apply(session.editor(), drop);
      session.save();
    }
    try (var session = open(model)) {
      assertEquals(UmlProfile.ID, session.state().snapshot().manifest().profile());
      var diagram =
          session.state().snapshot().diagrams().values().stream()
              .filter(d -> d.name().equals("Services"))
              .findFirst()
              .orElseThrow();
      assertTrue(
          session.state().snapshot().nodes().values().stream()
              .anyMatch(
                  v ->
                      v.diagramId().equals(diagram.id())
                          && v.presentation().equals("org.architect.uml:Component.box")));
    }
  }

  private static String viewOf(Session session, UUID item) {
    return session.state().snapshot().nodes().values().stream()
        .filter(v -> v.itemId().equals(item))
        .findFirst()
        .orElseThrow()
        .presentation();
  }

  /** A model of an earlier UML adopts the extension: the base moves too, as one undo step. */
  @Test
  void adoptingAnExtensionOfANewerBaseUpgradesTheBaseInTheSameEdit() {
    var older =
        UmlProfile.releasedPackages().stream()
            .filter(p -> p.version().toString().equals("1.1.0"))
            .findFirst()
            .orElseThrow();
    var caps = UmlSamples.capabilities();
    var env = dev.architect.profiles.Profiles.compile(older, caps.bundledRepository(), caps);
    assertTrue(env.ok(), env.problems().toString());
    var editor =
        new Editor(
            dev.architect.profiles.model.Snapshot.create(
                UUID.randomUUID(), "Old", env.environment()));
    var before = editor.state().environment();
    var target =
        ProfileUpgrades.targetFolder(
            editor.state().snapshot(), caps, List.of(), UmlDerivedProfileTest.DIR);
    assertTrue(target.found(), target.problem());
    var plan =
        ProfileMigration.plan(
            editor, target.loaded().environment(), MigrateRecords.Mapping.NONE, caps);
    assertTrue(plan.ok(), plan.blocking().toString());
    ProfileMigration.apply(editor, plan);
    var packages = editor.state().snapshot().environment().packages();
    assertTrue(
        packages.stream()
            .anyMatch(p -> p.id().equals(UmlProfile.ID) && p.version().equals(UmlProfile.VERSION)),
        "the base moved to " + UmlProfile.VERSION);
    editor.undo();
    assertEquals(before, editor.state().environment(), "one undo restores UML 1.1.0");
  }

  @Test
  void anUnrelatedProfileIsNotATarget() throws Exception {
    var model = UmlSamples.write(temp.resolve("shop"), UmlSamples.shop());
    try (var session = open(model)) {
      var target =
          ProfileUpgrades.targetFolder(
              session.state().snapshot(),
              UmlSamples.capabilities(),
              List.of(),
              dev.architect.testkit.TestProfiles.servicesDir());
      assertFalse(target.found());
      assertTrue(target.problem().contains("neither extends"), target.problem());
      var direct =
          assertThrows(
              CommandException.class,
              () ->
                  session
                      .editor()
                      .execute(new ChangeProfile(dev.architect.testkit.TestProfiles.services())));
      assertEquals("PROFILE_CHANGE_UNSUPPORTED", direct.code());
    }
  }
}
