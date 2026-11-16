package dev.architect.profiles;

import dev.architect.model.Severity;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import java.util.*;
import java.util.function.Supplier;

/**
 * The contract of a text notation (ADR 0018): a reviewed Java service, installed under a capability
 * ID that a profile requires and named by a text view ({@code "kind": "text"}), that prints the
 * members of a scope as text and reads an edited text back as records. Desktop, CLI and MCP share
 * it, and {@code architect-commands} turns a {@link TextChange} into one transaction, so no front
 * end builds edits from text.
 *
 * <p>Contract: {@link #print} is deterministic, so a client that names a revision can be answered
 * by reprinting it. {@link #parse} of an unchanged print is an empty change. A changed text keeps
 * the identity of what it still holds (a rename in the text keeps the element's ID, and with it its
 * diagram views), and keeps what the text does not carry: the order keys of siblings that did not
 * move, the member IDs of structures and the extensions. What the scope held and the text no longer
 * does is a deletion. What cannot be matched or expressed is a note, never a guess.
 */
public interface TextNotation {
  /** A character range of a text, {@code start} inclusive, {@code end} exclusive. */
  record Range(int start, int end) {
    public Range {
      if (start < 0 || end < start) throw new IllegalArgumentException(start + ".." + end);
    }
  }

  /**
   * A highlighted range: {@code kind} is {@code keyword}, {@code name}, {@code string}, {@code
   * number}, {@code comment}, {@code operator} or {@code text}.
   */
  record Token(Range range, String kind) {}

  /** A printed scope: its text, the range each element was printed at and the tokens. */
  record Rendering(String text, Map<UUID, Range> spans, List<Token> tokens) {
    public Rendering {
      Objects.requireNonNull(text);
      spans = Map.copyOf(spans);
      tokens = List.copyOf(tokens);
    }

    /** The element printed innermost at {@code offset}, if any. */
    public Optional<UUID> elementAt(int offset) {
      UUID best = null;
      Range bestRange = null;
      for (var e : spans.entrySet()) {
        var r = e.getValue();
        if (r.start() <= offset
            && offset <= r.end()
            && (bestRange == null || r.end() - r.start() < bestRange.end() - bestRange.start())) {
          best = e.getKey();
          bestRange = r;
        }
      }
      return Optional.ofNullable(best);
    }
  }

  /** A problem at a range of the text: a syntax error, or a name that does not resolve. */
  record TextDiagnostic(Severity severity, Range range, String message) {}

  /**
   * What an edited text changes: complete records to create or replace, the IDs to delete (with
   * what depends on them), the problems of the text and notes on what could not be matched or
   * expressed. A change with an error diagnostic must not be applied.
   */
  record TextChange(
      List<Item> records,
      Set<UUID> deletions,
      List<TextDiagnostic> diagnostics,
      List<String> notes) {
    public TextChange {
      records = List.copyOf(records);
      deletions = Collections.unmodifiableSortedSet(new TreeSet<>(deletions));
      diagnostics = List.copyOf(diagnostics);
      notes = List.copyOf(notes);
    }

    /** True if the text has no errors. */
    public boolean ok() {
      return diagnostics.stream().noneMatch(d -> d.severity() == Severity.ERROR);
    }

    /** True if applying it changes nothing. */
    public boolean empty() {
      return records.isEmpty() && deletions.isEmpty();
    }
  }

  /** The members of {@code scope} (an element of {@code model}) as text. */
  Rendering print(ProfileEnvironment env, ItemLookup model, UUID scope);

  /**
   * {@code text}, edited from {@code previous} (the print of the same scope that the editor showed;
   * null to reprint it from {@code model}), as a change to {@code model}; new elements take their
   * IDs from {@code ids}.
   */
  TextChange parse(
      ProfileEnvironment env,
      ItemLookup model,
      UUID scope,
      String text,
      Rendering previous,
      Supplier<UUID> ids);

  /** The highlighting of {@code text}, which need not parse. */
  List<Token> tokens(String text);
}
