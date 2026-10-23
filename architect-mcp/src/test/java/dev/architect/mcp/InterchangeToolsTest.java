package dev.architect.mcp;

import static dev.architect.mcp.ComponentToolsTest.shop;
import static dev.architect.mcp.DiagramToolsTest.args;
import static dev.architect.mcp.DiagramToolsTest.fails;
import static dev.architect.mcp.ModelToolsTest.everything;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.interchange.XmiExport;
import dev.architect.testkit.ShopModel;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** XMI for agents (ADR 0008 §6, P7-64): read-only preview and export, never a change. */
class InterchangeToolsTest {
  @TempDir Path temp;

  @Test
  @SuppressWarnings("unchecked")
  void readOnlyAgentsPreviewImportsAndExportWithoutChangingAnything() throws Exception {
    var dir = shop(temp.resolve("shop"));
    var before = everything(dir);
    var tools =
        new ModelTools(ModelSource.diskSnapshot(dir), AccessMode.READ_ONLY, new ActivityLog());
    var agent = new AgentClient("r", "Reader", AccessMode.READ_ONLY);

    var export = tools.call(agent, "export_xmi", Map.of());
    assertEquals(XmiExport.write(ShopModel.snapshot()).xmi(), export.get("xmi"));
    assertEquals(1, ((List<?>) export.get("report")).size());
    fails(
        "INVALID_ARGUMENT",
        () -> tools.call(agent, "preview_xmi_import", args("xmi", export.get("xmi"))));

    var same =
        tools.call(
            agent, "preview_xmi_import", args("source", "test:library", "xmi", export.get("xmi")));
    assertEquals(0, same.get("created"));
    assertEquals(ShopModel.snapshot().elements().size() - 1, same.get("unchanged"));
    assertEquals(List.of(), same.get("changes"));

    var xmi =
        """
        <uml:Model xmlns:uml="http://www.omg.org/spec/UML/20161101" xmlns:xmi="http://www.omg.org/spec/XMI/20131001" xmi:id="m" name="M">
          <packagedElement xmi:type="uml:Class" xmi:id="c" name="Imported"/>
          <packagedElement xmi:type="uml:Signal" xmi:id="s" name="Ping"/>
        </uml:Model>
        """;
    var preview =
        tools.call(
            agent,
            "preview_xmi_import",
            args(
                "source", "test:library", "xmi", xmi, "targetId", ShopModel.COMPONENTS.toString()));
    assertEquals(1, preview.get("created"));
    var change = ((List<Map<String, Object>>) preview.get("changes")).getFirst();
    assertEquals("create", change.get("change"));
    assertEquals("Class", change.get("kind"));
    assertEquals("c", change.get("xmiId"));
    assertEquals(ShopModel.COMPONENTS.toString(), change.get("ownerId"));
    var report = (List<Map<String, Object>>) preview.get("report");
    assertEquals("UNSUPPORTED_METACLASS", report.getFirst().get("code"));
    assertEquals("s", report.getFirst().get("xmiId"));

    fails(
        "INVALID_ARGUMENT",
        () -> tools.call(agent, "preview_xmi_import", args("source", "test:library", "xmi", "<x")));
    fails(
        "INVALID_ARGUMENT",
        () ->
            tools.call(
                agent,
                "preview_xmi_import",
                args(
                    "source", "test:library", "xmi", xmi, "targetId", ShopModel.ORDER.toString())));
    assertEquals(before, everything(dir), "previews and exports change nothing");
  }
}
