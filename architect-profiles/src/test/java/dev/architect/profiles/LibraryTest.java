package dev.architect.profiles;

import static dev.architect.profiles.Fixtures.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value.*;
import java.util.*;
import org.junit.jupiter.api.Test;

/**
 * Library content (docs/profile-definition.md {@code libraries/}): items with stable IDs decoded
 * against the compiled stereotypes, checked by the compiler and kept unchanged in models that add
 * them.
 */
class LibraryTest {
  private static final String T = "com.example.lib";
  private static final String AT = T + "@1.0.0/";
  private static final String FOLDER = "00000000-0000-4000-8000-000000000001";
  private static final String TYPE = "00000000-0000-4000-8000-000000000002";

  private static Pkg pkg(String library) {
    return new Pkg(T)
        .file(
            "stereotypes/model.json",
            "{'id':'Model','label':'Model','contains':[{'role':'folders','targets':['Folder']}]}")
        .file(
            "stereotypes/folder.json",
            "{'id':'Folder','label':'Folder','properties':[{'key':'name','label':'Name','type':'text'}],"
                + "'contains':[{'role':'types','targets':['Type']}]}")
        .file(
            "stereotypes/type.json",
            "{'id':'Type','label':'Type','properties':[{'key':'name','label':'Name','type':'text'},"
                + "{'key':'base','label':'Base','type':{'reference':['Type']}}]}")
        .file("libraries/types.json", library);
  }

  private static String item(String id, String owner, String stereotype, String properties) {
    return "{'id':'"
        + id
        + "',"
        + (owner == null ? "" : "'ownerId':'" + owner + "',")
        + "'stereotype':'"
        + T
        + ":"
        + stereotype
        + "','properties':"
        + properties
        + "}";
  }

  @Test
  void aLibraryCompilesToItemsWithStableIds() {
    var loaded =
        compile(
            pkg("{'id':'Types','label':'Types','items':["
                    + item(FOLDER, null, "Folder", "{'name':'Types'}")
                    + ","
                    + item(TYPE, FOLDER, "Type", "{'name':'Text'}")
                    + "]}")
                .build());
    assertTrue(loaded.ok(), () -> loaded.problems().toString());
    var env = loaded.environment();
    var library = env.library(T + ":Types").orElseThrow();
    assertEquals(List.of(UUID.fromString(FOLDER)), library.roots().stream().map(Item::id).toList());
    assertEquals(UUID.fromString(TYPE), library.named("Text").orElseThrow().id());
    assertEquals(library, env.libraryOf(UUID.fromString(TYPE)).orElseThrow());
  }

  @Test
  void ownersReferencesAndValuesAreChecked() {
    var loaded =
        compile(
            pkg("{'id':'Types','label':'Types','items':["
                    + item(FOLDER, null, "Folder", "{'name':'Types'}")
                    + ","
                    + item(TYPE, "00000000-0000-4000-8000-000000000009", "Type", "{'name':'A'}")
                    + ","
                    + item(
                        "00000000-0000-4000-8000-000000000003",
                        FOLDER,
                        "Type",
                        "{'name':'B','base':'00000000-0000-4000-8000-000000000008'}")
                    + ","
                    + item("00000000-0000-4000-8000-000000000004", FOLDER, "Folder", "{}")
                    + ","
                    + item("00000000-0000-4000-8000-000000000005", FOLDER, "Type", "{'extra':1}")
                    + "]}")
                .build());
    assertFalse(loaded.ok());
    assertEquals(
        List.of(
            "DANGLING_REFERENCE " + AT + "libraries/types.json#/items/2/properties/base",
            "INVALID_LIBRARY " + AT + "libraries/types.json#/items/1/ownerId",
            "INVALID_LIBRARY " + AT + "libraries/types.json#/items/4",
            "OWNER_NOT_ALLOWED " + AT + "libraries/types.json#/items/3/ownerId"),
        errors(loaded.problems()).stream().sorted().toList());
  }

  @Test
  void aModelKeepsItsCopyOfALibraryUnchanged() {
    var env =
        compile(
                pkg("{'id':'Types','label':'Types','items':["
                        + item(FOLDER, null, "Folder", "{'name':'Types'}")
                        + ","
                        + item(TYPE, FOLDER, "Type", "{'name':'Text'}")
                        + "]}")
                    .build())
            .environment();
    var model = new Model(env);
    var copy = env.libraryItem(UUID.fromString(TYPE)).orElseThrow();
    var check = new Conformance(env, model.lookup());
    assertEquals(List.of(), codes(check.check(copy)));
    var renamed =
        new Item(copy.id(), copy.ownerId(), copy.stereotype(), Map.of("name", new Text("Renamed")));
    assertEquals(List.of("LIBRARY_ITEM_CHANGED"), codes(check.check(renamed)));
    var added =
        new Item(
            UUID.randomUUID(), copy.ownerId(), copy.stereotype(), Map.of("name", new Text("Mine")));
    assertEquals(List.of("LIBRARY_ITEM_CHANGED"), codes(check.check(added)));
  }

  private static List<String> codes(List<Finding> findings) {
    return findings.stream()
        .filter(f -> f.diagnostic().code().equals("LIBRARY_ITEM_CHANGED"))
        .map(f -> f.diagnostic().code() + (f.category() == Category.STRUCTURAL ? "" : "?"))
        .toList();
  }

  @Test
  void aRecipeMayPlaceALibraryItemItsPresentationShows() {
    var library =
        "{'id':'Types','label':'Types','items':["
            + item(FOLDER, null, "Folder", "{'name':'Types'}")
            + ","
            + item(TYPE, FOLDER, "Type", "{'name':'Text'}")
            + "]}";
    var diagram =
        "{'id':'D','label':'D','owners':['Model'],'presentations':['Type.box','Folder.box'],"
            + "'palette':[{'label':'G','tools':[{'id':'t','label':'T','recipe':'text'}]}],"
            + "'recipes':["
            + "{'id':'text','label':'Text','inputs':[],'steps':[{'place':{'$item':'"
            + TYPE
            + "'},'presentation':'Type.box'}]},"
            + "{'id':'wrong','label':'W','inputs':[],'steps':[{'place':{'$item':'"
            + FOLDER
            + "'},'presentation':'Type.box'}]},"
            + "{'id':'missing','label':'M','inputs':[],'steps':[{'place':{'$item':"
            + "'00000000-0000-4000-8000-0000000000ff'},'presentation':'Type.box'}]}]}";
    var loaded =
        compile(
            pkg(library)
                .file("notation/type.json", "{'id':'Type.box','for':'Type','kind':'node'}")
                .file("notation/folder.json", "{'id':'Folder.box','for':'Folder','kind':'node'}")
                .file("diagrams/d.json", diagram)
                .build());
    var d = AT + "diagrams/d.json#/recipes/";
    assertEquals(
        List.of(
            "INVALID_RECIPE " + d + "1/steps/0/presentation",
            "INVALID_RECIPE " + d + "2/steps/0/place"),
        loaded.problems().stream().map(p -> p.code() + " " + p.path()).sorted().toList());

    var junk =
        compile(
            pkg(library)
                .file("notation/type.json", "{'id':'Type.box','for':'Type','kind':'node'}")
                .file(
                    "diagrams/d.json",
                    "{'id':'D','label':'D','owners':['Model'],'presentations':['Type.box'],"
                        + "'recipes':[{'id':'junk','label':'J','inputs':[],'steps':[{'place':"
                        + "{'$item':'x'},'presentation':'Type.box'}]}]}")
                .build());
    assertTrue(
        junk.problems().stream().anyMatch(p -> p.path().equals(d + "0/steps/0/place/$item")),
        junk.problems().toString());
  }
}
