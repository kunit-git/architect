package dev.architect.cli;

import static org.junit.jupiter.api.Assertions.*;

import java.io.*;
import org.junit.jupiter.api.Test;

class ArchitectTest {
  @Test
  void helpVersionAndInvalidArgumentsHaveExplicitExitCodes() {
    var bytes = new ByteArrayOutputStream();
    var out = new PrintStream(bytes);
    assertEquals(0, Architect.run(new String[] {"--help"}, out, out));
    assertTrue(
        bytes.toString().contains("mcp --model <dir> | --project <dir> [--model <id|name>]"));
    assertTrue(bytes.toString().contains("project init <dir>"));
    assertTrue(bytes.toString().contains("open <dir>"));
    assertEquals(0, Architect.run(new String[] {"--version"}, out, out));
    for (var args :
        new String[][] {
          {"validate"},
          {"validate", "a", "b"},
          {"init", "a", "--title", "x"},
          {"mcp"},
          {"mcp", "--prototype"},
          {"mcp", "--mode", "read-write"},
          {"mcp", "--model", "a", "--mode", "admin"},
          {"mcp", "--model", "a", "--model", "b"},
          {"mcp", "--model"},
          {"--help", "extra"},
          {"open"},
          {"open", "a", "b"}
        }) assertEquals(2, Architect.run(args, out, out));
  }

  @Test
  void mcpExplainsUnreadableAndLockedModels(
      @org.junit.jupiter.api.io.TempDir java.nio.file.Path temp) throws Exception {
    var bytes = new ByteArrayOutputStream();
    var err = new PrintStream(bytes, true, java.nio.charset.StandardCharsets.UTF_8);
    var missing = temp.resolve("missing").toString();
    assertEquals(1, Architect.run(new String[] {"mcp", "--model", missing}, err, err));
    assertEquals(
        1,
        Architect.run(new String[] {"mcp", "--mode", "read-write", "--model", missing}, err, err));
    var model = temp.resolve("model");
    dev.architect.profile.uml.UmlSamples.write(
        model, dev.architect.profile.uml.UmlSamples.orders());
    try (var open =
        dev.architect.storage.GenericStore.open(
            model, dev.architect.profile.uml.UmlSamples.capabilities())) {
      assertEquals(
          1,
          Architect.run(
              new String[] {"mcp", "--model", model.toString(), "--mode", "read-write"}, err, err));
      assertTrue(
          bytes.toString(java.nio.charset.StandardCharsets.UTF_8).contains("attach over HTTP"));
    }
  }

  @Test
  void theDesktopNeedsADisplay() {
    if (!java.awt.GraphicsEnvironment.isHeadless()) return; // would open a window
    var bytes = new ByteArrayOutputStream();
    var out = new PrintStream(bytes);
    assertEquals(2, Architect.run(new String[] {"open", "model"}, out, out));
    assertEquals(2, Architect.run(new String[0], out, out));
    assertTrue(bytes.toString().contains("requires a desktop-capable"));
  }
}
