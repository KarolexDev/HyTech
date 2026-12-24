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
            l = g.add(load, params("ohms", ohms, "maxPower", 1e5), new BlockPos(2, 0, -2), wire(2, 0, -2, Face.SOUTH, ""),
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
        String want = p < 3 ? "Off" : p < 24 ? "Dim" : p < 60 ? "On" : "Bright";
        assertEquals("On", want, "the plant is sized for a lit bulb: " + p + " W");
        assertEquals(want, bulb.get(bulb.size() - 1));
        assertEquals(List.of("Dim", "On"), bulb, "it brightens as the rotor spins up");
        String gw = f < 1 ? "Off" : f < 30 ? "Slow" : f < 70 ? "Normal" : "Fast";
        assertEquals(gw, gen.get(gen.size() - 1));
        assertEquals(1, g.value(e[5], "ac", t), 0);
        assertEquals(f, g.value(e[5], "frequency", t), 1e-9, "the bulb's island runs at the generator's frequency");
    }
}
