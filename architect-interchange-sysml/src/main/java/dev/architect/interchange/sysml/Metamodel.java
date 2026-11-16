package dev.architect.interchange.sysml;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * The KerML 1.0 and SysML 2.0 abstract syntax as XMI needs it: each metaclass with its supertypes
 * and its own non-derived attributes, and the enumerations. It is read from {@code metamodel.txt},
 * which {@code MetamodelTableTest} generates from the pinned {@code KerML.xmi} and {@code
 * SysML.xmi} and checks against them when the standards cache is present.
 *
 * <p>Lines are tab-separated: {@code class <name> <abstract 0|1> <supertypes,> <attributes,>} with
 * each attribute {@code name:Type}, {@code *} appended when it holds many values; or {@code enum
 * <name> <literals,>}.
 */
final class Metamodel {
  record Attribute(String name, String type, boolean many) {}

  record Metaclass(
      String name, boolean isAbstract, List<String> supers, Map<String, Attribute> attributes) {}

  static final String RESOURCE = "metamodel.txt";

  private final Map<String, Metaclass> classes;
  private final Map<String, List<String>> enums;
  private final Map<String, Set<String>> ancestors = new HashMap<>();

  private Metamodel(Map<String, Metaclass> classes, Map<String, List<String>> enums) {
    this.classes = classes;
    this.enums = enums;
  }

  static final Metamodel INSTANCE = load();

  private static Metamodel load() {
    try (InputStream in = Metamodel.class.getResourceAsStream(RESOURCE)) {
      if (in == null) throw new IllegalStateException("Missing " + RESOURCE);
      return parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  static Metamodel parse(String text) {
    var classes = new TreeMap<String, Metaclass>();
    var enums = new TreeMap<String, List<String>>();
    for (var line : text.split("\n")) {
      if (line.isBlank() || line.startsWith("#")) continue;
      var f = line.split("\t", -1);
      if (f[0].equals("enum")) enums.put(f[1], split(f[2]));
      else {
        var attrs = new LinkedHashMap<String, Attribute>();
        for (var a : split(f[4])) {
          boolean many = a.endsWith("*");
          var na = (many ? a.substring(0, a.length() - 1) : a).split(":");
          attrs.put(na[0], new Attribute(na[0], na[1], many));
        }
        classes.put(f[1], new Metaclass(f[1], f[2].equals("1"), split(f[3]), attrs));
      }
    }
    return new Metamodel(classes, enums);
  }

  private static List<String> split(String s) {
    return s.isEmpty() ? List.of() : List.of(s.split(","));
  }

  Optional<Metaclass> metaclass(String name) {
    return Optional.ofNullable(classes.get(name));
  }

  boolean isConcrete(String name) {
    var c = classes.get(name);
    return c != null && !c.isAbstract();
  }

  /** {@code name} and all its supertypes. */
  Set<String> ancestors(String name) {
    var cached = ancestors.get(name);
    if (cached != null) return cached;
    var out = new LinkedHashSet<String>();
    var todo = new ArrayDeque<String>(List.of(name));
    while (!todo.isEmpty()) {
      var n = todo.pop();
      if (!out.add(n)) continue;
      var c = classes.get(n);
      if (c != null) todo.addAll(c.supers());
    }
    var result = Collections.unmodifiableSet(out);
    synchronized (ancestors) {
      ancestors.put(name, result);
    }
    return result;
  }

  boolean isA(String name, String ancestor) {
    return ancestors(name).contains(ancestor);
  }

  /** The non-derived attribute {@code attribute} of {@code metaclass} or a supertype. */
  Optional<Attribute> attribute(String metaclass, String attribute) {
    for (var n : ancestors(metaclass)) {
      var c = classes.get(n);
      if (c != null && c.attributes().containsKey(attribute))
        return Optional.of(c.attributes().get(attribute));
    }
    return Optional.empty();
  }

  /** The literals of an enumeration, empty if {@code type} is none. */
  List<String> literals(String type) {
    return enums.getOrDefault(type, List.of());
  }

  boolean isEnum(String type) {
    return enums.containsKey(type);
  }

  Set<String> classNames() {
    return classes.keySet();
  }
}
