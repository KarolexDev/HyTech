package com.karolex.hydrodynamics.solver.model;

/** The nonlinear laws: diode, cubic varistor, turbulent pipe, saturating inductor. */
public final class Nonlinear {
    private Nonlinear() {
    }

    private static final int[] ROW1 = {1};
    private static final int[] ROW2 = {2};

    private static void flowRow(double[] a0) {
        a0[2] = 1;          // row 0: I1 + I2 = 0
        a0[3] = 1;
    }

    /**
     * Diode from edge 1 to edge 2: I1 + I2 = 0, I1 = Is (exp(v / Vt) - 1) with v = U1 - U2.
     * Beyond the current Imax the curve continues as its tangent (limiting), so that Newton steps
     * never overflow.
     */
    public static final class Diode extends NonlinearLaw {
        public final double Is, Vt, Imax;
        private final double vc;

        public Diode(double Is, double Vt, double Imax) {
            this(Is, Vt, Imax, null);
        }

        private Diode(double Is, double Vt, double Imax, double[] slope) {
            super(slope);
            this.Is = Is;
            this.Vt = Vt;
            this.Imax = Imax;
            this.vc = Vt * Math.log(1 + Imax / Is);
        }

        public int legs() {
            return 2;
        }

        public int[] nlRows() {
            return ROW1;
        }

        protected void fillLinear(int k, double[] a0, double[] a1) {
            flowRow(a0);
        }

        public double current(double v) {
            if (v <= vc) return Is * Math.expm1(v / Vt);
            return Imax + (Imax + Is) / Vt * (v - vc);
        }

        public double slopeAt(double v) {
            if (v <= vc) return Is / Vt * Math.exp(v / Vt);
            return (Imax + Is) / Vt;
        }

        public void eval(double[] z, double[] g, double[] dg) {
            double v = z[0] - z[1];
            double f = current(v), d = slopeAt(v);
            g[0] = z[2] - f;
            dg[0] = -d;
            dg[1] = d;
            dg[2] = 1;
            dg[3] = 0;
        }

        public NonlinearLaw withSlope(double[] s) {
            return new Diode(Is, Vt, Imax, s);
        }

        public Law scaled(double f) {
            return new Diode(Is * f, Vt, Imax, slope);
        }

        public String describe() {
            return "Diode " + Is + " " + Vt + " " + Imax;
        }
    }

    /** Cubic varistor (surge arrester): I1 + I2 = 0, I1 = G1 v + G3 v^3 with v = U1 - U2. */
    public static final class Varistor extends NonlinearLaw {
        public final double G1, G3;

        public Varistor(double G1, double G3) {
            this(G1, G3, null);
        }

        private Varistor(double G1, double G3, double[] slope) {
            super(slope);
            this.G1 = G1;
            this.G3 = G3;
        }

        public int legs() {
            return 2;
        }

        public int[] nlRows() {
            return ROW1;
        }

        protected void fillLinear(int k, double[] a0, double[] a1) {
            flowRow(a0);
        }

        public void eval(double[] z, double[] g, double[] dg) {
            double v = z[0] - z[1];
            double d = G1 + 3 * G3 * v * v;
            g[0] = z[2] - (G1 * v + G3 * v * v * v);
            dg[0] = -d;
            dg[1] = d;
            dg[2] = 1;
            dg[3] = 0;
        }

        public NonlinearLaw withSlope(double[] s) {
            return new Varistor(G1, G3, s);
        }

        public Law scaled(double f) {
            return new Varistor(G1 * f, G3 * f, slope);
        }

        public String describe() {
            return "Varistor " + G1 + " " + G3;
        }
    }

    /**
     * Turbulent pipe: Q1 + Q2 = 0, P1 - P2 = k Q sqrt(Q^2 + q0^2) with Q = Q1 (pressure as the
     * potential, flow as the current). q0 smooths the square law at zero flow.
     */
    public static final class TurbulentPipe extends NonlinearLaw {
        public final double k, q0;

        public TurbulentPipe(double k, double q0) {
            this(k, q0, null);
        }

        private TurbulentPipe(double k, double q0, double[] slope) {
            super(slope);
            this.k = k;
            this.q0 = q0;
        }

        public int legs() {
            return 2;
        }

        public int[] nlRows() {
            return ROW1;
        }

        protected void fillLinear(int kk, double[] a0, double[] a1) {
            flowRow(a0);
        }

        public void eval(double[] z, double[] g, double[] dg) {
            double q = z[2];
            double r = Math.sqrt(q * q + q0 * q0);
            g[0] = z[0] - z[1] - k * q * r;
            dg[0] = 1;
            dg[1] = -1;
            dg[2] = -k * (r + q * q / r);
            dg[3] = 0;
        }

        public NonlinearLaw withSlope(double[] s) {
            return new TurbulentPipe(k, q0, s);
        }

        public Law scaled(double f) {
            return new TurbulentPipe(k * f, q0, slope);
        }

        public String describe() {
            return "TurbulentPipe " + k + " " + q0;
        }
    }

    /**
     * Saturating inductor: I1 + I2 = 0, Phi' = U1 - U2, I1 = h(Phi) with
     * h(Phi) = Phi / L0 (1 + (Phi / PhiS)^2): the current grows faster than the flux once the core
     * saturates.
     */
    public static final class SaturatingInductor extends NonlinearLaw {
        public final double L0, phiS;

        public SaturatingInductor(double L0, double phiS) {
            this(L0, phiS, null);
        }

        private SaturatingInductor(double L0, double phiS, double[] slope) {
            super(slope);
            this.L0 = L0;
            this.phiS = phiS;
        }

        public int legs() {
            return 2;
        }

        public int extras() {
            return 1;
        }

        public int[] nlRows() {
            return ROW2;
        }

        protected void fillLinear(int k, double[] a0, double[] a1) {
            a0[2] = 1;
            a0[3] = 1;
            a1[5 + 4] = 1;          // row 1: s Phi - U1 + U2 = 0
            a0[5] = -1;
            a0[5 + 1] = 1;
        }

        public void eval(double[] z, double[] g, double[] dg) {
            double phi = z[4], u = phi / phiS;
            g[0] = z[2] - phi / L0 * (1 + u * u);
            dg[0] = 0;
            dg[1] = 0;
            dg[2] = 1;
            dg[3] = 0;
            dg[4] = -(1 + 3 * u * u) / L0;
        }

        public NonlinearLaw withSlope(double[] s) {
            return new SaturatingInductor(L0, phiS, s);
        }

        public Law scaled(double f) {
            return new SaturatingInductor(L0 * f, phiS, slope);
        }

        public String describe() {
            return "SaturatingInductor " + L0 + " " + phiS;
        }
    }
}
