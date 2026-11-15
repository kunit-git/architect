package dev.architect.profiles;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.ProfileId;
import dev.architect.model.generic.Version;
import java.util.*;

/**
 * The contract of a record migration (ADR 0018): reviewed Java, installed with the capabilities,
 * that moves the records of a model from one version of a bundled root profile to another where a
 * declarative mapping file cannot express the change (a value that becomes an owned item, two
 * properties that merge into one list). It is keyed by the root profile and by the version ranges
 * it moves from and to; the profile upgrade finds it without a mapping file from the user.
 *
 * <p>A migration runs inside the upgrade transaction after the profile change: first its {@link
 * #mapping} (the same JSON shape as an upgrade mapping file, read with the new profile), then its
 * {@link #rewrite} over the mapped records. The transaction's validation checks every result under
 * the new profile, so a migration can only make records valid, never smuggle in invalid ones, and
 * the whole upgrade is one undo step. A migration must be deterministic: the same model gives the
 * same records.
 */
public interface RecordMigration {
  /** The root profile whose models this migration moves. */
  ProfileId profile();

  /** The pinned versions this migration moves from. */
  Range from();

  /** The versions this migration moves to. */
  Range to();

  /**
   * The mapping applied first, as plain JSON-shaped values in the shape of an upgrade mapping file
   * ({@code renameStereotypes}, {@code renameProperties}, {@code dropProperties}, ...); empty for
   * none. A user's mapping file is applied on top of it.
   */
  default Map<String, Object> mapping(ProfileEnvironment from, ProfileEnvironment to) {
    return Map.of();
  }

  /**
   * The records to write after the mapping: complete items that replace or add records, and the IDs
   * of items to delete. {@code model} holds the mapped records (stereotypes already renamed). New
   * items need IDs that are stable for the same model, for example derived from the item they come
   * from.
   */
  default Rewrite rewrite(ProfileEnvironment from, ProfileEnvironment to, ItemLookup model) {
    return Rewrite.NONE;
  }

  /** True if this migration moves a model of {@code root} pinned at {@code from} to {@code to}. */
  default boolean covers(ProfileId root, Version from, Version to) {
    return profile().equals(root) && from().contains(from) && to().contains(to);
  }

  /** What {@link #rewrite} writes: items to put, in order, then items to delete. */
  record Rewrite(List<Item> records, SortedSet<UUID> deletions) {
    public static final Rewrite NONE = new Rewrite(List.of(), new TreeSet<>());

    public Rewrite {
      records = List.copyOf(records);
      deletions = Collections.unmodifiableSortedSet(new TreeSet<>(deletions));
    }

    public boolean isEmpty() {
      return records.isEmpty() && deletions.isEmpty();
    }
  }

  /** The versions from {@code min} (inclusive) to {@code max} (exclusive; null for unbounded). */
  record Range(Version min, Version max) {
    public Range {
      Objects.requireNonNull(min);
      if (max != null && max.compareTo(min) <= 0)
        throw new IllegalArgumentException("Empty version range " + min + ".." + max);
    }

    public static Range of(String min, String max) {
      return new Range(Version.parse(min), max == null ? null : Version.parse(max));
    }

    public boolean contains(Version v) {
      return v.compareTo(min) >= 0 && (max == null || v.compareTo(max) < 0);
    }

    boolean overlaps(Range o) {
      return (max == null || o.min.compareTo(max) < 0)
          && (o.max == null || min.compareTo(o.max) < 0);
    }

    @Override
    public String toString() {
      return "[" + min + ", " + (max == null ? "" : max) + ")";
    }
  }

  /** True if both migrations could claim one upgrade, which an installation must not allow. */
  static boolean ambiguous(RecordMigration a, RecordMigration b) {
    return a.profile().equals(b.profile())
        && a.from().overlaps(b.from())
        && a.to().overlaps(b.to());
  }
}
