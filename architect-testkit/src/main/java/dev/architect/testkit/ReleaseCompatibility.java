package dev.architect.testkit;

import dev.architect.model.Diagnostic;
import dev.architect.profiles.*;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Keeps a bundled profile's releases safe for the profiles that extend it (FIX_ARCH.md PX4):
 * between consecutive versions with the same major version, nothing an extension can reference may
 * break. That is every change {@link ProfileDiff} classifies as breaking for models, and also every
 * removed presentation or diagram type, which models survive but extensions name by ID. Known
 * exceptions are listed in a checked-in allow-list, one {@link #key} per line, so the rule is never
 * weakened silently.
 */
public final class ReleaseCompatibility {
  private ReleaseCompatibility() {}

  /**
   * The violations between consecutive {@code versions} (oldest first), each as its {@link #key},
   * that {@code allowed} does not list.
   */
  public static List<String> violations(
      List<ProfilePackage> versions, Capabilities capabilities, Set<String> allowed) {
    var sorted = new ArrayList<>(versions);
    sorted.sort(Comparator.comparing(ProfilePackage::version));
    var out = new ArrayList<String>();
    ProfileEnvironment previous = null;
    ProfilePackage previousPackage = null;
    for (var p : sorted) {
      var loaded = Profiles.compile(p, capabilities.bundledRepository(), capabilities);
      var errors = loaded.problems().stream().filter(Diagnostic::isError).toList();
      if (!loaded.ok() || !errors.isEmpty())
        throw new AssertionError(p.key() + " does not compile: " + loaded.problems());
      var env = loaded.environment();
      if (previous != null && previousPackage.version().major() == p.version().major())
        for (var c : ProfileDiff.between(previous, env).changes())
          if (c.breaksExtensions()) {
            var key = key(previousPackage, p, c);
            if (!allowed.contains(key)) out.add(key);
          }
      previous = env;
      previousPackage = p;
    }
    return out;
  }

  /** The allow-list line of a change: {@code <from> -> <to> <KIND> <SUBJECT> <id>}. */
  public static String key(ProfilePackage from, ProfilePackage to, ProfileDiff.Change c) {
    return from.version()
        + " -> "
        + to.version()
        + " "
        + c.kind()
        + " "
        + c.subject()
        + " "
        + c.id();
  }

  /**
   * The allow-list at {@code resource} on {@code anchor}'s class path: one key per line, blank
   * lines and lines starting with {@code #} ignored; empty when there is no such resource.
   */
  public static Set<String> allowed(Class<?> anchor, String resource) {
    try (InputStream in = anchor.getResourceAsStream(resource)) {
      if (in == null) return Set.of();
      var out = new TreeSet<String>();
      for (var line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
        var l = line.strip();
        if (!l.isEmpty() && !l.startsWith("#")) out.add(l);
      }
      return out;
    } catch (IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
  }
}
