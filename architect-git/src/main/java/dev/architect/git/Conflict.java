package dev.architect.git;

import dev.architect.model.json.JsonValue;
import java.util.*;

/**
 * An incompatible change that the semantic merge does not decide. Each conflict shows the values of
 * all three revisions and is resolved by choosing one of them (or, for a field, a new value); see
 * {@link Resolution}.
 *
 * @param id stable key for a resolution: the record's path, plus {@code #field} for a field
 * @param field the conflicting field path, or null when the whole record conflicts
 * @param base value in the common ancestor: the field's JSON value, or for a record-level conflict
 *     the record's whole JSON object; null when absent
 * @param baseText {@code base} for display, with referenced elements by name
 * @param label the record, for example "Class Sales::Order" or "Node view Order on Overview"
 * @param affected elements and diagrams involved: the record (or the view's diagram and element)
 *     and elements a conflicting reference field points to on any side, sorted
 */
public record Conflict(
    String id,
    Kind kind,
    RecordRef ref,
    String field,
    String label,
    JsonValue base,
    JsonValue ours,
    JsonValue theirs,
    String baseText,
    String oursText,
    String theirsText,
    List<UUID> affected) {
  public enum Kind {
    /** Both sides changed the same field to different values. */
    PROPERTY("Both sides changed this property differently."),
    /** Both sides moved the element to different owners. */
    OWNER("Both sides moved the element to different owners."),
    /** Both sides gave the ordered member different positions. */
    ORDER("Both sides moved the member to different positions in its ordered list."),
    /** One side deleted the record and the other side changed it. */
    DELETE_EDIT("One side deleted this record and the other side changed it."),
    /** One side deleted the diagram and the other side changed it or its views. */
    DIAGRAM_DELETE_EDIT(
        "One side deleted this diagram and the other side changed it or its views."),
    /** Both sides added a record with the same ID but different content. */
    ADD_ADD("Both sides added this record with different content."),
    /** Every field merges, but the combination is not a valid record. */
    INVALID_COMBINATION("The field changes of both sides do not combine into a valid record.");

    private final String explanation;

    Kind(String explanation) {
      this.explanation = explanation;
    }

    public String explanation() {
      return explanation;
    }
  }

  public Conflict {
    Objects.requireNonNull(id);
    Objects.requireNonNull(kind);
    Objects.requireNonNull(ref);
    affected = List.copyOf(new TreeSet<>(affected));
  }

  /** True when a new value may be given instead of choosing a side. */
  public boolean acceptsValue() {
    return field != null;
  }

  /** The value of one side. */
  public JsonValue value(Resolution.Side side) {
    return switch (side) {
      case BASE -> base;
      case OURS -> ours;
      case THEIRS -> theirs;
    };
  }

  public String text(Resolution.Side side) {
    return switch (side) {
      case BASE -> baseText;
      case OURS -> oursText;
      case THEIRS -> theirsText;
    };
  }

  /** One line for reports, for example {@code PROPERTY Class Sales::Order name: base … }. */
  @Override
  public String toString() {
    return kind
        + " "
        + label
        + (field == null ? "" : " " + field)
        + ": base "
        + baseText
        + ", ours "
        + oursText
        + ", theirs "
        + theirsText;
  }
}
