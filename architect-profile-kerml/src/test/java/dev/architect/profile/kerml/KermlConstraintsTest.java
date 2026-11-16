package dev.architect.profile.kerml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.Editor;
import dev.architect.commands.generic.ImportItems;
import dev.architect.commands.generic.SetValue;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.Value;
import dev.architect.profile.kerml.mapping.Language;
import dev.architect.profile.kerml.mapping.StableIds;
import dev.architect.profile.kerml.mapping.TextReader;
import dev.architect.profile.kerml.syntax.Dialect;
import dev.architect.profile.kerml.syntax.Parser;
import dev.architect.profiles.model.Snapshot;
import dev.architect.testkit.Ids;
import dev.architect.validation.SnapshotValidator;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * The KerML 1.0 constraints mapped one by one (SV2-07): for each, a text that satisfies it and a
 * variant that breaks it, reported under its code.
 */
class KermlConstraintsTest {
  Editor editor;

  /** The finding codes of {@code text} read into a new KerML model, sorted. */
  List<String> codes(String text) {
    var env = KermlProfileTest.env();
    var ids = Ids.seeded(5);
    editor = new Editor(Snapshot.create(ids.get(), "Constraints", env), ids, 100, Map.of());
    var parsed = Parser.parse(text, Dialect.KERML);
    assertEquals(List.of(), parsed.diagnostics(), text);
    var read =
        TextReader.read(
            env,
            Language.KERML,
            ItemLookup.of(List.of()),
            List.of(new TextReader.Source("text", parsed.root(), Dialect.KERML)),
            "",
            key -> StableIds.of("Constraints", key));
    assertEquals(List.of(), read.problems(), text);
    var root = editor.state().snapshot().modelId();
    var items = new ArrayList<Item>();
    for (var i : read.items())
      items.add(
          i.ownerId() != null
              ? i
              : new Item(
                  i.id(), root, null, i.order(), i.stereotype(), i.values(), i.extensions()));
    editor.execute(new ImportItems("text", items));
    return codes();
  }

  List<String> codes() {
    return new SnapshotValidator()
        .all(editor.state().snapshot()).stream().map(f -> f.diagnostic().code()).sorted().toList();
  }

  void pair(String code, String valid, String invalid) {
    assertEquals(List.of(), codes(valid), code + " valid");
    assertEquals(List.of(code), codes(invalid), code + " invalid");
  }

  Item named(String name) {
    return editor.state().snapshot().items().stream()
        .filter(i -> i.values().get("name") instanceof Value.Text t && t.value().equals(name))
        .findFirst()
        .orElseThrow();
  }

  @Test
  void typesSpecializeOnlyCompatibleKinds() {
    pair(
        "KIND_SPECIALIZATION",
        "package P { behavior B; behavior C :> B; }",
        "package P { struct E; behavior B :> E; }");
    pair(
        "KIND_SPECIALIZATION",
        "package P { datatype D; datatype E :> D; }",
        "package P { class K; datatype E :> K; }");
  }

  @Test
  void onlyBinaryAssociationsSpecializeBinaryLink() {
    pair(
        "BINARY_SPECIALIZATION",
        "package P { assoc L { end feature a; end feature b; end feature c; } }",
        "package P { assoc L :> Links::BinaryLink { end feature a; end feature b; end feature c; } }");
  }

  @Test
  void metadataIsTypedByOneConcreteMetaclass() {
    pair(
        "METADATA_METACLASS",
        "package P { metaclass Safety; class C { @Safety; } }",
        "package P { abstract metaclass Safety; class C { @Safety; } }");
  }

  @Test
  void onlyDefaultValuesAreOverridden() {
    pair(
        "VALUE_OVERRIDING",
        "package P { class V { feature m default = 1; } class W :> V { feature :>> m = 2; } }",
        "package P { class V { feature m = 1; } class W :> V { feature :>> m = 2; } }");
  }

  @Test
  void redefinitionsKeepDirectionAndEnds() {
    pair(
        "REDEFINITION_CONFORMANCE",
        "package P { behavior B { in x; } behavior C :> B { in y :>> x; } }",
        "package P { behavior B { in x; } behavior C :> B { out y :>> x; } }");
  }

  @Test
  void aFeatureDoesNotRedefineASibling() {
    pair(
        "REDEFINITION_FEATURING_TYPES",
        "package P { class A { feature a; } class B :> A { feature b :>> a; } }",
        "package P { class A { feature a; feature b :>> a; } }");
  }

  @Test
  void subsetsOfUniqueFeaturesAreUnique() {
    pair(
        "SUBSETTING_UNIQUENESS",
        "package P { class C { feature a[*] nonunique; feature b[*] nonunique :> a; } }",
        "package P { class C { feature a[*]; feature b[*] nonunique :> a; } }");
  }

  @Test
  void variableFeaturesBelongToOccurrences() {
    pair(
        "FEATURE_VARIABILITY",
        "package P { class C { var feature v := 0; } }",
        "package P { datatype D { var feature v; } }");
    assertEquals(
        List.of("FEATURE_VARIABILITY"), codes("package P { class C { feature v := 0; } }"));
  }

  @Test
  void filterConditionsAreBoolean() {
    pair(
        "FILTER_BOOLEAN",
        "package P { class C; } package Q { private import P::*[true]; }",
        "package P { class C; } package Q { private import P::*[1]; }");
  }

  @Test
  void typeOperandsAreNoneOrSeveralAndNotSelf() {
    pair(
        "TYPE_OPERANDS",
        "package P { class A; class B; class C unions A, B; }",
        "package P { class A; class C unions A; }");
  }

  @Test
  void endFeaturesAreNotCompositeOrDerived() {
    pair(
        "END_FEATURE_FLAGS",
        "package P { assoc L { end feature a; end feature b; } }",
        "package P { assoc L { end composite feature a; end feature b; } }");
  }

  @Test
  void aConjugatedTypeSpecializesNothing() {
    pair(
        "SPECIFIC_NOT_CONJUGATED",
        "package P { class A; class B ~ A; }",
        "package P { class A; class C; class B ~ A specializes C; }");
  }

  @Test
  void topLevelImportsArePrivate() {
    pair(
        "IMPORT_TOP_LEVEL_PRIVATE",
        "package P { class C; } private import P::*;",
        "package P { class C; } public import P::*;");
  }

  @Test
  void featureChainsHaveSeveralFeaturesNotThemselves() {
    assertEquals(
        List.of(),
        codes("package P { class A { feature m; } feature x : A; feature y chains x.m; }"));
    var y = named("y").id();
    editor.execute(
        SetValue.of(y, "chains", new Value.Many(List.of(new Value.Ref(named("x").id())))));
    assertEquals(List.of("FEATURE_CHAIN"), codes());
  }

  @Test
  void featuresSpecializeTheLibraryFeaturesOfTheirContext() {
    assertEquals(
        List.of(),
        codes(
            """
            package P {
              private import ScalarValues::*;
              struct Engine;
              class Trip;
              struct Car {
                composite feature engine : Engine;
                feature mass : Real;
                feature route : Trip;
                composite step drive;
              }
              behavior Go { step move; composite step turn; }
            }
            """));
    var model = editor.state().snapshot();
    var env = model.environment();
    var kerml = dev.architect.profile.kerml.semantics.Kerml.of(env, model);
    var expected =
        Map.of(
            "engine", "Objects::Object::subobjects",
            "mass", "Base::dataValues",
            "route", "Occurrences::occurrences",
            "drive", "Objects::Object::ownedPerformances",
            "move", "Performances::Performance::enclosedPerformances",
            "turn", "Performances::Performance::subperformances");
    var wrong = new ArrayList<String>();
    for (var e : new TreeMap<>(expected).entrySet()) {
      var item = model.item(named(e.getKey()).id()).orElseThrow();
      var all =
          env.value(model, item, "supertypes").orElse(null) instanceof Value.Many m
              ? m.values().stream().map(v -> kerml.qualifiedName(((Value.Ref) v).target())).toList()
              : List.<String>of();
      if (!all.contains(e.getValue()))
        wrong.add(e.getKey() + " lacks " + e.getValue() + ": " + all);
    }
    assertEquals(List.of(), wrong);
  }

  @Test
  void kermlTextPrintsAndReadsBackWithRenamesKeepingIdentity() {
    assertEquals(
        List.of(),
        codes("package P { class Vehicle { feature mass; } class Car specializes Vehicle; }"));
    var model = editor.state().snapshot();
    var env = model.environment();
    var notation = env.capabilities().textNotations().get(KermlProfile.TEXT.id());
    var pkg = named("P").id();
    var rendering = notation.print(env, model, pkg);
    assertTrue(rendering.text().contains("class Vehicle"), rendering.text());
    var same = notation.parse(env, model, pkg, rendering.text(), rendering, Ids.seeded(9));
    assertTrue(same.ok() && same.empty(), same.toString());
    var vehicle = named("Vehicle").id();
    var renamed =
        notation.parse(
            env, model, pkg, rendering.text().replace("Vehicle", "Auto"), rendering, Ids.seeded(9));
    assertEquals(List.of(vehicle), renamed.records().stream().map(Item::id).toList());
    assertEquals(Set.of(), renamed.deletions());
  }
}
