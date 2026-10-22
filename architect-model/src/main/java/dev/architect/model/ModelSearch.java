package dev.architect.model;

import java.util.*;

/**
 * Scoped text search over one snapshot: names (through the index) and, optionally, documentation.
 * Matching is a case-insensitive, locale-independent substring test. A scope limits results to an
 * element and everything it owns, directly or indirectly, including the diagrams they own.
 */
public final class ModelSearch {
  private ModelSearch() {}

  /**
   * @param text the text to find; must not be blank
   * @param scopeId an element whose subtree is searched, or null for the whole model
   * @param kinds element kinds to include; empty includes every kind
   * @param diagrams whether diagrams are included
   * @param inDocumentation whether documentation text is searched as well as names
   */
  public record Query(
      String text,
      UUID scopeId,
      Set<ElementKind> kinds,
      boolean diagrams,
      boolean inDocumentation) {
    public Query {
      Objects.requireNonNull(text);
      if (text.isBlank()) throw new IllegalArgumentException("Search text must not be blank");
      kinds = kinds.isEmpty() ? Set.of() : Collections.unmodifiableSet(EnumSet.copyOf(kinds));
    }

    /** Names and documentation of every element and diagram in the model. */
    public static Query everywhere(String text) {
      return new Query(text, null, Set.of(), true, true);
    }
  }

  /**
   * One match.
   *
   * @param field {@code name} or {@code documentation}: where the text was found first
   * @param excerpt the matching name, or the documentation line containing the match (shortened)
   */
  public record Hit(UUID id, boolean diagram, String field, String excerpt) {}

  public static final int EXCERPT_LENGTH = 80;

  /** Matches sorted by name (case-insensitive), then ID. */
  public static List<Hit> search(ModelSnapshot snapshot, ModelIndex index, Query query) {
    if (query.scopeId() != null && snapshot.element(query.scopeId()).isEmpty())
      throw new IllegalArgumentException("No element " + query.scopeId() + " to search in");
    var needle = query.text().toLowerCase(Locale.ROOT);
    var hits = new LinkedHashMap<UUID, Hit>();
    for (var id : index.search(query.text())) {
      var element = snapshot.elements().get(id);
      if (element != null && accepts(snapshot, query, element))
        hits.put(id, new Hit(id, false, "name", ModelIndex.nameOf(element)));
      var diagram = snapshot.diagrams().get(id);
      if (diagram != null && accepts(snapshot, query, diagram))
        hits.put(id, new Hit(id, true, "name", diagram.name()));
    }
    if (query.inDocumentation()) {
      for (var element : snapshot.elements().values())
        if (!hits.containsKey(element.id()) && accepts(snapshot, query, element))
          excerpt(element.documentation(), needle)
              .ifPresent(
                  line ->
                      hits.put(element.id(), new Hit(element.id(), false, "documentation", line)));
      for (var diagram : snapshot.diagrams().values())
        if (!hits.containsKey(diagram.id()) && accepts(snapshot, query, diagram))
          excerpt(diagram.documentation(), needle)
              .ifPresent(
                  line ->
                      hits.put(diagram.id(), new Hit(diagram.id(), true, "documentation", line)));
    }
    var out = new ArrayList<>(hits.values());
    out.sort(
        Comparator.comparing((Hit h) -> label(snapshot, h).toLowerCase(Locale.ROOT))
            .thenComparing(Hit::id));
    return out;
  }

  private static String label(ModelSnapshot snapshot, Hit hit) {
    return hit.diagram()
        ? snapshot.diagrams().get(hit.id()).name()
        : snapshot.elements().get(hit.id()).label();
  }

  private static boolean accepts(ModelSnapshot snapshot, Query query, Element element) {
    if (!query.kinds().isEmpty() && !query.kinds().contains(element.kind())) return false;
    return query.scopeId() == null || isWithin(snapshot, element.id(), query.scopeId());
  }

  private static boolean accepts(ModelSnapshot snapshot, Query query, Diagram diagram) {
    if (!query.diagrams()) return false;
    return query.scopeId() == null || isWithin(snapshot, diagram.ownerId(), query.scopeId());
  }

  /** True if {@code id} is {@code ancestor} or is owned by it, directly or indirectly. */
  public static boolean isWithin(ModelSnapshot snapshot, UUID id, UUID ancestor) {
    var seen = new HashSet<UUID>();
    for (var current = id; current != null && seen.add(current); ) {
      if (current.equals(ancestor)) return true;
      current = snapshot.element(current).map(Element::ownerId).orElse(null);
    }
    return false;
  }

  /** The first line of {@code text} containing {@code needle} (lower case), shortened. */
  static Optional<String> excerpt(String text, String needle) {
    if (text.isEmpty()) return Optional.empty();
    for (var line : text.split("\n", -1)) {
      int at = line.toLowerCase(Locale.ROOT).indexOf(needle);
      if (at < 0) continue;
      var trimmed = line.strip();
      if (trimmed.length() <= EXCERPT_LENGTH) return Optional.of(trimmed);
      int start = Math.max(0, Math.min(at - 20, line.length() - EXCERPT_LENGTH));
      var cut = line.substring(start, Math.min(line.length(), start + EXCERPT_LENGTH)).strip();
      return Optional.of((start > 0 ? "…" : "") + cut + "…");
    }
    return Optional.empty();
  }
}
