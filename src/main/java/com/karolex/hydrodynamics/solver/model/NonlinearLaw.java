package com.karolex.hydrodynamics.solver.model;

/**
 * A law with memoryless nonlinear relations g(z) = 0 among some of its rows, z being the node's
 * local columns [U, I, x] (rate laws stay linear). For the linear solvers the nonlinear rows are
 * replaced by a slope, a fixed row vector per nonlinear row; by default the slope at z = 0, later
 * the slope averaged over one period (Balance writes it with {@link #withSlope}).
 */
public abstract class NonlinearLaw extends Law {
    protected final double[] slope;        // nonlinear rows x cols, row-major; null: slope at z = 0

    protected NonlinearLaw(double[] slope) {
        this.slope = slope;
    }

    /** The local rows that are nonlinear. */
    public abstract int[] nlRows();

    /** g for each nonlinear row and its derivative dg (nonlinear rows x cols, row-major) at z. */
    public abstract void eval(double[] z, double[] g, double[] dg);

    /** The same law with another slope for its nonlinear rows. */
    public abstract NonlinearLaw withSlope(double[] slope);

    /** The linear rows; the nonlinear rows are filled from the slope. */
    protected abstract void fillLinear(int k, double[] a0, double[] a1);

    public final int cols() {
        return cols(legs());
    }

    /** The slope the linear solvers see. */
    public final double[] slope() {
        if (slope != null) return slope;
        int c = cols();
        double[] z = new double[c], g = new double[nlRows().length], dg = new double[nlRows().length * c];
        eval(z, g, dg);
        return dg;
    }

    @Override
    public final void fill(int k, double[] a0, double[] a1) {
        fillLinear(k, a0, a1);
        double[] s = slope();
        int c = cols(k);
        int[] rows = nlRows();
        for (int i = 0; i < rows.length; i++) System.arraycopy(s, i * c, a0, rows[i] * c, c);
    }
}
