package dev.architect.profile.kerml;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.Value;
import dev.architect.profile.kerml.semantics.Expressions;
import dev.architect.profile.kerml.semantics.Kerml;
import dev.architect.profile.kerml.semantics.Typing;
import dev.architect.profiles.Constraint;
import dev.architect.profiles.Finding;
import dev.architect.profiles.ProfileEnvironment;
import java.util.*;

/**
 * The KerML 1.0 constraints on types, features and their relationships that need the resolver, part
 * of capability {@code org.architect.kerml.semantics/1} ({@link KermlChecks} dispatches to them by
 * code):
 *
 * <ul>
 *   <li>{@code KIND_SPECIALIZATION}: a behavior specializes no structure, a structure no behavior,
 *       a class no data type and an association only when it is one, a data type no class or
 *       association (validateBehaviorSpecialization, validateStructureSpecialization,
 *       validateClassSpecialization, validateDataTypeSpecialization).
 *   <li>{@code BINARY_SPECIALIZATION}: an association or connector with more than two ends does not
 *       specialize {@code Links::BinaryLink} (validateAssociationBinarySpecialization,
 *       validateConnectorBinarySpecialization).
 *   <li>{@code METADATA_METACLASS}: a metadata feature has exactly one type, a metaclass that is
 *       not abstract (validateMetadataFeatureMetaclass,
 *       validateMetadataFeatureMetaclassNotAbstract).
 *   <li>{@code VALUE_OVERRIDING}: the features a feature with a value redefines have only default
 *       values (validateFeatureValueOverriding).
 *   <li>{@code REDEFINITION_CONFORMANCE}: a feature redefining an end is an end; one redefining an
 *       {@code in} or {@code out} feature has its direction (reversed under a conjugated port
 *       typing), one redefining an {@code inout} feature has a direction
 *       (validateRedefinitionEndConformance, validateRedefinitionDirectionConformance).
 *   <li>{@code REDEFINITION_FEATURING_TYPES}: a feature does not redefine a feature of its own
 *       owner (validateRedefinitionFeaturingTypes).
 *   <li>{@code SUBSETTING_UNIQUENESS}: a feature subsetting or redefining a unique feature is
 *       unique (validateSubsettingUniquenessConformance).
 *   <li>{@code FEATURE_VARIABILITY}: a variable feature belongs to an occurrence, a constant one is
 *       variable, and an initial value ({@code :=}) is the value of a variable feature
 *       (validateFeatureIsVariable, validateFeatureConstantIsVariable,
 *       validateFeatureValueIsInitial). A SysML usage is variable when its owner is an occurrence.
 *   <li>{@code FILTER_BOOLEAN}: a filter condition is Boolean where its type can be told
 *       (validateElementFilterMembershipConditionIsBoolean).
 * </ul>
 */
final class KermlStructureChecks {
  private KermlStructureChecks() {}

  static void check(
      ProfileEnvironment env,
      Kerml kerml,
      ItemLookup model,
      Item item,
      Constraint c,
      List<Finding> out) {
    switch (c.code()) {
      case "KIND_SPECIALIZATION" -> kind(kerml, item, c, out);
      case "BINARY_SPECIALIZATION" -> binary(kerml, model, item, c, out);
      case "METADATA_METACLASS" -> metaclass(kerml, item, c, out);
      case "VALUE_OVERRIDING" -> overriding(kerml, item, c, out);
      case "REDEFINITION_CONFORMANCE" -> redefinition(kerml, item, c, out);
      case "REDEFINITION_FEATURING_TYPES" -> featuring(kerml, item, c, out);
      case "SUBSETTING_UNIQUENESS" -> uniqueness(kerml, item, c, out);
      case "FEATURE_VARIABILITY" -> variability(kerml, item, c, out);
      case "FILTER_BOOLEAN" -> filters(env, kerml, item, c, out);
      default -> {}
    }
  }

  private static boolean flag(Item item, String key) {
    return item.values().get(key) instanceof Value.Bool b && b.value();
  }

  private static List<UUID> refs(Item item, String key) {
    var v = item.values().get(key);
    var out = new ArrayList<UUID>();
    if (v instanceof Value.Ref r) out.add(r.target());
    else if (v instanceof Value.Many m)
      for (var x : m.values()) if (x instanceof Value.Ref r) out.add(r.target());
    return out;
  }

  private static String name(Kerml kerml, UUID id) {
    return Objects.requireNonNullElse(kerml.qualifiedName(id), "an unnamed element");
  }

  // ---- kinds -----------------------------------------------------------------------------------

  private static void kind(Kerml kerml, Item item, Constraint c, List<Finding> out) {
    boolean behavior = kerml.isA(item, "Behavior"), structure = kerml.isA(item, "Structure");
    boolean dataType = kerml.isA(item, "DataType"), association = kerml.isA(item, "Association");
    boolean cls = kerml.isA(item, "Class");
    if (!(behavior || structure || dataType || cls)) return;
    for (var g : kerml.supertypes(item.id())) {
      var general = kerml.item(g).orElse(null);
      if (general == null) continue;
      String wrong = null;
      if (behavior && kerml.isA(general, "Structure")) wrong = "a behavior specializes a structure";
      else if (structure && kerml.isA(general, "Behavior"))
        wrong = "a structure specializes a behavior";
      else if (cls && kerml.isA(general, "DataType")) wrong = "a class specializes a data type";
      else if (cls && !association && kerml.isA(general, "Association"))
        wrong = "a class that is not an association specializes an association";
      else if (dataType && (kerml.isA(general, "Class") || kerml.isA(general, "Association")))
        wrong = "a data type specializes a class or association";
      if (wrong != null) {
        KermlChecks.add(
            out, c, item, "specializations", "Specializes " + name(kerml, g) + ": " + wrong, g);
        return;
      }
    }
  }

  private static void binary(
      Kerml kerml, ItemLookup model, Item item, Constraint c, List<Finding> out) {
    int ends;
    if (kerml.isA(item, "Connector"))
      ends = item.values().get("ends") instanceof Value.Many m ? m.values().size() : 0;
    else if (kerml.isA(item, "Association"))
      ends = (int) model.children(item.id()).stream().filter(i -> flag(i, "isEnd")).count();
    else return;
    if (ends <= 2) return;
    var binary = kerml.resolve(List.of("Links", "BinaryLink"), item.id(), null);
    if (binary == null || !binary.ok()) return;
    // Only what the model says: the implicit general of a binding (Links::selfLinks) is binary.
    var explicit = new ArrayList<UUID>();
    for (var key : List.of("types", "subsets", "redefines")) explicit.addAll(refs(item, key));
    for (var child : model.children(item.id()))
      if (kerml.isA(child, "Specialization") && refs(child, "specific").contains(item.id()))
        explicit.addAll(refs(child, "general"));
    if (explicit.stream().anyMatch(g -> kerml.specializes(g, binary.element())))
      KermlChecks.add(
          out,
          c,
          item,
          "ends",
          "Has " + ends + " ends but specializes Links::BinaryLink",
          binary.element());
  }

  // ---- metadata --------------------------------------------------------------------------------

  private static void metaclass(Kerml kerml, Item item, Constraint c, List<Finding> out) {
    if (!kerml.isA(item, "MetadataFeature")) return;
    var types = refs(item, "types");
    if (types.size() != 1) {
      KermlChecks.add(
          out, c, item, "types", "A metadata feature has exactly one type, not " + types.size());
      return;
    }
    var type = kerml.item(types.getFirst()).orElse(null);
    if (type == null) return;
    if (!kerml.isA(type, "Metaclass"))
      KermlChecks.add(
          out,
          c,
          item,
          "types",
          "The type " + name(kerml, type.id()) + " of a metadata feature is not a metaclass",
          type.id());
    else if (flag(type, "isAbstract"))
      KermlChecks.add(
          out,
          c,
          item,
          "types",
          "The metaclass " + name(kerml, type.id()) + " is abstract",
          type.id());
  }

  // ---- features --------------------------------------------------------------------------------

  private static void overriding(Kerml kerml, Item item, Constraint c, List<Finding> out) {
    if (!(item.values().get("value") instanceof Value.Text)) return;
    for (var r : kerml.redefinedBy(item.id())) {
      var redefined = kerml.item(r).orElse(null);
      if (redefined != null
          && redefined.values().get("value") instanceof Value.Text
          && !flag(redefined, "isDefault")) {
        KermlChecks.add(
            out,
            c,
            item,
            "value",
            "Redefines "
                + name(kerml, r)
                + ", whose value is bound, not a default; it cannot be overridden",
            r);
        return;
      }
    }
  }

  private static String direction(Item item) {
    return item.values().get("direction") instanceof Value.Literal l ? l.name() : null;
  }

  private static void redefinition(Kerml kerml, Item item, Constraint c, List<Finding> out) {
    if (!kerml.isA(item, "Feature")) return;
    boolean conjugated =
        item.ownerId() != null
            && kerml.item(item.ownerId()).map(o -> flag(o, "isConjugated")).orElse(false);
    for (var r : refs(item, "redefines")) {
      var redefined = kerml.item(r).orElse(null);
      if (redefined == null) continue;
      if (flag(redefined, "isEnd") && !flag(item, "isEnd")) {
        KermlChecks.add(
            out, c, item, "isEnd", "Redefines the end " + name(kerml, r) + " but is no end", r);
        return;
      }
      var expected = direction(redefined);
      if (expected == null) continue;
      if (conjugated && !expected.equals("inout")) expected = expected.equals("in") ? "out" : "in";
      var actual = direction(item);
      boolean ok = expected.equals("inout") ? actual != null : expected.equals(actual);
      if (!ok) {
        KermlChecks.add(
            out,
            c,
            item,
            "direction",
            "Redefines "
                + name(kerml, r)
                + ", which is "
                + expected
                + (conjugated ? " here" : "")
                + ", but is "
                + (actual == null ? "not directed" : actual),
            r);
        return;
      }
    }
  }

  private static void featuring(Kerml kerml, Item item, Constraint c, List<Finding> out) {
    if (item.ownerId() == null) return;
    for (var r : refs(item, "redefines")) {
      var redefined = kerml.item(r).orElse(null);
      // Redefining itself is a cycle, reported as such.
      if (redefined != null && !r.equals(item.id()) && item.ownerId().equals(redefined.ownerId())) {
        KermlChecks.add(
            out,
            c,
            item,
            "redefines",
            "Redefines " + name(kerml, r) + ", a feature of its own owner",
            r);
        return;
      }
    }
  }

  private static void uniqueness(Kerml kerml, Item item, Constraint c, List<Finding> out) {
    if (!kerml.isA(item, "Feature")) return;
    // isUnique defaults to true: only 'nonunique' is stored.
    if (!(item.values().get("isUnique") instanceof Value.Bool b && !b.value())) return;
    var subsetted = new ArrayList<UUID>(refs(item, "subsets"));
    subsetted.addAll(refs(item, "redefines"));
    for (var s : subsetted) {
      var general = kerml.item(s).orElse(null);
      if (general != null
          && kerml.isA(general, "Feature")
          && !(general.values().get("isUnique") instanceof Value.Bool g && !g.value())) {
        KermlChecks.add(
            out,
            c,
            item,
            "isUnique",
            "Is nonunique but subsets or redefines " + name(kerml, s) + ", which is unique",
            s);
        return;
      }
    }
  }

  /**
   * True if {@code feature} is variable: stored, or a SysML usage owned by an occurrence (its
   * features may change over the occurrence's lifetime).
   */
  static boolean variable(Kerml kerml, Item feature) {
    if (flag(feature, "isVariable")) return true;
    if (feature.stereotype().namespace().equals(KermlProfile.NS)) return false;
    return feature.ownerId() != null && occurrence(kerml, feature.ownerId());
  }

  private static boolean occurrence(Kerml kerml, UUID type) {
    var occurrence = kerml.resolve(List.of("Occurrences", "Occurrence"), type, null);
    return occurrence != null && occurrence.ok() && kerml.specializes(type, occurrence.element());
  }

  private static void variability(Kerml kerml, Item item, Constraint c, List<Finding> out) {
    if (!kerml.isA(item, "Feature")) return;
    if (flag(item, "isVariable") && item.ownerId() != null && !occurrence(kerml, item.ownerId()))
      KermlChecks.add(
          out, c, item, "isVariable", "A variable feature must belong to an occurrence type");
    else if (flag(item, "isConstant") && !variable(kerml, item))
      KermlChecks.add(
          out, c, item, "isConstant", "A constant feature must be variable (of an occurrence)");
    else if (flag(item, "isInitial")
        && item.values().get("value") != null
        && !variable(kerml, item))
      KermlChecks.add(
          out,
          c,
          item,
          "isInitial",
          "An initial value (:=) is for a variable feature (of an occurrence); bind it with =");
  }

  private static void filters(
      ProfileEnvironment env, Kerml kerml, Item item, Constraint c, List<Finding> out) {
    var texts = new ArrayList<Expressions.Text>();
    for (var t : Expressions.texts(item, KermlChecks.dialect(env)))
      if (t.key().equals("filters")
          || kerml.isA(item, "ElementFilter") && t.key().equals("condition")) texts.add(t);
    for (var t : texts) {
      if (t.expr() == null) continue;
      var type = Typing.of(kerml, t.expr(), item.id());
      if (type != null && !type.equals("Boolean"))
        KermlChecks.add(
            out,
            c,
            item,
            t.key(),
            "The filter condition '"
                + t.text()
                + "' is "
                + KermlChecks.article(type)
                + ", not a Boolean");
    }
  }
}
