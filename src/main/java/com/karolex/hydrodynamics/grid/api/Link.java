package com.karolex.hydrodynamics.grid.api;

/** Port `portA` of element `a` touches port `portB` of element `b` (same conductor, facing faces). */
public record Link(long a, int portA, long b, int portB) {
}
