package dev.architect.storage;

import java.nio.file.Path;
import java.util.UUID;

/** Model-relative record paths of format version 1, always with {@code /} separators. */
public final class ModelLayout {
  public static final String MANIFEST = "architect-model.json";
  public static final String ELEMENTS = "elements";
  public static final String DIAGRAMS = "diagrams";
  public static final String ASSETS = "assets";
  public static final String LOCAL = ".architect-local";
  public static final String DIAGRAM_FILE = "diagram.json";
  public static final int MAX_RECORD_BYTES = 1 << 20;

  private ModelLayout() {}

  public static String element(UUID id) {
    var text = id.toString();
    return ELEMENTS + "/" + text.substring(0, 2) + "/" + text + ".json";
  }

  public static String diagram(UUID id) {
    return DIAGRAMS + "/" + id + "/" + DIAGRAM_FILE;
  }

  public static String node(UUID diagramId, UUID id) {
    return DIAGRAMS + "/" + diagramId + "/nodes/" + id + ".json";
  }

  public static String edge(UUID diagramId, UUID id) {
    return DIAGRAMS + "/" + diagramId + "/edges/" + id + ".json";
  }

  public static Path resolve(Path root, String relative) {
    var path = root;
    for (var part : relative.split("/")) path = path.resolve(part);
    return path;
  }

  public static String relative(Path root, Path file) {
    return root.relativize(file).toString().replace(file.getFileSystem().getSeparator(), "/");
  }
}
