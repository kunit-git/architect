package dev.architect.storage;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.Bounds;
import dev.architect.model.generic.Value.*;
import dev.architect.model.json.StrictJson;
import dev.architect.profiles.*;
import dev.architect.profiles.model.*;
import dev.architect.testkit.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Format 2 on disk (docs/format-v2.md): golden bytes, staged loading with a pinned profile copy,
 * narrow and no-op saves, profile changes written atomically with records, and models that cannot
 * be interpreted left untouched.
 */
class GenericStoreTest {
  @TempDir Path temp;

  static Path golden() throws Exception {
    return Path.of(
            GenericStoreTest.class.getResource("/golden-v2/services/architect-model.json").toURI())
        .getParent();
  }

  /** A copy of the frozen format-1 Orders model, which format 2 reports and never modifies. */
  static Path formatOne(Path dir) throws Exception {
    var source =
        Path.of(GenericStoreTest.class.getResource("/format-1/orders/architect-model.json").toURI())
            .getParent();
    DirectoryContents.copy(source, dir);
    return dir;
  }

  static Path write(Path dir, Snapshot snapshot) throws Exception {
    try (var store = GenericStore.create(dir, snapshot)) {
      return store.root();
    }
  }

  @Test
  void writerProducesTheGoldenBytes() throws Exception {
    var dir = write(temp.resolve("services"), ServicesModel.build());
    var update = System.getProperty("architect.updateGoldenV2");
    if (update != null && !update.isBlank()) {
      var target = Path.of(update);
      if (Files.exists(target)) Journal.deleteTree(target);
      DirectoryContents.copy(dir, target);
      Journal.deleteTree(target.resolve(ModelLayout.LOCAL));
    }
    var actual = DirectoryContents.read(dir);
    var expected = DirectoryContents.read(golden());
    assertEquals(expected.keySet(), actual.keySet());
    for (var path : expected.keySet())
      assertEquals(
          new String(expected.get(path), StandardCharsets.UTF_8),
          new String(actual.get(path), StandardCharsets.UTF_8),
          path);
  }

  @Test
  void goldenFilesLoadInStagesToTheFixture() throws Exception {
    var load = GenericReader.load(golden());
    assertEquals(List.of(), load.diagnostics());
    assertTrue(load.writable());
    var expected = ServicesModel.build();
    var actual = load.snapshot();
    assertEquals(expected.binding(), actual.binding(), "the pinned copy is the sample profile");
    assertEquals(expected.itemMap(), actual.itemMap());
    assertEquals(expected.diagrams(), actual.diagrams());
    assertEquals(expected.nodes(), actual.nodes());
    assertEquals(expected.edges(), actual.edges());
    var files = DirectoryContents.read(golden()).keySet();
    var root = expected.environment().lock().rootPackage();
    assertTrue(files.contains(GenericLayout.LOCK));
    assertTrue(files.contains(GenericLayout.packageFile(root.digest(), "profile.json")));
    assertTrue(files.contains(GenericLayout.packageFile(root.digest(), "assets/cloud.svg")));
  }

  @Test
  void itemsAreCanonicalWithAbsentOptionalValuesAndExactDecimals() throws Exception {
    var bytes =
        Files.readString(
            golden().resolve(ModelLayout.element(ServicesModel.BILLING)), StandardCharsets.UTF_8);
    assertTrue(bytes.contains("\"timeout\": 2.50"), "decimals keep their scale");
    assertTrue(bytes.contains("\"$id\": \"" + ServicesModel.HTTP_ENDPOINT + "\""), "member IDs");
    assertFalse(bytes.contains("null"), "absent values are absent keys");
    var ledger = Files.readString(golden().resolve(ModelLayout.element(ServicesModel.LEDGER)));
    assertFalse(ledger.contains("onCall") || ledger.contains("endpoints"), ledger);
    assertTrue(bytes.indexOf("\"ownerId\"") < bytes.indexOf("\"stereotype\""));
  }

  @Test
  void savesWriteOnlyChangedRecordsAndNeverTheProfileForOrdinaryEdits() throws Exception {
    var dir = write(temp.resolve("edit"), ServicesModel.build());
    try (var store = GenericStore.open(dir, Capabilities.none())) {
      assertTrue(store.save(store.snapshot()).isEmpty(), "an unchanged save writes nothing");
      var s = store.snapshot();
      var renamed =
          s.edit()
              .put(
                  s.item(ServicesModel.LEDGER)
                      .orElseThrow()
                      .with("name", new Text("General ledger")))
              .build();
      var result = store.save(renamed);
      assertEquals(List.of(ModelLayout.element(ServicesModel.LEDGER)), result.written());
      assertEquals(List.of(), result.deleted());
      var moved =
          renamed
              .edit()
              .put(
                  renamed
                      .nodes()
                      .get(ServicesModel.GATEWAY_NODE)
                      .withBounds(Bounds.of(510, 60, 160, 90)))
              .build();
      assertEquals(
          List.of(ModelLayout.node(ServicesModel.MAP, ServicesModel.GATEWAY_NODE)),
          store.save(moved).written());
    }
    var reopened = GenericReader.load(dir);
    assertEquals(List.of(), reopened.diagnostics());
    assertEquals(
        new Text("General ledger"),
        reopened.snapshot().item(ServicesModel.LEDGER).orElseThrow().get("name").orElseThrow());
  }

  static ProfileEnvironment servicesWithMotto() {
    // A new package version of the sample profile, copied in memory with one optional property
    // more.
    var files = new TreeMap<String, byte[]>();
    var env = TestProfiles.services();
    var root = env.packages().getLast();
    for (var path : root.paths()) files.put(path, root.bytes(path).orElseThrow());
    var manifest =
        new String(files.get("profile.json"), StandardCharsets.UTF_8)
            .replace("\"packageVersion\": \"1.0.0\"", "\"packageVersion\": \"1.1.0\"");
    files.put("profile.json", manifest.getBytes(StandardCharsets.UTF_8));
    var team =
        new String(files.get("stereotypes/team.json"), StandardCharsets.UTF_8)
            .replace(
                "\"key\": \"email\",",
                "\"key\": \"motto\",\n      \"label\": \"Motto\",\n      \"type\": \"text\"\n    },\n    {\n      \"key\": \"email\",");
    files.put("stereotypes/team.json", team.getBytes(StandardCharsets.UTF_8));
    var loaded =
        Profiles.compile(TestProfiles.pack(files), Repository.empty(), Capabilities.none());
    assertTrue(loaded.ok(), loaded.problems().toString());
    return loaded.environment();
  }

  @Test
  void recordSavesRefuseChangedOrMissingBindingFilesWithoutWriting() throws Exception {
    for (var bindingFile : List.of(ModelLayout.MANIFEST, GenericLayout.LOCK)) {
      for (var missing : List.of(false, true)) {
        var dir =
            write(temp.resolve(bindingFile.replace('/', '-') + missing), ServicesModel.build());
        try (var store = GenericStore.open(dir, Capabilities.none())) {
          var before = store.snapshot();
          var next =
              before
                  .edit()
                  .put(
                      before
                          .item(ServicesModel.LEDGER)
                          .orElseThrow()
                          .with("name", new Text("Unsaved")))
                  .build();
          var path = dir.resolve(bindingFile);
          var original = Files.readAllBytes(path);
          if (missing) Files.delete(path);
          else Files.writeString(path, Files.readString(path) + "\n");
          var disk = DirectoryContents.read(dir);
          var refused = assertThrows(ExternalChangeException.class, () -> store.save(next));
          assertEquals(List.of(bindingFile), refused.paths());
          assertSame(before, store.snapshot());
          assertFalse(store.isRecoveryRequired());
          assertTrue(DirectoryContents.changedPaths(disk, DirectoryContents.read(dir)).isEmpty());
          Files.write(path, original);
          assertEquals(
              List.of(ModelLayout.element(ServicesModel.LEDGER)), store.save(next).written());
        }
      }
    }
  }

  static Snapshot upgrade(Snapshot s, ProfileEnvironment env) {
    var b = s.edit().binding(new Binding(Manifest.of(s.modelId(), env), env));
    b.put(s.item(ServicesModel.PAYMENTS).orElseThrow().with("motto", new Text("Pay well")));
    return b.build();
  }

  @Test
  void aProfileChangeWritesPackagesLockManifestAndRecordsTogether() throws Exception {
    var dir = write(temp.resolve("upgrade"), ServicesModel.build());
    var old = ServicesModel.build().environment().lock().rootPackage().digest();
    var env = servicesWithMotto();
    try (var store = GenericStore.open(dir, Capabilities.none())) {
      var result = store.save(upgrade(store.snapshot(), env));
      var written = new TreeSet<>(result.written());
      assertTrue(written.contains(ModelLayout.MANIFEST));
      assertTrue(written.contains(GenericLayout.LOCK));
      assertTrue(
          written.contains(
              GenericLayout.packageFile(env.lock().rootPackage().digest(), "profile.json")));
      assertTrue(written.contains(ModelLayout.element(ServicesModel.PAYMENTS)));
      assertTrue(
          result.deleted().contains(GenericLayout.packageFile(old, "profile.json")),
          "the old copy goes");
      assertEquals(1, written.stream().filter(p -> p.startsWith(ModelLayout.ELEMENTS)).count());
    }
    var load = GenericReader.load(dir);
    assertEquals(List.of(), load.diagnostics());
    assertEquals(env.digest(), load.snapshot().binding().digest());
    assertFalse(Files.exists(ModelLayout.resolve(dir, GenericLayout.packageDir(old))));
  }

  /** Thrown from the hook; not an IOException, so the store cannot react (like a crash). */
  static final class SimulatedCrash extends RuntimeException {}

  @Test
  void aCrashAtEachJournalCheckpointOfAProfileChangeRecoversAllOrNothing() throws Exception {
    var env = servicesWithMotto();
    var steps = new ArrayList<String>();
    var probe = write(temp.resolve("steps"), ServicesModel.build());
    try (var store = GenericStore.open(probe, Capabilities.none())) {
      store.save(upgrade(store.snapshot(), env), steps::add);
    }
    var newBytes = DirectoryContents.read(probe);
    var oldBytes = DirectoryContents.read(write(temp.resolve("old"), ServicesModel.build()));
    int commit = steps.indexOf("committed");
    assertTrue(commit > 0 && steps.size() > commit + 3, steps.toString());
    for (int i : sample(steps)) {
      var crashAt = steps.get(i);
      var dir = write(temp.resolve("crash-" + i), ServicesModel.build());
      try (var store = GenericStore.open(dir, Capabilities.none())) {
        assertThrows(
            SimulatedCrash.class,
            () ->
                store.save(
                    upgrade(store.snapshot(), env),
                    step -> {
                      if (step.equals(crashAt)) throw new SimulatedCrash();
                    }));
      }
      var pending = GenericReader.load(dir);
      assertFalse(pending.writable(), crashAt);
      assertThrows(
          ModelNotWritableException.class, () -> GenericStore.open(dir, Capabilities.none()));
      var recovery = Journal.recover(dir);
      assertTrue(recovery.resolved(), crashAt + ": " + recovery);
      var after = DirectoryContents.read(dir);
      assertTrue(
          DirectoryContents.changedPaths(i < commit ? oldBytes : newBytes, after).isEmpty(),
          "crash at "
              + crashAt
              + " left mixed profile and record content: "
              + DirectoryContents.changedPaths(i < commit ? oldBytes : newBytes, after));
      var load = GenericReader.load(dir);
      assertEquals(List.of(), load.diagnostics(), crashAt);
      assertEquals(
          (i < commit ? ServicesModel.build().environment() : env).digest(),
          load.snapshot().binding().digest());
    }
  }

  /**
   * Every checkpoint that is not per file, and the first, a middle and the last of each per-file
   * kind ({@code stage:i}, {@code backup:i}, {@code applied:i}): a profile change journals dozens
   * of package files, and crashing after each of them adds time but no case.
   */
  static SortedSet<Integer> sample(List<String> steps) {
    var byKind = new TreeMap<String, List<Integer>>();
    for (int i = 0; i < steps.size(); i++)
      byKind.computeIfAbsent(steps.get(i).replaceAll(":\\d+$", ""), k -> new ArrayList<>()).add(i);
    var chosen = new TreeSet<Integer>();
    for (var indexes : byKind.values()) {
      chosen.add(indexes.getFirst());
      chosen.add(indexes.get(indexes.size() / 2));
      chosen.add(indexes.getLast());
    }
    return chosen;
  }

  @Test
  void aFormatOneModelIsReportedAndNeverModified() throws Exception {
    var dir = temp.resolve("v1");
    formatOne(dir);
    var before = DirectoryContents.read(dir);
    var times = DirectoryContents.modificationTimes(dir);
    var load = GenericReader.load(dir);
    assertNull(load.snapshot());
    assertEquals(
        List.of(GenericReader.UNSUPPORTED_FORMAT_VERSION),
        load.diagnostics().stream().map(d -> d.code()).toList());
    assertEquals(OptionalInt.of(1), GenericReader.formatVersion(dir));
    assertThrows(
        ModelNotWritableException.class, () -> GenericStore.open(dir, Capabilities.none()));
    assertTrue(DirectoryContents.changedPaths(before, DirectoryContents.read(dir)).isEmpty());
    assertEquals(times, DirectoryContents.modificationTimes(dir));
  }

  @Test
  void aSummaryReadsTheManifestAndRootNameWithoutCompilingTheProfile() throws Exception {
    var dir = write(temp.resolve("summary"), ServicesModel.build());
    var load = GenericReader.load(dir);
    var summary = GenericReader.summary(dir).orElseThrow();
    assertEquals(load.snapshot().manifest(), summary.manifest());
    assertEquals(Names.name(load.snapshot(), load.snapshot().modelId()), summary.name());

    // A broken profile copy stops a load but not a summary: it never compiles the profile.
    var digest = summary.manifest().digest();
    var file = ModelLayout.resolve(dir, GenericLayout.packageFile(digest, "stereotypes/team.json"));
    Files.writeString(file, Files.readString(file).replace("E-mail", "Mail"));
    assertNull(GenericReader.load(dir).snapshot());
    assertEquals(summary, GenericReader.summary(dir).orElseThrow());

    // Without a root record the name is empty; without a readable manifest there is no summary.
    Files.delete(ModelLayout.resolve(dir, ModelLayout.element(summary.manifest().modelId())));
    assertEquals("", GenericReader.summary(dir).orElseThrow().name());
    assertTrue(GenericReader.summary(formatOne(temp.resolve("v1"))).isEmpty());
    assertTrue(GenericReader.summary(temp.resolve("missing")).isEmpty());
  }

  @Test
  void aTamperedPackageCopyStopsLoadingBeforeRecordsAreInterpreted() throws Exception {
    var dir = write(temp.resolve("tampered"), ServicesModel.build());
    var digest = ServicesModel.build().environment().lock().rootPackage().digest();
    var file = ModelLayout.resolve(dir, GenericLayout.packageFile(digest, "stereotypes/team.json"));
    Files.writeString(file, Files.readString(file).replace("E-mail", "Mail"));
    var load = GenericReader.load(dir);
    assertNull(load.snapshot());
    assertTrue(
        load.diagnostics().stream().anyMatch(d -> d.code().equals("PACKAGE_DIGEST_MISMATCH")),
        load.diagnostics().toString());
    assertThrows(
        ModelNotWritableException.class, () -> GenericStore.open(dir, Capabilities.none()));
  }

  @Test
  void onlyBundledPackagesAreStoredAsArchives() throws Exception {
    var dir = write(temp.resolve("archived"), ServicesModel.build());
    var root = ServicesModel.build().environment().lock().rootPackage();
    var copy = ModelLayout.resolve(dir, GenericLayout.packageDir(root.digest()));
    var archive = ModelLayout.resolve(dir, GenericLayout.packageArchive(root.digest()));
    Files.write(archive, PackageArchive.write(ProfilePackage.read(copy).profilePackage()));
    assertEquals(List.of("DUPLICATE_PACKAGE"), codes(GenericReader.load(dir)));
    Journal.deleteTree(copy);
    assertEquals(List.of("UNEXPECTED_PACKAGE_ARCHIVE"), codes(GenericReader.load(dir)));
  }

  @Test
  void missingOrMismatchedLocksAreReported() throws Exception {
    var dir = write(temp.resolve("lock"), ServicesModel.build());
    var lock = ModelLayout.resolve(dir, GenericLayout.LOCK);
    var bytes = Files.readAllBytes(lock);
    Files.delete(lock);
    assertEquals(List.of("MISSING_LOCK"), codes(GenericReader.load(dir)));
    Files.write(lock, bytes);
    var manifest = dir.resolve(ModelLayout.MANIFEST);
    Files.writeString(manifest, Files.readString(manifest).replace("\"1.0.0\"", "\"1.0.1\""));
    assertEquals(List.of("LOCK_MISMATCH"), codes(GenericReader.load(dir)));
  }

  @Test
  void unknownStereotypesAndPropertiesMakeTheModelReadOnlyWithoutLosingThem() throws Exception {
    var dir = write(temp.resolve("unknown"), ServicesModel.build());
    var path = ModelLayout.resolve(dir, ModelLayout.element(ServicesModel.LEDGER));
    var original = Files.readString(path);
    Files.writeString(
        path,
        original.replace("\"tier\": \"data\"", "\"tier\": \"data\",\n    \"owner\": \"finance\""));
    var load = GenericReader.load(dir);
    assertFalse(load.writable());
    assertTrue(codes(load).contains("UNKNOWN_PROPERTY"), codes(load).toString());
    assertThrows(
        ModelNotWritableException.class, () -> GenericStore.open(dir, Capabilities.none()));
    Files.writeString(
        path,
        original.replace(TestProfiles.SERVICES + ":Service", TestProfiles.SERVICES + ":Database"));
    assertTrue(codes(GenericReader.load(dir)).contains("UNKNOWN_STEREOTYPE"));
    assertTrue(Files.readString(path).contains(":Database"), "raw files are preserved");
  }

  @Test
  void valuesAStereotypeDoesNotDeclareAreRefusedInsteadOfDropped() throws Exception {
    var dir = write(temp.resolve("drop"), ServicesModel.build());
    try (var store = GenericStore.open(dir, Capabilities.none())) {
      var s = store.snapshot();
      var bad =
          s.edit()
              .put(s.item(ServicesModel.LEDGER).orElseThrow().with("colour", new Text("red")))
              .build();
      var e = assertThrows(IllegalArgumentException.class, () -> store.save(bad));
      assertTrue(e.getMessage().contains("does not declare"), e.getMessage());
    }
  }

  @Test
  void nonCanonicalFilesAreReportedAndCanonicalized() throws Exception {
    var dir = write(temp.resolve("canonical"), ServicesModel.build());
    var path = ModelLayout.resolve(dir, ModelLayout.element(ServicesModel.INVOICES));
    var json = StrictJson.parse(Files.readAllBytes(path));
    Files.writeString(path, Files.readString(path).replace("\n", "\r\n"));
    var load = GenericReader.load(dir);
    assertEquals(List.of(ModelLayout.element(ServicesModel.INVOICES)), load.nonCanonicalPaths());
    try (var store = GenericStore.open(dir, Capabilities.none())) {
      assertEquals(
          List.of(ModelLayout.element(ServicesModel.INVOICES)), store.canonicalize().written());
    }
    assertArrayEquals(StrictJson.write(json), Files.readAllBytes(path));
  }

  private static List<String> codes(GenericLoad load) {
    return load.diagnostics().stream().filter(d -> d.isError()).map(d -> d.code()).toList();
  }

  @Test
  void operatingSystemFilesNeitherBlockCreationNorAppearInDiagnostics() throws Exception {
    var dir = Files.createDirectories(temp.resolve("finder"));
    Files.writeString(dir.resolve(".DS_Store"), "Finder");
    write(dir, ServicesModel.build());
    Files.writeString(dir.resolve(ModelLayout.ELEMENTS).resolve(".DS_Store"), "Finder");
    Files.writeString(dir.resolve(ModelLayout.DIAGRAMS).resolve("._view.json"), "AppleDouble");
    var load = GenericReader.load(dir);
    assertEquals(List.of(), load.diagnostics());
    assertTrue(load.writable());
    var ignored = Files.readString(dir.resolve(".gitignore"));
    assertTrue(ignored.startsWith(ModelLayout.LOCAL + "/\n"), ignored);
    for (var name : List.of(".DS_Store", "._*", "Thumbs.db"))
      assertTrue(ignored.lines().anyMatch(name::equals), name);
  }
}
