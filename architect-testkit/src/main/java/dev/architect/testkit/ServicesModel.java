package dev.architect.testkit;

import dev.architect.model.Bounds;
import dev.architect.model.Point;
import dev.architect.model.generic.Diagram;
import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.EdgeView;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.NodeView;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.*;
import dev.architect.profiles.model.*;
import java.util.*;

/**
 * A small format-2 model of the services sample profile with stable IDs: two teams, three services
 * (one with structured endpoints), a topic, a dependency, an event bus and a service map showing
 * them with nested nodes, a line and a hub. It exercises every value type the codec writes, so it
 * backs the golden files, storage, Git and the sample model.
 */
public final class ServicesModel {
  public static final UUID MODEL = Ids.of("services:model");
  public static final UUID PAYMENTS = Ids.of("services:payments");
  public static final UUID PLATFORM = Ids.of("services:platform");
  public static final UUID BILLING = Ids.of("services:billing");
  public static final UUID LEDGER = Ids.of("services:ledger");
  public static final UUID GATEWAY = Ids.of("services:gateway");
  public static final UUID INVOICES = Ids.of("services:invoices");
  public static final UUID BILLING_TO_LEDGER = Ids.of("services:billing-ledger");
  public static final UUID EVENTS = Ids.of("services:events");
  public static final UUID HTTP_ENDPOINT = Ids.of("services:billing-http");
  public static final UUID GRPC_ENDPOINT = Ids.of("services:billing-grpc");
  public static final UUID EVENTS_BILLING = Ids.of("services:events-billing");
  public static final UUID EVENTS_LEDGER = Ids.of("services:events-ledger");
  public static final UUID MAP = Ids.of("services:map");
  public static final UUID PAYMENTS_NODE = Ids.of("services:payments-node");
  public static final UUID BILLING_NODE = Ids.of("services:billing-node");
  public static final UUID LEDGER_NODE = Ids.of("services:ledger-node");
  public static final UUID GATEWAY_NODE = Ids.of("services:gateway-node");
  public static final UUID DEPENDENCY_EDGE = Ids.of("services:dependency-edge");
  public static final UUID EVENTS_HUB = Ids.of("services:events-hub");

  private ServicesModel() {}

  public static StereotypeId stereotype(String name) {
    return new StereotypeId(TestProfiles.SERVICES, name);
  }

  public static Snapshot build() {
    return build(TestProfiles.services());
  }

  public static Snapshot build(ProfileEnvironment env) {
    var root = Snapshot.create(MODEL, "Shop landscape", env);
    var b = root.edit();
    b.put(
        item(
            PAYMENTS,
            MODEL,
            "Team",
            Map.of("name", text("Payments"), "email", text("pay@example.com"))));
    b.put(item(PLATFORM, MODEL, "Team", Map.of("name", text("Platform"))));
    b.put(
        item(
            BILLING,
            PAYMENTS,
            "Service",
            Map.of(
                "name", text("Billing"),
                "tier", new Literal("core"),
                "onCall", new Ref(PAYMENTS),
                "consumes", new Many(List.of(new Ref(INVOICES))),
                "endpoints",
                    new Many(
                        List.of(
                            endpoint(
                                HTTP_ENDPOINT,
                                "http",
                                8080,
                                Map.of(
                                    "path",
                                    text("/bills"),
                                    "timeout",
                                    new Decimal(new java.math.BigDecimal("2.50")))),
                            endpoint(GRPC_ENDPOINT, "grpc", 9090, Map.of()))),
                "notes", text("Owns invoices.\nPages the payments team."))));
    b.put(
        item(
            LEDGER,
            PAYMENTS,
            "Service",
            Map.of("name", text("Ledger"), "tier", new Literal("data"))));
    b.put(
        item(
            GATEWAY,
            PLATFORM,
            "ExternalService",
            Map.of(
                "name",
                text("Card gateway"),
                "vendor",
                text("Acme"),
                "tier",
                new Literal("edge"))));
    b.put(
        item(
            INVOICES,
            MODEL,
            "Topic",
            Map.of("name", text("Invoices"), "retentionDays", Int.of(30))));
    b.put(
        item(
            BILLING_TO_LEDGER,
            BILLING,
            "DependsOn",
            Map.of(
                "supplier",
                new Ref(LEDGER),
                "protocol",
                new Literal("grpc"),
                "critical",
                new Bool(true))));
    b.put(
        item(
            EVENTS,
            MODEL,
            "Bus",
            Map.of(
                "name",
                text("Billing events"),
                "members",
                new Many(
                    List.of(
                        member(EVENTS_BILLING, BILLING, "publisher"),
                        member(EVENTS_LEDGER, LEDGER, "subscriber"))))));
    b.put(
        new Diagram(
            MAP,
            MODEL,
            new DiagramTypeId(TestProfiles.SERVICES, "ServiceMap"),
            "Service map",
            null));
    b.put(
        node(
            PAYMENTS_NODE,
            PAYMENTS,
            presentation("Team.frame"),
            null,
            Bounds.of(20, 20, 420, 220)));
    b.put(
        node(
            BILLING_NODE,
            BILLING,
            presentation("Service.box"),
            PAYMENTS_NODE,
            Bounds.of(20, 40, 160, 90)));
    b.put(
        node(
            LEDGER_NODE,
            LEDGER,
            presentation("Service.box"),
            PAYMENTS_NODE,
            Bounds.of(240, 40, 160, 90)));
    b.put(
        node(
            GATEWAY_NODE,
            GATEWAY,
            presentation("ExternalService.box"),
            null,
            Bounds.of(500, 60, 160, 90)));
    b.put(
        new EdgeView(
            DEPENDENCY_EDGE,
            MAP,
            BILLING_TO_LEDGER,
            presentation("DependsOn.line"),
            List.of(
                new EdgeView.End(BILLING_NODE, "client", null),
                new EdgeView.End(LEDGER_NODE, "supplier", null)),
            List.of(Point.of(220, 85.5)),
            null,
            null,
            null));
    b.put(
        new EdgeView(
            EVENTS_HUB,
            MAP,
            EVENTS,
            presentation("Bus.hub"),
            List.of(
                new EdgeView.End(BILLING_NODE, "member", EVENTS_BILLING),
                new EdgeView.End(LEDGER_NODE, "member", EVENTS_LEDGER)),
            List.of(),
            Point.of(230, 260),
            new dev.architect.model.Style(null, "#8a3ffc", null),
            null));
    return b.build();
  }

  public static String presentation(String local) {
    return TestProfiles.SERVICES + ":" + local;
  }

  private static Text text(String value) {
    return new Text(value);
  }

  private static Item item(UUID id, UUID owner, String stereotype, Map<String, Value> values) {
    return new Item(id, owner, stereotype(stereotype), values);
  }

  private static Struct endpoint(UUID id, String protocol, int port, Map<String, Value> more) {
    var fields = new TreeMap<String, Value>(more);
    fields.put("protocol", new Literal(protocol));
    fields.put("port", Int.of(port));
    return new Struct(id, fields);
  }

  private static Struct member(UUID id, UUID service, String role) {
    return new Struct(
        id, new TreeMap<>(Map.of("service", new Ref(service), "role", new Literal(role))));
  }

  private static NodeView node(
      UUID id, UUID item, String presentation, UUID parent, Bounds bounds) {
    return new NodeView(id, MAP, item, presentation, parent, bounds, null, null);
  }
}
