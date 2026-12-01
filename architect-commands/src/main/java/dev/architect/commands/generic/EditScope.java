package dev.architect.commands.generic;

import dev.architect.model.generic.Diagram;
import dev.architect.model.generic.EdgeView;
import dev.architect.model.generic.Item;
import dev.architect.model.generic.NodeView;
import dev.architect.model.generic.StereotypeId;
import dev.architect.model.generic.Value;
import dev.architect.model.generic.Value.*;
import dev.architect.profiles.*;
import dev.architect.profiles.model.*;
import java.util.*;
import java.util.function.Supplier;

/**
 * The working copy of one transaction. Edits read the current content (including earlier edits of
 * the same transaction) and record changes here; nothing reaches the model until the whole
 * transaction is accepted. The current snapshot and its index are materialized on demand and kept
 * until the next change.
 */
public final class EditScope {
  private final State base;
  private final Supplier<UUID> ids;
  private final Snapshot.Builder builder;
  private final List<UUID> created = new ArrayList<>();
  private final Set<UUID> issued = new HashSet<>();
  private final Set<UUID> members = new HashSet<>();
  private boolean changed;
  private Snapshot current;
  private Index index;

  EditScope(State base, Supplier<UUID> ids) {
    this.base = base;
    this.ids = ids;
    this.builder = base.snapshot().edit();
    this.current = base.snapshot();
    this.index = base.index();
  }

  /** The committed state this transaction started from. */
  public State base() {
    return base;
  }

  /** The content with this transaction's changes so far. */
  public Snapshot snapshot() {
    if (current == null) current = builder.build();
    return current;
  }

  /** The index of {@link #snapshot()}. */
  public Index index() {
    if (index == null) index = Index.of(snapshot());
    return index;
  }

  public ProfileEnvironment env() {
    return snapshot().environment();
  }

  public Optional<Item> item(UUID id) {
    return snapshot().item(id);
  }

  /**
   * The item, or a {@code NOT_FOUND} rejection; a {@code LIBRARY_READ_ONLY} rejection for an item
   * of a resident library, which a model shows and references but never edits (ADR 0018), and a
   * {@code FOREIGN_READ_ONLY} rejection for an item of another model of the project, which it shows
   * and references but never edits, owns or moves (docs/projects.md).
   */
  public Item require(UUID id) {
    var item = item(id).orElse(null);
    if (item == null) {
      var foreign = base.foreign().find(id);
      if (foreign.isPresent()) throw foreignReadOnly(foreign.get());
      throw Reject.of(Reject.NOT_FOUND, "No item " + id, id);
    }
    if (snapshot().isResident(id)) throw readOnly(item);
    return item;
  }

  private static dev.architect.commands.CommandException foreignReadOnly(
      dev.architect.profiles.model.ForeignModels.Foreign foreign) {
    var id = foreign.item().id();
    return Reject.of(
        Reject.FOREIGN_READ_ONLY,
        "The item "
            + id
            + " belongs to the model '"
            + foreign.modelName()
            + "' and is read-only here; edit it in its own model",
        id);
  }

  /**
   * Rejects writing a record with {@code id} when it is an item of another model of the project:
   * this model's own record would take its place here, a local copy that edits it.
   */
  private void rejectForeignId(UUID id) {
    var foreign = base.foreign();
    if (foreign == dev.architect.profiles.model.ForeignModels.NONE) return;
    var found = foreign.find(id);
    if (found.isPresent()) throw foreignReadOnly(found.get());
  }

  private dev.architect.commands.CommandException readOnly(Item item) {
    var library = env().libraryOf(item.id()).map(Library::label).orElse("a library");
    return Reject.of(
        Reject.LIBRARY_READ_ONLY,
        "The item " + item.id() + " belongs to " + library + " and cannot be edited",
        item.id());
  }

  /**
   * An item a view may show: one of the model's own, else an item of another model of the project
   * (docs/projects.md), which is then declared in the root's {@link ForeignRefs} table. Never
   * editable through this scope; a {@code NOT_FOUND} rejection if neither has it.
   */
  public Item requireShown(UUID id) {
    var own = item(id);
    if (own.isPresent()) return own.get();
    var found = base.foreign().find(id);
    if (found.isEmpty()) throw Reject.of(Reject.NOT_FOUND, "No item " + id, id);
    declareForeign(Set.of(id));
    return found.get().item();
  }

  public Diagram requireDiagram(UUID id) {
    var d = snapshot().diagrams().get(id);
    if (d == null) throw Reject.of(Reject.NOT_FOUND, "No diagram " + id, id);
    return d;
  }

  /**
   * The diagram, if it is drawn; a {@code NOT_GRAPHICAL} rejection for a table or matrix, which has
   * no shapes or lines.
   */
  public Diagram requireGraphical(UUID id) {
    var d = requireDiagram(id);
    var type = env().diagramType(d.type());
    if (type.isPresent() && !type.get().graphical())
      throw Reject.of(
          Reject.NOT_GRAPHICAL, d.name() + " is a " + type.get().kind() + ", not a drawing", id);
    return d;
  }

  /** A fresh ID not used by any record or structured member, nor issued in this transaction. */
  public UUID newId() {
    for (int attempt = 0; attempt < 100; attempt++) {
      var id = ids.get();
      if (!inUse(id) && issued.add(id)) return id;
    }
    throw new IllegalStateException("The ID generator keeps returning IDs that are in use");
  }

  /**
   * True if a record or structured member of the base state has this ID, or this transaction issued
   * it or stored a member with it. Constant time: IDs freed by a deletion in this transaction are
   * not reused.
   */
  public boolean inUse(UUID id) {
    return base.snapshot().contains(id)
        || base.snapshot().environment().isResident(id)
        || !base.index().memberOwners(id).isEmpty()
        || issued.contains(id)
        || members.contains(id);
  }

  /** Reserves a caller-chosen ID, rejecting one that is in use. */
  UUID claim(UUID id) {
    if (id == null) return newId();
    if (inUse(id)) throw Reject.of(Reject.DUPLICATE_ID, "The ID " + id + " is in use", id);
    rejectForeignId(id);
    issued.add(id);
    return id;
  }

  public void put(Item item) {
    if (env().isResident(item.id())) throw readOnly(item);
    // A record that is neither the model's nor issued here may be another model's item.
    if (!base.snapshot().contains(item.id()) && !issued.contains(item.id()))
      rejectForeignId(item.id());
    builder.put(item);
    for (var v : item.values().values()) collectMembers(v);
    touch();
    registerForeign(item);
  }

  /** The other models of the project, read-only (docs/projects.md). */
  public dev.architect.profiles.model.ForeignModels foreign() {
    return base.foreign();
  }

  /**
   * Records in the root item's {@link ForeignRefs} table every target of {@code item}'s references
   * that is an item of another model of the project, so the reference is known to be cross-model.
   */
  private void registerForeign(Item item) {
    var foreign = base.foreign();
    if (foreign == dev.architect.profiles.model.ForeignModels.NONE) return;
    var targets = new LinkedHashSet<UUID>();
    for (var v : item.values().values()) refs(v, targets);
    declareForeign(targets);
  }

  private void declareForeign(Set<UUID> targets) {
    var foreign = base.foreign();
    if (targets.isEmpty()) return;
    var current = snapshot();
    var rootId = current.modelId();
    var root = current.item(rootId);
    if (root.isEmpty()) return;
    var table = new TreeMap<>(ForeignRefs.of(root.get()));
    boolean changed = false;
    for (var id : targets) {
      if (current.itemMap().containsKey(id) || table.containsKey(id)) continue;
      var found = foreign.find(id);
      if (found.isEmpty()) continue;
      var f = found.get();
      var name =
          env().stereotype(f.item().stereotype()).isPresent()
              ? Names.storedName(env(), f.item())
              : foreign.sourceName(f, env());
      table.put(id, new ForeignRefs.Entry(f.model(), f.item().stereotype(), name));
      changed = true;
    }
    if (!changed) return;
    builder.put(ForeignRefs.with(root.get(), table));
    touch();
  }

  private static void refs(Value value, Set<UUID> out) {
    if (value instanceof Value.Ref r) out.add(r.target());
    else if (value instanceof Many m) m.values().forEach(v -> refs(v, out));
    else if (value instanceof Struct s) s.fields().values().forEach(v -> refs(v, out));
  }

  private void collectMembers(Value value) {
    if (value instanceof Many m) m.values().forEach(this::collectMembers);
    else if (value instanceof Struct s) {
      if (s.memberId() != null) members.add(s.memberId());
      s.fields().values().forEach(this::collectMembers);
    }
  }

  public void put(Diagram diagram) {
    builder.put(diagram);
    touch();
  }

  public void put(NodeView node) {
    builder.put(node);
    touch();
  }

  public void put(EdgeView edge) {
    builder.put(edge);
    touch();
  }

  public void removeItem(UUID id) {
    builder.removeItem(id);
    touch();
  }

  public void removeDiagram(UUID id) {
    builder.removeDiagram(id);
    touch();
  }

  public void removeView(UUID id) {
    builder.removeView(id);
    touch();
  }

  public void binding(Binding binding) {
    builder.binding(binding);
    touch();
  }

  private void touch() {
    changed = true;
    current = null;
    index = null;
  }

  void created(UUID id) {
    created.add(id);
  }

  List<UUID> createdIds() {
    return List.copyOf(created);
  }

  Delta delta() {
    return changed ? Delta.between(base.snapshot(), snapshot()) : Delta.EMPTY;
  }

  /**
   * {@code value} for property {@code p} with fresh member IDs for identified structures that have
   * none, and the declared defaults of absent structure fields.
   */
  public Value withMemberIds(PropertyDescriptor p, Value value) {
    return Values.withMemberIds(p, value, this::newId);
  }

  /** The declared defaults of {@code stereotype}'s properties, with member IDs. */
  public SortedMap<String, Value> defaults(StereotypeId stereotype) {
    var out = new TreeMap<String, Value>();
    for (var p : env().properties(stereotype))
      if (p.defaultValue() != null && !p.derived())
        out.put(p.key(), withMemberIds(p, p.defaultValue()));
    return out;
  }

  /**
   * {@code values} with the next value of each sequence property of {@code stereotype} it does not
   * set, counting the items already put in this transaction.
   */
  public SortedMap<String, Value> withSequences(
      StereotypeId stereotype, SortedMap<String, Value> values) {
    return Sequences.assign(env(), snapshot(), stereotype, values);
  }

  /** The descriptor of {@code key}, or an {@code UNKNOWN_PROPERTY} rejection. */
  public PropertyDescriptor property(StereotypeId stereotype, String key) {
    return env()
        .property(stereotype, key)
        .orElseThrow(
            () -> Reject.of(Reject.UNKNOWN_PROPERTY, key + " is not a property of " + stereotype));
  }

  /** The stereotype, or a rejection when it is unknown or abstract. */
  public Stereotype concrete(StereotypeId id) {
    var s =
        env()
            .stereotype(id)
            .orElseThrow(() -> Reject.of(Reject.UNKNOWN_STEREOTYPE, id + " is not in the profile"));
    if (s.isAbstract()) throw Reject.of(Reject.ABSTRACT_STEREOTYPE, id + " is abstract");
    return s;
  }
}
