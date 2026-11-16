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
 * built on KerML (SysML) puts its own entries before them. Entries with a {@link Context} apply
 * only in it (a composite feature of a structure typed by a structure subsets {@code
 * Objects::Object::subobjects}), each in addition to the general of the kind; a general already
 * implied by another is not added.
 */
public record Implicit(
    List<Entry> entries,
    List<String> referenceProperties,
    List<String> redefiningRoles,
    Set<String> unnamedReferences) {
  /**
   * Items of {@code stereotype} implicitly specialize the element named {@code general}, or, when
   * they relate exactly two ends, {@code binaryGeneral} (KerML: a binary association specializes
   * {@code Links::BinaryLink}); null when the kind has no binary form. With a {@code when}, only in
   * that context, in addition to the general of its kind.
   */
  public record Entry(
      StereotypeId stereotype, List<String> general, List<String> binaryGeneral, Context when) {
    public Entry(StereotypeId stereotype, List<String> general, List<String> binaryGeneral) {
      this(stereotype, general, binaryGeneral, null);
    }

    public Entry(StereotypeId stereotype, List<String> general) {
      this(stereotype, general, null, null);
    }

    /** This entry, applying only in {@code context}. */
    public Entry when(Context context) {
      return new Entry(stereotype, general, binaryGeneral, context);
    }
  }

  /**
   * Where a conditional implicit specialization applies (SysML 2.0: a composite action usage owned
   * by an action is a subaction): each condition given must hold.
   *
   * @param owners the owner is of one of these kinds
   * @param composite the feature is composite (stored, or a usage that is not a reference)
   * @param role the feature is owned in this containment role
   * @param ownerParallel the owner's {@code isParallel} is this
   * @param portion the feature's {@code portionKind} is this literal
   * @param typedBy one of the feature's types is of this kind
   * @param refKey a reference property whose target is ({@code refIs}) or is not of {@code refKind}
   */
  public record Context(
      List<StereotypeId> owners,
      Boolean composite,
      String role,
      Boolean ownerParallel,
      String portion,
      StereotypeId typedBy,
      String refKey,
      StereotypeId refKind,
      boolean refIs) {
    Context(
        List<StereotypeId> owners,
        Boolean composite,
        String role,
        Boolean ownerParallel,
        String portion,
        StereotypeId typedBy) {
      this(owners, composite, role, ownerParallel, portion, typedBy, null, null, true);
    }

    /** This context where {@code key} refers to an element that is ({@code is}) of {@code kind}. */
    public Context where(String key, StereotypeId kind, boolean is) {
      return new Context(owners, composite, role, ownerParallel, portion, typedBy, key, kind, is);
    }

    public static Context owners(StereotypeId... owners) {
      return new Context(List.of(owners), null, null, null, null, null);
    }

    public static Context role(String role) {
      return new Context(List.of(), null, role, null, null, null);
    }

    public static Context portion(String kind) {
      return new Context(List.of(), null, null, null, kind, null);
    }

    public static Context typedBy(StereotypeId kind) {
      return new Context(List.of(), null, null, null, null, kind);
    }

    public Context asComposite() {
      return new Context(
          owners, true, role, ownerParallel, portion, typedBy, refKey, refKind, refIs);
    }

    public Context parallel(boolean parallel) {
      return new Context(
          owners, composite, role, parallel, portion, typedBy, refKey, refKind, refIs);
    }

    public Context inRole(String role) {
      return new Context(
          owners, composite, role, ownerParallel, portion, typedBy, refKey, refKind, refIs);
    }

    public Context ownedBy(StereotypeId... owners) {
      return new Context(
          List.of(owners),
          composite,
          role,
          ownerParallel,
          portion,
          typedBy,
          refKey,
          refKind,
          refIs);
    }

    boolean holds(Kerml index, Item item) {
      Item owner = item.ownerId() == null ? null : index.item(item.ownerId()).orElse(null);
      if (!owners.isEmpty()
          && (owner == null || owners.stream().noneMatch(o -> index.isA(owner, o)))) return false;
      if (composite != null && composite != index.isComposite(item)) return false;
      if (role != null && !role.equals(index.role(item))) return false;
      if (ownerParallel != null
          && (owner == null
              || ownerParallel
                  != (owner.values().get("isParallel")
                          instanceof dev.architect.model.generic.Value.Bool b
                      && b.value()))) return false;
      if (portion != null
          && !(item.values().get("portionKind")
                  instanceof dev.architect.model.generic.Value.Literal l
              && l.name().equals(portion))) return false;
      if (typedBy != null
          && Kerml.refs(item, "types").stream()
              .noneMatch(t -> index.item(t).map(i -> index.isA(i, typedBy)).orElse(false)))
        return false;
      if (refKey != null) {
        boolean is =
            Kerml.refs(item, refKey).stream()
                .anyMatch(t -> index.item(t).map(i -> index.isA(i, refKind)).orElse(false));
        if (is != refIs) return false;
      }
      return true;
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

  private static StereotypeId kind(String name) {
    return new StereotypeId(KermlProfile.NS, name);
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
            // In context (KerML 1.0 §8.4: checkFeature…Specialization, checkStep…Specialization).
            k("Step", "Objects::Object::ownedPerformances")
                .when(Context.owners(kind("Structure")).asComposite()),
            k("Step", "Performances::Performance::subperformances")
                .when(Context.owners(kind("Behavior"), kind("Step")).asComposite()),
            k("Step", "Performances::Performance::enclosedPerformances")
                .when(Context.owners(kind("Behavior"), kind("Step"))),
            k("Feature", "Objects::Object::subobjects")
                .when(Context.typedBy(kind("Structure")).ownedBy(kind("Structure")).asComposite()),
            k("Feature", "Occurrences::Occurrence::suboccurrences")
                .when(Context.typedBy(kind("Class")).ownedBy(kind("Class")).asComposite()),
            k("Feature", "Objects::objects").when(Context.typedBy(kind("Structure"))),
            k("Feature", "Occurrences::occurrences").when(Context.typedBy(kind("Class"))),
            k("Feature", "Base::dataValues").when(Context.typedBy(kind("DataType"))),
            // By kind.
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
            k("AssociationStructure", "Objects::LinkObject", "Objects::BinaryLinkObject"),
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

  /** The implicit general of {@code item}'s kind, or null when it has none or it is not loaded. */
  UUID general(Kerml index, Item item) {
    for (var e : entries)
      if (e.when() == null && index.isA(item, e.stereotype())) return target(index, item, e);
    return null;
  }

  /** The implicit generals {@code item} has in its context, besides its kind's. */
  List<UUID> contextual(Kerml index, Item item) {
    var out = new ArrayList<UUID>();
    for (var e : entries)
      if (e.when() != null && index.isA(item, e.stereotype()) && e.when().holds(index, item)) {
        var t = target(index, item, e);
        if (t != null && !out.contains(t)) out.add(t);
      }
    return out;
  }

  private static UUID target(Kerml index, Item item, Entry e) {
    return index.implicitTarget(
        e.binaryGeneral() != null && index.isBinary(item) ? e.binaryGeneral() : e.general());
  }
}
