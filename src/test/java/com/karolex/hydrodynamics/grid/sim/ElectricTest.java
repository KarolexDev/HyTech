package com.karolex.hydrodynamics.grid.sim;

import static com.karolex.hydrodynamics.grid.sim.Rig.cableA;
import static com.karolex.hydrodynamics.grid.sim.Rig.cableB;
import static com.karolex.hydrodynamics.grid.sim.Rig.params;
import static com.karolex.hydrodynamics.grid.sim.Rig.wire;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.karolex.hydrodynamics.grid.api.BlockPos;
import com.karolex.hydrodynamics.grid.api.ElementKind;
import com.karolex.hydrodynamics.grid.api.Face;
import com.karolex.hydrodynamics.grid.api.WorldAction;

/** Electric: battery, breaker, RCD and touches, overloads, sources. */
class ElectricTest {
    /** A two-port device between "minus" (WEST) and "plus" (EAST) at x. */
    private static long source(Rig g, ElementKind kind, Map<String, Double> p, int x) {
        return g.add(kind, p, new BlockPos(x, 0, 0), wire(x, 0, 0, Face.WEST, "minus"), wire(x, 0, 0, Face.EAST, "plus"));
    }

    private static long twoPort(Rig g, ElementKind kind, Map<String, Double> p, int x) {
        return g.add(kind, p, new BlockPos(x, 0, 0), wire(x, 0, 0, Face.WEST, ""), wire(x, 0, 0, Face.EAST, ""));
    }

    @Test
    void batteryDischargesAtTheRightRateAndStopsWhenEmpty() {
        Rig g = new Rig();
        long b = source(g, ElementKind.BATTERY, params(), 0);
        long r = twoPort(g, ElementKind.RESISTOR, params("ohms", 10), 1);
        g.link(b, 1, r, 0);
        g.link(r, 1, b, 0);
        g.commit(0);
        // dq/dt = -(11 + q / 18000) / 10.05: q + 198000 decays with tau = 10.05 * 18000
        double tau = 10.05 * 18000, q0 = 0.8 * 36000;
        assertEquals((q0 + 198000) * Math.exp(-1000 / tau) - 198000, g.value(b, "charge", 1000), 1e-3);
        assertEquals((11 + q0 / 18000) / 10.05, g.value(b, "current", 0.5), 1e-4);

        Rig h = new Rig();
        long b2 = source(h, ElementKind.BATTERY, params("soc", 0.01), 0);
        long r2 = twoPort(h, ElementKind.RESISTOR, params("ohms", 10), 1);
        h.link(b2, 1, r2, 0);
        h.link(r2, 1, b2, 0);
        h.commit(0);
        double te = tau * Math.log((360 + 198000) / 198000.0);
        assertTrue(h.value(b2, "current", te - 0.01) > 1, "still discharging");
        assertEquals(0, h.value(b2, "current", te + 0.01), 1e-5, "empty: no more current");
        assertEquals(0, h.value(b2, "charge", te + 100), 1e-5);
        assertEquals(0, h.value(r2, "power", te + 100), 1e-6);
    }

    @Test
    void currentSourceHoldsItsCompliance() {
        Rig g = new Rig();
        long s = source(g, ElementKind.CURRENT_SOURCE, params("amps", 5, "maxVolts", 250), 0);
        long r = twoPort(g, ElementKind.RESISTOR, params("ohms", 10, "maxPower", 1e5), 1);
        g.link(s, 1, r, 0);
        g.link(r, 1, s, 0);
        g.commit(0);
        assertEquals(5, g.value(s, "current", 0), 1e-6);
        g.set(r, "ohms", 100, 1);
        assertEquals(250 / (100 + 1e-3), g.value(s, "current", 1), 1e-5, "at compliance: 250 V (up to the leakage)");
        g.set(r, "ohms", 20, 2);
        assertEquals(5, g.value(s, "current", 2), 1e-6, "back to the current");
    }

    @Test
    void breakerTripsOnAShort() {
        Rig g = new Rig();
        long s = source(g, ElementKind.VOLTAGE_SOURCE, params(), 0);
        long br = twoPort(g, ElementKind.BREAKER, params(), 1);
        long r = twoPort(g, ElementKind.RESISTOR, params("ohms", 10, "maxPower", 1e5), 2);
        g.link(s, 1, br, 0);
        g.link(br, 1, r, 0);
        g.link(r, 1, s, 0);
        g.commit(0);
        assertEquals(24 / (10 + 0.05 + 1e-4), g.value(s, "current", 0), 1e-6);
        assertTrue(g.looks(br).isEmpty());
        g.set(r, "ohms", 0.5, 1);
        assertEquals(List.of("Tripped"), g.looks(br));
        assertEquals(0, g.value(br, "closed", 1), 0);
        assertEquals(0, g.value(s, "current", 1), 1e-4);
        assertEquals("Breaker tripped", g.actions(WorldAction.Notify.class).get(0).text());
        g.set(r, "ohms", 10, 2);
        g.set(br, "closed", 1, 3);
        assertEquals(1, g.value(br, "closed", 3), 0);
        assertEquals(24 / (10 + 0.05 + 1e-4), g.value(s, "current", 3), 1e-6);
        assertEquals(List.of("Tripped", "Closed"), g.looks(br));
    }

    /**
     * Source 230 V - (wire junction, optionally grounded) - splitter - RCD - splitter - wire -
     * load 100 Ohm. Returns {rcd, wire}.
     */
    private static long[] mains(Rig g, boolean grounded, double trip) {
        long vs = source(g, ElementKind.VOLTAGE_SOURCE, params("volts", 230), 0);
        long wj = g.add(ElementKind.WIRE_JUNCTION, params(), new BlockPos(0, 0, 1), wire(0, 0, 1, Face.NORTH, ""),
                wire(0, 0, 1, Face.EAST, ""), wire(0, 0, 1, Face.DOWN, ""));
        long s1 = g.add(ElementKind.SPLITTER, params(), new BlockPos(1, 0, 0), cableA(1, 0, 0, Face.EAST, "a"),
                cableB(1, 0, 0, Face.EAST, "b"), wire(1, 0, 0, Face.NORTH, "a"), wire(1, 0, 0, Face.SOUTH, "b"));
        long rcd = g.add(ElementKind.RCD, params("tripImbalance", trip), new BlockPos(2, 0, 0),
                cableA(2, 0, 0, Face.WEST, "inA"), cableB(2, 0, 0, Face.WEST, "inB"),
                cableA(2, 0, 0, Face.EAST, "outA"), cableB(2, 0, 0, Face.EAST, "outB"));
        long s2 = g.add(ElementKind.SPLITTER, params(), new BlockPos(3, 0, 0), cableA(3, 0, 0, Face.WEST, "a"),
                cableB(3, 0, 0, Face.WEST, "b"), wire(3, 0, 0, Face.NORTH, "a"), wire(3, 0, 0, Face.SOUTH, "b"));
        long w = g.add(ElementKind.WIRE, params(), List.of(new BlockPos(3, 0, -1), new BlockPos(4, 0, -1)),
                wire(3, 0, -1, Face.SOUTH, ""), wire(4, 0, -1, Face.SOUTH, ""));
        long load = twoPort(g, ElementKind.RESISTOR, params("ohms", 100, "maxPower", 1e5), 4);
        g.link(vs, 1, s1, 2);
        g.link(vs, 0, wj, 0);
        g.link(wj, 1, s1, 3);
        if (grounded) {
            long gr = g.add(ElementKind.GROUND, params(), new BlockPos(0, -1, 1), wire(0, -1, 1, Face.UP, ""));
            g.link(wj, 2, gr, 0);
        }
        g.link(s1, 0, rcd, 0);
        g.link(s1, 1, rcd, 1);
        g.link(rcd, 2, s2, 0);
        g.link(rcd, 3, s2, 1);
        g.link(s2, 2, w, 0);
        g.link(w, 1, load, 0);
        g.link(load, 1, s2, 3);
        g.commit(0);
        return new long[]{rcd, w, load};
    }

    @Test
    void rcdTripsOnABodyTouchOnAGroundedGrid() {
        Rig g = new Rig();
        long[] e = mains(g, true, 0.03);
        assertTrue(g.value(e[2], "power", 0) > 500, "the load runs");
        assertTrue(g.value(e[0], "imbalance", 0) < 1e-3);
        UUID who = UUID.randomUUID();
        g.touch(e[1], 0, 1000, 1, who, 1);
        assertEquals(0, g.value(e[0], "closed", 1), 0, "tripped");
        assertEquals(List.of("Tripped"), g.looks(e[0]));
        assertTrue(g.actions(WorldAction.Shock.class).isEmpty(), "the RCD cut the body current");
        assertEquals("RCD tripped", g.actions(WorldAction.Notify.class).get(0).text());
        assertEquals(0, g.value(e[2], "power", 1), 1e-6);
    }

    @Test
    void bodyTouchOnAGroundedGridWithoutProtectionShocks() {
        Rig g = new Rig();
        long[] e = mains(g, true, 1e9);
        UUID who = UUID.randomUUID();
        g.touch(e[1], 0, 1000, 1, who, 1);
        var shocks = g.actions(WorldAction.Shock.class);
        assertEquals(1, shocks.size());
        WorldAction.Shock s = shocks.get(0);
        assertEquals(who, s.player());
        assertTrue(s.volts() > 225 && s.volts() < 230, "nearly the full 230 V across the body: " + s.volts());
        assertEquals(s.volts() / 1000, s.amps(), 1e-12);
        assertEquals(Math.round(0.2 * s.volts() * 2) / 2.0, s.damage(), 0);
        // the touch ends after its second: the body current stops
        assertTrue(g.value(e[0], "imbalance", 1.5) > 0.2);
        assertTrue(g.value(e[0], "imbalance", 2.5) < 1e-3);
    }

    @Test
    void noShockOnAnUngroundedGrid() {
        Rig g = new Rig();
        long[] e = mains(g, false, 0.03);
        g.touch(e[1], 0, 1000, 1, UUID.randomUUID(), 1);
        assertTrue(g.actions(WorldAction.Shock.class).isEmpty(), "leakage only: a tiny body voltage");
        assertEquals(1, g.value(e[0], "closed", 1), 0, "and no trip");
        assertTrue(g.value(e[2], "power", 1) > 500);
    }

    @Test
    void resistorOverloadExplodes() {
        Rig g = new Rig();
        long s = source(g, ElementKind.VOLTAGE_SOURCE, params(), 0);
        long r = twoPort(g, ElementKind.RESISTOR, params("ohms", 1), 1);
        g.link(s, 1, r, 0);
        g.link(r, 1, s, 0);
        g.commit(0);
        var ex = g.actions(WorldAction.Explode.class);
        assertEquals(1, ex.size());
        assertEquals(r, ex.get(0).element());
        assertEquals(1f, ex.get(0).power());
        assertTrue(g.read(r, 0).burnt());
        assertFalse(g.read(s, 0).burnt());
        assertEquals(0, g.value(s, "current", 0), 1e-4);
    }

    @Test
    void bulbOverloadBurnsOut() {
        Rig g = new Rig();
        long s = source(g, ElementKind.VOLTAGE_SOURCE, params("volts", 230), 0);
        long b = twoPort(g, ElementKind.BULB, params(), 1);
        g.link(s, 1, b, 0);
        g.link(b, 1, s, 0);
        g.commit(0);
        var out = g.actions(WorldAction.BurnOut.class);
        assertEquals(1, out.size());
        assertEquals(b, out.get(0).element());
        assertEquals(List.of("Burnt"), g.looks(b));
        assertTrue(g.read(b, 0).burnt());
        g.sim.resendLooks();
        assertEquals(List.of("Burnt", "Burnt"), g.looks(b));
    }

    @Test
    void bulbLooksFollowItsPower() {
        Rig g = new Rig();
        long s = source(g, ElementKind.VOLTAGE_SOURCE, params("volts", 24), 0);
        long b = twoPort(g, ElementKind.BULB, params("ohms", 10, "ratedPower", 60, "maxPower", 100), 1);
        g.link(s, 1, b, 0);
        g.link(b, 1, s, 0);
        g.commit(0);
        assertEquals(List.of("L14"), g.looks(b), "57 W of 60");
        g.set(s, "volts", 12, 0.1);
        assertEquals(List.of("L14"), g.looks(b), "not again within 0.25 s");
        g.sim.advance(0.3);
        assertEquals(List.of("L14", "L4"), g.looks(b), "14.3 W once the gap is over");
        g.set(s, "volts", 3, 1);
        assertEquals("L1", g.looks(b).get(2), "0.9 W: 1.5 % still glows");
        g.set(s, "volts", 2, 2);
        assertEquals("Off", g.looks(b).get(3), "0.4 W: below 1 %");
        // every level is proportional to the power
        for (int n = 1; n <= 15; n++) {
            g.set(s, "volts", Math.sqrt(n / 15.0 * 60 / 10) * 10.05, 10 + n);
            assertEquals("L" + n, g.looks(b).get(g.looks(b).size() - 1));
        }
        g.set(s, "volts", 30, 30);
        assertEquals("L15", g.looks(b).get(g.looks(b).size() - 1), "above its rating: full light");
    }

    @Test
    void sourceOnAnAcGridBurnsOutAfterTwoSeconds() {
        Rig g = new Rig();
        long gen = g.add(ElementKind.GENERATOR, params(), new BlockPos(0, 0, 0),
                Rig.water(0, 0, 0, Face.WEST, "in"), Rig.water(0, 0, 0, Face.EAST, "out"),
                cableA(0, 0, 0, Face.NORTH, "a"), cableB(0, 0, 0, Face.NORTH, "b"));
        long sp = g.add(ElementKind.SPLITTER, params(), new BlockPos(0, 0, -1), cableA(0, 0, -1, Face.SOUTH, "a"),
                cableB(0, 0, -1, Face.SOUTH, "b"), wire(0, 0, -1, Face.NORTH, "a"), wire(0, 0, -1, Face.WEST, "b"));
        long vs = source(g, ElementKind.VOLTAGE_SOURCE, params("volts", 12), 5);
        g.link(gen, 2, sp, 0);
        g.link(gen, 3, sp, 1);
        g.link(sp, 2, vs, 1);
        g.link(vs, 0, sp, 3);
        g.commit(0);
        assertEquals(1, g.value(vs, "ac", 0), 0);
        g.sim.advance(1.9);
        assertTrue(g.actions(WorldAction.BurnOut.class).isEmpty());
        g.sim.advance(2.1);
        assertEquals(1, g.actions(WorldAction.BurnOut.class).size());
        assertTrue(g.read(vs, 2.1).burnt());
    }

    @Test
    void sealedEndsCarryNoCurrent() {
        Rig g = new Rig();
        // a source into a wire and a cable whose far ends are sealed; the source's minus is sealed too
        long vs = source(g, ElementKind.VOLTAGE_SOURCE, params("volts", 230), 0);
        long w = g.add(ElementKind.WIRE, params(), List.of(new BlockPos(1, 0, 0), new BlockPos(2, 0, 0)), wire(1, 0, 0, Face.WEST, ""),
                wire(2, 0, 0, Face.EAST, ""));
        long sp = g.add(ElementKind.SPLITTER, params(), new BlockPos(0, 0, 1), cableA(0, 0, 1, Face.EAST, "a"),
                cableB(0, 0, 1, Face.EAST, "b"), wire(0, 0, 1, Face.NORTH, "a"), wire(0, 0, 1, Face.SOUTH, "b"));
        long c = g.add(ElementKind.CABLE, params(), List.of(new BlockPos(1, 0, 1), new BlockPos(2, 0, 1)),
                cableA(1, 0, 1, Face.WEST, ""), cableB(1, 0, 1, Face.WEST, ""), cableA(2, 0, 1, Face.EAST, ""),
                cableB(2, 0, 1, Face.EAST, ""));
        g.link(vs, 1, w, 0);
        g.link(w, 0, sp, 2);
        g.link(sp, 0, c, 0);
        g.link(sp, 1, c, 1);
        g.commit(0);
        assertEquals(0, g.value(vs, "current", 1), 1e-5, "only leakage");
        assertEquals(0, g.value(w, "current", 1), 1e-5);
        assertEquals(0, g.value(c, "current", 1), 1e-5);
        assertTrue(g.actions(WorldAction.BurnOut.class).isEmpty());
        // touching the sealed end of the wire on an ungrounded grid: no shock either
        g.touch(w, 1, 1000, 1, UUID.randomUUID(), 2);
        assertTrue(g.actions(WorldAction.Shock.class).isEmpty());
    }

    @Test
    void aLookSetParamAfterTheChangeApplies() {
        Rig g = new Rig();
        long s = source(g, ElementKind.VOLTAGE_SOURCE, params(), 0);
        long sw = twoPort(g, ElementKind.SWITCH, params(), 1);
        long r = twoPort(g, ElementKind.RESISTOR, params("ohms", 10, "maxPower", 1e5), 2);
        g.link(s, 1, sw, 0);
        g.link(sw, 1, r, 0);
        g.link(r, 1, s, 0);
        // the world sends the Change and then the player's look as SetParam: both in one batch
        g.sim.apply(List.of(g.take(), new com.karolex.hydrodynamics.grid.api.GridEdit.SetParam(sw, "on", 1)), 0);
        assertEquals(24 / (10 + 0.05 + 1e-4), g.value(s, "current", 0), 1e-5);
        // an element whose Change already carries the look's parameter
        long s2 = source(g, ElementKind.VOLTAGE_SOURCE, params(), 10);
        long sw2 = twoPort(g, ElementKind.SWITCH, params("on", 1), 11);
        long r2 = twoPort(g, ElementKind.RESISTOR, params("ohms", 10, "maxPower", 1e5), 12);
        g.link(s2, 1, sw2, 0);
        g.link(sw2, 1, r2, 0);
        g.link(r2, 1, s2, 0);
        g.commit(1);
        assertEquals(24 / (10 + 0.05 + 1e-4), g.value(s2, "current", 1), 1e-5);
        g.set(sw2, "on", 0, 2);
        assertEquals(0, g.value(s2, "current", 2), 1e-5);
    }
}
