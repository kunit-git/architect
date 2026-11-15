package dev.architect.profile.kerml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.CreateItem;
import dev.architect.commands.generic.Editor;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.profile.kerml.mapping.LibraryGenerator;
import dev.architect.profile.kerml.mapping.StableIds;
import dev.architect.profile.kerml.mapping.TextReader;
import dev.architect.profile.kerml.mapping.TextWriter;
import dev.architect.profile.kerml.semantics.Implicit;
import dev.architect.profile.kerml.semantics.Kerml;
import dev.architect.profile.kerml.syntax.Dialect;
import dev.architect.profile.kerml.syntax.Parser;
import dev.architect.profile.kerml.syntax.Printer;
import dev.architect.profiles.Finding;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.model.Snapshot;
import dev.architect.testkit.Ids;
import dev.architect.validation.SnapshotValidator;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * The KerML standard libraries as resident library items (ADR 0018, SV2-05): generated from the
 * pinned archives with stable IDs, every name resolved, kept identical through a text round trip,
 * and seen by every KerML model without being stored in it.
 */
class KermlLibrariesTest {
  static final ProfileEnvironment ENV = KermlProfileTest.env();
  static final Path CACHE = Path.of("..", "target", "standards");
  static final Path PACKAGE = Path.of("src/main/resources/dev/architect/profile/kerml/package");

  static List<Item> libraryItems() {
    var out = new ArrayList<Item>();
    for (var l : ENV.libraries().values()) out.addAll(l.items());
    return out;
  }

  @Test
  void theThreeKermlLibrariesAreResident() {
    var ids = ENV.libraries().keySet().stream().toList();
    assertEquals(
        List.of(
            KermlProfile.NS + ":DataTypeLibrary",
            KermlProfile.NS + ":FunctionLibrary",
            KermlProfile.NS + ":SemanticLibrary"),
        ids);
    for (var l : ENV.libraries().values()) assertTrue(l.resident(), l.id());
    assertEquals(3317, libraryItems().size());
    var real = ENV.libraries().get(KermlProfile.NS + ":DataTypeLibrary").named("Real");
    assertTrue(real.isPresent());
    assertEquals(StableIds.of("DataTypeLibrary", "::ScalarValues::Real"), real.get().id());
  }

  @Test
  void theLibrariesAreWhatTheGeneratorMakesOfThePinnedArchives() throws IOException {
    dev.architect.profile.kerml.syntax.Corpus.requireCache();
    var generated =
        LibraryGenerator.generate(
            KermlProfile.environmentWithoutLibraries(),
            Implicit.kerml(),
            ItemLookup.of(List.of()),
            CACHE,
            LibraryGenerator.KERML);
    assertEquals(
        List.of(), generated.problems().stream().filter(p -> !p.startsWith("note: ")).toList());
    for (var e : generated.files().entrySet())
      assertArrayEquals(
          Files.readAllBytes(PACKAGE.resolve(e.getKey())),
          e.getValue(),
          e.getKey() + " differs from a regeneration; rerun LibraryGenerator");
  }

  @Test
  void theLibrariesSurviveATextRoundTripUnchanged() {
    var items = libraryItems();
    var kerml = Kerml.of(ENV, ItemLookup.of(items));
    var roots = items.stream().filter(i -> i.ownerId() == null).map(Item::id).toList();
    var written = TextWriter.write(kerml, roots, Dialect.KERML);
    assertEquals(List.of(), written.problems());
    var text = Printer.print(written.root(), Dialect.KERML);
    var parsed = Parser.parse(text, Dialect.KERML);
    assertEquals(List.of(), parsed.diagnostics());
    var libraryOfTop = new HashMap<String, String>();
    for (var l : ENV.libraries().values())
      for (var r : l.roots())
        libraryOfTop.put(((Value.Text) r.values().get("name")).value(), l.id().split(":")[1]);
    var reread =
        TextReader.read(
            KermlProfile.environmentWithoutLibraries(),
            Implicit.kerml(),
            ItemLookup.of(List.of()),
            List.of(new TextReader.Source("written", parsed.root(), Dialect.KERML)),
            "",
            key ->
                StableIds.of(
                    libraryOfTop.getOrDefault(key.replaceFirst("^::", "").split("::|#|/")[0], "?"),
                    key));
    assertEquals(List.of(), reread.problems());
    var before = new TreeMap<UUID, Item>();
    for (var i : items) before.put(i.id(), i);
    var after = new TreeMap<UUID, Item>();
    for (var i : reread.items())
      // Library files keep no order for top-level items: the global namespace is not ordered.
      after.put(
          i.id(),
          i.ownerId() != null
              ? i
              : new Item(
                  i.id(), null, i.ownerRole(), null, i.stereotype(), i.values(), i.extensions()));
    assertEquals(before.keySet(), after.keySet());
    var differing =
        before.keySet().stream().filter(k -> !before.get(k).equals(after.get(k))).toList();
    assertEquals(List.of(), differing, "items changed by the round trip");
  }

  @Test
  void aModelResolvesAndReferencesLibraryElementsWithoutStoringThem() {
    var ids = Ids.seeded(11);
    var editor = new Editor(Snapshot.create(ids.get(), "Masses", ENV), ids, 100, Map.of());
    var root = editor.state().snapshot().modelId();
    var kerml = Kerml.of(ENV, editor.state().snapshot());
    var real = kerml.resolve(List.of("ScalarValues", "Real"), root, null);
    assertTrue(real.ok(), real.problem());
    var mass =
        editor
            .execute(
                new CreateItem(
                    null,
                    new StereotypeId(KermlProfile.NS, "Feature"),
                    root,
                    null,
                    new TreeMap<>(
                        Map.of(
                            "name",
                            new Value.Text("mass"),
                            "types",
                            new Value.Many(List.of(new Value.Ref(real.element())))))))
            .created()
            .getFirst();
    var snapshot = editor.state().snapshot();
    assertEquals(
        List.of(), new SnapshotValidator().all(snapshot).stream().map(Finding::code).toList());
    assertEquals(1, snapshot.items().size() - 1, "only the model's own feature is stored");
    assertTrue(snapshot.isResident(real.element()));
    // The feature inherits Base::things' members, such as 'that', through its implicit subsetting.
    var that = Kerml.of(ENV, snapshot).member(mass, "that", null, null);
    assertTrue(that.ok(), that.problem());
  }
}
