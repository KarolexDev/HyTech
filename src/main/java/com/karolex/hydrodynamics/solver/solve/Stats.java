package com.karolex.hydrodynamics.solver.solve;

/** The work of one update (or of the construction). */
public final class Stats {
    public int factorizations;   // full factorizations (or rebuilt bases)
    public int solves;           // solves with stored factors (or path solves for regions)
    public int rows;             // rows that differ from the factorized system (low-rank methods)
    public int iterations;       // Krylov iterations
    public int reduced;          // regions eliminated again
    public int refreshed;        // regions whose right-hand side alone was redone
    public int recovered;        // regions recovered on the way down

    @Override
    public String toString() {
        return "factorizations " + factorizations + ", solves " + solves + ", rows " + rows + ", iterations " + iterations
                + ", reduced " + reduced + ", refreshed " + refreshed + ", recovered " + recovered;
    }
}
