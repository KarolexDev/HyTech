package com.karolex.hydrodynamics.grid.sim;

import static com.karolex.hydrodynamics.grid.sim.Rig.cableA;
import static com.karolex.hydrodynamics.grid.sim.Rig.cableB;
import static com.karolex.hydrodynamics.grid.sim.Rig.params;
import static com.karolex.hydrodynamics.grid.sim.Rig.water;
import static com.karolex.hydrodynamics.grid.sim.Rig.wire;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.karolex.hydrodynamics.grid.api.BlockPos;
import com.karolex.hydrodynamics.grid.api.ElementKind;
import com.karolex.hydrodynamics.grid.api.Face;
import com.karolex.hydrodynamics.grid.api.Reading;

/** The generator: steady state and power balance, spin-down, a bulb on it. */
class GeneratorTest {
    /** Spring (head) - valve - generator - drain; the generator's cable to a splitter and a load (null: none). */
    private static long[] plant(Rig g, double head, ElementKind load, double ohms) {
        long s = g.add(ElementKind.SPRING, params("head", head), new BlockPos(0, 0, 0), water(0, 0, 0, Face.EAST));
        long v = g.add(ElementKind.VALVE, params(), new BlockPos(1, 0, 0), water(1, 0, 0, Face.WEST), water(1, 0, 0, Face.EAST));
        long gen = g.add(ElementKind.GENERATOR, params(), new BlockPos(2, 0, 0), water(2, 0, 0, Face.WEST, "in"),
                water(2, 0, 0, Face.EAST, "out"), cableA(2, 0, 0, Face.NORTH, "a"), cableB(2, 0, 0, Face.NORTH, "b"));
        long d = g.add(ElementKind.DRAIN, params(), new BlockPos(3, 0, 0), water(3, 0, 0, Face.WEST));
        g.link(s, 0, v, 0);
        g.link(v, 1, gen, 0);
        g.link(gen, 1, d, 0);
        long sp = -1, l = -1;
        if (load != null) {
            sp = g.add(ElementKind.SPLITTER, params(), new BlockPos(2, 0, -1), cableA(2, 0, -1, Face.SOUTH, "a"),
                    cableB(2, 0, -1, Face.SOUTH, "b"), wire(2, 0, -1, Face.NORTH, "a"), wire(2, 0, -1, Face.WEST, "b"));
            l = g.add(load, load == ElementKind.BULB ? params("ohms", ohms, "maxPower", 1e5, "ratedPower", 60)
                    : params("ohms", ohms, "maxPower", 1e5), new BlockPos(2, 0, -2), wire(2, 0, -2, Face.SOUTH, ""),
                    wire(2, 0, -2, Face.WEST, ""));
            g.link(gen, 2, sp, 0);
            g.link(gen, 3, sp, 1);
            g.link(sp, 2, l, 0);
            g.link(l, 1, sp, 3);
        }
        g.commit(0);
        return new long[]{s, v, gen, d, sp, l};
    }

    @Test
    void steadyStateBalancesWattsAndFrequencyFollowsTheHead() {
        double[] ratio = new double[2];
        double[] heads = {3, 6};
        for (int k = 0; k < 2; k++) {
            Rig g = new Rig();
            long[] e = plant(g, heads[k], ElementKind.RESISTOR, 20);
            double t = 2000;
            Reading gen = g.read(e[2], t);
            double q = gen.values().get("omega"), dH = gen.potential()[0] - gen.potential()[1];
            double pe = gen.values().get("power"), f = gen.values().get("frequency");
            assertTrue(q > 1, "water flows: " + q);
            assertEquals(2.5 * q, f, 1e-9);
            assertEquals(q, gen.flow()[0], 1e-4, "steady: the rotor's flow is the water's flow (up to the leakage)");
            // the water power taken by the generator (head minus friction) is the electric power E I
            double water = Part.G * (dH * q - (0.05 + 0.02) * q * q);
            assertEquals(water, pe, 1e-6 * water);
            // and E I is spent in rInternal, the splitter and the load
            double pl = g.value(e[5], "power", t), i = Math.sqrt(pl / 20);
            assertEquals(pe, pl + i * i * (0.5 + 2 * 0.001), 1e-6 * pe);
            assertEquals(6 * q, gen.values().get("emf"), 1e-9);
            ratio[k] = f / dH;
        }
        assertEquals(ratio[0], ratio[1], 1e-6 * ratio[0], "f is proportional to the head across the generator");
    }

    @Test
    void spinDownAfterTheSupplyCloses() {
        Rig g = new Rig();
        long[] e = plant(g, 3, null, 0);
        double t0 = 2000;
        double q0 = g.value(e[2], "omega", t0);
        assertTrue(q0 > 10);
        assertEquals(List.of("Slow", "Normal", "Fast"), g.looks(e[2]), "spun up to " + 2.5 * q0 + " Hz");
        g.set(e[1], "open", 0, t0);
        double tau = 3 / (0.05 + 0.02 + Part.CONTACT);
        for (double dt : new double[]{1, 10, 40, 100}) {
            assertEquals(q0 * Math.exp(-dt / tau), g.value(e[2], "omega", t0 + dt), 1e-6 * q0, "after " + dt + " s");
        }
        assertEquals(0, g.value(e[3], "flow", t0 + 10), 1e-5, "no water leaves: the rotor turns on its own");
        g.sim.advance(t0 + 400);
        assertEquals(List.of("Slow", "Normal", "Fast", "Normal", "Slow", "Off"), g.looks(e[2]), "and down again");
        assertEquals(1, g.read(e[2], t0 + 400).values().get("omega") / (q0 * Math.exp(-400 / tau)), 1e-3);
    }

    @Test
    void aBulbOnTheGeneratorLights() {
        Rig g = new Rig();
        long[] e = plant(g, 1.2, ElementKind.BULB, 240);
        double t = 2000;
        double p = g.value(e[5], "power", t), f = g.value(e[2], "frequency", t);
        List<String> bulb = g.looks(e[5]), gen = g.looks(e[2]);
        long level = Math.min(15, Math.round(15 * p / 60));
        assertTrue(level > 5, "the plant is sized for a lit bulb: " + p + " W");
        assertEquals("L" + level, bulb.get(bulb.size() - 1));
        for (int k = 1; k < bulb.size(); k++)
            assertTrue(Integer.parseInt(bulb.get(k).substring(1)) > Integer.parseInt(bulb.get(k - 1).substring(1)),
                    "it brightens as the rotor spins up: " + bulb);
        String gw = f < 1 ? "Off" : f < 30 ? "Slow" : f < 70 ? "Normal" : "Fast";
        assertEquals(gw, gen.get(gen.size() - 1));
        assertEquals(1, g.value(e[5], "ac", t), 0);
        assertEquals(f, g.value(e[5], "frequency", t), 1e-9, "the bulb's island runs at the generator's frequency");
    }

    @Test
    void aRectifierFeedsDcAndKeepsTheBatteryOffTheAcGrid() {
        Rig g = new Rig();
        long[] e = plant(g, 3, null, 0);
        long rect = g.add(ElementKind.RECTIFIER, params(), new BlockPos(2, 0, -1), cableA(2, 0, -1, Face.WEST, "acA"),
                cableB(2, 0, -1, Face.WEST, "acB"), cableA(2, 0, -1, Face.EAST, "plus"), cableB(2, 0, -1, Face.EAST, "minus"));
        long sp = g.add(ElementKind.SPLITTER, params(), new BlockPos(3, 0, -1), cableA(3, 0, -1, Face.WEST, "a"),
                cableB(3, 0, -1, Face.WEST, "b"), wire(3, 0, -1, Face.NORTH, "a"), wire(3, 0, -1, Face.SOUTH, "b"));
        long r = g.add(ElementKind.RESISTOR, params("ohms", 100, "maxPower", 1e4), new BlockPos(4, 0, -1), wire(4, 0, -1, Face.WEST, ""),
                wire(4, 0, -1, Face.EAST, ""));
        long bat = g.add(ElementKind.BATTERY, params(), new BlockPos(5, 0, -1), wire(5, 0, -1, Face.WEST, "minus"),
                wire(5, 0, -1, Face.EAST, "plus"));
        g.link(e[2], 2, rect, 0);
        g.link(e[2], 3, rect, 1);
        g.link(rect, 2, sp, 0);
        g.link(rect, 3, sp, 1);
        g.link(sp, 2, r, 0);
        g.link(r, 1, bat, 1);
        g.link(bat, 0, sp, 3);
        g.commit(1);
        double t = 2000;
        double q0 = 0.8 * 36000, q = g.value(bat, "charge", t);
        assertTrue(q > q0 + 100, "the battery charges: " + q);
        assertEquals(1, g.value(e[2], "ac", t), 0);
        assertEquals(0, g.value(bat, "ac", t), 0, "the rectifier keeps the DC side apart");
        assertEquals(0, g.value(r, "ac", t), 0);
        assertTrue(g.actions(com.karolex.hydrodynamics.grid.api.WorldAction.BurnOut.class).isEmpty());
        assertTrue(g.actions(com.karolex.hydrodynamics.grid.api.WorldAction.Explode.class).isEmpty());
        double ir = g.value(rect, "current", t), ib = g.value(bat, "current", t);
        assertTrue(ir > 0.1, "DC flows: " + ir);
        assertEquals(-ir, ib, 1e-5, "into the battery (discharge current is positive), up to the leakage");
        // and the generator's power ends up in rInternal, the rectifier, the resistor, the splitter and the battery
        double pg = g.value(e[2], "power", t), emf = g.value(bat, "emf", t);
        double pr = g.value(r, "power", t), i = ir;
        assertEquals(pg, pr + i * i * (0.5 + 0.1 + 0.05 + 2 * 0.001) + emf * i, 1e-4 * pg);
    }
}
