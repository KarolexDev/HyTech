package com.karolex.hydrodynamics.grid.api;

/** The two kinds of network. Water: potential = head H in m, flow Q in L/s. Electric: U in V (RMS on AC grids), I in A. */
public enum Domain {
    WATER,
    ELECTRIC
}
