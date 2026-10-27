package dev.architect.profiles.prototype;

import java.util.Objects;

/** A diagnostic with a stable code and the path of the offending definition or value. */
public record Problem(String code, String path, String message) implements Comparable<Problem> {
  public Problem {
    Objects.requireNonNull(code);
    Objects.requireNonNull(path);
    Objects.requireNonNull(message);
  }

  @Override
  public int compareTo(Problem other) {
    int c = path.compareTo(other.path);
    return c != 0 ? c : code.compareTo(other.code);
  }

  @Override
  public String toString() {
    return code + " " + path + ": " + message;
  }
}
