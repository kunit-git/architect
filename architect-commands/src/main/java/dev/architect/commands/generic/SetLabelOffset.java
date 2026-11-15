package dev.architect.commands.generic;

import dev.architect.model.Point;
import dev.architect.model.generic.EdgeView;
import dev.architect.model.generic.NodeView;
import java.util.*;

/**
 * Moves one label of a view by hand (UB-S13), {@code offset} its offset from where it is drawn by
 * default; null puts it back there. On an edge view {@code key} is {@link EdgeView#LABEL} or an end
 * label ({@link EdgeView#endLabel}); on a node view it is {@link NodeView#OUTSIDE}, the text drawn
 * outside the shape.
 */
public record SetLabelOffset(UUID view, String key, Point offset) implements Edit {
  public SetLabelOffset {
    Objects.requireNonNull(view);
    Objects.requireNonNull(key);
  }

  @Override
  public void execute(EditScope scope) {
    var n = scope.snapshot().nodes().get(view);
    if (n != null) {
      if (!NodeView.OUTSIDE.equals(key))
        throw Reject.of(Reject.INVALID_VALUE, "No label " + key + " on this node view", view);
      var next = n.withLabel(key, offset);
      if (!next.equals(n)) scope.put(next);
      return;
    }
    var e = scope.snapshot().edges().get(view);
    if (e == null) throw Reject.of(Reject.NOT_FOUND, "No view " + view, view);
    if (!EdgeView.labelKey(key, e.ends().size()))
      throw Reject.of(Reject.INVALID_VALUE, "No label " + key + " on this edge view", view);
    var next = e.withLabel(key, offset);
    if (!next.equals(e)) scope.put(next);
  }

  @Override
  public String label() {
    return "Move label";
  }
}
