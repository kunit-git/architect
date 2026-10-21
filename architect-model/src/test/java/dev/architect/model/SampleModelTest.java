package dev.architect.model;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;

class SampleModelTest {
  @Test
  void fixtureHasStableIdentitiesOwnershipAndUnicode() {
    var elements = SampleModel.load();
    assertEquals(elements, SampleModel.load());
    assertEquals(6, elements.size());
    var ids = new HashSet<UUID>();
    elements.forEach(e -> assertTrue(ids.add(e.id())));
    assertEquals(1, elements.stream().filter(e -> e.ownerId() == null).count());
    elements.stream()
        .filter(e -> e.ownerId() != null)
        .forEach(e -> assertTrue(ids.contains(e.ownerId())));
    assertTrue(elements.stream().anyMatch(e -> e.name().equals("Réservable")));
    assertThrows(UnsupportedOperationException.class, () -> elements.clear());
  }

  @Test
  void renameRetainsIdentityAndRejectsBlankNames() {
    var original = SampleModel.load().get(1);
    var changed = original.renamed("注文");
    assertEquals(original.id(), changed.id());
    assertEquals(original.ownerId(), changed.ownerId());
    assertEquals("注文", changed.name());
    assertThrows(IllegalArgumentException.class, () -> original.renamed("  "));
    assertThrows(NullPointerException.class, () -> original.renamed(null));
  }
}
