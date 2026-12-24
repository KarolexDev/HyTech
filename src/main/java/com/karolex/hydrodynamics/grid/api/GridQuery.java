package com.karolex.hydrodynamics.grid.api;

/** What the world thread asks the engine; answered with a future. */
public sealed interface GridQuery<R> {
    /** The values of one element now. */
    record Element(long id) implements GridQuery<Reading> {
    }

    /** Engine statistics, for the debug command. */
    record Stats() implements GridQuery<EngineStats> {
    }
}
