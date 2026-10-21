package dev.architect.testkit;

import dev.architect.model.*;
import java.util.*;
import java.util.function.Supplier;

/**
 * Seeded synthetic models for storage benchmarks. Each "unit" is a class with two ordered
 * attributes, one operation with one parameter, and one relationship (alternating generalization
 * and association); packages hold 25 units and one class diagram showing up to 20 of their classes
 * with edges for relationships between shown classes.
 */
public final class ModelGenerator {
  private ModelGenerator() {}

  public static ModelSnapshot generate(int semanticElements, long seed) {
    Supplier<UUID> ids = Ids.seeded(seed);
    var modelId = ids.get();
    var b = ModelSnapshot.builder(ModelManifest.current(modelId));
    var none = Extensions.NONE;
    b.put(new UmlModel(modelId, "Generated " + semanticElements, "", none));
    var typesId = ids.get();
    b.put(new UmlPackage(typesId, modelId, "Types", Visibility.PUBLIC, "", none));
    var types = new ArrayList<UUID>();
    for (var name : List.of("String", "Integer", "Decimal")) {
      var id = ids.get();
      types.add(id);
      b.put(new UmlPrimitiveType(id, typesId, name, Visibility.PUBLIC, "", none));
    }
    int count = 5;
    int packageIndex = 0;
    var first = OrderKey.between(null, null);
    var second = OrderKey.between(first, null);
    while (count < semanticElements) {
      var packageId = ids.get();
      b.put(
          new UmlPackage(
              packageId, modelId, "Package" + packageIndex++, Visibility.PUBLIC, "", none));
      count++;
      var diagramId = ids.get();
      b.put(new Diagram(diagramId, packageId, DiagramKind.CLASS_DIAGRAM, "Overview", "", none));
      var classes = new ArrayList<UUID>();
      var nodes = new HashMap<UUID, UUID>();
      for (int unit = 0; unit < 25 && count < semanticElements; unit++) {
        var classId = ids.get();
        b.put(
            new UmlClass(
                classId,
                packageId,
                "Class" + unit,
                Visibility.PUBLIC,
                false,
                "Generated class " + unit + " of package " + packageIndex + ".",
                none));
        b.put(
            new UmlAttribute(
                ids.get(),
                classId,
                first,
                "id",
                Visibility.PRIVATE,
                types.get(0),
                Multiplicity.ONE,
                false,
                null,
                "",
                none));
        b.put(
            new UmlAttribute(
                ids.get(),
                classId,
                second,
                "amount",
                Visibility.PRIVATE,
                types.get(2),
                Multiplicity.OPTIONAL,
                false,
                null,
                "",
                none));
        var operationId = ids.get();
        b.put(
            new UmlOperation(
                operationId,
                classId,
                first,
                "update",
                Visibility.PUBLIC,
                null,
                false,
                false,
                "",
                none));
        b.put(
            new UmlParameter(
                ids.get(),
                operationId,
                first,
                "value",
                ParameterDirection.IN,
                types.get(1),
                Multiplicity.ONE,
                "",
                none));
        count += 5;
        UUID relationship = null;
        UUID source = null, target = null;
        if (!classes.isEmpty()) {
          var other = classes.get(classes.size() - 1);
          relationship = ids.get();
          if (unit % 2 == 0) {
            b.put(new Generalization(relationship, classId, other, "", none));
            source = classId;
            target = other;
          } else {
            b.put(
                new Association(
                    relationship,
                    packageId,
                    "",
                    List.of(
                        new AssociationEnd(
                            ids.get(), other, "", Multiplicity.ONE, Aggregation.NONE, false),
                        new AssociationEnd(
                            ids.get(), classId, "", Multiplicity.MANY, Aggregation.NONE, true)),
                    "",
                    none));
            source = other;
            target = classId;
          }
          count++;
        }
        classes.add(classId);
        if (unit < 20) {
          var nodeId = ids.get();
          nodes.put(classId, nodeId);
          b.put(
              new DiagramNode(
                  nodeId,
                  diagramId,
                  classId,
                  Geometry.round((unit % 5) * 220.0),
                  Geometry.round((unit / 5) * 160.0),
                  Geometry.round(180),
                  Geometry.round(120),
                  Style.DEFAULT,
                  none));
          if (relationship != null && nodes.containsKey(source) && nodes.containsKey(target))
            b.put(
                new DiagramEdge(
                    ids.get(),
                    diagramId,
                    relationship,
                    nodes.get(source),
                    nodes.get(target),
                    List.of(),
                    Style.DEFAULT,
                    none));
        }
      }
    }
    return b.build();
  }
}
