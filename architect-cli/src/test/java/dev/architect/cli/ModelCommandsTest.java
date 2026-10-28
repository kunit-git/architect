package dev.architect.cli;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.ElementEdits;
import dev.architect.storage.*;
import dev.architect.testkit.SampleModels;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

class ModelCommandsTest {
  @TempDir Path temp;
  final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
  final PrintStream out = new PrintStream(bytes, true, StandardCharsets.UTF_8);

  int run(String... args) {
    bytes.reset();
    return Architect.run(args, out, out);
  }

  String output() {
    return bytes.toString(StandardCharsets.UTF_8);
  }

  Path sample() throws IOException {
    var dir = temp.resolve("orders ✓");
    try (var store = ModelStore.create(dir, SampleModels.MODEL, "Orders")) {
      store.save(SampleModels.orders());
    }
    return dir;
  }

  @Test
  void exportWritesADiagramAsSvgWithoutChangingTheModel() throws Exception {
    var dir = sample();
    var before = dev.architect.testkit.DirectoryContents.read(dir);
    var svg = temp.resolve("out dir").resolve("overview.svg");
    assertEquals(
        0,
        run("export", dir.toString(), "--diagram", "Order overview", "--output", svg.toString()));
    assertTrue(output().contains("Exported diagram 'Order overview'"), output());
    var text = Files.readString(svg);
    assertTrue(text.startsWith("<?xml") && text.contains("<title>Order overview</title>"));
    var expected =
        dev.architect.diagrams.SvgExport.write(
            dev.architect.diagrams.DiagramScene.of(SampleModels.orders(), SampleModels.OVERVIEW));
    assertEquals(expected, text, "the same bytes as the desktop export");
    // By ID, options in either order.
    assertEquals(
        0,
        run(
            "export",
            dir.toString(),
            "--output",
            svg.toString(),
            "--diagram",
            SampleModels.SERVICES.toString()));
    // Unknown diagrams list the diagrams; usage errors exit 2.
    assertEquals(1, run("export", dir.toString(), "--diagram", "Nope", "--output", svg.toString()));
    assertTrue(output().contains("Customer view"), output());
    assertEquals(2, run("export", dir.toString(), "--diagram", "Nope"));
    assertEquals(2, run("export", dir.toString(), "--diagram", "a", "--diagram", "b"));
    assertEquals(
        java.util.Set.of(),
        dev.architect.testkit.DirectoryContents.changedPaths(
            before, dev.architect.testkit.DirectoryContents.read(dir)),
        "export never writes the model");
    // A model with storage errors is not exported.
    Files.writeString(dir.resolve("elements").resolve("junk.txt"), "x");
    assertEquals(
        1,
        run("export", dir.toString(), "--diagram", "Order overview", "--output", svg.toString()));
    assertTrue(output().contains("storage errors"), output());
  }

  @Test
  void theSampleProjectsUseCaseDiagramValidatesAndExportsHeadlessly() throws Exception {
    var dir = Path.of("..", "samples", "shop").toAbsolutePath().normalize();
    assertEquals(0, run("validate", dir.toString()), output());
    var svg = temp.resolve("use cases.svg");
    assertEquals(
        0,
        run("export", dir.toString(), "--diagram", "Shop use cases", "--output", svg.toString()));
    var text = Files.readString(svg);
    assertEquals(4, text.split("<ellipse ", -1).length - 1, "one ellipse per use case");
    assertTrue(text.contains("«include»") && text.contains("«extend» (payment)"));
  }

  @Test
  void theSampleProjectsPackageDiagramExportsHeadlessly() throws Exception {
    var dir = Path.of("..", "samples", "shop").toAbsolutePath().normalize();
    var svg = temp.resolve("packages.svg");
    assertEquals(
        0, run("export", dir.toString(), "--diagram", "Shop packages", "--output", svg.toString()));
    var text = Files.readString(svg);
    assertTrue(text.contains(">«import»</text>"), text);
    assertTrue(text.contains(">«access»</text>"), text);
  }

  @Test
  void theSampleProjectsDeploymentDiagramExportsHeadlessly() throws Exception {
    var dir = Path.of("..", "samples", "shop").toAbsolutePath().normalize();
    var svg = temp.resolve("deployment.svg");
    assertEquals(
        0,
        run("export", dir.toString(), "--diagram", "Shop deployment", "--output", svg.toString()));
    var text = Files.readString(svg);
    assertTrue(text.contains(">«device»</text>"), text);
    assertTrue(text.contains(">«deploy»</text>"), text);
    assertTrue(text.contains("<polygon"), text);
  }

  @Test
  void theSampleProjectsActivityDiagramExportsHeadlessly() throws Exception {
    var dir = Path.of("..", "samples", "shop").toAbsolutePath().normalize();
    var svg = temp.resolve("activity.svg");
    assertEquals(
        0,
        run("export", dir.toString(), "--diagram", "Place order flow", "--output", svg.toString()));
    var text = Files.readString(svg);
    assertTrue(text.contains(">Customer</text>"), text);
    assertTrue(text.contains(">[voucher entered]</text>"), text);
    assertTrue(text.contains(" rx=\"10\""), text);
  }

  @Test
  void theSampleProjectsStateMachineDiagramExportsHeadlessly() throws Exception {
    var dir = Path.of("..", "samples", "shop").toAbsolutePath().normalize();
    var svg = temp.resolve("state-machine.svg");
    assertEquals(
        0,
        run("export", dir.toString(), "--diagram", "Order lifecycle", "--output", svg.toString()));
    var text = Files.readString(svg);
    assertTrue(text.contains(">Order lifecycle</text>"), text);
    assertTrue(text.contains(">pay [total &gt; 0] / send receipt</text>"), text);
    assertTrue(text.contains(">entry / assign order number</text>"), text);
  }

  @Test
  void theSampleProjectsSequenceDiagramExportsHeadlessly() throws Exception {
    var dir = Path.of("..", "samples", "shop").toAbsolutePath().normalize();
    var svg = temp.resolve("sequence.svg");
    assertEquals(
        0, run("export", dir.toString(), "--diagram", "Checkout", "--output", svg.toString()));
    var text = Files.readString(svg);
    assertTrue(text.contains(">sd Checkout</text>"), text);
    assertTrue(text.contains(">placeOrder(basket)</text>"), text);
    assertTrue(text.contains(">[result = ok]</text>"), text);
  }

  @Test
  void theSampleProjectsObjectDiagramExportsHeadlessly() throws Exception {
    var dir = Path.of("..", "samples", "shop").toAbsolutePath().normalize();
    var svg = temp.resolve("objects.svg");
    assertEquals(
        0, run("export", dir.toString(), "--diagram", "Order example", "--output", svg.toString()));
    var text = Files.readString(svg);
    assertTrue(text.contains(">object Order example</text>"), text);
    assertTrue(text.contains(">order42 : Order</text>"), text);
    assertTrue(text.contains("text-decoration=\"underline\""), text);
    assertTrue(text.contains(">quantity = 2</text>"), text);
    assertTrue(text.contains(">lines</text>"), text);
  }

  @Test
  void theSampleProjectsStereotypedDomainDiagramExportsHeadlessly() throws Exception {
    var dir = Path.of("..", "samples", "shop").toAbsolutePath().normalize();
    var svg = temp.resolve("domain.svg");
    assertEquals(
        0, run("export", dir.toString(), "--diagram", "Domain", "--output", svg.toString()));
    var text = Files.readString(svg);
    assertTrue(text.contains(">«Entity»</text>"), text);
    assertTrue(text.contains(">{table=orders}</text>"), text);
  }

  @Test
  void initCreatesAValidCanonicalModel() {
    var dir = temp.resolve("Neues Modell");
    assertEquals(0, run("init", dir.toString(), "--name", "Shop ✓"));
    assertTrue(output().contains("Created model 'Shop ✓'"));
    assertEquals(0, run("validate", dir.toString()));
    assertTrue(output().contains("0 error(s), 0 warning(s)"));
    assertEquals(0, run("check", dir.toString()));
    assertEquals(1, run("init", dir.toString()), "refuses a non-empty directory");
    assertEquals(0, run("init", temp.resolve("Defaulted").toString()));
    assertTrue(output().contains("'Defaulted'"));
  }

  @Test
  void initRejectsABlankNameWithoutCreatingAModel() {
    var dir = temp.resolve("invalid");
    assertEquals(1, run("init", dir.toString(), "--name", " "));
    assertFalse(Files.exists(dir));
  }

  @Test
  void validateReportsSemanticErrorsThatCheckDoesNot() throws Exception {
    var dir = sample();
    try (var store = ModelStore.open(dir)) {
      var m = store.snapshot();
      store.save(
          m.edit()
              .put(ElementEdits.moved(m.elements().get(SampleModels.SALES), SampleModels.ORDERING))
              .build());
    }
    assertEquals(0, run("check", dir.toString()), output());
    assertEquals(1, run("validate", dir.toString()));
    assertTrue(output().contains("error OWNERSHIP_CYCLE elements/"), output());
    assertTrue(output().contains("1 error(s), 0 warning(s)"), output());
  }

  @Test
  void checkFailsOnNonCanonicalBytesUntilCanonicalized() throws Exception {
    var dir = sample();
    var file = ModelLayout.resolve(dir, ModelLayout.element(SampleModels.ORDER));
    Files.writeString(file, Files.readString(file).replace("\n", "\r\n"));
    assertEquals(1, run("check", dir.toString()));
    assertTrue(
        output().contains("warning NON_CANONICAL " + ModelLayout.element(SampleModels.ORDER)));
    assertEquals(0, run("validate", dir.toString()), "non-canonical bytes are only a warning");
    assertEquals(0, run("canonicalize", dir.toString()));
    assertTrue(output().contains("1 file(s) rewritten"));
    assertEquals(0, run("check", dir.toString()));
  }

  @Test
  void storageErrorsFailBothCommandsAndBlockCanonicalize() throws Exception {
    var dir = sample();
    var file = ModelLayout.resolve(dir, ModelLayout.element(SampleModels.ORDER));
    Files.writeString(file, "{\n<<<<<<< ours\n=======\n>>>>>>> theirs\n}\n");
    assertEquals(1, run("check", dir.toString()));
    assertTrue(output().contains("error GIT_CONFLICT_MARKERS"));
    assertEquals(1, run("validate", dir.toString()));
    assertEquals(1, run("canonicalize", dir.toString()));
    assertTrue(output().contains("fix them first"));
    assertEquals(1, run("validate", temp.resolve("missing").toString()));
    assertTrue(output().contains("NOT_A_MODEL"));
  }

  @Test
  void canonicalizeRespectsTheWriterLock() throws Exception {
    var dir = sample();
    try (var store = ModelStore.open(dir)) {
      assertEquals(1, run("canonicalize", dir.toString()));
      assertTrue(output().contains("another Architect session"));
    }
  }

  @Test
  void recoverReportsWhenThereIsNothingToDo() throws Exception {
    var dir = sample();
    assertEquals(0, run("recover", dir.toString()));
    assertTrue(output().contains("No interrupted save found."));
  }

  @Test
  void helpListsModelCommands() {
    assertEquals(0, run("--help"));
    for (var command : new String[] {"init", "validate", "check", "canonicalize", "recover"})
      assertTrue(output().contains(command + " <dir>"), command);
  }

  @Test
  void validateAndCheckReadProfileModelsWithTheirPinnedProfile() throws Exception {
    var dir = temp.resolve("services");
    try (var store = GenericStore.create(dir, dev.architect.testkit.ServicesModel.build())) {}
    var before = dev.architect.testkit.DirectoryContents.read(dir);
    assertEquals(0, run("validate", dir.toString()), output());
    assertTrue(output().contains("SERVICE_WITHOUT_ON_CALL"), "profile rules run: " + output());
    assertTrue(output().contains("0 error(s)"), output());
    assertEquals(0, run("check", dir.toString()), output());
    // A structural rule of the profile fails validation, located at the item's file and value path.
    var ledger =
        ModelLayout.resolve(dir, ModelLayout.element(dev.architect.testkit.ServicesModel.LEDGER));
    var json = Files.readString(ledger);
    var endpoints =
        "\"endpoints\": [{\"$id\": \"11111111-1111-4111-8111-111111111111\", \"port\": 1,"
            + " \"protocol\": \"http\"}, {\"$id\": \"22222222-2222-4222-8222-222222222222\","
            + " \"port\": 1, \"protocol\": \"http\"}], ";
    Files.writeString(
        ledger, json.replace("\"name\": \"Ledger\"", endpoints + "\"name\": \"Ledger\""));
    assertEquals(1, run("validate", dir.toString()), output());
    assertTrue(
        output()
            .contains(
                "DUPLICATE_PORT "
                    + ModelLayout.element(dev.architect.testkit.ServicesModel.LEDGER)
                    + "#endpoints"),
        output());
    assertTrue(
        dev.architect.testkit.DirectoryContents.changedPaths(
                    before, dev.architect.testkit.DirectoryContents.read(dir))
                .size()
            == 1);
  }
}
