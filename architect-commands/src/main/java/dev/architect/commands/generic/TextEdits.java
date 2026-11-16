package dev.architect.commands.generic;

import dev.architect.model.Diagnostic;
import dev.architect.model.Severity;
import dev.architect.model.generic.Diagram;
import dev.architect.profiles.DiagramType;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.TextNotation;
import dev.architect.profiles.model.Snapshot;
import java.util.*;
import java.util.function.Supplier;

/**
 * Text views and text edits (ADR 0018): the notation a model's text is printed and read with, and
 * an edited text as one edit. Desktop, CLI and MCP all apply text through here, so they behave
 * alike: a text with errors is refused, and a change is one {@link ImportItems} with deletions, one
 * undo step and one preview.
 */
public final class TextEdits {
  private TextEdits() {}

  /** The notation of a text view, when it is installed. */
  public static Optional<TextNotation> notation(Snapshot snapshot, Diagram view) {
    var env = snapshot.environment();
    return env.diagramType(view.type()).flatMap(env::textNotation);
  }

  /** The notation of the model's first text view type, when there is one and it is installed. */
  public static Optional<TextNotation> notation(ProfileEnvironment env) {
    for (DiagramType t : env.diagramTypes()) {
      var n = env.textNotation(t);
      if (n.isPresent()) return n;
    }
    return Optional.empty();
  }

  /** The text of {@code scope}. */
  public static TextNotation.Rendering print(TextNotation notation, Snapshot snapshot, UUID scope) {
    requireScope(snapshot, scope);
    return notation.print(snapshot.environment(), snapshot, scope);
  }

  /** {@code text}, edited from {@code previous} (null: the current print), as a change. */
  public static TextNotation.TextChange read(
      TextNotation notation,
      Snapshot snapshot,
      UUID scope,
      String text,
      TextNotation.Rendering previous,
      Supplier<UUID> ids) {
    requireScope(snapshot, scope);
    return notation.parse(snapshot.environment(), snapshot, scope, text, previous, ids);
  }

  /** The edit that applies {@code change}; refused when its text has errors. */
  public static Edit edit(TextNotation.TextChange change) {
    if (!change.ok()) {
      var problems = new ArrayList<Diagnostic>();
      for (var d : change.diagnostics())
        if (d.severity() == Severity.ERROR)
          problems.add(
              Diagnostic.error(
                  "TEXT_INVALID", d.range().start() + ".." + d.range().end(), d.message()));
      throw new dev.architect.commands.CommandException(problems);
    }
    return new ImportItems("Edit text", change.records(), change.deletions());
  }

  private static void requireScope(Snapshot snapshot, UUID scope) {
    if (snapshot.item(scope).isEmpty() || snapshot.environment().isResident(scope))
      throw Reject.of(Reject.NOT_FOUND, "No model element " + scope, scope);
  }
}
