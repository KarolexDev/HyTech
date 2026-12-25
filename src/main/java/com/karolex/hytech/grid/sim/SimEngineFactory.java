package com.karolex.hytech.grid.sim;

import com.karolex.hytech.grid.api.GridEngine;
import com.karolex.hytech.grid.api.GridEngineFactory;
import com.karolex.hytech.grid.api.WorldSink;

/** Starts the engine thread of a world ({@link SimEngine}). */
public final class SimEngineFactory implements GridEngineFactory {
    @Override
    public GridEngine start(String world, byte[] restore, WorldSink sink) {
        return new SimEngine(world, restore, sink, null);
    }
}
