package dev.architect.diagrams;

import java.util.*;

/**
 * What a node view shows, independent of position: its shape, keywords (for example «interface»),
 * name and compartments of member lines.
 *
 * @param italicName the name is italic (an abstract classifier)
 * @param compartments member compartments below the name, each a list of lines (possibly empty)
 * @param interfaces a port's provided and required interfaces, drawn as balls and sockets
 */
public record NodeContent(
    Shape shape,
    List<String> keywords,
    String name,
    boolean italicName,
    List<List<Line>> compartments,
    List<PortInterface> interfaces) {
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

  /** An interface a port provides (a ball) or requires (a socket). */
  public record PortInterface(String name, boolean provided) {
    public PortInterface {
      Objects.requireNonNull(name);
    }
  }

  public NodeContent {
    Objects.requireNonNull(shape);
    keywords = List.copyOf(keywords);
    Objects.requireNonNull(name);
    compartments = compartments.stream().map(List::copyOf).toList();
    interfaces = List.copyOf(interfaces);
  }

  /** Content without port interfaces. */
  public NodeContent(
      Shape shape,
      List<String> keywords,
      String name,
      boolean italicName,
      List<List<Line>> compartments) {
    this(shape, keywords, name, italicName, compartments, List.of());
  }
}
