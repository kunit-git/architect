package dev.architect.mcp;

import dev.architect.commands.*;
import dev.architect.interchange.*;
import dev.architect.model.*;
import dev.architect.storage.ExternalChangeException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * The Architect MCP tools (contract {@value #SCHEMA_VERSION}), independent of any transport. Each
 * call names the {@link AgentClient} making it; its grant is checked when the call is dispatched
 * and again, for mutations, inside the session lock right before the change is committed, so a
 * revocation or downgrade stops queued work.
 *
 * <p>Reads take one immutable state, so a result is consistent; paged results carry a cursor bound
 * to that state's session and revision. A few recent states are kept so later pages stay
 * consistent; once a state is gone the cursor fails with {@code REVISION_CHANGED}.
 *
 * <p>Mutations go through the same {@link ModelSession} as desktop edits: one queue (the session
 * lock), one undo history, the same validation and the same canonical files. Names and
 * documentation in results are model data, never instructions.
 */
public final class ModelTools implements McpTools {
  public static final String SCHEMA_VERSION = "architect.mcp/1";
  public static final String SERVER_VERSION = "0.1.0";
  static final int DEFAULT_PAGE = 100;
  static final int MAX_PAGE = 500;
  static final int MAX_IDS = 100;
  private static final int CACHED_STATES = 8;

  /** A tool's name and the mode it requires. */
  public enum Tool {
    GET_MODEL_INFO("get_model_info", AccessMode.READ_ONLY),
    LIST_CHILDREN("list_children", AccessMode.READ_ONLY),
    GET_ELEMENTS("get_elements", AccessMode.READ_ONLY),
    SEARCH_ELEMENTS("search_elements", AccessMode.READ_ONLY),
    GET_RELATIONSHIPS("get_relationships", AccessMode.READ_ONLY),
    FIND_USAGES("find_usages", AccessMode.READ_ONLY),
    GET_DIAGRAM("get_diagram", AccessMode.READ_ONLY),
    VALIDATE_MODEL("validate_model", AccessMode.READ_ONLY),
    PREVIEW_CHANGE_SET("preview_change_set", AccessMode.READ_ONLY),
    PREVIEW_XMI_IMPORT("preview_xmi_import", AccessMode.READ_ONLY),
    EXPORT_XMI("export_xmi", AccessMode.READ_ONLY),
    APPLY_CHANGE_SET("apply_change_set", AccessMode.READ_WRITE),
    SAVE_MODEL("save_model", AccessMode.READ_WRITE),
    GET_OPERATION_STATUS("get_operation_status", AccessMode.READ_WRITE),
    UNDO_CHANGE_SET("undo_change_set", AccessMode.READ_WRITE);

    private final String id;
    private final AccessMode required;

    Tool(String id, AccessMode required) {
      this.id = id;
      this.required = required;
    }

    public String id() {
      return id;
    }

    public AccessMode required() {
      return required;
    }

    public static Optional<Tool> find(String id) {
      for (var t : values()) if (t.id.equals(id)) return Optional.of(t);
      return Optional.empty();
    }
  }

  private final ModelSource source;
  private final AccessMode maximum;
  private final ActivityLog activity;
  private final Receipts receipts = new Receipts(1000);
  private final byte[] previewKey = new byte[32];
  private final LinkedHashMap<List<Object>, ModelState> states =
      new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<List<Object>, ModelState> eldest) {
          return size() > CACHED_STATES;
        }
      };

  /**
   * @param maximum the most this server ever allows; read-only for a disk snapshot
   */
  public ModelTools(ModelSource source, AccessMode maximum, ActivityLog activity) {
    this.source = Objects.requireNonNull(source);
    if (maximum == AccessMode.READ_WRITE && source.session().isEmpty())
      throw new IllegalArgumentException("A disk snapshot cannot be edited");
    this.maximum = maximum;
    this.activity = Objects.requireNonNull(activity);
    new SecureRandom().nextBytes(previewKey);
  }

  public ModelSource source() {
    return source;
  }

  @Override
  public AccessMode maximum() {
    return maximum;
  }

  @Override
  public ActivityLog activity() {
    return activity;
  }

  @Override
  public List<Spec> specs(AccessMode mode) {
    return visibleTools(mode).stream().map(ArchitectMcp::spec).toList();
  }

  @Override
  public String instructions() {
    return ArchitectMcp.INSTRUCTIONS;
  }

  /** The tools a client with {@code mode} is shown. */
  public List<Tool> visibleTools(AccessMode mode) {
    return Arrays.stream(Tool.values())
        .filter(
            t ->
                t.required == AccessMode.READ_ONLY
                    || (mode == AccessMode.READ_WRITE && maximum == AccessMode.READ_WRITE))
        .toList();
  }

  /**
   * Runs one tool call.
   *
   * @throws ToolError with a stable code; {@code ACCESS_DENIED} when the client's grant (or this
   *     server) does not allow the tool, whether or not it was listed to the client
   */
  @Override
  public Map<String, Object> call(AgentClient client, String name, Map<String, Object> arguments) {
    var tool =
        Tool.find(name)
            .orElseThrow(() -> new ToolError("NOT_FOUND", "Unknown tool '" + name + "'"));
    try {
      authorize(client, tool);
      var result =
          switch (tool) {
            case GET_MODEL_INFO -> modelInfo(client, arguments);
            case LIST_CHILDREN -> listChildren(arguments);
            case GET_ELEMENTS -> getElements(arguments);
            case SEARCH_ELEMENTS -> search(arguments);
            case GET_RELATIONSHIPS -> relationships(arguments);
            case FIND_USAGES -> usages(arguments);
            case GET_DIAGRAM -> diagram(arguments);
            case VALIDATE_MODEL -> validate(arguments);
            case PREVIEW_CHANGE_SET -> preview(arguments);
            case PREVIEW_XMI_IMPORT -> previewXmiImport(arguments);
            case EXPORT_XMI -> exportXmi(arguments);
            case APPLY_CHANGE_SET -> apply(client, arguments);
            case SAVE_MODEL -> save(client, arguments);
            case GET_OPERATION_STATUS -> status(client, arguments);
            case UNDO_CHANGE_SET -> undo(client, arguments);
          };
      if (tool.required == AccessMode.READ_ONLY)
        activity.record(client, name, null, null, "ok", "", List.of(), revisionOf(result));
      return result;
    } catch (ToolError e) {
      if (tool.required == AccessMode.READ_ONLY || e.code().equals("ACCESS_DENIED"))
        activity.record(
            client,
            name,
            null,
            null,
            e.code().equals("ACCESS_DENIED") ? "denied" : "failed",
            e.code(),
            List.of(),
            -1);
      throw e;
    }
  }

  private static long revisionOf(Map<String, Object> result) {
    return result.get("revision") instanceof Long l ? l : -1;
  }

  private void authorize(AgentClient client, Tool tool) {
    if (client.isRevoked())
      throw new ToolError("ACCESS_DENIED", "Access for this client was revoked");
    if (tool.required == AccessMode.READ_WRITE && maximum != AccessMode.READ_WRITE)
      throw new ToolError(
          "ACCESS_DENIED", "This server is read-only; '" + tool.id + "' is not available");
    if (!client.allows(tool.required))
      throw new ToolError(
          "ACCESS_DENIED",
          "'" + tool.id + "' requires read-write access; this client has " + client.mode().id());
  }

  /** Repeats the grant check inside the session lock, right before a commit. */
  private static void recheck(AgentClient client) {
    if (!client.allows(AccessMode.READ_WRITE))
      throw new ToolError(
          "ACCESS_DENIED",
          client.isRevoked()
              ? "Access for this client was revoked"
              : "Write access for this client was withdrawn");
  }

  // State selection and paging.

  private synchronized ModelState remember(ModelState state) {
    states.put(List.of(state.sessionId(), state.revision()), state);
    return state;
  }

  private synchronized Optional<ModelState> remembered(UUID session, long revision) {
    return Optional.ofNullable(states.get(List.of(session, revision)));
  }

  /** The current state, or the one a {@code revision} argument or cursor names. */
  private Page page(Args a, String query) {
    var limit = a.integer("limit", false, 1, MAX_PAGE);
    var size = limit == null ? DEFAULT_PAGE : limit.intValue();
    var cursor = a.string("cursor", false, 400);
    var current = remember(source.state());
    if (cursor != null) {
      var c = Cursor.decode(cursor);
      if (!c.query.equals(Json.sha256(query).substring(0, 16)))
        throw ToolError.invalid("The cursor belongs to a different query");
      var state =
          current.sessionId().equals(c.session) && current.revision() == c.revision
              ? current
              : remembered(c.session, c.revision).orElseThrow(() -> revisionChanged(current));
      return new Page(state, c.offset, size, query);
    }
    var revision = a.integer("revision", false, 0, Long.MAX_VALUE);
    if (revision == null || revision == current.revision())
      return new Page(current, 0, size, query);
    var state =
        remembered(current.sessionId(), revision).orElseThrow(() -> revisionChanged(current));
    return new Page(state, 0, size, query);
  }

  private static ToolError revisionChanged(ModelState current) {
    return new ToolError(
        "REVISION_CHANGED",
        "That revision is no longer available; the model is now at revision "
            + current.revision()
            + ". Restart from the first page.",
        Map.of("sessionId", current.sessionId().toString(), "revision", current.revision()));
  }

  private record Cursor(UUID session, long revision, int offset, String query) {
    String encode() {
      return Base64.getUrlEncoder()
          .withoutPadding()
          .encodeToString(
              ("1:" + session + ":" + revision + ":" + offset + ":" + query)
                  .getBytes(StandardCharsets.UTF_8));
    }

    static Cursor decode(String text) {
      try {
        var parts =
            new String(Base64.getUrlDecoder().decode(text), StandardCharsets.UTF_8).split(":");
        if (parts.length != 5 || !parts[0].equals("1")) throw new IllegalArgumentException();
        return new Cursor(
            UUID.fromString(parts[1]),
            Long.parseLong(parts[2]),
            Integer.parseInt(parts[3]),
            parts[4]);
      } catch (IllegalArgumentException e) {
        throw ToolError.invalid("Invalid cursor");
      }
    }
  }

  private record Page(ModelState state, int offset, int size, String query) {
    <T> Map<String, Object> result(List<T> all, java.util.function.Function<T, Object> render) {
      var out = envelope(state);
      var end = Math.min(all.size(), offset + size);
      var items = new ArrayList<Object>();
      for (int i = Math.min(offset, all.size()); i < end; i++) items.add(render.apply(all.get(i)));
      out.put("items", items);
      out.put("total", all.size());
      out.put(
          "nextCursor",
          end < all.size()
              ? new Cursor(
                      state.sessionId(), state.revision(), end, Json.sha256(query).substring(0, 16))
                  .encode()
              : null);
      return out;
    }
  }

  private static Map<String, Object> envelope(ModelState state) {
    var out = new LinkedHashMap<String, Object>();
    out.put("schemaVersion", SCHEMA_VERSION);
    out.put("sessionId", state.sessionId().toString());
    out.put("revision", state.revision());
    return out;
  }

  private static String query(String tool, Args a) {
    var copy = new TreeMap<>(a.values());
    copy.remove("cursor");
    copy.remove("limit");
    copy.remove("revision");
    return tool + Json.canonical(copy);
  }

  // Read tools.

  private Map<String, Object> modelInfo(AgentClient client, Map<String, Object> arguments) {
    new Args(arguments, "get_model_info", Set.of());
    var state = remember(source.state());
    var snapshot = state.snapshot();
    var out = envelope(state);
    out.put("server", Map.of("name", "architect", "version", SERVER_VERSION));
    out.put("protocolVersion", ArchitectMcp.PROTOCOL);
    var root = snapshot.elements().get(snapshot.modelId());
    var model = new LinkedHashMap<String, Object>();
    model.put("id", snapshot.modelId().toString());
    model.put("name", root == null ? null : root.label());
    model.put("formatVersion", snapshot.manifest().formatVersion());
    out.put("model", model);
    var access = new LinkedHashMap<String, Object>();
    access.put("mode", client.mode().id());
    access.put("serverMaximum", maximum.id());
    access.put("source", source.kind());
    access.put("includesUnsavedEdits", source.includesUnsavedEdits());
    out.put("access", access);
    var session = source.session();
    out.put("dirty", session.map(ModelSession::isDirty).orElse(false));
    out.put("pendingChangeCount", session.map(s -> s.pendingChanges().size()).orElse(0));
    var counts = new LinkedHashMap<String, Object>();
    counts.put("elements", snapshot.elements().size());
    counts.put("diagrams", snapshot.diagrams().size());
    counts.put("nodes", snapshot.nodes().size());
    counts.put("edges", snapshot.edges().size());
    out.put("counts", counts);
    var diagnostics = state.diagnostics();
    out.put(
        "diagnostics",
        Map.of(
            "errors", diagnostics.stream().filter(Diagnostic::isError).count(),
            "warnings", diagnostics.stream().filter(d -> !d.isError()).count()));
    out.put(
        "storageDiagnostics",
        source.storageDiagnostics().stream()
            .limit(20)
            .map(d -> Json.diagnostic(d, false))
            .toList());
    out.put("supported", supported());
    out.put(
        "limits",
        Map.of(
            "maxPageSize", MAX_PAGE,
            "maxIdsPerRequest", MAX_IDS,
            "maxOperationsPerChangeSet", ChangeSet.MAX_OPERATIONS));
    return out;
  }

  private static Map<String, Object> supported() {
    var kinds = new ArrayList<Map<String, Object>>();
    for (var kind : ElementKind.values()) {
      var entry = new LinkedHashMap<String, Object>();
      entry.put("kind", kind.jsonName());
      entry.put("relationship", kind.isRelationship());
      entry.put("ordered", UmlRules.isOrdered(kind));
      // Messages and combined fragments share one order: placements name either kind.
      if (UmlRules.orderGroup(kind).size() > 1)
        entry.put(
            "orderedWith",
            UmlRules.orderGroup(kind).stream().map(ElementKind::jsonName).sorted().toList());
      entry.put(
          "owners",
          kind == ElementKind.MODEL
              ? List.of()
              : UmlRules.allowedOwners(kind).stream().map(ElementKind::jsonName).sorted().toList());
      var properties = new ArrayList<Map<String, Object>>();
      for (var p : ElementProperties.of(kind))
        properties.add(Map.of("name", p.name(), "type", p.type().name().toLowerCase(Locale.ROOT)));
      // Tagged values are one optional text property per tag definition of the stereotype.
      if (kind == ElementKind.STEREOTYPE_APPLICATION)
        properties.add(Map.of("name", "values[<tagDefinitionId>]", "type", "text_or_null"));
      entry.put("properties", properties);
      kinds.add(entry);
    }
    var out = new LinkedHashMap<String, Object>();
    out.put("elementKinds", kinds);
    out.put(
        "diagramKinds", Arrays.stream(DiagramKind.values()).map(DiagramKind::jsonName).toList());
    out.put(
        "diagramOwners",
        UmlRules.DIAGRAM_OWNERS.stream().map(ElementKind::jsonName).sorted().toList());
    out.put(
        "nodeKinds", UmlRules.NODE_ELEMENTS.stream().map(ElementKind::jsonName).sorted().toList());
    out.put(
        "values",
        Map.of(
            "visibility", Arrays.stream(Visibility.values()).map(Visibility::jsonName).toList(),
            "direction",
                Arrays.stream(ParameterDirection.values())
                    .map(ParameterDirection::jsonName)
                    .toList(),
            "aggregation", Arrays.stream(Aggregation.values()).map(Aggregation::jsonName).toList(),
            "pseudostateKind",
                Arrays.stream(PseudostateKind.values()).map(PseudostateKind::jsonName).toList(),
            "messageSort", Arrays.stream(MessageSort.values()).map(MessageSort::jsonName).toList(),
            "interactionOperator",
                Arrays.stream(InteractionOperator.values())
                    .map(InteractionOperator::jsonName)
                    .toList(),
            "metaclasses",
                UmlRules.STEREOTYPABLE.stream().map(ElementKind::jsonName).sorted().toList(),
            "multiplicity",
                "lower or lower..upper with upper * for unbounded, e.g. 1, 0..1, 0..*"));
    return out;
  }

  private Map<String, Object> listChildren(Map<String, Object> arguments) {
    var a = new Args(arguments, "list_children", Set.of("ownerId", "cursor", "limit", "revision"));
    var page = page(a, query("list_children", a));
    var state = page.state;
    var owner = a.id("ownerId", false);
    if (owner == null) owner = state.snapshot().modelId();
    if (state.snapshot().element(owner).isEmpty())
      throw new ToolError("NOT_FOUND", "No element " + owner);
    var all = new ArrayList<Object>();
    all.addAll(state.diagrams(owner));
    all.addAll(state.children(owner));
    var result =
        page.result(
            all,
            item ->
                item instanceof Diagram d ? Json.summary(d) : Json.summary((Element) item, state));
    result.put("ownerId", owner.toString());
    return result;
  }

  private Map<String, Object> getElements(Map<String, Object> arguments) {
    var a = new Args(arguments, "get_elements", Set.of("ids", "revision"));
    var page = page(a, query("get_elements", a));
    var state = page.state;
    var found = new ArrayList<Object>();
    var missing = new ArrayList<String>();
    for (var item : a.list("ids", true, MAX_IDS)) {
      if (!(item instanceof String s))
        throw ToolError.invalid("get_elements: 'ids' must be strings");
      var id = Args.parseId(s, "get_elements: id");
      var element = state.snapshot().elements().get(id);
      var diagram = state.snapshot().diagrams().get(id);
      if (element != null) found.add(Json.detail(element, state));
      else if (diagram != null) found.add(Json.detail(diagram, state));
      else missing.add(s);
    }
    var out = envelope(state);
    out.put("items", found);
    out.put("missing", missing);
    return out;
  }

  private Map<String, Object> search(Map<String, Object> arguments) {
    var a =
        new Args(
            arguments,
            "search_elements",
            Set.of("query", "kinds", "scopeId", "inDocumentation", "cursor", "limit", "revision"));
    var text = a.string("query", true, 200);
    if (text.isBlank()) throw ToolError.invalid("search_elements: 'query' must not be blank");
    var kinds = EnumSet.noneOf(ElementKind.class);
    boolean diagrams = true;
    var given = a.list("kinds", false, 20);
    if (given != null && !given.isEmpty()) {
      diagrams = false;
      for (var k : given) {
        if (!(k instanceof String s))
          throw ToolError.invalid("search_elements: 'kinds' must be strings");
        if (s.equals("Diagram")) diagrams = true;
        else
          try {
            kinds.add(ElementKind.fromJson(s));
          } catch (IllegalArgumentException e) {
            throw ToolError.invalid("search_elements: unknown kind '" + s + "'");
          }
      }
    }
    var scopeId = a.id("scopeId", false);
    var inDocumentation = Boolean.TRUE.equals(a.bool("inDocumentation"));
    var page = page(a, query("search_elements", a));
    var state = page.state;
    if (scopeId != null && state.snapshot().element(scopeId).isEmpty())
      throw new ToolError("NOT_FOUND", "No element " + scopeId);
    boolean onlyDiagrams = diagrams && kinds.isEmpty() && given != null && !given.isEmpty();
    var hits =
        ModelSearch.search(
            state.snapshot(),
            state.index(),
            new ModelSearch.Query(text, scopeId, kinds, diagrams, inDocumentation));
    var shown = new ArrayList<ModelSearch.Hit>();
    for (var hit : hits) if (hit.diagram() || !onlyDiagrams) shown.add(hit);
    return page.result(
        shown,
        hit -> {
          Map<String, Object> summary;
          UUID ownerId;
          if (hit.diagram()) {
            var d = state.snapshot().diagrams().get(hit.id());
            summary = Json.summary(d);
            ownerId = d.ownerId();
          } else {
            var e = state.snapshot().elements().get(hit.id());
            summary = Json.summary(e, state);
            ownerId = e.ownerId();
          }
          summary.put("path", Json.ownerPath(ownerId, state));
          summary.put("match", hit.field());
          if (hit.field().equals("documentation")) summary.put("excerpt", hit.excerpt());
          return summary;
        });
  }

  /** Source and target of a relationship, in the relationship's direction. */
  static Optional<UUID[]> ends(Element e) {
    var ends = UmlRules.relationshipEnds(e);
    return ends.isEmpty() ? Optional.empty() : Optional.of(ends.toArray(UUID[]::new));
  }

  private Map<String, Object> relationships(Map<String, Object> arguments) {
    var a =
        new Args(
            arguments,
            "get_relationships",
            Set.of("id", "direction", "kinds", "cursor", "limit", "revision"));
    var id = a.id("id", true);
    var direction = Objects.requireNonNullElse(a.string("direction", false, 16), "both");
    if (!Set.of("both", "outgoing", "incoming").contains(direction))
      throw ToolError.invalid("get_relationships: 'direction' must be both, outgoing or incoming");
    var page = page(a, query("get_relationships", a));
    var state = page.state;
    if (state.snapshot().element(id).isEmpty())
      throw new ToolError("NOT_FOUND", "No element " + id);
    var candidates = new TreeSet<UUID>();
    for (var usage : state.index().incoming(id)) candidates.add(usage.sourceId());
    candidates.addAll(state.index().children(id));
    var rows = new ArrayList<Map<String, Object>>();
    for (var candidate : candidates) {
      var element = state.snapshot().elements().get(candidate);
      if (element == null) continue;
      var ends = ends(element);
      if (ends.isEmpty()) continue;
      var outgoing = id.equals(ends.get()[0]);
      var incoming = id.equals(ends.get()[1]);
      if (!outgoing && !incoming) continue;
      if (direction.equals("outgoing") && !outgoing) continue;
      if (direction.equals("incoming") && !incoming) continue;
      var row = new LinkedHashMap<String, Object>();
      row.put("id", element.id().toString());
      row.put("kind", element.kind().jsonName());
      row.put("label", element.label());
      row.put("sourceId", Objects.toString(ends.get()[0], null));
      row.put("targetId", Objects.toString(ends.get()[1], null));
      row.put("direction", outgoing && incoming ? "self" : outgoing ? "outgoing" : "incoming");
      var other = outgoing ? ends.get()[1] : ends.get()[0];
      state.snapshot().element(other).ifPresent(o -> row.put("otherLabel", o.label()));
      rows.add(row);
    }
    var result = page.result(rows, r -> r);
    result.put("id", id.toString());
    return result;
  }

  private Map<String, Object> usages(Map<String, Object> arguments) {
    var a = new Args(arguments, "find_usages", Set.of("id", "cursor", "limit", "revision"));
    var id = a.id("id", true);
    var page = page(a, query("find_usages", a));
    var state = page.state;
    var snapshot = state.snapshot();
    if (snapshot.element(id).isEmpty()) throw new ToolError("NOT_FOUND", "No element " + id);
    var rows = new ArrayList<Map<String, Object>>();
    for (var usage : new TreeSet<>(state.index().incoming(id))) {
      var row = new LinkedHashMap<String, Object>();
      row.put("type", "reference");
      row.put("sourceId", usage.sourceId().toString());
      row.put("field", usage.field());
      snapshot
          .element(usage.sourceId())
          .ifPresent(
              s -> {
                row.put("sourceKind", s.kind().jsonName());
                row.put("sourceLabel", s.label());
              });
      rows.add(row);
    }
    for (var view : new TreeSet<>(state.index().views(id))) {
      var row = new LinkedHashMap<String, Object>();
      var node = snapshot.nodes().get(view);
      var edge = snapshot.edges().get(view);
      var diagramId = node != null ? node.diagramId() : edge != null ? edge.diagramId() : null;
      row.put("type", node != null ? "node" : "edge");
      row.put("viewId", view.toString());
      row.put("diagramId", Objects.toString(diagramId, null));
      var diagram = diagramId == null ? null : snapshot.diagrams().get(diagramId);
      if (diagram != null) row.put("diagramName", diagram.name());
      rows.add(row);
    }
    var result = page.result(rows, r -> r);
    result.put("id", id.toString());
    return result;
  }

  private Map<String, Object> diagram(Map<String, Object> arguments) {
    var a = new Args(arguments, "get_diagram", Set.of("id", "cursor", "limit", "revision"));
    var id = a.id("id", true);
    var page = page(a, query("get_diagram", a));
    var state = page.state;
    var snapshot = state.snapshot();
    var diagram = snapshot.diagrams().get(id);
    if (diagram == null) throw new ToolError("NOT_FOUND", "No diagram " + id);
    var views = new ArrayList<UUID>(new TreeSet<>(state.index().diagramViews(id)));
    // Nodes before edges, so a page's edges usually refer to nodes already seen.
    views.sort(Comparator.comparing((UUID v) -> snapshot.nodes().containsKey(v) ? 0 : 1));
    var result =
        page.result(
            views,
            v -> {
              var row = new LinkedHashMap<String, Object>();
              var node = snapshot.nodes().get(v);
              var edge = snapshot.edges().get(v);
              row.put("type", node != null ? "node" : "edge");
              var elementId = node != null ? node.elementId() : edge.elementId();
              snapshot.element(elementId).ifPresent(e -> row.put("elementLabel", e.label()));
              row.put(
                  "record",
                  Json.java(
                      node != null
                          ? dev.architect.storage.RecordCodec.encode(node)
                          : dev.architect.storage.RecordCodec.encode(edge)));
              return row;
            });
    result.put("diagram", Json.detail(diagram, state));
    return result;
  }

  private Map<String, Object> validate(Map<String, Object> arguments) {
    var a =
        new Args(arguments, "validate_model", Set.of("severity", "cursor", "limit", "revision"));
    var severity = Objects.requireNonNullElse(a.string("severity", false, 16), "all");
    if (!Set.of("all", "error", "warning").contains(severity))
      throw ToolError.invalid("validate_model: 'severity' must be all, error or warning");
    var page = page(a, query("validate_model", a));
    var state = page.state;
    var structural = new HashSet<Object>();
    for (var d : state.structuralDiagnostics()) structural.add(Json.identity(d));
    var all =
        state.diagnostics().stream()
            .filter(d -> severity.equals("all") || d.isError() == severity.equals("error"))
            .toList();
    var result = page.result(all, d -> Json.diagnostic(d, structural.contains(Json.identity(d))));
    result.put("errors", state.diagnostics().stream().filter(Diagnostic::isError).count());
    result.put("warnings", state.diagnostics().stream().filter(d -> !d.isError()).count());
    result.put("structuralErrors", state.structuralDiagnostics().size());
    return result;
  }

  // Interchange (ADR 0008 §6): read-only; importing is done in the desktop or with the CLI.

  /** The largest XMI text an agent may pass for a preview, in characters. */
  static final int MAX_XMI_CHARS = 8 * 1024 * 1024;

  static final int MAX_REPORT = 500;

  private Map<String, Object> previewXmiImport(Map<String, Object> arguments) {
    var a =
        new Args(arguments, "preview_xmi_import", Set.of("xmi", "source", "targetId", "revision"));
    var xmi = a.string("xmi", true, MAX_XMI_CHARS);
    var source = a.string("source", true, 4096);
    var state = page(a, "preview_xmi_import").state;
    var target = a.id("targetId", false);
    XmiImport.Plan plan;
    try {
      plan =
          XmiImport.plan(
              state.snapshot(),
              target == null ? state.snapshot().modelId() : target,
              xmi.getBytes(StandardCharsets.UTF_8),
              source,
              UUID::randomUUID);
    } catch (XmiException e) {
      throw ToolError.invalid("preview_xmi_import: " + e.getMessage());
    } catch (IllegalArgumentException e) {
      throw ToolError.invalid("preview_xmi_import: " + e.getMessage());
    }
    var out = envelope(state);
    out.put("targetId", plan.targetId().toString());
    out.put("created", plan.created());
    out.put("updated", plan.updated());
    out.put("unchanged", plan.unchanged());
    var changes = new ArrayList<Map<String, Object>>();
    for (var e : plan.records()) {
      var change = new LinkedHashMap<String, Object>();
      change.put("change", state.snapshot().elements().containsKey(e.id()) ? "update" : "create");
      change.put("id", e.id().toString());
      change.put("kind", e.kind().jsonName());
      change.put("label", e.label());
      change.put("ownerId", e.ownerId().toString());
      ExternalIds.of(e).map(ExternalIds.Identity::id).ifPresent(id -> change.put("xmiId", id));
      changes.add(change);
    }
    out.put("changes", changes.size() > MAX_REPORT ? changes.subList(0, MAX_REPORT) : changes);
    out.put("idsAreIllustrative", true);
    var report = new ArrayList<Map<String, Object>>();
    for (var loss : plan.report().subList(0, Math.min(MAX_REPORT, plan.report().size()))) {
      var entry = new LinkedHashMap<String, Object>();
      entry.put("code", loss.code());
      entry.put("xmiId", loss.externalId());
      entry.put("metaclass", loss.metaclass());
      entry.put("message", loss.message());
      report.add(entry);
    }
    out.put("report", report);
    out.put("reportEntries", plan.report().size());
    out.put("truncated", changes.size() > MAX_REPORT || plan.report().size() > MAX_REPORT);
    out.put(
        "newDiagnostics", plan.diagnostics().stream().map(d -> Json.diagnostic(d, false)).toList());
    return out;
  }

  private Map<String, Object> exportXmi(Map<String, Object> arguments) {
    var a = new Args(arguments, "export_xmi", Set.of("revision"));
    var state = page(a, "export_xmi").state;
    var result = XmiExport.write(state.snapshot());
    var out = envelope(state);
    out.put("xmi", result.xmi());
    out.put("report", result.report().stream().map(Loss::toString).toList());
    return out;
  }

  // Change sets.

  private Map<String, Object> preview(Map<String, Object> arguments) {
    var a =
        new Args(
            arguments,
            "preview_change_set",
            Set.of("operations", "expectedRevision", "expectedSessionId"));
    var operations = a.list("operations", true, ChangeSet.MAX_OPERATIONS);
    var lock = source.session().<Object>map(s -> s).orElse(source);
    synchronized (lock) {
      var state = remember(source.state());
      checkRevision(a, state, false);
      var built = ChangeSet.build(operations, state, UUID::randomUUID);
      var out = envelope(state);
      try {
        var preview = source.preview(built.commands());
        out.put("outcome", "valid");
        out.put("previewToken", previewToken(state, operations));
        out.put("ids", aliases(built.aliases()));
        out.put("idsAreIllustrative", true);
        out.put("changes", Json.changes(preview.delta()));
        out.put(
            "newDiagnostics",
            preview.newDiagnostics().stream().map(d -> Json.diagnostic(d, false)).toList());
      } catch (CommandException e) {
        out.put("outcome", "rejected");
        out.put("code", e.code());
        out.put("problems", problems(e));
      }
      return out;
    }
  }

  private static Map<String, String> aliases(Map<String, UUID> aliases) {
    var out = new TreeMap<String, String>();
    aliases.forEach((k, v) -> out.put(k, v.toString()));
    return out;
  }

  private static List<Map<String, Object>> problems(CommandException e) {
    return e.problems().stream().map(d -> Json.diagnostic(d, false)).toList();
  }

  private void checkRevision(Args a, ModelState state, boolean required) {
    var session = a.string("expectedSessionId", false, 36);
    if (session != null && !session.equals(state.sessionId().toString()))
      throw new ToolError(
          "SESSION_MISMATCH",
          "The model session changed (the model was reopened); re-read the model",
          Map.of("sessionId", state.sessionId().toString(), "revision", state.revision()));
    var revision = a.integer("expectedRevision", required, 0, Long.MAX_VALUE);
    if (revision != null && revision != state.revision()) throw stale(revision, state);
  }

  private static ToolError stale(long expected, ModelState state) {
    return new ToolError(
        "STALE_REVISION",
        "The model is at revision "
            + state.revision()
            + ", not the expected revision "
            + expected
            + "; re-read the model and retry",
        Map.of(
            "expectedRevision", expected,
            "sessionId", state.sessionId().toString(),
            "revision", state.revision()));
  }

  /** Binds a preview to the session, revision and exact operations; unforgeable by agents. */
  private String previewToken(ModelState state, List<?> operations) {
    try {
      var mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(previewKey, "HmacSHA256"));
      var text = state.sessionId() + "|" + state.revision() + "|" + Json.canonical(operations);
      return HexFormat.of().formatHex(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }

  private ModelSession writableSession() {
    return source
        .session()
        .orElseThrow(() -> new ToolError("ACCESS_DENIED", "This server is read-only"));
  }

  private Map<String, Object> apply(AgentClient client, Map<String, Object> arguments) {
    var a =
        new Args(
            arguments,
            "apply_change_set",
            Set.of(
                "operations",
                "expectedRevision",
                "expectedSessionId",
                "idempotencyKey",
                "label",
                "previewToken"));
    var operations = a.list("operations", true, ChangeSet.MAX_OPERATIONS);
    a.integer("expectedRevision", true, 0, Long.MAX_VALUE);
    var label = a.string("label", false, 200);
    var key = idempotencyKey(a);
    var session = writableSession();
    var receipt =
        receipts.begin(
            client.id(), key, "apply_change_set", Json.sha256(Json.canonical(arguments)));
    if (!receipt.fresh) return replay(client, receipt);
    try {
      CommitResult result;
      ModelState before;
      ChangeSet.Built built;
      synchronized (session) {
        recheck(client);
        before = remember(source.state());
        checkRevision(a, before, true);
        built = ChangeSet.build(operations, before, UUID::randomUUID);
        if (built.deletes()) {
          var token = a.string("previewToken", false, 64);
          if (token == null)
            throw new ToolError(
                "PREVIEW_REQUIRED",
                "Change sets that delete need the previewToken of a preview_change_set call with"
                    + " the same operations at this revision; review its changes first");
          if (!MessageDigest.isEqual(
              token.getBytes(StandardCharsets.UTF_8),
              previewToken(before, operations).getBytes(StandardCharsets.UTF_8)))
            throw new ToolError(
                "PREVIEW_MISMATCH",
                "The previewToken does not belong to these operations at this revision; preview"
                    + " again");
        }
        result =
            session.execute(
                agentLabel(client, label == null ? defaultLabel(built) : label),
                before.revision(),
                built.commands());
      }
      var after = remember(result.state());
      var out = envelope(after);
      out.put("outcome", result.changed() ? "applied" : "unchanged");
      out.put("operationId", receipt.operationId.toString());
      out.put("transactionId", result.changed() ? result.transaction().id().toString() : null);
      out.put("ids", aliases(built.aliases()));
      out.put("created", Json.ids(result.created()));
      out.put("changes", Json.changes(result.delta()));
      out.put(
          "newDiagnostics",
          Json.added(before.diagnostics(), after.diagnostics()).stream()
              .map(d -> Json.diagnostic(d, false))
              .toList());
      out.put("dirty", session.isDirty());
      out.put("saved", false);
      receipts.complete(
          receipt,
          Receipts.Status.APPLIED,
          result.changed() ? result.transaction().id() : null,
          out);
      activity.record(
          client,
          "apply_change_set",
          receipt.operationId.toString(),
          result.changed() ? result.transaction().id() : null,
          out.get("outcome").toString(),
          result.transaction().label(),
          result.delta().changedIds(),
          after.revision());
      return out;
    } catch (CommandException e) {
      throw reject(client, receipt, "apply_change_set", engineError(e));
    } catch (ToolError e) {
      throw reject(client, receipt, "apply_change_set", e);
    } catch (IllegalStateException e) {
      throw reject(
          client, receipt, "apply_change_set", new ToolError("SESSION_CLOSED", e.getMessage()));
    }
  }

  private static String defaultLabel(ChangeSet.Built built) {
    var commands = built.commands();
    return commands.size() == 1 ? commands.getFirst().label() : commands.size() + " edits";
  }

  private static String agentLabel(AgentClient client, String label) {
    return "Agent " + client.name() + ": " + label;
  }

  private static ToolError engineError(CommandException e) {
    var details = new LinkedHashMap<String, Object>();
    details.put("problems", problems(e));
    if (e instanceof StaleRevisionException s) {
      details.put("expectedRevision", s.expected());
      details.put("revision", s.actual());
      return new ToolError("STALE_REVISION", e.getMessage(), details);
    }
    var code = e.code().startsWith("UNDO_") ? e.code() : "REJECTED";
    return new ToolError(code, e.getMessage(), details);
  }

  private ToolError reject(AgentClient client, Receipts.Receipt receipt, String tool, ToolError e) {
    var out = new LinkedHashMap<String, Object>();
    out.put("error", e.toJson());
    receipts.complete(
        receipt,
        e.code().equals("SAVE_FAILED") || e.code().equals("RECOVERY_REQUIRED")
            ? Receipts.Status.FAILED
            : Receipts.Status.REJECTED,
        null,
        out);
    activity.record(
        client,
        tool,
        receipt.operationId.toString(),
        null,
        e.code().equals("ACCESS_DENIED") ? "denied" : "rejected",
        e.code(),
        List.of(),
        -1);
    var details = new LinkedHashMap<String, Object>(e.details());
    details.put("operationId", receipt.operationId.toString());
    return new ToolError(e.code(), e.getMessage(), details);
  }

  private Map<String, Object> replay(AgentClient client, Receipts.Receipt receipt) {
    var out = new LinkedHashMap<>(receipt.result);
    out.put("replayed", true);
    out.put("operationStatus", receipt.status.id);
    activity.record(
        client,
        receipt.tool,
        receipt.operationId.toString(),
        receipt.transactionId,
        "replayed",
        "",
        List.of(),
        -1);
    return out;
  }

  private static String idempotencyKey(Args a) {
    var key = a.string("idempotencyKey", true, 128);
    if (!key.matches("[A-Za-z0-9._:-]{1,128}"))
      throw ToolError.invalid("'idempotencyKey' must be 1-128 characters of A-Z a-z 0-9 . _ : -");
    return key;
  }

  private Map<String, Object> save(AgentClient client, Map<String, Object> arguments) {
    var a =
        new Args(
            arguments,
            "save_model",
            Set.of("expectedRevision", "expectedSessionId", "dryRun", "idempotencyKey"));
    var dryRun = Boolean.TRUE.equals(a.bool("dryRun"));
    var key = a.has("idempotencyKey") ? idempotencyKey(a) : null;
    var session = writableSession();
    Receipts.Receipt receipt = null;
    if (key != null && !dryRun) {
      receipt =
          receipts.begin(client.id(), key, "save_model", Json.sha256(Json.canonical(arguments)));
      if (!receipt.fresh) return replay(client, receipt);
    }
    try {
      synchronized (session) {
        recheck(client);
        var state = remember(source.state());
        checkRevision(a, state, false);
        var pending = session.pendingChanges();
        var out = envelope(state);
        // A shared session saves everyone's edits, so the pending changes are listed in full.
        out.put("pendingChanges", Json.changes(pending));
        if (dryRun) {
          out.put("outcome", "preview");
          out.put("dirty", session.isDirty());
          return out;
        }
        dev.architect.storage.SaveResult saved;
        try {
          saved = session.save();
        } catch (ExternalChangeException e) {
          throw new ToolError(
              "EXTERNAL_CHANGE",
              "Files changed on disk since they were loaded; nothing was written. Ask the user to"
                  + " reload in the desktop (or restart this server) and retry",
              Map.of("paths", e.paths()));
        } catch (IOException e) {
          if (session.status() == ModelSession.Status.RECOVERY_REQUIRED)
            throw new ToolError(
                "RECOVERY_REQUIRED",
                "The save failed during its journaled transaction; the model needs recovery"
                    + " before editing continues: "
                    + e.getMessage());
          throw new ToolError("SAVE_FAILED", "The save failed: " + e.getMessage());
        }
        out.put("outcome", "saved");
        out.put("written", saved.written());
        out.put("deleted", saved.deleted());
        out.put("dirty", session.isDirty());
        out.put("gitCommit", false);
        UUID operation = receipt == null ? UUID.randomUUID() : receipt.operationId;
        out.put("operationId", operation.toString());
        if (receipt != null) receipts.complete(receipt, Receipts.Status.SAVED, null, out);
        activity.record(
            client,
            "save_model",
            operation.toString(),
            null,
            "saved",
            saved.written().size() + " written, " + saved.deleted().size() + " deleted",
            pending.changedIds(),
            state.revision());
        return out;
      }
    } catch (ToolError e) {
      if (receipt != null) throw reject(client, receipt, "save_model", e);
      activity.record(client, "save_model", null, null, "rejected", e.code(), List.of(), -1);
      throw e;
    } catch (IllegalStateException e) {
      var error = new ToolError("SESSION_CLOSED", e.getMessage());
      if (receipt != null) throw reject(client, receipt, "save_model", error);
      throw error;
    }
  }

  private Map<String, Object> status(AgentClient client, Map<String, Object> arguments) {
    var a = new Args(arguments, "get_operation_status", Set.of("idempotencyKey", "operationId"));
    var key = a.string("idempotencyKey", false, 128);
    var operation = a.id("operationId", false);
    if ((key == null) == (operation == null))
      throw ToolError.invalid(
          "get_operation_status needs exactly one of idempotencyKey or operationId");
    var receipt =
        key != null
            ? receipts.byKey(client.id(), key)
            : receipts.byOperation(operation).filter(r -> r.clientId.equals(client.id()));
    var out = new LinkedHashMap<String, Object>();
    out.put("schemaVersion", SCHEMA_VERSION);
    var state = source.state();
    out.put("sessionId", state.sessionId().toString());
    out.put("revision", state.revision());
    if (receipt.isEmpty()) {
      out.put("status", "unknown");
      out.put(
          "message",
          "No receipt: it expired, the server restarted, or it never arrived. Re-read the model"
              + " before deciding whether to retry.");
      return out;
    }
    out.putAll(receipt.get().toJson());
    out.put("result", receipt.get().result);
    return out;
  }

  private Map<String, Object> undo(AgentClient client, Map<String, Object> arguments) {
    var a =
        new Args(
            arguments,
            "undo_change_set",
            Set.of("operationId", "expectedRevision", "expectedSessionId", "idempotencyKey"));
    var operation = a.id("operationId", true);
    var key = idempotencyKey(a);
    var session = writableSession();
    var receipt =
        receipts.begin(client.id(), key, "undo_change_set", Json.sha256(Json.canonical(arguments)));
    if (!receipt.fresh) return replay(client, receipt);
    try {
      var target =
          receipts
              .byOperation(operation)
              .filter(r -> r.tool.equals("apply_change_set"))
              .orElseThrow(
                  () ->
                      new ToolError(
                          "UNDO_UNAVAILABLE",
                          "No applied change set " + operation + " is known to this session"));
      if (!target.clientId.equals(client.id()))
        throw new ToolError("ACCESS_DENIED", "Agents can undo only their own change sets");
      if (target.status != Receipts.Status.APPLIED || target.transactionId == null)
        throw new ToolError(
            "UNDO_UNAVAILABLE",
            "Change set " + operation + " is " + target.status.id + " and cannot be undone");
      CommitResult result;
      synchronized (session) {
        recheck(client);
        var state = remember(source.state());
        checkRevision(a, state, false);
        var label =
            session.history().stream()
                .filter(t -> t.id().equals(target.transactionId))
                .findFirst()
                .map(Transaction::label)
                .orElse("change set");
        result = session.undoTransaction(target.transactionId, "Undo " + label, state.revision());
      }
      receipts.complete(target, Receipts.Status.UNDONE, target.transactionId, target.result);
      var after = remember(result.state());
      var out = envelope(after);
      out.put("outcome", "undone");
      out.put("operationId", receipt.operationId.toString());
      out.put("undoneOperationId", operation.toString());
      out.put("transactionId", result.transaction().id().toString());
      out.put("changes", Json.changes(result.delta()));
      out.put("dirty", session.isDirty());
      receipts.complete(receipt, Receipts.Status.APPLIED, null, out);
      activity.record(
          client,
          "undo_change_set",
          receipt.operationId.toString(),
          result.transaction().id(),
          "undone",
          result.transaction().label(),
          result.delta().changedIds(),
          after.revision());
      return out;
    } catch (CommandException e) {
      throw reject(client, receipt, "undo_change_set", engineError(e));
    } catch (ToolError e) {
      throw reject(client, receipt, "undo_change_set", e);
    } catch (IllegalStateException e) {
      throw reject(
          client, receipt, "undo_change_set", new ToolError("SESSION_CLOSED", e.getMessage()));
    }
  }
}
