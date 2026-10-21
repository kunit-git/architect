package dev.architect.storage;

import dev.architect.model.json.JsonValue;
import dev.architect.model.json.JsonValue.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.util.*;

/**
 * Strict RFC 8259 parser and the single canonical JSON writer of the native format.
 *
 * <p>The parser rejects a byte-order mark, malformed UTF-8, duplicate keys, unpaired surrogates and
 * nesting deeper than {@value #MAX_DEPTH}. The writer emits two-space indented JSON with LF line
 * endings, keys in the given (schema) order and one terminal newline.
 */
public final class StrictJson {
  public static final int MAX_DEPTH = 64;

  private final String text;
  private int pos;
  private int line = 1;
  private int lineStart;

  private StrictJson(String text) {
    this.text = text;
  }

  public static JsonValue parse(byte[] bytes) throws JsonSyntaxException {
    if (bytes.length >= 3
        && (bytes[0] & 0xff) == 0xef
        && (bytes[1] & 0xff) == 0xbb
        && (bytes[2] & 0xff) == 0xbf)
      throw new JsonSyntaxException("UTF-8 byte-order mark is not allowed", 1, 1);
    String text;
    try {
      text =
          StandardCharsets.UTF_8
              .newDecoder()
              .onMalformedInput(CodingErrorAction.REPORT)
              .onUnmappableCharacter(CodingErrorAction.REPORT)
              .decode(ByteBuffer.wrap(bytes))
              .toString();
    } catch (CharacterCodingException e) {
      throw new JsonSyntaxException("Invalid UTF-8", 1, 1);
    }
    return parse(text);
  }

  public static JsonValue parse(String text) throws JsonSyntaxException {
    var parser = new StrictJson(text);
    parser.skipWhitespace();
    var value = parser.value(0);
    parser.skipWhitespace();
    if (parser.pos != text.length()) throw parser.error("Unexpected content after JSON value");
    return value;
  }

  private JsonValue value(int depth) throws JsonSyntaxException {
    if (depth > MAX_DEPTH) throw error("Nesting deeper than " + MAX_DEPTH);
    if (pos >= text.length()) throw error("Unexpected end of input");
    char c = text.charAt(pos);
    return switch (c) {
      case '{' -> object(depth);
      case '[' -> array(depth);
      case '"' -> new JsonString(string());
      case 't' -> literal("true", new JsonBoolean(true));
      case 'f' -> literal("false", new JsonBoolean(false));
      case 'n' -> literal("null", JsonNull.INSTANCE);
      default -> {
        if (c == '-' || (c >= '0' && c <= '9')) yield number();
        throw error("Unexpected character '" + printable(c) + "'");
      }
    };
  }

  private JsonObject object(int depth) throws JsonSyntaxException {
    pos++;
    var members = new LinkedHashMap<String, JsonValue>();
    skipWhitespace();
    if (peek('}')) {
      pos++;
      return new JsonObject(members);
    }
    while (true) {
      skipWhitespace();
      if (!peek('"')) throw error("Expected object key");
      int keyLine = line, keyColumn = column();
      var key = string();
      skipWhitespace();
      expect(':');
      skipWhitespace();
      var value = value(depth + 1);
      if (members.putIfAbsent(key, value) != null)
        throw new JsonSyntaxException("Duplicate key \"" + key + "\"", keyLine, keyColumn);
      skipWhitespace();
      if (peek(',')) {
        pos++;
        continue;
      }
      expect('}');
      return new JsonObject(members);
    }
  }

  private JsonArray array(int depth) throws JsonSyntaxException {
    pos++;
    var elements = new ArrayList<JsonValue>();
    skipWhitespace();
    if (peek(']')) {
      pos++;
      return new JsonArray(elements);
    }
    while (true) {
      skipWhitespace();
      elements.add(value(depth + 1));
      skipWhitespace();
      if (peek(',')) {
        pos++;
        continue;
      }
      expect(']');
      return new JsonArray(elements);
    }
  }

  private String string() throws JsonSyntaxException {
    pos++;
    var out = new StringBuilder();
    while (true) {
      if (pos >= text.length()) throw error("Unterminated string");
      char c = text.charAt(pos);
      if (c == '"') {
        pos++;
        break;
      }
      if (c < 0x20) throw error("Unescaped control character in string");
      if (c == '\\') {
        pos++;
        if (pos >= text.length()) throw error("Unterminated escape");
        char e = text.charAt(pos++);
        switch (e) {
          case '"' -> out.append('"');
          case '\\' -> out.append('\\');
          case '/' -> out.append('/');
          case 'b' -> out.append('\b');
          case 'f' -> out.append('\f');
          case 'n' -> out.append('\n');
          case 'r' -> out.append('\r');
          case 't' -> out.append('\t');
          case 'u' -> {
            if (pos + 4 > text.length()) throw error("Truncated unicode escape");
            int code = 0;
            for (int i = 0; i < 4; i++) {
              int digit = Character.digit(text.charAt(pos + i), 16);
              if (digit < 0) throw error("Invalid unicode escape");
              code = code * 16 + digit;
            }
            pos += 4;
            out.append((char) code);
          }
          default -> throw error("Invalid escape '\\" + printable(e) + "'");
        }
      } else {
        out.append(c);
        pos++;
      }
    }
    var result = out.toString();
    if (!isWellFormed(result)) throw error("Unpaired surrogate in string");
    return result;
  }

  private JsonNumber number() throws JsonSyntaxException {
    int start = pos;
    if (peek('-')) pos++;
    if (peek('0')) pos++;
    else if (pos < text.length() && text.charAt(pos) >= '1' && text.charAt(pos) <= '9') digits();
    else throw error("Invalid number");
    if (peek('.')) {
      pos++;
      if (!isDigit()) throw error("Invalid number fraction");
      digits();
    }
    if (peek('e') || peek('E')) {
      pos++;
      if (peek('+') || peek('-')) pos++;
      if (!isDigit()) throw error("Invalid number exponent");
      digits();
    }
    return new JsonNumber(text.substring(start, pos));
  }

  private void digits() {
    while (isDigit()) pos++;
  }

  private boolean isDigit() {
    return pos < text.length() && text.charAt(pos) >= '0' && text.charAt(pos) <= '9';
  }

  private JsonValue literal(String word, JsonValue value) throws JsonSyntaxException {
    if (!text.startsWith(word, pos)) throw error("Invalid literal");
    pos += word.length();
    return value;
  }

  private void skipWhitespace() {
    while (pos < text.length()) {
      char c = text.charAt(pos);
      if (c == '\n') {
        line++;
        lineStart = pos + 1;
      } else if (c != ' ' && c != '\t' && c != '\r') return;
      pos++;
    }
  }

  private boolean peek(char c) {
    return pos < text.length() && text.charAt(pos) == c;
  }

  private void expect(char c) throws JsonSyntaxException {
    if (!peek(c)) throw error("Expected '" + c + "'");
    pos++;
  }

  private int column() {
    return pos - lineStart + 1;
  }

  private JsonSyntaxException error(String message) {
    return new JsonSyntaxException(message, line, column());
  }

  private static String printable(char c) {
    return c < 0x20 ? String.format("\\u%04x", (int) c) : String.valueOf(c);
  }

  static boolean isWellFormed(String s) {
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (Character.isHighSurrogate(c)) {
        if (i + 1 >= s.length() || !Character.isLowSurrogate(s.charAt(i + 1))) return false;
        i++;
      } else if (Character.isLowSurrogate(c)) return false;
    }
    return true;
  }

  /** Writes the canonical UTF-8 bytes of a value, ending with exactly one LF. */
  public static byte[] write(JsonValue value) {
    var out = new StringBuilder();
    write(value, out, 0);
    out.append('\n');
    return out.toString().getBytes(StandardCharsets.UTF_8);
  }

  private static void write(JsonValue value, StringBuilder out, int indent) {
    switch (value) {
      case JsonObject o -> {
        if (o.members().isEmpty()) {
          out.append("{}");
          return;
        }
        out.append("{\n");
        var first = true;
        for (var entry : o.members().entrySet()) {
          if (!first) out.append(",\n");
          first = false;
          out.repeat(' ', indent + 2);
          writeString(entry.getKey(), out);
          out.append(": ");
          write(entry.getValue(), out, indent + 2);
        }
        out.append('\n').repeat(' ', indent).append('}');
      }
      case JsonArray a -> {
        if (a.elements().isEmpty()) {
          out.append("[]");
          return;
        }
        out.append("[\n");
        for (int i = 0; i < a.elements().size(); i++) {
          if (i > 0) out.append(",\n");
          out.repeat(' ', indent + 2);
          write(a.elements().get(i), out, indent + 2);
        }
        out.append('\n').repeat(' ', indent).append(']');
      }
      case JsonString s -> writeString(s.value(), out);
      case JsonNumber n -> out.append(n.lexeme());
      case JsonBoolean b -> out.append(b.value());
      case JsonNull n -> out.append("null");
    }
  }

  private static void writeString(String s, StringBuilder out) {
    if (!isWellFormed(s)) throw new IllegalArgumentException("Unpaired surrogate in string");
    out.append('"');
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      switch (c) {
        case '"' -> out.append("\\\"");
        case '\\' -> out.append("\\\\");
        case '\b' -> out.append("\\b");
        case '\f' -> out.append("\\f");
        case '\n' -> out.append("\\n");
        case '\r' -> out.append("\\r");
        case '\t' -> out.append("\\t");
        default -> {
          if (c < 0x20) out.append(String.format("\\u%04x", (int) c));
          else out.append(c);
        }
      }
    }
    out.append('"');
  }
}
