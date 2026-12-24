package com.karolex.hydrodynamics.grid.sim;

/**
 * What guards and readings see at one moment: solver variables (by variable id) and stored
 * quantities (by state slot). Backed by a static solution, or by the closed form of a segment.
 */
interface View {
    double v(int var);

    double x(int slot);
}
