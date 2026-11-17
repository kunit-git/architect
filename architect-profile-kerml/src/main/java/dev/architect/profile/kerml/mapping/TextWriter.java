package dev.architect.profile.kerml.mapping;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.profile.kerml.semantics.Kerml;
import dev.architect.profile.kerml.syntax.Ast;
import dev.architect.profile.kerml.syntax.Ast.*;
import dev.architect.profile.kerml.syntax.Dialect;
import dev.architect.profile.kerml.syntax.Parser;
import java.util.*;

/**
 * Maps KerML items back to textual notation (ADR 0018), the inverse of {@link TextReader}: kinds,
 * modifiers and clauses in a canonical order, owned specializations folded into {@code :>},
 * anonymous chain features written as chains, and every reference written with the shortest name
 * that resolves, from where the reader will look it up, to the same element. Reading the written
 * text gives the same items, with the same IDs when the reader is given the same keys.
 */
public final class TextWriter {
  /** The text written, and what could not be expressed. */
  public record Result(Body root, List<String> problems) {}

  static final Map<String, String> KINDS = new LinkedHashMap<>();

  static {
    // Most specific stereotypes first, so the first match names the kind.
    for (var e :
        List.of(
            "SuccessionFlow=succession flow",
            "Flow=flow",
            "Succession=succession",
            "BindingConnector=binding",
            "Connector=connector",
            "Invariant=inv",
            "BooleanExpression=bool",
            "Expression=expr",
            "Step=step",
            "MetadataFeature=@",
            "MultiplicityRange=multiplicity",
            "ChainFeature=feature",
            "CrossFeature=feature",
            "Feature=feature",
            "Metaclass=metaclass",
            "Predicate=predicate",
            "Function=function",
            "Interaction=interaction",
            "Behavior=behavior",
            "AssociationStructure=assoc struct",
            "Association=assoc",
            "Structure=struct",
            "Class=class",
            "DataType=datatype",
            "Classifier=classifier",
            "Type=type",
            "LibraryPackage=package",
            "Package=package",
            "RootNamespace=namespace",
            "Namespace=namespace",
            "Documentation=doc",
            "Comment=comment",
            "TextualRepresentation=rep",
            "Membership=alias",
            "Dependency=dependency",
            "ElementFilter=filter",
            "Redefinition=redefinition",
            "Subsetting=subset",
            "Subclassification=subclassifier",
            "FeatureTyping=typing",
            "Specialization=subtype",
            "Disjoining=disjoint",
            "Conjugation=conjugate",
            "FeatureInverting=inverse",
            "TypeFeaturing=featuring")) {
      var kv = e.split("=");
      KINDS.put(kv[0], kv[1]);
    }
  }

  private final Kerml kerml;
  private final Dialect dialect;
  private final List<String> problems = new ArrayList<>();
  private Language language = Language.KERML;

  private TextWriter(Kerml kerml, Dialect dialect) {
    this.kerml = kerml;
    this.dialect = dialect;
  }

  /** Writes {@code roots} in {@code language}: KerML, or a language built on it (SysML). */
  public static Result write(Kerml kerml, List<UUID> roots, Language language) {
    var w = new TextWriter(kerml, language.dialect());
    w.language = language;
    var members = w.members(null, roots.stream().map(id -> kerml.item(id).orElseThrow()).toList());
    return new Result(new Body(Span.NONE, members, null), List.copyOf(w.problems));
  }

  /** Writes {@code roots} and everything they own, in order. */
  public static Result write(Kerml kerml, List<UUID> roots, Dialect dialect) {
    var w = new TextWriter(kerml, dialect);
    var members = new ArrayList<Element>();
    for (var id : roots) kerml.item(id).ifPresent(i -> members.add(w.element(i)));
    return new Result(new Body(Span.NONE, members, null), List.copyOf(w.problems));
  }

  // ---- values ---------------------------------------------------------------------------------

  private static String text(Item i, String key) {
    return i.values().get(key) instanceof Value.Text t ? t.value() : null;
  }

  private static boolean flag(Item i, String key) {
    return i.values().get(key) instanceof Value.Bool b && b.value();
  }

  private static List<UUID> refs(Item i, String key) {
    var v = i.values().get(key);
    var out = new ArrayList<UUID>();
    if (v instanceof Value.Ref r) out.add(r.target());
    else if (v instanceof Value.Many m)
      for (var x : m.values()) if (x instanceof Value.Ref r) out.add(r.target());
    return out;
  }

  private Expr expression(String text) {
    return Parser.expression(text, dialect);
  }

  private String kind(Item i) {
    for (var e : KINDS.entrySet()) if (kerml.isA(i, e.getKey())) return e.getValue();
    problems.add(i.stereotype() + " has no KerML text");
    return "feature";
  }

  private static Clause clause(String keyword, List<? extends Arg> args) {
    return new Clause(Span.NONE, keyword, List.copyOf(args), false);
  }

  // ---- elements -------------------------------------------------------------------------------

  /** The children written in a body: those that are not implied by a clause or modifier. */
  private List<Item> bodyMembers(Item owner, List<Item> prefixMetadata) {
    var out = new ArrayList<Item>();
    for (var c : kerml.children(owner.id())) {
      if (prefixMetadata.contains(c)) continue;
      var role = kerml.role(c);
      if ("chainFeatures".equals(role) || "crossFeature".equals(role)) continue;
      if (role != null && STATEMENT_PARTS.contains(role)) continue;
      if (kerml.isA(c, "Specialization") && refs(c, "specific").contains(owner.id())) continue;
      out.add(c);
    }
    return out;
  }

  /** Leading unnamed metadata of a single type and nothing else: written as {@code #Type}. */
  private List<Item> prefixMetadata(Item owner) {
    var out = new ArrayList<Item>();
    for (var c : kerml.children(owner.id())) {
      if (!kerml.isA(c, "MetadataFeature")) {
        if (kerml.isA(c, "CrossFeature")
            || kerml.isA(c, "Specialization")
            || kerml.isA(c, "ChainFeature")) continue;
        break;
      }
      if (c.values().size() == 1
          && refs(c, "types").size() == 1
          && kerml.children(c.id()).isEmpty()
          && !kerml.children(c.id()).iterator().hasNext()) out.add(c);
      else break;
    }
    return out;
  }

  private Element element(Item i) {
    if (kerml.isA(i, "Import")) return importElement(i);
    if (sysml() && sysmlKind(i.stereotype())) return sysmlElement(i);
    var kind = kind(i);
    var modifiers = new ArrayList<Modifier>();
    var vis = i.values().get("visibility");
    if (vis instanceof Value.Literal l) modifiers.add(Modifier.of(l.name()));
    var prefix = prefixMetadata(i);
    for (var m : prefix)
      modifiers.add(Modifier.meta(name(refs(m, "types").getFirst(), context(i), null, false)));
    if (kerml.isA(i, "LibraryPackage")) {
      if (flag(i, "isStandard")) modifiers.add(Modifier.of("standard"));
      modifiers.add(Modifier.of("library"));
    }
    if (flag(i, "isReturn")) modifiers.add(Modifier.of("return"));
    if (flag(i, "isNonFeatureMember")) modifiers.add(Modifier.of("member"));
    if (flag(i, "isEnd")) {
      var cross =
          kerml.children(i.id()).stream().filter(c -> kerml.isA(c, "CrossFeature")).findFirst();
      modifiers.add(
          cross.isPresent() ? Modifier.end(crossElement(cross.get(), i)) : Modifier.of("end"));
    }
    if (i.values().get("direction") instanceof Value.Literal d)
      modifiers.add(Modifier.of(d.name()));
    if (flag(i, "isDerived")) modifiers.add(Modifier.of("derived"));
    if (flag(i, "isAbstract")) modifiers.add(Modifier.of("abstract"));
    if (flag(i, "isComposite")) modifiers.add(Modifier.of("composite"));
    if (flag(i, "isPortion")) modifiers.add(Modifier.of("portion"));
    if (flag(i, "isVariable")) modifiers.add(Modifier.of("var"));
    if (flag(i, "isConstant")) modifiers.add(Modifier.of("const"));
    if (flag(i, "isSufficient")) kind = kind + " all";
    var id = identification(i);
    var clauses = new ArrayList<Clause>();
    List<String> textBody = null;
    var ctx = context(i);
    if (kerml.isA(i, "Comment") || kerml.isA(i, "TextualRepresentation")) {
      textBody = List.of(Objects.requireNonNullElse(text(i, "body"), "").split("\n", -1));
      if (!refs(i, "about").isEmpty()) clauses.add(clause("about", names(i, "about", ctx)));
      if (text(i, "locale") != null)
        clauses.add(clause("locale", List.of(string(text(i, "locale")))));
      if (text(i, "language") != null)
        clauses.add(clause("language", List.of(string(text(i, "language")))));
      if (kind.equals("comment") && id == null && clauses.isEmpty())
        return new Element(Span.NONE, modifiers, "comment", null, List.of(), null, textBody);
    } else if (kerml.isA(i, "Membership")) {
      clauses.add(clause("for", names(i, "memberElement", ctx)));
    } else if (kerml.isA(i, "Dependency")) {
      if (!refs(i, "client").isEmpty()) clauses.add(clause("from", names(i, "client", ctx)));
      clauses.add(clause("to", names(i, "supplier", ctx)));
    } else if (kerml.isA(i, "ElementFilter")) {
      clauses.add(clause("", List.of(expression(text(i, "condition")))));
    } else if (kerml.isA(i, "Relationship")
        && !kerml.isA(i, "Connector")
        && !kerml.isA(i, "Association")) {
      relationship(i, kind, ctx, clauses);
    } else if (kind.equals("@")) {
      clauses.add(clause(":", names(i, "types", ctx)));
      featureClauses(i, ctx, clauses, Set.of("types"));
    } else {
      if (kerml.isA(i, "Feature")) featureClauses(i, ctx, clauses, Set.of());
      else typeClauses(i, ctx, clauses);
    }
    var members = new ArrayList<Element>();
    members.addAll(members(i, bodyMembers(i, prefix)));
    Expr result = text(i, "result") == null ? null : expression(text(i, "result"));
    Body body = members.isEmpty() && result == null ? null : new Body(Span.NONE, members, result);
    return new Element(Span.NONE, modifiers, kind, id, clauses, body, textBody);
  }

  private static Identification identification(Item i) {
    var name = text(i, "name");
    var shortName = text(i, "shortName");
    return name == null && shortName == null ? null : new Identification(shortName, name);
  }

  private static Lit string(String s) {
    return new Lit(Span.NONE, LitKind.STRING, s);
  }

  /** Where the reader resolves the names of {@code i}'s clauses: the namespace owning it. */
  private UUID context(Item i) {
    return i.ownerId();
  }

  private void typeClauses(Item i, UUID ctx, List<Clause> clauses) {
    var generals = new ArrayList<Arg>();
    for (var c : kerml.children(i.id()))
      if (kerml.isA(c, "Specialization") && refs(c, "specific").contains(i.id()))
        for (var g : refs(c, "general")) generals.add(name(g, ctx, i.id(), false));
    if (!generals.isEmpty()) clauses.add(clause("specializes", generals));
    common(i, ctx, clauses);
  }

  private void common(Item i, UUID ctx, List<Clause> clauses) {
    if (!refs(i, "conjugates").isEmpty())
      clauses.add(clause("conjugates", names(i, "conjugates", ctx)));
    if (!refs(i, "disjointFrom").isEmpty())
      clauses.add(clause("disjoint from", names(i, "disjointFrom", ctx)));
    for (var k : List.of("unions", "intersects", "differences"))
      if (!refs(i, k).isEmpty()) clauses.add(clause(k, names(i, k, ctx)));
    var mult = text(i, kerml.isA(i, "MultiplicityRange") ? "range" : "multiplicity");
    if (mult != null) clauses.add(clause("[", List.of(expression(mult))));
  }

  private void featureClauses(Item i, UUID ctx, List<Clause> clauses, Set<String> skip) {
    // The ends of a connector reference features of the namespace owning the connector.
    var owner = i.ownerId() == null ? null : kerml.item(i.ownerId()).orElse(null);
    var referenceContext =
        owner != null && flag(i, "isEnd") && kerml.isA(owner, "Connector") ? owner.ownerId() : ctx;
    if (!skip.contains("types") && !refs(i, "types").isEmpty()) {
      var types = names(i, "types", ctx);
      // A conjugated port usage is typed by its definition's conjugate: ': ~FuelPort'.
      if (flag(i, "isConjugated"))
        types.set(0, new Op(Span.NONE, "~", List.of((Expr) types.getFirst())));
      clauses.add(clause(":", types));
    }
    if (!refs(i, "subsets").isEmpty()) clauses.add(clause(":>", featureNames(i, "subsets", ctx)));
    if (!skip.contains("references") && !refs(i, "references").isEmpty())
      clauses.add(clause("::>", featureNames(i, "references", referenceContext)));
    if (!refs(i, "crosses").isEmpty())
      clauses.add(clause("crosses", featureNames(i, "crosses", ctx)));
    if (!refs(i, "redefines").isEmpty())
      clauses.add(clause(":>>", featureNames(i, "redefines", ctx)));
    if (!refs(i, "chains").isEmpty())
      clauses.add(clause("chains", List.of(chain(refs(i, "chains"), ctx))));
    if (!refs(i, "inverseOf").isEmpty())
      clauses.add(clause("inverse of", names(i, "inverseOf", ctx)));
    if (!refs(i, "featuredBy").isEmpty())
      clauses.add(clause("featured by", names(i, "featuredBy", ctx)));
    common(i, ctx, clauses);
    if (flag(i, "isOrdered")) clauses.add(clause("ordered", List.of()));
    if (i.values().get("isUnique") instanceof Value.Bool b && !b.value())
      clauses.add(clause("nonunique", List.of()));
    if (kerml.isA(i, "Flow") && text(i, "payloadName") != null) {
      // A named payload: 'of ignitionCmd : IgnitionCmd'.
      clauses.add(clause("of", List.of(new Name(Span.NONE, List.of(text(i, "payloadName"))))));
      if (!refs(i, "payloadTypes").isEmpty())
        clauses.add(clause(":", names(i, "payloadTypes", ctx)));
    } else if (kerml.isA(i, "Flow") && !refs(i, "payloadTypes").isEmpty())
      clauses.add(clause("of", names(i, "payloadTypes", ctx)));
    if (kerml.isA(i, "Connector")) ends(i, ctx, clauses);
    if (kerml.isA(i, "MetadataFeature") && !refs(i, "about").isEmpty())
      clauses.add(clause("about", names(i, "about", ctx)));
    var value = text(i, "value");
    if (value != null) {
      var k =
          flag(i, "isDefault")
              ? (flag(i, "isInitial") ? "default :=" : "default")
              : flag(i, "isInitial") ? ":=" : "=";
      clauses.add(clause(k, List.of(expression(value))));
    }
  }

  private Element crossElement(Item cross, Item end) {
    var clauses = new ArrayList<Clause>();
    featureClauses(cross, context(end), clauses, Set.of());
    return new Element(Span.NONE, List.of(), "", identification(cross), clauses, null, null);
  }

  private void ends(Item i, UUID ctx, List<Clause> clauses) {
    var ends = i.values().get("ends") instanceof Value.Many m ? m.values() : List.<Value>of();
    var args = new ArrayList<Arg>();
    for (var v : ends) {
      if (!(v instanceof Value.Struct s)) continue;
      var chain = new ArrayList<UUID>();
      if (s.fields().get("chain") instanceof Value.Many cm)
        for (var x : cm.values()) if (x instanceof Value.Ref r) chain.add(r.target());
      Expr target = chain(chain, ctx);
      var name = s.fields().get("name") instanceof Value.Text t ? t.value() : null;
      var mult =
          s.fields().get("multiplicity") instanceof Value.Text t ? expression(t.value()) : null;
      args.add(name == null && mult == null ? target : new End(Span.NONE, mult, name, target));
    }
    if (args.isEmpty()) return; // its ends are owned end features
    if (args.size() != 2) {
      // An n-ary connector: 'connect (a ::> x, b ::> y, c ::> z)', KerML '(…)' after the
      // declaration.
      boolean sysml = language.dialect() == Dialect.SYSML;
      if (kerml.isA(i, "Succession") || kerml.isA(i, "BindingConnector") || kerml.isA(i, "Flow"))
        problems.add(kerml.qualifiedName(i.id()) + ": only binary successions, bindings and flows");
      else
        clauses.add(
            new Clause(
                Span.NONE,
                sysml
                    ? (kerml.isA(i, new StereotypeId(language.namespace(), "AllocationUsage"))
                        ? "allocate"
                        : "connect")
                    : "",
                List.copyOf(args),
                true));
      return;
    }
    String first = "from", second = "to";
    if (kerml.isA(i, "Succession") && !kerml.isA(i, "Flow")) {
      first = "first";
      second = "then";
    } else if (kerml.isA(i, "BindingConnector")) {
      first = "of";
      second = "=";
    }
    clauses.add(clause(first, List.of(args.get(0))));
    clauses.add(clause(second, List.of(args.get(1))));
  }

  private void relationship(Item i, String kind, UUID ctx, List<Clause> clauses) {
    String specific = null, general = null, keyword = null;
    switch (kind) {
      case "subclassifier", "subtype", "typing" -> {
        specific = "specific";
        general = "general";
        keyword = kind.equals("typing") ? ":" : ":>";
      }
      case "subset" -> {
        specific = "specific";
        general = "general";
        keyword = "subsets";
      }
      case "redefinition" -> {
        specific = "specific";
        general = "general";
        keyword = "redefines";
      }
      case "disjoint" -> {
        specific = "typeDisjoined";
        general = "disjoiningType";
        keyword = "from";
      }
      case "conjugate" -> {
        specific = "conjugatedType";
        general = "originalType";
        keyword = "conjugates";
      }
      case "inverse" -> {
        specific = "featureInverted";
        general = "invertingFeature";
        keyword = "of";
      }
      case "featuring" -> {
        specific = "featureOfType";
        general = "featuringType";
        keyword = "by";
      }
      default -> problems.add(kind + " is not written");
    }
    if (specific == null) return;
    clauses.add(clause("", names(i, specific, ctx)));
    clauses.add(clause(keyword, names(i, general, ctx)));
  }

  private Element importElement(Item i) {
    var modifiers = new ArrayList<Modifier>();
    if (i.values().get("visibility") instanceof Value.Literal l)
      modifiers.add(Modifier.of(l.name()));
    boolean namespace = kerml.isA(i, "NamespaceImport");
    var target = refs(i, namespace ? "importedNamespace" : "importedMembership");
    var filters = new ArrayList<Expr>();
    if (i.values().get("filters") instanceof Value.Many m)
      for (var f : m.values()) if (f instanceof Value.Text t) filters.add(expression(t.value()));
    // An import's own target is written in full: the import must not be what makes it visible.
    Name name = target.isEmpty() ? new Name(Span.NONE, List.of("?")) : qualified(target.getFirst());
    var imp = new Ast.Import(Span.NONE, name, namespace, flag(i, "isRecursive"), filters);
    var members = new ArrayList<Element>();
    for (var c : kerml.children(i.id())) members.add(element(c));
    return new Element(
        Span.NONE,
        modifiers,
        i.stereotype().namespace().equals(language.namespace())
                && i.stereotype().name().endsWith("Expose")
            ? "expose"
            : flag(i, "isImportAll") ? "import all" : "import",
        null,
        List.of(clause("", List.of(imp))),
        members.isEmpty() ? null : new Body(Span.NONE, members, null),
        null);
  }

  // ---- SysML ----------------------------------------------------------------------------------

  /** Children written in their owner's clauses, not in its body. */
  static final Set<String> STATEMENT_PARTS =
      Set.of("trigger", "guard", "effect", "payloadParameter", "thenAction", "elseAction");

  private boolean sysml() {
    return dialect == Dialect.SYSML;
  }

  /** True for SysML's stereotypes and the specializations a profile extending SysML adds. */
  private boolean sysmlKind(dev.architect.model.generic.StereotypeId stereotype) {
    if (stereotype.namespace().equals(language.namespace())) return true;
    for (var s : kerml.environment().linearization(stereotype))
      if (s.namespace().equals(language.namespace())) return true;
    return false;
  }

  private boolean isSysml(Item i, String name) {
    return kerml.isA(i, new dev.architect.model.generic.StereotypeId(language.namespace(), name));
  }

  /** A body: members in order, with the then shorthands written back (SysML 2.0 §8.2.2.17). */
  private List<Element> members(Item owner, List<Item> children) {
    var out = new ArrayList<Element>();
    UUID previous = null;
    for (int k = 0; k < children.size(); k++) {
      var c = children.get(k);
      if (sysml() && flag(c, "isShorthand")) {
        boolean transition = isSysml(c, "TransitionUsage");
        var from = refs(c, transition ? "source" : "first");
        var ctx = c.ownerId();
        if (!from.isEmpty() && !from.getFirst().equals(previous))
          out.add(
              new Element(
                  Span.NONE,
                  List.of(),
                  "first",
                  null,
                  List.of(clause("", List.of(name(from.getFirst(), ctx, null, false)))),
                  null,
                  null));
        var to = refs(c, transition ? "target" : "then");
        if (!transition) {
          var next = k + 1 < children.size() ? children.get(k + 1) : null;
          if (next != null && !to.isEmpty() && to.getFirst().equals(next.id())) {
            var declared = element(next);
            if (declared.modifiers().isEmpty())
              out.add(
                  new Element(
                      Span.NONE,
                      List.of(),
                      "then " + declared.kind(),
                      declared.id(),
                      declared.clauses(),
                      declared.body(),
                      declared.text()));
            else
              out.add(
                  new Element(
                      Span.NONE,
                      List.of(),
                      "then",
                      null,
                      List.of(clause("", List.of(declared))),
                      null,
                      null));
            previous = next.id();
            k++;
          } else
            out.add(
                new Element(
                    Span.NONE,
                    List.of(),
                    "then",
                    null,
                    List.of(
                        clause(
                            "",
                            to.isEmpty()
                                ? List.of()
                                : List.of(name(to.getFirst(), ctx, null, false)))),
                    null,
                    null));
          continue;
        }
        var clauses = new ArrayList<Clause>();
        String kind = "if";
        for (var part : kerml.children(c.id())) {
          var role = kerml.role(part);
          if ("guard".equals(role) && kind.equals("if") && trigger(c) == null)
            clauses.add(clause("", List.of(expression(text(part, "result")))));
        }
        var trigger = trigger(c);
        if (trigger != null) {
          kind = "accept";
          clauses.addAll(acceptClauses(trigger));
          for (var part : kerml.children(c.id())) {
            var role = kerml.role(part);
            if ("guard".equals(role))
              clauses.add(clause("if", List.of(expression(text(part, "result")))));
            if ("effect".equals(role)) clauses.add(clause("do", List.of(effect(part))));
          }
        }
        clauses.add(
            clause(
                "then", to.isEmpty() ? List.of() : List.of(name(to.getFirst(), ctx, null, false))));
        out.add(new Element(Span.NONE, List.of(), kind, null, clauses, null, null));
        continue;
      }
      out.add(element(c));
      if (sysml() && isSysml(c, "OccurrenceUsage") && !isSysml(c, "TransitionUsage"))
        previous = c.id();
    }
    return out;
  }

  private Item trigger(Item transition) {
    for (var part : kerml.children(transition.id()))
      if ("trigger".equals(kerml.role(part))) return part;
    return null;
  }

  private Item part(Item owner, String role) {
    for (var c : kerml.children(owner.id())) if (role.equals(kerml.role(c))) return c;
    return null;
  }

  /** The kind phrase a SysML item is written with. */
  private String sysmlKind(Item i) {
    var role = kerml.role(i);
    String byRole = null;
    if (role != null)
      for (var e : Sysml2Kinds.roleKinds(language).entrySet())
        if (e.getKey().equals(role)) byRole = e.getValue();
    if (byRole != null) return byRole;
    var phrase = Sysml2Kinds.phrase(language, kerml.environment(), i.stereotype());
    if (phrase == null) {
      problems.add(i.stereotype() + " has no SysML text");
      return "";
    }
    return "variants".equals(role) ? "variant " + phrase : phrase;
  }

  /** The text of a SysML item. */
  private Element sysmlElement(Item i) {
    var ctx = context(i);
    var kind = sysmlKind(i);
    var modifiers = new ArrayList<Modifier>();
    if (i.values().get("visibility") instanceof Value.Literal l)
      modifiers.add(Modifier.of(l.name()));
    var prefix = prefixMetadata(i);
    for (var m : prefix)
      modifiers.add(Modifier.meta(name(refs(m, "types").getFirst(), ctx, null, false)));
    if (flag(i, "isReturn")) modifiers.add(Modifier.of("return"));
    if (flag(i, "isEnd")) {
      var cross =
          kerml.children(i.id()).stream().filter(c -> kerml.isA(c, "CrossFeature")).findFirst();
      modifiers.add(
          cross.isPresent() ? Modifier.end(crossElement(cross.get(), i)) : Modifier.of("end"));
    }
    if (i.values().get("direction") instanceof Value.Literal d)
      modifiers.add(Modifier.of(d.name()));
    if (flag(i, "isDerived")) modifiers.add(Modifier.of("derived"));
    if (flag(i, "isAbstract")) modifiers.add(Modifier.of("abstract"));
    if (flag(i, "isVariation")) modifiers.add(Modifier.of("variation"));
    if (flag(i, "isConstant")) modifiers.add(Modifier.of("constant"));
    if (flag(i, "isReference") && !kind.isEmpty()) modifiers.add(Modifier.of("ref"));
    if (flag(i, "isIndividual")) modifiers.add(Modifier.of("individual"));
    if (i.values().get("portionKind") instanceof Value.Literal pk)
      modifiers.add(Modifier.of(pk.name()));
    var id = identification(i);
    var clauses = new ArrayList<Clause>();
    Body body = null;
    // A usage without a name that only names its target is a reference statement.
    var head = Sysml2Kinds.head(language, kind, i);
    if (head != null && id == null && !refs(i, head.getValue()).isEmpty()) {
      kind = head.getKey();
      clauses.add(clause("", featureNames(i, head.getValue(), ctx, i)));
    }
    if (isSysml(i, "SuccessionAsUsage") && !(i.values().get("ends") instanceof Value.Many)) {
      if (!refs(i, "first").isEmpty()) clauses.add(clause("first", names(i, "first", ctx)));
      if (!refs(i, "then").isEmpty()) clauses.add(clause("then", names(i, "then", ctx)));
      typeAndFeature(i, ctx, clauses);
    } else if (isSysml(i, "TransitionUsage")) {
      if (!refs(i, "source").isEmpty()) clauses.add(clause("first", names(i, "source", ctx)));
      var trigger = part(i, "trigger");
      if (trigger != null) clauses.add(clause("accept", List.of(acceptElement(trigger))));
      var guard = part(i, "guard");
      if (guard != null) clauses.add(clause("if", List.of(expression(text(guard, "result")))));
      var effect = part(i, "effect");
      if (effect != null) clauses.add(clause("do", List.of(effect(effect))));
      if (!refs(i, "target").isEmpty()) clauses.add(clause("then", names(i, "target", ctx)));
    } else if (isSysml(i, "AcceptActionUsage")) {
      if (id != null) {
        kind = "action";
        clauses.add(clause("accept", List.of(acceptElement(i))));
      } else clauses.addAll(acceptClauses(i));
    } else if (isSysml(i, "SendActionUsage")) {
      var send = new ArrayList<Clause>();
      if (text(i, "payload") != null) send.add(clause("", List.of(expression(text(i, "payload")))));
      if (!refs(i, "via").isEmpty()) send.add(clause("via", names(i, "via", ctx)));
      if (text(i, "to") != null) send.add(clause("to", List.of(expression(text(i, "to")))));
      if (id != null) {
        kind = "action";
        clauses.add(
            clause(
                "send",
                List.of(new Element(Span.NONE, List.of(), "send", null, send, null, null))));
      } else clauses.addAll(send);
    } else if (isSysml(i, "AssignmentActionUsage")) {
      var assign = new ArrayList<Clause>();
      if (!refs(i, "target").isEmpty()) assign.add(clause("", names(i, "target", ctx)));
      if (text(i, "assignedValue") != null)
        assign.add(clause(":=", List.of(expression(text(i, "assignedValue")))));
      if (id != null) {
        kind = "action";
        clauses.add(
            clause(
                "assign",
                List.of(new Element(Span.NONE, List.of(), "assign", null, assign, null, null))));
      } else {
        clauses.clear();
        clauses.addAll(assign);
      }
    } else if (isSysml(i, "IfActionUsage")) {
      clauses.add(
          clause(
              "", List.of(expression(Objects.requireNonNullElse(text(i, "condition"), "true")))));
      var then = part(i, "thenAction");
      clauses.add(
          clause(
              "{",
              List.of(
                  new Body(
                      Span.NONE,
                      members(then, then == null ? List.of() : bodyMembers(then, List.of())),
                      null))));
      var otherwise = part(i, "elseAction");
      if (otherwise != null)
        clauses.add(
            clause(
                "else",
                List.of(
                    isSysml(otherwise, "IfActionUsage")
                        ? element(otherwise)
                        : new Body(
                            Span.NONE,
                            members(otherwise, bodyMembers(otherwise, List.of())),
                            null))));
      return new Element(Span.NONE, modifiers, kind, id, clauses, null, null);
    } else if (isSysml(i, "WhileLoopActionUsage")) {
      var loop = new ArrayList<Clause>();
      if (text(i, "condition") != null)
        loop.add(clause("", List.of(expression(text(i, "condition")))));
      loop.add(clause("{", List.of(new Body(Span.NONE, members(i, bodyMembers(i, prefix)), null))));
      if (text(i, "until") != null)
        loop.add(clause("until", List.of(expression(text(i, "until")))));
      var loopKind = text(i, "condition") != null ? "while" : "loop";
      if (id != null) {
        clauses.add(
            clause(
                loopKind,
                List.of(new Element(Span.NONE, List.of(), loopKind, null, loop, null, null))));
        return new Element(Span.NONE, modifiers, "action", id, clauses, null, null);
      }
      return new Element(Span.NONE, modifiers, loopKind, null, loop, null, null);
    } else if (isSysml(i, "ForLoopActionUsage")) {
      var parsed =
          (Element)
              Parser.parse("for " + text(i, "loopVariable") + " in x { }", dialect)
                  .root()
                  .members()
                  .getFirst();
      var loop = new ArrayList<Clause>();
      loop.add(parsed.clauses().getFirst());
      loop.add(clause("in", List.of(expression(text(i, "sequence")))));
      loop.add(clause("{", List.of(new Body(Span.NONE, members(i, bodyMembers(i, prefix)), null))));
      if (id != null) {
        clauses.add(
            clause(
                "for", List.of(new Element(Span.NONE, List.of(), "for", null, loop, null, null))));
        return new Element(Span.NONE, modifiers, "action", id, clauses, null, null);
      }
      return new Element(Span.NONE, modifiers, "for", null, loop, null, null);
    } else if (isSysml(i, "SatisfyRequirementUsage")) {
      typeAndFeature(i, ctx, clauses);
      if (!refs(i, "satisfyingFeature").isEmpty())
        clauses.add(clause("by", names(i, "satisfyingFeature", i.id())));
    } else if (!clauses.isEmpty()) {
      // A reference statement: its head, then its other clauses ('perform a.b redefines b').
      featureClauses(i, ctx, clauses, Set.of(head.getValue()));
    } else typeAndFeature(i, ctx, clauses);
    if (flag(i, "isParallel")) clauses.add(clause("parallel", List.of()));
    var members = members(i, bodyMembers(i, prefix));
    Expr result = text(i, "result") == null ? null : expression(text(i, "result"));
    body = members.isEmpty() && result == null ? null : new Body(Span.NONE, members, result);
    return new Element(Span.NONE, modifiers, kind, id, clauses, body, null);
  }

  private void typeAndFeature(Item i, UUID ctx, List<Clause> clauses) {
    if (kerml.isA(i, "Feature")) featureClauses(i, ctx, clauses, Set.of());
    else typeClauses(i, ctx, clauses);
  }

  /** The clauses of an accept action after its keyword: payload, triggers, via. */
  private List<Clause> acceptClauses(Item accept) {
    var out = new ArrayList<Clause>();
    var parameter = part(accept, "payloadParameter");
    if (parameter != null) {
      var decl = element(parameter);
      out.add(
          clause(
              "",
              List.of(
                  new Element(Span.NONE, List.of(), "", decl.id(), decl.clauses(), null, null))));
    } else if (text(accept, "payload") != null) {
      var parsed =
          (Element)
              Parser.parse("accept " + text(accept, "payload") + ";", dialect)
                  .root()
                  .members()
                  .getFirst();
      out.addAll(parsed.clauses());
    }
    if (!refs(accept, "via").isEmpty())
      out.add(clause("via", names(accept, "via", accept.ownerId())));
    return out;
  }

  private Element acceptElement(Item accept) {
    return new Element(Span.NONE, List.of(), "accept", null, acceptClauses(accept), null, null);
  }

  /** The effect of a transition: the action written there, or what it references. */
  private Arg effect(Item effect) {
    if (!isSysml(effect, "SendActionUsage")
        && text(effect, "name") == null
        && !refs(effect, "references").isEmpty())
      return name(refs(effect, "references").getFirst(), effect.ownerId(), null, false);
    return element(effect);
  }

  private List<Arg> featureNames(Item i, String key, UUID ctx, Item self) {
    var out = new ArrayList<Arg>();
    for (var t : refs(i, key)) out.add(name(t, ctx, null, false));
    return out;
  }

  // ---- names ----------------------------------------------------------------------------------

  /** The full qualified name of {@code target}, from its outermost named namespace. */
  private Name qualified(UUID target) {
    var q = kerml.qualifiedName(target);
    if (q == null) {
      problems.add("an unnamed element " + target + " is imported");
      return new Name(Span.NONE, List.of("?"));
    }
    var path = new ArrayList<String>();
    for (var c = target; c != null; ) {
      var ci = kerml.item(c).orElse(null);
      if (ci == null) break;
      if (ci.ownerId() == null && !kerml.isA(ci, "Package") && kerml.isA(ci, "Namespace")) break;
      path.addFirst(kerml.effectiveName(c));
      c = ci.ownerId();
    }
    return new Name(Span.NONE, path);
  }

  private List<Arg> names(Item i, String key, UUID ctx) {
    var out = new ArrayList<Arg>();
    for (var t : refs(i, key)) out.add(name(t, ctx, null, false));
    return out;
  }

  private List<Arg> featureNames(Item i, String key, UUID ctx) {
    var out = new ArrayList<Arg>();
    for (var t : refs(i, key)) out.add(name(t, ctx, i.id(), true));
    return out;
  }

  /** A chain of features: the first named from {@code ctx}, the others by their names. */
  private Expr chain(List<UUID> steps, UUID ctx) {
    if (steps.isEmpty()) return new Name(Span.NONE, List.of("?"));
    Expr e = name(steps.getFirst(), ctx, null, false);
    for (int k = 1; k < steps.size(); k++) {
      var n = kerml.effectiveName(steps.get(k));
      e = new Op(Span.NONE, ".", List.of(e, new Name(Span.NONE, List.of(n == null ? "?" : n))));
    }
    return e;
  }

  /**
   * The shortest name of {@code target} that resolves to it from {@code ctx}; for an anonymous
   * chain feature, its chain. {@code exclude} and {@code feature} mirror how the reader resolves
   * the clause.
   */
  private Expr name(UUID target, UUID ctx, UUID exclude, boolean feature) {
    var item = kerml.item(target).orElse(null);
    if (item != null && kerml.isA(item, "ChainFeature")) return chain(refs(item, "chains"), ctx);
    var path = new ArrayList<String>();
    for (var c = target; c != null; ) {
      var ci = kerml.item(c).orElse(null);
      if (ci == null) break;
      if (ci.ownerId() == null && !kerml.isA(ci, "Package") && kerml.isA(ci, "Namespace")) break;
      var n = kerml.effectiveName(c);
      if (n == null) break;
      path.addFirst(n);
      c = ci.ownerId();
    }
    if (path.isEmpty()) {
      problems.add("an unnamed element " + target + " is referenced");
      return new Name(Span.NONE, List.of("?"));
    }
    for (int start = path.size() - 1; start >= 0; start--) {
      var candidate = path.subList(start, path.size());
      try {
        var r =
            Kerml.featureTarget(kerml, feature && candidate.size() == 1, candidate, ctx, exclude);
        // Only a name that resolves without a rule for several candidates is safe to shorten to.
        if (r.ok() && r.problem() == null && r.element().equals(target))
          return new Name(Span.NONE, List.copyOf(candidate));
      } catch (Kerml.Postponed p) {
        break;
      }
    }
    problems.add("no name of " + String.join("::", path) + " resolves to it from its context");
    return new Name(Span.NONE, List.copyOf(path));
  }
}
