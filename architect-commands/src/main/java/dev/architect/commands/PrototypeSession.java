package dev.architect.commands;

import dev.architect.model.*;
import java.util.*;

/** Disposable in-memory toolkit spike. No persistence, production commands or undo contract. */
public final class PrototypeSession {
  private final UUID sessionId = UUID.randomUUID();
  private List<SampleElement> elements = SampleModel.load();
  private long revision;

  public record Snapshot(UUID sessionId, long revision, List<SampleElement> elements) {}

  public synchronized Snapshot snapshot() {
    return new Snapshot(sessionId, revision, elements);
  }

  public synchronized void rename(UUID id, String name) {
    var existing =
        elements.stream()
            .filter(e -> e.id().equals(id))
            .findFirst()
            .orElseThrow(() -> new IllegalArgumentException("Unknown element"));
    var replacement = existing.renamed(name);
    if (replacement.equals(existing)) return;
    elements = elements.stream().map(e -> e.id().equals(id) ? replacement : e).toList();
    revision++;
  }
}
