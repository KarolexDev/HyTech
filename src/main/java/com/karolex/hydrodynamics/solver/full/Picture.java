package com.karolex.hydrodynamics.solver.full;

import java.util.Arrays;

import com.karolex.hydrodynamics.solver.model.Assembly;
import com.karolex.hydrodynamics.solver.model.Network;
import com.karolex.hydrodynamics.solver.regions.Tree;
import com.karolex.hydrodynamics.solver.solve.Method;
import com.karolex.hydrodynamics.solver.solve.Point;
import com.karolex.hydrodynamics.solver.solve.Solver;

/**
 * The full picture (theory, Section 2): the forced part over DC and the Fourier harmonics, plus the
 * Laplace modes that lead from the state before the latest change to the new forced state.
 *
 *     z(t) = Z_0 + Re sum_h Z_h e^{i h w t} + Re sum_j c_j v_j e^{p_j (t - t0)}
 *
 * Linear networks: one solver instance per harmonic in use (DC and the drives' harmonics), each
 * with the chosen method. With nonlinear laws: instances for harmonics 0..K, which precondition the
 * harmonic balance ({@link Balance}). The modes come from Arnoldi on the DC instance
 * ({@link Modes}), with the nonlinear laws at their averaged slopes.
 *
 * Use: {@link #beforeChange(double)} at t0, edit the network, then {@link #update(double)}.
 */
public final class Picture {
    /** Settings. */
    public static final class Options {
        public double omega = 2 * Math.PI * 50;
        /** harmonics of a linear network (besides DC); null: those the drives use */
        public int[] harmonics;
        /** harmonics 0..K of the balance, for networks with nonlinear laws */
        public int K = 7;
        public int arnoldi = 20;
        /** modes below threshold x (largest forced value) are dropped */
        public double threshold = 1e-6;
        public Balance.Refresh refresh = Balance.Refresh.ADAPTIVE;
        public double tol = 1e-10;
    }

    /** The work of one update, by part (nanoseconds). */
    public static final class Times {
        public long dc, harmonics, newton, refresh, modes, total;
        public int newtonSteps, gmres, refreshes, modeCount, arnoldi;
        public double residual;
        public boolean converged = true;
    }

    final Network net;
    final Options o;
    public final boolean nonlinear;
    final int[] harm;                // harmonics >= 1 with an instance
    final Solver[] inst;             // by harmonic (null where none)
    final Balance balance;
    private Assembly asm;
    private Modes modes;
    private double[][] forced;       // by harmonic: complex values by variable id (DC: imaginary 0)
    private double[] before;         // z(t0-) of the state variables, by variable id (NaN: none)
    private boolean[] state = new boolean[0];
    private double[] lastDz;

    public Picture(Network net, Tree tree, Method method, Options o) {
        this.net = net;
        this.o = o;
        boolean nl = false;
        int highest = 0;
        for (int v = 0; v < net.nodeIds(); v++) {
            if (!net.alive(v)) continue;
            if (net.law(v) instanceof com.karolex.hydrodynamics.solver.model.NonlinearLaw) nl = true;
            highest = Math.max(highest, highestHarmonic(net, v));
        }
        nonlinear = nl;
        if (nl) {
            harm = new int[o.K];
            for (int h = 1; h <= o.K; h++) harm[h - 1] = h;
        } else if (o.harmonics != null) {
            harm = o.harmonics.clone();
        } else {
            harm = usedHarmonics(net);
        }
        int maxH = 0;
        for (int h : harm) maxH = Math.max(maxH, h);
        inst = new Solver[maxH + 1];
        inst[0] = method.create(net, tree, Point.DC);
        for (int h : harm) inst[h] = method.create(net, tree, Point.harmonic(h, o.omega));
        if (nl) {
            balance = new Balance(net, inst, o.omega, o.K);
            balance.policy = o.refresh;
            balance.tol = o.tol;
            balance.solve();
        } else {
            balance = null;
        }
        asm = new Assembly(net);
        readForced();
        modes = Modes.none(asm, Double.NEGATIVE_INFINITY);
        markStates();
    }

    static int highestHarmonic(Network net, int v) {
        com.karolex.hydrodynamics.solver.model.Law l = net.law(v);
        if (l instanceof com.karolex.hydrodynamics.solver.model.Laws.FixedPotential f) return f.E.highest();
        if (l instanceof com.karolex.hydrodynamics.solver.model.Laws.Source s) return s.J.highest();
        return 0;
    }

    static int[] usedHarmonics(Network net) {
        java.util.TreeSet<Integer> hs = new java.util.TreeSet<>();
        for (int v = 0; v < net.nodeIds(); v++) {
            if (!net.alive(v)) continue;
            com.karolex.hydrodynamics.solver.model.Law l = net.law(v);
            com.karolex.hydrodynamics.solver.model.Drive d = l instanceof com.karolex.hydrodynamics.solver.model.Laws.FixedPotential f ? f.E
                    : l instanceof com.karolex.hydrodynamics.solver.model.Laws.Source s ? s.J : null;
            if (d == null) continue;
            for (int h = 1; h <= d.highest(); h++) if (d.re(h) != 0 || d.im(h) != 0) hs.add(h);
        }
        return hs.stream().mapToInt(Integer::intValue).toArray();
    }

    private void markStates() {
        state = new boolean[net.nvars()];
        for (int j = 0; j < asm.n; j++) if (asm.a1.ptr[j + 1] > asm.a1.ptr[j]) state[asm.colVar[j]] = true;
    }

    private void readForced() {
        int nv = net.nvars();
        int maxH = nonlinear ? o.K : inst.length - 1;
        forced = new double[maxH + 1][];
        for (int h = 0; h <= maxH; h++) {
            if (!nonlinear && inst[h] == null) continue;
            double[] f = new double[2 * nv];
            if (nonlinear) {
                for (int v = 0; v < nv; v++) {
                    f[2 * v] = balance.value(v, h, 0);
                    f[2 * v + 1] = balance.value(v, h, 1);
                }
            } else {
                double[] x = inst[h].values();
                for (int v = 0; v < nv; v++) {
                    if (h == 0) {
                        f[2 * v] = x[v];
                    } else {
                        f[2 * v] = x[2 * v];
                        f[2 * v + 1] = x[2 * v + 1];
                    }
                }
            }
            forced[h] = f;
        }
    }

    /** The forced value of a variable at time t (NaN if not in use). */
    public double forcedAt(int var, double t) {
        double v = 0;
        for (int h = 0; h < forced.length; h++) {
            if (forced[h] == null) continue;
            if (2 * var + 1 >= forced[h].length) return Double.NaN;
            double a = forced[h][2 * var], b = forced[h][2 * var + 1];
            v += h == 0 ? a : a * Math.cos(h * o.omega * t) - b * Math.sin(h * o.omega * t);
        }
        return v;
    }

    /** All values at time t, by variable id. */
    public double[] valuesAt(double t) {
        int nv = net.nvars();
        double[] out = new double[nv];
        for (int v = 0; v < nv; v++) out[v] = net.varAlive(v) ? forcedAt(v, t) : Double.NaN;
        modes.addAt(t, out);
        return out;
    }

    /** Records the state variables just before a change at t0. */
    public void beforeChange(double t0) {
        int nv = net.nvars();
        before = new double[nv];
        Arrays.fill(before, Double.NaN);
        double[] x = new double[nv];
        for (int v = 0; v < nv; v++) if (v < state.length && state[v]) x[v] = forcedAt(v, t0);
        modes.addAt(t0, x);
        for (int v = 0; v < nv; v++) if (v < state.length && state[v]) before[v] = x[v];
    }

    /** Brings the picture up to date after the edits of a change at t0. */
    public Times update(double t0) {
        Times t = new Times();
        long a = System.nanoTime();
        inst[0].update();
        long b = System.nanoTime();
        for (int h = 1; h < inst.length; h++) if (inst[h] != null) inst[h].update();
        long c = System.nanoTime();
        t.dc = b - a;
        t.harmonics = c - b;
        if (nonlinear) {
            balance.solve();
            long d = System.nanoTime();
            t.refresh = balance.refreshNanos;
            t.newton = d - c - t.refresh;
            t.newtonSteps = balance.newton;
            t.gmres = balance.iterations;
            t.refreshes = balance.refreshes;
            t.residual = balance.residual;
            t.converged = balance.converged;
            c = d;
        }
        // reading every forced value counts with the forced part
        long r0 = System.nanoTime();
        readForced();
        long r1 = System.nanoTime();
        if (nonlinear) t.newton += r1 - r0;
        else t.harmonics += r1 - r0;
        // the mismatch of the state variables, then the modes
        asm = new Assembly(net);
        markStates();
        double[] dz = new double[asm.n];
        double scale = 0;
        for (double[] f : forced) if (f != null) for (double v : f) if (!Double.isNaN(v)) scale = Math.max(scale, Math.abs(v));
        for (int j = 0; j < asm.n; j++) {
            int v = asm.colVar[j];
            if (!state[v]) continue;
            double old = before != null && v < before.length && !Double.isNaN(before[v]) ? before[v] : 0;
            dz[j] = old - forcedAt(v, t0);
        }
        lastDz = dz;
        modes = Modes.compute(asm, inst[0], dz, t0, o.arnoldi, o.threshold, Math.max(scale, 1e-300));
        long e = System.nanoTime();
        t.modes = e - r1;
        t.modeCount = modes.count();
        t.arnoldi = modes.steps;
        t.total = e - a;
        before = null;
        return t;
    }

    /** The mismatch of the state variables at the last change (column order of {@link #assembly()}). */
    public double[] mismatch() {
        return lastDz;
    }

    public Assembly assembly() {
        return asm;
    }

    public Modes modes() {
        return modes;
    }

    public Solver instance(int h) {
        return h < inst.length ? inst[h] : null;
    }

    public Balance balance() {
        return balance;
    }

    public int[] harmonics() {
        return harm.clone();
    }

    public void close() {
        for (Solver s : inst) if (s != null) s.close();
    }
}
