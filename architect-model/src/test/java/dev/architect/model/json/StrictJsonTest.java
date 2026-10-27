package dev.architect.model.json;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.json.JsonValue.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;

class StrictJsonTest {
  private static JsonSyntaxException reject(String text) {
    return assertThrows(JsonSyntaxException.class, () -> StrictJson.parse(text));
  }

  @Test
  void rejectsDuplicateKeysWithTheirPosition() {
    var e = reject("{\n  \"a\": 1,\n  \"a\": 2\n}\n");
    assertTrue(e.getMessage().contains("Duplicate key \"a\""));
    assertEquals(3, e.line());
    assertEquals(3, e.column());
  }

  @Test
  void rejectsNonStrictSyntax() {
    for (var text :
        List.of(
            "{\"a\": 1,}",
            "[1,]",
            "{'a': 1}",
            "{\"a\": 01}",
            "{\"a\": 1.}",
            "{\"a\": NaN}",
            "{\"a\": Infinity}",
            "{\"a\": \"\t\"}",
            "{\"a\": \"\\x\"}",
            "{\"a\": \"\\ud800\"}",
            "{\"a\": \"\\udc00\\ud800\"}",
            "// c\n{}",
            "{} {}",
            "{\"a\": tru}",
            "")) reject(text);
  }

  @Test
  void rejectsByteOrderMarkInvalidUtf8AndDeepNesting() {
    var bom = new byte[] {(byte) 0xef, (byte) 0xbb, (byte) 0xbf, '{', '}'};
    assertThrows(JsonSyntaxException.class, () -> StrictJson.parse(bom));
    assertThrows(
        JsonSyntaxException.class, () -> StrictJson.parse(new byte[] {'"', (byte) 0xc3, '"'}));
    reject("[".repeat(StrictJson.MAX_DEPTH + 2) + "]".repeat(StrictJson.MAX_DEPTH + 2));
    assertDoesNotThrow(
        () ->
            StrictJson.parse("[".repeat(StrictJson.MAX_DEPTH) + "]".repeat(StrictJson.MAX_DEPTH)));
  }

  @Test
  void writerProducesCanonicalTextAndRoundTrips() throws Exception {
    var members = new LinkedHashMap<String, dev.architect.model.json.JsonValue>();
    members.put("text", new JsonString("q\" b\\ n\n t\t c\u0001 del\u007f é 💳 /"));
    members.put("empty", new JsonObject(Map.of()));
    members.put("list", new JsonArray(List.of(new JsonNumber("1.50"), JsonNull.INSTANCE)));
    members.put("none", new JsonArray(List.of()));
    members.put("flag", new JsonBoolean(true));
    var bytes = StrictJson.write(new JsonObject(members));
    var expected =
        "{\n"
            + "  \"text\": \"q\\\" b\\\\ n\\n t\\t c\\u0001 del\u007f é 💳 /\",\n"
            + "  \"empty\": {},\n"
            + "  \"list\": [\n"
            + "    1.50,\n"
            + "    null\n"
            + "  ],\n"
            + "  \"none\": [],\n"
            + "  \"flag\": true\n"
            + "}\n";
    assertEquals(expected, new String(bytes, StandardCharsets.UTF_8));
    assertArrayEquals(bytes, StrictJson.write(StrictJson.parse(bytes)));
    assertEquals(
        new JsonString("/\u00e9"),
        StrictJson.parse("\"\\/\\u00E9\"".getBytes(StandardCharsets.UTF_8)));
    assertThrows(IllegalArgumentException.class, () -> StrictJson.write(new JsonString("\ud800")));
  }
}
