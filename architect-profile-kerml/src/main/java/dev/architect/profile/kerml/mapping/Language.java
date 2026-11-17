package dev.architect.profile.kerml.mapping;

import dev.architect.model.generic.StereotypeId;
import dev.architect.profile.kerml.KermlProfile;
import dev.architect.profile.kerml.semantics.Implicit;
import dev.architect.profile.kerml.syntax.Dialect;
import java.util.*;

/**
 * A textual notation's mapping table (ADR 0018): which stereotype each kind phrase creates, which
 * containment role a phrase implies, which modifiers set which properties, which property the head
 * of a reference statement fills, and the implicit specializations of its kinds. {@link #KERML} is
 * KerML 1.0's; a language built on KerML (SysML) is {@link #with extended} by its own entries.
 *
 * @param kinds kind phrases (without {@code all}) and the stereotypes they create
 * @param roles kind phrases and the containment role their elements are owned in
 * @param flags modifiers and the boolean property each sets to true
 * @param literals modifiers and the enumeration property and literal each sets
 * @param heads kind phrases whose head names an element, and the reference property it fills
 *     ({@code perform providePower}: {@code performedAction})
 */
public record Language(
    String name,
    Dialect dialect,
    Map<String, StereotypeId> kinds,
    Map<String, String> roles,
    Map<String, String> flags,
    Map<String, Map.Entry<String, String>> literals,
    Map<String, String> heads,
    Implicit implicit) {
  public Language {
    kinds = Map.copyOf(kinds);
    roles = Map.copyOf(roles);
    flags = Map.copyOf(flags);
    literals = Map.copyOf(literals);
    heads = Map.copyOf(heads);
  }

  static StereotypeId kerml(String name) {
    return new StereotypeId(KermlProfile.NS, name);
  }

  /** KerML 1.0. */
  public static final Language KERML;

  static {
    var kinds = new HashMap<String, StereotypeId>();
    TextReader.KINDS.forEach((phrase, st) -> kinds.put(phrase, kerml(st)));
    var literals = new HashMap<String, Map.Entry<String, String>>();
    for (var d : List.of("in", "out", "inout")) literals.put(d, Map.entry("direction", d));
    for (var v : List.of("private", "protected", "public"))
      literals.put(v, Map.entry("visibility", v));
    KERML =
        new Language(
            "KerML",
            Dialect.KERML,
            kinds,
            Map.of(),
            Map.ofEntries(
                Map.entry("abstract", "isAbstract"),
                Map.entry("composite", "isComposite"),
                Map.entry("portion", "isPortion"),
                Map.entry("derived", "isDerived"),
                Map.entry("var", "isVariable"),
                Map.entry("const", "isConstant"),
                Map.entry("return", "isReturn"),
                Map.entry("member", "isNonFeatureMember"),
                Map.entry("standard", "isStandard")),
            literals,
            Map.of(),
            Implicit.kerml());
  }

  /**
   * The namespace of this language's own stereotypes: KerML's for KerML, else the one namespace
   * besides KerML's its kinds use (SysML's for SysML), so the shared parser and printer name a
   * language built on KerML without knowing it (FIX_ARCH.md A6).
   */
  public String namespace() {
    String own = null;
    for (var k : kinds.values())
      if (!k.namespace().equals(KermlProfile.NS)
          && (own == null || k.namespace().compareTo(own) < 0)) own = k.namespace();
    return own == null ? KermlProfile.NS : own;
  }

  /** The stereotype {@code phrase} creates, or null. */
  public StereotypeId kind(String phrase) {
    return kinds.get(phrase);
  }

  /**
   * This language extended: {@code extra} entries win over its own, and {@code implicit} replaces
   * its implicit specializations.
   */
  public Language with(
      String name,
      Dialect dialect,
      Map<String, StereotypeId> kinds,
      Map<String, String> roles,
      Map<String, String> flags,
      Map<String, Map.Entry<String, String>> literals,
      Map<String, String> heads,
      Implicit implicit) {
    return new Language(
        name,
        dialect,
        merge(this.kinds, kinds),
        merge(this.roles, roles),
        merge(this.flags, flags),
        merge(this.literals, literals),
        merge(this.heads, heads),
        implicit);
  }

  private static <V> Map<String, V> merge(Map<String, V> base, Map<String, V> over) {
    var out = new HashMap<>(base);
    out.putAll(over);
    return out;
  }
}
