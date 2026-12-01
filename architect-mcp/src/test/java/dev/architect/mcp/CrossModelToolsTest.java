package dev.architect.mcp;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.application.ApplicationRuntime;
import dev.architect.commands.generic.*;
import dev.architect.model.generic.Value.Text;
import dev.architect.profiles.Capabilities;
import dev.architect.profiles.model.ForeignRefs;
import dev.architect.project.Project;
import dev.architect.project.ProjectModels;
import dev.architect.storage.GenericStore;
import dev.architect.testkit.ServicesModel;
import dev.architect.testkit.TestProfiles;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** An agent sets a reference to another model of the project with an ordinary change set. */
class CrossModelToolsTest {
  @TempDir Path temp;
  final AgentClient writer = new AgentClient("w", "Writer", AccessMode.READ_WRITE);

  @Test
  void findUsagesFromADiagramWhoseOnlyLinkToTheTargetIsAForeignShape() throws Exception {
    var none = Capabilities.none();
    var source = temp.resolve("outside/landscape");
    try (var store = GenericStore.create(source, ServicesModel.build())) {}
    var landscape = Project.create(temp.resolve("p"), "P").importModel(source, none);
    var maps = landscape.project().createModel("Maps", TestProfiles.services());
    try (var session = Session.open(maps.project().folder(maps.model()))) {
      session.setForeignModels(new ProjectModels(maps.project(), maps.model().id(), none));
      var diagram =
          session
              .execute(
                  new CreateDiagram(
                      new dev.architect.model.generic.DiagramTypeId(
                          TestProfiles.SERVICES, "ServiceMap"),
                      maps.model().id(),
                      "Billing map"))
              .created()
              .getFirst();
      session.execute(
          new dev.architect.commands.generic.AddNode(
              diagram, ServicesModel.BILLING, dev.architect.model.Bounds.of(0, 0, 120, 60)));
      assertFalse(session.state().snapshot().foreignRefs().containsKey(ServicesModel.PAYMENTS));
      var tools =
          new ProfileTools(
              ProfileSource.live(session, "desktop-session"),
              AccessMode.READ_ONLY,
              new ActivityLog(),
              ApplicationRuntime.standard());
      var usages =
          tools.call(writer, "find_usages", Map.of("id", ServicesModel.PAYMENTS.toString()));
      assertEquals(
          Map.of("modelId", landscape.model().id().toString(), "name", "Payments"),
          usages.get("fromModel"));
      assertEquals(List.of(), usages.get("references"));
      assertEquals(List.of(), usages.get("views"));
      var shown = (List<?>) usages.get("diagramsThrough");
      assertEquals(1, shown.size());
      var map = (Map<?, ?>) shown.getFirst();
      assertEquals(diagram.toString(), map.get("diagramId"));
      var way = (Map<?, ?>) ((List<?>) map.get("through")).getFirst();
      assertEquals(ServicesModel.BILLING.toString(), way.get("sourceId"));
      assertEquals("onCall", way.get("property"));
    }
  }

  @Test
  void aChangeSetMayReferenceAnotherModelsElement() throws Exception {
    var none = Capabilities.none();
    var source = temp.resolve("outside/landscape");
    try (var store = GenericStore.create(source, ServicesModel.build())) {}
    var project = Project.create(temp.resolve("p"), "P").importModel(source, none).project();
    var b = project.createModel("Search", TestProfiles.services());
    try (var session = Session.open(b.project().folder(b.model()))) {
      session.setForeignModels(new ProjectModels(b.project(), b.model().id(), none));
      var root = session.state().snapshot().modelId();
      var team =
          session
              .execute(
                  new CreateItem(
                      ServicesModel.stereotype("Team"), root, Map.of("name", new Text("Search"))))
              .created()
              .getFirst();
      var service =
          session
              .execute(
                  new CreateItem(
                      ServicesModel.stereotype("Service"),
                      team,
                      Map.of("name", new Text("Indexer"))))
              .created()
              .getFirst();
      var tools =
          new ProfileTools(
              ProfileSource.live(session, "desktop-session"),
              AccessMode.READ_WRITE,
              new ActivityLog(),
              ApplicationRuntime.standard());
      var result =
          tools.call(
              writer,
              "apply_change_set",
              Map.of(
                  "operations",
                  List.of(
                      Map.of(
                          "op",
                          "set",
                          "id",
                          service.toString(),
                          "path",
                          "onCall",
                          "value",
                          ServicesModel.PAYMENTS.toString())),
                  "expectedSessionId",
                  session.state().sessionId().toString(),
                  "expectedRevision",
                  session.state().revision(),
                  "idempotencyKey",
                  "x1"));
      assertEquals("applied", result.get("outcome"));
      assertTrue(ForeignRefs.of(session.state().snapshot()).containsKey(ServicesModel.PAYMENTS));
      assertEquals(List.of(), session.state().structuralFindings());

      // A diagram of this model shows the other model's team, read-only.
      var map =
          session
              .execute(
                  new CreateDiagram(
                      new dev.architect.model.generic.DiagramTypeId(
                          TestProfiles.SERVICES, "ServiceMap"),
                      root,
                      "Search map"))
              .created()
              .getFirst();
      var shown =
          tools.call(
              writer,
              "apply_change_set",
              Map.of(
                  "operations",
                  List.of(
                      Map.of(
                          "op",
                          "show_with_contents",
                          "diagramId",
                          map.toString(),
                          "itemId",
                          ServicesModel.PAYMENTS.toString(),
                          "x",
                          20,
                          "y",
                          20)),
                  "expectedSessionId",
                  session.state().sessionId().toString(),
                  "expectedRevision",
                  session.state().revision(),
                  "idempotencyKey",
                  "x2"));
      assertEquals("applied", shown.get("outcome"), shown.toString());
      @SuppressWarnings("unchecked")
      var nodes =
          (List<Map<String, Object>>)
              tools.call(writer, "get_diagram", Map.of("id", map.toString())).get("nodes");
      assertEquals(3, nodes.size(), "the team with its two services");
      assertTrue(
          nodes.stream()
              .allMatch(n -> ServicesModel.MODEL.toString().equals(n.get("foreignModel"))),
          nodes.toString());
      assertTrue(nodes.toString().contains("Payments"), nodes.toString());
      @SuppressWarnings("unchecked")
      var edges =
          (List<Map<String, Object>>)
              tools.call(writer, "get_diagram", Map.of("id", map.toString())).get("edges");
      assertEquals(2, edges.size(), "the dependency and the event bus: " + edges);

      // The other model's team has usages here and in its own model.
      var foreignUsages =
          tools.call(writer, "find_usages", Map.of("id", ServicesModel.PAYMENTS.toString()));
      assertEquals(
          Map.of("modelId", ServicesModel.MODEL.toString(), "name", "Payments"),
          foreignUsages.get("fromModel"));
      var here = (List<?>) foreignUsages.get("references");
      assertEquals(1, here.size(), foreignUsages.toString());
      assertEquals(service.toString(), ((Map<?, ?>) here.getFirst()).get("sourceId"));
      assertEquals(1, ((List<?>) foreignUsages.get("views")).size(), foreignUsages.toString());
      var inHome = (List<?>) foreignUsages.get("otherModels");
      assertEquals(1, inHome.size(), foreignUsages.toString());
      assertEquals("Shop landscape", ((Map<?, ?>) inHome.getFirst()).get("model"));
      assertEquals(
          ServicesModel.BILLING.toString(), ((Map<?, ?>) inHome.getFirst()).get("sourceId"));
      assertEquals("onCall", ((Map<?, ?>) inHome.getFirst()).get("property"));
      var homeDiagrams = (List<?>) foreignUsages.get("otherDiagrams");
      assertEquals(1, homeDiagrams.size(), foreignUsages.toString());
      assertEquals("Service map", ((Map<?, ?>) homeDiagrams.getFirst()).get("diagram"));
      // The other model's element is read-only here: every change set touching it is rejected.
      var payments = ServicesModel.PAYMENTS.toString();
      var revision = session.state().revision();
      var key = new int[] {0};
      for (var op :
          List.<Map<String, Object>>of(
              Map.of("op", "set", "id", payments, "path", "name", "value", "Renamed"),
              Map.of("op", "move", "id", payments, "ownerId", root.toString()),
              Map.of("op", "retype", "id", payments, "stereotype", TestProfiles.SERVICES + ":Team"),
              Map.of(
                  "op",
                  "create",
                  "stereotype",
                  TestProfiles.SERVICES + ":Service",
                  "ownerId",
                  payments,
                  "values",
                  Map.of("name", "Inside")))) {
        var refused =
            assertThrows(
                ToolError.class,
                () ->
                    tools.call(
                        writer,
                        "apply_change_set",
                        Map.of(
                            "operations",
                            List.of(op),
                            "expectedSessionId",
                            session.state().sessionId().toString(),
                            "expectedRevision",
                            session.state().revision(),
                            "idempotencyKey",
                            "foreign-" + key[0]++)),
                op.toString());
        assertEquals("REJECTED", refused.code(), op + " → " + refused.getMessage());
        var problems = (List<?>) refused.details().get("problems");
        assertEquals(
            "FOREIGN_READ_ONLY",
            ((Map<?, ?>) problems.getFirst()).get("code"),
            op + " → " + refused.getMessage());
        assertTrue(
            refused.getMessage().contains("belongs to the model 'Shop landscape'"),
            refused.getMessage());
      }
      // A deletion is previewed first; the preview refuses it.
      var preview =
          tools.call(
              writer,
              "preview_change_set",
              Map.of(
                  "operations",
                  List.of(Map.of("op", "delete", "ids", List.of(payments))),
                  "expectedSessionId",
                  session.state().sessionId().toString(),
                  "expectedRevision",
                  session.state().revision()));
      assertEquals("rejected", preview.get("outcome"), preview.toString());
      assertEquals("FOREIGN_READ_ONLY", preview.get("code"), preview.toString());
      assertEquals(revision, session.state().revision(), "nothing changed");
      assertTrue(session.state().snapshot().item(ServicesModel.PAYMENTS).isEmpty());
      assertEquals(
          "NOT_FOUND",
          assertThrows(
                  ToolError.class,
                  () ->
                      tools.call(writer, "find_usages", Map.of("id", UUID.randomUUID().toString())))
              .code());
      session.save();
    }

    // The other model: its project, the usage from Search, and the next version of its profile.
    var landscape = b.project().model(ServicesModel.MODEL).orElseThrow();
    try (var session = Session.open(b.project().folder(landscape))) {
      var tools =
          new ProfileTools(
              ProfileSource.live(session, "desktop-session"),
              AccessMode.READ_WRITE,
              new ActivityLog(),
              ApplicationRuntime.standard());
      @SuppressWarnings("unchecked")
      var info =
          (Map<String, Object>)
              tools.call(writer, "get_model_info", Map.of("catalog", "none")).get("project");
      assertEquals("P", info.get("name"));
      assertEquals(2, ((List<?>) info.get("models")).size());
      assertEquals(List.of(TestProfiles.SERVICES + "@1.0.0"), info.get("profiles"));

      var usages =
          tools.call(writer, "find_usages", Map.of("id", ServicesModel.PAYMENTS.toString()));
      var other = (List<?>) usages.get("otherModels");
      assertEquals(1, other.size(), usages.toString());
      var use = (Map<?, ?>) other.getFirst();
      assertEquals(b.model().id().toString(), use.get("modelId"));
      assertEquals("Search", use.get("model"));
      assertEquals("Indexer", use.get("source"));
      assertEquals("onCall", use.get("property"));
      var diagrams = (List<?>) usages.get("otherDiagrams");
      assertEquals(1, diagrams.size(), usages.toString());
      assertEquals("Search map", ((Map<?, ?>) diagrams.getFirst()).get("diagram"));
      // The landscape's map also shows Billing, whose on-call team is Payments.
      var through = (List<?>) usages.get("diagramsThrough");
      assertEquals(1, through.size(), usages.toString());
      var mapThrough = (Map<?, ?>) through.getFirst();
      assertEquals("Service map", mapThrough.get("diagram"));
      var via = (Map<?, ?>) ((List<?>) mapThrough.get("through")).getFirst();
      assertEquals(ServicesModel.BILLING.toString(), via.get("sourceId"));
      assertEquals("shown", via.get("how"));
      assertEquals("onCall", via.get("property"));

      var edits =
          List.of(
              Map.of(
                  "op",
                  "putProperty",
                  "stereotype",
                  "Service",
                  "property",
                  Map.of("key", "sla", "label", "SLA (%)", "type", "decimal")));
      var dry = tools.call(writer, "edit_profile", Map.of("edits", edits, "dryRun", true));
      assertEquals("1.1.0", dry.get("version"), dry.toString());
      assertEquals("additive", dry.get("impact"));
      assertEquals(false, dry.get("added"));
      var edited = tools.call(writer, "edit_profile", Map.of("edits", edits));
      assertEquals(true, edited.get("added"), edited.toString());
      assertEquals(true, edited.get("ok"));
      var plan = tools.call(writer, "plan_profile_upgrade", Map.of("version", "1.1.0"));
      assertEquals(true, plan.get("ok"), plan.toString());

      var bad =
          assertThrows(
              ToolError.class,
              () ->
                  tools.call(
                      writer, "edit_profile", Map.of("edits", List.of(Map.of("op", "rename")))));
      assertEquals("INVALID_EDIT", bad.code());
      var reader = new AgentClient("r", "Reader", AccessMode.READ_ONLY);
      assertEquals(
          "ACCESS_DENIED",
          assertThrows(
                  ToolError.class, () -> tools.call(reader, "edit_profile", Map.of("edits", edits)))
              .code());
    }
  }
}
