package dev.architect.commands;

import static dev.architect.testkit.ShopModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.*;
import dev.architect.storage.*;
import dev.architect.testkit.*;
import dev.architect.validation.ModelValidator;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/** Profiles, stereotypes, tag definitions and stereotype applications (ADR 0008 §5). */
class ProfileCommandsTest {
  @TempDir Path temp;
  ModelEditor editor;

  @BeforeEach
  void setUp() {
    editor = new ModelEditor(ShopModel.snapshot(), Ids.seeded(13), 100);
  }

  ModelSnapshot snapshot() {
    return editor.state().snapshot();
  }

  String rejection(Command... commands) {
    var before = editor.state();
    var e = assertThrows(CommandException.class, () -> editor.execute("test", List.of(commands)));
    assertSame(before, editor.state(), "a rejected transaction must not change the state");
    return e.code();
  }

  UUID create(ElementKind kind, UUID owner, Map<String, Object> properties) {
    return editor
        .execute(new CreateElement(null, kind, owner, properties, null))
        .created()
        .getFirst();
  }

  UUID apply(UUID element, UUID stereotype) {
    return create(ElementKind.STEREOTYPE_APPLICATION, element, Map.of("stereotypeId", stereotype));
  }

  static String tag(UUID tagId) {
    return ElementProperties.tagValueProperty(tagId);
  }

  Set<String> semanticCodes() {
    var codes = new TreeSet<String>();
    for (var d : ModelValidator.validateSemantics(snapshot())) codes.add(d.code());
    return codes;
  }

  @Test
  void profilesStereotypesTagDefinitionsAndApplicationsAreCreatedUnderValidOwners() {
    var profileId = create(ElementKind.PROFILE, DOMAIN, Map.of("name", "Messaging"));
    assertEquals(
        new UmlProfile(profileId, DOMAIN, "Messaging", Visibility.PUBLIC, "", Extensions.NONE),
        snapshot().elements().get(profileId));
    var stereotypeId =
        create(
            ElementKind.STEREOTYPE,
            profileId,
            Map.of(
                "name",
                "Queue",
                "metaclasses",
                Set.of(ElementKind.COMPONENT, ElementKind.INTERFACE)));
    var stereotype = (UmlStereotype) snapshot().elements().get(stereotypeId);
    assertEquals(Set.of(ElementKind.COMPONENT, ElementKind.INTERFACE), stereotype.metaclasses());
    var bare = create(ElementKind.STEREOTYPE, profileId, Map.of("name", "Bare"));
    assertEquals(Set.of(), ((UmlStereotype) snapshot().elements().get(bare)).metaclasses());
    var depth =
        create(ElementKind.ATTRIBUTE, stereotypeId, Map.of("name", "depth", "typeId", DECIMAL));
    var applicationId =
        create(
            ElementKind.STEREOTYPE_APPLICATION,
            I_PAYMENTS,
            Map.of("stereotypeId", stereotypeId, tag(depth), "100"));
    assertEquals(
        new StereotypeApplication(
            applicationId, I_PAYMENTS, stereotypeId, Map.of(depth, "100"), "", Extensions.NONE),
        snapshot().elements().get(applicationId));

    assertEquals(
        "INVALID_OWNER_KIND",
        rejection(CreateElement.named(ElementKind.PROFILE, ORDER, "In a class")));
    assertEquals(
        "INVALID_OWNER_KIND",
        rejection(CreateElement.named(ElementKind.STEREOTYPE, DOMAIN, "Outside a profile")));
    assertEquals(
        "INVALID_OWNER_KIND",
        rejection(
            new CreateElement(
                null,
                ElementKind.STEREOTYPE_APPLICATION,
                ENTITY,
                Map.of("stereotypeId", ENTITY),
                null)));
    assertEquals(
        "MISSING_PROPERTY",
        rejection(
            new CreateElement(null, ElementKind.STEREOTYPE_APPLICATION, ORDER, Map.of(), null)));
    assertEquals(
        "INVALID_REFERENCE_KIND",
        rejection(
            new CreateElement(
                null,
                ElementKind.STEREOTYPE_APPLICATION,
                ORDER,
                Map.of("stereotypeId", PROFILE),
                null)));
    // Stereotypes cannot extend profile content; tag definitions are typed by primitive types.
    assertEquals(
        "INVALID_VALUE",
        rejection(new SetProperty(stereotypeId, "metaclasses", Set.of(ElementKind.STEREOTYPE))));
    assertEquals(
        "INVALID_REFERENCE_KIND",
        rejection(
            new CreateElement(
                null,
                ElementKind.ATTRIBUTE,
                stereotypeId,
                Map.of("name", "order", "typeId", ORDER),
                null)));
    assertEquals(
        "UNKNOWN_PROPERTY",
        rejection(
            new CreateElement(
                null,
                ElementKind.STEREOTYPE_APPLICATION,
                ORDER,
                Map.of("stereotypeId", ENTITY, "name", "x"),
                null)));
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void taggedValuesAreSetAndRemovedPerTagDefinitionOfTheAppliedStereotype() {
    editor.execute(new SetProperty(ORDER_ENTITY, tag(AUDITED_TAG), "true"));
    editor.execute(new SetProperty(ORDER_ENTITY, tag(TABLE_TAG), "orders_v2"));
    var application = (StereotypeApplication) snapshot().elements().get(ORDER_ENTITY);
    assertEquals(Map.of(TABLE_TAG, "orders_v2", AUDITED_TAG, "true"), application.values());
    assertEquals("true", ElementProperties.get(application, tag(AUDITED_TAG)));
    editor.execute(new SetProperty(ORDER_ENTITY, tag(AUDITED_TAG), null));
    assertNull(ElementProperties.get(snapshot().elements().get(ORDER_ENTITY), tag(AUDITED_TAG)));

    // A value must belong to a tag definition of the applied stereotype.
    var other = create(ElementKind.STEREOTYPE, PROFILE, Map.of("name", "Cached"));
    var ttl = create(ElementKind.ATTRIBUTE, other, Map.of("name", "ttl", "typeId", DECIMAL));
    assertEquals(
        "TAG_DEFINITION_OUT_OF_SCOPE", rejection(new SetProperty(ORDER_ENTITY, tag(ttl), "60")));
    assertEquals(
        "NOT_FOUND", rejection(new SetProperty(ORDER_ENTITY, tag(UUID.randomUUID()), "60")));
    assertEquals(
        "INVALID_REFERENCE_KIND", rejection(new SetProperty(ORDER_ENTITY, tag(ORDER), "60")));
    // Edits that would strand a value are refused: moving its tag definition away, or switching
    // the application to another stereotype while it has values.
    assertEquals("TAG_DEFINITION_OUT_OF_SCOPE", rejection(Move.to(TABLE_TAG, other)));
    assertEquals(
        "TAG_DEFINITION_OUT_OF_SCOPE",
        rejection(new SetProperty(ORDER_ENTITY, "stereotypeId", other)));
    assertEquals("INVALID_VALUE", rejection(new SetProperty(ORDER_ENTITY, tag(TABLE_TAG), "a\r")));
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  @Test
  void stereotypeRulesAreSemanticAndNeverBlockEditing() {
    // Applying to a kind the stereotype does not extend, applying twice and a mistyped Boolean
    // are reported, not refused, so that a user can repair them in any order.
    var misplaced = apply(I_ORDERS, ENTITY);
    var twice = apply(ORDER, ENTITY);
    editor.execute(new SetProperty(ORDER_ENTITY, tag(AUDITED_TAG), "yes"));
    assertEquals(
        Set.of(
            "STEREOTYPE_NOT_APPLICABLE", "DUPLICATE_STEREOTYPE_APPLICATION", "INVALID_TAG_VALUE"),
        semanticCodes());
    editor.execute(
        new SetProperty(ENTITY, "metaclasses", Set.of(ElementKind.CLASS, ElementKind.INTERFACE)));
    editor.execute(Delete.of(twice));
    editor.execute(new SetProperty(ORDER_ENTITY, tag(AUDITED_TAG), "false"));
    assertEquals(Set.of(), semanticCodes());
    assertTrue(snapshot().elements().containsKey(misplaced));
  }

  @Test
  void deletingStereotypesDeletesTheirApplicationsAndDeletingTagsRemovesTheirValues() {
    var impact = editor.previewDelete(List.of(TABLE_TAG));
    assertEquals(Set.of(TABLE_TAG), impact.elements(), "the application survives");
    assertEquals(
        List.of(new ModelIndex.Usage(ORDER_ENTITY, tag(TABLE_TAG))), impact.clearedReferences());
    editor.execute(Delete.of(TABLE_TAG));
    assertEquals(
        Map.of(), ((StereotypeApplication) snapshot().elements().get(ORDER_ENTITY)).values());
    editor.undo();

    impact = editor.previewDelete(List.of(PROFILE));
    assertEquals(Set.of(PROFILE, ENTITY, TABLE_TAG, AUDITED_TAG, ORDER_ENTITY), impact.elements());
    editor.execute(Delete.of(PROFILE));
    assertTrue(snapshot().elements().containsKey(ORDER), "stereotyped elements survive");
    assertFalse(snapshot().elements().containsKey(ORDER_ENTITY));
    assertEquals(List.of(), editor.state().structuralDiagnostics());
    editor.undo();
    assertEquals(ShopModel.snapshot().elements(), snapshot().elements());

    // Deleting the stereotyped element deletes its applications as owned children.
    assertTrue(editor.previewDelete(List.of(ORDER)).elements().contains(ORDER_ENTITY));
  }

  @Test
  void duplicatingKeepsOrRemapsStereotypesAndTagsWithTheCopy() {
    // A copied class keeps its stereotype and values.
    var orderCopy = UUID.randomUUID();
    editor.execute(new Duplicate(ORDER, DOMAIN, orderCopy));
    var copied = applicationsOf(orderCopy);
    assertEquals(1, copied.size());
    assertEquals(ENTITY, copied.getFirst().stereotypeId());
    assertEquals(Map.of(TABLE_TAG, "orders"), copied.getFirst().values());

    // A copied package with its own profile remaps the stereotype and the tag keys to the copies.
    var pkg = create(ElementKind.PACKAGE, MODEL, Map.of("name", "Billing"));
    var profile = create(ElementKind.PROFILE, pkg, Map.of("name", "Billing profile"));
    var stereotype =
        create(
            ElementKind.STEREOTYPE,
            profile,
            Map.of("name", "Ledger", "metaclasses", Set.of(ElementKind.CLASS)));
    var code = create(ElementKind.ATTRIBUTE, stereotype, Map.of("name", "code", "typeId", TEXT));
    var invoice = create(ElementKind.CLASS, pkg, Map.of("name", "Invoice"));
    create(
        ElementKind.STEREOTYPE_APPLICATION,
        invoice,
        Map.of("stereotypeId", stereotype, tag(code), "INV"));
    var pkgCopy = UUID.randomUUID();
    editor.execute(new Duplicate(pkg, MODEL, pkgCopy));
    var invoiceCopy = childNamed(pkgCopy, "Invoice");
    var stereotypeCopy = childNamed(childNamed(pkgCopy, "Billing profile"), "Ledger");
    var codeCopy = childNamed(stereotypeCopy, "code");
    var remapped = applicationsOf(invoiceCopy).getFirst();
    assertEquals(stereotypeCopy, remapped.stereotypeId());
    assertEquals(Map.of(codeCopy, "INV"), remapped.values());
    assertEquals(List.of(), editor.state().structuralDiagnostics());
  }

  private List<StereotypeApplication> applicationsOf(UUID owner) {
    return snapshot().elements().values().stream()
        .filter(e -> e instanceof StereotypeApplication && e.ownerId().equals(owner))
        .map(StereotypeApplication.class::cast)
        .toList();
  }

  private UUID childNamed(UUID owner, String name) {
    return snapshot().elements().values().stream()
        .filter(e -> owner.equals(e.ownerId()) && e.label().equals(name))
        .map(Element::id)
        .findFirst()
        .orElseThrow();
  }

  @Test
  void stereotypingWritesOnlyApplicationFilesAndReloadsUnchanged() throws Exception {
    var dir = temp.resolve("shop");
    try (var store = ModelStore.create(dir, MODEL, "Shop")) {
      store.save(ShopModel.snapshot());
    }
    UUID application;
    try (var session = ModelSession.open(dir, Ids.seeded(5), 100)) {
      var before = DirectoryContents.read(dir);
      session.execute(
          new SetProperty(ENTITY, "metaclasses", Set.of(ElementKind.CLASS, ElementKind.INTERFACE)));
      application =
          session
              .execute(
                  new CreateElement(
                      null,
                      ElementKind.STEREOTYPE_APPLICATION,
                      I_ORDERS,
                      Map.of("stereotypeId", ENTITY, tag(TABLE_TAG), "line 1\nline 2"),
                      null))
              .created()
              .getFirst();
      session.execute(new SetProperty(ORDER_ENTITY, tag(AUDITED_TAG), "true"));
      session.save();
      var changed = DirectoryContents.changedPaths(before, DirectoryContents.read(dir));
      assertEquals(
          Set.of(
              ModelLayout.element(ENTITY),
              ModelLayout.element(application),
              ModelLayout.element(ORDER_ENTITY)),
          Set.copyOf(changed),
          "the stereotyped elements' own records are untouched");
    }
    var reloaded = ModelReader.load(dir);
    assertEquals(List.of(), reloaded.diagnostics());
    assertEquals(
        Map.of(TABLE_TAG, "line 1\nline 2"),
        ((StereotypeApplication) reloaded.snapshot().elements().get(application)).values());
  }
}
