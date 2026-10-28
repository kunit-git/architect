package dev.architect.profile.uml;

import static dev.architect.profile.uml.UmlModels.end;
import static dev.architect.profile.uml.UmlModels.member;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.OrderKey;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value.Many;
import dev.architect.testkit.Ids;
import java.util.*;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/**
 * Milestone 4c evidence for UML clauses 18–20 (UB-S5): use case subjects and associations;
 * deployments of artifacts and their instances to nodes, parts and instances of nodes, deployment
 * specifications and artifact features; information flows and items. The constraints are rules or
 * checks; the queries are {@link UmlUseCases}, {@link UmlDeployments} and {@link
 * UmlInformationFlows}.
 */
class UmlUseCasesTest {
  static final UUID MODEL = Ids.of("usecases:model");
  static final OrderKey K1 = new OrderKey("G");
  static final OrderKey K2 = new OrderKey("M");

  private static UUID id(String label) {
    return Ids.of("usecases:" + label);
  }

  /**
   * The Shop component is the subject of Order, which includes Pay and is extended by Voucher; the
   * customer is associated with Order and with Shop. The app artifact manifests Shop, is deployed
   * to the jvm execution environment with a configuration, and an instance of it to an instance of
   * server, a node that types part srv of the cluster; a Payment flows from the customer to Shop
   * over the customer–shop association and represents the Card item, which flows the same way.
   */
  static UmlModels base() {
    return UmlModels.create(MODEL, "Shop")
        .add(id("shop"), MODEL, "Component", "name", "Shop")
        .add(id("customer"), MODEL, "Actor", "name", "Customer")
        .add(id("order"), MODEL, "UseCase", "name", "Order", "subject", List.of(id("shop")))
        .add(id("pay"), MODEL, "UseCase", "name", "Pay", "subject", List.of(id("shop")))
        .add(id("voucher"), MODEL, "UseCase", "name", "Voucher")
        .add(id("ep"), id("order"), "ExtensionPoint", "name", "discount")
        .add(id("include"), id("order"), "Include", "addition", id("pay"))
        .add(
            id("extend"),
            id("voucher"),
            "Extend",
            "extendedCase",
            id("order"),
            "extensionLocation",
            id("ep"))
        .association(
            id("a-order"),
            id("customer"),
            "places",
            end(id("a-order-0")),
            end(id("a-order-1")).type(id("order")))
        .association(
            id("a-shop"),
            id("customer"),
            "uses",
            end(id("a-shop-0")),
            end(id("a-shop-1")).type(id("shop")))
        .add(id("server"), MODEL, "Node", "name", "Server")
        .add(id("jvm"), MODEL, "ExecutionEnvironment", "name", "JVM")
        .add(id("cluster"), MODEL, "Node", "name", "Cluster")
        .add(
            id("srv"),
            id("cluster"),
            "Property",
            K1,
            "name",
            "srv",
            "type",
            id("server"),
            "aggregation",
            "composite")
        .add(id("app"), MODEL, "Artifact", "name", "app.jar")
        .add(id("app-attr"), id("app"), "Property", K1, "name", "version")
        .add(id("app-op"), id("app"), "Operation", K1, "name", "start")
        .add(id("app-lib"), id("app"), "Artifact", "name", "lib.jar")
        .add(id("manifest"), id("app"), "Manifestation", "utilizedElement", id("shop"))
        .add(id("deploy"), id("app"), "Deployment", "location", id("jvm"))
        .add(
            id("config"),
            id("deploy"),
            "DeploymentSpecification",
            "name",
            "app.xml",
            "deploymentLocation",
            "/opt/app")
        .add(id("deploy-part"), id("app"), "Deployment", "location", id("srv"))
        .add(id("server-1"), MODEL, "InstanceSpecification", "classifier", List.of(id("server")))
        .add(id("app-1"), MODEL, "InstanceSpecification", "classifier", List.of(id("app")))
        .add(id("deploy-instance"), id("app-1"), "Deployment", "location", id("server-1"))
        .add(id("card"), MODEL, "InformationItem", "name", "Card")
        .add(
            id("payment"),
            MODEL,
            "InformationItem",
            "name",
            "Payment",
            "represented",
            List.of(id("card")))
        .add(
            id("flow"),
            MODEL,
            "InformationFlow",
            "conveyed",
            List.of(id("payment")),
            "informationSource",
            List.of(id("customer")),
            "informationTarget",
            List.of(id("shop")),
            "realization",
            List.of(id("a-shop")))
        .add(
            id("card-flow"),
            MODEL,
            "InformationFlow",
            "conveyed",
            List.of(id("card")),
            "informationSource",
            List.of(id("customer")),
            "informationTarget",
            List.of(id("shop")));
  }

  static List<String> added(UnaryOperator<UmlModels> edit) {
    return UmlActivitiesTest.added(UmlUseCasesTest::base, edit);
  }

  @Test
  void theBaseModelHasNoFindings() {
    assertEquals(List.of(), UmlActivitiesTest.codes(base().build()));
  }

  @Test
  void useCasesDeploymentsAndFlowsAnswerTheQueries() {
    var s = base().build();
    var uml = Uml.of(s.environment(), s);
    Function<String, Item> item = l -> s.item(id(l)).orElseThrow();
    assertEquals(Set.of(id("pay")), UmlUseCases.of(uml).allIncludedUseCases(item.apply("order")));
    assertEquals(
        List.of(item.apply("a-order"), item.apply("a-shop")),
        UmlUseCases.of(uml).associations(id("customer")));
    var deployments = UmlDeployments.of(uml);
    assertEquals(List.of(id("shop")), deployments.deployedElements(id("jvm")));
    assertEquals(List.of(item.apply("deploy-instance")), deployments.deployments(id("server-1")));
    var flows = UmlInformationFlows.of(uml);
    assertEquals(List.of(item.apply("flow")), flows.conveyingFlows(id("payment")));
    assertEquals(
        List.of(Set.of(id("customer"), id("shop")), Set.of(id("customer"), id("shop"))),
        flows.ends(item.apply("a-shop")));
    assertEquals(List.of(Set.of(id("app")), Set.of(id("jvm"))), flows.ends(item.apply("deploy")));
  }

  @Test
  void useCaseAssociationsAreBinaryAndBetweenSubjects() {
    assertEquals(
        List.of("INCLUDE_CYCLE", "INCLUDE_CYCLE"),
        added(b -> b.add(id("back"), id("pay"), "Include", "addition", id("order"))));
    assertEquals(
        List.of("USE_CASE_ASSOCIATION", "USE_CASE_ASSOCIATION"),
        added(
            b ->
                b.association(
                    id("a-uc"),
                    id("order"),
                    "with",
                    end(id("a-uc-0")),
                    end(id("a-uc-1")).type(id("pay")))));
    // A use case of other subjects may be associated.
    assertEquals(
        List.of(),
        added(
            b ->
                b.association(
                    id("a-uc"),
                    id("order"),
                    "with",
                    end(id("a-uc-0")),
                    end(id("a-uc-1")).type(id("voucher")))));
    assertEquals(
        List.of("INVALID_ACTOR_ASSOCIATION", "USE_CASE_ASSOCIATION"),
        added(
            b ->
                b.add(
                    id("a-three"),
                    id("customer"),
                    "Association",
                    "name",
                    "three",
                    "ends",
                    new Many(
                        List.of(
                            member(
                                id("t-0"),
                                "multiplicity",
                                "1",
                                "aggregation",
                                "none",
                                "navigable",
                                false),
                            member(
                                id("t-1"),
                                "type",
                                id("order"),
                                "multiplicity",
                                "1",
                                "aggregation",
                                "none",
                                "navigable",
                                false),
                            member(
                                id("t-2"),
                                "type",
                                id("shop"),
                                "multiplicity",
                                "1",
                                "aggregation",
                                "none",
                                "navigable",
                                false))))));
    // An actor is not associated with another actor or a behavior.
    assertEquals(
        List.of("INVALID_ACTOR_ASSOCIATION"),
        added(
            b ->
                b.add(id("clerk"), MODEL, "Actor", "name", "Clerk")
                    .association(
                        id("a-actors"),
                        id("customer"),
                        "helps",
                        end(id("a-actors-0")),
                        end(id("a-actors-1")).type(id("clerk")))));
    assertEquals(
        List.of("INVALID_ACTOR_ASSOCIATION"),
        added(
            b ->
                b.add(id("act"), MODEL, "Activity", "name", "Act")
                    .association(
                        id("a-act"),
                        id("customer"),
                        "runs",
                        end(id("a-act-0")),
                        end(id("a-act-1")).type(id("act")))));
    assertEquals(
        List.of("EXTENSION_POINT_OUT_OF_SCOPE"),
        added(
            b ->
                b.add(id("ep2"), id("pay"), "ExtensionPoint", "name", "card")
                    .add(
                        id("extend"),
                        id("voucher"),
                        "Extend",
                        "extendedCase",
                        id("order"),
                        "extensionLocation",
                        id("ep2"))));
  }

  @Test
  void deploymentsTargetNodesTheirPartsAndInstances() {
    // A deployment specification configures a deployment to an execution environment of
    // components.
    assertEquals(
        List.of("DEPLOYMENT_SPECIFICATION_TARGET"),
        added(b -> b.add(id("deploy"), id("app"), "Deployment", "location", id("server"))));
    assertEquals(
        List.of("DEPLOYMENT_SPECIFICATION_ELEMENTS"),
        added(
            b ->
                b.add(id("plain"), MODEL, "Class", "name", "Plain")
                    .add(
                        id("manifest-2"),
                        id("app"),
                        "Manifestation",
                        "utilizedElement",
                        id("plain"))));
    // A deployed instance is one of an artifact; a target instance is one of a node typing a
    // part.
    assertEquals(
        List.of("DEPLOYED_INSTANCE_ARTIFACT"),
        added(
            b ->
                b.add(
                    id("app-1"),
                    MODEL,
                    "InstanceSpecification",
                    "classifier",
                    List.of(id("shop")))));
    assertEquals(
        List.of("DEPLOYMENT_TARGET_INSTANCE"),
        added(
            b ->
                b.add(
                    id("server-1"),
                    MODEL,
                    "InstanceSpecification",
                    "classifier",
                    List.of(id("cluster")))));
    // A target attribute is a part of a node, and the parts of a node are nodes; server no longer
    // types a part, so neither is its instance a target.
    assertEquals(
        List.of("DEPLOYMENT_TARGET_INSTANCE", "DEPLOYMENT_TARGET_PART"),
        added(
            b ->
                b.add(
                    id("srv"),
                    id("cluster"),
                    "Property",
                    K1,
                    "name",
                    "srv",
                    "type",
                    id("server"))));
    assertEquals(
        List.of("NODE_PARTS"),
        added(
            b ->
                b.add(
                    id("srv-app"),
                    id("cluster"),
                    "Property",
                    K2,
                    "name",
                    "a",
                    "type",
                    id("shop"),
                    "aggregation",
                    "composite")));
  }

  @Test
  void informationFlowsConformToTheirRealizations() {
    assertEquals(
        List.of("INFORMATION_FLOW_REALIZATION"),
        added(
            b ->
                b.add(
                    id("flow"),
                    MODEL,
                    "InformationFlow",
                    "conveyed",
                    List.of(id("payment")),
                    "informationSource",
                    List.of(id("customer")),
                    "informationTarget",
                    List.of(id("shop")),
                    "realization",
                    List.of(id("a-order")))));
    // The reverse direction of a realization conforms too.
    assertEquals(
        List.of(),
        added(
            b ->
                b.add(
                    id("back-flow"),
                    MODEL,
                    "InformationFlow",
                    "conveyed",
                    List.of(id("shop")),
                    "informationSource",
                    List.of(id("jvm")),
                    "informationTarget",
                    List.of(id("app")),
                    "realization",
                    List.of(id("deploy")))));
    assertEquals(
        List.of("INFORMATION_ITEM_FLOWS"),
        added(
            b ->
                b.add(
                    id("card-flow"),
                    MODEL,
                    "InformationFlow",
                    "conveyed",
                    List.of(id("card")),
                    "informationSource",
                    List.of(id("server")),
                    "informationTarget",
                    List.of(id("shop")))));
    assertEquals(
        List.of("INFORMATION_ITEM_ABSTRACT"),
        added(
            b -> b.add(id("card"), MODEL, "InformationItem", "name", "Card", "isAbstract", false)));
    assertEquals(
        List.of("INFORMATION_ITEM_FEATURES"),
        added(b -> b.add(id("card-g"), id("card"), "Generalization", "general", id("payment"))));
  }

  /** Checks carried over from format 1 that the generic profile had stopped evaluating. */
  @Test
  void selfExtensionsTagDefinitionsAndUnboundCallsAreReported() {
    assertEquals(
        List.of("SELF_EXTEND"),
        added(
            b ->
                b.add(id("ep-v"), id("voucher"), "ExtensionPoint", "name", "self")
                    .add(
                        id("self"),
                        id("voucher"),
                        "Extend",
                        "extendedCase",
                        id("voucher"),
                        "extensionLocation",
                        id("ep-v"))));
    assertEquals(
        // The call operation action also lacks its target pin.
        List.of(
            "ACTION_PIN_MISSING", "UNBOUND_CALL_BEHAVIOR_ACTION", "UNBOUND_CALL_OPERATION_ACTION"),
        added(
            b ->
                b.add(id("act"), MODEL, "Activity", "name", "Act")
                    .add(id("call-b"), id("act"), "CallBehaviorAction", "name", "run")
                    .add(id("call-o"), id("act"), "CallOperationAction", "name", "ask")));
    UnaryOperator<UmlModels> profile =
        b -> {
          b.add(id("profile"), MODEL, "Profile", "name", "Ops")
              .stereotype(id("audited"), id("profile"), "Audited", "Class")
              .stereotype(id("cached"), id("profile"), "Cached", "Class");
          return b.add(id("ttl"), id("cached"), "Property", K1, "name", "ttl")
              .add(id("apply"), MODEL, "ProfileApplication", "appliedProfile", id("profile"));
        };
    assertEquals(
        List.of("TAG_DEFINITION_OUT_OF_SCOPE"),
        UmlActivitiesTest.added(
            () -> profile.apply(base()),
            b ->
                b.add(
                    id("on-shop"),
                    id("shop"),
                    "StereotypeApplication",
                    "stereotype",
                    id("audited"),
                    "values",
                    UmlModels.taggedValues(id("on-shop"), Map.of(id("ttl"), "60")))));
    assertEquals(
        List.of("TAG_DEFINITION_TYPE"),
        UmlActivitiesTest.added(
            () -> profile.apply(base()),
            b ->
                b.add(id("ttl"), id("cached"), "Property", K1, "name", "ttl", "type", id("shop"))));
  }
}
