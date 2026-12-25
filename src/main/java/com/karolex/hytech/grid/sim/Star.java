package com.karolex.hytech.grid.sim;

import com.karolex.hytech.solver.model.GridLaws;

/**
 * The phases and the neutral of one side of a device, for the laws with several phases
 * ({@link GridLaws}.StarLaw): voltages u (phase minus neutral) and currents i into the law as real
 * vectors, first the real parts of all phases, then (in a network with phase angles) the imaginary ones.
 */
final class Star {
    /** Conductance per phase of a rectifier's and a motor's input: a phase cut off elsewhere rests at the neutral. */
    static final double LEAK = 1e-6;

    private final Part p;
    /** Phases, components, and whether there are imaginary parts. */
    final int n, m;
    final boolean complex;
    /** The junctions of the phases, then of the neutral. */
    final int[] at;
    private final Part.Cur[] u, i;

    private Star(Part p, int[] at, boolean complex) {
        this.p = p;
        this.at = at;
        this.n = at.length - 1;
        this.complex = complex;
        this.m = complex ? 2 * n : n;
        u = new Part.Cur[n + 1];
        i = new Part.Cur[n];
    }

    /** All phases of a machine, whether they are linked or not. */
    static Star machine(Part p) {
        int n = p.phases();
        int[] at = new int[n + 1];
        for (int k = 0; k <= n; k++) {
            int port = p.phase("", k == n ? 0 : k + 1);
            at[k] = port >= 0 ? p.portNode[port] : p.wireJunction(true, p.inside);
        }
        return new Star(p, at, true);
    }

    /** The linked phases of a load with the neutral `neutral`; null if a plain two-pole does (one phase, no angles). */
    static Star load(Part p, String side, int neutral) {
        boolean complex = neutral >= 0 && p.isl.im(p.portNode[neutral]) >= 0;
        int[] k = new int[4];
        int n = 0;
        for (int f = 1; f <= 3; f++) {
            int port = p.phase(side, f);
            if (p.isLinked(port)) k[n++] = p.portNode[port];
        }
        if (n == 0 || neutral < 0 || n == 1 && !complex && p.isLinked(p.phase(side, 1))) return null;
        k[n] = p.portNode[neutral];
        return new Star(p, java.util.Arrays.copyOf(k, n + 1), complex);
    }

    /** Connects the star to a law node, as its next edges, and watches it. */
    void connect(int law) {
        var net = p.isl.net;
        int o = net.degree(law);
        for (int j : at) net.connect(j, law);
        if (complex) for (int j : at) net.connect(p.isl.im(j), law);
        for (int k = 0; k <= n; k++) u[k] = p.vol(at[k]);
        for (int k = 0; k < n; k++) i[k] = p.cur(law, o + k, complex ? law : -1, o + n + 1 + k);
    }

    double[] volts(View v) {
        double[] a = new double[m];
        double re = u[n].of(v), im = complex ? u[n].im(v) : 0;
        for (int k = 0; k < n; k++) {
            a[k] = u[k].of(v) - re;
            if (complex) a[n + k] = u[k].im(v) - im;
        }
        return a;
    }

    double[] amps(View v) {
        double[] a = new double[m];
        for (int k = 0; k < n; k++) {
            a[k] = i[k].of(v);
            if (complex) a[n + k] = i[k].im(v);
        }
        return a;
    }

    /** The largest phase current. */
    double maxAmps(View v) {
        double a = 0;
        for (Part.Cur c : i) a = Math.max(a, c.mag(v));
        return a;
    }

    /** The mean magnitude of the phase voltages. */
    double meanVolts(View v) {
        double s = 0;
        for (int k = 0; k < n; k++) s += Part.volts(v, u[k], u[n]);
        return s / n;
    }

    /** The power taken from the phases. */
    double power(View v) {
        return dot(volts(v), amps(v));
    }

    /** The sum of the in-phase currents that a machine gives out: its load torque. */
    double torque(View v) {
        double s = 0;
        double[] a = amps(v);
        for (int q = 0; q < m; q++) s -= a[q] * GridLaws.unit(q, n);
        return s;
    }

    /** The EMF behind r in every phase of an idling machine. */
    double emf(View v, double r) {
        double s = 0;
        double[] a = amps(v), b = volts(v);
        for (int q = 0; q < m; q++) s += (b[q] - r * a[q]) * GridLaws.unit(q, n);
        return s / n;
    }

    static double dot(double[] a, double[] b) {
        double s = 0;
        for (int q = 0; q < a.length; q++) s += a[q] * b[q];
        return s;
    }

    static double norm(double[] a) {
        return Math.sqrt(dot(a, a));
    }

    /** What the terminals of a machine show whose other phases nobody uses: neutral + e at -120, +120 degrees. */
    static void open(Part p, double e, double[] pot, double[] potIm) {
        int neutral = p.phase("", 0);
        for (int k = 2; k <= p.phases(); k++) {
            int first = p.phase("", k);
            if (first < 0 || neutral < 0) continue;
            for (int i = first; i < pot.length; i++) {
                if (i != first && p.twin(i) != first) continue;
                pot[i] = pot[neutral] + e * GridLaws.unit(k - 1, 3);
                potIm[i] = e * GridLaws.unit(k + 2, 3);
            }
        }
    }

    /** The port whose junction a port's voltage of {@link #open} hangs on: the neutral's, else the port itself. */
    static int base(Part p, int port) {
        int first = p.twin(port) >= 0 ? p.twin(port) : port;
        return first == p.phase("", 2) || first == p.phase("", 3) ? p.phase("", 0) : port;
    }

    /**
     * The direction of a voltage or current vector at which a rectifier or motor law is expanded. It is
     * renewed when the solution leaves it by more than {@link #LOOSE} (radians), and then (Newton's method) until
     * it agrees to TIGHT; the power it gets wrong is at most the square of that angle.
     */
    static final class Direction {
        static final double LOOSE = 1e-2, TIGHT = 1e-4;
        private static final int NEWTON = 8, GIVE_UP = 60;
        double[] c;
        private int tries;

        /** The angle between c and x (0 for less than a milliampere or millivolt). */
        double off(double[] x) {
            double len = norm(x);
            if (len < 1e-3) return 0;
            double s = 0;
            for (int q = 0; q < x.length; q++) s += (x[q] / len - c[q]) * (x[q] / len - c[q]);
            return Math.sqrt(s);
        }

        boolean stale(double[] x) {
            return off(x) > (tries > 0 && tries < GIVE_UP ? TIGHT : LOOSE);
        }

        double margin(double[] x) {
            return LOOSE - off(x);
        }

        void take(double[] x) {
            double len = norm(x);
            if (len < 1e-9) return;
            double[] d = new double[x.length];
            boolean mix = ++tries % NEWTON == 0 && c != null && c.length == x.length;
            for (int q = 0; q < d.length; q++) d[q] = x[q] / len + (mix ? c[q] : 0);
            len = norm(d);
            if (len < 1e-6) return;
            for (int q = 0; q < d.length; q++) d[q] /= len;
            c = d;
        }

        void settled() {
            tries = 0;
        }
    }
}
