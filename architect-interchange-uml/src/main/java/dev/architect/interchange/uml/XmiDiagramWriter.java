package dev.architect.interchange.uml;

import dev.architect.diagrams.Rect;
import dev.architect.diagrams.profile.Layouts;
import dev.architect.diagrams.profile.Mark;
import dev.architect.diagrams.profile.ProfileScene;
import dev.architect.interchange.Loss;
import dev.architect.interchange.XmlNode;
import dev.architect.model.generic.Diagram;
import dev.architect.model.generic.EdgeView;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value.*;
import dev.architect.model.json.StrictJson;
import dev.architect.profile.uml.Uml;
import dev.architect.profiles.Appearance;
import dev.architect.profiles.Labels;
import dev.architect.profiles.Notation;
import dev.architect.profiles.model.Snapshot;
import dev.architect.storage.GenericCodec;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * UMLDI diagram interchange (UML 2.5.1 Annex B, DD 1.1) of a model's diagrams, written into the XMI
 * export. A diagram is a packaged element of the package nearest its owner ({@link UmlDi#TYPES}
 * names its UMLDI class); behavior and composite structure diagrams name their context as {@code
 * modelElement}, as UMLDI requires. Geometry is the drawn one ({@link ProfileScene}, after the
 * diagram's layout): absolute {@code bounds} of every shape, the {@code waypoint}s of every line, a
 * {@code UMLAssociationOrConnectorOrLinkShape} diamond with one edge per end for an n-ary
 * association, and the labels drawn: names, keywords, compartment members (typed elements and
 * stereotype property values), association ends, and line labels, each with its text and bounds.
 *
 * <p>Each diagram element carries its Architect diagram or view record (the model format's
 * canonical JSON) in an {@code xmi:Extension}, so an import of an Architect export restores the
 * diagrams exactly: presentations, stored bounds relative to the parent, bend points, hubs, styles
 * and moved labels, which UMLDI does not express.
 */
final class XmiDiagramWriter {
  /** What the diagram writer needs from the model writer. */
  interface Ids {
    /** The XMI ID of an exported item, or null. */
    String id(UUID item);

    /** A fresh XML ID, {@code preferred} when free. */
    String reserve(String preferred);

    /** The XMI IDs of an association's member ends, in end order (empty when none). */
    List<String> memberEnds(UUID association);

    /** The activity generated for the activity content of {@code owner}, or null. */
    String generatedActivity(UUID owner);
  }

  static final String DIAGRAM_KEY = "architect:diagram";
  static final String VIEW_KEY = "architect:view";
  static final Layouts LAYOUTS =
      dev.architect.diagrams.profile.Layouts.of(
          dev.architect.profile.uml.UmlProfile.install(dev.architect.profiles.Capabilities.none()));

  private final Snapshot model;
  private final Uml uml;
  private final Ids ids;
  private final List<Loss> report;
  private final Map<UUID, String> viewIds = new HashMap<>();

  XmiDiagramWriter(Snapshot model, Uml uml, Ids ids, List<Loss> report) {
    this.model = model;
    this.uml = uml;
    this.ids = ids;
    this.report = report;
  }

  /** Writes every diagram into the package node nearest its owner; true if there were any. */
  boolean write(Map<UUID, XmlNode> packages, UUID root) {
    var diagrams = new ArrayList<>(model.diagrams().values());
    // Tables and matrices are not UML diagrams and have no diagram interchange.
    diagrams.removeIf(
        d -> model.environment().diagramType(d.type()).map(t -> !t.graphical()).orElse(false));
    diagrams.sort(
        Comparator.comparing(Diagram::name).thenComparing(d -> xmiId(d.id(), d.extensions())));
    // View IDs first, so lines may name views of any diagram element written later. A view
    // imported before keeps the XMI ID it had, as items do.
    for (var d : diagrams) {
      viewIds.put(d.id(), ids.reserve(xmiId(d.id(), d.extensions())));
      for (var n : model.nodes().values())
        if (n.diagramId().equals(d.id()))
          viewIds.put(n.id(), ids.reserve(xmiId(n.id(), n.extensions())));
      for (var e : model.edges().values())
        if (e.diagramId().equals(d.id()))
          viewIds.put(e.id(), ids.reserve(xmiId(e.id(), e.extensions())));
    }
    for (var d : diagrams) {
      var at = placement(d.ownerId(), packages, root);
      diagram(packages.get(at), d);
    }
    return !diagrams.isEmpty();
  }

  private static String xmiId(UUID id, dev.architect.model.Extensions extensions) {
    return ExternalIds.fromJson(extensions.values().get(ExternalIds.KEY))
        .map(ExternalIds.Identity::id)
        .orElse(ExternalIds.nativeId(id));
  }

  /** A record's JSON as the file carries it ({@link PortableViews}). */
  private dev.architect.model.json.JsonValue portable(dev.architect.model.json.JsonValue json) {
    return PortableViews.portable(
        json, id -> viewIds.containsKey(id) ? viewIds.get(id) : ids.id(id));
  }

  /** The package (or the model) nearest the diagram's owner that the export writes. */
  private UUID placement(UUID owner, Map<UUID, XmlNode> packages, UUID root) {
    var seen = new HashSet<UUID>();
    for (var at = owner; at != null && seen.add(at); ) {
      if (packages.containsKey(at)) return at;
      at = model.item(at).map(Item::ownerId).orElse(null);
    }
    return root;
  }

  private void diagram(XmlNode parent, Diagram d) {
    var umldi = UmlDi.TYPES.get(d.type().name());
    var n =
        parent
            .add("packagedElement")
            .attr("xmi:type", "umldi:" + umldi.umldi())
            .attr("xmi:id", viewIds.get(d.id()))
            .attr("name", d.name());
    var context = context(d, umldi);
    if (context != null) n.attr("modelElement", context);
    ProfileScene scene;
    try {
      scene = ProfileScene.of(model, d.id(), LAYOUTS);
    } catch (RuntimeException ex) {
      report.add(
          new Loss(
              "DIAGRAM_NOT_EXPORTED",
              viewIds.get(d.id()),
              d.type().name(),
              "Diagram '"
                  + d.name()
                  + "' could not be drawn and was not written: "
                  + ex.getMessage()));
      return;
    }
    var frame = scene.diagramFrame().orElse(null);
    var documentation =
        d.extensions().values().get(Diagram.DOCUMENTATION)
                instanceof dev.architect.model.json.JsonValue.JsonString s
            ? s.value()
            : "";
    n.attr("documentation", documentation).attr("resolution", "72");
    if (frame == null) n.attr("isFrame", "false");
    if (umldi.umldi().equals("UMLInteractionDiagram")) {
      if (!umldi.kind().equals("sequence")) n.attr("kind", umldi.kind());
      n.attr("isLifelineDashed", "true");
    }
    String heading = null;
    if (frame != null) heading = ids.reserve(viewIds.get(d.id()) + "-heading");
    if (heading != null) n.attr("heading", heading);
    bounds(n, scene.drawnExtent());
    if (frame != null) {
      var label =
          n.add("ownedElement")
              .attr("xmi:type", "umldi:UMLLabel")
              .attr("xmi:id", heading)
              .attr("modelElement", context)
              .attr("text", frame.heading());
      bounds(label, headingBounds(frame));
    }
    var byParent = new LinkedHashMap<UUID, List<ProfileScene.NodeShape>>();
    var nodes = new ArrayList<>(scene.nodes());
    nodes.sort(Comparator.comparing(node -> viewIds.get(node.id())));
    for (var node : nodes)
      byParent.computeIfAbsent(node.parentId(), k -> new ArrayList<>()).add(node);
    for (var node : byParent.getOrDefault(null, List.of())) node(n, scene, node, byParent);
    var edges = new ArrayList<>(scene.edges());
    edges.sort(Comparator.comparing(edge -> viewIds.get(edge.id())));
    for (var edge : edges) edge(n, scene, edge);
    extension(n, DIAGRAM_KEY, portable(GenericCodec.encode(d)));
  }

  /** UMLDI's context of a behavior or composite structure diagram, as an XMI ID. */
  private String context(Diagram d, UmlDi.Type umldi) {
    if (!umldi.hasContext()) return null;
    var owner = model.item(d.ownerId()).orElse(null);
    if (owner != null && uml.is(owner, umldi.context())) return ids.id(owner.id());
    if (umldi.context().equals("Activity") && owner != null) {
      var generated = ids.generatedActivity(owner.id());
      if (generated != null) return generated;
    }
    // A diagram owned elsewhere shows its context as a frame.
    for (var node : model.nodes().values())
      if (node.diagramId().equals(d.id()) && node.parentId() == null) {
        var item = model.item(node.itemId()).orElse(null);
        if (item != null && uml.is(item, umldi.context())) return ids.id(item.id());
      }
    return null;
  }

  private static Rect headingBounds(ProfileScene.Frame frame) {
    for (var m : frame.marks())
      if (m instanceof Mark.Label l && l.text().equals(frame.heading()))
        return ProfileScene.extent(l);
    var b = frame.bounds();
    return new Rect(b.x(), b.y(), Math.min(b.width(), 120), 20);
  }

  private void node(
      XmlNode parent,
      ProfileScene scene,
      ProfileScene.NodeShape node,
      Map<UUID, List<ProfileScene.NodeShape>> byParent) {
    var item = model.item(node.itemId()).orElse(null);
    var view = model.nodes().get(node.id());
    var notation =
        model.environment().notation(node.presentation()).orElse(null) instanceof Notation.Node nn
            ? nn
            : null;
    var type = "UMLShape";
    if (item != null && uml.is(item, "State")) type = "UMLStateShape";
    else if (notation != null && !notation.compartments().isEmpty())
      type =
          item != null && uml.is(item, "Classifier")
              ? "UMLClassifierShape"
              : "UMLCompartmentableShape";
    var element = item == null ? null : ids.id(item.id());
    var n =
        parent
            .add("ownedElement")
            .attr("xmi:type", "umldi:" + type)
            .attr("xmi:id", viewIds.get(node.id()))
            .attr("modelElement", element);
    if (item != null && element == null)
      report.add(
          new Loss(
              "VIEW_ELEMENT_NOT_EXPORTED",
              viewIds.get(node.id()),
              item.stereotype().name(),
              "A shape shows '" + name(item) + "', which is not exported; it names no element"));
    bounds(n, node.bounds());
    if (item != null && notation != null) labels(n, node, item, notation, element);
    for (var child : byParent.getOrDefault(node.id(), List.of())) node(n, scene, child, byParent);
    if (view != null) extension(n, VIEW_KEY, portable(GenericCodec.encode(view)));
  }

  /**
   * The text a shape draws as UMLDI labels: its header lines (names, keywords, others) and one
   * compartment per compartment drawn, with a label per member. The scene draws header lines, then
   * each compartment under a full-width separator, its title and its members.
   */
  private void labels(
      XmlNode n, ProfileScene.NodeShape node, Item item, Notation.Node notation, String element) {
    var groups = new ArrayList<List<Mark.Label>>();
    groups.add(new ArrayList<>());
    var b = node.bounds();
    var separators = new ArrayList<Double>();
    for (var m : node.marks()) {
      if (m instanceof Mark.Polyline p
          && p.points().size() == 2
          && p.points().get(0).y() == p.points().get(1).y()
          && Math.abs(Math.abs(p.points().get(1).x() - p.points().get(0).x()) - b.width()) < 1) {
        groups.add(new ArrayList<>());
        separators.add(p.points().get(0).y());
      } else if (m instanceof Mark.Label l && !l.text().isBlank()) groups.getLast().add(l);
    }
    for (var label : groups.getFirst()) {
      var text = label.text();
      var type =
          text.startsWith("«")
              ? "UMLKeywordLabel"
              : text.equals(name(item)) ? "UMLNameLabel" : "UMLLabel";
      var l =
          n.add("ownedElement")
              .attr("xmi:type", "umldi:" + type)
              .attr("xmi:id", ids.reserve(viewIds.get(node.id()) + "-label"))
              .attr(modelElement(type), element)
              .attr("text", text);
      bounds(l, ProfileScene.extent(label));
    }
    var effective =
        (Notation.Node) Appearance.effective(model.environment(), model, notation, item);
    var rendered = Labels.render(model.environment(), model, effective, item);
    var compartments =
        effective.compartments().stream()
            .filter(c -> rendered.sections().stream().anyMatch(s -> s.id().equals(c.id())))
            .toList();
    for (int i = 0; i < compartments.size() && i + 1 < groups.size(); i++) {
      var c = compartments.get(i);
      var section =
          rendered.sections().stream().filter(s -> s.id().equals(c.id())).findFirst().orElseThrow();
      var compartment =
          n.add("compartment")
              .attr("xmi:type", "umldi:UMLCompartment")
              .attr("xmi:id", ids.reserve(viewIds.get(node.id()) + "-" + c.id()));
      var labels = new ArrayList<>(groups.get(i + 1));
      if (section.label() != null && !section.label().isBlank() && !labels.isEmpty())
        labels.removeFirst();
      var members = members(item, c);
      for (int k = 0; k < labels.size(); k++) {
        var member = k < members.size() ? members.get(k) : null;
        var type =
            member instanceof TagMember
                ? "UMLStereotypePropertyValueLabel"
                : member instanceof Item child
                        && (uml.is(child, "TypedElement") || uml.is(child, "Slot"))
                    ? "UMLTypedElementLabel"
                    : "UMLLabel";
        var l =
            compartment
                .add("elementInCompartment")
                .attr("xmi:type", "umldi:" + type)
                .attr("xmi:id", ids.reserve(viewIds.get(node.id()) + "-" + c.id() + "-" + k));
        if (member instanceof TagMember tag)
          l.attr("modelElement", ids.id(tag.tag())).attr("stereotypedElement", element);
        else if (member instanceof Item child) l.attr("modelElement", ids.id(child.id()));
        l.attr("text", labels.get(k).text());
        bounds(l, ProfileScene.extent(labels.get(k)));
      }
    }
  }

  private record TagMember(UUID tag) {}

  /** The members a compartment lists: owned items, or the tags of tagged values. */
  private List<Object> members(Item item, Notation.Compartment c) {
    var out = new ArrayList<Object>();
    if (c.children() != null) {
      out.addAll(Labels.children(model.environment(), model, item, c.children()));
      return out;
    }
    // A list of references lists the elements it names (a component's interfaces).
    if (!c.property().equals("taggedValues")) {
      if (model.environment().value(model, item, c.property()).orElse(null) instanceof Many m)
        for (var v : m.values()) if (v instanceof Ref r) model.item(r.target()).ifPresent(out::add);
      return out;
    }
    for (var application : model.children(item.id())) {
      if (!uml.is(application, "StereotypeApplication")) continue;
      var stereotype = Uml.ref(application, "stereotype");
      var values = new HashSet<UUID>();
      if (application.values().get("values") instanceof Many m)
        for (var v : m.values())
          if (v instanceof Struct s && s.fields().get("tag") instanceof Ref r)
            values.add(r.target());
      if (stereotype == null) continue;
      for (var tag : model.children(stereotype))
        if (values.contains(tag.id())) out.add(new TagMember(tag.id()));
    }
    return out;
  }

  private void edge(XmlNode parent, ProfileScene scene, ProfileScene.EdgeShape edge) {
    var view = model.edges().get(edge.id());
    var item = model.item(edge.itemId()).orElse(null);
    var element = item == null ? null : ids.id(item.id());
    if (item != null && element == null)
      report.add(
          new Loss(
              "VIEW_ELEMENT_NOT_EXPORTED",
              viewIds.get(edge.id()),
              item.stereotype().name(),
              "A line shows '" + name(item) + "', which is not exported; it names no element"));
    var ends = view == null ? List.<EdgeView.End>of() : view.ends();
    if (edge.hub() != null) {
      // A hub: a diamond shape for the connection and a line from it to each end.
      boolean association = item != null && uml.is(item, "Association");
      var hub =
          parent
              .add("ownedElement")
              .attr(
                  "xmi:type",
                  association ? "umldi:UMLAssociationOrConnectorOrLinkShape" : "umldi:UMLShape")
              .attr("xmi:id", viewIds.get(edge.id()))
              .attr("modelElement", element);
      if (association) hub.attr("kind", "diamond");
      double size = edge.hubSize();
      bounds(hub, new Rect(edge.hub().x() - size / 2, edge.hub().y() - size / 2, size, size));
      lineLabels(hub, scene, edge, item, element);
      if (view != null) extension(hub, VIEW_KEY, portable(GenericCodec.encode(view)));
      var memberEnds = association ? ids.memberEnds(item.id()) : List.<String>of();
      for (int i = 0; i < edge.spokes().size() && i < ends.size(); i++) {
        var spoke =
            parent
                .add("ownedElement")
                .attr("xmi:type", "umldi:UMLEdge")
                .attr("xmi:id", ids.reserve(viewIds.get(edge.id()) + "-" + i))
                .attr("modelElement", i < memberEnds.size() ? memberEnds.get(i) : element)
                .attr("source", viewIds.get(edge.id()))
                .attr("target", viewIds.get(ends.get(i).viewId()));
        for (var p : edge.spokes().get(i)) point(spoke, p);
      }
      return;
    }
    var n =
        parent
            .add("ownedElement")
            .attr("xmi:type", "umldi:UMLEdge")
            .attr("xmi:id", viewIds.get(edge.id()))
            .attr("modelElement", element);
    if (!ends.isEmpty()) {
      n.attr("source", viewIds.get(ends.getFirst().viewId()));
      n.attr("target", viewIds.get(ends.getLast().viewId()));
    }
    for (var p : edge.path()) point(n, p);
    lineLabels(n, scene, edge, item, element);
    if (view != null) extension(n, VIEW_KEY, portable(GenericCodec.encode(view)));
  }

  /** A line's own label and its end labels (association ends) as UMLDI labels. */
  private void lineLabels(
      XmlNode n, ProfileScene scene, ProfileScene.EdgeShape edge, Item item, String element) {
    for (var label : scene.edgeLabels()) {
      if (!label.view().equals(edge.id()) || label.mark().text().isBlank()) continue;
      var text = label.mark().text();
      var l =
          n.add("ownedElement")
              .attr("xmi:id", ids.reserve(viewIds.get(edge.id()) + "-" + label.key()));
      if (label.key().equals(EdgeView.LABEL)) {
        var type =
            text.startsWith("«")
                ? "UMLKeywordLabel"
                : item != null && text.equals(name(item)) ? "UMLNameLabel" : "UMLLabel";
        l.attr("xmi:type", "umldi:" + type).attr(modelElement(type), element);
      } else {
        var end = endProperty(item, Integer.parseInt(label.key().substring(3)));
        l.attr("xmi:type", end == null ? "umldi:UMLLabel" : "umldi:UMLAssociationEndLabel")
            .attr("modelElement", end);
      }
      l.attr("text", text);
      bounds(l, ProfileScene.extent(label.mark()));
    }
  }

  /** The XMI ID of the association end a line end shows: its own, or its link's association's. */
  private String endProperty(Item item, int index) {
    if (item == null) return null;
    var association = item;
    if (uml.is(item, "Link")) association = uml.follow(item, "association");
    if (association == null || !uml.is(association, "Association")) return null;
    var ends = ids.memberEnds(association.id());
    if (uml.is(item, "Link")) index = index == 0 ? uml.sourceEnd(item) : 1 - uml.sourceEnd(item);
    return index < ends.size() ? ends.get(index) : null;
  }

  /**
   * The name UMLDI gives a label's model element: {@code UMLNameLabel} redefines it as {@code
   * modeElement} (so spelled in the official UMLDI.xmi); every other element calls it {@code
   * modelElement}. The reader accepts both.
   */
  static String modelElement(String type) {
    return type.equals("UMLNameLabel") ? "modeElement" : "modelElement";
  }

  private static void extension(XmlNode n, String key, dev.architect.model.json.JsonValue json) {
    n.add("xmi:Extension")
        .attr("extender", Xmi.EXTENDER)
        .add("extension")
        .attr("key", key)
        .text(new String(StrictJson.write(json), StandardCharsets.UTF_8).strip());
  }

  private static void bounds(XmlNode n, Rect r) {
    n.add("bounds")
        .attr("x", number(r.x()))
        .attr("y", number(r.y()))
        .attr("width", number(r.width()))
        .attr("height", number(r.height()));
  }

  private static void point(XmlNode n, dev.architect.diagrams.Pt p) {
    n.add("waypoint").attr("x", number(p.x())).attr("y", number(p.y()));
  }

  /** A coordinate with at most two decimals, as Architect stores geometry. */
  static String number(double v) {
    var d = BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_EVEN).stripTrailingZeros();
    return d.signum() == 0 ? "0" : d.toPlainString();
  }

  private static String name(Item item) {
    return item.values().get("name") instanceof Text t ? t.value() : "";
  }
}
