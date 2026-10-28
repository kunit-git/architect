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

  private static boolean isWide(int codePoint) {
    if (Character.isIdeographic(codePoint)) return true;
    var script = Character.UnicodeScript.of(codePoint);
    return script == Character.UnicodeScript.HIRAGANA
        || script == Character.UnicodeScript.KATAKANA
        || script == Character.UnicodeScript.HANGUL;
  }
}
