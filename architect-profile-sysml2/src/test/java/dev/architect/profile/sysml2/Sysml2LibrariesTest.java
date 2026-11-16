package dev.architect.profile.sysml2;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.Value;
import dev.architect.profile.kerml.mapping.StableIds;
import dev.architect.profile.kerml.mapping.TextReader;
import dev.architect.profile.kerml.mapping.TextWriter;
import dev.architect.profile.kerml.semantics.Kerml;
import dev.architect.profile.kerml.syntax.Dialect;
import dev.architect.profile.kerml.syntax.Parser;
import dev.architect.profile.kerml.syntax.Printer;
import dev.architect.profiles.ProfileEnvironment;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * The SysML 2.0 standard libraries as resident library items (ADR 0018, SV2-05): generated from the
 * seven pinned archives against the KerML libraries, every name resolved, identical through a SysML
 * text round trip, and present in every SysML model without being stored in it.
 */
class Sysml2LibrariesTest {
  static final ProfileEnvironment ENV = Sysml2Environments.sysml();
  static final Path CACHE = Path.of("..", "target", "standards");
  static final Path PACKAGE = Path.of("src/main/resources/dev/architect/profile/sysml2/package");

  static void requireCache() {
    boolean present =
        Sysml2Libraries.ARCHIVES.stream()
            .allMatch(a -> Files.isRegularFile(CACHE.resolve(a.path())));
    if (!present && Boolean.getBoolean("architect.standards.required"))
      throw new AssertionError(
          "The pinned SysML artifacts are missing from "
              + CACHE.toAbsolutePath().normalize()
              + "; run: python scripts/standards.py fetch --standard SysML --metamodels-only");
    assumeTrue(present, "run scripts/standards.py fetch for the SysML artifacts");
  }

  /** The SysML package's own libraries (the KerML ones come with its dependency). */
  static List<Item> sysmlLibraryItems() {
    var out = new ArrayList<Item>();
    for (var l : ENV.libraries().values())
      if (l.id().startsWith(Sysml2Profile.ID + ":")) out.addAll(l.items());
    return out;
  }

  @Test
  void theSysmlAndKermlLibrariesAreResident() {
    for (var l : ENV.libraries().values()) assertTrue(l.resident(), l.id());
    assertEquals(12131, sysmlLibraryItems().size());
    var ids = ENV.libraries().keySet();
    assertTrue(ids.contains(Sysml2Profile.ID + ":SystemsLibrary"), ids.toString());
    assertTrue(ids.contains("org.architect.kerml:SemanticLibrary"), ids.toString());
    var parts =
        ENV.libraries().get(Sysml2Profile.ID + ":SystemsLibrary").roots().stream()
            .filter(
                r -> r.values().get("name") instanceof Value.Text t && t.value().equals("Parts"))
            .findFirst();
    assertTrue(parts.isPresent());
    assertEquals(StableIds.of("SystemsLibrary", "::Parts"), parts.get().id());
  }

  @Test
  void theLibrariesAreWhatTheGeneratorMakesOfThePinnedArchives() throws IOException {
    requireCache();
    var generated = Sysml2Libraries.generate(CACHE);
    assertEquals(
        List.of(), generated.problems().stream().filter(p -> !p.startsWith("note: ")).toList());
    for (var e : generated.files().entrySet()) {
      assertTrue(e.getValue().length < 1 << 20, e.getKey() + " is over the per-file limit");
      assertArrayEquals(
          Files.readAllBytes(PACKAGE.resolve(e.getKey())),
          e.getValue(),
          e.getKey() + " differs from a regeneration; rerun Sysml2Libraries");
    }
    var manifest = Files.readString(PACKAGE.resolve("profile.json"));
    assertTrue(
        manifest.contains(Sysml2Libraries.listing(generated.files().keySet())),
        "profile.json does not list the generated libraries; rerun Sysml2Libraries");
  }

  @Test
  void theLibrariesSurviveASysmlTextRoundTripUnchanged() {
    var items = sysmlLibraryItems();
    var language = Sysml2Language.SYSML;
    var kerml = Kerml.of(ENV, ItemLookup.of(items), language.implicit());
    var roots = items.stream().filter(i -> i.ownerId() == null).map(Item::id).toList();
    var written = TextWriter.write(kerml, roots, language);
    assertEquals(List.of(), written.problems());
    var text = Printer.print(written.root(), Dialect.SYSML);
    var parsed = Parser.parse(text, Dialect.SYSML);
    assertEquals(List.of(), parsed.diagnostics());
    // Item IDs are keyed by the archive a top-level package comes from.
    var archiveOfTop = new HashMap<String, String>();
    for (var l : ENV.libraries().values()) {
      var id = l.id().substring(l.id().indexOf(':') + 1);
      var archive =
          Sysml2Libraries.ARCHIVES.stream()
              .map(a -> a.id())
              .filter(id::startsWith)
              .max(Comparator.comparingInt(String::length));
      if (archive.isEmpty()) continue;
      for (var r : l.roots())
        archiveOfTop.put(((Value.Text) r.values().get("name")).value(), archive.get());
    }
    var reread =
        TextReader.read(
            Sysml2Profile.environmentWithoutLibraries(),
            language,
            ItemLookup.of(List.of()),
            List.of(new TextReader.Source("written", parsed.root(), Dialect.SYSML)),
            "",
            key ->
                StableIds.of(
                    archiveOfTop.getOrDefault(key.replaceFirst("^::", "").split("::|#|/")[0], "?"),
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
}
