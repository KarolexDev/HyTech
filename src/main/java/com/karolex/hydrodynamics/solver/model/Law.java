package com.karolex.hydrodynamics.solver.model;

/**
 * The law of a node (theory, Section 1). A node with k edges and a additional variables brings
 * k + a relations over the columns [U_1 .. U_k, I_1 .. I_k, x_1 .. x_a], where I_j is the current
 * into the node through its edge j. All laws here are affine in the Laplace variable s: the
 * relations are (A0 + s A1) z = c, with a rate law x' = F written as s x = F. Parameters are real.
 */
public abstract class Law {
    /** The number of edges the law needs, or -1 for any number. */
    public abstract int legs();

    /** The number of additional variables. */
    public int extras() {
        return 0;
    }

    public final int rows(int k) {
        return k + extras();
    }

    public final int cols(int k) {
        return 2 * k + extras();
    }

    /**
     * Writes A0 and A1 for a node with k edges, both row-major rows(k) x cols(k), zero on entry.
     */
    public abstract void fill(int k, double[] a0, double[] a1);

    /** The right-hand side at harmonic h (0 = DC): re and im have rows(k) entries, zero on entry. */
    public void rhs(int k, int h, double[] re, double[] im) {
    }

    /** True if the law has a driver (a nonzero right-hand side at some harmonic). */
    public boolean drives() {
        return false;
    }

    /** The same law with its parameter scaled by f, or null if it has none to scale. */
    public Law scaled(double f) {
        return null;
    }

    /** The law's name and parameters, for export and for messages. */
    public abstract String describe();

    @Override
    public String toString() {
        return describe();
    }

    protected static void set(double[] m, int cols, int r, int c, double v) {
        m[r * cols + c] = v;
    }
}
