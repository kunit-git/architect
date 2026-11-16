package dev.architect.profile.kerml.semantics;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.StereotypeId;
import dev.architect.profile.kerml.KermlProfile;
import java.util.*;

/**
 * The implicit specializations of KerML 1.0 (§8.4 semantics: a type without an owned specialization
 * specializes the library type its kind requires): a class specializes {@code
 * Occurrences::Occurrence}, a feature subsets {@code Base::things}, an expression subsets {@code
 * Performances::evaluations}, and so on. Entries are tried most specific kind first; a language
 * built on KerML (SysML) puts its own entries before them. Context-dependent defaults (a composite
 * feature of a structure subsets {@code Objects::subobjects}) are not applied yet: they refine the
 * general, they do not add names a lookup would otherwise miss.
 */
public record Implicit(
    List<Entry> entries,
    List<String> referenceProperties,
    List<String> redefiningRoles,
    Set<String> unnamedReferences) {
  /**
   * Items of {@code stereotype} implicitly specialize the element named {@code general}, or, when
   * they relate exactly two ends, {@code binaryGeneral} (KerML: a binary association specializes
   * {@code Links::BinaryLink}); null when the kind has no binary form.
   */
  public record Entry(StereotypeId stereotype, List<String> general, List<String> binaryGeneral) {
    public Entry(StereotypeId stereotype, List<String> general) {
      this(stereotype, general, null);
    }
  }

  public Implicit {
    entries = List.copyOf(entries);
    referenceProperties = List.copyOf(referenceProperties);
    redefiningRoles = List.copyOf(redefiningRoles);
    unnamedReferences = Set.copyOf(unnamedReferences);
  }

  public Implicit(List<Entry> entries) {
    this(entries, List.of(), List.of(), Set.of());
  }

  /**
   * These entries, with {@code properties} among the reference properties that do not name their
   * usage (SysML 2.0 Usage::namingFeature: a satisfy or event usage is not named by what it
   * references, a perform usage is).
   */
  public Implicit withUnnamedReferences(Set<String> properties) {
    var all = new HashSet<>(unnamedReferences);
    all.addAll(properties);
    return new Implicit(entries, referenceProperties, redefiningRoles, all);
  }

  /**
   * These entries, and {@code roles} as containment roles whose feature redefines the feature in
   * the same role of its owner's generals (SysML 2.0 §8.4.13: a requirement's subject redefines the
   * subject of the requirement it specializes).
   */
  public Implicit withRedefiningRoles(List<String> roles) {
    var all = new ArrayList<>(redefiningRoles);
    for (var r : roles) if (!all.contains(r)) all.add(r);
    return new Implicit(entries, referenceProperties, all, unnamedReferences);
  }

  /**
   * These entries, and {@code properties} as references that make their target a general (SysML:
   * {@code perform providePower} reference-subsets {@code providePower}, so the perform action
   * usage has its members).
   */
  public Implicit withReferences(List<String> properties) {
    var all = new ArrayList<>(referenceProperties);
    for (var p : properties) if (!all.contains(p)) all.add(p);
    return new Implicit(entries, all, redefiningRoles, unnamedReferences);
  }

  private static Entry k(String stereotype, String general) {
    return new Entry(new StereotypeId(KermlProfile.NS, stereotype), List.of(general.split("::")));
  }

  private static Entry k(String stereotype, String general, String binary) {
    return new Entry(
        new StereotypeId(KermlProfile.NS, stereotype),
        List.of(general.split("::")),
        List.of(binary.split("::")));
  }

  /** KerML's table, most specific kinds first. */
  public static Implicit kerml() {
    return new Implicit(
        List.of(
            k("SuccessionFlow", "Transfers::flowTransfersBefore"),
            k("Flow", "Transfers::flowTransfers"),
            k("Succession", "Occurrences::happensBeforeLinks"),
            k("BindingConnector", "Links::selfLinks"),
            k("Connector", "Links::links", "Links::binaryLinks"),
            k("Invariant", "Performances::trueEvaluations"),
            k("BooleanExpression", "Performances::booleanEvaluations"),
            k("Expression", "Performances::evaluations"),
            k("Step", "Performances::performances"),
            k("MetadataFeature", "Metaobjects::metaobjects"),
            k("Feature", "Base::things"),
            k("Metaclass", "Metaobjects::Metaobject"),
            k("Predicate", "Performances::BooleanEvaluation"),
            k("Function", "Performances::Evaluation"),
            k("Interaction", "Performances::Performance"),
            k("Behavior", "Performances::Performance"),
            k("AssociationStructure", "Objects::ObjectLink", "Objects::BinaryLinkObject"),
            k("Association", "Links::Link", "Links::BinaryLink"),
            k("Structure", "Objects::Object"),
            k("Class", "Occurrences::Occurrence"),
            k("DataType", "Base::DataValue"),
            k("Classifier", "Base::Anything"),
            k("Type", "Base::Anything")));
  }

  /** These entries with {@code first} tried before them. */
  public Implicit before(List<Entry> first) {
    var all = new ArrayList<>(first);
    all.addAll(entries);
    return new Implicit(all, referenceProperties, redefiningRoles, unnamedReferences);
  }

  /** The implicit general of {@code item}, or null when it has none or it is not loaded. */
  UUID general(Kerml index, Item item) {
    for (var e : entries)
      if (index.isA(item, e.stereotype()))
        return index.implicitTarget(
            e.binaryGeneral() != null && index.isBinary(item) ? e.binaryGeneral() : e.general());
    return null;
  }
}
