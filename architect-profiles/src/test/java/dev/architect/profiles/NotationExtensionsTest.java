package dev.architect.profiles;

import static dev.architect.profiles.Fixtures.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * Generic facilities added for the bundled UML profile (milestone 4a): derived-value capabilities,
 * compartments of owned children, variants, member-end labels and decorations, nesting that sets a
 * reference, context inputs and the compiler's checks of all of them.
 */
class NotationExtensionsTest {
  private static final String T = "com.example.test";
  private static final String AT = T + "@1.0.0/";
  private static final ProfileManifest.CapabilityRef TEXT =
      new ProfileManifest.CapabilityRef("com.example.text", 1);

  private static Pkg base() {
    return new Pkg(T)
        .file(
            "stereotypes/model.json",
            "{'id':'Model','label':'Model','contains':[{'role':'classes','targets':['Class']}]}")
        .file(
            "stereotypes/class.json",
            "{'id':'Class','label':'Class','properties':["
                + "{'key':'name','label':'Name','type':'text','multiplicity':'1'},"
                + "{'key':'abstract','label':'Abstract','type':'boolean','multiplicity':'1','default':false},"
                + "{'key':'shout','label':'Shout','type':'text','derived':true,'derivation':'com.example.text'},"
                + "{'key':'lane','label':'Lane','type':{'reference':['Class']}}],"
                + "'contains':[{'role':'attributes','targets':['Attribute']},{'role':'notes','targets':['Note']}]}")
        .file("stereotypes/note.json", "{'id':'Note','label':'Note'}")
        .file(
            "stereotypes/attribute.json",
            "{'id':'Attribute','label':'Attribute','properties':[{'key':'name','label':'Name','type':'text','multiplicity':'1'}],'orderScope':'owner'}")
        .file(
            "stereotypes/link.json",
            "{'id':'Link','label':'Link','properties':[{'key':'ends','label':'Ends','multiplicity':'2','type':{'structure':'End','identified':true,'fields':["
                + "{'key':'type','label':'Type','type':{'reference':['Class'],'onDelete':'cascade'}},"
                + "{'key':'kind','label':'Kind','type':{'enum':['plain','whole']},'multiplicity':'1','default':'plain'}]}}],"
                + "'roles':[{'id':'end','ends':'ends','endpoint':'type','ownerFirst':true,'min':2}]}")
        .capability(TEXT.id(), TEXT.version());
  }

  private static Capabilities capabilities() {
    Derivation shout =
        (env, model, item, p) ->
            item.values().get("name") instanceof Text t ? new Text(t.value().toUpperCase()) : null;
    return Capabilities.none().with(TEXT, shout);
  }

  private static Pkg withNotation(Pkg p) {
    return p.file(
            "notation/class-box.json",
            "{'id':'Class.box','for':'Class','kind':'node','shape':'folder',"
                + "'style':{'fill':'none'},"
                + "'text':[{'template':'{shout}','style':'bold'}],"
                + "'compartments':[{'id':'attributes','children':'attributes','template':'- {name}'},"
                + "{'id':'empty','label':'Never','children':'notes','template':'note','hideEmpty':true}],"
                + "'variants':[{'when':{'eq':[{'prop':'abstract'},true]},'shape':'frame','text':[{'template':'{name}','style':'bold-italic'}]}]}")
        .file(
            "notation/link-line.json",
            "{'id':'Link.line','for':'Link','kind':'edge',"
                + "'memberEnds':{'label':'[{kind}]','decorations':[{'when':{'eq':[{'prop':'kind','of':{'var':'end'}},'whole']},'at':'opposite','decoration':'filled-diamond'}]}}");
  }

  @Test
  void derivedValuesChildCompartmentsAndVariantsRender() {
    var loaded = compile(capabilities(), withNotation(base()).build());
    assertEquals(List.of(), loaded.problems());
    var env = loaded.environment();
    var model = new Fixtures.Model(env);
    var root = add(model, "Model", null, Map.of());
    var order = add(model, "Class", root, Map.of("name", new Text("Order")));
    var b = add(model, "Attribute", order, Map.of("name", new Text("b")));
    var a = add(model, "Attribute", order, Map.of("name", new Text("a")));
    model.put(b.withOrder(new dev.architect.model.OrderKey("2")));
    model.put(a.withOrder(new dev.architect.model.OrderKey("1")));
    var box = env.notation(T + ":Class.box").orElseThrow();
    var rendered = Labels.render(env, model.lookup(), box, model.items.get(order.id()));
    assertEquals(List.of("ORDER"), rendered.lines(), "a derived value shown by a template");
    assertEquals(1, rendered.sections().size(), "an empty compartment with hideEmpty is not drawn");
    assertEquals(
        List.of("- a", "- b"), rendered.sections().getFirst().lines(), "children in order");
    var abstractOrder = order.with("abstract", new Bool(true));
    model.put(abstractOrder);
    var shown = (Notation.Node) Appearance.effective(env, model.lookup(), box, abstractOrder);
    assertEquals(Notation.Shape.FRAME, shown.shape());
    assertEquals(Notation.TextStyle.BOLD_ITALIC, shown.text().getFirst().style());
    assertEquals(Notation.NO_FILL, shown.style().fill());
    // Rules read derived values too.
    assertEquals(Optional.of(new Text("ORDER")), env.value(model.lookup(), abstractOrder, "shout"));
  }

  @Test
  void memberEndsGetLabelsAndDecorationsChosenByTheirValues() {
    var env = compile(capabilities(), withNotation(base()).build()).environment();
    var model = new Fixtures.Model(env);
    var root = add(model, "Model", null, Map.of());
    var whole = add(model, "Class", root, Map.of("name", new Text("Whole")));
    var part = add(model, "Class", root, Map.of("name", new Text("Part")));
    var first = model.member(Map.of());
    var second = model.member(Map.of("type", new Ref(part.id()), "kind", new Literal("whole")));
    var link = add(model, "Link", whole, Map.of("ends", new Many(List.of(first, second))));
    var line = (Notation.Edge) env.notation(T + ":Link.line").orElseThrow();
    var atWhole =
        Appearance.memberEnd(env, model.lookup(), line, link, first.memberId(), second.memberId());
    var atPart =
        Appearance.memberEnd(env, model.lookup(), line, link, second.memberId(), first.memberId());
    assertEquals(Notation.Decoration.FILLED_DIAMOND, atWhole.decoration());
    assertNull(atPart.decoration());
    assertEquals("[whole]", atPart.label());
  }

  @Test
  void theCompilerChecksTheNewKeys() {
    var loaded =
        compile(
            Capabilities.none(),
            new Pkg(T)
                .model()
                .file(
                    "stereotypes/node.json",
                    "{'id':'Node','label':'Node','properties':["
                        + "{'key':'computed','label':'Computed','type':'text','derived':true,'derivation':'com.example.missing'},"
                        + "{'key':'title','label':'Title','type':'text'}]}")
                .file(
                    "stereotypes/broken.json",
                    "{'id':'Broken','label':'Broken','properties':["
                        + "{'key':'stored','label':'Stored','type':'text','derivation':'com.example.text'}]}")
                .file(
                    "notation/node-box.json",
                    "{'id':'Node.box','for':'Node','kind':'node','compartments':[{'id':'c','children':'nothing','template':'{x}'}],"
                        + "'variants':[{'when':{'var':'other'}}]}")
                .file(
                    "diagrams/d.json",
                    "{'id':'D','label':'D','nesting':[{'parent':'Node','child':'Node','sets':'title'}]}")
                .build());
    assertFalse(loaded.ok());
    assertEquals(
        List.of(
            "INVALID_DEFINITION " + AT + "stereotypes/broken.json#/properties/0/derivation",
            "INVALID_NESTING " + AT + "diagrams/d.json#/nesting/0/sets",
            "INVALID_NOTATION " + AT + "notation/node-box.json#/compartments/0/children",
            "UNBOUND_VARIABLE " + AT + "notation/node-box.json#/variants/0/when/var",
            "UNDECLARED_CAPABILITY " + AT + "stereotypes/node.json#/properties/0/derivation"),
        errors(loaded.problems()).stream().sorted().toList());
  }

  @Test
  void aLineMayShowTheMemberEndsOfTheConnectionItRefersTo() {
    var loaded =
        compile(
            capabilities(),
            withNotation(base())
                .file(
                    "stereotypes/instance.json",
                    "{'id':'Instance','label':'Instance','properties':["
                        + "{'key':'of','label':'Of','type':{'reference':['Link']}},"
                        + "{'key':'at','label':'At','type':'integer'},"
                        + "{'key':'target','label':'Target','type':{'reference':['Class']},'multiplicity':'1'}],"
                        + "'roles':[{'id':'source','owner':['Class']},{'id':'target','property':'target'}]}")
                .file(
                    "notation/instance-line.json",
                    "{'id':'Instance.line','for':'Instance','kind':'edge',"
                        + "'memberEnds':{'label':'[{kind}]','of':'of','sourceMember':'at','decorations':[{'when':{'eq':[{'prop':'kind','of':{'var':'end'}},'whole']},'at':'opposite','decoration':'filled-diamond'}]}}")
                .file("diagrams/d.json", "{'id':'D','label':'D','frame':{'kind':'map'}}")
                .build());
    assertEquals(List.of(), loaded.problems());
    var env = loaded.environment();
    assertEquals(
        "map Routes",
        env.diagramType(new dev.architect.model.generic.DiagramTypeId(T, "D"))
            .orElseThrow()
            .frameOf()
            .orElseThrow()
            .heading("Routes"));
    var model = new Fixtures.Model(env);
    var root = add(model, "Model", null, Map.of());
    var whole = add(model, "Class", root, Map.of("name", new Text("Whole")));
    var part = add(model, "Class", root, Map.of("name", new Text("Part")));
    var first = model.member(Map.of());
    var second = model.member(Map.of("type", new Ref(part.id()), "kind", new Literal("whole")));
    var link = add(model, "Link", whole, Map.of("ends", new Many(List.of(first, second))));
    var line = (Notation.Edge) env.notation(T + ":Instance.line").orElseThrow();
    var straight =
        add(
            model,
            "Instance",
            whole,
            Map.of("of", new Ref(link.id()), "target", new Ref(part.id())));
    var ends = Appearance.lineEnds(env, model.lookup(), line, straight, null, null);
    assertEquals("[]", ends.get(0).label(), "the first member at the source");
    assertEquals(Notation.Decoration.FILLED_DIAMOND, ends.get(0).decoration());
    assertEquals("[whole]", ends.get(1).label());
    var reversed = straight.with("at", new Int(java.math.BigInteger.TWO));
    ends = Appearance.lineEnds(env, model.lookup(), line, reversed, null, null);
    assertEquals(List.of("[whole]", "[]"), ends.stream().map(Appearance.End::label).toList());
    var unlinked = straight.withValues(Map.of("target", new Ref(part.id())));
    assertEquals(
        List.of("", ""),
        Appearance.lineEnds(env, model.lookup(), line, unlinked, null, null).stream()
            .map(Appearance.End::label)
            .toList());

    var broken =
        compile(
            capabilities(),
            withNotation(base())
                .file(
                    "notation/class-line.json",
                    "{'id':'Link.other','for':'Link','kind':'edge','memberEnds':{'of':'ends','sourceMember':'ends'}}")
                .file(
                    "diagrams/d.json", "{'id':'D','label':'D','frame':{'kind':'map','title':'x'}}")
                .build());
    assertEquals(
        List.of(
            "INVALID_NOTATION " + AT + "notation/class-line.json#/memberEnds/of",
            "UNKNOWN_KEY " + AT + "diagrams/d.json#/frame/title"),
        errors(broken.problems()).stream().sorted().toList());
  }

  @Test
  void aChildMayBeDrawnOnItsParentsBorderWithItsTextOutside() {
    var loaded =
        compile(
            capabilities(),
            base()
                .file(
                    "notation/note-box.json",
                    "{'id':'Note.box','for':'Note','kind':'node',"
                        + "'text':[{'template':'note'},{'template':'aside','placement':'outside'}]}")
                .file(
                    "diagrams/d.json",
                    "{'id':'D','label':'D','nesting':[{'parent':'Class','child':'Note','ownsChild':true,'boundary':true},"
                        + "{'parent':'Class','child':'Attribute','ownsChild':true}]}")
                .build());
    assertEquals(List.of(), loaded.problems());
    var env = loaded.environment();
    var box = (Notation.Node) env.notation(T + ":Note.box").orElseThrow();
    assertEquals(List.of(false, true), box.text().stream().map(Notation.Text::outside).toList());
    var type = env.diagramType(new dev.architect.model.generic.DiagramTypeId(T, "D")).orElseThrow();
    var cls = new StereotypeId(T, "Class");
    assertTrue(env.nesting(type, cls, new StereotypeId(T, "Note")).orElseThrow().boundary());
    assertFalse(env.nesting(type, cls, new StereotypeId(T, "Attribute")).orElseThrow().boundary());

    var broken =
        compile(
            capabilities(),
            base()
                .file(
                    "notation/note-box.json",
                    "{'id':'Note.box','for':'Note','kind':'node','text':[{'template':'x','placement':'beside'}]}")
                .build());
    assertEquals(
        List.of("INVALID_DEFINITION " + AT + "notation/note-box.json#/text/0/placement"),
        errors(broken.problems()).stream().sorted().toList());
  }

  @Test
  void aNodeLinksToTheItemsItsMembersReferTo() {
    var use =
        "{'id':'Use','label':'Use','properties':["
            + "{'key':'name','label':'Name','type':'text'},"
            + "{'key':'main','label':'Main','type':{'reference':['Class']}},"
            + "{'key':'friends','label':'Friends','type':{'reference':['Class']},'multiplicity':'0..*'},"
            + "{'key':'bindings','label':'Bindings','multiplicity':'0..*','type':{'structure':'Binding','identified':true,'fields':["
            + "{'key':'role','label':'Role','type':'text'},"
            + "{'key':'played','label':'Played by','type':{'reference':['Class']}}]}}]}";
    var loaded =
        compile(
            capabilities(),
            base()
                .file("stereotypes/use.json", use)
                .file(
                    "notation/use-box.json",
                    "{'id':'Use.box','for':'Use','kind':'node','icon':'name','links':["
                        + "{'property':'bindings','to':'played','label':'{role}','line':'dashed'},"
                        + "{'property':'friends'},"
                        + "{'owner':true,'label':'of {name}','sourceEnd':'filled-triangle'}]}")
                .build());
    assertEquals(List.of(), loaded.problems());
    var env = loaded.environment();
    var model = new Fixtures.Model(env);
    var root = add(model, "Model", null, Map.of());
    var a = add(model, "Class", root, Map.of("name", new Text("A")));
    var b = add(model, "Class", root, Map.of("name", new Text("B")));
    var bindings =
        new Many(
            List.of(
                model.member(Map.of("role", new Text("left"), "played", new Ref(a.id()))),
                model.member(Map.of("role", new Text("unplayed")))));
    var item =
        add(
            model,
            "Use",
            root,
            Map.of(
                "name",
                new Text("U"),
                "bindings",
                bindings,
                "friends",
                new Many(List.of(new Ref(b.id())))));
    var box = (Notation.Node) env.notation(T + ":Use.box").orElseThrow();
    var none = Notation.Decoration.NONE;
    assertEquals(
        List.of(
            new Labels.LinkLine(a.id(), "left", Notation.LineStyle.DASHED, none, none),
            new Labels.LinkLine(b.id(), "", Notation.LineStyle.SOLID, none, none),
            new Labels.LinkLine(
                root.id(),
                "of U",
                Notation.LineStyle.SOLID,
                Notation.Decoration.FILLED_TRIANGLE,
                none)),
        Labels.links(env, model.lookup(), box, item),
        "a member without a reference draws nothing; the owner link is labelled over the item");
    assertEquals("name", box.icon());

    var broken =
        compile(
            capabilities(),
            base()
                .file("stereotypes/use.json", use)
                .file(
                    "notation/use-box.json",
                    "{'id':'Use.box','for':'Use','kind':'node','icon':'friends','links':["
                        + "{'property':'main'},"
                        + "{'property':'bindings','to':'role'},"
                        + "{'property':'bindings','to':'played','label':'{name}'},"
                        + "{'property':'friends','to':'played'},"
                        + "{'owner':true,'to':'played'},"
                        + "{'owner':true,'label':'{role}'}]}")
                .build());
    assertEquals(
        List.of(
            "INVALID_NOTATION " + AT + "notation/use-box.json#/icon",
            "INVALID_NOTATION " + AT + "notation/use-box.json#/links/0/property",
            "INVALID_NOTATION " + AT + "notation/use-box.json#/links/1/to",
            "INVALID_NOTATION " + AT + "notation/use-box.json#/links/3/property",
            "INVALID_NOTATION " + AT + "notation/use-box.json#/links/4/to",
            "UNKNOWN_PROPERTY " + AT + "notation/use-box.json#/links/2/label",
            "UNKNOWN_PROPERTY " + AT + "notation/use-box.json#/links/5/label"),
        errors(broken.problems()).stream().sorted().toList());
    var wavy =
        compile(
            capabilities(),
            base()
                .file("stereotypes/use.json", use)
                .file(
                    "notation/use-box.json",
                    "{'id':'Use.box','for':'Use','kind':'node','links':[{'property':'friends','line':'wavy'},"
                        + "{'property':'friends','owner':true},{'label':'x'}]}")
                .build());
    assertEquals(
        List.of(
            "INVALID_DEFINITION " + AT + "notation/use-box.json#/links/0/line",
            "INVALID_NOTATION " + AT + "notation/use-box.json#/links/1",
            "INVALID_NOTATION " + AT + "notation/use-box.json#/links/2"),
        errors(wavy.problems()).stream().sorted().toList());
  }

  @Test
  void aConnectionsShapeLinksToItsOwnLineAndHubsAndCornerTextAreRead() {
    var loaded =
        compile(
            capabilities(),
            base()
                .file(
                    "notation/link-box.json",
                    "{'id':'Link.box','for':'Link','kind':'node','symbolPlacement':'bottom-right',"
                        + "'style':{'border':'none'},"
                        + "'text':[{'template':'link'},{'template':'T','placement':'corner'}],"
                        + "'links':[{'self':true,'line':'dashed'}]}")
                .file(
                    "notation/link-line.json",
                    "{'id':'Link.line','for':'Link','kind':'edge','hub':'diamond',"
                        + "'hubFill':'#ffffff','hubSize':28,'sourceEnd':'dot','targetEnd':'socket',"
                        + "'variants':[{'when':{'eq':[1,1]},'targetEnd':'arrow-dot'}]}")
                .build());
    assertEquals(List.of(), loaded.problems());
    var env = loaded.environment();
    var box = (Notation.Node) env.notation(T + ":Link.box").orElseThrow();
    assertTrue(box.text().get(1).corner());
    assertEquals(Notation.SymbolPlacement.BOTTOM_RIGHT, box.symbolPlacement());
    assertEquals(Notation.LineStyle.NONE, box.style().border());
    assertFalse(box.text().get(1).outside());
    var line = (Notation.Edge) env.notation(T + ":Link.line").orElseThrow();
    assertEquals("#ffffff", line.hubFill());
    assertEquals(new java.math.BigDecimal("28"), line.hubSize());
    assertEquals(Notation.Decoration.SOCKET, line.targetEnd());
    assertEquals(Notation.Decoration.DOT, line.sourceEnd());
    assertEquals(Notation.Decoration.ARROW_DOT, line.variants().getFirst().targetEnd());
    var model = new Fixtures.Model(env);
    var root = add(model, "Model", null, Map.of());
    var a = add(model, "Class", root, Map.of("name", new Text("A")));
    var link =
        add(
            model,
            "Link",
            a,
            Map.of(
                "ends",
                new Many(
                    List.of(
                        model.member(Map.of()), model.member(Map.of("type", new Ref(a.id())))))));
    var none = Notation.Decoration.NONE;
    assertEquals(
        List.of(new Labels.LinkLine(link.id(), "", Notation.LineStyle.DASHED, none, none, true)),
        Labels.links(env, model.lookup(), box, link),
        "the line goes to the item's own line");

    var broken =
        compile(
            capabilities(),
            base()
                .file(
                    "notation/class-box.json",
                    "{'id':'Class.box','for':'Class','kind':'node','links':["
                        + "{'self':true},{'self':true,'to':'type'}],"
                        + "'stubs':[{'property':'name','end':'ball'},{'property':'lane','end':'socket'}]}")
                .build());
    assertEquals(
        List.of(
            "INVALID_NOTATION " + AT + "notation/class-box.json#/links/0/self",
            "INVALID_NOTATION " + AT + "notation/class-box.json#/links/1/self",
            "INVALID_NOTATION " + AT + "notation/class-box.json#/links/1/to",
            "INVALID_NOTATION " + AT + "notation/class-box.json#/stubs/0/property",
            "INVALID_NOTATION " + AT + "notation/class-box.json#/stubs/1/property"),
        errors(broken.problems()).stream().sorted().toList(),
        "only a connection has a line of its own; stubs follow multi-valued references");
    var malformed =
        compile(
            capabilities(),
            base()
                .file(
                    "notation/class-box.json",
                    "{'id':'Class.box','for':'Class','kind':'node','links':[{'self':true,'owner':true}]}")
                .file(
                    "notation/link-line.json",
                    "{'id':'Link.line','for':'Link','kind':'edge','hubSize':0,'hubFill':'white','line':'none'}")
                .build());
    assertEquals(
        List.of(
            "INVALID_NOTATION " + AT + "notation/class-box.json#/links/0",
            "INVALID_NOTATION " + AT + "notation/link-line.json#/hubFill",
            "INVALID_NOTATION " + AT + "notation/link-line.json#/hubSize",
            "INVALID_NOTATION " + AT + "notation/link-line.json#/line"),
        errors(malformed.problems()).stream().sorted().toList());
  }

  @Test
  void contextInputsAreRead() {
    var loaded =
        compile(
            Capabilities.none(),
            new Pkg(T)
                .file(
                    "stereotypes/model.json",
                    "{'id':'Model','label':'Model','contains':[{'role':'nodes','targets':['Node']}]}")
                .file("stereotypes/node.json", "{'id':'Node','label':'Node'}")
                .file("notation/node-box.json", "{'id':'Node.box','for':'Node','kind':'node'}")
                .file(
                    "diagrams/d.json",
                    "{'id':'D','label':'D','owners':['Model'],'presentations':['Node.box'],'recipes':[{'id':'node','label':'Node',"
                        + "'inputs':[{'id':'owner','label':'Owner','targets':['Model'],'context':true}],"
                        + "'steps':[{'create':'Node','as':'n','owner':{'$input':'owner'}},{'place':'n','presentation':'Node.box'}]}]}")
                .build());
    assertEquals(List.of(), loaded.problems());
    var recipe =
        loaded
            .environment()
            .diagramType(new dev.architect.model.generic.DiagramTypeId(T, "D"))
            .orElseThrow()
            .recipe("node")
            .orElseThrow();
    assertTrue(recipe.inputs().getFirst().context());
  }

  private static Item add(
      Fixtures.Model model, String stereotype, Item owner, Map<String, Value> values) {
    var item =
        new Item(
            model.newId(),
            owner == null ? null : owner.id(),
            StereotypeId.parse(T + ":" + stereotype),
            values);
    model.put(item);
    return item;
  }

  static ItemLookup lookup(Fixtures.Model model) {
    return model.lookup();
  }
}
