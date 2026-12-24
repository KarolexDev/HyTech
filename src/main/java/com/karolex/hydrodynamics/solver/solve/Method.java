package com.karolex.hydrodynamics.solver.solve;

import com.karolex.hydrodynamics.solver.model.Network;
import com.karolex.hydrodynamics.solver.regions.Tree;

/** The solving methods, with the settings used in the tests and benchmarks. */
public enum Method {
    LU("lu", "LU anew"),
    PATCHED("patched", "patched LU"),
    REGIONS("regions", "regions"),
    PATCHED_REGIONS("pregions", "patched regions"),
    KRYLOV_LU("krylu", "Krylov on old LU"),
    KRYLOV_ILUT("ilut", "Krylov + ILUT"),
    DENSE("dense", "dense LU");

    public final String key, label;

    /** Rows of difference before a patched method factorizes anew. */
    public static int LIMIT = 32;
    /** Krylov iterations after a change before the old LU is replaced. */
    public static int KRYLOV_ITERATIONS = 16;
    /** Relative residual of the Krylov methods. */
    public static double KRYLOV_TOL = 1e-12;
    /** Drop tolerance of the incomplete LU. */
    public static double ILUT_DROP = 1e-3;

    Method(String key, String label) {
        this.key = key;
        this.label = label;
    }

    /** Regions are lazy here; their `values()` recovers everything. */
    public Solver create(Network net, Tree tree, Point p) {
        return switch (this) {
            case LU -> new LuAnew(net, tree, p);
            case PATCHED -> new PatchedLu(net, tree, p, LIMIT);
            case REGIONS -> new Regions(net, tree, p, 0, true);
            case PATCHED_REGIONS -> new PatchedRegions(net, tree, p, LIMIT);
            case KRYLOV_LU -> new Krylov(net, tree, p, 0, KRYLOV_ITERATIONS, KRYLOV_TOL);
            case KRYLOV_ILUT -> new Krylov(net, tree, p, ILUT_DROP, 20, KRYLOV_TOL);
            case DENSE -> new DenseRef(net, p);
        };
    }

    public boolean lazy() {
        return this == REGIONS || this == PATCHED_REGIONS;
    }

    public static Method of(String key) {
        for (Method m : values()) if (m.key.equals(key) || m.name().equalsIgnoreCase(key)) return m;
        throw new IllegalArgumentException("unknown method " + key);
    }
}
