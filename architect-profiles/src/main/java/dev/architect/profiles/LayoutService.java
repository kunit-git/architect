package dev.architect.profiles;

/**
 * The service contract of a layout capability (ADR 0014 §4), as the compiler sees it: a diagram
 * type naming a layout capability compiles only when a service of this type is registered for it
 * ({@code UNSUPPORTED_CAPABILITY} otherwise), so a missing layout fails when the profile is
 * compiled, not when a diagram opens. The scene contract itself, {@code SceneLayout} in {@code
 * architect-diagrams}, extends this marker; profiles import nothing from diagrams.
 */
public interface LayoutService {}
