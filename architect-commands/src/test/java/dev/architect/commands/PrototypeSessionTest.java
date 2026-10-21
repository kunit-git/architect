package dev.architect.commands;

import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class PrototypeSessionTest {
  @Test
  void snapshotsStayImmutableAndRejectedEditsDoNotChangeRevision() {
    var session = new PrototypeSession();
    var before = session.snapshot();
    var id = before.elements().get(1).id();
    session.rename(id, "Renamed");
    var after = session.snapshot();
    assertEquals(before.sessionId(), after.sessionId());
    assertEquals(1, after.revision());
    assertEquals("Order", before.elements().get(1).name());
    assertEquals("Renamed", after.elements().get(1).name());
    session.rename(id, "Renamed");
    assertEquals(after, session.snapshot());
    assertThrows(IllegalArgumentException.class, () -> session.rename(id, " "));
    assertThrows(IllegalArgumentException.class, () -> session.rename(UUID.randomUUID(), "New"));
    assertEquals(after, session.snapshot());
  }
}
