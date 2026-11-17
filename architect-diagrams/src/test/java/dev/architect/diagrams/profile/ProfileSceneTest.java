package dev.architect.diagrams.profile;

import static dev.architect.testkit.ServicesModel.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.diagrams.Pt;
import dev.architect.diagrams.Rect;
import dev.architect.profiles.Capabilities;
import dev.architect.profiles.Notation;
import dev.architect.profiles.ProfileManifest;
import dev.architect.testkit.ServicesModel;
import dev.architect.testkit.TestProfiles;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;

/**
 * The scene of a file-defined profile diagram comes from notation descriptors alone: shapes, text
 * templates, compartments, a packaged symbol, nesting, a decorated line and a hub, with hit testing
 * and an SVG export of the same marks (docs/profile-definition.md).
 */
class ProfileSceneTest {
  @Test
  void aCentredNameTooLongForItsNodeShowsItsBeginning() {
    var node = new Rect(100, 0, 60, 40);
    var name =
        new Mark.Label("A rather long name", new Pt(130, 20), Mark.Anchor.MIDDLE, null, null);
    assertEquals(name, name.fitted(node, 40, 6));
    var fitted = name.fitted(node, 126, 6);
    assertEquals(Mark.Anchor.START, fitted.anchor());
    assertEquals(new Pt(106, 20), fitted.baseline());
    var start = new Mark.Label("x", new Pt(50, 20), Mark.Anchor.START, null, null);
    assertEquals(start, start.fitted(node, 126, 6));
  }

  @Test
  void nodesAreDrawnFromTheirPresentationsWithNestingMadeAbsolute() {
    var scene = ProfileScene.of(ServicesModel.build(), MAP);
    assertEquals(List.of(), scene.problems());
    var team = scene.node(PAYMENTS_NODE).orElseThrow();
    var billing = scene.node(BILLING_NODE).orElseThrow();
    assertEquals(new Rect(20, 20, 420, 220), team.bounds());
    assertEquals(new Rect(40, 60, 160, 90), billing.bounds(), "relative to the team frame");
    assertEquals(Optional.of(PAYMENTS_NODE), scene.parent(BILLING_NODE));
    assertEquals(Notation.Shape.ROUNDED_RECTANGLE, billing.shape());
    assertEquals("Service Billing, tier core", billing.accessibility());
    assertEquals(
        List.of("«core»", "Billing", "Endpoints", "http :8080/bills", "grpc :9090"),
        labels(billing.marks()));
    var outline = (Mark.Outline) billing.marks().getFirst();
    assertEquals("#e8f1fb", outline.fill());
    assertEquals("#2f6db5", outline.stroke());
    var paintOrder = scene.nodes().stream().map(ProfileScene.NodeShape::id).toList();
    assertTrue(paintOrder.indexOf(PAYMENTS_NODE) < paintOrder.indexOf(BILLING_NODE));
  }

  @Test
  void aPackagedSymbolIsDrawnAsOutlinesInTheNode() {
    var gateway = ProfileScene.of(ServicesModel.build(), MAP).node(GATEWAY_NODE).orElseThrow();
    var outlines =
        gateway.marks().stream()
            .filter(Mark.Outline.class::isInstance)
            .map(Mark.Outline.class::cast)
            .toList();
    assertEquals(2, outlines.size(), "the box and the cloud figure");
    assertEquals(Notation.LineStyle.DASHED, outlines.getFirst().line());
    var cloud = ProfileScene.extent(outlines.get(1));
    assertTrue(gateway.bounds().contains(cloud), "the symbol stays inside the node");
    assertTrue(cloud.x() > gateway.bounds().center().x(), "at the top-right corner");
    assertEquals(List.of("Card gateway", "by Acme"), labels(gateway.marks()));
  }

  @Test
  void linesAndHubsEndOnTheirViewsWithDecorationsAndLabels() {
    var scene = ProfileScene.of(ServicesModel.build(), MAP);
    var dependency = scene.edge(DEPENDENCY_EDGE).orElseThrow();
    var billing = scene.node(BILLING_NODE).orElseThrow().bounds();
    var ledger = scene.node(LEDGER_NODE).orElseThrow().bounds();
    var path = dependency.path();
    assertEquals(new Pt(220, 85.5), path.get(1), "through the stored bend point");
    assertEquals(billing.maxX(), path.getFirst().x(), 0.01);
    assertEquals(ledger.x(), path.getLast().x(), 0.01, "an open arrow does not shorten the line");
    var line = (Mark.Polyline) dependency.marks().getFirst();
    assertEquals(Notation.LineStyle.DASHED, line.line());
    var arrow = (Mark.Outline) dependency.marks().get(1);
    assertNull(arrow.fill(), "an open arrow is not filled");
    assertEquals(List.of("grpc"), labels(dependency.marks()));
    assertEquals("Depends on, grpc", dependency.accessibility());

    var bus = scene.edge(EVENTS_HUB).orElseThrow();
    assertEquals(new Pt(230, 260), bus.hub());
    assertEquals(2, bus.spokes().size());
    for (var spoke : bus.spokes()) assertEquals(2, spoke.size());
    assertTrue(
        bus.marks().stream()
            .filter(Mark.Polyline.class::isInstance)
            .allMatch(m -> ((Mark.Polyline) m).stroke().equals("#8a3ffc")));
    assertEquals(List.of("Billing events"), labels(bus.marks()));
  }

  @Test
  void hitTestingFindsEdgesFirstThenTheInnermostNode() {
    var scene = ProfileScene.of(ServicesModel.build(), MAP);
    assertEquals(Optional.of(BILLING_NODE), scene.hit(new Pt(60, 70), 3));
    assertEquals(Optional.of(PAYMENTS_NODE), scene.hit(new Pt(30, 30), 3));
    assertEquals(Optional.of(EVENTS_HUB), scene.hit(new Pt(230, 260), 3));
    var mid = scene.edge(DEPENDENCY_EDGE).orElseThrow().path().get(1);
    assertEquals(Optional.of(DEPENDENCY_EDGE), scene.hit(mid, 3));
    assertEquals(Optional.empty(), scene.hit(new Pt(900, 900), 3));
    assertEquals(List.of(BILLING_NODE, PAYMENTS_NODE), scene.nodesAt(new Pt(60, 70)));
    assertEquals(
        Set.of(PAYMENTS_NODE, BILLING_NODE, LEDGER_NODE),
        scene.descendants(List.of(PAYMENTS_NODE)));
  }

  @Test
  void aDragPreviewMovesNestedViewsAndReroutesTheirLines() {
    var scene = ProfileScene.of(ServicesModel.build(), MAP);
    var moved = scene.moved(List.of(PAYMENTS_NODE), 100, 50);
    assertEquals(new Rect(140, 110, 160, 90), moved.node(BILLING_NODE).orElseThrow().bounds());
    var start = moved.edge(DEPENDENCY_EDGE).orElseThrow().path().getFirst();
    assertEquals(300, start.x(), 0.01, "the line leaves the moved node");
    assertEquals(new Rect(20, 20, 160, 90), scene.stored(PAYMENTS_NODE, new Rect(40, 40, 160, 90)));
  }

  @Test
  void theSvgExportIsDeterministicWellFormedAndTitledForScreenReaders() throws Exception {
    var svg = ProfileSvg.write(ProfileScene.of(ServicesModel.build(), MAP));
    assertEquals(svg, ProfileSvg.write(ProfileScene.of(ServicesModel.build(), MAP)));
    var factory = DocumentBuilderFactory.newInstance();
    factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
    var doc =
        factory
            .newDocumentBuilder()
            .parse(new ByteArrayInputStream(svg.getBytes(StandardCharsets.UTF_8)));
    assertEquals("svg", doc.getDocumentElement().getTagName());
    assertTrue(svg.contains("<title>Service map</title>"));
    assertTrue(svg.contains("<title>Service Billing, tier core</title>"));
    assertTrue(svg.contains("<title>Event bus Billing events</title>"));
    assertTrue(svg.contains("stroke-dasharray=\"6 4\""));
    assertTrue(svg.contains(">http :8080/bills</text>"));
    assertTrue(svg.contains("font-style=\"italic\" fill=\"#0f172a\">«core»</text>"));
  }

  private static String fill(ProfileScene scene, UUID view) {
    return scene.node(view).orElseThrow().marks().stream()
        .filter(Mark.Outline.class::isInstance)
        .map(m -> ((Mark.Outline) m).fill())
        .findFirst()
        .orElseThrow();
  }

  @Test
  void aProfilesDefaultFillFillsThePresentationsThatSetNone() {
    var plain = ProfileScene.of(ServicesModel.build(), MAP);
    assertEquals(ProfileScene.NODE_FILL, fill(plain, PAYMENTS_NODE), "the theme default");
    assertEquals("#e8f1fb", fill(plain, BILLING_NODE), "the presentation's own fill");

    var env =
        TestProfiles.services(
            files -> {
              files.put(
                  ProfileManifest.FILE,
                  files
                      .get(ProfileManifest.FILE)
                      .replace(
                          "\"rootStereotype\"",
                          "\"defaultFill\": \"#fdf2e9\",\n  \"rootStereotype\""));
              return files;
            },
            Capabilities.none());
    var scene = ProfileScene.of(ServicesModel.build(env), MAP);
    assertEquals("#fdf2e9", fill(scene, PAYMENTS_NODE));
    assertEquals("#e8f1fb", fill(scene, BILLING_NODE), "a presentation's fill comes first");
  }

  @Test
  void aDefaultFillMustBeALowercaseColour() {
    var problems =
        assertThrows(
            AssertionError.class,
            () ->
                TestProfiles.services(
                    files -> {
                      files.put(
                          ProfileManifest.FILE,
                          files
                              .get(ProfileManifest.FILE)
                              .replace(
                                  "\"rootStereotype\"",
                                  "\"defaultFill\": \"teal\",\n  \"rootStereotype\""));
                      return files;
                    },
                    Capabilities.none()));
    assertTrue(problems.getMessage().contains("defaultFill"), problems.getMessage());
  }

  @Test
  void aBlackAndWhiteDiagramPaintsOnlyBlackAndWhite() {
    var model = ServicesModel.build();
    var scene =
        ProfileScene.of(
            model.edit().put(model.diagrams().get(MAP).withMonochrome(true)).build(), MAP);
    var colours = new TreeSet<String>();
    var marks = new ArrayList<Mark>();
    for (var n : scene.nodes()) {
      marks.addAll(n.marks());
      marks.addAll(n.outside());
    }
    for (var e : scene.edges()) marks.addAll(e.marks());
    for (var m : marks)
      switch (m) {
        case Mark.Outline o -> {
          if (o.fill() != null) colours.add(o.fill());
          if (o.stroke() != null) colours.add(o.stroke());
        }
        case Mark.Polyline p -> colours.add(p.stroke());
        case Mark.Label l -> colours.add(l.color());
        case Mark.Image i -> {}
      }
    assertEquals(Set.of("#000000", "#ffffff"), colours);
    assertEquals("#ffffff", fill(scene, BILLING_NODE), "a light fill turns white");
    assertEquals(
        ProfileScene.of(model, MAP).node(BILLING_NODE).orElseThrow().bounds(),
        scene.node(BILLING_NODE).orElseThrow().bounds(),
        "only the colours change");
  }

  @Test
  void blackAndWhiteKeepsDarkFillsBlackAndLightFillsWhite() {
    assertEquals("#000000", Monochrome.fill("#2b2b2b"));
    assertEquals("#ffffff", Monochrome.fill("#dbeafe"));
    assertEquals("#ffffff", Monochrome.fill("#fffbe6"));
    assertNull(Monochrome.fill(null));
    assertEquals("#000000", Monochrome.ink("#94a3b8"));
  }

  @Test
  void aSpecializedLayoutDecidesWhereEverythingIsDrawnAndHit() {
    SceneLayout stack =
        new SceneLayout() {
          @Override
          public Map<UUID, Rect> arrange(Input input) {
            var out = new LinkedHashMap<UUID, Rect>();
            double y = 0;
            for (var n : input.nodes()) {
              var r = input.stored().get(n.id());
              out.put(n.id(), new Rect(0, y, r.width(), r.height()));
              y += r.height() + 10;
            }
            return out;
          }

          @Override
          public boolean movable(Input input, UUID view) {
            return false;
          }
        };
    var stackCapabilities =
        Capabilities.builder()
            .register(
                new ProfileManifest.CapabilityRef("test.stack", 1),
                dev.architect.profiles.LayoutService.class,
                stack)
            .build();
    var env =
        TestProfiles.services(
            files -> {
              files.put(
                  ProfileManifest.FILE,
                  files
                      .get(ProfileManifest.FILE)
                      .replace(
                          "\"rootStereotype\"",
                          "\"capabilities\": [{\"id\": \"test.stack\", \"version\": 1}],\n  \"rootStereotype\""));
              files.put(
                  "diagrams/service-map.json",
                  files
                      .get("diagrams/service-map.json")
                      .replace("\"layout\": \"free\"", "\"layout\": \"test.stack\""));
              return files;
            },
            stackCapabilities);
    var model = ServicesModel.build(env);
    var unavailable = ProfileScene.of(model, MAP);
    assertEquals(
        List.of("LAYOUT_UNAVAILABLE"),
        unavailable.problems().stream().map(ProfileScene.Problem::code).toList());
    assertEquals(new Rect(40, 60, 160, 90), unavailable.node(BILLING_NODE).orElseThrow().bounds());

    var scene = ProfileScene.of(model, MAP, Layouts.of(stackCapabilities));
    assertEquals(List.of(), scene.problems());
    var billing = scene.node(BILLING_NODE).orElseThrow().bounds();
    assertEquals(0, billing.x());
    assertEquals(Optional.of(BILLING_NODE), scene.hit(billing.center(), 1));
    assertFalse(scene.movable(BILLING_NODE));
    var svg = ProfileSvg.write(scene);
    assertTrue(svg.contains("<rect x=\"0\" y=\"" + dev.architect.diagrams.Svg.num(billing.y())));
  }

  @Test
  void aLayoutMayRouteItsEdgesAndDecorateItsNodes() {
    var bar = new Mark.Polyline(List.of(new Pt(1, 2), new Pt(3, 4)), "#000000", null);
    SceneLayout rows =
        new SceneLayout() {
          @Override
          public Map<UUID, Rect> arrange(Input input) {
            return input.stored();
          }

          @Override
          public Map<UUID, List<Pt>> routes(Input input, Map<UUID, Rect> arranged) {
            return Map.of(DEPENDENCY_EDGE, List.of(new Pt(5, 500), new Pt(400, 500)));
          }

          @Override
          public Map<UUID, List<Mark>> decorations(Input input, Map<UUID, Rect> arranged) {
            return Map.of(BILLING_NODE, List.of(bar));
          }
        };
    var rowsCapabilities =
        Capabilities.builder()
            .register(
                new ProfileManifest.CapabilityRef("test.rows", 1),
                dev.architect.profiles.LayoutService.class,
                rows)
            .build();
    var env =
        TestProfiles.services(
            files -> {
              files.put(
                  ProfileManifest.FILE,
                  files
                      .get(ProfileManifest.FILE)
                      .replace(
                          "\"rootStereotype\"",
                          "\"capabilities\": [{\"id\": \"test.rows\", \"version\": 1}],\n  \"rootStereotype\""));
              files.put(
                  "diagrams/service-map.json",
                  files
                      .get("diagrams/service-map.json")
                      .replace("\"layout\": \"free\"", "\"layout\": \"test.rows\""));
              return files;
            },
            rowsCapabilities);
    var model = ServicesModel.build(env);
    var scene = ProfileScene.of(model, MAP, Layouts.of(rowsCapabilities));
    var edge = scene.edge(DEPENDENCY_EDGE).orElseThrow();
    assertEquals(500, edge.path().getFirst().y());
    assertEquals(500, edge.path().getLast().y());
    assertEquals(Optional.of(DEPENDENCY_EDGE), scene.hit(new Pt(200, 500), 2));
    assertTrue(scene.node(BILLING_NODE).orElseThrow().marks().contains(bar));
    // Moving a view re-runs the routes against the moved bounds; they stay the layout's.
    var moved = scene.moved(List.of(BILLING_NODE), 10, 0);
    assertEquals(500, moved.edge(DEPENDENCY_EDGE).orElseThrow().path().getFirst().y());
  }

  private static List<String> labels(List<Mark> marks) {
    return marks.stream()
        .filter(Mark.Label.class::isInstance)
        .map(m -> ((Mark.Label) m).text())
        .toList();
  }

  @Test
  void rightAngleConnectorsKeepTheBendsAndLetMoreBeAdded() {
    var straight = ProfileScene.of(ServicesModel.build(), MAP);
    var line = straight.edge(DEPENDENCY_EDGE).orElseThrow();
    assertTrue(line.bendable());
    assertEquals(List.of(new Pt(220, 85.5)), line.bends());
    assertEquals(0, straight.bendIndexAt(DEPENDENCY_EDGE, new Pt(210, 85.5)));
    assertEquals(1, straight.bendIndexAt(DEPENDENCY_EDGE, new Pt(240, 85.5)));
    assertFalse(straight.edge(EVENTS_HUB).orElseThrow().bendable(), "a hub has no bends");

    var s = ServicesModel.build();
    var b = s.edit();
    b.put(s.diagrams().get(MAP).withOrthogonal(true));
    var routed = ProfileScene.of(b.build(), MAP);
    var bent = routed.rebent(DEPENDENCY_EDGE, List.of(new Pt(220, 85.5), new Pt(230, 200)));
    var edge = bent.edge(DEPENDENCY_EDGE).orElseThrow();
    var path = edge.path();
    for (int i = 1; i < path.size(); i++)
      assertTrue(
          path.get(i - 1).x() == path.get(i).x() || path.get(i - 1).y() == path.get(i).y(),
          "right-angled: " + path);
    assertTrue(path.containsAll(edge.bends()), "through every bend: " + path);
    int second = path.indexOf(new Pt(230, 200));
    assertEquals(2, bent.bendIndexAt(DEPENDENCY_EDGE, path.get(second + 1)), "after both bends");
    assertEquals(
        s.edges().get(DEPENDENCY_EDGE),
        routed.snapshot().edges().get(DEPENDENCY_EDGE),
        "a preview does not change the stored view");
  }

  @Test
  void aBendOnTheTargetBoundaryKeepsTheArrowhead() {
    var ledger = ProfileScene.of(ServicesModel.build(), MAP).node(LEDGER_NODE).orElseThrow();
    var onBoundary = new Pt(ledger.bounds().x(), 85.5);
    var orthogonal = ServicesModel.build().edit();
    orthogonal.put(ServicesModel.build().diagrams().get(MAP).withOrthogonal(true));
    for (var snapshot : List.of(ServicesModel.build(), orthogonal.build())) {
      var scene = ProfileScene.of(snapshot, MAP);
      var before = scene.edge(DEPENDENCY_EDGE).orElseThrow();
      var after = scene.rebent(DEPENDENCY_EDGE, List.of(onBoundary)).edge(DEPENDENCY_EDGE);
      assertEquals(
          outlines(before.marks()),
          outlines(after.orElseThrow().marks()),
          "the arrowhead is still drawn");
      assertEquals(1, outlines(before.marks()));
    }
  }

  static long outlines(List<Mark> marks) {
    return marks.stream().filter(Mark.Outline.class::isInstance).count();
  }
}
