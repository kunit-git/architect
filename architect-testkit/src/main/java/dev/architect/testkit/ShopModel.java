package dev.architect.testkit;

import static dev.architect.testkit.Ids.of;
import static dev.architect.testkit.SampleModels.node;

import dev.architect.model.*;
import java.util.*;

/**
 * The sample component model shipped as the sample project ({@code samples/shop}): interfaces
 * provided and required by components, a system component whose parts are wired by assembly and
 * delegation connectors through ports, a class diagram of the domain types and two component
 * diagrams. It is written byte for byte by a golden-file test, so the committed sample always
 * matches the current format.
 */
public final class ShopModel {
  public static final UUID MODEL = of("shop:model");
  public static final UUID INTERFACES = of("shop:package:Interfaces");
  public static final UUID COMPONENTS = of("shop:package:Components");
  public static final UUID DOMAIN = of("shop:package:Domain");
  public static final UUID DECIMAL = of("shop:type:Decimal");
  public static final UUID TEXT = of("shop:type:Text");
  public static final UUID BOOLEAN = of("shop:type:Boolean");
  public static final UUID ORDER = of("shop:class:Order");
  public static final UUID I_ORDERS = of("shop:interface:IOrders");
  public static final UUID I_PAYMENTS = of("shop:interface:IPayments");
  public static final UUID I_INVENTORY = of("shop:interface:IInventory");
  public static final UUID SHOP = of("shop:component:Shop");
  public static final UUID ORDER_SERVICE = of("shop:component:OrderService");
  public static final UUID PAYMENT_GATEWAY = of("shop:component:PaymentGateway");
  public static final UUID INVENTORY = of("shop:component:Inventory");
  public static final UUID API_PORT = of("shop:port:Shop.api");
  public static final UUID ORDERS_PORT = of("shop:port:OrderService.orders");
  public static final UUID DELEGATION = of("shop:connector:api-orders");
  public static final UUID PAYMENT_ASSEMBLY = of("shop:connector:payments");
  public static final UUID STOCK_ASSEMBLY = of("shop:connector:stock");
  public static final UUID COMPONENTS_DIAGRAM = of("shop:diagram:components");
  public static final UUID STRUCTURE_DIAGRAM = of("shop:diagram:structure");
  public static final UUID DOMAIN_DIAGRAM = of("shop:diagram:domain");

  private ShopModel() {}

  public static ModelSnapshot snapshot() {
    var b = ModelSnapshot.builder(ModelManifest.current(MODEL));
    var none = Extensions.NONE;
    var pub = Visibility.PUBLIC;
    b.put(
        new UmlModel(
            MODEL,
            "Shop",
            "Sample project for Architect: an online shop's components, the interfaces they\n"
                + "provide and require, and how the Shop system wires its parts together.",
            none));
    b.put(new UmlPackage(INTERFACES, MODEL, "Interfaces", pub, "", none));
    b.put(new UmlPackage(COMPONENTS, MODEL, "Components", pub, "", none));
    b.put(new UmlPackage(DOMAIN, MODEL, "Domain", pub, "Business types.", none));
    b.put(new UmlPrimitiveType(DECIMAL, DOMAIN, "Decimal", pub, "", none));
    b.put(new UmlPrimitiveType(TEXT, DOMAIN, "Text", pub, "", none));
    b.put(new UmlPrimitiveType(BOOLEAN, DOMAIN, "Boolean", pub, "", none));
    b.put(new UmlClass(ORDER, DOMAIN, "Order", pub, false, "A placed order.", none));
    var first = OrderKey.between(null, null);
    var second = OrderKey.between(first, null);
    b.put(
        new UmlAttribute(
            of("shop:attribute:Order.number"),
            ORDER,
            first,
            "number",
            Visibility.PRIVATE,
            TEXT,
            Multiplicity.ONE,
            false,
            null,
            "",
            none));
    b.put(
        new UmlAttribute(
            of("shop:attribute:Order.total"),
            ORDER,
            second,
            "total",
            Visibility.PRIVATE,
            DECIMAL,
            Multiplicity.ONE,
            false,
            null,
            "",
            none));

    b.put(new UmlInterface(I_ORDERS, INTERFACES, "IOrders", pub, "Place and track orders.", none));
    b.put(new UmlInterface(I_PAYMENTS, INTERFACES, "IPayments", pub, "", none));
    b.put(new UmlInterface(I_INVENTORY, INTERFACES, "IInventory", pub, "Stock levels.", none));
    var placeOrder = of("shop:operation:IOrders.place");
    b.put(
        new UmlOperation(placeOrder, I_ORDERS, first, "place", pub, ORDER, false, false, "", none));
    var authorize = of("shop:operation:IPayments.authorize");
    b.put(
        new UmlOperation(
            authorize, I_PAYMENTS, first, "authorize", pub, BOOLEAN, false, false, "", none));
    b.put(
        new UmlParameter(
            of("shop:parameter:IPayments.authorize.amount"),
            authorize,
            first,
            "amount",
            ParameterDirection.IN,
            DECIMAL,
            Multiplicity.ONE,
            "",
            none));
    var reserve = of("shop:operation:IInventory.reserve");
    b.put(
        new UmlOperation(
            reserve, I_INVENTORY, first, "reserve", pub, BOOLEAN, false, false, "", none));
    b.put(
        new UmlParameter(
            of("shop:parameter:IInventory.reserve.order"),
            reserve,
            first,
            "order",
            ParameterDirection.IN,
            ORDER,
            Multiplicity.ONE,
            "",
            none));

    b.put(
        new UmlComponent(
            SHOP,
            COMPONENTS,
            "Shop",
            pub,
            false,
            "The shop system. Its api port delegates to the order service.",
            none));
    b.put(new UmlComponent(ORDER_SERVICE, SHOP, "OrderService", pub, false, "", none));
    b.put(new UmlComponent(PAYMENT_GATEWAY, SHOP, "PaymentGateway", pub, false, "", none));
    b.put(new UmlComponent(INVENTORY, SHOP, "Inventory", pub, false, "", none));
    b.put(new UmlPort(API_PORT, SHOP, "api", pub, I_ORDERS, Multiplicity.ONE, "", none));
    b.put(
        new UmlPort(
            ORDERS_PORT, ORDER_SERVICE, "orders", pub, I_ORDERS, Multiplicity.ONE, "", none));
    var ordersRealization = of("shop:realization:OrderService-IOrders");
    var paymentsRealization = of("shop:realization:PaymentGateway-IPayments");
    var inventoryRealization = of("shop:realization:Inventory-IInventory");
    var paymentsUsage = of("shop:usage:OrderService-IPayments");
    var inventoryUsage = of("shop:usage:OrderService-IInventory");
    b.put(new InterfaceRealization(ordersRealization, ORDER_SERVICE, I_ORDERS, "", none));
    b.put(new InterfaceRealization(paymentsRealization, PAYMENT_GATEWAY, I_PAYMENTS, "", none));
    b.put(new InterfaceRealization(inventoryRealization, INVENTORY, I_INVENTORY, "", none));
    b.put(new Usage(paymentsUsage, ORDER_SERVICE, I_PAYMENTS, "Card payments.", none));
    b.put(new Usage(inventoryUsage, ORDER_SERVICE, I_INVENTORY, "", none));
    b.put(new Connector(DELEGATION, SHOP, "", API_PORT, ORDERS_PORT, "", none));
    b.put(
        new Connector(
            PAYMENT_ASSEMBLY, SHOP, "payments", ORDER_SERVICE, PAYMENT_GATEWAY, "", none));
    b.put(new Connector(STOCK_ASSEMBLY, SHOP, "stock", ORDER_SERVICE, INVENTORY, "", none));

    b.put(
        new Diagram(
            COMPONENTS_DIAGRAM,
            COMPONENTS,
            DiagramKind.COMPONENT_DIAGRAM,
            "Shop components",
            "Who provides and requires which interface.",
            none));
    b.put(
        new Diagram(
            STRUCTURE_DIAGRAM,
            SHOP,
            DiagramKind.COMPONENT_DIAGRAM,
            "Shop internal structure",
            "",
            none));
    b.put(new Diagram(DOMAIN_DIAGRAM, DOMAIN, DiagramKind.CLASS_DIAGRAM, "Domain", "", none));

    // Shop components: components on the left, interfaces on the right.
    var cOrders =
        node(
            of("shop:node:c/OrderService"),
            COMPONENTS_DIAGRAM,
            ORDER_SERVICE,
            40,
            40,
            200,
            150,
            Style.DEFAULT);
    var cPayments =
        node(
            of("shop:node:c/PaymentGateway"),
            COMPONENTS_DIAGRAM,
            PAYMENT_GATEWAY,
            40,
            260,
            200,
            100,
            Style.DEFAULT);
    var cInventory =
        node(
            of("shop:node:c/Inventory"),
            COMPONENTS_DIAGRAM,
            INVENTORY,
            40,
            420,
            200,
            100,
            Style.DEFAULT);
    var cIOrders =
        node(
            of("shop:node:c/IOrders"),
            COMPONENTS_DIAGRAM,
            I_ORDERS,
            400,
            40,
            160,
            80,
            Style.DEFAULT);
    var cIPayments =
        node(
            of("shop:node:c/IPayments"),
            COMPONENTS_DIAGRAM,
            I_PAYMENTS,
            400,
            260,
            230,
            80,
            Style.DEFAULT);
    var cIInventory =
        node(
            of("shop:node:c/IInventory"),
            COMPONENTS_DIAGRAM,
            I_INVENTORY,
            400,
            420,
            210,
            80,
            Style.DEFAULT);
    // Internal structure: the Shop with its api port, parts inside, the order service's port.
    var sShop =
        node(
            of("shop:node:s/Shop"),
            STRUCTURE_DIAGRAM,
            SHOP,
            40,
            40,
            640,
            340,
            new Style("#f8fafc", null, null));
    var sApi =
        node(of("shop:node:s/api"), STRUCTURE_DIAGRAM, API_PORT, 30, 130, 20, 20, Style.DEFAULT);
    var sOrders =
        node(
            of("shop:node:s/OrderService"),
            STRUCTURE_DIAGRAM,
            ORDER_SERVICE,
            160,
            120,
            200,
            150,
            Style.DEFAULT);
    var sOrdersPort =
        node(
            of("shop:node:s/orders"),
            STRUCTURE_DIAGRAM,
            ORDERS_PORT,
            150,
            130,
            20,
            20,
            Style.DEFAULT);
    var sPayments =
        node(
            of("shop:node:s/PaymentGateway"),
            STRUCTURE_DIAGRAM,
            PAYMENT_GATEWAY,
            460,
            80,
            180,
            100,
            new Style("#dcfce7", null, null));
    var sInventory =
        node(
            of("shop:node:s/Inventory"),
            STRUCTURE_DIAGRAM,
            INVENTORY,
            460,
            240,
            180,
            100,
            new Style("#dcfce7", null, null));
    var dOrder =
        node(of("shop:node:d/Order"), DOMAIN_DIAGRAM, ORDER, 40, 40, 200, 90, Style.DEFAULT);
    for (var n :
        List.of(
            cOrders,
            cPayments,
            cInventory,
            cIOrders,
            cIPayments,
            cIInventory,
            sShop,
            sApi,
            sOrders,
            sOrdersPort,
            sPayments,
            sInventory,
            dOrder)) b.put(n);
    edge(b, "c/orders-provided", COMPONENTS_DIAGRAM, ordersRealization, cOrders, cIOrders);
    edge(b, "c/payments-provided", COMPONENTS_DIAGRAM, paymentsRealization, cPayments, cIPayments);
    edge(
        b,
        "c/inventory-provided",
        COMPONENTS_DIAGRAM,
        inventoryRealization,
        cInventory,
        cIInventory);
    edge(b, "c/payments-required", COMPONENTS_DIAGRAM, paymentsUsage, cOrders, cIPayments);
    edge(b, "c/inventory-required", COMPONENTS_DIAGRAM, inventoryUsage, cOrders, cIInventory);
    edge(b, "s/delegation", STRUCTURE_DIAGRAM, DELEGATION, sApi, sOrdersPort);
    edge(b, "s/payments", STRUCTURE_DIAGRAM, PAYMENT_ASSEMBLY, sOrders, sPayments);
    edge(b, "s/stock", STRUCTURE_DIAGRAM, STOCK_ASSEMBLY, sOrders, sInventory);
    return b.build();
  }

  private static void edge(
      ModelSnapshot.Builder b,
      String label,
      UUID diagram,
      UUID relationship,
      DiagramNode source,
      DiagramNode target) {
    b.put(
        new DiagramEdge(
            of("shop:edge:" + label),
            diagram,
            relationship,
            source.id(),
            target.id(),
            List.of(),
            Style.DEFAULT,
            Extensions.NONE));
  }
}
