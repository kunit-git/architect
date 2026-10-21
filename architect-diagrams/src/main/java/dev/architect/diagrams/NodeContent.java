package dev.architect.diagrams;

import java.util.*;

/**
 * What a node view shows, independent of position: its shape, keywords (for example «interface»),
 * name and compartments of member lines.
 *
 * @param italicName the name is italic (an abstract classifier)
 * @param compartments member compartments below the name, each a list of lines (possibly empty)
 */
public record NodeContent(
    Shape shape,
    List<String> keywords,
    String name,
    boolean italicName,
    List<List<Line>> compartments) {
  public enum Shape {
    /** A rectangle with a name compartment and optional member compartments. */
    CLASSIFIER,
    /** A folder: a tab above a body showing the name. */
    PACKAGE,
    /** A small square on a component boundary, labelled outside. */
    PORT,
    /** A view whose element no longer exists (for example after a merge). */
    MISSING
  }

  /** One member line; static members are underlined, abstract operations italic. */
  public record Line(String text, boolean underline, boolean italic) {
    public Line {
      Objects.requireNonNull(text);
    }
  }

  public NodeContent {
    Objects.requireNonNull(shape);
    keywords = List.copyOf(keywords);
    Objects.requireNonNull(name);
    compartments = compartments.stream().map(List::copyOf).toList();
  }
}
