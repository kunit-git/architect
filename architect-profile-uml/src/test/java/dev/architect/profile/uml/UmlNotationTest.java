package dev.architect.profile.uml;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.commands.generic.*;
import dev.architect.diagrams.Pt;
import dev.architect.diagrams.Rect;
import dev.architect.diagrams.profile.Layouts;
import dev.architect.diagrams.profile.Mark;
import dev.architect.diagrams.profile.ProfileScene;
import dev.architect.diagrams.profile.ProfileSvg;
import dev.architect.model.Point;
import dev.architect.model.generic.DiagramTypeId;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.NodeView;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.model.generic.ValuePath;
import dev.architect.profiles.Notation.LineStyle;
import dev.architect.profiles.Validation;
import dev.architect.profiles.model.Snapshot;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/**
 * UML notation of milestone 4d (docs/architecture.md): diagram frames, shapes on their parent's
 * border and the notation of each diagram family, asserted on the scene that the desktop paints and
 * the exports write.
 */
class UmlNotationTest {
  private static final Layouts LAYOUTS =
      dev.architect.diagrams.profile.Layouts.of(
          dev.architect.profile.uml.UmlProfile.install(dev.architect.profiles.Capabilities.none()));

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
    // A sequence or state machine diagram is framed by its behavior's own view.
    assertEquals(
        Map.of(
            "Checkout", "",
            "Domain", "class Domain",
            "Order example", "object Order example",
            "Order lifecycle", "",
            "Place order flow", "act Place order flow",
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
      var labels =
          node.outside().stream()
              .filter(Mark.Label.class::isInstance)
              .map(Mark.Label.class::cast)
              .toList();
      var names = labels.stream().map(Mark.Label::text).toList();
      assertFalse(names.isEmpty(), "the name is drawn outside " + node.accessibility());
      for (var l : labels) assertFalse(parent.grow(-1).contains(l.baseline()), "beyond the border");
      for (var m : node.outside())
        assertFalse(
            parent.grow(-1).contains(ProfileScene.extent(m).center()), "balls and sockets too");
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
  void anAssemblyConnectorIsBrokenByABallInASocketWithTheBallAtTheProvider() {
    var env = UmlEnvironments.uml();
    var editor = new Editor(Snapshot.create(UUID.randomUUID(), "Model", env));
    var root = editor.state().snapshot().modelId();
    var pay = create(editor, "Interface", root, "Pay");
    var buyer = create(editor, "Class", root, "Buyer");
    var till = create(editor, "Class", root, "Till");
    editor.execute(new CreateItem(Uml.id("Usage"), buyer, Map.of("supplier", new Ref(pay))));
    editor.execute(
        new CreateItem(Uml.id("InterfaceRealization"), till, Map.of("contract", new Ref(pay))));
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
            .execute(new AddNode(diagram, shop, dev.architect.model.Bounds.of(0, 0, 600, 300)))
            .created()
            .getFirst();
    var customer = recipe(editor, diagram, "part", Map.of("owner", shop), frame, Point.of(40, 60));
    var clerk = recipe(editor, diagram, "part", Map.of("owner", shop), frame, Point.of(380, 60));
    editor.execute(SetValue.of(customer, "type", new Ref(buyer)));
    editor.execute(SetValue.of(clerk, "type", new Ref(till)));
    var requiring =
        editor
            .execute(
                new RunRecipe(
                    diagram,
                    "connector",
                    Map.of("owner", shop, "source", customer, "target", clerk),
                    Point.of(0, 0)))
            .created();
    var providing =
        editor
            .execute(
                new RunRecipe(
                    diagram,
                    "connector",
                    Map.of("owner", shop, "source", clerk, "target", customer),
                    Point.of(0, 0)))
            .created();
    var snapshot = editor.state().snapshot();
    var scene = ProfileScene.of(snapshot, diagram, LAYOUTS);
    assertEquals(List.of(), scene.problems());
    var customerBox = scene.node(scene.viewsOf(customer).getFirst()).orElseThrow().bounds();
    for (var created : List.of(requiring, providing)) {
      var connector = created(snapshot, created, "Connector");
      assertEquals(new Literal("assembly"), value(snapshot, connector, "kind"));
      var edge = scene.edge(scene.viewsOf(connector.id()).getFirst()).orElseThrow();
      var lines = edge.marks().stream().filter(Mark.Polyline.class::isInstance).toList();
      assertEquals(2, lines.size(), "the line is broken at its middle");
      var ball =
          edge.marks().stream()
              .filter(m -> m instanceof Mark.Outline o && o.fill() != null)
              .map(m -> ProfileScene.extent((Mark.Outline) m))
              .findFirst()
              .orElseThrow();
      var socket =
          edge.marks().stream()
              .filter(m -> m instanceof Mark.Outline o && o.fill() == null)
              .map(m -> ProfileScene.extent((Mark.Outline) m))
              .findFirst()
              .orElseThrow();
      var middle = dev.architect.diagrams.Routing.midpoint(edge.path());
      assertEquals(middle.x(), ball.center().x(), 0.01, "the ball is at the middle");
      assertEquals(12, ball.width(), 0.01);
      // The socket bulges towards Buyer, which requires Pay, whichever end the line starts at.
      assertTrue(
          socket.center().distance(customerBox.center()) < middle.distance(customerBox.center()),
          "the socket is on the requiring part's side: " + socket + " " + middle);
    }
    assertEquals(
        new Int(java.math.BigInteger.TWO),
        value(snapshot, created(snapshot, requiring, "Connector"), "provider"));
    assertEquals(
        new Int(java.math.BigInteger.ONE),
        value(snapshot, created(snapshot, providing, "Connector"), "provider"));
  }

  @Test
  void anInformationFlowIsADashedFlowLineThatFollowsItsRetargetedEnds() {
    var env = UmlEnvironments.uml();
    var editor = new Editor(Snapshot.create(UUID.randomUUID(), "Model", env));
    var root = editor.state().snapshot().modelId();
    var diagram =
        editor
            .execute(
                new CreateDiagram(
                    new DiagramTypeId("org.architect.uml", "ClassDiagram"), root, "Payroll"))
            .created()
            .getFirst();
    var company = recipe(editor, diagram, "class", Map.of("owner", root), null, Point.of(0, 0));
    var employee = recipe(editor, diagram, "class", Map.of("owner", root), null, Point.of(400, 0));
    var bank = recipe(editor, diagram, "class", Map.of("owner", root), null, Point.of(400, 300));
    var wage =
        recipe(editor, diagram, "informationItem", Map.of("owner", root), null, Point.of(0, 300));
    editor.execute(SetValue.of(company, "name", new Text("Company")));
    editor.execute(SetValue.of(employee, "name", new Text("Employee")));
    editor.execute(SetValue.of(wage, "name", new Text("Wage")));
    var created =
        editor
            .execute(
                new RunRecipe(
                    diagram,
                    "informationFlow",
                    Map.of("owner", root, "source", company, "target", employee, "conveyed", wage),
                    Point.of(0, 0)))
            .created();
    var snapshot = editor.state().snapshot();
    var flow = created(snapshot, created, "InformationFlow");
    assertEquals(root, flow.ownerId(), "the flow is a packaged element");
    assertEquals(
        List.of(),
        new Validation(env)
            .check(snapshot).stream()
                .filter(f -> f.diagnostic().severity() == dev.architect.model.Severity.ERROR)
                .toList());
    var scene = ProfileScene.of(snapshot, diagram, LAYOUTS);
    assertEquals(List.of(), scene.problems());
    var item = scene.node(scene.viewsOf(wage).getFirst()).orElseThrow();
    assertEquals(
        List.of("«information»", "Wage"),
        item.marks().stream()
            .filter(Mark.Label.class::isInstance)
            .map(m -> ((Mark.Label) m).text())
            .toList());
    var edge = scene.edge(scene.viewsOf(flow.id()).getFirst()).orElseThrow();
    assertTrue(
        edge.marks().stream()
            .anyMatch(m -> m instanceof Mark.Polyline l && l.line() == LineStyle.DASHED));
    assertTrue(
        edge.marks().stream()
            .anyMatch(m -> m instanceof Mark.Label l && l.text().equals("«flow» Wage")),
        "the keyword and the conveyed classifiers");
    var companyBox = scene.node(scene.viewsOf(company).getFirst()).orElseThrow().bounds();
    assertTrue(companyBox.grow(1).contains(edge.path().getFirst()), "from its source");

    // Each source is one end, identified by the reference it shows: moving it follows the line.
    editor.execute(new Retarget(flow.id(), "source", company, bank));
    var moved = editor.state().snapshot();
    assertEquals(
        List.of(new Ref(bank)),
        ((Many) moved.item(flow.id()).orElseThrow().get("informationSource").orElseThrow())
            .values());
    var after = ProfileScene.of(moved, diagram, LAYOUTS);
    var bankBox = after.node(after.viewsOf(bank).getFirst()).orElseThrow().bounds();
    var line = after.edge(after.viewsOf(flow.id()).getFirst()).orElseThrow();
    assertTrue(bankBox.grow(1).contains(line.path().getFirst()), "the line now starts at Bank");
    assertEquals(List.of(), after.problems());
  }

  @Test
  void aGeneralizationInASetIsLabelledWithTheSetAndItsConstraints() {
    var env = UmlEnvironments.uml();
    var editor = new Editor(Snapshot.create(UUID.randomUUID(), "Model", env));
    var root = editor.state().snapshot().modelId();
    var person = create(editor, "Class", root, "Person");
    var gender = create(editor, "Class", root, "Gender");
    var generalizations = new ArrayList<UUID>();
    for (var name : List.of("Woman", "Man")) {
      var specific = create(editor, "Class", root, name);
      generalizations.add(
          editor
              .execute(
                  new CreateItem(
                      Uml.id("Generalization"), specific, Map.of("general", new Ref(person))))
              .created()
              .getFirst());
    }
    var set = create(editor, "GeneralizationSet", root, "sex");
    editor.execute(
        SetValue.of(
            set,
            "generalization",
            new Many(generalizations.stream().map(g -> (Value) new Ref(g)).toList())));
    var snapshot = editor.state().snapshot();
    var first = snapshot.item(generalizations.getFirst()).orElseThrow();
    assertEquals(new Text("sex {incomplete, overlapping}"), value(snapshot, first, "label"));
    editor.execute(SetValue.of(set, "isCovering", new Bool(true)));
    editor.execute(SetValue.of(set, "isDisjoint", new Bool(true)));
    editor.execute(SetValue.of(set, "powertype", new Ref(gender)));
    snapshot = editor.state().snapshot();
    assertEquals(
        new Text("sex : Gender {complete, disjoint}"),
        value(snapshot, snapshot.item(generalizations.getLast()).orElseThrow(), "label"));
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
    // The property form shows the applied stereotypes, a derived value.
    var applied = editor.state().snapshot();
    var keywords =
        new dev.architect.profiles.Forms(applied.environment(), applied)
            .form(applied.item(order).orElseThrow()).stream()
                .filter(f -> f.path().toString().equals("keywords"))
                .map(dev.architect.profiles.Forms.Scalar.class::cast)
                .findFirst()
                .orElseThrow();
    assertEquals(new Text("«Entity»"), keywords.value());
    assertFalse(keywords.editable());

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

  @Test
  void anNaryAssociationIsAHollowDiamondWithItsEndsAtTheSpokes() {
    var editor = new Editor(Snapshot.create(UUID.randomUUID(), "Model", UmlEnvironments.uml()));
    var root = editor.state().snapshot().modelId();
    var diagram = diagram(editor, "ClassDiagram", root);
    var a = shown(editor, diagram, create(editor, "Class", root, "Player"), 0, 0);
    var b = shown(editor, diagram, create(editor, "Class", root, "Team"), 400, 0);
    var c = shown(editor, diagram, create(editor, "Class", root, "Year"), 200, 300);
    var d = shown(editor, diagram, create(editor, "Class", root, "Coach"), 400, 300);
    var result =
        editor.execute(
            new RunRecipe(
                diagram,
                "naryAssociation",
                Map.of("first", List.of(a), "others", List.of(b, c, d)),
                Point.of(0, 0),
                null,
                Map.of()));
    var snapshot = result.state().snapshot();
    var association = created(snapshot, result.created(), "Association");
    var scene = ProfileScene.of(snapshot, diagram, LAYOUTS);
    var edge = scene.edge(scene.viewsOf(association.id()).getFirst()).orElseThrow();
    assertNotNull(edge.hub(), "four ends meet at a hub");
    assertEquals(28, edge.hubBounds().width(), 0.001);
    assertEquals(4, edge.spokes().size());
    // One end per element of the repeating input, in order, after the owner's.
    assertEquals(
        List.of(a, b, c, d),
        ((Many) association.get("ends").orElseThrow())
            .values().stream()
                .map(e -> ((Struct) e).fields().get("type"))
                .map(t -> t == null ? a : ((Ref) t).target())
                .toList());
    var diamond =
        edge.marks().stream()
            .filter(m -> m instanceof Mark.Outline o && "#ffffff".equals(o.fill()))
            .map(m -> ProfileScene.extent(m))
            .toList();
    assertEquals(1, diamond.size(), "the diamond is hollow");
    assertTrue(edge.hubBounds().grow(0.01).contains(diamond.getFirst()));
    // Each spoke shows its end's multiplicity at the class it reaches.
    var labels =
        edge.marks().stream()
            .filter(Mark.Label.class::isInstance)
            .map(Mark.Label.class::cast)
            .toList();
    assertEquals(List.of("1", "1", "1", "1"), labels.stream().map(Mark.Label::text).toList());
    for (int i = 0; i < 4; i++) {
      var far = edge.spokes().get(i).getFirst();
      assertTrue(labels.get(i).baseline().distance(far) < 30, "beside the spoke's far end");
    }
    assertTrue(ProfileSvg.write(scene).contains("fill=\"#ffffff\""));

    for (var others : List.of(List.of(b), List.of(b, c, b))) {
      var refused =
          assertThrows(
              dev.architect.commands.CommandException.class,
              () ->
                  editor.execute(
                      new RunRecipe(
                          diagram,
                          "naryAssociation",
                          Map.of("first", List.of(a), "others", others),
                          Point.of(0, 0),
                          null,
                          Map.of())));
      assertTrue(refused.getMessage().contains("RECIPE_INPUT"), refused.getMessage());
    }
  }

  @Test
  void anAssociationClassIsABoxJoinedByADashedLineToItsAssociation() {
    var editor = new Editor(Snapshot.create(UUID.randomUUID(), "Model", UmlEnvironments.uml()));
    var root = editor.state().snapshot().modelId();
    var diagram = diagram(editor, "ClassDiagram", root);
    var a = shown(editor, diagram, create(editor, "Class", root, "Student"), 0, 0);
    var b = shown(editor, diagram, create(editor, "Class", root, "Course"), 500, 0);
    var result =
        editor.execute(
            new RunRecipe(
                diagram, "associationClass", Map.of("source", a, "target", b), Point.of(200, 200)));
    var snapshot = result.state().snapshot();
    var enrolment = created(snapshot, result.created(), "AssociationClass");
    var scene = ProfileScene.of(snapshot, diagram, LAYOUTS);
    var views = scene.viewsOf(enrolment.id());
    assertEquals(2, views.size(), "a box and a line");
    var box = scene.node(views.get(0)).orElseThrow();
    var line = scene.edge(views.get(1)).orElseThrow();
    assertEquals("org.architect.uml:AssociationClass.box", box.presentation());
    assertEquals("Association class AssociationClass", box.accessibility());
    var dashed =
        box.outside().stream()
            .filter(m -> m instanceof Mark.Polyline p && p.line() == LineStyle.DASHED)
            .map(Mark.Polyline.class::cast)
            .toList();
    assertEquals(1, dashed.size());
    var points = dashed.getFirst().points();
    assertEquals(0, points.getLast().distance(line.anchor()), 0.01, "to the line's middle");
    assertEquals(0, distanceToOutline(box.bounds(), points.getFirst()), 0.01, "from the box");

    // Moving the box keeps the line attached to the association.
    var view = snapshot.nodes().get(box.id());
    var moved =
        snapshot
            .edit()
            .put(view.withBounds(dev.architect.model.Bounds.of(250, 300, 160, 100)))
            .build();
    var again = ProfileScene.of(moved, diagram, LAYOUTS);
    var link =
        again.node(box.id()).orElseThrow().outside().stream()
            .filter(Mark.Polyline.class::isInstance)
            .map(Mark.Polyline.class::cast)
            .findFirst()
            .orElseThrow();
    assertEquals(0, link.points().getLast().distance(line.anchor()), 0.01);
  }

  @Test
  void aProvidedInterfaceIsABallAndARequiredOneASocketOnAStemBeyondTheirClassifier() {
    var editor = new Editor(Snapshot.create(UUID.randomUUID(), "Model", UmlEnvironments.uml()));
    var root = editor.state().snapshot().modelId();
    var diagram = diagram(editor, "ComponentDiagram", root);
    var store = shown(editor, diagram, create(editor, "Component", root, "Store"), 0, 0);
    var shop = shown(editor, diagram, create(editor, "Component", root, "Shop"), 500, 0);
    var storeView = snapshotView(editor, diagram, store);
    var shopView = snapshotView(editor, diagram, shop);
    // Clicked near the right side of Store and the left side of Shop, inside each.
    var provided =
        editor.execute(
            new RunRecipe(
                diagram,
                "providedInterface",
                Map.of("source", store, "owner", root),
                Point.of(190, 50),
                storeView));
    var payments = created(provided.state().snapshot(), provided.created(), "Interface");
    var realization =
        created(provided.state().snapshot(), provided.created(), "InterfaceRealization");
    var result =
        editor.execute(
            new RunRecipe(
                diagram,
                "requiredInterface",
                Map.of("source", shop, "owner", root),
                Point.of(5, 50),
                shopView));
    var snapshot = result.state().snapshot();
    var usage = created(snapshot, result.created(), "Usage");
    assertEquals(root, payments.ownerId(), "the new interface is packaged beside them");
    assertEquals(store, realization.ownerId());
    assertEquals(shop, usage.ownerId());
    assertTrue(
        snapshot.edges().values().stream().noneMatch(e -> e.diagramId().equals(diagram)),
        "no lines: the interfaces are drawn on their classifiers");
    var scene = ProfileScene.of(snapshot, diagram, LAYOUTS);
    var storeBox = scene.node(storeView).orElseThrow().bounds();
    var shopBox = scene.node(shopView).orElseThrow().bounds();

    var ballView = scene.viewsOf(realization.id()).getFirst();
    assertTrue(scene.attached(ballView), "on Store's border");
    var ball = scene.node(ballView).orElseThrow();
    assertEquals("org.architect.uml:InterfaceRealization.ball", ball.presentation());
    assertEquals(dev.architect.profiles.Notation.Shape.BALL, ball.shape());
    assertEquals(
        storeBox.maxX() + 18, ball.bounds().x(), 0.001, "beyond the right side on its stem");
    var stem =
        ball.marks().stream()
            .filter(Mark.Polyline.class::isInstance)
            .map(Mark.Polyline.class::cast)
            .findFirst()
            .orElseThrow();
    assertEquals(storeBox.maxX(), stem.points().getFirst().x(), 0.001, "from the border");
    assertEquals(ball.bounds().x(), stem.points().getLast().x(), 0.001, "to the ball");
    var circle =
        ball.marks().stream()
            .filter(Mark.Outline.class::isInstance)
            .map(Mark.Outline.class::cast)
            .findFirst()
            .orElseThrow();
    assertNotNull(circle.fill(), "a ball is a closed circle");
    var name =
        ball.outside().stream()
            .filter(Mark.Label.class::isInstance)
            .map(Mark.Label.class::cast)
            .findFirst()
            .orElseThrow();
    assertEquals("Interface", name.text());
    assertTrue(name.baseline().x() > ball.bounds().maxX(), "named beyond the ball");

    var socketView = scene.viewsOf(usage.id()).getFirst();
    assertTrue(scene.attached(socketView), "on Shop's border");
    var socket = scene.node(socketView).orElseThrow();
    assertEquals("org.architect.uml:Usage.socket", socket.presentation());
    assertEquals(shopBox.x() - 18, socket.bounds().maxX(), 0.001, "beyond the left side");
    var arc =
        socket.marks().stream()
            .filter(Mark.Outline.class::isInstance)
            .map(Mark.Outline.class::cast)
            .findFirst()
            .orElseThrow();
    assertNull(arc.fill(), "a socket is an open half circle");
    var extent = ProfileScene.extent(arc);
    assertEquals(socket.bounds().maxX(), extent.maxX(), 0.01, "its apex faces Shop");
    assertEquals(socket.bounds().center().x(), extent.x(), 0.01, "open away from Shop");
    assertTrue(
        java.util.regex.Pattern.compile("d=\"M[^\"]*C-?[0-9]")
            .matcher(ProfileSvg.write(scene))
            .find(),
        "drawn as curves in the export");
  }

  @Test
  void aUseJoinsASocketOnlyToABallOfTheSameInterface() {
    var editor = new Editor(Snapshot.create(UUID.randomUUID(), "Model", UmlEnvironments.uml()));
    var root = editor.state().snapshot().modelId();
    var diagram = diagram(editor, "ComponentDiagram", root);
    var store = shown(editor, diagram, create(editor, "Component", root, "Store"), 0, 0);
    var shop = shown(editor, diagram, create(editor, "Component", root, "Shop"), 500, 0);
    var provided =
        editor.execute(
            new RunRecipe(
                diagram,
                "providedInterface",
                Map.of("source", store, "owner", root),
                Point.of(190, 50),
                snapshotView(editor, diagram, store)));
    var payments = created(provided.state().snapshot(), provided.created(), "Interface");
    var ball = created(provided.state().snapshot(), provided.created(), "InterfaceRealization");
    var required =
        editor.execute(
            new RunRecipe(
                diagram,
                "requiredInterface",
                Map.of("source", shop, "owner", root),
                Point.of(5, 50),
                snapshotView(editor, diagram, shop)));
    var socket = created(required.state().snapshot(), required.created(), "Usage");
    var use = Map.of("source", socket.id(), "target", ball.id());

    var refused =
        assertThrows(
            dev.architect.commands.CommandException.class,
            () -> editor.execute(new RunRecipe(diagram, "usage", use, Point.of(0, 0))),
            "the socket requires another interface");
    assertTrue(refused.getMessage().contains("USE_INTERFACE_MISMATCH"), refused.getMessage());

    editor.execute(SetValue.of(socket.id(), "supplier", new Ref(payments.id())));
    var joined = editor.execute(new RunRecipe(diagram, "usage", use, Point.of(0, 0)));
    var snapshot = joined.state().snapshot();
    var line = created(snapshot, joined.created(), "Usage");
    assertEquals(socket.id(), line.ownerId(), "the socket's usage is the client");
    var scene = ProfileScene.of(snapshot, diagram, LAYOUTS);
    var edge = scene.edge(scene.viewsOf(line.id()).getFirst()).orElseThrow();
    assertEquals("org.architect.uml:Usage.line", edge.presentation());
    var socketShape = scene.node(scene.viewsOf(socket.id()).getFirst()).orElseThrow();
    var ballShape = scene.node(scene.viewsOf(ball.id()).getFirst()).orElseThrow();
    assertTrue(socketShape.bounds().grow(1).contains(edge.path().getFirst()), "from the socket");
    assertTrue(ballShape.bounds().grow(1).contains(edge.path().getLast()), "to the ball");
    assertEquals(
        List.of(),
        new Validation(snapshot.environment())
            .check(snapshot).stream()
                .filter(f -> f.diagnostic().severity() == dev.architect.model.Severity.ERROR)
                .toList());

    var other = create(editor, "Interface", root, "Refunds");
    assertThrows(
        dev.architect.commands.CommandException.class,
        () -> editor.execute(SetValue.of(ball.id(), "contract", new Ref(other))),
        "the joined ball keeps the socket's interface");
  }

  @Test
  void theOneUsageToolJoinsClassifiersAsWellAsSocketsToBallsButNeverMixesThem() {
    var editor = new Editor(Snapshot.create(UUID.randomUUID(), "Model", UmlEnvironments.uml()));
    var root = editor.state().snapshot().modelId();
    var diagram = diagram(editor, "ComponentDiagram", root);
    var store = shown(editor, diagram, create(editor, "Component", root, "Store"), 0, 0);
    var shop = shown(editor, diagram, create(editor, "Component", root, "Shop"), 500, 0);
    var direct =
        editor.execute(
            new RunRecipe(
                diagram, "usage", Map.of("source", shop, "target", store), Point.of(0, 0)));
    var line = created(direct.state().snapshot(), direct.created(), "Usage");
    assertEquals(shop, line.ownerId(), "the user is the client");
    assertEquals(new Ref(store), line.values().get("supplier"), "the used component the supplier");

    var provided =
        editor.execute(
            new RunRecipe(
                diagram,
                "providedInterface",
                Map.of("source", store, "owner", root),
                Point.of(190, 50),
                snapshotView(editor, diagram, store)));
    var ball = created(provided.state().snapshot(), provided.created(), "InterfaceRealization");
    var required =
        editor.execute(
            new RunRecipe(
                diagram,
                "requiredInterface",
                Map.of("source", shop, "owner", root),
                Point.of(5, 50),
                snapshotView(editor, diagram, shop)));
    var socket = created(required.state().snapshot(), required.created(), "Usage");
    for (var pair :
        List.of(
            Map.of("source", shop, "target", ball.id()),
            Map.of("source", socket.id(), "target", store))) {
      var refused =
          assertThrows(
              dev.architect.commands.CommandException.class,
              () -> editor.execute(new RunRecipe(diagram, "usage", pair, Point.of(0, 0))),
              "a ball is used only from a socket, and a socket uses only a ball");
      assertTrue(refused.getMessage().contains("USE_INTERFACE_MISMATCH"), refused.getMessage());
    }
  }

  @Test
  void aPortShowsWhatItProvidesAsBallsAndWhatItRequiresAsSocketsOutsideItsComponent() {
    var editor = new Editor(Snapshot.create(UUID.randomUUID(), "Model", UmlEnvironments.uml()));
    var root = editor.state().snapshot().modelId();
    var diagram = diagram(editor, "ComponentDiagram", root);
    var payments = create(editor, "Interface", root, "Payments");
    var stock = create(editor, "Interface", root, "Stock");
    var client = create(editor, "Class", root, "Client");
    editor.execute(new CreateItem(Uml.id("Usage"), client, Map.of("supplier", new Ref(stock))));
    var shop = shown(editor, diagram, create(editor, "Component", root, "Shop"), 0, 0);
    var view = snapshotView(editor, diagram, shop);
    var ports = new ArrayList<UUID>();
    for (var type : List.of(payments, client)) {
      var port =
          editor
              .execute(
                  new CreateItem(
                      Uml.id("Port"), shop, Map.of("name", new Text("p"), "type", new Ref(type))))
              .created()
              .getFirst();
      ports.add(
          editor
              .execute(
                  new AddNode(
                      null,
                      diagram,
                      port,
                      null,
                      view,
                      dev.architect.model.Bounds.of(type == payments ? 193 : -7, 50, 14, 14)))
              .created()
              .getFirst());
    }
    var scene = ProfileScene.of(editor.state().snapshot(), diagram, LAYOUTS);
    var component = scene.node(view).orElseThrow().bounds();
    var right = scene.node(ports.get(0)).orElseThrow();
    var left = scene.node(ports.get(1)).orElseThrow();
    var ball = stub(right, "Payments");
    assertNotNull(ball.fill(), "a ball is a closed circle");
    assertTrue(
        ProfileScene.extent(ball).x() > component.maxX(), "beyond the component's right side");
    var socket = stub(left, "Stock");
    assertNull(socket.fill(), "a socket is an open half circle");
    assertTrue(ProfileScene.extent(socket).maxX() < component.x(), "beyond its left side");
    // The port's name turns below it so the stub does not cross it.
    var name =
        right.outside().stream()
            .filter(m -> m instanceof Mark.Label l && l.text().startsWith("p"))
            .map(Mark.Label.class::cast)
            .findFirst()
            .orElseThrow();
    assertTrue(name.baseline().y() > right.bounds().maxY(), "below the port");
    assertEquals(Mark.Anchor.MIDDLE, name.anchor());
  }

  /** The ball or socket of {@code node}'s stub labelled {@code name}: the outline nearest it. */
  private static Mark.Outline stub(ProfileScene.NodeShape node, String name) {
    var label =
        node.outside().stream()
            .filter(m -> m instanceof Mark.Label l && l.text().equals(name))
            .map(Mark.Label.class::cast)
            .findFirst()
            .orElseThrow(() -> new AssertionError("no stub " + name));
    return node.outside().stream()
        .filter(Mark.Outline.class::isInstance)
        .map(Mark.Outline.class::cast)
        .min(
            Comparator.comparingDouble(
                o -> ProfileScene.extent(o).center().distance(label.baseline())))
        .orElseThrow();
  }

  private static UUID snapshotView(Editor editor, UUID diagram, UUID item) {
    return editor.state().snapshot().nodes().values().stream()
        .filter(v -> v.diagramId().equals(diagram) && v.itemId().equals(item))
        .findFirst()
        .orElseThrow()
        .id();
  }

  @Test
  void aTemplateShowsItsParametersInACornerBoxAndABoundElementBindsToIt() {
    var editor = new Editor(Snapshot.create(UUID.randomUUID(), "Model", UmlEnvironments.uml()));
    var root = editor.state().snapshot().modelId();
    var diagram = diagram(editor, "ClassDiagram", root);
    var placed =
        editor.execute(
            new RunRecipe(diagram, "templateClass", Map.of("owner", root), Point.of(0, 0)));
    var snapshot = placed.state().snapshot();
    var list =
        snapshot.items().stream()
            .filter(i -> placed.created().contains(i.id()))
            .filter(i -> i.stereotype().equals(Uml.id("Class")) && i.ownerId().equals(root))
            .findFirst()
            .orElseThrow();
    var parameter = created(snapshot, placed.created(), "ClassifierTemplateParameter");
    var signature = created(snapshot, placed.created(), "RedefinableTemplateSignature");
    var scene = ProfileScene.of(snapshot, diagram, LAYOUTS);
    var box = scene.node(scene.viewsOf(list.id()).getFirst()).orElseThrow();
    var corner =
        box.outside().stream()
            .filter(m -> m instanceof Mark.Outline o && o.line() == LineStyle.DASHED)
            .map(ProfileScene::extent)
            .findFirst()
            .orElseThrow();
    assertTrue(corner.maxX() > box.bounds().maxX(), "beyond the right edge");
    assertTrue(corner.y() < box.bounds().y(), "and above the top");
    assertTrue(box.bounds().contains(new Pt(corner.x() + 1, corner.maxY() - 1)), "over the corner");
    var cornerText =
        box.outside().stream()
            .filter(Mark.Label.class::isInstance)
            .map(m -> ((Mark.Label) m).text())
            .toList();
    assertEquals(List.of("T"), cornerText);

    var integer = create(editor, "PrimitiveType", root, "Integer");
    var bound = create(editor, "Class", root, "IntList");
    var binding =
        editor
            .execute(
                new CreateItem(
                    Uml.id("TemplateBinding"), bound, Map.of("signature", new Ref(signature.id()))))
            .created()
            .getFirst();
    editor.execute(
        new CreateItem(
            Uml.id("TemplateParameterSubstitution"),
            binding,
            Map.of("formal", new Ref(parameter.id()), "actual", new Ref(integer))));
    var boundView = shown(editor, diagram, bound, 0, 300);
    var withBinding = editor.state().snapshot();
    var bindScene = ProfileScene.of(withBinding, diagram, LAYOUTS);
    var boundBox = bindScene.node(bindScene.viewsOf(bound).getFirst()).orElseThrow();
    var bind =
        boundBox.outside().stream()
            .filter(m -> m instanceof Mark.Polyline p && p.line() == LineStyle.DASHED)
            .map(Mark.Polyline.class::cast)
            .findFirst()
            .orElseThrow();
    var template = bindScene.node(box.id()).orElseThrow().bounds();
    assertEquals(0, distanceToOutline(template, bind.points().getLast()), 0.01, "to the template");
    assertTrue(
        boundBox.outside().stream()
            .anyMatch(m -> m instanceof Mark.Label l && l.text().equals("«bind» <T -> Integer>")));
    assertTrue(
        boundBox.outside().stream().anyMatch(Mark.Outline.class::isInstance), "an arrowhead");
    assertTrue(
        ProfileSvg.write(bindScene).contains("«bind» &lt;T -&gt; Integer&gt;"),
        "the export draws the binding");
    assertNotNull(boundView);
  }

  @Test
  void aCommentShowsItsBodyAndDocumentationWrappedAndClippedToItsNote() {
    var editor = new Editor(Snapshot.create(UUID.randomUUID(), "Model", UmlEnvironments.uml()));
    var root = editor.state().snapshot().modelId();
    var diagram = diagram(editor, "ClassDiagram", root);
    var placed =
        editor.execute(new RunRecipe(diagram, "comment", Map.of("owner", root), Point.of(0, 0)));
    var comment = created(placed.state().snapshot(), placed.created(), "Comment").id();
    var note =
        (Function<Snapshot, ProfileScene.NodeShape>)
            s -> {
              var scene = ProfileScene.of(s, diagram, LAYOUTS);
              return scene.node(scene.viewsOf(comment).getFirst()).orElseThrow();
            };
    assertEquals(List.of("Comment"), labels(note.apply(editor.state().snapshot()).marks()));
    assertEquals(0, note.apply(editor.state().snapshot()).overflow(), "a short comment fits");

    editor.execute(
        new SetValue(
            comment, ValuePath.of("body"), new Text("Orders are kept for seven years\nby law")));
    editor.execute(
        new SetValue(comment, ValuePath.of("documentation"), new Text("See the retention policy")));
    var shape = note.apply(editor.state().snapshot());
    // The 160-unit note holds 21 characters a line.
    assertEquals(
        List.of("Orders are kept for", "seven years", "by law", "See the retention", "policy"),
        labels(shape.marks()));
    var documentation =
        shape.marks().stream()
            .filter(m -> m instanceof Mark.Label l && l.text().equals("policy"))
            .map(Mark.Label.class::cast)
            .findFirst()
            .orElseThrow();
    assertEquals(dev.architect.profiles.Notation.TextStyle.ITALIC, documentation.style());
    assertEquals(shape.bounds().x() + ProfileScene.PADDING, documentation.baseline().x());
    // Five lines and a gap overflow the 60-unit note by what is clipped from it.
    assertEquals(6 + 5 * ProfileScene.LINE + 4 + 6 - 60, shape.overflow(), 0.001);
  }

  @Test
  void swimlanesAbutShareTheirHeightAndCarryWhatIsInThem() {
    var editor = new Editor(Snapshot.create(UUID.randomUUID(), "Model", UmlEnvironments.uml()));
    var root = editor.state().snapshot().modelId();
    var activity = create(editor, "Activity", root, "Ship");
    var diagram = diagram(editor, "ActivityDiagram", activity);
    var lanes = new ArrayList<UUID>();
    for (var at : List.of(Point.of(0, 0), Point.of(260, 30), Point.of(700, 10))) {
      var result =
          editor.execute(new RunRecipe(diagram, "partition", Map.of("owner", activity), at));
      lanes.add(
          result.created().stream()
              .filter(id -> result.state().snapshot().nodes().containsKey(id))
              .findFirst()
              .orElseThrow());
    }
    var snapshot = editor.state().snapshot();
    var tall = snapshot.nodes().get(lanes.get(2));
    editor.execute(
        new SetBounds(lanes.get(2), null, dev.architect.model.Bounds.of(700, 10, 220, 400)));
    var action =
        editor.execute(
            new RunRecipe(
                diagram, "action", Map.of("owner", activity), Point.of(40, 80), lanes.get(1)));
    snapshot = action.state().snapshot();
    var actionView =
        action.created().stream()
            .filter(id -> action.state().snapshot().nodes().containsKey(id))
            .findFirst()
            .orElseThrow();
    var scene = ProfileScene.of(snapshot, diagram, LAYOUTS);
    var drawn = lanes.stream().map(id -> scene.node(id).orElseThrow().bounds()).toList();
    assertEquals(new Rect(0, 0, 220, 400), drawn.get(0), "the first lane stays, as tall as any");
    assertEquals(new Rect(220, 0, 220, 400), drawn.get(1), "the next abuts it, aligned");
    assertEquals(new Rect(440, 0, 220, 400), drawn.get(2));
    assertEquals(
        new Rect(220 + 40, 80, 140, 50),
        scene.node(actionView).orElseThrow().bounds(),
        "what a lane holds moves with it");
    assertNotNull(tall);
    // The header lines of lanes side by side align.
    var headers =
        drawn.stream()
            .map(
                r ->
                    scene.nodes().stream()
                        .filter(n -> n.bounds().equals(r))
                        .findFirst()
                        .orElseThrow()
                        .marks()
                        .stream()
                        .filter(
                            m -> m instanceof Mark.Polyline p && p.points().getFirst().x() == r.x())
                        .map(m -> ((Mark.Polyline) m).points().getFirst().y())
                        .reduce((a, b) -> b)
                        .orElseThrow())
            .distinct()
            .toList();
    assertEquals(1, headers.size(), "one header line across the lanes");
    assertTrue(headers.getFirst() > 0 && headers.getFirst() < 50);

    // Dragging the last lane before the first reorders the group.
    editor.execute(
        new SetBounds(lanes.get(2), null, dev.architect.model.Bounds.of(-300, 0, 220, 400)));
    var reordered = ProfileScene.of(editor.state().snapshot(), diagram, LAYOUTS);
    assertEquals(new Rect(-300, 0, 220, 400), reordered.node(lanes.get(2)).orElseThrow().bounds());
    assertEquals(-80, reordered.node(lanes.get(0)).orElseThrow().bounds().x(), 0.001);
    assertEquals(140, reordered.node(lanes.get(1)).orElseThrow().bounds().x(), 0.001);
    assertEquals(
        140 + 40, reordered.node(actionView).orElseThrow().bounds().x(), 0.001, "and its content");
  }

  @Test
  void theShopsLanesAbut() {
    var shop = UmlSamples.shop();
    for (var diagram : shop.diagrams().values()) {
      var scene = ProfileScene.of(shop, diagram.id(), LAYOUTS);
      var lanes =
          scene.nodes().stream()
              .filter(n -> n.presentation().endsWith(".lane"))
              .map(ProfileScene.NodeShape::bounds)
              .sorted(Comparator.comparingDouble(Rect::x))
              .toList();
      if (lanes.size() < 2) continue;
      for (int i = 1; i < lanes.size(); i++) {
        assertEquals(lanes.get(i - 1).maxX(), lanes.get(i).x(), 0.001, diagram.name());
        assertEquals(lanes.getFirst().y(), lanes.get(i).y(), 0.001);
        assertEquals(lanes.getFirst().height(), lanes.get(i).height(), 0.001);
      }
      return;
    }
    fail("the shop has an activity diagram with lanes");
  }

  @Test
  void actionsAreDrawnByKind() {
    var editor = new Editor(Snapshot.create(UUID.randomUUID(), "Model", UmlEnvironments.uml()));
    var root = editor.state().snapshot().modelId();
    var activity = create(editor, "Activity", root, "Ship");
    var diagram = diagram(editor, "ActivityDiagram", activity);
    var accept =
        recipe(
            editor, diagram, "acceptEventAction", Map.of("owner", activity), null, Point.of(0, 0));
    var timed =
        recipe(
            editor,
            diagram,
            "acceptEventAction",
            Map.of("owner", activity),
            null,
            Point.of(200, 0));
    var send =
        recipe(
            editor, diagram, "sendSignalAction", Map.of("owner", activity), null, Point.of(400, 0));
    var region =
        recipe(
            editor, diagram, "expansionRegion", Map.of("owner", activity), null, Point.of(0, 200));
    var regionView = snapshotView(editor, diagram, region);
    var node =
        recipe(
            editor,
            diagram,
            "expansionNode",
            Map.of("owner", activity),
            regionView,
            Point.of(-24, 40));
    var tick =
        editor
            .execute(new CreateItem(Uml.id("TimeEvent"), root, Map.of("name", new Text("daily"))))
            .created()
            .getFirst();
    editor.execute(new CreateItem(Uml.id("Trigger"), timed, Map.of("event", new Ref(tick))));
    editor.execute(SetValue.of(node, "name", new Text("orders")));
    var scene = ProfileScene.of(editor.state().snapshot(), diagram, LAYOUTS);
    var shapes = new HashMap<UUID, dev.architect.profiles.Notation.Shape>();
    for (var item : List.of(accept, timed, send, node))
      shapes.put(item, scene.node(snapshotView(editor, diagram, item)).orElseThrow().shape());
    assertEquals(dev.architect.profiles.Notation.Shape.NOTCHED, shapes.get(accept));
    assertEquals(
        dev.architect.profiles.Notation.Shape.HOURGLASS,
        shapes.get(timed),
        "an action waiting only for time events is an hourglass");
    assertEquals(dev.architect.profiles.Notation.Shape.PENTAGON, shapes.get(send));
    assertEquals(dev.architect.profiles.Notation.Shape.SEGMENTED, shapes.get(node));
    var hourglass = scene.node(snapshotView(editor, diagram, timed)).orElseThrow();
    var figure = ProfileScene.extent(hourglass.marks().getFirst());
    var name =
        hourglass.marks().stream()
            .filter(m -> m instanceof Mark.Label l && !l.text().isBlank())
            .map(m -> (Mark.Label) m)
            .findFirst()
            .orElseThrow();
    assertTrue(name.baseline().y() > figure.maxY(), "the name is below the hourglass");
    var expansion = scene.node(snapshotView(editor, diagram, node)).orElseThrow();
    var dividers =
        expansion.marks().stream()
            .filter(Mark.Outline.class::isInstance)
            .map(m -> ((Mark.Outline) m).path())
            .skip(1)
            .flatMap(List::stream)
            .filter(dev.architect.profiles.VectorSymbol.Segment.MoveTo.class::isInstance)
            .count();
    assertEquals(2, dividers, "a box divided in three");
    assertFalse(expansion.outside().isEmpty(), "its label is outside");
    assertTrue(scene.attached(expansion.id()), "on the region's border");
  }

  @Test
  void regionsFillTheirStatesBodyAndCarryWhatIsInThem() {
    var editor = new Editor(Snapshot.create(UUID.randomUUID(), "Model", UmlEnvironments.uml()));
    var root = editor.state().snapshot().modelId();
    var machine = create(editor, "StateMachine", root, "Order");
    var diagram = diagram(editor, "StateMachineDiagram", machine);
    var frame =
        editor
            .execute(new AddNode(diagram, machine, dev.architect.model.Bounds.of(0, 0, 800, 500)))
            .created()
            .getFirst();
    var top = recipe(editor, diagram, "region", Map.of("owner", machine), frame, Point.of(10, 40));
    var topView = snapshotView(editor, diagram, top);
    var active = recipe(editor, diagram, "state", Map.of("owner", top), topView, Point.of(80, 20));
    var activeView = snapshotView(editor, diagram, active);
    editor.execute(SetValue.of(active, "name", new Text("Active")));
    editor.execute(
        new SetBounds(activeView, topView, dev.architect.model.Bounds.of(80, 20, 380, 260)));
    var upper =
        recipe(editor, diagram, "region", Map.of("owner", active), activeView, Point.of(0, 30));
    var lower =
        recipe(editor, diagram, "region", Map.of("owner", active), activeView, Point.of(0, 160));
    var upperView = snapshotView(editor, diagram, upper);
    var lowerView = snapshotView(editor, diagram, lower);
    editor.execute(
        new SetBounds(upperView, activeView, dev.architect.model.Bounds.of(0, 30, 380, 100)));
    editor.execute(
        new SetBounds(lowerView, activeView, dev.architect.model.Bounds.of(0, 160, 380, 300)));
    var inner =
        recipe(editor, diagram, "state", Map.of("owner", lower), lowerView, Point.of(30, 20));
    var innerView = snapshotView(editor, diagram, inner);
    var scene = ProfileScene.of(editor.state().snapshot(), diagram, LAYOUTS);
    var state = scene.node(activeView).orElseThrow().bounds();
    var a = scene.node(upperView).orElseThrow().bounds();
    var b = scene.node(lowerView).orElseThrow().bounds();
    assertEquals(state.x(), a.x(), 0.001);
    assertEquals(state.width(), a.width(), 0.001, "a region spans its state");
    assertTrue(a.y() > state.y() + 10 && a.y() < state.y() + 40, "below the state's name");
    assertEquals(a.maxY(), b.y(), 0.001, "the next region abuts it");
    assertEquals(state.maxY(), b.maxY(), 0.001, "and the last ends with the state");
    assertEquals(3, b.height() / a.height(), 0.001, "in proportion to their stored heights");
    var stored = editor.state().snapshot().nodes().get(innerView).bounds();
    assertEquals(
        new Rect(
            b.x() + 30, b.y() + 20, stored.width().doubleValue(), stored.height().doubleValue()),
        scene.node(innerView).orElseThrow().bounds(),
        "what a region holds moves with it");
    assertEquals(
        LineStyle.DASHED,
        ((Mark.Outline) scene.node(upperView).orElseThrow().marks().getFirst()).line(),
        "orthogonal regions are divided by dashed lines");
    var machineRegion = (Mark.Outline) scene.node(topView).orElseThrow().marks().getFirst();
    assertNull(machineRegion.stroke(), "a lone region draws no outline");
    assertEquals(
        scene.node(frame).orElseThrow().bounds().maxY(),
        scene.node(topView).orElseThrow().bounds().maxY(),
        0.001,
        "and fills its state machine");

    // Dragging the lower region above the upper one swaps them.
    editor.execute(
        new SetBounds(lowerView, activeView, dev.architect.model.Bounds.of(0, -200, 380, 300)));
    var swapped = ProfileScene.of(editor.state().snapshot(), diagram, LAYOUTS);
    assertEquals(
        swapped.node(lowerView).orElseThrow().bounds().maxY(),
        swapped.node(upperView).orElseThrow().bounds().y(),
        0.001);
  }

  @Test
  void pseudostatesAndSubmachineStatesAreDrawnByKind() {
    var editor = new Editor(Snapshot.create(UUID.randomUUID(), "Model", UmlEnvironments.uml()));
    var root = editor.state().snapshot().modelId();
    var pay = create(editor, "StateMachine", root, "Pay");
    var start = pseudostate(editor, pay, "start", "entryPoint");
    var failed = pseudostate(editor, pay, "failed", "exitPoint");
    var machine = create(editor, "StateMachine", root, "Order");
    var diagram = diagram(editor, "StateMachineDiagram", machine);
    var frame =
        editor
            .execute(new AddNode(diagram, machine, dev.architect.model.Bounds.of(0, 0, 800, 500)))
            .created()
            .getFirst();
    var region =
        recipe(editor, diagram, "region", Map.of("owner", machine), frame, Point.of(10, 40));
    var regionView = snapshotView(editor, diagram, region);
    var fork =
        recipe(
            editor,
            diagram,
            "pseudostateFork",
            Map.of("owner", region),
            regionView,
            Point.of(400, 40));
    var exit =
        recipe(
            editor,
            diagram,
            "pseudostateExitPoint",
            Map.of("owner", machine),
            frame,
            Point.of(790, 200));
    var checkout =
        recipe(editor, diagram, "state", Map.of("owner", region), regionView, Point.of(100, 200));
    editor.execute(SetValue.of(checkout, "submachine", new Ref(pay)));
    var checkoutView = snapshotView(editor, diagram, checkout);
    var refs = new ArrayList<UUID>();
    for (var entry : List.of(Map.entry("entry", start), Map.entry("exit", failed))) {
      var ref =
          editor
              .execute(
                  new CreateItem(
                      Uml.id("ConnectionPointReference"),
                      checkout,
                      Map.of(entry.getKey(), new Many(List.of(new Ref(entry.getValue()))))))
              .created()
              .getFirst();
      editor.execute(
          new AddNode(
              null,
              diagram,
              ref,
              null,
              checkoutView,
              dev.architect.model.Bounds.of(
                  entry.getKey().equals("entry") ? -8 : 132, 20, 16, 16)));
      refs.add(snapshotView(editor, diagram, ref));
    }
    var scene = ProfileScene.of(editor.state().snapshot(), diagram, LAYOUTS);
    var bar = scene.node(snapshotView(editor, diagram, fork)).orElseThrow();
    assertEquals("org.architect.uml:Pseudostate.sync", bar.presentation());
    assertEquals(
        new Rect(0, 0, 90, 8), new Rect(0, 0, bar.bounds().width(), bar.bounds().height()));
    assertEquals(
        dev.architect.profiles.Notation.Shape.CIRCLE_CROSS,
        scene.node(snapshotView(editor, diagram, exit)).orElseThrow().shape(),
        "an exit point is a circle with a cross");
    assertEquals(
        dev.architect.profiles.Notation.Shape.ELLIPSE,
        scene.node(refs.get(0)).orElseThrow().shape(),
        "a reference to entry points is a circle");
    assertEquals(
        dev.architect.profiles.Notation.Shape.CIRCLE_CROSS,
        scene.node(refs.get(1)).orElseThrow().shape(),
        "one to exit points a circle with a cross");
    var submachine = scene.node(checkoutView).orElseThrow();
    var icon =
        submachine.marks().stream()
            .skip(1)
            .filter(Mark.Outline.class::isInstance)
            .map(ProfileScene::extent)
            .reduce(Rect::union)
            .orElseThrow();
    var b = submachine.bounds();
    assertTrue(
        icon.x() > b.center().x() && icon.y() > b.center().y(),
        "the composite icon is in the bottom-right corner");
    assertTrue(b.contains(icon));
  }

  private static UUID pseudostate(Editor editor, UUID owner, String name, String kind) {
    return editor
        .execute(
            new CreateItem(
                Uml.id("Pseudostate"),
                owner,
                Map.of("name", new Text(name), "kind", new Literal(kind))))
        .created()
        .getFirst();
  }

  /** An interaction with three lifelines and messages between them, for the interaction tests. */
  private record Checkout(
      Editor editor, UUID root, UUID interaction, UUID diagram, UUID frame, List<UUID> lifelines) {
    UUID run(String recipe, Map<String, UUID> inputs) {
      return UmlNotationTest.recipe(editor, diagram, recipe, inputs, null, Point.of(0, 0));
    }

    UUID message(String recipe, int from, int to, String name) {
      var m =
          run(
              recipe,
              Map.of(
                  "sender", lifelines.get(from),
                  "receiver", lifelines.get(to),
                  "enclosing", interaction));
      editor.execute(SetValue.of(m, "name", new Text(name)));
      return m;
    }
  }

  private static Checkout checkout() {
    var editor = new Editor(Snapshot.create(UUID.randomUUID(), "Model", UmlEnvironments.uml()));
    var root = editor.state().snapshot().modelId();
    var interaction = create(editor, "Interaction", root, "Checkout");
    var diagram = diagram(editor, "SequenceDiagram", interaction);
    var frame = snapshotView(editor, diagram, interaction);
    var lifelines = new ArrayList<UUID>();
    var names = List.of("shop", "cart", "bank");
    for (int i = 0; i < 3; i++) {
      var l =
          recipe(
              editor,
              diagram,
              "lifeline",
              Map.of("owner", interaction),
              null,
              Point.of(40 + 200 * i, 40));
      editor.execute(SetValue.of(l, "name", new Text(names.get(i))));
      lifelines.add(l);
    }
    return new Checkout(editor, root, interaction, diagram, frame, lifelines);
  }

  @Test
  void sequenceDiagramsDrawUsesInvariantsContinuationsExecutionsGatesAndLostAndFoundMessages() {
    var f = checkout();
    var editor = f.editor();
    var login = create(editor, "Interaction", f.root(), "Login");
    var gate = f.run("gate", Map.of("owner", f.interaction()));
    var fromGate =
        f.run(
            "gateMessage",
            Map.of("sender", gate, "receiver", f.lifelines().get(0), "enclosing", f.interaction()));
    var found =
        f.run(
            "foundMessage", Map.of("receiver", f.lifelines().get(1), "enclosing", f.interaction()));
    var place = f.message("synchMessage", 0, 1, "place");
    var use = f.run("interactionUse", Map.of("enclosing", f.interaction()));
    editor.execute(SetValue.of(use, "refersTo", new Ref(login)));
    var invariant =
        f.run(
            "stateInvariant",
            Map.of("lifeline", f.lifelines().get(1), "enclosing", f.interaction()));
    var charge = f.message("asynchMessage", 1, 2, "charge");
    var charged = f.message("replyMessage", 2, 1, "charged");
    var execution =
        f.run(
            "executionSpecification",
            Map.of("lifeline", f.lifelines().get(2), "enclosing", f.interaction()));
    editor.execute(SetValue.of(execution, "start", new Ref(charge)));
    editor.execute(SetValue.of(execution, "finish", new Ref(charged)));
    var continuation = f.run("continuation", Map.of("enclosing", f.interaction()));
    var lost =
        f.run("lostMessage", Map.of("sender", f.lifelines().get(2), "enclosing", f.interaction()));
    editor.execute(
        new CreateItem(
            Uml.id("GeneralOrdering"),
            f.interaction(),
            Map.of(
                "before", new Ref(place),
                "beforeEnd", new Literal("send"),
                "after", new Ref(charge),
                "afterEnd", new Literal("receive"))));
    var scene = ProfileScene.of(editor.state().snapshot(), f.diagram(), LAYOUTS);
    assertEquals(List.of(), scene.problems());
    var lanes =
        f.lifelines().stream()
            .map(l -> scene.node(scene.viewsOf(l).getFirst()).orElseThrow().bounds())
            .toList();
    Function<UUID, Rect> node =
        item -> scene.node(scene.viewsOf(item).getFirst()).orElseThrow().bounds();
    Function<UUID, List<Pt>> path =
        item -> scene.edge(scene.viewsOf(item).getFirst()).orElseThrow().path();

    var ref = scene.node(scene.viewsOf(use).getFirst()).orElseThrow();
    assertEquals(dev.architect.profiles.Notation.Shape.FRAME, ref.shape());
    assertTrue(ref.bounds().x() < lanes.get(0).x() && ref.bounds().maxX() > lanes.get(2).maxX());
    assertEquals(Set.of("ref", "Login"), Set.copyOf(labels(ref.marks())));
    assertTrue(ref.bounds().y() > path.apply(place).getFirst().y(), "after the message before it");
    var state = scene.node(scene.viewsOf(invariant).getFirst()).orElseThrow();
    assertEquals(lanes.get(1).center().x(), state.bounds().center().x(), 0.001, "on its lifeline");
    assertEquals(List.of("{condition}"), labels(state.marks()));
    assertTrue(state.bounds().y() > ref.bounds().maxY());
    assertTrue(path.apply(charge).getFirst().y() > state.bounds().maxY());
    var bar = node.apply(execution);
    assertEquals(lanes.get(2).center().x(), bar.center().x(), 0.001);
    assertEquals(path.apply(charge).getFirst().y(), bar.y(), 0.001, "from its start message");
    assertEquals(path.apply(charged).getFirst().y(), bar.maxY(), 0.001, "to its finish message");
    var cont = node.apply(continuation);
    assertEquals(lanes.get(0).x(), cont.x(), 0.001, "across the lifelines");
    assertEquals(lanes.get(2).maxX(), cont.maxX(), 0.001);
    var frame = scene.node(f.frame()).orElseThrow().bounds();
    var gatePoint = node.apply(gate).center();
    assertEquals(frame.x(), gatePoint.x(), 0.001, "a gate is on its interaction's frame");
    assertEquals(path.apply(fromGate).getFirst().y(), gatePoint.y(), 0.001, "at its message");
    var foundPath = path.apply(found);
    // A line stops where its end decoration starts.
    assertEquals(lanes.get(1).center().x() - 90, foundPath.getFirst().x(), 4.01);
    assertTrue(filledNear(scene, found, foundPath.getFirst()), "a found message starts at a dot");
    var lostPath = path.apply(lost);
    assertEquals(lanes.get(2).center().x(), lostPath.getFirst().x(), 0.001);
    assertTrue(filledNear(scene, lost, lostPath.getLast()), "a lost message ends at a dot");
    assertTrue(frame.contains(lostPath.getLast()), "inside the frame");
    var ordering =
        scene.node(scene.viewsOf(f.lifelines().get(0)).getFirst()).orElseThrow().marks().stream()
            .filter(m -> m instanceof Mark.Polyline p && p.line() == LineStyle.DOTTED)
            .map(m -> ((Mark.Polyline) m).points())
            .findFirst()
            .orElseThrow();
    assertEquals(
        new Pt(lanes.get(0).center().x(), path.apply(place).getFirst().y()), ordering.getFirst());
    assertEquals(
        new Pt(lanes.get(2).center().x(), path.apply(charge).getFirst().y()), ordering.getLast());
  }

  private static boolean filledNear(ProfileScene scene, UUID message, Pt p) {
    return scene.edge(scene.viewsOf(message).getFirst()).orElseThrow().marks().stream()
        .filter(m -> m instanceof Mark.Outline o && o.fill() != null)
        .anyMatch(m -> ProfileScene.extent(m).grow(15).contains(p));
  }

  private static List<String> labels(List<Mark> marks) {
    return marks.stream()
        .filter(Mark.Label.class::isInstance)
        .map(m -> ((Mark.Label) m).text())
        .filter(t -> !t.isBlank())
        .toList();
  }

  @Test
  void aCommunicationDiagramNumbersTheMessagesAlongTheirLinks() {
    var f = checkout();
    var editor = f.editor();
    var place = f.message("synchMessage", 0, 1, "place");
    var charge = f.message("asynchMessage", 1, 2, "charge");
    var charged = f.message("replyMessage", 2, 1, "charged");
    var diagram = diagram(editor, "CommunicationDiagram", f.interaction());
    for (int i = 0; i < 3; i++)
      editor.execute(
          new AddNode(
              diagram,
              f.lifelines().get(i),
              dev.architect.model.Bounds.of(i == 0 ? 0 : 300, i == 2 ? 220 : 0, 120, 40)));
    for (var m : List.of(place, charge, charged)) editor.execute(new AddEdge(diagram, m));
    var scene = ProfileScene.of(editor.state().snapshot(), diagram, LAYOUTS);
    assertEquals(List.of(), scene.problems());
    assertEquals("sd CommunicationDiagram", scene.diagramFrame().orElseThrow().heading());
    var cart = scene.node(scene.viewsOf(f.lifelines().get(0)).getFirst()).orElseThrow();
    assertEquals("org.architect.uml:Lifeline.object", cart.presentation());
    var texts = new ArrayList<String>();
    for (var n : scene.nodes()) texts.addAll(labels(n.outside()));
    assertTrue(texts.containsAll(List.of("1: place", "2: charge", "3: charged")), texts.toString());
    var a = scene.edge(scene.viewsOf(charge).getFirst()).orElseThrow().path();
    var b = scene.edge(scene.viewsOf(charged).getFirst()).orElseThrow().path();
    assertEquals(Set.of(a.getFirst(), a.getLast()), Set.of(b.getFirst(), b.getLast()), "one link");
  }

  @Test
  void aTimingDiagramDrawsStatesOverTimeAndMessagesAtTheirTicks() {
    var f = checkout();
    var editor = f.editor();
    var cart = f.lifelines().get(1);
    var bank = f.lifelines().get(2);
    var states = new ArrayList<UUID>();
    for (var name : List.of("idle", "busy"))
      states.add(f.run("stateInvariant", Map.of("lifeline", cart, "enclosing", f.interaction())));
    var charge = f.message("asynchMessage", 1, 2, "charge");
    var diagram = diagram(editor, "TimingDiagram", f.interaction());
    editor.execute(new AddNode(diagram, bank, dev.architect.model.Bounds.of(0, 150, 300, 90)));
    editor.execute(new AddNode(diagram, cart, dev.architect.model.Bounds.of(40, 0, 300, 90)));
    editor.execute(new AddEdge(diagram, charge));
    // The second invariant names another state.
    var snapshot = editor.state().snapshot();
    var body =
        snapshot.items().stream()
            .filter(i -> i.stereotype().equals(Uml.id("OpaqueExpression")))
            .filter(
                i ->
                    snapshot
                        .item(i.ownerId())
                        .map(Item::ownerId)
                        .filter(states.get(1)::equals)
                        .isPresent())
            .findFirst()
            .orElseThrow();
    editor.execute(SetValue.of(body.id(), "body", new Many(List.of(new Text("busy")))));
    var scene = ProfileScene.of(editor.state().snapshot(), diagram, LAYOUTS);
    assertEquals(List.of(), scene.problems());
    var top = scene.node(scene.viewsOf(cart).getFirst()).orElseThrow();
    var below = scene.node(scene.viewsOf(bank).getFirst()).orElseThrow();
    assertEquals(new Rect(40, 0, top.bounds().width(), 90), top.bounds(), "ordered by their tops");
    assertEquals(new Rect(40, 90, top.bounds().width(), 90), below.bounds(), "rows abut");
    assertTrue(
        top.outside().stream().anyMatch(m -> m instanceof Mark.Label l && l.text().equals("busy")));
    var timeline =
        top.marks().stream()
            .filter(m -> m instanceof Mark.Polyline p && p.points().size() > 2)
            .map(m -> ((Mark.Polyline) m).points())
            .findFirst()
            .orElseThrow();
    assertEquals(2, timeline.stream().map(Pt::y).distinct().count(), "it steps between two states");
    var route = scene.edge(scene.viewsOf(charge).getFirst()).orElseThrow().path();
    assertEquals(timeline.getLast().y(), route.getFirst().y(), 0.001, "from the sender's state");
    assertTrue(route.getLast().y() > below.bounds().y(), "to the receiver's row");
  }

  @Test
  void anInteractionOverviewShowsInteractionReferencesInAFlow() {
    var editor = new Editor(Snapshot.create(UUID.randomUUID(), "Model", UmlEnvironments.uml()));
    var root = editor.state().snapshot().modelId();
    var login = create(editor, "Interaction", root, "Login");
    var activity = create(editor, "Activity", root, "Shopping");
    var diagram = diagram(editor, "InteractionOverviewDiagram", activity);
    var start =
        recipe(editor, diagram, "initialNode", Map.of("owner", activity), null, Point.of(80, 0));
    var ref =
        recipe(
            editor,
            diagram,
            "interactionReference",
            Map.of("owner", activity),
            null,
            Point.of(0, 60));
    editor.execute(SetValue.of(ref, "behavior", new Ref(login)));
    var flow =
        recipe(
            editor,
            diagram,
            "controlFlow",
            Map.of("source", start, "target", ref),
            null,
            Point.of(0, 0));
    var scene = ProfileScene.of(editor.state().snapshot(), diagram, LAYOUTS);
    var frame = scene.node(scene.viewsOf(ref).getFirst()).orElseThrow();
    assertEquals(dev.architect.profiles.Notation.Shape.FRAME, frame.shape());
    assertEquals(Set.of("ref", "Login"), Set.copyOf(labels(frame.marks())));
    var name =
        frame.marks().stream()
            .filter(m -> m instanceof Mark.Label l && l.text().equals("Login"))
            .map(Mark.Label.class::cast)
            .findFirst()
            .orElseThrow();
    assertEquals(frame.bounds().center().x(), name.baseline().x(), 0.001, "centred in the body");
    assertEquals(1, scene.viewsOf(flow).size());
    assertEquals("sd InteractionOverviewDiagram", scene.diagramFrame().orElseThrow().heading());
    var types =
        editor.state().snapshot().environment().diagramTypes().stream()
            .filter(dev.architect.profiles.DiagramType::graphical)
            .map(t -> t.id().name())
            .sorted()
            .toList();
    assertEquals(14, types.size(), "every UML diagram family: " + types);
  }

  @Test
  void labelsMovedByHandKeepTheirOffsetsFromTheirLine(
      @org.junit.jupiter.api.io.TempDir java.nio.file.Path temp) throws Exception {
    var shop = UmlSamples.shop();
    var association =
        shop.items().stream()
            .filter(i -> i.stereotype().equals(Uml.id("Association")))
            .filter(i -> !sceneOf(shop, i).viewsOf(i.id()).isEmpty())
            .findFirst()
            .orElseThrow();
    var before = sceneOf(shop, association);
    var view = before.viewsOf(association.id()).getFirst();
    var defaults = new HashMap<String, Pt>();
    for (var l : before.edgeLabels())
      if (l.view().equals(view)) defaults.put(l.key(), l.mark().baseline());
    assertTrue(defaults.containsKey("end1"), "an association shows its ends: " + defaults.keySet());

    // While dragging, the preview draws the label at the dragged offset; the others stay.
    var dragging = before.relabeled(view, "end1", new Pt(10, 5));
    for (var l : dragging.edgeLabels())
      if (l.view().equals(view))
        assertEquals(
            l.key().equals("end1") ? defaults.get("end1").plus(10, 5) : defaults.get(l.key()),
            l.mark().baseline(),
            l.key());

    var editor = new Editor(shop);
    editor.execute(new SetLabelOffset(view, "end1", Point.of(15, -20)));
    var moved = editor.state().snapshot();
    var diagramId = moved.edges().get(view).diagramId();
    var after = ProfileScene.of(moved, diagramId, LAYOUTS);
    var placed = new HashMap<String, Pt>();
    for (var l : after.edgeLabels())
      if (l.view().equals(view)) placed.put(l.key(), l.mark().baseline());
    assertEquals(defaults.get("end1").plus(15, -20), placed.get("end1"), "moved by its offset");
    assertEquals(defaults.get("end0"), placed.get("end0"), "the other end's label stays");
    var grabbed = after.labelAt(placed.get("end1").plus(2, -4), 2).orElseThrow();
    assertEquals("end1", grabbed.key());
    assertEquals(new Pt(15, -20), grabbed.offset());

    // Moving the class at that end moves the label with the line, keeping its offset.
    var target = moved.edges().get(view).ends().get(1).viewId();
    var node = moved.nodes().get(target);
    var b = node.bounds();
    editor.execute(
        new SetBounds(
            target,
            node.parentId(),
            new dev.architect.model.Bounds(
                b.x().add(java.math.BigDecimal.valueOf(60)), b.y(), b.width(), b.height())));
    var shifted = editor.state().snapshot();
    var withOffset = ProfileScene.of(shifted, diagramId, LAYOUTS);
    var withoutOffset =
        ProfileScene.of(
            shifted.edit().put(shifted.edges().get(view).withLabel("end1", null)).build(),
            diagramId,
            LAYOUTS);
    Function<ProfileScene, Pt> end1 =
        sc ->
            sc.edgeLabels().stream()
                .filter(l -> l.view().equals(view) && l.key().equals("end1"))
                .findFirst()
                .orElseThrow()
                .mark()
                .baseline();
    assertEquals(end1.apply(withoutOffset).plus(15, -20), end1.apply(withOffset));

    // Stored with the edge view and read back; a view without moved labels stores none.
    var dir = temp.resolve("shop");
    try (var store = dev.architect.storage.GenericStore.create(dir, shifted)) {}
    var reopened =
        dev.architect.storage.GenericReader.load(dir, UmlSamples.capabilities()).snapshot();
    assertEquals(
        Map.of("end1", Point.of(15, -20)), Map.copyOf(reopened.edges().get(view).labels()));
    var json =
        (dev.architect.model.json.JsonValue.JsonObject)
            dev.architect.storage.GenericCodec.encode(reopened.edges().get(view));
    assertTrue(json.members().containsKey("labels"));
    var other =
        reopened.edges().values().stream()
            .filter(e -> !e.id().equals(view))
            .findFirst()
            .orElseThrow();
    assertFalse(
        ((dev.architect.model.json.JsonValue.JsonObject)
                dev.architect.storage.GenericCodec.encode(other))
            .members()
            .containsKey("labels"));

    assertThrows(
        dev.architect.commands.CommandException.class,
        () -> editor.execute(new SetLabelOffset(view, "end2", Point.of(1, 1))),
        "a line has two ends");
    editor.execute(new SetLabelOffset(view, "end1", null));
    assertTrue(editor.state().snapshot().edges().get(view).labels().isEmpty());
  }

  @Test
  void aNodesOutsideTextMovedByHandFollowsItsNode(
      @org.junit.jupiter.api.io.TempDir java.nio.file.Path temp) throws Exception {
    var shop = UmlSamples.shop();
    ProfileScene before = null;
    for (var diagram : shop.diagrams().values()) {
      var scene = ProfileScene.of(shop, diagram.id(), LAYOUTS);
      if (!scene.nodeLabels().isEmpty()) {
        before = scene;
        break;
      }
    }
    assertNotNull(before, "the shop draws a port's name outside it");
    var view = before.nodeLabels().getFirst().view();
    var diagramId = shop.nodes().get(view).diagramId();
    Function<ProfileScene, List<Pt>> outside =
        sc ->
            sc.nodeLabels().stream()
                .filter(l -> l.view().equals(view))
                .map(l -> l.mark().baseline())
                .toList();
    var defaults = outside.apply(before);
    var shape = before.node(view).orElseThrow();
    for (var l : before.nodeLabels())
      if (l.view().equals(view)) assertTrue(shape.outside().contains(l.mark()), "drawn unclipped");

    // While dragging, the preview draws the whole block at the dragged offset.
    var dragging = before.relabeled(view, NodeView.OUTSIDE, new Pt(10, 5));
    assertEquals(defaults.stream().map(p -> p.plus(10, 5)).toList(), outside.apply(dragging));

    var editor = new Editor(shop);
    editor.execute(new SetLabelOffset(view, NodeView.OUTSIDE, Point.of(30, -40)));
    var after = ProfileScene.of(editor.state().snapshot(), diagramId, LAYOUTS);
    var placed = outside.apply(after);
    assertEquals(defaults.stream().map(p -> p.plus(30, -40)).toList(), placed);
    var grabbed = after.labelAt(placed.getFirst().plus(2, -4), 2).orElseThrow();
    assertEquals(view, grabbed.view());
    assertEquals(NodeView.OUTSIDE, grabbed.key());
    assertEquals(new Pt(30, -40), grabbed.offset());
    var block = after.outsideLabelBounds(view).orElseThrow();
    assertTrue(block.contains(placed.getFirst().plus(1, -2)), block.toString());

    // Moving the node moves its text, keeping the offset.
    var node = editor.state().snapshot().nodes().get(view);
    var b = node.bounds();
    editor.execute(
        new SetBounds(
            view,
            node.parentId(),
            new dev.architect.model.Bounds(
                b.x(), b.y().add(java.math.BigDecimal.valueOf(50)), b.width(), b.height())));
    var shifted = editor.state().snapshot();
    var withOffset = outside.apply(ProfileScene.of(shifted, diagramId, LAYOUTS));
    var withoutOffset =
        outside.apply(
            ProfileScene.of(
                shifted
                    .edit()
                    .put(shifted.nodes().get(view).withLabel(NodeView.OUTSIDE, null))
                    .build(),
                diagramId,
                LAYOUTS));
    assertEquals(withoutOffset.stream().map(p -> p.plus(30, -40)).toList(), withOffset);

    // Stored with the node view and read back.
    var dir = temp.resolve("shop");
    try (var store = dev.architect.storage.GenericStore.create(dir, shifted)) {}
    var reopened =
        dev.architect.storage.GenericReader.load(dir, UmlSamples.capabilities()).snapshot();
    assertEquals(
        Map.of(NodeView.OUTSIDE, Point.of(30, -40)),
        Map.copyOf(reopened.nodes().get(view).labels()));

    assertThrows(
        dev.architect.commands.CommandException.class,
        () -> editor.execute(new SetLabelOffset(view, "end0", Point.of(1, 1))),
        "a node's only movable text is outside its shape");
    editor.execute(new SetLabelOffset(view, NodeView.OUTSIDE, null));
    assertTrue(editor.state().snapshot().nodes().get(view).labels().isEmpty());
  }

  @Test
  void aDecisionNodeIsSmallWithItsNameOutside() {
    var editor = new Editor(Snapshot.create(UUID.randomUUID(), "Model", UmlEnvironments.uml()));
    var root = editor.state().snapshot().modelId();
    var activity = create(editor, "Activity", root, "Checkout");
    var diagram = diagram(editor, "ActivityDiagram", activity);
    var decision = create(editor, "DecisionNode", activity, "Paid?");
    editor.execute(new AddNode(null, diagram, decision, null, null, null, Point.of(40, 40)));
    var scene = ProfileScene.of(editor.state().snapshot(), diagram, LAYOUTS);
    var shape = scene.node(scene.viewsOf(decision).getFirst()).orElseThrow();
    assertEquals(36, shape.bounds().width());
    assertEquals(36, shape.bounds().height());
    assertEquals(List.of(), labels(shape.marks()), "nothing clipped inside the diamond");
    assertEquals(List.of("Paid?"), labels(shape.outside()));
  }

  @Test
  void classifierToolsOnACompositeStructureNestInAClassAndPackageInAPackage() {
    var editor = new Editor(Snapshot.create(UUID.randomUUID(), "Model", UmlEnvironments.uml()));
    var root = editor.state().snapshot().modelId();
    var shop = create(editor, "Class", root, "Shop");
    var diagram = diagram(editor, "CompositeStructureDiagram", shop);
    for (var tool : List.of("class", "interface", "collaboration")) {
      var nested = recipe(editor, diagram, tool, Map.of("owner", shop), null, Point.of(0, 0));
      var item = editor.state().snapshot().item(nested).orElseThrow();
      assertEquals(shop, item.ownerId(), tool);
      assertEquals(
          "nestedClassifiers",
          editor
              .state()
              .snapshot()
              .environment()
              .ownerRole(editor.state().snapshot().item(shop).orElseThrow(), item),
          tool);
      var packaged = recipe(editor, diagram, tool, Map.of("owner", root), null, Point.of(0, 0));
      assertEquals(root, editor.state().snapshot().item(packaged).orElseThrow().ownerId(), tool);
    }
  }

  private static UUID diagram(Editor editor, String type, UUID owner) {
    return editor
        .execute(new CreateDiagram(new DiagramTypeId("org.architect.uml", type), owner, type))
        .created()
        .getFirst();
  }

  /** Shows {@code item} at ({@code x}, {@code y}) and returns the item. */
  private static UUID shown(Editor editor, UUID diagram, UUID item, int x, int y) {
    var size = editor.state().snapshot().item(item).orElseThrow().stereotype();
    editor.execute(
        new AddNode(
            diagram,
            item,
            dev.architect.model.Bounds.of(
                x, y, size.equals(Uml.id("Component")) ? 200 : 160, 100)));
    return item;
  }

  @Test
  void aBallOrSocketToolMayUseAnInterfaceTheModelHasInsteadOfANewOne() {
    var editor = new Editor(Snapshot.create(UUID.randomUUID(), "Model", UmlEnvironments.uml()));
    var root = editor.state().snapshot().modelId();
    var diagram = diagram(editor, "ComponentDiagram", root);
    var store = shown(editor, diagram, create(editor, "Component", root, "Store"), 0, 0);
    var shop = shown(editor, diagram, create(editor, "Component", root, "Shop"), 500, 0);
    var payments = create(editor, "Interface", root, "Payments");
    var inputs = Map.of("source", List.of(shop), "owner", List.of(root));
    var result =
        editor.execute(
            new RunRecipe(
                diagram,
                "requiredInterface",
                inputs,
                Point.of(5, 50),
                snapshotView(editor, diagram, shop),
                Map.of("interface", payments)));
    var snapshot = result.state().snapshot();
    assertTrue(
        result.created().stream()
            .noneMatch(
                id ->
                    snapshot
                        .item(id)
                        .filter(i -> i.stereotype().equals(Uml.id("Interface")))
                        .isPresent()),
        "no new interface");
    var usage = created(snapshot, result.created(), "Usage");
    assertEquals(
        new Ref(payments),
        usage.get("supplier").orElseThrow(),
        "the socket requires the existing interface");
    var provided =
        editor.execute(
            new RunRecipe(
                diagram,
                "providedInterface",
                Map.of("source", List.of(store), "owner", List.of(root)),
                Point.of(190, 50),
                snapshotView(editor, diagram, store),
                Map.of("interface", payments)));
    var realization =
        created(provided.state().snapshot(), provided.created(), "InterfaceRealization");
    assertEquals(new Ref(payments), realization.get("contract").orElseThrow());

    var notAnInterface =
        assertThrows(
            dev.architect.commands.CommandException.class,
            () ->
                editor.execute(
                    new RunRecipe(
                        diagram,
                        "requiredInterface",
                        inputs,
                        Point.of(0, 0),
                        null,
                        Map.of("interface", store))));
    assertTrue(notAnInterface.getMessage().contains("RECIPE_INPUT"), notAnInterface.getMessage());
    var notReusable =
        assertThrows(
            dev.architect.commands.CommandException.class,
            () ->
                editor.execute(
                    new RunRecipe(
                        diagram,
                        "requiredInterface",
                        inputs,
                        Point.of(0, 0),
                        null,
                        Map.of("item", payments))));
    assertTrue(notReusable.getMessage().contains("RECIPE_INPUT"), notReusable.getMessage());
  }

  @Test
  void aBallOrLineToolShowsTheRealizationTheClassAlreadyHas() {
    var editor = new Editor(Snapshot.create(UUID.randomUUID(), "Model", UmlEnvironments.uml()));
    var root = editor.state().snapshot().modelId();
    var diagram = diagram(editor, "ClassDiagram", root);
    var order = shown(editor, diagram, create(editor, "Class", root, "Order"), 0, 0);
    var priced = shown(editor, diagram, create(editor, "Interface", root, "Priced"), 400, 0);
    var line =
        editor.execute(
            new RunRecipe(
                diagram, "realization", Map.of("source", order, "target", priced), Point.of(0, 0)));
    var realization = created(line.state().snapshot(), line.created(), "InterfaceRealization");

    var ball =
        editor.execute(
            new RunRecipe(
                diagram,
                "providedInterface",
                Map.of("source", List.of(order), "owner", List.of(root)),
                Point.of(190, 50),
                snapshotView(editor, diagram, order),
                Map.of("interface", priced)));
    var snapshot = ball.state().snapshot();
    assertTrue(
        ball.created().stream().noneMatch(id -> snapshot.item(id).isPresent()), "no new item");
    var views =
        snapshot.nodes().values().stream()
            .filter(n -> n.itemId().equals(realization.id()))
            .map(n -> n.presentation())
            .toList();
    assertEquals(
        List.of("org.architect.uml:InterfaceRealization.ball"),
        views,
        "the realization is shown as a ball");

    // Drawn again the same way, there is nothing new to show.
    var again =
        assertThrows(
            dev.architect.commands.CommandException.class,
            () ->
                editor.execute(
                    new RunRecipe(
                        diagram,
                        "realization",
                        Map.of("source", order, "target", priced),
                        Point.of(0, 0))));
    assertEquals("INVALID_PLACEMENT", again.code());
    // A socket for the interface is a usage, a different relationship.
    var socket =
        editor.execute(
            new RunRecipe(
                diagram,
                "requiredInterface",
                Map.of("source", List.of(order), "owner", List.of(root)),
                Point.of(0, 50),
                snapshotView(editor, diagram, order),
                Map.of("interface", priced)));
    created(socket.state().snapshot(), socket.created(), "Usage");
  }

  private static Item created(Snapshot snapshot, List<UUID> created, String kind) {
    return snapshot.items().stream()
        .filter(i -> created.contains(i.id()) && i.stereotype().equals(Uml.id(kind)))
        .findFirst()
        .orElseThrow(() -> new AssertionError("no " + kind));
  }

  private static double distanceToOutline(Rect r, Pt p) {
    double inside =
        Math.min(
            Math.min(Math.abs(p.x() - r.x()), Math.abs(p.x() - r.maxX())),
            Math.min(Math.abs(p.y() - r.y()), Math.abs(p.y() - r.maxY())));
    return r.grow(0.01).contains(p) ? inside : Double.MAX_VALUE;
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
