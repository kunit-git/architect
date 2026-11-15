package dev.architect.testkit;

import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.StereotypeId;
import dev.architect.profiles.Conformance;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.PropertyDescriptor;
import dev.architect.profiles.ValueType;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * A reviewed coverage map of a standard's inventory (docs/standards/README.md): one row per
 * inventory row, {@code id,outcome,evidence,note}, sorted by id. The coverage tests of the bundled
 * profiles read it with {@link #read} and check each evidence token with {@link #resolve}.
 *
 * <p>Evidence tokens, separated by spaces: {@code S} a stereotype, {@code S.key} a property
 * (inherited ones included), {@code S.key[].field} a structure field, {@code S.key=literal} an
 * enumeration literal, {@code S/role} a containment role, {@code S#role} a connection role, {@code
 * rule:CODE} a declarative constraint, {@code check:CODE} a capability check, {@code generic:CODE}
 * a built-in finding of every profile model, {@code diagram:Type} a diagram type, {@code
 * library:Library/Name} an item of a library of the package and {@code notation:Presentation} a
 * presentation.
 */
public final class CoverageMap {
  private CoverageMap() {}

  /** One row of a coverage map. */
  public record Row(String id, String outcome, String evidence, String note) {}

  /** The rows of {@code file} by id; fails on a duplicate or unsorted row. */
  public static SortedMap<String, Row> read(Path file) throws IOException {
    var rows = new TreeMap<String, Row>();
    String previous = null;
    for (var r : Csv.read(file)) {
      var row = new Row(r.get("id"), r.get("outcome"), r.get("evidence"), r.get("note"));
      if (rows.put(row.id(), row) != null) throw new AssertionError("duplicate row " + row.id());
      if (previous != null && previous.compareTo(row.id()) > 0)
        throw new AssertionError("coverage rows are not sorted by id at " + row.id());
      previous = row.id();
    }
    return rows;
  }

  /**
   * Why {@code token} names nothing in the profile of namespace {@code ns}, or null; {@code
   * genericCodes} are the built-in finding codes beyond {@link Conformance#CODES}.
   */
  public static String resolve(
      ProfileEnvironment env, String ns, String token, Set<String> genericCodes) {
    if (token.startsWith("generic:")) {
      var code = token.substring("generic:".length());
      return Conformance.CODES.contains(code) || genericCodes.contains(code)
          ? null
          : "is no built-in finding";
    }
    if (token.startsWith("library:")) {
      // library:Library/Name, an item of a library of the bundled package.
      var rest = token.substring("library:".length());
      int slash = rest.indexOf('/');
      var library = env.library(ns + ":" + (slash < 0 ? rest : rest.substring(0, slash)));
      if (library.isEmpty()) return "is no library";
      if (slash < 0) return null;
      return library.get().named(rest.substring(slash + 1)).isPresent()
          ? null
          : "is no item of the library";
    }
    if (token.startsWith("diagram:"))
      return env.diagramType(new DiagramTypeId(ns, token.substring("diagram:".length())))
              .isPresent()
          ? null
          : "is no diagram type";
    if (token.startsWith("notation:"))
      return env.notation(ns + ":" + token.substring("notation:".length())).isPresent()
          ? null
          : "is no presentation";
    if (token.startsWith("rule:") || token.startsWith("check:")) {
      var declarative = token.startsWith("rule:");
      var code = token.substring(token.indexOf(':') + 1);
      for (var c : env.constraints())
        if (c.code().equals(code))
          return (c.rule() != null) == declarative ? null : "is the other kind";
      return "is no constraint";
    }
    int cut = indexOfAny(token, "./#");
    var name = cut < 0 ? token : token.substring(0, cut);
    var id = new StereotypeId(ns, name);
    if (env.stereotype(id).isEmpty()) return "is no stereotype";
    if (cut < 0) return null;
    var rest = token.substring(cut + 1);
    return switch (token.charAt(cut)) {
      case '/' ->
          env.containments(id).stream().anyMatch(c -> c.role().equals(rest))
              ? null
              : "is no containment role";
      case '#' -> env.role(id, rest).isPresent() ? null : "is no connection role";
      default -> property(env, id, rest);
    };
  }

  private static String property(ProfileEnvironment env, StereotypeId id, String path) {
    String literal = null;
    int eq = path.indexOf('=');
    if (eq >= 0) {
      literal = path.substring(eq + 1);
      path = path.substring(0, eq);
    }
    var parts = path.split("\\[\\]\\.");
    Optional<PropertyDescriptor> p = env.property(id, parts[0]);
    for (int i = 1; i < parts.length && p.isPresent(); i++) {
      var field = parts[i];
      p = p.get().type() instanceof ValueType.Structure s ? s.field(field) : Optional.empty();
    }
    if (p.isEmpty()) return "is no property";
    if (literal == null) return null;
    return p.get().type() instanceof ValueType.Enumeration e && e.literals().contains(literal)
        ? null
        : "is no literal";
  }

  private static int indexOfAny(String s, String chars) {
    for (int i = 0; i < s.length(); i++) if (chars.indexOf(s.charAt(i)) >= 0) return i;
    return -1;
  }

  /** RFC 4180 CSV with a header row, as Python's {@code csv} module writes it. */
  public static final class Csv {
    public static List<Map<String, String>> read(Path file) throws IOException {
      var text = Files.readString(file, StandardCharsets.UTF_8);
      var records = new ArrayList<List<String>>();
      var record = new ArrayList<String>();
      var field = new StringBuilder();
      boolean quoted = false;
      for (int i = 0; i < text.length(); i++) {
        char c = text.charAt(i);
        if (quoted) {
          if (c == '"' && i + 1 < text.length() && text.charAt(i + 1) == '"') {
            field.append('"');
            i++;
          } else if (c == '"') quoted = false;
          else field.append(c);
        } else if (c == '"') quoted = true;
        else if (c == ',') {
          record.add(field.toString());
          field.setLength(0);
        } else if (c == '\n') {
          record.add(field.toString());
          field.setLength(0);
          records.add(record);
          record = new ArrayList<>();
        } else if (c != '\r') field.append(c);
      }
      if (!field.isEmpty() || !record.isEmpty()) {
        record.add(field.toString());
        records.add(record);
      }
      var header = records.get(0);
      var out = new ArrayList<Map<String, String>>();
      for (var r : records.subList(1, records.size())) {
        if (r.size() != header.size())
          throw new IOException(file + ": row with " + r.size() + " fields: " + r);
        var map = new LinkedHashMap<String, String>();
        for (int i = 0; i < header.size(); i++) map.put(header.get(i), r.get(i));
        out.add(map);
      }
      return out;
    }
  }
}
