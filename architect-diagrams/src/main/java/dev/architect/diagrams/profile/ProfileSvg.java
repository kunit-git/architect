package dev.architect.diagrams.profile;

import static dev.architect.diagrams.Svg.escape;
import static dev.architect.diagrams.Svg.num;

import dev.architect.diagrams.Colors;
import dev.architect.diagrams.TextMetrics;
import dev.architect.profiles.Notation;
import dev.architect.profiles.VectorSymbol.Segment;
import java.util.*;

/**
 * Writes a {@link ProfileScene} as a standalone SVG document: the same marks in the same order as
 * the desktop paints them, node text clipped to its node. Derived output, never read back. The same
 * scene always gives the same bytes (fixed number formatting and attribute order), so exports can
 * be compared in reviews. Each view is a group with its accessibility label as its title.
 */
public final class ProfileSvg {
  private ProfileSvg() {}

  public static String write(ProfileScene scene) {
    var area = scene.exportBounds();
    var title = scene.diagram() == null ? "Diagram" : scene.diagram().name();
    var svg = new StringBuilder();
    svg.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
    svg.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"")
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
    scene
        .diagramFrame()
        .ifPresent(
            frame -> {
              svg.append("  <g role=\"img\">\n");
              svg.append("    <title>").append(escape(frame.heading())).append("</title>\n");
              for (var m : frame.marks()) mark(svg, m, "    ");
              svg.append("  </g>\n");
            });
    for (var node : scene.nodes()) {
      var b = node.bounds();
      svg.append("  <g id=\"").append(node.id()).append("\" role=\"img\">\n");
      svg.append("    <title>").append(escape(node.accessibility())).append("</title>\n");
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
      var labels = new ArrayList<Mark.Label>();
      for (var m : node.marks()) {
        if (m instanceof Mark.Label l) labels.add(l);
        else mark(svg, m, "    ");
      }
      if (!labels.isEmpty()) {
        svg.append("    <g clip-path=\"url(#clip-").append(node.id()).append(")\">\n");
        for (var l : labels)
          mark(svg, l.fitted(b, TextMetrics.textWidth(l.text()), ProfileScene.PADDING), "      ");
        svg.append("    </g>\n");
      }
      for (var m : node.outside()) mark(svg, m, "    ");
      svg.append("  </g>\n");
    }
    for (var edge : scene.edges()) {
      svg.append("  <g id=\"").append(edge.id()).append("\" role=\"img\">\n");
      svg.append("    <title>").append(escape(edge.accessibility())).append("</title>\n");
      for (var m : edge.marks()) mark(svg, m, "    ");
      svg.append("  </g>\n");
    }
    svg.append("</svg>\n");
    return svg.toString();
  }

  private static void mark(StringBuilder svg, Mark mark, String indent) {
    switch (mark) {
      case Mark.Outline o -> {
        svg.append(indent).append("<path d=\"").append(path(o.path())).append("\" fill=\"");
        svg.append(o.fill() == null ? "none" : o.fill());
        svg.append("\" stroke=\"").append(o.stroke() == null ? "none" : o.stroke()).append('"');
        if (o.stroke() != null && o.width() != 1)
          svg.append(" stroke-width=\"").append(num(o.width())).append('"');
        dash(svg, o.line());
        svg.append("/>\n");
      }
      case Mark.Polyline p -> {
        svg.append(indent).append("<polyline points=\"");
        var points = new StringJoiner(" ");
        for (var pt : p.points()) points.add(num(pt.x()) + "," + num(pt.y()));
        svg.append(points).append("\" fill=\"none\" stroke=\"").append(p.stroke()).append('"');
        dash(svg, p.line());
        svg.append("/>\n");
      }
      case Mark.Label l -> {
        svg.append(indent)
            .append("<text x=\"")
            .append(num(l.baseline().x()))
            .append("\" y=\"")
            .append(num(l.baseline().y()))
            .append('"');
        if (l.anchor() != Mark.Anchor.START)
          svg.append(" text-anchor=\"").append(l.anchor().svg()).append('"');
        if (l.style() == Notation.TextStyle.BOLD || l.style() == Notation.TextStyle.BOLD_ITALIC)
          svg.append(" font-weight=\"bold\"");
        if (l.style() == Notation.TextStyle.ITALIC || l.style() == Notation.TextStyle.BOLD_ITALIC)
          svg.append(" font-style=\"italic\"");
        if (l.style() == Notation.TextStyle.UNDERLINE) svg.append(" text-decoration=\"underline\"");
        svg.append(" fill=\"")
            .append(l.color() == null ? Colors.TEXT : l.color())
            .append("\">")
            .append(escape(l.text()))
            .append("</text>\n");
      }
      case Mark.Image i -> {
        var b = i.bounds();
        svg.append(indent)
            .append("<image x=\"")
            .append(num(b.x()))
            .append("\" y=\"")
            .append(num(b.y()))
            .append("\" width=\"")
            .append(num(b.width()))
            .append("\" height=\"")
            .append(num(b.height()))
            .append("\" href=\"data:image/png;base64,")
            .append(Base64.getEncoder().encodeToString(i.png()))
            .append("\"/>\n");
      }
    }
  }

  private static void dash(StringBuilder svg, Notation.LineStyle line) {
    var dashes = dashes(line);
    if (dashes.length == 0) return;
    var pattern = new StringJoiner(" ");
    for (var d : dashes) pattern.add(num(d));
    svg.append(" stroke-dasharray=\"").append(pattern).append('"');
  }

  static String path(List<Segment> path) {
    var out = new StringJoiner(" ");
    for (var s : path)
      out.add(
          switch (s) {
            case Segment.MoveTo m -> "M" + pt(m.x(), m.y());
            case Segment.LineTo l -> "L" + pt(l.x(), l.y());
            case Segment.CubicTo c ->
                "C" + pt(c.x1(), c.y1()) + " " + pt(c.x2(), c.y2()) + " " + pt(c.x(), c.y());
            case Segment.QuadTo q -> "Q" + pt(q.x1(), q.y1()) + " " + pt(q.x(), q.y());
            case Segment.Close c -> "Z";
          });
    return out.toString();
  }

  private static String pt(double x, double y) {
    return num(x) + "," + num(y);
  }

  /** Dash pattern lengths of a line style, shared with the Java2D painter; empty for solid. */
  public static float[] dashes(Notation.LineStyle line) {
    return switch (line) {
      case DASHED -> new float[] {6, 4};
      case DOTTED -> new float[] {2, 3};
      case SOLID, NONE -> new float[0];
    };
  }
}
