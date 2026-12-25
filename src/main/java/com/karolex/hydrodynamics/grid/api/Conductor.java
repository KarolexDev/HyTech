package com.karolex.hydrodynamics.grid.api;

/**
 * What a port carries. Two ports can be linked only if their conductors match. A cable face is several
 * ports on the same face, one per conductor of the cable:
 * <ul>
 * <li>1 phase or DC: CABLE_A (L1 or plus, red) and CABLE_B (neutral or minus, blue);</li>
 * <li>2 phases: CABLE_A (L1), CABLE_L2 (yellow) and CABLE_B (N);</li>
 * <li>3 phases: CABLE_A (L1), CABLE_L2, CABLE_L3 (green) and CABLE_B (N).</li>
 * </ul>
 * The order of the constants is saved in worlds: only append.
 */
public enum Conductor {
    WATER(Domain.WATER),
    WIRE(Domain.ELECTRIC),
    CABLE_A(Domain.ELECTRIC),
    CABLE_B(Domain.ELECTRIC),
    CABLE_L2(Domain.ELECTRIC),
    CABLE_L3(Domain.ELECTRIC);

    public final Domain domain;

    Conductor(Domain domain) {
        this.domain = domain;
    }
}
