package com.karolex.hydrodynamics.grid.api;

import java.util.Map;

/**
 * The values of one element at engine time `time`. Per port, in the order of the element's ports:
 * the potential (head in m, or U in V) and the flow into the element through that port (L/s or A).
 * `values` holds what else the kind has, by key: "level" (m), "volume" (L), "pressure" (kPa,
 * gauge), "charge" (A s), "soc" (0..1), "omega" (rotor, as flow L/s), "frequency" (Hz), "power"
 * (W), "emf" (V), "closed" / "on" / "open" (state), "ac" (1 on an AC island). `burnt`: the element
 * is out of service after an overload.
 *
 * On an AC island `potential` and `flow` are the real parts of the RMS phasors and `potentialIm`, `flowIm` the
 * imaginary parts, against the island's reference phase (L1 of its leading source); elsewhere those are zero.
 */
public record Reading(long id, ElementKind kind, double time, double[] potential, double[] flow,
                      Map<String, Double> values, boolean burnt,
                      double[] potentialIm, double[] flowIm) {
    /** A reading without phase angles. */
    public Reading(long id, ElementKind kind, double time, double[] potential, double[] flow,
                   Map<String, Double> values, boolean burnt) {
        this(id, kind, time, potential, flow, values, burnt, new double[potential.length], new double[flow.length]);
    }
}
