import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.imageio.ImageIO;

/** Development-only vector artwork and raster export. Run: java scripts/GenerateBrandAssets.java */
public class GenerateBrandAssets {
  static final Color NAVY = new Color(0x142D42);
  static final Color TEAL = new Color(0x43D9C3);
  static final Color WHITE = new Color(0xF4FAFC);
  static final Path OUTPUT = Path.of("architect-desktop/src/main/resources/dev/architect/desktop/brand");

  record Ink(Shape shape, Color color) {}

  public static void main(String[] args) throws Exception {
    Files.createDirectories(OUTPUT);
    var icon = icon();
    svg("architect-icon.svg", 512, 512, icon);
    for (int size : new int[] {16, 24, 32, 48, 64, 128, 256, 512, 1024})
      png("architect-icon-" + size + ".png", icon, 512, 512, size, size);
    for (boolean light : new boolean[] {false, true}) {
      String name = light ? "architect-logo-light" : "architect-logo";
      var logo = logo(light ? WHITE : NAVY);
      svg(name + ".svg", 680, 160, logo);
      png(name + ".png", logo, 680, 160, 680, 160);
      png(name + "@2x.png", logo, 680, 160, 1360, 320);
    }
    var mono = new ArrayList<Ink>();
    for (var ink : symbol()) mono.add(new Ink(ink.shape(), NAVY));
    svg("architect-mark.svg", 512, 512, mono);
    preview();
  }

  static List<Ink> symbol() {
    var result = new ArrayList<Ink>();
    // The compass opens into the two sides of A. One leg ends in a needle;
    // the other has the broad, sharpened end of a drafting pencil.
    var legs = new Area(polygon(242, 144, 266, 158, 165, 362, 143, 350));
    legs.add(new Area(polygon(246, 158, 270, 144, 369, 350, 347, 362)));
    legs.add(new Area(polygon(147, 348, 161, 356, 128, 410)));
    legs.add(new Area(polygon(347, 362, 369, 350, 384, 410)));
    legs.subtract(new Area(new Ellipse2D.Double(226, 120, 60, 60)));
    // A small separation keeps the ruler distinct where it overlaps the legs.
    legs.subtract(new Area(new Rectangle2D.Double(154, 268, 204, 50)));
    result.add(new Ink(legs, WHITE));
    result.add(new Ink(new RoundRectangle2D.Double(244, 82, 24, 46, 10, 10), TEAL));
    var hinge = new Area(new Ellipse2D.Double(226, 120, 60, 60));
    hinge.subtract(new Area(new Ellipse2D.Double(246, 140, 20, 20)));
    result.add(new Ink(hinge, WHITE));

    // Graduations are actual cutouts, so they survive monochrome export too.
    var ruler = new Area(new RoundRectangle2D.Double(158, 272, 196, 42, 6, 6));
    for (int i = 0; i < 7; i++) {
      double height = i % 2 == 0 ? 19 : 11;
      ruler.subtract(new Area(new Rectangle2D.Double(181 + i * 24, 272, 6, height)));
    }
    result.add(new Ink(ruler, TEAL));
    return result;
  }

  static Shape polygon(double... points) {
    var path = new Path2D.Double();
    path.moveTo(points[0], points[1]);
    for (int i = 2; i < points.length; i += 2) path.lineTo(points[i], points[i + 1]);
    path.closePath();
    return path;
  }

  static List<Ink> icon() {
    var result = new ArrayList<Ink>();
    result.add(new Ink(new RoundRectangle2D.Double(16, 16, 480, 480, 108, 108), NAVY));
    result.addAll(symbol());
    return result;
  }

  /** Original geometric lettering, outlined in the exports; no font dependency or font files. */
  static List<Ink> logo(Color color) {
    var result = new ArrayList<Ink>();
    var iconTransform = new AffineTransform();
    iconTransform.translate(8, 16);
    iconTransform.scale(.25, .25);
    for (var ink : icon())
      result.add(new Ink(iconTransform.createTransformedShape(ink.shape()), ink.color()));
    double x = 172;
    for (char letter : "Architect".toCharArray()) {
      var p = new Path2D.Double();
      double advance;
      switch (letter) {
        case 'A' -> {
          p.moveTo(4, 64); p.lineTo(23, 16); p.lineTo(42, 64);
          p.moveTo(11, 47); p.lineTo(35, 47);
          advance = 51;
        }
        case 'r' -> {
          p.moveTo(6, 64); p.lineTo(6, 30);
          p.moveTo(6, 42); p.curveTo(7, 31, 17, 27, 25, 30);
          advance = 31;
        }
        case 'c' -> {
          p.moveTo(33, 34); p.curveTo(23, 23, 6, 29, 6, 47);
          p.curveTo(6, 65, 23, 71, 33, 60);
          advance = 41;
        }
        case 'h' -> {
          p.moveTo(6, 16); p.lineTo(6, 64);
          p.moveTo(6, 44); p.curveTo(6, 24, 34, 24, 34, 44); p.lineTo(34, 64);
          advance = 44;
        }
        case 'i' -> {
          p.moveTo(8, 32); p.lineTo(8, 64);
          p.moveTo(8, 18); p.lineTo(8, 19);
          advance = 22;
        }
        case 't' -> {
          p.moveTo(12, 19); p.lineTo(12, 53); p.quadTo(12, 67, 25, 62);
          p.moveTo(3, 31); p.lineTo(25, 31);
          advance = 31;
        }
        case 'e' -> {
          p.moveTo(6, 46); p.lineTo(34, 46);
          p.curveTo(34, 22, 6, 23, 6, 46); p.curveTo(6, 66, 23, 70, 34, 60);
          advance = 42;
        }
        default -> throw new IllegalArgumentException("Unknown letter: " + letter);
      }
      var transform = new AffineTransform();
      transform.translate(x, 20);
      transform.scale(1.5, 1.5);
      result.add(new Ink(transform.createTransformedShape(stroke(p, color, 6).shape()), color));
      x += advance * 1.5;
    }
    return result;
  }

  static Ink stroke(Shape path, Color color, float width) {
    return new Ink(new BasicStroke(width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        .createStrokedShape(path), color);
  }

  static void paint(Graphics2D g, List<Ink> artwork) {
    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
    for (var ink : artwork) { g.setColor(ink.color()); g.fill(ink.shape()); }
  }

  static void png(String name, List<Ink> artwork, int w, int h, int outW, int outH) throws Exception {
    // Supersampling preserves the compass silhouette at taskbar sizes.
    var large = new BufferedImage(outW * 4, outH * 4, BufferedImage.TYPE_INT_ARGB);
    var g = large.createGraphics();
    g.scale(outW * 4.0 / w, outH * 4.0 / h);
    paint(g, artwork);
    g.dispose();
    var image = new BufferedImage(outW, outH, BufferedImage.TYPE_INT_ARGB);
    g = image.createGraphics();
    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
    g.drawImage(large, 0, 0, outW, outH, null);
    g.dispose();
    ImageIO.write(image, "png", OUTPUT.resolve(name).toFile());
  }

  static void svg(String name, int width, int height, List<Ink> artwork) throws Exception {
    var svg = new StringBuilder("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 "
        + width + " " + height + "\" role=\"img\" aria-labelledby=\"title\">\n"
        + "  <title id=\"title\">Architect</title>\n");
    double[] c = new double[6];
    for (var ink : artwork) {
      svg.append("  <path fill=\"").append(String.format(Locale.ROOT, "#%06x", ink.color().getRGB() & 0xffffff))
          .append("\" d=\"");
      for (var it = ink.shape().getPathIterator(null); !it.isDone(); it.next()) {
        int type = it.currentSegment(c);
        svg.append("MLQCZ".charAt(type));
        int count = switch (type) { case 0, 1 -> 2; case 2 -> 4; case 3 -> 6; default -> 0; };
        for (int i = 0; i < count; i++) svg.append(String.format(Locale.ROOT, "%.3f ", c[i]));
      }
      svg.append("\"/>\n");
    }
    Files.writeString(OUTPUT.resolve(name), svg.append("</svg>\n"));
  }

  static void preview() throws Exception {
    var image = new BufferedImage(1200, 800, BufferedImage.TYPE_INT_RGB);
    var g = image.createGraphics();
    g.setColor(new Color(0xEFF3F5)); g.fillRect(0, 0, 1200, 800);
    g.setColor(NAVY); g.fillRect(0, 400, 1200, 400);
    g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 15));
    g.setColor(NAVY); g.drawString("ARCHITECT  /  VISUAL IDENTITY", 56, 54);
    var light = (Graphics2D) g.create(); light.translate(48, 140); paint(light, logo(NAVY)); light.dispose();
    var dark = (Graphics2D) g.create(); dark.translate(48, 510); paint(dark, logo(WHITE)); dark.dispose();
    var big = (Graphics2D) g.create(); big.translate(900, 124); big.scale(.45, .45); paint(big, icon()); big.dispose();
    g.setColor(WHITE); g.drawString("APPLICATION ICON  /  ACTUAL PIXEL SIZES", 870, 475);
    int x = 870;
    for (int size : new int[] {16, 24, 32, 48, 64}) {
      g.drawImage(ImageIO.read(OUTPUT.resolve("architect-icon-" + size + ".png").toFile()), x, 520, null);
      g.drawString(Integer.toString(size), x, 614); x += size + 16;
    }
    g.setColor(new Color(0xAEC1CC)); g.drawString("Connected models. Clear structure.", 60, 732);
    g.dispose();
    Files.createDirectories(Path.of("docs/brand"));
    ImageIO.write(image, "png", Path.of("docs/brand/preview.png").toFile());
  }
}
