package com.karolex.hydrodynamics.grid.api;

/** Engine statistics: sizes, events and the cost of the last solve. */
public record EngineStats(int elements, int links, int nodes, int edges, int states, double time, long events,
                          long solves, double lastSolveMillis, int pendingEdits, String method) {
}
