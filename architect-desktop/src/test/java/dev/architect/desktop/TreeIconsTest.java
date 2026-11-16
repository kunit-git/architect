package dev.architect.desktop;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.StereotypeId;
import dev.architect.profile.sysml1.Sysml1Profile;
import dev.architect.profile.sysml2.Sysml2Profile;
import dev.architect.profile.uml.Uml;
import dev.architect.profile.uml.UmlProfile;
import dev.architect.profile.uml.UmlSamples;
import dev.architect.profiles.Capabilities;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.ProfilePackage;
import dev.architect.profiles.Profiles;
import dev.architect.profiles.Repository;
import java.awt.Color;
import java.util.*;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The tree's type icons for the bundled profiles: forms by row kind, diagram colors, distinct
 * marks.
 */
class TreeIconsTest {
  private final ProfileEnvironment env = UmlSamples.environment();

  static Stream<String> bundled() {
    return Stream.of("uml", "sysml1", "kerml", "sysml2");
  }

  private static final Map<String, ProfileEnvironment> ENVIRONMENTS = new HashMap<>();

  static synchronized ProfileEnvironment bundled(String name) {
    return ENVIRONMENTS.computeIfAbsent(
        name,
        n ->
            switch (n) {
              case "uml" -> UmlSamples.environment();
              case "sysml1" ->
                  compile(
                      Sysml1Profile.bundledPackage(),
                      Sysml1Profile.install(UmlProfile.install(Capabilities.none())));
              case "kerml" ->
                  compile(
                      dev.architect.profile.kerml.KermlProfile.bundledPackage(),
                      dev.architect.profile.kerml.KermlProfile.install(Capabilities.none()));
              case "sysml2" ->
                  compile(
                      Sysml2Profile.bundledPackage(), Sysml2Profile.install(Capabilities.none()));
              default -> throw new IllegalArgumentException(n);
            });
  }

  private static ProfileEnvironment compile(ProfilePackage pkg, Capabilities capabilities) {
    var loaded = Profiles.compile(pkg, Repository.empty(), capabilities);
    if (!loaded.problems().isEmpty()) throw new AssertionError(loaded.problems());
    return loaded.environment();
  }

  @ParameterizedTest
  @MethodSource("bundled")
  void everyElementTypeHasATileInItsDiagramFillAndNoTwoLookAlike(String profile) {
    var env = bundled(profile);
    var seen = new HashMap<List<Object>, String>();
    var problems = new ArrayList<String>();
    for (var type : env.stereotypes()) {
      if (type.isAbstract()) continue;
      var icon = TreeIcons.forStereotype(env, type.id());
      if (env.isConnection(type.id())) {
        if (!(icon instanceof TreeIcons.ConnectionIcon))
          problems.add(type.id() + " is not drawn as a line");
        continue;
      }
      if (!(icon instanceof TreeIcons.ElementIcon element)) {
        problems.add(type.id() + " has no tree icon");
        continue;
      }
      var previous = seen.put(List.of(element.mark, element.fill), type.id().toString());
      if (previous != null) problems.add(type.id() + " looks like " + previous);
    }
    assertEquals(List.of(), problems);
  }

  @Test
  void elementIconsTakeTheirDiagramFill() {
    assertEquals(new Color(0xdbeafe), fill("Class"));
    assertEquals(new Color(0xdcfce7), fill("Component"));
    assertEquals(new Color(0xede9fe), fill("Interface"));
    assertEquals(new Color(0xeef2f6), fill("Package"), "the package default fill");
    var sysml1 = bundled("sysml1");
    assertEquals(new Color(0xdbeafe), fill(sysml1, Sysml1Profile.NS, "Block"));
    assertEquals(new Color(0xffe4e6), fill(sysml1, Sysml1Profile.NS, "Requirement"));
    var sysml2 = bundled("sysml2");
    assertEquals(new Color(0xdbeafe), fill(sysml2, Sysml2Profile.NS, "PartDefinition"));
    assertEquals(new Color(0xeef2f6), fill(sysml2, Sysml2Profile.NS, "PartUsage"));
  }

  @Test
  void connectionsAreDashedLikeTheirLines() {
    assertTrue(connection("Dependency").dashed);
    assertFalse(connection("Association").dashed);
  }

  @ParameterizedTest
  @MethodSource("bundled")
  void diagramsTablesAndMatricesHaveTheirOwnForms(String profile) {
    var env = bundled(profile);
    var tabs = new HashMap<String, DiagramTypeId>();
    for (var type : env.diagramTypes()) {
      var icon = TreeIcons.forDiagramType(env, type.id());
      if (type.isMatrix()) assertInstanceOf(TreeIcons.MatrixIcon.class, icon);
      else if (type.isTable()) assertInstanceOf(TreeIcons.TableIcon.class, icon);
      else {
        var tab = assertInstanceOf(TreeIcons.DiagramIcon.class, icon).tab;
        assertTrue(tab.length() <= 3, type.id() + " has a long tab: " + tab);
        var previous = tabs.put(tab, type.id());
        assertNull(previous, type.id() + " shares its tab with " + previous);
      }
    }
  }

  @Test
  void tablesAreTintedLikeTheirFirstRowType() {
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
    return fill(env, Uml.NS, stereotype);
  }

  private static Color fill(ProfileEnvironment env, String ns, String stereotype) {
    var icon = TreeIcons.forStereotype(env, new StereotypeId(ns, stereotype));
    return assertInstanceOf(TreeIcons.ElementIcon.class, icon, stereotype).fill;
  }

  private TreeIcons.ConnectionIcon connection(String stereotype) {
    return (TreeIcons.ConnectionIcon) TreeIcons.forStereotype(env, Uml.id(stereotype));
  }
}
