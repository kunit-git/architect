package dev.architect.commands.generic;

import dev.architect.diagrams.profile.Layouts;
import dev.architect.profiles.Capabilities;
import dev.architect.profiles.ConstraintCheck;
import java.util.*;

/**
 * What this Architect installs for profiles (ADR 0014): capability versions the compiler accepts,
 * the constraint checks behind them and the scene layouts. The composition root (the CLI) builds
 * one and hands the same value to the desktop, headless commands and MCP, so every client compiles,
 * validates and draws a profile the same way.
 */
public record ProfileRuntime(
    Capabilities capabilities, Map<String, ConstraintCheck> checks, Layouts layouts) {
  public ProfileRuntime {
    Objects.requireNonNull(capabilities);
    checks = Map.copyOf(checks);
    Objects.requireNonNull(layouts);
  }

  /** No capabilities and no bundled profiles; the free layout only. */
  public static ProfileRuntime standard() {
    return new ProfileRuntime(Capabilities.none(), Map.of(), Layouts.standard());
  }

  /** The constraint checks of the installed capabilities and the further ones given here. */
  @Override
  public Map<String, ConstraintCheck> checks() {
    var all = new HashMap<>(capabilities.checks());
    all.putAll(checks);
    return Map.copyOf(all);
  }

  private static volatile ProfileRuntime installed;

  /**
   * Makes {@code runtime} what this process installs: the composition root (the CLI) calls this
   * once at start-up, before the desktop or an MCP server opens a model, so every client compiles,
   * validates and draws with the same capabilities and bundled profiles.
   */
  public static void install(ProfileRuntime runtime) {
    installed = Objects.requireNonNull(runtime);
  }

  /** The installed runtime, or {@link #standard()} when the composition root installed none. */
  public static ProfileRuntime installed() {
    var r = installed;
    return r == null ? standard() : r;
  }
}
