package dev.architect.diagrams.profile;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import javax.imageio.ImageIO;

/**
 * The black-and-white drawing of a diagram ({@link
 * dev.architect.model.generic.Diagram#monochrome}): every line and text is black, a light fill is
 * white and a dark fill (a bar, a dot, a filled arrowhead) is black, and packaged images are drawn
 * in grey. Shapes keep their outlines, so nothing that was told apart by colour alone disappears.
 */
final class Monochrome {
  static final String BLACK = "#000000";
  static final String WHITE = "#ffffff";

  private Monochrome() {}

  /** {@code marks} drawn in black and white. */
  static List<Mark> of(List<Mark> marks) {
    return marks.stream().map(Monochrome::of).toList();
  }

  static Mark of(Mark mark) {
    return switch (mark) {
      case Mark.Outline o ->
          new Mark.Outline(o.path(), fill(o.fill()), ink(o.stroke()), o.line(), o.width());
      case Mark.Polyline p -> new Mark.Polyline(p.points(), ink(p.stroke()), p.line());
      case Mark.Label l -> label(l);
      case Mark.Image i -> new Mark.Image(i.bounds(), grey(i.png()));
    };
  }

  static Mark.Label label(Mark.Label l) {
    return new Mark.Label(l.text(), l.baseline(), l.anchor(), l.style(), BLACK);
  }

  /** A line or text colour: black, or null (not painted) when it was null. */
  static String ink(String colour) {
    return colour == null ? null : BLACK;
  }

  /** A fill: black when it is dark, white when it is light, null when it was null. */
  static String fill(String colour) {
    if (colour == null) return null;
    return luminance(colour) < 0.18 ? BLACK : WHITE;
  }

  /** The relative luminance (WCAG 2) of {@code #rrggbb}; an unreadable colour counts as light. */
  static double luminance(String colour) {
    var hex = colour.toLowerCase(Locale.ROOT);
    if (!hex.matches("#[0-9a-f]{6}")) return 1;
    double r = channel(Integer.parseInt(hex.substring(1, 3), 16));
    double g = channel(Integer.parseInt(hex.substring(3, 5), 16));
    double b = channel(Integer.parseInt(hex.substring(5, 7), 16));
    return 0.2126 * r + 0.7152 * g + 0.0722 * b;
  }

  private static double channel(int value) {
    double c = value / 255.0;
    return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
  }

  /** {@code png} in shades of grey with its transparency kept; unchanged if it cannot be read. */
  static byte[] grey(byte[] png) {
    try {
      var image = ImageIO.read(new ByteArrayInputStream(png));
      if (image == null) return png;
      var out = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_ARGB);
      for (int y = 0; y < image.getHeight(); y++)
        for (int x = 0; x < image.getWidth(); x++) {
          int argb = image.getRGB(x, y);
          int r = argb >> 16 & 0xff, g = argb >> 8 & 0xff, b = argb & 0xff;
          int v = (int) Math.round(0.2126 * r + 0.7152 * g + 0.0722 * b);
          out.setRGB(x, y, argb & 0xff000000 | v << 16 | v << 8 | v);
        }
      var bytes = new ByteArrayOutputStream();
      ImageIO.write(out, "png", bytes);
      return bytes.toByteArray();
    } catch (IOException e) {
      return png;
    }
  }
}
