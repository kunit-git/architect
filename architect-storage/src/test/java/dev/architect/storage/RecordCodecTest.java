package dev.architect.storage;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.model.json.StrictJson;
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
  void useCaseRecordsRoundTripAndAreStrict() throws Exception {
    var extend =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "kind": "Extend",
          "extendedCaseId": "7b12aa00-0000-4000-8000-000000000002",
          "extensionPointId": null,
          "condition": "",
          "documentation": "",
          "extensions": {}
        }
        """;
    var decoded = (Extend) decode(extend);
    assertNull(decoded.extensionPointId());
    assertEquals(
        extend, new String(StrictJson.write(RecordCodec.encode(decoded)), StandardCharsets.UTF_8));
    // The absent extension point is spelled null, never omitted; the condition is never null.
    assertEquals(
        "MISSING_FIELD", reject(extend.replace("  \"extensionPointId\": null,\n", "")).code());
    assertEquals(
        "INVALID_VALUE",
        reject(extend.replace("\"condition\": \"\"", "\"condition\": null")).code());
    // Include and extend have no name.
    var include =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "kind": "Include",
          "additionId": "7b12aa00-0000-4000-8000-000000000002",
          "documentation": "",
          "extensions": {}
        }
        """;
    assertInstanceOf(Include.class, decode(include));
    assertEquals(
        "UNKNOWN_FIELD",
        reject(include.replace("\"documentation\"", "\"name\": \"\",\n  \"documentation\""))
            .code());
    var actor =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "kind": "Actor",
          "name": "Customer",
          "visibility": "public",
          "isAbstract": false,
          "documentation": "",
          "extensions": {}
        }
        """;
    assertEquals("Customer", decode(actor).label());
    assertEquals("MISSING_FIELD", reject(actor.replace("  \"isAbstract\": false,\n", "")).code());
    assertEquals(
        "INVALID_VALUE",
        reject(actor.replace("\"Customer\"", "\" \"")).code(),
        "names are non-blank");
  }

  @Test
  void packageImportAndMergeRecordsRoundTripAndAreStrict() throws Exception {
    var packageImport =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "kind": "PackageImport",
          "importedPackageId": "7b12aa00-0000-4000-8000-000000000002",
          "visibility": "private",
          "documentation": "",
          "extensions": {}
        }
        """;
    var decoded = (PackageImport) decode(packageImport);
    assertEquals(Visibility.PRIVATE, decoded.visibility());
    assertEquals(
        packageImport,
        new String(StrictJson.write(RecordCodec.encode(decoded)), StandardCharsets.UTF_8));
    // An import is public or private only; its visibility is required.
    assertEquals(
        "INVALID_VALUE", reject(packageImport.replace("\"private\"", "\"protected\"")).code());
    assertEquals(
        "MISSING_FIELD",
        reject(packageImport.replace("  \"visibility\": \"private\",\n", "")).code());
    var merge =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "kind": "PackageMerge",
          "mergedPackageId": "7b12aa00-0000-4000-8000-000000000002",
          "documentation": "",
          "extensions": {}
        }
        """;
    var decodedMerge = decode(merge);
    assertInstanceOf(PackageMerge.class, decodedMerge);
    assertEquals(
        merge,
        new String(StrictJson.write(RecordCodec.encode(decodedMerge)), StandardCharsets.UTF_8));
    // Imports and merges have no name.
    assertEquals(
        "UNKNOWN_FIELD",
        reject(merge.replace("\"documentation\"", "\"name\": \"\",\n  \"documentation\"")).code());
  }

  @Test
  void deploymentRecordsRoundTripAndAreStrict() throws Exception {
    var device =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "kind": "Device",
          "name": "App server",
          "visibility": "public",
          "isAbstract": false,
          "documentation": "",
          "extensions": {}
        }
        """;
    for (var kind : List.of("Node", "Device", "ExecutionEnvironment")) {
      var json = device.replace("\"Device\"", "\"" + kind + "\"");
      var decoded = decode(json);
      assertEquals(kind, decoded.kind().jsonName());
      assertEquals(
          json, new String(StrictJson.write(RecordCodec.encode(decoded)), StandardCharsets.UTF_8));
    }
    var artifact =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "kind": "Artifact",
          "name": "shop.jar",
          "visibility": "public",
          "fileName": "shop-1.0.jar",
          "documentation": "",
          "extensions": {}
        }
        """;
    var decodedArtifact = (UmlArtifact) decode(artifact);
    assertEquals("shop-1.0.jar", decodedArtifact.fileName());
    assertEquals(
        artifact,
        new String(StrictJson.write(RecordCodec.encode(decodedArtifact)), StandardCharsets.UTF_8));
    // An artifact's file name is empty or a name: no line breaks.
    assertEquals("", ((UmlArtifact) decode(artifact.replace("shop-1.0.jar", ""))).fileName());
    assertEquals("INVALID_VALUE", reject(artifact.replace("shop-1.0.jar", "a\\nb")).code());
    assertEquals(
        "MISSING_FIELD",
        reject(artifact.replace("  \"fileName\": \"shop-1.0.jar\",\n", "")).code());
    var deployment =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "kind": "Deployment",
          "locationId": "7b12aa00-0000-4000-8000-000000000002",
          "documentation": "",
          "extensions": {}
        }
        """;
    var manifestation =
        deployment
            .replace("\"Deployment\"", "\"Manifestation\"")
            .replace("locationId", "utilizedElementId");
    for (var json : List.of(deployment, manifestation)) {
      var decoded = decode(json);
      assertEquals(
          json, new String(StrictJson.write(RecordCodec.encode(decoded)), StandardCharsets.UTF_8));
      // Deployments and manifestations have no name.
      assertEquals(
          "UNKNOWN_FIELD",
          reject(json.replace("\"documentation\"", "\"name\": \"\",\n  \"documentation\"")).code());
    }
    var path =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "kind": "CommunicationPath",
          "name": "",
          "targetId": "7b12aa00-0000-4000-8000-000000000003",
          "documentation": "",
          "extensions": {}
        }
        """;
    var decodedPath = (CommunicationPath) decode(path);
    assertEquals("Communication path", decodedPath.label());
    assertEquals(
        path,
        new String(StrictJson.write(RecordCodec.encode(decodedPath)), StandardCharsets.UTF_8));
    assertEquals(
        "MISSING_FIELD",
        reject(path.replace("  \"targetId\": \"7b12aa00-0000-4000-8000-000000000003\",\n", ""))
            .code());
  }

  @Test
  void dataTypeAndCallOperationActionRecordsRoundTripAndAreStrict() throws Exception {
    var dataType =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "kind": "DataType",
          "name": "Money",
          "visibility": "public",
          "documentation": "",
          "extensions": {}
        }
        """;
    var call =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "kind": "CallOperationAction",
          "name": "Charge",
          "operationId": "7b12aa00-0000-4000-8000-000000000002",
          "partitionId": null,
          "documentation": "",
          "extensions": {}
        }
        """;
    for (var json :
        List.of(dataType, call, call.replace("\"7b12aa00-0000-4000-8000-000000000002\"", "null"))) {
      var decoded = decode(json);
      assertEquals(
          json, new String(StrictJson.write(RecordCodec.encode(decoded)), StandardCharsets.UTF_8));
    }
    assertEquals(
        UUID.fromString("7b12aa00-0000-4000-8000-000000000002"),
        ((CallOperationAction) decode(call)).operationId());
    assertEquals("INVALID_VALUE", reject(dataType.replace("Money", "")).code());
    assertEquals(
        "MISSING_FIELD",
        reject(call.replace("  \"operationId\": \"7b12aa00-0000-4000-8000-000000000002\",\n", ""))
            .code());
    // Data types have no isAbstract; call operation actions no behavior.
    assertEquals(
        "UNKNOWN_FIELD",
        reject(dataType.replace("\"documentation\"", "\"isAbstract\": false,\n  \"documentation\""))
            .code());
    assertEquals(
        "UNKNOWN_FIELD",
        reject(call.replace("\"documentation\"", "\"behaviorId\": null,\n  \"documentation\""))
            .code());
  }

  @Test
  void activityRecordsRoundTripAndAreStrict() throws Exception {
    var activity =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "kind": "Activity",
          "name": "Place order",
          "visibility": "public",
          "documentation": "",
          "extensions": {}
        }
        """;
    var partition =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "kind": "ActivityPartition",
          "name": "Customer",
          "documentation": "",
          "extensions": {}
        }
        """;
    var action =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "kind": "OpaqueAction",
          "name": "Check out",
          "partitionId": "7b12aa00-0000-4000-8000-000000000002",
          "documentation": "",
          "extensions": {}
        }
        """;
    var call =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "kind": "CallBehaviorAction",
          "name": "Pay",
          "behaviorId": null,
          "partitionId": null,
          "documentation": "",
          "extensions": {}
        }
        """;
    var objectNode =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "kind": "CentralBufferNode",
          "name": "order",
          "typeId": "7b12aa00-0000-4000-8000-000000000003",
          "partitionId": null,
          "documentation": "",
          "extensions": {}
        }
        """;
    var flow =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "kind": "ControlFlow",
          "name": "",
          "targetId": "7b12aa00-0000-4000-8000-000000000003",
          "guard": "else",
          "documentation": "",
          "extensions": {}
        }
        """;
    // The element executing a node is written only when set, so earlier nodes keep their bytes.
    var executed =
        action.replace(
            "  \"documentation\"",
            "  \"responsibleId\": \"7b12aa00-0000-4000-8000-000000000004\",\n  \"documentation\"");
    var records =
        new ArrayList<>(List.of(activity, partition, action, executed, call, objectNode, flow));
    records.add(objectNode.replace("CentralBufferNode", "DataStoreNode"));
    records.add(flow.replace("ControlFlow", "ObjectFlow"));
    var control =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "kind": "InitialNode",
          "name": "",
          "partitionId": null,
          "documentation": "",
          "extensions": {}
        }
        """;
    for (var kind :
        List.of(
            "InitialNode",
            "ActivityFinalNode",
            "FlowFinalNode",
            "DecisionNode",
            "MergeNode",
            "ForkNode",
            "JoinNode")) records.add(control.replace("InitialNode", kind));
    for (var json : records) {
      var decoded = decode(json);
      assertEquals(
          json, new String(StrictJson.write(RecordCodec.encode(decoded)), StandardCharsets.UTF_8));
    }
    assertNull(((OpaqueAction) decode(action)).responsibleId());
    assertEquals(
        UUID.fromString("7b12aa00-0000-4000-8000-000000000004"),
        ((OpaqueAction) decode(executed)).responsibleId());
    // Control nodes may be unnamed and label themselves by kind; actions need a name.
    assertEquals("Decision node", decode(control.replace("InitialNode", "DecisionNode")).label());
    assertEquals("INVALID_VALUE", reject(action.replace("Check out", "")).code());
    assertEquals("Else", ((ActivityEdge) decode(flow.replace("else", "Else"))).guard());
    assertEquals("INVALID_VALUE", reject(flow.replace("\"else\"", "\"a\\r\"")).code());
    assertEquals("MISSING_FIELD", reject(flow.replace("  \"guard\": \"else\",\n", "")).code());
    assertEquals(
        "MISSING_FIELD",
        reject(action.replace("  \"partitionId\": \"7b12aa00-0000-4000-8000-000000000002\",\n", ""))
            .code());
    // Activities have no isAbstract; partitions no visibility.
    assertEquals(
        "UNKNOWN_FIELD",
        reject(activity.replace("\"documentation\"", "\"isAbstract\": false,\n  \"documentation\""))
            .code());
    assertEquals(
        "UNKNOWN_FIELD",
        reject(
                partition.replace(
                    "\"documentation\"", "\"visibility\": \"public\",\n  \"documentation\""))
            .code());
  }

  @Test
  void objectRecordsRoundTripAndAreStrict() throws Exception {
    var object =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "kind": "InstanceSpecification",
          "name": "order42",
          "classifierId": "7b12aa00-0000-4000-8000-000000000002",
          "documentation": "",
          "extensions": {}
        }
        """;
    var slot =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "kind": "Slot",
          "definingFeatureId": "7b12aa00-0000-4000-8000-000000000002",
          "value": "42",
          "documentation": "",
          "extensions": {}
        }
        """;
    var link =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "kind": "Link",
          "name": "",
          "associationId": "7b12aa00-0000-4000-8000-000000000004",
          "targetId": "7b12aa00-0000-4000-8000-000000000003",
          "documentation": "",
          "extensions": {}
        }
        """;
    var lifeline =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "kind": "Lifeline",
          "name": "",
          "typeId": null,
          "instanceId": "7b12aa00-0000-4000-8000-000000000002",
          "documentation": "",
          "extensions": {}
        }
        """;
    for (var json :
        List.of(
            object,
            object
                .replace("order42", "")
                .replace("\"7b12aa00-0000-4000-8000-000000000002\"", "null"),
            slot,
            slot.replace("\"42\"", "\"\""),
            link,
            link.replace("\"7b12aa00-0000-4000-8000-000000000004\"", "null"),
            lifeline)) {
      var decoded = decode(json);
      assertEquals(
          json, new String(StrictJson.write(RecordCodec.encode(decoded)), StandardCharsets.UTF_8));
    }
    assertEquals("Object", decode(object.replace("order42", "")).label());
    assertEquals("Link", decode(link).label());
    assertEquals(
        UUID.fromString("7b12aa00-0000-4000-8000-000000000002"),
        ((Lifeline) decode(lifeline)).instanceId());
    // A lifeline's object is written only when set, so earlier lifelines keep their bytes.
    var untyped =
        lifeline.replace("  \"instanceId\": \"7b12aa00-0000-4000-8000-000000000002\",\n", "");
    assertNull(((Lifeline) decode(untyped)).instanceId());
    assertEquals(
        untyped,
        new String(StrictJson.write(RecordCodec.encode(decode(untyped))), StandardCharsets.UTF_8));
    assertEquals(
        "INVALID_VALUE",
        reject(lifeline.replace("\"7b12aa00-0000-4000-8000-000000000002\"", "null")).code());
    // A slot always names its attribute and has no name; a link always names both objects.
    assertEquals(
        "INVALID_VALUE",
        reject(slot.replace("\"7b12aa00-0000-4000-8000-000000000002\"", "null")).code());
    assertEquals(
        "UNKNOWN_FIELD",
        reject(slot.replace("\"documentation\"", "\"name\": \"x\",\n  \"documentation\"")).code());
    assertEquals(
        "MISSING_FIELD",
        reject(link.replace("  \"targetId\": \"7b12aa00-0000-4000-8000-000000000003\",\n", ""))
            .code());
    assertEquals(
        "MISSING_FIELD",
        reject(
                object.replace(
                    "  \"classifierId\": \"7b12aa00-0000-4000-8000-000000000002\",\n", ""))
            .code());
  }

  @Test
  void interactionRecordsRoundTripAndAreStrict() throws Exception {
    var interaction =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "kind": "Interaction",
          "name": "Checkout",
          "visibility": "public",
          "documentation": "",
          "extensions": {}
        }
        """;
    var lifeline =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "kind": "Lifeline",
          "name": "",
          "typeId": "7b12aa00-0000-4000-8000-000000000002",
          "documentation": "",
          "extensions": {}
        }
        """;
    var message =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "order": "V",
          "kind": "Message",
          "name": "pay(total)",
          "messageSort": "synchCall",
          "enclosingId": "7b12aa00-0000-4000-8000-000000000002",
          "targetId": "7b12aa00-0000-4000-8000-000000000003",
          "documentation": "",
          "extensions": {}
        }
        """;
    var fragment =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "order": "k",
          "kind": "CombinedFragment",
          "interactionOperator": "alt",
          "documentation": "",
          "extensions": {}
        }
        """;
    var operand =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "order": "1",
          "kind": "InteractionOperand",
          "guard": "result = ok",
          "documentation": "",
          "extensions": {}
        }
        """;
    var records =
        new ArrayList<>(
            List.of(
                interaction,
                lifeline,
                lifeline.replace("\"7b12aa00-0000-4000-8000-000000000002\"", "null"),
                operand));
    for (var sort : MessageSort.values())
      records.add(message.replace("\"synchCall\"", "\"" + sort.jsonName() + "\""));
    for (var operator : InteractionOperator.values())
      records.add(fragment.replace("\"alt\"", "\"" + operator.jsonName() + "\""));
    for (var json : records) {
      var decoded = decode(json);
      assertEquals(
          json, new String(StrictJson.write(RecordCodec.encode(decoded)), StandardCharsets.UTF_8));
    }
    assertEquals("Lifeline", decode(lifeline).label());
    assertEquals("loop", decode(fragment.replace("alt", "loop")).label());
    assertEquals("[result = ok]", decode(operand).label());
    assertEquals("INVALID_VALUE", reject(interaction.replace("Checkout", "")).code());
    // ignore and consider need message lists and are not supported.
    assertEquals("INVALID_VALUE", reject(fragment.replace("alt", "ignore")).code());
    assertEquals("INVALID_VALUE", reject(message.replace("synchCall", "lostMessage")).code());
    // Messages, fragments and operands are ordered; lifelines are not.
    assertEquals("MISSING_FIELD", reject(message.replace("  \"order\": \"V\",\n", "")).code());
    assertEquals("MISSING_FIELD", reject(operand.replace("  \"order\": \"1\",\n", "")).code());
    assertEquals(
        "UNKNOWN_FIELD",
        reject(lifeline.replace("\"kind\"", "\"order\": \"V\",\n  \"kind\"")).code());
    // Combined fragments have no name.
    assertEquals(
        "UNKNOWN_FIELD",
        reject(fragment.replace("\"documentation\"", "\"name\": \"x\",\n  \"documentation\""))
            .code());
  }

  @Test
  void stateMachineRecordsRoundTripAndAreStrict() throws Exception {
    var machine =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "kind": "StateMachine",
          "name": "Order lifecycle",
          "visibility": "public",
          "documentation": "",
          "extensions": {}
        }
        """;
    var region =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "kind": "Region",
          "name": "",
          "documentation": "",
          "extensions": {}
        }
        """;
    var state =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "kind": "State",
          "name": "Created",
          "entry": "assign number",
          "doActivity": "",
          "exit": "",
          "documentation": "",
          "extensions": {}
        }
        """;
    var finalState =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "kind": "FinalState",
          "name": "",
          "documentation": "",
          "extensions": {}
        }
        """;
    var pseudostate =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "kind": "Pseudostate",
          "name": "",
          "pseudostateKind": "initial",
          "documentation": "",
          "extensions": {}
        }
        """;
    var transition =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "kind": "Transition",
          "name": "",
          "targetId": "7b12aa00-0000-4000-8000-000000000003",
          "trigger": "pay",
          "guard": "total > 0",
          "effect": "send receipt",
          "documentation": "",
          "extensions": {}
        }
        """;
    var records = new ArrayList<>(List.of(machine, region, state, finalState, transition));
    for (var kind : PseudostateKind.values())
      records.add(pseudostate.replace("\"initial\"", "\"" + kind.jsonName() + "\""));
    for (var json : records) {
      var decoded = decode(json);
      assertEquals(
          json, new String(StrictJson.write(RecordCodec.encode(decoded)), StandardCharsets.UTF_8));
    }
    // Regions, final states and pseudostates may be unnamed and label themselves by kind; states
    // need a name.
    assertEquals("Region", decode(region).label());
    assertEquals("Final state", decode(finalState).label());
    assertEquals("Deep history", decode(pseudostate.replace("initial", "deepHistory")).label());
    assertEquals("INVALID_VALUE", reject(state.replace("Created", "")).code());
    // Entry and exit points are not supported pseudostate kinds.
    assertEquals("INVALID_VALUE", reject(pseudostate.replace("initial", "entryPoint")).code());
    assertEquals("INVALID_VALUE", reject(transition.replace("\"pay\"", "\"a\\r\"")).code());
    assertEquals(
        "MISSING_FIELD",
        reject(transition.replace("  \"effect\": \"send receipt\",\n", "")).code());
    assertEquals("MISSING_FIELD", reject(state.replace("  \"doActivity\": \"\",\n", "")).code());
    // Regions have no visibility; state machines no isAbstract.
    assertEquals(
        "UNKNOWN_FIELD",
        reject(
                region.replace(
                    "\"documentation\"", "\"visibility\": \"public\",\n  \"documentation\""))
            .code());
    assertEquals(
        "UNKNOWN_FIELD",
        reject(machine.replace("\"documentation\"", "\"isAbstract\": false,\n  \"documentation\""))
            .code());
  }

  @Test
  void profileRecordsRoundTripAndAreStrict() throws Exception {
    var stereotype =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "kind": "Stereotype",
          "name": "Entity",
          "metaclasses": [
            "Class",
            "Component"
          ],
          "documentation": "",
          "extensions": {}
        }
        """;
    var decoded = (UmlStereotype) decode(stereotype);
    assertEquals(Set.of(ElementKind.CLASS, ElementKind.COMPONENT), decoded.metaclasses());
    assertEquals(
        stereotype,
        new String(StrictJson.write(RecordCodec.encode(decoded)), StandardCharsets.UTF_8));
    // Metaclasses are an unordered set written sorted by name: other orders parse but are not
    // canonical; duplicates, unknown kinds and profile content are invalid.
    var reordered =
        stereotype.replace("\"Class\",\n    \"Component\"", "\"Component\",\n    \"Class\"");
    assertEquals(decoded, decode(reordered));
    assertNotEquals(
        reordered,
        new String(
            StrictJson.write(RecordCodec.encode(decode(reordered))), StandardCharsets.UTF_8));
    assertEquals("INVALID_VALUE", reject(stereotype.replace("\"Component\"", "\"Class\"")).code());
    assertEquals("INVALID_VALUE", reject(stereotype.replace("\"Component\"", "\"Widget\"")).code());
    assertEquals(
        "INVALID_VALUE", reject(stereotype.replace("\"Component\"", "\"Stereotype\"")).code());
    assertEquals(
        "MISSING_FIELD",
        reject(
                stereotype.replace(
                    "  \"metaclasses\": [\n    \"Class\",\n    \"Component\"\n  ],\n", ""))
            .code());

    var application =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "kind": "StereotypeApplication",
          "stereotypeId": "7b12aa00-0000-4000-8000-000000000002",
          "values": {
            "7b12aa00-0000-4000-8000-000000000003": "orders",
            "f0000000-0000-4000-8000-000000000004": "line 1\\nline 2"
          },
          "documentation": "",
          "extensions": {}
        }
        """;
    var applied = (StereotypeApplication) decode(application);
    assertEquals(
        "line 1\nline 2",
        applied.values().get(UUID.fromString("f0000000-0000-4000-8000-000000000004")));
    assertEquals(
        application,
        new String(StrictJson.write(RecordCodec.encode(applied)), StandardCharsets.UTF_8),
        "values are keyed in code point order of the IDs");
    assertEquals(
        List.of(
            "stereotypeId",
            "values[7b12aa00-0000-4000-8000-000000000003]",
            "values[f0000000-0000-4000-8000-000000000004]"),
        applied.references().stream().map(Element.Reference::field).toList());
    assertEquals("INVALID_VALUE", reject(application.replace("\"orders\"", "null")).code());
    assertEquals(
        "INVALID_VALUE",
        reject(application.replace("7b12aa00-0000-4000-8000-000000000003", "Table")).code());
    assertEquals(
        "UNKNOWN_FIELD",
        reject(application.replace("\"documentation\"", "\"name\": \"\",\n  \"documentation\""))
            .code(),
        "applications have no name");
    var profile =
        """
        {
          "id": "0a6c1f9e-5d1b-4c3e-9f00-1234567890ab",
          "ownerId": "7b12aa00-0000-4000-8000-000000000001",
          "kind": "Profile",
          "name": "Persistence",
          "visibility": "public",
          "documentation": "",
          "extensions": {}
        }
        """;
    assertEquals("Persistence", decode(profile).label());
    assertEquals(
        profile,
        new String(StrictJson.write(RecordCodec.encode(decode(profile))), StandardCharsets.UTF_8));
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

  @Test
  void aNestedNodeViewWritesItsParentAndATopLevelOneDoesNot() throws Exception {
    var diagram = UUID.fromString("7b12aa00-0000-4000-8000-0000000000d1");
    var top =
        new DiagramNode(
            UUID.fromString("7b12aa00-0000-4000-8000-0000000000a1"),
            diagram,
            UUID.fromString("7b12aa00-0000-4000-8000-000000000001"),
            Geometry.round(10),
            Geometry.round(20),
            Geometry.round(300),
            Geometry.round(200),
            Style.DEFAULT,
            Extensions.NONE);
    var nested =
        new DiagramNode(
            UUID.fromString("7b12aa00-0000-4000-8000-0000000000a2"),
            diagram,
            UUID.fromString("7b12aa00-0000-4000-8000-000000000002"),
            top.id(),
            Geometry.round(20),
            Geometry.round(40),
            Geometry.round(100),
            Geometry.round(40),
            Style.DEFAULT,
            Extensions.NONE);
    var topText = new String(StrictJson.write(RecordCodec.encode(top)), StandardCharsets.UTF_8);
    assertFalse(topText.contains("parentId"));
    var bytes = StrictJson.write(RecordCodec.encode(nested));
    var text = new String(bytes, StandardCharsets.UTF_8);
    assertTrue(
        text.indexOf("\"elementId\"") < text.indexOf("\"parentId\"")
            && text.indexOf("\"parentId\"") < text.indexOf("\"x\""),
        text);
    var decoded = RecordCodec.decodeNode(StrictJson.parse(bytes), diagram);
    assertEquals(nested, decoded);
    assertArrayEquals(bytes, StrictJson.write(RecordCodec.encode(decoded)));
    var self = text.replace(top.id().toString(), nested.id().toString());
    var e =
        assertThrows(
            FormatException.class,
            () ->
                RecordCodec.decodeNode(
                    StrictJson.parse(self.getBytes(StandardCharsets.UTF_8)), diagram));
    assertEquals("INVALID_VALUE", e.code());
  }
}
