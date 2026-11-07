package dev.architect.interchange.uml;

import static dev.architect.interchange.uml.XmiCoverageTest.id;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.OrderKey;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.profile.uml.UmlGallery;
import dev.architect.profile.uml.UmlModels;
import dev.architect.profile.uml.UmlSamples;
import dev.architect.profiles.model.Snapshot;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * XMI 2.5.1 of the complete UML 2.5.1 metamodel (milestone 4e). Every property XMI writes for a
 * concrete UML metaclass ({@link XmiSchema#writable}: neither derived nor a composition's container
 * end) is either written by the export of a corpus (the coverage model of {@link XmiCoverageTest}
 * with what it lacks, the gallery and the shop) and read back by the round trip, or listed in
 * {@link #DERIVED} with the property XMI writes in its place. The corpus is valid against the
 * official metamodels.
 */
class XmiMetamodelTest {
  private static final OrderKey A = new OrderKey("a"), B = new OrderKey("b"), C = new OrderKey("c");

  /**
   * Properties Architect derives from the other end of the same link, which XMI writes instead.
   * Each value names that end.
   */
  static final Map<String, String> DERIVED =
      Map.ofEntries(
          Map.entry("Activity::structuredNode", "Activity::node (its structured nodes)"),
          Map.entry("Activity::partition", "Activity::group (its partitions)"),
          Map.entry("ActivityNode::incoming", "ActivityEdge::target"),
          Map.entry("ActivityNode::outgoing", "ActivityEdge::source"),
          Map.entry("ActivityPartition::edge", "ActivityEdge::inPartition"),
          Map.entry("ActivityPartition::node", "ActivityNode::inPartition"),
          Map.entry("BehavioralFeature::method", "Behavior::specification"),
          Map.entry("Classifier::powertypeExtent", "GeneralizationSet::powertype"),
          Map.entry(
              "Classifier::templateParameter", "ClassifierTemplateParameter::parameteredElement"),
          Map.entry("Classifier::useCase", "UseCase::subject"),
          Map.entry("Clause::successorClause", "Clause::predecessorClause"),
          Map.entry(
              "ConnectableElement::templateParameter",
              "ConnectableElementTemplateParameter::parameteredElement"),
          Map.entry(
              "ExecutionOccurrenceSpecification::execution",
              "ExecutionSpecification::start and finish"),
          Map.entry("Generalization::generalizationSet", "GeneralizationSet::generalization"),
          Map.entry("InterruptibleActivityRegion::interruptingEdge", "ActivityEdge::interrupts"),
          Map.entry("InterruptibleActivityRegion::node", "ActivityNode::inInterruptibleRegion"),
          Map.entry("Lifeline::coveredBy", "InteractionFragment::covered"),
          Map.entry("OccurrenceSpecification::toAfter", "GeneralOrdering::before"),
          Map.entry("OccurrenceSpecification::toBefore", "GeneralOrdering::after"),
          Map.entry(
              "Operation::templateParameter", "OperationTemplateParameter::parameteredElement"),
          Map.entry("Parameter::parameterSet", "ParameterSet::parameter"),
          Map.entry(
              "ParameterableElement::templateParameter", "TemplateParameter::parameteredElement"),
          Map.entry("Profile::metamodelReference", "Profile::metaclassReference"),
          Map.entry("StateMachine::submachineState", "State::submachine"),
          Map.entry("TemplateSignature::parameter", "TemplateSignature::ownedParameter"));

  /** The coverage model with every UML property it does not exercise yet. */
  static Snapshot corpus() {
    var base = XmiCoverageTest.model();
    var b = UmlModels.edit(base);
    var with =
        new Object() {
          void set(String id, String key, Object value) {
            var item = base.item(id(id)).orElseThrow();
            b.put(item.with(key, value(key, value)));
          }
        };
    // Actions: the pins of every role and the flags left at their defaults elsewhere.
    pin(b, "b-self", "result", "OutputPin", A);
    b.part(id("m-lpost"), id("b-self"), "localPostcondition", "Constraint", "name", "done");
    b.add(id("m-lpost-x"), id("m-lpost"), "LiteralBoolean", A, "value", true);
    pin(b, "b-add", "insertAt", "InputPin", C);
    pin(b, "b-add", "result", "OutputPin", new OrderKey("d"));
    pin(b, "b-clearassoc", "object", "InputPin", A);
    pin(b, "b-clearf", "result", "OutputPin", C);
    pin(b, "b-linkobj", "result", "OutputPin", new OrderKey("z"));
    pin(b, "b-create", "result", "OutputPin", A);
    pin(b, "b-destroy", "target", "InputPin", A);
    pin(b, "b-raise", "exception", "InputPin", A);
    pin(b, "b-extent", "result", "OutputPin", A);
    pin(b, "b-is", "object", "InputPin", A);
    pin(b, "b-is", "result", "OutputPin", B);
    pin(b, "b-readend", "object", "InputPin", A);
    pin(b, "b-readend", "result", "OutputPin", B);
    pin(b, "b-readq", "object", "InputPin", A);
    pin(b, "b-readq", "result", "OutputPin", B);
    pin(b, "b-readv", "result", "OutputPin", A);
    pin(b, "b-reclass", "object", "InputPin", A);
    pin(b, "b-reduce", "collection", "InputPin", A);
    pin(b, "b-reduce", "result", "OutputPin", B);
    pin(b, "b-remove", "removeAt", "InputPin", C);
    pin(b, "b-removev", "removeAt", "InputPin", C);
    with.set("b-removev", "isRemoveDuplicates", true);
    pin(b, "b-addv", "value", "InputPin", A);
    with.set("b-addv", "isReplaceAll", true);
    pin(b, "b-reply", "replyValue", "InputPin", A);
    pin(b, "b-send", "target", "InputPin", A);
    with.set("b-send", "onPort", id("port"));
    pin(b, "b-startc", "object", "InputPin", A);
    pin(b, "b-starto", "object", "InputPin", A);
    pin(b, "b-same", "result", "OutputPin", C);
    pin(b, "b-unmarshall", "object", "InputPin", A);
    pin(b, "b-unmarshall", "result", "OutputPin", B);
    pin(b, "b-value", "result", "OutputPin", B);
    // Link end data positions.
    pin(b, "b-link", "inputValue", "InputPin", new OrderKey("y"));
    var link = base.item(id("b-link")).orElseThrow();
    var data = new ArrayList<>(((Many) link.values().get("endData")).values());
    var first = (Struct) data.getFirst();
    var fields = new TreeMap<>(first.fields());
    fields.put("insertAt", new Ref(id("m-b-link-inputValue")));
    data.set(0, new Struct(first.memberId(), fields));
    b.put(link.with("endData", new Many(data)));
    pin(b, "b-unlink", "inputValue", "InputPin", new OrderKey("y"));
    var unlink = base.item(id("b-unlink")).orElseThrow();
    var ends = new ArrayList<>(((Many) unlink.values().get("endData")).values());
    var end = (Struct) ends.getFirst();
    var endFields = new TreeMap<>(end.fields());
    endFields.put("destroyAt", new Ref(id("m-b-unlink-inputValue")));
    ends.set(0, new Struct(end.memberId(), endFields));
    b.put(unlink.with("endData", new Many(ends)));

    // Behaviors and behavioral features.
    b.part(
        id("m-pset"),
        id("area-fn"),
        "ownedParameterSets",
        "ParameterSet",
        "name",
        "plain",
        "parameter",
        List.of(id("area-in")));
    b.part(id("m-bpost"), id("area-fn"), "postconditions", "Constraint", "name", "positive");
    b.add(id("m-bpost-x"), id("m-bpost"), "LiteralBoolean", A, "value", true);
    b.add(
        id("m-beh2"),
        id("painter"),
        "OpaqueBehavior",
        "name",
        "paint2",
        "redefinedBehavior",
        List.of(id("paint-impl")));
    b.add(
        id("m-op"),
        id("painter"),
        "Operation",
        new OrderKey("z"),
        "name",
        "repaint",
        "concurrency",
        new Literal("guarded"),
        "isAbstract",
        true,
        "isQuery",
        true,
        "raisedException",
        List.of(id("redraw")),
        "redefinedOperation",
        List.of(id("paint")));
    with.set("scale", "isException", true);
    b.part(id("m-scale-default"), id("scale"), "defaultValue", "LiteralInteger", A, "value", 1);
    with.set("abs-map", "behavior", id("paint-impl"));
    with.set("on-redraw", "raisedException", List.of(id("redraw")));
    // A package template whose parameter names an element it does not own.
    b.add(id("m-tpkg"), id("pkg"), "Package", "name", "Generic");
    b.add(id("m-tpkg-sig"), id("m-tpkg"), "TemplateSignature");
    b.add(
        id("m-tpkg-t"), id("m-tpkg-sig"), "TemplateParameter", A, "parameteredElement", id("int"));

    // Classifiers.
    b.add(id("m-active"), id("pkg"), "Class", "name", "Animator", "isActive", true);
    b.part(id("m-active-b"), id("m-active"), "ownedBehaviors", "OpaqueBehavior", "name", "run");
    b.part(
        id("m-active-u"),
        id("m-active"),
        "collaborationUses",
        "CollaborationUse",
        "name",
        "pattern",
        "type",
        id("observer"));
    b.put(
        UmlModels.item(
            id("m-active"),
            id("pkg"),
            "Class",
            "name",
            "Animator",
            "isActive",
            true,
            "classifierBehavior",
            id("m-active-b"),
            "representation",
            id("m-active-u")));
    b.add(
        id("m-collab"),
        id("pkg"),
        "Collaboration",
        "name",
        "Pair",
        "collaborationRole",
        List.of(id("subject")));
    b.add(id("m-collab-sig"), id("m-collab"), "RedefinableTemplateSignature", "name", "pair");
    b.add(
        id("m-collab-t"),
        id("m-collab-sig"),
        "ConnectableElementTemplateParameter",
        A,
        "parameteredElement",
        id("watcher"));
    b.add(
        id("m-if"),
        id("pkg"),
        "Interface",
        "name",
        "Canvas",
        "redefinedInterface",
        List.of(id("drawable")));
    b.part(id("m-if-c"), id("m-if"), "nestedClassifiers", "Class", "name", "Pixel");
    b.part(
        id("m-if-r"),
        id("m-if"),
        "ownedReceptions",
        "Reception",
        new OrderKey("z"),
        "name",
        "redraw",
        "signal",
        id("redraw"));
    b.add(id("m-list2"), id("pkg"), "Class", "name", "SortedList");
    b.add(
        id("m-list2-sig"),
        id("m-list2"),
        "RedefinableTemplateSignature",
        "name",
        "sig2",
        "extendedSignature",
        List.of(id("list-sig")));
    b.part(id("m-actual"), id("bind-t"), "ownedActual", "LiteralInteger", A, "value", 3);
    b.add(
        id("m-py"),
        id("point"),
        "Property",
        new OrderKey("x"),
        "name",
        "py",
        "redefinedProperty",
        List.of(id("px")),
        "subsettedProperty",
        List.of(id("px")),
        "isDerivedUnion",
        true);
    with.set("engine-ctl", "redefinedPort", List.of(id("port")));

    // Structure, interactions, states and the rest.
    b.add(
        id("m-wire2"),
        id("comp"),
        "Connector",
        "name",
        "wire2",
        "type",
        id("trio"),
        "contract",
        List.of(id("act")),
        "redefinedConnector",
        List.of(id("wire")),
        "ends",
        base.item(id("wire")).orElseThrow().values().get("ends") instanceof Many m
            ? new Many(
                m.values().stream()
                    .map(
                        v ->
                            (Value)
                                new Struct(
                                    UUID.nameUUIDFromBytes(
                                        (((Struct) v).memberId() + "/2").getBytes()),
                                    ((Struct) v).fields()))
                    .toList())
            : null);
    b.add(
        id("m-flow"),
        id("pkg"),
        "InformationFlow",
        "name",
        "carries",
        "conveyed",
        List.of(id("u-item")),
        "informationSource",
        List.of(id("actor")),
        "informationTarget",
        List.of(id("uc")),
        "realizingActivityEdge",
        List.of(id("f1")),
        "realizingConnector",
        List.of(id("wire")),
        "realizingMessage",
        List.of(id("q-m1")));
    with.set("q-m1", "connector", id("wire"));
    b.part(
        id("m-busy-in"),
        id("busy"),
        "connectionPoints",
        "Pseudostate",
        "name",
        "resume",
        "kind",
        "entryPoint");
    b.part(id("m-sub"), id("circle-name"), "subExpressions", "StringExpression", "symbol", "-");
    b.add(id("m-sub-1"), id("m-sub"), "LiteralString", A, "value", "x");
    with.set("now", "firstEvent", false);
    // A role is stored only when it is not the owner's default for the item, as edits store it.
    var built = b.build();
    var env = built.environment();
    var normal = UmlModels.edit(built);
    for (var item : built.items()) {
      if (item.ownerRole() == null) continue;
      var owner = built.item(item.ownerId()).orElseThrow();
      if (env.ownerRoles(owner.stereotype(), item.stereotype()).size() <= 1
          || item.ownerRole().equals(env.defaultRole(owner.stereotype(), item.stereotype())))
        normal.put(item.withOwner(item.ownerId(), null));
    }
    return normal.build();
  }

  private static Value value(String key, Object v) {
    return switch (v) {
      case Value value -> value;
      case String s -> new Text(s);
      case Boolean x -> new Bool(x);
      case UUID u -> new Ref(u);
      case List<?> list -> new Many(list.stream().map(e -> value(key, e)).toList());
      default -> throw new IllegalArgumentException(key + ": " + v);
    };
  }

  /** A pin in {@code role}, which is stored only when the action offers several for the pin. */
  private static void pin(UmlModels b, String action, String role, String kind, OrderKey order) {
    var env = UmlSamples.environment();
    var owner = XmiCoverageTest.model().item(id(action)).orElseThrow().stereotype();
    var pin = id("m-" + action + "-" + role);
    if (env.ownerRoles(owner, dev.architect.profile.uml.Uml.id(kind)).size() > 1)
      b.part(pin, id(action), role, kind, order, "name", role);
    else b.add(pin, id(action), kind, order, "name", role);
  }

  @Test
  void theCorpusIsValidXmiOfTheMetamodels() throws Exception {
    XmiSchemaTest.assertValid("corpus", UmlXmi.INSTANCE.export(corpus()).text());
  }

  @Test
  void theCorpusSurvivesAnImportIntoAnotherModel() throws Exception {
    XmiCoverageTest.assertRoundTrip(corpus());
  }

  @Test
  void everyWritablePropertyOfEveryUmlMetaclassIsWrittenOrDerived() throws Exception {
    var schema = XmiSchemaTest.schema();
    var written = new TreeSet<String>();
    // A model's viewpoint is written; an import goes into an existing model and leaves its own.
    var corpus = corpus();
    var viewpoint =
        UmlModels.edit(corpus)
            .put(
                corpus.item(corpus.modelId()).orElseThrow().with("viewpoint", new Text("Analysis")))
            .build();
    for (var m : List.of(viewpoint, UmlGallery.build(), UmlSamples.shop()))
      written.addAll(schema.validate(UmlXmi.INSTANCE.export(m).text()).features());
    var missing = new TreeSet<>(schema.writable());
    missing.removeAll(written);
    missing.removeAll(DERIVED.keySet());
    assertEquals(Set.of(), missing, "write and read these, or list them in DERIVED");
    var stale = new TreeSet<>(DERIVED.keySet());
    stale.retainAll(written);
    assertEquals(Set.of(), stale, "written after all: remove them from DERIVED");
  }
}
