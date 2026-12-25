package com.karolex.hytech.grid.api;

/** Receives the engine's actions on the engine thread; the implementation hands them to the world thread. */
@FunctionalInterface
public interface WorldSink {
    void accept(WorldAction action);
}
