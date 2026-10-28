package dev.architect.model.generic;

/**
 * Qualified identity of an Architect stereotype, {@code <profile namespace>:<Name>}, for example
 * {@code org.architect.uml:Class}. It is independent of the package version and is not a UML
 * stereotype (ADR 0012 §1–2).
 */
public record StereotypeId(String namespace, String name) implements Comparable<StereotypeId> {
  public StereotypeId {
    if (!Ids.NAMESPACE.matcher(namespace).matches())
      throw new IllegalArgumentException("Invalid profile namespace: " + namespace);
    if (!Ids.NAME.matcher(name).matches())
      throw new IllegalArgumentException("Invalid stereotype name: " + name);
  }

  public static StereotypeId parse(String qualified) {
    int colon = qualified.indexOf(':');
    if (colon < 0) throw new IllegalArgumentException("Unqualified stereotype ID: " + qualified);
    return new StereotypeId(qualified.substring(0, colon), qualified.substring(colon + 1));
  }

  public ProfileId profile() {
    return new ProfileId(namespace);
  }

  @Override
  public int compareTo(StereotypeId other) {
    return toString().compareTo(other.toString());
  }

  @Override
  public String toString() {
    return namespace + ":" + name;
  }
}
