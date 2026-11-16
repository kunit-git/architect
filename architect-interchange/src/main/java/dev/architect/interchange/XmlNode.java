package dev.architect.interchange;

import java.util.*;

/**
 * A minimal XML element tree with one deterministic serialization: attributes in insertion order,
 * two-space indentation, LF line ends, and a fixed escaping of text and attribute values.
 */
public final class XmlNode {
  public record Reference(String href, String type) {}

  private final String name;
  private final List<Map.Entry<String, String>> attributes = new ArrayList<>();
  private final List<XmlNode> children = new ArrayList<>();
  private String text;

  public XmlNode(String name) {
    this.name = name;
  }

  /** Adds an attribute unless {@code value} is null. */
  public XmlNode attr(String key, String value) {
    if (value != null) attributes.add(Map.entry(key, value));
    return this;
  }

  public XmlNode add(String childName) {
    var child = new XmlNode(childName);
    children.add(child);
    return child;
  }

  public XmlNode add(XmlNode child) {
    children.add(child);
    return child;
  }

  /** Sets the element's text content; an element has text or children, not both. */
  public XmlNode text(String value) {
    text = value;
    return this;
  }

  /**
   * Rewrites references to elements outside the document: each ID of {@code hrefs} in a reference
   * attribute (any but {@code xmi:*}, {@code xmlns*} and a stereotype application's {@code base_*})
   * becomes a child element of the attribute's name with that {@code href}, as XMI writes a
   * reference into another document, here and in every descendant.
   */
  public void externalReferences(Map<String, Reference> hrefs) {
    if (text == null) {
      var external = new ArrayList<XmlNode>();
      var kept = new ArrayList<Map.Entry<String, String>>();
      for (var a : attributes) {
        var key = a.getKey();
        if (key.startsWith("xmi:") || key.startsWith("xmlns") || key.startsWith("base_")) {
          kept.add(a);
          continue;
        }
        var local = new ArrayList<String>();
        for (var token : a.getValue().split(" ")) {
          var href = hrefs.get(token);
          if (href == null) local.add(token);
          else
            external.add(new XmlNode(key).attr("xmi:type", href.type()).attr("href", href.href()));
        }
        if (local.size() == a.getValue().split(" ").length) kept.add(a);
        else if (!local.isEmpty()) kept.add(Map.entry(key, String.join(" ", local)));
      }
      attributes.clear();
      attributes.addAll(kept);
      children.addAll(0, external);
    }
    for (var child : children) child.externalReferences(hrefs);
  }

  public boolean isEmpty() {
    return children.isEmpty() && text == null;
  }

  /**
   * The document; {@code replaced} is set to true when a character XML 1.0 cannot represent (a
   * control character other than tab and LF, or an unpaired surrogate) was written as U+FFFD.
   */
  public String document(boolean[] replaced) {
    var out = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
    write(out, 0, replaced);
    return out.toString();
  }

  private void write(StringBuilder out, int depth, boolean[] replaced) {
    out.append("  ".repeat(depth)).append('<').append(name);
    for (var a : attributes)
      out.append(' ')
          .append(a.getKey())
          .append("=\"")
          .append(escape(a.getValue(), true, replaced))
          .append('"');
    if (text != null) {
      out.append('>').append(escape(text, false, replaced)).append("</").append(name).append(">\n");
    } else if (children.isEmpty()) {
      out.append("/>\n");
    } else {
      out.append(">\n");
      for (var child : children) child.write(out, depth + 1, replaced);
      out.append("  ".repeat(depth)).append("</").append(name).append(">\n");
    }
  }

  private static String escape(String value, boolean attribute, boolean[] replaced) {
    var out = new StringBuilder(value.length());
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      switch (c) {
        case '&' -> out.append("&amp;");
        case '<' -> out.append("&lt;");
        case '>' -> out.append("&gt;");
        case '"' -> out.append(attribute ? "&quot;" : "\"");
        case '\n' -> out.append(attribute ? "&#10;" : "\n");
        case '\t' -> out.append(attribute ? "&#9;" : "\t");
        case '\r' -> out.append("&#13;");
        default -> {
          if (Character.isHighSurrogate(c)
              && i + 1 < value.length()
              && Character.isLowSurrogate(value.charAt(i + 1))) {
            out.append(c).append(value.charAt(++i));
          } else if (c < 0x20 || Character.isSurrogate(c) || c == 0xFFFE || c == 0xFFFF) {
            out.append('�');
            replaced[0] = true;
          } else {
            out.append(c);
          }
        }
      }
    }
    return out.toString();
  }
}
