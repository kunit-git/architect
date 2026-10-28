package dev.architect.profile.uml;

import static dev.architect.testkit.Ids.of;

import java.util.UUID;

/**
 * The IDs of the release sample {@code samples/shop} ({@link UmlSamples#shop()}), for tests that
 * edit it.
 */
public final class UmlShop {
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

  private UmlShop() {}
}
