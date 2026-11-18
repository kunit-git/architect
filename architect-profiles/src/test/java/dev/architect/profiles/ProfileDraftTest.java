package dev.architect.profiles;

import static dev.architect.profiles.Fixtures.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Version;
import dev.architect.model.json.JsonValue.JsonObject;
import dev.architect.profiles.ProfileEdit.*;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Editing a released profile into its next version (docs/profile-editing.md). */
class ProfileDraftTest {
  @TempDir Path temp;

  final ProfilePackage base = ProfilePackage.read(SERVICES_DIR).profilePackage();
  final ProfileDraft draft = ProfileDraft.of(base);

  ProfileDraft.Checked check(ProfileDraft d) {
    return d.check(Repository.empty(), Capabilities.none());
  }

  static JsonObject object(String singleQuoted) {
    return (JsonObject) parse(singleQuoted);
  }

  @Test
  void aFreshDraftHasTheReleasedFilesAndNothingToPublish() {
    assertFalse(draft.changed());
    assertEquals(base.paths(), draft.files().keySet());
    assertEquals(Version.parse("1.0.0"), draft.version());
    assertTrue(draft.ids(Kind.STEREOTYPE).containsAll(List.of("Service", "Team", "DependsOn")));
    var checked = check(draft);
    assertFalse(checked.ok());
    assertEquals(List.of("NO_CHANGE " + base.key()), errors(checked.problems()));
  }

  @Test
  void aNewOptionalAttributeIsAdditiveAndNeedsTheNextMinorVersion() {
    var edited =
        draft.apply(
            new PutProperty(
                "Service", object("{'key': 'sla', 'label': 'SLA (%)', 'type': 'decimal'}")));
    var checked = check(edited);
    assertEquals(
        List.of("VERSION_NOT_RAISED " + SERVICES + "@1.0.0/profile.json#/packageVersion"),
        errors(checked.problems()));
    assertEquals(ProfileDiff.Impact.ADDITIVE, checked.impact());
    assertEquals(Version.parse("1.1.0"), edited.next(checked.impact()));

    var next = edited.apply(new SetVersion(edited.next(checked.impact())));
    checked = check(next);
    assertTrue(checked.ok(), checked.problems().toString());
    var env = checked.compiled().environment();
    assertTrue(
        env.property(new StereotypeId(SERVICES, "ExternalService"), "sla").isPresent(),
        "subtypes inherit the new attribute");
    assertEquals(
        List.of("ADDITIVE ADDED PROPERTY " + SERVICES + ":Service.sla: 0..1"),
        checked.diff().changes().stream()
            .filter(c -> c.subject() == ProfileDiff.Subject.PROPERTY)
            .map(Object::toString)
            .toList());
    // The released version is untouched; drafts are values.
    assertFalse(draft.changed());
    assertTrue(
        base.bytes("stereotypes/service.json").map(String::new).orElseThrow().indexOf("sla") < 0);
  }

  @Test
  void aNewConnectorIsAStereotypeANotationAndAPresentationOnTheDiagram() throws Exception {
    var map = draft.definition(Kind.DIAGRAM, "ServiceMap").orElseThrow();
    var presentations =
        new ArrayList<>(
            ((dev.architect.model.json.JsonValue.JsonArray) map.members().get("presentations"))
                .elements());
    presentations.add(new dev.architect.model.json.JsonValue.JsonString("Calls.line"));
    var members = new LinkedHashMap<>(map.members());
    members.put("presentations", new dev.architect.model.json.JsonValue.JsonArray(presentations));
    var edited =
        draft.apply(
            List.of(
                new Put(
                    Kind.STEREOTYPE,
                    object(
                        "{'id': 'Calls', 'label': 'Calls', 'properties': [{'key': 'target',"
                            + " 'label': 'Target', 'multiplicity': '1', 'type': {'reference':"
                            + " ['Service'], 'onDelete': 'cascade'}}], 'roles': [{'id': 'caller',"
                            + " 'owner': ['Service']}, {'id': 'target', 'property': 'target'}]}")),
                new Put(
                    Kind.NOTATION,
                    object(
                        "{'id': 'Calls.line', 'for': 'Calls', 'kind': 'edge', 'source': 'caller',"
                            + " 'target': 'target', 'line': 'solid', 'targetEnd': 'open-arrow'}")),
                new Put(Kind.DIAGRAM, new JsonObject(members)),
                new SetVersion(Version.parse("1.1.0"))));
    assertTrue(edited.files().containsKey("stereotypes/calls.json"));
    assertTrue(edited.files().containsKey("notation/calls-line.json"));
    var checked = check(edited);
    assertTrue(checked.ok(), checked.problems().toString());
    var env = checked.compiled().environment();
    assertTrue(env.isConnection(new StereotypeId(SERVICES, "Calls")));
    assertEquals(ProfileDiff.Impact.ADDITIVE, checked.impact());

    // The draft is an ordinary package folder.
    var dir = temp.resolve("services-1.1.0");
    edited.write(dir);
    var loaded = Profiles.load(dir, List.of(), Capabilities.none());
    assertEquals(List.of(), loaded.problems());
    assertEquals(checked.compiled().profilePackage().digest(), loaded.profilePackage().digest());
  }

  @Test
  void removingAnAttributeIsBreakingAndRemovingAUsedStereotypeDoesNotCompile() {
    var removed = draft.apply(new RemoveProperty("Service", "consumes"));
    var checked = check(removed);
    assertEquals(ProfileDiff.Impact.BREAKING, checked.impact());
    assertEquals(Version.parse("2.0.0"), removed.next(checked.impact()));

    var gone =
        draft.apply(
            List.of(new Remove(Kind.STEREOTYPE, "Team"), new SetVersion(Version.parse("2.0.0"))));
    assertFalse(gone.files().containsKey("stereotypes/team.json"));
    assertFalse(new String(gone.files().get("profile.json")).contains("team.json"));
    var broken = check(gone);
    assertFalse(broken.ok());
    assertNull(broken.diff());
    assertFalse(errors(broken.problems()).isEmpty());
  }

  @Test
  void editsAreReadFromJsonAndBadEditsAreRefused() throws Exception {
    var edits =
        ProfileEdit.parse(
            parse(
                "{'edits': [{'op': 'setVersion', 'version': '1.2.0'}, {'op': 'putProperty',"
                    + " 'stereotype': 'Team', 'property': {'key': 'slack', 'type': 'text'}},"
                    + " {'op': 'removeProperty', 'stereotype': 'Service', 'key': 'consumes'},"
                    + " {'op': 'put', 'kind': 'rule', 'definition': {'code': 'X'}},"
                    + " {'op': 'remove', 'kind': 'rule', 'id': 'X'}]}"));
    assertEquals(5, edits.size());
    assertInstanceOf(SetVersion.class, edits.getFirst());
    var edited = draft.apply(edits);
    assertEquals(Version.parse("1.2.0"), edited.version());
    assertEquals(draft.ids(Kind.RULE), edited.ids(Kind.RULE), "the rule was added and removed");

    assertEquals(
        "INVALID_EDIT",
        assertThrows(
                ProfileEditException.class, () -> ProfileEdit.parse(parse("[{'op': 'rename'}]")))
            .code());
    assertEquals(
        "INVALID_EDIT",
        assertThrows(
                ProfileEditException.class,
                () ->
                    ProfileEdit.parse(parse("[{'op': 'put', 'kind': 'widget', 'definition': {}}]")))
            .code());
    assertEquals(
        "NOT_FOUND",
        assertThrows(
                ProfileEditException.class,
                () -> draft.apply(new RemoveProperty("Service", "nope")))
            .code());
    assertEquals(
        "NOT_FOUND",
        assertThrows(
                ProfileEditException.class,
                () -> draft.apply(new PutProperty("Nope", object("{'key': 'x', 'type': 'text'}"))))
            .code());
    assertEquals(
        "INVALID_EDIT",
        assertThrows(
                ProfileEditException.class,
                () -> draft.apply(new Put(Kind.STEREOTYPE, object("{'label': 'No id'}"))))
            .code());

    var bundled =
        ProfilePackage.of(
                base.paths().stream()
                    .collect(
                        java.util.stream.Collectors.toMap(
                            p -> p, p -> base.bytes(p).orElseThrow())),
                true,
                "b")
            .profilePackage();
    assertEquals(
        "BUNDLED_PROFILE",
        assertThrows(ProfileEditException.class, () -> ProfileDraft.of(bundled)).code());
  }

  @Test
  void aNewProfileExtendsItsBaseAndIsCheckedLikeAnyOther() {
    var id = new dev.architect.model.generic.ProfileId("com.example.payments");
    var created = ProfileDraft.create(id, "Payments", "CC0-1.0", base);
    assertTrue(created.isNew());
    assertTrue(created.changed());
    assertEquals(Version.parse("1.0.0"), created.version());
    assertEquals(created.version(), created.next(ProfileDiff.Impact.BREAKING));
    var library = Repository.of(List.of(base));
    var empty = created.check(library, Capabilities.none());
    assertTrue(empty.ok(), empty.problems().toString());
    assertNull(empty.diff(), "nothing to compare a new profile with");
    var root = empty.compiled().environment().root();
    assertEquals(base.manifest().rootStereotype(), root.rootStereotype());
    assertEquals(
        List.of(new ProfileManifest.Dependency(base.id(), base.version())), root.dependencies());

    var extended =
        created.apply(
            new Put(
                Kind.STEREOTYPE,
                object(
                    "{'id': 'PaymentService', 'label': 'Payment service', 'specializes': ['"
                        + SERVICES
                        + ":Service'], 'properties': [{'key': 'pci', 'label': 'PCI scope',"
                        + " 'type': 'boolean'}]}")));
    var checked = extended.check(library, Capabilities.none());
    assertTrue(checked.ok(), checked.problems().toString());
    assertEquals(
        List.of("stereotypes/payment-service.json"),
        checked.compiled().environment().root().files().stereotypes());
    assertTrue(
        checked
            .compiled()
            .environment()
            .property(new StereotypeId(id.value(), "PaymentService"), "pci")
            .isPresent());

    // Without its base the new profile does not compile; with the same ID as an existing one it
    // is refused.
    assertFalse(extended.check(Repository.empty(), Capabilities.none()).ok());
    assertEquals(
        "INVALID_EDIT",
        assertThrows(
                ProfileEditException.class,
                () -> ProfileDraft.create(base.id(), "Services", "CC0-1.0", base))
            .code());
  }

  @Test
  void aNewProfileMayNotReuseTheIdOfOneInTheLibrary() {
    var other =
        ProfileDraft.create(
                new dev.architect.model.generic.ProfileId("com.example.other"),
                "Other",
                "CC0-1.0",
                base)
            .build()
            .profilePackage();
    var again =
        ProfileDraft.create(
            new dev.architect.model.generic.ProfileId("com.example.other"),
            "Other again",
            "CC0-1.0",
            base);
    var checked = again.check(Repository.of(List.of(base, other)), Capabilities.none());
    assertEquals(
        List.of("PROFILE_EXISTS com.example.other@1.0.0/profile.json#/id"),
        errors(checked.problems()));
  }
}
