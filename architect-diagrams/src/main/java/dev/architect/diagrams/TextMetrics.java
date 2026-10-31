package dev.architect.diagrams;

/**
 * Text size estimates at the diagram font size (12 px), shared by the scene layout and the
 * exporters so that layout, screen and SVG agree without a font.
 */
public final class TextMetrics {
  /** Estimated advance of one character. */
  public static final double CHAR_WIDTH = 7;

  /** Estimated advance of one wide (CJK) character. */
  public static final double WIDE_CHAR_WIDTH = 12;

  public static final double LINE_HEIGHT = 16;

  private TextMetrics() {}

  /** Estimated width: wide (CJK) characters count as {@link #WIDE_CHAR_WIDTH}. */
  public static double textWidth(String text) {
    return text.codePoints().mapToDouble(cp -> isWide(cp) ? WIDE_CHAR_WIDTH : CHAR_WIDTH).sum();
  }

  /**
   * {@code text} broken into lines no wider than {@code width}: each of its lines a paragraph,
   * wrapped at spaces, a word wider than {@code width} broken where it overflows. An empty
   * paragraph stays an empty line.
   */
  public static java.util.List<String> wrap(String text, double width) {
    var out = new java.util.ArrayList<String>();
    for (var paragraph : text.split("\r\n|\r|\n", -1)) {
      var line = new StringBuilder();
      for (var word : paragraph.strip().split(" +")) {
        if (word.isEmpty()) continue;
        String joined = line.isEmpty() ? word : line + " " + word;
        if (textWidth(joined) <= width) {
          line.setLength(0);
          line.append(joined);
          continue;
        }
        if (!line.isEmpty()) out.add(line.toString());
        line.setLength(0);
        // A word too wide for a line of its own is broken where it overflows.
        int start = 0;
        double used = 0;
        for (int i = 0; i < word.length(); ) {
          int cp = word.codePointAt(i);
          double w = isWide(cp) ? WIDE_CHAR_WIDTH : CHAR_WIDTH;
          if (used + w > width && i > start) {
            out.add(word.substring(start, i));
            start = i;
            used = 0;
          }
          used += w;
          i += Character.charCount(cp);
        }
        line.append(word, start, word.length());
      }
      out.add(line.toString());
    }
    return out;
  }

  private static boolean isWide(int codePoint) {
    if (Character.isIdeographic(codePoint)) return true;
    var script = Character.UnicodeScript.of(codePoint);
    return script == Character.UnicodeScript.HIRAGANA
        || script == Character.UnicodeScript.KATAKANA
        || script == Character.UnicodeScript.HANGUL;
  }
}
