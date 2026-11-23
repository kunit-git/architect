package dev.architect.storage;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

/** The statistics' percentiles; collection itself is off in the test suite. */
class TraceStatsTest {
  @Test
  void percentilesAreNearestRank() {
    double[] ten = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10};
    assertEquals(5, Trace.Stats.percentile(ten, 0.5));
    assertEquals(10, Trace.Stats.percentile(ten, 0.95));
    assertEquals(7, Trace.Stats.percentile(new double[] {7}, 0.95));
    assertEquals(0, Trace.Stats.percentile(new double[0], 0.5));
  }

  @Test
  void offByDefaultRecordsNothing() {
    assertFalse(Trace.Stats.ENABLED);
    Trace.Stats.record("anything", 12.0, 1);
    try (var t = Trace.Stats.start("timed")) {}
    assertTrue(Trace.Stats.summary().isEmpty());
  }
}
