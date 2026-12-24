package com.karolex.hydrodynamics.grid.sim;

import com.karolex.hydrodynamics.solver.num.IntList;

/**
 * Something with guards in an island: an element or a water link. Its pieces must agree with the
 * solution they produce; between events its margins stay non-negative.
 */
interface Unit {
    /** Switches every piece that disagrees with the solution (beyond the hysteresis); true if one did. */
    default boolean fixPieces(View v) {
        return false;
    }

    /**
     * The smallest margin of the guards of the current pieces, limits and look bands: >= 0 while
     * nothing has to happen, < 0 once an event is due.
     */
    default double margin(View v) {
        return Double.POSITIVE_INFINITY;
    }

    /** Adds the solver variables that {@link #margin} reads. */
    default void monitor(IntList vars) {
    }
}
