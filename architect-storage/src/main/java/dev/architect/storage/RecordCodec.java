package dev.architect.storage;

import dev.architect.model.*;
import dev.architect.model.json.JsonSyntaxException;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.JsonValue.*;
import dev.architect.model.json.StrictJson;
import java.math.BigDecimal;
import java.util.*;

/** Maps format version 1 records to JSON in schema field order, and back with strict checks. */
public final class RecordCodec {
  public static final String FORMAT = "architect-model";

  private RecordCodec() {}

  /** Validate the actual output against the same limits and schema as the reader. */
  static void validateEncoded(String path, byte[] bytes) throws java.io.IOException {
    if (bytes.length > ModelLayout.MAX_RECORD_BYTES)
      throw new java.io.IOException("Record exceeds 1 MiB: " + path);
    try {
      var json = StrictJson.parse(bytes);
      String expected;
      if (path.equals(ModelLayout.MANIFEST)) {
        decodeManifest(json);
        expected = ModelLayout.MANIFEST;
      } else if (path.startsWith("elements/")) {
        expected = ModelLayout.element(decodeElement(json).id());
      } else {
        var diagramId = UUID.fromString(path.split("/")[1]);
        if (path.contains("/nodes/"))
          expected = ModelLayout.node(diagramId, decodeNode(json, diagramId).id());
        else if (path.contains("/edges/"))
          expected = ModelLayout.edge(diagramId, decodeEdge(json, diagramId).id());
        else expected = ModelLayout.diagram(decodeDiagram(json).id());
      }
      if (!path.equals(expected)) throw new java.io.IOException("Record ID/path mismatch: " + path);
    } catch (JsonSyntaxException | FormatException e) {
      throw new java.io.IOException("Invalid record " + path + ": " + e.getMessage(), e);
    }
  }

  static boolean isCanonicalUuid(String value) {
    if (!value.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"))
      return false;
    return UUID.fromString(value).toString().equals(value);
  }

  // ---- encoding ---------------------------------------------------------------------------

  public static JsonValue encode(ModelManifest manifest) {
    var o = new LinkedHashMap<String, JsonValue>();
    o.put("format", str(FORMAT));
    o.put("formatVersion", new JsonNumber(Integer.toString(manifest.formatVersion())));
    o.put("modelId", id(manifest.modelId()));
    return new JsonObject(o);
  }

  public static JsonValue encode(Element element) {
    var o = new LinkedHashMap<String, JsonValue>();
    o.put("id", id(element.id()));
    if (element.ownerId() != null) o.put("ownerId", id(element.ownerId()));
    if (element instanceof Element.Ordered ordered) o.put("order", str(ordered.order().value()));
    o.put("kind", str(element.kind().jsonName()));
    switch (element) {
      case UmlModel m -> o.put("name", str(m.name()));
      case UmlPackage p -> named(o, p.name(), p.visibility());
      case UmlClass c -> {
        named(o, c.name(), c.visibility());
        o.put("isAbstract", bool(c.isAbstract()));
      }
      case UmlInterface i -> named(o, i.name(), i.visibility());
      case UmlPrimitiveType t -> named(o, t.name(), t.visibility());
      case UmlDataType t -> named(o, t.name(), t.visibility());
      case UmlComponent c -> {
        named(o, c.name(), c.visibility());
        o.put("isAbstract", bool(c.isAbstract()));
      }
      case UmlAttribute a -> {
        named(o, a.name(), a.visibility());
        o.put("typeId", idOrNull(a.typeId()));
        o.put("multiplicity", str(a.multiplicity().toString()));
        o.put("isStatic", bool(a.isStatic()));
        o.put("defaultValue", a.defaultValue() == null ? JsonNull.INSTANCE : str(a.defaultValue()));
      }
      case UmlOperation op -> {
        named(o, op.name(), op.visibility());
        o.put("returnTypeId", idOrNull(op.returnTypeId()));
        o.put("isAbstract", bool(op.isAbstract()));
        o.put("isStatic", bool(op.isStatic()));
      }
      case UmlParameter p -> {
        o.put("name", str(p.name()));
        o.put("direction", str(p.direction().jsonName()));
        o.put("typeId", idOrNull(p.typeId()));
        o.put("multiplicity", str(p.multiplicity().toString()));
      }
      case UmlPort p -> {
        named(o, p.name(), p.visibility());
        o.put("typeId", idOrNull(p.typeId()));
        o.put("multiplicity", str(p.multiplicity().toString()));
      }
      case Generalization g -> o.put("generalId", id(g.generalId()));
      case InterfaceRealization r -> o.put("contractId", id(r.contractId()));
      case Dependency d -> {
        o.put("name", str(d.name()));
        o.put("supplierId", id(d.supplierId()));
      }
      case Association a -> {
        o.put("name", str(a.name()));
        o.put("ends", new JsonArray(a.ends().stream().map(RecordCodec::encodeEnd).toList()));
      }
      case Usage u -> o.put("supplierId", id(u.supplierId()));
      case Connector c -> {
        o.put("name", str(c.name()));
        o.put("targetId", id(c.targetId()));
      }
      case UmlActor x -> {
        named(o, x.name(), x.visibility());
        o.put("isAbstract", bool(x.isAbstract()));
      }
      case UmlUseCase u -> {
        named(o, u.name(), u.visibility());
        o.put("isAbstract", bool(u.isAbstract()));
      }
      case ExtensionPoint p -> o.put("name", str(p.name()));
      case Include i -> o.put("additionId", id(i.additionId()));
      case Extend x -> {
        o.put("extendedCaseId", id(x.extendedCaseId()));
        o.put("extensionPointId", idOrNull(x.extensionPointId()));
        o.put("condition", str(x.condition()));
      }
      case UmlProfile p -> named(o, p.name(), p.visibility());
      case UmlStereotype st -> {
        o.put("name", str(st.name()));
        o.put(
            "metaclasses",
            new JsonArray(
                st.metaclasses().stream()
                    .map(ElementKind::jsonName)
                    .sorted(JsonValue.CODE_POINT_ORDER)
                    .map(RecordCodec::str)
                    .toList()));
      }
      case StereotypeApplication a -> {
        o.put("stereotypeId", id(a.stereotypeId()));
        var values = new LinkedHashMap<String, JsonValue>();
        a.values().forEach((tag, value) -> values.put(tag.toString(), str(value)));
        o.put("values", new JsonObject(values));
      }
      case PackageImport i -> {
        o.put("importedPackageId", id(i.importedPackageId()));
        o.put("visibility", str(i.visibility().jsonName()));
      }
      case PackageMerge m -> o.put("mergedPackageId", id(m.mergedPackageId()));
      case UmlNode n -> {
        named(o, n.name(), n.visibility());
        o.put("isAbstract", bool(n.isAbstract()));
      }
      case UmlDevice d -> {
        named(o, d.name(), d.visibility());
        o.put("isAbstract", bool(d.isAbstract()));
      }
      case UmlExecutionEnvironment x -> {
        named(o, x.name(), x.visibility());
        o.put("isAbstract", bool(x.isAbstract()));
      }
      case UmlArtifact a -> {
        named(o, a.name(), a.visibility());
        o.put("fileName", str(a.fileName()));
      }
      case Deployment d -> o.put("locationId", id(d.locationId()));
      case Manifestation m -> o.put("utilizedElementId", id(m.utilizedElementId()));
      case CommunicationPath c -> {
        o.put("name", str(c.name()));
        o.put("targetId", id(c.targetId()));
      }
      case UmlActivity a -> named(o, a.name(), a.visibility());
      case ActivityPartition p -> o.put("name", str(p.name()));
      case OpaqueAction a -> {
        o.put("name", str(a.name()));
        o.put("partitionId", idOrNull(a.partitionId()));
        // Written only when set, so nodes of earlier drafts keep their bytes (ADR 0008 §14).
        if (a.responsibleId() != null) o.put("responsibleId", id(a.responsibleId()));
      }
      case CallBehaviorAction a -> {
        o.put("name", str(a.name()));
        o.put("behaviorId", idOrNull(a.behaviorId()));
        o.put("partitionId", idOrNull(a.partitionId()));
        // Written only when set, so nodes of earlier drafts keep their bytes (ADR 0008 §14).
        if (a.responsibleId() != null) o.put("responsibleId", id(a.responsibleId()));
      }
      case CallOperationAction a -> {
        o.put("name", str(a.name()));
        o.put("operationId", idOrNull(a.operationId()));
        o.put("partitionId", idOrNull(a.partitionId()));
        // Written only when set, so nodes of earlier drafts keep their bytes (ADR 0008 §14).
        if (a.responsibleId() != null) o.put("responsibleId", id(a.responsibleId()));
      }
      case ControlNode c -> {
        o.put("name", str(c.name()));
        o.put("partitionId", idOrNull(c.partitionId()));
        // Written only when set, so nodes of earlier drafts keep their bytes (ADR 0008 §14).
        if (c.responsibleId() != null) o.put("responsibleId", id(c.responsibleId()));
      }
      case ObjectNode n -> {
        o.put("name", str(n.name()));
        o.put("typeId", idOrNull(n.typeId()));
        o.put("partitionId", idOrNull(n.partitionId()));
        // Written only when set, so nodes of earlier drafts keep their bytes (ADR 0008 §14).
        if (n.responsibleId() != null) o.put("responsibleId", id(n.responsibleId()));
      }
      case ActivityEdge f -> {
        o.put("name", str(f.name()));
        o.put("targetId", id(f.targetId()));
        o.put("guard", str(f.guard()));
      }
      case UmlStateMachine m -> named(o, m.name(), m.visibility());
      case Region r -> o.put("name", str(r.name()));
      case UmlState st -> {
        o.put("name", str(st.name()));
        o.put("entry", str(st.entry()));
        o.put("doActivity", str(st.doActivity()));
        o.put("exit", str(st.exit()));
      }
      case FinalState fs -> o.put("name", str(fs.name()));
      case Pseudostate ps -> {
        o.put("name", str(ps.name()));
        o.put("pseudostateKind", str(ps.pseudostateKind().jsonName()));
      }
      case Transition t -> {
        o.put("name", str(t.name()));
        o.put("targetId", id(t.targetId()));
        o.put("trigger", str(t.trigger()));
        o.put("guard", str(t.guard()));
        o.put("effect", str(t.effect()));
      }
      case UmlInteraction i -> named(o, i.name(), i.visibility());
      case Lifeline l -> {
        o.put("name", str(l.name()));
        o.put("typeId", idOrNull(l.typeId()));
        // Written only when set, so lifelines of earlier drafts keep their bytes (ADR 0008 §13).
        if (l.instanceId() != null) o.put("instanceId", id(l.instanceId()));
      }
      case Message m -> {
        o.put("name", str(m.name()));
        o.put("messageSort", str(m.messageSort().jsonName()));
        o.put("enclosingId", id(m.enclosingId()));
        o.put("targetId", id(m.targetId()));
      }
      case CombinedFragment c ->
          o.put("interactionOperator", str(c.interactionOperator().jsonName()));
      case InteractionOperand op -> o.put("guard", str(op.guard()));
      case InstanceSpecification i -> {
        o.put("name", str(i.name()));
        o.put("classifierId", idOrNull(i.classifierId()));
      }
      case Slot s -> {
        o.put("definingFeatureId", id(s.definingFeatureId()));
        o.put("value", str(s.value()));
      }
      case Link l -> {
        o.put("name", str(l.name()));
        o.put("associationId", idOrNull(l.associationId()));
        o.put("targetId", id(l.targetId()));
      }
    }
    o.put("documentation", str(element.documentation()));
    o.put("extensions", encode(element.extensions()));
    return new JsonObject(o);
  }

  private static JsonValue encodeEnd(AssociationEnd end) {
    var o = new LinkedHashMap<String, JsonValue>();
    o.put("id", id(end.id()));
    o.put("typeId", id(end.typeId()));
    o.put("name", str(end.name()));
    o.put("multiplicity", str(end.multiplicity().toString()));
    o.put("aggregation", str(end.aggregation().jsonName()));
    o.put("navigable", bool(end.navigable()));
    return new JsonObject(o);
  }

  public static JsonValue encode(Diagram diagram) {
    var o = new LinkedHashMap<String, JsonValue>();
    o.put("id", id(diagram.id()));
    o.put("ownerId", id(diagram.ownerId()));
    o.put("kind", str(diagram.kind().jsonName()));
    o.put("name", str(diagram.name()));
    o.put("documentation", str(diagram.documentation()));
    o.put("extensions", encode(diagram.extensions()));
    return new JsonObject(o);
  }

  public static JsonValue encode(DiagramNode node) {
    var o = new LinkedHashMap<String, JsonValue>();
    o.put("id", id(node.id()));
    o.put("elementId", id(node.elementId()));
    if (node.parentId() != null) o.put("parentId", id(node.parentId()));
    o.put("x", decimal(node.x()));
    o.put("y", decimal(node.y()));
    o.put("width", decimal(node.width()));
    o.put("height", decimal(node.height()));
    o.put("style", encode(node.style()));
    o.put("extensions", encode(node.extensions()));
    return new JsonObject(o);
  }

  public static JsonValue encode(DiagramEdge edge) {
    var o = new LinkedHashMap<String, JsonValue>();
    o.put("id", id(edge.id()));
    o.put("elementId", id(edge.elementId()));
    o.put("sourceId", id(edge.sourceId()));
    o.put("targetId", id(edge.targetId()));
    o.put(
        "points",
        new JsonArray(
            edge.points().stream()
                .map(
                    p -> {
                      var point = new LinkedHashMap<String, JsonValue>();
                      point.put("x", decimal(p.x()));
                      point.put("y", decimal(p.y()));
                      return (JsonValue) new JsonObject(point);
                    })
                .toList()));
    o.put("style", encode(edge.style()));
    o.put("extensions", encode(edge.extensions()));
    return new JsonObject(o);
  }

  private static JsonValue encode(Style style) {
    var o = new LinkedHashMap<String, JsonValue>();
    if (style.fillColor() != null) o.put("fillColor", str(style.fillColor()));
    if (style.lineColor() != null) o.put("lineColor", str(style.lineColor()));
    if (style.textColor() != null) o.put("textColor", str(style.textColor()));
    return new JsonObject(o);
  }

  private static JsonValue encode(Extensions extensions) {
    return new JsonObject(extensions.values());
  }

  private static void named(Map<String, JsonValue> o, String name, Visibility visibility) {
    o.put("name", str(name));
    o.put("visibility", str(visibility.jsonName()));
  }

  private static JsonValue str(String value) {
    return new JsonString(value);
  }

  private static JsonValue bool(boolean value) {
    return new JsonBoolean(value);
  }

  private static JsonValue id(UUID value) {
    return new JsonString(value.toString());
  }

  private static JsonValue idOrNull(UUID value) {
    return value == null ? JsonNull.INSTANCE : id(value);
  }

  private static JsonValue decimal(BigDecimal value) {
    return new JsonNumber(Geometry.format(value));
  }

  // ---- decoding ---------------------------------------------------------------------------

  /** Reads the manifest; the caller decides how to treat an unsupported version. */
  public static ModelManifest decodeManifest(JsonValue json) throws FormatException {
    var f = new Fields(json, "Manifest");
    if (!FORMAT.equals(f.string("format")))
      throw new FormatException("INVALID_VALUE", "Manifest \"format\" must be \"" + FORMAT + "\"");
    int version = f.integer("formatVersion");
    if (version < 1)
      throw new FormatException("INVALID_VALUE", "Manifest \"formatVersion\" must be positive");
    if (version > ModelManifest.CURRENT_VERSION) return new ModelManifest(version, new UUID(0, 0));
    var manifest = new ModelManifest(version, f.uuid("modelId"));
    f.end();
    return manifest;
  }

  public static Element decodeElement(JsonValue json) throws FormatException {
    var f = new Fields(json, "Element");
    var id = f.uuid("id");
    ElementKind kind;
    try {
      kind = ElementKind.fromJson(f.string("kind"));
    } catch (IllegalArgumentException e) {
      throw new FormatException("UNKNOWN_KIND", e.getMessage());
    }
    UUID owner = kind == ElementKind.MODEL ? null : f.uuid("ownerId");
    OrderKey order =
        switch (kind) {
          case ATTRIBUTE, OPERATION, PARAMETER, MESSAGE, COMBINED_FRAGMENT, INTERACTION_OPERAND ->
              f.order("order");
          default -> null;
        };
    Element element =
        switch (kind) {
          case MODEL -> new UmlModel(id, f.name("name"), f.text("documentation"), f.extensions());
          case PACKAGE ->
              new UmlPackage(
                  id,
                  owner,
                  f.name("name"),
                  f.visibility("visibility"),
                  f.text("documentation"),
                  f.extensions());
          case CLASS ->
              new UmlClass(
                  id,
                  owner,
                  f.name("name"),
                  f.visibility("visibility"),
                  f.bool("isAbstract"),
                  f.text("documentation"),
                  f.extensions());
          case INTERFACE ->
              new UmlInterface(
                  id,
                  owner,
                  f.name("name"),
                  f.visibility("visibility"),
                  f.text("documentation"),
                  f.extensions());
          case PRIMITIVE_TYPE ->
              new UmlPrimitiveType(
                  id,
                  owner,
                  f.name("name"),
                  f.visibility("visibility"),
                  f.text("documentation"),
                  f.extensions());
          case DATA_TYPE ->
              new UmlDataType(
                  id,
                  owner,
                  f.name("name"),
                  f.visibility("visibility"),
                  f.text("documentation"),
                  f.extensions());
          case COMPONENT ->
              new UmlComponent(
                  id,
                  owner,
                  f.name("name"),
                  f.visibility("visibility"),
                  f.bool("isAbstract"),
                  f.text("documentation"),
                  f.extensions());
          case ATTRIBUTE ->
              new UmlAttribute(
                  id,
                  owner,
                  order,
                  f.name("name"),
                  f.visibility("visibility"),
                  f.uuidOrNull("typeId"),
                  f.multiplicity("multiplicity"),
                  f.bool("isStatic"),
                  f.textOrNull("defaultValue"),
                  f.text("documentation"),
                  f.extensions());
          case OPERATION ->
              new UmlOperation(
                  id,
                  owner,
                  order,
                  f.name("name"),
                  f.visibility("visibility"),
                  f.uuidOrNull("returnTypeId"),
                  f.bool("isAbstract"),
                  f.bool("isStatic"),
                  f.text("documentation"),
                  f.extensions());
          case PARAMETER ->
              new UmlParameter(
                  id,
                  owner,
                  order,
                  f.name("name"),
                  f.enumValue("direction", ParameterDirection::fromJson),
                  f.uuidOrNull("typeId"),
                  f.multiplicity("multiplicity"),
                  f.text("documentation"),
                  f.extensions());
          case PORT ->
              new UmlPort(
                  id,
                  owner,
                  f.name("name"),
                  f.visibility("visibility"),
                  f.uuidOrNull("typeId"),
                  f.multiplicity("multiplicity"),
                  f.text("documentation"),
                  f.extensions());
          case GENERALIZATION ->
              new Generalization(
                  id, owner, f.uuid("generalId"), f.text("documentation"), f.extensions());
          case INTERFACE_REALIZATION ->
              new InterfaceRealization(
                  id, owner, f.uuid("contractId"), f.text("documentation"), f.extensions());
          case DEPENDENCY ->
              new Dependency(
                  id,
                  owner,
                  f.optionalName("name"),
                  f.uuid("supplierId"),
                  f.text("documentation"),
                  f.extensions());
          case ASSOCIATION -> {
            var name = f.optionalName("name");
            var ends = f.array("ends");
            if (ends.elements().size() != 2)
              throw new FormatException("INVALID_VALUE", "An association must have two ends");
            var decoded = new ArrayList<AssociationEnd>();
            for (var end : ends.elements()) decoded.add(decodeEnd(end));
            yield new Association(
                id, owner, name, decoded, f.text("documentation"), f.extensions());
          }
          case USAGE ->
              new Usage(id, owner, f.uuid("supplierId"), f.text("documentation"), f.extensions());
          case CONNECTOR ->
              new Connector(
                  id,
                  owner,
                  f.optionalName("name"),
                  f.uuid("targetId"),
                  f.text("documentation"),
                  f.extensions());
          case ACTOR ->
              new UmlActor(
                  id,
                  owner,
                  f.name("name"),
                  f.visibility("visibility"),
                  f.bool("isAbstract"),
                  f.text("documentation"),
                  f.extensions());
          case USE_CASE ->
              new UmlUseCase(
                  id,
                  owner,
                  f.name("name"),
                  f.visibility("visibility"),
                  f.bool("isAbstract"),
                  f.text("documentation"),
                  f.extensions());
          case EXTENSION_POINT ->
              new ExtensionPoint(
                  id, owner, f.name("name"), f.text("documentation"), f.extensions());
          case INCLUDE ->
              new Include(id, owner, f.uuid("additionId"), f.text("documentation"), f.extensions());
          case EXTEND ->
              new Extend(
                  id,
                  owner,
                  f.uuid("extendedCaseId"),
                  f.uuidOrNull("extensionPointId"),
                  f.text("condition"),
                  f.text("documentation"),
                  f.extensions());
          case PROFILE ->
              new UmlProfile(
                  id,
                  owner,
                  f.name("name"),
                  f.visibility("visibility"),
                  f.text("documentation"),
                  f.extensions());
          case STEREOTYPE ->
              new UmlStereotype(
                  id,
                  owner,
                  f.name("name"),
                  f.metaclasses("metaclasses"),
                  f.text("documentation"),
                  f.extensions());
          case STEREOTYPE_APPLICATION ->
              new StereotypeApplication(
                  id,
                  owner,
                  f.uuid("stereotypeId"),
                  f.tagValues("values"),
                  f.text("documentation"),
                  f.extensions());
          case PACKAGE_IMPORT ->
              new PackageImport(
                  id,
                  owner,
                  f.uuid("importedPackageId"),
                  f.enumValue(
                      "visibility", v -> PackageImport.checkVisibility(Visibility.fromJson(v))),
                  f.text("documentation"),
                  f.extensions());
          case PACKAGE_MERGE ->
              new PackageMerge(
                  id, owner, f.uuid("mergedPackageId"), f.text("documentation"), f.extensions());
          case NODE ->
              new UmlNode(
                  id,
                  owner,
                  f.name("name"),
                  f.visibility("visibility"),
                  f.bool("isAbstract"),
                  f.text("documentation"),
                  f.extensions());
          case DEVICE ->
              new UmlDevice(
                  id,
                  owner,
                  f.name("name"),
                  f.visibility("visibility"),
                  f.bool("isAbstract"),
                  f.text("documentation"),
                  f.extensions());
          case EXECUTION_ENVIRONMENT ->
              new UmlExecutionEnvironment(
                  id,
                  owner,
                  f.name("name"),
                  f.visibility("visibility"),
                  f.bool("isAbstract"),
                  f.text("documentation"),
                  f.extensions());
          case ARTIFACT ->
              new UmlArtifact(
                  id,
                  owner,
                  f.name("name"),
                  f.visibility("visibility"),
                  f.optionalName("fileName"),
                  f.text("documentation"),
                  f.extensions());
          case DEPLOYMENT ->
              new Deployment(
                  id, owner, f.uuid("locationId"), f.text("documentation"), f.extensions());
          case MANIFESTATION ->
              new Manifestation(
                  id, owner, f.uuid("utilizedElementId"), f.text("documentation"), f.extensions());
          case COMMUNICATION_PATH ->
              new CommunicationPath(
                  id,
                  owner,
                  f.optionalName("name"),
                  f.uuid("targetId"),
                  f.text("documentation"),
                  f.extensions());
          case ACTIVITY ->
              new UmlActivity(
                  id,
                  owner,
                  f.name("name"),
                  f.visibility("visibility"),
                  f.text("documentation"),
                  f.extensions());
          case ACTIVITY_PARTITION ->
              new ActivityPartition(
                  id, owner, f.name("name"), f.text("documentation"), f.extensions());
          case OPAQUE_ACTION ->
              new OpaqueAction(
                  id,
                  owner,
                  f.name("name"),
                  f.uuidOrNull("partitionId"),
                  f.has("responsibleId") ? f.uuid("responsibleId") : null,
                  f.text("documentation"),
                  f.extensions());
          case CALL_BEHAVIOR_ACTION ->
              new CallBehaviorAction(
                  id,
                  owner,
                  f.name("name"),
                  f.uuidOrNull("behaviorId"),
                  f.uuidOrNull("partitionId"),
                  f.has("responsibleId") ? f.uuid("responsibleId") : null,
                  f.text("documentation"),
                  f.extensions());
          case CALL_OPERATION_ACTION ->
              new CallOperationAction(
                  id,
                  owner,
                  f.name("name"),
                  f.uuidOrNull("operationId"),
                  f.uuidOrNull("partitionId"),
                  f.has("responsibleId") ? f.uuid("responsibleId") : null,
                  f.text("documentation"),
                  f.extensions());
          case INITIAL_NODE,
              ACTIVITY_FINAL_NODE,
              FLOW_FINAL_NODE,
              DECISION_NODE,
              MERGE_NODE,
              FORK_NODE,
              JOIN_NODE ->
              new ControlNode(
                  id,
                  kind,
                  owner,
                  f.optionalName("name"),
                  f.uuidOrNull("partitionId"),
                  f.has("responsibleId") ? f.uuid("responsibleId") : null,
                  f.text("documentation"),
                  f.extensions());
          case CENTRAL_BUFFER_NODE, DATA_STORE_NODE ->
              new ObjectNode(
                  id,
                  kind,
                  owner,
                  f.name("name"),
                  f.uuidOrNull("typeId"),
                  f.uuidOrNull("partitionId"),
                  f.has("responsibleId") ? f.uuid("responsibleId") : null,
                  f.text("documentation"),
                  f.extensions());
          case CONTROL_FLOW, OBJECT_FLOW ->
              new ActivityEdge(
                  id,
                  kind,
                  owner,
                  f.optionalName("name"),
                  f.uuid("targetId"),
                  f.text("guard"),
                  f.text("documentation"),
                  f.extensions());
          case STATE_MACHINE ->
              new UmlStateMachine(
                  id,
                  owner,
                  f.name("name"),
                  f.visibility("visibility"),
                  f.text("documentation"),
                  f.extensions());
          case REGION ->
              new Region(
                  id, owner, f.optionalName("name"), f.text("documentation"), f.extensions());
          case STATE ->
              new UmlState(
                  id,
                  owner,
                  f.name("name"),
                  f.text("entry"),
                  f.text("doActivity"),
                  f.text("exit"),
                  f.text("documentation"),
                  f.extensions());
          case FINAL_STATE ->
              new FinalState(
                  id, owner, f.optionalName("name"), f.text("documentation"), f.extensions());
          case PSEUDOSTATE ->
              new Pseudostate(
                  id,
                  owner,
                  f.optionalName("name"),
                  f.enumValue("pseudostateKind", PseudostateKind::fromJson),
                  f.text("documentation"),
                  f.extensions());
          case TRANSITION ->
              new Transition(
                  id,
                  owner,
                  f.optionalName("name"),
                  f.uuid("targetId"),
                  f.text("trigger"),
                  f.text("guard"),
                  f.text("effect"),
                  f.text("documentation"),
                  f.extensions());
          case INTERACTION ->
              new UmlInteraction(
                  id,
                  owner,
                  f.name("name"),
                  f.visibility("visibility"),
                  f.text("documentation"),
                  f.extensions());
          case LIFELINE ->
              new Lifeline(
                  id,
                  owner,
                  f.optionalName("name"),
                  f.uuidOrNull("typeId"),
                  f.has("instanceId") ? f.uuid("instanceId") : null,
                  f.text("documentation"),
                  f.extensions());
          case MESSAGE -> {
            var name = f.optionalName("name");
            var sort = f.enumValue("messageSort", MessageSort::fromJson);
            yield new Message(
                id,
                owner,
                f.uuid("enclosingId"),
                order,
                name,
                sort,
                f.uuid("targetId"),
                f.text("documentation"),
                f.extensions());
          }
          case COMBINED_FRAGMENT ->
              new CombinedFragment(
                  id,
                  owner,
                  order,
                  f.enumValue("interactionOperator", InteractionOperator::fromJson),
                  f.text("documentation"),
                  f.extensions());
          case INTERACTION_OPERAND ->
              new InteractionOperand(
                  id, owner, order, f.text("guard"), f.text("documentation"), f.extensions());
          case INSTANCE_SPECIFICATION ->
              new InstanceSpecification(
                  id,
                  owner,
                  f.optionalName("name"),
                  f.uuidOrNull("classifierId"),
                  f.text("documentation"),
                  f.extensions());
          case SLOT ->
              new Slot(
                  id,
                  owner,
                  f.uuid("definingFeatureId"),
                  f.text("value"),
                  f.text("documentation"),
                  f.extensions());
          case LINK ->
              new Link(
                  id,
                  owner,
                  f.optionalName("name"),
                  f.uuidOrNull("associationId"),
                  f.uuid("targetId"),
                  f.text("documentation"),
                  f.extensions());
        };
    f.end();
    return element;
  }

  private static AssociationEnd decodeEnd(JsonValue json) throws FormatException {
    var f = new Fields(json, "Association end");
    var end =
        new AssociationEnd(
            f.uuid("id"),
            f.uuid("typeId"),
            f.optionalName("name"),
            f.multiplicity("multiplicity"),
            f.enumValue("aggregation", Aggregation::fromJson),
            f.bool("navigable"));
    f.end();
    return end;
  }

  public static Diagram decodeDiagram(JsonValue json) throws FormatException {
    var f = new Fields(json, "Diagram");
    var diagram =
        new Diagram(
            f.uuid("id"),
            f.uuid("ownerId"),
            f.enumValue("kind", DiagramKind::fromJson),
            f.name("name"),
            f.text("documentation"),
            f.extensions());
    f.end();
    return diagram;
  }

  public static DiagramNode decodeNode(JsonValue json, UUID diagramId) throws FormatException {
    var f = new Fields(json, "Node view");
    var id = f.uuid("id");
    var element = f.uuid("elementId");
    var parent = f.has("parentId") ? f.uuid("parentId") : null;
    if (id.equals(parent))
      throw new FormatException("INVALID_VALUE", "A node view cannot be its own parent");
    var x = f.decimal("x");
    var y = f.decimal("y");
    var width = f.decimal("width");
    var height = f.decimal("height");
    if (width.signum() <= 0 || height.signum() <= 0)
      throw new FormatException("INVALID_VALUE", "Node view width and height must be positive");
    var node =
        new DiagramNode(
            id, diagramId, element, parent, x, y, width, height, f.style(), f.extensions());
    f.end();
    return node;
  }

  public static DiagramEdge decodeEdge(JsonValue json, UUID diagramId) throws FormatException {
    var f = new Fields(json, "Edge view");
    var id = f.uuid("id");
    var element = f.uuid("elementId");
    var source = f.uuid("sourceId");
    var target = f.uuid("targetId");
    var points = new ArrayList<Point>();
    for (var value : f.array("points").elements()) {
      var p = new Fields(value, "Edge point");
      points.add(new Point(p.decimal("x"), p.decimal("y")));
      p.end();
    }
    var edge =
        new DiagramEdge(id, diagramId, element, source, target, points, f.style(), f.extensions());
    f.end();
    return edge;
  }
}
