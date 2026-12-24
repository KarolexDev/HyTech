package com.karolex.hydrodynamics.solver.solve;

import com.karolex.hydrodynamics.solver.model.Network;

/**
 * A static solver for one network at one point (DC, or one value of s). It listens to the
 * network's edits and brings itself up to date in {@link #update()}.
 *
 * Vectors follow two numberings: right-hand sides use the canonical rows of
 * {@link Network#rowStart()}, values use variable ids. Both are real (one double per entry) or
 * complex (two, interleaved), as {@link #complex()} says.
 */
public interface Solver extends Network.Listener {
    String name();

    boolean complex();

    /** Brings the solution up to date after edits. */
    void update();

    /** The work of the last update. */
    Stats stats();

    /** All values, indexed by variable id; entries of variables no longer in use are meaningless. */
    double[] values();

    /** U and I of an edge into out[0 .. 2w): computed lazily where the method allows. */
    void read(int edge, double[] out);

    /**
     * Solves the current system for another right-hand side (canonical rows) into x (variable
     * ids). Needs an up-to-date solver.
     */
    void solve(double[] rhs, double[] x);

    /** Stops listening to the network. */
    void close();
}
