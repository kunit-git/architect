package dev.architect.profile.uml;

import static dev.architect.profile.uml.UmlModels.end;

import dev.architect.model.Bounds;
import dev.architect.model.OrderKey;
import dev.architect.model.generic.*;
import dev.architect.profiles.model.Snapshot;
import dev.architect.testkit.Ids;
import java.util.*;
import java.util.function.Supplier;

/**
 * Seeded synthetic UML models for the benchmarks, shaped like the format-1 {@code ModelGenerator}
 * so results stay comparable: each "unit" is a class with two ordered attributes, one operation
 * with one parameter, and one relationship (alternating generalization and association); packages
 * hold 25 units and one class diagram showing up to 20 of their classes with edges for
 * relationships between shown classes.
 */
public final class UmlGenerator {
  private UmlGenerator() {}

  public static Snapshot generate(int items, long seed) {
    Supplier<UUID> ids = Ids.seeded(seed);
    var modelId = ids.get();
    var b = UmlModels.create(modelId, "Generated " + items);
    var typesId = ids.get();
    b.add(typesId, modelId, "Package", "name", "Types");
    var types = new ArrayList<UUID>();
    for (var name : List.of("String", "Integer", "Decimal")) {
      var id = ids.get();
      types.add(id);
      b.add(id, typesId, "PrimitiveType", "name", name);
    }
    int count = 5;
    int packageIndex = 0;
    var first = OrderKey.between(null, null);
    var second = OrderKey.between(first, null);
    var diagrams = new ArrayList<Diagram>();
    var nodes = new ArrayList<NodeView>();
    var edges = new ArrayList<EdgeView>();
    while (count < items) {
      var packageId = ids.get();
      b.add(packageId, modelId, "Package", "name", "Package" + packageIndex++);
      count++;
      var diagramId = ids.get();
      diagrams.add(
          new Diagram(
              diagramId,
              packageId,
              DiagramTypeId.parse(Uml.NS + ":ClassDiagram"),
              "Overview",
              null));
      var classes = new ArrayList<UUID>();
      var shown = new HashMap<UUID, UUID>();
      for (int unit = 0; unit < 25 && count < items; unit++) {
        var classId = ids.get();
        b.put(
            UmlModels.item(classId, packageId, "Class", "name", "Class" + unit)
                .with(
                    "documentation",
                    new Value.Text(
                        "Generated class " + unit + " of package " + packageIndex + ".")));
        b.add(
            ids.get(),
            classId,
            "Property",
            first,
            "name",
            "id",
            "visibility",
            "private",
            "type",
            types.get(0),
            "multiplicity",
            "1");
        b.add(
            ids.get(),
            classId,
            "Property",
            second,
            "name",
            "amount",
            "visibility",
            "private",
            "type",
            types.get(2),
            "multiplicity",
            "0..1");
        var operationId = ids.get();
        b.add(operationId, classId, "Operation", first, "name", "update", "visibility", "public");
        b.add(
            ids.get(),
            operationId,
            "Parameter",
            first,
            "name",
            "value",
            "direction",
            "in",
            "type",
            types.get(1),
            "multiplicity",
            "1");
        count += 5;
        UUID relationship = null, source = null, target = null, sourceEnd = null, targetEnd = null;
        String presentation = null, sourceRole = null, targetRole = null;
        if (!classes.isEmpty()) {
          var other = classes.getLast();
          relationship = ids.get();
          if (unit % 2 == 0) {
            b.add(relationship, classId, "Generalization", "general", other);
            presentation = "Generalization.line";
            source = classId;
            target = other;
            sourceRole = "specific";
            targetRole = "general";
          } else {
            sourceEnd = ids.get();
            targetEnd = ids.get();
            b.association(
                relationship,
                other,
                null,
                end(sourceEnd),
                end(targetEnd).type(classId).multiplicity("0..*").asNavigable());
            presentation = "Association.line";
            source = other;
            target = classId;
            sourceRole = targetRole = "end";
          }
          count++;
        }
        classes.add(classId);
        if (unit < 20) {
          var nodeId = ids.get();
          shown.put(classId, nodeId);
          nodes.add(
              new NodeView(
                  nodeId,
                  diagramId,
                  classId,
                  Uml.NS + ":Class.box",
                  null,
                  Bounds.of((unit % 5) * 220.0, (unit / 5) * 160.0, 180, 120),
                  null,
                  null));
          if (relationship != null && shown.containsKey(source) && shown.containsKey(target))
            edges.add(
                new EdgeView(
                    ids.get(),
                    diagramId,
                    relationship,
                    Uml.NS + ":" + presentation,
                    List.of(
                        new EdgeView.End(shown.get(source), sourceRole, sourceEnd),
                        new EdgeView.End(shown.get(target), targetRole, targetEnd)),
                    List.of(),
                    null,
                    null,
                    null));
        }
      }
    }
    for (var d : diagrams) b.put(d);
    for (var n : nodes) b.put(n);
    for (var e : edges) b.put(e);
    return b.build();
  }
}
