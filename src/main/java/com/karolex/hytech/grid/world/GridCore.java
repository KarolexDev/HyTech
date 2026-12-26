package com.karolex.hytech.grid.world;

import java.util.Collection;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.Face;
import com.karolex.hytech.grid.api.GridEdit;
import com.karolex.hytech.grid.api.GridEdit.Change;
import com.karolex.hytech.grid.api.GridEngine;
import com.karolex.hytech.grid.api.GridEngineFactory;
import com.karolex.hytech.grid.api.GridQuery;
import com.karolex.hytech.grid.api.WorldSink;

/**
 * The block graph of one world and its engine: every change of the graph goes to the engine. The
 * engine may be missing (it failed to start, or broke): the graph goes on, and the next start fills
 * a fresh engine from the graph instead of resuming a snapshot that no longer matches it.
 */
public final class GridCore implements AutoCloseable {
    /** What to save: the engine snapshot (or null) and whether it matches the graph. */
    public record Saved(byte[] snapshot, boolean synced) {
    }

    private final String world;
    private final BlockGraph graph;
    private final Consumer<String> log;
    private GridEngine engine;
    private byte[] snapshot;
    private boolean synced;

    /**
     * @param snapshot the saved engine snapshot, or null
     * @param synced   whether that snapshot matches the graph
     */
    public GridCore(String world, BlockGraph graph, byte[] snapshot, boolean synced, Consumer<String> log) {
        this.world = world;
        this.graph = graph;
        this.snapshot = snapshot;
        this.synced = synced && snapshot != null;
        this.log = log;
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
            if (graph.outdated()) graph.regroup();
            return false;
        }
        resume &= engine.restored(); // an unreadable snapshot leaves the engine empty: send it everything
        synced = true;
        // saved by an older version: the snapshot matches the old elements, so the new ones come as a change
        Change regrouped = graph.outdated() ? graph.regroup() : BlockGraph.EMPTY;
        if (resume) push(regrouped);
        else {
            graph.takeParamEdits();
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

    /** Cuts the joint through a face or joins it again; see {@link BlockGraph#setCut}. */
    public Change setCut(BlockPos pos, Face face, boolean cut) {
        return push(graph.setCut(pos, face, cut));
    }

    /** The wire at `pos` is inside a block now; see {@link BlockGraph#embed}. */
    public Change embed(BlockPos pos) {
        return push(graph.embed(pos));
    }

    /** Hangs a line between two poles; see {@link BlockGraph#cannotHang}. */
    public Change hang(BlockPos a, BlockPos b, int phases) {
        return push(graph.hang(a, b, phases));
    }

    /** Takes down the lines of a pole. */
    public Change unhang(BlockPos pole) {
        return push(graph.unhang(pole));
    }

    public Change unhang(List<BlockGraph.Line> lines) {
        return push(graph.unhang(lines));
    }

    /** Chooses the phase a 1-phase cable gets on a device's face. */
    public Change setPhase(BlockPos pos, Face face, int phase) {
        return push(graph.setPhase(pos, face, phase));
    }

    /** Sets a source to any value; see {@link BlockGraph#setSetting}. */
    public Change setSetting(BlockPos pos, double value) {
        return push(graph.setSetting(pos, value));
    }

    private Change push(Change c) {
        if (!BlockGraph.isEmpty(c)) submit(c);
        for (GridEdit.SetParam p : graph.takeParamEdits()) submit(p);
        return c;
    }

    public void submit(GridEdit edit) {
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
            return new Saved(snapshot, synced && snapshot != null);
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
        }
        if (snapshot == null) synced = false;
    }

}
