package dev.architect.desktop;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.generic.DiagramTypeId;
import dev.architect.profile.uml.Uml;
import dev.architect.profile.uml.UmlSamples;
import dev.architect.profiles.ProfileEnvironment;
import java.awt.Color;
import java.util.*;
import org.junit.jupiter.api.Test;

/** The tree's type icons for the UML profile: forms by row kind, diagram colors, distinct marks. */
class TreeIconsTest {
  private final ProfileEnvironment env = UmlSamples.environment();

  @Test
  void elementIconsTakeTheirDiagramFillAndNoTwoLookAlike() {
    var seen = new HashMap<List<Object>, String>();
    for (var type : env.stereotypes()) {
      if (type.isAbstract()) continue;
      var icon = TreeIcons.forStereotype(env, type.id());
      if (env.isConnection(type.id())) {
        assertInstanceOf(TreeIcons.ConnectionIcon.class, icon, type.id().toString());
        continue;
      }
      var element = assertInstanceOf(TreeIcons.ElementIcon.class, icon, type.id().toString());
      var previous = seen.put(List.of(element.mark, element.fill), type.id().toString());
      assertNull(previous, type.id() + " looks like " + previous);
    }
    assertEquals(new Color(0xdbeafe), fill("Class"));
    assertEquals(new Color(0xdcfce7), fill("Component"));
    assertEquals(new Color(0xede9fe), fill("Interface"));
    assertEquals(new Color(0xeef2f6), fill("Package"), "the package default fill");
  }

  @Test
  void connectionsAreDashedLikeTheirLines() {
    assertTrue(connection("Dependency").dashed);
    assertFalse(connection("Association").dashed);
  }

  @Test
  void diagramsTablesAndMatricesHaveTheirOwnForms() {
    var tabs = new HashSet<String>();
    for (var type : env.diagramTypes()) {
      var icon = TreeIcons.forDiagramType(env, type.id());
      if (type.isMatrix()) assertInstanceOf(TreeIcons.MatrixIcon.class, icon);
      else if (type.isTable()) assertInstanceOf(TreeIcons.TableIcon.class, icon);
      else
        assertTrue(
            tabs.add(assertInstanceOf(TreeIcons.DiagramIcon.class, icon).tab),
            type.id() + " shares its tab");
    }
    var classTable =
        (TreeIcons.TableIcon)
            TreeIcons.forDiagramType(env, new DiagramTypeId(Uml.NS, "ClassTable"));
    assertEquals(fill("Class"), classTable.tint);
  }

  @Test
  void inkIsADarkShadeOfTheFill() {
    var ink = TreeIcons.ink(new Color(0xdbeafe));
    float[] hsb = Color.RGBtoHSB(ink.getRed(), ink.getGreen(), ink.getBlue(), null);
    assertTrue(hsb[2] < 0.5f);
    assertEquals(Color.WHITE, TreeIcons.ink(new Color(0x2b2b2b)));
  }

  private Color fill(String stereotype) {
    return ((TreeIcons.ElementIcon) TreeIcons.forStereotype(env, Uml.id(stereotype))).fill;
  }

  private TreeIcons.ConnectionIcon connection(String stereotype) {
    return (TreeIcons.ConnectionIcon) TreeIcons.forStereotype(env, Uml.id(stereotype));
  }
}
