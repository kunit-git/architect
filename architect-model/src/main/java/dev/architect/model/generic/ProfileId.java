package dev.architect.model.generic;

/**
 * The namespace identifying an Architect profile, for example {@code com.example.services}. The
 * {@code org.architect} namespace is reserved for bundled profiles (ADR 0012 §2).
 */
public record ProfileId(String value) implements Comparable<ProfileId> {
  public ProfileId {
    if (!Ids.NAMESPACE.matcher(value).matches())
      throw new IllegalArgumentException("Invalid profile ID: " + value);
  }

  public boolean isReserved() {
    return Ids.isReserved(value);
  }

  @Override
  public int compareTo(ProfileId other) {
    return value.compareTo(other.value);
  }

  @Override
  public String toString() {
    return value;
  }
}
