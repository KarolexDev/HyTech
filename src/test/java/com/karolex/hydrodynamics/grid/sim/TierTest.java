package com.karolex.hydrodynamics.grid.sim;

import static com.karolex.hydrodynamics.grid.sim.Rig.params;
import static com.karolex.hydrodynamics.grid.sim.Rig.port;
import static com.karolex.hydrodynamics.grid.sim.Rig.water;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.karolex.hydrodynamics.grid.api.BlockPos;
import com.karolex.hydrodynamics.grid.api.ElementKind;
import com.karolex.hydrodynamics.grid.api.Face;
import com.karolex.hydrodynamics.grid.api.PortSpec;
import com.karolex.hydrodynamics.grid.api.Reading;
import com.karolex.hydrodynamics.grid.api.WorldAction;

/**
 * The parameter sets of the turbine tiers and of the pumps, pipes and cables that go with them: a rated
 * point near 230 V and 50 Hz at 80 % of the power limit, and no steady load that destroys a turbine at that head.
 */
class TierTest {
    static final Map<String, Double> MEDIUM = params("phases", 3, "inertia", 10, "r", 0.2, "friction", 0.05, "emfPerFlow", 2.95,
            "freqPerFlow", 0.625, "rInternal", 0.08, "maxPower", 50e3, "burstHead", 120);
    static final Map<String, Double> LARGE = params("phases", 3, "inertia", 15, "r", 0.22, "friction", 0.065, "emfPerFlow", 0.97,
            "freqPerFlow", 0.2, "rInternal", 0.006, "maxPower", 500e3, "burstHead", 400);
    static final Map<String, Double> PUMP_120 = params("head", 72, "r", 0.01, "on", 1), PUMP_400 = params("head", 238, "r", 0.005, "on", 1);
    static final Map<String, Double> PIPE_120 = params("r", 0.002, "burstHead", 120), PIPE_400 = params("r", 0.0005, "burstHead", 400);
    static final Map<String, Double> CABLE_125 = params("r", 0.001, "maxCurrent", 125, "phases", 3);
    static final Map<String, Double> CABLE_800 = params("r", 0.0001, "maxCurrent", 800, "phases", 3);

    private static Map<String, Double> with(Map<String, Double> m, Object... kv) {
        Map<String, Double> o = new HashMap<>(m);
        o.putAll(params(kv));
        return o;
    }

    private static List<BlockPos> row(int x, int n) {
        List<BlockPos> b = new ArrayList<>();
        for (int k = 0; k < n; k++) b.add(new BlockPos(x + k, 0, 0));
        return b;
    }

    /** Reservoir 8 m deep (a pump cannot suck: its intake needs the head of the flow through it), pump, 20 pipes, turbine, 10 pipes, drain; 30 cables, a load per phase. */
    private static long[] plant(Rig g, Map<String, Double> pump, Map<String, Double> pipe, Map<String, Double> turbine, Map<String, Double> cable, double ohms) {
        long r = g.add(ElementKind.RESERVOIR, params(), Rig.column(0, 0, 7, 0), water(0, 0, 0, Face.EAST));
        long p = g.add(ElementKind.PUMP, pump, new BlockPos(1, 0, 0), water(1, 0, 0, Face.WEST, "in"), water(1, 0, 0, Face.EAST, "out"));
        long a = g.add(ElementKind.PIPE, pipe, row(2, 20), water(2, 0, 0, Face.WEST), water(21, 0, 0, Face.EAST));
        long t = g.add(ElementKind.GENERATOR, turbine, row(22, 4), PhaseTest.join(new PortSpec[]{water(22, 0, 0, Face.WEST, "in"),
                water(25, 0, 0, Face.EAST, "out")}, PhaseTest.cable(25, Face.NORTH, "")));
        long b = g.add(ElementKind.PIPE, pipe, row(26, 10), water(26, 0, 0, Face.WEST), water(35, 0, 0, Face.EAST));
        long d = g.add(ElementKind.DRAIN, params("r", 0.005), new BlockPos(36, 0, 0), water(36, 0, 0, Face.WEST));
        g.link(r, 0, p, 0);
        g.link(p, 1, a, 0);
        g.link(a, 1, t, 0);
        g.link(t, 1, b, 0);
        g.link(b, 1, d, 0);
        long c = g.add(ElementKind.CABLE, cable, row(0, 30), PhaseTest.join(PhaseTest.cable(0, Face.WEST, ""), PhaseTest.cable(29, Face.EAST, "")));
        for (int k = 0; k < 4; k++) g.link(t, 2 + k, c, k);
        long[] out = {t, a, c, 0, 0, 0};
        for (int k = 0; k < 3; k++) {
            BlockPos q = new BlockPos(30 + k, 0, 0);
            out[3 + k] = g.add(ElementKind.RESISTOR, params("ohms", ohms, "maxPower", 1e9), q, port(PhaseTest.C[k + 1], q, Face.WEST, "a"),
                    port(PhaseTest.C[0], q, Face.WEST, "b"));
            g.link(c, 4 + k, out[3 + k], 0);
            g.link(c, 7, out[3 + k], 1);
        }
        g.commit(0);
        return out;
    }

    private static void rated(String name, Map<String, Double> pump, Map<String, Double> pipe, Map<String, Double> turbine, Map<String, Double> cable, double ohms,
                              double wantVolts, double wantShare) {
        Rig g = new Rig();
        long[] e = plant(g, pump, pipe, turbine, cable, ohms);
        double t = 600;
        g.sim.advance(t);
        assertEquals(List.of(), broken(g), name);
        Reading r = g.read(e[0], t);
        Map<String, Double> v = r.values();
        double Q = v.get("omega"), H = r.potential()[0], out = r.potential()[1], volts = g.value(e[3], "volts", t), max = turbine.get("maxPower");
        System.out.printf("%s: head %.1f m in, %.1f m out, %.0f L/s, %.1f kW of %.0f, %.1f Hz, EMF %.0f V, %.1f V and %.0f A at the load, %.1f kW there%n", name, H, out, Q,
                v.get("power") / 1e3, max / 1e3, v.get("frequency"), v.get("emf"), volts, g.value(e[3], "current", t), 3 * g.value(e[3], "power", t) / 1e3);
        assertTrue(H < 0.8 * turbine.get("burstHead"), "far below the burst pressure: " + H);
        assertEquals(wantVolts, volts, 8, "phase voltage at the load");
        assertEquals(50, v.get("frequency"), 4);
        assertEquals(wantShare, v.get("power") / max, 0.05, "share of the power limit");
        // whatever load is taken off at this head: no explosion, no burst, no leak (putting a load on a turbine that
        // overspeeds without one is another matter: its valve must be closed first, or a breaker trips)
        for (double f : new double[]{0.8, 1.5, 2, 3, 4, 10, 1e6}) {
            for (int k = 0; k < 3; k++) g.set(e[3 + k], "ohms", ohms * f, t);
            g.sim.advance(t += 300);
            assertTrue(g.value(e[0], "power", t) < max);
        }
        assertEquals(List.of(), broken(g), name);
        assertTrue(g.actions(WorldAction.Leak.class).isEmpty());
    }

    private static List<WorldAction> broken(Rig g) {
        return g.actions.stream().filter(a -> !(a instanceof WorldAction.SetLook)).toList();
    }

    @Test
    void ratedPoints() {
        rated("medium", PUMP_120, PIPE_120, MEDIUM, CABLE_125, 4.05, 230, 0.8);
        rated("large", PUMP_400, PIPE_400, LARGE, CABLE_800, 0.405, 230, 0.8);
        // the small tier keeps the defaults: 120 V at 20 L/s; up to 12 m of head any load is safe
        rated("small", params("head", 12, "r", 0.01, "on", 1), params(), params("phases", 3, "burstHead", 40, "maxPower", 5000), params("phases", 3), 21, 115, 0.4);
    }

    @Test
    void tooMuchPressureBurstsTheCasing() {
        Rig g = new Rig();
        long[] e = plant(g, PUMP_400, PIPE_400, MEDIUM, CABLE_800, 4);
        assertEquals(1, g.actions(WorldAction.Burst.class).size());
        assertEquals(e[0], g.actions(WorldAction.Burst.class).get(0).element());
        assertEquals(0, g.value(e[0], "power", 1));
    }

    @Test
    void aStrongElectricPumpRunsOnTheMediumTier() {
        Rig g = new Rig();
        long s = g.add(ElementKind.WIND_TURBINE, params("volts", 230, "rInternal", 0.01, "drive", 1, "phases", 3), new BlockPos(0, 0, 5), PhaseTest.cable(0, Face.EAST, ""));
        long r = g.add(ElementKind.RESERVOIR, params(), new BlockPos(0, 0, 0), water(0, 0, 0, Face.EAST));
        long p = g.add(ElementKind.ELECTRIC_PUMP, params("phases", 3, "headPerAmp", 0.39, "rWinding", 3, "r", 0.01, "maxPower", 60e3), new BlockPos(1, 0, 0),
                PhaseTest.join(new PortSpec[]{water(1, 0, 0, Face.WEST, "in"), water(1, 0, 0, Face.EAST, "out")}, PhaseTest.cable(1, Face.NORTH, "")));
        long a = g.add(ElementKind.PIPE_COLUMN, with(PIPE_120), Rig.column(2, 0, 29, 0), water(2, 0, 0, Face.WEST), water(2, 29, 0, Face.EAST));
        long v = g.add(ElementKind.VALVE, params("r", 0.002), new BlockPos(3, 29, 0), water(3, 29, 0, Face.WEST), water(3, 29, 0, Face.EAST));
        long d = g.add(ElementKind.DRAIN, params(), new BlockPos(4, 29, 0), water(4, 29, 0, Face.WEST));
        g.link(r, 0, p, 0);
        g.link(p, 1, a, 0);
        g.link(a, 1, v, 0);
        g.link(v, 1, d, 0);
        for (int k = 0; k < 4; k++) g.link(s, k, p, 2 + k);
        g.commit(0);
        Map<String, Double> m = g.read(p, 2000).values();
        System.out.printf("strong pump: %.1f L/s, %.1f m, %.1f A, %.1f kW%n", m.get("flow"), m.get("head"), m.get("current"), m.get("power") / 1e3);
        assertTrue(m.get("flow") > 30 && m.get("power") < 40e3);
        g.set(v, "open", 0, 2000);
        m = g.read(p, 6000).values();
        System.out.printf("against a closed valve: %.1f L/s, %.1f m, %.1f A, %.1f kW%n", m.get("flow"), m.get("head"), m.get("current"), m.get("power") / 1e3);
        assertEquals(List.of(), broken(g), "a closed valve breaks nothing");
    }
}
