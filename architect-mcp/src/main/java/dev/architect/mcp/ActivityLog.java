package dev.architect.mcp;

import java.time.*;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Local, in-memory history of agent tool calls: who, what, which records and with what outcome. It
 * never holds credentials or model text, and it is never written to the model directory.
 */
public final class ActivityLog {
  /**
   * One tool call.
   *
   * @param operationId the receipt ID of a mutation, or null for reads
   * @param transactionId the engine transaction it produced, or null
   * @param outcome {@code ok}, {@code applied}, {@code replayed}, {@code saved}, {@code undone},
   *     {@code rejected}, {@code denied} or {@code failed}
   * @param changedIds IDs of records the call changed (bounded)
   * @param revision the model revision after the call, or -1 if unknown
   */
  public record Entry(
      Instant time,
      String clientId,
      String clientName,
      String tool,
      String operationId,
      UUID transactionId,
      String outcome,
      String detail,
      List<UUID> changedIds,
      long revision) {
    public Entry {
      changedIds = List.copyOf(changedIds);
    }

    public boolean isMutation() {
      return operationId != null;
    }
  }

  private static final int MAX_CHANGED_IDS = 50;
  private final int capacity;
  private final Clock clock;
  private final Deque<Entry> entries = new ArrayDeque<>();
  private final List<Consumer<Entry>> listeners = new CopyOnWriteArrayList<>();

  public ActivityLog(int capacity, Clock clock) {
    if (capacity < 1) throw new IllegalArgumentException("Capacity must be positive");
    this.capacity = capacity;
    this.clock = Objects.requireNonNull(clock);
  }

  public ActivityLog() {
    this(500, Clock.systemUTC());
  }

  void record(
      AgentClient client,
      String tool,
      String operationId,
      UUID transactionId,
      String outcome,
      String detail,
      Collection<UUID> changed,
      long revision) {
    var entry =
        new Entry(
            clock.instant(),
            client.id(),
            client.name(),
            tool,
            operationId,
            transactionId,
            outcome,
            detail,
            changed.stream().limit(MAX_CHANGED_IDS).toList(),
            revision);
    synchronized (this) {
      entries.addLast(entry);
      while (entries.size() > capacity) entries.removeFirst();
    }
    for (var l : listeners) l.accept(entry);
  }

  /** Entries, oldest first. */
  public synchronized List<Entry> entries() {
    return List.copyOf(entries);
  }

  /** Called on the recording thread for every new entry. */
  public void addListener(Consumer<Entry> listener) {
    listeners.add(Objects.requireNonNull(listener));
  }

  public void removeListener(Consumer<Entry> listener) {
    listeners.remove(listener);
  }
}
