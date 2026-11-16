package dev.architect.interchange;

import dev.architect.commands.generic.ImportItems;
import dev.architect.model.generic.Diagram;
import dev.architect.model.generic.EdgeView;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.NodeView;
import dev.architect.model.json.JsonValue;
import dev.architect.profiles.Finding;
import java.util.*;

/**
 * What an import would do, computed without changing the model.
 *
 * @param targetId the item the file's root content goes into
 * @param records the item records to write: new items and changed existing ones
 * @param report what was not imported, or imported differently, and why
 * @param findings validation findings the import would add (blocking ones were avoided by leaving
 *     content out, each reported)
 * @param created how many items the import creates
 * @param updated how many existing items it changes
 * @param unchanged how many items it finds again unchanged
 * @param diagrams diagrams to create or replace (a file's diagram interchange)
 * @param nodes their node views to create or replace
 * @param edges their edge views to create or replace
 */
public record ImportPlan(
    UUID targetId,
    List<Item> records,
    List<Loss> report,
    List<Finding> findings,
    int created,
    int updated,
    int unchanged,
    List<Diagram> diagrams,
    List<NodeView> nodes,
    List<EdgeView> edges,
    Set<UUID> deletions) {
  public ImportPlan {
    deletions = Collections.unmodifiableSortedSet(new TreeSet<>(deletions));
    records = List.copyOf(records);
    report = List.copyOf(report);
    findings = List.copyOf(findings);
    diagrams = List.copyOf(diagrams);
    nodes = List.copyOf(nodes);
    edges = List.copyOf(edges);
  }

  public ImportPlan(
      UUID targetId,
      List<Item> records,
      List<Loss> report,
      List<Finding> findings,
      int created,
      int updated,
      int unchanged) {
    this(
        targetId, records, report, findings, created, updated, unchanged, List.of(), List.of(),
        List.of(), Set.of());
  }

  /** A plan that also writes diagram interchange, without deletions. */
  public ImportPlan(
      UUID targetId,
      List<Item> records,
      List<Loss> report,
      List<Finding> findings,
      int created,
      int updated,
      int unchanged,
      List<Diagram> diagrams,
      List<NodeView> nodes,
      List<EdgeView> edges) {
    this(
        targetId, records, report, findings, created, updated, unchanged, diagrams, nodes, edges,
        Set.of());
  }

  /** The one transaction that applies the plan. */
  public ImportItems edit(String description) {
    return new ImportItems(description, records, diagrams, nodes, edges, deletions);
  }

  public boolean changesModel() {
    return !records.isEmpty()
        || !diagrams.isEmpty()
        || !nodes.isEmpty()
        || !edges.isEmpty()
        || !deletions.isEmpty();
  }

  /** The plan as a JSON report: counts, report entries and new validation findings. */
  public JsonValue toJson() {
    var members = new LinkedHashMap<String, JsonValue>();
    members.put("targetId", new JsonValue.JsonString(targetId.toString()));
    members.put("created", new JsonValue.JsonNumber(Integer.toString(created)));
    members.put("updated", new JsonValue.JsonNumber(Integer.toString(updated)));
    members.put("unchanged", new JsonValue.JsonNumber(Integer.toString(unchanged)));
    members.put("diagrams", new JsonValue.JsonNumber(Integer.toString(diagrams.size())));
    members.put("deleted", new JsonValue.JsonNumber(Integer.toString(deletions.size())));
    members.put("report", Loss.toJson(report));
    var out = new ArrayList<JsonValue>();
    for (var f : findings) {
      var d = f.diagnostic();
      var o = new LinkedHashMap<String, JsonValue>();
      o.put("severity", new JsonValue.JsonString(d.severity().name().toLowerCase(Locale.ROOT)));
      o.put("category", new JsonValue.JsonString(f.category().jsonName()));
      o.put("code", new JsonValue.JsonString(d.code()));
      o.put("message", new JsonValue.JsonString(d.message()));
      o.put(
          "ids",
          new JsonValue.JsonArray(
              d.ids().stream()
                  .map(id -> (JsonValue) new JsonValue.JsonString(id.toString()))
                  .toList()));
      out.add(new JsonValue.JsonObject(o));
    }
    members.put("diagnostics", new JsonValue.JsonArray(out));
    return new JsonValue.JsonObject(members);
  }
}
