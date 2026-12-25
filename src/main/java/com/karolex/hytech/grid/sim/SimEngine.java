package com.karolex.hytech.grid.sim;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import com.karolex.hytech.grid.api.GridEdit;
import com.karolex.hytech.grid.api.GridEngine;
import com.karolex.hytech.grid.api.GridQuery;
import com.karolex.hytech.grid.api.WorldSink;

/**
 * The engine of one world on its own daemon thread "hytech-grid-&lt;world&gt;". Edits, queries and
 * the close request go through one queue. The thread waits until the next event (or a command),
 * drains the queue, applies all edits at the current time and settles once, then answers the
 * queries; after edits or events it builds a new snapshot as soon as the queue is empty (at least
 * once a second under steady load). Nothing runs per tick.
 *
 * <p>{@link #snapshot()} returns at once and reflects every edit submitted before the call: every
 * Change, SetParam and AddFuel also goes to a journal, and the snapshot is the last written state plus, as
 * pending edits, the journaled edits that state does not contain yet. A restore applies them first.
 */
final class SimEngine implements GridEngine {
    private static final System.Logger LOG = System.getLogger("hytech-grid");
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
    /**
     * Lock for submit, close and the snapshot: the edits submitted and not yet in {@link #snap},
     * in queue order (touches and multimeters are not kept).
     */
    private final List<GridEdit> journal = new ArrayList<>();
    private byte[] snap;
    /** Journaled edits applied so far (engine thread) and contained in {@link #snap}. */
    private long applied, snapApplied;
    /** Edits or events since the last snapshot; when that was written (System.nanoTime). */
    private boolean stale;
    private long snapAt;
    private volatile boolean closed;
    private final boolean restored;

    SimEngine(String world, byte[] restore, WorldSink sink, Clock clock) {
        Snapshot.Saved s = null;
        if (restore != null) {
            try {
                s = Snapshot.read(restore);
            } catch (RuntimeException e) {
                LOG.log(System.Logger.Level.ERROR, "hytech grid " + world + ": snapshot unreadable, starting empty", e);
            }
        }
        saved = s;
        restored = restore == null || s != null;
        double start = s == null ? 0 : s.clock();
        if (clock == null) {
            long t0 = System.nanoTime();
            clock = () -> start + (System.nanoTime() - t0) / 1e9;
        }
        this.clock = clock;
        sim = new Sim(world, sink, start);
        snap = restore != null && s != null ? restore : Snapshot.write(sim);
        thread = new Thread(this::run, "hytech-grid-" + world);
        thread.setDaemon(true);
        thread.start();
    }

    @Override
    public void submit(GridEdit edit) {
        if (edit == null) return;
        synchronized (journal) {
            if (closed) return;
            if (journaled(edit)) journal.add(edit);
            queue.add(edit);
        }
    }

    private static boolean journaled(GridEdit e) {
        return !(e instanceof GridEdit.Touch || e instanceof GridEdit.Measure || e instanceof GridEdit.StopMeasure);
    }

    @Override
    public <R> CompletableFuture<R> query(GridQuery<R> query) {
        CompletableFuture<R> f = new CompletableFuture<>();
        if (closed) f.completeExceptionally(new IllegalStateException("engine closed"));
        else queue.add(new Ask<>(query, f));
        return f;
    }

    @Override
    public boolean restored() {
        return restored;
    }

    @Override
    public byte[] snapshot() {
        byte[] s;
        List<GridEdit> pending;
        synchronized (journal) {
            s = snap;
            pending = journal.isEmpty() ? List.of() : List.copyOf(journal);
        }
        return pending.isEmpty() ? s : Snapshot.append(s, pending);
    }

    /** Writes the state as the new snapshot (engine thread). */
    private void publish() {
        byte[] s;
        try {
            s = Snapshot.write(sim);
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.ERROR, "hytech grid " + sim.world + ": snapshot failed", e);
            return;
        }
        synchronized (journal) {
            snap = s;
            journal.subList(0, (int) (applied - snapApplied)).clear();
            snapApplied = applied;
        }
        stale = false;
        snapAt = System.nanoTime();
    }

    @Override
    public void resendLooks() {
        if (!closed) queue.add(RESEND);
    }

    @Override
    public void close() {
        synchronized (journal) {
            if (closed) return;
            closed = true;
            queue.add(CLOSE);
        }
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
                if (!saved.pending().isEmpty()) sim.apply(saved.pending(), sim.now);
                publish();
            }
        } catch (Throwable e) {
            LOG.log(System.Logger.Level.ERROR, "hytech grid " + sim.world + ": restore failed", e);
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
                LOG.log(System.Logger.Level.ERROR, "hytech grid " + sim.world + ": engine step failed", e);
            }
        }
        if (stale) publish();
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
        if (!edits.isEmpty()) {
            // counted before they run: an edit that fails is still out of the journal's tail
            for (GridEdit e : edits) if (journaled(e)) applied++;
            stale = true;
            sim.apply(edits, now);
        } else {
            sim.advance(now);
        }
        for (Ask<?> a : asks) answer(a, now);
        if (resend) sim.resendLooks();
        if (sim.events != events) stale = true;
        if (stale && (close || queue.isEmpty() || System.nanoTime() - snapAt > 1_000_000_000L)) publish();
        return !close;
    }

    @SuppressWarnings("unchecked")
    private void answer(Ask<?> a, double now) {
        try {
            Object r = switch (a.query()) {
                case GridQuery.Element e -> sim.read(e.id(), now);
                case GridQuery.Stats s -> sim.stats(queue.size());
                case GridQuery.Meter m -> sim.meters.read(m.player(), now);
            };
            ((CompletableFuture<Object>) a.future()).complete(r);
        } catch (Throwable e) {
            a.future().completeExceptionally(e);
        }
    }
}
