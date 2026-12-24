package com.karolex.hydrodynamics.grid.sim;

import static com.karolex.hydrodynamics.grid.sim.Rig.column;
import static com.karolex.hydrodynamics.grid.sim.Rig.params;
import static com.karolex.hydrodynamics.grid.sim.Rig.water;
import static com.karolex.hydrodynamics.grid.sim.Rig.wire;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.karolex.hydrodynamics.grid.api.BlockPos;
import com.karolex.hydrodynamics.grid.api.ElementKind;
import com.karolex.hydrodynamics.grid.api.ElementSpec;
import com.karolex.hydrodynamics.grid.api.EngineStats;
import com.karolex.hydrodynamics.grid.api.Face;
import com.karolex.hydrodynamics.grid.api.GridEdit;
import com.karolex.hydrodynamics.grid.api.GridQuery;
import com.karolex.hydrodynamics.grid.api.Link;
import com.karolex.hydrodynamics.grid.api.PortSpec;
import com.karolex.hydrodynamics.grid.api.Reading;
import com.karolex.hydrodynamics.grid.api.WorldAction;

/** The engine thread, snapshots, and stored quantities moving with the blocks. */
class EngineTest {
    /** A clock the test sets. */
    static final class Manual implements SimEngine.Clock {
        final AtomicReference<Double> t = new AtomicReference<>(0.0);
        /** While set, the engine thread stops inside its next step until the latch opens. */
        volatile java.util.concurrent.CountDownLatch hold;

        public double now() {
            var h = hold;
            if (h != null && Thread.currentThread().getName().startsWith("hydro-grid-")) {
                try {
                    h.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return t.get();
        }
    }

    private static ElementSpec spec(long id, ElementKind kind, java.util.Map<String, Double> p, List<BlockPos> blocks,
                                    PortSpec... ports) {
        List<PortSpec> ps = new ArrayList<>();
        for (int i = 0; i < ports.length; i++) {
            PortSpec s = ports[i];
            ps.add(new PortSpec(i, s.conductor(), s.block(), s.face(), s.elevation(), s.role()));
        }
        return new ElementSpec(id, kind, p, blocks, ps);
    }

    /** Spring - pipe - tank (filling) and battery - resistor, in one Change. */
    private static GridEdit.Change plant() {
        List<ElementSpec> add = List.of(
                spec(1, ElementKind.SPRING, params("head", 3), List.of(new BlockPos(0, 0, 0)), water(0, 0, 0, Face.EAST)),
                spec(2, ElementKind.PIPE, params(), List.of(new BlockPos(1, 0, 0)), water(1, 0, 0, Face.WEST), water(1, 0, 0, Face.EAST)),
                spec(3, ElementKind.TANK, params(), column(2, 0, 5, 0), water(2, 0, 0, Face.WEST)),
                spec(4, ElementKind.BATTERY, params(), List.of(new BlockPos(5, 0, 0)), wire(5, 0, 0, Face.WEST, "minus"),
                        wire(5, 0, 0, Face.EAST, "plus")),
                spec(5, ElementKind.RESISTOR, params("ohms", 10), List.of(new BlockPos(6, 0, 0)), wire(6, 0, 0, Face.WEST, ""),
                        wire(6, 0, 0, Face.EAST, "")));
        List<Link> links = List.of(new Link(1, 0, 2, 0), new Link(2, 1, 3, 0), new Link(4, 1, 5, 0), new Link(5, 1, 4, 0));
        return new GridEdit.Change(List.of(), add, List.of(), links);
    }

    /** Reads one element; as a query it also waits until all edits submitted before are applied. */
    private static Reading read(SimEngine e, long id) throws Exception {
        return e.query(new GridQuery.Element(id)).get(10, TimeUnit.SECONDS);
    }

    @Test
    void submitThenQuerySeesTheEdit() throws Exception {
        Manual clock = new Manual();
        List<WorldAction> actions = Collections.synchronizedList(new ArrayList<>());
        SimEngine e = new SimEngine("w", null, actions::add, clock);
        try {
            assertTrue(Thread.getAllStackTraces().keySet().stream().anyMatch(t -> t.getName().equals("hydro-grid-w") && t.isDaemon()));
            e.submit(plant());
            Reading b = read(e, 4);
            assertNotNull(b);
            assertEquals((11 + 0.8 * 2) / 10.05, b.values().get("current"), 1e-6);
            e.submit(new GridEdit.SetParam(5, "ohms", 20));
            assertEquals((11 + 0.8 * 2) / 20.05, read(e, 4).values().get("current"), 1e-6, "the query comes after the edit");
            clock.t.set(30.0);
            double level = read(e, 3).values().get("level");
            assertTrue(level > 1 && level < 4, "the tank fills with engine time: " + level);
            EngineStats s = e.query(new GridQuery.Stats()).get(10, TimeUnit.SECONDS);
            assertEquals(5, s.elements());
            assertEquals(4, s.links());
            assertEquals(30, s.time(), 1e-9);
            assertTrue(s.states() >= 2);
        } finally {
            e.close();
        }
    }

    @Test
    void snapshotRestoreGivesTheSameReadings() throws Exception {
        Manual clock = new Manual();
        SimEngine a = new SimEngine("w", null, x -> { }, clock);
        byte[] snap;
        Reading tank, battery;
        try {
            a.submit(plant());
            read(a, 1);
            clock.t.set(7.5);
            tank = read(a, 3);
            battery = read(a, 4);
            snap = a.snapshot();
        } finally {
            a.close();
        }
        Manual clock2 = new Manual();
        clock2.t.set(7.5);
        SimEngine b = new SimEngine("w", snap, x -> { }, clock2);
        try {
            Reading tank2 = read(b, 3), battery2 = read(b, 4);
            assertEquals(tank.values().get("volume"), tank2.values().get("volume"), 1e-6);
            assertEquals(tank.potential()[0], tank2.potential()[0], 1e-9);
            assertEquals(battery.values().get("charge"), battery2.values().get("charge"), 1e-6);
            assertEquals(battery.flow()[0], battery2.flow()[0], 1e-9);
            clock2.t.set(100.0);
            double restored = read(b, 3).values().get("level");
            Manual clock3 = new Manual();
            SimEngine c = new SimEngine("w", null, x -> { }, clock3);
            try {
                c.submit(plant());
                read(c, 1);
                clock3.t.set(100.0);
                assertEquals(read(c, 3).values().get("level"), restored, 1e-6, "and it goes on as if never stopped");
            } finally {
                c.close();
            }
        } finally {
            b.close();
        }
    }

    @Test
    void closeAppliesQueuedEditsAndStopsTheThread() throws Exception {
        Manual clock = new Manual();
        SimEngine e = new SimEngine("closing", null, x -> { }, clock);
        e.submit(plant());
        e.submit(new GridEdit.SetParam(5, "ohms", 20));
        e.close();
        e.submit(new GridEdit.SetParam(5, "ohms", 30));
        byte[] snap = e.snapshot();
        Snapshot.Saved s = Snapshot.read(snap);
        assertEquals(5, s.parts().size(), "the queued Change made it into the last snapshot");
        assertTrue(s.pending().isEmpty(), "close applied everything");
        assertEquals(20, s.parts().get(4).p("ohms"), 0, "edits after close are ignored");
        assertTrue(e.query(new GridQuery.Stats()).isCompletedExceptionally());
        Thread.sleep(50);
        assertTrue(Thread.getAllStackTraces().keySet().stream().noneMatch(t -> t.getName().equals("hydro-grid-closing")));
    }

    @Test
    void changeMergesAndSplitsVolumesByLayer() {
        Rig g = new Rig();
        long a = g.add(ElementKind.TANK, params(), column(0, 0, 1, 0), water(0, 0, 0, Face.WEST));
        long b = g.add(ElementKind.TANK, params(), column(1, 0, 1, 0), water(1, 0, 0, Face.EAST));
        g.commit(0);
        g.state(a, 0, 1500, 0);
        g.state(b, 0, 500, 0);
        // merge: one tank of four blocks, two layers of 2000 L
        ElementSpec merged = new ElementSpec(10, ElementKind.TANK, params(),
                List.of(new BlockPos(0, 0, 0), new BlockPos(0, 1, 0), new BlockPos(1, 0, 0), new BlockPos(1, 1, 0)),
                List.of());
        g.sim.apply(List.of(new GridEdit.Change(List.of(a, b), List.of(merged), List.of(), List.of())), 1);
        assertEquals(2000, g.value(10, "volume", 1), 1e-3);
        assertEquals(1.0, g.value(10, "level", 1), 1e-6);
        // split: the lower layer holds all 2000 L, 1000 in each block
        ElementSpec left = new ElementSpec(11, ElementKind.TANK, params(), List.of(new BlockPos(0, 0, 0), new BlockPos(0, 1, 0)), List.of());
        ElementSpec right = new ElementSpec(12, ElementKind.TANK, params(), List.of(new BlockPos(1, 0, 0), new BlockPos(1, 1, 0)), List.of());
        double v = g.value(10, "volume", 2);
        g.sim.apply(List.of(new GridEdit.Change(List.of(10L), List.of(left, right), List.of(), List.of())), 2);
        assertEquals(v / 2, g.value(11, "volume", 2), 1e-3);
        assertEquals(v / 2, g.value(12, "volume", 2), 1e-3);
        // a block taken away takes its water: the top layer of a full 2-layer tank
        g.state(11, 0, 1800, 2);
        ElementSpec lower = new ElementSpec(13, ElementKind.TANK, params(), List.of(new BlockPos(0, 0, 0)), List.of());
        g.sim.apply(List.of(new GridEdit.Change(List.of(11L), List.of(lower), List.of(), List.of())), 3);
        assertEquals(1000, g.value(13, "volume", 3), 1e-3, "the lower block keeps its 1000 L, the 800 above are lost");
        // a battery replaced by itself keeps its charge; a new one starts at soc
        long bat = g.add(ElementKind.BATTERY, params("soc", 0.5), new BlockPos(9, 0, 0));
        g.commit(4);
        double q = g.value(bat, "charge", 4);
        ElementSpec again = new ElementSpec(20, ElementKind.BATTERY, params("soc", 0.9), List.of(new BlockPos(9, 0, 0)), List.of());
        g.sim.apply(List.of(new GridEdit.Change(List.of(bat), List.of(again), List.of(), List.of())), 5);
        assertEquals(q, g.value(20, "charge", 5), 1e-6);
    }

    @Test
    void linksJoinAndSplitIslands() {
        Rig g = new Rig();
        long s = g.add(ElementKind.SPRING, params("head", 2), new BlockPos(0, 0, 0), water(0, 0, 0, Face.EAST));
        long t = g.add(ElementKind.TANK, params(), column(1, 0, 4, 0), water(1, 0, 0, Face.WEST));
        g.commit(0);
        assertEquals(2, g.sim.islands.size());
        assertEquals(0, g.value(t, "volume", 10), 1e-9);
        g.sim.apply(List.of(new GridEdit.Change(List.of(), List.of(), List.of(), List.of(new Link(s, 0, t, 0)))), 10);
        assertEquals(1, g.sim.islands.size());
        assertEquals(3.0, g.value(t, "level", 200), 1e-3);
        g.sim.apply(List.of(new GridEdit.Change(List.of(), List.of(), List.of(new Link(t, 0, s, 0)), List.of())), 200);
        assertEquals(2, g.sim.islands.size(), "a removed link (given either way round) splits the island");
        assertEquals(3000, g.value(t, "volume", 300), 0.1, "the tank keeps its water");
    }

    @Test
    void aThrowingSinkDoesNotStopTheEngine() throws Exception {
        Manual clock = new Manual();
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        SimEngine e = new SimEngine("sink", null, a -> {
            calls.incrementAndGet();
            throw new IllegalStateException("world gone");
        }, clock);
        try {
            // a 1 Ohm resistor on 24 V explodes at once: the sink is called and throws
            List<ElementSpec> add = List.of(
                    spec(101, ElementKind.VOLTAGE_SOURCE, params(), List.of(new BlockPos(0, 0, 0)), wire(0, 0, 0, Face.WEST, "minus"),
                            wire(0, 0, 0, Face.EAST, "plus")),
                    spec(102, ElementKind.RESISTOR, params("ohms", 1), List.of(new BlockPos(1, 0, 0)), wire(1, 0, 0, Face.WEST, ""),
                            wire(1, 0, 0, Face.EAST, "")));
            e.submit(new GridEdit.Change(List.of(), add, List.of(), List.of(new Link(101, 1, 102, 0), new Link(102, 1, 101, 0))));
            assertTrue(read(e, 102).burnt());
            assertTrue(calls.get() >= 1);
            e.submit(plant());
            read(e, 1);
            clock.t.set(5.0);
            assertTrue(read(e, 3).values().get("volume") > 0, "still running");
        } finally {
            e.close();
        }
    }

    @Test
    void snapshotHoldsEditsTheEngineHasNotAppliedYet() throws Exception {
        Manual clock = new Manual();
        SimEngine a = new SimEngine("busy", null, x -> { }, clock);
        var gate = new java.util.concurrent.CountDownLatch(1);
        byte[] snap;
        try {
            a.submit(plant());
            read(a, 1);
            clock.t.set(5.0);
            read(a, 1);
            clock.hold = gate;
            // the engine thread wakes for this edit and stops in its step: nothing below is applied
            a.submit(new GridEdit.SetParam(5, "ohms", 20));
            ElementSpec bulb = spec(6, ElementKind.BULB, params(), List.of(new BlockPos(7, 0, 0)), wire(7, 0, 0, Face.WEST, ""),
                    wire(7, 0, 0, Face.EAST, ""));
            a.submit(new GridEdit.Change(List.of(), List.of(bulb), List.of(), List.of()));
            a.submit(new GridEdit.Touch(5, 0, java.util.UUID.randomUUID(), 1000, 1));
            long t0 = System.nanoTime();
            snap = a.snapshot();
            assertTrue(System.nanoTime() - t0 < 100_000_000L, "snapshot() returns at once");
            Snapshot.Saved s = Snapshot.read(snap);
            assertEquals(5, s.parts().size());
            assertEquals(2, s.pending().size(), "the SetParam and the Change, not the Touch");
        } finally {
            gate.countDown();
            clock.hold = null;
            a.close();
        }
        // a restore applies the pending edits
        Manual clock2 = new Manual();
        clock2.t.set(5.0);
        SimEngine b = new SimEngine("restored", snap, x -> { }, clock2);
        try {
            assertEquals((11 + 0.8 * 2) / 20.05, read(b, 4).values().get("current"), 1e-4, "ohms = 20 from the pending SetParam");
            assertEquals(ElementKind.BULB, read(b, 6).kind());
            assertTrue(read(b, 3).values().get("volume") > 0, "the tank keeps its water");
            Snapshot.Saved s = Snapshot.read(b.snapshot());
            assertEquals(6, s.parts().size());
            assertTrue(s.pending().isEmpty(), "after the restore the edits are in the state");
            // a snapshot taken from the restored engine and restored again gives the same
            byte[] again = b.snapshot();
            SimEngine c = new SimEngine("again", again, x -> { }, clock2);
            try {
                assertEquals(read(b, 3).values().get("volume"), read(c, 3).values().get("volume"), 1e-9);
            } finally {
                c.close();
            }
        } finally {
            b.close();
        }
    }

    @Test
    void addFuelSurvivesInThePendingEdits() {
        ElementSpec crank = spec(1, ElementKind.HAND_CRANK, params(), List.of(new BlockPos(0, 0, 0)), wire(0, 0, 0, Face.WEST, "minus"),
                wire(0, 0, 0, Face.EAST, "plus"));
        byte[] snap = Snapshot.append(Snapshot.write(new Rig().sim), List.of(
                new GridEdit.Change(List.of(), List.of(crank), List.of(), List.of()), new GridEdit.AddFuel(1, 7)));
        List<GridEdit> pending = Snapshot.read(snap).pending();
        assertEquals(new GridEdit.AddFuel(1, 7), pending.get(1));
        Rig g = new Rig();
        g.sim.apply(pending, 0);
        assertEquals(5, g.value(1, "fuel", 2), 1e-9);
        // a snapshot of version 2 (without AddFuel edits, else the same) still reads
        byte[] old = Snapshot.write(g.sim);
        old[5] = 2;
        assertEquals(1, Snapshot.read(old).parts().size());
    }

    @Test
    void snapshotOfAFreshEngineAndAfterCloseWithoutEdits() {
        SimEngine e = new SimEngine("empty", null, x -> { }, new Manual());
        Snapshot.Saved s = Snapshot.read(e.snapshot());
        assertTrue(s.parts().isEmpty() && s.pending().isEmpty());
        e.close();
        e.close();
        assertTrue(Snapshot.read(e.snapshot()).parts().isEmpty());
        e.resendLooks();
    }
}
