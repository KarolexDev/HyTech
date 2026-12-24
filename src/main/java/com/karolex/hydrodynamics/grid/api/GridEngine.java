package com.karolex.hydrodynamics.grid.api;

import java.util.concurrent.CompletableFuture;

/**
 * The network engine of one world, running on its own thread. All methods are thread-safe and
 * return at once: edits are queued, queries are answered through futures, actions go to the
 * {@link WorldSink}. The engine keeps its own clock (seconds, saved in the snapshot), so that
 * networks in unloaded chunks evolve as well.
 */
public interface GridEngine extends AutoCloseable {
    void submit(GridEdit edit);

    <R> CompletableFuture<R> query(GridQuery<R> query);

    /**
     * Everything the engine needs to resume (elements, links, parameters, stored quantities,
     * burnt elements, clock), including every edit submitted before the call, even those still
     * queued; cheap, safe from any thread, and still valid after {@link #close()}.
     */
    byte[] snapshot();

    /** Ask the engine to send SetLook for every element whose look differs from its base look. */
    void resendLooks();

    /** False if the engine was started from a snapshot it could not read: it is empty then. */
    default boolean restored() {
        return true;
    }

    /** Stops the thread; queued edits are applied first. */
    @Override
    void close();
}
