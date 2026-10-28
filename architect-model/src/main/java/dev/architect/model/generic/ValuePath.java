package dev.architect.model.generic;

import java.util.*;
import java.util.regex.Pattern;

/**
 * The address of a value inside an item: a property key followed by list indexes and structure
 * fields, written {@code ends[1].type}. Positions address list members only while editing; merges
 * and references to members use member IDs.
 */
public record ValuePath(List<Object> segments) {
  private static final Pattern SEGMENT = Pattern.compile("([A-Za-z][A-Za-z0-9_]*)|\\[(\\d+)]");

  public ValuePath {
    segments = List.copyOf(segments);
    if (segments.isEmpty() || !(segments.getFirst() instanceof String))
      throw new IllegalArgumentException("A path starts with a property key");
  }

  public static ValuePath parse(String text) {
    var segments = new ArrayList<Object>();
    var m = SEGMENT.matcher(text);
    int at = 0;
    while (at < text.length()) {
      if (at > 0 && text.charAt(at) == '.') at++;
      if (!m.find(at) || m.start() != at)
        throw new IllegalArgumentException("Invalid path " + text);
      segments.add(m.group(1) != null ? m.group(1) : (Object) Integer.parseInt(m.group(2)));
      at = m.end();
    }
    return new ValuePath(segments);
  }

  public static ValuePath of(String key) {
    return new ValuePath(List.of(key));
  }

  public String key() {
    return (String) segments.getFirst();
  }

  public ValuePath field(String name) {
    var copy = new ArrayList<>(segments);
    copy.add(name);
    return new ValuePath(copy);
  }

  public ValuePath index(int i) {
    var copy = new ArrayList<>(segments);
    copy.add(i);
    return new ValuePath(copy);
  }

  public ValuePath parent() {
    if (segments.size() == 1) throw new IllegalStateException("A key has no parent path");
    return new ValuePath(segments.subList(0, segments.size() - 1));
  }

  public Object last() {
    return segments.getLast();
  }

  @Override
  public String toString() {
    var out = new StringBuilder();
    for (var s : segments) {
      if (s instanceof Integer i) out.append('[').append(i).append(']');
      else out.append(out.isEmpty() ? "" : ".").append(s);
    }
    return out.toString();
  }
}
