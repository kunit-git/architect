package dev.architect.commands.generic;

import dev.architect.profiles.model.*;
import java.util.*;

/**
 * Record-level three-way reconciliation of in-memory edits with content changed on disk, the
 * profile binding included: a record or binding changed on one side only takes that side, the same
 * change on both is kept, anything else is a conflict and gives no result. A view whose diagram is
 * gone on the other side is a conflict too. When the binding changed, the merged records are
 * interpreted under the resulting binding and validated by the caller.
 */
final class ThreeWay {
  record Outcome(Snapshot merged, SortedSet<UUID> conflicts) {
    boolean clean() {
      return conflicts.isEmpty();
    }
  }

  private ThreeWay() {}

  static Outcome merge(Snapshot base, Snapshot ours, Snapshot theirs) {
    var conflicts = new TreeSet<UUID>();
    Binding binding;
    if (ours.binding().equals(theirs.binding()) || theirs.binding().equals(base.binding()))
      binding = ours.binding();
    else if (ours.binding().equals(base.binding())) binding = theirs.binding();
    else {
      conflicts.add(theirs.modelId());
      binding = theirs.binding();
    }
    var b = Snapshot.builder(binding);
    merge(base.itemMap(), ours.itemMap(), theirs.itemMap(), conflicts).forEach(b::put);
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
