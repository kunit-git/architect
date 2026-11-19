package dev.architect.commands.generic;

import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.profiles.*;
import dev.architect.profiles.model.Snapshot;
import java.util.*;

/**
 * The decisions an upgrade mapping needs for one model ({@link MigrateRecords.Mapping}), found by
 * comparing its records with the new profile, each with the answers that are valid: for an editor
 * that builds the mapping by asking instead of by writing JSON. Items of a stereotype the new
 * profile lacks are renamed or deleted; values of a property it lacks are renamed or dropped;
 * enumeration values it no longer allows are mapped; new required properties get a default; and
 * presentations and diagram types it lacks are renamed. Questions depend on earlier answers (a
 * renamed stereotype brings the new one's properties), so they are computed again after answering.
 */
public final class MappingQuestions {
  private MappingQuestions() {}

  /** The answer that deletes the items of a stereotype. */
  public static final String DELETE = "Delete these items";

  /** The answer that drops the values of a property. */
  public static final String DROP = "Drop these values";

  public enum Kind {
    STEREOTYPE,
    PROPERTY,
    LITERAL,
    DEFAULT,
    PRESENTATION,
    DIAGRAM_TYPE
  }

  /**
   * One decision. {@code subject} is what the model has: a stereotype, a property key, an
   * enumeration value, a presentation or a diagram type; {@code stereotype} and {@code property}
   * locate it. {@code options} are the valid answers; empty for {@link Kind#DEFAULT}, which takes a
   * value typed as {@code type}.
   */
  public record Question(
      Kind kind,
      String stereotype,
      String property,
      String subject,
      int count,
      List<String> options,
      ValueType type) {
    public Question {
      options = List.copyOf(options);
    }

    /** Identifies the question across recomputations, for keeping its answer. */
    public String key() {
      return kind + "|" + stereotype + "|" + property + "|" + subject;
    }

    /** A sentence describing it. */
    public String text() {
      var n = count + " ";
      return switch (kind) {
        case STEREOTYPE ->
            n + "item(s) of " + local(subject) + ", which the new version does not have";
        case PROPERTY ->
            n + "value(s) of " + local(stereotype) + "." + subject + ", which it does not have";
        case LITERAL ->
            n
                + "item(s) with "
                + local(stereotype)
                + "."
                + property
                + " = "
                + subject
                + ", which it no longer allows";
        case DEFAULT ->
            n + local(stereotype) + " item(s) without " + subject + ", which is now required";
        case PRESENTATION -> n + "view(s) drawn as " + local(subject) + ", which it does not have";
        case DIAGRAM_TYPE ->
            n + "diagram(s) of type " + local(subject) + ", which it does not have";
      };
    }
  }

  private static String local(String id) {
    int colon = id.lastIndexOf(':');
    return colon < 0 ? id : id.substring(colon + 1);
  }

  /** The questions for moving {@code snapshot} to {@code target}, given {@code answers} so far. */
  public static List<Question> of(
      Snapshot snapshot, ProfileEnvironment target, Map<String, String> answers) {
    var before = snapshot.environment();
    var out = new ArrayList<Question>();
    // Stereotypes.
    var counts = new TreeMap<StereotypeId, Integer>();
    for (var item : snapshot.items())
      if (missing(target, item.stereotype())) counts.merge(item.stereotype(), 1, Integer::sum);
    var renamed = new HashMap<StereotypeId, StereotypeId>();
    var deleted = new HashSet<StereotypeId>();
    counts.forEach(
        (s, n) -> {
          var connection = before.isConnection(s);
          var options = new ArrayList<String>(List.of(DELETE));
          target.stereotypes().stream()
              .filter(t -> !t.isAbstract() && target.isConnection(t.id()) == connection)
              .map(t -> t.id().toString())
              .sorted(Comparator.comparing((String t) -> !local(t).equals(s.name())))
              .forEach(options::add);
          var q = new Question(Kind.STEREOTYPE, "", "", s.toString(), n, options, null);
          out.add(q);
          var a = answers.get(q.key());
          if (DELETE.equals(a)) deleted.add(s);
          else if (a != null && options.contains(a)) renamed.put(s, StereotypeId.parse(a));
        });
    // Properties, values and required values, per item as the mapping will leave it.
    var props = new TreeMap<String, int[]>();
    var propOptions = new HashMap<String, List<String>>();
    var literals = new TreeMap<String, int[]>();
    var literalOptions = new HashMap<String, List<String>>();
    var defaults = new TreeMap<String, int[]>();
    var defaultTypes = new HashMap<String, ValueType>();
    for (var item : snapshot.items()) {
      var old = item.stereotype();
      if (deleted.contains(old)) continue;
      var now = renamed.getOrDefault(old, old);
      if (missing(target, now)) continue;
      var values = new TreeMap<String, Value>(item.values());
      for (var key : List.copyOf(values.keySet())) {
        if (target.property(now, key).isPresent()) continue;
        var options = new ArrayList<String>(List.of(DROP));
        for (var p : target.properties(now)) if (!p.derived()) options.add(p.key());
        // An answer for a more general stereotype covers this one, as the mapping does.
        var exact = answers.get(Kind.PROPERTY + "|" + old + "||" + key);
        var a = exact != null ? exact : inherited(before, old, key, answers);
        if (exact != null || a == null) {
          var q = String.join("|", old.toString(), key);
          props.computeIfAbsent(q, k -> new int[1])[0]++;
          propOptions.put(q, options);
        }
        var v = values.remove(key);
        if (a != null && !DROP.equals(a) && options.contains(a)) values.put(a, v);
      }
      for (var e : values.entrySet()) {
        var p = target.property(now, e.getKey()).orElse(null);
        if (p == null || !(p.type() instanceof ValueType.Enumeration en)) continue;
        for (var name : names(e.getValue()))
          if (!en.literals().contains(name)) {
            var q = String.join("|", old.toString(), e.getKey(), name);
            literals.computeIfAbsent(q, k -> new int[1])[0]++;
            literalOptions.put(q, en.literals());
          }
      }
      for (var p : target.properties(now))
        if (p.lower() > 0
            && p.defaultValue() == null
            && !p.derived()
            && !values.containsKey(p.key())) {
          var q = String.join("|", now.toString(), p.key());
          defaults.computeIfAbsent(q, k -> new int[1])[0]++;
          defaultTypes.put(q, p.type());
        }
    }
    props.forEach(
        (q, n) -> {
          var parts = q.split("\\|");
          out.add(
              new Question(Kind.PROPERTY, parts[0], "", parts[1], n[0], propOptions.get(q), null));
        });
    literals.forEach(
        (q, n) -> {
          var parts = q.split("\\|");
          out.add(
              new Question(
                  Kind.LITERAL, parts[0], parts[1], parts[2], n[0], literalOptions.get(q), null));
        });
    defaults.forEach(
        (q, n) -> {
          var parts = q.split("\\|");
          out.add(
              new Question(
                  Kind.DEFAULT, parts[0], "", parts[1], n[0], List.of(), defaultTypes.get(q)));
        });
    // Views and diagrams.
    var nodePresentations = new TreeMap<String, Integer>();
    var edgePresentations = new TreeMap<String, Integer>();
    for (var n : snapshot.nodes().values())
      if (target.notation(n.presentation()).isEmpty()
          && !(dev.architect.model.generic.NodeView.FOREIGN_REFERENCE.equals(n.presentation())
              && snapshot.isForeign(n.itemId())))
        nodePresentations.merge(n.presentation(), 1, Integer::sum);
    for (var e : snapshot.edges().values())
      if (target.notation(e.presentation()).isEmpty())
        edgePresentations.merge(e.presentation(), 1, Integer::sum);
    nodePresentations.forEach((p, n) -> out.add(presentation(p, n, target, false)));
    edgePresentations.forEach((p, n) -> out.add(presentation(p, n, target, true)));
    var types = new TreeMap<DiagramTypeId, Integer>();
    for (var d : snapshot.diagrams().values())
      if (target.diagramType(d.type()).isEmpty()) types.merge(d.type(), 1, Integer::sum);
    types.forEach(
        (t, n) ->
            out.add(
                new Question(
                    Kind.DIAGRAM_TYPE,
                    "",
                    "",
                    t.toString(),
                    n,
                    target.diagramTypes().stream().map(d -> d.id().toString()).sorted().toList(),
                    null)));
    return out;
  }

  /** The answer given for property {@code key} of a stereotype {@code s} specializes. */
  private static String inherited(
      ProfileEnvironment before, StereotypeId s, String key, Map<String, String> answers) {
    var prefix = Kind.PROPERTY + "|";
    for (var e : answers.entrySet()) {
      if (!e.getKey().startsWith(prefix)) continue;
      var parts = e.getKey().split("\\|", -1);
      if (parts.length != 4 || !parts[3].equals(key) || parts[1].equals(s.toString())) continue;
      try {
        if (before.isA(s, StereotypeId.parse(parts[1]))) return e.getValue();
      } catch (IllegalArgumentException ignored) {
        // Not a stereotype key.
      }
    }
    return null;
  }

  private static Question presentation(
      String presentation, int count, ProfileEnvironment target, boolean edge) {
    var options =
        target.notations().stream()
            .filter(n -> (n instanceof Notation.Edge) == edge)
            .map(Notation::id)
            .sorted()
            .toList();
    return new Question(Kind.PRESENTATION, "", "", presentation, count, options, null);
  }

  private static boolean missing(ProfileEnvironment env, StereotypeId s) {
    return env.stereotype(s).map(Stereotype::isAbstract).orElse(true);
  }

  private static List<String> names(Value v) {
    if (v instanceof Value.Literal l) return List.of(l.name());
    if (v instanceof Value.Many m) {
      var out = new ArrayList<String>();
      for (var e : m.values()) out.addAll(names(e));
      return out;
    }
    return List.of();
  }

  /**
   * The mapping the answers give, in the JSON form {@link ProfileUpgrades#mapping} reads (also what
   * {@code profile upgrade --mapping} and {@code project upgrade --mapping} take). Unanswered
   * questions are left out; a default is typed text, read as a number or boolean when its property
   * takes one.
   */
  public static Map<String, Object> mapping(List<Question> questions, Map<String, String> answers) {
    var renameStereotypes = new TreeMap<String, Object>();
    var renameProperties = new TreeMap<String, Map<String, Object>>();
    var dropProperties = new TreeMap<String, List<Object>>();
    var mapLiterals = new TreeMap<String, Map<String, Map<String, Object>>>();
    var defaults = new TreeMap<String, Map<String, Object>>();
    var delete = new ArrayList<Object>();
    var renamePresentations = new TreeMap<String, Object>();
    var renameDiagramTypes = new TreeMap<String, Object>();
    for (var q : questions) {
      var a = answers.get(q.key());
      if (a == null || a.isBlank()) continue;
      switch (q.kind()) {
        case STEREOTYPE -> {
          if (DELETE.equals(a)) delete.add(q.subject());
          else renameStereotypes.put(q.subject(), a);
        }
        case PROPERTY -> {
          if (DROP.equals(a))
            dropProperties.computeIfAbsent(q.stereotype(), k -> new ArrayList<>()).add(q.subject());
          else
            renameProperties
                .computeIfAbsent(q.stereotype(), k -> new TreeMap<>())
                .put(q.subject(), a);
        }
        case LITERAL ->
            mapLiterals
                .computeIfAbsent(q.stereotype(), k -> new TreeMap<>())
                .computeIfAbsent(q.property(), k -> new TreeMap<>())
                .put(q.subject(), a);
        case DEFAULT ->
            defaults
                .computeIfAbsent(q.stereotype(), k -> new TreeMap<>())
                .put(q.subject(), typed(q.type(), a.strip()));
        case PRESENTATION -> renamePresentations.put(q.subject(), a);
        case DIAGRAM_TYPE -> renameDiagramTypes.put(q.subject(), a);
      }
    }
    var out = new LinkedHashMap<String, Object>();
    if (!renameStereotypes.isEmpty()) out.put("renameStereotypes", renameStereotypes);
    if (!renameProperties.isEmpty()) out.put("renameProperties", renameProperties);
    if (!dropProperties.isEmpty()) out.put("dropProperties", dropProperties);
    if (!mapLiterals.isEmpty()) out.put("mapLiterals", mapLiterals);
    if (!defaults.isEmpty()) out.put("defaults", defaults);
    if (!delete.isEmpty()) out.put("delete", delete);
    if (!renamePresentations.isEmpty()) out.put("renamePresentations", renamePresentations);
    if (!renameDiagramTypes.isEmpty()) out.put("renameDiagramTypes", renameDiagramTypes);
    return out;
  }

  private static Object typed(ValueType type, String text) {
    if (type == ValueType.Primitive.BOOLEAN && (text.equals("true") || text.equals("false")))
      return Boolean.parseBoolean(text);
    if (type == ValueType.Primitive.INTEGER || type == ValueType.Primitive.DECIMAL)
      try {
        return new java.math.BigDecimal(text);
      } catch (NumberFormatException e) {
        return text;
      }
    return text;
  }
}
