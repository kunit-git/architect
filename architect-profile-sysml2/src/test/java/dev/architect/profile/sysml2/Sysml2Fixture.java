package dev.architect.profile.sysml2;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.Editor;
import dev.architect.commands.generic.ImportItems;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.Text;
import dev.architect.profile.kerml.mapping.StableIds;
import dev.architect.profile.kerml.mapping.TextReader;
import dev.architect.profile.kerml.syntax.Dialect;
import dev.architect.profile.kerml.syntax.Parser;
import dev.architect.profiles.Finding;
import dev.architect.profiles.model.Snapshot;
import dev.architect.testkit.Ids;
import dev.architect.validation.SnapshotValidator;
import java.util.*;

/**
 * A SysML model read from text into an editor, with its validation findings: the fixture of the
 * semantics and constraint tests, each case a valid text and an edit or variant that breaks it.
 */
abstract class Sysml2Fixture {
  final java.util.function.Supplier<UUID> ids = Ids.seeded(21);
  final Editor editor =
      new Editor(
          Snapshot.create(ids.get(), "Semantics", Sysml2Environments.sysml()), ids, 100, Map.of());

  /** Reads {@code text} into the model, its top-level elements owned by the root. */
  void load(String text) {
    var parsed = Parser.parse(text, Dialect.SYSML);
    assertEquals(List.of(), parsed.diagnostics());
    var read =
        TextReader.read(
            Sysml2Environments.sysml(),
            Sysml2Language.SYSML,
            ItemLookup.of(List.of()),
            List.of(new TextReader.Source("text", parsed.root(), Dialect.SYSML)),
            "",
            key -> StableIds.of("Semantics", key));
    assertEquals(List.of(), read.problems());
    var root = editor.state().snapshot().modelId();
    var items = new ArrayList<Item>();
    for (var i : read.items())
      items.add(
          i.ownerId() != null
              ? i
              : new Item(
                  i.id(), root, null, i.order(), i.stereotype(), i.values(), i.extensions()));
    try {
      editor.execute(new ImportItems("text", items));
    } catch (dev.architect.commands.CommandException e) {
      var counts = new TreeMap<String, Integer>();
      for (var d : e.problems())
        counts.merge(
            d.code() + " " + d.path() + ": " + d.message().replaceAll("[0-9a-f-]{36}", "ID"),
            1,
            Integer::sum);
      counts.forEach((k, v) -> System.out.println("STRUCT " + v + " " + k));
      throw e;
    }
  }

  List<String> codes() {
    return new SnapshotValidator()
        .all(editor.state().snapshot()).stream().map(f -> f.diagnostic().code()).sorted().toList();
  }

  List<Finding> findings(String code) {
    return new SnapshotValidator()
        .all(editor.state().snapshot()).stream()
            .filter(f -> f.diagnostic().code().equals(code))
            .toList();
  }

  Item named(String name) {
    return editor.state().snapshot().items().stream()
        .filter(i -> i.values().get("name") instanceof Text t && t.value().equals(name))
        .findFirst()
        .orElseThrow(() -> new AssertionError("no " + name));
  }

  Value value(UUID id, String key) {
    return editor.state().snapshot().item(id).orElseThrow().values().get(key);
  }

  Value value(String name, String key) {
    return editor.state().snapshot().item(named(name).id()).orElseThrow().values().get(key);
  }
}
