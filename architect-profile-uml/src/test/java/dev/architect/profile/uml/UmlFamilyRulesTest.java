package dev.architect.profile.uml;

import static dev.architect.profile.uml.UmlShop.*;
import static dev.architect.testkit.Ids.of;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.OrderKey;
import dev.architect.model.Severity;
import dev.architect.model.generic.Value;
import dev.architect.profiles.Finding;
import dev.architect.profiles.model.Snapshot;
import java.util.*;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/**
 * The deployment (ADR 0008 §8), package import and merge (§7) and interaction (§11) rules on the
 * shop sample, ported from the format-1 {@code DeploymentValidationTest}, {@code
 * PackageValidationTest} and {@code InteractionValidationTest}. Format-1 {@code INVALID_OWNER_KIND}
 * is {@code OWNER_NOT_ALLOWED} and {@code INVALID_REFERENCE_KIND} is {@code REFERENCE_TARGET}; a
 * sequence diagram may show several interactions, each laid out on its own, so {@code
 * SEQUENCE_INTERACTION_MISMATCH} has no counterpart.
 */
class UmlFamilyRulesTest {
  static final UUID CREATE = of("shop:message:Checkout.create");
  static final UUID STATUS = of("shop:message:Checkout.status");
  static final UUID CONFIRM = of("shop:message:Checkout.confirm");
  static final UUID DELETE = of("shop:message:Checkout.delete");

  static Snapshot shop() {
    return UmlSamples.shop();
  }

  /** The findings an edit of the shop adds. */
  static List<Finding> added(Snapshot base, UnaryOperator<UmlModels> edit) {
    var before = new HashSet<List<Object>>();
    for (var f : UmlValidationTest.findings(base)) before.add(UmlValidationTest.identity(f));
    return UmlValidationTest.findings(edit.apply(UmlModels.edit(base)).build()).stream()
        .filter(f -> !before.contains(UmlValidationTest.identity(f)))
        .toList();
  }

  static List<Finding> added(UnaryOperator<UmlModels> edit) {
    return added(shop(), edit);
  }

  static List<String> codes(UnaryOperator<UmlModels> edit) {
    return codes(added(edit));
  }

  static List<String> codes(List<Finding> findings) {
    return findings.stream().map(Finding::code).sorted().toList();
  }

  /** The codes of every finding of {@code s}, sorted. */
  static List<String> all(Snapshot s) {
    return codes(UmlValidationTest.findings(s));
  }

  static Value.Ref ref(UUID id) {
    return new Value.Ref(id);
  }

  @Test
  void theSampleHasNoFindings() {
    assertEquals(List.of(), all(shop()));
  }

  // ---- deployment --------------------------------------------------------------------------

  static UmlModels deployment(UmlModels b, UUID artifact, UUID target) {
    return b.add(UUID.randomUUID(), artifact, "Deployment", "location", target);
  }

  static UmlModels manifestation(UmlModels b, UUID artifact, UUID element) {
    return b.add(UUID.randomUUID(), artifact, "Manifestation", "utilizedElement", element);
  }

  @Test
  void deploymentOwnersAndEndsAreStructural() {
    // A deployment is owned by its artifact (ADR 0009) and names a deployment target; the owner
    // plays the deployment's client role, so a wrong owner is a role finding.
    var owned = added(b -> deployment(b, SHOP, JVM));
    assertEquals(List.of("ROLE_TARGET"), codes(owned));
    assertTrue(owned.getFirst().category().blocksEdits());
    assertEquals(List.of("REFERENCE_TARGET"), codes(b -> deployment(b, SHOP_JAR, DEPLOYMENT)));
    assertEquals(List.of("REFERENCE_TARGET"), codes(b -> manifestation(b, SHOP_JAR, CUSTOMER)));
    assertEquals(
        List.of("OWNER_NOT_ALLOWED"),
        codes(b -> b.add(UUID.randomUUID(), JVM, "Package", "name", "x")));
    assertEquals(
        List.of("REFERENCE_TARGET"),
        codes(b -> b.add(UUID.randomUUID(), JVM, "CommunicationPath", "target", SHOP_JAR)));
    assertEquals(
        List.of("DANGLING_REFERENCE"), codes(b -> deployment(b, SHOP_JAR, UUID.randomUUID())));
    // Nodes nest in any deployment target.
    assertEquals(List.of(), codes(b -> b.add(UUID.randomUUID(), JVM, "Node", "name", "Sidecar")));
  }

  @Test
  void repeatedDeploymentsAndManifestationsAreWarnings() {
    var findings =
        added(
            b ->
                manifestation(
                    deployment(
                        manifestation(deployment(b, SHOP_JAR, JVM), SHOP_JAR, SHOP),
                        SHOP_JAR,
                        DATABASE_SERVER),
                    SHOP_JAR,
                    ORDER));
    // Each repeated relationship is reported, so either can be navigated to and deleted.
    assertEquals(
        List.of(
            "REDUNDANT_DEPLOYMENT",
            "REDUNDANT_DEPLOYMENT",
            "REDUNDANT_MANIFESTATION",
            "REDUNDANT_MANIFESTATION"),
        codes(findings));
    assertTrue(findings.stream().allMatch(f -> f.diagnostic().severity() == Severity.WARNING));
    assertTrue(findings.stream().noneMatch(f -> f.category().blocksEdits()));
  }

  // ---- packages ----------------------------------------------------------------------------

  static UmlModels packageImport(UmlModels b, UUID owner, UUID target) {
    return b.add(
        UUID.randomUUID(),
        owner,
        "PackageImport",
        "importedPackage",
        target,
        "visibility",
        "public");
  }

  static UmlModels merge(UmlModels b, UUID owner, UUID target) {
    return b.add(UUID.randomUUID(), owner, "PackageMerge", "mergedPackage", target);
  }

  @Test
  void referencesAndOwnersOfImportsAndMergesAreStructural() {
    var findings = added(b -> packageImport(b, DOMAIN, ORDER));
    assertEquals(List.of("REFERENCE_TARGET"), codes(findings));
    assertTrue(findings.getFirst().category().blocksEdits());
    // A model is a package, so merging the model that contains Domain merges along containment.
    assertEquals(List.of("INVALID_PACKAGE_MERGE"), codes(b -> merge(b, DOMAIN, MODEL)));
    // The owner plays the merge's receiving role, so a wrong owner is a role finding.
    assertEquals(List.of("ROLE_TARGET"), codes(b -> merge(b, CUSTOMER, DOMAIN)));
    assertEquals(
        List.of("DANGLING_REFERENCE"), codes(b -> packageImport(b, DOMAIN, UUID.randomUUID())));
  }

  @Test
  void redundantImportsAreWarnings() {
    var nested = UUID.randomUUID();
    var findings =
        added(
            b ->
                packageImport(
                    packageImport(
                        packageImport(
                            b.add(nested, DOMAIN, "Package", "name", "Pricing"), DOMAIN, DOMAIN),
                        nested,
                        DOMAIN),
                    COMPONENTS,
                    INTERFACES));
    // A self import is an error (UML Namespace::cannot_import_self); an import of the enclosing
    // package and both imports of a package imported twice are redundant.
    assertEquals(
        List.of(
            "IMPORT_OF_IMPORTING_NAMESPACE",
            "REDUNDANT_PACKAGE_IMPORT",
            "REDUNDANT_PACKAGE_IMPORT",
            "REDUNDANT_PACKAGE_IMPORT"),
        codes(findings));
    var redundant =
        findings.stream().filter(f -> f.diagnostic().code().equals("REDUNDANT_PACKAGE_IMPORT"));
    assertTrue(redundant.allMatch(f -> f.diagnostic().severity() == Severity.WARNING));
    assertTrue(findings.stream().noneMatch(f -> f.category().blocksEdits()));
    // An import and an access of the same package are one too many (both are reported);
    // importing a nested package is not redundant.
    assertEquals(
        List.of("REDUNDANT_PACKAGE_IMPORT", "REDUNDANT_PACKAGE_IMPORT"),
        codes(
            b ->
                b.add(
                    UUID.randomUUID(),
                    INTERFACES,
                    "PackageImport",
                    "importedPackage",
                    DOMAIN,
                    "visibility",
                    "private")));
    assertEquals(
        List.of(),
        codes(
            b ->
                packageImport(
                    b.add(nested, DOMAIN, "Package", "name", "Pricing"), DOMAIN, nested)));
  }

  @Test
  void mergeCyclesAndMergesAlongContainmentAreErrors() {
    var findings = added(b -> merge(merge(b, DOMAIN, INTERFACES), INTERFACES, DOMAIN));
    assertFalse(findings.isEmpty());
    assertTrue(
        codes(findings).stream().allMatch("PACKAGE_MERGE_CYCLE"::equals),
        codes(findings).toString());
    assertTrue(findings.stream().allMatch(f -> f.diagnostic().severity() == Severity.ERROR));
    assertTrue(findings.stream().noneMatch(f -> f.category().blocksEdits()));
    assertTrue(codes(b -> merge(b, DOMAIN, DOMAIN)).contains("PACKAGE_MERGE_CYCLE"));

    var nested = UUID.randomUUID();
    UnaryOperator<UmlModels> inner = b -> b.add(nested, DOMAIN, "Package", "name", "Pricing");
    assertEquals(
        List.of("INVALID_PACKAGE_MERGE"), codes(b -> merge(inner.apply(b), nested, DOMAIN)));
    assertEquals(
        List.of("INVALID_PACKAGE_MERGE"), codes(b -> merge(inner.apply(b), DOMAIN, nested)));
    // Merging an unrelated package, once, is fine.
    assertEquals(List.of(), codes(b -> merge(b, REQUIREMENTS, DOMAIN)));
  }

  @Test
  void containmentChecksSurviveOwnershipCycles() {
    var a = UUID.randomUUID();
    var c = UUID.randomUUID();
    var findings =
        codes(
            b ->
                packageImport(
                    merge(
                        b.add(a, c, "Package", "name", "A").add(c, a, "Package", "name", "C"),
                        a,
                        DOMAIN),
                    c,
                    DOMAIN));
    assertTrue(findings.contains("OWNERSHIP_CYCLE"), findings.toString());
  }

  // ---- interactions ------------------------------------------------------------------------

  /** A message sent by {@code sender} among the fragments of {@code enclosing}, ordered by key. */
  static UmlModels message(
      UmlModels b, UUID id, UUID enclosing, String key, String sort, UUID sender, UUID receiver) {
    return b.add(
        id,
        sender,
        "Message",
        new OrderKey(key),
        "name",
        "m" + key,
        "messageSort",
        sort,
        "enclosing",
        enclosing,
        "receiver",
        receiver);
  }

  static UmlModels message(
      UmlModels b, UUID enclosing, String key, String sort, UUID sender, UUID receiver) {
    return message(b, UUID.randomUUID(), enclosing, key, sort, sender, receiver);
  }

  static UmlModels reorder(UmlModels b, UUID id, String key) {
    return b.put(shop().item(id).orElseThrow().withOrder(new OrderKey(key)));
  }

  static UmlModels enclose(UmlModels b, Snapshot s, UUID id, UUID enclosing) {
    return b.put(s.item(id).orElseThrow().with("enclosing", ref(enclosing)));
  }

  @Test
  void messageEndsAreLifelinesOfTheirInteraction() {
    var other = UUID.randomUUID();
    var clerk = UUID.randomUUID();
    var findings =
        added(
            b ->
                message(
                    b.add(other, DOMAIN, "Interaction", "name", "Refund")
                        .add(clerk, other, "Lifeline"),
                    PAID_OPERAND,
                    "z",
                    "asynchCall",
                    SERVICE_LIFELINE,
                    clerk));
    assertEquals(List.of("MESSAGE_OUT_OF_SCOPE"), codes(findings));
    // Wrong kinds are reference findings, not scope findings.
    assertEquals(
        List.of("REFERENCE_TARGET"),
        codes(b -> message(b, CHECKOUT, "z", "synchCall", SERVICE_LIFELINE, CHECKOUT)));
  }

  @Test
  void combinedFragmentsHaveTheirOperands() {
    assertEquals(
        List.of("COMBINED_FRAGMENT_WITHOUT_OPERAND"),
        codes(
            b ->
                b.add(
                    UUID.randomUUID(),
                    CHECKOUT,
                    "CombinedFragment",
                    new OrderKey("y"),
                    "interactionOperator",
                    "par")));
    var loop = UUID.randomUUID();
    var findings =
        added(
            b ->
                b.add(
                        loop,
                        CHECKOUT,
                        "CombinedFragment",
                        new OrderKey("y"),
                        "interactionOperator",
                        "loop")
                    .add(UUID.randomUUID(), loop, "InteractionOperand", new OrderKey("1"))
                    .add(UUID.randomUUID(), loop, "InteractionOperand", new OrderKey("2")));
    assertEquals(List.of("INVALID_OPERAND_COUNT"), codes(findings));
    assertEquals(Severity.ERROR, findings.getFirst().diagnostic().severity());
    // An alt fragment may have any number of operands.
    assertEquals(
        List.of(),
        codes(b -> b.add(UUID.randomUUID(), PAYMENT_ALT, "InteractionOperand", new OrderKey("3"))));
  }

  @Test
  void aCreatedLifelineTakesPartInNoEarlierMessage() {
    // The order is created after the alt fragment that confirms or deletes it.
    var findings = added(b -> reorder(b, CREATE, "z"));
    assertEquals(List.of("MESSAGE_BEFORE_CREATION", "MESSAGE_BEFORE_CREATION"), codes(findings));
    // A lifeline cannot create itself, and is created once.
    assertEquals(
        List.of("MESSAGE_BEFORE_CREATION"),
        codes(b -> message(b, CHECKOUT, "1", "createMessage", ORDER_LIFELINE, ORDER_LIFELINE)));
    assertEquals(
        List.of("MULTIPLE_CREATE_MESSAGES"),
        codes(b -> message(b, CHECKOUT, "z", "createMessage", SERVICE_LIFELINE, ORDER_LIFELINE)));
  }

  @Test
  void aDeletedLifelineTakesPartInNoLaterMessageOnEveryPath() {
    // The alt fragment may or may not delete the order: a later message to it is not an error.
    var later = UUID.randomUUID();
    UnaryOperator<UmlModels> laterMessage =
        b -> message(b, later, CHECKOUT, "z", "asynchCall", SERVICE_LIFELINE, ORDER_LIFELINE);
    assertEquals(List.of(), codes(laterMessage));
    // An alt may still take no operand at all, so even deleting in each operand is not definite.
    assertEquals(
        List.of(),
        codes(
            b ->
                message(
                    laterMessage.apply(b),
                    PAID_OPERAND,
                    "z",
                    "deleteMessage",
                    SERVICE_LIFELINE,
                    ORDER_LIFELINE)));
    // Deleting it outside the fragment is definite.
    var findings =
        added(
            b ->
                message(
                    laterMessage.apply(b),
                    CHECKOUT,
                    "y",
                    "deleteMessage",
                    SERVICE_LIFELINE,
                    ORDER_LIFELINE));
    assertEquals(List.of("MESSAGE_AFTER_DESTRUCTION"), codes(findings));
    assertTrue(findings.getFirst().diagnostic().ids().containsAll(List.of(later, ORDER_LIFELINE)));
    // Every parallel operand finishes before the continuation.
    var par = UUID.randomUUID();
    var first = UUID.randomUUID();
    assertEquals(
        List.of("MESSAGE_AFTER_DESTRUCTION"),
        codes(
            b ->
                message(
                    laterMessage.apply(
                        b.add(
                                par,
                                CHECKOUT,
                                "CombinedFragment",
                                new OrderKey("x"),
                                "interactionOperator",
                                "par")
                            .add(first, par, "InteractionOperand", new OrderKey("1"))),
                    first,
                    "1",
                    "deleteMessage",
                    SERVICE_LIFELINE,
                    ORDER_LIFELINE)));
  }

  /** The shop with its alt fragment turned parallel and its two operand messages swapped. */
  static Snapshot parallel() {
    var s = shop();
    var b =
        UmlModels.edit(s)
            .put(
                s.item(PAYMENT_ALT)
                    .orElseThrow()
                    .with("interactionOperator", new Value.Literal("par")));
    enclose(b, s, DELETE, PAID_OPERAND);
    enclose(b, s, CONFIRM, DECLINED_OPERAND);
    return b.build();
  }

  @Test
  void parallelLifetimesDoNotDependOnOperandDisplayOrder() {
    var parallel = parallel();
    assertEquals(List.of(), all(parallel));
    var first = parallel.item(PAID_OPERAND).orElseThrow();
    var second = parallel.item(DECLINED_OPERAND).orElseThrow();
    var swapped =
        UmlModels.edit(parallel)
            .put(first.withOrder(second.order()))
            .put(second.withOrder(first.order()))
            .build();
    assertEquals(List.of(), all(swapped));
    // All operands finish before the continuation; the deletion is then definite.
    assertEquals(
        List.of("MESSAGE_AFTER_DESTRUCTION"),
        codes(
            added(
                parallel,
                b -> message(b, CHECKOUT, "z", "asynchCall", SERVICE_LIFELINE, ORDER_LIFELINE))));
    // A create in another parallel operand may run before this operand's message.
    var withoutDelete = parallel.edit().removeItem(DELETE);
    for (var e : parallel.edges().values())
      if (e.itemId().equals(DELETE)) withoutDelete.removeView(e.id());
    var creating = UmlModels.edit(withoutDelete.build());
    enclose(creating, parallel, CREATE, PAID_OPERAND);
    assertEquals(List.of(), all(creating.build()));
  }

  @Test
  void alternativeRepliesEachSeeTheIncomingCall() {
    var s = shop();
    var branched =
        enclose(UmlModels.edit(s), s, STATUS, PAID_OPERAND)
            .add(
                UUID.randomUUID(),
                SERVICE_LIFELINE,
                "Message",
                new OrderKey("z"),
                "name",
                "other",
                "messageSort",
                "reply",
                "enclosing",
                DECLINED_OPERAND,
                "receiver",
                CUSTOMER_LIFELINE)
            .build();
    assertEquals(List.of(), all(branched));
    // Two replies on the same path still consume the call only once.
    var duplicate = UUID.randomUUID();
    var findings =
        added(
            branched,
            b ->
                message(
                    b, duplicate, PAID_OPERAND, "z", "reply", SERVICE_LIFELINE, CUSTOMER_LIFELINE));
    assertEquals(List.of("REPLY_WITHOUT_CALL"), codes(findings));
    assertEquals(List.of(CHECKOUT, duplicate), findings.getFirst().diagnostic().ids());
  }

  @Test
  void possibleCallsJoinAcrossAlternativesAndParallelOperands() {
    var call = UUID.randomUUID();
    var reply = UUID.randomUUID();
    var branched =
        message(
                message(
                    UmlModels.edit(shop()),
                    call,
                    PAID_OPERAND,
                    "z",
                    "synchCall",
                    SERVICE_LIFELINE,
                    GATEWAY_LIFELINE),
                reply,
                CHECKOUT,
                "y",
                "reply",
                GATEWAY_LIFELINE,
                SERVICE_LIFELINE)
            .build();
    assertEquals(List.of(), all(branched));
    var second = UUID.randomUUID();
    var findings =
        added(
            branched,
            b -> message(b, second, CHECKOUT, "z", "reply", GATEWAY_LIFELINE, SERVICE_LIFELINE));
    assertEquals(List.of("REPLY_WITHOUT_CALL"), codes(findings));
    assertEquals(List.of(CHECKOUT, second), findings.getFirst().diagnostic().ids());
    // Sibling parallel calls may precede a reply, regardless of operand display order.
    var b =
        UmlModels.edit(branched)
            .put(
                branched
                    .item(PAYMENT_ALT)
                    .orElseThrow()
                    .with("interactionOperator", new Value.Literal("par")));
    enclose(b, branched, call, DECLINED_OPERAND);
    enclose(b, branched, reply, PAID_OPERAND);
    var parallel = b.build();
    assertEquals(List.of(), all(parallel));
  }

  @Test
  void repliesAnswerUnansweredSynchronousCalls() {
    // A second answer to the customer's call is a warning.
    var findings =
        added(b -> message(b, CHECKOUT, "z", "reply", SERVICE_LIFELINE, CUSTOMER_LIFELINE));
    assertEquals(List.of("REPLY_WITHOUT_CALL"), codes(findings));
    assertEquals(Severity.WARNING, findings.getFirst().diagnostic().severity());
    // Moved ahead of the call it answers, the final reply answers nothing.
    assertEquals(List.of("REPLY_WITHOUT_CALL"), codes(b -> reorder(b, STATUS, "4")));
    // Asynchronous calls expect no reply.
    assertEquals(
        List.of("REPLY_WITHOUT_CALL"),
        codes(b -> message(b, PAID_OPERAND, "z", "reply", ORDER_LIFELINE, SERVICE_LIFELINE)));
  }
}
