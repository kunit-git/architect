package dev.architect.git;

import dev.architect.model.json.JsonValue;
import dev.architect.model.json.JsonValue.*;
import java.util.*;

/**
 * Three-way merge of format-2 record JSON, independent of the profile (docs/architecture.md):
 * objects merge key by key at every depth, so disjoint property and field changes combine; lists
 * whose members all carry a member ID ({@code $id}) merge member by member, matched by ID rather
 * than position, with independent additions and removals kept and order taken from the side that
 * reordered; any other value is atomic. Competing changes to one value, a change against a removal
 * and competing reorderings are conflicts at their path. Nothing is chosen silently.
 */
final class JsonMerge {
  static final String MEMBER_ID = "$id";

  /**
   * A conflicting value: its path inside the record, the same path as segments, and the three sides
   * (null: absent). An {@code order} clash is about the order of the member list at that path.
   */
  record Clash(
      String path,
      List<Segment> at,
      boolean order,
      JsonValue base,
      JsonValue ours,
      JsonValue theirs) {
    Clash {
      at = List.copyOf(at);
    }
  }

  /** One step of a path: an object key, or (when {@code member} is set) a list member by ID. */
  record Segment(String key, String member) {
    static Segment key(String key) {
      return new Segment(key, null);
    }

    static Segment member(String id) {
      return new Segment(null, id);
    }
  }

  private JsonMerge() {}

  /** The merged value (null: absent) and the clashes, appended to {@code out}. */
  static JsonValue merge(
      JsonValue base, JsonValue ours, JsonValue theirs, String path, List<Clash> out) {
    return merge(base, ours, theirs, path, List.of(), out);
  }

  private static JsonValue merge(
      JsonValue base,
      JsonValue ours,
      JsonValue theirs,
      String path,
      List<Segment> at,
      List<Clash> out) {
    if (Objects.equals(ours, theirs) || Objects.equals(theirs, base)) return ours;
    if (Objects.equals(ours, base)) return theirs;
    if (ours instanceof JsonObject o
        && theirs instanceof JsonObject t
        && (base == null || base instanceof JsonObject))
      return objects((JsonObject) base, o, t, path, at, out);
    if (ours instanceof JsonArray o
        && theirs instanceof JsonArray t
        && identified(o)
        && identified(t)
        && (base == null || (base instanceof JsonArray b && identified(b))))
      return members((JsonArray) base, o, t, path, at, out);
    out.add(new Clash(path, at, false, base, ours, theirs));
    return ours;
  }

  private static JsonObject objects(
      JsonObject base,
      JsonObject ours,
      JsonObject theirs,
      String path,
      List<Segment> at,
      List<Clash> out) {
    var keys = new LinkedHashSet<String>(ours.members().keySet());
    keys.addAll(theirs.members().keySet());
    if (base != null) keys.addAll(base.members().keySet());
    var merged = new LinkedHashMap<String, JsonValue>();
    for (var key : keys) {
      var v =
          merge(
              base == null ? null : base.members().get(key),
              ours.members().get(key),
              theirs.members().get(key),
              path.isEmpty() ? key : path + "." + key,
              append(at, Segment.key(key)),
              out);
      if (v != null) merged.put(key, v);
    }
    return new JsonObject(merged);
  }

  /** True for a list of objects that all carry a member ID (an empty list qualifies). */
  static boolean identified(JsonArray array) {
    for (var e : array.elements())
      if (!(e instanceof JsonObject o) || !(o.members().get(MEMBER_ID) instanceof JsonString))
        return false;
    return true;
  }

  private static JsonArray members(
      JsonArray base,
      JsonArray ours,
      JsonArray theirs,
      String path,
      List<Segment> at,
      List<Clash> out) {
    var b = byId(base);
    var o = byId(ours);
    var t = byId(theirs);
    var merged = new LinkedHashMap<String, JsonValue>();
    var all = new LinkedHashSet<String>(o.keySet());
    all.addAll(t.keySet());
    all.addAll(b.keySet());
    for (var id : all) {
      var v =
          merge(
              b.get(id),
              o.get(id),
              t.get(id),
              path + "[" + MEMBER_ID + "=" + id + "]",
              append(at, Segment.member(id)),
              out);
      if (v != null) merged.put(id, v);
    }
    var baseOrder = new ArrayList<>(b.keySet());
    var oursOrder = new ArrayList<>(o.keySet());
    var theirsOrder = new ArrayList<>(t.keySet());
    boolean oursMoved = reordered(baseOrder, oursOrder);
    boolean theirsMoved = reordered(baseOrder, theirsOrder);
    if (oursMoved
        && theirsMoved
        && !common(oursOrder, theirsOrder).equals(common(theirsOrder, oursOrder)))
      out.add(new Clash(path, at, true, base, ours, theirs));
    var leading = theirsMoved && !oursMoved ? theirsOrder : oursOrder;
    var other = leading == oursOrder ? theirsOrder : oursOrder;
    var sequence = new ArrayList<String>();
    for (var id : leading) if (merged.containsKey(id)) sequence.add(id);
    for (int i = 0; i < other.size(); i++) {
      var id = other.get(i);
      if (!merged.containsKey(id) || sequence.contains(id)) continue;
      int position = 0;
      for (int j = i - 1; j >= 0; j--) {
        int k = sequence.indexOf(other.get(j));
        if (k >= 0) {
          position = k + 1;
          break;
        }
      }
      sequence.add(position, id);
    }
    for (var id : merged.keySet()) if (!sequence.contains(id)) sequence.add(id);
    return new JsonArray(sequence.stream().map(merged::get).toList());
  }

  private static List<Segment> append(List<Segment> at, Segment next) {
    var out = new ArrayList<Segment>(at.size() + 1);
    out.addAll(at);
    out.add(next);
    return out;
  }

  /**
   * {@code root} with the value at {@code at} replaced by {@code change} applied to it; the change
   * receives null for an absent value and returns null to remove it. Objects and member lists on
   * the way must exist; a new member is appended.
   */
  static JsonValue replace(
      JsonValue root, List<Segment> at, java.util.function.UnaryOperator<JsonValue> change) {
    if (at.isEmpty()) return change.apply(root);
    var step = at.getFirst();
    var rest = at.subList(1, at.size());
    if (step.member() == null) {
      if (!(root instanceof JsonObject o))
        throw new IllegalArgumentException("No object at " + step.key());
      var members = new LinkedHashMap<>(o.members());
      var v = replace(members.get(step.key()), rest, change);
      if (v == null) members.remove(step.key());
      else members.put(step.key(), v);
      return new JsonObject(members);
    }
    if (!(root instanceof JsonArray a))
      throw new IllegalArgumentException("No member list for " + step.member());
    var members = new ArrayList<JsonValue>();
    boolean found = false;
    for (var e : a.elements()) {
      if (new JsonString(step.member()).equals(((JsonObject) e).members().get(MEMBER_ID))) {
        found = true;
        var v = replace(e, rest, change);
        if (v != null) members.add(v);
      } else members.add(e);
    }
    if (!found) {
      var v = replace(null, rest, change);
      if (v != null) members.add(v);
    }
    return new JsonArray(members);
  }

  /**
   * {@code merged}'s members in the order of {@code side}: members {@code side} has first, in its
   * order, then the others in their merged order.
   */
  static JsonArray reorder(JsonArray merged, JsonArray side) {
    var byId = byId(merged);
    var out = new ArrayList<JsonValue>();
    if (side != null)
      for (var id : byId(side).keySet()) {
        var v = byId.remove(id);
        if (v != null) out.add(v);
      }
    out.addAll(byId.values());
    return new JsonArray(out);
  }

  private static LinkedHashMap<String, JsonValue> byId(JsonArray array) {
    var out = new LinkedHashMap<String, JsonValue>();
    if (array == null) return out;
    for (var e : array.elements())
      out.put(((JsonString) ((JsonObject) e).members().get(MEMBER_ID)).value(), e);
    return out;
  }

  /** True if the members {@code side} shares with {@code base} are in another relative order. */
  private static boolean reordered(List<String> base, List<String> side) {
    return !common(base, side).equals(common(side, base));
  }

  /** The members of {@code a} that are also in {@code b}, in {@code a}'s order. */
  private static List<String> common(List<String> a, List<String> b) {
    var set = new HashSet<>(b);
    return a.stream().filter(set::contains).toList();
  }
}
