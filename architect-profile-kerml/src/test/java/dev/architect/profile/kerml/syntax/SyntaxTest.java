package dev.architect.profile.kerml.syntax;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.profile.kerml.syntax.Ast.*;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The textual notation, construct by construct: lexical rules, the statement shapes whose reading
 * depends on what follows, canonical printing, and errors that are reported per statement without
 * stopping the parse.
 */
class SyntaxTest {
  static Body parse(String text, Dialect d) {
    var r = Parser.parse(text, d);
    assertEquals(List.of(), r.diagnostics(), text);
    return r.root();
  }

  /** The canonical text of {@code text}, which must be a fixpoint. */
  static String canonical(String text, Dialect d) {
    var printed = Printer.print(parse(text, d), d);
    assertEquals(parse(text, d), parse(printed, d), printed);
    assertEquals(printed, Printer.print(parse(printed, d), d));
    return printed;
  }

  static String sysml(String text) {
    return canonical(text, Dialect.SYSML);
  }

  static String kerml(String text) {
    return canonical(text, Dialect.KERML);
  }

  static Element only(String text, Dialect d) {
    var members = parse(text, d).members();
    assertEquals(1, members.size(), members.toString());
    return members.getFirst();
  }

  // ---- lexical ---------------------------------------------------------------------------------

  @Test
  void commentBodiesAreReadAsLines() {
    assertEquals(List.of("one line"), Lexer.commentLines(" one line "));
    assertEquals(
        List.of("first", "", "  indented", "* bullet"),
        Lexer.commentLines("\n * first\n *\n *   indented\n * * bullet\n "));
    assertEquals(
        List.of("no stars", "  deeper"), Lexer.commentLines("\n    no stars\n      deeper\n  "));
  }

  @Test
  void notesAreDroppedAndCommentsAreElements() {
    var body =
        parse(
            "// a note\npackage P { //* a\n multi-line note */ /* a comment */ doc /* d */ }",
            Dialect.SYSML);
    var p = body.members().getFirst();
    assertEquals(2, p.body().members().size());
    assertEquals("comment", p.body().members().get(0).kind());
    assertEquals(List.of("a comment"), p.body().members().get(0).text());
    assertEquals("doc", p.body().members().get(1).kind());
  }

  @Test
  void anNaryConnectorListsItsEndsAfterItsDeclaration() {
    var text = "connector c : T (a ::> x, b ::> y, [1] c ::> z);";
    var e = only(text, Dialect.KERML);
    assertEquals("c", e.id().name());
    var ends = e.clauses().getLast();
    assertTrue(ends.grouped());
    assertEquals(3, ends.args().size());
    assertEquals(text + "\n", Printer.print(parse(text, Dialect.KERML), Dialect.KERML));
  }

  @Test
  void documentationIsFollowedByTheNextMemberNotNamedByIt() {
    var e = only("enum def Level { doc /* levels */ low = 0.25; }", Dialect.SYSML);
    var doc = e.body().members().getFirst();
    assertNull(doc.id(), "'low' is the next member, not the documentation's name");
    assertEquals("low", e.body().members().get(1).id().name());
  }

  @Test
  void namesAreQuotedOnlyWhenTheyMustBe() {
    assertEquals(
        "part 'derived' :> 'my car';\npart engine;\npart '3dPart';\npart 'it\\'s';\n",
        sysml("part 'derived' :> 'my car'; part 'engine'; part '3dPart'; part 'it\\'s';"));
    // 'feature' is a KerML keyword but a plain name in SysML.
    assertEquals("part feature;\n", sysml("part feature;"));
    assertEquals("feature part;\nfeature 'class';\n", kerml("feature 'part'; feature 'class';"));
  }

  @Test
  void numbersAndStringsKeepTheirValue() {
    assertEquals(
        "attribute a = 1.5E-3;\nattribute b = .6;\nattribute c = \"say \\\"hi\\\"\\n\";\n",
        sysml("attribute a = 1.5E-3; attribute b=.6; attribute c = \"say \\\"hi\\\"\\n\";"));
    var ranges = only("part p [0..*];", Dialect.SYSML).clause("[");
    assertEquals(
        new Op(
            null,
            "..",
            List.of(new Lit(null, LitKind.INTEGER, "0"), new Lit(null, LitKind.INFINITY, null))),
        ranges.args().getFirst());
  }

  // ---- expressions -----------------------------------------------------------------------------

  static String expr(String text) {
    var e = Parser.expression(text, Dialect.KERML);
    var printed = Printer.print(e, Dialect.KERML);
    assertEquals(e, Parser.expression(printed, Dialect.KERML), printed);
    return printed;
  }

  @Test
  void expressionsKeepOnlyTheParenthesesPrecedenceNeeds() {
    assertEquals("a + b * c", expr("a + (b * c)"));
    assertEquals("(a + b) * c", expr("(a + b) * c"));
    assertEquals("a - (b - c)", expr("a - (b - c)"));
    assertEquals("a - b - c", expr("(a - b) - c"));
    assertEquals("a ^ b ^ c", expr("a ^ (b ^ c)"), "exponentiation is right-associative");
    assertEquals("(a ^ b) ^ c", expr("(a ^ b) ^ c"));
    assertEquals("-x ^ 2", expr("(-x) ^ 2"), "unary binds tighter than exponentiation");
    assertEquals("-(x ^ 2)", expr("-(x ^ 2)"));
    assertEquals("s ^ -2", expr("s^-2"));
    assertEquals("not (a and b)", expr("not (a and b)"));
    assertEquals(
        "that as Occurrence != that.that as Occurrence",
        expr("(that as Occurrence) != (that.that as Occurrence)"));
    assertEquals("(that as Occurrence).localClock", expr("(that as Occurrence).localClock"));
    assertEquals("if a ? b else c", expr("if a ? b else c"));
    assertEquals("x ?? (if a ? b else c)", expr("x ?? (if a ? b else c)"));
    assertEquals("1..*", expr("1 .. *"));
  }

  @Test
  void invocationsBodiesAndIndexingRoundTrip() {
    assertEquals("f(a, b = 1)", expr("f(a, b=1)"));
    assertEquals("seq#(i + 1)", expr("seq#(i+1)"));
    assertEquals("x->collect { in v; v * 2 }", expr("x->collect {in v; v*2}"));
    assertEquals("x->reduce '+'", expr("x->reduce '+'"));
    assertEquals("x.?{ in v; v > 0 }", expr("x.?{in v; v > 0}"));
    assertEquals("new Signal(on = true)", expr("new Signal(on = true)"));
    assertEquals("1500 [kg]", expr("1500[kg]"));
    assertEquals("e.metadata", expr("e.metadata"));
    assertEquals("@Safety and @@Meta", expr("@Safety and @@Meta"));
    assertEquals("()", expr("()"));
    assertEquals("(a, b, c)", expr("(a, b, c)"));
    assertEquals("all Things", expr("all Things"));
  }

  // ---- statements ------------------------------------------------------------------------------

  @Test
  void connectorEndsMayHaveMultiplicitiesAndNames() {
    var e = only("connect [1] nut ::> wheel.nut to [5] shank references hub.shank;", Dialect.SYSML);
    assertEquals("connect", e.kind());
    var from = (End) e.clauses().getFirst().args().getFirst();
    assertEquals("nut", from.name());
    assertEquals(
        "connect [1] nut ::> wheel.nut to [5] shank ::> hub.shank;\n",
        sysml("connect [1] nut ::> wheel.nut to [5] shank references hub.shank;"));
    assertEquals("connect (a, b ::> c.d, e);\n", sysml("connect (a, b ::> c.d, e);"));
  }

  @Test
  void statementsWithoutADeclarationReadTheirFirstEnd() {
    var flow = only("flow a.b to c.d;", Dialect.SYSML);
    assertNull(flow.id());
    assertEquals("", flow.clauses().getFirst().keyword());
    var named = only("flow f of Fuel from a.b to c.d;", Dialect.SYSML);
    assertEquals("f", named.id().name());
    var transition = only("transition initial then off;", Dialect.SYSML);
    assertNull(transition.id(), "'initial' is the source, not the transition's name");
    var declared = only("transition t first off accept Start then on;", Dialect.SYSML);
    assertEquals("t", declared.id().name());
    var dependency = only("dependency a, b to c;", Dialect.SYSML);
    assertEquals(2, dependency.clauses().getFirst().args().size());
  }

  @Test
  void transitionsKeepTheirTriggerGuardAndEffectApart() {
    var t =
        only(
            "transition t first off accept cmd : Cmd via cmdPort if cmd.on and ready"
                + " do send new Start() to controller then starting;",
            Dialect.SYSML);
    assertEquals(
        List.of("first", "accept", "if", "do", "then"),
        t.clauses().stream().map(Clause::keyword).toList());
    var accept = (Element) t.clause("accept").args().getFirst();
    assertEquals(List.of("", "via"), accept.clauses().stream().map(Clause::keyword).toList());
    var send = (Element) t.clause("do").args().getFirst();
    assertEquals("send", send.kind());
    assertEquals(List.of("", "to"), send.clauses().stream().map(Clause::keyword).toList());
    assertEquals(
        "transition t first off accept cmd : Cmd via cmdPort if cmd.on and ready do send new"
            + " Start() to controller then starting;\n",
        sysml(
            "transition t first off accept cmd : Cmd via cmdPort if cmd.on and ready do send new"
                + " Start() to controller then starting;"));
    assertEquals("accept Stop then off;\n", sysml("accept Stop then off;"));
    assertEquals(
        "transition t first n accept when temp > max then degraded;\n",
        sysml("transition t first n accept when temp > max then degraded;"));
  }

  @Test
  void actionsChainWithThenAndTakeControlStructures() {
    assertEquals(
        """
        action a {
            first start;
            then action b accept s : Signal;
            then fork f;
            then private action init assign i := 1;
            then action w while i <= n {
                assign i := i + 1;
            } until done;
            if x > 0 {
                perform p;
            } else if y {
                perform q;
            } else {
                perform r;
            }
            if guard then target;
            for v : Real in values {
                perform p;
            }
            then done;
        }
        """,
        sysml(
            "action a { first start; then action b accept s : Signal; then fork f;"
                + " then private action init assign i := 1;"
                + " then action w while i <= n { assign i := i + 1; } until done;"
                + " if x > 0 { perform p; } else if y { perform q; } else { perform r; }"
                + " if guard then target; for v : Real in values { perform p; } then done; }"));
  }

  @Test
  void endFeaturesMayCarryACrossFeature() {
    var e = only("end self2 [1] feature sameThing : Anything;", Dialect.KERML);
    var end = e.modifiers().getFirst();
    assertEquals("self2", end.cross().id().name());
    assertEquals("feature", e.kind());
    assertEquals("sameThing", e.id().name());
    assertEquals(
        "end [1] feature source references s;\nend w subsets x feature t;\nend y : T;\n",
        kerml("end [1] feature source references s; end w subsets x feature t; end y : T;"));
  }

  @Test
  void metadataImportsAndAliases() {
    assertEquals(
        """
        @Rationale about a::b {
            text = "why";
        }
        #mop attribute mass redefines mass = dry + fuel;
        metadata m : Risk about x;
        private import ISQ::*;
        public import P::**;
        import all Q::*::**[@Safety][not @Draft];
        expose PartsTree::**;
        alias Torque for ISQ::TorqueValue;
        """,
        sysml(
            "@Rationale about a::b { text = \"why\"; } #mop attribute mass redefines mass=dry+fuel;"
                + " metadata m typed by Risk about x; private import ISQ::*; public import P::**;"
                + " import all Q::*::**[@Safety][not @Draft]; expose PartsTree::**;"
                + " alias Torque for ISQ::TorqueValue;"));
  }

  @Test
  void bodiesEndWithAResultExpression() {
    var c = only("constraint { mass <= 2000 [kg] }", Dialect.SYSML);
    assertNotNull(c.body().result());
    assertEquals(
        """
        calc def Twice {
            in x : Real;
            return : Real;
            x * 2
        }
        """,
        sysml("calc def Twice { in x : Real; return : Real; x * 2 }"));
    assertEquals(
        "return attribute verdict : Kind = if ok ? Kind::pass else Kind::fail;\n",
        sysml("return attribute verdict : Kind = if ok? Kind::pass else Kind::fail;"));
  }

  @Test
  void multiLineDocumentationIsIndentedWithItsElement() {
    assertEquals(
        """
        package P {
            doc /*
             * First.
             *
             * Second.
             */
            part p;
        }
        """,
        sysml("package P { doc\n/*\n * First.\n *\n * Second.\n */ part p; }"));
  }

  // ---- errors ----------------------------------------------------------------------------------

  @Test
  void errorsAreReportedPerStatementAndParsingContinues() {
    var text =
        """
        package P {
            part a : ;
            part b : B;
            attribute c = ;
            part d { part e : E }
            part f;
        }
        """;
    var r = Parser.parse(text, Dialect.SYSML);
    assertEquals(3, r.diagnostics().size(), r.diagnostics().toString());
    var lines =
        r.diagnostics().stream().map(d -> CanonicalTextTest.line(text, d.span().start())).toList();
    assertEquals(List.of(2, 4, 5), lines);
    var names =
        r.root().members().getFirst().body().members().stream()
            .map(m -> m.id() == null ? "?" : m.id().name())
            .toList();
    assertEquals(List.of("b", "d", "f"), names, "the valid statements are kept");
    assertTrue(r.diagnostics().getFirst().message().startsWith("Expected"));
  }

  @Test
  void anUnclosedBodyAndBadCharactersAreDiagnosed() {
    assertFalse(Parser.parse("package P { part a;", Dialect.SYSML).ok());
    var r = Parser.parse("part a § b;", Dialect.SYSML);
    assertTrue(
        r.diagnostics().stream().anyMatch(d -> d.message().contains("Unexpected character")),
        r.diagnostics().toString());
    assertFalse(Parser.parse("attribute s = \"open;", Dialect.SYSML).ok());
  }
}
