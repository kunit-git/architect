package dev.architect.interchange.uml;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.*;
import javax.xml.XMLConstants;
import javax.xml.parsers.*;
import org.w3c.dom.*;
import org.xml.sax.*;

/**
 * A parsed XMI file: every XML element wrapped with its XMI identity, its UML metaclass and a
 * record of which attributes and children the importer used, so that whatever it did not use can be
 * reported instead of being dropped silently. Parsing refuses DTDs, so no entity is expanded and no
 * external resource is read.
 */
final class XmiDocument {
  /** A reference: a local XMI ID, or an {@code href} to another document. */
  record Ref(String idref, String href) {}

  private static final Map<String, String> DEFAULT_TYPES =
      Map.ofEntries(
          Map.entry("ownedComment", "Comment"),
          Map.entry("generalization", "Generalization"),
          Map.entry("ownedEnd", "Property"),
          Map.entry("ownedAttribute", "Property"),
          Map.entry("ownedOperation", "Operation"),
          Map.entry("ownedParameter", "Parameter"),
          Map.entry("extensionPoint", "ExtensionPoint"),
          Map.entry("include", "Include"),
          Map.entry("extend", "Extend"),
          Map.entry("packageImport", "PackageImport"),
          Map.entry("packageMerge", "PackageMerge"),
          Map.entry("interfaceRealization", "InterfaceRealization"),
          Map.entry("deployment", "Deployment"),
          Map.entry("manifestation", "Manifestation"),
          Map.entry("region", "Region"),
          Map.entry("transition", "Transition"),
          Map.entry("lifeline", "Lifeline"),
          Map.entry("message", "Message"),
          Map.entry("operand", "InteractionOperand"),
          Map.entry("trigger", "Trigger"),
          Map.entry("end", "ConnectorEnd"),
          Map.entry("ownedConnector", "Connector"),
          Map.entry("profileApplication", "ProfileApplication"),
          Map.entry("metaclassReference", "ElementImport"),
          Map.entry("ownedRule", "Constraint"),
          Map.entry("condition", "Constraint"),
          Map.entry("subpartition", "ActivityPartition"),
          Map.entry("slot", "Slot"));

  /** One XML element of the document. */
  static final class X {
    final Element dom;
    final X parent;
    final List<X> children = new ArrayList<>();
    final String id;
    final String uuid;
    final String role;
    final String metaclass;
    final Set<String> used = new HashSet<>();

    /** Imported, consumed by its parent's mapping, or already reported. */
    boolean accounted;

    /** Inside another tool's {@code xmi:Extension}: tool-specific content, not the model. */
    final boolean inToolExtension;

    X(Element dom, X parent) {
      this.dom = dom;
      this.parent = parent;
      this.inToolExtension =
          parent != null
              && (parent.inToolExtension
                  || Xmi.isXmi(parent.dom.getNamespaceURI())
                      && parent.dom.getLocalName().equals("Extension")
                      && !Xmi.EXTENDER.equals(parent.dom.getAttribute("extender")));
      this.id = xmiAttr(dom, "id");
      this.uuid = xmiAttr(dom, "uuid");
      this.role = dom.getLocalName();
      this.metaclass = metaclassOf(dom);
    }

    /** An unqualified attribute's value, marked as used; null when absent. */
    String attr(String name) {
      var a = dom.getAttributeNodeNS(null, name);
      if (a == null) return null;
      used.add(name);
      return a.getValue();
    }

    boolean has(String name) {
      return dom.getAttributeNodeNS(null, name) != null;
    }

    /** Child elements with this role (local name), in document order. */
    List<X> children(String childRole) {
      return children.stream().filter(c -> c.role.equals(childRole) && c.isUnqualified()).toList();
    }

    X child(String childRole) {
      var list = children(childRole);
      return list.isEmpty() ? null : list.getFirst();
    }

    boolean isUnqualified() {
      return dom.getNamespaceURI() == null;
    }

    /**
     * The references of property {@code name}: space-separated XMI IDs in the attribute, then child
     * elements of that role with {@code xmi:idref} or {@code href} (which are marked accounted).
     */
    List<Ref> refs(String name) {
      var refs = new ArrayList<Ref>();
      var value = attr(name);
      if (value != null)
        for (var token : value.trim().split("\\s+"))
          if (!token.isEmpty()) refs.add(new Ref(token, null));
      for (var child : children(name)) {
        var idref = xmiAttr(child.dom, "idref");
        var href = child.dom.getAttributeNodeNS(null, "href");
        if (idref != null) refs.add(new Ref(idref, null));
        else if (href != null) refs.add(new Ref(null, href.getValue()));
        else continue;
        child.used.add("href");
        child.accounted = true;
      }
      return refs;
    }

    /** The text of child {@code name} (for example a comment's {@code body}), or the attribute. */
    List<String> texts(String name) {
      var out = new ArrayList<String>();
      for (var child : children(name)) {
        child.accounted = true;
        out.add(child.dom.getTextContent());
      }
      if (out.isEmpty()) {
        var value = attr(name);
        if (value != null) out.add(value);
      }
      return out;
    }

    /** A label for reports: the metaclass, or the element name. */
    String what() {
      return metaclass != null ? metaclass : dom.getNodeName();
    }

    /** Descendants with an XMI ID. */
    int nestedWithIds() {
      int n = 0;
      for (var child : children) n += (child.id != null ? 1 : 0) + child.nestedWithIds();
      return n;
    }

    private String metaclassOf(Element e) {
      var xmiType = xmiAttr(e, "type");
      if (xmiType != null) {
        int colon = xmiType.indexOf(':');
        var prefix = colon < 0 ? null : xmiType.substring(0, colon);
        var namespace = e.lookupNamespaceURI(prefix);
        return Xmi.isUml(namespace) ? xmiType.substring(colon + 1) : null;
      }
      if (Xmi.isUml(e.getNamespaceURI())) return e.getLocalName();
      if (e.getNamespaceURI() == null) return DEFAULT_TYPES.get(e.getLocalName());
      return null;
    }
  }

  final X root;
  final List<X> all = new ArrayList<>();
  final Map<String, X> byId = new HashMap<>();
  final List<X> duplicateIds = new ArrayList<>();

  /** The namespaces of XMI and UML in the file; null when absent. */
  final String xmiNamespace;

  final String umlNamespace;

  private XmiDocument(Document doc) {
    root = wrap(doc.getDocumentElement(), null);
    String xmiNs = null, umlNs = null;
    for (var x : all) {
      var ns = x.dom.getNamespaceURI();
      if (xmiNs == null && Xmi.isXmi(ns)) xmiNs = ns;
      if (umlNs == null && Xmi.isUml(ns)) umlNs = ns;
      var type = xmiAttr(x.dom, "type");
      if (umlNs == null && type != null && type.indexOf(':') > 0) {
        var typeNs = x.dom.lookupNamespaceURI(type.substring(0, type.indexOf(':')));
        if (Xmi.isUml(typeNs)) umlNs = typeNs;
      }
    }
    xmiNamespace = xmiNs;
    umlNamespace = umlNs;
  }

  static XmiDocument parse(byte[] bytes) throws XmiException {
    try {
      var factory = DocumentBuilderFactory.newInstance();
      factory.setNamespaceAware(true);
      factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
      factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
      factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
      factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
      factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
      factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
      factory.setXIncludeAware(false);
      factory.setExpandEntityReferences(false);
      var builder = factory.newDocumentBuilder();
      builder.setErrorHandler(
          new ErrorHandler() {
            @Override
            public void warning(SAXParseException e) {}

            @Override
            public void error(SAXParseException e) throws SAXException {
              throw e;
            }

            @Override
            public void fatalError(SAXParseException e) throws SAXException {
              throw e;
            }
          });
      builder.setEntityResolver(
          (publicId, systemId) -> {
            throw new SAXException("External entities are not read: " + systemId);
          });
      return new XmiDocument(builder.parse(new ByteArrayInputStream(bytes)));
    } catch (SAXParseException e) {
      throw new XmiException(
          "Not well-formed XML at line " + e.getLineNumber() + ": " + e.getMessage());
    } catch (SAXException | ParserConfigurationException | IOException e) {
      throw new XmiException("Cannot read the XML: " + e.getMessage());
    }
  }

  private X wrap(Element e, X parent) {
    var x = new X(e, parent);
    all.add(x);
    // A tool's extension may repeat model elements under their IDs (Enterprise Architect does):
    // the model's element is the one an ID names, and a repeat is no duplicate.
    if (x.id != null) {
      var previous = byId.get(x.id);
      if (previous == null) byId.put(x.id, x);
      else if (previous.inToolExtension && !x.inToolExtension) byId.put(x.id, x);
      else if (!previous.inToolExtension && !x.inToolExtension) duplicateIds.add(x);
    }
    for (var n = e.getFirstChild(); n != null; n = n.getNextSibling())
      if (n instanceof Element child) x.children.add(wrap(child, x));
    return x;
  }

  /** An attribute in an XMI namespace ({@code xmi:id}, {@code xmi:type}, …), whichever version. */
  static String xmiAttr(Element e, String name) {
    var attributes = e.getAttributes();
    for (int i = 0; i < attributes.getLength(); i++) {
      var a = attributes.item(i);
      if (name.equals(a.getLocalName()) && Xmi.isXmi(a.getNamespaceURI())) return a.getNodeValue();
    }
    return null;
  }
}
