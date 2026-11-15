package dev.architect.profile.kerml.syntax;

import java.util.ArrayList;
import java.util.List;

/**
 * The lexical structure of KerML 1.0 §8.2.2 (shared by SysML 2.0): basic names, unrestricted {@code
 * 'names'}, decimal and exponential numbers, strings, regular comments {@code /* *}{@code /}, which
 * are elements and become tokens, and symbols. Whitespace, single-line notes {@code //} and
 * multi-line notes {@code //*}{@code ... *}{@code /} are not kept. Whether a basic name is a
 * reserved keyword depends on the {@link Dialect}, so the parser decides it.
 */
public final class Lexer {
  /** Token kinds. */
  public enum Kind {
    NAME,
    QUOTED,
    INTEGER,
    REAL,
    STRING,
    COMMENT,
    SYMBOL,
    EOF
  }

  /**
   * A token. {@code text} is the source text; {@code value} is the unescaped name or string, or the
   * comment's raw text between its delimiters.
   */
  public record Token(Kind kind, String text, String value, int start, int end) {
    public Ast.Span span() {
      return new Ast.Span(start, end);
    }

    public boolean is(String symbolOrWord) {
      return (kind == Kind.SYMBOL || kind == Kind.NAME) && text.equals(symbolOrWord);
    }
  }

  /** A lexical error at an offset. */
  public record Problem(int start, int end, String message) {}

  /** The tokens of a text, ending with {@link Kind#EOF}, and the problems found. */
  public record Result(List<Token> tokens, List<Problem> problems) {}

  /** Symbols, longest first, so that the first match is the longest. */
  static final List<String> SYMBOLS =
      List.of(
          "::>", ":>>", "===", "!==", "::", ":>", ":=", "==", "!=", "<=", ">=", "->", "..", "**",
          "??", "@@", ".?", "=>", ";", ":", "{", "}", "[", "]", "(", ")", ",", ".", "=", "<", ">",
          "+", "-", "*", "/", "%", "^", "~", "#", "@", "?", "|", "&", "$");

  private final String text;
  private int pos;
  private final List<Token> tokens = new ArrayList<>();
  private final List<Problem> problems = new ArrayList<>();

  private Lexer(String text) {
    this.text = text;
  }

  public static Result lex(String text) {
    var l = new Lexer(text);
    l.run();
    return new Result(List.copyOf(l.tokens), List.copyOf(l.problems));
  }

  private void run() {
    while (true) {
      skip();
      if (pos >= text.length()) {
        tokens.add(new Token(Kind.EOF, "", "", pos, pos));
        return;
      }
      int start = pos;
      char c = text.charAt(pos);
      if (isNameStart(c)) {
        while (pos < text.length() && isNamePart(text.charAt(pos))) pos++;
        var t = text.substring(start, pos);
        tokens.add(new Token(Kind.NAME, t, t, start, pos));
      } else if (c >= '0' && c <= '9') number(start);
      else if (c == '\'') quoted(start, '\'', Kind.QUOTED);
      else if (c == '"') quoted(start, '"', Kind.STRING);
      else if (text.startsWith("/*", pos)) comment(start);
      else symbol(start);
    }
  }

  private void skip() {
    while (pos < text.length()) {
      char c = text.charAt(pos);
      if (c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == '\f') pos++;
      else if (text.startsWith("//*", pos)) {
        int end = text.indexOf("*/", pos + 3);
        if (end < 0) {
          problems.add(new Problem(pos, text.length(), "Unterminated note"));
          pos = text.length();
        } else pos = end + 2;
      } else if (text.startsWith("//", pos)) {
        while (pos < text.length() && text.charAt(pos) != '\n' && text.charAt(pos) != '\r') pos++;
      } else return;
    }
  }

  static boolean isNameStart(char c) {
    return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '_';
  }

  static boolean isNamePart(char c) {
    return isNameStart(c) || (c >= '0' && c <= '9');
  }

  private void number(int start) {
    while (pos < text.length() && Character.isDigit(text.charAt(pos))) pos++;
    var kind = Kind.INTEGER;
    if (pos + 1 < text.length()
        && text.charAt(pos) == '.'
        && Character.isDigit(text.charAt(pos + 1))) {
      pos++;
      while (pos < text.length() && Character.isDigit(text.charAt(pos))) pos++;
      kind = Kind.REAL;
    }
    if (pos < text.length() && (text.charAt(pos) == 'e' || text.charAt(pos) == 'E')) {
      int e = pos + 1;
      if (e < text.length() && (text.charAt(e) == '+' || text.charAt(e) == '-')) e++;
      if (e < text.length() && Character.isDigit(text.charAt(e))) {
        pos = e;
        while (pos < text.length() && Character.isDigit(text.charAt(pos))) pos++;
        kind = Kind.REAL;
      }
    }
    var t = text.substring(start, pos);
    tokens.add(new Token(kind, t, t, start, pos));
  }

  private void quoted(int start, char quote, Kind kind) {
    var value = new StringBuilder();
    pos++;
    while (true) {
      if (pos >= text.length() || text.charAt(pos) == '\n' || text.charAt(pos) == '\r') {
        problems.add(
            new Problem(
                start,
                pos,
                kind == Kind.STRING ? "Unterminated string" : "Unterminated quoted name"));
        break;
      }
      char c = text.charAt(pos);
      if (c == quote) {
        pos++;
        break;
      }
      if (c == '\\' && pos + 1 < text.length()) {
        char e = text.charAt(pos + 1);
        switch (e) {
          case 'n' -> value.append('\n');
          case 't' -> value.append('\t');
          case 'r' -> value.append('\r');
          case 'b' -> value.append('\b');
          case 'f' -> value.append('\f');
          case '\\', '\'', '"' -> value.append(e);
          default -> {
            problems.add(new Problem(pos, pos + 2, "Unknown escape \\" + e));
            value.append(e);
          }
        }
        pos += 2;
        continue;
      }
      value.append(c);
      pos++;
    }
    tokens.add(new Token(kind, text.substring(start, pos), value.toString(), start, pos));
  }

  private void comment(int start) {
    int end = text.indexOf("*/", pos + 2);
    if (end < 0) {
      problems.add(new Problem(start, text.length(), "Unterminated comment"));
      end = text.length();
      pos = end;
    } else pos = end + 2;
    tokens.add(
        new Token(
            Kind.COMMENT, text.substring(start, pos), text.substring(start + 2, end), start, pos));
  }

  private void symbol(int start) {
    for (var s : SYMBOLS)
      if (text.startsWith(s, pos)) {
        pos += s.length();
        tokens.add(new Token(Kind.SYMBOL, s, s, start, pos));
        return;
      }
    int cp = text.codePointAt(pos);
    pos += Character.charCount(cp);
    problems.add(
        new Problem(
            start, pos, "Unexpected character '" + new String(Character.toChars(cp)) + "'"));
  }

  /**
   * The lines of a regular comment body (KerML §8.2.2.3), from the text between {@code /*} and
   * {@code *}{@code /}: on lines after the first, leading white space and one {@code *} with the
   * space after it are removed; lines without a {@code *} lose their common indentation; trailing
   * white space and leading and trailing blank lines are dropped.
   */
  public static List<String> commentLines(String raw) {
    var lines = new ArrayList<>(List.of(raw.split("\r\n|\r|\n", -1)));
    var out = new ArrayList<String>();
    var starred = new ArrayList<Boolean>();
    for (int i = 0; i < lines.size(); i++) {
      var line = lines.get(i);
      if (i == 0) {
        out.add(line.strip());
        starred.add(true);
        continue;
      }
      var s = line.stripLeading();
      if (s.startsWith("*")) {
        s = s.substring(1);
        if (s.startsWith(" ")) s = s.substring(1);
        out.add(s.stripTrailing());
        starred.add(true);
      } else {
        out.add(line.stripTrailing());
        starred.add(false);
      }
    }
    int indent = Integer.MAX_VALUE;
    for (int i = 0; i < out.size(); i++)
      if (!starred.get(i) && !out.get(i).isBlank())
        indent = Math.min(indent, out.get(i).length() - out.get(i).stripLeading().length());
    for (int i = 0; i < out.size(); i++)
      if (!starred.get(i)) {
        var l = out.get(i);
        out.set(i, l.isBlank() ? "" : l.substring(Math.min(indent, l.length())));
      }
    while (!out.isEmpty() && out.getFirst().isBlank()) out.removeFirst();
    while (!out.isEmpty() && out.getLast().isBlank()) out.removeLast();
    return List.copyOf(out);
  }
}
