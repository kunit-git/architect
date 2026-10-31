package dev.architect.diagrams;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

/** SVG text and numbers are escaped and canonical, so exports are byte-stable. */
class SvgTest {
  @Test
  void textIsEscapedAndNumbersAreCanonical() {
    assertEquals("a&lt;b&gt;&amp;&quot;�", Svg.escape("a<b>&\"\u0001"));
    assertEquals("0", Svg.num(-0.0));
    assertEquals("12.5", Svg.num(12.5));
    assertEquals("3", Svg.num(3.0));
    assertEquals("0.01", Svg.num(0.005000001));
    assertEquals(14, TextMetrics.textWidth("ab"));
    assertEquals(24, TextMetrics.textWidth("日本"));
  }

  @Test
  void textWrapsAtSpacesKeepsParagraphsAndBreaksOverlongWords() {
    // 70 units hold ten characters.
    assertEquals(
        List.of("one two", "three four", "", "abcdefghij", "klm"),
        TextMetrics.wrap("one two three four\n\nabcdefghijklm", 70));
    assertEquals(List.of(""), TextMetrics.wrap("", 70));
    assertEquals(List.of("日本語日本", "語"), TextMetrics.wrap("日本語日本語", 70));
  }
}
