package dev.architect.testkit;

import dev.architect.model.Diagnostic;
import dev.architect.model.generic.StereotypeId;
import dev.architect.profiles.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * The extension conformance kit (FIX_ARCH.md PX0): a minimal profile extending a compiled bundled
 * profile, built in memory, as a custom profile written against that language would be. It
 * specializes one classifier ({@code Thing}, adding the text property {@code extra}) and one
 * connection ({@code Link}), gives each a notation, and adds one rule ({@code EXT_EXTRA_MISSING}, a
 * warning on a {@code Thing} without {@code extra}).
 */
public final class ExtensionKit {
  private ExtensionKit() {}

  /** The extension's namespace. */
  public static final String NS = "test.extension";

  public static final StereotypeId THING = new StereotypeId(NS, "Thing");
  public static final StereotypeId LINK = new StereotypeId(NS, "Link");
  public static final String RULE = "EXT_EXTRA_MISSING";

  /** The extension's files, by package path. */
  public static SortedMap<String, byte[]> files(
      ProfileEnvironment base, StereotypeId classifier, StereotypeId connection) {
    var root = base.root();
    var roles = base.roles(connection);
    if (roles.size() < 2)
      throw new IllegalArgumentException(connection + " is not a connection with two roles");
    var texts = new TreeMap<String, String>();
    texts.put(
        ProfileManifest.FILE,
        """
        {"id": "%s", "label": "Extension of %s", "packageVersion": "1.0.0", "schemaVersion": 1,
         "license": "CC0-1.0", "description": "The extension conformance kit's profile.",
         "dependencies": [{"id": "%s", "version": "%s"}],
         "rootStereotype": "%s",
         "files": {"stereotypes": ["stereotypes/thing.json", "stereotypes/link.json"],
                   "diagrams": [], "rules": ["rules/extra.json"],
                   "notation": ["notation/thing-box.json", "notation/link-line.json"],
                   "assets": [], "examples": []}}
        """
            .formatted(NS, root.label(), root.id(), root.packageVersion(), base.rootStereotype()));
    texts.put(
        "stereotypes/thing.json",
        """
        {"id": "Thing", "label": "Thing", "specializes": ["%s"],
         "properties": [{"key": "extra", "label": "Extra", "type": "text"}]}
        """
            .formatted(classifier));
    texts.put(
        "stereotypes/link.json",
        """
        {"id": "Link", "label": "Link", "specializes": ["%s"]}
        """
            .formatted(connection));
    texts.put(
        "notation/thing-box.json",
        """
        {"id": "Thing.box", "for": "Thing", "kind": "node", "shape": "rectangle",
         "size": {"width": 160, "height": 80},
         "text": [{"template": "«thing»"}, {"template": "{name}"}],
         "accessibility": "Thing {name}"}
        """);
    texts.put(
        "notation/link-line.json",
        """
        {"id": "Link.line", "for": "Link", "kind": "edge", "source": "%s", "target": "%s",
         "line": "dashed", "accessibility": "Link"}
        """
            .formatted(roles.get(0).id(), roles.get(1).id()));
    texts.put(
        "rules/extra.json",
        """
        {"code": "%s", "category": "semantic", "severity": "warning", "targets": ["Thing"],
         "rule": {"present": {"prop": "extra"}}, "message": "the thing has no extra"}
        """
            .formatted(RULE));
    var out = new TreeMap<String, byte[]>();
    texts.forEach((k, v) -> out.put(k, v.getBytes(StandardCharsets.UTF_8)));
    return out;
  }

  /** The extension compiled against the bundled packages of {@code capabilities}. */
  public static ProfileEnvironment compile(
      ProfileEnvironment base,
      StereotypeId classifier,
      StereotypeId connection,
      Capabilities capabilities) {
    var pack = ProfilePackage.of(files(base, classifier, connection), false, "extension-kit");
    if (!pack.ok()) throw new AssertionError(pack.problems());
    var loaded =
        Profiles.compile(pack.profilePackage(), capabilities.bundledRepository(), capabilities);
    var errors = loaded.problems().stream().filter(Diagnostic::isError).toList();
    if (!loaded.ok() || !errors.isEmpty()) throw new AssertionError(loaded.problems());
    return loaded.environment();
  }
}
