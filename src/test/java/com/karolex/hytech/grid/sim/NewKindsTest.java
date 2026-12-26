package com.karolex.hytech.grid.sim;

import static com.karolex.hytech.grid.sim.Rig.cableA;
import static com.karolex.hytech.grid.sim.Rig.cableB;
import static com.karolex.hytech.grid.sim.Rig.params;
import static com.karolex.hytech.grid.sim.Rig.wire;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.junit.jupiter.api.Test;

import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.ElementSpec;
import com.karolex.hytech.grid.api.Face;
import com.karolex.hytech.grid.api.GridEdit;
import com.karolex.hytech.grid.api.PortSpec;
import com.karolex.hytech.grid.api.WorldAction;

/** The electric kinds added after the first version: steady states by hand formulas, limits, states, save and restore. */
class NewKindsTest {
    private static final double C = Part.CONTACT;

    /** A wire device at x with ports WEST (role a) and EAST (role b). */
    private static long dev(Rig g, ElementKind kind, Map<String, Double> p, int x, String a, String b) {
        return g.add(kind, p, new BlockPos(x, 0, 0), wire(x, 0, 0, Face.WEST, a), wire(x, 0, 0, Face.EAST, b));
    }

    private static long dc(Rig g, ElementKind kind, Map<String, Double> p, int x) {
        return dev(g, kind, p, x, "minus", "plus");
    }

    private static long two(Rig g, ElementKind kind, Map<String, Double> p, int x) {
        return dev(g, kind, p, x, "", "");
    }

    private static long load(Rig g, double ohms, int x) {
        return two(g, ElementKind.RESISTOR, params("ohms", ohms, "maxPower", 1e9), x);
    }

    /** Closes a loop: port 1 of each to port 0 of the next. */
    private static void loop(Rig g, long... e) {
        for (int i = 0; i < e.length; i++) g.link(e[i], 1, e[(i + 1) % e.length], 0);
    }

    /** A cable device: "a" and "b" on each of the faces. */
    private static long cable(Rig g, ElementKind kind, Map<String, Double> p, int x, Face... faces) {
        List<PortSpec> ps = new ArrayList<>();
        for (Face f : faces) {
            ps.add(cableA(x, 0, 0, f, "a"));
            ps.add(cableB(x, 0, 0, f, "b"));
        }
        return g.add(kind, p, new BlockPos(x, 0, 0), ps.toArray(new PortSpec[0]));
    }

    /** A splitter (cable ports 0, 1) with a load of `ohms` across its wires (2, 3); returns the load. */
    private static long[] cableLoad(Rig g, double ohms, int x) {
        long sp = g.add(ElementKind.SPLITTER, params(), new BlockPos(x, 0, 0), cableA(x, 0, 0, Face.WEST, "a"),
                cableB(x, 0, 0, Face.WEST, "b"), wire(x, 0, 0, Face.NORTH, "a"), wire(x, 0, 0, Face.SOUTH, "b"));
        long r = load(g, ohms, x + 1);
        g.link(sp, 2, r, 0);
        g.link(r, 1, sp, 3);
        return new long[]{sp, r};
    }

    /** The same rig, saved and restored at time t. */
    private static Rig reload(Rig g, double t) {
        g.sim.advance(t);
        Snapshot.Saved s = Snapshot.read(Snapshot.write(g.sim));
        Rig h = new Rig();
        h.sim.now = s.clock();
        h.sim.restore(s.parts(), s.links(), s.base());
        return h;
    }

    private static int burnt(Rig g) {
        return g.actions(WorldAction.BurnOut.class).size() + g.actions(WorldAction.Explode.class).size();
    }

    // ------------------------------------------------------------------ driven DC sources

    @Test
    void solarPanelFollowsTheLight() {
        Rig g = new Rig();
        long s = dc(g, ElementKind.SOLAR_PANEL, params(), 0);
        long r = load(g, 5, 1);
        loop(g, s, r);
        g.commit(0);
        assertEquals(0, g.value(s, "current", 0), 1e-6, "dark");
        g.set(s, "drive", 0.5, 1);
        assertEquals(3 / 5.4, g.value(s, "current", 1), 1e-6);
        assertEquals(3, g.value(s, "emf", 1), 1e-12);
        assertEquals(3 - 0.4 * 3 / 5.4, g.value(s, "volts", 1), 1e-6);
        g.set(s, "drive", 1, 2);
        assertEquals(6 / 5.4, g.value(s, "current", 2), 1e-6);
        long solves = g.sim.solves;
        g.set(s, "drive", 0.9995, 3);
        assertEquals(solves, g.sim.solves, "a change below 1e-3 costs nothing");
        g.set(s, "drive", Double.NaN, 3);
        assertEquals(6 / 5.4, g.value(s, "current", 3), 1e-6);
        assertEquals(1, reload(g, 4).value(s, "drive", 4), 0);
    }

    @Test
    void aDarkPanelTakesNothingFromTheBatteryAndDoesNotCutItsString() {
        Rig g = new Rig();
        long s = dc(g, ElementKind.SOLAR_PANEL, params("volts", 24), 0);
        long b = dc(g, ElementKind.BATTERY, params(), 1);
        g.link(s, 1, b, 1);
        g.link(s, 0, b, 0);
        long lit = dc(g, ElementKind.SOLAR_PANEL, params("drive", 1), 10), dark = dc(g, ElementKind.SOLAR_PANEL, params(), 11);
        loop(g, lit, dark, load(g, 5, 12));
        g.commit(0);
        assertEquals(0, g.value(b, "current", 0), 1e-6);
        g.set(s, "drive", 1, 1);
        assertEquals(-(24 - 12.6) / 0.45, g.value(b, "current", 1), 1e-4, "in the light it charges the battery");
        assertEquals(6 / 5.8, g.value(lit, "current", 1), 1e-6, "the dark panel passes the current of its string");
    }

    @Test
    void thermalGeneratorLooks() {
        Rig g = new Rig();
        long s = dc(g, ElementKind.THERMAL_GENERATOR, params("drive", 0.04), 0);
        loop(g, s, load(g, 10, 1));
        g.commit(0);
        assertTrue(g.looks(s).isEmpty());
        g.set(s, "drive", 0.5, 1);
        assertEquals(List.of("On"), g.looks(s));
        assertEquals(12 / 10.5, g.value(s, "current", 1), 1e-6);
    }

    // ------------------------------------------------------------------ driven AC sources

    @Test
    void windTurbineMakesAcOnAllItsFacesWhileTheWindBlows() {
        Rig g = new Rig();
        long w = cable(g, ElementKind.WIND_TURBINE, params("drive", 0.5), 0, Face.WEST, Face.EAST, Face.NORTH, Face.SOUTH);
        long[] a = cableLoad(g, 20, 5), b = cableLoad(g, 20, 8);
        g.link(w, 2, a[0], 0);
        g.link(w, 3, a[0], 1);
        g.link(w, 6, b[0], 0);
        g.link(w, 7, b[0], 1);
        g.commit(0);
        double i = 30 / (0.4 + (20 + 0.002) / 2);
        assertEquals(i, g.value(w, "current", 0), 1e-5, "both loads, one terminal");
        assertEquals(i / 2, Math.abs(g.read(w, 0).flow()[2]), 1e-5, "half of it through each face");
        assertEquals(1, g.value(a[1], "ac", 0), 0);
        assertEquals(25, g.value(a[1], "frequency", 0), 1e-12);
        assertEquals(List.of("Normal"), g.looks(w));
        g.set(w, "drive", 0.005, 1);
        assertEquals(0, g.value(w, "current", 1), 1e-9, "open below 0.01");
        assertEquals(0, g.value(a[1], "ac", 1), 0, "no wind, no AC");
        assertEquals(List.of("Normal", "Off"), g.looks(w));
        g.set(w, "drive", 0.2, 2);
        g.set(w, "drive", 0.9, 3);
        assertEquals(List.of("Normal", "Off", "Slow", "Fast"), g.looks(w));
    }

    @Test
    void aWeakerTurbineIdlesBesideAStrongerOne() {
        Rig g = new Rig();
        long strong = cable(g, ElementKind.WIND_TURBINE, params("drive", 1), 0, Face.EAST, Face.NORTH);
        long weak = cable(g, ElementKind.WATER_WHEEL, params("drive", 0.5), 1, Face.WEST);
        long[] l = cableLoad(g, 20, 5);
        g.link(strong, 0, weak, 0);
        g.link(strong, 1, weak, 1);
        g.link(strong, 2, l[0], 0);
        g.link(strong, 3, l[0], 1);
        g.commit(0);
        assertEquals(0, g.value(weak, "current", 0), 1e-9);
        assertEquals(60 / 20.402, g.value(strong, "current", 0), 1e-5);
        assertEquals(50, g.value(l[1], "frequency", 0), 1e-12, "the frequency of the one that works");
        // two equal ones share the load
        g.set(strong, "volts", 15, 1);
        g.set(weak, "drive", 0.5, 1);
        assertEquals(15 / 20.202 / 2, g.value(weak, "current", 1), 1e-5);
    }

    @Test
    void aRingOfTurbinesHasASolution() {
        // four turbines in a square, each cable face touching the next: a ring of ideal connections
        Rig g = new Rig();
        long[] w = new long[4];
        for (int k = 0; k < 4; k++) w[k] = cable(g, ElementKind.WIND_TURBINE, params("drive", 1), k, Face.WEST, Face.EAST, Face.NORTH);
        for (int k = 0; k < 4; k++) {
            g.link(w[k], 2, w[(k + 1) % 4], 0);
            g.link(w[k], 3, w[(k + 1) % 4], 1);
        }
        long[] l = cableLoad(g, 20, 9);
        g.link(w[0], 4, l[0], 0);
        g.link(w[0], 5, l[0], 1);
        g.commit(0);
        assertEquals(60 / (20.002 + 0.1), g.value(l[1], "current", 0), 1e-3);
        for (long k : w) assertEquals(60 / 20.102 / 4, g.value(k, "current", 0), 1e-3);
    }

    // ------------------------------------------------------------------ run time

    @Test
    void handCrankRunsForItsTime() {
        Rig g = new Rig();
        long k = dc(g, ElementKind.HAND_CRANK, params("maxFuel", 20.0), 0);
        long r = load(g, 11, 1);
        loop(g, k, r);
        g.commit(0);
        assertEquals(0, g.value(r, "power", 0), 1e-9);
        g.fuel(k, 5, 1);
        assertEquals(1, g.value(k, "current", 1), 1e-6);
        assertEquals(List.of("On"), g.looks(k));
        g.fuel(k, 3, 2);
        assertEquals(7, g.value(k, "fuel", 2), 1e-9);
        assertEquals(1, g.value(k, "current", 8.9), 1e-6);
        assertEquals(0, g.value(k, "current", 9.001), 1e-6, "over");
        assertEquals(0, g.value(k, "fuel", 9.001), 0);
        assertEquals(List.of("On", "Off"), g.looks(k));
        g.fuel(k, 1000, 20);
        assertEquals(20, g.value(k, "fuel", 20), 1e-9, "no more than maxFuel");
    }

    /** Turning it again and again keeps it going but stores nothing. */
    @Test
    void handCrankStopsSoonAfterTheLastTurn() {
        Rig g = new Rig();
        long k = dc(g, ElementKind.HAND_CRANK, params(), 0), r = load(g, 11, 1);
        loop(g, k, r);
        g.commit(0);
        for (int t = 1; t <= 6; t++) {
            g.fuel(k, com.karolex.hytech.grid.world.Dispatch.CRANK_SECONDS, t);
            assertEquals(1, g.value(k, "current", t + 0.99), 1e-6);
        }
        assertEquals(1, g.value(k, "current", 7.49), 1e-6);
        assertEquals(0, g.value(k, "current", 7.51), 1e-6);
    }

    @Test
    void combustionGeneratorBurnsItsFuelThroughARestoreAndExplodesWhenShorted() {
        Rig g = new Rig();
        long k = cable(g, ElementKind.COMBUSTION_GENERATOR, params(), 0, Face.WEST, Face.EAST);
        long[] l = cableLoad(g, 100, 1);
        g.link(k, 2, l[0], 0);
        g.link(k, 3, l[0], 1);
        g.commit(0);
        assertEquals(0, g.value(l[1], "ac", 0), 0);
        g.fuel(k, 60, 10);
        assertEquals(120 / 100.302, g.value(k, "current", 10), 1e-5);
        assertEquals(50, g.value(l[1], "frequency", 10), 0);
        Rig h = reload(g, 30);
        assertEquals(40, h.value(k, "fuel", 30), 1e-9);
        assertEquals(120 / 100.302, h.value(k, "current", 30), 1e-5);
        assertEquals(0, h.value(k, "current", 70.01), 1e-6);
        assertEquals(List.of("Off"), h.looks(k));
        g.set(l[1], "ohms", 0.2, 31);
        var ex = g.actions(WorldAction.Explode.class);
        assertEquals(1, ex.size());
        assertEquals(k, ex.get(0).element());
        assertEquals(2f, ex.get(0).power());
    }

    @Test
    void fuelAndDriveStayWithTheBlockWhenItIsTurned() {
        Rig g = new Rig();
        long k = dc(g, ElementKind.HAND_CRANK, params("maxFuel", 20.0), 0), s = dc(g, ElementKind.SOLAR_PANEL, params(), 5);
        long f = two(g, ElementKind.FUSE, params(), 7);
        g.commit(0);
        g.fuel(k, 10, 0);
        g.set(s, "drive", 0.7, 0);
        g.set(f, "closed", 0, 0);
        List<ElementSpec> turned = new ArrayList<>();
        for (long id : new long[]{k, s, f}) {
            Part p = g.sim.parts.get(id);
            List<PortSpec> ports = new ArrayList<>();
            for (PortSpec q : p.ports) ports.add(new PortSpec(q.index(), q.conductor(), q.block(),
                    q.face() == Face.WEST ? Face.NORTH : Face.SOUTH, Double.NaN, q.role()));
            turned.add(new ElementSpec(id + 100, p.kind, params(), p.blocks, ports));
        }
        g.sim.apply(List.of(new GridEdit.Change(List.of(k, s, f), turned, List.of(), List.of())), 4);
        assertEquals(6, g.value(k + 100, "fuel", 4), 1e-9);
        assertEquals(0.7, g.value(s + 100, "drive", 4), 0);
        assertEquals(0, g.value(f + 100, "closed", 4), 0, "a blown fuse stays blown");
        g.sim.advance(11);
        assertEquals(List.of("Off"), g.looks(k + 100), "the world showed On: the engine knows");
    }

    @Test
    void aStoppedGeneratorStaysStoppedWhenItIsTurned() {
        Rig g = new Rig();
        long k = g.add(ElementKind.COMBUSTION_GENERATOR, params(), new BlockPos(0, 0, 0));
        g.commit(0);
        g.fuel(k, 100, 0);
        g.set(k, "on", 0, 10);
        g.sim.apply(List.of(new GridEdit.Change(List.of(k), List.of(new ElementSpec(77, ElementKind.COMBUSTION_GENERATOR, params(),
                List.of(new BlockPos(0, 0, 0)), List.of())), List.of(), List.of())), 20);
        assertEquals(0, g.value(77, "on", 30), 0);
        assertEquals(90, g.value(77, "fuel", 30), 1e-9);
    }

    // ------------------------------------------------------------------ fixed AC sources, transformer, inverter

    @Test
    void acSourcesMakeAc() {
        Rig g = new Rig();
        long v = dev(g, ElementKind.AC_VOLTAGE_SOURCE, params("volts", 120), 0, "a", "b");
        long r = load(g, 60, 1);
        loop(g, v, r);
        long c = dev(g, ElementKind.AC_CURRENT_SOURCE, params("amps", 5, "freq", 60), 10, "a", "b");
        long q = load(g, 10, 11);
        loop(g, c, q);
        g.commit(0);
        assertEquals(120 / 60.05, g.value(v, "current", 0), 1e-5);
        assertEquals(50, g.value(r, "frequency", 0), 0);
        assertEquals(5, g.value(q, "current", 0), 1e-5);
        assertEquals(60, g.value(q, "frequency", 0), 0);
        g.set(q, "ohms", 1000, 1);
        assertEquals(250 / 1000.001, g.value(q, "current", 1), 1e-5, "at its compliance");
        g.sim.advance(10);
        assertEquals(0, burnt(g), "AC sources stand AC");
        g.set(r, "ohms", 1, 10);
        assertEquals(1, burnt(g), "above maxCurrent");
        assertTrue(g.read(v, 10).burnt());
    }

    @Test
    void everyDcSourceBurnsOnAcAfterTwoSeconds() {
        for (ElementKind k : new ElementKind[]{ElementKind.SOLAR_PANEL, ElementKind.HAND_CRANK, ElementKind.THERMAL_GENERATOR,
                ElementKind.CAPACITOR, ElementKind.VOLTAGE_SOURCE, ElementKind.CURRENT_SOURCE, ElementKind.BATTERY}) {
            Rig g = new Rig();
            long v = dev(g, ElementKind.AC_VOLTAGE_SOURCE, params("volts", 12), 0, "a", "b");
            long d = dc(g, k, params(), 1);
            loop(g, v, load(g, 50, 2), d);
            g.commit(0);
            g.sim.advance(1.9);
            assertEquals(0, burnt(g), k.id);
            g.sim.advance(2.1);
            assertTrue(g.read(d, 2.1).burnt(), k.id);
        }
    }

    @Test
    void acReachesEveryPortOfASideOfAnOpenSwitch() {
        Rig g = new Rig();
        long v = dev(g, ElementKind.AC_VOLTAGE_SOURCE, params(), 0, "a", "b");
        long sw = g.add(ElementKind.SWITCH, params(), new BlockPos(1, 0, 0), wire(1, 0, 0, Face.WEST, ""), wire(1, 1, 0, Face.WEST, ""),
                wire(1, 0, 0, Face.EAST, ""), wire(1, 1, 0, Face.EAST, ""));
        long near = load(g, 10, 5), far = load(g, 10, 6);
        g.link(v, 1, sw, 0);
        g.link(sw, 1, near, 0);
        g.link(sw, 3, far, 0);
        g.commit(0);
        assertEquals(1, g.value(near, "ac", 0), 0);
        assertEquals(0, g.value(far, "ac", 0), 0);
        g.set(sw, "on", 1, 1);
        assertEquals(1, g.value(far, "ac", 1), 0);
    }

    /** Source - splitter - transformer - splitter - load; returns {source, transformer, load}. */
    private static long[] stepped(Rig g, ElementKind source, double volts, double ohms) {
        long v = source == ElementKind.VOLTAGE_SOURCE ? dc(g, source, params("volts", volts), 0)
                : dev(g, source, params("volts", volts), 0, "a", "b");
        long s1 = g.add(ElementKind.SPLITTER, params(), new BlockPos(1, 0, 0), cableA(1, 0, 0, Face.EAST, "a"),
                cableB(1, 0, 0, Face.EAST, "b"), wire(1, 0, 0, Face.NORTH, "a"), wire(1, 0, 0, Face.SOUTH, "b"));
        long t = g.add(ElementKind.TRANSFORMER, params(), new BlockPos(2, 0, 0), cableA(2, 0, 0, Face.WEST, "priA"),
                cableB(2, 0, 0, Face.WEST, "priB"), cableA(2, 0, 0, Face.EAST, "secA"), cableB(2, 0, 0, Face.EAST, "secB"));
        long[] l = cableLoad(g, ohms, 3);
        g.link(v, 1, s1, 2);
        g.link(v, 0, s1, 3);
        g.link(s1, 0, t, 0);
        g.link(s1, 1, t, 1);
        g.link(t, 2, l[0], 0);
        g.link(t, 3, l[0], 1);
        return new long[]{v, t, l[1]};
    }

    @Test
    void transformerStepsAcDownAndStopsDc() {
        Rig g = new Rig();
        long[] e = stepped(g, ElementKind.AC_VOLTAGE_SOURCE, 230, 2);
        g.commit(0);
        // seen from the secondary: 23 V behind 0.052 / 100, then r and the load's splitter
        double i = 23 / (0.052 / 100 + 0.05 + 2.002);
        assertEquals(i, g.value(e[2], "current", 0), 1e-4);
        assertEquals(i / 10, g.value(e[0], "current", 0), 1e-4);
        assertEquals(50, g.value(e[2], "frequency", 0), 0, "the same frequency behind it");
        g.set(e[1], "ratio", 5, 1);
        assertEquals(46 / (0.052 / 25 + 0.05 + 2.002), g.value(e[2], "current", 1), 1e-4);
        g.set(e[2], "ohms", 0.5, 2);
        assertTrue(g.read(e[1], 2).burnt(), "46 V on 0.55 Ohm: above 60 A on the secondary");

        Rig d = new Rig();
        long[] k = stepped(d, ElementKind.VOLTAGE_SOURCE, 230, 2);
        d.commit(0);
        assertEquals(0, d.value(k[2], "current", 0), 1e-6);
        assertEquals(0, d.value(k[0], "current", 0), 1e-4, "open for DC");
        assertEquals(0, burnt(d));
    }

    @Test
    void transformerTakesAnyRatio() {
        for (double n : new double[]{0.01, 0.37, 1, 7.25, 1000}) {
            Rig g = new Rig();
            double u = n < 1 ? 1 : 230, ohms = n < 1 ? 1000 : Math.max(2, 23 / n);
            long[] e = stepped(g, ElementKind.AC_VOLTAGE_SOURCE, u, ohms);
            g.commit(0);
            g.set(e[1], "ratio", n, 1);
            double i = u / n / (0.052 / (n * n) + 0.05 + ohms + 0.002);
            assertEquals(i, g.value(e[2], "current", 1), 1e-3 * i + 1e-6, "ratio " + n);
            assertEquals(i / n, g.value(e[0], "current", 1), 2e-3 * i / n + 1e-5, "ratio " + n);
        }
    }

    @Test
    void inverterTurnsBatteryPowerIntoAc() {
        Rig g = new Rig();
        long b = dc(g, ElementKind.BATTERY, params(), 0);
        long s1 = g.add(ElementKind.SPLITTER, params(), new BlockPos(1, 0, 0), cableA(1, 0, 0, Face.EAST, "a"),
                cableB(1, 0, 0, Face.EAST, "b"), wire(1, 0, 0, Face.NORTH, "a"), wire(1, 0, 0, Face.SOUTH, "b"));
        long inv = g.add(ElementKind.INVERTER, params(), new BlockPos(2, 0, 0), cableA(2, 0, 0, Face.WEST, "plus"),
                cableB(2, 0, 0, Face.WEST, "minus"), cableA(2, 0, 0, Face.EAST, "acA"), cableB(2, 0, 0, Face.EAST, "acB"));
        long[] l = cableLoad(g, 100, 3);
        g.link(b, 1, s1, 2);
        g.link(b, 0, s1, 3);
        g.link(s1, 0, inv, 0);
        g.link(s1, 1, inv, 1);
        g.link(inv, 2, l[0], 0);
        g.link(inv, 3, l[0], 1);
        g.commit(0);
        double i = 126 / (100 * 0.052 + 0.1 + 100.002);
        assertEquals(i, g.value(l[1], "current", 0), 1e-4);
        assertEquals(10 * i, g.value(b, "current", 0), 1e-3, "the power comes from the battery");
        assertEquals(50, g.value(l[1], "frequency", 0), 0);
        assertEquals(0, g.value(b, "ac", 0), 0, "the DC side is no AC island");
        g.sim.advance(10);
        assertEquals(0, burnt(g));
        g.set(l[1], "ohms", 0.01, 10);
        assertTrue(burnt(g) > 0);
    }

    // ------------------------------------------------------------------ diode, fuse, capacitor

    @Test
    void diodePassesOneWay() {
        for (boolean forward : new boolean[]{true, false}) {
            Rig g = new Rig();
            long s = dc(g, ElementKind.VOLTAGE_SOURCE, params(), 0);
            long d = dev(g, ElementKind.DIODE, params(), 1, "anode", "cathode");
            long r = load(g, 10, 2);
            if (forward) {
                loop(g, s, d, r);
            } else {
                g.link(s, 1, d, 1);
                g.link(d, 0, r, 0);
                g.link(r, 1, s, 0);
            }
            g.commit(0);
            assertEquals(forward ? 24 / 10.07 : 0, g.value(r, "current", 0), 1e-6);
            assertEquals(forward ? 1 : 0, g.value(d, "on", 0), 0);
            g.set(r, "ohms", 0.5, 1);
            assertEquals(forward, g.read(d, 1).burnt(), "42 A is too much");
        }
        Rig g = new Rig();
        long s = dev(g, ElementKind.AC_VOLTAGE_SOURCE, params(), 0, "a", "b");
        long d = dev(g, ElementKind.DIODE, params(), 1, "anode", "cathode");
        loop(g, s, d, load(g, 10, 2));
        g.commit(0);
        g.sim.advance(5);
        assertEquals(0, g.value(s, "current", 5), 1e-6, "blocks AC");
        assertEquals(0, burnt(g));
    }

    @Test
    void fuseBlowsBeforeTheWireAndStaysOpen() {
        Rig g = new Rig();
        long s = dc(g, ElementKind.VOLTAGE_SOURCE, params(), 0);
        long f = two(g, ElementKind.FUSE, params(), 1);
        long w = two(g, ElementKind.WIRE, params(), 2);
        long r = load(g, 10, 3);
        loop(g, s, f, w, r);
        g.commit(0);
        assertEquals(24 / (10.06 + C), g.value(f, "current", 0), 1e-5);
        g.set(r, "ohms", 0.01, 1);
        assertEquals(0, burnt(g), "343 A would burn wire and source, but the fuse is first");
        assertEquals(List.of("Blown"), g.looks(f));
        assertEquals(0, g.value(f, "closed", 1), 0);
        assertEquals("Fuse blown", g.actions(WorldAction.Notify.class).get(0).text());
        assertEquals(0, reload(g, 2).value(f, "closed", 2), 0);
        g.set(r, "ohms", 10, 2);
        g.set(f, "closed", 1, 3);
        assertEquals(24 / (10.06 + C), g.value(f, "current", 3), 1e-5);
        assertEquals(List.of("Blown", "Closed"), g.looks(f));
        assertFalse(g.read(w, 3).burnt());
    }

    @Test
    void breakerProtectsTheWire() {
        Rig g = new Rig();
        long s = dc(g, ElementKind.VOLTAGE_SOURCE, params(), 0), b = two(g, ElementKind.BREAKER, params(), 1);
        loop(g, s, b, two(g, ElementKind.WIRE, params(), 2), load(g, 0.01, 3));
        g.commit(0);
        assertEquals(List.of("Tripped"), g.looks(b));
        assertEquals(0, burnt(g), "a breaker trips before anything burns");
    }

    @Test
    void capacitorChargesAndHoldsItsChargeAndBurnsAboveItsVoltage() {
        Rig g = new Rig();
        long s = dc(g, ElementKind.VOLTAGE_SOURCE, params(), 0);
        long c = dc(g, ElementKind.CAPACITOR, params(), 1);
        long r = load(g, 9.45, 2);
        g.link(s, 1, r, 0);
        g.link(r, 1, c, 1);
        g.link(c, 0, s, 0);
        g.commit(0);
        double tau = 10 * 5;
        assertEquals(24 * 5 * (1 - Math.exp(-20 / tau)), g.value(c, "charge", 20), 1e-4);
        assertEquals(-2.4 * Math.exp(-20 / tau), g.value(c, "current", 20), 1e-5);
        double e = g.value(c, "emf", 20);
        Rig h = reload(g, 20);
        assertEquals(e, h.value(c, "emf", 20), 1e-9);
        assertEquals(24 - (24 - e) * Math.exp(-30 / tau), h.value(c, "emf", 50), 1e-5);
        g.set(s, "volts", 400, 60);
        double e0 = g.value(c, "emf", 60), burnsAt = 60 + tau * Math.log((400 - e0) / 100);
        g.sim.advance(burnsAt - 0.1);
        assertEquals(0, burnt(g));
        g.sim.advance(burnsAt + 0.1);
        assertTrue(g.read(c, burnsAt + 0.1).burnt(), "300 V reached");
    }

    // ------------------------------------------------------------------ relay

    private static long relay(Rig g, int x) {
        return g.add(ElementKind.RELAY, params(), new BlockPos(x, 0, 0), wire(x, 0, 0, Face.WEST, "contact"),
                wire(x, 0, 0, Face.EAST, "contact"), wire(x, 0, 0, Face.NORTH, "coil"), wire(x, 0, 0, Face.SOUTH, "coil"));
    }

    @Test
    void relaySwitchesWithHysteresis() {
        Rig g = new Rig();
        long k = relay(g, 0);
        long main = dc(g, ElementKind.VOLTAGE_SOURCE, params(), 1), r = load(g, 10, 2);
        loop(g, main, k, r);
        long pilot = dc(g, ElementKind.VOLTAGE_SOURCE, params("volts", 7), 5);
        g.link(pilot, 1, k, 2);
        g.link(pilot, 0, k, 3);
        g.commit(0);
        assertEquals(0, g.value(r, "current", 0), 1e-6);
        assertEquals(7 / 100.05, g.value(k, "coilCurrent", 0), 1e-6);
        g.set(pilot, "volts", 12, 1);
        assertEquals(24 / (10.05 + C), g.value(r, "current", 1), 1e-5);
        assertEquals(List.of("Closed"), g.looks(k));
        g.set(pilot, "volts", 5, 2);
        assertEquals(1, g.value(k, "closed", 2), 0, "50 mA still holds it");
        assertEquals(1, reload(g, 3).value(k, "closed", 3), 0);
        g.set(pilot, "volts", 3, 4);
        assertEquals(0, g.value(k, "closed", 4), 0);
        assertEquals(List.of("Closed", "Open"), g.looks(k));
    }

    @Test
    void aRelayThatCutsItsOwnCoilBuzzes() {
        // source - 50 Ohm - node; the coil and the contact both from the node back: closing shorts the coil
        Rig g = new Rig();
        long s = dc(g, ElementKind.VOLTAGE_SOURCE, params(), 0), r = load(g, 50, 1), k = relay(g, 2);
        long j1 = g.add(ElementKind.WIRE_JUNCTION, params(), new BlockPos(3, 0, 0), wire(3, 0, 0, Face.WEST, ""),
                wire(3, 0, 0, Face.EAST, ""), wire(3, 0, 0, Face.UP, ""));
        long j2 = g.add(ElementKind.WIRE_JUNCTION, params(), new BlockPos(4, 0, 0), wire(4, 0, 0, Face.WEST, ""),
                wire(4, 0, 0, Face.EAST, ""), wire(4, 0, 0, Face.UP, ""));
        g.link(s, 1, r, 0);
        g.link(r, 1, j1, 0);
        g.link(j1, 1, k, 0);
        g.link(j1, 2, k, 2);
        g.link(k, 1, j2, 0);
        g.link(k, 3, j2, 1);
        g.link(j2, 2, s, 0);
        g.commit(0);
        long e0 = g.sim.events;
        g.sim.advance(10);
        long n = g.sim.events - e0;
        assertTrue(n > 50 && n < 200, "it buzzes, at a bounded rate: " + n + " events in 10 s");
        assertTrue(g.looks(k).size() <= 42, "at most four looks a second");
    }

    // ------------------------------------------------------------------ siren, coil

    @Test
    void sirenAndTeslaCoilWorkFromHalfTheirPower() {
        Rig g = new Rig();
        long s = dc(g, ElementKind.VOLTAGE_SOURCE, params("volts", 8), 0), siren = two(g, ElementKind.SIREN, params(), 1);
        loop(g, s, siren);
        long s2 = dc(g, ElementKind.VOLTAGE_SOURCE, params("volts", 230), 5), coil = two(g, ElementKind.TESLA_COIL, params(), 6);
        loop(g, s2, coil);
        g.commit(0);
        assertTrue(g.looks(siren).isEmpty(), "3.2 W of 7");
        assertEquals(List.of("On"), g.looks(coil), "529 W");
        g.set(s, "volts", 12, 1);
        assertEquals(List.of("On"), g.looks(siren));
        g.set(s, "volts", 50, 2);
        assertTrue(g.read(siren, 2).burnt());
        g.set(s2, "volts", 600, 2);
        assertTrue(g.read(coil, 2).burnt());
        assertEquals(2, g.actions(WorldAction.BurnOut.class).size());
    }

    // ------------------------------------------------------------------ many pieces

    @Test
    void randomNetsOfDiodesAndPanelsSettle() {
        Random rnd = new Random(7);
        for (int net = 0; net < 60; net++) {
            Rig g = new Rig();
            int nodes = 6;
            // junctions with many legs as nodes, random two-port devices between them
            int m = 30;
            List<List<PortSpec>> legs = new ArrayList<>();
            for (int i = 0; i < nodes; i++) legs.add(new ArrayList<>());
            long[] dev = new long[m];
            int[][] at = new int[m][];
            for (int k = 0; k < m; k++) {
                int a = rnd.nextInt(nodes), b = (a + 1 + rnd.nextInt(nodes - 1)) % nodes;
                dev[k] = switch (rnd.nextInt(4)) {
                    case 0 -> dev(g, ElementKind.DIODE, params("maxCurrent", 1e9), k, "anode", "cathode");
                    case 1 -> dc(g, ElementKind.SOLAR_PANEL, params("volts", 24, "drive", rnd.nextDouble()), k);
                    case 2 -> dc(g, ElementKind.CURRENT_SOURCE, params("maxVolts", 30), k);
                    default -> load(g, 1 + rnd.nextInt(20), k);
                };
                at[k] = new int[]{a, legs.get(a).size(), b, legs.get(b).size()};
                legs.get(a).add(wire(0, a, 9, Face.UP, ""));
                legs.get(b).add(wire(0, b, 9, Face.UP, ""));
            }
            long[] node = new long[nodes];
            for (int i = 0; i < nodes; i++)
                node[i] = g.add(ElementKind.WIRE_JUNCTION, params("maxCurrent", 1e9), new BlockPos(0, i, 9), legs.get(i).toArray(new PortSpec[0]));
            for (int k = 0; k < m; k++) {
                g.link(node[at[k][0]], at[k][1], dev[k], 0);
                g.link(node[at[k][2]], at[k][3], dev[k], 1);
            }
            g.commit(0);
            for (Island i : g.sim.islands)
                assertTrue(i.margin(Island.view(i.lastZ, new double[0])) >= 0, "net " + net + ": every piece agrees with the solution");
        }
    }
}
