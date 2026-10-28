package dev.architect.model.generic;

/** Qualified identity of a diagram type, {@code <profile namespace>:<Name>}. */
public record DiagramTypeId(String namespace, String name) implements Comparable<DiagramTypeId> {
  public DiagramTypeId {
    if (!Ids.NAMESPACE.matcher(namespace).matches())
      throw new IllegalArgumentException("Invalid profile namespace: " + namespace);
    if (!Ids.NAME.matcher(name).matches())
      throw new IllegalArgumentException("Invalid diagram type name: " + name);
  }

  public static DiagramTypeId parse(String qualified) {
    int colon = qualified.indexOf(':');
    if (colon < 0) throw new IllegalArgumentException("Unqualified diagram type ID: " + qualified);
    return new DiagramTypeId(qualified.substring(0, colon), qualified.substring(colon + 1));
  }

  @Override
  public int compareTo(DiagramTypeId other) {
    return toString().compareTo(other.toString());
  }

  @Override
  public String toString() {
    return namespace + ":" + name;
  }
}
