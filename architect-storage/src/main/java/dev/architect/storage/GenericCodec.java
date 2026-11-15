package dev.architect.storage;

import dev.architect.model.Bounds;
import dev.architect.model.Extensions;
import dev.architect.model.Geometry;
import dev.architect.model.Point;
import dev.architect.model.Style;
import dev.architect.model.generic.Diagram;
import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.EdgeView;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.NodeView;
import dev.architect.model.generic.ProfileId;
import dev.architect.model.generic.Version;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.JsonValue.*;
import dev.architect.profiles.*;
import dev.architect.profiles.model.*;
import java.math.BigDecimal;
import java.util.*;

/**
 * Canonical JSON of format-2 records (docs/format-v2.md). Items are encoded by {@link ValueCodec}
 * against the compiled environment; manifests, diagrams and views have fixed fields in a fixed
 * order. Optional fields are absent keys, never {@code null}, so a value has one spelling and a
 * profile version adding an optional property rewrites nothing. Decoding is strict: unknown,
 * missing and misshapen fields are {@link FormatException}s with a stable code.
 */
public final class GenericCodec {
  private GenericCodec() {}

  // ---- manifest ---------------------------------------------------------------------------

  public static JsonValue encode(Manifest manifest) {
    var o = new LinkedHashMap<String, JsonValue>();
    o.put("format", str(ModelFiles.FORMAT));
    o.put("formatVersion", new JsonNumber(Integer.toString(manifest.formatVersion())));
    o.put("modelId", id(manifest.modelId()));
    var profile = new LinkedHashMap<String, JsonValue>();
    profile.put("id", str(manifest.profile().value()));
    profile.put("version", str(manifest.version().toString()));
    profile.put("digest", str(manifest.digest()));
    o.put("profile", new JsonObject(profile));
    return new JsonObject(o);
  }

  /** The format version a manifest declares, before anything else is interpreted. */
  public static int formatVersion(JsonValue json) throws FormatException {
    var o = json instanceof JsonObject object ? object : null;
    if (o == null) throw new FormatException("INVALID_VALUE", "Manifest must be a JSON object");
    if (!(o.members().get("format") instanceof JsonString f)
        || !f.value().equals(ModelFiles.FORMAT))
      throw new FormatException(
          "INVALID_VALUE", "Manifest \"format\" must be \"" + ModelFiles.FORMAT + "\"");
    if (!(o.members().get("formatVersion") instanceof JsonNumber n)
        || !n.lexeme().matches("[1-9][0-9]{0,8}"))
      throw new FormatException(
          "INVALID_VALUE", "Manifest \"formatVersion\" must be a positive integer");
    return Integer.parseInt(n.lexeme());
  }

  public static Manifest decodeManifest(JsonValue json) throws FormatException {
    var f = new Fields(json, "Manifest");
    f.string("format");
    int version = f.integer("formatVersion");
    var modelId = f.uuid("modelId");
    var p = new Fields(f.raw("profile"), "Manifest profile");
    Manifest manifest;
    try {
      var digest = p.string("digest");
      if (!digest.matches("sha256:[0-9a-f]{64}"))
        throw new FormatException("INVALID_VALUE", "Manifest profile digest must be sha256:<hex>");
      manifest =
          new Manifest(
              version,
              modelId,
              new ProfileId(p.string("id")),
              Version.parse(p.string("version")),
              digest);
    } catch (IllegalArgumentException e) {
      throw new FormatException("INVALID_VALUE", "Manifest profile: " + e.getMessage());
    }
    p.end();
    f.end();
    return manifest;
  }

  // ---- items ------------------------------------------------------------------------------

  public static JsonValue encode(ProfileEnvironment env, Item item) {
    return ValueCodec.encode(env, item);
  }

  public static Item decodeItem(ProfileEnvironment env, JsonValue json) throws FormatException {
    try {
      return ValueCodec.decode(env, json);
    } catch (ValueFormatException e) {
      throw new FormatException(e.code(), "Item " + e.getMessage());
    } catch (IllegalArgumentException e) {
      throw new FormatException("INVALID_VALUE", "Item: " + e.getMessage());
    }
  }

  // ---- diagrams and views -----------------------------------------------------------------

  public static JsonValue encode(Diagram diagram) {
    var o = new LinkedHashMap<String, JsonValue>();
    o.put("id", id(diagram.id()));
    o.put("ownerId", id(diagram.ownerId()));
    o.put("type", str(diagram.type().toString()));
    o.put("name", str(diagram.name()));
    extensions(o, diagram.extensions());
    return new JsonObject(o);
  }

  public static Diagram decodeDiagram(JsonValue json) throws FormatException {
    var f = new Fields(json, "Diagram");
    var id = f.uuid("id");
    var owner = f.uuid("ownerId");
    DiagramTypeId type;
    try {
      type = DiagramTypeId.parse(f.string("type"));
    } catch (IllegalArgumentException e) {
      throw new FormatException("INVALID_VALUE", "Diagram type: " + e.getMessage());
    }
    var diagram = new Diagram(id, owner, type, f.name("name"), extensions(f));
    f.end();
    return diagram;
  }

  public static JsonValue encode(NodeView node) {
    var o = new LinkedHashMap<String, JsonValue>();
    o.put("id", id(node.id()));
    o.put("itemId", id(node.itemId()));
    o.put("presentation", str(node.presentation()));
    if (node.parentId() != null) o.put("parentId", id(node.parentId()));
    o.put("x", decimal(node.bounds().x()));
    o.put("y", decimal(node.bounds().y()));
    o.put("width", decimal(node.bounds().width()));
    o.put("height", decimal(node.bounds().height()));
    labels(o, node.labels());
    style(o, node.style());
    extensions(o, node.extensions());
    return new JsonObject(o);
  }

  public static NodeView decodeNode(JsonValue json, UUID diagramId) throws FormatException {
    var f = new Fields(json, "Node view");
    var id = f.uuid("id");
    var item = f.uuid("itemId");
    var presentation = f.string("presentation");
    var parent = f.has("parentId") ? f.uuid("parentId") : null;
    var labels = labels(f, "Node view");
    try {
      var bounds =
          new Bounds(f.decimal("x"), f.decimal("y"), f.decimal("width"), f.decimal("height"));
      var node =
          new NodeView(
              id,
              diagramId,
              item,
              presentation,
              parent,
              bounds,
              f.has("style") ? f.style() : Style.DEFAULT,
              extensions(f),
              labels);
      f.end();
      return node;
    } catch (IllegalArgumentException e) {
      throw new FormatException("INVALID_VALUE", "Node view: " + e.getMessage());
    }
  }

  public static JsonValue encode(EdgeView edge) {
    var o = new LinkedHashMap<String, JsonValue>();
    o.put("id", id(edge.id()));
    o.put("itemId", id(edge.itemId()));
    o.put("presentation", str(edge.presentation()));
    var ends = new ArrayList<JsonValue>();
    for (var e : edge.ends()) {
      var end = new LinkedHashMap<String, JsonValue>();
      end.put("viewId", id(e.viewId()));
      end.put("role", str(e.role()));
      if (e.memberId() != null) end.put("memberId", id(e.memberId()));
      ends.add(new JsonObject(end));
    }
    o.put("ends", new JsonArray(ends));
    if (!edge.points().isEmpty())
      o.put("points", new JsonArray(edge.points().stream().map(GenericCodec::point).toList()));
    if (edge.hub() != null) o.put("hub", point(edge.hub()));
    labels(o, edge.labels());
    style(o, edge.style());
    extensions(o, edge.extensions());
    return new JsonObject(o);
  }

  /** Writes the labels moved by hand, when there are any. */
  private static void labels(Map<String, JsonValue> o, SortedMap<String, Point> labels) {
    if (labels.isEmpty()) return;
    var out = new LinkedHashMap<String, JsonValue>();
    labels.forEach((key, offset) -> out.put(key, point(offset)));
    o.put("labels", new JsonObject(out));
  }

  private static TreeMap<String, Point> labels(Fields f, String what) throws FormatException {
    var labels = new TreeMap<String, Point>();
    if (f.has("labels")) {
      if (!(f.raw("labels") instanceof JsonObject lo))
        throw new FormatException("INVALID_VALUE", what + " labels: expected an object");
      for (var entry : lo.members().entrySet())
        labels.put(entry.getKey(), point(entry.getValue(), what + " label"));
    }
    return labels;
  }

  public static EdgeView decodeEdge(JsonValue json, UUID diagramId) throws FormatException {
    var f = new Fields(json, "Edge view");
    var id = f.uuid("id");
    var item = f.uuid("itemId");
    var presentation = f.string("presentation");
    var ends = new ArrayList<EdgeView.End>();
    for (var value : f.array("ends").elements()) {
      var e = new Fields(value, "Edge view end");
      var end =
          new EdgeView.End(
              e.uuid("viewId"), e.string("role"), e.has("memberId") ? e.uuid("memberId") : null);
      e.end();
      ends.add(end);
    }
    var points = new ArrayList<Point>();
    if (f.has("points"))
      for (var value : f.array("points").elements()) points.add(point(value, "Edge view point"));
    var hub = f.has("hub") ? point(f.raw("hub"), "Edge view hub") : null;
    var labels = labels(f, "Edge view");
    try {
      var edge =
          new EdgeView(
              id,
              diagramId,
              item,
              presentation,
              ends,
              points,
              hub,
              f.has("style") ? f.style() : Style.DEFAULT,
              extensions(f),
              labels);
      f.end();
      return edge;
    } catch (IllegalArgumentException e) {
      throw new FormatException("INVALID_VALUE", "Edge view: " + e.getMessage());
    }
  }

  // ---- helpers ----------------------------------------------------------------------------

  private static JsonValue point(Point p) {
    var o = new LinkedHashMap<String, JsonValue>();
    o.put("x", decimal(p.x()));
    o.put("y", decimal(p.y()));
    return new JsonObject(o);
  }

  private static Point point(JsonValue value, String context) throws FormatException {
    var f = new Fields(value, context);
    var p = new Point(f.decimal("x"), f.decimal("y"));
    f.end();
    return p;
  }

  private static void style(Map<String, JsonValue> o, Style style) {
    if (style.equals(Style.DEFAULT)) return;
    var s = new LinkedHashMap<String, JsonValue>();
    if (style.fillColor() != null) s.put("fillColor", str(style.fillColor()));
    if (style.lineColor() != null) s.put("lineColor", str(style.lineColor()));
    if (style.textColor() != null) s.put("textColor", str(style.textColor()));
    o.put("style", new JsonObject(s));
  }

  private static void extensions(Map<String, JsonValue> o, Extensions extensions) {
    if (!extensions.isEmpty()) o.put("extensions", new JsonObject(extensions.values()));
  }

  private static Extensions extensions(Fields f) throws FormatException {
    return f.has("extensions") ? f.extensions() : Extensions.NONE;
  }

  private static JsonValue str(String value) {
    return new JsonString(value);
  }

  private static JsonValue id(UUID value) {
    return new JsonString(value.toString());
  }

  private static JsonValue decimal(BigDecimal value) {
    return new JsonNumber(Geometry.format(value));
  }
}
