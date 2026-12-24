package com.karolex.hydrodynamics.grid.world;

import java.util.Collection;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

import com.karolex.hydrodynamics.grid.api.BlockPos;
import com.karolex.hydrodynamics.grid.api.GridEdit;
import com.karolex.hydrodynamics.grid.api.GridEdit.Change;
import com.karolex.hydrodynamics.grid.api.GridEngine;
import com.karolex.hydrodynamics.grid.api.GridEngineFactory;
import com.karolex.hydrodynamics.grid.api.GridQuery;
import com.karolex.hydrodynamics.grid.api.WorldSink;

/**
 * The block graph of one world and its engine: every change of the graph goes to the engine. The
 * engine may be missing (it failed to start, or broke): the graph goes on, and the next start fills
 * a fresh engine from the graph instead of resuming a snapshot that no longer matches it.
 */
public final class GridCore implements AutoCloseable {
    /** A snapshot saved this soon after a change may miss it (the engine applies edits on its own thread). */
    static final long SETTLE_NANOS = 2_000_000_000L;

    /** What to save: the engine snapshot (or null) and whether it matches the graph. */
    public record Saved(byte[] snapshot, boolean synced) {
    }

    private final String world;
    private final BlockGraph graph;
    private final Consumer<String> log;
    private final LongSupplier clock;
    private GridEngine engine;
    private byte[] snapshot;
    private boolean synced;
    private long lastChange;
    private boolean changed;

    /**
     * @param snapshot the saved engine snapshot, or null
     * @param synced   whether that snapshot matches the graph
     */
    public GridCore(String world, BlockGraph graph, byte[] snapshot, boolean synced, Consumer<String> log, LongSupplier clock) {
        this.world = world;
        this.graph = graph;
        this.snapshot = snapshot;
        this.synced = synced && snapshot != null;
        this.log = log;
        this.clock = clock;
    }

    public GridCore(String world, BlockGraph graph, byte[] snapshot, boolean synced, Consumer<String> log) {
        this(world, graph, snapshot, synced, log, System::nanoTime);
    }

    public BlockGraph graph() {
        return graph;
    }

    public boolean running() {
        return engine != null;
    }

    /** Starts the engine (once); a failure is logged and leaves the world without one. */
    public boolean start(GridEngineFactory factory, WorldSink sink) {
        if (engine != null) return true;
        boolean resume = synced;
        try {
            engine = factory.start(world, resume ? snapshot : null, sink);
        } catch (Throwable t) {
            engine = null;
        }
        if (engine == null) {
            log.accept("network engine of " + world + " did not start; networks are inactive until the next start");
            synced = false;
            return false;
        }
        synced = true;
        if (!resume) {
            Change all = graph.full();
            if (!BlockGraph.isEmpty(all)) submit(all);
        }
        return true;
    }

    public Change place(BlockPos pos) {
        return push(graph.place(pos));
    }

    public Change remove(BlockPos pos) {
        return push(graph.remove(pos));
    }

    public Change update(Collection<BlockPos> positions) {
        return push(graph.update(positions));
    }

    public Change rebuildAll(Iterable<BlockPos> candidates) {
        return push(graph.rebuildAll(candidates));
    }

    private Change push(Change c) {
        if (!BlockGraph.isEmpty(c)) submit(c);
        for (GridEdit.SetParam p : graph.takeParamEdits()) submit(p);
        return c;
    }

    public void submit(GridEdit edit) {
        if (edit instanceof Change) {
            lastChange = clock.getAsLong();
            changed = true;
        }
        if (engine == null) {
            if (edit instanceof Change) synced = false;
            return;
        }
        try {
            engine.submit(edit);
        } catch (Throwable t) {
            log.accept("network engine of " + world + " failed (" + t + "); networks are inactive until the next start");
            GridEngine broken = engine;
            engine = null;
            synced = false;
            try {
                broken.close();
            } catch (Throwable ignored) {
                // already broken
            }
        }
    }

    public <R> CompletableFuture<R> query(GridQuery<R> query) {
        if (engine == null) return CompletableFuture.failedFuture(new IllegalStateException("no network engine running"));
        try {
            return engine.query(query);
        } catch (Throwable t) {
            return CompletableFuture.failedFuture(t);
        }
    }

    public void resendLooks() {
        if (engine == null) return;
        try {
            engine.resendLooks();
        } catch (Throwable t) {
            log.accept("resendLooks failed: " + t);
        }
    }

    /** The snapshot to save and whether it is known to match the graph. */
    public Saved saved() {
        if (engine != null) {
            try {
                snapshot = engine.snapshot();
            } catch (Throwable t) {
                log.accept("engine snapshot failed: " + t);
            }
            return new Saved(snapshot, synced && settled() && snapshot != null);
        }
        return new Saved(snapshot, synced && snapshot != null);
    }

    /** Stops the engine; its queued edits are applied first and its last snapshot is kept for saving. */
    @Override
    public void close() {
        if (engine == null) return;
        GridEngine e = engine;
        engine = null;
        byte[] before = null;
        try {
            before = e.snapshot();
        } catch (Throwable ignored) {
            // use what we had
        }
        try {
            e.close();
        } catch (Throwable t) {
            log.accept("engine close failed: " + t);
        }
        try {
            snapshot = e.snapshot();
        } catch (Throwable t) {
            if (before != null) snapshot = before;
            if (!settled()) synced = false;
        }
        if (snapshot == null) synced = false;
    }

    private boolean settled() {
        return !changed || clock.getAsLong() - lastChange > SETTLE_NANOS;
    }
}
