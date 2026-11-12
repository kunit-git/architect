package dev.architect.interchange.uml;

import dev.architect.model.generic.Item;
import dev.architect.model.generic.Value.Text;
import dev.architect.profiles.Library;
import dev.architect.profiles.ProfileEnvironment;
import java.util.*;

/**
 * How the UML standard libraries of the bundled profile (its {@code PrimitiveTypes} and {@code
 * StandardProfile} libraries) appear in XMI: as the OMG's own documents, referenced by {@code href}
 * and never written into an export. A primitive type is {@code .../PrimitiveTypes.xmi#String}, the
 * standard profile {@code .../StandardProfile.xmi#_0} and its stereotypes {@code Entity};
 * applications of standard stereotypes are written in the profile's namespace {@code
 * .../StandardProfile}.
 */
final class UmlLibraries {
  static final String PRIMITIVES = "org.architect.uml:PrimitiveTypes";
  static final String STANDARD = "org.architect.uml:StandardProfile";
  static final String PRIMITIVES_DOCUMENT = Xmi.UML_NS + "/PrimitiveTypes.xmi";
  static final String STANDARD_DOCUMENT = Xmi.UML_NS + "/StandardProfile.xmi";

  private UmlLibraries() {}

  /** The {@code href} of a library item, or null when it is not an item of a UML library. */
  static String href(ProfileEnvironment env, UUID id) {
    var library = env.libraryOf(id).orElse(null);
    var item = env.libraryItem(id).orElse(null);
    if (library == null || item == null) return null;
    return switch (library.id()) {
      case PRIMITIVES ->
          PRIMITIVES_DOCUMENT + "#" + (library.roots().contains(item) ? "_0" : name(item));
      case STANDARD -> {
        var path = new ArrayList<String>();
        for (var at = item; at != null && !library.roots().contains(at); at = owner(library, at))
          path.addFirst(name(at));
        yield STANDARD_DOCUMENT + "#" + (path.isEmpty() ? "_0" : String.join("-", path));
      }
      default -> null;
    };
  }

  /**
   * True if {@code namespace} is the XMI namespace of UML's standard profile, in this or an earlier
   * UML release (whose L2 and L3 profiles merged into it).
   */
  static boolean isStandardProfile(String namespace) {
    if (namespace == null) return false;
    // Some tools name the profile's document instead (Enterprise Architect:
    // .../StandardProfileL2.xmi).
    if (namespace.endsWith(".xmi")) namespace = namespace.substring(0, namespace.length() - 4);
    for (var suffix : List.of("/StandardProfile", "/StandardProfileL2", "/StandardProfileL3"))
      if (namespace.endsWith(suffix)) {
        var uml = namespace.substring(0, namespace.length() - suffix.length());
        return Xmi.isUml(uml);
      }
    return false;
  }

  /** The library's item of {@code kind} named {@code name} owned by {@code owner} (null: any). */
  static Optional<Item> find(Library library, String kind, String name, UUID owner) {
    return library.items().stream()
        .filter(i -> i.stereotype().name().equals(kind) && name.equals(name(i)))
        .filter(i -> owner == null || owner.equals(i.ownerId()))
        .findFirst();
  }

  private static Item owner(Library library, Item item) {
    if (item.ownerId() == null) return null;
    return library.items().stream()
        .filter(i -> i.id().equals(item.ownerId()))
        .findFirst()
        .orElse(null);
  }

  private static String name(Item item) {
    return item.values().get("name") instanceof Text t ? t.value() : item.stereotype().name();
  }
}
