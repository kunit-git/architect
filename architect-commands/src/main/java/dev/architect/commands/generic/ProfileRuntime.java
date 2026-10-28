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

  /** No capabilities yet; the free layout only (bundled language profiles add theirs). */
  public static ProfileRuntime standard() {
    return new ProfileRuntime(Capabilities.none(), Map.of(), Layouts.standard());
  }
}
