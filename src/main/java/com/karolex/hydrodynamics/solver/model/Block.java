package com.karolex.hydrodynamics.solver.model;

/**
 * A node's relations in global variables: A0 and A1 (row-major rows x cols) over the variable ids
 * `var`, with the signs of the currents already applied (an edge's current enters its head with +I
 * and its tail with -I).
 */
public final class Block {
    public final int node, rows, cols;
    public final int[] var;
    public final double[] a0, a1;

    public Block(int node, int rows, int cols, int[] var, double[] a0, double[] a1) {
        this.node = node;
        this.rows = rows;
        this.cols = cols;
        this.var = var;
        this.a0 = a0;
        this.a1 = a1;
    }

    /** Entry (r, c) of A0 + s A1 at real s. */
    public double at(int r, int c, double s) {
        return a0[r * cols + c] + s * a1[r * cols + c];
    }
}
