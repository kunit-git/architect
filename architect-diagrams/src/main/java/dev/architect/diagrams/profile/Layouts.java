package dev.architect.diagrams.profile;

import dev.architect.profiles.DiagramType;
import java.util.*;

/**
 * The scene layouts installed in this Architect, by layout ID: {@code free} and {@code sequence}
 * always, and the implementations of layout capabilities the composition root registers. Profiles
 * select one by ID and cannot add their own (ADR 0014 §1).
 */
public record Layouts(SortedMap<String, SceneLayout> installed) {
  public Layouts {
    var copy = new TreeMap<>(installed);
    copy.put(DiagramType.FREE_LAYOUT, SceneLayout.FREE);
    copy.put(DiagramType.SEQUENCE_LAYOUT, SequenceLayout.STANDARD);
    installed = Collections.unmodifiableSortedMap(copy);
  }

  /** Only the built-in layouts. */
  public static Layouts standard() {
    return new Layouts(new TreeMap<>());
  }

  public Layouts with(String id, SceneLayout layout) {
    var copy = new TreeMap<>(installed);
    copy.put(Objects.requireNonNull(id), Objects.requireNonNull(layout));
    return new Layouts(copy);
  }

  public Optional<SceneLayout> find(String id) {
    return Optional.ofNullable(installed.get(id));
  }
}
