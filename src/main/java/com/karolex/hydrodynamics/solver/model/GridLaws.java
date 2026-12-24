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
}
