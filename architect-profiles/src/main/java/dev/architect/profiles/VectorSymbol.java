package dev.architect.profiles;

import java.io.ByteArrayInputStream;
import java.util.*;
import java.util.regex.Pattern;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * A static SVG symbol reduced to filled and stroked outlines (docs/profile-definition.md): the
 * subset of SVG a packaged symbol may use is {@code svg}, {@code g}, {@code path}, {@code rect},
 * {@code circle}, {@code ellipse}, {@code line}, {@code polyline} and {@code polygon}, with {@code
 * fill}, {@code stroke} and {@code stroke-width} as attributes. Arcs become cubic curves and every
 * coordinate becomes absolute, so the Java2D painter and the SVG export draw the same outlines.
 * Anything else (transforms, text, gradients, styles) is reported by {@link #parse} instead of
 * being drawn differently on screen and in exports.
 */
public record VectorSymbol(
    double minX, double minY, double width, double height, List<Figure> figures) {
  public VectorSymbol {
    figures = List.copyOf(figures);
  }

  /** One outline. Colours are {@code #rrggbb}; null fill or stroke means none; */
  public record Figure(List<Segment> path, String fill, String stroke, double strokeWidth) {
    public Figure {
      path = List.copyOf(path);
    }
  }

  /** An absolute path command. */
  public sealed interface Segment {
    record MoveTo(double x, double y) implements Segment {}

    record LineTo(double x, double y) implements Segment {}

    record CubicTo(double x1, double y1, double x2, double y2, double x, double y)
        implements Segment {}

    record QuadTo(double x1, double y1, double x, double y) implements Segment {}

    record Close() implements Segment {}
  }

  /** The parsed symbol, or why it cannot be drawn. */
  public record Parsed(VectorSymbol symbol, String problem) {
    public boolean ok() {
      return symbol != null;
    }
  }

  /** The stroke colour a symbol uses for {@code currentColor}: the presentation's line colour. */
  public static final String CURRENT_COLOR = "currentColor";

  private static final Set<String> IGNORED = Set.of("title", "desc", "metadata");
  private static final Pattern NUMBER =
      Pattern.compile("[+-]?(?:\\d+\\.?\\d*|\\.\\d+)(?:[eE][+-]?\\d+)?");
  private static final Map<String, String> NAMED =
      Map.of(
          "black", "#000000",
          "white", "#ffffff",
          "red", "#ff0000",
          "green", "#008000",
          "blue", "#0000ff",
          "gray", "#808080",
          "grey", "#808080");
  private static final double KAPPA = 0.5522847498307936;

  public static Parsed parse(byte[] svg) {
    Element root;
    try {
      var factory = DocumentBuilderFactory.newInstance();
      factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
      factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
      factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
      factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
      factory.setExpandEntityReferences(false);
      factory.setNamespaceAware(true);
      var builder = factory.newDocumentBuilder();
      // The default handler prints "[Fatal Error] …" to stderr; the exception below reports it.
      builder.setErrorHandler(null);
      root = builder.parse(new ByteArrayInputStream(svg)).getDocumentElement();
    } catch (Exception e) {
      return new Parsed(null, "not well-formed XML: " + e.getMessage());
    }
    try {
      if (!name(root).equals("svg")) throw new Unsupported("the root element is not svg");
      double[] box = viewBox(root);
      var figures = new ArrayList<Figure>();
      checkAttributes(root);
      children(root, paint(root, new Paint("#000000", null, 1)), figures);
      return new Parsed(new VectorSymbol(box[0], box[1], box[2], box[3], figures), null);
    } catch (Unsupported e) {
      return new Parsed(null, e.getMessage());
    }
  }

  /**
   * This symbol scaled uniformly and centred into the rectangle, as SVG's default {@code xMidYMid
   * meet} does.
   */
  public VectorSymbol fit(double x, double y, double w, double h) {
    double scale = Math.min(w / width, h / height);
    double dx = x + (w - width * scale) / 2 - minX * scale;
    double dy = y + (h - height * scale) / 2 - minY * scale;
    var placed = new ArrayList<Figure>();
    for (var f : figures) {
      var path = new ArrayList<Segment>();
      for (var s : f.path())
        path.add(
            switch (s) {
              case Segment.MoveTo m -> new Segment.MoveTo(dx + m.x() * scale, dy + m.y() * scale);
              case Segment.LineTo l -> new Segment.LineTo(dx + l.x() * scale, dy + l.y() * scale);
              case Segment.CubicTo c ->
                  new Segment.CubicTo(
                      dx + c.x1() * scale,
                      dy + c.y1() * scale,
                      dx + c.x2() * scale,
                      dy + c.y2() * scale,
                      dx + c.x() * scale,
                      dy + c.y() * scale);
              case Segment.QuadTo q ->
                  new Segment.QuadTo(
                      dx + q.x1() * scale,
                      dy + q.y1() * scale,
                      dx + q.x() * scale,
                      dy + q.y() * scale);
              case Segment.Close c -> c;
            });
      placed.add(new Figure(path, f.fill(), f.stroke(), f.strokeWidth() * scale));
    }
    return new VectorSymbol(x, y, w, h, placed);
  }

  private static final class Unsupported extends Exception {
    Unsupported(String message) {
      super(message, null, false, false);
    }
  }

  private record Paint(String fill, String stroke, double width) {}

  private static String name(Element e) {
    return e.getLocalName() == null ? e.getTagName() : e.getLocalName();
  }

  private static double[] viewBox(Element root) throws Unsupported {
    var box = root.getAttribute("viewBox");
    if (!box.isBlank()) {
      var n = numbers(box);
      if (n.size() != 4 || n.get(2) <= 0 || n.get(3) <= 0)
        throw new Unsupported("invalid viewBox " + box);
      return new double[] {n.get(0), n.get(1), n.get(2), n.get(3)};
    }
    double w = length(root, "width"), h = length(root, "height");
    if (w <= 0 || h <= 0) throw new Unsupported("the symbol needs a viewBox or a width and height");
    return new double[] {0, 0, w, h};
  }

  private static double length(Element e, String attribute) throws Unsupported {
    var value = e.getAttribute(attribute).strip();
    if (value.isEmpty()) return 0;
    if (value.endsWith("px")) value = value.substring(0, value.length() - 2);
    try {
      return Double.parseDouble(value);
    } catch (NumberFormatException x) {
      throw new Unsupported(attribute + " " + value + " is not a number");
    }
  }

  private static void children(Element parent, Paint paint, List<Figure> out) throws Unsupported {
    for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling())
      if (n instanceof Element e) element(e, paint, out);
  }

  private static void element(Element e, Paint inherited, List<Figure> out) throws Unsupported {
    var name = name(e);
    if (IGNORED.contains(name)) return;
    checkAttributes(e);
    var paint = paint(e, inherited);
    switch (name) {
      case "g" -> children(e, paint, out);
      case "path" -> out.add(figure(path(e.getAttribute("d")), paint));
      case "rect" -> {
        double x = attr(e, "x"), y = attr(e, "y"), w = attr(e, "width"), h = attr(e, "height");
        double rx = Math.min(e.hasAttribute("rx") ? attr(e, "rx") : attr(e, "ry"), w / 2);
        double ry = Math.min(e.hasAttribute("ry") ? attr(e, "ry") : rx, h / 2);
        out.add(figure(rx > 0 ? roundRect(x, y, w, h, rx, ry) : rect(x, y, w, h), paint));
      }
      case "circle" -> {
        double r = attr(e, "r");
        out.add(figure(ellipse(attr(e, "cx"), attr(e, "cy"), r, r), paint));
      }
      case "ellipse" ->
          out.add(
              figure(ellipse(attr(e, "cx"), attr(e, "cy"), attr(e, "rx"), attr(e, "ry")), paint));
      case "line" ->
          out.add(
              figure(
                  List.of(
                      new Segment.MoveTo(attr(e, "x1"), attr(e, "y1")),
                      new Segment.LineTo(attr(e, "x2"), attr(e, "y2"))),
                  paint));
      case "polyline", "polygon" -> {
        var n = numbers(e.getAttribute("points"));
        if (n.size() < 4 || n.size() % 2 != 0)
          throw new Unsupported(name + " needs at least two points");
        var path = new ArrayList<Segment>();
        path.add(new Segment.MoveTo(n.get(0), n.get(1)));
        for (int i = 2; i < n.size(); i += 2) path.add(new Segment.LineTo(n.get(i), n.get(i + 1)));
        if (name.equals("polygon")) path.add(new Segment.Close());
        out.add(figure(path, paint));
      }
      default -> throw new Unsupported("symbols do not support <" + name + ">");
    }
  }

  private static Figure figure(List<Segment> path, Paint paint) {
    return new Figure(path, paint.fill(), paint.stroke(), paint.width());
  }

  private static void checkAttributes(Element e) throws Unsupported {
    for (var forbidden : List.of("transform", "style", "class", "clip-path", "mask", "filter"))
      if (e.hasAttribute(forbidden))
        throw new Unsupported(name(e) + " uses " + forbidden + ", which symbols do not support");
  }

  private static Paint paint(Element e, Paint inherited) throws Unsupported {
    var fill = e.hasAttribute("fill") ? color(e.getAttribute("fill")) : inherited.fill();
    var stroke = e.hasAttribute("stroke") ? color(e.getAttribute("stroke")) : inherited.stroke();
    var width = e.hasAttribute("stroke-width") ? length(e, "stroke-width") : inherited.width();
    return new Paint(fill, stroke, width);
  }

  private static String color(String value) throws Unsupported {
    var v = value.strip().toLowerCase(Locale.ROOT);
    if (v.equals("none")) return null;
    if (v.equals("currentcolor")) return CURRENT_COLOR;
    if (v.matches("#[0-9a-f]{6}")) return v;
    if (v.matches("#[0-9a-f]{3}"))
      return "#"
          + v.charAt(1)
          + v.charAt(1)
          + v.charAt(2)
          + v.charAt(2)
          + v.charAt(3)
          + v.charAt(3);
    var named = NAMED.get(v);
    if (named != null) return named;
    throw new Unsupported("unsupported colour " + value);
  }

  private static double attr(Element e, String name) throws Unsupported {
    return length(e, name);
  }

  private static List<Double> numbers(String text) {
    var out = new ArrayList<Double>();
    var m = NUMBER.matcher(text);
    while (m.find()) out.add(Double.parseDouble(m.group()));
    return out;
  }

  private static List<Segment> rect(double x, double y, double w, double h) {
    return List.of(
        new Segment.MoveTo(x, y),
        new Segment.LineTo(x + w, y),
        new Segment.LineTo(x + w, y + h),
        new Segment.LineTo(x, y + h),
        new Segment.Close());
  }

  private static List<Segment> roundRect(
      double x, double y, double w, double h, double rx, double ry) {
    double kx = rx * KAPPA, ky = ry * KAPPA;
    return List.of(
        new Segment.MoveTo(x + rx, y),
        new Segment.LineTo(x + w - rx, y),
        new Segment.CubicTo(x + w - rx + kx, y, x + w, y + ry - ky, x + w, y + ry),
        new Segment.LineTo(x + w, y + h - ry),
        new Segment.CubicTo(x + w, y + h - ry + ky, x + w - rx + kx, y + h, x + w - rx, y + h),
        new Segment.LineTo(x + rx, y + h),
        new Segment.CubicTo(x + rx - kx, y + h, x, y + h - ry + ky, x, y + h - ry),
        new Segment.LineTo(x, y + ry),
        new Segment.CubicTo(x, y + ry - ky, x + rx - kx, y, x + rx, y),
        new Segment.Close());
  }

  /** An ellipse as four cubic curves, starting at its rightmost point. */
  public static List<Segment> ellipse(double cx, double cy, double rx, double ry) {
    double kx = rx * KAPPA, ky = ry * KAPPA;
    return List.of(
        new Segment.MoveTo(cx + rx, cy),
        new Segment.CubicTo(cx + rx, cy + ky, cx + kx, cy + ry, cx, cy + ry),
        new Segment.CubicTo(cx - kx, cy + ry, cx - rx, cy + ky, cx - rx, cy),
        new Segment.CubicTo(cx - rx, cy - ky, cx - kx, cy - ry, cx, cy - ry),
        new Segment.CubicTo(cx + kx, cy - ry, cx + rx, cy - ky, cx + rx, cy),
        new Segment.Close());
  }

  // ------------------------------------------------------------------ path data

  private static List<Segment> path(String d) throws Unsupported {
    var tokens = new PathTokens(d);
    var out = new ArrayList<Segment>();
    double x = 0, y = 0, startX = 0, startY = 0, lastCx = 0, lastCy = 0;
    char previous = ' ';
    char command = ' ';
    while (tokens.more()) {
      if (tokens.atCommand()) command = tokens.command();
      else if (command == ' ') throw new Unsupported("path data must start with a command");
      else if (command == 'M') command = 'L';
      else if (command == 'm') command = 'l';
      boolean rel = Character.isLowerCase(command);
      double ox = rel ? x : 0, oy = rel ? y : 0;
      switch (Character.toUpperCase(command)) {
        case 'M' -> {
          x = ox + tokens.number();
          y = oy + tokens.number();
          startX = x;
          startY = y;
          out.add(new Segment.MoveTo(x, y));
        }
        case 'L' -> {
          x = ox + tokens.number();
          y = oy + tokens.number();
          out.add(new Segment.LineTo(x, y));
        }
        case 'H' -> {
          x = ox + tokens.number();
          out.add(new Segment.LineTo(x, y));
        }
        case 'V' -> {
          y = oy + tokens.number();
          out.add(new Segment.LineTo(x, y));
        }
        case 'C' -> {
          double x1 = ox + tokens.number(), y1 = oy + tokens.number();
          double x2 = ox + tokens.number(), y2 = oy + tokens.number();
          x = ox + tokens.number();
          y = oy + tokens.number();
          out.add(new Segment.CubicTo(x1, y1, x2, y2, x, y));
          lastCx = x2;
          lastCy = y2;
        }
        case 'S' -> {
          boolean smooth = "CcSs".indexOf(previous) >= 0;
          double x1 = smooth ? 2 * x - lastCx : x, y1 = smooth ? 2 * y - lastCy : y;
          double x2 = ox + tokens.number(), y2 = oy + tokens.number();
          x = ox + tokens.number();
          y = oy + tokens.number();
          out.add(new Segment.CubicTo(x1, y1, x2, y2, x, y));
          lastCx = x2;
          lastCy = y2;
        }
        case 'Q' -> {
          double x1 = ox + tokens.number(), y1 = oy + tokens.number();
          x = ox + tokens.number();
          y = oy + tokens.number();
          out.add(new Segment.QuadTo(x1, y1, x, y));
          lastCx = x1;
          lastCy = y1;
        }
        case 'T' -> {
          boolean smooth = "QqTt".indexOf(previous) >= 0;
          double x1 = smooth ? 2 * x - lastCx : x, y1 = smooth ? 2 * y - lastCy : y;
          x = ox + tokens.number();
          y = oy + tokens.number();
          out.add(new Segment.QuadTo(x1, y1, x, y));
          lastCx = x1;
          lastCy = y1;
        }
        case 'A' -> {
          double rx = tokens.number(), ry = tokens.number(), angle = tokens.number();
          boolean large = tokens.flag(), sweep = tokens.flag();
          double ex = ox + tokens.number(), ey = oy + tokens.number();
          arc(out, x, y, rx, ry, angle, large, sweep, ex, ey);
          x = ex;
          y = ey;
        }
        case 'Z' -> {
          out.add(new Segment.Close());
          x = startX;
          y = startY;
        }
        default -> throw new Unsupported("unknown path command " + command);
      }
      previous = command;
      if (Character.toUpperCase(command) == 'Z') command = ' ';
    }
    if (out.isEmpty() || !(out.getFirst() instanceof Segment.MoveTo))
      throw new Unsupported("path data must start with a move");
    return out;
  }

  /** Converts an SVG arc (F.6 of SVG 1.1) to at most four cubic curves per quadrant. */
  private static void arc(
      List<Segment> out,
      double x1,
      double y1,
      double rx,
      double ry,
      double angle,
      boolean large,
      boolean sweep,
      double x2,
      double y2) {
    if (x1 == x2 && y1 == y2) return;
    rx = Math.abs(rx);
    ry = Math.abs(ry);
    if (rx == 0 || ry == 0) {
      out.add(new Segment.LineTo(x2, y2));
      return;
    }
    double phi = Math.toRadians(angle % 360), cos = Math.cos(phi), sin = Math.sin(phi);
    double dx = (x1 - x2) / 2, dy = (y1 - y2) / 2;
    double px = cos * dx + sin * dy, py = -sin * dx + cos * dy;
    double lambda = (px * px) / (rx * rx) + (py * py) / (ry * ry);
    if (lambda > 1) {
      rx *= Math.sqrt(lambda);
      ry *= Math.sqrt(lambda);
    }
    double num = rx * rx * ry * ry - rx * rx * py * py - ry * ry * px * px;
    double den = rx * rx * py * py + ry * ry * px * px;
    double coef = (large == sweep ? -1 : 1) * Math.sqrt(Math.max(0, num / den));
    double cxp = coef * rx * py / ry, cyp = -coef * ry * px / rx;
    double cx = cos * cxp - sin * cyp + (x1 + x2) / 2;
    double cy = sin * cxp + cos * cyp + (y1 + y2) / 2;
    double start = Math.atan2((py - cyp) / ry, (px - cxp) / rx);
    double end = Math.atan2((-py - cyp) / ry, (-px - cxp) / rx);
    double delta = end - start;
    if (sweep && delta < 0) delta += 2 * Math.PI;
    if (!sweep && delta > 0) delta -= 2 * Math.PI;
    int parts = (int) Math.ceil(Math.abs(delta) / (Math.PI / 2) - 1e-9);
    double step = delta / parts;
    double k = 4.0 / 3 * Math.tan(step / 4);
    double theta = start;
    for (int i = 0; i < parts; i++) {
      double c1 = Math.cos(theta), s1 = Math.sin(theta);
      double c2 = Math.cos(theta + step), s2 = Math.sin(theta + step);
      double[] p1 = point(cx, cy, rx, ry, cos, sin, c1 - k * s1, s1 + k * c1);
      double[] p2 = point(cx, cy, rx, ry, cos, sin, c2 + k * s2, s2 - k * c2);
      double[] p = i == parts - 1 ? new double[] {x2, y2} : point(cx, cy, rx, ry, cos, sin, c2, s2);
      out.add(new Segment.CubicTo(p1[0], p1[1], p2[0], p2[1], p[0], p[1]));
      theta += step;
    }
  }

  private static double[] point(
      double cx, double cy, double rx, double ry, double cos, double sin, double ux, double uy) {
    double x = rx * ux, y = ry * uy;
    return new double[] {cx + cos * x - sin * y, cy + sin * x + cos * y};
  }

  private static final class PathTokens {
    private final String d;
    private int at;

    PathTokens(String d) {
      this.d = d;
    }

    private void skip() {
      while (at < d.length() && (Character.isWhitespace(d.charAt(at)) || d.charAt(at) == ',')) at++;
    }

    boolean more() {
      skip();
      return at < d.length();
    }

    boolean atCommand() {
      skip();
      return at < d.length() && "MmLlHhVvCcSsQqTtAaZz".indexOf(d.charAt(at)) >= 0;
    }

    char command() {
      return d.charAt(at++);
    }

    double number() throws Unsupported {
      skip();
      var m = NUMBER.matcher(d);
      if (at >= d.length() || !m.find(at) || m.start() != at)
        throw new Unsupported("invalid path data at " + at);
      at = m.end();
      return Double.parseDouble(m.group());
    }

    boolean flag() throws Unsupported {
      skip();
      if (at < d.length() && (d.charAt(at) == '0' || d.charAt(at) == '1'))
        return d.charAt(at++) == '1';
      throw new Unsupported("invalid arc flag at " + at);
    }
  }
}
