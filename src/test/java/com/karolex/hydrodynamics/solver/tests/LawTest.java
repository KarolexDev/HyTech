package com.karolex.hydrodynamics.solver.tests;

import java.util.SplittableRandom;

import com.karolex.hydrodynamics.solver.model.Law;
import com.karolex.hydrodynamics.solver.model.Laws.CoupledInductors;
import com.karolex.hydrodynamics.solver.model.Laws.FixedPotential;
import com.karolex.hydrodynamics.solver.model.Laws.Gyrator;
import com.karolex.hydrodynamics.solver.model.Laws.Junction;
import com.karolex.hydrodynamics.solver.model.Laws.Resistor;
import com.karolex.hydrodynamics.solver.model.Laws.Transformer;
import com.karolex.hydrodynamics.solver.model.Laws.VCCS;
import com.karolex.hydrodynamics.solver.model.Laws.VCVS;
import com.karolex.hydrodynamics.solver.model.Network;
import com.karolex.hydrodynamics.solver.model.NonlinearLaw;
import com.karolex.hydrodynamics.solver.model.Nonlinear.Diode;
import com.karolex.hydrodynamics.solver.model.Nonlinear.SaturatingInductor;
import com.karolex.hydrodynamics.solver.model.Nonlinear.TurbulentPipe;
import com.karolex.hydrodynamics.solver.model.Nonlinear.Varistor;
import com.karolex.hydrodynamics.solver.solve.DenseRef;
import com.karolex.hydrodynamics.solver.solve.Point;

/** The laws: analytic two-ports, and the slopes of the nonlinear laws. */
public final class LawTest {
    private LawTest() {
    }

    /** Potential of a node's first edge (its U) in a solved network. */
    static double[] u(Network net, DenseRef r, int edge) {
        double[] out = new double[4];
        r.read(edge, out);
        return out;
    }

    static int ground(Network net, double x) {
        return net.addNode(new FixedPotential(0), x, -1);
    }

    /** A two-port with a source (E behind Rs) on port 1 and a load on port 2; returns the edge into the load. */
    static int[] twoPort(Network net, Law tp, double E, double Rs, Law load) {
        return twoPort(net, tp, new FixedPotential(new com.karolex.hydrodynamics.solver.model.Drive(E).with(1, E, 0)), Rs, load);
    }

    static int[] twoPort(Network net, Law tp, Law src, double Rs, Law load) {
        int s = net.addNode(src, 0, 0);
        int rs = net.addNode(new Resistor(Rs), 1, 0);
        int j = net.addNode(new Junction(), 2, 0);
        int in = net.connect(s, rs);
        net.connect(rs, j);
        int p = net.addNode(tp, 3, 0);
        int e1 = net.connect(j, p);
        net.connect(ground(net, 3), p);
        int o = net.addNode(new Junction(), 4, 0);
        int e3 = net.connect(p, o);
        net.connect(ground(net, 4), p);
        int l = net.addNode(load, 5, 0);
        int eo = net.connect(o, l);
        net.connect(l, ground(net, 5));
        return new int[]{in, e1, e3, eo};
    }

    /** A gyrator turns a load R_L into r^2 / R_L at its input. */
    public static void testGyratorInvertsTheLoad() {
        double r = 3, RL = 4, Rs = 1, E = 1;
        Network net = new Network();
        int[] e = twoPort(net, new Gyrator(r), E, Rs, new Resistor(RL));
        DenseRef ref = new DenseRef(net, Point.DC);
        double zin = r * r / RL;
        T.near(u(net, ref, e[1])[0], E * zin / (Rs + zin), 1e-12, "input voltage");
        // lossless: the power in is the power in the load
        double[] in = u(net, ref, e[1]), out = u(net, ref, e[3]);
        T.near(in[0] * in[1], out[0] * out[1], 1e-12, "power");
    }

    /** Coupled inductors with k -> 1 and large inductances become the ideal transformer. */
    public static void testCoupledInductorsBecomeATransformer() {
        double n = 0.1, L1 = 1000, k = 1 - 1e-9;
        Point p = Point.harmonic(1, 2 * Math.PI * 50);
        Network a = new Network(), b = new Network();
        int[] ea = twoPort(a, new CoupledInductors(L1, n * n * L1, k * n * L1), 1, 1, new Resistor(0.01));
        int[] eb = twoPort(b, new Transformer(n), 1, 1, new Resistor(0.01));
        DenseRef ra = new DenseRef(a, p), rb = new DenseRef(b, p);
        double[] ua = u(a, ra, ea[3]), ub = u(b, rb, eb[3]);
        T.near(ua[0], ub[0], 1e-3 * Math.abs(ub[0]), "load voltage, real part");
        T.near(ua[1], ub[1], 1e-3 * Math.abs(ub[0]), "load voltage, imaginary part");
        T.near(ub[0], n * 1 * (1.0 / (1 + 1)), 1e-12, "the ideal transformer reflects 0.01 / n^2 = 1");
    }

    /** A VCCS drives g U_sense into its load; a VCVS holds mu U_sense across its load. */
    public static void testControlledSources() {
        double E = 2, g = 0.05, mu = 3, RL = 10;
        Network a = new Network();
        int[] ea = twoPort(a, new VCCS(g), E, 1, new Resistor(RL));
        DenseRef ra = new DenseRef(a, Point.DC);
        T.near(u(a, ra, ea[1])[0], E, 1e-12, "the sensing port draws nothing");
        T.near(u(a, ra, ea[3])[0], g * E * RL, 1e-12, "VCCS output");
        Network b = new Network();
        int[] eb = twoPort(b, new VCVS(mu), E, 1, new Resistor(RL));
        DenseRef rb = new DenseRef(b, Point.DC);
        T.near(u(b, rb, eb[3])[0], mu * E, 1e-12, "VCVS output");
    }

    /** The derivative of every nonlinear law matches central differences, at many points. */
    public static void testSlopesMatchDifferences() {
        NonlinearLaw[] laws = {new Diode(1e-6, 0.05, 10), new Varistor(0.005, 0.0025), new TurbulentPipe(0.5, 1e-3),
                new SaturatingInductor(0.05, 1e-3)};
        double[][] scales = {{1, 1, 1, 1}, {3, 3, 1, 1}, {1, 1, 2, 2}, {1, 1, 1, 1, 3e-3}};
        SplittableRandom rng = new SplittableRandom(2);
        for (int li = 0; li < laws.length; li++) {
            NonlinearLaw l = laws[li];
            int c = l.cols(), m = l.nlRows().length;
            for (int t = 0; t < 200; t++) {
                double[] z = new double[c];
                for (int i = 0; i < c; i++) z[i] = (rng.nextDouble() - 0.5) * 2 * scales[li][Math.min(i, scales[li].length - 1)];
                double[] g = new double[m], dg = new double[m * c];
                l.eval(z, g, dg);
                for (int i = 0; i < c; i++) {
                    double h = 1e-6 * Math.max(1e-3, Math.abs(z[i]));
                    double[] zp = z.clone(), zm = z.clone(), gp = new double[m], gm = new double[m], d = new double[m * c];
                    zp[i] += h;
                    zm[i] -= h;
                    l.eval(zp, gp, d);
                    l.eval(zm, gm, d);
                    for (int r = 0; r < m; r++) {
                        double fd = (gp[r] - gm[r]) / (2 * h);
                        T.near(dg[r * c + i], fd, 1e-5 * Math.max(1, Math.abs(fd)), l.describe() + " d g" + r + "/d z" + i + " at " + java.util.Arrays.toString(z));
                    }
                }
            }
        }
    }

    /** The linear solvers see the slope rows: at z = 0 by default, the given slope after withSlope. */
    public static void testSlopeRows() {
        Diode d = new Diode(1e-6, 0.05, 10);
        double[] a0 = new double[3 * 4], a1 = new double[3 * 4];
        d.fill(2, a0, a1);
        T.near(a0[1 * 4 + 0], -1e-6 / 0.05, 1e-18, "diode slope at 0");
        NonlinearLaw d2 = d.withSlope(new double[]{-2, 2, 1, 0});
        java.util.Arrays.fill(a0, 0);
        d2.fill(2, a0, a1);
        T.near(a0[1 * 4 + 0], -2, 0, "diode with a slope");
        T.near(a0[0 * 4 + 2], 1, 0, "the flow row stays");
    }
}
