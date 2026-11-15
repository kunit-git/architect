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
public record Implicit(List<Entry> entries) {
  /** Items of {@code stereotype} implicitly specialize the element named {@code general}. */
  public record Entry(StereotypeId stereotype, List<String> general) {}

  public Implicit {
    entries = List.copyOf(entries);
  }

  private static Entry k(String stereotype, String general) {
    return new Entry(new StereotypeId(KermlProfile.NS, stereotype), List.of(general.split("::")));
  }

  /** KerML's table, most specific kinds first. */
  public static Implicit kerml() {
    return new Implicit(
        List.of(
            k("SuccessionFlow", "Transfers::flowTransfersBefore"),
            k("Flow", "Transfers::flowTransfers"),
            k("Succession", "Occurrences::happensBeforeLinks"),
            k("BindingConnector", "Links::selfLinks"),
            k("Connector", "Links::links"),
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
            k("AssociationStructure", "Objects::ObjectLink"),
            k("Association", "Links::Link"),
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
    return new Implicit(all);
  }

  /** The implicit general of {@code item}, or null when it has none or it is not loaded. */
  UUID general(Kerml index, Item item) {
    for (var e : entries)
      if (index.isA(item, e.stereotype())) return index.implicitTarget(e.general());
    return null;
  }
}
