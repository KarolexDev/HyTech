package com.karolex.hydrodynamics.solver.model;

/**
 * The linear laws (theory, Table 1, and the new ones): each one a small matrix over the columns
 * [U_1 .. U_k, I_1 .. I_k, x]. Rows and signs are those of the Python version (netsolve/laws.py).
 */
public final class Laws {
    private Laws() {
    }

    /** Kirchhoff's law: equal potentials, currents that add up to zero. Any number of edges. */
    public static final class Junction extends Law {
        public int legs() {
            return -1;
        }

        public void fill(int k, double[] a0, double[] a1) {
            int c = cols(k);
            for (int j = 1; j < k; j++) {
                set(a0, c, j - 1, 0, 1);
                set(a0, c, j - 1, j, -1);
            }
            if (k > 0) for (int j = 0; j < k; j++) set(a0, c, k - 1, k + j, 1);
        }

        public String describe() {
            return "Junction";
        }
    }

    /** A resistor or a real wire: I1 + I2 = 0, U1 - U2 = R I1. */
    public static final class Resistor extends Law {
        public final double R;

        public Resistor(double R) {
            this.R = R;
        }

        public int legs() {
            return 2;
        }

        public void fill(int k, double[] a0, double[] a1) {
            set(a0, 4, 0, 2, 1);
            set(a0, 4, 0, 3, 1);
            set(a0, 4, 1, 0, 1);
            set(a0, 4, 1, 1, -1);
            set(a0, 4, 1, 2, -R);
        }

        public Law scaled(double f) {
            return new Resistor(R * f);
        }

        public String describe() {
            return "Resistor " + R;
        }
    }

    /** Closed: an ideal connection (U1 = U2, I1 + I2 = 0). Open: no current (I1 = I2 = 0). */
    public static final class Switch extends Law {
        public final boolean closed;

        public Switch(boolean closed) {
            this.closed = closed;
        }

        public int legs() {
            return 2;
        }

        public void fill(int k, double[] a0, double[] a1) {
            if (closed) {
                set(a0, 4, 0, 2, 1);
                set(a0, 4, 0, 3, 1);
                set(a0, 4, 1, 0, 1);
                set(a0, 4, 1, 1, -1);
            } else {
                set(a0, 4, 0, 2, 1);
                set(a0, 4, 1, 3, 1);
            }
        }

        public String describe() {
            return "Switch " + (closed ? 1 : 0);
        }
    }

    /** U1 = E: a battery behind an ideal connection, a reservoir, ground (E = 0). */
    public static final class FixedPotential extends Law {
        public final Drive E;

        public FixedPotential(double E) {
            this(new Drive(E));
        }

        public FixedPotential(Drive E) {
            this.E = E;
        }

        public int legs() {
            return 1;
        }

        public void fill(int k, double[] a0, double[] a1) {
            set(a0, 2, 0, 0, 1);
        }

        public void rhs(int k, int h, double[] re, double[] im) {
            re[0] = E.re(h);
            im[0] = E.im(h);
        }

        public boolean drives() {
            return true;
        }

        public Law scaled(double f) {
            return new FixedPotential(E.scaled(f));
        }

        public String describe() {
            return "FixedPotential " + E;
        }
    }

    /** I1 = -J: pushes the current J into the network. Negative J is a sink. */
    public static final class Source extends Law {
        public final Drive J;

        public Source(double J) {
            this(new Drive(J));
        }

        public Source(Drive J) {
            this.J = J;
        }

        public int legs() {
            return 1;
        }

        public void fill(int k, double[] a0, double[] a1) {
            set(a0, 2, 0, 1, 1);
        }

        public void rhs(int k, int h, double[] re, double[] im) {
            re[0] = -J.re(h);
            im[0] = -J.im(h);
        }

        public boolean drives() {
            return true;
        }

        public Law scaled(double f) {
            return new Source(J.scaled(f));
        }

        public String describe() {
            return "Source " + J;
        }
    }

    /** Two edges, additional variable Q: I1 + I2 = 0, Q' = I1, U1 - U2 = Q / C. */
    public static final class Capacitor extends Law {
        public final double C;

        public Capacitor(double C) {
            this.C = C;
        }

        public int legs() {
            return 2;
        }

        public int extras() {
            return 1;
        }

        public void fill(int k, double[] a0, double[] a1) {
            set(a0, 5, 0, 2, 1);
            set(a0, 5, 0, 3, 1);
            set(a1, 5, 1, 4, 1);
            set(a0, 5, 1, 2, -1);
            set(a0, 5, 2, 0, 1);
            set(a0, 5, 2, 1, -1);
            set(a0, 5, 2, 4, -1 / C);
        }

        public Law scaled(double f) {
            return new Capacitor(C * f);
        }

        public String describe() {
            return "Capacitor " + C;
        }
    }

    /** One edge, additional variable Q: Q' = I1, U1 = base + Q / C (a tank, a capacitor to ground, inertia). */
    public static final class Storage extends Law {
        public final double C, base;

        public Storage(double C, double base) {
            this.C = C;
            this.base = base;
        }

        public int legs() {
            return 1;
        }

        public int extras() {
            return 1;
        }

        public void fill(int k, double[] a0, double[] a1) {
            set(a1, 3, 0, 2, 1);
            set(a0, 3, 0, 1, -1);
            set(a0, 3, 1, 0, 1);
            set(a0, 3, 1, 2, -1 / C);
        }

        public void rhs(int k, int h, double[] re, double[] im) {
            if (h == 0) re[1] = base;
        }

        public boolean drives() {
            return base != 0;
        }

        public Law scaled(double f) {
            return new Storage(C * f, base);
        }

        public String describe() {
            return "Storage " + C + " " + base;
        }
    }

    /** Two edges, additional variable Phi: I1 + I2 = 0, Phi' = U1 - U2, I1 = Phi / L. */
    public static final class Inductor extends Law {
        public final double L;

        public Inductor(double L) {
            this.L = L;
        }

        public int legs() {
            return 2;
        }

        public int extras() {
            return 1;
        }

        public void fill(int k, double[] a0, double[] a1) {
            set(a0, 5, 0, 2, 1);
            set(a0, 5, 0, 3, 1);
            set(a1, 5, 1, 4, 1);
            set(a0, 5, 1, 0, -1);
            set(a0, 5, 1, 1, 1);
            set(a0, 5, 2, 2, 1);
            set(a0, 5, 2, 4, -1 / L);
        }

        public Law scaled(double f) {
            return new Inductor(L * f);
        }

        public String describe() {
            return "Inductor " + L;
        }
    }

    /** Four edges: I1 + I2 = 0, I3 + I4 = 0, U3 - U4 = n (U1 - U2), I1 = -n I3. Lossless. */
    public static final class Transformer extends Law {
        public final double n;

        public Transformer(double n) {
            this.n = n;
        }

        public int legs() {
            return 4;
        }

        public void fill(int k, double[] a0, double[] a1) {
            set(a0, 8, 0, 4, 1);
            set(a0, 8, 0, 5, 1);
            set(a0, 8, 1, 6, 1);
            set(a0, 8, 1, 7, 1);
            set(a0, 8, 2, 0, -n);
            set(a0, 8, 2, 1, n);
            set(a0, 8, 2, 2, 1);
            set(a0, 8, 2, 3, -1);
            set(a0, 8, 3, 4, 1);
            set(a0, 8, 3, 6, n);
        }

        public Law scaled(double f) {
            return new Transformer(n * f);
        }

        public String describe() {
            return "Transformer " + n;
        }
    }

    /**
     * Four edges, two ports (1,2) and (3,4): I1 + I2 = 0, I3 + I4 = 0, U1 - U2 = -r I3,
     * U3 - U4 = r I1. Lossless; it turns a potential on one side into a current on the other (a
     * positive-displacement pump between a shaft and a pipe, when speed is the potential).
     */
    public static final class Gyrator extends Law {
        public final double r;

        public Gyrator(double r) {
            this.r = r;
        }

        public int legs() {
            return 4;
        }

        public void fill(int k, double[] a0, double[] a1) {
            set(a0, 8, 0, 4, 1);
            set(a0, 8, 0, 5, 1);
            set(a0, 8, 1, 6, 1);
            set(a0, 8, 1, 7, 1);
            set(a0, 8, 2, 0, 1);
            set(a0, 8, 2, 1, -1);
            set(a0, 8, 2, 6, r);
            set(a0, 8, 3, 2, 1);
            set(a0, 8, 3, 3, -1);
            set(a0, 8, 3, 4, -r);
        }

        public Law scaled(double f) {
            return new Gyrator(r * f);
        }

        public String describe() {
            return "Gyrator " + r;
        }
    }

    /**
     * Four edges, additional variables Phi1, Phi2: I1 + I2 = 0, I3 + I4 = 0, Phi1' = U1 - U2,
     * Phi2' = U3 - U4, Phi1 = L1 I1 + M I3, Phi2 = M I1 + L2 I3. A transformer with leakage and
     * magnetizing current.
     */
    public static final class CoupledInductors extends Law {
        public final double L1, L2, M;

        public CoupledInductors(double L1, double L2, double M) {
            this.L1 = L1;
            this.L2 = L2;
            this.M = M;
        }

        public int legs() {
            return 4;
        }

        public int extras() {
            return 2;
        }

        public void fill(int k, double[] a0, double[] a1) {
            int c = 10;
            set(a0, c, 0, 4, 1);
            set(a0, c, 0, 5, 1);
            set(a0, c, 1, 6, 1);
            set(a0, c, 1, 7, 1);
            set(a1, c, 2, 8, 1);
            set(a0, c, 2, 0, -1);
            set(a0, c, 2, 1, 1);
            set(a1, c, 3, 9, 1);
            set(a0, c, 3, 2, -1);
            set(a0, c, 3, 3, 1);
            set(a0, c, 4, 8, 1);
            set(a0, c, 4, 4, -L1);
            set(a0, c, 4, 6, -M);
            set(a0, c, 5, 9, 1);
            set(a0, c, 5, 4, -M);
            set(a0, c, 5, 6, -L2);
        }

        public Law scaled(double f) {
            return new CoupledInductors(L1 * f, L2 * f, M * f);
        }

        public String describe() {
            return "CoupledInductors " + L1 + " " + L2 + " " + M;
        }
    }

    /**
     * Voltage-controlled current source, four edges: the sensing port (1,2) draws no current
     * (I1 = I2 = 0); the output port (3,4) carries I3 + I4 = 0 with I3 = -g (U1 - U2), so it pushes
     * the current g (U1 - U2) out through edge 3. An inverter that follows a voltage.
     */
    public static final class VCCS extends Law {
        public final double g;

        public VCCS(double g) {
            this.g = g;
        }

        public int legs() {
            return 4;
        }

        public void fill(int k, double[] a0, double[] a1) {
            set(a0, 8, 0, 4, 1);
            set(a0, 8, 1, 5, 1);
            set(a0, 8, 2, 6, 1);
            set(a0, 8, 2, 7, 1);
            set(a0, 8, 3, 6, 1);
            set(a0, 8, 3, 0, g);
            set(a0, 8, 3, 1, -g);
        }

        public Law scaled(double f) {
            return new VCCS(g * f);
        }

        public String describe() {
            return "VCCS " + g;
        }
    }

    /** Voltage-controlled voltage source: I1 = I2 = 0, I3 + I4 = 0, U3 - U4 = mu (U1 - U2). An amplifier. */
    public static final class VCVS extends Law {
        public final double mu;

        public VCVS(double mu) {
            this.mu = mu;
        }

        public int legs() {
            return 4;
        }

        public void fill(int k, double[] a0, double[] a1) {
            set(a0, 8, 0, 4, 1);
            set(a0, 8, 1, 5, 1);
            set(a0, 8, 2, 6, 1);
            set(a0, 8, 2, 7, 1);
            set(a0, 8, 3, 2, 1);
            set(a0, 8, 3, 3, -1);
            set(a0, 8, 3, 0, -mu);
            set(a0, 8, 3, 1, mu);
        }

        public Law scaled(double f) {
            return new VCVS(mu * f);
        }

        public String describe() {
            return "VCVS " + mu;
        }
    }
}
