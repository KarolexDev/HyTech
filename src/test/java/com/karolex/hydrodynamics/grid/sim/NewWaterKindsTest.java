package com.karolex.hydrodynamics.grid.sim;

import static com.karolex.hydrodynamics.grid.sim.Rig.cableA;
import static com.karolex.hydrodynamics.grid.sim.Rig.cableB;
import static com.karolex.hydrodynamics.grid.sim.Rig.column;
import static com.karolex.hydrodynamics.grid.sim.Rig.params;
import static com.karolex.hydrodynamics.grid.sim.Rig.water;
import static com.karolex.hydrodynamics.grid.sim.Rig.wire;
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
import com.karolex.hydrodynamics.grid.api.Reading;
import com.karolex.hydrodynamics.grid.api.WorldAction;

/** The water kinds added after the first version, and devices whose sides have several ports. */
class NewWaterKindsTest {
    private static final double RL = LinkObj.R;

    private static List<BlockPos> box(int x, int y, int z, int n) {
        List<BlockPos> b = new ArrayList<>();
        for (int j = 0; j < n; j++) for (int i = 0; i < n; i++) for (int k = 0; k < n; k++) b.add(new BlockPos(x + i, y + j, z + k));
        return b;
    }

    @Test
    void vatFillsShowsItsFillAndKeepsItWhenItsPortsChange() {
        Rig g = new Rig();
        long s = g.add(ElementKind.FLOW_SOURCE, params("flow", 10), new BlockPos(-1, 1, 0), water(-1, 1, 0, Face.EAST));
        long v = g.add(ElementKind.VAT, params(), box(0, 0, 0, 2), water(0, 1, 0, Face.WEST));
        g.link(s, 0, v, 0);
        g.commit(0);
        assertEquals(1000, g.value(v, "volume", 100), 0.1);
        assertEquals(0.25, g.value(v, "level", 100), 1e-4, "4 m^2 of floor");
        g.sim.advance(500);
        assertEquals(List.of("Fill1", "Fill2", "Fill3"), g.looks(v));
        ElementSpec again = new ElementSpec(50, ElementKind.VAT, params(), box(0, 0, 0, 2), List.of());
        g.sim.apply(List.of(new GridEdit.Change(List.of(v), List.of(again), List.of(), List.of())), 500);
        assertEquals(5000, g.value(50, "volume", 500), 0.5);
        assertTrue(g.looks(50).isEmpty(), "the world shows Fill3 already");
        g.state(50, 0, 100, 501);
        assertEquals(List.of("Fill0"), g.looks(50));
    }

    @Test
    void closedVatBursts() {
        Rig g = new Rig();
        long s = g.add(ElementKind.SPRING, params("head", 20), new BlockPos(-1, 0, 0), water(-1, 0, 0, Face.EAST));
        long v = g.add(ElementKind.VAT, params(), new BlockPos(0, 0, 0), water(0, 0, 0, Face.WEST));
        g.link(s, 0, v, 0);
        g.commit(0);
        g.sim.advance(100);
        assertEquals(1, g.actions(WorldAction.Burst.class).size());
        assertTrue(g.read(v, 100).burnt());
    }

    @Test
    void vatsTouchingOnSeveralFacesEqualize() {
        Rig g = new Rig();
        List<com.karolex.hydrodynamics.grid.api.PortSpec> pa = new ArrayList<>(), pb = new ArrayList<>();
        for (int y = 0; y < 2; y++)
            for (int z = 0; z < 2; z++) {
                pa.add(water(1, y, z, Face.EAST));
                pb.add(water(2, y, z, Face.WEST));
            }
        var none = new com.karolex.hydrodynamics.grid.api.PortSpec[0];
        long a = g.add(ElementKind.VAT, params(), box(0, 0, 0, 2), pa.toArray(none)), b = g.add(ElementKind.VAT, params(), box(2, 0, 0, 2), pb.toArray(none));
        for (int i = 0; i < 4; i++) g.link(a, i, b, i);
        g.commit(0);
        g.state(a, 0, 6000, 0);
        assertEquals(3000, g.value(a, "volume", 500), 1);
        assertEquals(3000, g.value(b, "volume", 500), 1);
    }

    @Test
    void reservoirKeepsItsLevel() {
        Rig g = new Rig();
        long r = g.add(ElementKind.RESERVOIR, params("fill", 0.5), box(0, 0, 0, 2), water(1, 0, 0, Face.EAST));
        long d = g.add(ElementKind.DRAIN, params(), new BlockPos(2, 0, 0), water(2, 0, 0, Face.WEST));
        g.link(r, 0, d, 0);
        g.commit(0);
        // the drain's head is below or above the opening at 0.25: solve Q for both and take the one that fits
        double q = 1 / (0.005 + RL + 0.02);
        if (q * 0.02 < 0.25) q = 0.75 / (0.005 + RL);
        assertEquals(q, g.value(r, "flow", 0), 1e-3);
        assertEquals(q, g.value(r, "flow", 1e5), 1e-3, "for ever");
        assertEquals(1, g.value(r, "level", 0), 0);
        g.set(r, "fill", 0.1, 1e5);
        assertEquals(0, g.value(r, "flow", 1e5), 1e-4, "its surface is below the opening");
    }

    @Test
    void flowSourceHoldsFlowThenHead() {
        Rig g = new Rig();
        long s = g.add(ElementKind.FLOW_SOURCE, params(), new BlockPos(0, 0, 0), water(0, 0, 0, Face.EAST));
        long v = g.add(ElementKind.VALVE, params(), new BlockPos(1, 0, 0), water(1, 0, 0, Face.WEST), water(1, 0, 0, Face.EAST));
        long d = g.add(ElementKind.DRAIN, params(), new BlockPos(2, 0, 0), water(2, 0, 0, Face.WEST));
        g.link(s, 0, v, 0);
        g.link(v, 1, d, 0);
        g.commit(0);
        assertEquals(5, g.value(d, "flow", 0), 1e-4);
        g.set(v, "open", 0, 1);
        assertEquals(0, g.value(s, "flow", 1), 1e-3);
        assertEquals(30, g.value(s, "head", 1), 1e-3, "it holds maxHead");
        g.set(v, "open", 0.001, 2);
        assertEquals(30 / (10 + 2 * RL + 0.02 + 1e-3), g.value(s, "flow", 2), 0.03, "through a narrow gap at maxHead");
        g.set(v, "open", 1, 3);
        assertEquals(5, g.value(s, "flow", 3), 1e-4);

        // against a higher head it stops and takes nothing back
        Rig h = new Rig();
        long s2 = h.add(ElementKind.FLOW_SOURCE, params("maxHead", 2), new BlockPos(0, 0, 0), water(0, 0, 0, Face.EAST));
        long sp = h.add(ElementKind.SPRING, params("head", 6), new BlockPos(1, 0, 0), water(1, 0, 0, Face.WEST));
        h.link(s2, 0, sp, 0);
        h.commit(0);
        assertEquals(0, h.value(s2, "flow", 0), 1e-6);
        assertEquals(7, h.value(s2, "head", 0), 1e-3);
    }

    @Test
    void checkValveLetsWaterThroughOneWay() {
        for (boolean forward : new boolean[]{true, false}) {
            Rig g = new Rig();
            long a = g.add(ElementKind.SPRING, params("head", forward ? 3 : 1), new BlockPos(0, 0, 0), water(0, 0, 0, Face.EAST));
            long c = g.add(ElementKind.CHECK_VALVE, params(), new BlockPos(1, 0, 0), water(1, 0, 0, Face.WEST, "in"), water(1, 0, 0, Face.EAST, "out"));
            long b = g.add(ElementKind.SPRING, params("head", forward ? 1 : 3), new BlockPos(2, 0, 0), water(2, 0, 0, Face.WEST));
            g.link(a, 0, c, 0);
            g.link(c, 1, b, 0);
            g.commit(0);
            assertEquals(forward ? 2 / (0.01 + 2 * RL + 0.01) : 0, g.value(c, "flow", 0), 1e-3);
            assertEquals(forward ? 1 : 0, g.value(c, "open", 0), 0);
        }
    }

    /** Spring - electric pump - tank 6 blocks up; the pump on a source of `volts` through a splitter. Returns {pump, tank, source}. */
    private static long[] pumping(Rig g, ElementKind source, double volts, double springHead) {
        long s = g.add(ElementKind.SPRING, params("head", springHead), new BlockPos(0, 0, 0), water(0, 0, 0, Face.EAST));
        long p = g.add(ElementKind.ELECTRIC_PUMP, params(), new BlockPos(1, 0, 0), water(1, 0, 0, Face.WEST, "in"), water(1, 0, 0, Face.EAST, "out"),
                cableA(1, 0, 0, Face.NORTH, "a"), cableB(1, 0, 0, Face.NORTH, "b"));
        long t = g.add(ElementKind.SPRING, params("head", 5), new BlockPos(2, 0, 0), water(2, 0, 0, Face.WEST));
        long sp = g.add(ElementKind.SPLITTER, params(), new BlockPos(1, 0, -1), cableA(1, 0, -1, Face.SOUTH, "a"),
                cableB(1, 0, -1, Face.SOUTH, "b"), wire(1, 0, -1, Face.NORTH, "a"), wire(1, 0, -1, Face.WEST, "b"));
        boolean ac = source == ElementKind.AC_VOLTAGE_SOURCE;
        long v = g.add(source, params("volts", volts), new BlockPos(1, 0, -2), wire(1, 0, -2, Face.WEST, ac ? "a" : "minus"),
                wire(1, 0, -2, Face.EAST, ac ? "b" : "plus"));
        g.link(s, 0, p, 0);
        g.link(p, 1, t, 0);
        g.link(p, 2, sp, 0);
        g.link(p, 3, sp, 1);
        g.link(v, 1, sp, 2);
        g.link(v, 0, sp, 3);
        g.commit(0);
        return new long[]{p, t, v};
    }

    @Test
    void electricPumpLiftsWaterWithTheCablesPower() {
        for (ElementKind k : new ElementKind[]{ElementKind.VOLTAGE_SOURCE, ElementKind.AC_VOLTAGE_SOURCE})
            for (double sign : new double[]{1, -1}) {
                Rig g = new Rig();
                double U = sign * 60;
                long[] e = pumping(g, k, U, 1);
                // k I - Rw Q = 4 (from head 2 to 6); U = Re I + 9.81 k Q
                double kh = 4, Rw = 0.02 + 2 * RL + 0.01, Re = 8 + 0.05 + 0.002, w = Part.G * kh;
                double q = (kh * 60 / Re - 4) / (Rw + kh * w / Re), i = (4 + Rw * q) / kh;
                assertEquals(q, g.value(e[0], "flow", 0), 1e-3);
                assertEquals(sign * i, g.value(e[0], "current", 0), 1e-3);
                Reading r = g.read(e[0], 0);
                double hydraulic = Part.G * kh * i * q;
                assertEquals(hydraulic + 8 * i * i, r.values().get("power"), 1e-2, "the water's power comes from the cable");
                assertEquals(List.of("On"), g.looks(e[0]));
                g.sim.advance(5);
                assertTrue(g.actions(WorldAction.BurnOut.class).isEmpty(), "it stands AC and DC");
                g.set(e[2], "volts", 0, 5);
                assertEquals(0, g.value(e[0], "flow", 5), 1e-4, "no water runs back");
                assertEquals(List.of("On", "Off"), g.looks(e[0]));
            }
        Rig dry = new Rig();
        long[] e = pumping(dry, ElementKind.VOLTAGE_SOURCE, 60, -0.9);
        assertEquals(0, dry.value(e[0], "flow", 0), 1e-4, "it cannot suck air");
        assertEquals(60 / 8.052, dry.value(e[0], "current", 0), 1e-3);
        Rig hot = new Rig();
        e = pumping(hot, ElementKind.VOLTAGE_SOURCE, 400, -0.9);
        assertTrue(hot.read(e[0], 0).burnt(), "20 kW");
        // water pushed through it: no generator
        Rig push = new Rig();
        e = pumping(push, ElementKind.VOLTAGE_SOURCE, 0, 10);
        assertEquals(5 / 0.04, push.value(e[0], "flow", 0), 0.01);
        assertEquals(0, push.value(e[0], "current", 0), 1e-6);
    }

    /**
     * Springs, pumps, valves, check valves and electric pumps at random, in rings no player would build: the
     * pieces agree with the solution, but for a few nets of electric pumps that are coupled by water and
     * cable alike (the engine then reports it and goes on).
     */
    @Test
    void randomPumpNetsSettle() {
        java.util.Random rnd = new java.util.Random(11);
        for (int withElectric = 0; withElectric < 2; withElectric++) {
            int bad = 0;
            for (int net = 0; net < 400; net++) {
            Rig g = new Rig();
            int n = 3 + rnd.nextInt(3);
            // a ring of junctions, a device between each pair; all electric pumps on one supply per net
            long[] dev = new long[2 * n], node = new long[n];
            List<List<com.karolex.hydrodynamics.grid.api.PortSpec>> legs = new ArrayList<>();
            for (int k = 0; k < n; k++) legs.add(new ArrayList<>());
            long gen = g.add(ElementKind.WIND_TURBINE, params("volts", 20 + rnd.nextInt(200), "drive", 1), new BlockPos(0, 9, 0),
                    cableA(0, 9, 0, Face.EAST, "a"), cableB(0, 9, 0, Face.EAST, "b"));
            List<long[]> late = new ArrayList<>();
            for (int k = 0; k < 2 * n; k++) {
                int a = rnd.nextInt(n), b = (a + 1 + rnd.nextInt(n - 1)) % n, y = rnd.nextInt(4);
                ElementKind kind = new ElementKind[]{ElementKind.ELECTRIC_PUMP, ElementKind.PUMP, ElementKind.CHECK_VALVE}[1 - withElectric + rnd.nextInt(2 + withElectric)];
                dev[k] = kind == ElementKind.ELECTRIC_PUMP
                        ? g.add(kind, params("maxPower", 1e9), new BlockPos(k, y, 1), water(k, y, 1, Face.WEST, "in"), water(k, y, 1, Face.EAST, "out"),
                        cableA(k, y, 1, Face.NORTH, "a"), cableB(k, y, 1, Face.NORTH, "b"))
                        : g.add(kind, kind == ElementKind.PUMP ? params("on", rnd.nextInt(2)) : params(), new BlockPos(k, y, 1),
                        water(k, y, 1, Face.WEST, "in"), water(k, y, 1, Face.EAST, "out"));
                if (kind == ElementKind.ELECTRIC_PUMP) {
                    g.link(gen, 0, dev[k], 2);
                    g.link(gen, 1, dev[k], 3);
                }
                late.add(new long[]{a, legs.get(a).size(), dev[k], 0});
                legs.get(a).add(water(a, y, 5, Face.UP));
                late.add(new long[]{b, legs.get(b).size(), dev[k], 1});
                legs.get(b).add(water(b, y, 5, Face.UP));
            }
            for (int k = 0; k < n; k++) {
                if (k < 2) {
                    long s = g.add(ElementKind.SPRING, params("head", rnd.nextInt(8)), new BlockPos(k, 0, 7), water(k, 0, 7, Face.UP));
                    late.add(new long[]{k, legs.get(k).size(), s, 0});
                    legs.get(k).add(water(k, 0, 5, Face.DOWN));
                }
                node[k] = g.add(ElementKind.PIPE_JUNCTION, params("burstHead", 1e9), new BlockPos(k, 0, 5),
                        legs.get(k).toArray(new com.karolex.hydrodynamics.grid.api.PortSpec[0]));
            }
            for (long[] l : late) g.link(node[(int) l[0]], (int) l[1], l[2], (int) l[3]);
            g.commit(0);
            for (Island i : g.sim.islands)
                if (!(i.margin(Island.view(i.lastZ, new double[0])) >= 0)) bad++;
            }
            assertTrue(bad <= (withElectric == 1 ? 8 : 0), "mode " + withElectric + ": " + bad + " of 400 nets do not settle");
        }
    }

    /** Flow source - tank (3 high) with a float switch on top - loop of source, float, resistor. */
    @Test
    void floatSwitchFollowsTheLevelBelow() {
        Rig g = new Rig();
        long in = g.add(ElementKind.FLOW_SOURCE, params("flow", 10), new BlockPos(-1, 0, 0), water(-1, 0, 0, Face.EAST));
        long t = g.add(ElementKind.TANK, params(), column(0, 0, 0, 0), water(0, 0, 0, Face.WEST), water(0, 0, 0, Face.UP), water(0, 0, 0, Face.EAST));
        long v = g.add(ElementKind.VALVE, params("open", 0), new BlockPos(1, 0, 0), water(1, 0, 0, Face.WEST), water(1, 0, 0, Face.EAST));
        long d = g.add(ElementKind.DRAIN, params(), new BlockPos(2, 0, 0), water(2, 0, 0, Face.WEST));
        long f = g.add(ElementKind.FLOAT_SWITCH, params(), new BlockPos(0, 1, 0), wire(0, 1, 0, Face.WEST, ""), wire(0, 1, 0, Face.EAST, ""),
                water(0, 1, 0, Face.DOWN, "sense"));
        long s = g.add(ElementKind.VOLTAGE_SOURCE, params(), new BlockPos(5, 0, 0), wire(5, 0, 0, Face.WEST, "minus"), wire(5, 0, 0, Face.EAST, "plus"));
        long r = g.add(ElementKind.RESISTOR, params("ohms", 10, "maxPower", 1e3), new BlockPos(6, 0, 0), wire(6, 0, 0, Face.WEST, ""), wire(6, 0, 0, Face.EAST, ""));
        g.link(in, 0, t, 0);
        g.link(t, 1, f, 2);
        g.link(t, 2, v, 0);
        g.link(v, 1, d, 0);
        g.link(s, 1, f, 0);
        g.link(f, 1, r, 0);
        g.link(r, 1, s, 0);
        g.commit(0);
        assertEquals(0, g.value(r, "current", 99), 1e-5);
        assertEquals(0.99, g.value(f, "head", 99), 1e-3, "it sees the water below its opening");
        assertEquals(24 / 10.05, g.value(r, "current", 100.1), 1e-3, "full: closed");
        assertEquals(List.of("Closed"), g.looks(f));
        assertEquals(0, g.read(f, 100.1).flow()[2], 1e-4, "no flow into the float");
        g.set(in, "flow", 0, 101);
        g.set(v, "open", 1, 101);
        double t9 = 101;
        while (g.value(t, "level", t9) > 0.95) t9 += 0.05;
        assertEquals(1, g.value(f, "closed", t9), 0, "hysteresis");
        while (g.value(t, "level", t9) > 0.89) t9 += 0.05;
        assertEquals(0, g.value(f, "closed", t9), 0);
        assertEquals(List.of("Closed", "Open"), g.looks(f));
    }

    @Test
    void severalPortsOfOneSideAreOneTerminal() {
        Rig g = new Rig();
        // a valve two cells tall: a spring at its lower west port, a drain at its upper east port
        long s = g.add(ElementKind.SPRING, params("head", 5), new BlockPos(0, 0, 0), water(0, 0, 0, Face.EAST));
        long v = g.add(ElementKind.VALVE, params("r", 0.5), new BlockPos(1, 0, 0), water(1, 0, 0, Face.WEST), water(1, 1, 0, Face.WEST),
                water(1, 0, 0, Face.EAST), water(1, 1, 0, Face.EAST));
        long d = g.add(ElementKind.DRAIN, params(), new BlockPos(2, 1, 0), water(2, 1, 0, Face.WEST));
        g.link(s, 0, v, 0);
        g.link(v, 3, d, 0);
        g.commit(0);
        // the drain's head stays below the upper opening at 1.25: a weir there
        assertEquals((6 - 1.25) / (0.005 + RL + 0.5 + RL), g.value(d, "flow", 0), 1e-3);
        g.set(v, "open", 0, 1);
        assertEquals(0, g.value(d, "flow", 1), 1e-4);

        // a resistor two cells tall, joined on different rows
        long b = g.add(ElementKind.VOLTAGE_SOURCE, params(), new BlockPos(9, 0, 0), wire(9, 0, 0, Face.WEST, "minus"), wire(9, 0, 0, Face.EAST, "plus"));
        long r = g.add(ElementKind.RESISTOR, params(), new BlockPos(10, 0, 0), wire(10, 0, 0, Face.WEST, ""), wire(10, 1, 0, Face.WEST, ""),
                wire(10, 0, 0, Face.EAST, ""), wire(10, 1, 0, Face.EAST, ""));
        g.link(b, 1, r, 0);
        g.link(b, 0, r, 3);
        g.commit(2);
        assertEquals(24 / 10.05, g.value(b, "current", 2), 1e-5);
    }

    @Test
    void anEditRevivesAStoppedIsland() {
        Rig g = new Rig();
        long s = g.add(ElementKind.SPRING, params("head", 3), new BlockPos(0, 0, 0), water(0, 0, 0, Face.EAST));
        long t = g.add(ElementKind.TANK, params(), column(1, 0, 4, 0), water(1, 0, 0, Face.WEST));
        g.link(s, 0, t, 0);
        g.commit(0);
        Island i = g.sim.islands.iterator().next();
        i.freeze(new RuntimeException("test"));
        g.set(s, "head", 2, 1);
        assertEquals(3, g.value(t, "level", 200), 1e-2);
    }
}
