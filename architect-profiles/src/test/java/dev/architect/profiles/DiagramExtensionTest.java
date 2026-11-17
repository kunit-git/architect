package dev.architect.profiles;

import static dev.architect.profiles.Fixtures.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.StereotypeId;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Schema 2 diagram extension and inheritance (ADR 0019 §2, FIX_ARCH.md PX5). */
class DiagramExtensionTest {
  private static final String BASE = "com.example.base";
  private static final String EXT = "com.example.ext";
  private static final String AT = EXT + "@1.0.0/";
  private static final DiagramTypeId MAP = DiagramTypeId.parse(BASE + ":Map");

  /** A schema 1 base: nodes on a map, drawn as boxes, created by the {@code node} recipe. */
  private static ProfilePackage base() {
    return new Pkg(BASE)
        .file(
            "stereotypes/model.json",
            "{'id':'Model','label':'Model','contains':[{'role':'nodes','targets':['Node']}]}")
        .file("stereotypes/node.json", "{'id':'Node','label':'Node'}")
        .file("notation/node.json", "{'id':'Node.box','for':'Node','kind':'node'}")
        .file(
            "diagrams/map.json",
            "{'id':'Map','label':'Map','owners':['Model'],'presentations':['Node.box'],"
                + "'palette':[{'label':'Nodes','tools':[{'id':'node','label':'Node','recipe':'node'}]}],"
                + recipes("node", "Node", "Node.box")
                + ",'frame':{'kind':'map'}}")
        .build();
  }

  private static String recipes(String id, String stereotype, String presentation) {
    return "'recipes':[" + recipe(id, stereotype, presentation) + "]";
  }

  private static String recipe(String id, String stereotype, String presentation) {
    return "{'id':'"
        + id
        + "','label':'"
        + id
        + "','inputs':[{'id':'owner','label':'Owner','targets':['"
        + BASE
        + ":Model'],'context':true}],'steps':[{'create':'"
        + stereotype
        + "','as':'item','owner':{'$input':'owner'}},{'place':'item','presentation':'"
        + presentation
        + "'}]}";
  }

  /** A schema 2 extension adding {@code Service}, a specialization of the base's node. */
  private static Pkg ext() {
    return new Pkg(EXT)
        .schema(2)
        .root(BASE + ":Model")
        .dependsOn(BASE, "1.0.0")
        .file(
            "stereotypes/service.json",
            "{'id':'Service','label':'Service','specializes':['" + BASE + ":Node']}")
        .file("notation/service.json", "{'id':'Service.hex','for':'Service','kind':'node'}");
  }

  private static ProfileEnvironment compiled(Pkg ext) {
    var loaded = compile(ext.build(), base());
    assertTrue(loaded.ok(), () -> loaded.problems().toString());
    return loaded.environment();
  }

  private static List<String> errorsOf(Pkg ext) {
    return errors(compile(ext.build(), base()).problems());
  }

  @Test
  void anExtensionAddsToTheBaseTypeInModelsOfTheExtensionOnly() {
    var env =
        compiled(
            ext()
                .file(
                    "diagrams/map.json",
                    "{'extend':'"
                        + BASE
                        + ":Map','presentations':['Service.hex'],"
                        + "'palette':[{'label':'Nodes','tools':[{'id':'service','label':'Service','recipe':'service'}]},"
                        + "{'label':'Services','tools':[{'id':'service2','label':'Other','recipe':'service'}]}],"
                        + recipes("service", "Service", "Service.hex")
                        + "}"));
    var map = env.diagramType(MAP).orElseThrow();
    assertEquals(List.of(BASE + ":Node.box", EXT + ":Service.hex"), map.presentations());
    assertEquals(List.of("node", "service"), map.recipes().stream().map(Recipe::id).toList());
    assertEquals(List.of("Nodes", "Services"), map.palette().stream().map(g -> g.label()).toList());
    assertEquals(
        List.of("node", "service"),
        map.palette().getFirst().tools().stream().map(DiagramType.Tool::id).toList());
    assertEquals(BASE + "@1.0.0/diagrams/map.json", map.source());
    assertEquals(List.of(AT + "diagrams/map.json"), map.contributions());
    // The most specific presentation is the default for a new view.
    var service = StereotypeId.parse(EXT + ":Service");
    assertEquals(
        EXT + ":Service.hex",
        env.presentations(service).stream()
            .filter(n -> map.presentations().contains(n.id()))
            .findFirst()
            .orElseThrow()
            .id());

    var plain = compile(base()).environment();
    assertEquals(List.of(BASE + ":Node.box"), plain.diagramType(MAP).orElseThrow().presentations());
  }

  @Test
  void anInheritingTypeStartsFromItsBaseAndNamesBaseRecipes() {
    var env =
        compiled(
            ext()
                .file(
                    "diagrams/services.json",
                    "{'id':'Services','label':'Services','inherits':'"
                        + BASE
                        + ":Map','presentations':['Service.hex'],"
                        + "'palette':[{'label':'All','tools':["
                        + "{'id':'service','label':'Service','recipe':'service'},"
                        + "{'id':'node','label':'Node','recipe':'node'},"
                        + "{'id':'qualified','label':'Node','recipe':'"
                        + BASE
                        + ":Map#node'}]}],"
                        + recipes("service", "Service", "Service.hex")
                        + "}"));
    var services = env.diagramType(DiagramTypeId.parse(EXT + ":Services")).orElseThrow();
    assertEquals(List.of(BASE + ":Node.box", EXT + ":Service.hex"), services.presentations());
    assertEquals(
        List.of("node", "service", BASE + ":Map#node"),
        services.recipes().stream().map(Recipe::id).toList());
    assertEquals(new DiagramType.Frame("map"), services.frame());
    assertEquals(DiagramType.FREE_LAYOUT, services.layout());
    assertEquals(java.util.Set.of(StereotypeId.parse(BASE + ":Model")), services.owners());
    assertEquals(List.of(BASE + "@1.0.0/diagrams/map.json"), services.contributions());
    assertEquals(3, services.palette().getFirst().tools().size());
  }

  @Test
  void aQualifiedRecipeIsCheckedAgainstTheTypeThatUsesIt() {
    // A new type that does not show Node.box cannot run the base's node recipe.
    assertEquals(
        List.of(
            "PRESENTATION_NOT_ALLOWED "
                + AT
                + "diagrams/services.json#/palette/0/tools/0/recipe/steps/1/presentation"),
        errorsOf(
            ext()
                .file(
                    "diagrams/services.json",
                    "{'id':'Services','label':'Services','presentations':['Service.hex'],"
                        + "'palette':[{'label':'All','tools':[{'id':'node','label':'Node','recipe':'"
                        + BASE
                        + ":Map#node'}]}]}")));
  }

  @Test
  void collisionsAndReferencesOutsideTheClosureFailToCompile() {
    assertEquals(
        List.of(
            "DUPLICATE_ID " + AT + "diagrams/map.json#/palette/0/tools/0/id",
            "DUPLICATE_ID " + AT + "diagrams/map.json#/recipes/0/id"),
        errorsOf(
                ext()
                    .file(
                        "diagrams/map.json",
                        "{'extend':'"
                            + BASE
                            + ":Map','palette':[{'label':'Nodes','tools':[{'id':'node','label':'N','recipe':'node'}]}],"
                            + recipes("node", "Service", "Service.hex")
                            + ",'presentations':['Service.hex']}"))
            .stream()
            .sorted()
            .toList());
    assertEquals(
        List.of("UNKNOWN_DIAGRAM_TYPE " + AT + "diagrams/x.json#/extend"),
        errorsOf(ext().file("diagrams/x.json", "{'extend':'" + BASE + ":Nothing'}")));
    assertEquals(
        List.of("INVALID_DEFINITION " + AT + "diagrams/x.json#/extend"),
        errorsOf(
            ext()
                .file("diagrams/own.json", "{'id':'Own','label':'Own'}")
                .file("diagrams/x.json", "{'extend':'Own'}")));
    assertEquals(
        List.of("UNKNOWN_PRESENTATION " + AT + "diagrams/x.json#/presentations/0"),
        errorsOf(
            ext()
                .file(
                    "diagrams/x.json",
                    "{'extend':'" + BASE + ":Map','presentations':['com.example.other:X.box']}")));
    // The base cannot see the extension, so a sibling package's type is out of its closure.
    var other =
        new Pkg("com.example.other")
            .schema(2)
            .root(BASE + ":Model")
            .dependsOn(BASE, "1.0.0")
            .file(
                "diagrams/x.json",
                "{'id':'X','label':'X','inherits':'" + EXT + ":Services','palette':[]}")
            .build();
    assertEquals(
        List.of("UNKNOWN_DIAGRAM_TYPE com.example.other@1.0.0/diagrams/x.json#/inherits"),
        errors(compile(other, base(), ext().build()).problems()));
  }

  @Test
  void inheritanceCyclesAreRejected() {
    var problems =
        errorsOf(
            ext()
                .file("diagrams/a.json", "{'id':'A','label':'A','inherits':'B'}")
                .file("diagrams/b.json", "{'id':'B','label':'B','inherits':'A'}"));
    assertEquals(
        List.of("INVALID_DEFINITION " + AT + "diagrams/a.json#/inherits"),
        problems,
        problems::toString);
  }

  @Test
  void schema2KeysAreUnknownInASchema1Package() {
    assertEquals(
        List.of("UNKNOWN_KEY " + AT + "diagrams/x.json#/extend"),
        errorsOf(
            ext()
                .schema(1)
                .file("diagrams/x.json", "{'id':'X','label':'X','extend':'" + BASE + ":Map'}")));
    assertEquals(
        List.of("UNKNOWN_KEY " + AT + "diagrams/x.json#/inherits"),
        errorsOf(
            ext()
                .schema(1)
                .file("diagrams/x.json", "{'id':'X','label':'X','inherits':'" + BASE + ":Map'}")));
  }

  @Test
  void profileDiffSeesAChangedContribution() {
    var before =
        compiled(
            ext()
                .file(
                    "diagrams/map.json",
                    "{'extend':'" + BASE + ":Map','presentations':['Service.hex']}"));
    var after =
        compiled(
            ext()
                .version("1.1.0")
                .file(
                    "diagrams/map.json",
                    "{'extend':'"
                        + BASE
                        + ":Map','presentations':['Service.hex'],"
                        + recipes("service", "Service", "Service.hex")
                        + "}"));
    var changes =
        ProfileDiff.between(before, after).changes().stream()
            .filter(c -> c.subject() == ProfileDiff.Subject.DIAGRAM_TYPE)
            .map(Object::toString)
            .toList();
    assertEquals(List.of("ADDITIVE CHANGED DIAGRAM_TYPE " + MAP), changes);
  }
}
