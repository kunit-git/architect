package dev.architect.profiles;

import static dev.architect.profiles.Fixtures.*;
import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * Compiler diagnostics (docs/architecture.md milestone 1, ADR 0012 §4): inheritance is linearized
 * and conflicts are reported instead of resolved by declaration order; references to stereotypes,
 * properties, roles, presentations, recipes and assets are checked; every problem has a stable code
 * and the file and JSON pointer of the offending definition.
 */
class CompilerTest {
  private static final String T = "com.example.test";
  private static final String AT = T + "@1.0.0/";

  private static Pkg test() {
    return new Pkg(T).model();
  }

  @Test
  void formGuidanceFollowsTheDeclaringLanguageWithoutChangingProfileIdentity() {
    var base =
        new Pkg("com.example.base")
            .model()
            .file(
                "stereotypes/base.json",
                "{'id':'Base','label':'Base','properties':[{'key':'flag','label':'Flag','type':'boolean'}]}")
            .build();
    var child =
        test()
            .dependsOn("com.example.base", "1.0.0")
            .file(
                "stereotypes/child.json",
                "{'id':'Child','label':'Child','specializes':['com.example.base:Base'],'properties':[{'key':'name','label':'Name','type':'text'}]}")
            .build();
    var guidance = new FormPresentation.Guidance(true, "A specialist setting.");
    var capabilities =
        Capabilities.none()
            .withFormPresentation(
                new dev.architect.model.generic.ProfileId("com.example.base"), p -> guidance)
            .and(Capabilities.none());
    var plain = compile(child, base);
    var presented = compile(capabilities, child, base);
    assertTrue(presented.ok(), () -> presented.problems().toString());
    assertEquals(plain.environment().digest(), presented.environment().digest());
    var env = presented.environment();
    var id = sid(T + ":Child");
    assertEquals(
        guidance, env.formPresentation(id, env.property(id, "flag").orElseThrow(), "flag"));
    assertFalse(
        env.formPresentation(id, env.property(id, "name").orElseThrow(), "name").advanced());
  }

  @Test
  void unresolvedRecipeOwnersReportDiagnosticsWithoutCrashing() {
    var loaded =
        compile(
            test()
                .file("stereotypes/node.json", "{'id':'Node','label':'Node'}")
                .file(
                    "diagrams/d.json",
                    "{'id':'D','label':'D','recipes':[{'id':'newNode','label':'Node','inputs':[{'id':'owner','label':'Owner','targets':['Typo']}],'steps':[{'create':'Node','as':'node','owner':{'$input':'owner'},'ownerRole':'nodes'}]}]}")
                .build());
    assertFalse(loaded.ok());
    assertEquals(
        List.of("UNKNOWN_STEREOTYPE " + AT + "diagrams/d.json#/recipes/0/inputs/0/targets/0"),
        errors(loaded.problems()));
  }

  @Test
  void defaultsMustConformIncludingNestedFieldsAndMultiplicity() {
    var loaded =
        compile(
            test()
                .file(
                    "stereotypes/node.json",
                    "{'id':'Node','label':'Node','properties':["
                        + "{'key':'shortList','label':'Short','type':'integer','multiplicity':'2..3','default':[]},"
                        + "{'key':'longList','label':'Long','type':'integer','multiplicity':'0..2','default':[1,2,3]},"
                        + "{'key':'nested','label':'Nested','type':{'structure':'S','fields':[{'key':'required','label':'Required','type':'text','multiplicity':'1'}]},'default':{}},"
                        + "{'key':'nestedList','label':'Nested list','type':{'structure':'S','fields':[{'key':'numbers','label':'Numbers','type':'integer','multiplicity':'2..3'}]},'default':{'numbers':[]}},"
                        + "{'key':'derivedField','label':'Derived field','type':{'structure':'S','fields':[{'key':'calculated','label':'Calculated','type':'integer','derived':true}]},'default':{'calculated':1}}]}")
                .build());
    assertFalse(loaded.ok());
    assertEquals(
        java.util.stream.IntStream.range(0, 5)
            .mapToObj(
                i ->
                    "INVALID_DEFAULT " + AT + "stereotypes/node.json#/properties/" + i + "/default")
            .toList(),
        errors(loaded.problems()));

    var valid =
        compile(
            test()
                .file(
                    "stereotypes/node.json",
                    "{'id':'Node','label':'Node','properties':[{'key':'members','label':'Members','multiplicity':'1..*','type':{'structure':'S','identified':true,'fields':[{'key':'required','label':'Required','type':'text','multiplicity':'1','default':'filled'}]},'default':[{}]}]}")
                .build());
    assertTrue(valid.ok(), () -> valid.problems().toString());
  }

  @Test
  void diamondsInheritOneDeclarationAndTheMostSpecificRedeclarationWins() {
    var loaded =
        compile(
            test()
                .file(
                    "stereotypes/a.json",
                    "{'id': 'A', 'label': 'A', 'abstract': true, 'properties': [{'key': 'name', 'label': 'Name', 'type': 'text'}]}")
                .file(
                    "stereotypes/b.json",
                    "{'id': 'B', 'label': 'B', 'specializes': ['A'], 'properties': [{'key': 'name', 'label': 'Name', 'type': 'text', 'multiplicity': '1'}, {'key': 'b', 'label': 'B', 'type': 'integer'}]}")
                .file(
                    "stereotypes/c.json",
                    "{'id': 'C', 'label': 'C', 'specializes': ['A'], 'properties': [{'key': 'c', 'label': 'C', 'type': 'boolean'}]}")
                .file("stereotypes/d.json", "{'id': 'D', 'label': 'D', 'specializes': ['C', 'B']}")
                .build());
    assertEquals(List.of(), loaded.problems());
    var env = loaded.environment();
    var d = sid(T + ":D");
    assertEquals(
        List.of(d, sid(T + ":C"), sid(T + ":B"), sid(T + ":A")), env.linearization(d), "C3");
    assertEquals(
        List.of("name", "b", "c"),
        env.properties(d).stream().map(PropertyDescriptor::key).toList());
    assertEquals(1, env.property(d, "name").orElseThrow().lower(), "B's narrowing wins over A");
    assertTrue(env.isA(d, sid(T + ":A")));
  }

  @Test
  void storedPropertiesMayBecomeDerivedButDerivedPropertiesCannotBecomeStored() {
    var base =
        test()
            .file(
                "stereotypes/base.json",
                "{'id':'Base','label':'Base','properties':[{'key':'value','label':'Value','type':'text'}]}")
            .file(
                "stereotypes/computed.json",
                "{'id':'Computed','label':'Computed','specializes':['Base'],'properties':[{'key':'value','label':'Value','type':'text','multiplicity':'1','derived':true}]}");
    var loaded = compile(base.build());
    assertTrue(loaded.ok(), () -> loaded.problems().toString());
    assertTrue(
        loaded.environment().property(sid(T + ":Computed"), "value").orElseThrow().derived());
    var invalid =
        compile(
            base.file(
                    "stereotypes/stored.json",
                    "{'id':'Stored','label':'Stored','specializes':['Computed'],'properties':[{'key':'value','label':'Value','type':'text','multiplicity':'1'}]}")
                .file(
                    "stereotypes/widened-derived.json",
                    "{'id':'WidenedDerived','label':'Widened derived','specializes':['Computed'],'properties':[{'key':'value','label':'Value','type':'text','derived':true}]}")
                .build());
    assertEquals(
        List.of(
            "INCOMPATIBLE_OVERRIDE " + AT + "stereotypes/stored.json#/properties/0",
            "INVALID_NARROWING " + AT + "stereotypes/widened-derived.json#/properties/0"),
        errors(invalid.problems()).stream().sorted().toList());
  }

  @Test
  void inheritanceConflictsAreReportedNotResolvedByOrder() {
    var loaded =
        compile(
            test()
                .file(
                    "stereotypes/cycle1.json",
                    "{'id': 'Cycle1', 'label': 'C1', 'specializes': ['Cycle2']}")
                .file(
                    "stereotypes/cycle2.json",
                    "{'id': 'Cycle2', 'label': 'C2', 'specializes': ['Cycle1']}")
                .file(
                    "stereotypes/left.json",
                    "{'id': 'Left', 'label': 'L', 'properties': [{'key': 'x', 'label': 'X', 'type': 'text', 'default': 'l'}]}")
                .file(
                    "stereotypes/right.json",
                    "{'id': 'Right', 'label': 'R', 'properties': [{'key': 'x', 'label': 'X', 'type': 'text', 'default': 'r'}]}")
                .file(
                    "stereotypes/both.json",
                    "{'id': 'Both', 'label': 'B', 'specializes': ['Left', 'Right']}")
                .file(
                    "stereotypes/below-both.json",
                    "{'id': 'BelowBoth', 'label': 'BB', 'specializes': ['Both']}")
                .file(
                    "stereotypes/resolved.json",
                    "{'id': 'Resolved', 'label': 'R', 'specializes': ['Left', 'Right'], 'properties': [{'key': 'x', 'label': 'X', 'type': 'text', 'default': 'mine'}]}")
                .file(
                    "stereotypes/retyped.json",
                    "{'id': 'Retyped', 'label': 'R', 'specializes': ['Left'], 'properties': [{'key': 'x', 'label': 'X', 'type': 'integer'}]}")
                .file(
                    "stereotypes/widened.json",
                    "{'id': 'Widened', 'label': 'W', 'specializes': ['Left'], 'properties': [{'key': 'x', 'label': 'X', 'type': 'text', 'multiplicity': '0..*'}]}")
                .file(
                    "stereotypes/kind.json",
                    "{'id': 'Kind', 'label': 'K', 'properties': [{'key': 'k', 'label': 'K', 'type': {'enum': ['a', 'b']}}, {'key': 'n', 'label': 'N', 'type': 'text', 'multiplicity': '0..2'}]}")
                .file(
                    "stereotypes/more-kinds.json",
                    "{'id': 'MoreKinds', 'label': 'M', 'specializes': ['Kind'], 'properties': [{'key': 'k', 'label': 'K', 'type': {'enum': ['a', 'c']}}, {'key': 'n', 'label': 'N', 'type': 'text', 'multiplicity': '0..3'}]}")
                .file("stereotypes/x.json", "{'id': 'X', 'label': 'X'}")
                .file("stereotypes/y.json", "{'id': 'Y', 'label': 'Y'}")
                .file(
                    "stereotypes/xy.json", "{'id': 'XY', 'label': 'XY', 'specializes': ['X', 'Y']}")
                .file(
                    "stereotypes/yx.json", "{'id': 'YX', 'label': 'YX', 'specializes': ['Y', 'X']}")
                .file(
                    "stereotypes/inconsistent.json",
                    "{'id': 'Inconsistent', 'label': 'I', 'specializes': ['XY', 'YX']}")
                .file(
                    "stereotypes/orphan.json",
                    "{'id': 'Orphan', 'label': 'O', 'specializes': ['Missing']}")
                .build());
    assertNull(loaded.environment());
    var s = AT + "stereotypes/";
    assertEquals(
        List.of(
            "AMBIGUOUS_PROPERTY " + s + "both.json#/specializes",
            "INCOMPATIBLE_OVERRIDE " + s + "retyped.json#/properties/0",
            "INCOMPATIBLE_OVERRIDE " + s + "widened.json#/properties/0",
            "INCONSISTENT_HIERARCHY " + s + "inconsistent.json#/specializes",
            "INHERITANCE_CYCLE " + s + "cycle1.json#/specializes",
            "INHERITANCE_CYCLE " + s + "cycle2.json#/specializes",
            "INVALID_NARROWING " + s + "more-kinds.json#/properties/0",
            "INVALID_NARROWING " + s + "more-kinds.json#/properties/1",
            "UNKNOWN_STEREOTYPE " + s + "orphan.json#/specializes/0"),
        errors(loaded.problems()).stream().sorted().toList(),
        "BelowBoth repeats Both's ambiguity, which is reported once; Resolved resolves it");
  }

  @Test
  void connectionRolesContainmentAndOrderScopesBindToSuitableProperties() {
    var loaded =
        compile(
            test()
                .file(
                    "stereotypes/edge.json",
                    "{'id': 'Edge', 'label': 'E', 'properties': [{'key': 'label', 'label': 'L', 'type': 'text'}, {'key': 'many', 'label': 'M', 'type': {'reference': ['Model']}, 'multiplicity': '0..*'}], 'roles': [{'id': 'source', 'owner': ['Nowhere']}, {'id': 'target', 'property': 'label'}, {'id': 'ends', 'ends': 'label', 'endpoint': 'type'}], 'orderScope': {'reference': 'many'}, 'contains': [{'role': 'items', 'targets': ['Ghost']}]}")
                .file(
                    "stereotypes/both.json",
                    "{'id': 'Both', 'label': 'B', 'roles': [{'id': 'both', 'property': 'label', 'owner': ['Model']}]}")
                .build());
    var e = AT + "stereotypes/edge.json#";
    assertEquals(
        List.of(
            "INVALID_ORDER_SCOPE " + e + "/orderScope",
            "INVALID_ROLE " + AT + "stereotypes/both.json#/roles/0",
            "INVALID_ROLE " + e + "/roles/1/property",
            "INVALID_ROLE " + e + "/roles/2/ends",
            "UNKNOWN_STEREOTYPE " + e + "/contains/0/targets/0",
            "UNKNOWN_STEREOTYPE " + e + "/roles/0/owner/0"),
        errors(loaded.problems()).stream().sorted().toList());
  }

  @Test
  void sequencesAreSingleTextPropertiesWithOneNumberAndNoDefault() {
    var loaded =
        compile(
            test()
                .file(
                    "stereotypes/bad.json",
                    "{'id': 'Bad', 'label': 'B', 'properties': [{'key': 'a', 'label': 'A', 'type': 'text', 'sequence': 'R-{n}'}, {'key': 'b', 'label': 'B', 'type': 'text', 'sequence': 'R'}, {'key': 'c', 'label': 'C', 'type': 'text', 'sequence': '{n}.{n}'}, {'key': 'd', 'label': 'D', 'type': 'integer', 'sequence': '{n}'}, {'key': 'e', 'label': 'E', 'type': 'text', 'multiplicity': '0..*', 'sequence': '{n}'}, {'key': 'f', 'label': 'F', 'type': 'text', 'default': '', 'sequence': '{n}'}]}")
                .build());
    var b = AT + "stereotypes/bad.json#";
    assertEquals(
        List.of(
            "INVALID_DEFINITION " + b + "/properties/1/sequence",
            "INVALID_DEFINITION " + b + "/properties/2/sequence",
            "INVALID_DEFINITION " + b + "/properties/3/sequence",
            "INVALID_DEFINITION " + b + "/properties/4/sequence",
            "INVALID_DEFINITION " + b + "/properties/5/sequence"),
        errors(loaded.problems()).stream().sorted().toList());
  }

  @Test
  void definitionShapesAreCheckedStrictlyAtTheirPointer() {
    var loaded =
        compile(
            test()
                .file(
                    "stereotypes/bad.json",
                    "{'id': 'Bad', 'label': 'B', 'colour': 'red', 'properties': [{'key': 'Name', 'label': 'N', 'type': 'string'}, {'key': 'n', 'label': 'N', 'type': 'integer', 'multiplicity': '2..1'}, {'key': 'd', 'label': 'D', 'type': 'decimal', 'default': 'one'}, {'label': 'no key', 'type': 'text'}, {'key': 'r', 'label': 'R', 'type': {'reference': ['Model']}, 'default': 'x'}, {'key': 'h', 'label': 'H', 'type': 'text', 'hint': 'colour-picker'}]}")
                .build());
    var b = AT + "stereotypes/bad.json#";
    assertEquals(
        List.of(
            "INVALID_DEFAULT " + b + "/properties/2/default",
            "INVALID_DEFAULT " + b + "/properties/4/default",
            "INVALID_ID " + b + "/properties/0/key",
            "INVALID_MULTIPLICITY " + b + "/properties/1/multiplicity",
            "MISSING_KEY " + b + "/properties/3/key",
            "UNKNOWN_KEY " + b + "/colour",
            "UNKNOWN_TYPE " + b + "/properties/0/type"),
        errors(loaded.problems()).stream().sorted().toList());
    assertTrue(
        codes(loaded.problems()).contains("UNKNOWN_EDITOR_HINT " + b + "/properties/5/hint"));
  }

  @Test
  void notationTemplatesRolesAndAssetsAreChecked() {
    var loaded =
        compile(
            test()
                .file(
                    "stereotypes/node.json",
                    "{'id': 'Node', 'label': 'N', 'properties': [{'key': 'name', 'label': 'N', 'type': 'text'}, {'key': 'one', 'label': 'O', 'type': 'text'}]}")
                .file(
                    "stereotypes/link.json",
                    "{'id': 'Link', 'label': 'L', 'properties': [{'key': 'to', 'label': 'T', 'type': {'reference': ['Node']}}], 'roles': [{'id': 'from', 'owner': ['Node']}, {'id': 'to', 'property': 'to'}]}")
                .file(
                    "notation/node.json",
                    "{'id': 'Node.box', 'for': 'Node', 'kind': 'node', 'symbol': 'assets/missing.svg', 'text': [{'template': '{name} {colour}'}, {'template': '{unclosed'}], 'compartments': [{'id': 'c', 'property': 'one', 'template': '{value}'}], 'style': {'fill': 'red'}}")
                .file(
                    "notation/node-line.json", "{'id': 'Node.line', 'for': 'Node', 'kind': 'edge'}")
                .file(
                    "notation/link.json",
                    "{'id': 'Link.line', 'for': 'Link', 'kind': 'edge', 'source': 'from', 'target': 'nowhere', 'targetEnd': 'harpoon'}")
                .file(
                    "notation/link2.json",
                    "{'id': 'Link.line2', 'for': 'Link', 'kind': 'edge', 'target': 'nowhere'}")
                .build());
    var n = AT + "notation/";
    assertEquals(
        List.of(
            "INVALID_DEFINITION " + n + "link.json#/targetEnd",
            "INVALID_NOTATION " + n + "node-line.json#/for",
            "INVALID_NOTATION " + n + "node.json#/style/fill",
            "UNKNOWN_ROLE " + n + "link2.json#/target"),
        errors(loaded.problems()).stream().sorted().toList(),
        "files with shape errors stop at reading; the rest is checked by the compiler");

    loaded =
        compile(
            test()
                .file(
                    "stereotypes/node.json",
                    "{'id': 'Node', 'label': 'N', 'properties': [{'key': 'name', 'label': 'N', 'type': 'text'}, {'key': 'one', 'label': 'O', 'type': 'text'}]}")
                .file(
                    "notation/node.json",
                    "{'id': 'Node.box', 'for': 'Node', 'kind': 'node', 'symbol': 'assets/missing.svg', 'text': [{'template': '{name} {colour}'}, {'template': '{unclosed'}], 'compartments': [{'id': 'c', 'property': 'one', 'template': '{value}'}]}")
                .file(
                    "notation/node-line.json", "{'id': 'Node.line', 'for': 'Node', 'kind': 'edge'}")
                .build());
    assertEquals(
        List.of(
            "INVALID_NOTATION " + n + "node-line.json#/for",
            "INVALID_NOTATION " + n + "node.json#/compartments/0/property",
            "INVALID_TEMPLATE " + n + "node.json#/text/1/template",
            "UNKNOWN_ASSET " + n + "node.json#/symbol",
            "UNKNOWN_PROPERTY " + n + "node.json#/text/0/template"),
        errors(loaded.problems()).stream().sorted().toList());
  }

  @Test
  void textViewsNameADeclaredNotationAndAreNotDrawn() {
    var ok =
        compile(
            Capabilities.of(new ProfileManifest.CapabilityRef("com.example.text", 1)),
            test()
                .capability("com.example.text", 1)
                .model()
                .file(
                    "diagrams/t.json",
                    "{'id': 'Text', 'label': 'Text', 'owners': ['Model'], 'kind': 'text',"
                        + " 'text': {'notation': 'com.example.text'}}")
                .build());
    assertTrue(ok.ok(), () -> ok.problems().toString());
    var type = ok.environment().diagramTypes().iterator().next();
    assertTrue(type.isText());
    assertFalse(type.graphical());
    assertEquals("com.example.text", type.text().notation());

    var bad =
        compile(
            test()
                .model()
                .file(
                    "diagrams/t.json",
                    "{'id': 'Text', 'label': 'Text', 'owners': ['Model'], 'kind': 'text',"
                        + " 'text': {'notation': 'com.example.text'}, 'layout': 'free'}")
                .file(
                    "diagrams/u.json",
                    "{'id': 'Untyped', 'label': 'U', 'owners': ['Model'], 'kind': 'text'}")
                .file(
                    "diagrams/v.json",
                    "{'id': 'Undeclared', 'label': 'V', 'owners': ['Model'], 'kind': 'text',"
                        + " 'text': {'notation': 'com.example.text'}}")
                .build());
    assertEquals(
        List.of("INVALID_DEFINITION", "MISSING_KEY", "UNDECLARED_CAPABILITY"),
        bad.problems().stream().map(d -> d.code()).sorted().toList());
  }

  @Test
  void diagramTypesRecipesAndPalettesAreChecked() {
    var loaded =
        compile(
            test()
                .file(
                    "stereotypes/model.json",
                    "{'id': 'Model', 'label': 'M', 'contains': [{'role': 'nodes', 'targets': ['Node']}]}")
                .file("stereotypes/abstract.json", "{'id': 'Base', 'label': 'B', 'abstract': true}")
                .file(
                    "stereotypes/node.json",
                    "{'id': 'Node', 'label': 'N', 'specializes': ['Base'], 'properties': [{'key': 'name', 'label': 'N', 'type': 'text'}, {'key': 'peer', 'label': 'P', 'type': {'reference': ['Node']}}, {'key': 'size', 'label': 'S', 'type': 'integer'}]}")
                .file("stereotypes/other.json", "{'id': 'Other', 'label': 'O'}")
                .file("notation/node.json", "{'id': 'Node.box', 'for': 'Node', 'kind': 'node'}")
                .file("notation/other.json", "{'id': 'Other.box', 'for': 'Other', 'kind': 'node'}")
                .file(
                    "diagrams/d.json",
                    "{'id': 'D', 'label': 'D', 'owners': ['Model'], 'presentations': ['Node.box', 'Missing.box'], 'layout': 'org.architect.layout.lanes',"
                        + " 'palette': [{'label': 'G', 'tools': [{'id': 't', 'label': 'T', 'recipe': 'ok'}, {'id': 't', 'label': 'T2', 'recipe': 'nope'}]}],"
                        + " 'nesting': [{'parent': 'Node', 'child': 'Node', 'ownsChild': true}],"
                        + " 'recipes': ["
                        + "  {'id': 'ok', 'label': 'OK', 'inputs': [{'id': 'owner', 'label': 'O', 'targets': ['Model']}, {'id': 'other', 'label': 'X', 'targets': ['Other']}],"
                        + "   'steps': [{'create': 'Node', 'as': 'n', 'owner': {'$input': 'owner'}, 'set': {'name': 'n', 'size': 3}}, {'create': 'Node', 'as': 'm', 'owner': {'$input': 'owner'}, 'set': {'peer': {'$step': 'n'}}}, {'place': 'n', 'presentation': 'Node.box'}]},"
                        + "  {'id': 'bad', 'label': 'Bad', 'inputs': [{'id': 'owner', 'label': 'O', 'targets': ['Other']}, {'id': 'other', 'label': 'X', 'targets': ['Other']}],"
                        + "   'steps': ["
                        + "    {'create': 'Base', 'as': 'b', 'owner': {'$input': 'owner'}},"
                        + "    {'create': 'Node', 'as': 'n', 'owner': {'$input': 'ghost'},"
                        + "     'set': {'name': {'$input': 'other'}, 'peer': {'$input': 'other'}, 'size': 'big', 'colour': 1}},"
                        + "    {'create': 'Node', 'as': 'm', 'set': {'peer': '0b1e5c46-1f7a-4bd2-9a39-8e1f2a3c4d5e'}},"
                        + "    {'place': 'n', 'presentation': 'Other.box'},"
                        + "    {'place': 'm', 'presentation': 'Node.box'},"
                        + "    {'place': 'ghost', 'presentation': 'Node.box'}]}]}")
                .build());
    var d = AT + "diagrams/d.json#";
    var r = d + "/recipes/1/steps/";
    assertEquals(
        List.of(
            "ABSTRACT_STEREOTYPE " + r + "0/create",
            "DUPLICATE_ID " + d + "/palette/0/tools/1/id",
            "INVALID_RECIPE " + r + "0/owner",
            "INVALID_RECIPE " + r + "2/owner",
            "INVALID_RECIPE " + r + "2/set/peer",
            "INVALID_RECIPE " + r + "3/presentation",
            "INVALID_RECIPE " + r + "5/place",
            "INVALID_VALUE " + r + "1/set/size",
            "NESTING_NOT_CONTAINED " + d + "/nesting/0",
            "TYPE_MISMATCH " + r + "1/set/name",
            "TYPE_MISMATCH " + r + "1/set/peer",
            "UNDECLARED_CAPABILITY " + d + "/layout",
            "UNKNOWN_PRESENTATION " + d + "/presentations/1",
            "UNKNOWN_PROPERTY " + r + "1/set/colour",
            "UNKNOWN_RECIPE " + d + "/palette/0/tools/1/recipe",
            "UNKNOWN_RECIPE_INPUT " + r + "1/owner"),
        errors(loaded.problems()).stream().sorted().toList());
  }

  private static Pkg views() {
    return test()
        .file(
            "stereotypes/pkg.json",
            "{'id':'Pkg','label':'Package','contains':[{'role':'elements','targets':['Req','Part']}]}")
        .file(
            "stereotypes/req.json",
            "{'id':'Req','label':'Req','properties':[{'key':'name','label':'Name','type':'text'},{'key':'text','label':'Text','type':'text'}]}")
        .file(
            "stereotypes/part.json",
            "{'id':'Part','label':'Part','properties':[{'key':'name','label':'Name','type':'text'}]}")
        .file(
            "stereotypes/satisfies.json",
            "{'id':'Satisfies','label':'Satisfies','properties':[{'key':'supplier','label':'Req','type':{'reference':['Req']},'multiplicity':'1'}],'roles':[{'id':'client','owner':['Part']},{'id':'supplier','property':'supplier'}]}");
  }

  @Test
  void tablesAndMatricesAreCheckedAgainstTheirTypesAndRelationships() {
    var valid =
        compile(
            views()
                .file(
                    "diagrams/t.json",
                    "{'id':'T','label':'Requirements','kind':'table','owners':['Pkg'],'table':{'rowTypes':['Req'],'recursive':true,'columns':[{'id':'name','label':'Name','property':'name'},{'id':'by','label':'Satisfied by','related':'Satisfies','direction':'incoming'},{'id':'notes','label':'Notes','custom':true}]}}")
                .file(
                    "diagrams/m.json",
                    "{'id':'M','label':'Satisfy','kind':'matrix','owners':['Pkg'],'matrix':{'rowTypes':['Part'],'columnTypes':['Req'],'relationships':['Satisfies']}}")
                .build());
    assertTrue(valid.ok(), () -> valid.problems().toString());
    var t =
        valid
            .environment()
            .diagramType(dev.architect.model.generic.DiagramTypeId.parse(T + ":T"))
            .orElseThrow();
    assertFalse(t.graphical());
    assertTrue(t.isTable());
    assertEquals(3, t.table().columns().size());
    assertInstanceOf(DiagramType.Column.Related.class, t.table().columns().get(1));
    assertFalse(((DiagramType.Column.Related) t.table().columns().get(1)).outgoing());
    assertTrue(
        valid
            .environment()
            .diagramType(dev.architect.model.generic.DiagramTypeId.parse(T + ":M"))
            .orElseThrow()
            .isMatrix());

    var t2 = AT + "diagrams/t.json#";
    var m2 = AT + "diagrams/m.json#";
    var invalid =
        compile(
            views()
                .file(
                    "diagrams/t.json",
                    "{'id':'T','label':'T','kind':'table','owners':['Pkg'],'palette':[],'table':{'rowTypes':['Req'],'columns':[{'id':'d','label':'D','property':'name','custom':true}]}}")
                .file("diagrams/k.json", "{'id':'K','label':'K','kind':'chart','owners':['Pkg']}")
                .build());
    assertEquals(
        List.of(
            "INVALID_DEFINITION " + AT + "diagrams/k.json#/kind",
            "INVALID_DEFINITION " + t2 + "/palette",
            "INVALID_DEFINITION " + t2 + "/table/columns/0"),
        errors(invalid.problems()).stream().sorted().toList(),
        "a view is not drawn, and a column has one source");

    var crossChecked =
        compile(
            views()
                .file(
                    "diagrams/t.json",
                    "{'id':'T','label':'T','kind':'table','owners':['Pkg'],'table':{'rowTypes':['Req'],'columns':[{'id':'a','label':'A','property':'missing'},{'id':'a','label':'A2','custom':true},{'id':'b','label':'B','related':'Part'},{'id':'c','label':'C','related':'Satisfies'}]}}")
                .file(
                    "diagrams/m.json",
                    "{'id':'M','label':'M','kind':'matrix','owners':['Pkg'],'matrix':{'rowTypes':['Req'],'columnTypes':['Part'],'relationships':['Satisfies']}}")
                .build());
    assertEquals(
        List.of(
            "DUPLICATE_COLUMN " + t2 + "/table/columns/1/id",
            "NOT_A_RELATIONSHIP " + t2 + "/table/columns/2/related",
            "ROLE_TARGET " + m2 + "/matrix/relationships/0",
            "ROLE_TARGET " + m2 + "/matrix/relationships/0",
            "ROLE_TARGET " + t2 + "/table/columns/3",
            "UNKNOWN_PROPERTY " + t2 + "/table/columns/0/property"),
        errors(crossChecked.problems()).stream().sorted().toList(),
        "Satisfies goes from a Part to a Req, so Req rows cannot be its source");
  }

  @Test
  void aRepeatingInputIsUsedOnlyThroughEach() {
    var model =
        "{'id': 'Model', 'label': 'M', 'contains': [{'role': 'nodes', 'targets': ['Node']}]}";
    var node =
        "{'id': 'Node', 'label': 'N', 'properties': [{'key': 'peer', 'label': 'P', 'type': {'reference': ['Node']}}, {'key': 'peers', 'label': 'Ps', 'type': {'reference': ['Node']}, 'multiplicity': '0..*'}]}";
    var loaded =
        compile(
            test()
                .file("stereotypes/model.json", model)
                .file("stereotypes/node.json", node)
                .file("notation/node.json", "{'id': 'Node.box', 'for': 'Node', 'kind': 'node'}")
                .file(
                    "diagrams/d.json",
                    "{'id': 'D', 'label': 'D', 'owners': ['Model'], 'presentations': ['Node.box'],"
                        + " 'recipes': ["
                        + "  {'id': 'fan', 'label': 'Fan', 'inputs': [{'id': 'owner', 'label': 'O', 'targets': ['Model']}, {'id': 'others', 'label': 'X', 'targets': ['Node'], 'min': 2, 'max': '*'}],"
                        + "   'steps': [{'create': 'Node', 'as': 'n', 'owner': {'$input': 'owner'}, 'set': {'peers': [{'$each': 'others', 'value': {'$input': 'others'}}]}}]},"
                        + "  {'id': 'bad', 'label': 'Bad', 'inputs': [{'id': 'owner', 'label': 'O', 'targets': ['Model']}, {'id': 'others', 'label': 'X', 'targets': ['Node'], 'max': 4}, {'id': 'where', 'label': 'W', 'targets': ['Model'], 'context': true, 'max': 3}],"
                        + "   'steps': ["
                        + "    {'create': 'Node', 'as': 'a', 'owner': {'$input': 'others'}},"
                        + "    {'create': 'Node', 'as': 'b', 'owner': {'$input': 'owner'}, 'set': {'peer': {'$input': 'others'}}},"
                        + "    {'create': 'Node', 'as': 'c', 'owner': {'$input': 'owner'}, 'set': {'peers': [{'$each': 'owner', 'value': {'$input': 'owner'}}]}}]}]}")
                .build());
    var d = AT + "diagrams/d.json#/recipes/1";
    assertEquals(
        List.of(
            "INVALID_RECIPE " + d + "/inputs/2/context",
            // A repeating owner, and a Node, which cannot own a Node.
            "INVALID_RECIPE " + d + "/steps/0/owner",
            "INVALID_RECIPE " + d + "/steps/0/owner",
            "INVALID_RECIPE " + d + "/steps/1/set/peer",
            "INVALID_RECIPE " + d + "/steps/2/set/peers",
            "TYPE_MISMATCH " + d + "/steps/2/set/peers"),
        errors(loaded.problems()).stream().sorted().toList());
    var fan = errors(loaded.problems()).stream().filter(e -> e.contains("/recipes/0/")).toList();
    assertEquals(List.of(), fan, "a repeating input inside $each is valid");

    var counts =
        compile(
            test()
                .file("stereotypes/model.json", model)
                .file("stereotypes/node.json", node)
                .file("notation/node.json", "{'id': 'Node.box', 'for': 'Node', 'kind': 'node'}")
                .file(
                    "diagrams/d.json",
                    "{'id': 'D', 'label': 'D', 'owners': ['Model'], 'presentations': ['Node.box'],"
                        + " 'recipes': [{'id': 'r', 'label': 'R', 'inputs': [{'id': 'a', 'label': 'A', 'targets': ['Node'], 'min': 3, 'max': 2}, {'id': 'b', 'label': 'B', 'targets': ['Node'], 'max': 'many'}],"
                        + "   'steps': [{'create': 'Node', 'as': 'n', 'owner': {'$input': 'a'}}]}]}")
                .build());
    var r = AT + "diagrams/d.json#/recipes/0/inputs/";
    assertTrue(
        errors(counts.problems())
            .containsAll(
                List.of("INVALID_RECIPE " + r + "0/max", "INVALID_DEFINITION " + r + "1/max")),
        errors(counts.problems()).toString());
  }

  @Test
  void rulesAreCheckedStaticallyAndBounded() {
    var huge = new StringBuilder("{'and': [");
    for (int i = 0; i < DefinitionReader.MAX_RULE_NODES; i++)
      huge.append(i == 0 ? "" : ", ").append("true");
    huge.append("]}");
    var loaded =
        compile(
            test()
                .file(
                    "stereotypes/node.json",
                    "{'id': 'Node', 'label': 'N', 'properties': [{'key': 'name', 'label': 'N', 'type': 'text'}]}")
                .file(
                    "rules/vars.json",
                    "{'code': 'VARS', 'category': 'semantic', 'severity': 'warning', 'targets': ['Node'], 'message': '{name} {nope}', 'fields': ['nope'], 'rule': {'all': {'children': {'var': 'self'}}, 'as': 'c', 'satisfies': {'and': [{'present': {'prop': 'name', 'of': {'var': 'x'}}}, {'present': {'prop': 'colour'}}, {'present': {'follow': 'name'}}, {'isA': 'Ghost'}]}}}")
                .file(
                    "rules/huge.json",
                    "{'code': 'HUGE', 'category': 'semantic', 'severity': 'warning', 'targets': ['Node'], 'message': 'x', 'rule': "
                        + huge
                        + "}")
                .file(
                    "rules/shape.json",
                    "{'code': 'SHAPE', 'category': 'semantic', 'severity': 'warning', 'targets': ['Node'], 'message': 'x', 'rule': {'eq': [1], 'colour': 2}}")
                .file(
                    "rules/builtin.json",
                    "{'code': 'MISSING_VALUE', 'category': 'structural', 'severity': 'error', 'targets': ['Node'], 'message': 'x', 'rule': true}")
                .file(
                    "rules/dup.json",
                    "{'code': 'VARS', 'category': 'structural', 'severity': 'error', 'targets': ['Node'], 'message': 'x', 'capability': 'org.architect.uml.ocl'}")
                .build());
    var rule = AT + "rules/";
    assertEquals(
        List.of(
            "DUPLICATE_ID " + rule + "vars.json#/code",
            "INVALID_RULE " + rule + "shape.json#/rule/eq",
            "RESERVED_CODE " + rule + "builtin.json#/code",
            "RULE_TOO_COMPLEX " + rule + "huge.json#/rule",
            "UNBOUND_VARIABLE " + rule + "vars.json#/rule/satisfies/and/0/present/of/var",
            "UNDECLARED_CAPABILITY " + rule + "dup.json#/capability",
            "UNKNOWN_KEY " + rule + "shape.json#/rule/colour",
            "UNKNOWN_PROPERTY " + rule + "vars.json#/fields/0",
            "UNKNOWN_PROPERTY " + rule + "vars.json#/message",
            "UNKNOWN_PROPERTY " + rule + "vars.json#/rule/satisfies/and/1/present/prop",
            "UNKNOWN_PROPERTY " + rule + "vars.json#/rule/satisfies/and/2/present/follow",
            "UNKNOWN_STEREOTYPE " + rule + "vars.json#/rule/satisfies/and/3/isA"),
        errors(loaded.problems()).stream().sorted().toList());
  }

  @Test
  void capabilitiesMustBeInstalledInTheDeclaredVersion() {
    var pkg =
        test()
            .capability("org.architect.layout.lanes", 2)
            .capability("org.architect.unknown", 1)
            .file(
                "stereotypes/model.json",
                "{'id': 'Model', 'label': 'M', 'contains': [{'role': 'nodes', 'targets': ['Node']}]}")
            .file("stereotypes/node.json", "{'id': 'Node', 'label': 'N'}")
            .file(
                "diagrams/d.json",
                "{'id': 'D', 'label': 'D', 'layout': 'org.architect.layout.lanes'}")
            .file(
                "rules/r.json",
                "{'code': 'R', 'category': 'semantic', 'severity': 'warning', 'targets': ['Node'], 'message': 'x', 'capability': 'org.architect.unknown'}")
            .build();
    var installed =
        Capabilities.of(new ProfileManifest.CapabilityRef("org.architect.layout.lanes", 1));
    var m = AT + ProfileManifest.FILE + "#/capabilities/";
    assertEquals(
        List.of("CAPABILITY_VERSION " + m + "0", "UNSUPPORTED_CAPABILITY " + m + "1"),
        errors(compile(installed, pkg).problems()));
    var lanes = new ProfileManifest.CapabilityRef("org.architect.layout.lanes", 2);
    // A layout capability installed without a layout service fails to compile, not to draw.
    var withoutLayout =
        Capabilities.of(lanes, new ProfileManifest.CapabilityRef("org.architect.unknown", 1));
    assertEquals(
        List.of("UNSUPPORTED_CAPABILITY " + AT + "diagrams/d.json#/layout"),
        errors(compile(withoutLayout, pkg).problems()));
    LayoutService layout = new LayoutService() {};
    var both = withoutLayout.toBuilder().register(lanes, LayoutService.class, layout).build();
    var env = compile(both, pkg).environment();
    assertNotNull(env);
    assertEquals(2, env.lock().capabilities().size(), "the lock pins capability versions");

    // A capability constraint without an installed implementation is reported, never skipped.
    var m2 = new Model(env);
    var root = m2.add(T + ":Model", null, Map.of());
    var node = m2.add(T + ":Node", root, Map.of());
    assertEquals(List.of("CAPABILITY_UNAVAILABLE "), findings(m2.check(node)));
    // An environment compiled with an implementation of the capability runs it.
    var implemented =
        compile(
                Capabilities.builder()
                    .register(lanes, LayoutService.class, layout)
                    .build()
                    .with(
                        new ProfileManifest.CapabilityRef("org.architect.unknown", 1),
                        (ConstraintCheck) (e, model, item, c) -> List.of()),
                pkg)
            .environment();
    var m3 = new Model(implemented);
    var root3 = m3.add(T + ":Model", null, Map.of());
    var node3 = m3.add(T + ":Node", root3, Map.of());
    assertEquals(List.of(), new Validation(implemented).check(m3.lookup(), node3));
  }

  /** One version of a capability per closure: an environment resolves services by ID. */
  @Test
  void aClosureRequiringTwoVersionsOfOneCapabilityDoesNotCompile() {
    var base = new Pkg("com.example.base").model().capability("org.architect.unknown", 1).build();
    var derived =
        new Pkg("com.example.derived")
            .root("com.example.base:Model")
            .dependsOn("com.example.base", "1.0.0")
            .capability("org.architect.unknown", 2)
            .build();
    var installed =
        Capabilities.of(
            new ProfileManifest.CapabilityRef("org.architect.unknown", 1),
            new ProfileManifest.CapabilityRef("org.architect.unknown", 2));
    var problems = errors(compile(installed, derived, base).problems());
    assertEquals(1, problems.size(), problems.toString());
    assertTrue(
        problems.getFirst().startsWith("CAPABILITY_VERSION com.example.derived"),
        problems.toString());
  }

  /** Registration is checked: a second service under one key is a mistake, not an override. */
  @Test
  void aServiceRegisteredTwiceOrOfTheWrongTypeIsRejected() {
    var ref = new ProfileManifest.CapabilityRef("org.architect.unknown", 1);
    ConstraintCheck check = (e, model, item, c) -> List.of();
    var builder = Capabilities.builder().register(ref, ConstraintCheck.class, check);
    var twice =
        assertThrows(
            IllegalArgumentException.class,
            () -> builder.register(ref, ConstraintCheck.class, check));
    assertEquals(
        "Two services registered for org.architect.unknown/1 as ConstraintCheck",
        twice.getMessage());
    @SuppressWarnings({"unchecked", "rawtypes"})
    Class<Object> wrong = (Class) Derivation.class;
    assertThrows(IllegalArgumentException.class, () -> builder.register(ref, wrong, check));
    // A language built on another replaces a service deliberately.
    ConstraintCheck other = (e, model, item, c) -> List.of();
    var replaced = builder.replace(ref, ConstraintCheck.class, other).build();
    assertSame(other, replaced.find(ref, ConstraintCheck.class).orElseThrow());
  }

  @Test
  void theRootStereotypeIsConcreteAndNotAConnection() {
    var loaded =
        compile(
            new Pkg(T)
                .root("Link")
                .file("stereotypes/node.json", "{'id': 'Node', 'label': 'N'}")
                .file(
                    "stereotypes/link.json",
                    "{'id': 'Link', 'label': 'L', 'properties': [{'key': 'to', 'label': 'T', 'type': {'reference': ['Node']}}], 'roles': [{'id': 'from', 'owner': ['Node']}, {'id': 'to', 'property': 'to'}]}")
                .build());
    assertEquals(
        List.of("ROOT_STEREOTYPE " + AT + "profile.json#/rootStereotype"),
        errors(loaded.problems()));
    assertEquals(
        List.of("UNKNOWN_STEREOTYPE " + AT + "profile.json#/rootStereotype"),
        errors(compile(new Pkg(T).root("Nothing").build()).problems()));
  }

  @Test
  void identitiesStayInTheirNamespace() {
    var loaded =
        compile(
            test()
                .file("stereotypes/foreign.json", "{'id': 'org.other:Thing', 'label': 'T'}")
                .file("stereotypes/twice.json", "{'id': 'Model', 'label': 'Again'}")
                .build());
    assertEquals(
        List.of(
            "DUPLICATE_ID " + AT + "stereotypes/twice.json#/id",
            "FOREIGN_NAMESPACE " + AT + "stereotypes/foreign.json#/id"),
        errors(loaded.problems()).stream().sorted().toList());
  }

  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.ValueSource(ints = {1, 2})
  void theReaderAndThePublishedSchemaAcceptTheSameKeys(int version) throws Exception {
    assertTrue(version <= ProfileManifest.SCHEMA_VERSION);
    try (var in =
        getClass()
            .getResourceAsStream(
                "/dev/architect/profiles/profile-definition-" + version + ".schema.json")) {
      assertNotNull(in, "the schema is published with the module");
      var schema =
          (dev.architect.model.json.JsonValue.JsonObject)
              dev.architect.model.json.StrictJson.parse(
                  new String(in.readAllBytes(), StandardCharsets.UTF_8));
      var defs = (dev.architect.model.json.JsonValue.JsonObject) schema.members().get("$defs");
      var manifest = (dev.architect.model.json.JsonValue.JsonObject) defs.members().get("manifest");
      var schemaVersion =
          ((dev.architect.model.json.JsonValue.JsonObject) manifest.members().get("properties"))
              .members()
              .get("schemaVersion");
      assertEquals(
          String.valueOf(version),
          ((dev.architect.model.json.JsonValue.JsonNumber)
                  ((dev.architect.model.json.JsonValue.JsonObject) schemaVersion)
                      .members()
                      .get("const"))
              .lexeme());
      for (var e : DefinitionReader.keys(version).entrySet()) {
        var def = (dev.architect.model.json.JsonValue.JsonObject) defs.members().get(e.getKey());
        assertNotNull(def, "schema $defs." + e.getKey());
        var props = (dev.architect.model.json.JsonValue.JsonObject) def.members().get("properties");
        var keys = new TreeSet<>(props.members().keySet());
        keys.remove("$schema");
        assertEquals(new TreeSet<>(e.getValue()), keys, e.getKey());
      }
      for (var op : DefinitionReader.operators(version).entrySet()) {
        var def =
            (dev.architect.model.json.JsonValue.JsonObject) defs.members().get("op-" + op.getKey());
        assertNotNull(def, "schema $defs.op-" + op.getKey());
        var props = (dev.architect.model.json.JsonValue.JsonObject) def.members().get("properties");
        var keys = new TreeSet<>(op.getValue());
        keys.add(op.getKey());
        assertEquals(keys, new TreeSet<>(props.members().keySet()), op.getKey());
      }
      for (var name : defs.members().keySet())
        if (name.startsWith("op-"))
          assertTrue(
              DefinitionReader.operators(version).containsKey(name.substring(3)),
              "the reader accepts schema $defs." + name);
    }
  }
}
