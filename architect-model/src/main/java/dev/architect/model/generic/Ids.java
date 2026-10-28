package dev.architect.model.generic;

import java.util.regex.Pattern;

/** Syntax of the identifiers used in profile definitions (ADR 0012 §2). */
public final class Ids {
  /**
   * A lowercase reverse-DNS profile namespace: {@code org.architect.uml}, {@code com.example.x}.
   */
  public static final Pattern NAMESPACE = Pattern.compile("[a-z][a-z0-9]*(\\.[a-z][a-z0-9-]*)+");

  /** The local part of a stereotype or diagram type ID. */
  public static final Pattern NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_]*");

  /** The local part of a presentation, recipe or tool ID, which may be dotted. */
  public static final Pattern LOCAL =
      Pattern.compile("[A-Za-z][A-Za-z0-9_-]*(\\.[A-Za-z][A-Za-z0-9_-]*)*");

  /** A property, field, role, variable or step key. */
  public static final Pattern KEY = Pattern.compile("[a-z][A-Za-z0-9_]*");

  /** A constraint code. */
  public static final Pattern CODE = Pattern.compile("[A-Z][A-Z0-9_]*");

  /** The namespace reserved for profiles bundled with Architect. */
  public static final String RESERVED = "org.architect";

  private Ids() {}

  public static String namespaceOf(String qualified) {
    int colon = qualified.indexOf(':');
    if (colon < 0) throw new IllegalArgumentException("Unqualified ID: " + qualified);
    return qualified.substring(0, colon);
  }

  /** Qualifies a local name with {@code namespace}; an already qualified name is kept. */
  public static String qualify(String namespace, String name) {
    return name.contains(":") ? name : namespace + ":" + name;
  }

  /** True if {@code qualified} is a namespace and a local part matching {@code local}. */
  public static boolean isQualified(String qualified, Pattern local) {
    int colon = qualified.indexOf(':');
    return colon > 0
        && NAMESPACE.matcher(qualified.substring(0, colon)).matches()
        && local.matcher(qualified.substring(colon + 1)).matches();
  }

  public static boolean isReserved(String namespace) {
    return namespace.equals(RESERVED) || namespace.startsWith(RESERVED + ".");
  }
}
