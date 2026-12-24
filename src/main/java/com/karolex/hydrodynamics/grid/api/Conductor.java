package com.karolex.hydrodynamics.grid.api;

/**
 * What a port carries. Two ports can be linked only if their conductors match. A cable face is two
 * ports on the same face: CABLE_A links to CABLE_A, CABLE_B to CABLE_B.
 */
public enum Conductor {
    WATER(Domain.WATER),
    WIRE(Domain.ELECTRIC),
    CABLE_A(Domain.ELECTRIC),
    CABLE_B(Domain.ELECTRIC);

    public final Domain domain;

    Conductor(Domain domain) {
        this.domain = domain;
    }
}
