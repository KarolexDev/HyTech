package com.karolex.hydrodynamics.solver.tests;

import java.util.SplittableRandom;

import com.karolex.hydrodynamics.solver.gen.Changes;
import com.karolex.hydrodynamics.solver.gen.Networks;
import com.karolex.hydrodynamics.solver.model.Laws.FixedPotential;
import com.karolex.hydrodynamics.solver.model.Laws.Junction;
import com.karolex.hydrodynamics.solver.model.Laws.Resistor;
import com.karolex.hydrodynamics.solver.model.Laws.Capacitor;
import com.karolex.hydrodynamics.solver.model.Network;
import com.karolex.hydrodynamics.solver.model.SingularNetwork;
import com.karolex.hydrodynamics.solver.regions.Tree;
import com.karolex.hydrodynamics.solver.solve.DenseRef;
import com.karolex.hydrodynamics.solver.solve.Method;
import com.karolex.hydrodynamics.solver.solve.Point;
import com.karolex.hydrodynamics.solver.solve.Solver;

/** Every method against the dense reference, after every kind of change, at DC and at 50 Hz. */
public final class SolverTest {
    private SolverTest() {
    }

    static final Method[] METHODS = {Method.LU, Method.PATCHED, Method.REGIONS, Method.PATCHED_REGIONS, Method.KRYLOV_LU,
            Method.KRYLOV_ILUT};

    static double relError(double[] x, double[] ref, Network net) {
        double d = 0, m = 0;
        for (int v = 0; v < net.nvars(); v++) {
            if (!net.varAlive(v)) continue;
            int w = x.length / Math.max(1, net.nvars());
            for (int k = 0; k < w; k++) {
                double r = ref[v * w + k];
                if (Double.isNaN(r)) continue;
                m = Math.max(m, Math.abs(r));
                double diff = Math.abs(x[v * w + k] - r);
                if (Double.isNaN(diff)) return Double.POSITIVE_INFINITY;
                d = Math.max(d, diff);
            }
        }
        return m == 0 ? d : d / m;
    }

    static double tolerance(Method m) {
        return m == Method.KRYLOV_LU || m == Method.KRYLOV_ILUT ? 1e-8 : 1e-9;
    }

    static void run(String kind, Networks.Options o, Method m, Point p, int rounds, int leaf) {
        long t0 = System.nanoTime();
        runTimed(kind, o, m, p, rounds, leaf);
        if (System.getenv("VERBOSE") != null)
            System.out.printf("        %-12s %-18s %-22s %8.0f ms%n", kind, m.label, p, (System.nanoTime() - t0) / 1e6);
    }

    static void runTimed(String kind, Networks.Options o, Method m, Point p, int rounds, int leaf) {
        Networks.Built b = Networks.make(kind, Networks.small(kind), o);
        Network net = b.net;
        Tree tree = Tree.bisect(net, leaf);
        Solver s = m.create(net, tree, p);
        DenseRef ref = new DenseRef(net, p);
        String what = kind + " " + m.label + " " + p;
        T.small(relError(s.values(), ref.values(), net), tolerance(m), what + " at the start");
        Changes ch = new Changes(b, 1);
        double[] out = new double[4], outRef = new double[4];
        SplittableRandom pick = new SplittableRandom(3);
        for (int r = 0; r < rounds; r++) {
            for (String c : Changes.KINDS) {
                ch.apply(c);
                s.update();
                ref.update();
                // read a few edges first (lazy methods recover only their paths)
                for (int t = 0; t < 5; t++) {
                    int e = pick.nextInt(net.edgeIds());
                    if (!net.edgeAlive(e)) continue;
                    s.read(e, out);
                    ref.read(e, outRef);
                    int w = p.complex() ? 2 : 1;
                    double scale = 1e-300;
                    for (double v : ref.values()) if (!Double.isNaN(v)) scale = Math.max(scale, Math.abs(v));
                    for (int k = 0; k < 2 * w; k++)
                        T.small(Math.abs(out[k] - outRef[k]) / scale, tolerance(m), what + " read after " + c + " (round " + r + ")");
                }
                T.small(relError(s.values(), ref.values(), net), tolerance(m), what + " after " + c + " (round " + r + ")");
            }
        }
        // another right-hand side
        int w = p.complex() ? 2 : 1;
        double[] rhs = new double[net.rowCount() * w];
        SplittableRandom rr = new SplittableRandom(5);
        for (int i = 0; i < rhs.length; i++) rhs[i] = rr.nextDouble() - 0.5;
        double[] x = new double[net.nvars() * w], xr = new double[net.nvars() * w];
        s.solve(rhs, x);
        ref.solve(rhs, xr);
        T.small(relError(x, xr, net), tolerance(m), what + " solve(rhs)");
        s.close();
        ref.close();
    }

    static void all(String kind, Networks.Options o) {
        for (Method m : METHODS) {
            Point dc = Point.DC, ac = Point.harmonic(1, Networks.OMEGA);
            run(kind, o, m, dc, 3, 8);
            run(kind, o, m, ac, 3, 8);
        }
    }

    public static void testRing() {
        all("ring", new Networks.Options());
    }

    public static void testRadial() {
        all("radial", new Networks.Options());
    }

    public static void testMeshed() {
        all("meshed", new Networks.Options());
    }

    public static void testSmallWorld() {
        all("small_world", new Networks.Options());
    }

    public static void testClustered() {
        all("clustered", new Networks.Options());
    }

    public static void testLocal() {
        all("local", new Networks.Options());
    }

    public static void testDense() {
        all("dense", new Networks.Options());
    }

    public static void testMixed() {
        all("mixed", new Networks.Options());
    }

    public static void testMixedAsInPython() {
        all("mixed", new Networks.Options().extras(false));
    }

    public static void testHydraulic() {
        all("hydraulic", new Networks.Options());
    }

    public static void testNonlinearVariants() {
        all("meshed", new Networks.Options().share(0.5));
        all("mixed", new Networks.Options().share(0.3));
    }

    /** Many changes: the patched methods factorize again (beyond 32 rows), and go on correctly. */
    public static void testManyChanges() {
        for (Method m : METHODS) run("meshed", new Networks.Options(), m, Point.DC, 12, 8);
        for (Method m : METHODS) run("mixed", new Networks.Options(), m, Point.harmonic(1, Networks.OMEGA), 12, 8);
    }

    /** Real and complex kernels agree on a real problem. */
    public static void testRealAndComplexAgree() {
        for (Method m : METHODS) {
            Networks.Built b = Networks.make("mixed", Networks.small("mixed"));
            Tree tree = Tree.bisect(b.net, 8);
            Solver real = m.create(b.net, tree, new Point(-3, 0, 0));
            Solver cplx = m.create(b.net, tree, new Point(-3, 1e-300, 0));
            T.check(!real.complex() && cplx.complex(), "kernels");
            double[] xr = real.values(), xc = cplx.values();
            double d = 0, s = 0;
            for (int v = 0; v < b.net.nvars(); v++) {
                if (Double.isNaN(xr[v])) continue;
                d = Math.max(d, Math.abs(xr[v] - xc[2 * v]) + Math.abs(xc[2 * v + 1]));
                s = Math.max(s, Math.abs(xr[v]));
            }
            T.small(d / s, 1e-9, m.label + ": real vs complex");
        }
    }

    /** A floating part (a junction with only a capacitor at DC) has no unique static state. */
    public static void testSingularIsRefused() {
        for (Method m : METHODS) {
            Network net = new Network();
            int a = net.addNode(new FixedPotential(1), 0, 0);
            int j = net.addNode(new Junction(), 1, 0);
            int r = net.addNode(new Resistor(1), 0.5, 0);
            net.connect(a, r);
            net.connect(r, j);
            int k = net.addNode(new Junction(), 3, 0);
            int c = net.addNode(new Capacitor(1), 2, 0);
            net.connect(j, c);
            net.connect(c, k);
            int c2 = net.addNode(new Capacitor(1), 4, 0);
            int g = net.addNode(new FixedPotential(0), 5, 0);
            net.connect(k, c2);
            net.connect(c2, g);
            Tree tree = Tree.bisect(net, 2);
            T.raises(SingularNetwork.class, () -> m.create(net, tree, Point.DC), m.label + " at DC");
        }
    }
}
