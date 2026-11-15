package dev.architect.commands.generic;

import dev.architect.profiles.RecordMigration;
import java.util.*;

/**
 * Writes what an installed {@link RecordMigration} computes for the model, as part of a profile
 * upgrade transaction after {@link ChangeProfile} and {@link MigrateRecords} (ADR 0018). Like
 * {@link MigrateRecords} it writes records directly; the transaction's validation checks every
 * result under the new profile. Deletions go through {@link DeleteItems}, after the records are
 * written, so references the rewritten records already dropped do not refuse or cascade.
 */
public record RewriteRecords(RecordMigration migration) implements Edit {
  public RewriteRecords {
    Objects.requireNonNull(migration);
  }

  @Override
  public void execute(EditScope scope) {
    var before = scope.base().snapshot().environment();
    var rewrite = migration.rewrite(before, scope.env(), scope.snapshot());
    for (var item : rewrite.records()) {
      if (item.ownerId() == null && scope.item(item.id()).isEmpty())
        throw Reject.of(
            Reject.MISSING_OWNER,
            "The migration of " + migration.profile() + " adds a second root " + item.id(),
            item.id());
      scope.put(item);
    }
    var deletions = new TreeSet<UUID>();
    for (var id : rewrite.deletions()) if (scope.item(id).isPresent()) deletions.add(id);
    if (!deletions.isEmpty()) new DeleteItems(deletions).execute(scope);
  }

  @Override
  public String label() {
    return "Rewrite records";
  }
}
