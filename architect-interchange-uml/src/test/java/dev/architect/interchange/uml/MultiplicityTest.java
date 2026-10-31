package dev.architect.interchange.uml;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class MultiplicityTest {
  @Test
  void aBareStarIsZeroOrMoreAndExportsCanonically() {
    assertEquals(Multiplicity.MANY, Multiplicity.parse("*"));
    assertEquals("0..*", Multiplicity.parse("*").toString());
    assertEquals(new Multiplicity(2, Multiplicity.UNBOUNDED), Multiplicity.parse("2..*"));
    assertThrows(IllegalArgumentException.class, () -> Multiplicity.parse("1..1"));
    assertThrows(IllegalArgumentException.class, () -> Multiplicity.parse("*..1"));
  }
}
