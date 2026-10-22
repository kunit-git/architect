package dev.architect.storage;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.testkit.SampleModels;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;

class RecordCodecTest {
  private static final String CLASS =
      """
      {
        "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
        "ownerId": "7b12aa00-0000-4000-8000-000000000001",
        "kind": "Class",
        "name": "Order",
        "visibility": "public",
        "isAbstract": false,
        "documentation": "",
        "extensions": {}
      }
      """;

  private static Element decode(String json) throws Exception {
    return RecordCodec.decodeElement(StrictJson.parse(json.getBytes(StandardCharsets.UTF_8)));
  }

  private static FormatException reject(String json) {
    return assertThrows(FormatException.class, () -> decode(json));
  }

  @Test
  void everyFixtureRecordRoundTripsThroughItsCanonicalBytes() throws Exception {
    var model = SampleModels.orders();
    for (var element : model.elements().values()) {
      var bytes = StrictJson.write(RecordCodec.encode(element));
      var decoded = RecordCodec.decodeElement(StrictJson.parse(bytes));
      assertEquals(element, decoded);
      assertArrayEquals(bytes, StrictJson.write(RecordCodec.encode(decoded)));
    }
    for (var node : model.nodes().values())
      assertEquals(
          node,
          RecordCodec.decodeNode(
              StrictJson.parse(StrictJson.write(RecordCodec.encode(node))), node.diagramId()));
    for (var edge : model.edges().values())
      assertEquals(
          edge,
          RecordCodec.decodeEdge(
              StrictJson.parse(StrictJson.write(RecordCodec.encode(edge))), edge.diagramId()));
  }

  @Test
  void usagesAndConnectorsRoundTripAndAreStrict() throws Exception {
    for (var element : dev.architect.testkit.ShopModel.snapshot().elements().values())
      assertEquals(
          element,
          RecordCodec.decodeElement(
              StrictJson.parse(StrictJson.write(RecordCodec.encode(element)))));
    var usage =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "kind": "Usage",
          "supplierId": "7b12aa00-0000-4000-8000-000000000002",
          "documentation": "",
          "extensions": {}
        }
        """;
    assertInstanceOf(Usage.class, decode(usage));
    assertEquals(
        "UNKNOWN_FIELD",
        reject(usage.replace("\"documentation\"", "\"name\": \"\",\n  \"documentation\"")).code());
    var connector =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "kind": "Connector",
          "name": "",
          "sourceId": "7b12aa00-0000-4000-8000-000000000002",
          "targetId": "7b12aa00-0000-4000-8000-000000000003",
          "documentation": "",
          "extensions": {}
        }
        """;
    assertEquals("Connector", decode(connector).label());
    assertEquals(
        "MISSING_FIELD",
        reject(connector.replace("  \"targetId\": \"7b12aa00-0000-4000-8000-000000000003\",\n", ""))
            .code());
  }

  @Test
  void validRecordDecodes() throws Exception {
    var element = (UmlClass) decode(CLASS);
    assertEquals("Order", element.name());
    assertEquals(UUID.fromString("0a6c1f9e-5d1b-4c3e-9f00-1234567890ab"), element.id());
  }

  @Test
  void rejectsUnknownMissingAndMistypedFields() {
    assertEquals(
        "UNKNOWN_FIELD",
        reject(CLASS.replace("\"isAbstract\": false", "\"isAbstract\": false, \"x\": 1")).code());
    assertEquals("MISSING_FIELD", reject(CLASS.replace("\"isAbstract\": false,", "")).code());
    assertEquals(
        "INVALID_VALUE",
        reject(CLASS.replace("\"isAbstract\": false", "\"isAbstract\": \"no\"")).code());
    assertEquals("UNKNOWN_KIND", reject(CLASS.replace("\"Class\"", "\"Klass\"")).code());
    assertEquals("INVALID_VALUE", reject(CLASS.replace("\"public\"", "\"Public\"")).code());
  }

  @Test
  void rejectsNonCanonicalIdsNamesAndText() {
    for (var bad :
        List.of(
            CLASS.replace("0a6c1f9e", "0A6C1F9E"),
            CLASS.replace("0a6c1f9e-5d1b", "0a6c1f9e5d1b"),
            CLASS.replace("\"Order\"", "\"   \""),
            CLASS.replace("\"Order\"", "\"Or\\nder\""),
            CLASS.replace("\"Order\"", "\"Or\\u007fder\""),
            CLASS.replace("\"documentation\": \"\"", "\"documentation\": \"a\\r\\nb\""),
            CLASS.replace("\"extensions\": {}", "\"extensions\": {\"nonamespace\": 1}"),
            CLASS.replace("\"extensions\": {}", "\"extensions\": []")))
      assertEquals("INVALID_VALUE", reject(bad).code(), bad);
  }

  @Test
  void multiplicityOrderKeysAndDecimalsAcceptOnlyCanonicalValues() {
    assertEquals("0..*", Multiplicity.parse("0..*").toString());
    assertEquals("1", Multiplicity.parse("1").toString());
    for (var bad : List.of("1..1", "*", "2..1", "01", "-1", "1..", ""))
      assertThrows(IllegalArgumentException.class, () -> Multiplicity.parse(bad), bad);
    assertThrows(IllegalArgumentException.class, () -> new OrderKey("a0"));
    assertThrows(IllegalArgumentException.class, () -> new OrderKey("a-b"));
    assertEquals("12.5", Geometry.format(Geometry.of("12.50")));
    assertEquals("0", Geometry.format(Geometry.of("-0.00")));
    assertEquals("100", Geometry.format(Geometry.of("1E+2")));
    assertEquals("0.12", Geometry.format(Geometry.round(0.125)));
    assertEquals("0.14", Geometry.format(Geometry.round(0.135)));
    assertThrows(IllegalArgumentException.class, () -> Geometry.of("0.125"));
    assertThrows(IllegalArgumentException.class, () -> Geometry.of("1000000.01"));
    assertThrows(IllegalArgumentException.class, () -> Geometry.round(Double.NaN));
  }

  @Test
  void orderKeysAlwaysFitBetweenNeighbours() {
    var random = new Random(7);
    var keys = new ArrayList<OrderKey>(List.of(OrderKey.between(null, null)));
    for (int i = 0; i < 2000; i++) {
      int at = random.nextInt(keys.size() + 1);
      var before = at == 0 ? null : keys.get(at - 1);
      var after = at == keys.size() ? null : keys.get(at);
      var key = OrderKey.between(before, after);
      if (before != null) assertTrue(before.compareTo(key) < 0);
      if (after != null) assertTrue(key.compareTo(after) < 0);
      keys.add(at, key);
    }
    var sorted = new ArrayList<>(keys);
    Collections.sort(sorted);
    assertEquals(keys, sorted);
    assertThrows(
        IllegalArgumentException.class,
        () -> OrderKey.between(new OrderKey("b"), new OrderKey("a")));
  }

  @Test
  void absentValuesHaveOneSpellingEach() throws Exception {
    var attribute =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "order": "V",
          "kind": "Attribute",
          "name": "a",
          "visibility": "private",
          "typeId": null,
          "multiplicity": "1",
          "isStatic": false,
          "defaultValue": DEFAULT,
          "documentation": "",
          "extensions": {}
        }
        """;
    assertNull(((UmlAttribute) decode(attribute.replace("DEFAULT", "null"))).defaultValue());
    assertEquals("", ((UmlAttribute) decode(attribute.replace("DEFAULT", "\"\""))).defaultValue());
    assertEquals(
        "MISSING_FIELD",
        reject(attribute.replace("DEFAULT", "null").replace("\"typeId\": null,", "")).code());
    assertEquals(
        "INVALID_VALUE",
        reject(attribute.replace("DEFAULT", "null").replace("\"typeId\": null", "\"typeId\": \"\""))
            .code());
  }

  @Test
  void manifestRejectsWrongFormatAndReportsNewerVersions() throws Exception {
    var newer =
        RecordCodec.decodeManifest(
            StrictJson.parse(
                "{\"format\": \"architect-model\", \"formatVersion\": 2, \"other\": 1}"));
    assertEquals(2, newer.formatVersion());
    assertThrows(
        FormatException.class,
        () ->
            RecordCodec.decodeManifest(
                StrictJson.parse(
                    "{\"format\": \"other\", \"formatVersion\": 1, \"modelId\": \"x\"}")));
  }
}
