package com.karolex.hytech.grid.api;

/** What the world thread asks the engine; answered with a future. */
public sealed interface GridQuery<R> {
    /** The values of one element now. */
    record Element(long id) implements GridQuery<Reading> {
    }

    /** Engine statistics, for the debug command. */
    record Stats() implements GridQuery<EngineStats> {
    }

    /**
     * What a player's multimeter shows now: a reading of kind METER with the values "value" (V, A, Hz or Ohm; signed for DC,
     * RMS for AC), "over" (1: out of range, shown as OL), "blown" (1: its fuse is gone), "connected" (0: not connected).
     * A DC mode on AC reads 0, an AC mode on DC reads 0, like a real one.
     */
    record Meter(java.util.UUID player) implements GridQuery<Reading> {
    }
}
