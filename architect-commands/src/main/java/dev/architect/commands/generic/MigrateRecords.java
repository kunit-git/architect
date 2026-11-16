package dev.architect.commands.generic;

import dev.architect.model.generic.*;
import java.util.*;

/**
 * Adapts stored records to a changed profile, as part of a profile upgrade transaction after {@link
 * ChangeProfile} (ADR 0015 §6). It rewrites records directly, because what it repairs (a renamed
 * stereotype, a property the new profile no longer declares) cannot be expressed by the
 * descriptor-checked edits. The transaction's validation still checks every result under the new
 * profile, so a mapping can only make records valid, never smuggle in invalid ones.
 *
 * <p>A key naming a stereotype of the earlier profile also covers its specializations there
 * (renaming {@code Service.tier} renames it on an {@code ExternalService} too); stereotype renames
 * apply to exactly the named stereotype.
 *
 * <p>Steps, in order: items of a {@linkplain Mapping#delete deleted} stereotype are deleted with
 * {@link DeleteItems} (views, owned items and references follow its rules); stereotypes are
 * renamed; per (old) stereotype, properties are renamed, then dropped, then enumeration literals
 * are mapped; {@linkplain Mapping#defaults defaults} are set where the item has no value, for every
 * item of that stereotype or a specialization of it under the new profile; finally view
 * presentations, the connection roles edge view ends project (keyed by the edge's item's old
 * stereotype) and diagram types are renamed.
 */
public record MigrateRecords(Mapping mapping) implements Edit {
  public MigrateRecords {
    Objects.requireNonNull(mapping);
  }

  /**
   * How records of the earlier profile map to the new one. Stereotype keys of {@code properties},
   * {@code drop} and {@code literals} are the items' stereotypes <em>before</em> renaming; keys of
   * {@code defaults} are stereotypes of the new profile.
   */
  public record Mapping(
      SortedMap<StereotypeId, StereotypeId> stereotypes,
      SortedMap<StereotypeId, SortedMap<String, String>> properties,
      SortedMap<StereotypeId, SortedSet<String>> drop,
      SortedMap<StereotypeId, SortedMap<String, SortedMap<String, String>>> literals,
      SortedMap<StereotypeId, SortedMap<String, Value>> defaults,
      SortedSet<StereotypeId> delete,
      SortedMap<String, String> presentations,
      SortedMap<DiagramTypeId, DiagramTypeId> diagramTypes,
      SortedMap<StereotypeId, SortedMap<String, String>> endRoles) {
    public Mapping {
      stereotypes = Collections.unmodifiableSortedMap(new TreeMap<>(stereotypes));
      properties = deep(properties);
      drop = deepSet(drop);
      literals = deepLiterals(literals);
      defaults = deep(defaults);
      delete = Collections.unmodifiableSortedSet(new TreeSet<>(delete));
      presentations = Collections.unmodifiableSortedMap(new TreeMap<>(presentations));
      diagramTypes = Collections.unmodifiableSortedMap(new TreeMap<>(diagramTypes));
      endRoles = deep(endRoles);
    }

    public static final Mapping NONE = builder().build();

    public boolean isEmpty() {
      return equals(NONE);
    }

    /**
     * This mapping with {@code over} applied on top: an entry of {@code over} replaces the entry of
     * this mapping with the same key, and lists are united.
     */
    public Mapping and(Mapping over) {
      var s = new TreeMap<>(stereotypes);
      s.putAll(over.stereotypes);
      var p = new TreeMap<StereotypeId, SortedMap<String, String>>();
      properties.forEach((k, v) -> p.put(k, new TreeMap<>(v)));
      over.properties.forEach((k, v) -> p.computeIfAbsent(k, x -> new TreeMap<>()).putAll(v));
      var d = new TreeMap<StereotypeId, SortedSet<String>>();
      drop.forEach((k, v) -> d.put(k, new TreeSet<>(v)));
      over.drop.forEach((k, v) -> d.computeIfAbsent(k, x -> new TreeSet<>()).addAll(v));
      var l = new TreeMap<StereotypeId, SortedMap<String, SortedMap<String, String>>>();
      for (var source : List.of(literals, over.literals))
        source.forEach(
            (k, v) ->
                v.forEach(
                    (key, lits) ->
                        l.computeIfAbsent(k, x -> new TreeMap<>())
                            .computeIfAbsent(key, x -> new TreeMap<>())
                            .putAll(lits)));
      var f = new TreeMap<StereotypeId, SortedMap<String, Value>>();
      defaults.forEach((k, v) -> f.put(k, new TreeMap<>(v)));
      over.defaults.forEach((k, v) -> f.computeIfAbsent(k, x -> new TreeMap<>()).putAll(v));
      var del = new TreeSet<>(delete);
      del.addAll(over.delete);
      var pr = new TreeMap<>(presentations);
      pr.putAll(over.presentations);
      var dt = new TreeMap<>(diagramTypes);
      dt.putAll(over.diagramTypes);
      var er = new TreeMap<StereotypeId, SortedMap<String, String>>();
      endRoles.forEach((k, v) -> er.put(k, new TreeMap<>(v)));
      over.endRoles.forEach((k, v) -> er.computeIfAbsent(k, x -> new TreeMap<>()).putAll(v));
      return new Mapping(s, p, d, l, f, del, pr, dt, er);
    }

    public static Builder builder() {
      return new Builder();
    }

    private static <K, V> SortedMap<StereotypeId, SortedMap<K, V>> deep(
        SortedMap<StereotypeId, SortedMap<K, V>> m) {
      var copy = new TreeMap<StereotypeId, SortedMap<K, V>>();
      m.forEach((k, v) -> copy.put(k, Collections.unmodifiableSortedMap(new TreeMap<>(v))));
      return Collections.unmodifiableSortedMap(copy);
    }

    private static SortedMap<StereotypeId, SortedSet<String>> deepSet(
        SortedMap<StereotypeId, SortedSet<String>> m) {
      var copy = new TreeMap<StereotypeId, SortedSet<String>>();
      m.forEach((k, v) -> copy.put(k, Collections.unmodifiableSortedSet(new TreeSet<>(v))));
      return Collections.unmodifiableSortedMap(copy);
    }

    private static SortedMap<StereotypeId, SortedMap<String, SortedMap<String, String>>>
        deepLiterals(SortedMap<StereotypeId, SortedMap<String, SortedMap<String, String>>> m) {
      var copy = new TreeMap<StereotypeId, SortedMap<String, SortedMap<String, String>>>();
      m.forEach(
          (k, v) -> {
            var inner = new TreeMap<String, SortedMap<String, String>>();
            v.forEach((p, l) -> inner.put(p, Collections.unmodifiableSortedMap(new TreeMap<>(l))));
            copy.put(k, Collections.unmodifiableSortedMap(inner));
          });
      return Collections.unmodifiableSortedMap(copy);
    }

    /** Collects a mapping; stereotype and diagram type IDs are qualified ({@code ns:Name}). */
    public static final class Builder {
      private final SortedMap<StereotypeId, StereotypeId> stereotypes = new TreeMap<>();
      private final SortedMap<StereotypeId, SortedMap<String, String>> properties = new TreeMap<>();
      private final SortedMap<StereotypeId, SortedSet<String>> drop = new TreeMap<>();
      private final SortedMap<StereotypeId, SortedMap<String, SortedMap<String, String>>> literals =
          new TreeMap<>();
      private final SortedMap<StereotypeId, SortedMap<String, Value>> defaults = new TreeMap<>();
      private final SortedSet<StereotypeId> delete = new TreeSet<>();
      private final SortedMap<String, String> presentations = new TreeMap<>();
      private final SortedMap<DiagramTypeId, DiagramTypeId> diagramTypes = new TreeMap<>();
      private final SortedMap<StereotypeId, SortedMap<String, String>> endRoles = new TreeMap<>();

      public Builder renameStereotype(String from, String to) {
        stereotypes.put(StereotypeId.parse(from), StereotypeId.parse(to));
        return this;
      }

      public Builder renameProperty(String stereotype, String from, String to) {
        properties
            .computeIfAbsent(StereotypeId.parse(stereotype), k -> new TreeMap<>())
            .put(from, to);
        return this;
      }

      public Builder dropProperty(String stereotype, String key) {
        drop.computeIfAbsent(StereotypeId.parse(stereotype), k -> new TreeSet<>()).add(key);
        return this;
      }

      public Builder mapLiteral(String stereotype, String key, String from, String to) {
        literals
            .computeIfAbsent(StereotypeId.parse(stereotype), k -> new TreeMap<>())
            .computeIfAbsent(key, k -> new TreeMap<>())
            .put(from, to);
        return this;
      }

      public Builder defaultValue(String stereotype, String key, Value value) {
        defaults
            .computeIfAbsent(StereotypeId.parse(stereotype), k -> new TreeMap<>())
            .put(key, Objects.requireNonNull(value));
        return this;
      }

      public Builder delete(String stereotype) {
        delete.add(StereotypeId.parse(stereotype));
        return this;
      }

      public Builder renamePresentation(String from, String to) {
        presentations.put(from, to);
        return this;
      }

      public Builder renameDiagramType(String from, String to) {
        diagramTypes.put(DiagramTypeId.parse(from), DiagramTypeId.parse(to));
        return this;
      }

      /** Renames the role edge ends of connections of {@code stereotype} (old ID) project. */
      public Builder renameEndRole(String stereotype, String from, String to) {
        endRoles
            .computeIfAbsent(StereotypeId.parse(stereotype), k -> new TreeMap<>())
            .put(from, to);
        return this;
      }

      public Mapping build() {
        return new Mapping(
            stereotypes,
            properties,
            drop,
            literals,
            defaults,
            delete,
            presentations,
            diagramTypes,
            endRoles);
      }
    }
  }

  @Override
  public void execute(EditScope scope) {
    // Keys naming old stereotypes also cover their specializations, as the earlier profile
    // defines them: renaming Service.tier renames it on every kind of service.
    var before = scope.base().snapshot().environment();
    if (!mapping.delete().isEmpty()) {
      var doomed = new TreeSet<UUID>();
      for (var item : scope.snapshot().items())
        if (covered(before, item.stereotype(), mapping.delete())) doomed.add(item.id());
      if (!doomed.isEmpty()) new DeleteItems(doomed).execute(scope);
    }
    var env = scope.env();
    for (var item : scope.snapshot().items()) {
      var old = item.stereotype();
      var values = new TreeMap<>(item.values());
      for (var renames : applicable(before, old, mapping.properties()))
        for (var e : renames.entrySet()) {
          var v = values.remove(e.getKey());
          if (v != null) values.put(e.getValue(), v);
        }
      for (var keys : applicable(before, old, mapping.drop()))
        for (var key : keys) values.remove(key);
      for (var byKey : applicable(before, old, mapping.literals()))
        for (var e : byKey.entrySet()) {
          var v = values.get(e.getKey());
          if (v != null) values.put(e.getKey(), literals(v, e.getValue()));
        }
      var stereotype = mapping.stereotypes().getOrDefault(old, old);
      for (var d : mapping.defaults().entrySet())
        if (env.stereotype(stereotype).isPresent() && env.isA(stereotype, d.getKey()))
          for (var v : d.getValue().entrySet()) values.putIfAbsent(v.getKey(), v.getValue());
      if (stereotype.equals(old) && values.equals(item.values())) continue;
      var next =
          new Item(
              item.id(),
              item.ownerId(),
              item.ownerRole(),
              item.order(),
              stereotype,
              values,
              item.extensions());
      scope.put(next);
    }
    if (!mapping.presentations().isEmpty()) {
      var snapshot = scope.snapshot();
      for (var n : snapshot.nodes().values()) {
        var to = mapping.presentations().get(n.presentation());
        if (to != null)
          scope.put(
              new NodeView(
                  n.id(),
                  n.diagramId(),
                  n.itemId(),
                  to,
                  n.parentId(),
                  n.bounds(),
                  n.style(),
                  n.extensions(),
                  n.labels()));
      }
      for (var e : snapshot.edges().values()) {
        var to = mapping.presentations().get(e.presentation());
        if (to != null)
          scope.put(
              new EdgeView(
                  e.id(),
                  e.diagramId(),
                  e.itemId(),
                  to,
                  e.ends(),
                  e.points(),
                  e.hub(),
                  e.style(),
                  e.extensions(),
                  e.labels()));
      }
    }
    if (!mapping.endRoles().isEmpty())
      for (var e : scope.snapshot().edges().values()) {
        var item = scope.base().snapshot().item(e.itemId()).orElse(null);
        if (item == null) continue;
        var renames = new TreeMap<String, String>();
        for (var r : applicable(before, item.stereotype(), mapping.endRoles())) renames.putAll(r);
        if (renames.isEmpty()) continue;
        var ends =
            e.ends().stream()
                .map(
                    x ->
                        new EdgeView.End(
                            x.viewId(), renames.getOrDefault(x.role(), x.role()), x.memberId()))
                .toList();
        if (ends.equals(e.ends())) continue;
        scope.put(
            new EdgeView(
                e.id(),
                e.diagramId(),
                e.itemId(),
                e.presentation(),
                ends,
                e.points(),
                e.hub(),
                e.style(),
                e.extensions(),
                e.labels()));
      }
    if (!mapping.diagramTypes().isEmpty())
      for (var d : scope.snapshot().diagrams().values()) {
        var to = mapping.diagramTypes().get(d.type());
        if (to != null) scope.put(new Diagram(d.id(), d.ownerId(), to, d.name(), d.extensions()));
      }
  }

  /** True if {@code id} is one of {@code keys} or, in {@code env}, a specialization of one. */
  private static boolean covered(
      dev.architect.profiles.ProfileEnvironment env, StereotypeId id, Set<StereotypeId> keys) {
    if (keys.contains(id)) return true;
    return env.stereotype(id).isPresent() && env.isAnyOf(id, keys);
  }

  /**
   * The entries of {@code map} whose stereotype is {@code id} or a general of it in {@code env}.
   */
  private static <V> List<V> applicable(
      dev.architect.profiles.ProfileEnvironment env,
      StereotypeId id,
      SortedMap<StereotypeId, V> map) {
    var out = new ArrayList<V>();
    for (var e : map.entrySet())
      if (e.getKey().equals(id) || (env.stereotype(id).isPresent() && env.isA(id, e.getKey())))
        out.add(e.getValue());
    return out;
  }

  private static Value literals(Value v, Map<String, String> map) {
    if (v instanceof Value.Literal l && map.containsKey(l.name()))
      return new Value.Literal(map.get(l.name()));
    if (v instanceof Value.Many m)
      return new Value.Many(m.values().stream().map(x -> literals(x, map)).toList());
    return v;
  }

  @Override
  public String label() {
    return "Migrate records";
  }
}
