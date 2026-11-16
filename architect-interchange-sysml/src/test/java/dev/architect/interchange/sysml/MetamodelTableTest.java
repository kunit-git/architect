package dev.architect.interchange.sysml;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;

/**
 * {@code metamodel.txt} is the pinned KerML and SysML metamodels' metaclasses, supertypes,
 * non-derived attributes and enumerations. With the standards cache present ({@code
 * scripts/standards.py fetch}) it is compared with a regeneration; {@code
 * -Darchitect.regenerateMetamodel=true} writes it.
 */
class MetamodelTableTest {
  static final String XMI = "http://www.omg.org/spec/XMI/20161101";

  static Path cache() {
    var dir = Path.of("").toAbsolutePath();
    while (dir != null && !Files.isDirectory(dir.resolve("target/standards")))
      dir = dir.getParent();
    return dir == null ? null : dir.resolve("target/standards");
  }

  static String generate(List<Path> files) throws Exception {
    var classes = new TreeMap<String, String>();
    var enums = new TreeMap<String, String>();
    for (var file : files) {
      var factory = DocumentBuilderFactory.newInstance();
      factory.setNamespaceAware(true);
      factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
      factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
      var doc =
          factory.newDocumentBuilder().parse(new ByteArrayInputStream(Files.readAllBytes(file)));
      var elements = doc.getElementsByTagName("packagedElement");
      for (int k = 0; k < elements.getLength(); k++) {
        var e = (Element) elements.item(k);
        var type = e.getAttributeNS(XMI, "type");
        if (type.equals("uml:Enumeration")) {
          var literals = new ArrayList<String>();
          for (var l : children(e, "ownedLiteral")) literals.add(l.getAttribute("name"));
          enums.put(e.getAttribute("name"), String.join(",", literals));
        }
        if (!type.equals("uml:Class")) continue;
        var supers = new ArrayList<String>();
        for (var g : children(e, "generalization"))
          for (var general : children(g, "general")) supers.add(ref(general));
        var attrs = new ArrayList<String>();
        for (var a : children(e, "ownedAttribute")) {
          if (a.getAttribute("isDerived").equals("true")) continue;
          String t = a.getAttribute("type");
          for (var te : children(a, "type")) t = ref(te);
          if (t.contains("-")) t = t.substring(t.lastIndexOf('-') + 1);
          boolean many = false;
          for (var up : children(a, "upperValue")) {
            var v = up.getAttribute("value");
            many = v.equals("*") || v.equals("-1") || (!v.isEmpty() && Integer.parseInt(v) > 1);
          }
          attrs.add(a.getAttribute("name") + ":" + t + (many ? "*" : ""));
        }
        classes.put(
            e.getAttribute("name"),
            String.join(
                "\t",
                e.getAttribute("isAbstract").equals("true") ? "1" : "0",
                String.join(",", supers),
                String.join(",", attrs)));
      }
    }
    var out =
        new StringBuilder(
            "# Generated from KerML.xmi and SysML.xmi by MetamodelTableTest; do not edit.\n");
    classes.forEach(
        (n, rest) -> out.append("class\t").append(n).append('\t').append(rest).append('\n'));
    enums.forEach((n, ls) -> out.append("enum\t").append(n).append('\t').append(ls).append('\n'));
    return out.toString();
  }

  private static List<Element> children(Element e, String name) {
    var out = new ArrayList<Element>();
    for (var n = e.getFirstChild(); n != null; n = n.getNextSibling())
      if (n instanceof Element c && c.getLocalName().equals(name)) out.add(c);
    return out;
  }

  /** The metaclass an {@code xmi:idref} or {@code href} names: its last ID segment. */
  private static String ref(Element e) {
    var id = e.getAttributeNS(XMI, "idref");
    if (id.isEmpty())
      id = e.getAttribute("href").substring(e.getAttribute("href").indexOf('#') + 1);
    return id.substring(id.lastIndexOf('-') + 1);
  }

  @Test
  void theTableIsThePinnedMetamodels() throws Exception {
    var cache = cache();
    Assumptions.assumeTrue(
        cache != null && Files.exists(cache.resolve("SysML-2.0/SysML.xmi")), "no standards cache");
    var text =
        generate(
            List.of(cache.resolve("KerML-1.0/KerML.xmi"), cache.resolve("SysML-2.0/SysML.xmi")));
    var resource =
        Path.of("src/main/resources/dev/architect/interchange/sysml/" + Metamodel.RESOURCE);
    if (Boolean.getBoolean("architect.regenerateMetamodel"))
      Files.writeString(resource, text, StandardCharsets.UTF_8);
    assertEquals(text, Files.readString(resource, StandardCharsets.UTF_8));
  }

  @Test
  void theTableAnswersInheritedAttributes() {
    var mm = Metamodel.INSTANCE;
    assertTrue(mm.isA("PartUsage", "Feature"));
    assertTrue(mm.isA("PartUsage", "Element"));
    assertEquals("String", mm.attribute("PartUsage", "declaredName").orElseThrow().type());
    assertTrue(mm.attribute("PartUsage", "isComposite").isPresent());
    assertTrue(mm.attribute("PartUsage", "ownedRelationship").orElseThrow().many());
    assertFalse(mm.isConcrete("Element"));
    assertTrue(mm.isConcrete("Subclassification"));
    assertEquals(List.of("private", "protected", "public"), mm.literals("VisibilityKind"));
  }
}
