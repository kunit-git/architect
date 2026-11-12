package dev.architect.interchange.uml;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Fault injection establishes that the metamodel checks actually reject incorrect documents. */
class XmiSchemaNegativeTest {
  static String document(String content) {
    return """
        <xmi:XMI xmlns:xmi="http://www.omg.org/spec/XMI/20131001"
                 xmlns:uml="http://www.omg.org/spec/UML/20161101">
          <uml:Model xmi:id="model" name="Test">%s</uml:Model>
        </xmi:XMI>
        """
        .formatted(content);
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
      <packagedElement xmi:type="uml:DoesNotExist" xmi:id="a"/> | unknown xmi:type
      <packagedElement xmi:type="uml:Classifier" xmi:id="a"/> | is abstract
      <packagedElement xmi:type="uml:Class" xmi:id="a" typo="x"/> | has no property typo
      <packagedElement xmi:type="uml:Class" xmi:id="a" isAbstract="yes"/> | is no Boolean
      <packagedElement xmi:type="uml:Class" xmi:id="a" visibility="secret"/> | is no literal
      <packagedElement xmi:type="uml:Class" xmi:id="a" owner="model"/> | is derived and not written
      <packagedElement xmi:type="uml:Class" xmi:id="a"><ownedOperation xmi:id="op" ownedParameter="missing"/></packagedElement> | composite ownedParameter written as an attribute
      <packagedElement xmi:type="uml:Class" xmi:id="a"><generalization xmi:id="g" general="missing"/></packagedElement> | which is not in the document
      <packagedElement xmi:type="uml:Class" xmi:id="a"><ownedAttribute xmi:id="p" type="model"/></packagedElement> | type cannot name a Model
      <packagedElement xmi:type="uml:Class" xmi:id="a"/><packagedElement xmi:type="uml:Class" xmi:id="a"/> | duplicate xmi:id
      <packagedElement xmi:type="uml:Class" xmi:id="a"><ownedAttribute xmi:type="uml:Package" xmi:id="p"/></packagedElement> | cannot be a Property
      <packagedElement xmi:type="uml:Class" xmi:id="a"><ownedAttribute xmi:id="p" type="a a"/></packagedElement> | 2 values of type
      <packagedElement xmi:type="uml:Class" xmi:id="a"><ownedAttribute xmi:id="p"><type href="http://www.omg.org/spec/UML/20161101/PrimitiveTypes.xmi#Missing"/></ownedAttribute></packagedElement> | names nothing
      <packagedElement xmi:type="uml:Class" xmi:id="a"><ownedAttribute xmi:id="p"><type href="http://unknown.example/types#String"/></ownedAttribute></packagedElement> | unknown document
      <packagedElement xmi:type="uml:Class" xmi:id="a"><generalization xmi:id="g"><general href="http://www.omg.org/spec/UML/20161101/UML.xmi#NamedElement-name"/></generalization></packagedElement> | cannot name an external Property
      """)
  void rejectsInvalidSerialization(String content, String expected) throws Exception {
    var result = XmiSchemaTest.schema().validate(document(content));
    assertTrue(result.problems().stream().anyMatch(p -> p.contains(expected)), result.toString());
  }

  @Test
  void completeFixturesRequireLowerBoundsButDraftsRemainReadable() throws Exception {
    var xml = document("<packagedElement xmi:type=\"uml:Association\" xmi:id=\"a\"/>");
    var result = XmiSchemaTest.schema().validate(xml);
    assertEquals(List.of(), result.problems());
    assertTrue(result.incomplete().stream().anyMatch(p -> p.contains("needs memberEnd")));
    assertThrows(AssertionError.class, () -> XmiSchemaTest.assertComplete("draft", xml));
  }

  @Test
  void validLocalAndExternalReferencesAreAccepted() throws Exception {
    XmiSchemaTest.assertComplete(
        "valid",
        document(
            """
        <packagedElement xmi:type="uml:Class" xmi:id="a" name="A">
          <ownedAttribute xmi:id="p" name="value">
            <type href="http://www.omg.org/spec/UML/20161101/PrimitiveTypes.xmi#String"/>
          </ownedAttribute>
        </packagedElement>
        """));
  }

  @Test
  void documentProfilesDoNotLeakAndCannotInventBaseProperties() throws Exception {
    var schema = XmiSchemaTest.schema();
    var profile =
        """
        <packagedElement xmi:type="uml:Profile" xmi:id="p" name="P" URI="urn:test:profile">
          <packagedElement xmi:type="uml:Stereotype" xmi:id="s" name="Mark">
            <ownedAttribute xmi:id="base" name="base_Class">
              <type xmi:type="uml:Class" href="http://www.omg.org/spec/UML/20161101/UML.xmi#Class"/>
            </ownedAttribute>
          </packagedElement>
        </packagedElement>
        <packagedElement xmi:type="uml:Class" xmi:id="c"/>
        """;
    var application = "<p:Mark xmlns:p=\"urn:test:profile\" xmi:id=\"app\" base_Class=\"c\"/>";
    var xml = document(profile).replace("</xmi:XMI>", application + "</xmi:XMI>");
    assertEquals(List.of(), schema.validate(xml).problems());
    assertTrue(
        schema.validate(xml.replace("base_Class=\"c\"", "base_Unicorn=\"c\"")).problems().stream()
            .anyMatch(p -> p.contains("has no property base_Unicorn")));
    var missingDefinition = document("").replace("</xmi:XMI>", application + "</xmi:XMI>");
    assertTrue(
        schema.validate(missingDefinition).problems().stream()
            .anyMatch(p -> p.contains("unknown top-level element")));
  }

  @Test
  void diagramPropertiesAndReferencesAreChecked() throws Exception {
    var xml =
        document(
            """
        <packagedElement xmlns:umldi="http://www.omg.org/spec/UML/20161101/UMLDI"
            xmi:type="umldi:UMLClassDiagram" xmi:id="diagram">
          <ownedElement xmi:type="umldi:UMLShape" xmi:id="shape" modelElement="model">
            <bounds x="0" y="0" width="100" height="50"/>
          </ownedElement>
        </packagedElement>
        """);
    assertEquals(List.of(), XmiSchemaTest.schema().validate(xml).problems());
    assertTrue(
        XmiSchemaTest.schema()
            .validate(xml.replace("width=\"100\"", "width=\"wide\""))
            .problems()
            .stream()
            .anyMatch(p -> p.contains("is no Real")));
    assertTrue(
        XmiSchemaTest.schema()
            .validate(xml.replace("modelElement=\"model\"", "modelElement=\"missing\""))
            .problems()
            .stream()
            .anyMatch(p -> p.contains("which is not in the document")));
  }
}
