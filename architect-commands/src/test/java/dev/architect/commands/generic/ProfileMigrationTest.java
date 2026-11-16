package dev.architect.commands.generic;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.StaleRevisionException;
import dev.architect.model.Bounds;
import dev.architect.model.generic.*;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.*;
import dev.architect.profiles.ProfileDiff.Impact;
import dev.architect.profiles.model.Snapshot;
import dev.architect.testkit.Ids;
import dev.architect.testkit.TestProfiles;
import java.util.*;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/**
 * Upgrading a model to another version of its profile (ADR 0015 §6): a preview names what the
 * profile changes and which items block, a mapping adapts them, and the upgrade is one undoable
 * transaction that is applied only when every record is valid.
 */
class ProfileMigrationTest {
  static final ProfileEnvironment V1 = TestProfiles.services();
  static final UUID MODEL = Ids.of("landscape");

  final Editor editor =
      new Editor(Snapshot.create(MODEL, "Landscape", V1), Ids.seeded(5), 100, Map.of());
  final UUID team = create("Team", MODEL, "Payments");
  final UUID billing = create("Service", team, "Billing");
  final UUID invoices = create("Topic", MODEL, "invoices");

  static StereotypeId s(String name) {
    return new StereotypeId(TestProfiles.SERVICES, name);
  }

  static String q(String name) {
    return TestProfiles.SERVICES + ":" + name;
  }

  UUID create(String stereotype, UUID owner, String name) {
    return editor
        .execute(new CreateItem(s(stereotype), owner, Map.of("name", new Text(name))))
        .created()
        .getFirst();
  }

  Item item(UUID id) {
    return editor.state().snapshot().item(id).orElseThrow();
  }

  /** Version {@code version} of the services profile with {@code edit} applied to its files. */
  static ProfileEnvironment version(String version, UnaryOperator<Map<String, String>> edit) {
    return TestProfiles.services(
        files -> {
          files.put(
              ProfileManifest.FILE,
              files
                  .get(ProfileManifest.FILE)
                  .replace(
                      "\"packageVersion\": \"1.0.0\"", "\"packageVersion\": \"" + version + "\""));
          return edit.apply(files);
        },
        Capabilities.none());
  }

  static UnaryOperator<Map<String, String>> replace(String path, String from, String to) {
    return files -> {
      var text = files.get(path);
      assertTrue(text.contains(from), path + " has no " + from);
      files.put(path, text.replace(from, to));
      return files;
    };
  }

  static final String SERVICE = "stereotypes/service.json";
  static final String TIER = "\"key\": \"tier\"";
  static final String PROPERTIES = "\"properties\": [\n";

  @Test
  void aPresentationOnlyChangeAppliesWithoutTouchingRecordsAndUndoes() {
    var v2 =
        version(
            "1.0.1", replace(SERVICE, "\"label\": \"Service\"", "\"label\": \"Micro service\""));
    var plan = ProfileMigration.plan(editor, v2, MigrateRecords.Mapping.NONE, Capabilities.none());
    assertEquals(Impact.PRESENTATION, plan.diff().impact(), plan.diff().changes().toString());
    assertTrue(plan.ok(), plan.blocking().toString());
    var before = editor.state();

    var result = ProfileMigration.apply(editor, plan);
    assertEquals(v2.digest(), editor.state().environment());
    assertEquals(before.snapshot().items(), editor.state().snapshot().items(), "no record changes");
    assertTrue(result.transaction().label().contains("1.0.1"), result.transaction().label());

    editor.undo();
    assertEquals(V1.digest(), editor.state().environment(), "one undo step restores the binding");
  }

  @Test
  void anAddedOptionalAttributeIsAdditiveAndUsableRightAway() {
    var v2 =
        version(
            "1.1.0",
            replace(
                SERVICE,
                PROPERTIES,
                PROPERTIES
                    + "    {\"key\": \"owner\", \"label\": \"Owner\", \"type\": \"text\"},\n"));
    var plan = ProfileMigration.plan(editor, v2, MigrateRecords.Mapping.NONE, Capabilities.none());
    assertEquals(Impact.ADDITIVE, plan.diff().impact(), plan.diff().changes().toString());
    assertTrue(
        plan.diff().changes().stream()
            .anyMatch(
                c -> c.id().equals(q("Service") + ".owner") && c.kind() == ProfileDiff.Kind.ADDED));
    assertTrue(plan.ok(), plan.blocking().toString());
    ProfileMigration.apply(editor, plan);

    editor.execute(SetValue.of(billing, "owner", new Text("Ana")));
    assertEquals(new Text("Ana"), item(billing).get("owner").orElseThrow());
  }

  @Test
  void aRenamedPropertyBlocksUntilMappedThenMovesTheValue() {
    editor.execute(SetValue.of(billing, "tier", new Literal("edge")));
    var v2 =
        version(
            "2.0.0",
            files -> {
              replace(SERVICE, TIER, "\"key\": \"layer\"").apply(files);
              // The notation shows the tier; the new version shows the layer.
              files.replaceAll(
                  (path, text) ->
                      path.startsWith("notation/") ? text.replace("{tier}", "{layer}") : text);
              return files;
            });
    var unmapped =
        ProfileMigration.plan(editor, v2, MigrateRecords.Mapping.NONE, Capabilities.none());
    assertEquals(Impact.BREAKING, unmapped.diff().impact());
    assertFalse(unmapped.ok());
    assertTrue(unmapped.byCode().containsKey("UNKNOWN_PROPERTY"), unmapped.byCode().toString());
    assertTrue(unmapped.affected().contains(billing), unmapped.blocking().toString());
    assertThrows(
        dev.architect.commands.CommandException.class,
        () -> ProfileMigration.apply(editor, unmapped),
        "an upgrade that leaves invalid records is rejected");
    assertEquals(V1.digest(), editor.state().environment());

    var mapping =
        MigrateRecords.Mapping.builder().renameProperty(q("Service"), "tier", "layer").build();
    var plan = ProfileMigration.plan(editor, v2, mapping, Capabilities.none());
    assertTrue(plan.ok(), plan.blocking().toString());
    ProfileMigration.apply(editor, plan);
    assertEquals(new Literal("edge"), item(billing).get("layer").orElseThrow());
    assertTrue(item(billing).get("tier").isEmpty());
  }

  @Test
  void aNewRequiredAttributeNeedsADefaultForExistingItems() {
    var v2 =
        version(
            "2.0.0",
            replace(
                SERVICE,
                PROPERTIES,
                PROPERTIES
                    + "    {\"key\": \"criticality\", \"label\": \"Criticality\", \"type\": \"text\","
                    + " \"multiplicity\": \"1\"},\n"));
    var unmapped =
        ProfileMigration.plan(editor, v2, MigrateRecords.Mapping.NONE, Capabilities.none());
    assertTrue(unmapped.byCode().containsKey("MISSING_VALUE"), unmapped.byCode().toString());
    assertTrue(
        unmapped.diff().atLeast(Impact.BREAKING).stream()
            .anyMatch(c -> c.id().equals(q("Service") + ".criticality")));

    var mapping =
        MigrateRecords.Mapping.builder()
            .defaultValue(q("Service"), "criticality", new Text("medium"))
            .build();
    var plan = ProfileMigration.plan(editor, v2, mapping, Capabilities.none());
    assertTrue(plan.ok(), plan.blocking().toString());
    ProfileMigration.apply(editor, plan);
    assertEquals(new Text("medium"), item(billing).get("criticality").orElseThrow());
  }

  /** Topic becomes Channel everywhere: stereotype, notation and the diagram type's palette. */
  static ProfileEnvironment channels() {
    return version(
        "2.0.0",
        files -> {
          files.replaceAll((path, text) -> text.replace("Topic", "Channel"));
          return files;
        });
  }

  @Test
  void aRenamedStereotypeAndPresentationAreMappedWithTheirViews() {
    editor.execute(SetValue.of(billing, "consumes", new Many(List.of(new Ref(invoices)))));
    var map =
        editor
            .execute(
                new CreateDiagram(
                    new DiagramTypeId(TestProfiles.SERVICES, "ServiceMap"), MODEL, "Map"))
            .created()
            .getFirst();
    var node =
        editor.execute(new AddNode(map, invoices, Bounds.of(0, 0, 100, 50))).created().getFirst();
    assertEquals(q("Topic.queue"), editor.state().snapshot().nodes().get(node).presentation());

    var v2 = channels();
    var unmapped =
        ProfileMigration.plan(editor, v2, MigrateRecords.Mapping.NONE, Capabilities.none());
    assertTrue(unmapped.byCode().containsKey("UNKNOWN_STEREOTYPE"), unmapped.byCode().toString());

    var mapping =
        MigrateRecords.Mapping.builder()
            .renameStereotype(q("Topic"), q("Channel"))
            .renamePresentation(q("Topic.queue"), q("Channel.queue"))
            .build();
    var plan = ProfileMigration.plan(editor, v2, mapping, Capabilities.none());
    assertTrue(plan.ok(), plan.blocking().toString());
    ProfileMigration.apply(editor, plan);
    assertEquals(s("Channel"), item(invoices).stereotype());
    assertEquals(new Text("invoices"), item(invoices).get("name").orElseThrow(), "values are kept");
    assertEquals(q("Channel.queue"), editor.state().snapshot().nodes().get(node).presentation());
    assertEquals(
        new Many(List.of(new Ref(invoices))),
        item(billing).get("consumes").orElseThrow(),
        "references kept");
  }

  @Test
  void itemsOfARemovedStereotypeCanBeDeletedByTheMapping() {
    editor.execute(SetValue.of(billing, "consumes", new Many(List.of(new Ref(invoices)))));
    var mapping = MigrateRecords.Mapping.builder().delete(q("Topic")).build();
    var plan = ProfileMigration.plan(editor, channels(), mapping, Capabilities.none());
    assertTrue(plan.ok(), plan.blocking().toString());
    ProfileMigration.apply(editor, plan);
    assertTrue(editor.state().snapshot().item(invoices).isEmpty());
    assertTrue(item(billing).get("consumes").isEmpty(), "onDelete clear applies");
  }

  @Test
  void answeringTheMappingQuestionsGivesAMappingThatUnblocksTheUpgrade() {
    editor.execute(SetValue.of(billing, "tier", new Literal("edge")));
    var map =
        editor
            .execute(
                new CreateDiagram(
                    new DiagramTypeId(TestProfiles.SERVICES, "ServiceMap"), MODEL, "Map"))
            .created()
            .getFirst();
    editor.execute(new AddNode(map, invoices, Bounds.of(0, 0, 100, 50)));
    // Topic becomes Channel, tier becomes layer without "edge", and criticality is required.
    var v2 =
        version(
            "2.0.0",
            files -> {
              files.replaceAll((path, text) -> text.replace("Topic", "Channel"));
              replace(SERVICE, TIER, "\"key\": \"layer\"").apply(files);
              replace(SERVICE, "\"edge\",\n", "").apply(files);
              replace(
                      SERVICE,
                      PROPERTIES,
                      PROPERTIES
                          + "    {\"key\": \"criticality\", \"label\": \"Criticality\","
                          + " \"type\": \"integer\", \"multiplicity\": \"1\"},\n")
                  .apply(files);
              files.replaceAll(
                  (path, text) ->
                      path.startsWith("notation/") ? text.replace("{tier}", "{layer}") : text);
              files.replaceAll(
                  (path, text) ->
                      path.startsWith("rules/") ? text.replace("\"edge\"", "\"core\"") : text);
              return files;
            });
    var snapshot = editor.state().snapshot();
    var answers = new HashMap<String, String>();
    var questions = MappingQuestions.of(snapshot, v2, answers);
    var kinds = questions.stream().map(MappingQuestions.Question::kind).toList();
    assertEquals(
        List.of(
            MappingQuestions.Kind.STEREOTYPE,
            MappingQuestions.Kind.PROPERTY,
            MappingQuestions.Kind.DEFAULT,
            MappingQuestions.Kind.PRESENTATION),
        kinds,
        questions.toString());
    var topic = questions.getFirst();
    assertEquals(q("Topic"), topic.subject());
    assertEquals(
        List.of(MappingQuestions.DELETE, q("Channel")),
        topic.options().subList(0, 2),
        "the same name is offered first");
    assertEquals("1 item(s) of Topic, which the new version does not have", topic.text());

    answers.put(topic.key(), q("Channel"));
    answers.put(questions.get(1).key(), "layer");
    answers.put(questions.get(2).key(), "2");
    answers.put(questions.get(3).key(), q("Channel.queue"));
    // Renaming tier to layer reveals that "edge" is no longer a layer.
    questions = MappingQuestions.of(snapshot, v2, answers);
    var literalsOf = questions;
    var literal =
        questions.stream()
            .filter(q -> q.kind() == MappingQuestions.Kind.LITERAL)
            .findFirst()
            .orElseThrow(() -> new AssertionError(String.valueOf(literalsOf)));
    assertEquals("edge", literal.subject());
    assertEquals(List.of("core", "data"), literal.options());
    answers.put(literal.key(), "core");

    // The answer for Service covers its specializations: no question for them.
    assertTrue(
        questions.stream()
            .noneMatch(q -> q.subject().equals("tier") && !q.stereotype().equals(q("Service"))),
        questions.toString());
    var json = MappingQuestions.mapping(questions, answers);
    var plan =
        ProfileMigration.plan(editor, v2, ProfileUpgrades.mapping(json, v2), Capabilities.none());
    assertTrue(plan.ok(), plan.blocking() + "\n" + json);
    assertTrue(
        MappingQuestions.of(snapshot, v2, answers).stream()
            .allMatch(q -> answers.containsKey(q.key())),
        "every question is answered");
    ProfileMigration.apply(editor, plan);
    assertEquals(new Literal("core"), item(billing).get("layer").orElseThrow());
    assertEquals(
        new dev.architect.model.generic.Value.Int(java.math.BigInteger.TWO),
        item(billing).get("criticality").orElseThrow());
    assertEquals(s("Channel"), item(invoices).stereotype());
  }

  @Test
  void aPlanIsStaleOnceTheModelChanges() {
    var v2 = version("1.0.1", replace(SERVICE, "\"label\": \"Service\"", "\"label\": \"Svc\""));
    var plan = ProfileMigration.plan(editor, v2, MigrateRecords.Mapping.NONE, Capabilities.none());
    create("Team", MODEL, "Search");
    assertThrows(StaleRevisionException.class, () -> ProfileMigration.apply(editor, plan));
  }

  /**
   * A migration that renames {@code tier} to {@code layer} by its mapping and prefixes every
   * service's name with its team's by a record rewrite, which no mapping file can express.
   */
  record Layering(RecordMigration.Range from, RecordMigration.Range to) implements RecordMigration {
    @Override
    public ProfileId profile() {
      return new ProfileId(TestProfiles.SERVICES);
    }

    @Override
    public Map<String, Object> mapping(ProfileEnvironment from, ProfileEnvironment to) {
      return Map.of("renameProperties", Map.of(q("Service"), Map.of("tier", "layer")));
    }

    @Override
    public Rewrite rewrite(ProfileEnvironment from, ProfileEnvironment to, ItemLookup model) {
      var out = new ArrayList<Item>();
      for (var item : model.items())
        if (item.stereotype().equals(s("Service"))) {
          var team = model.item(item.ownerId()).orElseThrow();
          var values = new TreeMap<>(item.values());
          values.put(
              "name",
              new Text(
                  ((Text) team.get("name").orElseThrow()).value()
                      + " "
                      + ((Text) item.get("name").orElseThrow()).value()));
          out.add(
              new Item(
                  item.id(),
                  item.ownerId(),
                  item.ownerRole(),
                  item.order(),
                  item.stereotype(),
                  values,
                  item.extensions()));
        }
      return new Rewrite(out, new TreeSet<>());
    }
  }

  static ProfileEnvironment layered() {
    return version(
        "2.0.0",
        files -> {
          replace(SERVICE, TIER, "\"key\": \"layer\"").apply(files);
          files.replaceAll(
              (path, text) ->
                  path.startsWith("notation/") ? text.replace("{tier}", "{layer}") : text);
          return files;
        });
  }

  @Test
  void anInstalledMigrationMovesRecordsWithoutAMappingInOneUndoStep() {
    editor.execute(SetValue.of(billing, "tier", new Literal("edge")));
    var v2 = layered();
    var installed =
        Capabilities.none()
            .withMigration(
                new Layering(
                    RecordMigration.Range.of("1.0.0", "2.0.0"),
                    RecordMigration.Range.of("2.0.0", "3.0.0")));
    var plan = ProfileMigration.plan(editor, v2, MigrateRecords.Mapping.NONE, installed);
    assertTrue(plan.ok(), plan.blocking().toString());
    assertNotNull(plan.migration());
    assertTrue(
        ProfileUpgrades.text(plan, editor.state().snapshot()).stream()
            .anyMatch(l -> l.contains("installed migration")));
    var before = editor.state();

    ProfileMigration.apply(editor, plan);
    assertEquals(new Literal("edge"), item(billing).get("layer").orElseThrow());
    assertEquals(new Text("Payments Billing"), item(billing).get("name").orElseThrow());

    editor.undo();
    assertEquals(before.snapshot().items(), editor.state().snapshot().items(), "one undo step");
    assertEquals(V1.digest(), editor.state().environment());
  }

  @Test
  void aMigrationForOtherVersionsIsNotUsed() {
    var installed =
        Capabilities.none()
            .withMigration(
                new Layering(
                    RecordMigration.Range.of("0.1.0", "1.0.0"),
                    RecordMigration.Range.of("2.0.0", null)));
    var plan = ProfileMigration.plan(editor, layered(), MigrateRecords.Mapping.NONE, installed);
    assertNull(plan.migration());
  }

  @Test
  void aUserMappingIsAppliedOnTopOfTheMigration() {
    editor.execute(SetValue.of(billing, "tier", new Literal("edge")));
    var installed =
        Capabilities.none()
            .withMigration(
                new Layering(
                    RecordMigration.Range.of("1.0.0", "2.0.0"),
                    RecordMigration.Range.of("2.0.0", "3.0.0")));
    var mine =
        MigrateRecords.Mapping.builder()
            .renameProperty(q("Service"), "tier", "description")
            .build();
    var plan = ProfileMigration.plan(editor, layered(), mine, installed);
    assertEquals(
        "description", plan.mapping().properties().get(s("Service")).get("tier"), "the user wins");
  }

  @Test
  void twoMigrationsClaimingOneUpgradeAreRefused() {
    var a =
        new Layering(
            RecordMigration.Range.of("1.0.0", "2.0.0"), RecordMigration.Range.of("2.0.0", "3.0.0"));
    var b =
        new Layering(
            RecordMigration.Range.of("1.5.0", null), RecordMigration.Range.of("2.1.0", null));
    assertThrows(
        IllegalArgumentException.class,
        () -> Capabilities.none().withMigration(a).withMigration(b));
  }

  @Test
  void endRoleRenamesAreReadAndWrittenAsMappingJson() {
    var json =
        Map.<String, Object>of(
            "renameEndRoles", Map.of(q("Calls"), Map.of("caller", "client", "callee", "server")));
    var mapping = ProfileUpgrades.mapping(json, layered());
    assertEquals(
        Map.of("caller", "client", "callee", "server"), mapping.endRoles().get(s("Calls")));
    assertEquals(json, ProfileUpgrades.mappingJson(mapping));
    var over = MigrateRecords.Mapping.builder().renameEndRole(q("Calls"), "caller", "user").build();
    assertEquals("user", mapping.and(over).endRoles().get(s("Calls")).get("caller"));
    assertThrows(
        IllegalArgumentException.class,
        () -> ProfileUpgrades.mapping(Map.of("renameEndRoles", List.of()), layered()));
  }
}
