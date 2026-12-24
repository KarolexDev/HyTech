package com.karolex.hydrodynamics.grid.api;

/**
 * One port of an element: where it is and what it carries. `index` is the port's position in
 * {@link ElementSpec#ports()}; `role` names its meaning for elements whose ports differ (see
 * {@link ElementKind}), else "". `elevation` (m) is the bottom of the opening for WATER ports
 * ({@link Face#elevation}), NaN for electric ones.
 */
public record PortSpec(int index, Conductor conductor, BlockPos block, Face face, double elevation, String role) {
}
