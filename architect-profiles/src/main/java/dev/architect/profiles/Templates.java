package dev.architect.profiles;

import dev.architect.model.generic.Ids;
import java.util.*;
import java.util.function.Function;

/**
 * Text templates of notation and messages: literal text with {@code {key}} placeholders naming
 * properties (or structure fields); {@code {{} and {@code }}} write braces. Templates only
 * substitute values; they have no conditionals or calls.
 */
public final class Templates {
  private Templates() {}

  public sealed interface Part {
    record Literal(String text) implements Part {}

    record Placeholder(String key) implements Part {}
  }

  /** The parts of a template; throws {@link IllegalArgumentException} on unbalanced braces. */
  public static List<Part> parse(String template) {
    var parts = new ArrayList<Part>();
    var text = new StringBuilder();
    for (int i = 0; i < template.length(); i++) {
      char c = template.charAt(i);
      if (c == '{' && i + 1 < template.length() && template.charAt(i + 1) == '{') {
        text.append('{');
        i++;
      } else if (c == '}' && i + 1 < template.length() && template.charAt(i + 1) == '}') {
        text.append('}');
        i++;
      } else if (c == '{') {
        int end = template.indexOf('}', i);
        if (end < 0) throw new IllegalArgumentException("unclosed { at " + i);
        var key = template.substring(i + 1, end);
        if (!Ids.KEY.matcher(key).matches())
          throw new IllegalArgumentException("not a property key: {" + key + "}");
        if (!text.isEmpty()) parts.add(new Part.Literal(text.toString()));
        text.setLength(0);
        parts.add(new Part.Placeholder(key));
        i = end;
      } else if (c == '}') throw new IllegalArgumentException("unmatched } at " + i);
      else text.append(c);
    }
    if (!text.isEmpty()) parts.add(new Part.Literal(text.toString()));
    return parts;
  }

  public static List<String> placeholders(String template) {
    return parse(template).stream()
        .filter(Part.Placeholder.class::isInstance)
        .map(p -> ((Part.Placeholder) p).key())
        .toList();
  }

  public static String render(String template, Function<String, String> values) {
    var out = new StringBuilder();
    for (var part : parse(template))
      switch (part) {
        case Part.Literal l -> out.append(l.text());
        case Part.Placeholder p ->
            out.append(Objects.requireNonNullElse(values.apply(p.key()), ""));
      }
    return out.toString();
  }
}
