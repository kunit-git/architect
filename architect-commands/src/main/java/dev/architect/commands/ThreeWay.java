package dev.architect.commands;

import dev.architect.model.*;
import java.util.*;

/**
 * Record-level three-way reconciliation of in-memory edits with content changed on disk. For each
 * record: if only one side changed it relative to the base, that side wins; if both made the same
 * change, it is kept; otherwise the record is a conflict. A view whose diagram is gone on the other
 * side is also a conflict. Nothing is chosen silently: any conflict means no merged result.
 */
final class ThreeWay {
  record Outcome(ModelSnapshot merged, SortedSet<UUID> conflicts) {
    boolean clean() {
      return conflicts.isEmpty();
    }
  }

  private ThreeWay() {}

  /**
   * @param base the content both sides started from (last loaded or saved)
   * @param ours the in-memory content
   * @param theirs the content now on disk
   */
  static Outcome merge(ModelSnapshot base, ModelSnapshot ours, ModelSnapshot theirs) {
    var conflicts = new TreeSet<UUID>();
    if (!ours.manifest().equals(theirs.manifest()) && !ours.manifest().equals(base.manifest()))
      conflicts.add(theirs.modelId());
    var b = ModelSnapshot.builder(theirs.manifest());
    merge(base.elements(), ours.elements(), theirs.elements(), conflicts).forEach(b::put);
    var diagrams = merge(base.diagrams(), ours.diagrams(), theirs.diagrams(), conflicts);
    diagrams.forEach(b::put);
    var present = new HashSet<UUID>();
    diagrams.forEach(d -> present.add(d.id()));
    for (var n : merge(base.nodes(), ours.nodes(), theirs.nodes(), conflicts))
      if (present.contains(n.diagramId())) b.put(n);
      else conflicts.add(n.id());
    for (var e : merge(base.edges(), ours.edges(), theirs.edges(), conflicts))
      if (present.contains(e.diagramId())) b.put(e);
      else conflicts.add(e.id());
    return new Outcome(conflicts.isEmpty() ? b.build() : null, conflicts);
  }

  private static <T> List<T> merge(
      Map<UUID, T> base, Map<UUID, T> ours, Map<UUID, T> theirs, Set<UUID> conflicts) {
    var ids = new TreeSet<UUID>(ours.keySet());
    ids.addAll(theirs.keySet());
    ids.addAll(base.keySet());
    var out = new ArrayList<T>();
    for (var id : ids) {
      T o = ours.get(id), t = theirs.get(id), b = base.get(id);
      T result;
      if (Objects.equals(o, t) || Objects.equals(t, b)) result = o;
      else if (Objects.equals(o, b)) result = t;
      else {
        conflicts.add(id);
        continue;
      }
      if (result != null) out.add(result);
    }
    return out;
  }
}
