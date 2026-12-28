package com.karolex.hytech.grid.sim;

import static com.karolex.hytech.grid.sim.Rig.params;
import static com.karolex.hytech.grid.sim.Rig.port;
import static com.karolex.hytech.grid.sim.Rig.water;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.Conductor;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.Face;
import com.karolex.hytech.grid.api.GridEdit;
import com.karolex.hytech.grid.api.Link;
import com.karolex.hytech.grid.api.PortSpec;
import com.karolex.hytech.grid.api.Reading;
import com.karolex.hytech.grid.api.WorldAction;

/** Three phases with phase angles, against hand calculations. */
class PhaseTest {
    static final Conductor[] C = {Conductor.CABLE_B, Conductor.CABLE_A, Conductor.CABLE_L2, Conductor.CABLE_L3};
    static final String[] ROLE = {"N", "L1", "L2", "L3"};
    static final double ROOT3 = Math.sqrt(3);
    private int x;

    /** The ports of a 3-phase cable on one face: L1, L2, L3, N (index 0 to 3), roles with a prefix. */
    static PortSpec[] cable(int x, Face f, String prefix) {
        PortSpec[] p = new PortSpec[4];
        for (int k = 0; k < 4; k++) p[k] = port(C[(k + 1) % 4], new BlockPos(x, 0, 0), f, prefix + ROLE[(k + 1) % 4]);
        return p;
    }

    static PortSpec[] join(PortSpec[]... ps) {
        List<PortSpec> l = new ArrayList<>();
        for (PortSpec[] p : ps) l.addAll(List.of(p));
        return l.toArray(new PortSpec[0]);
    }

    private BlockPos at() {
        return new BlockPos(++x, 0, 0);
    }

    /** A wind turbine in full wind: E at three phases behind r. Ports 0 to 3: L1, L2, L3, N. */
    private long source(Rig g, double E, double r) {
        BlockPos b = at();
        return g.add(ElementKind.WIND_TURBINE, params("volts", E, "rInternal", r, "drive", 1, "phases", 3), b, cable(x, Face.EAST, ""));
    }

    /** A cable junction (without resistance to speak of) on ports from .. of e: one link per port; ports 0 to 3 lead to e. */
    private long hub(Rig g, long e, int from) {
        BlockPos b = at();
        PortSpec[] p = new PortSpec[0];
        for (Face f : Face.values()) p = join(p, cable(x, f, ""));
        long h = g.add(ElementKind.CABLE_JUNCTION, params("r", 1e-7, "phases", 3, "maxCurrent", 1e9), b, p);
        link4(g, e, from, h, 0);
        return h;
    }

    /** A resistor between two conductors (0 = N, 1 to 3 = L1 to L3) of ports from .. on element e. */
    private long load(Rig g, long e, int from, int a, int b, double ohms) {
        BlockPos p = at();
        long r = g.add(ElementKind.RESISTOR, params("ohms", ohms, "maxPower", 1e9), p, port(C[a], p, Face.WEST, "a"), port(C[b], p, Face.WEST, "b"));
        g.link(e, from + (a + 3) % 4, r, 0);
        g.link(e, from + (b + 3) % 4, r, 1);
        return r;
    }

    private static void link4(Rig g, long a, int pa, long b, int pb) {
        for (int k = 0; k < 4; k++) g.link(a, pa + k, b, pb + k);
    }

    /** A complex number, for the hand calculations. */
    record Z(double re, double im) {
        static Z polar(double r, double deg) {
            return new Z(r * Math.cos(Math.toRadians(deg)), r * Math.sin(Math.toRadians(deg)));
        }

        Z plus(Z o) {
            return new Z(re + o.re, im + o.im);
        }

        Z minus(Z o) {
            return new Z(re - o.re, im - o.im);
        }

        Z times(double f) {
            return new Z(re * f, im * f);
        }

        double abs() {
            return Math.hypot(re, im);
        }
    }

    static Z u(Reading r, int port) {
        return new Z(r.potential()[port], r.potentialIm()[port]);
    }

    static Z i(Reading r, int port) {
        return new Z(r.flow()[port], r.flowIm()[port]);
    }

    /** The power into an element through its electric ports. */
    static double power(Reading r, int from, int to) {
        double p = 0;
        for (int k = from; k < to; k++) p += u(r, k).re * i(r, k).re + u(r, k).im * i(r, k).im;
        return p;
    }

    static void near(Z want, Z got, double tol, String what) {
        assertTrue(want.minus(got).abs() <= tol, what + ": wanted " + want + ", got " + got);
    }

    @Test
    void aBalancedLoadHasNoNeutralCurrentAndLineVoltageIsRoot3() {
        Rig g = new Rig();
        long s = source(g, 230, 0.4);
        long[] r = new long[3];
        long h = hub(g, s, 0);
        for (int k = 0; k < 3; k++) r[k] = load(g, h, 4 + 4 * k, k + 1, 0, 10);
        g.commit(0);
        Reading a = g.read(s, 1);
        double I = 230 / 10.4;
        for (int k = 0; k < 3; k++) {
            near(Z.polar(I, 180 - 120 * k), i(a, k), 1e-4, "current of phase " + (k + 1));
            near(Z.polar(10 * I, -120 * k), u(a, k).minus(u(a, 3)), 1e-4, "voltage of phase " + (k + 1));
            assertEquals(10 * I, g.value(r[k], "volts", 1), 1e-4);
            assertEquals(I, g.value(r[k], "current", 1), 1e-4);
            assertEquals(10 * I * I, g.value(r[k], "power", 1), 1e-2);
        }
        assertEquals(0, i(a, 3).abs(), 1e-5, "neutral");
        assertEquals(ROOT3 * 10 * I, u(a, 0).minus(u(a, 1)).abs(), 1e-4);
        assertEquals(ROOT3 * 10 * I, u(a, 1).minus(u(a, 2)).abs(), 1e-4);
        assertEquals(30 * I * I, a.values().get("power"), 0.1);
        assertEquals(1, a.values().get("ac"));
        assertEquals(50, g.value(r[1], "frequency", 1));
    }

    /** Loads on one phase, on two, between two lines and all together, on a cable with a resistance r per conductor. */
    @Test
    void unbalancedLoadsAgreeWithHandCalculations() {
        double E = 230, r = 0.5; // r = inner and cable resistance per phase, the neutral has the cable's 0.3
        double[][] ohms = {{10, 0, 0}, {10, 20, 0}, {5, 20, 60}};
        for (double[] R : ohms) {
            Rig g = new Rig();
            long s = source(g, E, 0.2);
            BlockPos b = at();
            long c = g.add(ElementKind.CABLE, params("r", 0.3, "phases", 3, "maxCurrent", 1e6), b, join(cable(x, Face.WEST, ""), cable(x, Face.EAST, "")));
            link4(g, s, 0, c, 0);
            long[] l = new long[3];
            long h = hub(g, c, 4);
            for (int k = 0; k < 3; k++) if (R[k] > 0) l[k] = load(g, h, 4 + 4 * k, k + 1, 0, R[k]);
            g.commit(0);
            // the load's star point against the source's: V = sum E_k Y_k / (sum Y_k + 1 / 0.3)
            Z sum = new Z(0, 0);
            double y = 1 / 0.3;
            for (int k = 0; k < 3; k++) {
                if (R[k] == 0) continue;
                sum = sum.plus(Z.polar(E / (R[k] + r), -120 * k));
                y += 1 / (R[k] + r);
            }
            Z V = sum.times(1 / y), n = new Z(0, 0);
            Reading a = g.read(s, 1), end = g.read(c, 1);
            for (int k = 0; k < 3; k++) {
                Z I = R[k] == 0 ? new Z(0, 0) : Z.polar(E, -120 * k).minus(V).times(1 / (R[k] + r));
                near(I.times(-1), i(a, k), 1e-4, "phase " + (k + 1));
                if (R[k] > 0) assertEquals(R[k] * I.abs(), g.value(l[k], "volts", 1), 1e-4);
                n = n.plus(I);
            }
            near(n, i(a, 3), 1e-4, "neutral");
            near(V, u(end, 7).minus(u(a, 3)), 1e-4, "shift of the star point");
        }
        Rig g = new Rig();
        long s = source(g, E, 0.2), l = load(g, s, 0, 1, 2, 40);
        g.commit(0);
        Z I = Z.polar(ROOT3 * E / 40.4, 30);
        near(I.times(-1), i(g.read(s, 1), 0), 1e-5, "between two lines");
        near(I, i(g.read(s, 1), 1), 1e-5, "and back");
        assertEquals(40 * I.abs() * I.abs(), g.value(l, "power", 1), 1e-3);
    }

    /** Spring, turbine with three phases, drain. Ports of the turbine: in, out, L1, L2, L3, N. */
    private long[] turbine(Rig g, double head, Map<String, Double> params) {
        long s = g.add(ElementKind.SPRING, params("head", head), new BlockPos(-3, 0, 0), water(-3, 0, 0, Face.EAST));
        Map<String, Double> p = new HashMap<>(params);
        p.put("phases", 3.0);
        long t = g.add(ElementKind.GENERATOR, p, new BlockPos(-2, 0, 0),
                join(new PortSpec[]{water(-2, 0, 0, Face.WEST, "in"), water(-2, 0, 0, Face.EAST, "out")}, cable(-2, Face.NORTH, "")));
        long d = g.add(ElementKind.DRAIN, params(), new BlockPos(-1, 0, 0), water(-1, 0, 0, Face.WEST));
        g.link(s, 0, t, 0);
        g.link(t, 1, d, 0);
        return new long[]{s, t, d};
    }

    @Test
    void waterPowerIsElectricPowerPlusLossesAlsoWhileSpinningUp() {
        double[][] loads = {{8, 8, 8}, {4, 30, 0}, {0, 0, 6}};
        for (double[] R : loads) {
            Rig g = new Rig();
            long[] e = turbine(g, 4, params("maxPower", 1e9));
            long hub = hub(g, e[1], 2);
            for (int k = 0; k < 3; k++) if (R[k] > 0) load(g, hub, 4 + 4 * k, k + 1, 0, R[k]);
            g.commit(0);
            for (double t : new double[]{0.5, 3, 10, 400}) {
                Reading a = g.read(e[1], t);
                double Q = a.values().get("omega"), dH = a.potential()[0] - a.potential()[1];
                assertTrue(Q > 0.5, "it turns: " + Q);
                double heat = 0;
                for (int k = 2; k < 5; k++) {
                    heat += 0.5 * Math.pow(i(a, k).abs(), 2);
                    near(Z.polar(6 * Q, -120 * (k - 2)), u(a, k).minus(u(a, 5)).minus(i(a, k).times(0.5)), 1e-6 * Q, "EMF of a phase");
                }
                double electric = -power(a, 2, 6);
                assertEquals(electric + heat, a.values().get("power"), 1e-6 * electric);
                // water power = electric + winding losses + friction + what speeds the rotor up
                double h = 1e-2, up = g.sim.read(e[1], t + h).values().get("omega");
                double rate = (dH - 0.07 * Q - a.values().get("power") / Part.G / Q) / 3;
                assertEquals(rate, (up - Q) / h, 2e-2 * Math.abs(rate) + 1e-6, "acceleration at " + t);
                if (t == 400) assertEquals(Part.G * dH * Q, electric + heat + Part.G * 0.07 * Q * Q, 1e-6 * electric);
            }
        }
    }

    @Test
    void onePhaseOfATurbineNeedsNoPhaseAngles() {
        Rig g = new Rig();
        long[] e = turbine(g, 3, params());
        long r = load(g, e[1], 2, 1, 0, 20);
        g.commit(0);
        assertEquals(-1, g.sim.parts.get(r).isl.im(g.sim.parts.get(r).portNode[0]), "no imaginary parts");
        Reading a = g.read(e[1], 500);
        double E = a.values().get("emf");
        assertEquals(E * 20 / 20.5, g.value(r, "volts", 500), 1e-5);
        near(Z.polar(E, -120), u(a, 3).minus(u(a, 5)), 1e-6, "L2 shows its voltage all the same");
        near(Z.polar(E, 120), u(a, 4).minus(u(a, 5)), 1e-6, "L3 too");
    }

    @Test
    void transformerPerPhase() {
        double[][] loads = {{10, 10, 10}, {5, 20, 0}};
        for (double[] R : loads) {
            Rig g = new Rig();
            long s = source(g, 400, 0.4);
            at();
            long t = g.add(ElementKind.TRANSFORMER, params("ratio", 2, "phases", 3), new BlockPos(x, 0, 0), join(cable(x, Face.WEST, "pri"), cable(x, Face.EAST, "sec")));
            link4(g, s, 0, t, 0);
            long h = hub(g, t, 4);
            for (int k = 0; k < 3; k++) if (R[k] > 0) load(g, h, 4 + 4 * k, k + 1, 0, R[k]);
            g.commit(0);
            Reading a = g.read(t, 1);
            Z n = new Z(0, 0);
            double out = 0, loss = 0;
            for (int k = 0; k < 3; k++) {
                // seen from the secondary: E / 2 behind 0.4 / 4 + 0.05
                Z I = R[k] == 0 ? new Z(0, 0) : Z.polar(200 / (R[k] + 0.15), -120 * k);
                near(I.times(-1), i(a, 4 + k), 1e-4, "secondary phase " + (k + 1));
                near(I.times(0.5), i(a, k), 1e-4, "primary phase " + (k + 1));
                n = n.plus(I);
                out += R[k] * I.abs() * I.abs();
                loss += 0.05 * I.abs() * I.abs();
            }
            near(n, i(a, 7), 1e-4, "secondary neutral");
            assertEquals(out, a.values().get("power"), 1e-5 * out);
            assertEquals(out + loss, power(a, 0, 4), 1e-5 * out);
        }
    }

    /** Rectifier behind a 3-phase source; its DC side on a resistor R. */
    private long rectifier(Rig g, long s, int from, double R) {
        BlockPos b = at();
        long c = g.add(ElementKind.RECTIFIER, params("r", 0.1, "maxCurrent", 1e6, "phases", 3), b, join(cable(x, Face.WEST, "ac"),
                new PortSpec[]{port(C[1], b, Face.EAST, "plus"), port(C[0], b, Face.EAST, "minus")}));
        link4(g, s, from, c, 0);
        BlockPos p = at();
        long l = g.add(ElementKind.RESISTOR, params("ohms", R, "maxPower", 1e9), p, port(C[1], p, Face.WEST, "a"), port(C[0], p, Face.WEST, "b"),
                port(C[1], p, Face.EAST, "a"), port(C[0], p, Face.EAST, "b"));
        g.link(c, 4, l, 0);
        g.link(c, 5, l, 1);
        return c;
    }

    @Test
    void rectifierTakesThreePhasesEvenly() {
        Rig g = new Rig();
        long s = source(g, 230, 0.4), c = rectifier(g, s, 0, 20);
        g.commit(0);
        Reading a = g.read(c, 1);
        double I = ROOT3 * 230 / (20 + 0.1 + 0.4);
        assertEquals(I, a.values().get("current"), 1e-3);
        for (int k = 0; k < 3; k++) near(Z.polar(I / ROOT3, -120 * k), i(a, k), 1e-3, "phase " + (k + 1));
        assertEquals(0, i(a, 3).abs(), 1e-3, "neutral");
        assertEquals(20 * I, a.potential()[4] - a.potential()[5], 1e-2, "nearly the line voltage");
        assertEquals(0, g.value(c + 1, "ac", 1), "its DC side is DC");
        assertEquals(20.1 * I * I, power(a, 0, 4), 0.2);
    }

    @Test
    void rectifierBesideUnbalancedLoadsAndWithALostPhase() {
        for (int lost = 0; lost < 2; lost++) {
            Rig g = new Rig();
            long s = source(g, 230, 1.0);
            BlockPos b = at();
            PortSpec[] w = cable(x, Face.WEST, ""), o = cable(x, Face.EAST, "");
            long c = g.add(ElementKind.CABLE, params("r", 0.5, "phases", 3, "maxCurrent", 1e6), b, join(w, o));
            for (int k = lost; k < 4; k++) g.link(s, k, c, k);
            load(g, c, 4, 2, 0, 8);
            long r = rectifier(g, c, 4, 15);
            g.commit(0);
            Reading a = g.read(r, 1);
            double sum = 0, I = a.values().get("current"), dc = a.potential()[4] - a.potential()[5];
            for (int k = 0; k < 3; k++) sum += Math.pow(u(a, k).minus(u(a, 3)).abs(), 2);
            assertEquals(Math.sqrt(sum) - 0.1 * I, dc, 1e-5 * dc, "the law holds");
            for (int k = lost; k < 3; k++)
                near(u(a, k).minus(u(a, 3)).times(I / Math.sqrt(sum)), i(a, k), 1e-3, "in phase with its voltage");
            if (lost == 1) assertEquals(0, i(a, 0).abs(), 1e-5);
            assertEquals(dc * I + 0.1 * I * I, power(a, 0, 4), 1e-4 * dc * I);
            assertTrue(I > 5);
        }
    }

    @Test
    void rcdAddsAllConductors() {
        for (int touch = 0; touch < 2; touch++) {
            Rig g = new Rig();
            long s = source(g, 230, 0.2);
            BlockPos b = at();
            long rcd = g.add(ElementKind.RCD, params(), b, join(cable(x, Face.WEST, "in"), cable(x, Face.EAST, "out")));
            link4(g, s, 0, rcd, 0);
            load(g, rcd, 4, 1, 0, 10);
            load(g, rcd, 4, 2, 0, 30);
            load(g, rcd, 4, 3, 1, 50);
            BlockPos p = at();
            long earth = g.add(ElementKind.GROUND, params(), p, port(C[0], p, Face.WEST, ""));
            g.link(s, 3, earth, 0);
            BlockPos q = at();
            long wire = g.add(ElementKind.CABLE, params("phases", 3), q, cable(x, Face.WEST, ""));
            link4(g, rcd, 4, wire, 0);
            g.commit(0);
            assertEquals(1, g.value(rcd, "closed", 1), "an unbalanced load does not trip it");
            assertTrue(g.value(rcd, "imbalance", 1) < 1e-4);
            if (touch == 0) continue;
            UUID who = new UUID(1, 2);
            g.touch(wire, 2, 1000, 1, who, 1);
            assertEquals(0, g.value(rcd, "closed", 1.1), "a body on L3 does");
        }
    }

    @Test
    void aBodyOnL2FeelsTheMagnitude() {
        Rig g = new Rig();
        long s = source(g, 230, 0.2);
        load(g, s, 0, 2, 0, 1000);
        BlockPos p = at();
        long earth = g.add(ElementKind.GROUND, params("r", 1), p, port(C[0], p, Face.WEST, ""));
        g.link(s, 3, earth, 0);
        g.commit(0);
        g.touch(s, 1, 1000, 1, new UUID(1, 2), 1);
        var shock = g.actions(WorldAction.Shock.class);
        assertEquals(1, shock.size());
        assertEquals(230, shock.get(0).volts(), 0.5);
        assertEquals(46, shock.get(0).damage(), 0.5);
    }

    /** Wires on the poles or one cable: the same two terminals. The neutral passes through a breaker. */
    @Test
    void portsOfOneRoleAreOneTerminal() {
        Rig g = new Rig();
        BlockPos a = at(), b = at(), c = at();
        long v = g.add(ElementKind.VOLTAGE_SOURCE, params("volts", 24, "rInternal", 1), a, port(Conductor.WIRE, a, Face.WEST, "minus"),
                port(Conductor.WIRE, a, Face.EAST, "plus"), port(C[1], a, Face.NORTH, "plus"), port(C[0], a, Face.NORTH, "minus"));
        long br = g.add(ElementKind.BREAKER, params(), b, port(Conductor.WIRE, b, Face.WEST, "1"), port(C[1], b, Face.WEST, "1"),
                port(C[0], b, Face.WEST, "n"), port(Conductor.WIRE, b, Face.EAST, "2"), port(C[1], b, Face.EAST, "2"), port(C[0], b, Face.EAST, "n"));
        long r = g.add(ElementKind.RESISTOR, params("ohms", 5), c, port(Conductor.WIRE, c, Face.WEST, "a"), port(Conductor.WIRE, c, Face.EAST, "b"),
                port(C[1], c, Face.NORTH, "a"), port(C[0], c, Face.NORTH, "b"));
        g.link(v, 2, br, 1);
        g.link(v, 3, br, 2);
        g.link(br, 4, r, 2);
        g.link(br, 5, r, 3);
        long r2 = g.add(ElementKind.RESISTOR, params("ohms", 20), c, port(Conductor.WIRE, c, Face.WEST, "a"), port(Conductor.WIRE, c, Face.EAST, "b"));
        g.link(r, 0, r2, 0); // onwards by wires from the same poles
        g.link(r, 1, r2, 1);
        g.commit(0);
        assertEquals(24 * 4 / 5.0, g.value(r, "volts", 1), 1e-2);
        assertEquals(24 / 5.0, g.value(br, "current", 1), 1e-2);
        Reading q = g.read(r, 1);
        assertEquals(24 / 5.0, q.flow()[2], 1e-2, "in by the cable");
        assertEquals(-24 / 25.0, q.flow()[0], 1e-2, "and a part on by the wire");
        g.set(br, "closed", 0, 2);
        assertEquals(0, g.value(r, "current", 2), 1e-5);
        Reading o = g.read(br, 2);
        assertEquals(o.potential()[2], o.potential()[5], 1e-9, "the neutral passes through");
    }

    /** Spring below, three-phase motor pump, reservoir-free drain above. */
    @Test
    void threePhasePumpLiftsWithTheCablesPower() {
        for (int lost = 0; lost < 2; lost++) {
            Rig g = new Rig();
            long s = source(g, 230, 0.2);
            long spring = g.add(ElementKind.SPRING, params("head", 2), new BlockPos(0, 0, 9), water(0, 0, 9, Face.EAST));
            BlockPos b = at();
            long p = g.add(ElementKind.ELECTRIC_PUMP, params("headPerAmp", 1, "rWinding", 4, "phases", 3, "maxPower", 1e6), b,
                    join(new PortSpec[]{water(x, 0, 0, Face.WEST, "in"), water(x, 0, 0, Face.EAST, "out")}, cable(x, Face.NORTH, "")));
            long d = g.add(ElementKind.DRAIN, params("r", 1), new BlockPos(9, 10, 9), water(9, 10, 9, Face.WEST));
            g.link(spring, 0, p, 0);
            g.link(p, 1, d, 0);
            for (int k = lost; k < 4; k++) g.link(s, k, p, 2 + k);
            g.commit(0);
            Reading a = g.read(p, 5);
            double Q = a.values().get("flow"), H = a.values().get("head"), sum = 0, heat = 0;
            for (int k = lost; k < 3; k++) {
                sum += i(a, 2 + k).abs();
                heat += 4 * Math.pow(i(a, 2 + k).abs(), 2);
            }
            assertTrue(Q > 1, "it pumps " + Q);
            assertEquals(lost == 0 ? sum : sum * ROOT3 / Math.sqrt(2), H, 1e-3 * H, "head per amp of every phase");
            assertEquals(Part.G * H * Q + heat, power(a, 2, 6), 1e-3 * heat);
            if (lost == 0) assertEquals(0, i(a, 5).abs(), 1e-3, "a balanced load");
            assertEquals("On", g.looks(p).get(g.looks(p).size() - 1));
        }
    }

    @Test
    void generatorsRunInPhaseAndAWeakOneIdles() {
        Rig g = new Rig();
        long a = source(g, 230, 0.4), b = source(g, 230, 0.4), weak = source(g, 100, 0.4);
        link4(g, a, 0, b, 0);
        link4(g, a, 0, weak, 0);
        for (int k = 1; k <= 3; k++) load(g, a, 0, k, 0, 9.8);
        g.commit(0);
        assertEquals(230 / 10.0 * 230 * 0.98 * 1.5, g.value(a, "power", 1), 1);
        assertEquals(g.value(a, "power", 1), g.value(b, "power", 1), 1e-3, "they share the load");
        assertEquals(0, g.value(weak, "current", 1), 1e-4, "it is not driven as a motor");
        g.set(a, "drive", 0, 2);
        g.set(b, "drive", 0.3, 2);
        assertEquals(100 * 100 * 9.8 / 10.2 / 10.2 * 3, g.value(weak, "power", 2), 1, "now it is the strongest");
    }

    @Test
    void breakerTripsByTheMagnitude() {
        Rig g = new Rig();
        long s = source(g, 230, 0.2);
        BlockPos b = at();
        long br = g.add(ElementKind.BREAKER, params("tripCurrent", 16), b, port(C[2], b, Face.WEST, "1"), port(C[2], b, Face.EAST, "2"));
        g.link(s, 1, br, 0);
        BlockPos p = at();
        long r = g.add(ElementKind.RESISTOR, params("ohms", 20, "maxPower", 1e9), p, port(C[2], p, Face.WEST, "a"), port(C[0], p, Face.WEST, "b"));
        g.link(br, 1, r, 0);
        g.link(s, 3, r, 1);
        g.commit(0);
        assertEquals(230 / 20.2, g.value(br, "current", 1), 1e-2);
        g.set(r, "ohms", 13, 2); // 17.4 A at -120 degrees: the real part is only 8.7 A
        assertEquals(0, g.value(br, "closed", 2));
    }

    @Test
    void oscilloscopeDistributorPolesAndLine() {
        Rig g = new Rig();
        long s = source(g, 230, 0);
        long[] pole = new long[2];
        for (int k = 0; k < 2; k++) {
            at();
            pole[k] = g.add(ElementKind.POLE, params("phases", 3), new BlockPos(x, 0, 0), join(cable(x, Face.WEST, ""), cable(x, Face.EAST, ""),
                    cable(x, Face.UP, k == 0 ? "1" : "2")));
        }
        link4(g, s, 0, pole[0], 0);
        BlockPos o = at();
        long sc = g.add(ElementKind.OSCILLOSCOPE, params(), o, cable(x, Face.NORTH, "in"));
        link4(g, pole[0], 4, sc, 0);
        long line = g.add(ElementKind.LINE, params("r", 0.01, "length", 50, "phases", 3, "maxCurrent", 60), List.of(),
                join(cable(0, Face.DOWN, "1"), cable(0, Face.DOWN, "2")));
        link4(g, pole[0], 8, line, 0);
        link4(g, line, 4, pole[1], 8);
        BlockPos d = at();
        long box = g.add(ElementKind.DISTRIBUTOR, params(), d, join(cable(x, Face.WEST, ""), new PortSpec[]{port(C[1], d, Face.NORTH, "L1"),
                port(C[0], d, Face.NORTH, "N"), port(C[1], d, Face.UP, "L2"), port(C[0], d, Face.UP, "N")}));
        link4(g, pole[1], 0, box, 0);
        BlockPos p = at();
        long r = g.add(ElementKind.RESISTOR, params("ohms", 22, "maxPower", 1e9), p, port(C[1], p, Face.WEST, "a"), port(C[0], p, Face.WEST, "b"));
        g.link(box, 6, r, 0);
        g.link(box, 7, r, 1);
        g.commit(0);
        double I = 230 / (22 + 2 * (0.0001 + 0.5 + 0.0001));
        double[] re = g.read(sc, 1).potential(), im = g.read(sc, 1).potentialIm();
        for (int k = 0; k < 3; k++) {
            assertEquals(230, Math.hypot(re[k] - re[3], im[k] - im[3]), 1e-3);
            assertEquals(new double[]{0, -120, 120}[k], Math.toDegrees(Math.atan2(im[k] - im[3], re[k] - re[3])), 1e-3);
        }
        for (double i : g.read(sc, 1).flow()) assertEquals(0, i, 1e-4, "it carries nothing");
        assertEquals(I, g.value(line, "current", 1), 1e-4);
        g.set(r, "ohms", 1, 2);
        assertEquals(1, g.actions(WorldAction.BurnOut.class).size());
        assertEquals(line, g.actions(WorldAction.BurnOut.class).get(0).element());
        assertEquals(0, g.value(r, "current", 2), 1e-5);
        assertEquals(230, Math.hypot(g.read(sc, 2).potential()[2] - g.read(sc, 2).potential()[3], g.read(sc, 2).potentialIm()[2] - g.read(sc, 2).potentialIm()[3]), 1e-3, "the near side goes on");
    }

    private long scope(Rig g, long cable, int from) {
        BlockPos o = at();
        long sc = g.add(ElementKind.OSCILLOSCOPE, params(), o, cable(x, Face.NORTH, "in"));
        if (cable >= 0) link4(g, cable, from, sc, 0);
        return sc;
    }

    @Test
    void oscilloscopeShowsAWaveOnlyOnAc() {
        Rig g = new Rig();
        long s = source(g, 230, 0), h = hub(g, s, 0), sc = scope(g, h, 4), loose = scope(g, -1, 0);
        g.commit(0);
        assertEquals(List.of("Wave"), g.looks(sc));
        assertEquals(List.of(), g.looks(loose), "nothing connected: the flat line it is placed with");
        g.set(s, "drive", 0, 2);
        assertEquals(List.of("Wave", "Line"), g.looks(sc), "no wind, no voltage");
        g.set(s, "drive", 1, 4);
        assertEquals(List.of("Wave", "Line", "Wave"), g.looks(sc));
        List<Link> plug = new ArrayList<>();
        for (int k = 0; k < 4; k++) plug.add(new Link(h, 4 + k, sc, k));
        g.sim.apply(List.of(new GridEdit.Change(List.of(), List.of(), plug, List.of())), 6);
        g.read(sc, 7);
        assertEquals(List.of("Wave", "Line", "Wave", "Line"), g.looks(sc), "unplugged");
    }

    @Test
    void oscilloscopeShowsAFlatLineOnDc() {
        Rig g = new Rig();
        BlockPos b = at(), o = at();
        long s = g.add(ElementKind.BATTERY, params("volts", 12), b, port(C[1], b, Face.NORTH, "plus"), port(C[0], b, Face.NORTH, "minus"));
        long sc = g.add(ElementKind.OSCILLOSCOPE, params(), o, cable(x, Face.NORTH, "in"));
        g.link(s, 0, sc, 0);
        g.link(s, 1, sc, 3);
        g.commit(0);
        assertEquals(12, g.read(sc, 1).potential()[0] - g.read(sc, 1).potential()[3], 1, "it is connected");
        assertEquals(List.of(), g.looks(sc));
    }

    @Test
    void oscilloscopeDoesNotFlickerAtItsThreshold() {
        Rig g = new Rig();
        long s = source(g, 100, 0), h = hub(g, s, 0), sc = scope(g, h, 4);
        double t = 0;
        g.commit(t);
        g.set(s, "volts", 0.4, t += 1);
        assertEquals(List.of("Wave", "Line"), g.looks(sc), "0.4 V are nothing");
        g.set(s, "volts", 2, t += 1);
        for (int i = 0; i < 20; i++) g.set(s, "volts", i % 2 == 0 ? 0.95 : 1.05, t += 1);
        assertEquals(List.of("Wave", "Line", "Wave"), g.looks(sc), "around 1 V it stays");
        g.set(s, "volts", 0.3, t += 1);
        assertEquals(List.of("Wave", "Line", "Wave", "Line"), g.looks(sc));
    }

    @Test
    void oldPortsWithoutPhasesStillWorkBesideThreePhases() {
        // a one-phase machine and an AC source of angle 0 on L1 of a three-phase grid
        Rig g = new Rig();
        long s = source(g, 230, 0.4);
        BlockPos b = at(), c = at();
        long one = g.add(ElementKind.COMBUSTION_GENERATOR, params("volts", 230, "rInternal", 0.4), b, port(C[1], b, Face.EAST, "a"), port(C[0], b, Face.EAST, "b"));
        g.link(s, 0, one, 0);
        g.link(s, 3, one, 1);
        for (int k = 1; k <= 3; k++) load(g, s, 0, k, 0, 10);
        g.commit(0);
        assertEquals(0, g.value(one, "current", 1), 1e-5);
        g.fuel(one, 100, 2);
        double I = g.value(one, "current", 3);
        assertEquals(230 / (10 + 0.2) / 2, I, 1e-3, "it takes half of L1");
        assertTrue(g.actions(WorldAction.Explode.class).isEmpty(), "" + c);
    }

    /** Every two-pole device between phases: a relay's coil, an inverter, a current source, a battery, a diode, a three-pole switch. */
    @Test
    void onePhaseDevicesOnAThreePhaseGrid() {
        Rig g = new Rig();
        long s = source(g, 230, 0.4);
        BlockPos b = at();
        long sw = g.add(ElementKind.SWITCH, params("on", 1), b, port(C[1], b, Face.WEST, "1L1"), port(C[2], b, Face.WEST, "1L2"), port(C[3], b, Face.WEST, "1L3"),
                port(C[0], b, Face.WEST, "n"), port(C[1], b, Face.EAST, "2L1"), port(C[2], b, Face.EAST, "2L2"), port(C[3], b, Face.EAST, "2L3"), port(C[0], b, Face.EAST, "n"));
        link4(g, s, 0, sw, 0);
        long h = hub(g, sw, 4);
        load(g, h, 4, 1, 0, 10);
        load(g, h, 4, 2, 0, 20);
        BlockPos p = at();
        long relay = g.add(ElementKind.RELAY, params("coilOhms", 1000, "pullCurrent", 0.3), p, port(C[2], p, Face.NORTH, "coil"), port(C[3], p, Face.SOUTH, "coil"));
        g.link(h, 9, relay, 0);
        g.link(h, 10, relay, 1);
        BlockPos q = at();
        long inv = g.add(ElementKind.INVERTER, params("gain", 10), q, port(C[1], q, Face.WEST, "plus"), port(C[0], q, Face.WEST, "minus"),
                port(C[1], q, Face.EAST, "acA"), port(C[0], q, Face.EAST, "acB"));
        long dc = g.add(ElementKind.VOLTAGE_SOURCE, params("volts", 23, "maxCurrent", 1000), q, port(C[1], q, Face.WEST, "plus"), port(C[0], q, Face.WEST, "minus"));
        g.link(dc, 0, inv, 0);
        g.link(dc, 1, inv, 1);
        g.link(h, 12, inv, 2);
        g.link(h, 15, inv, 3);
        BlockPos k = at();
        long cs = g.add(ElementKind.AC_CURRENT_SOURCE, params("amps", 2), k, port(C[0], k, Face.WEST, "b"), port(C[1], k, Face.WEST, "a"));
        g.link(h, 19, cs, 0);
        g.link(h, 16, cs, 1);
        BlockPos m = at();
        long bat = g.add(ElementKind.BATTERY, params("rInternal", 50, "emptyVolts", 200, "fullVolts", 240), m, port(C[0], m, Face.WEST, "minus"), port(C[2], m, Face.WEST, "plus"));
        g.link(h, 23, bat, 0);
        g.link(h, 21, bat, 1);
        g.commit(0);
        assertEquals("Closed", g.looks(relay).get(0), "the line voltage pulls it: 0.39 A");
        Reading i = g.read(inv, 1), c = g.read(cs, 1);
        assertEquals(10 * (u(i, 0).re - u(i, 1).re) + 0.1 * i(i, 2).re, u(i, 2).minus(u(i, 3)).re, 1e-3, "the inverter's law");
        assertEquals(-power(i, 2, 4), i.values().get("power"), 1e-2);
        assertEquals(power(i, 0, 2) + power(i, 2, 4), 0.1 * Math.pow(i(i, 2).abs(), 2), 1e-3, "it loses only the heat of r");
        assertTrue(i(i, 2).re < -1, "it carries part of L1's load");
        near(new Z(-2, 0), i(c, 1), 1e-4, "the current source: out through a, in phase with L1");
        g.sim.advance(3);
        var burnt = g.actions.stream().filter(a -> !(a instanceof WorldAction.SetLook)).toList();
        assertEquals(1, burnt.size(), "the battery is a DC source on AC: " + burnt);
        assertTrue(g.read(bat, 3).burnt());
        g.set(sw, "on", 0, 4);
        assertEquals("Open", g.looks(relay).get(1), "the switch opens all phases");
        assertEquals(0, g.value(s, "current", 4), 1e-4);
        assertTrue(i(g.read(inv, 4), 2).re < -10, "the inverter feeds L1 alone now");
    }

    /** What the second set of unknowns costs, printed. */
    @Test
    void costOfPhaseAngles() {
        for (int phases = 1; phases <= 3; phases += 2) {
            Rig g = new Rig();
            x = 0;
            BlockPos b = at();
            long last = g.add(ElementKind.COMBUSTION_GENERATOR, params("volts", 230, "phases", phases, "maxPower", 1e9), b, cable(x, Face.EAST, "")), gen = last, r = 0;
            for (int k = 0; k < 100; k++) {
                b = at();
                long c = g.add(ElementKind.CABLE_JUNCTION, params("phases", phases, "maxCurrent", 1e9), b, join(cable(x, Face.WEST, ""), cable(x, Face.EAST, ""), cable(x, Face.UP, "")));
                for (int q = 0; q < 4; q++) if (phases == 3 || q % 3 == 0) g.link(last, last == gen ? q : 4 + q, c, q);
                last = c;
                r = load(g, c, 8, phases == 1 ? 1 : 1 + k % 3, 0, 500);
            }
            g.commit(0);
            g.fuel(gen, 1e9, 1);
            double[] ms = new double[200];
            for (int k = 0; k < ms.length; k++) {
                long a = System.nanoTime();
                g.set(r, "ohms", 400 + k % 7, 2 + k);
                ms[k] = (System.nanoTime() - a) / 1e6;
            }
            java.util.Arrays.sort(ms);
            assertTrue(g.value(r, "volts", 300) > 150);
            System.out.printf("%d phase(s), 100 junctions and loads: %s; edit median %.2f ms%n", phases, g.sim.stats(0), ms[100]);
            assertTrue(ms[100] < 50);
        }
    }

    /** Random grids with everything: they settle, and the power in equals the power out. */
    @Test
    void randomGridsSettleAndBalance() {
        Random rnd = new Random(11);
        int worst = 0;
        for (int run = 0; run < Integer.getInteger("runs", 150); run++) {
            Rig g = new Rig();
            x = 0;
            List<Long> sources = new ArrayList<>(), loads = new ArrayList<>(), edits = new ArrayList<>();
            int n = 2 + rnd.nextInt(4);
            long[] node = new long[n];
            for (int k = 0; k < n; k++) {
                BlockPos b = at();
                PortSpec[] p = new PortSpec[0];
                for (int f = 0; f < 8; f++) p = join(p, cable(x, Face.values()[f % 6], ""));
                node[k] = g.add(ElementKind.CABLE_JUNCTION, params("r", 0.05 + rnd.nextDouble(), "phases", 3, "maxCurrent", 1e9), b, p);
                if (k > 0) for (int q = 0; q < 4; q++) if (q == 3 || rnd.nextInt(8) > 0) g.link(node[rnd.nextInt(k)], 4 * k + q, node[k], q);
            }
            for (int k = 0; k < n; k++) {
                for (int m = 0; m < 1 + rnd.nextInt(2); m++) {
                    int from = 4 * (6 + m);
                    switch (k == 0 && m == 0 ? 0 : rnd.nextInt(7)) {
                        case 0 -> {
                            long s = source(g, 150 + rnd.nextInt(100), 0.1 + rnd.nextDouble());
                            link4(g, node[k], from, s, 0);
                            sources.add(s);
                            edits.add(s);
                        }
                        case 1, 2 -> {
                            long c = rectifier(g, node[k], from, 2 + rnd.nextInt(60));
                            loads.add(c);
                            if (rnd.nextBoolean()) {
                                BlockPos b = at();
                                long bat = g.add(ElementKind.VOLTAGE_SOURCE, params("volts", rnd.nextInt(450), "maxCurrent", 1e9, "rInternal", 0.3), b,
                                        port(C[1], b, Face.WEST, "plus"), port(C[0], b, Face.WEST, "minus"));
                                g.link(c + 1, 2, bat, 0);
                                g.link(c + 1, 3, bat, 1);
                            }
                        }
                        case 3 -> {
                            BlockPos b = at();
                            long w = g.add(ElementKind.SPRING, params("head", 3 * rnd.nextInt(4)), new BlockPos(x, 0, 5), water(x, 0, 5, Face.EAST));
                            long p = g.add(ElementKind.ELECTRIC_PUMP, params("headPerAmp", 0.3 + rnd.nextDouble() * 3, "rWinding", 2 + rnd.nextInt(8), "phases", 3, "maxPower", 1e9), b,
                                    join(new PortSpec[]{water(x, 0, 0, Face.WEST, "in"), water(x, 0, 0, Face.EAST, "out")}, cable(x, Face.NORTH, "")));
                            long d = g.add(ElementKind.DRAIN, params("r", 0.05 + rnd.nextDouble()), new BlockPos(x, 9, 7), water(x, rnd.nextInt(30), 7, Face.WEST));
                            g.link(w, 0, p, 0);
                            g.link(p, 1, d, 0);
                            for (int q = 0; q < 4; q++) if (rnd.nextInt(6) > 0) g.link(node[k], from + q, p, 2 + q);
                            loads.add(p);
                        }
                        default -> {
                            long r = load(g, node[k], from, 1 + rnd.nextInt(3), rnd.nextInt(3) == 0 ? 1 + rnd.nextInt(3) : 0, 3 + rnd.nextInt(50));
                            loads.add(r);
                        }
                    }
                }
            }
            g.commit(0);
            for (int step = 1; step <= 12; step++) {
                long before = g.sim.solves;
                if (!edits.isEmpty()) g.set(edits.get(rnd.nextInt(edits.size())), "drive", rnd.nextInt(5) == 0 ? 0 : rnd.nextDouble(), step);
                worst = Math.max(worst, (int) (g.sim.solves - before));
                double sum = 0, total = 0;
                for (var p : new ArrayList<>(g.sim.parts.values())) {
                    Reading r = g.read(p.id, step);
                    int el = 0;
                    while (el < r.potential().length && p.ports.get(el).conductor() == Conductor.WATER) el++;
                    if (p.kind != ElementKind.CABLE_JUNCTION && p.kind != ElementKind.SPRING && p.kind != ElementKind.DRAIN) {
                        sum += power(r, el, r.potential().length);
                        total += Math.abs(power(r, el, r.potential().length));
                    } else if (p.kind == ElementKind.CABLE_JUNCTION) {
                        sum += power(r, 0, r.potential().length);
                    }
                }
                assertEquals(0, sum, 1e-3 + 1e-5 * total, "run " + run + " step " + step);
                for (long s : sources) {
                    double heat = 3 * g.sim.parts.get(s).p("rInternal") * Math.pow(g.value(s, "current", step), 2);
                    assertTrue(g.value(s, "power", step) > -heat - 1e-2, "a source takes at most the heat of its windings");
                }
            }
        }
        System.out.println("random three-phase grids: at most " + worst + " solves per edit");
        assertTrue(worst < 200, "solves per edit: " + worst);
    }
}
