package dev.architect.profile.uml;

import static dev.architect.profile.uml.UmlModels.member;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.generic.Item;
import dev.architect.profiles.Finding;
import dev.architect.profiles.model.ForeignModels;
import dev.architect.profiles.model.ForeignRefs;
import dev.architect.profiles.model.ModelContext;
import dev.architect.profiles.model.Snapshot;
import dev.architect.testkit.Ids;
import dev.architect.validation.SnapshotValidator;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * A component refined in another model of the project (docs/projects.md): model B's white box
 * specializes model A's black-box component and wires A's ports to its own parts. The ports A's
 * component exposes, its own and inherited, are roles of B's component; A's internals (parts,
 * private ports) are not, and A's items are never B's children.
 */
class UmlForeignMembersTest {
  static final UUID A = Ids.of("spec:model");
  static final UUID B = Ids.of("impl:model");

  static UUID id(String label) {
    return Ids.of("spec:" + label);
  }

  /**
   * Model A: Payments, a component with the port api typed by IPay, a private port and an internal
   * part, specializing Base, whose port audit it inherits.
   */
  static final Snapshot SPEC =
      UmlModels.create(A, "System")
          .add(id("ipay"), A, "Interface", "name", "IPay")
          .add(id("base"), A, "Component", "name", "Base")
          .add(id("audit"), id("base"), "Port", "name", "audit", "type", id("ipay"))
          .add(id("payments"), A, "Component", "name", "Payments")
          .add(id("payments-base"), id("payments"), "Generalization", "general", id("base"))
          .add(id("api"), id("payments"), "Port", "name", "api", "type", id("ipay"))
          .add(
              id("secret"),
              id("payments"),
              "Port",
              "name",
              "secret",
              "type",
              id("ipay"),
              "visibility",
              "private")
          .add(id("engine-type"), A, "Component", "name", "Engine")
          .add(
              id("engine"),
              id("payments"),
              "Property",
              UmlStructureTest.FIRST,
              "name",
              "engine",
              "type",
              id("engine-type"),
              "aggregation",
              "composite")
          .build();

  static ForeignModels project() {
    return new ForeignModels() {
      @Override
      public Optional<Foreign> find(UUID item) {
        return SPEC.item(item).map(i -> new Foreign(A, "System", i));
      }

      @Override
      public List<Item> children(UUID owner) {
        return SPEC.children(owner);
      }
    };
  }

  /**
   * Model B: PaymentsImpl specializes A's Payments; its part ledger's port in delegates A's api and
   * the inherited audit. The reference table declares what B's items reference, as edits do.
   */
  static Snapshot impl(UUID... alsoDeclared) {
    var b =
        UmlModels.create(B, "Payments")
            .add(Ids.of("impl:impl"), B, "Component", "name", "PaymentsImpl")
            .add(
                Ids.of("impl:impl-spec"),
                Ids.of("impl:impl"),
                "Generalization",
                "general",
                id("payments"))
            .add(Ids.of("impl:ledger-type"), B, "Component", "name", "Ledger")
            .add(
                Ids.of("impl:in"),
                Ids.of("impl:ledger-type"),
                "Port",
                "name",
                "in",
                "type",
                id("ipay"))
            .add(
                Ids.of("impl:ledger"),
                Ids.of("impl:impl"),
                "Property",
                UmlStructureTest.FIRST,
                "name",
                "ledger",
                "type",
                Ids.of("impl:ledger-type"),
                "aggregation",
                "composite")
            .add(
                Ids.of("impl:api-in"),
                Ids.of("impl:impl"),
                "Connector",
                "ends",
                List.of(
                    member(Ids.of("impl:api-in-0"), "role", id("api")),
                    member(Ids.of("impl:api-in-1"), "role", Ids.of("impl:in"))))
            .add(
                Ids.of("impl:audit-in"),
                Ids.of("impl:impl"),
                "Connector",
                "ends",
                List.of(
                    member(Ids.of("impl:audit-in-0"), "role", id("audit")),
                    member(Ids.of("impl:audit-in-1"), "role", Ids.of("impl:in"))))
            .build();
    var table = new TreeMap<UUID, ForeignRefs.Entry>();
    var declared = new ArrayList<>(List.of(id("payments"), id("api"), id("audit"), id("ipay")));
    declared.addAll(List.of(alsoDeclared));
    for (var d : declared) {
      var item = SPEC.item(d).orElseThrow();
      table.put(d, new ForeignRefs.Entry(A, item.stereotype(), UmlModels.text(item, "name")));
    }
    return UmlModels.edit(b).put(ForeignRefs.with(b.item(B).orElseThrow(), table)).build();
  }

  static List<String> codes(List<Finding> findings) {
    return findings.stream().map(f -> f.diagnostic().code()).toList();
  }

  @Test
  void theSpecsExposedPortsAreRolesOfTheRefinement() {
    var lookup = ModelContext.of(impl(), project());
    var structure = UmlStructure.of(Uml.of(impl().environment(), lookup));
    var roles = structure.allRoles(Ids.of("impl:impl"));
    assertTrue(roles.contains(id("api")), "an own port of the foreign general");
    assertTrue(roles.contains(id("audit")), "a port the foreign general inherits");
    assertFalse(roles.contains(id("secret")), "a private port is not inherited");
    assertFalse(roles.contains(id("engine")), "an internal part is not exposed");
  }

  @Test
  void delegationsToTheSpecsPortsValidate() {
    var findings = new SnapshotValidator(project()).all(impl());
    assertFalse(codes(findings).contains("CONNECTOR_END_OUT_OF_SCOPE"), findings.toString());
    assertFalse(codes(findings).contains("CONNECTOR_INTERFACE_MISMATCH"), findings.toString());
    assertEquals(
        List.of(),
        findings.stream().filter(f -> f.diagnostic().isError()).toList(),
        findings.toString());
  }

  @Test
  void withoutTheSpecsModelTheDelegationsAreUnresolvedWarnings() {
    var findings = new SnapshotValidator().all(impl());
    assertEquals(
        List.of(),
        findings.stream().filter(f -> f.diagnostic().isError()).toList(),
        findings.toString());
    assertTrue(codes(findings).contains("UNRESOLVED_MODEL_REFERENCE"), findings.toString());
  }

  @Test
  void theSpecsItemsAreNeverChildrenOfTheReferencingModel() {
    var lookup = ModelContext.of(impl(), project());
    assertEquals(List.of(), lookup.children(id("payments")), "ownership stays per model");
    assertFalse(lookup.foreignChildren(id("payments")).isEmpty());
    // Nor are the internals reachable through UML's view of the foreign component.
    var uml = Uml.of(impl().environment(), lookup);
    assertEquals(
        List.of(),
        uml.children(id("payments"), "Property").stream()
            .filter(p -> p.id().equals(id("engine")))
            .toList());
  }

  @Test
  void anUnreferencedModelExposesNothing() {
    var b = UmlModels.create(B, "Payments").build();
    var withTable =
        UmlModels.edit(b)
            .put(
                ForeignRefs.with(
                    b.item(B).orElseThrow(),
                    new TreeMap<>(
                        Map.of(
                            id("payments"),
                            new ForeignRefs.Entry(
                                Ids.of("other model"),
                                SPEC.item(id("payments")).orElseThrow().stereotype(),
                                "Payments")))))
            .build();
    // The table names another model, so A's items are not B's to read.
    assertEquals(List.of(), ModelContext.of(withTable, project()).foreignChildren(id("payments")));
  }
}
