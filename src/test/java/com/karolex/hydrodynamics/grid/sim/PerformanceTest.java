package com.karolex.hydrodynamics.grid.sim;

import static com.karolex.hydrodynamics.grid.sim.Rig.column;
import static com.karolex.hydrodynamics.grid.sim.Rig.params;
import static com.karolex.hydrodynamics.grid.sim.Rig.water;
import static com.karolex.hydrodynamics.grid.sim.Rig.wire;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import com.karolex.hydrodynamics.grid.api.BlockPos;
import com.karolex.hydrodynamics.grid.api.ElementKind;
import com.karolex.hydrodynamics.grid.api.ElementSpec;
import com.karolex.hydrodynamics.grid.api.EngineStats;
import com.karolex.hydrodynamics.grid.api.Face;
import com.karolex.hydrodynamics.grid.api.GridEdit;
import com.karolex.hydrodynamics.grid.api.GridQuery;
import com.karolex.hydrodynamics.grid.api.Link;

/** 2000 mixed elements: timings of edits, queries and Changes (printed; asserted loosely). */
class PerformanceTest {
    /** One plant of 100 elements at z: water line with tank, valve, generator; a lit electric loop. */
    record Plant(long valve, long gen, long load, long tank, long lastPipe, long drain) {
    }

    static Plant plant(Rig g, int z) {
        int x = 0;
        long prev = g.add(ElementKind.SPRING, params("head", 4), new BlockPos(x, 0, z), water(x, 0, z, Face.EAST));
        int prevPort = 0;
        for (int i = 0; i < 21; i++) {
            x++;
            long p = g.add(ElementKind.PIPE, params(), new BlockPos(x, 0, z), water(x, 0, z, Face.WEST), water(x, 0, z, Face.EAST));
            g.link(prev, prevPort, p, 0);
            prev = p;
            prevPort = 1;
        }
        x++;
        long tank = g.add(ElementKind.TANK, params(), column(x, 0, 2, z), water(x, 0, z, Face.WEST), water(x, 0, z, Face.EAST));
        g.link(prev, prevPort, tank, 0);
        prev = tank;
        for (int i = 0; i < 10; i++) {
            x++;
            long p = g.add(ElementKind.PIPE, params(), new BlockPos(x, 0, z), water(x, 0, z, Face.WEST), water(x, 0, z, Face.EAST));
            g.link(prev, 1, p, 0);
            prev = p;
        }
        x++;
        long valve = g.add(ElementKind.VALVE, params(), new BlockPos(x, 0, z), water(x, 0, z, Face.WEST), water(x, 0, z, Face.EAST));
        g.link(prev, 1, valve, 0);
        prev = valve;
        for (int i = 0; i < 5; i++) {
            x++;
            long p = g.add(ElementKind.PIPE, params(), new BlockPos(x, 0, z), water(x, 0, z, Face.WEST), water(x, 0, z, Face.EAST));
            g.link(prev, 1, p, 0);
            prev = p;
        }
        x++;
        int gx = x;
        long gen = g.add(ElementKind.GENERATOR, params(), new BlockPos(x, 0, z), water(x, 0, z, Face.WEST, "in"),
                water(x, 0, z, Face.EAST, "out"), Rig.cableA(x, 0, z, Face.NORTH, "a"), Rig.cableB(x, 0, z, Face.NORTH, "b"));
        g.link(prev, 1, gen, 0);
        prev = gen;
        long last = -1;
        for (int i = 0; i < 5; i++) {
            x++;
            long p = g.add(ElementKind.PIPE, params(), new BlockPos(x, 0, z), water(x, 0, z, Face.WEST), water(x, 0, z, Face.EAST));
            g.link(prev, 1, p, 0);
            prev = p;
            last = p;
        }
        x++;
        long drain = g.add(ElementKind.DRAIN, params(), new BlockPos(x, 0, z), water(x, 0, z, Face.WEST));
        g.link(prev, 1, drain, 0);
        // electric: splitter, 25 wires out, a bulb, 25 wires back (46 water + 52 electric + 2 below = 100)
        long sp = g.add(ElementKind.SPLITTER, params(), new BlockPos(gx, 1, z), Rig.cableA(gx, 1, z, Face.SOUTH, "a"),
                Rig.cableB(gx, 1, z, Face.SOUTH, "b"), wire(gx, 1, z, Face.NORTH, "a"), wire(gx, 1, z, Face.WEST, "b"));
        g.link(gen, 2, sp, 0);
        g.link(gen, 3, sp, 1);
        long w = sp;
        int wp = 2;
        for (int i = 0; i < 25; i++) {
            long n = g.add(ElementKind.WIRE, params(), new BlockPos(gx + 1 + i, 2, z), wire(gx + 1 + i, 2, z, Face.WEST, ""),
                    wire(gx + 1 + i, 2, z, Face.EAST, ""));
            g.link(w, wp, n, 0);
            w = n;
            wp = 1;
        }
        long load = g.add(ElementKind.BULB, params("ohms", 240), new BlockPos(gx + 30, 2, z), wire(gx + 30, 2, z, Face.WEST, ""),
                wire(gx + 30, 2, z, Face.EAST, ""));
        g.link(w, 1, load, 0);
        w = load;
        for (int i = 0; i < 25; i++) {
            long n = g.add(ElementKind.WIRE, params(), new BlockPos(gx + 1 + i, 3, z), wire(gx + 1 + i, 3, z, Face.WEST, ""),
                    wire(gx + 1 + i, 3, z, Face.EAST, ""));
            g.link(w, 1, n, 0);
            w = n;
        }
        g.link(w, 1, sp, 3);
        // a battery with a resistor of its own (a second, DC island)
        long bat = g.add(ElementKind.BATTERY, params(), new BlockPos(0, 5, z), wire(0, 5, z, Face.WEST, "minus"), wire(0, 5, z, Face.EAST, "plus"));
        long r = g.add(ElementKind.RESISTOR, params("ohms", 50), new BlockPos(1, 5, z), wire(1, 5, z, Face.WEST, ""), wire(1, 5, z, Face.EAST, ""));
        g.link(bat, 1, r, 0);
        g.link(r, 1, bat, 0);
        return new Plant(valve, gen, load, tank, last, drain);
    }

    private static double median(double[] a) {
        double[] b = a.clone();
        Arrays.sort(b);
        return b[b.length / 2];
    }

    private static double p95(double[] a) {
        double[] b = a.clone();
        Arrays.sort(b);
        return b[(int) (b.length * 0.95)];
    }

    @Test
    void twentyPlantsOfAHundredElements() {
        Rig g = new Rig();
        List<Plant> plants = new ArrayList<>();
        long t0 = System.nanoTime();
        for (int k = 0; k < 20; k++) plants.add(plant(g, 10 * k));
        g.commit(0);
        double build = (System.nanoTime() - t0) / 1e6;
        EngineStats s = g.sim.stats(0);
        assertEquals(2000, s.elements());
        System.out.printf("build 2000 elements: %.1f ms; %s%n", build, s);

        // run every plant to its steady state (spin-up, tank layers, bulb looks)
        double t = 0;
        t0 = System.nanoTime();
        g.sim.advance(t = 600);
        System.out.printf("600 s of game time: %.1f ms, %d events%n", (System.nanoTime() - t0) / 1e6, g.sim.events);
        assertTrue(g.value(plants.get(0).gen(), "frequency", t) > 1);

        // edit + re-solve: a valve setting in one plant (warm-up first)
        int n = 400;
        double[] edit = new double[n], query = new double[n], step = new double[n];
        for (int warm = 0; warm < 2; warm++) {
            for (int i = 0; i < n; i++) {
                Plant p = plants.get(i % 20);
                t += 0.05;
                g.sim.advance(t);
                long a = System.nanoTime();
                g.sim.apply(List.of(new GridEdit.SetParam(p.valve(), "open", i / 20 % 2 == 0 ? 0.5 : 1)), t);
                edit[i] = (System.nanoTime() - a) / 1e6;
                a = System.nanoTime();
                g.sim.read(plants.get((i + 7) % 20).load(), t);
                query[i] = (System.nanoTime() - a) / 1e6;
                a = System.nanoTime();
                g.sim.read(p.gen(), t + 0.01);
                step[i] = (System.nanoTime() - a) / 1e6;
                t += 0.01;
            }
        }
        System.out.printf("SetParam + re-solve: median %.3f ms, p95 %.3f ms%n", median(edit), p95(edit));
        System.out.printf("query (same time): median %.4f ms, p95 %.4f ms%n", median(query), p95(query));
        System.out.printf("query 10 ms later (closed-form step): median %.3f ms, p95 %.3f ms%n", median(step), p95(step));

        // a Change: a plant's drain replaced by a new one (rebuilds that plant's 98-element island)
        int m = 40;
        double[] change = new double[m];
        long nextId = 100_000;
        long[] drains = plants.stream().mapToLong(Plant::drain).toArray();
        for (int i = 0; i < m; i++) {
            int k = i % 20;
            Plant p = plants.get(k);
            var old = g.sim.parts.get(drains[k]);
            var spec = new ElementSpec(nextId++, ElementKind.DRAIN, params(), old.blocks, old.ports);
            t += 0.1;
            g.sim.advance(t);
            long a = System.nanoTime();
            g.sim.apply(List.of(new GridEdit.Change(List.of(drains[k]), List.of(spec), List.of(),
                    List.of(new Link(p.lastPipe(), 1, spec.id(), 0)))), t);
            change[i] = (System.nanoTime() - a) / 1e6;
            drains[k] = spec.id();
        }
        assertEquals(2000, g.sim.parts.size());
        assertTrue(g.value(drains[3], "flow", t) > 1, "the new drain takes the water");
        System.out.printf("Change (replace a drain, rebuild a 98-element island): median %.2f ms, p95 %.2f ms%n", median(change), p95(change));
        System.out.printf("totals: %s%n", g.sim.stats(0));
        double[] snap = new double[50];
        int bytes = 0;
        for (int i = 0; i < snap.length; i++) {
            long a = System.nanoTime();
            bytes = Snapshot.write(g.sim).length;
            snap[i] = (System.nanoTime() - a) / 1e6;
        }
        System.out.printf("snapshot of 2000 elements: %d bytes, median %.2f ms%n", bytes, median(snap));

        assertTrue(median(edit) < 5, "edit + re-solve median " + median(edit) + " ms");
        assertTrue(median(query) < 1, "query median " + median(query) + " ms");
    }

    /** 400 solar panels in strings of four, all on one battery: every drive changes at once. */
    @Test
    void aSolarFarmTakesItsDrivesInOneSolve() {
        Rig g = new Rig();
        long bat = g.add(ElementKind.BATTERY, params("maxCurrent", 1e9, "capacity", 1e7), new BlockPos(0, 0, 0), wire(0, 0, 0, Face.WEST, "minus"), wire(0, 0, 0, Face.EAST, "plus"));
        int strings = 100;
        var legs = new com.karolex.hydrodynamics.grid.api.PortSpec[strings + 1];
        Arrays.fill(legs, wire(0, 1, 0, Face.UP, ""));
        long plus = g.add(ElementKind.WIRE_JUNCTION, params("maxCurrent", 1e9), new BlockPos(0, 1, 0), legs);
        long minus = g.add(ElementKind.WIRE_JUNCTION, params("maxCurrent", 1e9), new BlockPos(0, 2, 0), legs);
        g.link(bat, 1, plus, strings);
        g.link(bat, 0, minus, strings);
        List<Long> panels = new ArrayList<>();
        for (int s = 0; s < strings; s++) {
            long prev = minus;
            for (int k = 0; k < 4; k++) {
                long p = g.add(ElementKind.SOLAR_PANEL, params("drive", 0.8), new BlockPos(k, 3, s), wire(k, 3, s, Face.WEST, "minus"), wire(k, 3, s, Face.EAST, "plus"));
                g.link(prev, k == 0 ? s : 1, p, 0);
                panels.add(p);
                prev = p;
            }
            g.link(prev, 1, plus, s);
        }
        g.commit(0);
        java.util.Random rnd = new java.util.Random(3);
        double[] ms = new double[60];
        long solves = 0;
        for (int i = 0; i < ms.length; i++) {
            List<GridEdit> edits = new ArrayList<>();
            double sun = 0.7 + 0.3 * Math.sin(i / 9.0);
            for (long p : panels) edits.add(new GridEdit.SetParam(p, "drive", Math.min(1, sun * (0.95 + 0.05 * rnd.nextDouble()))));
            solves = g.sim.solves;
            long a = System.nanoTime();
            g.sim.apply(edits, 3 * (i + 1));
            ms[i] = (System.nanoTime() - a) / 1e6;
            solves = g.sim.solves - solves;
        }
        System.out.printf("400 solar panels, all drives at once: median %.2f ms, p95 %.2f ms, %d solves%n", median(ms), p95(ms), solves);
        assertTrue(g.value(bat, "current", 181) < -10, "they charge the battery");
        assertTrue(median(ms) < 100);
    }

    @Test
    void roundTripsThroughTheEngineThread() throws Exception {
        Rig g = new Rig();
        List<Plant> plants = new ArrayList<>();
        for (int k = 0; k < 20; k++) plants.add(plant(g, 10 * k));
        EngineTest.Manual clock = new EngineTest.Manual();
        SimEngine e = new SimEngine("perf", null, x -> { }, clock);
        try {
            e.submit(g.take());
            e.query(new GridQuery.Stats()).get(10, TimeUnit.SECONDS);
            clock.t.set(600.0);
            e.query(new GridQuery.Stats()).get(10, TimeUnit.SECONDS);
            int n = 400;
            double[] trip = new double[n], query = new double[n];
            for (int warm = 0; warm < 2; warm++) {
                for (int i = 0; i < n; i++) {
                    long a = System.nanoTime();
                    e.submit(new GridEdit.SetParam(plants.get(i % 20).valve(), "open", i / 20 % 2 == 0 ? 0.5 : 1));
                    e.query(new GridQuery.Element(plants.get(i % 20).gen())).get(10, TimeUnit.SECONDS);
                    trip[i] = (System.nanoTime() - a) / 1e6;
                    a = System.nanoTime();
                    e.query(new GridQuery.Element(plants.get((i + 3) % 20).load())).get(10, TimeUnit.SECONDS);
                    query[i] = (System.nanoTime() - a) / 1e6;
                }
            }
            System.out.printf("engine thread: SetParam + query round trip median %.3f ms, p95 %.3f ms; query alone median %.3f ms%n",
                    median(trip), p95(trip), median(query));
            assertTrue(median(trip) < 5);
        } finally {
            e.close();
        }
    }

    @Test
    void oneIslandOfTwoThousandElements() {
        Rig g = new Rig();
        // twenty plants whose drains are replaced by a shared trunk: one island
        List<Plant> plants = new ArrayList<>();
        for (int k = 0; k < 20; k++) plants.add(plant(g, 10 * k));
        for (int k = 1; k < 20; k++) {
            // tie the electric loops together: one connected island of everything
            g.link(plants.get(k - 1).load(), 1, plants.get(k).load(), 1);
        }
        g.commit(0);
        assertEquals(21, g.sim.islands.size(), "the plants are joined electrically; the batteries stay apart");
        double t = 0;
        long t0 = System.nanoTime();
        g.sim.advance(t = 600);
        System.out.printf("big island: 600 s in %.1f ms, %d events; islands %d%n", (System.nanoTime() - t0) / 1e6, g.sim.events,
                g.sim.islands.size());
        int n = 100;
        double[] edit = new double[n], query = new double[n];
        for (int warm = 0; warm < 2; warm++) {
            for (int i = 0; i < n; i++) {
                t += 0.05;
                g.sim.advance(t);
                long a = System.nanoTime();
                g.sim.apply(List.of(new GridEdit.SetParam(plants.get(i % 20).valve(), "open", i / 20 % 2 == 0 ? 0.5 : 1)), t);
                edit[i] = (System.nanoTime() - a) / 1e6;
                a = System.nanoTime();
                g.sim.read(plants.get((i + 7) % 20).load(), t);
                query[i] = (System.nanoTime() - a) / 1e6;
            }
        }
        System.out.printf("big island SetParam + re-solve: median %.2f ms, p95 %.2f ms; query median %.4f ms%n", median(edit),
                p95(edit), median(query));
        assertTrue(median(edit) < 500, "a sanity bound only: this case is slow by design (see the report)");
    }
}
