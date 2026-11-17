package dev.architect.profile.uml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.*;
import dev.architect.diagrams.profile.ProfileScene;
import dev.architect.model.Bounds;
import dev.architect.model.Point;
import dev.architect.model.generic.*;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.*;
import dev.architect.profiles.model.Snapshot;
import dev.architect.storage.GenericCodec;
import java.lang.ref.WeakReference;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class UmlRegressionTest {
  private final ProfileEnvironment env = UmlEnvironments.uml();
  private final Editor editor = new Editor(Snapshot.create(UUID.randomUUID(), "Model", env));
  private final UUID root = editor.state().snapshot().modelId();

  private UUID create(String kind, UUID owner, Map<String, Value> values) {
    return editor.execute(new CreateItem(Uml.id(kind), owner, values)).created().getFirst();
  }

  @ParameterizedTest
  @CsvSource({
    "createMessage,false",
    "deleteMessage,false",
    "createMessage,true",
    "deleteMessage,true"
  })
  void missingMessageEndsAreReportedEvenInsideParallelOperands(String sort, boolean parallel) {
    var interaction = create("Interaction", root, Map.of("name", new Text("I")));
    var sender = create("Lifeline", interaction, Map.of("name", new Text("a")));
    var receiver = create("Lifeline", interaction, Map.of("name", new Text("b")));
    var enclosing = interaction;
    if (parallel) {
      var fragment =
          create(
              "CombinedFragment", interaction, Map.of("interactionOperator", new Literal("par")));
      enclosing = create("InteractionOperand", fragment, Map.of());
      create("InteractionOperand", fragment, Map.of());
    }
    var message =
        create(
            "Message",
            sender,
            Map.of(
                "receiver",
                new Ref(receiver),
                "enclosing",
                new Ref(enclosing),
                "messageSort",
                new Literal(sort)));
    var valid = editor.state().snapshot();
    var item = valid.item(message).orElseThrow();
    var missingReceiver = valid.edit().put(item.with("receiver", null)).build();
    var findings = assertDoesNotThrow(() -> new Validation(env).check(missingReceiver));
    assertTrue(
        findings.stream()
            .anyMatch(
                f ->
                    f.code().equals("MESSAGE_RECEIVER_REQUIRED")
                        && f.diagnostic().ids().contains(message)
                        && f.diagnostic().path().equals("receiver")),
        findings.toString());
    var missingSender = valid.edit().put(item.withOwner(null, null)).build();
    findings = assertDoesNotThrow(() -> new Validation(env).check(missingSender));
    assertTrue(
        findings.stream()
            .anyMatch(
                f -> f.code().equals("MISSING_OWNER") && f.diagnostic().ids().contains(message)),
        findings.toString());
  }

  @Test
  void sequenceFrameBoundsSurviveCodecRoundTripWithNestedFragments() throws Exception {
    var interaction = create("Interaction", root, Map.of("name", new Text("I")));
    var a = create("Lifeline", interaction, Map.of("name", new Text("a")));
    var b = create("Lifeline", interaction, Map.of("name", new Text("b")));
    var diagram =
        editor
            .execute(
                new CreateDiagram(
                    new DiagramTypeId("org.architect.uml", "SequenceDiagram"), interaction, "I"))
            .created()
            .getFirst();
    editor.execute(new AddNode(diagram, a, Bounds.of(0, 0, 100, 40)));
    editor.execute(new AddNode(diagram, b, Bounds.of(200, 0, 100, 40)));
    var frame =
        editor.state().snapshot().nodes().values().stream()
            .filter(n -> n.diagramId().equals(diagram) && n.itemId().equals(interaction))
            .findFirst()
            .orElseThrow()
            .id();
    var owner = interaction;
    UUID outerView = null;
    for (int i = 0; i < 3; i++) {
      var result =
          editor.execute(
              new RunRecipe(
                  diagram, "altFragment", Map.of("owner", owner), Point.of(0, 100), null));
      var snapshot = result.state().snapshot();
      var fragment =
          result.created().stream()
              .map(snapshot::item)
              .flatMap(Optional::stream)
              .filter(item -> item.stereotype().equals(Uml.id("CombinedFragment")))
              .findFirst()
              .orElseThrow();
      if (outerView == null)
        outerView =
            snapshot.nodes().values().stream()
                .filter(n -> n.itemId().equals(fragment.id()))
                .findFirst()
                .orElseThrow()
                .id();
      owner = Uml.of(env, snapshot).operands(fragment.id()).getFirst().id();
    }
    var snapshot = editor.state().snapshot();
    var copy = snapshot.edit();
    for (var item : snapshot.items())
      copy.put(GenericCodec.decodeItem(env, GenericCodec.encode(env, item)));
    var layouts =
        dev.architect.diagrams.profile.Layouts.of(
            dev.architect.profile.uml.UmlProfile.install(
                dev.architect.profiles.Capabilities.none()));
    var before = ProfileScene.of(snapshot, diagram, layouts);
    var after = ProfileScene.of(copy.build(), diagram, layouts);
    var bounds = after.node(frame).orElseThrow().bounds();
    assertEquals(before.node(frame).orElseThrow().bounds(), bounds);
    assertTrue(bounds.contains(after.node(outerView).orElseThrow().bounds()));
  }

  @Test
  void cachedUmlViewsDoNotKeepDiscardedSnapshotsAlive() throws Exception {
    var snapshot = editor.state().snapshot();
    var live = Uml.of(env, snapshot);
    assertSame(live, Uml.of(env, snapshot), "reuse a live view of the same snapshot");
    var discarded = cacheTemporarySnapshot();
    for (int attempt = 0; attempt < 100 && discarded.get() != null; attempt++) {
      System.gc();
      Thread.sleep(20);
    }
    assertNull(discarded.get(), "the static cache must not retain discarded snapshots");
    java.lang.ref.Reference.reachabilityFence(live);
  }

  private WeakReference<Snapshot> cacheTemporarySnapshot() {
    var snapshot = Snapshot.create(UUID.randomUUID(), "Temporary", env);
    new Validation(env).check(snapshot);
    return new WeakReference<>(snapshot);
  }
}
