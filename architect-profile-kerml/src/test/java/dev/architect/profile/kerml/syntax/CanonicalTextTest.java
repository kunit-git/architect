package dev.architect.profile.kerml.syntax;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.profile.kerml.syntax.Corpus.Source;
import java.io.IOException;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * Phase 2 of ADR 0018 on the real texts: every library source of the pinned baseline, OMG's vehicle
 * example and the study fixtures parse without errors, print canonically, and the printed text is a
 * fixpoint: it parses to an equal tree and prints to the same text. Printing keeps every token of
 * the source except for the canonical spellings listed in {@link #normalized}, so nothing is lost
 * or invented by a lenient parse.
 */
class CanonicalTextTest {
  @Test
  void theStudyFixturesParseAndPrintCanonically() throws IOException {
    var fixtures = Corpus.fixtures();
    assertEquals(4, fixtures.size(), fixtures.toString());
    assertEquals(List.of(), problems(fixtures));
  }

  @Test
  void theStandardLibrariesAndTheVehicleExampleParseAndPrintCanonically() throws IOException {
    var sources = Corpus.standards();
    assertEquals(95, sources.size(), "94 library files and the vehicle example");
    assertEquals(List.of(), problems(sources));
  }

  /** Every problem with the given texts, so one run reports them all. */
  static List<String> problems(List<Source> sources) {
    var problems = new ArrayList<String>();
    for (var s : sources) {
      var parsed = Parser.parse(s.text(), s.dialect());
      if (!parsed.ok()) {
        for (var d : parsed.diagnostics().subList(0, Math.min(5, parsed.diagnostics().size())))
          problems.add(s + ":" + line(s.text(), d.span().start()) + ": " + d.message());
        continue;
      }
      var printed = Printer.print(parsed.root(), s.dialect());
      var reparsed = Parser.parse(printed, s.dialect());
      if (!reparsed.ok()) {
        problems.add(s + ": the printed text does not parse: " + reparsed.diagnostics());
        continue;
      }
      if (!reparsed.root().equals(parsed.root()))
        problems.add(s + ": the printed text parses to another tree");
      if (!Printer.print(reparsed.root(), s.dialect()).equals(printed))
        problems.add(s + ": printing is not a fixpoint");
      var before = normalized(s.text(), s.dialect());
      var after = normalized(printed, s.dialect());
      if (!before.equals(after))
        problems.add(s + ": tokens differ " + firstDifference(before, after));
    }
    return problems;
  }

  /**
   * The tokens of a text with the canonical spellings applied: names and strings by value, comments
   * by their lines, {@code references} as {@code ::>}, {@code comment} before a bare comment body
   * dropped, and parentheses dropped (the printer writes only those precedence needs; that the tree
   * is unchanged is checked separately).
   */
  static List<String> normalized(String text, Dialect d) {
    var out = new ArrayList<String>();
    var tokens = Lexer.lex(text).tokens();
    for (int i = 0; i < tokens.size(); i++) {
      var t = tokens.get(i);
      switch (t.kind()) {
        case COMMENT -> out.add("/*" + String.join("\n", Lexer.commentLines(t.value())) + "*/");
        case QUOTED -> out.add("name " + t.value());
        case NAME -> {
          if (!d.isKeyword(t.text())) out.add("name " + t.text());
          else if (t.text().equals("references")) out.add("::>");
          else if (t.text().equals("comment")
              && tokens.get(i + 1).kind() == Lexer.Kind.COMMENT
              && (out.isEmpty()
                  || out.getLast().equals(";")
                  || out.getLast().equals("{")
                  || out.getLast().equals("}")
                  || out.getLast().startsWith("/*"))) {
            // 'comment /* x */' and '/* x */' are the same element.
          } else out.add(t.text());
        }
        case STRING -> out.add("string " + t.value());
        case SYMBOL -> {
          if (!t.text().equals("(") && !t.text().equals(")")) out.add(t.text());
        }
        case EOF -> {}
        default -> out.add(t.text());
      }
    }
    return out;
  }

  private static String firstDifference(List<String> a, List<String> b) {
    int i = 0;
    while (i < a.size() && i < b.size() && a.get(i).equals(b.get(i))) i++;
    return "at token "
        + i
        + ": "
        + a.subList(i, Math.min(a.size(), i + 6))
        + " became "
        + b.subList(i, Math.min(b.size(), i + 6));
  }

  static int line(String text, int offset) {
    int line = 1;
    for (int i = 0; i < offset && i < text.length(); i++) if (text.charAt(i) == '\n') line++;
    return line;
  }
}
