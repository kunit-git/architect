package dev.architect.profile.sysml2;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.Value;
import dev.architect.profile.kerml.mapping.StableIds;
import dev.architect.profile.kerml.mapping.TextReader;
import dev.architect.profile.kerml.mapping.TextWriter;
import dev.architect.profile.kerml.semantics.Kerml;
import dev.architect.profile.kerml.syntax.Dialect;
import dev.architect.profile.kerml.syntax.Parser;
import dev.architect.profile.kerml.syntax.Printer;
import dev.architect.profiles.ProfileEnvironment;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * The SysML textual notation read into items and written back (ADR 0018, SV2-04/06/11): each text
 * reads without problems against the resident libraries, and the text written from its items reads
 * back to the same items, IDs included.
 */
class Sysml2NotationTest {
  static final ProfileEnvironment ENV = Sysml2Environments.sysml();

  static TextReader.Result read(String origin, String text) {
    var parsed = Parser.parse(text, Dialect.SYSML);
    assertEquals(List.of(), parsed.diagnostics(), origin);
    return TextReader.read(
        ENV,
        Sysml2Language.SYSML,
        ItemLookup.of(List.of()),
        List.of(new TextReader.Source(origin, parsed.root(), Dialect.SYSML)),
        "",
        key -> StableIds.of("Model", key));
  }

  /** Reads {@code text}, writes its items, reads that back; returns the items. */
  static List<Item> roundTrip(String text) {
    var first = read("text", text);
    assertEquals(List.of(), first.problems().stream().map(p -> p.message()).toList());
    var kerml = Kerml.of(ENV, ItemLookup.of(first.items()), Sysml2Language.SYSML.implicit());
    var roots =
        first.items().stream()
            .filter(i -> i.ownerId() == null)
            .sorted(Comparator.comparing(Item::order))
            .map(Item::id)
            .toList();
    var written = TextWriter.write(kerml, roots, Sysml2Language.SYSML);
    assertEquals(List.of(), written.problems());
    var printed = Printer.print(written.root(), Dialect.SYSML);
    var second = read("written", printed);
    assertEquals(List.of(), second.problems().stream().map(p -> p.message()).toList(), printed);
    var before = new TreeMap<UUID, Item>();
    for (var i : first.items()) before.put(i.id(), i);
    var after = new TreeMap<UUID, Item>();
    for (var i : second.items()) after.put(i.id(), i);
    assertEquals(before, after, printed);
    return first.items();
  }

  static Item named(List<Item> items, String name) {
    return items.stream()
        .filter(i -> i.values().get("name") instanceof Value.Text t && t.value().equals(name))
        .findFirst()
        .orElseThrow(() -> new AssertionError("no " + name));
  }

  @Test
  void conjugatedPortsAreInterfaceEndsWhoseFeaturesFlowsReach() {
    var items =
        roundTrip(
            """
            package P {
              port def DrivePwrPort { out torque : ScalarValues::Real; }
              interface def I {
                end p1 : DrivePwrPort;
                end p2 : ~DrivePwrPort;
                flow p1.torque to p2.torque;
              }
            }
            """);
    var p2 = named(items, "p2");
    assertEquals("PortUsage", p2.stereotype().name());
    assertEquals(new Value.Bool(true), p2.values().get("isConjugated"));
  }

  @Test
  void naryConnectionsAndNamedPayloadsAreWritten() {
    var items =
        roundTrip(
            """
            package P {
              part def A; part def B; part def C; item def Cmd;
              connection def Three { end part a : A; end part b : B; end part c : C; }
              part s {
                part a : A; part b : B; part c : C;
                connection line : Three connect (a ::> a, b ::> b, c ::> c);
                message of cmd : Cmd from a to b;
              }
            }
            """);
    assertEquals(3, ((Value.Many) named(items, "line").values().get("ends")).values().size());
    var message =
        items.stream().filter(i -> i.values().containsKey("payloadName")).findFirst().orElseThrow();
    assertEquals(new Value.Text("cmd"), message.values().get("payloadName"));
  }

  @Test
  void performedActionsLendTheirMembersAndNames() {
    roundTrip(
        """
        package P {
          action def Go { action step1; }
          part p {
            perform action go : Go;
            part q { perform go.step1; }
            part r { perform go redefines go; }
            first q.step1 then r.go;
          }
        }
        """);
  }

  @Test
  void viewsExposeMembershipsAndNamespaces() {
    var items =
        roundTrip(
            """
            package P {
              part a { part b; }
              view v { expose a::**; expose P::*; }
            }
            """);
    var kinds = items.stream().map(i -> i.stereotype().name()).toList();
    assertTrue(kinds.contains("MembershipExpose"), kinds.toString());
    assertTrue(kinds.contains("NamespaceExpose"), kinds.toString());
  }

  @Test
  void annotationsKeyAlikeAsPrefixOrBodyMembersAndShortNamesImport() {
    var prefix =
        read(
            "prefix",
            """
            package P {
              private import ParametersOfInterestMetadata::mop;
              #mop part a;
            }
            """);
    var body =
        read(
            "body",
            """
            package P {
              private import ParametersOfInterestMetadata::mop;
              part a { @mop; }
            }
            """);
    assertEquals(List.of(), prefix.problems());
    assertEquals(List.of(), body.problems());
    assertEquals(new HashSet<>(prefix.items()), new HashSet<>(body.items()));
  }

  @Test
  void theOmgVehicleExampleReadsWithoutProblemsAndRoundTrips() throws IOException {
    var path = Path.of("..", "target", "standards", "SysML-2.0", "ptc-25-04-31.sysml");
    if (!Files.isRegularFile(path)) Sysml2LibrariesTest.requireCache();
    org.junit.jupiter.api.Assumptions.assumeTrue(Files.isRegularFile(path));
    var items = roundTrip(Files.readString(path));
    assertTrue(items.size() > 1000, "items " + items.size());
  }
}
