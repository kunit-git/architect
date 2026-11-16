package dev.architect.profile.sysml2;

import dev.architect.model.generic.ProfileId;
import dev.architect.profiles.ProfileEnvironment;
import dev.architect.profiles.RecordMigration;
import java.util.List;
import java.util.Map;

/**
 * The record migrations of the bundled SysML profile (ADR 0018), installed with it, so that a model
 * pinned to an earlier version upgrades without a mapping file.
 */
final class Sysml2Migrations {
  private Sysml2Migrations() {}

  /**
   * 1.x before 1.3.1 to 1.3.1 and later 1.x: attribute and reference usages are always referential,
   * so 1.3.1 derives their {@code isReference} (SV2-03), and the values earlier versions stored for
   * them are dropped. The flag of other usages stays authored.
   */
  static final RecordMigration DERIVED_REFERENCE =
      new RecordMigration() {
        @Override
        public ProfileId profile() {
          return Sysml2Profile.ID;
        }

        @Override
        public Range from() {
          return Range.of("1.0.0", "1.3.1");
        }

        @Override
        public Range to() {
          return Range.of("1.3.1", "2.0.0");
        }

        @Override
        public Map<String, Object> mapping(ProfileEnvironment from, ProfileEnvironment to) {
          return Map.of(
              "dropProperties",
              Map.of(
                  Sysml2Profile.NS + ":AttributeUsage", List.of("isReference"),
                  Sysml2Profile.NS + ":ReferenceUsage", List.of("isReference")));
        }

        @Override
        public String toString() {
          return "sysml2 derived isReference";
        }
      };

  /** 1.x to 2.0.0: the profile rebuilt on KerML. */
  static final RecordMigration KERML_FOUNDATION = new KermlFoundationMigration();

  static final List<RecordMigration> ALL = List.of(DERIVED_REFERENCE, KERML_FOUNDATION);
}
