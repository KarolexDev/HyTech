package com.karolex.hydrodynamics.grid.sim;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import com.karolex.hydrodynamics.grid.api.GridEdit;
import com.karolex.hydrodynamics.grid.api.GridEngine;
import com.karolex.hydrodynamics.grid.api.GridQuery;
import com.karolex.hydrodynamics.grid.api.WorldSink;

/**
 * The engine of one world on its own daemon thread "hydro-grid-&lt;world&gt;". Edits, queries and
 * the close request go through one queue. The thread waits until the next event (or a command),
 * drains the queue, applies all edits at the current time and settles once, then answers the
 * queries; after edits or events it builds a new snapshot as soon as the queue is empty (at least
 * once a second under steady load). Nothing runs per tick.
 */
final class SimEngine implements GridEngine {
    private static final System.Logger LOG = System.getLogger("hydro-grid");
    private static final Object CLOSE = new Object(), RESEND = new Object();

    /** Engine time in seconds. */
    interface Clock {
        double now();
    }

    private record Ask<R>(GridQuery<R> query, CompletableFuture<R> future) {
    }

    private final LinkedBlockingQueue<Object> queue = new LinkedBlockingQueue<>();
    private final Sim sim;
    private final Clock clock;
    private final Thread thread;
    private final Snapshot.Saved saved;
    private volatile byte[] snap;
    /** Edits or events since the last snapshot; when that was written (System.nanoTime). */
    private boolean stale;
    private long snapAt;
    private volatile boolean closed;

    SimEngine(String world, byte[] restore, WorldSink sink, Clock clock) {
        Snapshot.Saved s = null;
        if (restore != null) {
            try {
                s = Snapshot.read(restore);
            } catch (RuntimeException e) {
                LOG.log(System.Logger.Level.ERROR, "hydro grid " + world + ": snapshot unreadable, starting empty", e);
            }
        }
        saved = s;
        double start = s == null ? 0 : s.clock();
        if (clock == null) {
            long t0 = System.nanoTime();
            clock = () -> start + (System.nanoTime() - t0) / 1e9;
        }
        this.clock = clock;
        sim = new Sim(world, sink, start);
        snap = restore != null && s != null ? restore : Snapshot.write(sim);
        thread = new Thread(this::run, "hydro-grid-" + world);
        thread.setDaemon(true);
        thread.start();
    }

    @Override
    public void submit(GridEdit edit) {
        if (!closed) queue.add(edit);
    }

    @Override
    public <R> CompletableFuture<R> query(GridQuery<R> query) {
        CompletableFuture<R> f = new CompletableFuture<>();
        if (closed) f.completeExceptionally(new IllegalStateException("engine closed"));
        else queue.add(new Ask<>(query, f));
        return f;
    }

    @Override
    public byte[] snapshot() {
        return snap;
    }

    @Override
    public void resendLooks() {
        if (!closed) queue.add(RESEND);
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        queue.add(CLOSE);
        if (Thread.currentThread() != thread) {
            try {
                thread.join(10_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void run() {
        try {
            if (saved != null) {
                sim.restore(saved.parts(), saved.links(), saved.base());
                snap = Snapshot.write(sim);
            }
        } catch (Throwable e) {
            LOG.log(System.Logger.Level.ERROR, "hydro grid " + sim.world + ": restore failed", e);
        }
        List<Object> batch = new ArrayList<>();
        while (true) {
            try {
                double now = clock.now(), next = sim.nextEvent();
                Object first;
                if (next <= now) {
                    first = queue.poll();
                } else {
                    long wait = Double.isInfinite(next) ? TimeUnit.SECONDS.toNanos(60)
                            : (long) Math.min(Math.ceil((next - now) * 1e9), TimeUnit.SECONDS.toNanos(60));
                    first = queue.poll(Math.max(wait, 1), TimeUnit.NANOSECONDS);
                }
                batch.clear();
                if (first != null) batch.add(first);
                queue.drainTo(batch);
                if (!step(batch)) break;
            } catch (InterruptedException e) {
                break;
            } catch (Throwable e) {
                LOG.log(System.Logger.Level.ERROR, "hydro grid " + sim.world + ": engine step failed", e);
            }
        }
        List<Object> rest = new ArrayList<>();
        queue.drainTo(rest);
        for (Object o : rest) if (o instanceof Ask<?> a) a.future().completeExceptionally(new IllegalStateException("engine closed"));
    }

    /**
     * One batch: edits, events, answers, then the snapshot. The snapshot is written once the queue is
     * empty (or a second after the last one under steady load), so that queries never wait for it.
     * False once closed.
     */
    private boolean step(List<Object> batch) {
        double now = clock.now();
        long events = sim.events;
        List<GridEdit> edits = new ArrayList<>();
        List<Ask<?>> asks = new ArrayList<>();
        boolean close = false, resend = false;
        for (Object o : batch) {
            if (o instanceof GridEdit e) edits.add(e);
            else if (o instanceof Ask<?> a) asks.add(a);
            else if (o == RESEND) resend = true;
            else if (o == CLOSE) close = true;
        }
        if (!edits.isEmpty()) sim.apply(edits, now);
        else sim.advance(now);
        for (Ask<?> a : asks) answer(a, now);
        if (resend) sim.resendLooks();
        if (!edits.isEmpty() || sim.events != events) stale = true;
        if (stale && (close || queue.isEmpty() || System.nanoTime() - snapAt > 1_000_000_000L)) {
            try {
                snap = Snapshot.write(sim);
            } catch (RuntimeException e) {
                LOG.log(System.Logger.Level.ERROR, "hydro grid " + sim.world + ": snapshot failed", e);
            }
            stale = false;
            snapAt = System.nanoTime();
        }
        return !close;
    }

    @SuppressWarnings("unchecked")
    private void answer(Ask<?> a, double now) {
        try {
            Object r = switch (a.query()) {
                case GridQuery.Element e -> sim.read(e.id(), now);
                case GridQuery.Stats s -> sim.stats(queue.size());
            };
            ((CompletableFuture<Object>) a.future()).complete(r);
        } catch (Throwable e) {
            a.future().completeExceptionally(e);
        }
    }
}
