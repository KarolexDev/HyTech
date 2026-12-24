package com.karolex.hydrodynamics.grid.sim;

import static com.karolex.hydrodynamics.grid.sim.Rig.column;
import static com.karolex.hydrodynamics.grid.sim.Rig.params;
import static com.karolex.hydrodynamics.grid.sim.Rig.water;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.karolex.hydrodynamics.grid.api.BlockPos;
import com.karolex.hydrodynamics.grid.api.ElementKind;
import com.karolex.hydrodynamics.grid.api.Face;
import com.karolex.hydrodynamics.grid.api.WorldAction;

/** Water: the crest law, tanks, columns, pumps, valves. */
class WaterTest {
    static final double RL = LinkObj.R;
    /** Volume the leaks (1e-6 L/s per m of head, per node) may lose in these small networks, L/s. */
    static final double LEAKAGE = 5e-5;

    /** Two springs with heads E_A = 1 + hA, E_B = 1 + hB joined through an opening at h = 0.25. */
    private static double crestFlow(double hA, double hB, double r) {
        Rig g = new Rig();
        long a = g.add(ElementKind.SPRING, params("head", hA, "r", r), new BlockPos(0, 0, 0), water(0, 0, 0, Face.EAST));
        long b = g.add(ElementKind.SPRING, params("head", hB, "r", r), new BlockPos(1, 0, 0), water(1, 0, 0, Face.WEST));
        g.link(a, 0, b, 0);
        g.commit(0);
        double qa = -g.read(a, 0).flow()[0], qb = g.read(b, 0).flow()[0];
        assertEquals(qa, qb, 1e-9 + 1e-9 * Math.abs(qa), "what leaves A enters B");
        return qa;
    }

    @Test
    void crestLawAllPiecesBothWays() {
        double r = 1e-4, h = 0.25;
        // both sides above the opening: a resistor
        assertEquals((3 - 2) / (r + RL + r), crestFlow(2, 1, r), 1e-4);
        assertEquals(-(3 - 2) / (r + RL + r), crestFlow(1, 2, r), 1e-4);
        // one side above: a weir from that side, whatever the other side's head
        assertEquals((3 - h) / (r + RL), crestFlow(2, -0.9, r), 1e-3);
        assertEquals((3 - h) / (r + RL), crestFlow(2, -0.95, r), 1e-3);
        assertEquals(-(3 - h) / (r + RL), crestFlow(-0.9, 2, r), 1e-3);
        // neither above: nothing
        assertEquals(0, crestFlow(-0.8, -0.9, r), 1e-5);
        assertEquals(0, crestFlow(-0.9, -0.8, r), 1e-5);
    }

    @Test
    void twoTanksEqualizeOnlyDownToTheOpening() {
        Rig g = new Rig();
        // tank A: x=0, y 0..3; tank B: x=2, y 0..3; a pipe at y = 2 between them (opening at 2.25)
        long a = g.add(ElementKind.TANK, params(), column(0, 0, 3, 0), water(0, 2, 0, Face.EAST));
        long p = g.add(ElementKind.PIPE, params(), new BlockPos(1, 2, 0), water(1, 2, 0, Face.WEST), water(1, 2, 0, Face.EAST));
        long b = g.add(ElementKind.TANK, params(), column(2, 0, 3, 0), water(2, 2, 0, Face.WEST));
        g.link(a, 0, p, 0);
        g.link(p, 1, b, 0);
        g.commit(0);
        g.state(a, 0, 3500, 0);
        assertEquals(3.5, g.value(a, "level", 0), 1e-9);
        double total = g.value(a, "volume", 0) + g.value(b, "volume", 0);
        // water starts to flow: weir from A into the pipe, B below the opening
        assertTrue(g.read(p, 1).flow()[0] > 10);
        // the exact law: L_A - 2.25 decays with tau = R C, R = link + pipe + link
        double tau = (RL + 0.01 + RL) * 1000;
        assertEquals(2.25 + 1.25 * Math.exp(-20 / tau), g.value(a, "level", 20), 1e-4);
        assertEquals(2.25 + 1.25 * Math.exp(-50 / tau), g.value(a, "level", 50), 1e-4);
        double t = 600;
        double va = g.value(a, "volume", t), vb = g.value(b, "volume", t);
        assertEquals(2250, va, 0.5, "A drains down to the opening");
        assertEquals(1250, vb, 0.5);
        assertEquals(total, va + vb, LEAKAGE * t, "volume is conserved (up to the leakage)");
        assertTrue(g.value(b, "level", t) < 2.25, "B stays below the opening");
    }

    @Test
    void tankFedFromBelowFillsToTheSpringHead() {
        Rig g = new Rig();
        long s = g.add(ElementKind.SPRING, params("head", 3), new BlockPos(0, 0, 0), water(0, 0, 0, Face.EAST));
        long p = g.add(ElementKind.PIPE, params(), new BlockPos(1, 0, 0), water(1, 0, 0, Face.WEST), water(1, 0, 0, Face.EAST));
        long t = g.add(ElementKind.TANK, params(), column(2, 0, 5, 0), water(2, 0, 0, Face.WEST));
        g.link(s, 0, p, 0);
        g.link(p, 1, t, 0);
        g.commit(0);
        assertEquals(4.0, g.value(t, "level", 300), 1e-4, "up to y + 1 + head = 4");
        assertEquals(4000, g.value(t, "volume", 300), 0.1);
        assertEquals(0, g.read(p, 300).flow()[0], 1e-3);
    }

    /** Spring (head h -> E = 1 + h) - column up to y = 4 - pipe at y = 4 - column down - drain. */
    private static long[] overCrest(Rig g, double head) {
        long s = g.add(ElementKind.SPRING, params("head", head), new BlockPos(0, 0, 0), water(0, 0, 0, Face.EAST));
        long up = g.add(ElementKind.PIPE_COLUMN, params(), column(1, 0, 4, 0), water(1, 0, 0, Face.WEST), water(1, 4, 0, Face.EAST));
        long top = g.add(ElementKind.PIPE, params(), new BlockPos(2, 4, 0), water(2, 4, 0, Face.WEST), water(2, 4, 0, Face.EAST));
        long down = g.add(ElementKind.PIPE_COLUMN, params(), column(3, 0, 4, 0), water(3, 4, 0, Face.WEST), water(3, 0, 0, Face.DOWN));
        long d = g.add(ElementKind.DRAIN, params(), new BlockPos(3, -1, 0), water(3, -1, 0, Face.UP));
        g.link(s, 0, up, 0);
        g.link(up, 1, top, 0);
        g.link(top, 1, down, 0);
        g.link(down, 1, d, 0);
        g.commit(0);
        return new long[]{s, up, top, down, d};
    }

    @Test
    void noSiphonThenFlowAtTheRightTime() {
        Rig g = new Rig();
        long[] e = overCrest(g, 1);   // E = 2 < crest 4.25
        long s = e[0], up = e[1], top = e[2], d = e[4];
        assertEquals(2.0, g.value(up, "level", 200), 1e-4, "the rising pipe fills up to the source head");
        assertEquals(0, g.read(top, 200).flow()[0], 1e-5, "no flow over the crest");
        assertEquals(0, g.value(d, "flow", 200), 1e-5);
        // raise the head to E = 7: the column fills like a small tank and spills at 4.25
        double t0 = 200;
        g.set(s, "head", 6, t0);
        double cap = 1000 * 0.25, R = 0.005 + RL + 5 * 0.01 / 2, tau = R * cap;
        double tc = tau * Math.log((7 - 2.0) / (7 - 4.25));
        assertEquals(0, g.read(top, t0 + tc - 0.01).flow()[0], 1e-5, "not yet");
        assertTrue(g.read(top, t0 + tc + 0.01).flow()[0] > 0.05, "flow has started");
        assertTrue(g.value(d, "flow", t0 + 100) > 10, "and reaches the drain");
    }

    @Test
    void columnFillsThenDeliversOverItsTop() {
        Rig g = new Rig();
        long s = g.add(ElementKind.SPRING, params("head", 6), new BlockPos(0, 0, 0), water(0, 0, 0, Face.EAST));
        long c = g.add(ElementKind.PIPE_COLUMN, params(), column(1, 0, 2, 0), water(1, 0, 0, Face.WEST), water(1, 2, 0, Face.UP));
        long d = g.add(ElementKind.DRAIN, params(), new BlockPos(1, 3, 0), water(1, 3, 0, Face.DOWN));
        g.link(s, 0, c, 0);
        g.link(c, 1, d, 0);
        g.commit(0);
        // like a tank of 250 L/m from 0 to 3 behind R = spring + link + half the column
        double R = 0.005 + RL + 3 * 0.01 / 2, tau = R * 250;
        double tf = tau * Math.log(7.0 / 4.0);
        assertEquals(250 * (7 - 7 * Math.exp(-1.0 / tau)), g.value(c, "volume", 1), 1e-2);
        assertEquals(0, g.value(d, "flow", tf - 0.01), 1e-5, "nothing over the top while it fills");
        assertTrue(g.value(d, "flow", tf + 0.02) > 0, "full: it delivers over its top");
        double q = g.value(d, "flow", 100);
        assertEquals(q, -g.read(s, 100).flow()[0], 1e-4, "steady: what comes in goes out (up to the leakage)");
        assertEquals(1, g.value(c, "fill", 100), 1e-3);
        assertTrue(g.value(c, "level", 100) > 3, "pressurized above its top");
    }

    @Test
    void pumpLiftsUntilItsHead() {
        Rig g = new Rig();
        long a = g.add(ElementKind.TANK, params("area", 10), column(0, 0, 1, 0), water(0, 0, 0, Face.EAST));
        long pump = g.add(ElementKind.PUMP, params("on", 1), new BlockPos(1, 0, 0), water(1, 0, 0, Face.WEST, "in"),
                water(1, 0, 0, Face.EAST, "out"));
        long b = g.add(ElementKind.TANK, params(), column(2, 0, 9, 0), water(2, 0, 0, Face.WEST));
        g.link(a, 0, pump, 0);
        g.link(pump, 1, b, 0);
        g.commit(0);
        g.state(a, 0, 15000, 0);
        double t = 1000;
        double la = g.value(a, "level", t), lb = g.value(b, "level", t);
        assertEquals(6.0, lb - la, 1e-3, "lifted until the head difference is the pump's head");
        assertEquals(7.5 / 1.1, lb, 1e-2);
        assertEquals(15000, g.value(a, "volume", t) + g.value(b, "volume", t), LEAKAGE * t);
        assertEquals(0, g.value(pump, "flow", t), 1e-4);
    }

    @Test
    void pumpCannotSuckFromADryInlet() {
        Rig g = new Rig();
        long a = g.add(ElementKind.TANK, params("area", 10), column(0, 0, 1, 0), water(0, 0, 0, Face.EAST));
        long pump = g.add(ElementKind.PUMP, params("on", 1), new BlockPos(1, 0, 0), water(1, 0, 0, Face.WEST, "in"),
                water(1, 0, 0, Face.EAST, "out"));
        long b = g.add(ElementKind.TANK, params(), column(2, 0, 9, 0), water(2, 0, 0, Face.WEST));
        g.link(a, 0, pump, 0);
        g.link(pump, 1, b, 0);
        g.commit(0);
        g.state(a, 0, 1000, 0);   // level 0.1, below the inlet at 0.25
        assertEquals(0, g.value(pump, "flow", 10), 1e-5);
        assertEquals(0, g.value(b, "volume", 100), 1e-3);
        assertEquals(1000, g.value(a, "volume", 100), 1e-2);
    }

    @Test
    void valveClosedHalfOpen() {
        double[] opens = {1, 0.1, 0};
        for (double open : opens) {
            Rig g = new Rig();
            long s = g.add(ElementKind.SPRING, params("head", 3), new BlockPos(0, 0, 0), water(0, 0, 0, Face.EAST));
            long v = g.add(ElementKind.VALVE, params("open", open), new BlockPos(1, 0, 0), water(1, 0, 0, Face.WEST),
                    water(1, 0, 0, Face.EAST));
            long d = g.add(ElementKind.DRAIN, params(), new BlockPos(2, 0, 0), water(2, 0, 0, Face.WEST));
            g.link(s, 0, v, 0);
            g.link(v, 1, d, 0);
            g.commit(0);
            double q = g.value(d, "flow", 1);
            if (open == 0) {
                assertEquals(0, q, 1e-5);
            } else {
                // all pieces pass: E = 4 to the drain's floor 0 through spring, links, valve, drain
                double expect = 4 / (0.005 + RL + 0.01 / open + RL + 0.02);
                assertEquals(expect, q, 1e-3 * expect);
                assertTrue(0.02 * q > 0.25, "the drain is above the opening, as assumed");
            }
        }
    }

    @Test
    void tankBursts() {
        Rig g = new Rig();
        long s = g.add(ElementKind.SPRING, params("head", 6), new BlockPos(0, 0, 0), water(0, 0, 0, Face.EAST));
        long t = g.add(ElementKind.TANK, params("burstHead", 5), new BlockPos(1, 0, 0), water(1, 0, 0, Face.WEST));
        g.link(s, 0, t, 0);
        g.commit(0);
        g.sim.advance(100);
        var bursts = g.actions(WorldAction.Burst.class);
        assertEquals(1, bursts.size());
        assertEquals(t, bursts.get(0).element());
        assertTrue(g.read(t, 100).burnt());
        assertEquals(0, g.read(s, 100).flow()[0], 1e-5, "no flow into a burst tank");
    }

    @Test
    void sealedEndsPassNothing() {
        Rig g = new Rig();
        // a spring into a pipe whose far end is sealed (a port without a link)
        long s = g.add(ElementKind.SPRING, params("head", 3), new BlockPos(0, 0, 0), water(0, 0, 0, Face.EAST));
        long p = g.add(ElementKind.PIPE, params(), List.of(new BlockPos(1, 0, 0), new BlockPos(2, 0, 0)), water(1, 0, 0, Face.WEST),
                water(2, 0, 0, Face.EAST));
        g.link(s, 0, p, 0);
        // a column fed at its foot, sealed at its top: it fills to the spring head and holds
        long s2 = g.add(ElementKind.SPRING, params("head", 2), new BlockPos(0, 0, 5), water(0, 0, 5, Face.EAST));
        long c = g.add(ElementKind.PIPE_COLUMN, params(), column(1, 0, 3, 5), water(1, 0, 5, Face.DOWN), water(1, 3, 5, Face.UP));
        g.link(s2, 0, c, 0);
        g.commit(0);
        assertEquals(0, g.value(s, "flow", 10), 1e-4, "only the leakage of the sealed end");
        assertEquals(4.0, g.read(p, 10).potential()[1], 1e-3, "the sealed end stands at the spring's head");
        double t = 5000;
        assertEquals(3.0, g.value(c, "level", t), 1e-3);
        assertEquals(0, g.value(s2, "flow", t), 1e-4);
        assertTrue(g.actions(WorldAction.Burst.class).isEmpty());
    }
}
