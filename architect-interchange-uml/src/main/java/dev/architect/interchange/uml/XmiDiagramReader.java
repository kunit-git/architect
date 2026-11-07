package dev.architect.interchange.uml;

import dev.architect.interchange.uml.XmiDocument.X;
import dev.architect.model.Bounds;
import dev.architect.model.Extensions;
import dev.architect.model.Point;
import dev.architect.model.Style;
import dev.architect.model.generic.Diagram;
import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.EdgeView;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.NodeView;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.StrictJson;
import dev.architect.profile.uml.UmlProfile;
import dev.architect.profiles.Connections;
import dev.architect.profiles.DiagramType;
import dev.architect.profiles.Notation;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.model.Snapshot;
import dev.architect.storage.GenericCodec;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Predicate;

/**
 * Plans the diagrams of an XMI file's UMLDI content (UML 2.5.1 Annex B): each {@code UMLDiagram},
 * packaged in a package or at the top level, becomes a diagram of the matching type ({@link UmlDi})
 * owned by its context, its shapes node views and its edges edge views of the items the import
 * stages or the model holds.
 *
 * <p>A diagram element written by Architect carries its record ({@link PortableViews}), which is
 * restored exactly on the imported items. Any other file is read from the interchange itself:
 * absolute {@code bounds} become bounds relative to the shape a shape is nested in (when the
 * diagram type lets the one be drawn in the other), {@code waypoint}s between the first and last
 * become bend points, a diamond {@code UMLAssociationOrConnectorOrLinkShape} and its edges become
 * one n-ary line, and the default presentation of each element's kind on the diagram type is used.
 * Label positions, styles and notation options Architect does not draw are reported. A view the
 * model holds unchanged is not planned again.
 */
final class XmiDiagramReader {
  /** What the diagram reader needs from the item reader. */
  interface Context {
    /** The item imported or found for an XMI ID or href, or null. */
    UUID item(XmiDocument.Ref ref);

    /** The staged record or the model's item. */
    Item record(UUID id);

    /** A new ID nothing in the model or the import uses. */
    UUID newId();

    void loss(String code, X x, String message);
  }

  private static final Set<String> SHAPES =
      Set.of(
          "UMLShape",
          "UMLClassifierShape",
          "UMLStateShape",
          "UMLCompartmentableShape",
          "UMLAssociationOrConnectorOrLinkShape");

  private final Snapshot model;
  private final ProfileEnvironment env;
  private final XmiDocument doc;
  private final String source;
  private final Context context;
  private final UUID target;

  final List<Diagram> diagrams = new ArrayList<>();
  final List<NodeView> nodes = new ArrayList<>();
  final List<EdgeView> edges = new ArrayList<>();

  /** The DI element each view was read from, for reports. */
  final Map<UUID, X> elementOf = new HashMap<>();

  private final Map<String, UUID> viewOfElement = new HashMap<>();
  private final Map<UUID, X> elementOfView = new HashMap<>();
  private final Map<UUID, Item> items = new HashMap<>();
  private final Map<ScopedId, UUID> existing = new HashMap<>();
  private final Set<UUID> claimed = new HashSet<>();
  private final Set<UUID> nativeMatches = new HashSet<>();

  private record ScopedId(String source, String id) {}

  XmiDiagramReader(Snapshot model, XmiDocument doc, String source, UUID target, Context context) {
    this.model = model;
    this.env = model.environment();
    this.doc = doc;
    this.source = source;
    this.target = target;
    this.context = context;
    for (var d : model.diagrams().values()) remember(d.id(), d.extensions());
    for (var n : model.nodes().values()) remember(n.id(), n.extensions());
    for (var e : model.edges().values()) remember(e.id(), e.extensions());
  }

  private void remember(UUID id, Extensions extensions) {
    ExternalIds.fromJson(extensions.values().get(ExternalIds.KEY))
        .filter(i -> i.id() != null)
        .ifPresent(i -> existing.putIfAbsent(new ScopedId(i.source(), i.id()), id));
  }

  /** The UMLDI class of an element, from its {@code xmi:type} or its own namespace; or null. */
  static String umldi(X x) {
    var type = XmiDocument.xmiAttr(x.dom, "type");
    if (type != null && type.indexOf(':') > 0) {
      var ns = x.dom.lookupNamespaceURI(type.substring(0, type.indexOf(':')));
      if (ns != null && ns.endsWith("/UMLDI")) return type.substring(type.indexOf(':') + 1);
      return null;
    }
    var ns = x.dom.getNamespaceURI();
    return ns != null && ns.endsWith("/UMLDI") ? x.dom.getLocalName() : null;
  }

  /** The UMLDI diagrams of the file, outermost only, every element in them accounted for. */
  static List<X> diagrams(XmiDocument doc) {
    var out = new ArrayList<X>();
    for (var x : doc.all) {
      var type = umldi(x);
      if (type == null || !type.endsWith("Diagram") || inside(x)) continue;
      out.add(x);
      account(x);
    }
    return out;
  }

  private static boolean inside(X x) {
    for (var p = x.parent; p != null; p = p.parent) {
      var t = umldi(p);
      if (t != null && t.endsWith("Diagram")) return true;
      if (Xmi.isXmi(p.dom.getNamespaceURI()) && p.role.equals("Extension")) return true;
    }
    return false;
  }

  private static void account(X x) {
    x.accounted = true;
    for (var c : x.children) account(c);
  }

  // ---------------------------------------------------------------- diagrams

  void read(X d) {
    var umldi = umldi(d);
    var json = extension(d, XmiDiagramWriter.DIAGRAM_KEY);
    var kind = d.dom.getAttribute("kind");
    var recordedType = json == null ? null : PortableViews.reference(json, "type");
    String typeName = null;
    if (recordedType != null)
      try {
        var t = DiagramTypeId.parse(recordedType);
        if (t.namespace().equals(UmlProfile.ID.value())) typeName = t.name();
      } catch (IllegalArgumentException e) {
        typeName = null;
      }
    if (typeName == null) {
      typeName = UmlDi.typeOf(umldi, kind).orElse(null);
      if (kind.equals("overview") || kind.equals("table"))
        context.loss(
            "DIAGRAM_KIND_CHANGED",
            d,
            "An interaction "
                + kind
                + " diagram is read as a sequence diagram"
                + (kind.equals("table") ? "; its table labels are not drawn" : ""));
    }
    var type =
        typeName == null
            ? null
            : env.diagramType(new DiagramTypeId(UmlProfile.ID.value(), typeName)).orElse(null);
    if (type == null) {
      context.loss("DIAGRAM_NOT_IMPORTED", d, umldi + " has no diagram type in Architect");
      return;
    }
    var owner = owner(d, json == null ? null : PortableViews.reference(json, "owner"), type);
    if (owner == null) {
      context.loss(
          "DIAGRAM_NOT_IMPORTED",
          d,
          "Diagram '"
              + d.dom.getAttribute("name")
              + "' has no owner a "
              + type.label()
              + " may have");
      return;
    }
    var id = viewId(d);
    Diagram recorded = null;
    if (json != null)
      try {
        recorded =
            GenericCodec.decodeDiagram(
                PortableViews.restore(json, id, null, viewOfElement::get, owner));
      } catch (Exception e) {
        recorded = null;
      }
    var extensions = identity(recorded == null ? Extensions.NONE : recorded.extensions(), d);
    if (recorded == null && !d.dom.getAttribute("documentation").isEmpty()) {
      var values = new TreeMap<>(extensions.values());
      values.put(
          Diagram.DOCUMENTATION, new JsonValue.JsonString(d.dom.getAttribute("documentation")));
      extensions = Extensions.of(values);
    }
    var name =
        recorded != null
            ? recorded.name()
            : d.dom.hasAttribute("name") ? d.dom.getAttribute("name") : type.label();
    add(diagrams, model.diagrams().get(id), new Diagram(id, owner, type.id(), name, extensions));
    elementOf.put(id, d);
    notationOptions(d, umldi);
    var labels = new int[1];
    var styles = new int[1];
    var edgeElements = new ArrayList<X>();
    var hubElements = new ArrayList<X>();
    shapes(d, id, type, null, null, edgeElements, hubElements, labels, styles);
    // Every line has its ID before any is read, as lines may end on lines.
    for (var h : hubElements) viewId(h);
    for (var e : edgeElements) viewId(e);
    for (var h : hubElements) hub(h, id, type, edgeElements);
    for (var e : List.copyOf(edgeElements)) edge(e, id, type);
    if (labels[0] > 0 && json == null)
      context.loss(
          "LABEL_POSITIONS_NOT_IMPORTED",
          d,
          labels[0]
              + " label position(s) of '"
              + name
              + "' were not imported; Architect places labels");
    if (styles[0] > 0)
      context.loss(
          "STYLE_NOT_IMPORTED",
          d,
          styles[0]
              + " UMLDI style(s) of '"
              + name
              + "' were not imported; Architect draws its own fonts");
  }

  /** The diagram's owner: recorded, else UMLDI's context, else the package holding it. */
  private UUID owner(X d, String recorded, DiagramType type) {
    UUID owner = null;
    if (recorded != null) owner = context.item(new XmiDocument.Ref(recorded, null));
    if (owner == null) {
      var refs = d.refs("modelElement");
      if (!refs.isEmpty()) owner = context.item(refs.getFirst());
    }
    if (owner == null && d.parent != null && d.parent.id != null)
      owner = context.item(new XmiDocument.Ref(d.parent.id, null));
    if (owner == null) owner = target;
    // An owner the type does not allow gives way to the nearest one that is allowed.
    var seen = new HashSet<UUID>();
    for (var at = owner; at != null && seen.add(at); ) {
      var item = context.record(at);
      if (item == null) break;
      if (env.isAnyOf(item.stereotype(), type.owners())) return at;
      at = item.ownerId();
    }
    return null;
  }

  /** UMLDI notation options that differ from what Architect draws are reported. */
  private void notationOptions(X d, String umldi) {
    var fixed =
        new TreeMap<>(
            Map.of(
                "isIso", "true",
                "isAssociationDotShown", "false",
                "navigabilityNotation", "oneWay",
                "nonNavigabilityNotation", "never",
                "isInheritedLighter", "false",
                "isCollapseStateIcon", "true",
                "isTransitionOriented", "false",
                "isInheritedDashed", "false",
                "isActivityFrame", "false"));
    for (var e : fixed.entrySet()) {
      var value = d.attr(e.getKey());
      if (value != null && !value.equals(e.getValue()))
        context.loss(
            "NOTATION_OPTION_NOT_IMPORTED",
            d,
            e.getKey()
                + "=\""
                + value
                + "\" is not how Architect draws "
                + umldi
                + "s; it is ignored");
    }
  }

  // ---------------------------------------------------------------- shapes

  private void shapes(
      X parent,
      UUID diagram,
      DiagramType type,
      NodeView parentView,
      Bounds parentAbsolute,
      List<X> edgeElements,
      List<X> hubElements,
      int[] labels,
      int[] styles) {
    for (var c : parent.children) {
      if (!c.isUnqualified()) continue;
      if (c.role.equals("localStyle") || c.role.equals("sharedStyle")) {
        styles[0]++;
        continue;
      }
      var t = umldi(c);
      if (t == null) continue;
      if (t.equals("UMLEdge")) {
        edgeElements.add(c);
        for (var l : c.children) if (l.role.equals("ownedElement")) labels[0]++;
        continue;
      }
      if (t.endsWith("Label") || t.equals("UMLCompartment")) continue;
      if (!SHAPES.contains(t)) {
        context.loss("DIAGRAM_ELEMENT_NOT_IMPORTED", c, t + " is not drawn by Architect");
        continue;
      }
      var json = extension(c, XmiDiagramWriter.VIEW_KEY);
      if (t.equals("UMLAssociationOrConnectorOrLinkShape")
          || json instanceof JsonValue.JsonObject o && o.members().containsKey("ends")) {
        hubElements.add(c);
        continue;
      }
      var view = node(c, json, diagram, type, parentView, parentAbsolute);
      var absolute = view == null ? parentAbsolute : absolute(c, view, parentAbsolute);
      shapes(
          c,
          diagram,
          type,
          view == null ? parentView : view,
          absolute,
          edgeElements,
          hubElements,
          labels,
          styles);
    }
  }

  private NodeView node(
      X c, JsonValue json, UUID diagram, DiagramType type, NodeView parent, Bounds parentAbsolute) {
    var refs = c.refs("modelElement");
    var item = refs.isEmpty() ? null : context.item(refs.getFirst());
    if (item == null) {
      context.loss(
          "VIEW_NOT_IMPORTED",
          c,
          refs.isEmpty()
              ? "The shape shows no model element"
              : "The shape shows an element that was not imported");
      return null;
    }
    var record = context.record(item);
    var id = viewId(c);
    NodeView recorded = null;
    if (json != null)
      try {
        recorded =
            GenericCodec.decodeNode(
                PortableViews.restore(json, id, item, viewOfElement::get, null), diagram);
      } catch (Exception e) {
        recorded = null;
      }
    var presentation =
        recorded != null && allowed(type, recorded.presentation())
            ? recorded.presentation()
            : presentation(type, record, Notation.Node.class);
    if (presentation == null) {
      context.loss(
          "VIEW_NOT_IMPORTED",
          c,
          "A " + record.stereotype().name() + " is not drawn on a " + type.label());
      return null;
    }
    UUID parentId = null;
    Bounds bounds;
    if (recorded != null) {
      parentId = recorded.parentId();
      bounds = recorded.bounds();
      // A parent that was not imported: the shape keeps its place at the top level.
      if (parentId == null
          && PortableViews.reference(json, "parent") != null
          && parentAbsolute != null) bounds = shift(bounds, parentAbsolute);
    } else {
      var absolute = bounds(c);
      if (absolute == null) absolute = Bounds.of(0, 0, 100, 60);
      if (parent != null && nests(type, items.get(parent.id()), record)) {
        parentId = parent.id();
        bounds = relative(absolute, parentAbsolute);
      } else bounds = absolute;
    }
    var style = recorded == null ? Style.DEFAULT : recorded.style();
    var view =
        new NodeView(
            id,
            diagram,
            item,
            presentation,
            parentId,
            bounds,
            style,
            identity(recorded == null ? Extensions.NONE : recorded.extensions(), c));
    add(nodes, model.nodes().get(id), view);
    elementOf.put(id, c);
    items.put(id, record);
    return view;
  }

  /** The absolute bounds of a node view read from {@code c}, for its nested shapes. */
  private Bounds absolute(X c, NodeView view, Bounds parentAbsolute) {
    var b = bounds(c);
    if (b != null) return b;
    return view.parentId() == null || parentAbsolute == null
        ? view.bounds()
        : shift(view.bounds(), parentAbsolute);
  }

  private boolean nests(DiagramType type, Item parent, Item child) {
    if (parent == null || child == null) return false;
    for (var n : type.nesting())
      if (env.isA(parent.stereotype(), n.parent()) && env.isA(child.stereotype(), n.child()))
        return true;
    return false;
  }

  // ---------------------------------------------------------------- lines

  private void edge(X e, UUID diagram, DiagramType type) {
    var refs = e.refs("modelElement");
    var source = e.refs("source");
    var target = e.refs("target");
    var json = extension(e, XmiDiagramWriter.VIEW_KEY);
    var item = refs.isEmpty() ? null : context.item(refs.getFirst());
    if (item == null) {
      context.loss(
          "VIEW_NOT_IMPORTED",
          e,
          refs.isEmpty()
              ? "The line shows no model element"
              : "The line shows an element that was not imported");
      return;
    }
    var record = context.record(item);
    if (!env.isConnection(record.stereotype())) {
      context.loss(
          "VIEW_NOT_IMPORTED", e, "A " + record.stereotype().name() + " is not drawn as a line");
      return;
    }
    var id = viewId(e);
    EdgeView recorded = null;
    if (json != null)
      try {
        recorded =
            GenericCodec.decodeEdge(
                PortableViews.restore(json, id, item, viewOfElement::get, null), diagram);
      } catch (Exception ex) {
        recorded = null;
      }
    var presentation =
        recorded != null && allowed(type, recorded.presentation())
            ? recorded.presentation()
            : presentation(type, record, Notation.Edge.class);
    if (presentation == null) {
      context.loss(
          "VIEW_NOT_IMPORTED",
          e,
          "A " + record.stereotype().name() + " is not drawn on a " + type.label());
      return;
    }
    var resolved = Connections.ends(env, record);
    var ends = new ArrayList<EdgeView.End>();
    var used = new HashSet<Integer>();
    if (recorded != null) {
      for (var end : recorded.ends()) {
        var view = known(end.viewId());
        var match = view == null ? null : match(resolved, used, end.role(), view);
        if (match == null) {
          context.loss("VIEW_NOT_IMPORTED", e, "An end of the line is not drawn");
          return;
        }
        ends.add(new EdgeView.End(view, match.role(), match.memberId()));
      }
    } else {
      for (var r : List.of(source, target)) {
        var view = r.isEmpty() ? null : endView(r.getFirst(), diagram);
        var match = view == null ? null : match(resolved, used, null, view);
        if (match == null) {
          context.loss(
              "VIEW_NOT_IMPORTED",
              e,
              "An end of the line is not an end of " + record.stereotype().name());
          return;
        }
        ends.add(new EdgeView.End(view, match.role(), match.memberId()));
      }
    }
    List<Point> points;
    if (recorded != null) points = recorded.points();
    else {
      var waypoints = waypoints(e);
      points = waypoints.size() <= 2 ? List.of() : waypoints.subList(1, waypoints.size() - 1);
    }
    var view =
        new EdgeView(
            id,
            diagram,
            item,
            presentation,
            ends,
            points,
            recorded == null ? null : recorded.hub(),
            recorded == null ? Style.DEFAULT : recorded.style(),
            identity(recorded == null ? Extensions.NONE : recorded.extensions(), e),
            recorded == null ? new TreeMap<>() : recorded.labels());
    add(edges, model.edges().get(id), view);
    elementOf.put(id, e);
    items.put(id, record);
  }

  /** A diamond (or a recorded hub) and the edges from it: one line with a hub. */
  private void hub(X h, UUID diagram, DiagramType type, List<X> edgeElements) {
    var refs = h.refs("modelElement");
    var item = refs.isEmpty() ? null : context.item(refs.getFirst());
    h.attr("kind");
    var spokes = new ArrayList<X>();
    for (var e : edgeElements) {
      var s = e.refs("source");
      var t = e.refs("target");
      if (h.id != null
          && (!s.isEmpty() && h.id.equals(s.getFirst().idref())
              || !t.isEmpty() && h.id.equals(t.getFirst().idref()))) spokes.add(e);
    }
    edgeElements.removeAll(spokes);
    if (item == null) {
      context.loss("VIEW_NOT_IMPORTED", h, "The diamond shows no imported element");
      return;
    }
    var record = context.record(item);
    var json = extension(h, XmiDiagramWriter.VIEW_KEY);
    var id = viewId(h);
    EdgeView recorded = null;
    if (json != null)
      try {
        recorded =
            GenericCodec.decodeEdge(
                PortableViews.restore(json, id, item, viewOfElement::get, null), diagram);
      } catch (Exception ex) {
        recorded = null;
      }
    var presentation =
        recorded != null && allowed(type, recorded.presentation())
            ? recorded.presentation()
            : presentation(type, record, Notation.Edge.class);
    var resolved = Connections.ends(env, record);
    var ends = new ArrayList<EdgeView.End>();
    var used = new HashSet<Integer>();
    if (recorded != null)
      for (var end : recorded.ends()) {
        var view = known(end.viewId());
        var match = view == null ? null : match(resolved, used, end.role(), view);
        if (match != null) ends.add(new EdgeView.End(view, match.role(), match.memberId()));
      }
    else
      for (var spoke : spokes) {
        var s = spoke.refs("source");
        var t = spoke.refs("target");
        var other = !s.isEmpty() && h.id.equals(s.getFirst().idref()) ? t : s;
        var view = other.isEmpty() ? null : viewOfElement.get(other.getFirst().idref());
        var match = view == null ? null : match(resolved, used, null, view);
        if (match != null) ends.add(new EdgeView.End(view, match.role(), match.memberId()));
      }
    if (presentation == null || ends.size() != resolved.size()) {
      context.loss("VIEW_NOT_IMPORTED", h, "Not every end of the diamond's lines is drawn");
      return;
    }
    Point hub;
    if (recorded != null && recorded.hub() != null) hub = recorded.hub();
    else {
      var b = bounds(h);
      hub =
          b == null
              ? null
              : new Point(
                  scale(b.x().add(b.width().divide(BigDecimal.TWO))),
                  scale(b.y().add(b.height().divide(BigDecimal.TWO))));
    }
    var view =
        new EdgeView(
            id,
            diagram,
            item,
            presentation,
            ends,
            recorded == null ? List.of() : recorded.points(),
            hub,
            recorded == null ? Style.DEFAULT : recorded.style(),
            identity(recorded == null ? Extensions.NONE : recorded.extensions(), h),
            recorded == null ? new TreeMap<>() : recorded.labels());
    add(edges, model.edges().get(id), view);
    elementOf.put(id, h);
    items.put(id, record);
  }

  /**
   * The unused resolved end of {@code role} (any role when null) whose endpoint the view shows;
   * ends with one endpoint twice (a self association) are taken in order.
   */
  private Connections.End match(
      List<Connections.End> resolved, Set<Integer> used, String role, UUID view) {
    var shown = shownItem(view);
    for (int i = 0; i < resolved.size(); i++) {
      if (used.contains(i)) continue;
      var r = resolved.get(i);
      if (role != null && !r.role().equals(role)) continue;
      if (Objects.equals(r.target(), shown)) {
        used.add(i);
        return r;
      }
    }
    return null;
  }

  private UUID shownItem(UUID view) {
    var item = items.get(view);
    if (item != null) return item.id();
    // A line not read yet: the element it shows.
    var x = elementOfView.get(view);
    if (x == null) return null;
    var refs = x.refs("modelElement");
    return refs.isEmpty() ? null : context.item(refs.getFirst());
  }

  /**
   * The view a line end names: a diagram element, or (as Enterprise Architect writes it, though
   * UMLDI names diagram elements) a model element, which is then its one shape on the diagram.
   */
  private UUID endView(XmiDocument.Ref ref, UUID diagram) {
    var view = viewOfElement.get(ref.idref());
    if (view != null) return view;
    var item = context.item(ref);
    if (item == null) return null;
    UUID found = null;
    for (var n : nodes)
      if (n.diagramId().equals(diagram) && n.itemId().equals(item)) {
        if (found != null) return null;
        found = n.id();
      }
    if (found == null)
      for (var e : items.entrySet())
        if (e.getValue().id().equals(item) && elementOfView.containsKey(e.getKey()))
          found = e.getKey();
    return found;
  }

  /** {@code view} if it is a view of this import, else null. */
  private UUID known(UUID view) {
    return view != null && elementOfView.containsKey(view) ? view : null;
  }

  /** Adds a record unless the model holds it unchanged, as an import of the same file again. */
  private static <T> void add(List<T> list, T existing, T record) {
    if (!record.equals(existing)) list.add(record);
  }

  // ---------------------------------------------------------------- helpers

  private boolean allowed(DiagramType type, String presentation) {
    return type.presentations().contains(presentation) && env.notation(presentation).isPresent();
  }

  /** The first presentation of the item's kind of that sort the diagram type allows. */
  private String presentation(DiagramType type, Item item, Class<? extends Notation> sort) {
    for (var n : env.presentations(item.stereotype()))
      if (sort.isInstance(n) && type.presentations().contains(n.id())) return n.id();
    return null;
  }

  /**
   * The view's ID: the one imported before from this element, the model's own view of that native
   * ID, else a new one. The same element always gets the same ID.
   */
  private UUID viewId(X x) {
    if (x.id != null && viewOfElement.containsKey(x.id)) return viewOfElement.get(x.id);
    UUID found = null;
    if (x.id != null) {
      found = existing.get(new ScopedId(source, x.id));
      if (found == null) {
        var nativeId = ExternalIds.parseNativeId(x.id);
        if (nativeId.isPresent()
            && (model.diagrams().containsKey(nativeId.get())
                || model.nodes().containsKey(nativeId.get())
                || model.edges().containsKey(nativeId.get()))) {
          found = nativeId.get();
          nativeMatches.add(found);
        }
      }
    }
    if (found != null && !claimed.add(found)) found = null;
    var id = found != null ? found : context.newId();
    claimed.add(id);
    if (x.id != null) viewOfElement.put(x.id, id);
    elementOfView.put(id, x);
    return id;
  }

  /** {@code base} with the element's external identity, unless it is the model's own view. */
  private Extensions identity(Extensions base, X x) {
    if (x.id == null) return base;
    var id = viewOfElement.get(x.id);
    if (id != null && nativeMatches.contains(id)) return base;
    var stored = ExternalIds.fromJson(base.values().get(ExternalIds.KEY)).orElse(null);
    if (stored != null && stored.id() != null) return base;
    return ExternalIds.with(base, new ExternalIds.Identity(x.id, null, null, null, source, null));
  }

  private static JsonValue extension(X x, String key) {
    for (var c : x.children)
      if (Xmi.isXmi(c.dom.getNamespaceURI())
          && c.role.equals("Extension")
          && Xmi.EXTENDER.equals(c.dom.getAttribute("extender")))
        for (var e : c.children)
          if (e.role.equals("extension") && key.equals(e.dom.getAttribute("key")))
            try {
              return StrictJson.parse(e.dom.getTextContent().getBytes(StandardCharsets.UTF_8));
            } catch (Exception ex) {
              return null;
            }
    return null;
  }

  private static Bounds bounds(X x) {
    var b = x.child("bounds");
    if (b == null) return null;
    return new Bounds(
        number(b.attr("x")),
        number(b.attr("y")),
        number(b.attr("width")),
        number(b.attr("height")));
  }

  private static List<Point> waypoints(X x) {
    var out = new ArrayList<Point>();
    for (var w : x.children("waypoint"))
      out.add(new Point(number(w.attr("x")), number(w.attr("y"))));
    return out;
  }

  private static BigDecimal number(String text) {
    if (text == null || text.isBlank()) return BigDecimal.ZERO;
    try {
      return scale(new BigDecimal(text.trim()));
    } catch (NumberFormatException e) {
      return BigDecimal.ZERO;
    }
  }

  private static BigDecimal scale(BigDecimal v) {
    var s = v.setScale(2, RoundingMode.HALF_EVEN).stripTrailingZeros();
    return s.scale() < 0 ? s.setScale(0) : s;
  }

  private static Bounds relative(Bounds absolute, Bounds parent) {
    if (parent == null) return absolute;
    return new Bounds(
        scale(absolute.x().subtract(parent.x())),
        scale(absolute.y().subtract(parent.y())),
        absolute.width(),
        absolute.height());
  }

  private static Bounds shift(Bounds relative, Bounds parent) {
    return new Bounds(
        scale(relative.x().add(parent.x())),
        scale(relative.y().add(parent.y())),
        relative.width(),
        relative.height());
  }

  /**
   * Leaves out views of items that are no longer imported and the views {@code dropped} names, with
   * what depends on them: nested shapes, lines ending on them, a diagram's views.
   */
  void prune(Predicate<UUID> imported, Set<UUID> dropped) {
    var gone = new HashSet<>(dropped);
    boolean changed = true;
    while (changed) {
      changed = false;
      for (var d : diagrams)
        if (!gone.contains(d.id()) && !imported.test(d.ownerId())) changed |= gone.add(d.id());
      for (var n : nodes)
        if (!gone.contains(n.id())
            && (!imported.test(n.itemId())
                || gone.contains(n.diagramId())
                || n.parentId() != null && gone.contains(n.parentId())))
          changed |= gone.add(n.id());
      for (var e : edges)
        if (!gone.contains(e.id())
            && (!imported.test(e.itemId())
                || gone.contains(e.diagramId())
                || e.ends().stream().anyMatch(end -> gone.contains(end.viewId()))))
          changed |= gone.add(e.id());
    }
    diagrams.removeIf(d -> gone.contains(d.id()));
    nodes.removeIf(n -> gone.contains(n.id()));
    edges.removeIf(e -> gone.contains(e.id()));
  }

  /** The ID of every view, for the item reader's reports. */
  Set<UUID> viewIds() {
    var out = new HashSet<UUID>();
    for (var d : diagrams) out.add(d.id());
    for (var n : nodes) out.add(n.id());
    for (var e : edges) out.add(e.id());
    return out;
  }
}
