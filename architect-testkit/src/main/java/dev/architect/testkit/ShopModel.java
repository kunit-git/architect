package dev.architect.testkit;

import static dev.architect.testkit.Ids.of;
import static dev.architect.testkit.SampleModels.node;

import dev.architect.model.*;
import java.util.*;

/**
 * The sample component model shipped as the sample project ({@code samples/shop}): interfaces
 * provided and required by components, a system component whose parts are wired by assembly and
 * delegation connectors through ports, a class diagram of the domain types and two component
 * diagrams; the shop's use cases with the Shop component as their subject, on a use case diagram; a
 * profile whose «Entity» stereotype, with tagged values, is applied to Order; and a package diagram
 * of how the top-level packages import each other; and a deployment diagram of the shop's artifact
 * deployed to a JVM on an application server that talks to a database server; and an activity
 * diagram of the Place order use case's activity, in the swimlanes of the Customer actor and the
 * Shop component; and a state machine diagram of an order's lifecycle, with a composite Shipping
 * state; and a sequence diagram of the Checkout interaction, which creates an order and confirms or
 * deletes it in an alt fragment. It is written byte for byte by a golden-file test, so the
 * committed sample always matches the current format.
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
  public static final UUID ADDRESS = of("shop:datatype:Address");
  public static final UUID RESERVE_OPERATION = of("shop:operation:IInventory.reserve");
  public static final UUID PLACE_OPERATION = of("shop:operation:IOrders.place");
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
  public static final UUID REQUIREMENTS = of("shop:package:Requirements");
  public static final UUID CUSTOMER = of("shop:actor:Customer");
  public static final UUID PAYMENT_PROVIDER = of("shop:actor:PaymentProvider");
  public static final UUID BROWSE = of("shop:usecase:BrowseCatalog");
  public static final UUID PLACE_ORDER = of("shop:usecase:PlaceOrder");
  public static final UUID PAY = of("shop:usecase:Pay");
  public static final UUID APPLY_VOUCHER = of("shop:usecase:ApplyVoucher");
  public static final UUID PAYMENT_POINT = of("shop:extensionpoint:PlaceOrder.payment");
  public static final UUID PAY_INCLUDE = of("shop:include:PlaceOrder-Pay");
  public static final UUID VOUCHER_EXTEND = of("shop:extend:ApplyVoucher-PlaceOrder");
  public static final UUID USE_CASE_DIAGRAM = of("shop:diagram:usecases");
  public static final UUID PROFILE = of("shop:profile:Persistence");
  public static final UUID ENTITY = of("shop:stereotype:Entity");
  public static final UUID TABLE_TAG = of("shop:tag:Entity.table");
  public static final UUID AUDITED_TAG = of("shop:tag:Entity.audited");
  public static final UUID ORDER_ENTITY = of("shop:application:Order-Entity");
  public static final UUID COMPONENTS_IMPORT_INTERFACES = of("shop:import:Components-Interfaces");
  public static final UUID INTERFACES_IMPORT_DOMAIN = of("shop:import:Interfaces-Domain");
  public static final UUID COMPONENTS_ACCESS_DOMAIN = of("shop:import:Components-Domain");
  public static final UUID PACKAGE_DIAGRAM = of("shop:diagram:packages");
  public static final UUID DEPLOYMENT = of("shop:package:Deployment");
  public static final UUID APP_SERVER = of("shop:device:AppServer");
  public static final UUID JVM = of("shop:environment:JVM");
  public static final UUID DATABASE_SERVER = of("shop:node:DatabaseServer");
  public static final UUID SHOP_JAR = of("shop:artifact:shop.jar");
  public static final UUID SHOP_JAR_MANIFESTS_SHOP = of("shop:manifestation:shop.jar-Shop");
  public static final UUID SHOP_JAR_ON_JVM = of("shop:deployment:shop.jar-JVM");
  public static final UUID JDBC = of("shop:communicationpath:JDBC");
  public static final UUID DEPLOYMENT_DIAGRAM = of("shop:diagram:deployment");
  public static final UUID PLACE_ORDER_ACTIVITY = of("shop:activity:PlaceOrder");
  public static final UUID PAY_ACTIVITY = of("shop:activity:Pay");
  public static final UUID START = of("shop:initial:PlaceOrder");
  public static final UUID FILL_CART = of("shop:action:FillCart");
  public static final UUID CHECK_OUT = of("shop:action:CheckOut");
  public static final UUID VOUCHER_DECISION = of("shop:decision:Voucher");
  public static final UUID APPLY_VOUCHER_ACTION = of("shop:action:ApplyVoucher");
  public static final UUID VOUCHER_MERGE = of("shop:merge:Voucher");
  public static final UUID FULFIL_FORK = of("shop:fork:Fulfil");
  public static final UUID PAY_CALL = of("shop:action:Pay");
  public static final UUID RESERVE_STOCK = of("shop:action:ReserveStock");
  public static final UUID FULFIL_JOIN = of("shop:join:Fulfil");
  public static final UUID CONFIRM_ORDER = of("shop:action:ConfirmOrder");
  public static final UUID ORDER_OBJECT = of("shop:objectnode:order");
  public static final UUID DONE = of("shop:final:PlaceOrder");
  public static final UUID ACTIVITY_DIAGRAM = of("shop:diagram:placeorder");
  public static final UUID ORDER_LIFECYCLE = of("shop:statemachine:OrderLifecycle");
  public static final UUID LIFECYCLE_REGION = of("shop:region:OrderLifecycle");
  public static final UUID ORDER_INITIAL = of("shop:pseudostate:OrderLifecycle.initial");
  public static final UUID CREATED = of("shop:state:Created");
  public static final UUID PAID = of("shop:state:Paid");
  public static final UUID SHIPPING = of("shop:state:Shipping");
  public static final UUID ORDER_CLOSED = of("shop:finalstate:OrderLifecycle");
  public static final UUID SHIPPING_REGION = of("shop:region:Shipping");
  public static final UUID SHIPPING_INITIAL = of("shop:pseudostate:Shipping.initial");
  public static final UUID PACKING = of("shop:state:Packing");
  public static final UUID IN_TRANSIT = of("shop:state:InTransit");
  public static final UUID STATE_MACHINE_DIAGRAM = of("shop:diagram:orderlifecycle");
  public static final UUID CHECKOUT = of("shop:interaction:Checkout");
  public static final UUID CUSTOMER_LIFELINE = of("shop:lifeline:Checkout.customer");
  public static final UUID SERVICE_LIFELINE = of("shop:lifeline:Checkout.OrderService");
  public static final UUID ORDER_LIFELINE = of("shop:lifeline:Checkout.order");
  public static final UUID GATEWAY_LIFELINE = of("shop:lifeline:Checkout.PaymentGateway");
  public static final UUID PAYMENT_ALT = of("shop:fragment:Checkout.payment");
  public static final UUID PAID_OPERAND = of("shop:operand:Checkout.payment.ok");
  public static final UUID DECLINED_OPERAND = of("shop:operand:Checkout.payment.else");
  public static final UUID SEQUENCE_DIAGRAM = of("shop:diagram:checkout");
  public static final UUID ORDER_LINE = of("shop:class:OrderLine");
  public static final UUID ORDER_LINES = of("shop:association:Order-lines");
  public static final UUID ORDER_42 = of("shop:object:order42");
  public static final UUID LINE_1 = of("shop:object:line1");
  public static final UUID ORDER_42_NUMBER = of("shop:slot:order42.number");
  public static final UUID ORDER_42_LINE_1 = of("shop:link:order42-line1");
  public static final UUID OBJECT_DIAGRAM = of("shop:diagram:orderexample");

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
    b.put(new UmlDataType(ADDRESS, DOMAIN, "Address", pub, "A postal address.", none));
    for (var line : List.of("street", "city"))
      b.put(
          new UmlAttribute(
              of("shop:attribute:Address." + line),
              ADDRESS,
              line.equals("street") ? first : second,
              line,
              pub,
              TEXT,
              Multiplicity.ONE,
              false,
              null,
              "",
              none));
    b.put(
        new UmlOperation(
            of("shop:operation:Address.format"),
            ADDRESS,
            first,
            "format",
            pub,
            TEXT,
            false,
            false,
            "",
            none));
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

    // Objects (ADR 0008 §13): an example order with one line, linked by the composition.
    b.put(new UmlClass(ORDER_LINE, DOMAIN, "OrderLine", pub, false, "", none));
    var quantity = of("shop:attribute:OrderLine.quantity");
    b.put(
        new UmlAttribute(
            quantity,
            ORDER_LINE,
            first,
            "quantity",
            Visibility.PRIVATE,
            DECIMAL,
            Multiplicity.ONE,
            false,
            null,
            "",
            none));
    b.put(
        new Association(
            ORDER_LINES,
            ORDER,
            "",
            List.of(
                new AssociationEnd(
                    of("shop:end:Order-lines.order"),
                    ORDER,
                    "order",
                    Multiplicity.ONE,
                    Aggregation.COMPOSITE,
                    false),
                new AssociationEnd(
                    of("shop:end:Order-lines.lines"),
                    ORDER_LINE,
                    "lines",
                    new Multiplicity(1, Multiplicity.UNBOUNDED),
                    Aggregation.NONE,
                    true)),
            "",
            none));
    b.put(new InstanceSpecification(ORDER_42, DOMAIN, "order42", ORDER, "An example order.", none));
    b.put(new Slot(ORDER_42_NUMBER, ORDER_42, of("shop:attribute:Order.number"), "42", "", none));
    b.put(
        new Slot(
            of("shop:slot:order42.total"),
            ORDER_42,
            of("shop:attribute:Order.total"),
            "99.90",
            "",
            none));
    b.put(new InstanceSpecification(LINE_1, DOMAIN, "line1", ORDER_LINE, "", none));
    b.put(new Slot(of("shop:slot:line1.quantity"), LINE_1, quantity, "2", "", none));
    b.put(new Link(ORDER_42_LINE_1, ORDER_42, "", ORDER_LINES, LINE_1, "", none));

    b.put(new UmlInterface(I_ORDERS, INTERFACES, "IOrders", pub, "Place and track orders.", none));
    b.put(new UmlInterface(I_PAYMENTS, INTERFACES, "IPayments", pub, "", none));
    b.put(new UmlInterface(I_INVENTORY, INTERFACES, "IInventory", pub, "Stock levels.", none));
    var placeOrder = PLACE_OPERATION;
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
    var reserve = RESERVE_OPERATION;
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
    b.put(new Connector(DELEGATION, API_PORT, "", ORDERS_PORT, "", none));
    b.put(new Connector(PAYMENT_ASSEMBLY, ORDER_SERVICE, "payments", PAYMENT_GATEWAY, "", none));
    b.put(new Connector(STOCK_ASSEMBLY, ORDER_SERVICE, "stock", INVENTORY, "", none));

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
    b.put(
        new Diagram(
            OBJECT_DIAGRAM,
            DOMAIN,
            DiagramKind.OBJECT_DIAGRAM,
            "Order example",
            "An order with one line.",
            none));

    // Use cases: the Shop component is their subject; actors live in the Requirements package.
    b.put(new UmlPackage(REQUIREMENTS, MODEL, "Requirements", pub, "Who uses the shop.", none));
    b.put(new UmlActor(CUSTOMER, REQUIREMENTS, "Customer", pub, false, "", none));
    b.put(
        new UmlActor(
            PAYMENT_PROVIDER, REQUIREMENTS, "Payment provider", pub, false, "Card network.", none));
    b.put(new UmlUseCase(BROWSE, SHOP, "Browse catalog", pub, false, "", none));
    b.put(
        new UmlUseCase(
            PLACE_ORDER, SHOP, "Place order", pub, false, "Check out the basket.", none));
    b.put(new UmlUseCase(PAY, SHOP, "Pay", pub, false, "", none));
    b.put(new UmlUseCase(APPLY_VOUCHER, SHOP, "Apply voucher", pub, false, "", none));
    b.put(new ExtensionPoint(PAYMENT_POINT, PLACE_ORDER, "payment", "", none));
    b.put(new Include(PAY_INCLUDE, PLACE_ORDER, PAY, "", none));
    b.put(
        new Extend(
            VOUCHER_EXTEND,
            APPLY_VOUCHER,
            PLACE_ORDER,
            PAYMENT_POINT,
            "voucher code entered",
            "",
            none));
    var browses = of("shop:association:Customer-BrowseCatalog");
    var orders = of("shop:association:Customer-PlaceOrder");
    var pays = of("shop:association:PaymentProvider-Pay");
    b.put(actorAssociation(browses, CUSTOMER, BROWSE));
    b.put(actorAssociation(orders, CUSTOMER, PLACE_ORDER));
    b.put(actorAssociation(pays, PAYMENT_PROVIDER, PAY));
    b.put(
        new Diagram(
            USE_CASE_DIAGRAM,
            REQUIREMENTS,
            DiagramKind.USE_CASE_DIAGRAM,
            "Shop use cases",
            "What customers do with the shop.",
            none));

    // A persistence profile: Order is an «Entity» stored in table "orders".
    b.put(
        new UmlProfile(
            PROFILE, MODEL, "Persistence", pub, "Stereotypes for persisted types.", none));
    b.put(
        new UmlStereotype(
            ENTITY, PROFILE, "Entity", Set.of(ElementKind.CLASS), "A persisted class.", none));
    b.put(
        new UmlAttribute(
            TABLE_TAG,
            ENTITY,
            first,
            "table",
            pub,
            TEXT,
            Multiplicity.ONE,
            false,
            null,
            "Database table name.",
            none));
    b.put(
        new UmlAttribute(
            AUDITED_TAG,
            ENTITY,
            second,
            "audited",
            pub,
            BOOLEAN,
            Multiplicity.ONE,
            false,
            "false",
            "",
            none));
    b.put(
        new StereotypeApplication(
            ORDER_ENTITY, ORDER, ENTITY, Map.of(TABLE_TAG, "orders"), "", none));

    // Package dependencies: components see interfaces by name and use domain types privately.
    b.put(new PackageImport(COMPONENTS_IMPORT_INTERFACES, COMPONENTS, INTERFACES, pub, "", none));
    b.put(
        new PackageImport(
            INTERFACES_IMPORT_DOMAIN,
            INTERFACES,
            DOMAIN,
            pub,
            "Operations use domain types.",
            none));
    b.put(
        new PackageImport(
            COMPONENTS_ACCESS_DOMAIN, COMPONENTS, DOMAIN, Visibility.PRIVATE, "", none));
    b.put(
        new Diagram(
            PACKAGE_DIAGRAM,
            MODEL,
            DiagramKind.PACKAGE_DIAGRAM,
            "Shop packages",
            "Which package imports which.",
            none));

    // Deployment: the shop's JAR runs in a JVM on the application server, next to the database.
    b.put(new UmlPackage(DEPLOYMENT, MODEL, "Deployment", pub, "", none));
    b.put(new UmlDevice(APP_SERVER, DEPLOYMENT, "App server", pub, false, "", none));
    b.put(new UmlExecutionEnvironment(JVM, APP_SERVER, "JVM", pub, false, "Java 25.", none));
    b.put(new UmlNode(DATABASE_SERVER, DEPLOYMENT, "Database server", pub, false, "", none));
    b.put(new UmlArtifact(SHOP_JAR, DEPLOYMENT, "shop.jar", pub, "shop-1.0.jar", "", none));
    b.put(new Manifestation(SHOP_JAR_MANIFESTS_SHOP, SHOP_JAR, SHOP, "", none));
    b.put(new Deployment(SHOP_JAR_ON_JVM, SHOP_JAR, JVM, "", none));
    b.put(new CommunicationPath(JDBC, APP_SERVER, "JDBC", DATABASE_SERVER, "", none));
    b.put(
        new Diagram(
            DEPLOYMENT_DIAGRAM,
            DEPLOYMENT,
            DiagramKind.DEPLOYMENT_DIAGRAM,
            "Shop deployment",
            "Where the shop runs.",
            none));

    // The Place order use case's behavior: the customer checks out, the shop pays and reserves
    // stock in parallel and confirms the order. Paying calls the Pay use case's activity.
    b.put(
        new UmlActivity(
            PLACE_ORDER_ACTIVITY, PLACE_ORDER, "Place order", pub, "Main success scenario.", none));
    b.put(new UmlActivity(PAY_ACTIVITY, PAY, "Pay", pub, "", none));
    // Swimlanes: the Customer actor and the Shop component execute the nodes drawn in their lanes.
    var activity = PLACE_ORDER_ACTIVITY;
    b.put(new ControlNode(START, ElementKind.INITIAL_NODE, activity, "", null, CUSTOMER, "", none));
    b.put(new OpaqueAction(FILL_CART, activity, "Fill cart", null, CUSTOMER, "", none));
    b.put(new OpaqueAction(CHECK_OUT, activity, "Check out", null, CUSTOMER, "", none));
    b.put(
        new ControlNode(
            VOUCHER_DECISION, ElementKind.DECISION_NODE, activity, "", null, CUSTOMER, "", none));
    b.put(
        new OpaqueAction(
            APPLY_VOUCHER_ACTION, activity, "Apply voucher", null, CUSTOMER, "", none));
    b.put(
        new ControlNode(
            VOUCHER_MERGE, ElementKind.MERGE_NODE, activity, "", null, CUSTOMER, "", none));
    b.put(new ControlNode(FULFIL_FORK, ElementKind.FORK_NODE, activity, "", null, SHOP, "", none));
    b.put(new CallBehaviorAction(PAY_CALL, activity, "Pay", PAY_ACTIVITY, null, SHOP, "", none));
    b.put(
        new CallOperationAction(
            RESERVE_STOCK, activity, "Reserve stock", RESERVE_OPERATION, null, SHOP, "", none));
    b.put(new ControlNode(FULFIL_JOIN, ElementKind.JOIN_NODE, activity, "", null, SHOP, "", none));
    b.put(
        new CallOperationAction(
            CONFIRM_ORDER, activity, "Confirm order", PLACE_OPERATION, null, SHOP, "", none));
    b.put(
        new ObjectNode(
            ORDER_OBJECT,
            ElementKind.CENTRAL_BUFFER_NODE,
            activity,
            "order",
            ORDER,
            null,
            SHOP,
            "",
            none));
    b.put(
        new ControlNode(DONE, ElementKind.ACTIVITY_FINAL_NODE, activity, "", null, SHOP, "", none));
    var flows = new ArrayList<ActivityEdge>();
    flows.add(flow(b, "start-fill", ElementKind.CONTROL_FLOW, START, FILL_CART, ""));
    flows.add(flow(b, "fill-checkout", ElementKind.CONTROL_FLOW, FILL_CART, CHECK_OUT, ""));
    flows.add(
        flow(b, "checkout-decision", ElementKind.CONTROL_FLOW, CHECK_OUT, VOUCHER_DECISION, ""));
    flows.add(
        flow(
            b,
            "decision-voucher",
            ElementKind.CONTROL_FLOW,
            VOUCHER_DECISION,
            APPLY_VOUCHER_ACTION,
            "voucher entered"));
    flows.add(
        flow(
            b,
            "decision-merge",
            ElementKind.CONTROL_FLOW,
            VOUCHER_DECISION,
            VOUCHER_MERGE,
            "else"));
    flows.add(
        flow(
            b, "voucher-merge", ElementKind.CONTROL_FLOW, APPLY_VOUCHER_ACTION, VOUCHER_MERGE, ""));
    flows.add(flow(b, "merge-fork", ElementKind.CONTROL_FLOW, VOUCHER_MERGE, FULFIL_FORK, ""));
    flows.add(flow(b, "fork-pay", ElementKind.CONTROL_FLOW, FULFIL_FORK, PAY_CALL, ""));
    flows.add(flow(b, "fork-reserve", ElementKind.CONTROL_FLOW, FULFIL_FORK, RESERVE_STOCK, ""));
    flows.add(flow(b, "pay-join", ElementKind.CONTROL_FLOW, PAY_CALL, FULFIL_JOIN, ""));
    flows.add(flow(b, "reserve-join", ElementKind.CONTROL_FLOW, RESERVE_STOCK, FULFIL_JOIN, ""));
    flows.add(flow(b, "join-confirm", ElementKind.CONTROL_FLOW, FULFIL_JOIN, CONFIRM_ORDER, ""));
    flows.add(flow(b, "confirm-order", ElementKind.OBJECT_FLOW, CONFIRM_ORDER, ORDER_OBJECT, ""));
    flows.add(flow(b, "order-done", ElementKind.OBJECT_FLOW, ORDER_OBJECT, DONE, ""));
    b.put(
        new Diagram(
            ACTIVITY_DIAGRAM,
            PLACE_ORDER_ACTIVITY,
            DiagramKind.ACTIVITY_DIAGRAM,
            "Place order flow",
            "Who does what when an order is placed.",
            none));
    var activityViews = new LinkedHashMap<UUID, DiagramNode>();
    double[][] places = {
      {20, 20, 300, 750}, {320, 20, 300, 750}, {110, 70, 20, 20}, {70, 120, 100, 40},
      {70, 190, 100, 40}, {105, 260, 30, 30}, {200, 330, 100, 40}, {105, 400, 30, 30},
      {390, 420, 160, 10}, {335, 460, 100, 40}, {445, 450, 170, 60}, {390, 530, 160, 10},
      {420, 570, 100, 40}, {410, 640, 120, 50}, {458, 720, 24, 24}
    };
    var shown =
        List.of(
            CUSTOMER,
            SHOP,
            START,
            FILL_CART,
            CHECK_OUT,
            VOUCHER_DECISION,
            APPLY_VOUCHER_ACTION,
            VOUCHER_MERGE,
            FULFIL_FORK,
            PAY_CALL,
            RESERVE_STOCK,
            FULFIL_JOIN,
            CONFIRM_ORDER,
            ORDER_OBJECT,
            DONE);
    for (int i = 0; i < shown.size(); i++) {
      var place = places[i];
      activityViews.put(
          shown.get(i),
          node(
              of("shop:node:a/" + shown.get(i)),
              ACTIVITY_DIAGRAM,
              shown.get(i),
              place[0],
              place[1],
              place[2],
              place[3],
              Style.DEFAULT));
    }
    activityViews.values().forEach(b::put);
    for (var f : flows)
      b.put(
          new DiagramEdge(
              of("shop:edge:a/" + f.id()),
              ACTIVITY_DIAGRAM,
              f.id(),
              activityViews.get(f.ownerId()).id(),
              activityViews.get(f.targetId()).id(),
              List.of(),
              Style.DEFAULT,
              none));

    // The life of an order: created, paid and shipped in a composite state, or cancelled.
    b.put(
        new UmlStateMachine(
            ORDER_LIFECYCLE, ORDER, "Order lifecycle", pub, "From checkout to delivery.", none));
    b.put(new Region(LIFECYCLE_REGION, ORDER_LIFECYCLE, "", "", none));
    b.put(new Pseudostate(ORDER_INITIAL, LIFECYCLE_REGION, "", PseudostateKind.INITIAL, "", none));
    b.put(
        new UmlState(
            CREATED, LIFECYCLE_REGION, "Created", "assign order number", "", "", "", none));
    b.put(new UmlState(PAID, LIFECYCLE_REGION, "Paid", "", "", "", "", none));
    b.put(new UmlState(SHIPPING, LIFECYCLE_REGION, "Shipping", "", "", "", "", none));
    b.put(new FinalState(ORDER_CLOSED, LIFECYCLE_REGION, "", "", none));
    b.put(new Region(SHIPPING_REGION, SHIPPING, "", "", none));
    b.put(
        new Pseudostate(SHIPPING_INITIAL, SHIPPING_REGION, "", PseudostateKind.INITIAL, "", none));
    b.put(new UmlState(PACKING, SHIPPING_REGION, "Packing", "", "", "", "", none));
    b.put(
        new UmlState(IN_TRANSIT, SHIPPING_REGION, "In transit", "", "track parcel", "", "", none));
    var transitions = new ArrayList<Transition>();
    transitions.add(transition(b, "initial-created", ORDER_INITIAL, CREATED, "", "", ""));
    transitions.add(
        transition(b, "created-paid", CREATED, PAID, "pay", "total > 0", "send receipt"));
    transitions.add(transition(b, "created-closed", CREATED, ORDER_CLOSED, "cancel", "", ""));
    transitions.add(transition(b, "paid-shipping", PAID, SHIPPING, "ship", "", ""));
    transitions.add(transition(b, "shipping-closed", SHIPPING, ORDER_CLOSED, "delivered", "", ""));
    transitions.add(transition(b, "initial-packing", SHIPPING_INITIAL, PACKING, "", "", ""));
    transitions.add(transition(b, "packing-transit", PACKING, IN_TRANSIT, "packed", "", ""));
    b.put(
        new Diagram(
            STATE_MACHINE_DIAGRAM,
            ORDER_LIFECYCLE,
            DiagramKind.STATE_MACHINE_DIAGRAM,
            "Order lifecycle",
            "The states an order goes through.",
            none));
    var stateViews = new LinkedHashMap<UUID, DiagramNode>();
    double[][] statePlaces = {
      {20, 20, 680, 480}, {40, 80, 20, 20}, {90, 60, 210, 60}, {530, 70, 120, 40},
      {300, 200, 380, 260}, {78, 420, 24, 24}, {330, 270, 20, 20}, {390, 260, 120, 40},
      {390, 360, 180, 60}
    };
    var states =
        List.of(
            ORDER_LIFECYCLE,
            ORDER_INITIAL,
            CREATED,
            PAID,
            SHIPPING,
            ORDER_CLOSED,
            SHIPPING_INITIAL,
            PACKING,
            IN_TRANSIT);
    for (int i = 0; i < states.size(); i++) {
      var place = statePlaces[i];
      stateViews.put(
          states.get(i),
          node(
              of("shop:node:s/" + states.get(i)),
              STATE_MACHINE_DIAGRAM,
              states.get(i),
              place[0],
              place[1],
              place[2],
              place[3],
              Style.DEFAULT));
    }
    stateViews.values().forEach(b::put);
    for (var t : transitions)
      b.put(
          new DiagramEdge(
              of("shop:edge:s/" + t.id()),
              STATE_MACHINE_DIAGRAM,
              t.id(),
              stateViews.get(t.ownerId()).id(),
              stateViews.get(t.targetId()).id(),
              List.of(),
              Style.DEFAULT,
              none));

    // Checkout: the order service creates the order, has the payment authorized, then confirms
    // the order or deletes it.
    b.put(
        new UmlInteraction(
            CHECKOUT, PLACE_ORDER, "Checkout", pub, "Messages of a checkout.", none));
    b.put(new Lifeline(CUSTOMER_LIFELINE, CHECKOUT, "customer", CUSTOMER, null, "", none));
    b.put(new Lifeline(SERVICE_LIFELINE, CHECKOUT, "", ORDER_SERVICE, null, "", none));
    b.put(new Lifeline(ORDER_LIFELINE, CHECKOUT, "order", ORDER, null, "", none));
    b.put(new Lifeline(GATEWAY_LIFELINE, CHECKOUT, "", PAYMENT_GATEWAY, null, "", none));
    var keys = OrderKey.sequence(6);
    var messages = new ArrayList<Message>();
    messages.add(
        message(
            b,
            "placeOrder",
            CHECKOUT,
            keys.get(0),
            "placeOrder(basket)",
            MessageSort.SYNCH_CALL,
            CUSTOMER_LIFELINE,
            SERVICE_LIFELINE));
    messages.add(
        message(
            b,
            "create",
            CHECKOUT,
            keys.get(1),
            "",
            MessageSort.CREATE_MESSAGE,
            SERVICE_LIFELINE,
            ORDER_LIFELINE));
    messages.add(
        message(
            b,
            "authorize",
            CHECKOUT,
            keys.get(2),
            "authorize(total)",
            MessageSort.SYNCH_CALL,
            SERVICE_LIFELINE,
            GATEWAY_LIFELINE));
    messages.add(
        message(
            b,
            "authorized",
            CHECKOUT,
            keys.get(3),
            "result",
            MessageSort.REPLY,
            GATEWAY_LIFELINE,
            SERVICE_LIFELINE));
    b.put(
        new CombinedFragment(
            PAYMENT_ALT, CHECKOUT, keys.get(4), InteractionOperator.ALT, "", none));
    b.put(new InteractionOperand(PAID_OPERAND, PAYMENT_ALT, first, "result = ok", "", none));
    b.put(new InteractionOperand(DECLINED_OPERAND, PAYMENT_ALT, second, "else", "", none));
    messages.add(
        message(
            b,
            "confirm",
            PAID_OPERAND,
            first,
            "confirm()",
            MessageSort.ASYNCH_CALL,
            SERVICE_LIFELINE,
            ORDER_LIFELINE));
    messages.add(
        message(
            b,
            "delete",
            DECLINED_OPERAND,
            first,
            "",
            MessageSort.DELETE_MESSAGE,
            SERVICE_LIFELINE,
            ORDER_LIFELINE));
    messages.add(
        message(
            b,
            "status",
            CHECKOUT,
            keys.get(5),
            "order status",
            MessageSort.REPLY,
            SERVICE_LIFELINE,
            CUSTOMER_LIFELINE));
    b.put(
        new Diagram(
            SEQUENCE_DIAGRAM,
            CHECKOUT,
            DiagramKind.SEQUENCE_DIAGRAM,
            "Checkout",
            "Who sends what during a checkout.",
            none));
    var lifelineViews = new LinkedHashMap<UUID, DiagramNode>();
    double[][] sequencePlaces = {
      {20, 20, 660, 420},
      {40, 60, 130, 40},
      {210, 60, 140, 40},
      {390, 60, 120, 40},
      {530, 60, 140, 40},
      {190, 260, 360, 120}
    };
    var sequenceShown =
        List.of(
            CHECKOUT,
            CUSTOMER_LIFELINE,
            SERVICE_LIFELINE,
            ORDER_LIFELINE,
            GATEWAY_LIFELINE,
            PAYMENT_ALT);
    for (int i = 0; i < sequenceShown.size(); i++) {
      var place = sequencePlaces[i];
      lifelineViews.put(
          sequenceShown.get(i),
          node(
              of("shop:node:q/" + sequenceShown.get(i)),
              SEQUENCE_DIAGRAM,
              sequenceShown.get(i),
              place[0],
              place[1],
              place[2],
              place[3],
              Style.DEFAULT));
    }
    lifelineViews.values().forEach(b::put);
    for (var m : messages)
      b.put(
          new DiagramEdge(
              of("shop:edge:q/" + m.id()),
              SEQUENCE_DIAGRAM,
              m.id(),
              lifelineViews.get(m.ownerId()).id(),
              lifelineViews.get(m.targetId()).id(),
              List.of(),
              Style.DEFAULT,
              none));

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
        node(of("shop:node:d/Order"), DOMAIN_DIAGRAM, ORDER, 40, 40, 200, 130, Style.DEFAULT);
    var oOrder =
        node(of("shop:node:o/order42"), OBJECT_DIAGRAM, ORDER_42, 40, 40, 160, 70, Style.DEFAULT);
    var oLine =
        node(of("shop:node:o/line1"), OBJECT_DIAGRAM, LINE_1, 320, 40, 160, 60, Style.DEFAULT);
    var uCustomer =
        node(
            of("shop:node:u/Customer"), USE_CASE_DIAGRAM, CUSTOMER, 40, 160, 80, 90, Style.DEFAULT);
    var uProvider =
        node(
            of("shop:node:u/PaymentProvider"),
            USE_CASE_DIAGRAM,
            PAYMENT_PROVIDER,
            700,
            260,
            140,
            90,
            Style.DEFAULT);
    var uShop =
        node(of("shop:node:u/Shop"), USE_CASE_DIAGRAM, SHOP, 180, 40, 460, 360, Style.DEFAULT);
    var uBrowse =
        node(of("shop:node:u/Browse"), USE_CASE_DIAGRAM, BROWSE, 220, 90, 170, 50, Style.DEFAULT);
    var uPlace =
        node(
            of("shop:node:u/PlaceOrder"),
            USE_CASE_DIAGRAM,
            PLACE_ORDER,
            220,
            220,
            180,
            90,
            Style.DEFAULT);
    var uVoucher =
        node(
            of("shop:node:u/ApplyVoucher"),
            USE_CASE_DIAGRAM,
            APPLY_VOUCHER,
            450,
            100,
            160,
            50,
            Style.DEFAULT);
    var uPay = node(of("shop:node:u/Pay"), USE_CASE_DIAGRAM, PAY, 460, 290, 120, 50, Style.DEFAULT);
    var pComponents =
        node(
            of("shop:node:p/Components"),
            PACKAGE_DIAGRAM,
            COMPONENTS,
            40,
            40,
            180,
            90,
            Style.DEFAULT);
    var pInterfaces =
        node(
            of("shop:node:p/Interfaces"),
            PACKAGE_DIAGRAM,
            INTERFACES,
            360,
            40,
            180,
            90,
            Style.DEFAULT);
    var pDomain =
        node(of("shop:node:p/Domain"), PACKAGE_DIAGRAM, DOMAIN, 360, 240, 180, 90, Style.DEFAULT);
    var dAppServer =
        node(
            of("shop:node:d/AppServer"),
            DEPLOYMENT_DIAGRAM,
            APP_SERVER,
            40,
            40,
            300,
            190,
            Style.DEFAULT);
    var dJvm =
        node(of("shop:node:d/JVM"), DEPLOYMENT_DIAGRAM, JVM, 60, 110, 240, 100, Style.DEFAULT);
    var dDatabase =
        node(
            of("shop:node:d/DatabaseServer"),
            DEPLOYMENT_DIAGRAM,
            DATABASE_SERVER,
            480,
            40,
            180,
            80,
            Style.DEFAULT);
    var dJar =
        node(
            of("shop:node:d/shop.jar"),
            DEPLOYMENT_DIAGRAM,
            SHOP_JAR,
            110,
            300,
            120,
            60,
            Style.DEFAULT);
    var dShop =
        node(of("shop:node:d/Shop"), DEPLOYMENT_DIAGRAM, SHOP, 430, 300, 200, 60, Style.DEFAULT);
    for (var n :
        List.of(
            dAppServer,
            dJvm,
            dDatabase,
            dJar,
            dShop,
            pComponents,
            pInterfaces,
            pDomain,
            uCustomer,
            uProvider,
            uShop,
            uBrowse,
            uPlace,
            uVoucher,
            uPay,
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
            dOrder,
            oOrder,
            oLine)) b.put(n);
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
    edge(b, "u/browses", USE_CASE_DIAGRAM, browses, uCustomer, uBrowse);
    edge(b, "u/orders", USE_CASE_DIAGRAM, orders, uCustomer, uPlace);
    edge(b, "u/pays", USE_CASE_DIAGRAM, pays, uProvider, uPay);
    edge(b, "u/include", USE_CASE_DIAGRAM, PAY_INCLUDE, uPlace, uPay);
    edge(b, "u/extend", USE_CASE_DIAGRAM, VOUCHER_EXTEND, uVoucher, uPlace);
    edge(
        b,
        "p/components-interfaces",
        PACKAGE_DIAGRAM,
        COMPONENTS_IMPORT_INTERFACES,
        pComponents,
        pInterfaces);
    edge(b, "p/interfaces-domain", PACKAGE_DIAGRAM, INTERFACES_IMPORT_DOMAIN, pInterfaces, pDomain);
    edge(b, "p/components-domain", PACKAGE_DIAGRAM, COMPONENTS_ACCESS_DOMAIN, pComponents, pDomain);
    edge(b, "d/deploy", DEPLOYMENT_DIAGRAM, SHOP_JAR_ON_JVM, dJar, dJvm);
    edge(b, "d/manifest", DEPLOYMENT_DIAGRAM, SHOP_JAR_MANIFESTS_SHOP, dJar, dShop);
    edge(b, "d/jdbc", DEPLOYMENT_DIAGRAM, JDBC, dAppServer, dDatabase);
    edge(b, "o/order42-line1", OBJECT_DIAGRAM, ORDER_42_LINE_1, oOrder, oLine);
    return b.build();
  }

  /** A message of the Checkout interaction, owned by its source lifeline. */
  private static Message message(
      ModelSnapshot.Builder b,
      String key,
      UUID enclosing,
      OrderKey order,
      String name,
      MessageSort sort,
      UUID source,
      UUID target) {
    var m =
        new Message(
            of("shop:message:Checkout." + key),
            source,
            enclosing,
            order,
            name,
            sort,
            target,
            "",
            Extensions.NONE);
    b.put(m);
    return m;
  }

  /** A transition of the Order lifecycle state machine. */
  private static Transition transition(
      ModelSnapshot.Builder b,
      String name,
      UUID source,
      UUID target,
      String trigger,
      String guard,
      String effect) {
    var t =
        new Transition(
            of("shop:transition:" + name),
            source,
            "",
            target,
            trigger,
            guard,
            effect,
            "",
            Extensions.NONE);
    b.put(t);
    return t;
  }

  /** A flow of the Place order activity. */
  private static ActivityEdge flow(
      ModelSnapshot.Builder b,
      String name,
      ElementKind kind,
      UUID source,
      UUID target,
      String guard) {
    var f =
        new ActivityEdge(
            of("shop:flow:" + name), kind, source, "", target, guard, "", Extensions.NONE);
    b.put(f);
    return f;
  }

  /** An unnamed association between an actor (end 0, its owner) and a use case. */
  private static Association actorAssociation(UUID id, UUID actor, UUID useCase) {
    var ends =
        List.of(
            new AssociationEnd(
                of(id + ":actor"), actor, "", Multiplicity.ONE, Aggregation.NONE, false),
            new AssociationEnd(
                of(id + ":usecase"), useCase, "", Multiplicity.ONE, Aggregation.NONE, false));
    return new Association(id, actor, "", ends, "", Extensions.NONE);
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
