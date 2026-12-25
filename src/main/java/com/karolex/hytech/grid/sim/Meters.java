package com.karolex.hytech.grid.sim;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.karolex.hytech.grid.api.Conductor;
import com.karolex.hytech.grid.api.Domain;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.ElementSpec;
import com.karolex.hytech.grid.api.Face;
import com.karolex.hytech.grid.api.GridEdit;
import com.karolex.hytech.grid.api.GridEdit.MeterMode;
import com.karolex.hytech.grid.api.Link;
import com.karolex.hytech.grid.api.PortSpec;
import com.karolex.hytech.grid.api.Reading;

/**
 * The players' multimeters.
 *
 * Volts and hertz put nothing into the network: with U0 the voltage between the two ports as it is and R0 the resistance
 * between them, a meter of Rm = 10 MOhm shows U0 / (1 + R0 / Rm). R0 is what a current of 1 A in at + and out at -
 * raises the voltage by, one solve per island. The ports may lie in different islands, which stay apart. The tiny
 * leakage to earth that every node has for the solver's sake must not count as a path: if the share f of a current
 * from + to - takes it, the real path has R0 / (1 - f). So between two networks that nothing joins the meter reads 0.
 *
 * Amps and ohms put a {@link ElectricParts.Probe} between the ports, an element like any other, joined by a Change. The
 * test source for ohms is there only while both ports are dead without it: a voltmeter would show nothing between
 * them, nor from either to earth.
 */
final class Meters {
    private static final System.Logger LOG = System.getLogger("hytech-grid");
    /** Seconds without a query after which a connection ends. */
    static final double SILENT = 5;
    static final double R_VOLTS = 1e7, MAX_OHMS = 5e7;
    /** Volts up to which a port counts as dead; Hz by which two AC networks may differ and still have a steady voltage between them. */
    static final double DEAD = 0.01, SAME_HZ = 0.05;
    /** Volts below which no frequency can be read. */
    private static final double SIGNAL = 0.1;
    /** A smaller share of the current than this off the leakage is rounding: there is no path. */
    private static final double NO_PATH = 1e-7;

    private static final class Meter {
        final GridEdit.Measure to;
        /** The last sign of the player. */
        double asked;
        /** The fuse is good. */
        boolean fuse;
        /** In the network for amps and ohms, else null. */
        ElectricParts.Probe probe;

        Meter(GridEdit.Measure to, double t) {
            this.to = to;
            asked = t;
            fuse = to.fuse();
        }
    }

    private final Sim sim;
    private final Map<UUID, Meter> all = new LinkedHashMap<>();
    /** The probes' ids are far below those of the block graph. */
    private long nextId = Long.MIN_VALUE;

    Meters(Sim sim) {
        this.sim = sim;
    }

    // ------------------------------------------------------------------ connecting
    void measure(GridEdit.Measure e, double t, Set<Island> dirty) {
        Meter old = all.get(e.player());
        if (old != null && old.to.equals(e) && old.fuse == e.fuse()) {
            old.asked = t;
            return;
        }
        stop(e.player(), t, dirty);
        if (!wire(e.a(), e.portA()) || !wire(e.b(), e.portB())) return;
        Meter m = new Meter(e, t);
        all.put(e.player(), m);
        if (m.fuse && (e.mode() == MeterMode.DC_AMPS || e.mode() == MeterMode.AC_AMPS)) insert(m, t, dirty);
    }

    private boolean wire(long id, int port) {
        Part p = sim.parts.get(id);
        return p != null && port >= 0 && port < p.ports.size() && p.ports.get(port).conductor().domain == Domain.ELECTRIC;
    }

    void stop(UUID player, double t, Set<Island> dirty) {
        Meter m = all.remove(player);
        if (m != null) takeOut(m, t, dirty);
    }

    /** The elements with these ids go: so do the meters on them. */
    void drop(List<Long> removed, double t, Set<Island> dirty) {
        if (all.isEmpty() || removed.isEmpty()) return;
        for (Meter m : List.copyOf(all.values()))
            if (removed.contains(m.to.a()) || removed.contains(m.to.b())) stop(m.to.player(), t, dirty);
    }

    private void insert(Meter m, double t, Set<Island> dirty) {
        GridEdit.Measure e = m.to;
        List<PortSpec> ports = List.of(port(0, "plus", e.a(), e.portA()), port(1, "minus", e.b(), e.portB()));
        long id = nextId++;
        ElementSpec s = new ElementSpec(id, ElementKind.METER, Map.of("ohms", e.mode() == MeterMode.OHMS ? 1.0 : 0.0), List.of(), ports);
        sim.change(new GridEdit.Change(List.of(), List.of(s), List.of(),
                List.of(new Link(id, 0, e.a(), e.portA()), new Link(id, 1, e.b(), e.portB()))), t, dirty);
        m.probe = (ElectricParts.Probe) sim.parts.get(id);
    }

    private PortSpec port(int index, String role, long element, int port) {
        PortSpec p = sim.parts.get(element).ports.get(port);
        Conductor c = p.conductor();
        return new PortSpec(index, c, p.block(), Face.UP, Double.NaN, role);
    }

    private void takeOut(Meter m, double t, Set<Island> dirty) {
        if (m.probe == null) return;
        long id = m.probe.id;
        m.probe = null;
        sim.change(new GridEdit.Change(List.of(id), List.of(), List.of(), List.of()), t, dirty);
    }

    // ------------------------------------------------------------------ time
    /** When the next forgotten connection ends. */
    double next() {
        double t = Double.POSITIVE_INFINITY;
        for (Meter m : all.values()) t = Math.min(t, m.asked + SILENT);
        return t;
    }

    void expire(double t) {
        Set<Island> dirty = new LinkedHashSet<>();
        for (Meter m : new ArrayList<>(all.values())) if (m.asked + SILENT <= t) stop(m.to.player(), t, dirty);
        plan(dirty, t);
    }

    private void plan(Set<Island> dirty, double t) {
        for (Island i : dirty) if (sim.islands.contains(i)) i.plan(t);
    }

    // ------------------------------------------------------------------ reading
    Reading read(UUID player, double t) {
        sim.advance(t);
        Meter m = all.get(player);
        if (m == null) return reading(t, 0, false, false, false);
        m.asked = t;
        double x;
        try {
            x = switch (m.to.mode()) {
                case DC_VOLTS, AC_VOLTS, HERTZ -> volts(m, t);
                case DC_AMPS, AC_AMPS -> amps(m, t);
                case OHMS -> ohms(m, t);
            };
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "hytech grid " + sim.world + ": multimeter failed", e);
            x = Double.NaN;
        }
        if (m.probe != null && m.probe.blown) m.fuse = false;
        boolean over = Double.isNaN(x);
        return reading(t, over ? 0 : x, over, !m.fuse, true);
    }

    private static Reading reading(double t, double value, boolean over, boolean blown, boolean connected) {
        return new Reading(0, ElementKind.METER, t, new double[0], new double[0], Map.of("value", value, "over", over ? 1.0 : 0.0,
                "blown", blown ? 1.0 : 0.0, "connected", connected ? 1.0 : 0.0), false);
    }

    /** One lead: the port, its potential (DC and AC apart) and its AC island (-1: none). */
    private record Lead(Part p, int port, double dc, double re, double im, int root) {
        double hertz(double t) {
            double[][] x = new double[1][];
            double[] z = p.isl.solutionAt(t, x);
            return p.isl.frequency(root, Island.view(z, x[0]));
        }

        int junction() {
            return p.portNode[p.base(port)];
        }
    }

    private Lead lead(long id, int port, double t) {
        Part p = sim.parts.get(id);
        Reading r = sim.read(id, t);
        int root = p.isl.acRoot(p, port);
        double re = r.potential()[port], im = r.potentialIm()[port];
        return root < 0 ? new Lead(p, port, re, 0, 0, root) : new Lead(p, port, 0, re, im, root);
    }

    /** What volts or hertz show; NaN: out of range. */
    private double volts(Meter m, double t) {
        Lead a = lead(m.to.a(), m.to.portA(), t), b = lead(m.to.b(), m.to.portB(), t);
        double hz = 0;
        if (m.to.mode() != MeterMode.DC_VOLTS && (a.root >= 0 || b.root >= 0)) {
            hz = a.root >= 0 ? a.hertz(t) : b.hertz(t);
            boolean one = a.p.isl == b.p.isl && a.root == b.root;
            if (!one && a.root >= 0 && b.root >= 0 && Math.abs(hz - b.hertz(t)) > SAME_HZ) return Double.NaN;
        }
        double share = share(a, b);
        if (m.to.mode() == MeterMode.DC_VOLTS) return (a.dc - b.dc) * share;
        double u = Math.hypot(a.re - b.re, a.im - b.im) * share;
        return m.to.mode() == MeterMode.AC_VOLTS ? u : u < SIGNAL || hz <= 0 ? Double.NaN : hz;
    }

    /** The part of the voltage between the leads that is left with the meter on them: Rm / (Rm + R0). */
    private static double share(Lead a, Lead b) {
        double[] leak = new double[2];
        double rise;
        int ja = a.junction(), jb = b.junction();
        if (a.p.isl == b.p.isl) {
            if (ja == jb) return 1;
            Island i = a.p.isl;
            double[] z = i.response(new int[]{i.leakOf(ja), i.leakOf(jb)}, 0, Part.LEAK_ELECTRIC, -Part.LEAK_ELECTRIC);
            i.leakage(z, leak);
            rise = z[i.potVar(ja)] - z[i.potVar(jb)];
        } else {
            rise = own(a.p.isl, ja, 1, leak) - own(b.p.isl, jb, -1, leak);
        }
        return share(real(rise, 1, leak));
    }

    private static double share(double r) {
        return Double.isInfinite(r) ? 0 : R_VOLTS / (R_VOLTS + r);
    }

    /** The potential of junction j with `amps` driven into it. */
    private static double own(Island i, int j, double amps, double[] leak) {
        double[] z = i.response(new int[]{i.leakOf(j)}, 0, amps * Part.LEAK_ELECTRIC);
        i.leakage(z, leak);
        return z[i.potVar(j)];
    }

    /** The resistance of the real paths where a current i raises the voltage by u while `leak` of it goes through the leakage. */
    private static double real(double u, double i, double[] leak) {
        double through = 1 - Math.max(leak[0], leak[1]) / i;
        return through < NO_PATH ? Double.POSITIVE_INFINITY : Math.max(0, u / i / through);
    }

    private static double amps(Meter m, double t) {
        ElectricParts.Probe p = m.probe;
        if (p == null || p.blown) return 0;
        View v = view(p.isl, t);
        if (p.ac != (m.to.mode() == MeterMode.AC_AMPS)) return 0;
        return p.ac ? p.amps().mag(v) : p.amps().of(v);
    }

    private static View view(Island i, double t) {
        double[][] x = new double[1][];
        double[] z = i.solutionAt(t, x);
        return Island.view(z, x[0]);
    }

    private double ohms(Meter m, double t) {
        Set<Island> dirty = new LinkedHashSet<>();
        if (m.probe == null) {
            if (!dead(lead(m.to.a(), m.to.portA(), t), lead(m.to.b(), m.to.portB(), t))) return Double.NaN;
            insert(m, t, dirty);
            plan(dirty, t);
        }
        ElectricParts.Probe p = m.probe;
        Island i = p.isl;
        View all = view(i, t);
        double[] z = p.test();
        int a = i.potVar(p.portNode[0]), b = i.potVar(p.portNode[1]);
        if (!dead(rest(p, 0, all, z), rest(p, 1, all, z))) {
            takeOut(m, t, dirty);
            plan(dirty, t);
            return Double.NaN;
        }
        double[] leak = new double[2];
        i.leakage(z, leak);
        double r = real(z[a] - z[b], p.testAmps(Island.view(z, null)), leak);
        return r > MAX_OHMS ? Double.NaN : r;
    }

    /** A port of the probe as it would be without the test source, whose effect is z per volt. */
    private static Lead rest(ElectricParts.Probe p, int port, View all, double[] z) {
        Island i = p.isl;
        int u = i.potVar(p.portNode[port]), im = i.potIm(p.portNode[port]);
        double test = ElectricParts.Probe.TEST;
        return new Lead(p, port, 0, all.v(u) - test * z[u], im < 0 ? 0 : all.v(im) - test * z[im], -1);
    }

    private static boolean dead(Lead a, Lead b) {
        double u = Math.hypot(a.dc + a.re - b.dc - b.re, a.im - b.im);
        return (u <= DEAD || u * share(a, b) <= DEAD) && dead(a) && dead(b);
    }

    /** Whether a voltmeter from this port to earth shows nothing. */
    private static boolean dead(Lead l) {
        double u = Math.hypot(l.dc + l.re, l.im);
        if (u <= DEAD) return true;
        double[] leak = new double[2];
        double rise = own(l.p.isl, l.junction(), 1, leak);
        return u * share(real(rise, 1, leak)) <= DEAD;
    }
}
