package dev.architect.profiles;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.profiles.VectorSymbol.Segment;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;

/** Static SVG symbols are reduced to absolute outlines, and what cannot be drawn is reported. */
class VectorSymbolTest {
  private static VectorSymbol.Parsed parse(String svg) {
    return VectorSymbol.parse(svg.getBytes(StandardCharsets.UTF_8));
  }

  @Test
  void rootPaintIsInheritedAndChildrenCanOverrideIt() {
    var parsed =
        parse(
            "<svg viewBox='0 0 10 10' fill='none' stroke='red' stroke-width='2'>"
                + "<g><rect width='10' height='10'/><circle r='2' fill='blue' stroke='none'/></g></svg>");
    assertTrue(parsed.ok(), parsed.problem());
    var rectangle = parsed.symbol().figures().getFirst();
    assertNull(rectangle.fill());
    assertEquals("#ff0000", rectangle.stroke());
    assertEquals(2, rectangle.strokeWidth());
    var circle = parsed.symbol().figures().getLast();
    assertEquals("#0000ff", circle.fill());
    assertNull(circle.stroke());
    assertFalse(
        parse(
                "<svg viewBox='0 0 10 10' transform='rotate(45)'>"
                    + "<rect width='10' height='10'/></svg>")
            .ok());
  }

  @Test
  void relativePathDataArcsAndShapesBecomeAbsoluteOutlines() {
    var parsed =
        parse(
            "<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 20 10'>"
                + "<title>t</title>"
                + "<g stroke='#333' fill='none'>"
                + "<path d='M2 2 h4 v4 l-4 0 z'/>"
                + "<path d='M10 5 a3 3 0 0 1 6 0' stroke-width='2'/>"
                + "<circle cx='18' cy='2' r='1' fill='currentColor'/>"
                + "</g></svg>");
    assertTrue(parsed.ok(), parsed.problem());
    var s = parsed.symbol();
    assertEquals(20, s.width());
    assertEquals(3, s.figures().size());
    var square = s.figures().getFirst();
    assertEquals(
        List.of(
            new Segment.MoveTo(2, 2),
            new Segment.LineTo(6, 2),
            new Segment.LineTo(6, 6),
            new Segment.LineTo(2, 6),
            new Segment.Close()),
        square.path());
    assertNull(square.fill());
    assertEquals("#333333", square.stroke());
    var arc = s.figures().get(1);
    assertEquals(2, arc.strokeWidth());
    var end = (Segment.CubicTo) arc.path().getLast();
    assertEquals(16, end.x(), 1e-9);
    assertEquals(5, end.y(), 1e-9);
    assertEquals(2, arc.path().size() - 1, "a half circle is two quarter curves");
    assertEquals(VectorSymbol.CURRENT_COLOR, s.figures().get(2).fill());

    var placed = s.fit(100, 100, 40, 40);
    var moved = (Segment.MoveTo) placed.figures().getFirst().path().getFirst();
    assertEquals(104, moved.x(), 1e-9, "scaled by 2, centred vertically");
    assertEquals(114, moved.y(), 1e-9);
    assertEquals(4, placed.figures().get(1).strokeWidth(), 1e-9);
  }

  @Test
  void unsupportedContentIsReportedNotDrawnDifferently() {
    for (var svg :
        List.of(
            "<svg viewBox='0 0 1 1'><text>x</text></svg>",
            "<svg viewBox='0 0 1 1'><rect width='1' height='1' transform='rotate(4)'/></svg>",
            "<svg viewBox='0 0 1 1'><rect width='1' height='1' fill='url(#g)'/></svg>",
            "<svg><rect width='1' height='1'/></svg>",
            "<svg viewBox='0 0 1 1'><path d='L 1 1'/></svg>",
            "<div/>",
            "<svg")) assertFalse(parse(svg).ok(), svg);
  }

  @Test
  void theCompilerRejectsASymbolThatCannotBeDrawn() throws Exception {
    var files = new TreeMap<String, byte[]>();
    try (var walk = java.nio.file.Files.walk(Fixtures.SERVICES_DIR)) {
      for (var p : walk.filter(java.nio.file.Files::isRegularFile).toList())
        files.put(
            Fixtures.SERVICES_DIR.relativize(p).toString().replace('\\', '/'),
            java.nio.file.Files.readAllBytes(p));
    }
    files.put(
        "assets/cloud.svg",
        "<svg viewBox='0 0 1 1'><text>cloud</text></svg>".getBytes(StandardCharsets.UTF_8));
    var read = ProfilePackage.of(files, false, "test");
    assertTrue(read.ok(), read.problems().toString());
    var loaded = Profiles.compile(read.profilePackage(), Repository.empty(), Capabilities.none());
    assertEquals(
        List.of("UNSUPPORTED_SYMBOL"),
        loaded.problems().stream().map(d -> d.code()).toList(),
        loaded.problems().toString());
  }
}
