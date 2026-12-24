package com.karolex.hydrodynamics.grid.api;

/** Starts engines; implemented by the engine package, used by the world package. */
public interface GridEngineFactory {
    /**
     * Starts the engine of one world.
     *
     * @param world   name, for the thread's name and messages
     * @param restore a snapshot from {@link GridEngine#snapshot()}, or null for an empty network
     */
    GridEngine start(String world, byte[] restore, WorldSink sink);
}
