package dev.architect.git;

import dev.architect.model.json.JsonValue;
import dev.architect.model.json.JsonValue.*;
import java.util.*;

/**
 * Three-way merge of format-2 record JSON, independent of the profile (PLAN_PROFILE.md §7): objects
 * merge key by key at every depth, so disjoint property and field changes combine; lists whose
 * members all carry a member ID ({@code $id}) merge member by member, matched by ID rather than
 * position, with independent additions and removals kept and order taken from the side that
 * reordered; any other value is atomic. Competing changes to one value, a change against a removal
 * and competing reorderings are conflicts at their path. Nothing is chosen silently.
 */
final class JsonMerge {
  static final String MEMBER_ID = "$id";

  /** A conflicting value: its path inside the record and the three sides (null: absent). */
  record Clash(String path, boolean order, JsonValue base, JsonValue ours, JsonValue theirs) {}

  private JsonMerge() {}

  /** The merged value (null: absent) and the clashes, appended to {@code out}. */
  static JsonValue merge(
      JsonValue base, JsonValue ours, JsonValue theirs, String path, List<Clash> out) {
    if (Objects.equals(ours, theirs) || Objects.equals(theirs, base)) return ours;
    if (Objects.equals(ours, base)) return theirs;
    if (ours instanceof JsonObject o
        && theirs instanceof JsonObject t
        && (base == null || base instanceof JsonObject))
      return objects((JsonObject) base, o, t, path, out);
    if (ours instanceof JsonArray o
        && theirs instanceof JsonArray t
        && identified(o)
        && identified(t)
        && (base == null || (base instanceof JsonArray b && identified(b))))
      return members((JsonArray) base, o, t, path, out);
    out.add(new Clash(path, false, base, ours, theirs));
    return ours;
  }

  private static JsonObject objects(
      JsonObject base, JsonObject ours, JsonObject theirs, String path, List<Clash> out) {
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
      JsonArray base, JsonArray ours, JsonArray theirs, String path, List<Clash> out) {
    var b = byId(base);
    var o = byId(ours);
    var t = byId(theirs);
    var merged = new LinkedHashMap<String, JsonValue>();
    var all = new LinkedHashSet<String>(o.keySet());
    all.addAll(t.keySet());
    all.addAll(b.keySet());
    for (var id : all) {
      var v = merge(b.get(id), o.get(id), t.get(id), path + "[" + MEMBER_ID + "=" + id + "]", out);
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
      out.add(new Clash(path, true, base, ours, theirs));
    var leading = theirsMoved && !oursMoved ? theirsOrder : oursOrder;
    var other = leading == oursOrder ? theirsOrder : oursOrder;
    var sequence = new ArrayList<String>();
    for (var id : leading) if (merged.containsKey(id)) sequence.add(id);
    for (int i = 0; i < other.size(); i++) {
      var id = other.get(i);
      if (!merged.containsKey(id) || sequence.contains(id)) continue;
      int at = 0;
      for (int j = i - 1; j >= 0; j--) {
        int k = sequence.indexOf(other.get(j));
        if (k >= 0) {
          at = k + 1;
          break;
        }
      }
      sequence.add(at, id);
    }
    for (var id : merged.keySet()) if (!sequence.contains(id)) sequence.add(id);
    return new JsonArray(sequence.stream().map(merged::get).toList());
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
