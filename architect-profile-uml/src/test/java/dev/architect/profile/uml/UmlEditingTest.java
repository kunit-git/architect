package dev.architect.profile.uml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.generic.StereotypeId;
import dev.architect.profiles.*;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * Milestone 4c's property editing for every construct, nonvisual ones included: each concrete UML
 * stereotype can be created, in the model tree under an owner reached from the model or by a
 * diagram tool, and the values the tree cannot leave empty are ones it asks for. The forms show
 * every property of the stereotype ({@link Forms}), so what is created can be edited.
 */
class UmlEditingTest {
  private final ProfileEnvironment env = UmlSamples.environment();

  @Test
  void treeIconsMarkConcreteElementsAndDiagramTabs() {
    for (var type : env.stereotypes()) {
      var mark = type.treeIcon();
      if (type.isAbstract() || env.isConnection(type.id())) {
        assertNull(mark, type.id() + ": drawn by kind, or never a tree row");
        continue;
      }
      assertNotNull(mark, type.id().toString());
      assertTrue(mark.codePointCount(0, mark.length()) <= 2, type.id() + ": " + mark);
    }
    for (var c : List.of("Package", "Class", "Interface", "Activity", "State", "UseCase"))
      assertEquals(1, env.stereotype(Uml.id(c)).orElseThrow().treeIcon().length(), c);
    var tabs = new HashSet<String>();
    for (var type : env.diagramTypes()) {
      if (type.isTable() || type.isMatrix()) assertNull(type.treeIcon(), type.id().toString());
      else assertTrue(tabs.add(type.treeIcon()), type.id() + ": " + type.treeIcon());
    }
    assertTrue(tabs.containsAll(List.of("act", "pkg", "cmp", "uc", "sd", "stm")));
  }

  @Test
  void everyConcreteStereotypeIsCreatedInTheTreeOrByATool() {
    var tree = new HashSet<StereotypeId>(List.of(env.rootStereotype()));
    var todo = new ArrayDeque<StereotypeId>(tree);
    while (!todo.isEmpty()) for (var t : env.creatable(todo.pop())) if (tree.add(t)) todo.add(t);
    var tools = new HashSet<StereotypeId>();
    for (var d : env.diagramTypes())
      for (var r : d.recipes())
        for (var step : r.steps())
          if (step instanceof Recipe.Step.Create c) tools.add(c.stereotype());
    var missing = new TreeSet<String>();
    for (var s : env.stereotypes())
      if (!s.isAbstract() && !tree.contains(s.id()) && !tools.contains(s.id()))
        missing.add(s.id().name());
    assertEquals(Set.of(), missing);
    // The two connections without a tool are created under their owning end.
    assertTrue(env.creatable(Uml.id("Stereotype")).contains(Uml.id("Extension")));
    assertTrue(
        env.creatable(Uml.id("ProtocolStateMachine")).contains(Uml.id("ProtocolConformance")));
    // A connection is created under its owning end only, not wherever a role holds any element.
    assertFalse(env.creatable(Uml.id("ClassifierTemplateParameter")).contains(Uml.id("Extension")));
    assertFalse(env.creatable(Uml.id("Class")).contains(Uml.id("Association")));
  }

  @Test
  void requiredValuesWithoutDefaultsArePickedWhenCreating() {
    var unasked = new TreeSet<String>();
    for (var s : env.stereotypes()) {
      if (s.isAbstract() || (env.isConnection(s.id()) && !env.hasReferenceEnds(s.id()))) continue;
      for (var p : env.properties(s.id())) {
        if (p.derived() || p.lower() < 1 || p.defaultValue() != null || p.key().equals("name"))
          continue;
        var picked =
            p.type() instanceof ValueType.Reference
                || (p.type() instanceof ValueType.Enumeration && !p.many());
        if (!picked) unasked.add(s.id().name() + "." + p.key());
      }
    }
    assertEquals(Set.of(), unasked);
  }
}
