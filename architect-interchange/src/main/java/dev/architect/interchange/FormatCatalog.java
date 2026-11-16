package dev.architect.interchange;

import dev.architect.profiles.ProfileEnvironment;
import java.util.*;

/**
 * The standard-file adapters an application runtime offers, in the order the composition root
 * listed them. Immutable: two runtimes in one process may offer different formats, and nothing is
 * installed process-wide (FIX_ARCH.md C3). Generic modules never name an adapter implementation.
 */
public record FormatCatalog(List<ModelFormat> formats) {
  public static final FormatCatalog EMPTY = new FormatCatalog(List.of());

  public FormatCatalog {
    formats = List.copyOf(formats);
    var ids = new HashSet<String>();
    for (var f : formats)
      if (!ids.add(f.id())) throw new IllegalArgumentException("Two formats with ID " + f.id());
  }

  public static FormatCatalog of(ModelFormat... formats) {
    return new FormatCatalog(List.of(formats));
  }

  /** The formats for models of this profile, in catalog order. */
  public List<ModelFormat> forModel(ProfileEnvironment environment) {
    return formats.stream().filter(f -> f.supports(environment)).toList();
  }

  /** The format with this ID that supports the profile. */
  public Optional<ModelFormat> find(String id, ProfileEnvironment environment) {
    return forModel(environment).stream().filter(f -> f.id().equals(id)).findFirst();
  }
}
