package com.karolex.hytech.grid.sim;

import static com.karolex.hytech.grid.sim.Rig.params;
import static com.karolex.hytech.grid.sim.Rig.port;
import static com.karolex.hytech.grid.sim.Rig.water;
import static com.karolex.hytech.grid.sim.Rig.wire;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.Conductor;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.Face;
import com.karolex.hytech.grid.api.PortSpec;
import com.karolex.hytech.grid.api.WorldAction;

/** Pipe sizes, the large machines on one port, the generator's switch, and the values that the machines' windows show. */
class WindowTest {
    static final Map<String, Double> THIN = params("r", 0.05, "burstHead", 90), MEDIUM = params("r", 0.01), LARGE = params("r", 0.0004, "burstHead", 500);
    static final Map<String, Double> TURBINE = params("phases", 3, "inertia", 15, "r", 0.22, "friction", 0.065, "emfPerFlow", 0.97,
            "freqPerFlow", 0.2, "rInternal", 0.006, "maxPower", 500e3, "burstHead", 400);
    static final Map<String, Double> CABLE = params("r", 0.0001, "maxCurrent", 800, "phases", 3);
    private final Rig g = new Rig();

    private static List<BlockPos> row(int x, int n) {
        List<BlockPos> b = new ArrayList<>();
        for (int k = 0; k < n; k++) b.add(new BlockPos(x + k, 0, 0));
        return b;
    }

    private long pipe(Map<String, Double> p, int x, int n) {
        return g.add(ElementKind.PIPE, p, row(x, n), water(x, 0, 0, Face.WEST), water(x + n - 1, 0, 0, Face.EAST));
    }

    private void line(long... e) {
        for (int k = 0; k + 1 < e.length; k++) g.link(e[k], k == 0 ? 0 : 1, e[k + 1], 0);
    }

    @Test
    void pipesOfAllSizesInOneLine() {
        long s = g.add(ElementKind.SPRING, params("head", 6, "r", 0.005), new BlockPos(0, 0, 0), water(0, 0, 0, Face.EAST));
        long a = pipe(LARGE, 1, 10), b = pipe(MEDIUM, 11, 5), c = pipe(THIN, 16, 4), e = pipe(LARGE, 20, 3);
        long d = g.add(ElementKind.DRAIN, params("r", 0.02), new BlockPos(23, 0, 0), water(23, 0, 0, Face.WEST));
        line(s, a, b, c, e, d);
        g.commit(0);
        // the last link's crest is at the opening's floor, above the drain's: it is what the water falls over
        double h = Face.WEST.elevation(0), R = 0.005 + 0.004 + 0.05 + 0.2 + 0.0012 + 5 * 0.005, Q = (7 - h) / R, out = Q * 0.02;
        if (out > h) Q = 7 / (R + 0.02);
        assertEquals(Q, g.value(d, "flow", 10), 1e-3);
        assertEquals(Q * 0.2, g.read(c, 10).potential()[0] - g.read(c, 10).potential()[1], 1e-3);
    }

    /** A reservoir, a pump, 20 large pipes, the turbine with one port per side, 10 pipes, a drain. Returns pump, turbine. */
    private long[] plant(double head, int pipes) {
        long r = g.add(ElementKind.RESERVOIR, params(), Rig.column(0, 0, 7, 0), water(0, 0, 0, Face.EAST));
        long p = g.add(ElementKind.PUMP, params("head", head, "r", 0.005, "on", 1), new BlockPos(1, 0, 0), water(1, 0, 0, Face.WEST, "in"), water(1, 0, 0, Face.EAST, "out"));
        long a = pipe(LARGE, 2, pipes);
        int x = 2 + pipes;
        long t = g.add(ElementKind.GENERATOR, TURBINE, row(x, 7), PhaseTest.join(new PortSpec[]{water(x, 0, 0, Face.WEST, "in"), water(x + 6, 0, 0, Face.EAST, "out")},
                PhaseTest.cable(x, Face.NORTH, "")));
        long b = pipe(LARGE, x + 7, 10);
        long d = g.add(ElementKind.DRAIN, params("r", 0.005), new BlockPos(x + 17, 0, 0), water(x + 17, 0, 0, Face.WEST));
        line(r, p, a, t, b, d);
        return new long[]{p, t};
    }

    private void loads(long t, double ohms) {
        for (int k = 0; k < 3; k++) {
            BlockPos q = new BlockPos(60 + k, 0, 9);
            long r = g.add(ElementKind.RESISTOR, params("ohms", ohms, "maxPower", 1e9), q, port(PhaseTest.C[k + 1], q, Face.WEST, "a"), port(PhaseTest.C[0], q, Face.WEST, "b"));
            g.link(t, 2 + k, r, 0);
            g.link(t, 5, r, 1);
        }
    }

    @Test
    void theLargeTurbineRunsOnOneLargePipe() {
        long[] e = plant(238, 20);
        loads(e[1], 0.408);
        g.commit(0);
        Map<String, Double> m = g.read(e[1], 600).values();
        System.out.printf("one large pipe: %.1f L/s, %.1f kW, %.1f m in, %.1f m out, %.1f V, %.0f A, %.1f Hz%n", m.get("flow"), m.get("power") / 1e3, m.get("headIn"), m.get("headOut"),
                m.get("volts"), m.get("current"), m.get("frequency"));
        assertEquals(237, m.get("flow"), 3);
        assertEquals(384e3, m.get("power"), 8e3);
        assertTrue(g.actions(WorldAction.Leak.class).isEmpty() && g.actions(WorldAction.Rupture.class).isEmpty() && g.actions(WorldAction.Burst.class).isEmpty());
    }

    @Test
    void severalPortsOrOneAreTheSameMachine() {
        double[] flow = new double[2];
        for (int several = 0; several < 2; several++) {
            Rig r = new Rig();
            PortSpec[] ports = several == 0 ? new PortSpec[]{water(1, 0, 0, Face.WEST, "in"), water(1, 0, 0, Face.EAST, "out")}
                    : new PortSpec[]{water(1, 0, 0, Face.WEST, "in"), water(1, 0, 1, Face.WEST, "in"), water(1, 0, 0, Face.EAST, "out"), water(1, 0, 1, Face.EAST, "out")};
            long s = r.add(ElementKind.SPRING, params(), new BlockPos(0, 0, 0), water(0, 0, 0, Face.EAST));
            long p = r.add(ElementKind.PUMP, params("on", 1), List.of(new BlockPos(1, 0, 0), new BlockPos(1, 0, 1)), ports);
            long v = r.add(ElementKind.VAT, params("burstHead", 40), Rig.column(2, 0, 2, 0), water(2, 0, 0, Face.WEST), water(2, 0, 0, Face.EAST));
            long d = r.add(ElementKind.DRAIN, params(), new BlockPos(3, 0, 0), water(3, 0, 0, Face.WEST));
            r.link(s, 0, p, 0);
            r.link(p, ports.length / 2, v, 0);
            r.link(v, 1, d, 0);
            r.commit(0);
            flow[several] = r.value(d, "flow", 1000);
        }
        assertTrue(flow[0] > 1);
        assertEquals(flow[0], flow[1], 1e-6);
    }

    /**
     * The large electric pump at the end of 30 large cables on the large turbine, started into `lift` m of head: useful
     * up to 100 m, and a closed valve (lift -1) overloads neither the turbine nor the cable nor the pump.
     */
    @Test
    void theLargeElectricPumpOnTheLargeTurbine() {
        for (double lift : new double[]{30, 60, 100}) {
            Map<String, Double> m = onTurbine(lift);
            assertTrue(m.get("flow") > 200 && 9.81 * m.get("flow") * m.get("head") > 0.75 * m.get("power"));
        }
        Map<String, Double> m = onTurbine(-1);
        assertEquals(0, m.get("flow"), 1e-2);
        assertEquals(384e3, m.get("power"), 15e3);
        assertEquals(3 * 0.15 * m.get("current"), m.get("head"), 1e-3);
    }

    private static Map<String, Double> onTurbine(double lift) {
        WindowTest w = new WindowTest();
        Rig g = w.g;
        long t = w.plant(238, 20)[1];
        long c = g.add(ElementKind.CABLE, CABLE, row(100, 30), PhaseTest.join(PhaseTest.cable(100, Face.WEST, ""), PhaseTest.cable(129, Face.EAST, "")));
        long r = g.add(ElementKind.RESERVOIR, params(), Rig.column(130, 0, 7, 0), water(130, 0, 0, Face.EAST));
        long p = g.add(ElementKind.ELECTRIC_PUMP, params("phases", 3, "headPerAmp", 0.15, "rWinding", 0.4, "r", 0.01, "maxPower", 600e3), new BlockPos(131, 0, 0),
                PhaseTest.join(new PortSpec[]{water(131, 0, 0, Face.WEST, "in"), water(131, 0, 0, Face.EAST, "out")}, PhaseTest.cable(131, Face.NORTH, "")));
        long a = w.pipe(LARGE, 132, 20);
        long v = g.add(ElementKind.VALVE, params("r", 0.0004, "open", lift < 0 ? 0 : 1), new BlockPos(152, 0, 0), water(152, 0, 0, Face.WEST), water(152, 0, 0, Face.EAST));
        long d = g.add(ElementKind.SPRING, params("head", Math.abs(lift) - 1, "r", 0.005), new BlockPos(153, 0, 0), water(153, 0, 0, Face.WEST));
        for (int q = 0; q < 4; q++) {
            g.link(t, 2 + q, c, q);
            g.link(c, 4 + q, p, 2 + q);
        }
        w.line(r, p, a, v, d);
        g.commit(0);
        Map<String, Double> m = g.read(p, 600).values(), n = g.read(t, 600).values();
        System.out.printf("large electric pump, %3.0f m up: %5.1f L/s, %5.1f m, %5.1f V, %5.0f A, %5.1f kW; turbine %5.1f kW, %4.1f Hz%n", lift, m.get("flow"), m.get("head"), m.get("volts"), m.get("current"),
                m.get("power") / 1e3, n.get("power") / 1e3, n.get("frequency"));
        assertTrue(g.actions.stream().allMatch(x -> x instanceof WorldAction.SetLook), "nothing breaks");
        return m;
    }

    @Test
    void theCombustionGeneratorsSwitch() {
        BlockPos b = new BlockPos(0, 0, 0);
        long k = g.add(ElementKind.COMBUSTION_GENERATOR, params("phases", 1), b, port(Conductor.CABLE_A, b, Face.EAST, "a"), port(Conductor.CABLE_B, b, Face.EAST, "b"));
        BlockPos c = new BlockPos(1, 0, 0);
        long r = g.add(ElementKind.RESISTOR, params("ohms", 29.7, "maxPower", 1e4), c, port(Conductor.CABLE_A, c, Face.WEST, "a"), port(Conductor.CABLE_B, c, Face.WEST, "b"));
        g.link(k, 0, r, 0);
        g.link(k, 1, r, 1);
        g.commit(0);
        g.fuel(k, 100, 0);
        Map<String, Double> m = g.read(k, 10).values();
        assertEquals(90, m.get("fuel"), 1e-9);
        assertEquals(1200, m.get("maxFuel"), 0);
        assertEquals(1, m.get("on"), 0);
        assertEquals(1, m.get("phases"), 0);
        assertEquals(50, m.get("frequency"), 0);
        assertEquals(16 * 29.7, m.get("power"), 1e-3);
        g.set(k, "on", 0, 20);
        m = g.read(k, 500).values();
        assertEquals(80, m.get("fuel"), 1e-9);
        assertEquals(0, m.get("on"), 0);
        assertEquals(0, m.get("frequency"), 0);
        assertEquals(0, g.value(r, "current", 500), 1e-6);
        g.fuel(k, 20, 500);
        Snapshot.Saved s = Snapshot.read(Snapshot.write(g.sim));
        Rig h = new Rig();
        h.sim.now = s.clock();
        h.sim.restore(s.parts(), s.links(), s.base());
        for (Rig q : new Rig[]{g, h}) {
            assertEquals(100, q.value(k, "fuel", 600), 1e-9);
            q.set(k, "on", 1, 600);
            assertEquals(4, q.value(r, "current", 650), 1e-6);
            assertEquals(50, q.value(k, "fuel", 650), 1e-9);
            assertEquals(0, q.value(r, "current", 700.1), 1e-6);
            assertEquals(0, q.value(k, "fuel", 700.1), 0);
        }
        assertEquals(List.of("On", "Off", "On", "Off"), g.looks(k));
    }

    private void has(long id, String... keys) {
        Map<String, Double> m = g.read(id, 5).values();
        assertTrue(m.keySet().containsAll(Set.of(keys)), g.sim.parts.get(id).kind + " has " + m.keySet());
    }

    @Test
    void valuesForTheWindows() {
        long[] e = plant(238, 20);
        loads(e[1], 0.408);
        long bat = g.add(ElementKind.BATTERY, params(), new BlockPos(0, 9, 0), wire(0, 9, 0, Face.WEST, "minus"), wire(0, 9, 0, Face.EAST, "plus"));
        BlockPos b = new BlockPos(3, 9, 0);
        long tr = g.add(ElementKind.TRANSFORMER, params("ratio", 5), b, port(Conductor.CABLE_A, b, Face.WEST, "priA"), port(Conductor.CABLE_B, b, Face.WEST, "priB"),
                port(Conductor.CABLE_A, b, Face.EAST, "secA"), port(Conductor.CABLE_B, b, Face.EAST, "secB"));
        g.link(e[1], 2, tr, 0);
        g.link(e[1], 5, tr, 1);
        BlockPos c = new BlockPos(4, 9, 0);
        long r = g.add(ElementKind.RESISTOR, params("ohms", 4.55, "maxPower", 1e4), c, port(Conductor.CABLE_A, c, Face.WEST, "a"), port(Conductor.CABLE_B, c, Face.WEST, "b"));
        g.link(tr, 2, r, 0);
        g.link(tr, 3, r, 1);
        long vat = g.add(ElementKind.VAT, params(), Rig.column(9, 9, 10, 0), water(9, 9, 0, Face.WEST));
        long sw = g.add(ElementKind.WALL_SWITCH, params(), new BlockPos(20, 9, 0));
        g.commit(0);
        assertEquals(0, g.read(sw, 0).potential().length);
        has(bat, "soc", "charge", "capacity", "power", "current", "volts", "emf");
        has(e[0], "flow", "head", "on", "power");
        has(e[1], "flow", "headIn", "headOut", "power", "maxPower", "frequency", "omega", "emf", "volts", "current", "phases");
        has(tr, "primaryVolts", "primaryCurrent", "volts", "current", "power", "ratio");
        has(vat, "volume", "capacity", "level", "fill", "pressure");
        Map<String, Double> m = g.read(tr, 600).values();
        assertEquals(m.get("primaryVolts") / 5 / 4.6, m.get("current"), 1e-3);
        assertEquals(m.get("current") / 5, m.get("primaryCurrent"), 1e-9);
        assertEquals(2000, g.value(vat, "capacity", 600), 0);
        m = g.read(e[0], 600).values();
        assertEquals(9.81 * 238 * g.value(e[1], "flow", 600), m.get("power"), 5);
    }

    @Test
    void valve() {
        long s = g.add(ElementKind.SPRING, params("head", 3), new BlockPos(0, 0, 0), water(0, 0, 0, Face.EAST));
        long v = g.add(ElementKind.VALVE, params("open", 0.3), new BlockPos(1, 0, 0), water(1, 0, 0, Face.WEST), water(1, 0, 0, Face.EAST));
        long d = g.add(ElementKind.DRAIN, params(), new BlockPos(2, 0, 0), water(2, 0, 0, Face.WEST));
        line(s, v, d);
        g.commit(0);
        has(v, "open", "flow", "drop");
        assertEquals(g.value(d, "flow", 1), g.value(v, "flow", 1), 1e-5);
        assertEquals(g.value(v, "flow", 1) * 0.01 / 0.3, g.value(v, "drop", 1), 1e-6);
    }
}
