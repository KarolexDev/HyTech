package com.karolex.hydrodynamics.solver.tests;

import java.util.SplittableRandom;

import com.karolex.hydrodynamics.solver.full.Balance;
import com.karolex.hydrodynamics.solver.full.Modes;
import com.karolex.hydrodynamics.solver.full.Picture;
import com.karolex.hydrodynamics.solver.gen.Changes;
import com.karolex.hydrodynamics.solver.gen.Networks;
import com.karolex.hydrodynamics.solver.model.Assembly;
import com.karolex.hydrodynamics.solver.model.Drive;
import com.karolex.hydrodynamics.solver.model.Laws.Capacitor;
import com.karolex.hydrodynamics.solver.model.Laws.FixedPotential;
import com.karolex.hydrodynamics.solver.model.Laws.Inductor;
import com.karolex.hydrodynamics.solver.model.Laws.Junction;
import com.karolex.hydrodynamics.solver.model.Laws.Resistor;
import com.karolex.hydrodynamics.solver.model.Network;
import com.karolex.hydrodynamics.solver.model.Nonlinear.Diode;
import com.karolex.hydrodynamics.solver.model.Nonlinear.Varistor;
import com.karolex.hydrodynamics.solver.regions.Tree;
import com.karolex.hydrodynamics.solver.solve.DenseRef;
import com.karolex.hydrodynamics.solver.solve.Method;
import com.karolex.hydrodynamics.solver.solve.Point;

/** The full picture: modes, harmonics, harmonic balance. */
public final class FullTest {
    private FullTest() {
    }

    static Picture.Options opts() {
        return new Picture.Options();
    }

    /** RC charged to 1, the source steps to 2 at t0: U = 2 - e^{-(t - t0)/RC}. */
    public static void testRcStep() {
        double R = 2, C = 0.5, t0 = 0.3;
        Network net = new Network();
        int s = net.addNode(new FixedPotential(1), 0, 0);
        int r = net.addNode(new Resistor(R), 1, 0);
        int j = net.addNode(new Junction(), 2, 0);
        int c = net.addNode(new Capacitor(C), 3, 0);
        int g = net.addNode(new FixedPotential(0), 4, 0);
        net.connect(s, r);
        int e = net.connect(r, j);
        net.connect(j, c);
        net.connect(c, g);
        for (Method m : SolverTest.METHODS) {
            Network n2 = net;
            Tree tree = Tree.bisect(n2, 2);
            Picture p = new Picture(n2, tree, m, opts());
            p.beforeChange(t0);
            n2.setLaw(s, new FixedPotential(2));
            p.update(t0);
            T.check(p.modes().count() == 1, m.label + ": one mode, not " + p.modes().count());
            T.near(p.modes().pole[0], -1 / (R * C), 1e-9, m.label + ": pole");
            for (double t : new double[]{t0, t0 + 0.1, t0 + 1, t0 + 3}) {
                double u = p.valuesAt(t)[n2.varU(e)];
                T.near(u, 2 - Math.exp(-(t - t0) / (R * C)), 1e-9, m.label + ": U at " + t);
            }
            p.close();
            n2.setLaw(s, new FixedPotential(1));
            net.removeListener(tree);
        }
    }

    /** Series RLC switched onto a DC source: i = E / (L wd) e^{-a t} sin(wd t). */
    public static void testRlcStep() {
        double R = 1, L = 0.1, C = 0.01, E = 3;
        Network net = new Network();
        int s = net.addNode(new FixedPotential(0), 0, 0);
        int r = net.addNode(new Resistor(R), 1, 0);
        int l = net.addNode(new Inductor(L), 2, 0);
        int c = net.addNode(new Capacitor(C), 3, 0);
        int g = net.addNode(new FixedPotential(0), 4, 0);
        int e = net.connect(s, r);
        int j1 = net.addNode(new Junction(), 1.5, 0), j2 = net.addNode(new Junction(), 2.5, 0);
        net.connect(r, j1);
        net.connect(j1, l);
        net.connect(l, j2);
        net.connect(j2, c);
        net.connect(c, g);
        Tree tree = Tree.bisect(net, 3);
        Picture p = new Picture(net, tree, Method.PATCHED_REGIONS, opts());
        p.beforeChange(0);
        net.setLaw(s, new FixedPotential(E));
        p.update(0);
        T.check(p.modes().count() == 2, "two modes (a conjugate pair), not " + p.modes().count());
        double a = R / (2 * L), wd = Math.sqrt(1 / (L * C) - a * a);
        for (double t : new double[]{0.001, 0.01, 0.03, 0.1}) {
            double i = p.valuesAt(t)[net.varI(e)];
            // I of edge s->r enters r: the current from the source
            T.near(i, E / (L * wd) * Math.exp(-a * t) * Math.sin(wd * t), 1e-9, "i at " + t);
        }
    }

    /**
     * With the whole Krylov space, the modes reproduce X(s) = A(s)^-1 A1 dz0 at any s (in networks
     * where no state is tied algebraically, so that X(s) has no polynomial part: impulses at t0).
     */
    public static void testFullKrylovReproducesTransform() {
        transform(Networks.make("mixed", new int[]{4, 1}, new Networks.Options().extras(false)));
        transform(Networks.make("meshed", new int[]{5}));
        transform(Networks.make("ring", new int[]{20}));
    }

    static void transform(Networks.Built b) {
        Network net = b.net;
        Tree tree = Tree.bisect(net, 8);
        Assembly asm = new Assembly(net);
        DenseRef dc = new DenseRef(net, Point.DC);
        double[] dz = new double[asm.n];
        SplittableRandom rng = new SplittableRandom(4);
        for (int j = 0; j < asm.n; j++) if (asm.a1.ptr[j + 1] > asm.a1.ptr[j]) dz[j] = rng.nextDouble() - 0.5;
        Modes m = Modes.compute(asm, dc, dz, 0, asm.n, 0, 1);
        double[] a1dz = new double[asm.n];
        asm.a1.mul(dz, a1dz, 1);
        for (double[] s : new double[][]{{-5, 1e-200}, {0, 314.159}, {-100, 2000}, {3, -50}}) {
            DenseRef at = new DenseRef(net, new Point(s[0], s[1], 0));
            double[] rhs = new double[2 * asm.n];
            for (int i = 0; i < asm.n; i++) rhs[2 * i] = a1dz[i];
            double[] x = new double[2 * net.nvars()];
            at.solve(rhs, x);
            double[] X = m.transform(s[0], s[1]);
            double d = 0, sc = 0;
            for (int c = 0; c < asm.n; c++) {
                int v = asm.colVar[c];
                d = Math.max(d, Math.hypot(X[2 * c] - x[2 * v], X[2 * c + 1] - x[2 * v + 1]));
                sc = Math.max(sc, Math.hypot(x[2 * v], x[2 * v + 1]));
            }
            T.small(d / sc, 1e-7, "X(s) at s = " + s[0] + " + " + s[1] + "i (" + m.count() + " modes, " + m.steps + " steps)");
            at.close();
        }
        net.removeListener(tree);
    }

    /** The full picture after a change matches fine time steps (Richardson-extrapolated backward Euler). */
    public static void testTransientMatchesTimeSteps() {
        Networks.Built b = Networks.make("mixed", new int[]{4, 1});
        Network net = b.net;
        Tree tree = Tree.bisect(net, 8);
        Picture.Options o = opts();
        o.arnoldi = 400;            // the whole Krylov space: exact modes
        o.threshold = 0;
        Picture p = new Picture(net, tree, Method.PATCHED_REGIONS, o);
        double t0 = 0.0013;
        Assembly asm0 = new Assembly(net);
        double[] z0 = new double[asm0.n];
        for (int c = 0; c < asm0.n; c++) z0[c] = p.forcedAt(asm0.colVar[c], t0);
        p.beforeChange(t0);
        // a value change and a source change: the variables stay the same
        int d = b.devices.get(0);
        net.setLaw(d, net.law(d).scaled(0.25));
        int src = b.sources.get(0);
        net.setLaw(src, net.law(src).scaled(1.3));
        p.update(t0);
        T.check(p.modes().count() > 4, "modes: " + p.modes().count());
        TimeStep ts = new TimeStep(net, o.omega, 7);
        double scale = 0;
        for (int c = 0; c < asm0.n; c++) scale = Math.max(scale, Math.abs(p.forcedAt(asm0.colVar[c], t0)));
        double t1 = t0 + 0.004;
        double[] z1 = ts.runRichardson(z0, t0, t1, 4000);
        double[] x = p.valuesAt(t1);
        double err = 0;
        for (int c = 0; c < asm0.n; c++) err = Math.max(err, Math.abs(x[ts.asm.colVar[c]] - z1[c]));
        T.small(err / scale, 1e-4, "transient vs time steps at t0 + 4 ms");
    }

    /** All methods give the same picture after changes (linear mixed network). */
    public static void testMethodsAgreeOnThePicture() {
        double[] ref = null;
        Picture.Options o = opts();
        o.threshold = 0;
        for (Method m : SolverTest.METHODS) {
            Networks.Built b = Networks.make("mixed", Networks.small("mixed"));
            Tree tree = Tree.bisect(b.net, 8);
            Picture p = new Picture(b.net, tree, m, o);
            Changes ch = new Changes(b, 9);
            double t = 0;
            for (String k : Changes.KINDS) {
                t += 0.002;
                p.beforeChange(t);
                ch.apply(k);
                p.update(t);
            }
            double[] x = p.valuesAt(t + 0.0005);
            if (ref == null) {
                ref = x;
            } else {
                double d = 0, s = 0;
                for (int v = 0; v < x.length; v++) {
                    if (Double.isNaN(ref[v])) continue;
                    d = Math.max(d, Math.abs(x[v] - ref[v]));
                    s = Math.max(s, Math.abs(ref[v]));
                }
                T.small(d / s, 1e-6, m.label + " against " + SolverTest.METHODS[0].label);
            }
            p.close();
        }
    }

    // ------------------------------------------------------------------ nonlinear
    /** Newton at DC: a diode behind a resistor, against the scalar root. */
    public static void testDiodeAtDc() {
        double E = 1, R = 100, Is = 1e-6, Vt = 0.05;
        Network net = new Network();
        int s = net.addNode(new FixedPotential(E), 0, 0);
        int r = net.addNode(new Resistor(R), 1, 0);
        int d = net.addNode(new Diode(Is, Vt, 10), 2, 0);
        int g = net.addNode(new FixedPotential(0), 3, 0);
        net.connect(s, r);
        net.connect(r, d);
        int e = net.connect(d, g);
        Tree tree = Tree.bisect(net, 2);
        Picture.Options o = opts();
        o.K = 0;
        Picture p = new Picture(net, tree, Method.LU, o);
        T.check(p.balance().converged, "converged");
        double lo = 0, hi = E;
        for (int i = 0; i < 200; i++) {
            double v = (lo + hi) / 2;
            if ((E - v) / R > Is * Math.expm1(v / Vt)) lo = v;
            else hi = v;
        }
        double i = (E - lo) / R;
        // the current of edge d->g is the diode current
        T.near(p.forcedAt(net.varI(e), 0), i, 1e-12, "diode current");
    }

    /** A cubic varistor at a pure cosine voltage: I_3 = G3 V^3 / 4, I_1 = G1 V + 3 G3 V^3 / 4. */
    public static void testVaristorThirdHarmonic() {
        double V = 2, G1 = 0.01, G3 = 0.03;
        Network net = new Network();
        int s = net.addNode(new FixedPotential(new Drive(0).with(1, V, 0)), 0, 0);
        int vr = net.addNode(new Varistor(G1, G3), 1, 0);
        int g = net.addNode(new FixedPotential(0), 2, 0);
        int e = net.connect(s, vr);
        net.connect(vr, g);
        Tree tree = Tree.bisect(net, 2);
        for (Method m : SolverTest.METHODS) {
            Picture.Options o = opts();
            o.K = 5;
            Picture p = new Picture(net, tree, m, o);
            Balance bal = p.balance();
            T.check(bal.converged, m.label + " converged");
            T.near(bal.value(net.varI(e), 1, 0), G1 * V + 0.75 * G3 * V * V * V, 1e-10, m.label + ": I_1");
            T.near(bal.value(net.varI(e), 3, 0), 0.25 * G3 * V * V * V, 1e-10, m.label + ": I_3");
            T.small(bal.value(net.varI(e), 5, 0), 1e-10, m.label + ": I_5");
            T.small(bal.value(net.varI(e), 2, 0), 1e-10, m.label + ": I_2");
            p.close();
        }
    }

    /** A half-wave rectifier with RC smoothing: the harmonic balance against time steps to the periodic state. */
    public static void testRectifierMatchesTimeSteps() {
        Network net = new Network();
        int s = net.addNode(new FixedPotential(new Drive(0).with(1, 5, 0)), 0, 0);
        int r = net.addNode(new Resistor(1), 1, 0);
        int d = net.addNode(new Diode(1e-6, 0.05, 10), 2, 0);
        int j = net.addNode(new Junction(), 3, 0);
        int rl = net.addNode(new Resistor(100), 4, 0), g1 = net.addNode(new FixedPotential(0), 5, 0);
        int cl = net.addNode(new Capacitor(2e-4), 4, 1), g2 = net.addNode(new FixedPotential(0), 5, 1);
        net.connect(s, r);
        net.connect(r, d);
        net.connect(d, j);
        int e = net.connect(j, rl);
        net.connect(rl, g1);
        net.connect(j, cl);
        net.connect(cl, g2);
        Tree tree = Tree.bisect(net, 3);
        Picture.Options o = opts();
        o.K = 31;
        Picture p = new Picture(net, tree, Method.PATCHED_REGIONS, o);
        T.check(p.balance().converged, "converged: " + p.balance().residual);
        // time steps over many periods (tau = 20 ms), then one period averaged
        TimeStep ts = new TimeStep(net, o.omega, 1);
        double T0 = 2 * Math.PI / o.omega;
        double[] z = new double[ts.n];
        z = ts.run(z, 0, 30 * T0, 30 * 2000);
        int col = ts.asm.varCol[net.varU(e)];
        double mean = 0;
        int steps = 2000;
        double[] zz = z;
        for (int k = 0; k < steps; k++) {
            zz = ts.run(zz, 30 * T0 + k * T0 / steps, 30 * T0 + (k + 1) * T0 / steps, 1);
            mean += zz[col] / steps;
        }
        double hb = p.balance().value(net.varU(e), 0, 0);
        T.near(hb, mean, 0.01 * Math.abs(mean), "DC part of the load voltage (HB " + hb + ", steps " + mean + ")");
        p.close();
    }

    /** The matrix-free Jacobian matches central differences of the residual. */
    public static void testJacobianMatchesDifferences() {
        Networks.Built b = Networks.make("meshed", Networks.small("meshed"), new Networks.Options().share(1));
        Tree tree = Tree.bisect(b.net, 8);
        Picture.Options o = opts();
        o.K = 3;
        Picture p = new Picture(b.net, tree, Method.LU, o);
        Balance bal = p.balance();
        double[] u = bal.solution();
        SplittableRandom rng = new SplittableRandom(8);
        for (int i = 0; i < u.length; i++) u[i] += 0.3 * (rng.nextDouble() - 0.5);
        double[] dx = new double[u.length];
        for (int i = 0; i < u.length; i++) dx[i] = rng.nextDouble() - 0.5;
        double[] F = new double[u.length], Fp = new double[u.length], Fm = new double[u.length], J = new double[u.length];
        double h = 1e-6;
        double[] up = u.clone(), um = u.clone();
        for (int i = 0; i < u.length; i++) {
            up[i] += h * dx[i];
            um[i] -= h * dx[i];
        }
        bal.residual(up, Fp);
        bal.residual(um, Fm);
        bal.residual(u, F);
        bal.jacobian(dx, J);
        double d = 0, s = 0;
        for (int i = 0; i < u.length; i++) {
            double fd = (Fp[i] - Fm[i]) / (2 * h);
            d = Math.max(d, Math.abs(fd - J[i]));
            s = Math.max(s, Math.abs(fd));
        }
        T.small(d / s, 1e-6, "J dx against differences");
        p.close();
    }

    /** Every method converges to the same state on nonlinear variants of every kind. */
    public static void testMethodsAgreeOnNonlinearVariants() {
        for (String kind : Networks.KINDS) {
            double[] ref = null;
            for (Method m : SolverTest.METHODS) {
                Networks.Built b = Networks.make(kind, Networks.small(kind), new Networks.Options().share(0.3));
                Tree tree = Tree.bisect(b.net, 8);
                Picture.Options o = opts();
                o.K = 3;
                Picture p = new Picture(b.net, tree, m, o);
                T.check(p.balance().converged, kind + " " + m.label + ": not converged (" + p.balance().residual + ")");
                Changes ch = new Changes(b, 2);
                double t = 0;
                for (String k : Changes.KINDS) {
                    t += 0.003;
                    p.beforeChange(t);
                    ch.apply(k);
                    Picture.Times tm = p.update(t);
                    T.check(tm.converged, kind + " " + m.label + " after " + k + ": not converged (" + tm.residual + ")");
                }
                double[] x = p.valuesAt(t + 0.001);
                if (ref == null) {
                    ref = x;
                } else {
                    double d = 0, s = 0;
                    for (int v = 0; v < x.length; v++) {
                        if (Double.isNaN(ref[v])) continue;
                        d = Math.max(d, Math.abs(x[v] - ref[v]));
                        s = Math.max(s, Math.abs(ref[v]));
                    }
                    T.small(d / s, 1e-6, kind + ": " + m.label + " against " + SolverTest.METHODS[0].label);
                }
                p.close();
            }
        }
    }
}
