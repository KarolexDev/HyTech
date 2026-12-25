package com.karolex.hytech.grid.sim;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.karolex.hytech.grid.api.Domain;
import com.karolex.hytech.solver.model.Assembly;
import com.karolex.hytech.solver.model.GridLaws.Earth;
import com.karolex.hytech.solver.model.Laws.Junction;
import com.karolex.hytech.solver.model.Network;
import com.karolex.hytech.solver.num.IntList;
import com.karolex.hytech.solver.solve.PatchedLu;
import com.karolex.hytech.solver.solve.Point;

/**
 * A connected group of elements with its own solver network (patched LU), its stored quantities
 * and its closed form between events. Islands evolve independently.
 *
 * <ul>
 * <li>settle: find the AC parts; iterate the pieces until each agrees with the solution it
 * produces; then protection (breakers, RCDs, fuses), so that it acts before anything burns; then
 * limits (overloads, relays), which may take elements out of service; then looks.</li>
 * <li>segment: with the pieces fixed, one static solve per stored quantity gives x' = A x + b and
 * the watched variables as affine functions of x ({@link Segment}).</li>
 * <li>event: the earliest time a margin turns negative or a timer is due; there the states come
 * from the closed form, the island settles again and starts a new segment.</li>
 * </ul>
 */
final class Island {
    /** Rows of difference before the patched LU factorizes anew. */
    static final int LIMIT = 48;
    private static final System.Logger LOG = System.getLogger("hytech-grid");

    final Sim sim;
    final Network net = new Network();
    PatchedLu solver;
    private int solvedVersion = -1;
    final List<Part> parts = new ArrayList<>();
    final List<LinkObj> links = new ArrayList<>();
    /** The multimeters in circuits here, and the boilers, whose temperature follows the closed form. */
    private final List<ElectricParts.Probe> meters = new ArrayList<>();
    private final List<WaterParts.Boiler> boilers = new ArrayList<>();
    private int[] potEdge = new int[64];
    /** The electric junctions that leak to earth (without the twins for imaginary parts). */
    final IntList wires = new IntList();
    /** Electric nodes with a twin for the imaginary parts: that node + 1, else 0 (see {@link #zones}). */
    private int[] imOf = new int[64];
    /** Union-find over junctions joined by ideal edges: 0 = its own root, else parent + 1. */
    private int[] idealUp = new int[64];

    /** Base time of the stored quantities in the parts. */
    double t0;
    double[] x0 = new double[0];
    List<Part.StateDef> states = new ArrayList<>();
    Segment seg;
    double next = Double.POSITIVE_INFINITY;
    private double[] nextX;
    double[] lastZ;
    boolean frozen;
    private double lastEvent = Double.NEGATIVE_INFINITY;
    private int quick;
    private double minTauUntil = Double.NEGATIVE_INFINITY;
    private final Map<Integer, List<Part>> generators = new HashMap<>();
    /** The AC islands as last computed; null: no AC. */
    private Joiner acJoin;
    /** The right-hand side of the laws' own drives, for network version {@link #rhsVersion}. */
    private double[] rhsBase;
    private int rhsVersion = -1;
    /** The last full solution handed out, at time {@link #cacheT} (NaN: none). */
    private double cacheT = Double.NaN;
    private double[] cacheZ, cacheX;

    Island(Sim sim) {
        this.sim = sim;
    }

    // ------------------------------------------------------------------ building
    void build(List<Part> ps, List<LinkObj> ls, double t) {
        parts.addAll(ps);
        zones(ls);
        for (Part p : ps) {
            p.build(this);
            if (p instanceof ElectricParts.Probe m) meters.add(m);
            if (p instanceof WaterParts.Boiler b) boilers.add(b);
        }
        for (LinkObj l : ls) {
            links.add(l);
            l.build(this);
        }
        solver = new PatchedLu(net, null, Point.DC, LIMIT);
        solvedVersion = net.version();
        sim.factorizations++;
        t0 = t;
        seg = null;
    }

    /**
     * Where phase angles matter. AC networks are solved for RMS phasors against one reference; all
     * impedances are real, so a network whose sources all have angle 0 has real solutions, and one set of
     * unknowns does. Only when a machine with several phases has a wire on its phase 2 or 3 does its whole
     * electric network (joined by conductors and elements, open contacts included) get a second set, the
     * imaginary parts: every junction and every law there has a twin node with the same matrix. The two
     * sets meet only in the laws of machines, rectifiers and motors with several phases. A network behind a
     * rectifier or an inverter is a network of its own.
     */
    private void zones(List<LinkObj> ls) {
        for (Part p : parts) {
            p.linked = new boolean[p.ports.size()];
            p.phasor = null;
        }
        for (LinkObj l : ls) l.a.linked[l.pa] = l.b.linked[l.pb] = true;
        List<Part> poly = new ArrayList<>();
        for (Part p : parts) if (p.polyphase()) poly.add(p);
        if (poly.isEmpty()) return;
        Joiner j = new Joiner(parts);
        for (Part p : parts) {
            twins(p, j);
            p.couple(j);
        }
        for (LinkObj l : ls) if (!l.water) j.join(l.a, l.pa, l.b, l.pb);
        Set<Integer> roots = new HashSet<>();
        for (Part p : poly) roots.add(j.root(p, ((ElectricLike) p).electricPort()));
        for (Part p : parts) {
            p.phasor = new boolean[p.ports.size()];
            for (int i = 0; i < p.phasor.length; i++)
                p.phasor[i] = p.ports.get(i).conductor().domain == Domain.ELECTRIC && roots.contains(j.root(p, i));
        }
    }

    /** The ports of one terminal are one node, even in an open switch. */
    private static void twins(Part p, Joiner j) {
        for (int i = 1; i < p.ports.size(); i++) {
            int twin = p.twin(i);
            if (twin >= 0) j.join(p, twin, i);
        }
    }

    /** The node for the imaginary parts of `node`, or -1. */
    int im(int node) {
        return node < imOf.length ? imOf[node] - 1 : -1;
    }

    void setIm(int node, int im) {
        if (node >= imOf.length) imOf = Arrays.copyOf(imOf, Math.max(2 * imOf.length, node + 1));
        imOf[node] = im + 1;
    }

    /** The imaginary potential of a junction, or -1. */
    int potIm(int junction) {
        int i = im(junction);
        return i < 0 ? -1 : potVar(i);
    }

    void close() {
        if (solver != null) solver.close();
        for (Part p : parts) if (p.isl == this) p.isl = null;
    }

    /** A junction node with a leak of resistance R to `target` (water: elevation; electric: earth). */
    int junction(double target, double R, IntList owner) {
        int j = net.addNode(new Junction(), 0, 0);
        int leak = net.addNode(new Earth(target, R), 0, 0);
        int e = net.connect(j, leak);
        if (j >= potEdge.length) potEdge = Arrays.copyOf(potEdge, Math.max(2 * potEdge.length, j + 1));
        potEdge[j] = e;
        owner.add(j);
        owner.add(leak);
        return j;
    }

    /** Joins two junctions by an ideal edge in the books; false if ideal edges join them already. */
    boolean ideal(int a, int b) {
        int n = Math.max(a, b) + 1;
        if (idealUp.length < n) idealUp = Arrays.copyOf(idealUp, Math.max(2 * idealUp.length, n));
        while (idealUp[a] != 0) a = idealUp[a] - 1;
        while (idealUp[b] != 0) b = idealUp[b] - 1;
        if (a == b) return false;
        idealUp[a] = b + 1;
        return true;
    }

    int potVar(int junction) {
        return net.varU(potEdge[junction]);
    }

    // ------------------------------------------------------------------ static solves
    /** Collects the states of the current pieces into slots; returns their values. */
    double[] collect() {
        List<Part.StateDef> out = new ArrayList<>();
        for (Part p : parts) {
            if (p.stateCount() > 0) {
                p.slot = out.size();
                p.states(out);
            } else {
                p.slot = -1;
            }
        }
        states = out;
        double[] x = new double[out.size()];
        for (int i = 0; i < x.length; i++) x[i] = out.get(i).part().st[out.get(i).index()];
        x0 = x;
        return x;
    }

    private void ensureSolver() {
        if (net.version() != solvedVersion) {
            long t = System.nanoTime();
            solver.update();
            sim.factorizations += solver.stats().factorizations;
            sim.lastSolveMillis = (System.nanoTime() - t) / 1e6;
            solvedVersion = net.version();
        }
    }

    private double[] solve(double[] rhs) {
        long t = System.nanoTime();
        double[] z = new double[net.nvars()];
        solver.solve(rhs, z);
        sim.solves++;
        sim.lastSolveMillis = (System.nanoTime() - t) / 1e6;
        return z;
    }

    /** The canonical right-hand side with the states' drives at x (null: at x = 0). */
    private double[] rhs(double[] x) {
        if (rhsBase == null || rhsVersion != net.version()) {
            rhsBase = Assembly.rhs(net, 0, false);
            rhsVersion = net.version();
        }
        double[] rhs = rhsBase.clone();
        int[] rs = net.rowStart();
        for (int i = 0; i < states.size(); i++) {
            Part.StateDef s = states.get(i);
            if (s.node() < 0) continue;
            double a = s.part().alpha(s.index()), b = s.part().beta(s.index());
            rhs[rs[s.node()] + s.row()] = (x == null ? 0 : a * x[i]) + b;
        }
        return rhs;
    }

    /** The full solution for states x (in the order of {@link #states}). */
    double[] solveAt(double[] x) {
        ensureSolver();
        return solve(rhs(x));
    }

    /** The change of the solution when row `row` of a node's right-hand side rises by `by`, stored quantities held. */
    double[] response(int[] nodes, int row, double... by) {
        ensureSolver();
        double[] e = new double[net.rowCount()];
        for (int k = 0; k < nodes.length; k++) e[net.rowStart()[nodes[k]] + row] += by[k];
        return solve(e);
    }

    /** The node through which a junction leaks: its row 0 raised by R drives 1 A (1 L/s) into the junction. */
    int leakOf(int junction) {
        return net.other(potEdge[junction], junction);
    }

    /** Adds the leakage to earth in the solution z to {out of the earth, into the earth}, A. */
    void leakage(double[] z, double[] sum) {
        for (int k = 0; k < wires.size; k++) {
            int j = wires.get(k);
            if (!net.alive(j)) continue;
            double i = z[potVar(j)] / Part.LEAK_ELECTRIC;
            sum[i < 0 ? 0 : 1] += Math.abs(i);
        }
    }

    /** The AC island of a port (see {@link #computeAc}), or -1 if there is no AC. */
    int acRoot(Part p, int port) {
        int r = acJoin == null ? -1 : acJoin.root(p, port);
        return generators.containsKey(r) ? r : -1;
    }

    static View view(double[] z, double[] x) {
        return new View() {
            @Override
            public double v(int var) {
                return z[var];
            }

            @Override
            public double x(int slot) {
                return x[slot];
            }
        };
    }

    double margin(View v) {
        double m = Double.POSITIVE_INFINITY;
        for (LinkObj l : links) m = Math.min(m, l.margin(v));
        for (Part p : parts) m = Math.min(m, p.margin(v));
        return m;
    }

    // ------------------------------------------------------------------ settling
    /**
     * Brings pieces, limits and looks in line with the solution at time t (states as stored).
     * Returns true if a piece, a law or the network changed.
     */
    boolean settle(double t) {
        cacheT = Double.NaN;
        boolean any = false, topology = true;
        int rounds = Math.min(600, Math.max(200, 50 + 2 * (parts.size() + links.size())));
        for (int round = 0; round < rounds; round++) {
            if (topology) {
                computeAc(t);
                for (Part p : parts) if (!p.burnt) any |= p.acChanged();
                topology = false;
            }
            double[] x = collect();
            double[] z = solveAt(x);
            View v = view(z, x);
            boolean ch = fixPieces(v, round) || fixLeaks(v, round);
            if (ch) {
                any = true;
                continue;
            }
            for (ElectricParts.Probe m : meters) ch |= m.trips(v, t); // the quickest fuse of all
            if (!ch) for (Part p : parts) ch |= p.trips(v, t);
            if (!ch) for (Part p : parts) ch |= p.limits(v, t);
            if (!ch) ch = tear(v, t);
            if (ch) {
                any = topology = true;
                continue;
            }
            for (Part p : parts) {
                p.looks(v, t);
                p.sendLook(t);
            }
            lastZ = z;
            if (t == t0) {
                cacheT = t;
                cacheZ = z;
                cacheX = x;
            }
            return any;
        }
        LOG.log(System.Logger.Level.WARNING, "hytech grid {0}: pieces do not settle at t={1}", sim.world, t);
        double[] x = collect();
        lastZ = solveAt(x);
        return true;
    }

    private boolean fixLeaks(View v, int round) {
        boolean ch = false;
        for (Part p : parts) {
            if (!p.fixLeaks(v)) continue;
            if (round >= 20) return true;
            ch = true;
        }
        return ch;
    }

    /** Pipes above their burst pressure: only the worst one tears, then the island settles anew. */
    private boolean tear(View v, double t) {
        Part worst = null;
        double most = 1;
        for (Part p : parts) {
            double o = p.overPressure(v);
            if (o > most) {
                most = o;
                worst = p;
            }
        }
        if (worst == null) return false;
        worst.tear(v, t);
        return true;
    }

    /**
     * Switches the pieces that disagree with the solution: all at once in the first rounds, which
     * settles nearly every island in a few; then only the first one, in a fixed order; then only one,
     * found from a pseudo-random start, which leaves the circles that a fixed order can run in.
     */
    private boolean fixPieces(View v, int round) {
        int nl = links.size(), n = nl + parts.size();
        boolean one = round >= 20, ch = false;
        int from = round < 50 ? 0 : (int) Math.floorMod((round * 0x9E3779B97F4A7C15L) >>> 20, (long) n);
        for (int k = 0; k < n; k++) {
            int i = from + k < n ? from + k : from + k - n;
            Unit u = i < nl ? links.get(i) : parts.get(i - nl);
            if (!u.fixPieces(v)) continue;
            if (one) return true;
            ch = true;
        }
        return ch;
    }

    /**
     * The AC islands: electric ports joined by links and by conducting elements (transformers
     * included; rectifiers, inverters and diodes keep their sides apart) with a running AC source
     * among them. They depend on contacts and sources only, not on the solution.
     */
    void computeAc(double t) {
        boolean some = false;
        for (Part p : parts) some |= p instanceof ElectricLike e && !p.burnt && e.running();
        if (!some) {
            generators.clear();
            acJoin = null;
            for (Part p : parts) {
                p.ac = false;
                p.acRoot = -1;
                p.acSince = Double.NaN;
            }
            return;
        }
        Joiner j = new Joiner(parts);
        for (Part p : parts) {
            twins(p, j);
            if (!p.burnt) p.conduct(j);
        }
        for (LinkObj l : links) if (!l.water) j.join(l.a, l.pa, l.b, l.pb);
        acJoin = j;
        generators.clear();
        Set<Integer> acRoots = new HashSet<>();
        for (Part p : parts) {
            if (!(p instanceof ElectricLike e) || p.burnt || !e.running()) continue;
            int r = j.root(p, e.electricPort());
            if (r < 0) continue;
            acRoots.add(r);
            generators.computeIfAbsent(r, k -> new ArrayList<>()).add(p);
        }
        for (Part p : parts) {
            p.ac = false;
            p.acRoot = -1;
            for (int i = 0; i < p.ports.size(); i++) {
                if (p.ports.get(i).conductor().domain != Domain.ELECTRIC) continue;
                int r = j.root(p, i);
                if (acRoots.contains(r)) {
                    p.ac = true;
                    p.acRoot = r;
                    break;
                }
            }
            if (!p.ac) p.acSince = Double.NaN;
            else if (Double.isNaN(p.acSince)) p.acSince = t;
        }
    }

    /** The frequency of an AC island: that of its source with the largest |power|. */
    double frequency(int root, View v) {
        List<Part> gs = generators.get(root);
        if (gs == null) return 0;
        double best = -1, f = 0;
        for (Part g : gs) {
            ElectricLike e = (ElectricLike) g;
            double p = Math.abs(e.power(v)), fg = e.frequency(v);
            if (p > best || (p == best && fg > f)) {
                best = p;
                f = fg;
            }
        }
        return f;
    }

    /** A source that may make its island AC, as the AC islands see it. */
    interface ElectricLike {
        int electricPort();

        /** Whether it puts AC on its port now (a water turbine always does; a wind turbine only in the wind). */
        default boolean running() {
            return true;
        }

        double power(View v);

        double frequency(View v);
    }

    /** Union-find over the ports of the island's elements. */
    static final class Joiner {
        private final Map<Part, Integer> base = new HashMap<>();
        private final int[] up;

        Joiner(List<Part> parts) {
            int n = 0;
            for (Part p : parts) {
                base.put(p, n);
                n += p.ports.size();
            }
            up = new int[n];
            for (int i = 0; i < n; i++) up[i] = i;
        }

        private int find(int i) {
            while (up[i] != i) {
                up[i] = up[up[i]];
                i = up[i];
            }
            return i;
        }

        int root(Part p, int port) {
            Integer b = base.get(p);
            return b == null || port < 0 ? -1 : find(b + port);
        }

        void join(Part p, int i, int k) {
            join(p, i, p, k);
        }

        void join(Part p, int i, Part q, int k) {
            int a = root(p, i), b = root(q, k);
            if (a >= 0 && b >= 0 && a != b) up[a] = b;
        }
    }

    // ------------------------------------------------------------------ evolution
    /** Builds the closed form for the current pieces: one static solve per state, and one at x = 0. */
    void buildSegment() {
        collect();
        int n = states.size(), w = n + 1;
        ensureSolver();
        int[] rs = net.rowStart();
        double[] z0 = solve(rhs(null));
        IntList ml = new IntList();
        for (LinkObj l : links) l.monitor(ml);
        for (Part p : parts) p.monitor(ml);
        ml.sort();
        IntList uniq = new IntList(ml.size);
        for (int i = 0; i < ml.size; i++) if (i == 0 || ml.get(i) != ml.get(i - 1)) uniq.add(ml.get(i));
        int[] mon = uniq.toArray();
        int m = mon.length;
        double[] gen = new double[w * w], c0 = new double[m], cx = new double[m * n];
        for (int j = 0; j < n; j++) gen[j + n * w] = rate(states.get(j), z0);
        for (int k = 0; k < m; k++) c0[k] = z0[mon[k]];
        int rows = net.rowCount();
        for (int i = 0; i < n; i++) {
            Part.StateDef s = states.get(i);
            if (s.node() < 0) continue;
            double[] e = new double[rows];
            e[rs[s.node()] + s.row()] = 1;
            double[] zi = solve(e);
            double a = s.part().alpha(s.index());
            for (int j = 0; j < n; j++) gen[j + i * w] = a * rate(states.get(j), zi);
            for (int k = 0; k < m; k++) cx[k + i * m] = a * zi[mon[k]];
        }
        seg = new Segment(n, gen, mon, c0, cx, net.nvars());
        sim.segments++;
    }

    private static double rate(Part.StateDef s, double[] z) {
        double r = 0;
        for (int k = 0; k < s.vars().length; k++) r += s.coef()[k] * z[s.vars()[k]];
        return r;
    }

    /** States at time t from the closed form (no side effects). */
    double[] stateAt(double t) {
        if (seg == null || t <= t0) return x0.clone();
        if (nextX != null && t == next) return nextX.clone();
        return seg.at(x0, t - t0);
    }

    /** Moves the base time to t: the stored quantities take their closed-form values. */
    void rebase(double t) {
        if (t == t0) return;
        cacheT = Double.NaN;
        for (WaterParts.Boiler b : boilers) b.pass(t - t0);
        double[] x = stateAt(t);
        for (int i = 0; i < x.length && i < states.size(); i++) {
            Part.StateDef s = states.get(i);
            s.part().st[s.index()] = x[i];
        }
        x0 = x;
        t0 = t;
        nextX = null;
    }

    /** Settles at t (after edits), builds the segment if needed and finds the next event. */
    void plan(double t) {
        frozen = false; // an edit may have repaired what stopped it
        try {
            if (settle(t)) seg = null;
            if (seg == null) buildSegment();
            findNext(t);
        } catch (RuntimeException e) {
            freeze(e);
        }
    }

    /** The event at te: states from the closed form, timers, settle, a new segment if needed. */
    void event(double te) {
        try {
            if (te - lastEvent < 0.002) quick++;
            else quick = 0;
            lastEvent = te;
            if (quick > 100) {
                if (minTauUntil < te) LOG.log(System.Logger.Level.WARNING, "hytech grid {0}: events come too fast; slowing down", sim.world);
                minTauUntil = te + 1;
                quick = 0;
            }
            rebase(te);
            boolean changed = false;
            for (Part p : parts) changed |= p.timers(te);
            if (changed) seg = null;
            if (settle(te)) seg = null;
            if (seg == null) buildSegment();
            findNext(te);
        } catch (RuntimeException e) {
            freeze(e);
        }
    }

    void findNext(double t) {
        double timer = Double.POSITIVE_INFINITY;
        for (Part p : parts) timer = Math.min(timer, p.timer());
        timer = Math.max(timer, t);
        nextX = null;
        if (frozen || seg == null || seg.n == 0) {
            next = timer;
            return;
        }
        double horizon = Math.min(timer - t, Segment.HORIZON);
        if (horizon <= 0) {
            next = timer;
            return;
        }
        double minTau = t < minTauUntil ? 0.05 : 0;
        Segment.Hit h = seg.search(x0, horizon, minTau, this);
        if (h.found()) {
            next = t + h.tau();
            nextX = h.x();
        } else if (h.rest()) {
            next = timer;
        } else if (t + h.tau() < timer && h.tau() > 0) {
            next = t + h.tau();
            nextX = h.x();
        } else {
            next = timer;
        }
    }

    void freeze(RuntimeException e) {
        LOG.log(System.Logger.Level.ERROR, "hytech grid " + sim.world + ": island of " + parts.size()
                + " elements stopped", e);
        frozen = true;
        seg = null;
        cacheT = Double.NaN;
        next = Double.POSITIVE_INFINITY;
    }

    /** The full solution at time t (no side effects but a cache: queries of one tick solve once). */
    double[] solutionAt(double t, double[][] xOut) {
        if (frozen) {
            xOut[0] = stateAt(t);
            return lastZ;
        }
        if (t != cacheT) {
            cacheX = stateAt(t);
            cacheZ = solveAt(cacheX);
            cacheT = t;
        }
        xOut[0] = cacheX;
        return cacheZ;
    }
}
