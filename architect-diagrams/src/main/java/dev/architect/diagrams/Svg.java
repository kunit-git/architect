package dev.architect.diagrams;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Text and number formatting for SVG output: deterministic, so exports are byte-stable. */
public final class Svg {
  private Svg() {}

  /** A coordinate with at most two fractional digits and no trailing zeros. */
  public static String num(double value) {
    var d = BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_EVEN).stripTrailingZeros();
    if (d.signum() == 0) return "0";
    return d.scale() < 0 ? d.setScale(0).toPlainString() : d.toPlainString();
  }

  /** Text escaped for XML 1.0 content and attribute values. */
  public static String escape(String text) {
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
