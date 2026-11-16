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

  /** {@code samples/profiles/uml-services} depending on the bundled UML version. */
  Path rebasedServices() throws Exception {
    var dir = temp.resolve("uml-services");
    DirectoryContents.copy(UmlDerivedProfileTest.DIR, dir);
    var manifest = dir.resolve("profile.json");
    var text = Files.readString(manifest);
    var rebased =
        text.replaceFirst(
            "(\"id\": \"org.architect.uml\",\\s*\"version\": )\"[0-9.]+\"",
            "$1\"" + UmlProfile.VERSION + "\"");
    assertNotEquals(text, rebased);
    Files.writeString(manifest, rebased);
    return dir;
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
        model, UmlSamples.capabilities(), Map.of(), UUID::randomUUID, Editor.DEFAULT_HISTORY_LIMIT);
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
