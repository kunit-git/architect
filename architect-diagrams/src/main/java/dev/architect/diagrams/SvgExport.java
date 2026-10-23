package dev.architect.diagrams;

import dev.architect.diagrams.EdgeNotation.Decoration;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/**
 * Writes a scene as a standalone SVG document. The export is derived output: it is not read back
 * and never affects native persistence. The same scene always produces the same bytes (fixed number
 * formatting, paint order and attribute order), so exports can be compared in reviews.
 */
public final class SvgExport {
  /** Space around the drawing, in diagram units. */
  public static final double MARGIN = 20;

  private SvgExport() {}

  public static String write(DiagramScene scene) {
    var extent = scene.extent();
    var area = extent == null ? new Rect(0, 0, 200, 100) : extent.grow(MARGIN);
    var title = scene.diagram() == null ? "Diagram" : scene.diagram().name();
    var svg = new StringBuilder();
    svg.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
    svg.append("<svg xmlns=\"http://www.w3.org/2000/svg\"")
        .append(" width=\"")
        .append(num(area.width()))
        .append("\" height=\"")
        .append(num(area.height()))
        .append("\" viewBox=\"")
        .append(num(area.x()))
        .append(' ')
        .append(num(area.y()))
        .append(' ')
        .append(num(area.width()))
        .append(' ')
        .append(num(area.height()))
        .append("\" font-family=\"sans-serif\" font-size=\"12\">\n");
    svg.append("  <title>").append(escape(title)).append("</title>\n");
    svg.append("  <rect x=\"")
        .append(num(area.x()))
        .append("\" y=\"")
        .append(num(area.y()))
        .append("\" width=\"")
        .append(num(area.width()))
        .append("\" height=\"")
        .append(num(area.height()))
        .append("\" fill=\"")
        .append(Colors.CANVAS)
        .append("\"/>\n");
    for (var node : scene.nodes()) node(svg, node, scene.layout(node), scene.glyphs(node.id()));
    for (var edge : scene.edges()) edge(svg, edge, scene.glyphs(edge.id()));
    svg.append("</svg>\n");
    return svg.toString();
  }

  private static void node(
      StringBuilder svg, DiagramScene.NodeShape node, NodeLayout layout, List<Glyph> glyphs) {
    var fill = Colors.fill(node);
    var line = Colors.line(node.style());
    var text = Colors.text(node.style());
    var dashed = node.content().shape().isDashed();
    svg.append("  <g id=\"").append(node.id()).append("\">\n");
    var shape = node.content().shape();
    if (layout.isPackage()) rect(svg, layout.tab(), fill, line, false);
    if (shape == NodeContent.Shape.USE_CASE) ellipse(svg, layout.body(), fill, line);
    else if (shape.isRounded())
      roundRect(svg, layout.body(), NodeLayout.cornerRadius(layout.body(), shape), fill, line);
    else if (shape.hasOutline()) rect(svg, layout.body(), fill, line, dashed);
    var b = node.bounds();
    svg.append("    <clipPath id=\"clip-")
        .append(node.id())
        .append("\"><rect x=\"")
        .append(num(b.x()))
        .append("\" y=\"")
        .append(num(b.y()))
        .append("\" width=\"")
        .append(num(b.width()))
        .append("\" height=\"")
        .append(num(b.height()))
        .append("\"/></clipPath>\n");
    for (var y : layout.separators()) {
      var span = NodeLayout.separatorSpan(b, shape, y);
      svg.append("    <line x1=\"")
          .append(num(span[0]))
          .append("\" y1=\"")
          .append(num(y))
          .append("\" x2=\"")
          .append(num(span[1]))
          .append("\" y2=\"")
          .append(num(y))
          .append("\" stroke=\"")
          .append(line)
          .append("\"/>\n");
    }
    // Port and actor names are written outside their shapes.
    boolean port = shape.labelledOutside();
    for (var t : layout.texts()) {
      svg.append("    <text x=\"").append(num(t.x())).append("\" y=\"").append(num(t.baseline()));
      svg.append("\" fill=\"").append(text).append('"');
      if (t.anchor() == NodeLayout.Anchor.MIDDLE) svg.append(" text-anchor=\"middle\"");
      if (t.anchor() == NodeLayout.Anchor.END) svg.append(" text-anchor=\"end\"");
      if (t.bold()) svg.append(" font-weight=\"bold\"");
      if (t.italic()) svg.append(" font-style=\"italic\"");
      if (t.underline()) svg.append(" text-decoration=\"underline\"");
      if (!port) svg.append(" clip-path=\"url(#clip-").append(node.id()).append(")\"");
      svg.append('>').append(escape(t.text())).append("</text>\n");
    }
    glyphs(svg, glyphs, fill, line, text);
    svg.append("  </g>\n");
  }

  private static void glyphs(
      StringBuilder svg, List<Glyph> glyphs, String fill, String line, String text) {
    for (var glyph : glyphs)
      switch (glyph) {
        case Glyph.Polyline p ->
            svg.append("    <polyline points=\"")
                .append(points(p.points()))
                .append("\" fill=\"none\" stroke=\"")
                .append(line)
                .append("\"/>\n");
        case Glyph.Dashed d ->
            svg.append("    <polyline points=\"")
                .append(points(d.points()))
                .append("\" fill=\"none\" stroke=\"")
                .append(line)
                .append("\" stroke-dasharray=\"6 4\"/>\n");
        case Glyph.Circle c ->
            svg.append("    <circle cx=\"")
                .append(num(c.center().x()))
                .append("\" cy=\"")
                .append(num(c.center().y()))
                .append("\" r=\"")
                .append(num(c.radius()))
                .append("\" fill=\"")
                .append(Colors.CANVAS)
                .append("\" stroke=\"")
                .append(line)
                .append("\"/>\n");
        case Glyph.Box b -> rect(svg, b.bounds(), fill, line, false);
        case Glyph.Disc d ->
            svg.append("    <circle cx=\"")
                .append(num(d.center().x()))
                .append("\" cy=\"")
                .append(num(d.center().y()))
                .append("\" r=\"")
                .append(num(d.radius()))
                .append("\" fill=\"")
                .append(line)
                .append("\"/>\n");
        case Glyph.Bar b ->
            svg.append("    <rect x=\"")
                .append(num(b.bounds().x()))
                .append("\" y=\"")
                .append(num(b.bounds().y()))
                .append("\" width=\"")
                .append(num(b.bounds().width()))
                .append("\" height=\"")
                .append(num(b.bounds().height()))
                .append("\" fill=\"")
                .append(line)
                .append("\"/>\n");
        case Glyph.Polygon p ->
            svg.append("    <polygon points=\"")
                .append(points(p.points()))
                .append("\" fill=\"")
                .append(fill)
                .append("\" stroke=\"")
                .append(line)
                .append("\"/>\n");
        case Glyph.Text t -> {
          var anchor =
              switch (t.anchor()) {
                case START -> "start";
                case MIDDLE -> "middle";
                case END -> "end";
              };
          label(svg, List.of(t.text()), t.baseline(), anchor, text);
        }
      }
  }

  private static void rect(StringBuilder svg, Rect r, String fill, String line, boolean dashed) {
    svg.append("    <rect x=\"")
        .append(num(r.x()))
        .append("\" y=\"")
        .append(num(r.y()))
        .append("\" width=\"")
        .append(num(r.width()))
        .append("\" height=\"")
        .append(num(r.height()))
        .append("\" fill=\"")
        .append(fill)
        .append("\" stroke=\"")
        .append(line)
        .append('"');
    if (dashed) svg.append(" stroke-dasharray=\"6 4\"");
    svg.append("/>\n");
  }

  private static void roundRect(
      StringBuilder svg, Rect r, double radius, String fill, String line) {
    svg.append("    <rect x=\"")
        .append(num(r.x()))
        .append("\" y=\"")
        .append(num(r.y()))
        .append("\" width=\"")
        .append(num(r.width()))
        .append("\" height=\"")
        .append(num(r.height()))
        .append("\" rx=\"")
        .append(num(radius))
        .append("\" fill=\"")
        .append(fill)
        .append("\" stroke=\"")
        .append(line)
        .append("\"/>\n");
  }

  private static void ellipse(StringBuilder svg, Rect r, String fill, String line) {
    svg.append("    <ellipse cx=\"")
        .append(num(r.x() + r.width() / 2))
        .append("\" cy=\"")
        .append(num(r.y() + r.height() / 2))
        .append("\" rx=\"")
        .append(num(r.width() / 2))
        .append("\" ry=\"")
        .append(num(r.height() / 2))
        .append("\" fill=\"")
        .append(fill)
        .append("\" stroke=\"")
        .append(line)
        .append("\"/>\n");
  }

  private static void edge(StringBuilder svg, DiagramScene.EdgeShape edge, List<Glyph> glyphs) {
    var path = edge.path();
    var notation = edge.notation();
    var line = Colors.line(edge.style());
    var text = Colors.text(edge.style());
    svg.append("  <g id=\"").append(edge.id()).append("\">\n");
    svg.append("    <polyline points=\"").append(points(path)).append("\" fill=\"none\" stroke=\"");
    svg.append(line).append('"');
    if (notation.dashed()) svg.append(" stroke-dasharray=\"6 4\"");
    svg.append("/>\n");
    decoration(svg, notation.source(), path.get(0), path.get(1), line);
    decoration(svg, notation.target(), path.getLast(), path.get(path.size() - 2), line);
    if (!notation.label().isEmpty()) {
      label(svg, List.of(notation.label()), Routing.labelPoint(path, notation), "middle", text);
    }
    endLabels(svg, notation.sourceLabels(), path.get(0), path.get(1), text);
    endLabels(svg, notation.targetLabels(), path.getLast(), path.get(path.size() - 2), text);
    glyphs(svg, glyphs, Colors.CANVAS, line, text);
    svg.append("  </g>\n");
  }

  private static void endLabels(
      StringBuilder svg, List<String> labels, Pt end, Pt next, String color) {
    for (var label : Routing.endLabels(labels, end, next))
      label(svg, List.of(label.text()), label.baseline(), "middle", color);
  }

  private static void label(
      StringBuilder svg, List<String> lines, Pt at, String anchor, String color) {
    double y = at.y() - (lines.size() - 1) * Notation.LINE_HEIGHT;
    for (var line : lines) {
      svg.append("    <text x=\"")
          .append(num(at.x()))
          .append("\" y=\"")
          .append(num(y))
          .append("\" fill=\"")
          .append(color)
          .append("\" text-anchor=\"")
          .append(anchor)
          .append("\">")
          .append(escape(line))
          .append("</text>\n");
      y += Notation.LINE_HEIGHT;
    }
  }

  private static void decoration(
      StringBuilder svg, Decoration decoration, Pt tip, Pt from, String line) {
    var outline = Routing.decoration(decoration, tip, from);
    if (outline.isEmpty()) return;
    if (decoration == Decoration.OPEN_ARROW) {
      svg.append("    <polyline points=\"")
          .append(points(outline))
          .append("\" fill=\"none\" stroke=\"")
          .append(line)
          .append("\"/>\n");
      return;
    }
    var fill =
        decoration == Decoration.FILLED_DIAMOND || decoration == Decoration.FILLED_ARROW
            ? line
            : Colors.CANVAS;
    svg.append("    <polygon points=\"")
        .append(points(outline))
        .append("\" fill=\"")
        .append(fill)
        .append("\" stroke=\"")
        .append(line)
        .append("\"/>\n");
  }

  private static String points(List<Pt> points) {
    var out = new StringJoiner(" ");
    for (var p : points) out.add(num(p.x()) + "," + num(p.y()));
    return out.toString();
  }

  /** Two decimals, half-even, without trailing zeros or negative zero. */
  static String num(double value) {
    var d = BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_EVEN).stripTrailingZeros();
    if (d.signum() == 0) return "0";
    return d.scale() < 0 ? d.setScale(0).toPlainString() : d.toPlainString();
  }

  static String escape(String text) {
    var out = new StringBuilder(text.length());
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      switch (c) {
        case '<' -> out.append("&lt;");
        case '>' -> out.append("&gt;");
        case '&' -> out.append("&amp;");
        case '"' -> out.append("&quot;");
        default -> {
          // Control characters are not allowed in XML 1.0.
          if (c < 0x20 && c != '\t' && c != '\n') out.append('�');
          else out.append(c);
        }
      }
    }
    return out.toString();
  }
}
