package dev.architect.profile.sysml1;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.*;
import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value.Text;
import dev.architect.profiles.model.Snapshot;
import dev.architect.profiles.views.ViewQuery;
import dev.architect.profiles.views.ViewSpecs;
import dev.architect.testkit.Ids;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * The bundled requirements table and requirement matrices: the table lists requirements with what
 * satisfies and verifies them, and the satisfy matrix creates satisfy relationships.
 */
class Sysml1ViewsTest {
  private static StereotypeId s(String name) {
    return new StereotypeId(Sysml1Profile.NS, name);
  }

  private static StereotypeId uml(String name) {
    return new StereotypeId("org.architect.uml", name);
  }

  private final Editor editor;
  private final UUID root;

  Sysml1ViewsTest() {
    var ids = Ids.seeded(7);
    editor =
        new Editor(
            Snapshot.create(ids.get(), "Vehicle", Sysml1Environments.sysml()), ids, 1000, Map.of());
    root = editor.state().snapshot().modelId();
  }

  private UUID create(StereotypeId stereotype, UUID owner, String name) {
    return editor
        .execute(new CreateItem(stereotype, owner, Map.of("name", new Text(name))))
        .created()
        .getFirst();
  }

  @Test
  void theRequirementsTableShowsWhatSatisfiesEachRequirement() {
    var pkg = create(uml("Package"), root, "Requirements");
    var speed = create(s("Requirement"), pkg, "Top speed");
    var range = create(s("Requirement"), pkg, "Range");
    var engine = create(s("Block"), root, "Engine");
    editor.execute(
        CreateConnection.between(Sysml1Environments.sysml(), s("Satisfy"), engine, speed));

    var table =
        editor
            .execute(
                new CreateDiagram(
                    new DiagramTypeId(Sysml1Profile.NS, "RequirementsTable"), pkg, "Reqs"))
            .created()
            .getFirst();
    var snapshot = editor.state().snapshot();
    var d = snapshot.diagrams().get(table);
    var type = snapshot.environment().diagramType(d.type()).orElseThrow();
    var spec = ViewSpecs.table(d, type);
    var q = new ViewQuery(snapshot, editor.state().index());
    var rows =
        q.rows(spec.scopeOr(d.ownerId()), spec.recursive(), spec.rowTypes(), spec.subtypes());
    assertEquals(Set.of(speed, range), Set.copyOf(rows.stream().map(i -> i.id()).toList()));
    var speedRow = rows.stream().filter(i -> i.id().equals(speed)).findFirst().orElseThrow();
    assertEquals("Engine", q.text(spec, speedRow, spec.column("satisfiedBy").orElseThrow()));
    assertFalse(q.text(spec, speedRow, spec.column("requirementId").orElseThrow()).isEmpty());
    assertEquals(
        List.of(), ViewSpecs.check(snapshot.environment(), snapshot, d, type), "no problems");
  }

  @Test
  void theSatisfyMatrixCreatesSatisfyRelationships() {
    var engine = create(s("Block"), root, "Engine");
    var speed = create(s("Requirement"), root, "Top speed");
    var matrix =
        editor
            .execute(
                new CreateDiagram(
                    new DiagramTypeId(Sysml1Profile.NS, "SatisfyMatrix"), root, "Satisfy"))
            .created()
            .getFirst();
    var snapshot = editor.state().snapshot();
    var d = snapshot.diagrams().get(matrix);
    var spec = ViewSpecs.matrix(d, snapshot.environment().diagramType(d.type()).orElseThrow());
    var q = new ViewQuery(snapshot, editor.state().index());
    var grid = q.matrix(spec, root);
    assertEquals(List.of(engine), grid.rows().stream().map(i -> i.id()).toList());
    var relationship =
        q.creatable(spec.relationships(), grid.rows().getFirst(), grid.columns().getFirst())
            .orElseThrow();
    assertEquals(s("Satisfy"), relationship);
    editor.execute(
        CreateConnection.between(Sysml1Environments.sysml(), relationship, engine, speed));
    assertEquals(
        1,
        new ViewQuery(editor.state().snapshot(), editor.state().index())
            .matrix(spec, root)
            .at(engine, speed)
            .size());
  }
}
