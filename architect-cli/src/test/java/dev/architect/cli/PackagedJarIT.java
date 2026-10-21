package dev.architect.cli;

import static org.junit.jupiter.api.Assertions.*;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.transport.*;
import io.modelcontextprotocol.spec.McpSchema;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PackagedJarIT {
  @TempDir Path temp;

  boolean windows() {
    return System.getProperty("os.name").startsWith("Windows");
  }

  String javaExecutable() {
    return Path.of(System.getProperty("java.home"), "bin", "java").toString();
  }

  Path artifact() throws Exception {
    var dir = Files.createDirectories(temp.resolve(windows() ? "read only" : "read only 日本語"));
    return Files.copy(
        Path.of("target/architect.jar"),
        dir.resolve("architect.jar"),
        StandardCopyOption.REPLACE_EXISTING);
  }

  @Test
  void standaloneJarLaunchesAndContainsResourcesAndNoTests() throws Exception {
    var jar = artifact();
    var log = temp.resolve("output.txt");
    try (var archive = new JarFile(jar.toFile())) {
      assertNotNull(archive.getEntry("samples/orders.tsv"));
      assertNotNull(
          archive.getEntry("META-INF/services/io.modelcontextprotocol.json.McpJsonMapperSupplier"));
      assertTrue(archive.stream().noneMatch(e -> e.getName().startsWith("org/junit/")));
    }
    for (String option : new String[] {"--help", "--version", "invalid"}) {
      var p =
          new ProcessBuilder(
                  javaExecutable(), "-Djava.awt.headless=true", "-jar", jar.toString(), option)
              .directory(temp.toFile())
              .redirectErrorStream(true)
              .redirectOutput(log.toFile())
              .start();
      try {
        assertTrue(p.waitFor(15, TimeUnit.SECONDS));
        assertEquals(option.equals("invalid") ? 2 : 0, p.exitValue(), Files.readString(log));
      } finally {
        p.destroyForcibly();
      }
    }
    try (var files = Files.list(jar.getParent())) {
      assertEquals(List.of(jar), files.toList());
    }
  }

  @Test
  void packagedJarIsReadableFromUnicodePath() throws Exception {
    var dir = Files.createDirectories(temp.resolve("read only 日本語"));
    var jar = Files.copy(Path.of("target/architect.jar"), dir.resolve("architect.jar"));
    try (var archive = new JarFile(jar.toFile())) {
      assertNotNull(archive.getEntry("samples/orders.tsv"));
    }
  }

  @Test
  void packagedModelCommandsRunHeadlessWithoutLoadingTheDesktopToolkit() throws Exception {
    var jar = artifact();
    var model = temp.resolve(windows() ? "model" : "modèle ✓");
    var log = temp.resolve("model-commands.txt");
    for (var command :
        List.of(
            List.of("init", model.toString(), "--name", "Café"),
            List.of("validate", model.toString()),
            List.of("check", model.toString()),
            List.of("recover", model.toString()))) {
      var args =
          new ArrayList<>(
              List.of(javaExecutable(), "-Xlog:class+load=info", "-jar", jar.toString()));
      args.addAll(command);
      var p =
          new ProcessBuilder(args)
              .directory(temp.toFile())
              .redirectErrorStream(true)
              .redirectOutput(log.toFile())
              .start();
      try {
        assertTrue(p.waitFor(30, TimeUnit.SECONDS));
        // Class-load log assertions use ASCII names; Windows process output need not be UTF-8.
        var output = Files.readString(log, StandardCharsets.ISO_8859_1);
        assertEquals(0, p.exitValue(), output);
        assertFalse(output.contains("javax.swing."), "model commands must not load Swing");
        assertFalse(output.contains("java.awt.Toolkit"), "model commands must not load AWT");
      } finally {
        p.destroyForcibly();
      }
    }
    assertTrue(Files.exists(model.resolve("architect-model.json")));
    try (var files = Files.list(jar.getParent())) {
      assertEquals(List.of(jar), files.toList());
    }
  }

  @Test
  void packagedStdioNegotiatesListsCallsAndRejectsMutations() throws Exception {
    var jar = artifact();
    var params =
        ServerParameters.builder(javaExecutable())
            .args("-Djava.awt.headless=true", "-jar", jar.toString(), "mcp", "--prototype")
            .build();
    var transport =
        new StdioClientTransport(params, io.modelcontextprotocol.json.McpJsonDefaults.getMapper());
    var client = McpClient.sync(transport).requestTimeout(Duration.ofSeconds(10)).build();
    try {
      assertEquals("2025-11-25", client.initialize().protocolVersion());
      assertEquals(
          List.of("get_model_info"),
          client.listTools().tools().stream().map(McpSchema.Tool::name).toList());
      var result = client.callTool(new McpSchema.CallToolRequest("get_model_info", Map.of()));
      assertTrue(
          ((McpSchema.TextContent) result.content().getFirst()).text().contains("Réservable"));
      assertThrows(
          Exception.class,
          () -> client.callTool(new McpSchema.CallToolRequest("save_model", Map.of())));
    } finally {
      client.closeGracefully();
    }
  }

  @Test
  void packagedHttpTerminatesAfterClose() throws Exception {
    var jar = artifact();
    var source =
        Files.copy(Path.of("../scripts/PackagedSmoke.java"), temp.resolve("PackagedSmoke.java"));
    var log = temp.resolve("http-smoke.log");
    var process =
        new ProcessBuilder(
                javaExecutable(),
                "-Djava.awt.headless=true",
                "-cp",
                jar.toString(),
                source.toString())
            .directory(temp.toFile())
            .redirectErrorStream(true)
            .redirectOutput(log.toFile())
            .start();
    try {
      assertTrue(process.waitFor(30, TimeUnit.SECONDS), "HTTP transport leaked a JVM thread");
      assertEquals(0, process.exitValue(), Files.readString(log));
      assertTrue(Files.readString(log).contains("Packaged smoke passed"));
    } finally {
      process.destroyForcibly();
    }
  }
}
