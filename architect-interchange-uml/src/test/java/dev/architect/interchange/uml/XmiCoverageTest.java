package dev.architect.interchange.uml;

import static dev.architect.profile.uml.UmlModels.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.Extensions;
import dev.architect.model.OrderKey;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.model.json.JsonValue.*;
import dev.architect.profile.uml.UmlModels;
import dev.architect.profiles.model.Snapshot;
import dev.architect.testkit.Ids;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * Kinds and values the shipped sample does not contain survive export and import into another model
 * (P7-60), and content that would be invalid in the target is left out and reported instead of
 * failing the import (P7-62).
 */
class XmiCoverageTest {
  private static final UUID MODEL = Ids.of("cov:model");
  private static final UUID OTHER = Ids.of("cov:other");

  private static final OrderKey ORDER = new OrderKey("V");

  static UUID id(String label) {
    return Ids.of("cov:" + label);
  }

  static Snapshot model() {
    var b = UmlModels.create(MODEL, "Coverage");
    b.add(id("pkg"), MODEL, "Package", "name", "Core", "visibility", "protected");
    b.add(id("base"), MODEL, "Package", "name", "Base");
    b.add(id("merge"), id("pkg"), "PackageMerge", "mergedPackage", id("base"));
    b.add(id("int"), id("base"), "PrimitiveType", "name", "Integer");
    b.add(
        id("shape"),
        id("pkg"),
        "Class",
        "name",
        "Shape",
        "isAbstract",
        true,
        "documentation",
        "Line one\nline \"two\" & <three>\ttabbed — ünïcødé 🙂",
        Extensions.of(
            Map.of(
                "com.example:meta",
                new JsonObject(
                    Map.of(
                        "n",
                        new JsonNumber("1.50"),
                        "list",
                        new JsonArray(List.of(JsonNull.INSTANCE)))))));
    b.add(
        id("circle"),
        id("pkg"),
        "Class",
        "name",
        "Circle",
        "isFinalSpecialization",
        true,
        "isLeaf",
        true,
        "redefinedClassifier",
        List.of(id("shape")));
    b.add(id("sub"), id("circle"), "Substitution", "supplier", id("shape"));
    b.add(id("abs"), id("circle"), "Abstraction", "supplier", id("drawable"));
    b.add(id("abs-map"), id("abs"), "OpaqueExpression", ORDER, "body", List.of("draw = paint"));
    b.add(id("real"), id("circle"), "Realization", "name", "realizes", "supplier", id("shape"));
    b.add(
        id("forms"),
        id("pkg"),
        "GeneralizationSet",
        "name",
        "forms",
        "isCovering",
        true,
        "isDisjoint",
        true,
        "powertype",
        id("drawable"),
        "generalization",
        List.of(id("gen")));
    // Templates: List<T> with an owned parameter and default, bound by IntList.
    b.add(id("list"), id("pkg"), "Class", "name", "List");
    b.add(id("list-sig"), id("list"), "RedefinableTemplateSignature", "name", "sig");
    b.add(
        id("list-t"),
        id("list-sig"),
        "ClassifierTemplateParameter",
        ORDER,
        "parameteredElement",
        id("t"),
        "default",
        id("t-default"),
        "allowSubstitutable",
        false,
        "constrainingClassifier",
        List.of(id("shape")));
    b.part(id("t"), id("list-t"), "ownedParameteredElement", "Class", "name", "T");
    b.part(id("t-default"), id("list-t"), "ownedDefault", "Class", "name", "Square");
    b.add(id("int-list"), id("pkg"), "Class", "name", "IntList");
    b.add(id("bind"), id("int-list"), "TemplateBinding", "signature", id("list-sig"));
    b.add(
        id("bind-t"),
        id("bind"),
        "TemplateParameterSubstitution",
        "formal",
        id("list-t"),
        "actual",
        id("circle"));
    b.add(id("norm-sig"), id("norm"), "TemplateSignature");
    b.add(
        id("norm-op"),
        id("norm-sig"),
        "OperationTemplateParameter",
        ORDER,
        "parameteredElement",
        id("draw"));
    b.add(
        id("gen"),
        id("circle"),
        "Generalization",
        "general",
        id("shape"),
        "isSubstitutable",
        false,
        "documentation",
        "Circles are shapes.");
    b.add(id("drawable"), id("pkg"), "Interface", "name", "Drawable", "visibility", "package");
    b.add(
        id("size"),
        id("drawable"),
        "Property",
        new OrderKey("8"),
        "name",
        "size",
        "visibility",
        "protected",
        "type",
        id("int"),
        "multiplicity",
        "2..5",
        "isStatic",
        true,
        "isReadOnly",
        true,
        "isOrdered",
        true,
        "isUnique",
        false,
        "isDerived",
        true,
        "isID",
        true,
        "isLeaf",
        true,
        "aggregation",
        "shared");
    b.add(
        id("size-default"),
        id("size"),
        "OpaqueExpression",
        new OrderKey("V"),
        "body",
        List.of("1 + 1"),
        "language",
        List.of("OCL"));
    b.add(
        id("draw"),
        id("drawable"),
        "Operation",
        new OrderKey("4"),
        "name",
        "draw",
        "isAbstract",
        true,
        "isStatic",
        true,
        "isQuery",
        true,
        "concurrency",
        "guarded",
        "raisedException",
        List.of(id("shape")));
    b.add(
        id("scale"),
        id("draw"),
        "Parameter",
        new OrderKey("2"),
        "name",
        "scale",
        "direction",
        "inout",
        "type",
        id("int"),
        "multiplicity",
        "0..1",
        "isStream",
        true,
        "effect",
        "update");
    b.part(id("pre"), id("draw"), "preconditions", "Constraint", "name", "ready");
    b.add(id("pre-spec"), id("pre"), "LiteralBoolean", ORDER, "value", true);
    b.part(id("post"), id("draw"), "postconditions", "Constraint");
    b.add(id("post-spec"), id("post"), "OpaqueExpression", ORDER, "body", List.of("drawn"));
    b.part(id("body"), id("draw"), "bodyCondition", "Constraint");
    b.add(id("body-spec"), id("body"), "LiteralBoolean", ORDER, "value", false);
    b.add(
        id("set"), id("draw"), "ParameterSet", "name", "scaled", "parameter", List.of(id("scale")));
    b.add(id("set-condition"), id("set"), "Constraint");
    b.add(id("set-condition-spec"), id("set-condition"), "LiteralBoolean", ORDER, "value", true);
    b.add(
        id("dep"),
        id("circle"),
        "Dependency",
        "name",
        "uses",
        "supplier",
        id("drawable"),
        "visibility",
        "private");
    b.add(id("comp"), id("pkg"), "Component", "name", "Renderer", "isAbstract", true);
    b.add(
        id("port"),
        id("comp"),
        "Port",
        "name",
        "out",
        "visibility",
        "private",
        "type",
        id("drawable"),
        "multiplicity",
        "0..3");
    // Simple and structured classifiers (4c step 6): signals, receptions, active classes, nested
    // classifiers, parts, port flags, connectors, collaborations, component realizations, n-ary
    // associations with qualifiers and association classes.
    b.add(id("redraw"), id("pkg"), "Signal", "name", "Redraw", "isAbstract", true);
    b.add(id("redraw-area"), id("redraw"), "Property", ORDER, "name", "area", "type", id("int"));
    b.add(id("painter"), id("pkg"), "Class", "name", "Easel", "isActive", true);
    b.add(id("painter-act"), id("painter"), "Activity", "name", "Run");
    b.add(id("brush"), id("painter"), "Class", "name", "Brush", "isFinalSpecialization", true);
    b.add(
        id("on-redraw"),
        id("painter"),
        "Reception",
        ORDER,
        "name",
        "Redraw",
        "signal",
        id("redraw"));
    b.add(
        id("on-redraw-area"),
        id("on-redraw"),
        "Parameter",
        ORDER,
        "name",
        "area",
        "type",
        id("int"));
    b.add(
        id("engine"), id("pkg"), "Component", "name", "Engine", "isIndirectlyInstantiated", false);
    b.add(
        id("engine-in"),
        id("engine"),
        "Port",
        "name",
        "in",
        "type",
        id("drawable"),
        "isConjugated",
        true,
        "isService",
        false,
        "isBehavior",
        true);
    b.add(
        id("engine-part"),
        id("comp"),
        "Property",
        ORDER,
        "name",
        "engine",
        "type",
        id("engine"),
        "aggregation",
        "composite",
        "multiplicity",
        "2");
    b.add(
        id("wire"),
        id("comp"),
        "Connector",
        "name",
        "wire",
        "ends",
        List.of(
            UmlModels.member(id("wire-0"), "role", id("port")),
            UmlModels.member(
                id("wire-1"),
                "role",
                id("engine-in"),
                "partWithPort",
                id("engine-part"),
                "multiplicity",
                "1..2")));
    b.add(id("comp-real"), id("comp"), "ComponentRealization", "supplier", id("circle"));
    b.add(id("observer"), id("pkg"), "Collaboration", "name", "Observer");
    b.add(id("subject"), id("observer"), "Property", ORDER, "name", "subject");
    b.add(id("watcher"), id("observer"), "Property", new OrderKey("k"), "name", "watcher");
    b.add(
        id("observed"),
        id("observer"),
        "Connector",
        "ends",
        List.of(
            UmlModels.member(id("observed-0"), "role", id("subject")),
            UmlModels.member(id("observed-1"), "role", id("watcher"))));
    b.add(
        id("observing"),
        id("comp"),
        "CollaborationUse",
        "name",
        "observing",
        "type",
        id("observer"),
        "roleBindings",
        List.of(
            UmlModels.member(
                id("observing-0"), "role", id("subject"), "element", id("engine-part"))));
    b.add(
        id("trio"),
        id("circle"),
        "Association",
        "name",
        "Trio",
        "isDerived",
        true,
        "ends",
        List.of(
            UmlModels.member(
                id("trio-0"), "multiplicity", "1", "aggregation", "none", "navigable", false),
            UmlModels.member(
                id("trio-1"),
                "type",
                id("shape"),
                "name",
                "shapes",
                "multiplicity",
                "0..*",
                "aggregation",
                "none",
                "navigable",
                true),
            UmlModels.member(
                id("trio-2"),
                "type",
                id("drawable"),
                "multiplicity",
                "1",
                "aggregation",
                "none",
                "navigable",
                false,
                "qualifiers",
                List.of(id("trio-key")))));
    b.add(id("trio-key"), id("trio"), "Property", ORDER, "name", "key", "type", id("int"));
    b.add(
        id("membership"),
        id("shape"),
        "AssociationClass",
        "name",
        "Membership",
        "ends",
        List.of(
            UmlModels.member(
                id("membership-0"), "multiplicity", "1", "aggregation", "none", "navigable", false),
            UmlModels.member(
                id("membership-1"),
                "type",
                id("circle"),
                "multiplicity",
                "0..*",
                "aggregation",
                "none",
                "navigable",
                true)));
    b.part(
        id("since"),
        id("membership"),
        "ownedAttributes",
        "Property",
        ORDER,
        "name",
        "since",
        "type",
        id("int"));
    b.add(id("actor"), id("pkg"), "Actor", "name", "Painter", "isAbstract", true);
    b.add(id("uc"), id("pkg"), "UseCase", "name", "Paint");
    b.add(id("uc2"), id("pkg"), "UseCase", "name", "Sketch");
    b.add(id("ext"), id("uc2"), "Extend", "extendedCase", id("uc"));
    b.add(id("inc"), id("uc"), "Include", "addition", id("uc2"));
    b.add(id("node"), id("pkg"), "Node", "name", "Server");
    b.add(id("env"), id("node"), "ExecutionEnvironment", "name", "JVM");
    b.add(id("jar"), id("pkg"), "Artifact", "name", "app.jar", "fileName", "app-1.0.jar");
    b.add(id("deploy"), id("jar"), "Deployment", "location", id("env"));
    // Nodes executed by an actor, a component and an object (ADR 0008 §14): lanes.
    b.add(id("start"), id("act"), "InitialNode", "responsible", id("actor"));
    b.add(id("store"), id("act"), "DataStoreNode", "name", "Canvas", "type", id("shape"));
    b.add(id("stop"), id("act"), "FlowFinalNode", "name", "done", "responsible", id("obj"));
    b.add(id("point"), id("base"), "DataType", "name", "Point", "visibility", "package");
    b.add(id("color"), id("base"), "Enumeration", "name", "Color", "isAbstract", true);
    b.add(id("red"), id("color"), "EnumerationLiteral", "name", "red");
    b.add(id("green"), id("color"), "EnumerationLiteral", "name", "green");
    b.add(id("px"), id("point"), "Property", new OrderKey("V"), "name", "x", "type", id("int"));
    b.add(id("norm"), id("point"), "Operation", new OrderKey("V"), "name", "norm");
    b.add(
        id("norm-result"),
        id("norm"),
        "Parameter",
        new OrderKey("V"),
        "direction",
        "return",
        "type",
        id("int"),
        "multiplicity",
        "0..1");
    b.add(
        id("call"),
        id("act"),
        "CallOperationAction",
        "name",
        "Render",
        "operation",
        id("draw"),
        "responsible",
        id("comp"));
    b.add(id("unbound"), id("act"), "CallOperationAction", "name", "Later");
    b.add(id("f1"), id("start"), "ObjectFlow", "target", id("store"));
    b.part(id("f1-guard"), id("f1"), "guard", "OpaqueExpression", ORDER, "body", List.of("ready"));
    b.part(id("f1-weight"), id("f1"), "weight", "LiteralUnlimitedNatural", ORDER, "value", "*");
    b.add(id("f2"), id("store"), "ControlFlow", "name", "next", "target", id("stop"));
    // Activities, pins and calls (4c step 9): parameter nodes, partitions in several dimensions,
    // interruptible regions, variables, pins of every kind, structured nodes, exception handlers.
    b.add(
        id("act"),
        id("pkg"),
        "Activity",
        "name",
        "Draw",
        "isReadOnly",
        true,
        "isSingleExecution",
        true);
    b.add(id("a-act-p"), id("act"), "Parameter", ORDER, "name", "canvas", "type", id("shape"));
    b.add(
        id("a-act-pn"),
        id("act"),
        "ActivityParameterNode",
        "name",
        "canvas",
        "parameter",
        id("a-act-p"),
        "type",
        id("shape"));
    b.add(id("a-lane"), id("act"), "ActivityPartition", "name", "Studio", "isDimension", true);
    b.add(
        id("a-sublane"),
        id("a-lane"),
        "ActivityPartition",
        "name",
        "Desk",
        "isExternal",
        true,
        "represents",
        id("shape"));
    b.add(id("a-zone"), id("act"), "InterruptibleActivityRegion", "name", "Zone");
    b.add(
        id("a-counter"),
        id("act"),
        "Variable",
        "name",
        "n",
        "type",
        id("int"),
        "multiplicity",
        "0..1");
    b.add(
        id("a-paint"),
        id("act"),
        "OpaqueAction",
        "name",
        "Paint",
        "isLocallyReentrant",
        true,
        "body",
        List.of("fill()"),
        "language",
        List.of("JS"),
        "partition",
        List.of(id("a-lane"), id("a-sublane")),
        "inInterruptibleRegion",
        List.of(id("a-zone")));
    b.add(
        id("a-paint-in"),
        id("a-paint"),
        "InputPin",
        new OrderKey("G"),
        "name",
        "brush",
        "type",
        id("shape"),
        "ordering",
        "LIFO",
        "isControl",
        true,
        "isControlType",
        true,
        "multiplicity",
        "0..*",
        "inState",
        List.of(id("idle")));
    b.add(
        id("a-paint-out"),
        id("a-paint"),
        "OutputPin",
        new OrderKey("V"),
        "name",
        "done",
        "isUnique",
        true);
    b.part(id("a-paint-pre"), id("a-paint"), "localPrecondition", "Constraint", "name", "ready");
    b.add(id("a-paint-pre-x"), id("a-paint-pre"), "LiteralBoolean", ORDER, "value", true);
    b.add(id("a-recover"), id("act"), "OpaqueAction", "name", "Recover");
    b.add(
        id("a-recover-in"),
        id("a-recover"),
        "InputPin",
        new OrderKey("G"),
        "name",
        "error",
        "type",
        id("shape"));
    b.add(
        id("a-handler"),
        id("a-paint"),
        "ExceptionHandler",
        "handlerBody",
        id("a-recover"),
        "exceptionInput",
        id("a-recover-in"),
        "exceptionType",
        List.of(id("shape")));
    b.part(
        id("a-call-target"),
        id("call"),
        "target",
        "InputPin",
        new OrderKey("G"),
        "name",
        "self",
        "type",
        id("comp"));
    b.part(id("a-call-arg"), id("call"), "argument", "ValuePin", new OrderKey("V"), "name", "size");
    b.part(id("a-call-arg-v"), id("a-call-arg"), "value", "LiteralInteger", ORDER, "value", 3);
    b.part(
        id("a-call-from"),
        id("call"),
        "argument",
        "ActionInputPin",
        new OrderKey("k"),
        "name",
        "from");
    b.add(id("a-compute"), id("a-call-from"), "OpaqueAction", "name", "Compute");
    b.add(id("a-compute-out"), id("a-compute"), "OutputPin", new OrderKey("G"), "name", "value");
    b.add(
        id("a-call-res"),
        id("call"),
        "OutputPin",
        new OrderKey("m"),
        "name",
        "ok",
        "type",
        id("int"));
    b.add(id("a-choose"), id("act"), "OpaqueBehavior", "name", "choose");
    b.add(
        id("a-pick"),
        id("act"),
        "DecisionNode",
        "decisionInput",
        id("a-choose"),
        "decisionInputFlow",
        id("a-f-pick"));
    b.add(
        id("a-f-pick"),
        id("a-paint-out"),
        "ObjectFlow",
        "target",
        id("a-pick"),
        "isMulticast",
        true,
        "selection",
        id("a-choose"),
        "transformation",
        id("a-choose"),
        "interrupts",
        id("a-zone"),
        "partition",
        List.of(id("a-lane")));
    b.add(id("a-meet"), id("act"), "JoinNode", "isCombineDuplicate", false);
    b.add(id("a-meet-spec"), id("a-meet"), "LiteralBoolean", ORDER, "value", true);
    b.add(
        id("a-buffer"),
        id("act"),
        "CentralBufferNode",
        "name",
        "Queue",
        "ordering",
        "ordered",
        "selection",
        id("a-choose"),
        "isControlType",
        true);
    b.add(id("a-buffer-bound"), id("a-buffer"), "LiteralInteger", ORDER, "value", 5);
    b.add(
        id("a-f-meet"), id("a-pick"), "ObjectFlow", "target", id("a-meet"), "isMultireceive", true);
    b.add(id("a-block"), id("act"), "StructuredActivityNode", "name", "Block", "mustIsolate", true);
    b.add(id("a-block-in"), id("a-block"), "InputPin", new OrderKey("G"), "name", "in");
    b.add(id("a-block-out"), id("a-block"), "OutputPin", new OrderKey("V"), "name", "out");
    b.add(id("a-step"), id("a-block"), "OpaqueAction", "name", "Step");
    b.add(id("a-block-v"), id("a-block"), "Variable", "name", "i");
    b.add(id("a-f-step"), id("a-block-in"), "ObjectFlow", "target", id("a-step"));
    b.add(id("a-f-block"), id("a-step"), "ControlFlow", "target", id("a-block-out"));
    b.add(
        id("a-repaint"),
        id("painter-act"),
        "OpaqueAction",
        "name",
        "Repaint",
        "redefinedNode",
        List.of(id("a-paint")));
    b.add(id("a-repaint-end"), id("painter-act"), "ActivityFinalNode");
    b.add(
        id("a-f-repaint"),
        id("a-repaint"),
        "ControlFlow",
        "target",
        id("a-repaint-end"),
        "redefinedEdge",
        List.of(id("f2")));
    // Actions (4c step 9c): structural feature, variable, link, object and event actions, and
    // conditional, loop, sequence and expansion nodes.
    b.add(
        id("b-read"),
        id("act"),
        "ReadStructuralFeatureAction",
        "name",
        "Read area",
        "structuralFeature",
        id("redraw-area"));
    b.add(
        id("b-read-o"),
        id("b-read"),
        "InputPin",
        new OrderKey("G"),
        "name",
        "o",
        "type",
        id("redraw"));
    b.add(
        id("b-read-r"),
        id("b-read"),
        "OutputPin",
        new OrderKey("V"),
        "name",
        "r",
        "type",
        id("int"));
    b.add(
        id("b-add"),
        id("act"),
        "AddStructuralFeatureValueAction",
        "name",
        "Add",
        "structuralFeature",
        id("redraw-area"),
        "isReplaceAll",
        true);
    b.part(id("b-add-o"), id("b-add"), "object", "InputPin", new OrderKey("G"), "name", "o");
    b.part(id("b-add-v"), id("b-add"), "value", "InputPin", new OrderKey("V"), "name", "v");
    b.add(
        id("b-remove"),
        id("act"),
        "RemoveStructuralFeatureValueAction",
        "name",
        "Remove",
        "structuralFeature",
        id("redraw-area"),
        "isRemoveDuplicates",
        true);
    b.add(
        id("b-clearf"),
        id("act"),
        "ClearStructuralFeatureAction",
        "name",
        "Clear",
        "structuralFeature",
        id("redraw-area"));
    b.add(id("b-var"), id("act"), "Variable", "name", "count", "type", id("int"));
    b.add(
        id("b-readv"),
        id("act"),
        "ReadVariableAction",
        "name",
        "Read count",
        "variable",
        id("b-var"));
    b.add(
        id("b-addv"),
        id("act"),
        "AddVariableValueAction",
        "name",
        "Add count",
        "variable",
        id("b-var"));
    b.part(id("b-addv-at"), id("b-addv"), "insertAt", "InputPin", new OrderKey("G"), "name", "at");
    b.add(
        id("b-removev"),
        id("act"),
        "RemoveVariableValueAction",
        "name",
        "Remove count",
        "variable",
        id("b-var"));
    b.add(
        id("b-clearv"),
        id("act"),
        "ClearVariableAction",
        "name",
        "Clear count",
        "variable",
        id("b-var"));
    b.add(
        id("b-link"),
        id("act"),
        "CreateLinkAction",
        "name",
        "Link",
        "association",
        id("trio"),
        "endData",
        List.of(
            UmlModels.member(id("b-link-d0"), "value", id("b-link-a"), "isReplaceAll", true),
            UmlModels.member(id("b-link-d1"), "value", id("b-link-b"), "isReplaceAll", false),
            UmlModels.member(
                id("b-link-d2"),
                "value",
                id("b-link-c"),
                "isReplaceAll",
                false,
                "qualifiers",
                List.of(
                    UmlModels.member(
                        id("b-link-q"), "qualifier", id("trio-key"), "value", id("b-link-k"))))));
    b.add(id("b-link-a"), id("b-link"), "InputPin", new OrderKey("G"), "name", "a");
    b.add(id("b-link-b"), id("b-link"), "InputPin", new OrderKey("V"), "name", "b");
    b.add(id("b-link-c"), id("b-link"), "InputPin", new OrderKey("k"), "name", "c");
    b.add(id("b-link-k"), id("b-link"), "InputPin", new OrderKey("m"), "name", "k");
    b.add(
        id("b-unlink"),
        id("act"),
        "DestroyLinkAction",
        "name",
        "Unlink",
        "association",
        id("trio"),
        "endData",
        List.of(
            UmlModels.member(id("b-unlink-d0"), "isDestroyDuplicates", true),
            UmlModels.member(id("b-unlink-d1"), "isDestroyDuplicates", false),
            UmlModels.member(id("b-unlink-d2"), "isDestroyDuplicates", false)));
    b.add(
        id("b-readlink"),
        id("act"),
        "ReadLinkAction",
        "name",
        "Shapes",
        "association",
        id("trio"),
        "endData",
        List.of(
            UmlModels.member(id("b-rl-d0"), "value", id("b-rl-a")),
            UmlModels.member(id("b-rl-d1")),
            UmlModels.member(id("b-rl-d2"), "value", id("b-rl-c"))));
    b.add(id("b-rl-a"), id("b-readlink"), "InputPin", new OrderKey("G"), "name", "a");
    b.add(id("b-rl-c"), id("b-readlink"), "InputPin", new OrderKey("V"), "name", "c");
    b.add(
        id("b-rl-r"),
        id("b-readlink"),
        "OutputPin",
        new OrderKey("k"),
        "name",
        "shapes",
        "multiplicity",
        "0..*");
    b.add(
        id("b-linkobj"),
        id("act"),
        "CreateLinkObjectAction",
        "name",
        "Member",
        "association",
        id("membership"),
        "endData",
        List.of(
            UmlModels.member(id("b-lo-d0"), "isReplaceAll", false),
            UmlModels.member(id("b-lo-d1"), "isReplaceAll", false)));
    b.add(
        id("b-clearassoc"),
        id("act"),
        "ClearAssociationAction",
        "name",
        "Clear trio",
        "association",
        id("trio"));
    b.add(
        id("b-readend"),
        id("act"),
        "ReadLinkObjectEndAction",
        "name",
        "End",
        "association",
        id("membership"),
        "end",
        2);
    b.add(
        id("b-readq"),
        id("act"),
        "ReadLinkObjectEndQualifierAction",
        "name",
        "Key",
        "qualifier",
        id("trio-key"));
    b.add(
        id("b-create"), id("act"), "CreateObjectAction", "name", "New", "classifier", id("shape"));
    b.add(
        id("b-destroy"),
        id("act"),
        "DestroyObjectAction",
        "name",
        "Drop",
        "isDestroyLinks",
        true,
        "isDestroyOwnedObjects",
        true);
    b.add(id("b-self"), id("act"), "ReadSelfAction", "name", "Self");
    b.add(id("b-extent"), id("act"), "ReadExtentAction", "name", "All", "classifier", id("shape"));
    b.add(
        id("b-is"),
        id("act"),
        "ReadIsClassifiedObjectAction",
        "name",
        "Is",
        "classifier",
        id("shape"),
        "isDirect",
        true);
    b.add(
        id("b-reclass"),
        id("act"),
        "ReclassifyObjectAction",
        "name",
        "Become",
        "isReplaceAll",
        true,
        "newClassifier",
        List.of(id("shape")),
        "oldClassifier",
        List.of(id("circle")));
    b.add(
        id("b-reduce"),
        id("act"),
        "ReduceAction",
        "name",
        "Sum",
        "isOrdered",
        true,
        "reducer",
        id("a-choose"));
    b.add(id("b-raise"), id("act"), "RaiseExceptionAction", "name", "Fail");
    b.add(id("b-startc"), id("act"), "StartClassifierBehaviorAction", "name", "Start");
    b.add(
        id("b-starto"),
        id("act"),
        "StartObjectBehaviorAction",
        "name",
        "Run",
        "isSynchronous",
        false);
    b.add(id("b-same"), id("act"), "TestIdentityAction", "name", "Same");
    b.part(id("b-same-1"), id("b-same"), "first", "InputPin", new OrderKey("G"), "name", "x");
    b.part(id("b-same-2"), id("b-same"), "second", "InputPin", new OrderKey("V"), "name", "y");
    b.add(id("b-value"), id("act"), "ValueSpecificationAction", "name", "Three");
    b.add(id("b-value-v"), id("b-value"), "LiteralInteger", ORDER, "value", 3);
    b.add(
        id("b-accept"), id("act"), "AcceptEventAction", "name", "On redraw", "isUnmarshall", true);
    b.add(id("b-accept-t"), id("b-accept"), "Trigger", "event", id("ev-signal"));
    b.add(
        id("b-accept-r"),
        id("b-accept"),
        "OutputPin",
        new OrderKey("G"),
        "name",
        "area",
        "type",
        id("int"));
    b.add(id("b-acceptc"), id("act"), "AcceptCallAction", "name", "On paint");
    b.add(id("b-acceptc-t"), id("b-acceptc"), "Trigger", "name", "paint", "event", id("ev-call"));
    b.part(
        id("b-acceptc-ri"),
        id("b-acceptc"),
        "returnInformation",
        "OutputPin",
        new OrderKey("G"),
        "name",
        "ri");
    b.add(
        id("b-reply"), id("act"), "ReplyAction", "name", "Reply", "replyToCall", id("b-acceptc-t"));
    b.part(
        id("b-reply-ri"),
        id("b-reply"),
        "returnInformation",
        "InputPin",
        new OrderKey("G"),
        "name",
        "ri");
    b.add(
        id("b-unmarshall"),
        id("act"),
        "UnmarshallAction",
        "name",
        "Open",
        "unmarshallType",
        id("redraw"));
    b.add(id("b-send"), id("act"), "SendSignalAction", "name", "Send", "signal", id("redraw"));
    b.add(
        id("b-broadcast"),
        id("act"),
        "BroadcastSignalAction",
        "name",
        "Shout",
        "signal",
        id("redraw"));
    b.add(id("b-sendobj"), id("act"), "SendObjectAction", "name", "Post");
    b.part(
        id("b-sendobj-req"),
        id("b-sendobj"),
        "argument",
        "InputPin",
        new OrderKey("G"),
        "name",
        "req");
    b.part(
        id("b-sendobj-t"), id("b-sendobj"), "target", "InputPin", new OrderKey("V"), "name", "to");
    b.add(
        id("b-if"),
        id("act"),
        "ConditionalNode",
        "name",
        "If",
        "isAssured",
        true,
        "isDeterminate",
        true);
    b.add(id("b-if-test"), id("b-if"), "OpaqueAction", "name", "Test");
    b.add(id("b-if-d"), id("b-if-test"), "OutputPin", new OrderKey("G"), "name", "d");
    b.add(id("b-if-body"), id("b-if"), "OpaqueAction", "name", "Body");
    b.add(id("b-if-out"), id("b-if-body"), "OutputPin", new OrderKey("G"), "name", "out");
    b.add(id("b-if-res"), id("b-if"), "OutputPin", new OrderKey("G"), "name", "res");
    b.add(
        id("b-clause"),
        id("b-if"),
        "Clause",
        "test",
        List.of(id("b-if-test")),
        "body",
        List.of(id("b-if-body")),
        "decider",
        id("b-if-d"),
        "bodyOutput",
        List.of(id("b-if-out")));
    b.add(id("b-clause2"), id("b-if"), "Clause", "predecessorClause", List.of(id("b-clause")));
    b.add(
        id("b-loop"),
        id("act"),
        "LoopNode",
        "name",
        "Loop",
        "isTestedFirst",
        true,
        "setupPart",
        List.of(id("b-loop-setup")),
        "test",
        List.of(id("b-loop-test")),
        "bodyPart",
        List.of(id("b-loop-body")),
        "decider",
        id("b-loop-d"),
        "bodyOutput",
        List.of(id("b-loop-out")));
    b.add(id("b-loop-setup"), id("b-loop"), "OpaqueAction", "name", "Setup");
    b.add(id("b-loop-test"), id("b-loop"), "OpaqueAction", "name", "More");
    b.add(id("b-loop-d"), id("b-loop-test"), "OutputPin", new OrderKey("G"), "name", "d");
    b.add(id("b-loop-body"), id("b-loop"), "OpaqueAction", "name", "Step");
    b.add(id("b-loop-out"), id("b-loop-body"), "OutputPin", new OrderKey("G"), "name", "next");
    b.part(
        id("b-loop-var"),
        id("b-loop"),
        "loopVariable",
        "OutputPin",
        new OrderKey("G"),
        "name",
        "i");
    b.add(id("b-loop-in"), id("b-loop"), "InputPin", new OrderKey("V"), "name", "i0");
    b.part(
        id("b-loop-res"),
        id("b-loop"),
        "structuredNodeOutput",
        "OutputPin",
        new OrderKey("k"),
        "name",
        "n");
    b.add(
        id("b-seq"),
        id("act"),
        "SequenceNode",
        "name",
        "Seq",
        "executableNode",
        List.of(id("b-seq-2"), id("b-seq-1")));
    b.add(id("b-seq-1"), id("b-seq"), "OpaqueAction", "name", "One");
    b.add(id("b-seq-2"), id("b-seq"), "OpaqueAction", "name", "Two");
    b.add(id("b-each"), id("act"), "ExpansionRegion", "name", "Each", "mode", "parallel");
    b.add(
        id("b-each-in"),
        id("act"),
        "ExpansionNode",
        "name",
        "shapes",
        "type",
        id("shape"),
        "regionAsInput",
        id("b-each"));
    b.add(
        id("b-each-out"),
        id("act"),
        "ExpansionNode",
        "name",
        "done",
        "regionAsOutput",
        id("b-each"));
    b.add(id("profile"), id("pkg"), "Profile", "name", "Paint & Co");
    // Profiles (UB-S3): extensions, one required and one of an abstract metaclass, an icon and
    // the profile's application; element imports with an alias (UB-S4).
    b.stereotype(id("st"), id("profile"), "Color tag", "Property", "Signal", "Classifier");
    b.put(
        UmlModels.item(
            UmlModels.extension(id("st"), "Signal"),
            id("st"),
            "Extension",
            "metaclass",
            new Literal("Signal"),
            "isRequired",
            true,
            "name",
            "Colored"));
    b.put(
        UmlModels.item(
            id("st"),
            id("profile"),
            "Stereotype",
            "name",
            "Color tag",
            "icons",
            List.of(
                UmlModels.member(
                    id("st-icon"),
                    "format",
                    "SVG",
                    "location",
                    "icons/color.svg",
                    "content",
                    "<svg/>"))));
    b.add(id("redraw-app"), id("redraw"), "StereotypeApplication", "stereotype", id("st"));
    b.add(
        id("apply"),
        MODEL,
        "ProfileApplication",
        "appliedProfile",
        id("profile"),
        "isStrict",
        true);
    b.add(id("uri"), id("base"), "Package", "name", "Library", "uri", "http://example.com/library");
    b.add(
        id("import-int"),
        id("pkg"),
        "ElementImport",
        "importedElement",
        id("int"),
        "alias",
        "Int",
        "visibility",
        "private");
    b.add(
        id("hue"), id("st"), "Property", new OrderKey("V"), "name", "hue value", "type", id("int"));
    b.add(id("hue-default"), id("hue"), "LiteralInteger", ORDER, "value", 0);
    b.add(
        id("app"),
        id("size"),
        "StereotypeApplication",
        "stereotype",
        id("st"),
        "values",
        taggedValues(id("app"), Map.of(id("hue"), "12\nthirteen")));
    // Objects (ADR 0008 §13): anonymous and unclassified ones, a multi-line slot value, and
    // lifelines representing objects, with and without their own name and type.
    b.add(
        id("obj"),
        id("pkg"),
        "InstanceSpecification",
        "classifier",
        List.of(id("drawable"), id("shape")));
    b.add(id("obj-spec"), id("obj"), "LiteralString", ORDER, "value", "a drawing");
    b.add(
        id("slot"), id("obj"), "Slot", "definingFeature", id("size"), "documentation", "Measured.");
    b.add(id("slot-1"), id("slot"), "OpaqueExpression", ORDER, "body", List.of("2\nor 3"));
    b.add(id("slot-2"), id("slot"), "LiteralString", new OrderKey("k"), "value", "three");
    b.add(id("slot-3"), id("slot"), "LiteralString", new OrderKey("s"), "value", "");
    b.add(id("empty-slot"), id("obj"), "Slot", "definingFeature", id("size"));
    b.add(id("blank"), id("pkg"), "InstanceSpecification", "name", "nobody");
    // Comments, constraints and values (UML clauses 7 and 8).
    b.add(
        id("note"),
        id("pkg"),
        "Comment",
        "body",
        "Shapes are drawn.",
        "annotatedElement",
        List.of(id("circle"), id("shape")));
    b.add(id("circle-name"), id("circle"), "StringExpression", ORDER);
    b.add(id("circle-name-1"), id("circle-name"), "LiteralString", ORDER, "value", "Cir");
    b.add(
        id("circle-name-2"), id("circle-name"), "LiteralString", new OrderKey("k"), "value", "cle");
    b.add(
        id("positive"),
        id("drawable"),
        "Constraint",
        "name",
        "positive",
        "constrainedElement",
        List.of(id("size")));
    b.add(
        id("positive-spec"), id("positive"), "Expression", ORDER, "symbol", ">", "type", id("int"));
    b.add(
        id("positive-a"),
        id("positive-spec"),
        "LiteralReal",
        ORDER,
        "value",
        new java.math.BigDecimal("1.50"));
    b.add(id("positive-b"), id("positive-spec"), "LiteralNull", new OrderKey("k"));
    b.add(id("ext-condition"), id("ext"), "Constraint");
    b.add(id("ext-condition-spec"), id("ext-condition"), "LiteralBoolean", ORDER, "value", true);
    b.add(id("now"), id("pkg"), "TimeObservation", "name", "now", "event", id("circle"));
    b.add(
        id("span"),
        id("pkg"),
        "DurationObservation",
        "name",
        "span",
        "event",
        List.of(id("circle"), id("shape")),
        "firstEvent",
        List.of(true, false));
    b.add(
        id("t-min"),
        id("pkg"),
        "TimeExpression",
        new OrderKey("1"),
        "observation",
        List.of(id("now")));
    b.add(id("t-max"), id("pkg"), "TimeExpression", new OrderKey("2"));
    b.add(id("t-max-expr"), id("t-max"), "LiteralInteger", ORDER, "value", 5);
    b.add(
        id("soon"),
        id("pkg"),
        "TimeConstraint",
        "name",
        "soon",
        "constrainedElement",
        List.of(id("circle")),
        "firstEvent",
        false);
    b.add(
        id("soon-spec"), id("soon"), "TimeInterval", ORDER, "min", id("t-min"), "max", id("t-max"));
    b.add(
        id("d-min"), id("pkg"), "Duration", new OrderKey("3"), "observation", List.of(id("span")));
    b.add(id("d-max"), id("pkg"), "Duration", new OrderKey("4"));
    b.add(id("d-max-expr"), id("d-max"), "LiteralInteger", ORDER, "value", 3);
    b.add(
        id("quick"),
        id("pkg"),
        "DurationConstraint",
        "constrainedElement",
        List.of(id("circle"), id("shape")),
        "firstEvent",
        List.of(true, true));
    b.add(
        id("quick-spec"),
        id("quick"),
        "DurationInterval",
        ORDER,
        "min",
        id("d-min"),
        "max",
        id("d-max"));
    b.add(id("i-min"), id("pkg"), "LiteralInteger", new OrderKey("5"), "value", 1);
    b.add(id("i-max"), id("pkg"), "LiteralUnlimitedNatural", new OrderKey("6"), "value", "*");
    b.add(id("range"), id("pkg"), "IntervalConstraint", "constrainedElement", List.of(id("size")));
    b.add(id("range-spec"), id("range"), "Interval", ORDER, "min", id("i-min"), "max", id("i-max"));
    b.add(id("ia"), id("pkg"), "Interaction", "name", "Paint it");
    b.add(id("ll"), id("ia"), "Lifeline", "instance", id("obj"));
    b.add(
        id("ll2"),
        id("ia"),
        "Lifeline",
        "name",
        "who",
        "type",
        id("drawable"),
        "instance",
        id("blank"));
    // Interactions (4c step 9, UB-S8): gates, lost and found messages with signatures and
    // arguments, interaction uses and part decompositions, state invariants, continuations,
    // general orderings, executions and interaction constraints.
    b.add(id("q-ia"), id("painter"), "Interaction", "name", "Draw it");
    b.add(id("q-a"), id("q-ia"), "Lifeline", "name", "a", "type", id("painter"));
    b.add(id("q-b"), id("q-ia"), "Lifeline", "name", "b", "type", id("shape"));
    b.add(
        id("q-c"),
        id("q-ia"),
        "Lifeline",
        "name",
        "x",
        "represents",
        id("px"),
        "decomposedAs",
        id("q-pd"));
    b.add(id("q-c-sel"), id("q-c"), "LiteralInteger", ORDER, "value", 1);
    b.add(id("q-gate"), id("q-ia"), "Gate", "name", "start");
    b.add(id("q-act"), id("q-ia"), "OpaqueAction", "name", "Work");
    b.add(
        id("q-m0"),
        id("q-gate"),
        "Message",
        new OrderKey("1"),
        "name",
        "go",
        "messageSort",
        "asynchCall",
        "receiver",
        id("q-a"),
        "enclosing",
        id("q-ia"));
    b.add(
        id("q-m1"),
        id("q-a"),
        "Message",
        new OrderKey("2"),
        "name",
        "paint",
        "messageSort",
        "synchCall",
        "receiver",
        id("q-b"),
        "enclosing",
        id("q-ia"),
        "signature",
        id("paint"));
    b.add(id("q-m1-arg"), id("q-m1"), "OpaqueExpression", ORDER, "body", List.of("size"));
    b.add(
        id("q-m2"),
        id("q-b"),
        "Message",
        new OrderKey("3"),
        "name",
        "paint",
        "messageSort",
        "reply",
        "receiver",
        id("q-a"),
        "enclosing",
        id("q-ia"));
    b.add(
        id("q-lost"),
        id("q-a"),
        "Message",
        new OrderKey("4"),
        "name",
        "Redraw",
        "messageSort",
        "asynchSignal",
        "enclosing",
        id("q-ia"),
        "signature",
        id("redraw"));
    b.add(
        id("q-found"),
        id("q-ia"),
        "Message",
        new OrderKey("5"),
        "name",
        "tick",
        "messageSort",
        "asynchSignal",
        "receiver",
        id("q-b"),
        "enclosing",
        id("q-ia"));
    b.add(
        id("q-cf"),
        id("q-ia"),
        "CombinedFragment",
        new OrderKey("6"),
        "interactionOperator",
        "alt");
    b.add(id("q-cfg"), id("q-cf"), "Gate", "name", "out");
    b.add(id("q-op1"), id("q-cf"), "InteractionOperand", ORDER);
    b.add(id("q-op1-g"), id("q-op1"), "InteractionConstraint");
    b.part(
        id("q-op1-g-s"),
        id("q-op1-g"),
        "specification",
        "OpaqueExpression",
        ORDER,
        "body",
        List.of("ready"));
    b.add(
        id("q-m3"),
        id("q-a"),
        "Message",
        new OrderKey("1"),
        "name",
        "next",
        "messageSort",
        "asynchCall",
        "receiver",
        id("q-b"),
        "enclosing",
        id("q-op1"));
    b.add(
        id("q-cont"),
        id("q-op1"),
        "Continuation",
        new OrderKey("2"),
        "name",
        "done",
        "setting",
        false,
        "covered",
        List.of(id("q-a"), id("q-b")));
    b.add(
        id("q-loop"),
        id("q-ia"),
        "CombinedFragment",
        new OrderKey("7"),
        "interactionOperator",
        "loop");
    b.add(id("q-lop"), id("q-loop"), "InteractionOperand", ORDER);
    b.add(id("q-lop-g"), id("q-lop"), "InteractionConstraint");
    b.part(
        id("q-lop-g-s"),
        id("q-lop-g"),
        "specification",
        "LiteralBoolean",
        new OrderKey("1"),
        "value",
        true);
    b.part(
        id("q-lop-g-min"),
        id("q-lop-g"),
        "minint",
        "LiteralInteger",
        new OrderKey("2"),
        "value",
        1);
    b.part(
        id("q-lop-g-max"),
        id("q-lop-g"),
        "maxint",
        "LiteralInteger",
        new OrderKey("3"),
        "value",
        3);
    b.add(
        id("q-ign"),
        id("q-ia"),
        "ConsiderIgnoreFragment",
        new OrderKey("8"),
        "interactionOperator",
        "ignore",
        "message",
        List.of(id("paint")));
    b.add(id("q-ign-op"), id("q-ign"), "InteractionOperand", ORDER);
    b.add(
        id("q-use"),
        id("q-ia"),
        "InteractionUse",
        new OrderKey("9"),
        "name",
        "again",
        "refersTo",
        id("ia"),
        "covered",
        List.of(id("q-a")),
        "returnValueRecipient",
        id("px"));
    b.part(
        id("q-use-arg"), id("q-use"), "argument", "LiteralInteger", new OrderKey("1"), "value", 2);
    b.part(
        id("q-use-ret"),
        id("q-use"),
        "returnValue",
        "LiteralInteger",
        new OrderKey("2"),
        "value",
        0);
    b.add(id("q-use-g"), id("q-use"), "Gate", "name", "in");
    b.add(
        id("q-pd"),
        id("q-ia"),
        "PartDecomposition",
        new OrderKey("A"),
        "refersTo",
        id("ia"),
        "covered",
        List.of(id("q-c")));
    b.add(id("q-si"), id("q-ia"), "StateInvariant", new OrderKey("B"), "covered", id("q-b"));
    b.add(id("q-si-c"), id("q-si"), "Constraint");
    b.add(id("q-si-c-s"), id("q-si-c"), "OpaqueExpression", ORDER, "body", List.of("valid"));
    b.add(
        id("q-aes"),
        id("q-ia"),
        "ActionExecutionSpecification",
        new OrderKey("C"),
        "covered",
        id("q-b"),
        "start",
        id("q-m1"),
        "finish",
        id("q-m2"),
        "action",
        id("q-act"));
    b.add(
        id("q-bes"),
        id("q-ia"),
        "BehaviorExecutionSpecification",
        new OrderKey("D"),
        "covered",
        id("q-a"),
        "start",
        id("q-m0"),
        "finish",
        id("q-m2"),
        "behavior",
        id("paint-impl"));
    b.add(
        id("q-go"),
        id("q-ia"),
        "GeneralOrdering",
        "name",
        "first",
        "before",
        id("q-m1"),
        "after",
        id("q-m3"));
    // Use cases, deployments and information flows (4c step 9, UB-S5): subjects, artifact
    // features and nested artifacts, deployment specifications, deployments to parts and
    // instances, information items and flows.
    b.add(
        id("u-uc"),
        id("pkg"),
        "UseCase",
        "name",
        "Print",
        "subject",
        List.of(id("comp"), id("painter")));
    b.add(id("u-jar"), id("pkg"), "Artifact", "name", "print.jar");
    b.add(id("u-jar-v"), id("u-jar"), "Property", ORDER, "name", "version");
    b.add(id("u-jar-op"), id("u-jar"), "Operation", ORDER, "name", "main");
    b.add(id("u-lib"), id("u-jar"), "Artifact", "name", "lib.jar");
    b.add(id("u-dep"), id("u-jar"), "Deployment", "location", id("env"));
    b.add(
        id("u-spec"),
        id("u-dep"),
        "DeploymentSpecification",
        "name",
        "print.xml",
        "deploymentLocation",
        "/opt/print",
        "executionLocation",
        "jvm-1");
    b.add(id("u-cluster"), id("pkg"), "Node", "name", "Cluster");
    b.add(
        id("u-srv"),
        id("u-cluster"),
        "Property",
        ORDER,
        "name",
        "srv",
        "type",
        id("node"),
        "aggregation",
        "composite");
    b.add(id("u-dep-part"), id("u-lib"), "Deployment", "location", id("u-srv"));
    b.add(
        id("u-srv1"),
        id("pkg"),
        "InstanceSpecification",
        "name",
        "srv1",
        "classifier",
        List.of(id("node")));
    b.add(
        id("u-jar1"),
        id("pkg"),
        "InstanceSpecification",
        "name",
        "jar1",
        "classifier",
        List.of(id("u-jar")));
    b.add(id("u-dep-inst"), id("u-jar1"), "Deployment", "location", id("u-srv1"));
    b.add(
        id("u-item"),
        id("pkg"),
        "InformationItem",
        "name",
        "Picture",
        "represented",
        List.of(id("painter")));
    b.add(id("u-real"), id("actor"), "Dependency", "supplier", id("comp"));
    b.add(
        id("u-flow"),
        id("pkg"),
        "InformationFlow",
        "name",
        "pictures",
        "conveyed",
        List.of(id("u-item")),
        "informationSource",
        List.of(id("actor")),
        "informationTarget",
        List.of(id("comp")),
        "realization",
        List.of(id("u-real")));
    // Common behavior (4c step 8): opaque and function behaviors with parameters, specifications
    // and preconditions, events of each kind, triggers with ports, state behaviors and effects.
    b.add(id("paint"), id("painter"), "Operation", ORDER, "name", "paint");
    b.add(
        id("paint-impl"),
        id("painter"),
        "OpaqueBehavior",
        "name",
        "paintImpl",
        "specification",
        id("paint"),
        "isReentrant",
        false,
        "body",
        List.of("paint()", "self.dirty"),
        "language",
        List.of("Java", "OCL"));
    b.part(id("paint-pre"), id("paint-impl"), "preconditions", "Constraint", "name", "ready");
    b.add(id("area-fn"), id("pkg"), "FunctionBehavior", "name", "area");
    b.add(id("area-in"), id("area-fn"), "Parameter", ORDER, "name", "side", "type", id("int"));
    b.add(
        id("area-out"),
        id("area-fn"),
        "Parameter",
        new OrderKey("W"),
        "direction",
        "return",
        "type",
        id("int"));
    b.add(id("ev-signal"), id("pkg"), "SignalEvent", "signal", id("redraw"));
    b.add(id("ev-call"), id("pkg"), "CallEvent", "name", "painted", "operation", id("paint"));
    b.add(id("ev-any"), id("pkg"), "AnyReceiveEvent");
    b.add(id("ev-change"), id("pkg"), "ChangeEvent");
    b.add(id("ev-change-e"), id("ev-change"), "OpaqueExpression", ORDER, "body", List.of("dirty"));
    b.add(id("ev-time"), id("pkg"), "TimeEvent", "isRelative", true);
    b.add(id("ev-time-when"), id("ev-time"), "TimeExpression", ORDER);
    b.add(id("ev-time-expr"), id("ev-time-when"), "LiteralInteger", ORDER, "value", 5);
    b.add(id("life"), id("painter"), "StateMachine", "name", "Life");
    b.add(id("life-r"), id("life"), "Region");
    b.add(id("idle"), id("life-r"), "State", "name", "Idle");
    b.part(id("idle-in"), id("idle"), "entry", "OpaqueBehavior", "body", List.of("reset()"));
    b.part(id("idle-do"), id("idle"), "doActivity", "OpaqueBehavior", "name", "wait");
    b.part(id("idle-out"), id("idle"), "exit", "Activity", "name", "Leave");
    b.add(id("busy"), id("life-r"), "State", "name", "Busy");
    b.add(id("go"), id("idle"), "Transition", "target", id("busy"));
    b.add(
        id("go-signal"),
        id("go"),
        "Trigger",
        "event",
        id("ev-signal"),
        "port",
        List.of(id("engine-in")));
    b.add(id("go-time"), id("go"), "Trigger", "name", "tick", "event", id("ev-time"));
    b.add(id("go-effect"), id("go"), "OpaqueBehavior", "body", List.of("paint()"));
    // 4c step 9: state invariants, deferrable triggers, internal and local transitions, submachine
    // states with connection points, redefinition by an extending machine, protocols.
    b.part(id("idle-inv"), id("idle"), "stateInvariant", "Constraint");
    b.add(id("idle-inv-x"), id("idle-inv"), "OpaqueExpression", ORDER, "body", List.of("ready"));
    b.add(id("idle-defer"), id("idle"), "Trigger", "event", id("ev-any"));
    b.add(id("idle-self"), id("idle"), "Transition", "kind", "internal", "target", id("idle"));
    b.add(id("idle-self-t"), id("idle-self"), "Trigger", "event", id("ev-change"));
    b.add(id("busy-r"), id("busy"), "Region");
    b.add(id("inner"), id("busy-r"), "State", "name", "Inner");
    b.add(id("busy-inner"), id("busy"), "Transition", "kind", "local", "target", id("inner"));
    b.add(id("done"), id("life-r"), "FinalState");
    b.add(id("submachine"), id("painter"), "StateMachine", "name", "Sub");
    b.add(id("sub-in"), id("submachine"), "Pseudostate", "name", "start", "kind", "entryPoint");
    b.add(id("sub-out"), id("submachine"), "Pseudostate", "name", "stop", "kind", "exitPoint");
    b.add(id("sub-r"), id("submachine"), "Region");
    b.add(id("work"), id("sub-r"), "State", "name", "Work");
    b.add(id("sub-start"), id("sub-in"), "Transition", "kind", "local", "target", id("work"));
    b.add(id("work-stop"), id("work"), "Transition", "target", id("sub-out"));
    b.add(id("nested"), id("life-r"), "State", "name", "Nested", "submachine", id("submachine"));
    b.add(
        id("nested-c"),
        id("nested"),
        "ConnectionPointReference",
        "name",
        "via",
        "entry",
        List.of(id("sub-in")),
        "exit",
        List.of(id("sub-out")));
    b.add(id("busy-nested"), id("busy"), "Transition", "target", id("nested-c"));
    b.add(
        id("life2"),
        id("painter"),
        "StateMachine",
        "name",
        "Life2",
        "redefinedBehavior",
        List.of(id("life")));
    b.add(id("life2-r"), id("life2"), "Region", "extendedRegion", id("life-r"));
    b.add(id("idle2"), id("life2-r"), "State", "name", "Idle", "redefinedVertex", id("idle"));
    b.add(
        id("go2"),
        id("idle2"),
        "Transition",
        "target",
        id("idle2"),
        "redefinedTransition",
        id("go"));
    b.add(id("draw"), id("drawable"), "Operation", new OrderKey("y"), "name", "draw");
    b.add(id("ev-draw"), id("pkg"), "CallEvent", "operation", id("draw"));
    b.add(id("draw-p"), id("drawable"), "ProtocolStateMachine", "name", "DrawProtocol");
    b.add(id("draw-p-r"), id("draw-p"), "Region");
    b.add(id("draw-p-i"), id("draw-p-r"), "Pseudostate");
    b.add(id("ready"), id("draw-p-r"), "State", "name", "Ready");
    b.add(id("drawn"), id("draw-p-r"), "State", "name", "Drawn");
    b.add(id("draw-p-start"), id("draw-p-i"), "ProtocolTransition", "target", id("ready"));
    b.add(id("ready-drawn"), id("ready"), "ProtocolTransition", "target", id("drawn"));
    b.add(id("ready-drawn-t"), id("ready-drawn"), "Trigger", "event", id("ev-draw"));
    b.part(id("ready-drawn-pre"), id("ready-drawn"), "guard", "Constraint");
    b.add(
        id("ready-drawn-pre-x"),
        id("ready-drawn-pre"),
        "OpaqueExpression",
        ORDER,
        "body",
        List.of("visible"));
    b.part(id("ready-drawn-post"), id("ready-drawn"), "postCondition", "Constraint");
    b.add(id("base-if"), id("pkg"), "Interface", "name", "Base");
    b.add(id("base-p"), id("base-if"), "ProtocolStateMachine", "name", "BaseProtocol");
    b.add(id("base-p-r"), id("base-p"), "Region");
    b.add(id("draw-p-c"), id("draw-p"), "ProtocolConformance", "generalMachine", id("base-p"));
    b.add(id("engine-ctl"), id("engine"), "Port", "name", "ctl", "protocol", id("draw-p"));
    return b.build();
  }

  static Snapshot apply(Snapshot model, dev.architect.interchange.ImportPlan plan) {
    return XmiFixtureTest.apply(model, plan);
  }

  static dev.architect.interchange.ImportPlan plan(
      Snapshot model, UUID target, byte[] xmi, long seed) throws Exception {
    return XmiFixtureTest.plan(model, target, xmi, seed);
  }

  /** {@code item} with its ID, owner, references and tagged-value member IDs mapped. */
  static Item remap(Item item, Map<UUID, UUID> map) {
    var id = map.get(item.id());
    var values = new TreeMap<String, Value>();
    item.values().forEach((k, v) -> values.put(k, remap(v, map, id)));
    return new Item(
        id,
        map.get(item.ownerId()),
        item.ownerRole(),
        item.order(),
        item.stereotype(),
        values,
        item.extensions());
  }

  private static Value remap(Value v, Map<UUID, UUID> map, UUID application) {
    return switch (v) {
      case Ref r -> new Ref(map.getOrDefault(r.target(), r.target()));
      case Many m -> new Many(m.values().stream().map(e -> remap(e, map, application)).toList());
      case Struct s -> {
        var fields = new TreeMap<String, Value>();
        s.fields().forEach((k, f) -> fields.put(k, remap(f, map, application)));
        var member =
            fields.get("tag") instanceof Ref tag
                ? UUID.nameUUIDFromBytes(
                    (application + "/" + tag.target()).getBytes(StandardCharsets.UTF_8))
                : s.memberId();
        yield new Struct(member, fields);
      }
      default -> v;
    };
  }

  @Test
  void everyKindAndValueSurvivesAnImportIntoAnotherModel() throws Exception {
    var export = assertRoundTrip(model());
    assertTrue(export.text().contains("xmlns:Paint_x20__x26__x20_Co="));
  }

  /**
   * Exports {@code original} (rooted at {@link #MODEL}), imports the file into an empty model and
   * checks that every item comes back equal apart from its ID and order key, and that exporting the
   * import gives the same file.
   */
  static dev.architect.interchange.Export assertRoundTrip(Snapshot original) throws Exception {
    var export = UmlXmi.INSTANCE.export(original);
    assertTrue(
        export.report().stream().allMatch(l -> l.code().equals("NAME_CHANGED")),
        export.report().toString());
    var empty = UmlModels.create(OTHER, "Coverage").build();
    var plan = plan(empty, OTHER, export.bytes(), 3);
    assertEquals(List.of(), plan.report(), plan.report()::toString);
    var imported = apply(empty, plan);

    var map = new HashMap<UUID, UUID>();
    map.put(MODEL, OTHER);
    for (var e : imported.items())
      ExternalIds.of(e)
          .flatMap(i -> ExternalIds.parseNativeId(i.id()))
          .ifPresent(source -> map.put(source, e.id()));
    assertEquals(original.items().size(), map.size());
    for (var e : original.items()) {
      if (e.id().equals(MODEL)) continue;
      var copy = imported.item(map.get(e.id())).orElseThrow();
      var expected = remap(e, map).withOrder(copy.order());
      var withoutIdentity = copy.withExtensions(ExternalIds.with(copy.extensions(), null));
      assertEquals(expected, withoutIdentity, text(e, "name"));
    }
    assertEquals(
        export.text().replace(ExternalIds.nativeId(MODEL), ExternalIds.nativeId(OTHER)),
        UmlXmi.INSTANCE.export(imported).text());
    return export;
  }

  @Test
  void topLevelActivityContentIsWrittenInAGeneratedActivityWithItsLanes() throws Exception {
    var model =
        UmlModels.edit(model())
            .add(id("top"), id("pkg"), "OpaqueAction", "name", "Sketch", "responsible", id("actor"))
            .add(id("go"), id("pkg"), "InitialNode")
            .add(id("go-top"), id("go"), "ControlFlow", "target", id("top"))
            .build();
    var export = UmlXmi.INSTANCE.export(model);
    assertTrue(
        export.report().stream()
            .anyMatch(
                l -> l.code().equals("ACTIVITY_GENERATED") && l.message().contains("3 activity")),
        export.report().toString());
    var generated = ExternalIds.nativeId(id("pkg")) + "-activity";
    assertTrue(export.text().contains("xmi:id=\"" + generated + "\""), export.text());
    assertTrue(export.text().contains("represents=\"" + ExternalIds.nativeId(id("actor")) + "\""));
    // Imported again, the content is an activity's, still executed by the actor.
    var empty = UmlModels.create(OTHER, "Coverage").build();
    var imported = apply(empty, plan(empty, OTHER, export.bytes(), 3));
    var sketch =
        imported.items().stream()
            .filter(e -> e.stereotype().name().equals("OpaqueAction"))
            .filter(e -> text(e, "name").equals("Sketch"))
            .findFirst()
            .orElseThrow();
    assertEquals("Activity", imported.item(sketch.ownerId()).orElseThrow().stereotype().name());
    assertEquals("Painter", text(imported.item(ref(sketch, "responsible")).orElseThrow(), "name"));
    assertTrue(
        imported.items().stream()
            .noneMatch(
                e ->
                    e.stereotype().name().equals("ActivityPartition")
                        && text(e, "name").equals("Painter")),
        "lanes are not imported as partitions");
  }

  @Test
  void aLinkOfNoAssociationIsReportedInsteadOfWritten() {
    var model =
        UmlModels.edit(model()).add(id("link"), id("obj"), "Link", "target", id("blank")).build();
    var export = UmlXmi.INSTANCE.export(model);
    assertTrue(
        export.report().stream()
            .anyMatch(l -> l.code().equals("LINK_NOT_EXPORTED") && l.metaclass().equals("Link")),
        export.report().toString());
    assertFalse(export.text().contains(ExternalIds.nativeId(id("link"))));
  }

  @Test
  void instanceSpecificationsOfAssociationsImportAsLinks() throws Exception {
    var xmi =
        """
        <xmi:XMI xmlns:xmi="http://www.omg.org/spec/XMI/20131001" xmlns:uml="http://www.omg.org/spec/UML/20161101">
          <uml:Model xmi:id="m" name="M">
            <packagedElement xmi:type="uml:Class" xmi:id="a" name="A">
              <ownedAttribute xmi:id="n" name="n"/>
            </packagedElement>
            <packagedElement xmi:type="uml:Class" xmi:id="b" name="B"/>
            <packagedElement xmi:type="uml:Association" xmi:id="ab" memberEnd="ea eb">
              <ownedEnd xmi:id="ea" type="a" association="ab"/>
              <ownedEnd xmi:id="eb" type="b" association="ab"/>
            </packagedElement>
            <packagedElement xmi:type="uml:InstanceSpecification" xmi:id="a1" name="a1" classifier="a">
              <slot xmi:id="s1" definingFeature="n">
                <value xmi:type="uml:LiteralInteger" xmi:id="v1" value="4"/>
                <value xmi:type="uml:LiteralInteger" xmi:id="v2" value="5"/>
              </slot>
            </packagedElement>
            <packagedElement xmi:type="uml:InstanceSpecification" xmi:id="b1" classifier="b"/>
            <packagedElement xmi:type="uml:InstanceSpecification" xmi:id="l" classifier="ab">
              <slot xmi:id="ls1" definingFeature="eb">
                <value xmi:type="uml:InstanceValue" xmi:id="lv1" instance="b1"/>
              </slot>
              <slot xmi:id="ls2" definingFeature="ea">
                <value xmi:type="uml:InstanceValue" xmi:id="lv2" instance="a1"/>
              </slot>
            </packagedElement>
            <packagedElement xmi:type="uml:InstanceSpecification" xmi:id="half" classifier="ab">
              <slot xmi:id="hs" definingFeature="ea">
                <value xmi:type="uml:InstanceValue" xmi:id="hv" instance="a1"/>
              </slot>
            </packagedElement>
          </uml:Model>
        </xmi:XMI>
        """;
    var empty = UmlModels.create(OTHER, "Target").build();
    var plan = plan(empty, OTHER, xmi.getBytes(StandardCharsets.UTF_8), 7);
    assertEquals(
        List.of("ELEMENT_NOT_IMPORTED half", "UNSUPPORTED_LINK half"),
        plan.report().stream().map(l -> l.code() + " " + l.externalId()).sorted().toList(),
        plan.report()::toString);
    var items = apply(empty, plan).items();
    var links = items.stream().filter(e -> e.stereotype().name().equals("Link")).toList();
    assertEquals(1, links.size());
    var a1 = items.stream().filter(e -> text(e, "name").equals("a1")).findFirst().orElseThrow();
    assertEquals(a1.id(), ref(links.getFirst(), "target"), "the first slot's object is the source");
    // 4c: a slot holds all its values, as value specifications.
    var slot =
        items.stream().filter(e -> e.stereotype().name().equals("Slot")).findFirst().orElseThrow();
    assertEquals(
        List.of(Int.of(4), Int.of(5)),
        items.stream()
            .filter(e -> slot.id().equals(e.ownerId()))
            .sorted(Comparator.comparing(Item::order))
            .map(e -> e.values().get("value"))
            .toList());
  }

  @Test
  void contentInvalidInTheTargetIsLeftOutAndReported() throws Exception {
    var xmi =
        """
        <xmi:XMI xmlns:xmi="http://www.omg.org/spec/XMI/20131001" xmlns:uml="http://www.omg.org/spec/UML/20161101">
          <uml:Model xmi:id="m" name="M">
            <packagedElement xmi:type="uml:StateMachine" xmi:id="sm1" name="One">
              <region xmi:id="r1">
                <subvertex xmi:type="uml:State" xmi:id="a" name="A"/>
                <transition xmi:id="cross" source="a" target="b"/>
              </region>
            </packagedElement>
            <packagedElement xmi:type="uml:StateMachine" xmi:id="sm2" name="Two">
              <region xmi:id="r2">
                <subvertex xmi:type="uml:State" xmi:id="b" name="B"/>
              </region>
            </packagedElement>
            <packagedElement xmi:type="uml:Class" xmi:id="c" name="C">
              <generalization xmi:id="g" general="i"/>
            </packagedElement>
            <packagedElement xmi:type="uml:Interface" xmi:id="i" name="I"/>
          </uml:Model>
        </xmi:XMI>
        """;
    var empty = UmlModels.create(OTHER, "Target").build();
    var plan = plan(empty, OTHER, xmi.getBytes(StandardCharsets.UTF_8), 5);
    // Format 1 refused the generalization's target while resolving references (INVALID_REFERENCE);
    // the profile's reference allows it and its INVALID_GENERALIZATION check (UML
    // maySpecializeType) rejects it in the target instead. Either way it is left out and reported.
    assertEquals(
        List.of("INVALID_IN_TARGET cross", "INVALID_IN_TARGET g"),
        plan.report().stream().map(l -> l.code() + " " + l.externalId()).sorted().toList(),
        plan.report()::toString);
    assertEquals(8, plan.created());
    apply(empty, plan);
  }
}
