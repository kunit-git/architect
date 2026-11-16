package dev.architect.profile.kerml.mapping;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.StereotypeId;
import java.util.*;

/**
 * The reverse of a {@link Language}'s tables, for writing: the phrase a stereotype is declared
 * with, the phrase a containment role implies, and the head form of a reference statement.
 */
final class Sysml2Kinds {
  private Sysml2Kinds() {}

  /** Phrases that create items without declaring them: ends forms and shorthands. */
  static final Set<String> NOT_DECLARING =
      Set.of("first", "@", "connect", "bind", "allocate", "def");

  /**
   * The phrase that declares items of {@code stereotype}: of the phrases creating it, the shortest
   * that is not only a reference statement ({@code perform action}, not {@code perform}).
   */
  static String phrase(Language language, StereotypeId stereotype) {
    String best = null;
    for (var e : language.kinds().entrySet()) {
      if (!e.getValue().equals(stereotype)) continue;
      var p = e.getKey();
      if (language.heads().containsKey(p) || language.roles().containsKey(p)) continue;
      if (p.startsWith("then ") || NOT_DECLARING.contains(p)) continue;
      if (best == null
          || p.length() < best.length()
          || (p.length() == best.length() && p.compareTo(best) < 0)) best = p;
    }
    if (best == null)
      // Only reference statements create it ('assign'): the shortest of those.
      for (var e : language.kinds().entrySet())
        if (e.getValue().equals(stereotype)
            && !e.getKey().startsWith("then ")
            && (best == null || e.getKey().length() < best.length())) best = e.getKey();
    return best;
  }

  /**
   * The phrase of {@code stereotype} or, for a specialization a profile extending the language
   * adds, of the nearest stereotype it specializes that has one (FIX_ARCH.md PX3); null if none.
   */
  static String phrase(
      Language language, dev.architect.profiles.ProfileEnvironment env, StereotypeId stereotype) {
    var own = phrase(language, stereotype);
    if (own != null) return own;
    for (var s : env.linearization(stereotype)) {
      var p = phrase(language, s);
      if (p != null) return p;
    }
    return null;
  }

  /** Roles and the declaring phrase each implies: the longest phrase naming the role. */
  static Map<String, String> roleKinds(Language language) {
    var out = new TreeMap<String, String>();
    for (var e : language.roles().entrySet()) {
      var current = out.get(e.getValue());
      if (current == null || e.getKey().length() > current.length())
        out.put(e.getValue(), e.getKey());
    }
    return out;
  }

  /**
   * The reference statement {@code kind} can be written as, and the property its head fills ({@code
   * perform action} as {@code perform}, {@code performedAction}); null when none applies to {@code
   * item}.
   */
  static Map.Entry<String, String> head(Language language, String kind, Item item) {
    for (var e : language.heads().entrySet()) {
      var p = e.getKey();
      if (kind.equals(p) || kind.startsWith(p + " ")) return Map.entry(p, e.getValue());
    }
    return null;
  }
}
