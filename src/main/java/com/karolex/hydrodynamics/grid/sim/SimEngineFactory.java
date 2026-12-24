package com.karolex.hydrodynamics.grid.sim;

import com.karolex.hydrodynamics.grid.api.GridEngine;
import com.karolex.hydrodynamics.grid.api.GridEngineFactory;
import com.karolex.hydrodynamics.grid.api.WorldSink;

/** Starts the engine thread of a world. Stub of Phase 0; filled in by the engine work. */
public final class SimEngineFactory implements GridEngineFactory {
    @Override
    public GridEngine start(String world, byte[] restore, WorldSink sink) {
        throw new UnsupportedOperationException("engine not implemented yet");
    }
}
