package dev.architect.profiles.views;

import dev.architect.model.generic.StereotypeId;
import java.util.*;

/**
 * The configuration of one matrix, kept with its diagram as the extension {@value
 * ViewSpecs#MATRIX}: where its rows and columns come from and the relationships it shows. Rows are
 * the relationships' sources (first role) and columns their targets; a new cell creates the first
 * relationship.
 */
public record MatrixSpec(Axis rows, Axis columns, List<StereotypeId> relationships) {
  public MatrixSpec {
    Objects.requireNonNull(rows);
    Objects.requireNonNull(columns);
    relationships = List.copyOf(relationships);
  }

  /** One axis: elements of {@code types} under {@code scope} (null: the diagram's owner). */
  public record Axis(UUID scope, boolean recursive, Set<StereotypeId> types) {
    public Axis {
      types = Collections.unmodifiableSortedSet(new TreeSet<>(types));
    }

    public UUID scopeOr(UUID owner) {
      return scope == null ? owner : scope;
    }

    public Axis withScope(UUID newScope, boolean newRecursive) {
      return new Axis(newScope, newRecursive, types);
    }

    public Axis withTypes(Set<StereotypeId> newTypes) {
      return new Axis(scope, recursive, newTypes);
    }
  }

  public MatrixSpec withRows(Axis axis) {
    return new MatrixSpec(axis, columns, relationships);
  }

  public MatrixSpec withColumns(Axis axis) {
    return new MatrixSpec(rows, axis, relationships);
  }

  public MatrixSpec withRelationships(List<StereotypeId> newRelationships) {
    return new MatrixSpec(rows, columns, newRelationships);
  }
}
