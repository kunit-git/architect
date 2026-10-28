package dev.architect.profile.uml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.*;
import dev.architect.diagrams.Rect;
import dev.architect.diagrams.profile.Layouts;
import dev.architect.diagrams.profile.Mark;
import dev.architect.diagrams.profile.ProfileScene;
import dev.architect.diagrams.profile.ProfileSvg;
import dev.architect.model.Point;
import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.NodeView;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.Validation;
import dev.architect.profiles.model.Snapshot;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * UML notation of milestone 4d (PLAN_PROFILE.md §13): diagram frames, shapes on their parent's
 * border and the notation of each diagram family, asserted on the scene that the desktop paints and
 * the exports write.
 */
class UmlNotationTest {
  private static final Layouts LAYOUTS = UmlProfile.install(Layouts.standard());

  @Test
  void framedDiagramsAreHeadedByKindAndNameAndBoundTheirExports() {
    var shop = UmlSamples.shop();
    var headings = new TreeMap<String, String>();
    for (var diagram : shop.diagrams().values()) {
      var scene = ProfileScene.of(shop, diagram.id(), LAYOUTS);
      var frame = scene.diagramFrame();
      headings.put(diagram.name(), frame.map(ProfileScene.Frame::heading).orElse(""));
      if (frame.isEmpty()) continue;
      var bounds = frame.get().bounds();
      assertTrue(bounds.contains(scene.extent()), diagram.name() + " encloses its content");
      assertTrue(scene.exportBounds().contains(bounds), "the frame is exported whole");
      assertEquals(scene.exportBounds(), bounds.grow(1), "and bounds the export");
      assertTrue(ProfileSvg.write(scene).contains(">" + frame.get().heading() + "</text>"));
    }
    // A sequence, activity or state machine diagram is framed by its behavior's own view.
    assertEquals(
        Map.of(
            "Checkout", "",
            "Domain", "class Domain",
            "Order example", "object Order example",
            "Order lifecycle", "",
            "Place order flow", "",
            "Shop components", "cmp Shop components",
            "Shop deployment", "deployment Shop deployment",
            "Shop internal structure", "cmp Shop internal structure",
            "Shop packages", "pkg Shop packages",
            "Shop use cases", "uc Shop use cases"),
        headings);
  }

  @Test
  void aLinkShowsTheEndsOfItsAssociationAtTheObjectsPlayingThem() {
    var shop = UmlSamples.shop();
    var link = only(shop, "Link");
    var scene = sceneOf(shop, link);
    var edge = scene.edge(scene.viewsOf(link.id()).getFirst()).orElseThrow();
    assertEquals(List.of("order", "lines"), endLabels(edge));
    // "lines" is composite and navigable: the diamond is at the order's end, the arrow at the
    // line's.
    assertEquals(List.of("filled", "open"), decorations(edge));
    assertEquals(new Int(java.math.BigInteger.ONE), value(shop, link, "sourceEnd"));

    // Drawn from the line object to the order, the same link shows the ends the other way round.
    var order = link.ownerId();
    var line = ((Ref) link.values().get("target")).target();
    var reversed =
        shop.edit()
            .put(link.withOwner(line, link.ownerRole()).with("target", new Ref(order)))
            .build();
    assertEquals(new Int(java.math.BigInteger.TWO), value(reversed, link, "sourceEnd"));
    var view = shop.edges().get(edge.id());
    reversed =
        reversed
            .edit()
            .put(
                view.withEnds(
                    List.of(
                        view.ends().getFirst().withView(view.ends().getLast().viewId()),
                        view.ends().getLast().withView(view.ends().getFirst().viewId()))))
            .build();
    var reversedEdge =
        sceneOf(reversed, reversed.item(link.id()).orElseThrow()).edge(edge.id()).orElseThrow();
    assertEquals(List.of("lines", "order"), endLabels(reversedEdge));
    assertEquals(List.of("open", "filled"), decorations(reversedEdge));
  }

  @Test
  void portsAndPinsSitOnTheirParentsBorderWithTheirNamesOutside() {
    var shop = UmlSamples.shop();
    int checked = 0;
    for (var view : shop.nodes().values()) {
      var item = shop.item(view.itemId()).orElseThrow();
      var env = shop.environment();
      if (!env.isA(item.stereotype(), Uml.id("Port")) && !env.isA(item.stereotype(), Uml.id("Pin")))
        continue;
      var scene = ProfileScene.of(shop, view.diagramId(), LAYOUTS);
      var node = scene.node(view.id()).orElseThrow();
      var parent = scene.node(view.parentId()).orElseThrow().bounds();
      assertOnBorder(parent, node.bounds());
      var names = node.outside().stream().map(m -> ((Mark.Label) m).text()).toList();
      assertFalse(names.isEmpty(), "the name is drawn outside " + node.accessibility());
      for (var m : node.outside())
        assertFalse(parent.grow(-1).contains(((Mark.Label) m).baseline()), "beyond the border");
      assertTrue(ProfileSvg.write(scene).contains(">" + names.getFirst() + "</text>"));

      // Dragged to the middle of its parent, it is drawn on the nearest side instead.
      var middle = scene.stored(view.parentId(), centredIn(parent, node.bounds()));
      var dragged = shop.edit().put(view.withBounds(middle.toBounds())).build();
      var moved = ProfileScene.of(dragged, view.diagramId(), LAYOUTS);
      assertOnBorder(parent, moved.node(view.id()).orElseThrow().bounds());
      checked++;
    }
    assertEquals(3, checked, "two ports and the one pin drawn");
  }

  @Test
  void anEntryPointSitsOnItsStateMachinesFrameButAnInitialStateDoesNot() {
    var shop = UmlSamples.shop();
    var machine = only(shop, "StateMachine");
    var frame =
        shop.nodes().values().stream()
            .filter(v -> v.itemId().equals(machine.id()))
            .findFirst()
            .orElseThrow();
    var scene = ProfileScene.of(shop, frame.diagramId(), LAYOUTS);
    var bounds = scene.node(frame.id()).orElseThrow().bounds();
    var inside = new Rect(bounds.x() + 40, bounds.y() + 60, 20, 20);
    var entry = UUID.randomUUID();
    var initial = UUID.randomUUID();
    var edit = shop.edit();
    for (var p : List.of(Map.entry(entry, "entryPoint"), Map.entry(initial, "initial"))) {
      var role = p.getValue().equals("entryPoint") ? "connectionPoints" : null;
      var owner = role == null ? machine.ownerId() : machine.id();
      edit.put(
          new Item(
              p.getKey(),
              owner,
              role,
              Uml.id("Pseudostate"),
              new TreeMap<>(Map.of("name", new Text("in"), "kind", new Literal(p.getValue())))));
      edit.put(
          new NodeView(
              UUID.randomUUID(),
              frame.diagramId(),
              p.getKey(),
              "org.architect.uml:Pseudostate.mark",
              frame.id(),
              scene.stored(frame.id(), inside).toBounds(),
              null,
              null));
    }
    var after = edit.build();
    var drawn = ProfileScene.of(after, frame.diagramId(), LAYOUTS);
    var entryNode = drawn.node(drawn.viewsOf(entry).getFirst()).orElseThrow();
    assertOnBorder(bounds, entryNode.bounds());
    assertEquals(bounds.x(), entryNode.bounds().center().x(), 0.01, "on the nearest, left side");
    assertEquals(
        List.of("in"), entryNode.outside().stream().map(m -> ((Mark.Label) m).text()).toList());
    assertEquals(inside, drawn.node(drawn.viewsOf(initial).getFirst()).orElseThrow().bounds());
  }

  @Test
  void aCompositeStructureShowsPartsConnectorsAndACollaborationUsesRoleBindings() {
    var env = UmlEnvironments.uml();
    var editor = new Editor(Snapshot.create(UUID.randomUUID(), "Model", env));
    var root = editor.state().snapshot().modelId();
    var sale = create(editor, "Collaboration", root, "Sale");
    var buyer = create(editor, "Property", sale, "buyer");
    var seller = create(editor, "Property", sale, "seller");
    var shop = create(editor, "Class", root, "Shop");
    var diagram =
        editor
            .execute(
                new CreateDiagram(
                    new DiagramTypeId("org.architect.uml", "CompositeStructureDiagram"),
                    shop,
                    "Shop"))
            .created()
            .getFirst();
    var frame =
        editor
            .execute(new AddNode(diagram, shop, dev.architect.model.Bounds.of(0, 0, 600, 400)))
            .created()
            .getFirst();
    var customer = recipe(editor, diagram, "part", Map.of("owner", shop), frame, Point.of(40, 60));
    var clerk = recipe(editor, diagram, "part", Map.of("owner", shop), frame, Point.of(380, 60));
    editor.execute(new AddNode(diagram, sale, dev.architect.model.Bounds.of(700, 0, 160, 70)));
    var use =
        recipe(
            editor,
            diagram,
            "collaborationUse",
            Map.of("owner", shop, "collaboration", sale),
            frame,
            Point.of(220, 260));
    editor.execute(
        new RunRecipe(
            diagram,
            "connector",
            Map.of("owner", shop, "source", customer, "target", clerk),
            Point.of(0, 0)));
    editor.execute(
        SetValue.of(
            use,
            "roleBindings",
            new Many(List.of(binding(buyer, customer), binding(seller, clerk)))));
    var snapshot = editor.state().snapshot();
    assertEquals(
        List.of(),
        new Validation(env)
            .check(snapshot).stream()
                .filter(f -> f.diagnostic().severity() == dev.architect.model.Severity.ERROR)
                .toList());

    var scene = ProfileScene.of(snapshot, diagram, LAYOUTS);
    assertEquals(List.of(), scene.problems());
    assertEquals("class Shop", scene.diagramFrame().orElseThrow().heading());
    var useNode = scene.node(scene.viewsOf(use).getFirst()).orElseThrow();
    assertTrue(
        useNode.marks().stream()
            .anyMatch(m -> m instanceof Mark.Label l && l.text().equals("use : Sale")),
        "the use is named with its collaboration");
    var lines =
        useNode.outside().stream()
            .filter(Mark.Polyline.class::isInstance)
            .map(Mark.Polyline.class::cast)
            .toList();
    assertEquals(2, lines.size(), "one dashed line per role binding");
    for (var line : lines) {
      assertEquals(dev.architect.profiles.Notation.LineStyle.DASHED, line.line());
      assertTrue(useNode.bounds().grow(0.5).contains(line.points().getFirst()));
    }
    var parts =
        List.of(customer, clerk).stream()
            .map(p -> scene.node(scene.viewsOf(p).getFirst()).orElseThrow().bounds())
            .toList();
    for (var part : parts)
      assertTrue(
          lines.stream().anyMatch(l -> part.grow(0.5).contains(l.points().getLast())),
          "a binding ends on the part " + part);
    var roles =
        useNode.outside().stream()
            .filter(Mark.Label.class::isInstance)
            .map(m -> ((Mark.Label) m).text())
            .sorted()
            .toList();
    assertEquals(List.of("buyer", "seller"), roles);
    assertTrue(scene.extent().contains(lines.getFirst().points().getLast()));
    var svg = ProfileSvg.write(scene);
    assertTrue(svg.contains(">buyer</text>") && svg.contains(">use : Sale</text>"), svg);
    assertEquals(1, scene.edges().size(), "the connector between the parts");

    // A binding whose part is not drawn draws no line.
    editor.execute(new RemoveViews(Set.of(scene.viewsOf(clerk).getFirst())));
    var fewer = ProfileScene.of(editor.state().snapshot(), diagram, LAYOUTS);
    var remaining = fewer.node(fewer.viewsOf(use).getFirst()).orElseThrow().outside();
    assertEquals(
        List.of("buyer"),
        remaining.stream()
            .filter(Mark.Label.class::isInstance)
            .map(m -> ((Mark.Label) m).text())
            .toList());
  }

  @Test
  void aProfileDiagramShowsExtensionsOfMetaclassesAndStereotypeIconsOnShapes() throws Exception {
    var env = UmlEnvironments.uml();
    var editor = new Editor(Snapshot.create(UUID.randomUUID(), "Model", env));
    var root = editor.state().snapshot().modelId();
    var diagram =
        editor
            .execute(
                new CreateDiagram(
                    new DiagramTypeId("org.architect.uml", "ProfileDiagram"), root, "Profiles"))
            .created()
            .getFirst();
    var profile = recipe(editor, diagram, "profile", Map.of("owner", root), null, Point.of(0, 0));
    var folder =
        editor.state().snapshot().nodes().values().stream()
            .filter(n -> n.itemId().equals(profile))
            .findFirst()
            .orElseThrow()
            .id();
    editor.execute(new SetBounds(folder, null, dev.architect.model.Bounds.of(0, 0, 640, 420)));
    var entity =
        recipe(editor, diagram, "stereotype", Map.of("owner", profile), folder, Point.of(40, 220));
    editor.execute(SetValue.of(entity, "name", new Text("Entity")));
    var extension =
        recipe(
            editor, diagram, "metaclass", Map.of("stereotype", entity), folder, Point.of(40, 60));
    editor.execute(SetValue.of(extension, "isRequired", new Bool(true)));
    var shop = create(editor, "Package", root, "Shop");
    editor.execute(new AddNode(diagram, shop, dev.architect.model.Bounds.of(720, 0, 200, 140)));
    editor.execute(
        new RunRecipe(
            diagram,
            "profileApplication",
            Map.of("source", shop, "target", profile),
            Point.of(0, 0)));
    var snapshot = editor.state().snapshot();
    assertEquals(
        List.of(),
        new Validation(env)
            .check(snapshot).stream()
                .filter(f -> f.diagnostic().severity() == dev.architect.model.Severity.ERROR)
                .toList());

    var scene = ProfileScene.of(snapshot, diagram, LAYOUTS);
    assertEquals(List.of(), scene.problems());
    assertEquals("pkg Profiles", scene.diagramFrame().orElseThrow().heading());
    var metaclass = scene.node(scene.viewsOf(extension).getFirst()).orElseThrow();
    assertEquals(folder, metaclass.parentId(), "drawn inside the profile");
    assertEquals(
        List.of("«metaclass»", "Class"),
        metaclass.marks().stream()
            .filter(Mark.Label.class::isInstance)
            .map(m -> ((Mark.Label) m).text())
            .toList());
    var stereotype = scene.node(scene.viewsOf(entity).getFirst()).orElseThrow().bounds();
    var line =
        metaclass.outside().stream()
            .filter(Mark.Polyline.class::isInstance)
            .map(Mark.Polyline.class::cast)
            .findFirst()
            .orElseThrow();
    assertTrue(stereotype.grow(0.5).contains(line.points().getLast()), "from the stereotype");
    var head =
        metaclass.outside().stream()
            .filter(Mark.Outline.class::isInstance)
            .map(Mark.Outline.class::cast)
            .findFirst()
            .orElseThrow();
    assertEquals(head.stroke(), head.fill(), "a filled triangle at the metaclass");
    assertTrue(
        metaclass.outside().stream()
            .anyMatch(m -> m instanceof Mark.Label l && l.text().equals("{required}")));
    assertEquals(1, scene.edges().size(), "the profile application");
    var svg = ProfileSvg.write(scene);
    assertTrue(svg.contains(">«metaclass»</text>") && svg.contains(">{required}</text>"), svg);

    editor.execute(SetValue.of(extension, "isRequired", new Bool(false)));
    var optional = ProfileScene.of(editor.state().snapshot(), diagram, LAYOUTS);
    assertTrue(
        optional.node(metaclass.id()).orElseThrow().outside().stream()
            .noneMatch(m -> m instanceof Mark.Label l && l.text().equals("{required}")));

    // An element the stereotype is applied to shows its icon: SVG content, or a PNG data URI.
    var order = create(editor, "Class", shop, "Order");
    editor.execute(
        new CreateItem(
            Uml.id("StereotypeApplication"), order, Map.of("stereotype", new Ref(entity))));
    var box =
        editor
            .execute(new AddNode(diagram, order, dev.architect.model.Bounds.of(720, 200, 160, 80)))
            .created()
            .getFirst();
    var red =
        "<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 10 10'>"
            + "<rect x='0' y='0' width='10' height='10' fill='#ff0000'/></svg>";
    editor.execute(SetValue.of(entity, "icons", new Many(List.of(image(red, "SVG", "")))));
    var withIcon = ProfileScene.of(editor.state().snapshot(), diagram, LAYOUTS);
    var orderBox = withIcon.node(box).orElseThrow();
    assertTrue(
        orderBox.marks().stream()
            .anyMatch(m -> m instanceof Mark.Outline o && "#ff0000".equals(o.fill())),
        "the icon is drawn on the shape");
    assertTrue(ProfileSvg.write(withIcon).contains("#ff0000"));
    assertTrue(
        orderBox.marks().stream()
            .anyMatch(m -> m instanceof Mark.Label l && l.text().equals("«Entity»")));

    var png = new java.io.ByteArrayOutputStream();
    javax.imageio.ImageIO.write(
        new java.awt.image.BufferedImage(4, 4, java.awt.image.BufferedImage.TYPE_INT_ARGB),
        "png",
        png);
    var uri = "data:image/png;base64," + Base64.getEncoder().encodeToString(png.toByteArray());
    editor.execute(
        SetValue.of(
            entity,
            "icons",
            new Many(List.of(image("", "", "https://example.com/icon.png"), image("", "", uri)))));
    var withPng = ProfileScene.of(editor.state().snapshot(), diagram, LAYOUTS);
    var images =
        withPng.node(box).orElseThrow().marks().stream()
            .filter(Mark.Image.class::isInstance)
            .map(Mark.Image.class::cast)
            .toList();
    assertEquals(1, images.size(), "a remote icon is skipped for the data URI");
    assertArrayEquals(png.toByteArray(), images.getFirst().png());
  }

  private static Struct image(String content, String format, String location) {
    return new Struct(
        UUID.randomUUID(),
        new TreeMap<>(
            Map.of(
                "content",
                new Text(content),
                "format",
                new Text(format),
                "location",
                new Text(location))));
  }

  @Test
  void unsupportedIconsFallBackToTheNextDrawableImage() throws Exception {
    var fixture = iconFixture("Entity");
    var png = new java.io.ByteArrayOutputStream();
    javax.imageio.ImageIO.write(
        new java.awt.image.BufferedImage(4, 4, java.awt.image.BufferedImage.TYPE_INT_ARGB),
        "png",
        png);
    var good =
        image(
            "",
            "",
            "data:image/png;base64," + Base64.getEncoder().encodeToString(png.toByteArray()));
    var oversized = png.toByteArray();
    java.nio.ByteBuffer.wrap(oversized).putInt(16, 513);
    var truncated = Arrays.copyOf(png.toByteArray(), 24);
    for (var unusable :
        List.of(
            image(
                "<svg viewBox='0 0 10 10'><g transform='translate(1 1)'><rect width='8' height='8'/></g></svg>",
                "SVG",
                ""),
            image("<svg viewBox='0 0 10 10'/>", "SVG", ""),
            image("not a PNG", "PNG", ""),
            image(Base64.getEncoder().encodeToString(oversized), "PNG", ""),
            image(Base64.getEncoder().encodeToString(truncated), "PNG", ""))) {
      fixture
          .editor()
          .execute(SetValue.of(fixture.stereotype(), "icons", new Many(List.of(unusable, good))));
      var scene = ProfileScene.of(fixture.editor().state().snapshot(), fixture.diagram(), LAYOUTS);
      var images =
          scene.node(fixture.view()).orElseThrow().marks().stream()
              .filter(Mark.Image.class::isInstance)
              .map(Mark.Image.class::cast)
              .toList();
      assertEquals(1, images.size(), "skip " + unusable);
      assertArrayEquals(png.toByteArray(), images.getFirst().png());
    }
  }

  @Test
  void longStereotypeLabelsDoNotOverlapTheirIcons() {
    var fixture = iconFixture("CustomerFacingService");
    fixture
        .editor()
        .execute(
            SetValue.of(
                fixture.stereotype(),
                "icons",
                new Many(
                    List.of(
                        image(
                            "<svg viewBox='0 0 10 10'><rect width='10' height='10' fill='#ff0000'/></svg>",
                            "SVG",
                            "")))));
    var scene = ProfileScene.of(fixture.editor().state().snapshot(), fixture.diagram(), LAYOUTS);
    var marks = scene.node(fixture.view()).orElseThrow().marks();
    var icon =
        marks.stream()
            .filter(m -> m instanceof Mark.Outline o && "#ff0000".equals(o.fill()))
            .map(Mark.Outline.class::cast)
            .findFirst()
            .orElseThrow();
    var keyword =
        marks.stream()
            .filter(m -> m instanceof Mark.Label l && l.text().equals("«CustomerFacingService»"))
            .map(Mark.Label.class::cast)
            .findFirst()
            .orElseThrow();
    double iconBottom =
        icon.path().stream()
            .filter(dev.architect.profiles.VectorSymbol.Segment.LineTo.class::isInstance)
            .map(dev.architect.profiles.VectorSymbol.Segment.LineTo.class::cast)
            .mapToDouble(p -> p.y())
            .max()
            .orElseThrow();
    assertTrue(keyword.baseline().y() - 12 > iconBottom, "reserve a header row for the icon");
    assertTrue(ProfileSvg.write(scene).contains("#ff0000"));
  }

  private record IconFixture(Editor editor, UUID stereotype, UUID diagram, UUID view) {}

  private static IconFixture iconFixture(String name) {
    var editor = new Editor(Snapshot.create(UUID.randomUUID(), "Model", UmlEnvironments.uml()));
    var root = editor.state().snapshot().modelId();
    var profile = create(editor, "Profile", root, "Profile");
    var stereotype = create(editor, "Stereotype", profile, name);
    editor.execute(
        new CreateItem(Uml.id("Extension"), stereotype, Map.of("metaclass", new Literal("Class"))));
    var item = create(editor, "Class", root, "Order");
    editor.execute(
        new CreateItem(
            Uml.id("StereotypeApplication"), item, Map.of("stereotype", new Ref(stereotype))));
    var diagram =
        editor
            .execute(
                new CreateDiagram(
                    new DiagramTypeId("org.architect.uml", "ClassDiagram"), root, "Classes"))
            .created()
            .getFirst();
    var view =
        editor
            .execute(new AddNode(diagram, item, dev.architect.model.Bounds.of(0, 0, 160, 80)))
            .created()
            .getFirst();
    return new IconFixture(editor, stereotype, diagram, view);
  }

  private static UUID create(Editor editor, String kind, UUID owner, String name) {
    return editor
        .execute(new CreateItem(Uml.id(kind), owner, Map.of("name", new Text(name))))
        .created()
        .getFirst();
  }

  /** Runs a node recipe in {@code parent} and returns the created item. */
  private static UUID recipe(
      Editor editor, UUID diagram, String recipe, Map<String, UUID> inputs, UUID parent, Point at) {
    var result = editor.execute(new RunRecipe(diagram, recipe, inputs, at, parent));
    var snapshot = result.state().snapshot();
    return result.created().stream()
        .filter(id -> snapshot.item(id).isPresent())
        .findFirst()
        .orElseThrow();
  }

  private static Struct binding(UUID role, UUID element) {
    return new Struct(
        UUID.randomUUID(),
        new TreeMap<>(Map.of("role", new Ref(role), "element", new Ref(element))));
  }

  private static void assertOnBorder(Rect parent, Rect child) {
    var c = child.center();
    double distance =
        Math.min(
            Math.min(Math.abs(c.x() - parent.x()), Math.abs(c.x() - parent.maxX())),
            Math.min(Math.abs(c.y() - parent.y()), Math.abs(c.y() - parent.maxY())));
    assertEquals(0, distance, 0.01, child + " is centred on the border of " + parent);
    assertTrue(parent.grow(0.01).contains(c), "and on the parent's outline, not beyond a corner");
  }

  private static Rect centredIn(Rect parent, Rect child) {
    var c = parent.center();
    return new Rect(
        c.x() - child.width() / 2 + 7, c.y() - child.height() / 2, child.width(), child.height());
  }

  private static Item only(Snapshot snapshot, String kind) {
    var found = snapshot.items().stream().filter(i -> i.stereotype().equals(Uml.id(kind))).toList();
    assertEquals(1, found.size(), kind);
    return found.getFirst();
  }

  private static ProfileScene sceneOf(Snapshot snapshot, Item item) {
    for (var diagram : snapshot.diagrams().values()) {
      var scene = ProfileScene.of(snapshot, diagram.id(), LAYOUTS);
      if (!scene.viewsOf(item.id()).isEmpty()) return scene;
    }
    throw new AssertionError("no view of " + item.id());
  }

  private static Object value(Snapshot snapshot, Item item, String key) {
    var current = snapshot.item(item.id()).orElseThrow();
    return snapshot.environment().value(snapshot, current, key).orElse(null);
  }

  /** The end labels of a line, from its source to its target. */
  private static List<String> endLabels(ProfileScene.EdgeShape edge) {
    var path = edge.path();
    return edge.marks().stream()
        .filter(Mark.Label.class::isInstance)
        .map(Mark.Label.class::cast)
        .sorted(
            Comparator.comparingDouble(
                l ->
                    l.baseline().distance(path.getFirst()) - l.baseline().distance(path.getLast())))
        .map(Mark.Label::text)
        .filter(t -> !t.isBlank())
        .toList();
  }

  /** "filled" or "open" for each closed or open end decoration, from source to target. */
  private static List<String> decorations(ProfileScene.EdgeShape edge) {
    var path = edge.path();
    return edge.marks().stream()
        .filter(Mark.Outline.class::isInstance)
        .map(Mark.Outline.class::cast)
        .sorted(
            Comparator.comparingDouble(
                o -> {
                  var r = ProfileScene.extent(o).center();
                  return r.distance(path.getFirst()) - r.distance(path.getLast());
                }))
        .map(o -> o.fill() == null ? "open" : "filled")
        .toList();
  }
}
