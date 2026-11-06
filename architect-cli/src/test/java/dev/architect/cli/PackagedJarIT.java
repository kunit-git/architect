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

  /** PM2-12: Git calls the release JAR to merge format-2 records member by member. */
  @Test
  void packagedMergeDriverMergesProfileModelMembersThroughRealGit() throws Exception {
    var jar = Path.of("target/architect.jar").toAbsolutePath();
    var repo = dev.architect.testkit.GitRepo.init(temp.resolve("profile-repo"));
    var model = repo.dir().resolve("landscape");
    var billing = dev.architect.testkit.ServicesModel.BILLING;
    try (var store =
        dev.architect.storage.GenericStore.create(
            model, dev.architect.testkit.ServicesModel.build())) {}
    repo.commitAll("base");
    repo.require("branch", "feature");
    editItem(
        model,
        billing,
        i -> i.with("name", new dev.architect.model.generic.Value.Text("Invoicing")));
    repo.commitAll("rename");
    repo.require("checkout", "-q", "feature");
    editItem(model, billing, i -> port(i, 8443));
    repo.commitAll("port");
    repo.require("checkout", "-q", "main");
    var setup =
        new ArrayList<>(
            List.of(javaExecutable(), "-jar", jar.toString(), "git-setup", model.toString()));
    var p = new ProcessBuilder(setup).redirectErrorStream(true);
    p.environment().putAll(repo.environment());
    var process = p.start();
    var output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    assertTrue(process.waitFor(30, TimeUnit.SECONDS));
    assertEquals(0, process.exitValue(), output);

    var merge = repo.run("merge", "--no-edit", "feature");
    assertTrue(merge.ok(), merge.output());
    var load = dev.architect.storage.GenericReader.load(model);
    assertEquals(List.of(), load.diagnostics());
    var merged = load.snapshot().item(billing).orElseThrow();
    assertEquals(
        new dev.architect.model.generic.Value.Text("Invoicing"), merged.get("name").orElseThrow());
    assertEquals(
        port(dev.architect.testkit.ServicesModel.build().item(billing).orElseThrow(), 8443)
            .get("endpoints"),
        merged.get("endpoints"));

    // The same member field changed on both sides conflicts and the model stays read-only.
    editItem(model, billing, i -> port(i, 1));
    repo.commitAll("ours");
    repo.require("checkout", "-q", "feature");
    editItem(model, billing, i -> port(i, 2));
    repo.commitAll("theirs");
    repo.require("checkout", "-q", "main");
    assertFalse(repo.run("merge", "--no-edit", "feature").ok());
    assertFalse(dev.architect.storage.GenericReader.load(model).writable());
    repo.require("merge", "--abort");
  }

  private static dev.architect.model.generic.Item port(
      dev.architect.model.generic.Item item, int port) {
    var endpoints = (dev.architect.model.generic.Value.Many) item.get("endpoints").orElseThrow();
    var list = new ArrayList<>(endpoints.values());
    list.set(
        0,
        ((dev.architect.model.generic.Value.Struct) list.get(0))
            .with("port", dev.architect.model.generic.Value.Int.of(port)));
    return item.with("endpoints", new dev.architect.model.generic.Value.Many(list));
  }

  private static void editItem(
      Path model,
      java.util.UUID id,
      java.util.function.UnaryOperator<dev.architect.model.generic.Item> change)
      throws Exception {
    try (var store =
        dev.architect.storage.GenericStore.open(
            model, dev.architect.profiles.Capabilities.none())) {
      var snapshot = store.snapshot();
      store.save(snapshot.edit().put(change.apply(snapshot.item(id).orElseThrow())).build());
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
                          "stereotype",
                          "org.architect.uml:Package",
                          "ownerId",
                          modelId,
                          "values",
                          Map.of("name", "Agentur")),
                      Map.of(
                          "op",
                          "create",
                          "stereotype",
                          "org.architect.uml:Class",
                          "ownerId",
                          "$p",
                          "values",
                          Map.of("name", "Zähler"))),
                  "expectedSessionId",
                  info.get("sessionId"),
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
      try (var reopened =
          dev.architect.storage.GenericStore.open(
              model, dev.architect.profile.uml.UmlSamples.capabilities())) {
        assertEquals(
            1,
            reopened.snapshot().items().stream()
                .filter(
                    i ->
                        i.get("name")
                            .equals(
                                java.util.Optional.of(
                                    new dev.architect.model.generic.Value.Text("Zähler"))))
                .count());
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
                // Redirected output is otherwise in the native encoding (cp1252 on Windows), which
                // the UTF-8 reads below cannot decode, hiding the real failure.
                "-Dstdout.encoding=UTF-8",
                "-Dstderr.encoding=UTF-8",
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

  /**
   * Profile milestone 3 exit: the independent custom profile end to end from the release JAR. A
   * model created with the profile is edited by an MCP agent, then a copy of the model alone (no
   * profile folder) validates and exports headlessly, as on another installation.
   */
  @Test
  void packagedJarRunsACustomProfileEndToEndFromCliAndMcp() throws Exception {
    var jar = artifact();
    var services =
        java.nio.file.Path.of("..", "samples", "profiles", "services").toAbsolutePath().normalize();
    var model = temp.resolve(windows() ? "landscape" : "paysage ✓");
    var log = temp.resolve("profile-commands.txt");
    var preview = temp.resolve("preview");
    var previewSvg = temp.resolve("preview-svg");
    run(
        jar,
        log,
        List.of("init", model.toString(), "--profile", services.toString(), "--name", "Landscape"));
    run(
        jar,
        log,
        List.of(
            "profile",
            "preview",
            services.toString(),
            "--output",
            preview.toString(),
            "--svg",
            previewSvg.toString()));
    assertTrue(Files.readString(previewSvg.resolve("Service-map.svg")).contains("<svg"));

    var writer = stdio(jar, model, "read-write");
    try {
      writer.initialize();
      var info = call(writer, "get_model_info", Map.of());
      assertEquals("com.example.services", ((Map<?, ?>) info.get("profile")).get("id"));
      var modelId = ((Map<?, ?>) info.get("model")).get("id");
      var applied =
          call(
              writer,
              "apply_change_set",
              Map.of(
                  "operations",
                  List.of(
                      Map.of(
                          "op", "create_diagram",
                          "alias", "map",
                          "diagramType", "com.example.services:ServiceMap",
                          "ownerId", modelId,
                          "name", "Service map"),
                      Map.of(
                          "op", "create",
                          "alias", "team",
                          "stereotype", "com.example.services:Team",
                          "ownerId", modelId,
                          "values", Map.of("name", "Payments")),
                      Map.of(
                          "op", "create",
                          "alias", "audit",
                          "stereotype", "com.example.services:Service",
                          "ownerId", "$team",
                          "values", Map.of("name", "Audit", "onCall", "$team")),
                      Map.of(
                          "op", "add_node",
                          "alias", "frame",
                          "diagramId", "$map",
                          "itemId", "$team",
                          "x", 20,
                          "y", 20),
                      Map.of(
                          "op", "add_node",
                          "diagramId", "$map",
                          "itemId", "$audit",
                          "parentId", "$frame",
                          "x", 20,
                          "y", 40)),
                  "expectedSessionId",
                  info.get("sessionId"),
                  "expectedRevision",
                  info.get("revision"),
                  "expectedEnvironment",
                  info.get("environment"),
                  "idempotencyKey",
                  "packaged-profile-1"));
      assertEquals("applied", applied.get("outcome"));
      assertEquals("saved", call(writer, "save_model", Map.of()).get("outcome"));
    } finally {
      writer.closeGracefully();
    }

    var copy = temp.resolve("another installation").resolve("landscape");
    // save_model returned, so the files are complete; local state (lock, journal) stays behind.
    try (var walk = Files.walk(model)) {
      for (var source : walk.toList()) {
        var relative = model.relativize(source);
        if (relative.startsWith(".architect-local")) continue;
        var target = copy.resolve(relative.toString());
        if (Files.isDirectory(source)) Files.createDirectories(target);
        else Files.copy(source, target);
      }
    }
    var svg = temp.resolve("map.svg");
    run(jar, log, List.of("validate", copy.toString()));
    run(
        jar,
        log,
        List.of("export", copy.toString(), "--diagram", "Service map", "--output", svg.toString()));
    assertTrue(
        Files.readString(svg).contains("<title>Service Audit, tier core</title>"),
        Files.readString(svg));
  }

  @Test
  void packagedJarRunsTheBundledUmlProfileFromCliAndMcp() throws Exception {
    var jar = artifact();
    var model = temp.resolve(windows() ? "uml" : "modèle uml ✓");
    var log = temp.resolve("uml-commands.txt");
    run(
        jar,
        log,
        List.of("init", model.toString(), "--profile", "org.architect.uml", "--name", "Shop"));
    var writer = stdio(jar, model, "read-write");
    try {
      writer.initialize();
      var info = call(writer, "get_model_info", Map.of());
      assertEquals("org.architect.uml", ((Map<?, ?>) info.get("profile")).get("id"));
      var modelId = ((Map<?, ?>) info.get("model")).get("id");
      var applied =
          call(
              writer,
              "apply_change_set",
              Map.of(
                  "operations",
                  List.of(
                      Map.of(
                          "op", "create_diagram",
                          "alias", "classes",
                          "diagramType", "org.architect.uml:ClassDiagram",
                          "ownerId", modelId,
                          "name", "Orders"),
                      Map.of(
                          "op", "create",
                          "alias", "order",
                          "stereotype", "org.architect.uml:Class",
                          "ownerId", modelId,
                          "values", Map.of("name", "Order")),
                      Map.of(
                          "op", "create",
                          "alias", "line",
                          "stereotype", "org.architect.uml:Class",
                          "ownerId", modelId,
                          "values", Map.of("name", "LineItem")),
                      Map.of(
                          "op", "create",
                          "stereotype", "org.architect.uml:Property",
                          "ownerId", "$order",
                          "values", Map.of("name", "number", "visibility", "private")),
                      Map.of(
                          "op", "add_node",
                          "diagramId", "$classes",
                          "itemId", "$order",
                          "x", 20,
                          "y", 20),
                      Map.of(
                          "op", "add_node",
                          "diagramId", "$classes",
                          "itemId", "$line",
                          "x", 320,
                          "y", 20)),
                  "expectedSessionId",
                  info.get("sessionId"),
                  "expectedRevision",
                  info.get("revision"),
                  "expectedEnvironment",
                  info.get("environment"),
                  "idempotencyKey",
                  "packaged-uml-1"));
      assertEquals("applied", applied.get("outcome"), applied.toString());
      assertEquals("saved", call(writer, "save_model", Map.of()).get("outcome"));
    } finally {
      writer.closeGracefully();
    }
    var copy = temp.resolve("another installation").resolve("uml");
    try (var walk = Files.walk(model)) {
      for (var source : walk.toList()) {
        var relative = model.relativize(source);
        if (relative.startsWith(".architect-local")) continue;
        var target = copy.resolve(relative.toString());
        if (Files.isDirectory(source)) Files.createDirectories(target);
        else Files.copy(source, target);
      }
    }
    var svg = temp.resolve("orders.svg");
    run(jar, log, List.of("validate", copy.toString()));
    run(
        jar,
        log,
        List.of("export", copy.toString(), "--diagram", "Orders", "--output", svg.toString()));
    var text = Files.readString(svg);
    assertTrue(text.contains(">- number</text>"), text);
    assertTrue(text.contains(">Order</text>"), text);
  }

  /** Runs one headless command of the release JAR; it must succeed without loading AWT or Swing. */
  private void run(Path jar, Path log, List<String> command) throws Exception {
    var args =
        new ArrayList<>(List.of(javaExecutable(), "-Xlog:class+load=info", "-jar", jar.toString()));
    args.addAll(command);
    var p =
        new ProcessBuilder(args)
            .directory(temp.toFile())
            .redirectErrorStream(true)
            .redirectOutput(log.toFile())
            .start();
    try {
      assertTrue(p.waitFor(60, TimeUnit.SECONDS));
      var output = Files.readString(log, StandardCharsets.ISO_8859_1);
      assertEquals(0, p.exitValue(), command + "\n" + output);
      assertFalse(output.contains("javax.swing."), "model commands must not load Swing");
      assertFalse(output.contains("java.awt.Toolkit"), "model commands must not load AWT");
    } finally {
      p.destroyForcibly();
    }
  }
}
