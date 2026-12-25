package com.karolex.hytech.grid.sim;

import static com.karolex.hytech.grid.sim.Rig.params;
import static com.karolex.hytech.grid.sim.Rig.port;
import static com.karolex.hytech.grid.sim.Rig.water;
import static com.karolex.hytech.grid.sim.Rig.wire;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.Conductor;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.Face;
import com.karolex.hytech.grid.api.GridEdit;
import com.karolex.hytech.grid.api.GridEdit.MeterMode;
import com.karolex.hytech.grid.api.GridQuery;
import com.karolex.hytech.grid.api.Reading;
import com.karolex.hytech.grid.api.WorldAction;

/** The handheld multimeter against hand calculations. */
class MeterTest {
    private static final UUID ANN = new UUID(1, 1), BOB = new UUID(2, 2);
    private final Rig g = new Rig();
    private int x;

    /** A two-pole on wires: port 0 = WEST (minus, a), port 1 = EAST (plus, b). */
    private long two(ElementKind k, Map<String, Double> p) {
        String[] role = switch (k) {
            case VOLTAGE_SOURCE -> new String[]{"minus", "plus"};
            case DIODE -> new String[]{"anode", "cathode"};
            case SWITCH, FUSE -> new String[]{"1", "2"};
            default -> new String[]{"a", "b"};
        };
        x += 2;
        return g.add(k, p, new BlockPos(x, 0, 0), wire(x, 0, 0, Face.WEST, role[0]), wire(x, 0, 0, Face.EAST, role[1]));
    }

    private long source(double volts, double r) {
        return two(ElementKind.VOLTAGE_SOURCE, params("volts", volts, "rInternal", r, "maxCurrent", 1e9));
    }

    private long ohms(double r) {
        return two(ElementKind.RESISTOR, params("ohms", r, "maxPower", 1e9));
    }

    private long ground() {
        x += 2;
        return g.add(ElementKind.GROUND, params("r", 5), new BlockPos(x, 0, 0), wire(x, 0, 0, Face.UP, ""));
    }

    /** A machine with n phases; ports 0 to 3: L1, L2, L3, N. */
    private long machine(double volts, double r, double freq, int n) {
        x += 2;
        return g.add(ElementKind.WIND_TURBINE, params("volts", volts, "rInternal", r, "freq", freq, "drive", 1, "phases", n), new BlockPos(x, 0, 0), PhaseTest.cable(x, Face.EAST, ""));
    }

    private void measure(UUID who, MeterMode mode, long a, int pa, long b, int pb, boolean fuse, double t) {
        g.sim.apply(List.of(new GridEdit.Measure(who, mode, a, pa, b, pb, fuse)), t);
    }

    private void is(double value, double tol, UUID who, double t) {
        Map<String, Double> m = g.sim.meters.read(who, t).values();
        assertEquals(1, m.get("connected"), 0);
        assertEquals(0, m.get("over"), 0, "over");
        assertEquals(value, m.get("value"), tol);
    }

    /** One reading with a fresh meter. */
    private void shows(double value, double tol, MeterMode mode, long a, int pa, long b, int pb) {
        measure(ANN, mode, a, pa, b, pb, true, g.sim.now);
        is(value, tol, ANN, g.sim.now);
    }

    private void over(MeterMode mode, long a, int pa, long b, int pb) {
        measure(ANN, mode, a, pa, b, pb, true, g.sim.now);
        assertEquals(1, g.sim.meters.read(ANN, g.sim.now).values().get("over"), 0);
    }

    private void series(long... loop) {
        for (int k = 0; k + 1 < loop.length; k++) g.link(loop[k], 1, loop[k + 1], 0);
    }

    @Test
    void voltsAcrossADivider() {
        long s = source(24, 1), a = ohms(3), b = ohms(8);
        series(s, a, b, s);
        g.commit(0);
        byte[] before = Snapshot.write(g.sim);
        shows(24.0 * 3 / 12, 1e-5, MeterMode.DC_VOLTS, a, 0, a, 1);
        shows(-24.0 * 8 / 12, 1e-5, MeterMode.DC_VOLTS, b, 1, b, 0);
        shows(24.0 * 11 / 12, 1e-5, MeterMode.DC_VOLTS, a, 0, s, 0);
        shows(0, 0, MeterMode.DC_VOLTS, a, 0, a, 0);
        shows(0, 0, MeterMode.AC_VOLTS, a, 0, a, 1);
        over(MeterMode.HERTZ, a, 0, a, 1);
        assertArrayEquals(before, Snapshot.write(g.sim), "a voltmeter leaves the network alone");
    }

    @Test
    void theInputResistanceLoadsWeakSources() {
        // 100 V behind 10 MOhm: half of it is left (the nodes' leakage takes 1 V more)
        long s = source(100, 0.1), r = ohms(1e7);
        series(s, r);
        g.commit(0);
        shows(50, 1.5, MeterMode.DC_VOLTS, r, 1, s, 0);
    }

    @Test
    void betweenNetworks() {
        long a = source(24, 1), b = source(10, 1), c = source(50, 1), ga = ground(), gb = ground();
        g.link(a, 0, ga, 0);
        g.link(b, 0, gb, 0);
        g.commit(0);
        assertEquals(3, g.sim.islands.size());
        shows(14, 1e-4, MeterMode.DC_VOLTS, a, 1, b, 1);
        shows(24, 1e-4, MeterMode.DC_VOLTS, a, 1, gb, 0);
        shows(0, 1e-6, MeterMode.DC_VOLTS, c, 1, a, 0);
        shows(50, 1e-4, MeterMode.DC_VOLTS, c, 1, c, 0);
        assertEquals(3, g.sim.islands.size());
    }

    @Test
    void alternatingVoltageHasPhases() {
        long m = machine(230, 0.1, 50, 3), one = machine(100, 0.1, 50, 3), other = machine(230, 0.1, 40, 3), dc = source(12, 1);
        BlockPos p = new BlockPos(99, 0, 0);
        long y = g.add(ElementKind.RESISTOR, params("ohms", 22.9, "maxPower", 1e9), p, port(Conductor.CABLE_L2, p, Face.WEST, "a"), port(Conductor.CABLE_B, p, Face.WEST, "b"));
        g.link(m, 1, y, 0);
        g.link(m, 3, y, 1);
        g.commit(0);
        double l2 = 230 * 22.9 / 23;
        shows(l2, 1e-3, MeterMode.AC_VOLTS, m, 1, m, 3);
        shows(230, 1e-3, MeterMode.AC_VOLTS, m, 0, m, 3);
        shows(Math.sqrt(230 * 230 + l2 * l2 + 230 * l2), 1e-3, MeterMode.AC_VOLTS, m, 0, m, 1);
        shows(50, 1e-9, MeterMode.HERTZ, m, 0, m, 3);
        shows(0, 0, MeterMode.DC_VOLTS, m, 0, m, 3);
        // a machine with nothing on it is solved with one phase, but has three
        shows(100, 1e-3, MeterMode.AC_VOLTS, one, 2, one, 3);
        shows(100 * Math.sqrt(3), 1e-3, MeterMode.AC_VOLTS, one, 1, one, 2);
        over(MeterMode.AC_VOLTS, m, 0, other, 0);
        shows(0, 1e-3, MeterMode.AC_VOLTS, m, 0, one, 0);
        over(MeterMode.HERTZ, dc, 1, dc, 0);
        over(MeterMode.OHMS, m, 0, m, 3);
    }

    @Test
    void twoGroundedMachinesOfOneFrequency() {
        long m = machine(230, 0.1, 50, 1), n = machine(100, 0.1, 50, 1);
        for (long k : new long[]{m, n}) {
            BlockPos p = new BlockPos(++x, 0, 0);
            long e = g.add(ElementKind.GROUND, params("r", 5), p, port(Conductor.CABLE_B, p, Face.UP, ""));
            g.link(k, 3, e, 0);
        }
        g.commit(0);
        shows(130, 1e-3, MeterMode.AC_VOLTS, m, 0, n, 0);
    }

    @Test
    void ampsCloseAGap() {
        long s = source(24, 1), r = ohms(11);
        series(s, r);
        g.commit(0);
        // the gap from r back to the source's minus: the meter's 0.01 Ohm close it
        measure(ANN, MeterMode.DC_AMPS, r, 1, s, 0, true, 0);
        is(24 / 12.01, 1e-6, ANN, 0);
        assertEquals(24 / 12.01, g.value(r, "current", 1), 1e-6, "it really flows");
        measure(ANN, MeterMode.DC_AMPS, s, 0, r, 1, true, 1);
        is(-24 / 12.01, 1e-6, ANN, 1);
        measure(ANN, MeterMode.AC_AMPS, r, 1, s, 0, true, 1);
        is(0, 0, ANN, 1);
        g.sim.apply(List.of(new GridEdit.StopMeasure(ANN)), 2);
        assertEquals(0, g.value(r, "current", 2), 1e-6);
        assertEquals(0, g.sim.meters.read(ANN, 2).values().get("connected"), 0);
        assertEquals(2, g.sim.parts.size());
    }

    @Test
    void ampsJoinIslandsAndEarth() {
        long s = source(24, 1), r = ohms(8), ga = ground(), gb = ground();
        g.link(s, 0, ga, 0);
        g.link(r, 1, gb, 0);
        g.commit(0);
        assertEquals(2, g.sim.islands.size());
        measure(ANN, MeterMode.DC_AMPS, s, 1, r, 0, true, 0);
        is(24 / (1 + 5 + 5 + 8 + 0.01), 1e-6, ANN, 0);
        assertEquals(1, g.sim.islands.size());
        g.sim.advance(5.1);
        assertEquals(2, g.sim.islands.size(), "5 s without a query");
    }

    @Test
    void alternatingAmps() {
        long m = machine(230, 0.1, 50, 3);
        BlockPos p = new BlockPos(99, 0, 0);
        long y = g.add(ElementKind.RESISTOR, params("ohms", 45.9, "maxPower", 1e9), p, port(Conductor.CABLE_L2, p, Face.WEST, "a"), port(Conductor.CABLE_B, p, Face.WEST, "b"));
        g.link(m, 3, y, 1);
        g.commit(0);
        measure(ANN, MeterMode.AC_AMPS, m, 1, y, 0, true, 0);
        is(230 / 46.01, 1e-5, ANN, 0);
        measure(ANN, MeterMode.DC_AMPS, m, 1, y, 0, true, 0);
        is(0, 0, ANN, 0);
    }

    @Test
    void theFuseBlowsBeforeAnythingElse() {
        long s = two(ElementKind.VOLTAGE_SOURCE, params("volts", 24, "rInternal", 0.1, "maxCurrent", 50));
        long f = two(ElementKind.FUSE, params("tripCurrent", 16)), r = ohms(100);
        series(s, f, r, s);
        g.commit(0);
        measure(ANN, MeterMode.DC_AMPS, f, 1, s, 0, true, 0);
        Map<String, Double> m = g.sim.meters.read(ANN, 0).values();
        assertEquals(1, m.get("blown"), 0);
        assertEquals(0, m.get("value"), 0);
        assertEquals(1, g.value(f, "closed", 1), 0, "the fuse of the circuit holds");
        assertTrue(g.actions(WorldAction.Notify.class).isEmpty() && g.actions(WorldAction.BurnOut.class).isEmpty());
        assertEquals(24 / 100.1, g.value(r, "current", 1), 1e-4);
        // it stays blown in every mode, and volts still work
        measure(ANN, MeterMode.DC_VOLTS, r, 0, r, 1, false, 2);
        is(24 * 100 / 100.1, 1e-3, ANN, 2);
        assertEquals(1, g.sim.meters.read(ANN, 2).values().get("blown"), 0);
        measure(ANN, MeterMode.DC_AMPS, f, 1, s, 0, false, 2);
        is(0, 0, ANN, 2);
        measure(ANN, MeterMode.DC_VOLTS, r, 0, r, 1, true, 3);
        assertEquals(0, g.sim.meters.read(ANN, 3).values().get("blown"), 0);
    }

    @Test
    void ohms() {
        long a = ohms(30), b = ohms(60), c = ohms(20), d = ohms(5e6), big = ohms(4e8);
        // a parallel to b, c in series; d and big alone
        g.link(a, 0, b, 0);
        g.link(a, 1, b, 1);
        g.link(b, 1, c, 0);
        g.commit(0);
        shows(20, 1e-3, MeterMode.OHMS, a, 0, b, 1);
        shows(40, 1e-3, MeterMode.OHMS, a, 0, c, 1);
        shows(0, 1e-3, MeterMode.OHMS, a, 0, a, 0);
        shows(0, 1e-3, MeterMode.OHMS, a, 0, b, 0);
        shows(5e6, 5e3, MeterMode.OHMS, d, 0, d, 1);
        over(MeterMode.OHMS, big, 0, big, 1);
        over(MeterMode.OHMS, a, 0, d, 0);
        assertEquals(6, g.sim.parts.size(), "one probe at a time");
        long s = source(12, 1);
        g.link(s, 0, d, 0);
        g.commit(1);
        over(MeterMode.OHMS, s, 1, s, 0);
        assertEquals(6, g.sim.parts.size(), "no test source on a live port");
    }

    @Test
    void ohmsThroughEarthDiodesAndWindings() {
        long a = ohms(30), b = ohms(60), ga = ground(), gb = ground(), d = two(ElementKind.DIODE, params("r", 0.05));
        g.link(a, 1, ga, 0);
        g.link(b, 1, gb, 0);
        long p = g.add(ElementKind.ELECTRIC_PUMP, params(), new BlockPos(50, 0, 0), water(50, 0, 0, Face.WEST, "in"), water(50, 0, 0, Face.EAST, "out"),
                Rig.cableA(50, 0, 0, Face.UP, "a"), Rig.cableB(50, 0, 0, Face.UP, "b"));
        g.commit(0);
        shows(100, 1e-3, MeterMode.OHMS, a, 0, b, 0);
        shows(0.05, 1e-3, MeterMode.OHMS, d, 0, d, 1);
        over(MeterMode.OHMS, d, 1, d, 0);
        shows(8, 1e-3, MeterMode.OHMS, p, 2, p, 3);
    }

    @Test
    void ohmsWatchTheCircuitComeAlive() {
        long s = source(12, 1), w = two(ElementKind.SWITCH, params("on", 0)), r = ohms(5);
        series(s, w, r, s);
        g.commit(0);
        measure(ANN, MeterMode.OHMS, r, 0, r, 1, true, 0);
        is(5, 1e-3, ANN, 0);
        g.set(w, "on", 1, 1);
        assertEquals(1, g.sim.meters.read(ANN, 1).values().get("over"), 0);
        assertEquals(3, g.sim.parts.size());
        assertEquals(2, g.value(r, "current", 1), 1e-4);
        g.set(w, "on", 0, 2);
        is(5, 1e-3, ANN, 2);
    }

    @Test
    void connectionsEndByThemselvesAndAreNeverSaved() {
        long s = source(24, 1), r = ohms(11), q = ohms(7);
        series(s, r);
        g.commit(0);
        measure(ANN, MeterMode.DC_AMPS, r, 1, s, 0, true, 0);
        measure(BOB, MeterMode.OHMS, q, 0, q, 1, true, 0);
        is(7, 1e-3, BOB, 0);
        assertEquals(5, g.sim.parts.size());
        Snapshot.Saved saved = Snapshot.read(Snapshot.write(g.sim));
        assertEquals(3, saved.parts().size());
        assertEquals(1, saved.links().size());
        for (double t = 4; t < 20; t += 4) is(24 / 12.01, 1e-6, ANN, t);
        assertEquals(4, g.sim.parts.size(), "Bob went away");
        assertEquals(0, g.sim.meters.read(BOB, 16).values().get("connected"), 0);
        // the element goes, and the meter with it
        g.sim.apply(List.of(new GridEdit.Change(List.of(r), List.of(), List.of(), List.of())), 17);
        assertEquals(0, g.sim.meters.read(ANN, 17).values().get("connected"), 0);
        assertEquals(2, g.sim.parts.size());
        assertEquals(Double.POSITIVE_INFINITY, g.sim.meters.next(), 0);
        // nonsense connects nothing
        measure(ANN, MeterMode.DC_AMPS, s, 0, s, 7, true, 18);
        measure(BOB, MeterMode.DC_AMPS, s, 0, 12345, 0, true, 18);
        assertEquals(0, g.sim.meters.read(ANN, 18).values().get("connected"), 0);
        assertEquals(2, g.sim.parts.size());
    }

    @Test
    void theEngineThreadAnswers() throws Exception {
        long s = source(24, 1), r = ohms(11);
        series(s, r);
        EngineTest.Manual clock = new EngineTest.Manual();
        SimEngine e = new SimEngine("meter", null, a -> { }, clock);
        try {
            e.submit(g.take());
            e.submit(new GridEdit.Measure(ANN, MeterMode.DC_AMPS, r, 1, s, 0, true));
            Reading m = e.query(new GridQuery.Meter(ANN)).get(10, TimeUnit.SECONDS);
            assertEquals(ElementKind.METER, m.kind());
            assertEquals(24 / 12.01, m.values().get("value"), 1e-6);
            Snapshot.Saved saved = Snapshot.read(e.snapshot());
            assertTrue(saved.parts().size() <= 2 && saved.pending().stream().allMatch(p -> p instanceof GridEdit.Change), "the meter is in neither");
            e.submit(new GridEdit.StopMeasure(ANN));
            assertEquals(0, e.query(new GridQuery.Meter(ANN)).get(10, TimeUnit.SECONDS).values().get("connected"), 0);
            assertNull(e.query(new GridQuery.Element(Long.MIN_VALUE)).get(10, TimeUnit.SECONDS));
        } finally {
            e.close();
        }
    }
}
