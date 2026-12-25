package com.karolex.hytech.grid.sim;

import static com.karolex.hytech.grid.sim.Rig.params;
import static com.karolex.hytech.grid.sim.Rig.water;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.Face;
import com.karolex.hytech.grid.api.WorldAction;

/** The boiler against hand calculations: 200 kW, 40 W/K, 800 L. */
class BoilerTest {
    private static final double C = 4186, P = 200e3, LOSS = 40;
    private final Rig g = new Rig();

    private long boiler(Object... p) {
        return g.add(ElementKind.BOILER, params(p), new BlockPos(5, 0, 0), water(5, 0, 0, Face.WEST), water(5, 0, 0, Face.EAST));
    }

    private double temperature(long b, double t) {
        return g.value(b, "temperature", t);
    }

    @Test
    void aClosedVesselHeatsAndCools() {
        long b = boiler();
        g.commit(0);
        g.state(b, 0, 400, 0);
        assertEquals(23, temperature(b, 50), 1e-12);
        g.fuel(b, 5000, 100);
        assertEquals(1200, g.value(b, "fuel", 100), 1e-9, "no more than maxFuel");
        assertEquals(P, g.value(b, "power", 100), 0);
        double rc = C * 400 / LOSS;
        assertEquals(23 + P / LOSS * -Math.expm1(-200 / rc), temperature(b, 300), 1e-5);
        // the thermostat: off at 100, on at 95; the fuel waits
        double off = 100 - rc * Math.log1p(-77 * LOSS / P), on = off + rc * Math.log(77.0 / 72);
        assertEquals(1, g.value(b, "burning", off - 0.01), 0);
        assertEquals(0, g.value(b, "burning", off + 0.01), 0);
        assertEquals(100, temperature(b, off + 0.01), 2e-3);
        double fuel = 1200 - (off - 100);
        assertEquals(fuel, g.value(b, "fuel", on - 1), 2e-3);
        assertEquals(95, temperature(b, on - 0.01), 2e-3);
        assertEquals(1, g.value(b, "burning", on + 0.01), 0);
        assertEquals(List.of("On", "Off", "On"), g.looks(b));
        assertTrue(g.sim.events < 10, g.sim.events + " events");
        // switched off by hand: no fuel, only cooling
        double T = temperature(b, on + 10), f = g.value(b, "fuel", on + 10);
        g.set(b, "on", 0, on + 10);
        assertEquals(23 + (T - 23) * Math.exp(-1000 / rc), temperature(b, on + 1010), 1e-4);
        assertEquals(f, g.value(b, "fuel", on + 1010), 1e-9);
        assertEquals(0, g.value(b, "power", on + 1010), 0);
    }

    @Test
    void theFuelEnds() {
        long b = boiler();
        g.commit(0);
        g.state(b, 0, 800, 0);
        g.fuel(b, 60, 0);
        double rc = C * 800 / LOSS, T = 23 + P / LOSS * -Math.expm1(-60 / rc);
        assertEquals(T, temperature(b, 60), 1e-6);
        assertEquals(0, g.value(b, "fuel", 61), 0);
        assertEquals(23 + (T - 23) * Math.exp(-600 / rc), temperature(b, 660), 1e-6);
        assertEquals(List.of("On", "Off"), g.looks(b));
    }

    @Test
    void filledWhileHeating() {
        // 5 L/s into the empty vessel without losses: all heat since the vessel was a tenth full is in the water
        long s = g.add(ElementKind.FLOW_SOURCE, params("flow", 5), new BlockPos(4, 0, 0), water(4, 0, 0, Face.EAST)), b = boiler("loss", 0);
        g.link(s, 0, b, 0);
        g.commit(0);
        g.fuel(b, 1200, 0);
        assertEquals(15, temperature(b, 10), 1e-6);
        assertEquals(0, g.value(b, "burning", 15.9), 0, "protected from running dry");
        assertEquals(1, g.value(b, "burning", 16.1), 0);
        for (double t : new double[]{20, 50, 100, 150}) {
            double V = g.value(b, "volume", t);
            assertEquals(5 * t, V, 1e-3);
            assertEquals(P * (t - 16), C * V * (temperature(b, t) - 15), 1e-4 * P * t, "heat in = heat stored at " + t);
        }
    }

    @Test
    void theFlowCarriesTheHeatAway() {
        long s = g.add(ElementKind.FLOW_SOURCE, params("flow", 2), new BlockPos(4, 0, 0), water(4, 0, 0, Face.EAST)), b = boiler();
        long d = g.add(ElementKind.DRAIN, params(), new BlockPos(6, 0, 0), water(6, 0, 0, Face.WEST));
        g.link(s, 0, b, 0);
        g.link(b, 1, d, 0);
        g.commit(0);
        g.sim.advance(20000);
        double V = g.value(b, "volume", 20000), k = 2 + LOSS / C;
        double cold = (2 * 15 + LOSS / C * 23) / k, warm = cold + P / C / k;
        assertTrue(V > 80 && V < 800, V + " L");
        assertEquals(cold, temperature(b, 20000), 1e-6);
        g.fuel(b, 1200, 20000);
        for (double dt : new double[]{1, 30, 100, 400}) assertEquals(cold + (warm - cold) * -Math.expm1(-k / V * dt), temperature(b, 20000 + dt), 1e-3);
        assertEquals(2 * C * (warm - 15) + LOSS * (warm - 23), P, 1e-6 * P);
        assertEquals(warm, temperature(b, 21199), 5e-3);
        long before = g.sim.events;
        g.sim.advance(1e6);
        assertTrue(g.sim.events - before < 300, "at rest at most one event per hour");
        assertEquals(cold, temperature(b, 1e6), 1e-6);
    }

    /** Heat in = heat stored + loss + carried away, summed over a filling, a drain opened and closed, and the thermostat. */
    @Test
    void theHeatBalanceHoldsWithChangingFlows() {
        long s = g.add(ElementKind.SPRING, params("head", 3), new BlockPos(3, 0, 0), water(3, 0, 0, Face.EAST));
        long p = g.add(ElementKind.PIPE, params("r", 1.5), new BlockPos(4, 0, 0), water(4, 0, 0, Face.WEST), water(4, 0, 0, Face.EAST)), b = boiler("heat", 1e6);
        long v = g.add(ElementKind.VALVE, params("open", 0, "r", 0.3), new BlockPos(6, 0, 0), water(6, 0, 0, Face.WEST), water(6, 0, 0, Face.EAST));
        long d = g.add(ElementKind.DRAIN, params(), new BlockPos(7, 0, 0), water(7, 0, 0, Face.WEST));
        g.link(s, 0, p, 0);
        g.link(p, 1, b, 0);
        g.link(b, 1, v, 0);
        g.link(v, 1, d, 0);
        g.commit(0);
        g.fuel(b, 1200, 0);
        double h = 0.1, stored = 0, in = 0, out = 0;
        double[] old = null;
        boolean hot = false;
        for (int i = 0; i <= 12000; i++) {
            double t = i * h;
            if (i == 5000) g.set(v, "open", 1, t);
            if (i == 6000) g.set(v, "open", 0.1, t);
            if (i == 8000) g.set(v, "open", 0, t);
            var r = g.read(b, t);
            Map<String, Double> m = r.values();
            double T = m.get("temperature"), q = 0;
            for (double f : r.flow()) q += f > 0 ? f * 15 : f * T;
            double[] now = {m.get("power"), LOSS * (T - 23) - C * q, C * m.get("volume") * T};
            hot |= T > 99.9;
            assertTrue(T < 100.001 && T > 14.999, "T = " + T);
            if (i == 10) {
                in = out = 0;
                stored = now[2];
            } else if (old != null) {
                in += h * (old[0] + now[0]) / 2;
                out += h * (old[1] + now[1]) / 2;
            }
            old = now;
        }
        assertTrue(hot && in > 1e8, "it reached the thermostat's limit after " + in + " J");
        assertEquals(in, old[2] - stored + out, 2e-3 * in);
        System.out.printf("boiler: %.1f MJ in, %.1f MJ stored, %.1f MJ carried away and lost; %d events%n", in / 1e6, (old[2] - stored) / 1e6, out / 1e6, g.sim.events);
    }

    @Test
    void savedAndRestored() {
        long s = g.add(ElementKind.FLOW_SOURCE, params("flow", 1), new BlockPos(4, 0, 0), water(4, 0, 0, Face.EAST)), b = boiler();
        g.link(s, 0, b, 0);
        g.commit(0);
        g.fuel(b, 300, 0);
        g.sim.advance(200);
        Snapshot.Saved saved = Snapshot.read(Snapshot.write(g.sim));
        Rig h = new Rig();
        h.sim.now = saved.clock();
        h.sim.restore(saved.parts(), saved.links(), saved.base());
        for (String key : List.of("volume", "temperature", "fuel", "burning")) {
            assertEquals(g.value(b, key, 200), h.value(b, key, 200), 1e-6, key);
            assertEquals(g.value(b, key, 700), h.value(b, key, 700), 1e-4, key);
        }
        // turned round: the same water at the same temperature
        g.set(b, "on", 0, 700);
        double T = g.value(b, "temperature", 700), V = g.value(b, "volume", 700);
        var spec = g.sim.parts.get(b).spec();
        g.sim.apply(List.of(new com.karolex.hytech.grid.api.GridEdit.Change(List.of(b), List.of(new com.karolex.hytech.grid.api.ElementSpec(77, spec.kind(), spec.params(),
                spec.blocks(), spec.ports())), List.of(), List.of())), 700);
        assertEquals(T, g.value(77, "temperature", 700), 1e-9);
        assertEquals(V, g.value(77, "volume", 700), 1e-9);
        assertEquals(0, g.value(77, "on", 700), 0, "switched off stays off");
    }

    @Test
    void burstsAboveItsPressure() {
        long s = g.add(ElementKind.FLOW_SOURCE, params("flow", 5, "maxHead", 60), new BlockPos(4, 0, 0), water(4, 0, 0, Face.EAST)), b = boiler();
        g.link(s, 0, b, 0);
        g.commit(0);
        assertEquals(9.81 * 0.4, g.value(b, "pressure", 80), 1e-2);
        g.sim.advance(300);
        assertEquals(1, g.actions(WorldAction.Burst.class).size());
        assertTrue(g.read(b, 301).burnt());
    }
}
