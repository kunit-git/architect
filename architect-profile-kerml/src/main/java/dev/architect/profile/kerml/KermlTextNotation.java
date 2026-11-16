package dev.architect.profile.kerml;

import dev.architect.model.OrderKey;
import dev.architect.model.Severity;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.profile.kerml.mapping.Language;
import dev.architect.profile.kerml.mapping.StableIds;
import dev.architect.profile.kerml.mapping.TextReader;
import dev.architect.profile.kerml.mapping.TextWriter;
import dev.architect.profile.kerml.semantics.Kerml;
import dev.architect.profile.kerml.syntax.Ast.Span;
import dev.architect.profile.kerml.syntax.Lexer;
import dev.architect.profile.kerml.syntax.Parser;
import dev.architect.profile.kerml.syntax.Printer;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.TextNotation;
import java.util.*;
import java.util.function.Supplier;

/**
 * Capability {@code org.architect.kerml.text/1}, its text notation (ADR 0018): the members of a
 * scope printed in KerML's textual notation, or in that of a language built on it (SysML), and an
 * edited text read back as a change.
 *
 * <p>Reading resolves names from the scope outward, as if the text were written inside it. The
 * elements read are then matched to the scope's: under matched owners, first by kind and name, then
 * in order by kind, so a renamed element (and an unnamed one, such as a specialization or a
 * comment) keeps its ID. A matched element keeps its order key while its siblings stay in order,
 * its stored containment role where the text implies the same one, the member IDs of its structures
 * and its extensions; one whose kind changed is deleted and created anew. What the scope held and
 * nothing in the text matched is deleted.
 */
public final class KermlTextNotation implements TextNotation {
  private final Language language;

  public KermlTextNotation(Language language) {
    this.language = Objects.requireNonNull(language);
  }

  /**
   * The language a model of {@code env} is written in: this notation's, unless the environment has
   * none of its own kinds, as a KerML model has none of SysML's. One installation registers a
   * single notation under KerML's text capability, so a KerML model must not be read as SysML.
   */
  Language language(ProfileEnvironment env) {
    if (language == Language.KERML) return language;
    for (var k : language.kinds().values())
      if (!k.namespace().equals(KermlProfile.NS) && env.stereotype(k).isPresent()) return language;
    return Language.KERML;
  }

  /** The key the elements of a text are read under. */
  static final String ROOT_KEY = "text";

  @Override
  public Rendering print(ProfileEnvironment env, ItemLookup model, UUID scope) {
    var kerml = Kerml.cached(env, model);
    String text;
    synchronized (kerml) {
      var members = ordered(model.children(scope)).stream().map(Item::id).toList();
      var lang = language(env);
      var written = TextWriter.write(kerml, members, lang);
      text = Printer.print(written.root(), lang.dialect());
    }
    // The ranges come from reading the print back and matching it to the scope.
    var spans = new HashMap<UUID, Range>();
    var parsed = Parser.parse(text, language(env).dialect());
    if (parsed.diagnostics().isEmpty()) {
      var read = read(env, model, scope, parsed.root());
      var matched = match(model, scope, read.items(), false, kinds(env));
      read.spans()
          .forEach(
              (id, span) -> {
                var old = matched.get(id);
                if (old != null) spans.put(old, range(span, text.length()));
              });
    }
    return new Rendering(text, spans, tokens(text));
  }

  /**
   * The text of some of a scope's members, in the given order, as {@link #print} writes them: one
   * file of a project archive. References are written as they resolve from the scope.
   */
  public String printMembers(ProfileEnvironment env, ItemLookup model, List<UUID> members) {
    var kerml = Kerml.cached(env, model);
    synchronized (kerml) {
      var lang = language(env);
      return Printer.print(TextWriter.write(kerml, members, lang).root(), lang.dialect());
    }
  }

  /** The members of {@code scope} in the order {@link #print} writes them. */
  public static List<Item> members(ItemLookup model, UUID scope) {
    return ordered(model.children(scope));
  }

  @Override
  public TextChange parse(
      ProfileEnvironment env,
      ItemLookup model,
      UUID scope,
      String text,
      Rendering previous,
      Supplier<UUID> ids) {
    return parse(env, model, scope, text, previous, ids, false);
  }

  /**
   * {@link #parse}; with {@code additive} the text adds to the scope instead of standing for its
   * content (a file import): its top-level elements match the scope's by kind and name only, never
   * by position, so an element the text does not name is never renamed or overwritten.
   */
  public TextChange parse(
      ProfileEnvironment env,
      ItemLookup model,
      UUID scope,
      String text,
      Rendering previous,
      Supplier<UUID> ids,
      boolean additive) {
    var parsed = Parser.parse(text, language(env).dialect());
    var diagnostics = new ArrayList<TextDiagnostic>();
    for (var d : parsed.diagnostics())
      diagnostics.add(
          new TextDiagnostic(Severity.ERROR, range(d.span(), text.length()), d.message()));
    if (!diagnostics.isEmpty()) return new TextChange(List.of(), Set.of(), diagnostics, List.of());
    var read = read(env, model, scope, parsed.root());
    for (var p : read.problems())
      diagnostics.add(
          new TextDiagnostic(Severity.ERROR, range(p.span(), text.length()), p.message()));
    var notes = new ArrayList<String>();
    for (var n : read.notes()) notes.add(n.message());
    if (!diagnostics.isEmpty()) return new TextChange(List.of(), Set.of(), diagnostics, notes);

    var matched = match(model, scope, read.items(), additive, kinds(env));
    // Unmatched elements are new: they take fresh IDs.
    var idMap = new HashMap<UUID, UUID>(matched);
    for (var i : read.items()) idMap.computeIfAbsent(i.id(), k -> ids.get());
    var oldIds = new HashSet<>(matched.values());

    var remapped = new ArrayList<Item>();
    for (var i : read.items()) remapped.add(remap(i, idMap));
    // Where each element was printed before: what keeps its place there keeps its order key.
    var before = previous != null ? previous : print(env, model, scope);
    var rank = new HashMap<UUID, Integer>();
    before.spans().forEach((id, r) -> rank.put(id, r.start()));
    var kept = keep(env, model, remapped, rank, additive ? scope : null);

    var records = new ArrayList<Item>();
    for (var i : kept) {
      var old = model.item(i.id()).orElse(null);
      if (old == null || !old.equals(i)) records.add(i);
    }
    var deletions = new TreeSet<UUID>();
    for (var id : descendants(model, scope)) if (!oldIds.contains(id)) deletions.add(id);
    // A deleted owner takes its members with it: name only the outermost.
    var all = Set.copyOf(deletions);
    deletions.removeIf(
        id ->
            model
                .item(id)
                .map(i -> i.ownerId() != null && all.contains(i.ownerId()))
                .orElse(false));
    return new TextChange(records, deletions, diagnostics, notes);
  }

  @Override
  public List<Token> tokens(String text) {
    var out = new ArrayList<Token>();
    for (var t : Lexer.lex(text).tokens()) {
      if (t.kind() == Lexer.Kind.EOF) continue;
      var kind =
          switch (t.kind()) {
            case NAME -> language.dialect().isKeyword(t.text()) ? "keyword" : "name";
            case QUOTED -> "name";
            case INTEGER, REAL -> "number";
            case STRING -> "string";
            case COMMENT -> "comment";
            case SYMBOL -> "operator";
            case EOF -> "text";
          };
      out.add(new Token(new Range(t.start(), t.end()), kind));
    }
    return out;
  }

  // ---- reading --------------------------------------------------------------------------------

  private TextReader.Result read(
      ProfileEnvironment env,
      ItemLookup model,
      UUID scope,
      dev.architect.profile.kerml.syntax.Ast.Body root) {
    // The text replaces the scope's members: they are not context, everything else is.
    var replaced = new HashSet<>(descendants(model, scope));
    var context = new ArrayList<Item>();
    for (var i : model.items()) if (!replaced.contains(i.id())) context.add(i);
    var owner = model.item(scope).orElseThrow();
    return TextReader.read(
        env,
        language(env),
        ItemLookup.of(context),
        List.of(new TextReader.Source(ROOT_KEY, root, language(env).dialect())),
        ROOT_KEY,
        key -> StableIds.of("text:" + scope, key),
        owner);
  }

  private static Range range(Span span, int length) {
    if (span == null || span == Span.NONE) return new Range(0, 0);
    int start = Math.min(Math.max(0, span.start()), length);
    int end = Math.min(Math.max(start, span.end()), length);
    return new Range(start, end);
  }

  // ---- matching -------------------------------------------------------------------------------

  /** The items {@code scope} owns, transitively. */
  static List<UUID> descendants(ItemLookup model, UUID scope) {
    var out = new ArrayList<UUID>();
    var todo = new ArrayDeque<UUID>(List.of(scope));
    while (!todo.isEmpty())
      for (var c : model.children(todo.pop())) {
        out.add(c.id());
        todo.add(c.id());
      }
    return out;
  }

  private static List<Item> ordered(Collection<Item> items) {
    var list = new ArrayList<>(items);
    list.sort(
        Comparator.comparing(Item::order, Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparing(Item::id));
    return list;
  }

  private static String name(Item i) {
    return i.values().get("name") instanceof Value.Text t ? t.value() : null;
  }

  /**
   * The model element each item read stands for: under owners already matched (the scope first), by
   * kind and name, then by kind in order.
   */
  static Map<UUID, UUID> match(ItemLookup model, UUID scope, List<Item> read) {
    return match(model, scope, read, false, java.util.function.Function.identity());
  }

  /**
   * The kind the text writes an item of {@code stereotype} as: the stereotype itself when it is the
   * language's, else the nearest language stereotype it specializes (a specialization a profile
   * extending the language adds, FIX_ARCH.md PX3).
   */
  java.util.function.Function<StereotypeId, StereotypeId> kinds(ProfileEnvironment env) {
    var namespaces = new HashSet<String>();
    namespaces.add(KermlProfile.NS);
    for (var k : language.kinds().values()) namespaces.add(k.namespace());
    return s -> {
      if (namespaces.contains(s.namespace())) return s;
      for (var a : env.linearization(s)) if (namespaces.contains(a.namespace())) return a;
      return s;
    };
  }

  /**
   * {@link #match}; with {@code byName} the scope's own members match by kind and name only. A
   * model element matches by the kind the text writes it as ({@code kind}), so an element of a
   * specialization matches the base kind the text states.
   */
  static Map<UUID, UUID> match(
      ItemLookup model,
      UUID scope,
      List<Item> read,
      boolean byName,
      java.util.function.Function<StereotypeId, StereotypeId> kind) {
    var readChildren = new HashMap<UUID, List<Item>>();
    for (var i : read) readChildren.computeIfAbsent(i.ownerId(), k -> new ArrayList<>()).add(i);
    var matched = new HashMap<UUID, UUID>();
    var todo = new ArrayDeque<Map.Entry<UUID, UUID>>();
    todo.add(Map.entry(scope, scope));
    while (!todo.isEmpty()) {
      var pair = todo.pop();
      var news = readChildren.getOrDefault(pair.getKey(), List.of());
      var olds = new ArrayList<>(ordered(model.children(pair.getValue())));
      var taken = new HashSet<UUID>();
      var result = new LinkedHashMap<Item, Item>();
      // By kind and name.
      for (var n : news) {
        var nm = name(n);
        if (nm == null) continue;
        for (var o : olds)
          if (!taken.contains(o.id())
              && kind.apply(o.stereotype()).equals(n.stereotype())
              && nm.equals(name(o))) {
            result.put(n, o);
            taken.add(o.id());
            break;
          }
      }
      // An added text's unnamed top-level elements stand for equal ones (a re-imported comment).
      if (byName && pair.getValue().equals(scope))
        for (var n : news) {
          if (result.containsKey(n) || name(n) != null) continue;
          for (var o : olds)
            if (!taken.contains(o.id())
                && name(o) == null
                && kind.apply(o.stereotype()).equals(n.stereotype())
                && o.values().equals(n.values())) {
              result.put(n, o);
              taken.add(o.id());
              break;
            }
        }
      // By kind, in order: renamed and unnamed elements.
      if (!(byName && pair.getValue().equals(scope)))
        for (var n : news) {
          if (result.containsKey(n)) continue;
          for (var o : olds)
            if (!taken.contains(o.id())
                && kind.apply(o.stereotype()).equals(n.stereotype())
                && renamable(n, o, news)) {
              result.put(n, o);
              taken.add(o.id());
              break;
            }
        }
      result.forEach(
          (n, o) -> {
            matched.put(n.id(), o.id());
            todo.add(Map.entry(n.id(), o.id()));
          });
    }
    return matched;
  }

  /**
   * True if {@code n} may stand for {@code o} by position: both unnamed, or both named and {@code
   * o}'s name no longer in the text (a rename).
   */
  private static boolean renamable(Item n, Item o, List<Item> news) {
    if (name(n) == null || name(o) == null) return name(n) == null && name(o) == null;
    return !named(news, name(o));
  }

  /** True if one of {@code items} is named {@code name}. */
  private static boolean named(List<Item> items, String name) {
    for (var i : items) if (name.equals(name(i))) return true;
    return false;
  }

  // ---- keeping what the text does not carry ---------------------------------------------------

  private static Item remap(Item i, Map<UUID, UUID> ids) {
    var values = new TreeMap<String, Value>();
    i.values().forEach((k, v) -> values.put(k, remap(v, ids)));
    return new Item(
        ids.get(i.id()),
        i.ownerId() == null ? null : ids.getOrDefault(i.ownerId(), i.ownerId()),
        i.ownerRole(),
        i.order(),
        i.stereotype(),
        values,
        i.extensions());
  }

  private static Value remap(Value v, Map<UUID, UUID> ids) {
    return switch (v) {
      case Value.Ref r -> new Value.Ref(ids.getOrDefault(r.target(), r.target()));
      case Value.Many m -> new Value.Many(m.values().stream().map(x -> remap(x, ids)).toList());
      case Value.Struct s -> {
        var fields = new TreeMap<String, Value>();
        s.fields().forEach((k, x) -> fields.put(k, remap(x, ids)));
        yield new Value.Struct(s.memberId(), fields);
      }
      default -> v;
    };
  }

  /**
   * {@code items} (remapped) with what the model holds and the text does not: order keys of
   * siblings still in order, stored roles the text implies, member IDs and extensions.
   */
  private static List<Item> keep(
      ProfileEnvironment env,
      ItemLookup model,
      List<Item> items,
      Map<UUID, Integer> rank,
      UUID addedTo) {
    var byOwner = new LinkedHashMap<UUID, List<Item>>();
    for (var i : items) byOwner.computeIfAbsent(i.ownerId(), k -> new ArrayList<>()).add(i);
    var out = new LinkedHashMap<UUID, Item>();
    for (var e : byOwner.entrySet()) {
      var siblings = e.getValue();
      var keys =
          e.getKey() != null && e.getKey().equals(addedTo)
              ? appendedKeys(model, addedTo, siblings)
              : orderKeys(model, siblings, rank);
      for (int k = 0; k < siblings.size(); k++) {
        var i = siblings.get(k);
        var old = model.item(i.id()).orElse(null);
        var role = i.ownerRole();
        var values = i.values();
        var extensions = i.extensions();
        var stereotype = i.stereotype();
        if (old != null
            && !old.stereotype().equals(stereotype)
            && env.isA(old.stereotype(), stereotype)) {
          // The text states the base kind of a specialization: keep it, and the values only it
          // declares.
          stereotype = old.stereotype();
          var all = new TreeMap<>(values);
          for (var v : old.values().entrySet())
            if (env.property(i.stereotype(), v.getKey()).isEmpty())
              all.put(v.getKey(), v.getValue());
          values = all;
        }
        if (old != null) {
          var owner = model.item(i.ownerId()).orElse(null);
          var oldRole =
              old.ownerRole() != null || owner == null
                  ? old.ownerRole()
                  : env.defaultRole(owner.stereotype(), old.stereotype());
          var newRole =
              role != null || owner == null
                  ? role
                  : env.defaultRole(owner.stereotype(), stereotype);
          if (Objects.equals(oldRole, newRole)) role = old.ownerRole();
          values = withMemberIds(values, old.values());
          extensions = old.extensions();
        }
        out.put(
            i.id(),
            new Item(i.id(), i.ownerId(), role, keys.get(k), stereotype, values, extensions));
      }
    }
    return List.copyOf(out.values());
  }

  /**
   * The order keys of an added text's top-level elements: the matched keep theirs, the new follow
   * every member the scope holds, in text order.
   */
  private static List<OrderKey> appendedKeys(ItemLookup model, UUID scope, List<Item> siblings) {
    OrderKey last = null;
    for (var c : model.children(scope))
      if (c.order() != null && (last == null || c.order().compareTo(last) > 0)) last = c.order();
    var keys = new ArrayList<OrderKey>();
    for (var i : siblings) {
      var old = model.item(i.id()).map(Item::order).orElse(null);
      if (old != null) keys.add(old);
      else keys.add(last = OrderKey.between(last, null));
    }
    return keys;
  }

  /**
   * The order keys of {@code siblings} (in text order). A matched sibling keeps its key unless it
   * moved: the siblings that keep their place are the longest run in the order they were printed
   * before ({@code rank}; implied ones, not printed on their own, always keep theirs). The others
   * get keys between their neighbours where those are in order, else after the previous one.
   */
  private static List<OrderKey> orderKeys(
      ItemLookup model, List<Item> siblings, Map<UUID, Integer> rank) {
    int n = siblings.size();
    var old = new OrderKey[n];
    for (int k = 0; k < n; k++)
      old[k] = model.item(siblings.get(k).id()).map(Item::order).orElse(null);
    // Longest run of matched, printed siblings in their former printed order.
    var keep = new boolean[n];
    int[] length = new int[n], prev = new int[n];
    int best = -1;
    for (int k = 0; k < n; k++) {
      var r = rank.get(siblings.get(k).id());
      if (old[k] == null) continue;
      if (r == null) {
        keep[k] = true;
        continue;
      }
      length[k] = 1;
      prev[k] = -1;
      for (int j = 0; j < k; j++) {
        var rj = rank.get(siblings.get(j).id());
        if (old[j] != null && rj != null && rj < r && length[j] + 1 > length[k]) {
          length[k] = length[j] + 1;
          prev[k] = j;
        }
      }
      if (best < 0 || length[k] > length[best]) best = k;
    }
    for (int k = best; k >= 0; k = prev[k]) keep[k] = true;
    var keys = new ArrayList<OrderKey>(Collections.nCopies(n, null));
    for (int k = 0; k < n; k++) if (keep[k]) keys.set(k, old[k]);
    for (int k = 0; k < n; k++) {
      if (keys.get(k) != null) continue;
      OrderKey before = null, after = null;
      for (int j = k - 1; j >= 0 && before == null; j--) before = keys.get(j);
      for (int j = k + 1; j < n && after == null; j++) if (keep[j]) after = keys.get(j);
      if (before != null && after != null && before.compareTo(after) >= 0) after = null;
      if (before == null && after == null) {
        // After every key of the group.
        for (var key : keys)
          if (key != null && (before == null || key.compareTo(before) > 0)) before = key;
      }
      keys.set(k, OrderKey.between(before, after));
    }
    return keys;
  }

  /**
   * {@code values} with the member IDs {@code old} gave the structures at the same positions (edge
   * views bind to them).
   */
  private static SortedMap<String, Value> withMemberIds(
      Map<String, Value> values, Map<String, Value> old) {
    var out = new TreeMap<String, Value>();
    values.forEach((k, v) -> out.put(k, withMemberIds(v, old.get(k))));
    return out;
  }

  private static Value withMemberIds(Value v, Value old) {
    if (v instanceof Value.Struct s && old instanceof Value.Struct o) {
      var fields = new TreeMap<String, Value>();
      s.fields().forEach((k, x) -> fields.put(k, withMemberIds(x, o.fields().get(k))));
      return new Value.Struct(o.memberId(), fields);
    }
    if (v instanceof Value.Many m && old instanceof Value.Many o) {
      var list = new ArrayList<Value>();
      for (int k = 0; k < m.values().size(); k++)
        list.add(
            withMemberIds(m.values().get(k), k < o.values().size() ? o.values().get(k) : null));
      return new Value.Many(list);
    }
    return v;
  }
}
