package dev.architect.profiles;

import java.util.*;
import java.util.function.Function;

/**
 * What changes between two compiled environments of the same root profile, for previewing an
 * upgrade (ADR 0015 §6). Every change carries an {@link Impact}: whether existing models can be
 * affected at all. The diff explains an upgrade; whether a particular model can take it is decided
 * by validating the model under the new environment, not by the diff.
 */
public record ProfileDiff(
    ProfileEnvironment from, ProfileEnvironment to, List<Change> changes, List<FileChange> files) {
  public ProfileDiff {
    changes = List.copyOf(changes);
    files = List.copyOf(files);
  }

  /** How a change can affect models made with the earlier environment. */
  public enum Impact {
    /** Labels, icons, notation and other presentation; no stored record is affected. */
    PRESENTATION,
    /** New definitions or relaxed constraints; every valid record stays valid. */
    ADDITIVE,
    /** Records may become invalid and need a mapping (rename, default, removal). */
    BREAKING
  }

  public enum Kind {
    ADDED,
    REMOVED,
    CHANGED
  }

  public enum Subject {
    PACKAGE,
    STEREOTYPE,
    PROPERTY,
    DIAGRAM_TYPE,
    PRESENTATION,
    RULE,
    LIBRARY
  }

  /** One definition that differs; {@code id} is qualified ({@code ns:Service.team}). */
  public record Change(Subject subject, Kind kind, String id, Impact impact, String detail) {
    /**
     * True for a change that can break a profile referencing the changed definition (FIX_ARCH.md
     * PX4): every breaking change, and also a removed presentation or diagram type, which models
     * survive but profiles extending this one name by ID.
     */
    public boolean breaksExtensions() {
      if (impact == Impact.BREAKING) return true;
      return kind == Kind.REMOVED
          && (subject == Subject.PRESENTATION || subject == Subject.DIAGRAM_TYPE);
    }

    @Override
    public String toString() {
      return impact
          + " "
          + kind
          + " "
          + subject
          + " "
          + id
          + (detail.isEmpty() ? "" : ": " + detail);
    }
  }

  /** A package file that differs, by package key and package path. */
  public record FileChange(String packageKey, String path, Kind kind) {}

  /** The most severe impact, {@link Impact#PRESENTATION} when nothing but files differ. */
  public Impact impact() {
    return changes.stream()
        .map(Change::impact)
        .max(Comparator.naturalOrder())
        .orElse(Impact.PRESENTATION);
  }

  public boolean isEmpty() {
    return changes.isEmpty() && files.isEmpty();
  }

  /** The changes of at least {@code impact}. */
  public List<Change> atLeast(Impact impact) {
    return changes.stream().filter(c -> c.impact().compareTo(impact) >= 0).toList();
  }

  public static ProfileDiff between(ProfileEnvironment from, ProfileEnvironment to) {
    var changes = new ArrayList<Change>();
    packages(from, to, changes);
    stereotypes(from, to, changes);
    keyed(
        from.diagramTypes(),
        to.diagramTypes(),
        d -> d.id().toString(),
        Subject.DIAGRAM_TYPE,
        ProfileDiff::diagramType,
        DiagramType::source,
        from,
        to,
        changes);
    keyed(
        from.notations(),
        to.notations(),
        Notation::id,
        Subject.PRESENTATION,
        (a, b) -> Impact.PRESENTATION,
        Notation::source,
        from,
        to,
        changes);
    // Rules produce semantic findings, which never block; changing them affects no stored record.
    keyed(
        from.constraints(),
        to.constraints(),
        Constraint::code,
        Subject.RULE,
        (a, b) -> Impact.ADDITIVE,
        Impact.ADDITIVE,
        Impact.ADDITIVE,
        Constraint::source,
        from,
        to,
        changes);
    keyed(
        from.libraries().values(),
        to.libraries().values(),
        Library::id,
        Subject.LIBRARY,
        (a, b) -> a.items().equals(b.items()) ? Impact.PRESENTATION : Impact.BREAKING,
        Library::source,
        from,
        to,
        changes);
    var files = new ArrayList<FileChange>();
    var before = byId(from.packages());
    var after = byId(to.packages());
    for (var e : after.entrySet()) {
      var old = before.get(e.getKey());
      if (old != null && !old.digest().equals(e.getValue().digest()))
        files(old, e.getValue(), files);
    }
    return new ProfileDiff(from, to, changes, files);
  }

  // ---- packages -------------------------------------------------------------------------------

  private static void packages(ProfileEnvironment from, ProfileEnvironment to, List<Change> out) {
    var before = byId(from.packages());
    var after = byId(to.packages());
    for (var e : after.entrySet()) {
      var old = before.get(e.getKey());
      if (old == null)
        out.add(
            change(Subject.PACKAGE, Kind.ADDED, e.getKey(), Impact.ADDITIVE, e.getValue().key()));
      else if (!old.digest().equals(e.getValue().digest()))
        out.add(
            change(
                Subject.PACKAGE,
                Kind.CHANGED,
                e.getKey(),
                Impact.PRESENTATION,
                old.version() + " → " + e.getValue().version()));
    }
    for (var e : before.entrySet())
      if (!after.containsKey(e.getKey()))
        out.add(
            change(Subject.PACKAGE, Kind.REMOVED, e.getKey(), Impact.BREAKING, e.getValue().key()));
  }

  private static SortedMap<String, ProfilePackage> byId(List<ProfilePackage> packages) {
    var map = new TreeMap<String, ProfilePackage>();
    for (var p : packages) map.put(p.id().value(), p);
    return map;
  }

  private static void files(ProfilePackage a, ProfilePackage b, List<FileChange> out) {
    var paths = new TreeSet<String>();
    paths.addAll(a.paths());
    paths.addAll(b.paths());
    for (var path : paths) {
      var x = a.bytes(path);
      var y = b.bytes(path);
      if (x.isEmpty()) out.add(new FileChange(b.key(), path, Kind.ADDED));
      else if (y.isEmpty()) out.add(new FileChange(a.key(), path, Kind.REMOVED));
      else if (!Arrays.equals(x.get(), y.get()))
        out.add(new FileChange(b.key(), path, Kind.CHANGED));
    }
  }

  // ---- stereotypes and properties -------------------------------------------------------------

  private static void stereotypes(
      ProfileEnvironment from, ProfileEnvironment to, List<Change> out) {
    var before = new TreeMap<String, Stereotype>();
    for (var s : from.stereotypes()) before.put(s.id().toString(), s);
    var after = new TreeMap<String, Stereotype>();
    for (var s : to.stereotypes()) after.put(s.id().toString(), s);
    for (var e : after.entrySet()) {
      var old = before.get(e.getKey());
      var now = e.getValue();
      if (old == null) {
        out.add(change(Subject.STEREOTYPE, Kind.ADDED, e.getKey(), Impact.ADDITIVE, ""));
        continue;
      }
      var reasons = new ArrayList<String>();
      var impact = Impact.PRESENTATION;
      if (!old.label().equals(now.label()) || !Objects.equals(old.treeIcon(), now.treeIcon()))
        reasons.add("label or icon");
      if (!old.isAbstract() && now.isAbstract()) {
        impact = Impact.BREAKING;
        reasons.add("became abstract");
      } else if (old.isAbstract() != now.isAbstract()) {
        impact = max(impact, Impact.ADDITIVE);
        reasons.add("became concrete");
      }
      impact = max(impact, set("specializes", old.specializes(), now.specializes(), reasons));
      impact = max(impact, set("contains", old.contains(), now.contains(), reasons));
      impact = max(impact, set("roles", old.roles(), now.roles(), reasons));
      if (!Objects.equals(old.orderScope(), now.orderScope())) {
        impact = Impact.BREAKING;
        reasons.add("order scope");
      }
      if (!reasons.isEmpty())
        out.add(
            change(
                Subject.STEREOTYPE, Kind.CHANGED, e.getKey(), impact, String.join(", ", reasons)));
      properties(e.getKey(), old, now, out);
    }
    for (var e : before.entrySet())
      if (!after.containsKey(e.getKey()))
        out.add(change(Subject.STEREOTYPE, Kind.REMOVED, e.getKey(), Impact.BREAKING, ""));
  }

  /** Additions are additive, removals breaking. */
  private static <T> Impact set(String what, List<T> a, List<T> b, List<String> reasons) {
    var removed = new HashSet<>(a);
    removed.removeAll(b);
    var added = new HashSet<>(b);
    added.removeAll(a);
    if (removed.isEmpty() && added.isEmpty()) return Impact.PRESENTATION;
    reasons.add(what + (removed.isEmpty() ? " extended" : " narrowed"));
    return removed.isEmpty() ? Impact.ADDITIVE : Impact.BREAKING;
  }

  private static void properties(
      String stereotype, Stereotype old, Stereotype now, List<Change> out) {
    var before = new TreeMap<String, PropertyDescriptor>();
    for (var p : old.properties()) before.put(p.key(), p);
    var after = new TreeMap<String, PropertyDescriptor>();
    for (var p : now.properties()) after.put(p.key(), p);
    for (var e : after.entrySet()) {
      var id = stereotype + "." + e.getKey();
      var p = e.getValue();
      var o = before.get(e.getKey());
      if (o == null) {
        var required = p.lower() > 0 && p.defaultValue() == null && !p.derived();
        out.add(
            change(
                Subject.PROPERTY,
                Kind.ADDED,
                id,
                required ? Impact.BREAKING : Impact.ADDITIVE,
                required ? "required, no default" : p.multiplicity()));
      } else {
        var reasons = new ArrayList<String>();
        var impact = property(o, p, reasons);
        if (!reasons.isEmpty())
          out.add(change(Subject.PROPERTY, Kind.CHANGED, id, impact, String.join(", ", reasons)));
      }
    }
    for (var e : before.entrySet())
      if (!after.containsKey(e.getKey()) && !e.getValue().derived())
        out.add(
            change(
                Subject.PROPERTY,
                Kind.REMOVED,
                stereotype + "." + e.getKey(),
                Impact.BREAKING,
                ""));
  }

  private static Impact property(PropertyDescriptor o, PropertyDescriptor p, List<String> reasons) {
    var impact = Impact.PRESENTATION;
    if (!o.label().equals(p.label()) || !Objects.equals(o.hint(), p.hint()))
      reasons.add("label or hint");
    if (!o.type().equals(p.type())) {
      if (o.type() instanceof ValueType.Enumeration a
          && p.type() instanceof ValueType.Enumeration b
          && b.literals().containsAll(a.literals())) {
        impact = max(impact, Impact.ADDITIVE);
        reasons.add("literals added");
      } else if (o.type() instanceof ValueType.Reference a
          && p.type() instanceof ValueType.Reference b) {
        var removed = new TreeSet<>(a.targets());
        removed.removeAll(b.targets());
        var added = new TreeSet<>(b.targets());
        added.removeAll(a.targets());
        if (!removed.isEmpty()) {
          impact = Impact.BREAKING;
          reasons.add("targets removed: " + removed);
        } else if (!added.isEmpty()) {
          impact = max(impact, Impact.ADDITIVE);
          reasons.add("targets added: " + added);
        }
        if (a.onTargetDeleted() != b.onTargetDeleted()
            || a.onTargetCopied() != b.onTargetCopied()) {
          impact = max(impact, Impact.ADDITIVE);
          reasons.add("reference policy");
        }
      } else {
        impact = Impact.BREAKING;
        reasons.add("type " + describe(o.type()) + " → " + describe(p.type()));
      }
    }
    if (p.lower() > o.lower()) {
      impact = Impact.BREAKING;
      reasons.add("lower bound raised to " + p.multiplicity());
    } else if (p.lower() < o.lower()) {
      impact = max(impact, Impact.ADDITIVE);
      reasons.add("lower bound relaxed to " + p.multiplicity());
    }
    if (o.upper() != p.upper()) {
      var narrower = p.upper() != -1 && (o.upper() == -1 || p.upper() < o.upper());
      impact = max(impact, narrower ? Impact.BREAKING : Impact.ADDITIVE);
      reasons.add("upper bound " + (narrower ? "narrowed" : "widened") + " to " + p.multiplicity());
    }
    if (o.derived() != p.derived()) {
      impact = Impact.BREAKING;
      reasons.add(p.derived() ? "became derived" : "no longer derived");
    }
    if (o.ordered() != p.ordered() || !Objects.equals(o.defaultValue(), p.defaultValue())) {
      impact = max(impact, Impact.ADDITIVE);
      reasons.add("ordering or default");
    }
    return impact;
  }

  // ---- helpers --------------------------------------------------------------------------------

  /** What a diagram type's change can affect: stored diagrams, creation tools, or neither. */
  private static Impact diagramType(DiagramType a, DiagramType b) {
    if (!a.owners().equals(b.owners())
        || !a.nesting().equals(b.nesting())
        || !Objects.equals(a.subject(), b.subject())
        || !Objects.equals(a.kind(), b.kind())
        || !Objects.equals(a.table(), b.table())
        || !Objects.equals(a.matrix(), b.matrix())) return Impact.BREAKING;
    if (!a.palette().equals(b.palette()) || !a.recipes().equals(b.recipes()))
      return Impact.ADDITIVE;
    return Impact.PRESENTATION;
  }

  /**
   * Whether two definitions differ. A definition's {@code source} names its package version, so a
   * definition read from a file whose bytes are the same in both packages is unchanged.
   */
  private static <T> boolean differs(
      T a, T b, Function<T, String> source, ProfileEnvironment from, ProfileEnvironment to) {
    if (source != null) {
      var x = file(from, source.apply(a));
      var y = file(to, source.apply(b));
      if (x != null && y != null) {
        if (!Arrays.equals(x, y)) return true;
        // A diagram type merged from several files (ADR 0019 §2) is unchanged only if all are.
        if (a instanceof DiagramType da && b instanceof DiagramType db)
          return contributionsDiffer(da, db, from, to);
        return false;
      }
    }
    return !a.equals(b);
  }

  private static boolean contributionsDiffer(
      DiagramType a, DiagramType b, ProfileEnvironment from, ProfileEnvironment to) {
    if (a.contributions().size() != b.contributions().size()) return true;
    for (int i = 0; i < a.contributions().size(); i++) {
      var x = file(from, a.contributions().get(i));
      var y = file(to, b.contributions().get(i));
      if (x == null || y == null || !Arrays.equals(x, y)) return true;
    }
    return false;
  }

  /** The bytes of the file a source names, {@code <id>@<version>/<path>[#…]}; null if unknown. */
  private static byte[] file(ProfileEnvironment env, String source) {
    if (source == null) return null;
    var hash = source.indexOf('#');
    var plain = hash < 0 ? source : source.substring(0, hash);
    var slash = plain.indexOf('/');
    if (slash < 0) return null;
    var key = plain.substring(0, slash);
    var path = plain.substring(slash + 1);
    for (var p : env.packages()) if (p.key().equals(key)) return p.bytes(path).orElse(null);
    return null;
  }

  private interface Compare<T> {
    Impact impact(T a, T b);
  }

  private static <T> void keyed(
      Collection<T> a,
      Collection<T> b,
      Function<T, String> key,
      Subject subject,
      Compare<T> changed,
      Function<T, String> source,
      ProfileEnvironment from,
      ProfileEnvironment to,
      List<Change> out) {
    keyed(a, b, key, subject, changed, Impact.ADDITIVE, Impact.BREAKING, source, from, to, out);
  }

  private static <T> void keyed(
      Collection<T> a,
      Collection<T> b,
      Function<T, String> key,
      Subject subject,
      Compare<T> changed,
      Impact added,
      Impact removed,
      Function<T, String> source,
      ProfileEnvironment from,
      ProfileEnvironment to,
      List<Change> out) {
    var before = new TreeMap<String, T>();
    for (var x : a) before.put(key.apply(x), x);
    var after = new TreeMap<String, T>();
    for (var x : b) after.put(key.apply(x), x);
    for (var e : after.entrySet()) {
      var old = before.get(e.getKey());
      if (old == null) out.add(change(subject, Kind.ADDED, e.getKey(), added, ""));
      else if (differs(old, e.getValue(), source, from, to))
        out.add(change(subject, Kind.CHANGED, e.getKey(), changed.impact(old, e.getValue()), ""));
    }
    for (var e : before.entrySet())
      if (!after.containsKey(e.getKey()))
        out.add(change(subject, Kind.REMOVED, e.getKey(), removed, ""));
  }

  private static Change change(Subject s, Kind k, String id, Impact impact, String detail) {
    return new Change(s, k, id, impact, detail);
  }

  private static String describe(ValueType t) {
    return switch (t) {
      case ValueType.Enumeration e -> "enumeration";
      case ValueType.Reference r -> "reference";
      case ValueType.Structure st -> "structure " + st.name();
      default -> t.toString();
    };
  }

  private static Impact max(Impact a, Impact b) {
    return a.compareTo(b) >= 0 ? a : b;
  }
}
