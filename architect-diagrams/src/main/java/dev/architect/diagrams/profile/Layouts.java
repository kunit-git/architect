package dev.architect.diagrams.profile;

import dev.architect.profiles.DiagramType;
import java.util.*;

/**
 * The scene layouts installed in this Architect, by layout ID: {@code free} and {@code sequence}
 * always, and the layout services the installed capabilities register ({@link #of}). Profiles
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

  /**
   * The built-in layouts and every layout service {@code capabilities} register, by capability ID;
   * a layout capability whose service is not a {@link SceneLayout} is not drawn here.
   */
  public static Layouts of(dev.architect.profiles.Capabilities capabilities) {
    var installed = new TreeMap<String, SceneLayout>();
    capabilities
        .services(dev.architect.profiles.LayoutService.class)
        .forEach(
            (id, service) -> {
              if (service instanceof SceneLayout layout) installed.put(id, layout);
            });
    return new Layouts(installed);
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
