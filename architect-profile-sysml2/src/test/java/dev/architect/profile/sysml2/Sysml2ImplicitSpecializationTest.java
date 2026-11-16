package dev.architect.profile.sysml2;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.profile.kerml.KermlProfile;
import dev.architect.profile.kerml.semantics.Kerml;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * The implicit specializations of KerML 1.0 and SysML 2.0 (their {@code check…Specialization}
 * constraints): an element of each kind, binary when the constraint says so, has the library type
 * the standard names among its supertypes, through the resolver's implicit generals. The table
 * {@code implicit-specializations.csv} is taken from the constraint texts; kinds the profiles do
 * not store as elements (expressions are text) are skipped, and so are conditional constraints (a
 * composite subaction, a feature typed by a structure), which are not in the table.
 */
class Sysml2ImplicitSpecializationTest {
  record Row(String constraint, String ns, String kind, boolean binary, List<String> general) {}

  static List<Row> rows() throws IOException {
    try (var in =
        Sysml2ImplicitSpecializationTest.class.getResourceAsStream(
            "implicit-specializations.csv")) {
      var rows = new ArrayList<Row>();
      for (var line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
        if (line.isBlank() || line.startsWith("#")) continue;
        var f = line.split(",");
        rows.add(
            new Row(
                f[0],
                f[1].equals("kerml") ? KermlProfile.NS : Sysml2Profile.NS,
                f[2],
                Boolean.parseBoolean(f[3]),
                List.of(f[4].split("::"))));
      }
      return rows;
    }
  }

  @Test
  void everyKindHasTheImplicitGeneralTheStandardNames() throws IOException {
    var env = Sysml2Environments.sysml();
    var failures = new ArrayList<String>();
    int checked = 0;
    for (var row : rows()) {
      var stereotype = new StereotypeId(row.ns(), row.kind());
      if (env.stereotype(stereotype).isEmpty()) continue;
      var items = new ArrayList<Item>();
      var pkg = new UUID(1, 1);
      items.add(
          new Item(
              pkg,
              null,
              new StereotypeId(KermlProfile.NS, "Package"),
              Map.of("name", new Value.Text("P"))));
      var id = new UUID(1, 2);
      items.add(new Item(id, pkg, stereotype, Map.of("name", new Value.Text("x"))));
      if (row.binary())
        for (int i = 0; i < 2; i++)
          items.add(
              new Item(
                  new UUID(1, 10 + i),
                  id,
                  new StereotypeId(KermlProfile.NS, "Feature"),
                  Map.of("name", new Value.Text("e" + i), "isEnd", new Value.Bool(true))));
      var lookup = ItemLookup.of(items);
      var kerml = Kerml.of(env, lookup);
      var general = kerml.resolve(row.general(), pkg, null);
      if (general == null || !general.ok()) {
        failures.add(row.constraint() + ": " + String.join("::", row.general()) + " not found");
        continue;
      }
      checked++;
      // Through the derived Type.supertypes, the evidence of the coverage rows.
      var supertypes = env.value(lookup, items.get(1), "supertypes").orElse(null);
      if (!(supertypes instanceof Value.Many m
          && m.values().contains(new Value.Ref(general.element()))))
        failures.add(
            row.constraint()
                + ": a "
                + (row.binary() ? "binary " : "")
                + row.kind()
                + " does not specialize "
                + String.join("::", row.general())
                + " (its generals: "
                + kerml.generals(id).stream().map(kerml::qualifiedName).toList()
                + ")");
    }
    assertEquals(List.of(), failures, String.join("\n", failures));
    assertTrue(checked > 70, "checked " + checked);
  }

  @Test
  void everyGeneralInContextIsALibraryElement() {
    var env = Sysml2Environments.sysml();
    var kerml = Kerml.of(env, ItemLookup.of(List.of()));
    var missing = new ArrayList<String>();
    var entries = new ArrayList<>(Sysml2Language.inContext());
    entries.addAll(
        dev.architect.profile.kerml.semantics.Implicit.kerml().entries().stream()
            .filter(e -> e.when() != null)
            .toList());
    for (var e : entries) {
      var r = kerml.resolve(e.general(), null, null);
      if (r == null || !r.ok()) missing.add(e.stereotype().name() + " " + e.general());
    }
    assertEquals(List.of(), missing);
  }
}
