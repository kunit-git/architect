package dev.architect.profile.kerml.syntax;

import java.util.*;

/**
 * The keywords and statement shapes of one textual notation: {@link #KERML} (KerML 1.0 §8.2) or
 * {@link #SYSML} (SysML 2.0 §8.2, which reuses KerML's expressions and relationship syntax). The
 * parser is driven by these tables: a member is optional prefix modifiers, a kind phrase of kind
 * words, a head whose shape the kind decides ({@link Head}) and clauses, each introduced by a
 * keyword or operator the kind accepts.
 */
public final class Dialect {
  /** What follows the kind phrase of a statement. */
  public enum Head {
    /** An optional identification: {@code part def <V> Vehicle}. */
    DECL,
    /** An optional list of references or connector ends: {@code perform providePower}. */
    REF,
    /** A metadata usage: an optional {@code name :} and the metadata type. */
    TYPED,
    /** An accepted payload: a type, or a declaration with a type: {@code accept s : Signal}. */
    PAYLOAD,
    /** An optional expression: {@code send new Start() via port}, {@code filter @Safety}. */
    EXPR,
    /** An import or exposure target: {@code import ISQ::*}. */
    IMPORT,
    /** An optional identification, clauses, then a comment body: {@code doc /* ... *}{@code /}. */
    TEXT,
    /**
     * Connector-like statements whose source may be written without a declaration ({@code flow a to
     * b}, {@code transition initial then off}): the ends form when the first end is followed by one
     * of {@link Spec#endFollow}, the declaration form otherwise.
     */
    ENDS_OR_DECL,
    /** {@code if} actions and guarded successions. */
    IF,
    /** {@code while} and {@code loop} actions. */
    LOOP,
    /** {@code for} actions. */
    FOR
  }

  /** How a kind word's statements read. */
  public record Spec(Head head, Set<String> clauses, Set<String> endFollow) {
    public Spec {
      clauses = Set.copyOf(clauses);
      endFollow = Set.copyOf(endFollow);
    }
  }

  /** What a clause keyword takes. */
  public enum ArgType {
    /** Comma-separated references, each a qualified name or feature chain, optionally {@code ~}. */
    REFS,
    /** One expression. */
    EXPR,
    /** A multiplicity or bracketed range: {@code [1..*]}. */
    MULT,
    /** Nothing: {@code ordered}. */
    NONE,
    /** Comma-separated connector ends, or a parenthesized list of them. */
    ENDS,
    /** A nested statement of the kind the keyword names, or a reference. */
    NESTED,
    /** A body in braces. */
    BODY,
    /** A body, or a nested {@code if}. */
    ELSE
  }

  static final Set<String> RELATIONSHIPS =
      Set.of(
          ":",
          "typed by",
          "defined by",
          ":>",
          "subsets",
          "specializes",
          ":>>",
          "redefines",
          "::>",
          "references",
          "crosses",
          "=>",
          "chains",
          "inverse of",
          "featured by",
          "disjoint from",
          "unions",
          "intersects",
          "differences",
          "conjugates",
          "~");

  /** Clause keywords and what they take. Multi-word keywords are written with one space. */
  static final Map<String, ArgType> ARGS;

  static {
    var m = new HashMap<String, ArgType>();
    for (var r : RELATIONSHIPS) m.put(r, ArgType.REFS);
    for (var k :
        List.of(
            "about",
            "for",
            "subclassifier",
            "subtype",
            "subset",
            "redefinition",
            "conjugate",
            "disjoint",
            "inverse",
            "typed",
            "featuring")) m.put(k, ArgType.REFS);
    for (var k :
        List.of(
            ":=",
            "default",
            "default =",
            "default :=",
            "via",
            "at",
            "when",
            "after",
            "until",
            "in",
            "if",
            "locale",
            "language")) m.put(k, ArgType.EXPR);
    m.put("[", ArgType.MULT);
    for (var k : List.of("ordered", "nonunique", "parallel")) m.put(k, ArgType.NONE);
    for (var k :
        List.of("=", "from", "to", "then", "first", "bind", "connect", "allocate", "by", "of"))
      m.put(k, ArgType.ENDS);
    for (var k : List.of("accept", "send", "assign", "while", "loop")) m.put(k, ArgType.NESTED);
    m.put("do", ArgType.NESTED);
    m.put("{", ArgType.BODY);
    m.put("else", ArgType.ELSE);
    ARGS = Map.copyOf(m);
  }

  static final Set<String> FEATURE;
  static final Set<String> CONNECTOR =
      Set.of("from", "to", "connect", "of", "bind", "=", "first", "then", "allocate");

  static {
    var f = new HashSet<>(RELATIONSHIPS);
    f.addAll(List.of("[", "ordered", "nonunique", "=", ":=", "default"));
    FEATURE = Set.copyOf(f);
  }

  static final Set<String> RELATIONSHIP_STATEMENT =
      union(
          RELATIONSHIPS,
          Set.of(
              "subclassifier",
              "subtype",
              "subset",
              "redefinition",
              "conjugate",
              "disjoint",
              "from",
              "inverse",
              "of",
              "typed",
              "by",
              "featuring"));

  /** The name of the notation, for messages. */
  public final String name;

  /** Reserved words: they cannot be basic names. */
  public final Set<String> keywords;

  /** Prefix keywords: visibility, direction and feature or usage flags. */
  public final Set<String> modifiers;

  /** Kind words by their statement shape. */
  public final Map<String, Spec> kinds;

  /** Words that may continue a kind phrase without a shape of their own. */
  final Set<String> continuations;

  private Dialect(
      String name,
      Set<String> keywords,
      Set<String> modifiers,
      Map<String, Spec> kinds,
      Set<String> continuations) {
    this.name = name;
    this.keywords = Set.copyOf(keywords);
    this.modifiers = Set.copyOf(modifiers);
    this.kinds = Map.copyOf(kinds);
    this.continuations = Set.copyOf(continuations);
  }

  public boolean isKeyword(String word) {
    return keywords.contains(word);
  }

  /** The shape of a kind phrase: that of its last word with one. */
  public Spec spec(String kind) {
    var words = kind.isEmpty() ? new String[0] : kind.split(" ");
    for (int i = words.length - 1; i >= 0; i--) {
      var s = kinds.get(words[i]);
      if (s != null) return s;
    }
    return kinds.get("");
  }

  /** The clause keywords a kind phrase accepts: those of all its words. */
  public Set<String> clauses(String kind) {
    var out = new HashSet<String>(kinds.get("").clauses());
    if (!kind.isEmpty())
      for (var w : kind.split(" ")) {
        var s = kinds.get(w);
        if (s != null) out.addAll(s.clauses());
      }
    return out;
  }

  private static Set<String> union(Set<String> a, Set<String> b) {
    var out = new HashSet<>(a);
    out.addAll(b);
    return Set.copyOf(out);
  }

  private static Set<String> words(String s) {
    return Set.of(s.trim().split("\\s+"));
  }

  private static Spec decl(Set<String> clauses) {
    return new Spec(Head.DECL, clauses, Set.of());
  }

  private static Spec ref(Set<String> clauses) {
    return new Spec(Head.REF, clauses, Set.of());
  }

  /** The kinds both notations share: comments, imports, packages, relationship statements. */
  private static Map<String, Spec> common() {
    var k = new HashMap<String, Spec>();
    k.put("", decl(FEATURE));
    k.put("package", decl(Set.of()));
    k.put("comment", new Spec(Head.TEXT, Set.of("about", "locale"), Set.of()));
    k.put("doc", new Spec(Head.TEXT, Set.of("locale"), Set.of()));
    k.put("rep", new Spec(Head.TEXT, Set.of("language"), Set.of()));
    k.put("language", new Spec(Head.TEXT, Set.of(), Set.of()));
    k.put("import", new Spec(Head.IMPORT, Set.of(), Set.of()));
    k.put("alias", decl(Set.of("for")));
    k.put("dependency", new Spec(Head.ENDS_OR_DECL, Set.of("from", "to"), Set.of("to")));
    k.put("@", new Spec(Head.TYPED, union(FEATURE, Set.of("about")), Set.of()));
    k.put("metadata", new Spec(Head.TYPED, union(FEATURE, Set.of("about")), Set.of()));
    k.put("filter", new Spec(Head.EXPR, Set.of(), Set.of()));
    k.put("specialization", decl(RELATIONSHIP_STATEMENT));
    k.put("succession", new Spec(Head.ENDS_OR_DECL, union(FEATURE, CONNECTOR), Set.of("then")));
    k.put("binding", new Spec(Head.ENDS_OR_DECL, union(FEATURE, CONNECTOR), Set.of("=")));
    k.put("flow", new Spec(Head.ENDS_OR_DECL, union(FEATURE, CONNECTOR), Set.of("to")));
    k.put("inv", decl(FEATURE));
    return k;
  }

  /** KerML 1.0 (§8.2.2.1.3 keywords). */
  public static final Dialect KERML;

  /** SysML 2.0 (§8.2.2.1.2 keywords). */
  public static final Dialect SYSML;

  static {
    var k = common();
    for (var w :
        words(
            "type classifier class struct assoc datatype behavior function predicate interaction"
                + " metaclass namespace")) k.put(w, decl(FEATURE));
    for (var w : words("feature step expr bool multiplicity"))
      k.put(w, decl(union(FEATURE, CONNECTOR)));
    k.put("connector", new Spec(Head.ENDS_OR_DECL, union(FEATURE, CONNECTOR), Set.of("to")));
    for (var w :
        words(
            "subclassifier subtype subset redefinition conjugation conjugate disjoining disjoint"
                + " inverting inverse featuring typing")) k.put(w, ref(RELATIONSHIP_STATEMENT));
    k.put("conjugation", decl(RELATIONSHIP_STATEMENT));
    k.put("disjoining", decl(RELATIONSHIP_STATEMENT));
    k.put("inverting", decl(RELATIONSHIP_STATEMENT));
    k.put("featuring", decl(RELATIONSHIP_STATEMENT));
    KERML =
        new Dialect(
            "KerML",
            words(
                "about abstract alias all and as assoc behavior binding bool by chains class"
                    + " classifier comment composite conjugate conjugates conjugation connector"
                    + " const crosses datatype default dependency derived differences disjoining"
                    + " disjoint doc else end expr false feature featured featuring filter first"
                    + " flow for from function hastype if implies import in inout interaction"
                    + " intersects inv inverse inverting istype language library locale member"
                    + " meta metaclass metadata multiplicity namespace new nonunique not null of or"
                    + " ordered out package portion predicate private protected public redefines"
                    + " redefinition references rep return specialization specializes standard"
                    + " step struct subclassifier subset subsets subtype succession then to true"
                    + " type typed typing unions var xor"),
            words(
                "private protected public abstract composite portion derived end in out inout var"
                    + " const standard library return member"),
            k,
            words("all not"));

    var s = common();
    for (var w :
        words(
            "def attribute enum item part port connection interface allocation action state calc"
                + " constraint requirement concern case analysis verification use view viewpoint"
                + " rendering occurrence actor subject stakeholder objective variant fork join"
                + " merge decide")) s.put(w, decl(FEATURE));
    for (var w : words("connection interface allocation message"))
      s.put(w, decl(union(FEATURE, CONNECTOR)));
    s.put("message", new Spec(Head.ENDS_OR_DECL, union(FEATURE, CONNECTOR), Set.of("to")));
    s.put(
        "transition",
        new Spec(
            Head.ENDS_OR_DECL,
            union(FEATURE, Set.of("first", "accept", "if", "do", "then")),
            Set.of("accept", "if", "do", "then")));
    s.put("state", decl(union(FEATURE, Set.of("parallel"))));
    s.put(
        "action", decl(union(FEATURE, Set.of("accept", "send", "assign", "while", "loop", "for"))));
    for (var w :
        words(
            "perform exhibit include satisfy verify assert require assume frame event render"
                + " expose then entry do exit first terminate")) s.put(w, ref(FEATURE));
    s.put("satisfy", ref(union(FEATURE, Set.of("by"))));
    s.put("first", ref(Set.of("then")));
    s.put("connect", ref(Set.of("to")));
    s.put("bind", ref(Set.of("=")));
    s.put("allocate", ref(union(FEATURE, Set.of("to"))));
    s.put("expose", new Spec(Head.IMPORT, Set.of(), Set.of()));
    s.put("assign", ref(Set.of(":=")));
    s.put("send", new Spec(Head.EXPR, Set.of("via", "to"), Set.of()));
    s.put(
        "accept",
        new Spec(Head.PAYLOAD, Set.of("via", "at", "when", "after", "if", "do", "then"), Set.of()));
    s.put("if", new Spec(Head.IF, Set.of(), Set.of()));
    s.put("while", new Spec(Head.LOOP, Set.of(), Set.of()));
    s.put("loop", new Spec(Head.LOOP, Set.of(), Set.of()));
    s.put("for", new Spec(Head.FOR, Set.of(), Set.of()));
    SYSML =
        new Dialect(
            "SysML",
            words(
                "about abstract accept action actor after alias all allocate allocation analysis"
                    + " and as assert assign assume at attribute bind binding by calc case comment"
                    + " concern connect connection constant constraint crosses decide def default"
                    + " defined dependency derived do doc else end entry enum event exhibit exit"
                    + " expose false filter first flow for fork frame from hastype if implies"
                    + " import in include individual inout interface istype item join language"
                    + " library locale loop merge message meta metadata new nonunique not null"
                    + " objective occurrence of or ordered out package parallel part perform port"
                    + " private protected public redefines ref references render rendering rep"
                    + " require requirement return satisfy send snapshot specializes stakeholder"
                    + " standard state subject subsets succession terminate then timeslice to"
                    + " transition true typed until use variant variation verification verify via view"
                    + " viewpoint when while xor"),
            words(
                "private protected public abstract variation derived end in out inout ref constant"
                    + " individual snapshot timeslice standard library return"),
            s,
            words("all not"));
  }

  /** The dialect of a file name: {@code .kerml} files are KerML, others SysML. */
  public static Dialect of(String fileName) {
    return fileName.endsWith(".kerml") ? KERML : SYSML;
  }
}
