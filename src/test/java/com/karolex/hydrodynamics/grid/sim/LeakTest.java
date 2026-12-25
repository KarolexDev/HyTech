package com.karolex.hydrodynamics.grid.sim;

import static com.karolex.hydrodynamics.grid.sim.Rig.column;
import static com.karolex.hydrodynamics.grid.sim.Rig.params;
import static com.karolex.hydrodynamics.grid.sim.Rig.port;
import static com.karolex.hydrodynamics.grid.sim.Rig.water;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.karolex.hydrodynamics.grid.api.BlockPos;
import com.karolex.hydrodynamics.grid.api.ElementKind;
import com.karolex.hydrodynamics.grid.api.ElementSpec;
import com.karolex.hydrodynamics.grid.api.Face;
import com.karolex.hydrodynamics.grid.api.GridEdit;
import com.karolex.hydrodynamics.grid.api.Link;
import com.karolex.hydrodynamics.grid.api.PortSpec;
import com.karolex.hydrodynamics.grid.api.Reading;
import com.karolex.hydrodynamics.grid.api.WorldAction;

/** Pipes near and above their burst pressure: drips, spraying leaks, one torn block, repair; and the saved state. */
class LeakTest {
    /** A horizontal pipe of n blocks from x on, burst head 60 m, r = 0.01 per block. */
    private static long pipe(Rig g, int x, int n) {
        List<BlockPos> b = new ArrayList<>();
        for (int k = 0; k < n; k++) b.add(new BlockPos(x + k, 0, 0));
        return g.add(ElementKind.PIPE, params(), b, water(x, 0, 0, Face.WEST), water(x + n - 1, 0, 0, Face.EAST));
    }

    private static List<Integer> levels(Rig g, long id) {
        List<Integer> l = new ArrayList<>();
        for (var a : g.actions(WorldAction.Leak.class)) if (a.element() == id) l.add(a.level());
        return l;
    }

    @Test
    void levelsFollowThePressureWithHysteresis() {
        Rig g = new Rig();
        // the pressure of a dead end is the spring's head + 1
        long s = g.add(ElementKind.SPRING, params("head", 40), new BlockPos(0, 0, 0), water(0, 0, 0, Face.EAST));
        long p = pipe(g, 1, 5);
        g.link(s, 0, p, 0);
        g.commit(0);
        assertEquals(List.of(), levels(g, p), "nothing to tell below 80 %");
        double t = 1;
        for (double head : new double[]{48, 48.5, 57, 57.5, 54, 52, 46, 48, 45}) g.set(s, "head", head, t++);
        // 49 m: drips; 58: sprays; 55 (above 90 %): still; 53: drips; 47 (above 78 %): still; 46: tight
        assertEquals(List.of(1, 2, 1, 0), levels(g, p));
        assertEquals(new BlockPos(1, 0, 0), g.actions(WorldAction.Leak.class).get(1).at(), "where the pressure is highest");
        assertTrue(g.actions(WorldAction.Rupture.class).isEmpty());
        g.set(s, "head", 57, 20);
        double q = g.value(p, "leak", 20);
        double P1 = g.read(p, 20).potential()[0], P2 = g.read(p, 20).potential()[1];
        assertEquals((P1 - 55.2) / 0.5 + (P2 - 55.2) / 0.5, q, 1e-9);
        assertEquals(q, g.read(p, 20).flow()[0], 1e-3, "the water lost comes from the spring");
        assertTrue(q > 9, "a real loss: " + q);
    }

    @Test
    void aLeakRelievesAWeaklyFedPipe() {
        Rig g = new Rig();
        long s = g.add(ElementKind.FLOW_SOURCE, params("flow", 5, "maxHead", 200), new BlockPos(0, 0, 0), water(0, 0, 0, Face.EAST));
        long p = pipe(g, 1, 4);
        g.link(s, 0, p, 0);
        g.commit(0);
        double P = g.read(p, 1).potential()[0];
        assertEquals(55.2 + 1.25, P, 0.05, "5 L/s leave through the leaks well below 60 m");
        assertEquals(5, g.value(p, "leak", 1), 1e-3);
        assertEquals(List.of(2), levels(g, p));
        assertTrue(g.actions(WorldAction.Rupture.class).isEmpty(), "without the leak it would have gone to 200 m");
    }

    @Test
    void oneBlockTearsPoursAndIsMended() {
        Rig g = new Rig();
        long s = g.add(ElementKind.SPRING, params("head", 80, "r", 0.1), new BlockPos(0, 0, 0), water(0, 0, 0, Face.EAST));
        long a = pipe(g, 1, 3), b = pipe(g, 4, 3), c = pipe(g, 7, 3);
        g.link(s, 0, a, 0);
        g.link(a, 1, b, 0);
        g.link(b, 1, c, 0);
        g.set(s, "head", 80, 0);
        g.commit(0);
        var torn = g.actions(WorldAction.Rupture.class);
        assertEquals(1, torn.size(), "one block of one pipe");
        assertEquals(new BlockPos(1, 0, 0), torn.get(0).at(), "where the pressure is highest");
        assertEquals(a, torn.get(0).element());
        assertTrue(g.actions(WorldAction.Burst.class).isEmpty());
        assertEquals(List.of(3), levels(g, a));
        double q = g.value(a, "leak", 1);
        assertEquals(81 / (0.1 + 0.005 + 0.02), q, 1, "it pours out at the floor");
        g.set(s, "head", 90, 2);
        g.set(s, "head", 80, 3);
        assertEquals(1, g.actions(WorldAction.Rupture.class).size(), "never twice");

        // a restored engine goes on pouring, sends no second rupture, and the leak again when asked
        List<WorldAction> later = new ArrayList<>();
        Snapshot.Saved saved = Snapshot.read(Snapshot.write(g.sim));
        Sim r = new Sim("restored", later::add, saved.clock());
        r.restore(saved.parts(), saved.links(), saved.base());
        assertEquals(q, r.read(a, 4).values().get("leak"), 1e-5);
        assertEquals(List.of(), later);
        r.resendLooks();
        assertEquals(List.of(new WorldAction.Leak(a, new BlockPos(1, 0, 0), 3)), later);

        // the world swaps the block: a ruptured pipe of one block and the rest of the run
        BlockPos one = new BlockPos(1, 0, 0);
        PortSpec w = water(1, 0, 0, Face.WEST), e = new PortSpec(1, w.conductor(), one, Face.EAST, w.elevation(), "");
        var hole = new ElementSpec(100, ElementKind.PIPE, params("ruptured", 1), List.of(one), List.of(w, e));
        PortSpec w2 = water(2, 0, 0, Face.WEST), e2 = new PortSpec(1, w.conductor(), new BlockPos(3, 0, 0), Face.EAST, w.elevation(), "");
        var rest = new ElementSpec(101, ElementKind.PIPE, params(), List.of(new BlockPos(2, 0, 0), new BlockPos(3, 0, 0)), List.of(w2, e2));
        g.sim.apply(List.of(new GridEdit.Change(List.of(a), List.of(hole, rest), List.of(),
                List.of(new Link(s, 0, 100, 0), new Link(100, 1, 101, 0), new Link(101, 1, b, 0)))), 5);
        assertEquals(1, g.actions(WorldAction.Rupture.class).size());
        assertEquals(List.of(3), levels(g, 100));
        assertEquals(81 / (0.1 + 0.005 + 0.005 + 0.02), g.value(100, "leak", 5), 1);
        // no water, no spray
        g.set(s, "head", -1.5, 6);
        assertEquals(List.of(3, 0), levels(g, 100));
        g.set(s, "head", 30, 7);
        assertEquals(List.of(3, 0, 3), levels(g, 100));
        // the wrench mends it: a whole pipe again
        var whole = new ElementSpec(102, ElementKind.PIPE, params(), List.of(one), List.of(w, e));
        g.sim.apply(List.of(new GridEdit.Change(List.of(100L), List.of(whole), List.of(),
                List.of(new Link(s, 0, 102, 0), new Link(102, 1, 101, 0)))), 8);
        assertEquals(0, g.read(s, 9).flow()[0], 1e-3, "tight again");
        assertEquals(31, g.read(c, 9).potential()[1], 1e-3);
        assertEquals(List.of(), levels(g, 102));
    }

    @Test
    void columnsLeakAndTearAtTheirLowestBlock() {
        Rig g = new Rig();
        long s = g.add(ElementKind.FLOW_SOURCE, params("flow", 20, "maxHead", 300), new BlockPos(0, 0, 0), water(0, 0, 0, Face.EAST));
        long c = g.add(ElementKind.PIPE_COLUMN, params("burstHead", 10), column(1, 0, 11, 0), water(1, 0, 0, Face.WEST), water(1, 11, 0, Face.UP));
        g.link(s, 0, c, 0);
        g.commit(0);
        // 250 L per m: 8 m after 100 s, 9.2 m after 115 s; then (P - 9.2) / 0.5 leaves: 10 m needs only 1.6 L/s
        g.sim.advance(99);
        assertEquals(List.of(), levels(g, c));
        g.sim.advance(101);
        assertEquals(List.of(1), levels(g, c));
        g.sim.advance(116);
        assertEquals(List.of(1, 2), levels(g, c));
        assertTrue(g.actions(WorldAction.Rupture.class).isEmpty());
        g.sim.advance(130);
        var torn = g.actions(WorldAction.Rupture.class);
        assertEquals(1, torn.size());
        assertEquals(new BlockPos(1, 0, 0), torn.get(0).at());
        assertEquals(List.of(1, 2, 3), levels(g, c));
        // what comes in goes out: Q = L / 0.02 at rest
        assertEquals(20 * 0.02, g.value(c, "level", 400), 1e-3);
        assertEquals(20, g.value(c, "leak", 400), 1e-2);
    }

    @Test
    void junctionsAndGaugesTearAndTanksBurst() {
        Rig g = new Rig();
        long s = g.add(ElementKind.SPRING, params("head", 20, "r", 1), new BlockPos(0, 0, 0), water(0, 0, 0, Face.EAST));
        long j = g.add(ElementKind.PIPE_JUNCTION, params("burstHead", 18), new BlockPos(1, 0, 0), water(1, 0, 0, Face.WEST), water(1, 0, 0, Face.EAST), water(1, 0, 0, Face.NORTH));
        long m = g.add(ElementKind.GAUGE, params("burstHead", 20), new BlockPos(2, 0, 0), water(2, 0, 0, Face.WEST), water(2, 0, 0, Face.EAST));
        g.link(s, 0, j, 0);
        g.link(j, 1, m, 0);
        g.commit(0);
        var torn = g.actions(WorldAction.Rupture.class);
        assertEquals(1, torn.size(), "the weaker one gives way and spares the other");
        assertEquals(j, torn.get(0).element());
        assertEquals(List.of(3), levels(g, j));
        assertEquals(List.of(), levels(g, m));
        assertTrue(g.value(j, "leak", 1) > 18);

        Rig h = new Rig();
        long f = h.add(ElementKind.SPRING, params("head", 30), new BlockPos(0, 0, 0), water(0, 0, 0, Face.EAST));
        long k = h.add(ElementKind.GAUGE, params("burstHead", 20), new BlockPos(1, 0, 0), water(1, 0, 0, Face.WEST), water(1, 0, 0, Face.EAST));
        h.link(f, 0, k, 0);
        h.commit(0);
        assertEquals(1, h.actions(WorldAction.Rupture.class).size());
        assertEquals(k, h.actions(WorldAction.Rupture.class).get(0).element());
    }

    /** A turbine with three phases, still spinning up, a tripped breaker on L2, a rectifier with a battery, a leaking pipe. */
    @Test
    void phasesAndLeaksSurviveASnapshot() {
        Rig g = new Rig();
        long s = g.add(ElementKind.SPRING, params("head", 30, "r", 0.1), new BlockPos(0, 0, 0), water(0, 0, 0, Face.EAST));
        long p = g.add(ElementKind.PIPE, params("burstHead", 32), new BlockPos(1, 0, 0), water(1, 0, 0, Face.WEST), water(1, 0, 0, Face.EAST));
        long t = g.add(ElementKind.GENERATOR, params("phases", 3, "maxPower", 1e6, "inertia", 30), new BlockPos(2, 0, 0),
                PhaseTest.join(new PortSpec[]{water(2, 0, 0, Face.WEST, "in"), water(2, 0, 0, Face.EAST, "out")}, PhaseTest.cable(2, Face.NORTH, "")));
        long d = g.add(ElementKind.DRAIN, params(), new BlockPos(3, 0, 0), water(3, 0, 0, Face.WEST));
        g.link(s, 0, p, 0);
        g.link(p, 1, t, 0);
        g.link(t, 1, d, 0);
        BlockPos b = new BlockPos(2, 0, -1), q = new BlockPos(2, 0, -2);
        long j = g.add(ElementKind.CABLE_JUNCTION, params("phases", 3), b, PhaseTest.join(PhaseTest.cable(2, Face.WEST, ""),
                PhaseTest.cable(2, Face.EAST, ""), PhaseTest.cable(2, Face.UP, "")));
        for (int k = 0; k < 4; k++) g.link(t, 2 + k, j, k);
        long br = g.add(ElementKind.BREAKER, params("tripCurrent", 1), q, port(PhaseTest.C[2], q, Face.WEST, "1"), port(PhaseTest.C[2], q, Face.EAST, "2"));
        long l = g.add(ElementKind.RESISTOR, params("ohms", 5, "maxPower", 1e6), q, port(PhaseTest.C[2], q, Face.WEST, "a"), port(PhaseTest.C[0], q, Face.WEST, "b"));
        g.link(j, 5, br, 0);
        g.link(br, 1, l, 0);
        g.link(j, 7, l, 1);
        long rect = g.add(ElementKind.RECTIFIER, params("maxCurrent", 1e6, "phases", 3), q, PhaseTest.join(PhaseTest.cable(2, Face.WEST, "ac"),
                new PortSpec[]{port(PhaseTest.C[1], q, Face.EAST, "plus"), port(PhaseTest.C[0], q, Face.EAST, "minus")}));
        for (int k = 0; k < 4; k++) g.link(j, 8 + k, rect, k);
        long bat = g.add(ElementKind.BATTERY, params("maxCurrent", 1e6, "rInternal", 1), q, port(PhaseTest.C[1], q, Face.EAST, "plus"), port(PhaseTest.C[0], q, Face.EAST, "minus"));
        g.link(rect, 4, bat, 0);
        g.link(rect, 5, bat, 1);
        g.commit(0);
        double t0 = 6;
        g.sim.advance(t0);
        assertEquals(0, g.value(br, "closed", t0), "tripped on L2");
        assertTrue(g.value(rect, "current", t0) > 5, "the battery is charged");
        int before = g.actions.size();
        Snapshot.Saved saved = Snapshot.read(Snapshot.write(g.sim));
        List<WorldAction> later = new ArrayList<>();
        Sim r = new Sim("restored", later::add, saved.clock());
        r.restore(saved.parts(), saved.links(), saved.base());
        for (double dt : new double[]{0, 0.5, 7, 60}) {
            for (long id : new long[]{s, p, t, d, j, br, l, rect, bat}) {
                Reading x = g.read(id, t0 + dt), y = r.read(id, t0 + dt);
                double tol = 1e-5 * (1 + dt) * 10;
                assertArrayEquals(x.potential(), y.potential(), tol, x.kind() + " at +" + dt);
                assertArrayEquals(x.potentialIm(), y.potentialIm(), tol, x.kind() + " at +" + dt);
                assertArrayEquals(x.flow(), y.flow(), tol, x.kind() + " at +" + dt);
                assertArrayEquals(x.flowIm(), y.flowIm(), tol, x.kind() + " at +" + dt);
                assertEquals(x.values().keySet(), y.values().keySet());
            }
        }
        assertEquals(g.actions.subList(before, g.actions.size()), later, "the same goes on happening");
    }
}
