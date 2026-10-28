package dev.architect.profile.uml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.model.Snapshot;
import dev.architect.testkit.Ids;
import java.util.*;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/**
 * Milestone 4c evidence for UML clause 12 and the namespace rows of clause 7: element imports and
 * aliases (UB-S4), qualified names, members and visible members; profile applications, extensions
 * and required extensions, stereotype generalization and icons (UB-S3). The constraints are rules
 * or checks; the queries are {@link UmlNamespaces}.
 */
class UmlNamespacesTest {
  static final UUID MODEL = Ids.of("namespaces:model");

  private static UUID id(String label) {
    return Ids.of("namespaces:" + label);
  }

  /**
   * Sales imports Customer from Domain as Client and Domain's other public members by a package
   * import; a private class stays hidden. The Persistence profile, applied to the model, requires
   * «Entity» on classes.
   */
  static UmlModels base() {
    return UmlModels.create(MODEL, "Shop")
        .add(id("domain"), MODEL, "Package", "name", "Domain")
        .add(id("customer"), id("domain"), "Class", "name", "Customer")
        .add(id("order"), id("domain"), "Class", "name", "Order")
        .add(id("secret"), id("domain"), "Class", "name", "Secret", "visibility", "private")
        .add(id("sales"), MODEL, "Package", "name", "Sales")
        .add(
            id("client"),
            id("sales"),
            "ElementImport",
            "importedElement",
            id("customer"),
            "alias",
            "Client")
        .add(id("sales-domain"), id("sales"), "PackageImport", "importedPackage", id("domain"));
  }

  /** The base model with a profile whose «Entity» is required on classes, applied to the model. */
  static UmlModels profiled(boolean required) {
    var b = base().add(id("persistence"), MODEL, "Profile", "name", "Persistence");
    b.stereotype(id("entity"), id("persistence"), "Entity", "Class");
    if (required)
      b.put(with(b.build(), UmlModels.extension(id("entity"), "Class"), "isRequired", true));
    return b.add(id("apply"), MODEL, "ProfileApplication", "appliedProfile", id("persistence"));
  }

  static List<String> codes(Snapshot s) {
    return UmlFamilyRulesTest.codes(UmlValidationTest.findings(s));
  }

  /** The codes an edit adds to a fresh model from {@code before}. */
  static List<String> added(Supplier<UmlModels> before, UnaryOperator<UmlModels> edit) {
    var after = new ArrayList<>(codes(edit.apply(before.get()).build()));
    for (var code : codes(before.get().build())) after.remove(code);
    return after;
  }

  static Value value(Snapshot s, UUID item, String key) {
    var i = s.item(item).orElseThrow();
    return s.environment().value(s, i, key).orElse(null);
  }

  /** {@code id}'s item with one more value. */
  static Item with(Snapshot s, UUID id, String key, Object v) {
    var i = s.item(id).orElseThrow();
    var values = new TreeMap<>(i.values());
    values.put(key, UmlModels.value(key, v));
    return new Item(
        i.id(), i.ownerId(), i.ownerRole(), i.order(), i.stereotype(), values, i.extensions());
  }

  private static List<UUID> ids(List<Item> items) {
    return items.stream().map(Item::id).toList();
  }

  @Test
  void theBaseModelHasNoFindings() {
    assertEquals(List.of(), codes(base().build()));
    assertEquals(List.of(), codes(profiled(false).build()));
  }

  @Test
  void importsMakeMembersByAliasOrName() {
    var s = base().build();
    var uml = Uml.of(s.environment(), s);
    var ns = UmlNamespaces.of(uml);
    var customer = s.item(id("customer")).orElseThrow();
    var order = s.item(id("order")).orElseThrow();
    var secret = s.item(id("secret")).orElseThrow();
    assertEquals(new Text("Shop::Domain::Customer"), value(s, id("customer"), "qualifiedName"));
    assertEquals(Optional.of("Shop::Domain::Customer"), ns.qualifiedName(customer));
    assertEquals(
        List.of(id("domain"), MODEL), ids(ns.allNamespaces(customer)), "nearest namespace first");
    assertEquals(List.of(id("domain"), MODEL), ids(ns.allOwningPackages(customer)));
    // Package::visibleMembers: a private member is not made visible.
    assertEquals(
        Set.of(id("customer"), id("order")), new HashSet<>(ids(ns.visibleMembers(id("domain")))));
    assertFalse(ns.makesVisible(id("domain"), secret));
    // The element import names Customer Client; the package import adds Order by name.
    assertEquals(Set.of("Client"), ns.namesOfMember(id("sales"), customer));
    assertEquals(Set.of("Order"), ns.namesOfMember(id("sales"), order));
    assertEquals(
        Set.of(id("customer"), id("order")), new HashSet<>(ids(ns.importedMembers(id("sales")))));
    assertTrue(ns.members(id("sales")).containsAll(List.of(customer, order)));
    assertTrue(ns.membersAreDistinguishable(id("sales")));
    assertEquals(new Text("«import» Client"), value(s, id("client"), "label"));
    assertEquals(List.of(), ns.clientDependencies(customer));
    assertEquals(Set.of(id("domain"), id("sales")), new HashSet<>(ids(ns.nestedPackages(MODEL))));
    assertEquals(MODEL, ns.nestingPackage(s.item(id("domain")).orElseThrow()).id());
    assertEquals(
        Set.of(id("customer"), id("order"), id("secret")),
        new HashSet<>(ids(ns.ownedTypes(id("domain")))));
    assertFalse(UmlNamespaces.mustBeOwned(s.item(id("domain")).orElseThrow()));
  }

  @Test
  void collidingImportsAreExcluded() {
    // An owned Order hides the imported one; two imports named Client collide with each other.
    var s =
        base()
            .add(id("own-order"), id("sales"), "Class", "name", "Order")
            .add(
                id("client2"),
                id("sales"),
                "ElementImport",
                "importedElement",
                id("order"),
                "alias",
                "Client")
            .build();
    var ns = UmlNamespaces.of(Uml.of(s.environment(), s));
    assertEquals(List.of(), ns.importedMembers(id("sales")));
    assertEquals(
        List.of("MEMBERS_NOT_DISTINGUISHABLE"),
        added(
            UmlNamespacesTest::base,
            b ->
                b.add(id("clash"), id("sales"), "Component", "name", "Client")
                    .add(id("clash-base"), id("sales"), "Class", "name", "Client")));
  }

  @Test
  void importRulesFollowUml() {
    // ElementImport::imported_element_is_public, Namespace::cannot_import_ownedMembers and
    // cannot_import_self.
    assertEquals(
        List.of("ELEMENT_IMPORT_NOT_PUBLIC"),
        added(
            UmlNamespacesTest::base,
            b ->
                b.add(
                    id("hidden"), id("sales"), "ElementImport", "importedElement", id("secret"))));
    assertEquals(
        List.of("ELEMENT_IMPORT_OF_OWNED_MEMBER"),
        added(
            UmlNamespacesTest::base,
            b -> b.add(id("own"), id("domain"), "ElementImport", "importedElement", id("order"))));
    assertEquals(
        List.of("IMPORT_OF_IMPORTING_NAMESPACE"),
        added(
            UmlNamespacesTest::base,
            b -> b.add(id("self"), id("sales"), "ElementImport", "importedElement", id("sales"))));
    // NamedElement::visibility_needs_ownership: a property is no namespace.
    assertEquals(
        List.of("VISIBILITY_WITHOUT_NAMESPACE"),
        added(
            UmlNamespacesTest::base,
            b ->
                b.add(id("attr"), id("customer"), "Property", UmlMetamodelTest.FIRST, "name", "x")
                    .add(
                        id("dep"),
                        id("attr"),
                        "Dependency",
                        "supplier",
                        id("order"),
                        "visibility",
                        "private")));
    // Package::elements_public_or_private.
    assertEquals(
        List.of("PACKAGED_ELEMENT_VISIBILITY"),
        added(
            UmlNamespacesTest::base,
            b -> b.add(id("prot"), id("domain"), "Class", "name", "P", "visibility", "protected")));
  }

  @Test
  void profilesAreAppliedAndRequiredExtensionsEnforced() {
    var s = profiled(true).build();
    var ns = UmlNamespaces.of(Uml.of(s.environment(), s));
    var customer = s.item(id("customer")).orElseThrow();
    assertEquals(Set.of(id("persistence")), ns.appliedProfiles(customer));
    assertEquals(List.of(id("entity")), ids(ns.allApplicableStereotypes(id("persistence"))));
    assertEquals(id("persistence"), ns.containingProfile(s.item(id("entity")).orElseThrow()).id());
    assertEquals(
        new Many(List.of(new Text("Class {required}"))), value(s, id("entity"), "metaclasses"));
    assertEquals(new Text("«apply»"), value(s, id("apply"), "label"));
    // Every class of the model must be an «Entity»: three in Domain, none applied.
    assertEquals(
        List.of(
            "REQUIRED_STEREOTYPE_MISSING",
            "REQUIRED_STEREOTYPE_MISSING",
            "REQUIRED_STEREOTYPE_MISSING"),
        codes(s));
    // An application of a specialization satisfies the requirement.
    var sub =
        profiled(true)
            .stereotype(id("audited"), id("persistence"), "Audited")
            .add(id("audited-entity"), id("audited"), "Generalization", "general", id("entity"));
    for (var c : List.of("customer", "order", "secret"))
      sub.add(id(c + "-a"), id(c), "StereotypeApplication", "stereotype", id("audited"));
    assertEquals(List.of(), codes(sub.build()));
    // Without the application the stereotype's profile is not applied.
    var applied =
        profiled(false)
            .add(
                id("customer-a"),
                id("customer"),
                "StereotypeApplication",
                "stereotype",
                id("entity"));
    assertEquals(List.of(), codes(applied.build()));
    assertEquals(
        List.of("PROFILE_NOT_APPLIED"),
        added(
            () ->
                base()
                    .add(id("persistence"), MODEL, "Profile", "name", "Persistence")
                    .stereotype(id("entity"), id("persistence"), "Entity", "Class"),
            b ->
                b.add(
                    id("customer-a"),
                    id("customer"),
                    "StereotypeApplication",
                    "stereotype",
                    id("entity"))));
  }

  @Test
  void stereotypesFollowUml() {
    // Stereotype::generalize: stereotypes specialize stereotypes only.
    assertEquals(
        List.of("STEREOTYPE_GENERALIZATION"),
        added(
            () -> profiled(false),
            m ->
                m.add(id("entity-order"), id("entity"), "Generalization", "general", id("order"))));
    // Stereotype::binaryAssociationsOnly.
    assertEquals(
        List.of("STEREOTYPE_ASSOCIATION_NOT_BINARY"),
        added(
            () -> profiled(false),
            m -> m.add(id("trio"), id("entity"), "Association", "ends", threeEnds())));
    // Stereotype::name_not_clash.
    assertEquals(
        List.of("STEREOTYPE_NAME_CLASH"),
        added(
            () -> profiled(false),
            m -> m.stereotype(id("iface"), id("persistence"), "Interface", "Class")));
    // An extension inherited from a general stereotype makes the special one applicable.
    var s =
        profiled(false)
            .stereotype(id("audited"), id("persistence"), "Audited")
            .add(id("audited-entity"), id("audited"), "Generalization", "general", id("entity"))
            .add(id("order-a"), id("order"), "StereotypeApplication", "stereotype", id("audited"))
            .build();
    assertEquals(List.of(), codes(s));
    // An extension of an abstract metaclass extends its specializations.
    var classifiers =
        profiled(false)
            .stereotype(id("named"), id("persistence"), "Named", "Classifier")
            .add(id("order-n"), id("order"), "StereotypeApplication", "stereotype", id("named"));
    assertEquals(List.of(), codes(classifiers.build()));
    assertEquals(
        List.of("STEREOTYPE_NOT_APPLICABLE"),
        codes(
            classifiers
                .add(
                    id("domain-n"),
                    id("domain"),
                    "StereotypeApplication",
                    "stereotype",
                    id("named"))
                .build()));
    // Icons are images of the stereotype.
    var icon = UmlModels.member(UUID.randomUUID(), "format", "SVG", "location", "icons/entity.svg");
    var withIcon =
        profiled(false)
            .put(with(profiled(false).build(), id("entity"), "icons", List.of(icon)))
            .build();
    assertEquals(List.of(), codes(withIcon));
  }

  /** Three plain ends; the first is typed by the owning stereotype. */
  private static List<Struct> threeEnds() {
    var out = new ArrayList<Struct>();
    out.add(
        UmlModels.member(
            UUID.randomUUID(), "multiplicity", "1", "aggregation", "none", "navigable", false));
    for (var t : List.of("customer", "order"))
      out.add(
          UmlModels.member(
              UUID.randomUUID(),
              "type",
              id(t),
              "multiplicity",
              "1",
              "aggregation",
              "none",
              "navigable",
              false));
    return out;
  }
}
