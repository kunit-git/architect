package dev.architect.profile.uml;

import static dev.architect.testkit.Ids.of;

import dev.architect.profiles.*;
import dev.architect.profiles.model.Snapshot;
import dev.architect.storage.GenericReader;
import dev.architect.storage.GenericStore;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.*;
import java.util.*;

/**
 * The UML test kit for other modules' tests (published in this module's test JAR): the compiled UML
 * environment with its capabilities, and the committed format-2 UML fixtures. {@link #orders()} is
 * the golden "Orders" model (nested packages, ordered members, every relationship kind, an element
 * on two diagrams, documentation with escapes, extensions, non-ASCII names) with the IDs below;
 * {@link #shop()} is the release sample {@code samples/shop}. Both are read from the committed
 * files, so tests see exactly what users open.
 */
public final class UmlSamples {
  public static final UUID MODEL = of("model");
  public static final UUID SALES = of("package:Sales");
  public static final UUID ORDERING = of("package:Sales/Ordering");
  public static final UUID PAYMENTS = of("package:Zahlungen");
  public static final UUID TYPES = of("package:Types");
  public static final UUID STRING = of("type:String");
  public static final UUID INTEGER = of("type:Integer");
  public static final UUID DECIMAL = of("type:Decimal");
  public static final UUID ORDER = of("class:Order");
  public static final UUID LINE_ITEM = of("class:LineItem");
  public static final UUID PRIORITY_ORDER = of("class:PriorityOrder");
  public static final UUID CUSTOMER = of("class:Customer");
  public static final UUID PRICED = of("interface:Priced");
  public static final UUID ORDER_NUMBER = of("attribute:Order.number");
  public static final UUID ORDER_TOTAL = of("attribute:Order.total");
  public static final UUID ADD_LINE = of("operation:Order.addLine");
  public static final UUID ORDER_SERVICE = of("component:OrderService");
  public static final UUID OVERVIEW = of("diagram:Order overview");
  public static final UUID CUSTOMER_VIEW = of("diagram:Customer view");
  public static final UUID SERVICES = of("diagram:Services");
  public static final UUID ORDER_NODE = of("node:overview/Order");

  private static Capabilities capabilities;
  private static ProfileEnvironment environment;
  private static Snapshot orders;
  private static Snapshot shop;

  private UmlSamples() {}

  /** What the composition root installs for UML: the capabilities and the bundled package. */
  public static synchronized Capabilities capabilities() {
    if (capabilities == null) capabilities = UmlProfile.install(Capabilities.none());
    return capabilities;
  }

  public static synchronized ProfileEnvironment environment() {
    if (environment == null) {
      var loaded =
          Profiles.compile(UmlProfile.bundledPackage(), Repository.empty(), capabilities());
      if (!loaded.problems().isEmpty()) throw new AssertionError(loaded.problems());
      environment = loaded.environment();
    }
    return environment;
  }

  /** The golden "Orders" model. */
  public static synchronized Snapshot orders() {
    if (orders == null) orders = load("golden-v2/orders");
    return orders;
  }

  /** The release sample {@code samples/shop}. */
  public static synchronized Snapshot shop() {
    if (shop == null) shop = load("samples/shop");
    return shop;
  }

  /** Writes {@code content} as a new model directory and returns it. */
  public static Path write(Path dir, Snapshot content) {
    try (var store = GenericStore.create(dir, content)) {
      return dir;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static Snapshot load(String resource) {
    try {
      var temp = Files.createTempDirectory("architect-uml-sample-");
      try {
        copyResources(resource, temp);
        var load = GenericReader.load(temp, capabilities());
        if (load.snapshot() == null
            || load.diagnostics().stream().anyMatch(dev.architect.model.Diagnostic::isError))
          throw new AssertionError(resource + ": " + load.diagnostics());
        return load.snapshot();
      } finally {
        try (var walk = Files.walk(temp)) {
          for (var p : walk.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
        }
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Copies a resource directory of this module's test classes, from a folder or from a JAR. */
  private static void copyResources(String resource, Path target) throws IOException {
    var marker = UmlSamples.class.getResource("/" + resource + "/architect-model.json");
    if (marker == null) throw new IllegalStateException("No test resource " + resource);
    try {
      var uri = marker.toURI();
      if (uri.getScheme().equals("jar")) {
        try (var fs =
            FileSystems.newFileSystem(URI.create(uri.toString().split("!")[0]), Map.of())) {
          copyTree(fs.getPath("/" + resource), target);
        }
      } else copyTree(Path.of(uri).getParent(), target);
    } catch (java.net.URISyntaxException e) {
      throw new IOException(e);
    }
  }

  private static void copyTree(Path source, Path target) throws IOException {
    try (var walk = Files.walk(source)) {
      for (var p : walk.toList()) {
        if (!Files.isRegularFile(p)) continue;
        var relative =
            source.relativize(p).toString().replace(p.getFileSystem().getSeparator(), "/");
        var copy = target.resolve(relative);
        Files.createDirectories(copy.getParent());
        Files.copy(p, copy);
      }
    }
  }
}
