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
    assertTrue(bytes.toString().contains("--prototype"));
    assertTrue(bytes.toString().contains("open <dir>"));
    assertEquals(0, Architect.run(new String[] {"--version"}, out, out));
    for (var args :
        new String[][] {
          {"validate"},
          {"validate", "a", "b"},
          {"init", "a", "--title", "x"},
          {"mcp"},
          {"mcp", "--prototype", "--mode", "read-write"},
          {"--help", "extra"},
          {"open"},
          {"open", "a", "b"}
        }) assertEquals(2, Architect.run(args, out, out));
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
