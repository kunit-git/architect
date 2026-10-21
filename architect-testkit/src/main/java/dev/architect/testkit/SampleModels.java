package dev.architect.testkit;

import static dev.architect.testkit.Ids.of;

import dev.architect.model.*;
import dev.architect.model.json.JsonValue.*;
import java.util.*;

/**
 * The "Orders" fixture: nested packages, ordered members, every relationship kind, an element shown
 * on two diagrams, documentation with escapes, extensions and non-ASCII names.
 */
public final class SampleModels {
  public static final UUID MODEL = of("model");
  public static final UUID SALES = of("package:Sales");
  public static final UUID ORDERING = of("package:Sales/Ordering");
  public static final UUID PAYMENTS = of("package:Zahlungen");
  public static final UUID TYPES = of("package:Types");
  public static final UUID STRING = of("type:String");
  public static final UUID INTEGER = of("type:Integer");
  public static final UUID DECIMAL = of("type:Decimal");
  public static final UUID ORDER = of("class:Order");
  public static final UUID LINE_ITEM = of("class:LineItem");
  public static final UUID PRIORITY_ORDER = of("class:PriorityOrder");
  public static final UUID CUSTOMER = of("class:Customer");
  public static final UUID PRICED = of("interface:Priced");
  public static final UUID ORDER_NUMBER = of("attribute:Order.number");
  public static final UUID ORDER_TOTAL = of("attribute:Order.total");
  public static final UUID ADD_LINE = of("operation:Order.addLine");
  public static final UUID ORDER_SERVICE = of("component:OrderService");
  public static final UUID OVERVIEW = of("diagram:Order overview");
  public static final UUID CUSTOMER_VIEW = of("diagram:Customer view");
  public static final UUID SERVICES = of("diagram:Services");
  public static final UUID ORDER_NODE = of("node:overview/Order");

  private SampleModels() {}

  public static ModelSnapshot orders() {
    var b = ModelSnapshot.builder(ModelManifest.current(MODEL));
    var none = Extensions.NONE;
    var pub = Visibility.PUBLIC;
    b.put(
        new UmlModel(
            MODEL,
            "Orders",
            "Sample model for Architect format version 1.\nIt is used by golden-file tests.",
            none));
    b.put(new UmlPackage(SALES, MODEL, "Sales", pub, "", none));
    b.put(new UmlPackage(ORDERING, SALES, "Ordering", pub, "Order capture.", none));
    b.put(new UmlPackage(PAYMENTS, MODEL, "Zahlungen 💳", pub, "Payments — 支払い", none));
    b.put(new UmlPackage(TYPES, MODEL, "Types", pub, "", none));
    b.put(new UmlPrimitiveType(STRING, TYPES, "String", pub, "", none));
    b.put(new UmlPrimitiveType(INTEGER, TYPES, "Integer", pub, "", none));
    b.put(new UmlPrimitiveType(DECIMAL, TYPES, "Decimal", pub, "", none));

    b.put(
        new UmlClass(
            ORDER,
            ORDERING,
            "Order",
            pub,
            false,
            "A customer's \"order\".\n\tLines are owned by the order.\nPath: C:\\orders",
            Extensions.of(
                Map.of(
                    "com.example:review",
                    new JsonObject(
                        orderedMap(
                            "status", new JsonString("approved"),
                            "ticket", new JsonNumber("42"),
                            "reviewers",
                                new JsonArray(
                                    List.of(new JsonString("Zoë"), new JsonString("Ana")))))))));
    var first = OrderKey.between(null, null);
    var second = OrderKey.between(first, null);
    var third = OrderKey.between(second, null);
    b.put(
        new UmlAttribute(
            ORDER_NUMBER,
            ORDER,
            first,
            "number",
            Visibility.PRIVATE,
            STRING,
            Multiplicity.ONE,
            false,
            null,
            "",
            none));
    b.put(
        new UmlAttribute(
            of("attribute:Order.status"),
            ORDER,
            OrderKey.between(first, second),
            "status",
            Visibility.PRIVATE,
            STRING,
            Multiplicity.ONE,
            false,
            "\"NEW\"",
            "",
            none));
    b.put(
        new UmlAttribute(
            ORDER_TOTAL,
            ORDER,
            second,
            "total",
            Visibility.PRIVATE,
            DECIMAL,
            Multiplicity.ONE,
            false,
            "",
            "Empty string default, distinct from no default.",
            none));
    b.put(
        new UmlAttribute(
            of("attribute:Order.count"),
            ORDER,
            third,
            "instances",
            Visibility.PROTECTED,
            INTEGER,
            Multiplicity.OPTIONAL,
            true,
            "0",
            "",
            none));
    b.put(
        new UmlOperation(
            ADD_LINE, ORDER, first, "addLine", pub, LINE_ITEM, false, false, "", none));
    b.put(
        new UmlParameter(
            of("parameter:addLine.product"),
            ADD_LINE,
            first,
            "product",
            ParameterDirection.IN,
            STRING,
            Multiplicity.ONE,
            "",
            none));
    b.put(
        new UmlParameter(
            of("parameter:addLine.quantity"),
            ADD_LINE,
            second,
            "quantity",
            ParameterDirection.IN,
            INTEGER,
            new Multiplicity(1, Multiplicity.UNBOUNDED),
            "",
            none));
    b.put(
        new UmlOperation(
            of("operation:Order.cancel"),
            ORDER,
            second,
            "cancel",
            pub,
            null,
            false,
            false,
            "",
            none));

    b.put(new UmlClass(LINE_ITEM, ORDERING, "LineItem", pub, false, "", none));
    b.put(
        new UmlAttribute(
            of("attribute:LineItem.quantity"),
            LINE_ITEM,
            first,
            "quantity",
            Visibility.PRIVATE,
            INTEGER,
            Multiplicity.ONE,
            false,
            "1",
            "",
            none));
    b.put(new UmlClass(PRIORITY_ORDER, ORDERING, "PriorityOrder", pub, false, "", none));
    b.put(new UmlClass(CUSTOMER, SALES, "顧客", pub, true, "Customer (顧客).", none));
    b.put(new UmlInterface(PRICED, SALES, "Priced", pub, "", none));
    b.put(
        new UmlOperation(
            of("operation:Priced.total"),
            PRICED,
            first,
            "total",
            pub,
            DECIMAL,
            true,
            false,
            "",
            none));

    var generalization = of("generalization:PriorityOrder->Order");
    var realization = of("realization:Order->Priced");
    var association = of("association:Order-LineItem");
    var dependency = of("dependency:Order->Customer");
    b.put(new Generalization(generalization, PRIORITY_ORDER, ORDER, "", none));
    b.put(new InterfaceRealization(realization, ORDER, PRICED, "", none));
    b.put(
        new Association(
            association,
            ORDERING,
            "lines",
            List.of(
                new AssociationEnd(
                    of("end:Order-LineItem/order"),
                    ORDER,
                    "order",
                    Multiplicity.ONE,
                    Aggregation.COMPOSITE,
                    false),
                new AssociationEnd(
                    of("end:Order-LineItem/lines"),
                    LINE_ITEM,
                    "lines",
                    Multiplicity.MANY,
                    Aggregation.NONE,
                    true)),
            "",
            none));
    b.put(new Dependency(dependency, SALES, "", ORDER, CUSTOMER, "", none));

    b.put(new UmlComponent(ORDER_SERVICE, PAYMENTS, "OrderService", pub, false, "", none));
    var port = of("port:OrderService.api");
    b.put(new UmlPort(port, ORDER_SERVICE, "api", pub, PRICED, Multiplicity.ONE, "", none));

    b.put(new Diagram(OVERVIEW, ORDERING, DiagramKind.CLASS_DIAGRAM, "Order overview", "", none));
    b.put(
        new Diagram(
            CUSTOMER_VIEW, MODEL, DiagramKind.CLASS_DIAGRAM, "Customer view", "顧客の視点", none));
    b.put(new Diagram(SERVICES, PAYMENTS, DiagramKind.COMPONENT_DIAGRAM, "Services", "", none));

    var overviewOrder = node(ORDER_NODE, OVERVIEW, ORDER, 40, 40, 200, 140.5, Style.DEFAULT);
    var overviewLine =
        node(of("node:overview/LineItem"), OVERVIEW, LINE_ITEM, 360, 40, 160, 80, Style.DEFAULT);
    var overviewPriority =
        node(
            of("node:overview/PriorityOrder"),
            OVERVIEW,
            PRIORITY_ORDER,
            40,
            260.25,
            200,
            60,
            new Style("#fff4cc", "#806000", null));
    var overviewPriced =
        node(of("node:overview/Priced"), OVERVIEW, PRICED, -120.5, 40, 120, 60, Style.DEFAULT);
    var customerOrder =
        node(of("node:customer/Order"), CUSTOMER_VIEW, ORDER, 0, 0, 180, 100, Style.DEFAULT);
    var customer =
        node(of("node:customer/Customer"), CUSTOMER_VIEW, CUSTOMER, 300, 0, 160, 80, Style.DEFAULT);
    var service =
        node(
            of("node:services/OrderService"),
            SERVICES,
            ORDER_SERVICE,
            20,
            20,
            240,
            160,
            Style.DEFAULT);
    var portNode = node(of("node:services/api"), SERVICES, port, 250, 90, 20, 20, Style.DEFAULT);
    for (var n :
        List.of(
            overviewOrder,
            overviewLine,
            overviewPriority,
            overviewPriced,
            customerOrder,
            customer,
            service,
            portNode)) b.put(n);
    b.put(
        new DiagramEdge(
            of("edge:overview/lines"),
            OVERVIEW,
            association,
            overviewOrder.id(),
            overviewLine.id(),
            List.of(),
            Style.DEFAULT,
            none));
    b.put(
        new DiagramEdge(
            of("edge:overview/generalization"),
            OVERVIEW,
            generalization,
            overviewPriority.id(),
            overviewOrder.id(),
            List.of(Point.of(140, 220), Point.of(140.5, 200)),
            Style.DEFAULT,
            none));
    b.put(
        new DiagramEdge(
            of("edge:overview/realization"),
            OVERVIEW,
            realization,
            overviewOrder.id(),
            overviewPriced.id(),
            List.of(),
            new Style(null, "#336699", null),
            none));
    b.put(
        new DiagramEdge(
            of("edge:customer/dependency"),
            CUSTOMER_VIEW,
            dependency,
            customerOrder.id(),
            customer.id(),
            List.of(),
            Style.DEFAULT,
            none));
    return b.build();
  }

  public static DiagramNode node(
      UUID id, UUID diagram, UUID element, double x, double y, double w, double h, Style style) {
    return new DiagramNode(
        id,
        diagram,
        element,
        Geometry.round(x),
        Geometry.round(y),
        Geometry.round(w),
        Geometry.round(h),
        style,
        Extensions.NONE);
  }

  private static Map<String, dev.architect.model.json.JsonValue> orderedMap(Object... pairs) {
    var map = new LinkedHashMap<String, dev.architect.model.json.JsonValue>();
    for (int i = 0; i < pairs.length; i += 2)
      map.put((String) pairs[i], (dev.architect.model.json.JsonValue) pairs[i + 1]);
    return map;
  }
}
