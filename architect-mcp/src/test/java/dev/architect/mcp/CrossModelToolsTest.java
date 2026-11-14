package dev.architect.mcp;

import static org.junit.jupiter.api.Assertions.*;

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
              ProfileRuntime.standard());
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
                          "add_node",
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
      assertEquals(1, nodes.size());
      assertEquals(ServicesModel.MODEL.toString(), nodes.getFirst().get("foreignModel"));
      assertTrue(nodes.getFirst().get("label").toString().contains("Payments"), nodes.toString());
    }
  }
}
