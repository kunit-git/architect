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
    // The shipped sample project validates and exports from the release JAR.
    var sample = java.nio.file.Path.of("..", "samples", "shop").toAbsolutePath().normalize();
    var services =
        java.nio.file.Path.of("..", "samples", "profiles", "services").toAbsolutePath().normalize();
    var svg = temp.resolve("structure.svg");
    for (var command :
        List.of(
            List.of("init", model.toString(), "--name", "Café"),
            List.of("validate", model.toString()),
            List.of("check", model.toString()),
            List.of("recover", model.toString()),
            List.of("validate", sample.toString()),
            List.of("profile", "validate", services.toString()),
            List.of("profile", "inspect", services.toString(), "--json"),
            List.of("check", sample.toString()),
            List.of(
                "export",
                sample.toString(),
                "--diagram",
                "Shop internal structure",
                "--output",
                svg.toString()))) {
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
    assertTrue(Files.readString(svg).contains("«delegate»"));
    try (var files = Files.list(jar.getParent())) {
      assertEquals(List.of(jar), files.toList());
    }
  }

  /** P6-11: Git itself calls the release JAR as the repository-local field-level merge driver. */
  @Test
  void packagedMergeDriverMergesAdjacentFieldsThroughRealGit() throws Exception {
    // Exercise both the native git-config argument and the shell that Git uses for the driver.
    // Quotes, spaces and shell substitutions must remain literal parts of the JAR path.
    var launchDir =
        Files.createDirectories(
            temp.resolve(windows() ? "driver's $literal `path`" : "driver's $literal `path` 日本語"));
    var jar = Files.copy(Path.of("target/architect.jar"), launchDir.resolve("architect.jar"));
    var repo = dev.architect.testkit.GitRepo.init(temp.resolve("repo"));
    var model = repo.dir().resolve("model");
    var line = dev.architect.testkit.SampleModels.LINE_ITEM;
    try (var store =
        dev.architect.storage.ModelStore.create(
            model, dev.architect.testkit.SampleModels.MODEL, "Orders")) {
      store.save(dev.architect.testkit.SampleModels.orders());
    }
    repo.commitAll("base");
    repo.require("branch", "feature");
    edit(model, e -> dev.architect.model.ElementEdits.renamed(e, "Line"), line);
    repo.commitAll("rename");
    repo.require("checkout", "-q", "feature");
    edit(
        model,
        e ->
            dev.architect.model.ElementProperties.with(
                e, "visibility", dev.architect.model.Visibility.PACKAGE),
        line);
    repo.commitAll("visibility");
    repo.require("checkout", "-q", "main");

    var setup = new ArrayList<>(List.of(javaExecutable(), "-jar", jar.toString(), "git-setup"));
    setup.add(model.toString());
    var p = new ProcessBuilder(setup).redirectErrorStream(true);
    p.environment().putAll(repo.environment());
    var process = p.start();
    var output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    assertTrue(process.waitFor(30, TimeUnit.SECONDS));
    assertEquals(0, process.exitValue(), output);
    assertTrue(output.contains("merge-driver %O %A %B %L %P"), output);
    assertEquals("", repo.require("status", "--porcelain"), "nothing tracked was changed");

    var merge = repo.run("merge", "--no-edit", "feature");
    assertTrue(merge.ok(), merge.output());
    var merged =
        (dev.architect.model.UmlClass)
            dev.architect.storage.ModelReader.load(model).snapshot().elements().get(line);
    assertEquals("Line", merged.name());
    assertEquals(dev.architect.model.Visibility.PACKAGE, merged.visibility());
    assertEquals(List.of(), dev.architect.storage.ModelReader.load(model).diagnostics());

    // A real conflict still stops Git and keeps the model read-only.
    edit(model, e -> dev.architect.model.ElementEdits.renamed(e, "Ours"), line);
    repo.commitAll("ours");
    repo.require("checkout", "-q", "feature");
    edit(model, e -> dev.architect.model.ElementEdits.renamed(e, "Theirs"), line);
    repo.commitAll("theirs");
    repo.require("checkout", "-q", "main");
    assertFalse(repo.run("merge", "--no-edit", "feature").ok());
    assertFalse(dev.architect.storage.ModelReader.load(model).writable());
    repo.require("merge", "--abort");
  }

  private static void edit(
      Path model,
      java.util.function.UnaryOperator<dev.architect.model.Element> change,
      java.util.UUID id)
      throws Exception {
    try (var store = dev.architect.storage.ModelStore.open(model)) {
      var snapshot = store.snapshot();
      store.save(snapshot.edit().put(change.apply(snapshot.elements().get(id))).build());
    }
  }

  private io.modelcontextprotocol.client.McpSyncClient stdio(Path jar, Path model, String mode) {
    var params =
        ServerParameters.builder(javaExecutable())
            .args(
                "-Djava.awt.headless=true",
                "-jar",
                jar.toString(),
                "mcp",
                "--model",
                model.toString(),
                "--mode",
                mode)
            .build();
    var transport =
        new StdioClientTransport(params, io.modelcontextprotocol.json.McpJsonDefaults.getMapper());
    return McpClient.sync(transport).requestTimeout(Duration.ofSeconds(20)).build();
  }

  private static Map<?, ?> call(
      io.modelcontextprotocol.client.McpSyncClient client, String tool, Map<String, Object> args) {
    var result = client.callTool(new McpSchema.CallToolRequest(tool, args));
    assertFalse(Boolean.TRUE.equals(result.isError()), result.toString());
    return (Map<?, ?>) result.structuredContent();
  }

  @Test
  void packagedStdioServesBothModesFromTheReleaseJar() throws Exception {
    var jar = artifact();
    var model = temp.resolve(windows() ? "agent model" : "agent modèle ✓");
    var init =
        new ProcessBuilder(javaExecutable(), "-jar", jar.toString(), "init", model.toString())
            .redirectErrorStream(true)
            .start();
    assertTrue(init.waitFor(30, TimeUnit.SECONDS));
    assertEquals(0, init.exitValue());
    var before = Files.readString(model.resolve("architect-model.json"));

    // Read-only: no mutation tools, forged calls rejected, nothing written.
    var reader = stdio(jar, model, "read-only");
    try {
      assertEquals("2025-11-25", reader.initialize().protocolVersion());
      var tools = reader.listTools().tools().stream().map(McpSchema.Tool::name).toList();
      assertTrue(tools.contains("get_model_info") && tools.contains("preview_change_set"));
      assertFalse(tools.contains("apply_change_set") || tools.contains("save_model"));
      var info = call(reader, "get_model_info", Map.of());
      assertEquals("read-only", ((Map<?, ?>) info.get("access")).get("mode"));
      assertThrows(
          Exception.class,
          () -> reader.callTool(new McpSchema.CallToolRequest("save_model", Map.of())));
    } finally {
      reader.closeGracefully();
    }

    // Read-write: create, save, and the content is on disk after the server exits.
    var writer = stdio(jar, model, "read-write");
    try {
      writer.initialize();
      var info = call(writer, "get_model_info", Map.of());
      var modelId = ((Map<?, ?>) info.get("model")).get("id");
      var applied =
          call(
              writer,
              "apply_change_set",
              Map.of(
                  "operations",
                  List.of(
                      Map.of(
                          "op",
                          "create",
                          "alias",
                          "p",
                          "kind",
                          "Package",
                          "ownerId",
                          modelId,
                          "properties",
                          Map.of("name", "Agentur")),
                      Map.of(
                          "op",
                          "create",
                          "kind",
                          "Class",
                          "ownerId",
                          "$p",
                          "properties",
                          Map.of("name", "Zähler"))),
                  "expectedRevision",
                  info.get("revision"),
                  "idempotencyKey",
                  "packaged-1"));
      assertEquals("applied", applied.get("outcome"));
      assertEquals("saved", call(writer, "save_model", Map.of()).get("outcome"));
    } finally {
      writer.closeGracefully();
    }
    assertEquals(before, Files.readString(model.resolve("architect-model.json")));
    var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
    while (true) {
      try (var reopened = dev.architect.commands.ModelSession.open(model)) {
        assertEquals(1, reopened.state().index().named("Zähler").size());
        break;
      } catch (dev.architect.storage.ModelLockedException e) {
        // The server process releases the lock as it exits.
        if (System.nanoTime() > deadline) throw e;
        Thread.sleep(100);
      }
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
