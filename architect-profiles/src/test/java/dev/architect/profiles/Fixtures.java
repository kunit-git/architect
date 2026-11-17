package dev.architect.profiles;

import static org.junit.jupiter.api.Assertions.*;

import dev.architect.model.Diagnostic;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.ItemLookup;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.model.json.JsonValue;
import dev.architect.model.json.StrictJson;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;

/** Test packages, the services sample and a small in-memory model. */
final class Fixtures {
  static final Path SERVICES_DIR = Path.of("..", "samples", "profiles", "services");
  static final String SERVICES = "com.example.services";

  private Fixtures() {}

  /** The sample services profile, compiled offline; it must compile without any problem. */
  static ProfileEnvironment services() {
    var loaded = Profiles.load(SERVICES_DIR, List.of(), Capabilities.none());
    assertEquals(List.of(), loaded.problems());
    return loaded.environment();
  }

  /** JSON written with single quotes for readability. */
  static String json(String singleQuoted) {
    return singleQuoted.replace('\'', '"');
  }

  static JsonValue parse(String singleQuoted) {
    try {
      return StrictJson.parse(json(singleQuoted));
    } catch (Exception e) {
      throw new AssertionError(e);
    }
  }

  static List<String> codes(List<Diagnostic> problems) {
    return problems.stream().map(p -> p.code() + " " + p.path()).toList();
  }

  static List<String> errors(List<Diagnostic> problems) {
    return codes(problems.stream().filter(Diagnostic::isError).toList());
  }

  static List<String> findings(List<Finding> findings) {
    return findings.stream().map(f -> f.code() + " " + f.path()).toList();
  }

  /** Builds a package: files by path (single-quoted JSON), the manifest generated from them. */
  static final class Pkg {
    private final String id;
    private String version = "1.0.0";
    private String root = "Model";
    private final List<String> dependencies = new ArrayList<>();
    private final List<String> capabilities = new ArrayList<>();
    private final SortedMap<String, String> files = new TreeMap<>();
    private final SortedMap<String, byte[]> raw = new TreeMap<>();
    private boolean bundled;
    private int schema = 1;

    Pkg(String id) {
      this.id = id;
    }

    Pkg version(String v) {
      version = v;
      return this;
    }

    Pkg root(String r) {
      root = r;
      return this;
    }

    Pkg dependsOn(String depId, String depVersion) {
      dependencies.add(json("{'id': '" + depId + "', 'version': '" + depVersion + "'}"));
      return this;
    }

    Pkg capability(String capId, int capVersion) {
      capabilities.add(json("{'id': '" + capId + "', 'version': " + capVersion + "}"));
      return this;
    }

    Pkg schema(int schemaVersion) {
      schema = schemaVersion;
      return this;
    }

    Pkg bundled() {
      bundled = true;
      return this;
    }

    /**
     * A file under {@code stereotypes/}, {@code diagrams/}, {@code rules/}, {@code notation/} or
     * {@code libraries/}.
     */
    Pkg file(String path, String singleQuoted) {
      files.put(path, json(singleQuoted));
      return this;
    }

    Pkg asset(String path, byte[] bytes) {
      raw.put(path, bytes);
      return this;
    }

    /** The common root stereotype {@code Model}, which contains everything. */
    Pkg model() {
      return file("stereotypes/model.json", "{'id': 'Model', 'label': 'Model'}");
    }

    Map<String, byte[]> bytes() {
      var byRole = new LinkedHashMap<String, List<String>>();
      for (var role :
          List.of("stereotypes", "diagrams", "rules", "notation", "assets", "libraries"))
        byRole.put(role, new ArrayList<>());
      for (var path : files.keySet()) byRole.get(path.substring(0, path.indexOf('/'))).add(path);
      for (var path : raw.keySet()) byRole.get("assets").add(path);
      var listing = new StringBuilder();
      for (var e : byRole.entrySet()) {
        if (!listing.isEmpty()) listing.append(", ");
        listing
            .append('"')
            .append(e.getKey())
            .append("\": [")
            .append(String.join(", ", e.getValue().stream().map(p -> "\"" + p + "\"").toList()))
            .append(']');
      }
      var manifest =
          "{\"id\": \""
              + id
              + "\", \"label\": \"Test\", \"packageVersion\": \""
              + version
              + "\", \"schemaVersion\": "
              + schema
              + ", \"license\": \"CC0-1.0\", \"dependencies\": ["
              + String.join(", ", dependencies)
              + "], \"rootStereotype\": \""
              + root
              + "\", \"capabilities\": ["
              + String.join(", ", capabilities)
              + "], \"files\": {"
              + listing
              + "}}";
      var out = new TreeMap<String, byte[]>();
      out.put(ProfileManifest.FILE, canonical(manifest));
      files.forEach((k, v) -> out.put(k, canonical(v)));
      out.putAll(raw);
      return out;
    }

    ProfilePackage build() {
      var loaded = ProfilePackage.of(bytes(), bundled, id);
      assertNotNull(loaded.profilePackage(), () -> loaded.problems().toString());
      return loaded.profilePackage();
    }

    private static byte[] canonical(String text) {
      try {
        return StrictJson.write(StrictJson.parse(text));
      } catch (Exception e) {
        throw new AssertionError(text, e);
      }
    }
  }

  /** Resolves {@code root} against {@code others} and compiles it with {@code capabilities}. */
  static Profiles.Loaded compile(
      Capabilities capabilities, ProfilePackage root, ProfilePackage... others) {
    return Profiles.compile(root, Repository.of(List.of(others)), capabilities);
  }

  static Profiles.Loaded compile(ProfilePackage root, ProfilePackage... others) {
    return compile(Capabilities.none(), root, others);
  }

  /** A small in-memory model with deterministic IDs. */
  static final class Model {
    final ProfileEnvironment env;
    final Map<UUID, Item> items = new LinkedHashMap<>();
    private int next;

    Model(ProfileEnvironment env) {
      this.env = env;
    }

    UUID newId() {
      return UUID.nameUUIDFromBytes(("test:" + next++).getBytes(StandardCharsets.UTF_8));
    }

    Item add(String stereotype, Item owner, Map<String, Value> values) {
      var item =
          new Item(
              newId(),
              owner == null ? null : owner.id(),
              StereotypeId.parse(
                  stereotype.contains(":") ? stereotype : SERVICES + ":" + stereotype),
              values);
      items.put(item.id(), item);
      return item;
    }

    void put(Item item) {
      items.put(item.id(), item);
    }

    ItemLookup lookup() {
      return ItemLookup.of(items.values());
    }

    List<Finding> check(Item item) {
      return new Validation(env).check(lookup(), item);
    }

    List<Finding> checkAll() {
      return new Validation(env).check(lookup());
    }

    Struct member(Map<String, Value> fields) {
      return new Struct(newId(), new TreeMap<>(fields));
    }
  }

  static Text text(String s) {
    return new Text(s);
  }

  static Ref ref(Item item) {
    return new Ref(item.id());
  }

  static Many many(Value... values) {
    return new Many(List.of(values));
  }

  static Literal literal(String name) {
    return new Literal(name);
  }

  static StereotypeId sid(String qualified) {
    return StereotypeId.parse(qualified);
  }
}
