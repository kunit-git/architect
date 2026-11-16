package dev.architect.profiles;

import dev.architect.model.generic.StereotypeId;
import java.util.*;

/**
 * An Architect stereotype as declared in one definition file: identity, abstractness, the
 * stereotypes it specializes (in declared order, the input of the C3 linearization), its own
 * properties, the containment roles it offers, its order scope and, for a connection, its roles.
 * {@code viewContent} names a many-valued reference property whose elements, rather than its
 * children, are what a table or matrix scoped to such an element lists (a SysML view's exposed
 * elements); null when none, and inherited. Inherited members are resolved by the compiler into the
 * {@link ProfileEnvironment}. {@code source} names the definition file.
 */
public record Stereotype(
    StereotypeId id,
    String label,
    String treeIcon,
    boolean isAbstract,
    List<StereotypeId> specializes,
    List<PropertyDescriptor> properties,
    List<Containment> contains,
    OrderScope orderScope,
    List<Role> roles,
    String viewContent,
    String source) {
  public Stereotype {
    Objects.requireNonNull(id);
    Objects.requireNonNull(label);
    specializes = List.copyOf(specializes);
    properties = List.copyOf(properties);
    contains = List.copyOf(contains);
    roles = List.copyOf(roles);
    Objects.requireNonNull(source);
  }
}
