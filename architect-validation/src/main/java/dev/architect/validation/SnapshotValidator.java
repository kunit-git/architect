package dev.architect.validation;

import dev.architect.model.Diagnostic;
import dev.architect.model.generic.Diagram;
import dev.architect.model.generic.EdgeView;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.NodeView;
import dev.architect.profiles.*;
import dev.architect.profiles.model.*;
import dev.architect.profiles.views.ViewSpecs;
import java.util.*;

/**
 * Validates a format-2 {@link Snapshot} against its own profile environment
 * (docs/profile-definition.md): every item through the profile's {@link Validation} (conformance,
 * rules and capabilities, order groups, ownership cycles), the root, and every diagram and view
 * through the diagram types and presentations of the profile. Nothing here names a stereotype: a
 * file-defined profile gets the same checks as a bundled one.
 *
 * <p>Findings keep their category: value/type and structural ones block a transaction that
 * introduces them, semantic ones are reported only. Diagram and view findings are structural. They
 * are sorted deterministically.
 */
public final class SnapshotValidator {
  /** Codes of the diagram, view and root checks, in addition to {@link Conformance#CODES}. */
  public static final Set<String> CODES =
      Set.of(
          "MISSING_ROOT",
          "MULTIPLE_ROOTS",
          "UNKNOWN_DIAGRAM_TYPE",
          "DIAGRAM_OWNER_MISSING",
          "DIAGRAM_OWNER_NOT_ALLOWED",
          "DIAGRAM_SUBJECT_REQUIRED",
          "DIAGRAM_SUBJECT_FRAME",
          "VIEW_OUTSIDE_SUBJECT",
          "VIEW_ITEM_MISSING",
          "UNKNOWN_PRESENTATION",
          "PRESENTATION_MISMATCH",
          "PRESENTATION_NOT_ALLOWED",
          "INVALID_PARENT",
          "VIEW_CYCLE",
          "NESTING_NOT_ALLOWED",
          "NOT_A_CONNECTION",
          "EDGE_ENDPOINT_MISSING",
          "EDGE_ENDPOINT_MISMATCH",
          "EDGE_ROLE",
          "DUPLICATE_EDGE_END",
          "ATTACHMENT_CYCLE",
          "VIEW_INVALID",
          "VIEW_SCOPE_MISSING",
          "VIEW_TYPE_UNKNOWN",
          "VIEW_COLUMN_INVALID");

  private final ForeignModels foreign;

  /**
   * Validates with the constraint checks each snapshot's environment was compiled with; references
   * to other models are unresolved warnings.
   */
  public SnapshotValidator() {
    this(ForeignModels.NONE);
  }

  /**
   * {@code foreign} resolves references to other models of the project (docs/projects.md); with
   * {@link ForeignModels#NONE} they are unresolved warnings.
   */
  public SnapshotValidator(ForeignModels foreign) {
    this.foreign = java.util.Objects.requireNonNull(foreign);
  }

  public ForeignModels foreign() {
    return foreign;
  }

  /** This validator with {@code models} resolving foreign references. */
  public SnapshotValidator with(ForeignModels models) {
    return new SnapshotValidator(models);
  }

  /** The findings an edit may not add to: value/type and structural ones. */
  public List<Finding> structural(Snapshot snapshot) {
    return validate(snapshot, false);
  }

  /** Every finding, semantic ones included. */
  public List<Finding> all(Snapshot snapshot) {
    return validate(snapshot, true);
  }

  private List<Finding> validate(Snapshot snapshot, boolean semantic) {
    var env = snapshot.environment();
    var validation = new Validation(env);
    var lookup = ModelContext.of(snapshot, foreign);
    var out = new ArrayList<>(semantic ? validation.check(lookup) : validation.structural(lookup));
    var root = snapshot.item(snapshot.modelId());
    if (root.isEmpty() || !env.isA(root.get().stereotype(), env.rootStereotype()))
      out.add(
          structural(
              "MISSING_ROOT",
              "the model has no root " + env.rootStereotype() + " with its ID",
              snapshot.modelId()));
    for (var item : snapshot.items())
      if (item.ownerId() == null
          && !item.id().equals(snapshot.modelId())
          && env.isA(item.stereotype(), env.rootStereotype()))
        out.add(
            structural(
                "MULTIPLE_ROOTS",
                "only the manifest's " + env.rootStereotype() + " may be a root",
                item.id()));
    for (var d : sorted(snapshot.diagrams().values(), Diagram::id)) diagram(snapshot, d, out);
    // A table or matrix whose scope, types or columns no longer fit still shows what it can, so its
    // problems are semantic warnings and never block an edit such as deleting its scope.
    if (semantic)
      for (var d : sorted(snapshot.diagrams().values(), Diagram::id))
        env.diagramType(d.type())
            .filter(t -> !t.graphical())
            .ifPresent(
                t -> {
                  for (var problem : ViewSpecs.check(env, snapshot, d, t))
                    out.add(
                        new Finding(
                            Category.SEMANTIC,
                            Diagnostic.warning(problem.code(), "", problem.message(), d.id())));
                });
    for (var n : sorted(snapshot.nodes().values(), NodeView::id))
      node(snapshot, lookup, n, semantic, out);
    for (var e : sorted(snapshot.edges().values(), EdgeView::id))
      edge(snapshot, lookup, e, semantic, out);
    attachmentCycles(snapshot, out);
    out.sort(Finding.ORDER);
    return List.copyOf(out);
  }

  private static void diagram(Snapshot s, Diagram d, List<Finding> out) {
    var env = s.environment();
    var type = env.diagramType(d.type());
    if (type.isEmpty()) {
      out.add(value("UNKNOWN_DIAGRAM_TYPE", d.type() + " is not in the profile", d.id()));
      return;
    }
    var owner = s.stereotypeOf(d.ownerId());
    if (owner.isEmpty())
      out.add(structural("DIAGRAM_OWNER_MISSING", "no owner " + d.ownerId(), d.id()));
    else if (!env.isAnyOf(owner.get(), type.get().owners()))
      out.add(
          structural(
              "DIAGRAM_OWNER_NOT_ALLOWED",
              owner.get() + " cannot own a " + type.get().label() + " diagram",
              d.id()));
    var subject = type.get().subject();
    if (subject == null) return;
    if (owner.isPresent() && !env.isA(owner.get(), subject.stereotype()))
      out.add(
          structural(
              "DIAGRAM_SUBJECT_REQUIRED",
              type.get().label() + " must be owned by one " + subject.stereotype().name(),
              d.id()));
    var frames =
        s.nodes().values().stream()
            .filter(n -> n.diagramId().equals(d.id()) && n.itemId().equals(d.ownerId()))
            .toList();
    if (frames.size() != 1
        || frames.getFirst().parentId() != null
        || !frames.getFirst().presentation().equals(subject.presentation()))
      out.add(
          structural(
              "DIAGRAM_SUBJECT_FRAME",
              type.get().label() + " must show exactly one outer subject frame",
              d.id()));
  }

  /**
   * A node view may show an item of another model of the project, declared in the model's table of
   * foreign references; {@code lookup} resolves it (docs/projects.md). One the project no longer
   * has, or a model opened outside its project, is a semantic warning, never an error.
   */
  private static void node(
      Snapshot s, ItemLookup lookup, NodeView n, boolean semantic, List<Finding> out) {
    var item = lookup.item(n.itemId());
    if (item.isEmpty() && s.isForeign(n.itemId())) {
      if (semantic)
        out.add(
            new Finding(
                Category.SEMANTIC,
                Diagnostic.warning(
                    "UNRESOLVED_MODEL_REFERENCE",
                    "",
                    "the view shows "
                        + n.itemId()
                        + ", which is in another model that is not available or no longer has it",
                    n.id())));
      return;
    }
    if (item.isEmpty()) {
      out.add(structural("VIEW_ITEM_MISSING", "no item " + n.itemId(), n.id()));
      return;
    }
    boolean foreignReference =
        NodeView.FOREIGN_REFERENCE.equals(n.presentation())
            && s.isForeign(n.itemId())
            && Optional.ofNullable(s.diagrams().get(n.diagramId()))
                .flatMap(d -> s.environment().diagramType(d.type()))
                .filter(DiagramType::graphical)
                .isPresent();
    if (!foreignReference)
      presentation(s, n.diagramId(), n.id(), item.get(), n.presentation(), false, out);
    if (n.parentId() != null) {
      var parent = s.nodes().get(n.parentId());
      if (parent == null || !parent.diagramId().equals(n.diagramId()))
        out.add(
            structural(
                "INVALID_PARENT", "the parent view is not a node view of this diagram", n.id()));
      else {
        var seen = new HashSet<UUID>(List.of(n.id()));
        for (var p = parent;
            p != null;
            p = p.parentId() == null ? null : s.nodes().get(p.parentId()))
          if (!seen.add(p.id())) {
            out.add(structural("VIEW_CYCLE", "the view is nested in itself", n.id()));
            break;
          }
        nesting(s, lookup, n, parent, item.get(), out);
      }
    }
  }

  /** A view may be drawn inside another only as its diagram type's nesting rules allow. */
  private static void nesting(
      Snapshot s, ItemLookup lookup, NodeView n, NodeView parent, Item item, List<Finding> out) {
    var env = s.environment();
    var diagram = s.diagrams().get(n.diagramId());
    var type = diagram == null ? Optional.<DiagramType>empty() : env.diagramType(diagram.type());
    var parentItem = lookup.item(parent.itemId());
    if (type.isEmpty() || parentItem.isEmpty()) return;
    if (env.nesting(type.get(), parentItem.get().stereotype(), item.stereotype()).isEmpty())
      out.add(
          structural(
              "NESTING_NOT_ALLOWED",
              type.get().label()
                  + " diagrams do not draw "
                  + item.stereotype()
                  + " inside "
                  + parentItem.get().stereotype(),
              n.id()));
  }

  /** Checks a view's presentation; returns it when it is usable for the item. */
  private static Notation presentation(
      Snapshot s,
      UUID diagramId,
      UUID viewId,
      Item item,
      String presentation,
      boolean edge,
      List<Finding> out) {
    var env = s.environment();
    var notation = env.notation(presentation);
    if (notation.isEmpty()) {
      out.add(value("UNKNOWN_PRESENTATION", presentation + " is not in the profile", viewId));
      return null;
    }
    if ((notation.get() instanceof Notation.Edge) != edge
        || !env.isA(item.stereotype(), notation.get().stereotype())) {
      out.add(
          structural(
              "PRESENTATION_MISMATCH",
              presentation
                  + " cannot show "
                  + item.stereotype()
                  + " as a "
                  + (edge ? "line" : "shape"),
              viewId,
              item.id()));
      return null;
    }
    var diagram = s.diagrams().get(diagramId);
    var type = diagram == null ? Optional.<DiagramType>empty() : env.diagramType(diagram.type());
    if (type.isPresent() && type.get().subject() != null) {
      var subject = type.get().subject();
      var seen = new HashSet<UUID>();
      for (var at = item;
          at != null && seen.add(at.id());
          at = at.ownerId() == null ? null : s.item(at.ownerId()).orElse(null)) {
        if (env.isA(at.stereotype(), subject.stereotype())) {
          if (!at.id().equals(diagram.ownerId()))
            out.add(
                structural(
                    "VIEW_OUTSIDE_SUBJECT",
                    "This diagram shows only its owning "
                        + subject.stereotype().name()
                        + "; use a reference to show another",
                    viewId,
                    item.id()));
          break;
        }
      }
    }
    if (type.isPresent() && !type.get().presentations().contains(presentation))
      out.add(
          structural(
              "PRESENTATION_NOT_ALLOWED",
              type.get().label() + " diagrams do not show " + presentation,
              viewId,
              item.id()));
    return notation.get();
  }

  /**
   * An edge view may show a relationship of another model of the project, declared like a foreign
   * node (docs/projects.md); unresolved, it is a semantic warning.
   */
  private static void edge(
      Snapshot s, ItemLookup lookup, EdgeView e, boolean semantic, List<Finding> out) {
    var env = s.environment();
    var item = lookup.item(e.itemId());
    if (item.isEmpty() && s.isForeign(e.itemId())) {
      if (semantic)
        out.add(
            new Finding(
                Category.SEMANTIC,
                Diagnostic.warning(
                    "UNRESOLVED_MODEL_REFERENCE",
                    "",
                    "the line shows "
                        + e.itemId()
                        + ", which is in another model that is not available or no longer has it",
                    e.id())));
      return;
    }
    if (item.isEmpty()) {
      out.add(structural("VIEW_ITEM_MISSING", "no item " + e.itemId(), e.id()));
      return;
    }
    if (!env.isConnection(item.get().stereotype())) {
      out.add(
          structural(
              "NOT_A_CONNECTION", item.get().stereotype() + " has no connection roles", e.id()));
      return;
    }
    var notation = presentation(s, e.diagramId(), e.id(), item.get(), e.presentation(), true, out);
    if (notation instanceof Notation.Edge line && e.hub() == null && line.sourceRole() != null) {
      var roles = e.ends().stream().map(EdgeView.End::role).toList();
      if (!roles.equals(List.of(line.sourceRole(), line.targetRole())))
        out.add(
            structural(
                "EDGE_ROLE",
                e.presentation()
                    + " runs from "
                    + line.sourceRole()
                    + " to "
                    + line.targetRole()
                    + ", not "
                    + roles,
                e.id()));
    }
    var resolved = Connections.ends(env, item.get());
    var used = new HashSet<List<Object>>();
    for (var end : e.ends()) {
      var key = Arrays.<Object>asList(end.role(), end.memberId());
      if (!used.add(key)) {
        out.add(structural("DUPLICATE_EDGE_END", "the end " + key + " is drawn twice", e.id()));
        continue;
      }
      var target =
          resolved.stream()
              .filter(
                  r -> r.role().equals(end.role()) && Objects.equals(r.memberId(), end.memberId()))
              .findFirst();
      if (target.isEmpty()) {
        out.add(
            structural(
                "EDGE_ROLE",
                "the connection has no end "
                    + end.role()
                    + (end.memberId() == null ? "" : " " + end.memberId()),
                e.id()));
        continue;
      }
      var shown = shownItem(s, e.diagramId(), end.viewId());
      if (shown == null)
        out.add(
            structural(
                "EDGE_ENDPOINT_MISSING",
                "the end " + end.role() + " is attached to no view of this diagram",
                e.id()));
      else if (!shown.equals(target.get().target()))
        out.add(
            structural(
                "EDGE_ENDPOINT_MISMATCH",
                "the end " + end.role() + " is attached to a view of another item",
                e.id(),
                target.get().target()));
    }
  }

  /** The item shown by a node or edge view of the diagram, or null. */
  private static UUID shownItem(Snapshot s, UUID diagramId, UUID viewId) {
    var n = s.nodes().get(viewId);
    if (n != null) return n.diagramId().equals(diagramId) ? n.itemId() : null;
    var e = s.edges().get(viewId);
    if (e != null) return e.diagramId().equals(diagramId) ? e.itemId() : null;
    return null;
  }

  /** An edge attached to an edge that is, through any chain, attached to the first. */
  private static void attachmentCycles(Snapshot s, List<Finding> out) {
    for (var e : sorted(s.edges().values(), EdgeView::id)) {
      var seen = new HashSet<UUID>();
      var stack = new ArrayDeque<UUID>(e.endViews());
      while (!stack.isEmpty()) {
        var v = stack.pop();
        if (v.equals(e.id())) {
          out.add(structural("ATTACHMENT_CYCLE", "the edge is attached to itself", e.id()));
          break;
        }
        var next = s.edges().get(v);
        if (next != null && seen.add(v)) stack.addAll(next.endViews());
      }
    }
  }

  private static <T> List<T> sorted(Collection<T> values, java.util.function.Function<T, UUID> id) {
    return values.stream().sorted(Comparator.comparing(id)).toList();
  }

  private static Finding structural(String code, String message, UUID... ids) {
    return new Finding(Category.STRUCTURAL, Diagnostic.error(code, "", message, ids));
  }

  private static Finding value(String code, String message, UUID... ids) {
    return new Finding(Category.VALUE, Diagnostic.error(code, "", message, ids));
  }
}
