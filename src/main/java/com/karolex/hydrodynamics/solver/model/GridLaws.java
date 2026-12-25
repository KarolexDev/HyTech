package com.karolex.hydrodynamics.solver.model;

/**
 * The laws the grid engine adds to {@link Laws}: sources behind a resistance, the crest of a water
 * opening, an outfall, a gyrator that balances watts across two units, and a rectifier bridge.
 * Columns as in {@link Law}: [U_1 .. U_k, I_1 .. I_k], I_j the current into the node through its
 * edge j. A piecewise law is one linear law per piece; the engine picks the piece.
 */
public final class GridLaws {
    private GridLaws() {
    }

    /**
     * One edge: U1 - R I1 = E. A fixed potential E behind resistance R: leakage to earth or to a
     * node's elevation, a grounding rod, a spring. Row 0 carries E.
     */
    public static final class Earth extends Law {
        public final double E, R;

        public Earth(double E, double R) {
            this.E = E;
            this.R = R;
        }

        public int legs() {
            return 1;
        }

        public void fill(int k, double[] a0, double[] a1) {
            set(a0, 2, 0, 0, 1);
            set(a0, 2, 0, 1, -R);
        }

        public void rhs(int k, int h, double[] re, double[] im) {
            if (h == 0) re[0] = E;
        }

        public boolean drives() {
            return E != 0;
        }

        public String describe() {
            return "Earth " + E + " " + R;
        }
    }

    /**
     * Two edges: I1 + I2 = 0, U2 - U1 + R I1 = E. An EMF E from edge 1 to edge 2 behind R: the
     * current I1 that enters through edge 1 leaves through edge 2 raised by E - R I1 (battery,
     * voltage source, pump head). Row 1 carries E.
     */
    public static final class Emf extends Law {
        public final double E, R;

        public Emf(double E, double R) {
            this.E = E;
            this.R = R;
        }

        public int legs() {
            return 2;
        }

        public void fill(int k, double[] a0, double[] a1) {
            set(a0, 4, 0, 2, 1);
            set(a0, 4, 0, 3, 1);
            set(a0, 4, 1, 0, -1);
            set(a0, 4, 1, 1, 1);
            set(a0, 4, 1, 2, R);
        }

        public void rhs(int k, int h, double[] re, double[] im) {
            if (h == 0) re[1] = E;
        }

        public boolean drives() {
            return E != 0;
        }

        public String describe() {
            return "Emf " + E + " " + R;
        }
    }

    /**
     * Two edges: I1 + I2 = 0, I1 = J. The current J enters through edge 1 and leaves through edge 2,
     * whatever the potentials (a current source; an inductor's flow as a given value). Row 1
     * carries J.
     */
    public static final class Flow extends Law {
        public final double J;

        public Flow(double J) {
            this.J = J;
        }

        public int legs() {
            return 2;
        }

        public void fill(int k, double[] a0, double[] a1) {
            set(a0, 4, 0, 2, 1);
            set(a0, 4, 0, 3, 1);
            set(a0, 4, 1, 2, 1);
        }

        public void rhs(int k, int h, double[] re, double[] im) {
            if (h == 0) re[1] = J;
        }

        public boolean drives() {
            return J != 0;
        }

        public String describe() {
            return "Flow " + J;
        }
    }

    /** The pieces of {@link Crest}: which sides are above the crest. */
    public enum Side {
        BOTH, FROM_1, FROM_2, NONE;

        /** The piece that holds for heads H1, H2 at crest h. */
        public static Side of(double H1, double H2, double h) {
            boolean a = H1 >= h, b = H2 >= h;
            return a && b ? BOTH : a ? FROM_1 : b ? FROM_2 : NONE;
        }
    }

    /**
     * Two edges, the crest law of a water opening at elevation h:
     *
     *     I1 = (max(U1, h) - max(U2, h)) / R,   I1 + I2 = 0.
     *
     * Water passes only from a side whose head is above the opening. Pieces:
     * BOTH (U1, U2 >= h): U1 - U2 - R I1 = 0, a resistor;
     * FROM_1 (U1 >= h >= U2): U1 - R I1 = h, a weir fed from side 1, no condition on U2;
     * FROM_2 (U2 >= h >= U1): U2 - R I2 = h, a weir fed from side 2;
     * NONE (U1, U2 <= h): I1 = 0, I2 = 0.
     * The law is continuous across the pieces. Row 1 carries h.
     */
    public static final class Crest extends Law {
        public final double h, R;
        public final Side side;

        public Crest(double h, double R, Side side) {
            this.h = h;
            this.R = R;
            this.side = side;
        }

        public int legs() {
            return 2;
        }

        public void fill(int k, double[] a0, double[] a1) {
            switch (side) {
                case BOTH -> {
                    set(a0, 4, 0, 2, 1);
                    set(a0, 4, 0, 3, 1);
                    set(a0, 4, 1, 0, 1);
                    set(a0, 4, 1, 1, -1);
                    set(a0, 4, 1, 2, -R);
                }
                case FROM_1 -> {
                    set(a0, 4, 0, 2, 1);
                    set(a0, 4, 0, 3, 1);
                    set(a0, 4, 1, 0, 1);
                    set(a0, 4, 1, 2, -R);
                }
                case FROM_2 -> {
                    set(a0, 4, 0, 2, 1);
                    set(a0, 4, 0, 3, 1);
                    set(a0, 4, 1, 1, 1);
                    set(a0, 4, 1, 3, -R);
                }
                case NONE -> {
                    set(a0, 4, 0, 2, 1);
                    set(a0, 4, 1, 3, 1);
                }
            }
        }

        public void rhs(int k, int h0, double[] re, double[] im) {
            if (h0 == 0 && (side == Side.FROM_1 || side == Side.FROM_2)) re[1] = h;
        }

        public boolean drives() {
            return side == Side.FROM_1 || side == Side.FROM_2;
        }

        /** The flow from side 1 to side 2 for heads H1, H2. */
        public static double flow(double H1, double H2, double h, double R) {
            return (Math.max(H1, h) - Math.max(H2, h)) / R;
        }

        public String describe() {
            return "Crest " + h + " " + R + " " + side;
        }
    }

    /**
     * One edge, free outflow above elevation h: I1 = max(U1 - h, 0) / R (the current into this
     * node leaves the network). Pieces: flowing (U1 >= h): U1 - R I1 = h; dry (U1 <= h): I1 = 0.
     */
    public static final class Outfall extends Law {
        public final double h, R;
        public final boolean flowing;

        public Outfall(double h, double R, boolean flowing) {
            this.h = h;
            this.R = R;
            this.flowing = flowing;
        }

        public int legs() {
            return 1;
        }

        public void fill(int k, double[] a0, double[] a1) {
            if (flowing) {
                set(a0, 2, 0, 0, 1);
                set(a0, 2, 0, 1, -R);
            } else {
                set(a0, 2, 0, 1, 1);
            }
        }

        public void rhs(int k, int h0, double[] re, double[] im) {
            if (h0 == 0 && flowing) re[0] = h;
        }

        public boolean drives() {
            return flowing && h != 0;
        }

        public String describe() {
            return "Outfall " + h + " " + R + " " + flowing;
        }
    }

    /**
     * Four edges, two ports (1,2) and (3,4) in different units:
     *
     *     I1 + I2 = 0,  I3 + I4 = 0,  U3 - U4 = r I1,  U1 - U2 = -(r / w) I3.
     *
     * Lossless when port (1,2) counts w watts per unit of U I: w (U1 - U2) I1 + (U3 - U4) I3 = 0.
     * With port 1 a water path (head in m, flow in L/s, w = 9.81 W per m L/s) and port 2 a cable,
     * it is a turbine's generator: EMF r Q, and the load current I = -I3 brakes the water by the
     * head (r / w) I.
     */
    public static final class ScaledGyrator extends Law {
        public final double r, w;

        public ScaledGyrator(double r, double w) {
            this.r = r;
            this.w = w;
        }

        public int legs() {
            return 4;
        }

        public void fill(int k, double[] a0, double[] a1) {
            set(a0, 8, 0, 4, 1);
            set(a0, 8, 0, 5, 1);
            set(a0, 8, 1, 6, 1);
            set(a0, 8, 1, 7, 1);
            set(a0, 8, 2, 2, 1);
            set(a0, 8, 2, 3, -1);
            set(a0, 8, 2, 4, -r);
            set(a0, 8, 3, 0, 1);
            set(a0, 8, 3, 1, -1);
            set(a0, 8, 3, 6, r / w);
        }

        public String describe() {
            return "ScaledGyrator " + r + " " + w;
        }
    }

    /** The pieces of {@link Bridge}. */
    public enum Conduction { FORWARD, REVERSE, OFF }

    /**
     * Four edges, a rectifier bridge from the AC port (1,2) to the DC port (3,4) behind r, with
     * u = U1 - U2, v = U3 - U4 and the DC current I = -I3 (out through edge 3):
     *
     *     v = |u| - r I,  I >= 0,  AC power in = DC power out + r I^2.
     *
     * Pieces: FORWARD (u > 0): I1 + I2 = 0, I3 + I4 = 0, I1 + I3 = 0, v - u - r I3 = 0;
     * REVERSE (u < 0): the same with I1 - I3 = 0, v + u - r I3 = 0;
     * OFF (v >= |u|): I1 = I2 = I3 = I4 = 0.
     */
    public static final class Bridge extends Law {
        public final double r;
        public final Conduction state;

        public Bridge(double r, Conduction state) {
            this.r = r;
            this.state = state;
        }

        public int legs() {
            return 4;
        }

        public void fill(int k, double[] a0, double[] a1) {
            if (state == Conduction.OFF) {
                for (int j = 0; j < 4; j++) set(a0, 8, j, 4 + j, 1);
                return;
            }
            double s = state == Conduction.FORWARD ? 1 : -1;
            set(a0, 8, 0, 4, 1);
            set(a0, 8, 0, 5, 1);
            set(a0, 8, 1, 6, 1);
            set(a0, 8, 1, 7, 1);
            set(a0, 8, 2, 4, 1);
            set(a0, 8, 2, 6, s);
            set(a0, 8, 3, 2, 1);
            set(a0, 8, 3, 3, -1);
            set(a0, 8, 3, 0, -s);
            set(a0, 8, 3, 1, s);
            set(a0, 8, 3, 6, -r);
        }

        public String describe() {
            return "Bridge " + r + " " + state;
        }
    }

    /**
     * Four edges, a converter with ratio n from port (1,2) to port (3,4) behind r, with
     * u = U1 - U2, v = U3 - U4 and I = -I3 the current out through edge 3:
     *
     *     v = n u - r I,   I1 = n I,   I1 + I2 = 0,   I3 + I4 = 0;
     *
     * the power u I1 comes out as v I + r I^2. Off: all four currents are 0. A transformer (n < 1
     * steps down) or, with the engine choosing when it is on, an inverter.
     */
    public static final class Converter extends Law {
        public final double n, r;
        public final boolean on;

        public Converter(double n, double r, boolean on) {
            this.n = n;
            this.r = r;
            this.on = on;
        }

        public int legs() {
            return 4;
        }

        public void fill(int k, double[] a0, double[] a1) {
            if (!on) {
                for (int j = 0; j < 4; j++) set(a0, 8, j, 4 + j, 1);
                return;
            }
            set(a0, 8, 0, 4, 1);
            set(a0, 8, 0, 5, 1);
            set(a0, 8, 1, 6, 1);
            set(a0, 8, 1, 7, 1);
            set(a0, 8, 2, 4, 1);
            set(a0, 8, 2, 6, n);
            set(a0, 8, 3, 2, 1);
            set(a0, 8, 3, 3, -1);
            set(a0, 8, 3, 0, -n);
            set(a0, 8, 3, 1, n);
            set(a0, 8, 3, 6, -r);
        }

        public String describe() {
            return "Converter " + n + " " + r + " " + on;
        }
    }

    /** The pieces of {@link Motor}: the sign of the current, or none. */
    public enum Turn { FORWARD, REVERSE, IDLE }

    /**
     * Four edges, a motor pump: a water path (1,2) with flow Q = I1 and an electric port (3,4) with
     * current I = I3 behind the winding resistance r. It lifts the water by the head k |I|, and the
     * water pushes back on the current with the voltage w k Q:
     *
     *     U2 - U1 = k |I|,   U3 - U4 = r I + sign(I) w k Q,   I1 + I2 = 0,   I3 + I4 = 0,
     *
     * so that the electric power is r I^2 plus the hydraulic power w k |I| Q. Pieces: FORWARD
     * (I >= 0), REVERSE (I <= 0) and IDLE (I = 0, while |U3 - U4| <= w k Q). The pieces exclude
     * each other only for Q >= 0: put a check valve in front.
     */
    public static final class Motor extends Law {
        public final double k, w, r;
        public final Turn turn;

        public Motor(double k, double w, double r, Turn turn) {
            this.k = k;
            this.w = w;
            this.r = r;
            this.turn = turn;
        }

        public int legs() {
            return 4;
        }

        public void fill(int legs, double[] a0, double[] a1) {
            set(a0, 8, 0, 4, 1);
            set(a0, 8, 0, 5, 1);
            set(a0, 8, 1, 6, 1);
            set(a0, 8, 1, 7, 1);
            set(a0, 8, 2, 0, 1);
            set(a0, 8, 2, 1, -1);
            if (turn == Turn.IDLE) {
                set(a0, 8, 3, 6, 1);
                return;
            }
            double s = turn == Turn.FORWARD ? 1 : -1;
            set(a0, 8, 2, 6, s * k);
            set(a0, 8, 3, 2, 1);
            set(a0, 8, 3, 3, -1);
            set(a0, 8, 3, 6, -r);
            set(a0, 8, 3, 4, -s * w * k);
        }

        public String describe() {
            return "Motor " + k + " " + w + " " + r + " " + turn;
        }
    }

    // ------------------------------------------------------------------ several phases
    /**
     * A star of n phases and a neutral, as the edges of a law node: from edge `o` on, the real parts of
     * phase 1 .. n and of the neutral, then (complex star) their imaginary parts in the same order. The
     * phase voltages u (phase minus neutral) and the currents i into the node are real vectors with
     * m = n or 2 n components, the real parts first; u . i is the power taken in, for phasors
     * Re(sum of U conj I).
     */
    abstract static class StarLaw extends Law {
        final int n, parts, m, o, K;

        /** `more`: the edges besides the star, `o` of which come before it. */
        StarLaw(int n, boolean complex, int o, int more) {
            this.n = n;
            this.parts = complex ? 2 : 1;
            this.m = n * parts;
            this.o = o;
            this.K = parts * (n + 1) + more;
        }

        public final int legs() {
            return K;
        }

        /** The column of the voltage of component q's phase. */
        final int u(int q) {
            return o + q / n * (n + 1) + q % n;
        }

        final int neutral(int q) {
            return o + q / n * (n + 1) + n;
        }

        final void put(double[] a, int row, int col, double v) {
            a[row * 2 * K + col] += v;
        }

        /** Adds f u_q to a row. */
        final void volt(double[] a, int row, int q, double f) {
            put(a, row, u(q), f);
            put(a, row, neutral(q), -f);
        }

        /** Adds f i_q to a row. */
        final void amp(double[] a, int row, int q, double f) {
            put(a, row, K + u(q), f);
        }

        /** Kirchhoff's law of the star, one row per part. Returns the next row. */
        final int kirchhoff(double[] a, int row) {
            for (int s = 0; s < parts; s++)
                for (int k = 0; k <= n; k++) put(a, row + s, K + o + s * (n + 1) + k, 1);
            return row + parts;
        }
    }

    /** The phase angle of phase k = 0, 1, 2 is -120 k degrees: component q of the unit phasors of n phases. */
    public static double unit(int q, int n) {
        int k = q % n;
        if (q < n) return k == 0 ? 1 : -0.5;
        return k == 0 ? 0 : k == 1 ? -HALF_ROOT3 : HALF_ROOT3;
    }

    private static final double HALF_ROOT3 = Math.sqrt(3) / 2;

    /** The pieces of {@link PolyEmf}. */
    public enum Drives { DRIVING, FREE, OPEN }

    /**
     * An AC machine with n phases (a complex star): phase k has the EMF e a_k, a_k the unit phasor at
     * -120 k degrees, behind r:  u_k = e a_k + r i_k (i into the node). The torque goes with the sum of
     * the in-phase currents T = -sum of Re(i_k conj a_k). Pieces: DRIVING: e = E (while T >= 0); FREE: T = 0
     * and e takes the value the grid gives it (while e >= E), an overrunning clutch: the machine idles
     * faster than its drive and takes no power; OPEN: no currents. DRIVING and FREE meet
     * at e = E, T = 0, so that every grid has a solution.
     */
    public static final class PolyEmf extends StarLaw {
        public final double E, r;
        public final Drives state;

        public PolyEmf(int n, double E, double r, Drives state) {
            super(n, true, 0, 0);
            this.E = E;
            this.r = r;
            this.state = state;
        }

        public void fill(int k, double[] a, double[] a1) {
            int row = kirchhoff(a, 0);
            if (state == Drives.OPEN) {
                for (int q = 0; q < m; q++) amp(a, row++, q, 1);
                return;
            }
            if (state == Drives.DRIVING) {
                for (int q = 0; q < m; q++) {
                    volt(a, row, q, 1);
                    amp(a, row++, q, -r);
                }
                return;
            }
            // u - r i = e a: no part across a, and the same part along a in every phase
            for (int j = 0; j < n; j++) {
                along(a, row, j, -unit(j + n, n), unit(j, n));
                row++;
            }
            for (int j = 1; j < n; j++) {
                along(a, row, 0, unit(0, n), unit(n, n));
                along(a, row, j, -unit(j, n), -unit(j + n, n));
                row++;
            }
            for (int q = 0; q < m; q++) amp(a, row, q, unit(q, n));
        }

        private void along(double[] a, int row, int j, double re, double im) {
            volt(a, row, j, re);
            amp(a, row, j, -r * re);
            volt(a, row, j + n, im);
            amp(a, row, j + n, -r * im);
        }

        public void rhs(int k, int h, double[] re, double[] im) {
            if (h == 0 && state == Drives.DRIVING) for (int q = 0; q < m; q++) re[parts + q] = E * unit(q, n);
        }

        public boolean drives() {
            return state == Drives.DRIVING && E != 0;
        }

        public String describe() {
            return "PolyEmf " + n + " " + E + " " + r + " " + state;
        }
    }

    /**
     * A water path (edges 1, 2: heads, flow Q = I1) driving a generator with n phases (a complex star from
     * edge 3 on) behind r per phase, a_k the unit phasor of phase k:
     *
     *     u_k = ke Q a_k + r i_k,   H1 - H2 = -(ke / w) sum of Re(i_k conj a_k),   I1 + I2 = 0;
     *
     * the water power w (H1 - H2) Q is the electric power delivered plus r |i|^2. For n = 1 it is a
     * {@link ScaledGyrator} with a resistor.
     */
    public static final class PolyGyrator extends StarLaw {
        public final double ke, w, r;

        public PolyGyrator(int n, double ke, double w, double r) {
            super(n, true, 2, 2);
            this.ke = ke;
            this.w = w;
            this.r = r;
        }

        public void fill(int k, double[] a, double[] a1) {
            put(a, 0, K, 1);
            put(a, 0, K + 1, 1);
            put(a, 1, 0, 1);
            put(a, 1, 1, -1);
            for (int q = 0; q < m; q++) amp(a, 1, q, ke / w * unit(q, n));
            int row = kirchhoff(a, 2);
            for (int q = 0; q < m; q++, row++) {
                volt(a, row, q, 1);
                amp(a, row, q, -r);
                put(a, row, K, -ke * unit(q, n));
            }
        }

        public String describe() {
            return "PolyGyrator " + n + " " + ke + " " + w + " " + r;
        }
    }

    /**
     * A rectifier from a star of n phases to a DC port (the last two edges: plus, minus) behind r:
     *
     *     v = |u| - r I,   i = I u / |u|,   I >= 0,   |u| = sqrt(sum of |u_k|^2):
     *
     * every phase gives current in phase with its voltage and in proportion to it, so AC power in = DC
     * power out + r I^2, a dead phase gives nothing, one phase alone gives v = |U| as {@link Bridge} does,
     * and three balanced ones give the line voltage sqrt(3) |U|.
     *
     * This is linear for a fixed direction c = u / |u| (a unit vector). The piece is its first-order
     * expansion there: v = c.u - r I,  i = I c + g (u - c (c.u)), with g = I / |u| of the point where c was
     * taken (Newton's method; any g >= 0 keeps the law passive, and at u parallel to c it is exact). OFF:
     * I = 0. The star has the conductance `leak` per phase besides, so that a cut phase rests at the neutral.
     */
    public static final class PolyBridge extends StarLaw {
        public final double r, g, leak;
        public final double[] c;
        public final boolean on;

        public PolyBridge(int n, double r, double[] c, double g, double leak, boolean on) {
            super(n, c.length > n, 0, 2);
            this.r = r;
            this.c = c.clone();
            this.g = g;
            this.leak = leak;
            this.on = on;
        }

        public void fill(int k, double[] a, double[] a1) {
            int row = kirchhoff(a, 0), p = K - 2;
            for (int q = 0; q < m; q++, row++) {
                amp(a, row, q, 1);
                if (!on) {
                    volt(a, row, q, -leak);
                    continue;
                }
                put(a, row, K + p, c[q]);
                volt(a, row, q, -g);
                for (int j = 0; j < m; j++) volt(a, row, j, (g - leak) * c[q] * c[j]);
            }
            put(a, row, K + p, 1);
            if (on) put(a, row, K + p + 1, 1);
            row++;
            if (!on) {
                put(a, row, K + p + 1, 1);
                return;
            }
            put(a, row, p, 1);
            put(a, row, p + 1, -1);
            put(a, row, K + p, -r);
            for (int j = 0; j < m; j++) volt(a, row, j, -c[j]);
        }

        public String describe() {
            return "PolyBridge " + n + " " + r + " " + g + " " + leak + " " + on + " " + java.util.Arrays.toString(c);
        }
    }

    /**
     * A motor pump with n phases: {@link Motor} for a star. Water path (edges 1, 2) with flow Q = I1, star
     * from edge 3 on with winding resistance r per phase:
     *
     *     H2 - H1 = k |i|,   u = r i + w k Q i / |i|,   |i| = sqrt(sum of |i_k|^2);
     *
     * u . i = r |i|^2 + w k |i| Q. As in {@link PolyBridge} the piece is the first-order expansion at a
     * direction c of the currents: H2 - H1 = k c.i, u = r i + w k Q c + z (i - c (c.i)), z = w k Q / |i| there.
     * Idle (|u| <= w k Q): no current but `leak` u, which flows in every piece.
     */
    public static final class PolyMotor extends StarLaw {
        public final double k, w, r, z, leak;
        public final double[] c;
        public final boolean on;

        public PolyMotor(int n, double k, double w, double r, double[] c, double z, double leak, boolean on) {
            super(n, c.length > n, 2, 2);
            this.k = k;
            this.w = w;
            this.r = r;
            this.c = c.clone();
            this.z = z;
            this.leak = leak;
            this.on = on;
        }

        /** Adds f times the motor current i_q - leak u_q to a row. */
        private void motor(double[] a, int row, int q, double f) {
            amp(a, row, q, f);
            volt(a, row, q, -f * leak);
        }

        public void fill(int legs, double[] a, double[] a1) {
            put(a, 0, K, 1);
            put(a, 0, K + 1, 1);
            put(a, 1, 0, 1);
            put(a, 1, 1, -1);
            int row = kirchhoff(a, 2);
            if (!on) {
                for (int q = 0; q < m; q++) motor(a, row++, q, 1);
                return;
            }
            for (int q = 0; q < m; q++) motor(a, 1, q, k * c[q]);
            for (int q = 0; q < m; q++, row++) {
                volt(a, row, q, 1);
                motor(a, row, q, -r - z);
                put(a, row, K, -w * k * c[q]);
                for (int j = 0; j < m; j++) motor(a, row, j, z * c[q] * c[j]);
            }
        }

        public String describe() {
            return "PolyMotor " + n + " " + k + " " + w + " " + r + " " + z + " " + leak + " " + on + " "
                    + java.util.Arrays.toString(c);
        }
    }

    /**
     * The law for the imaginary parts of a two-pole that stands on its own for the real ones: the same
     * resistance, no EMF, no imposed current (a source at phase angle 0).
     */
    public static Law quadrature(Law l) {
        return switch (l) {
            case Emf e -> e.E == 0 ? e : new Emf(0, e.R);
            case Earth e -> e.E == 0 ? e : new Earth(0, e.R);
            case Flow f -> f.J == 0 ? f : new Flow(0);
            default -> l;
        };
    }
}
