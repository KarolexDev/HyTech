package com.karolex.hydrodynamics.solver.solve;

/**
 * Where a solver instance works: the Laplace variable s (real, or i h w for a harmonic) and the
 * harmonic h whose drives make its right-hand side (0 = DC).
 */
public final class Point {
    public final double sre, sim;
    public final int h;

    public Point(double sre, double sim, int h) {
        this.sre = sre;
        this.sim = sim;
        this.h = h;
    }

    public static final Point DC = new Point(0, 0, 0);

    /** Harmonic h of the base angular frequency w. */
    public static Point harmonic(int h, double w) {
        return h == 0 ? DC : new Point(0, h * w, h);
    }

    public boolean complex() {
        return sim != 0;
    }

    @Override
    public String toString() {
        return complex() ? "s=" + sre + (sim >= 0 ? "+" : "") + sim + "i h=" + h : "s=" + sre + " h=" + h;
    }
}
