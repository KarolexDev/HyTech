package com.karolex.hydrodynamics.solver.solve;

import java.util.Arrays;

import com.karolex.hydrodynamics.solver.model.Assembly;
import com.karolex.hydrodynamics.solver.model.Network;
import com.karolex.hydrodynamics.solver.model.SingularNetwork;
import com.karolex.hydrodynamics.solver.num.Gmres;
import com.karolex.hydrodynamics.solver.num.SingularMatrix;
import com.karolex.hydrodynamics.solver.num.Sparse;
import com.karolex.hydrodynamics.solver.num.SparseLU;
import com.karolex.hydrodynamics.solver.regions.Tree;

/**
 * GMRES on the current system over slots, warm-started from the last solution, with a stored
 * factorization of an earlier system as preconditioner:
 *
 *   - exact (drop = 0): "Krylov on the old LU". A change of rank r leaves I + E_S D A0'^-1, a
 *     perturbation of the identity of rank r, so GMRES needs about r + 1 iterations;
 *   - incomplete (drop > 0): "Krylov with ILUT", no exact factorization at all.
 *
 * When GMRES needs more than `iterLimit` iterations after a change, the system is factorized anew.
 */
public final class Krylov extends Slotted {
    private final double drop;
    private final int iterLimit;
    private final double tol;
    private SparseLU m;
    private double[] x, value;
    private int baseIterations;
    private double dropNow;

    public Krylov(Network net, Tree tree, Point p, double drop, int iterLimit, double tol) {
        super(net, tree, p, Integer.MAX_VALUE / 2);
        this.drop = drop;
        this.dropNow = drop;
        this.iterLimit = iterLimit;
        this.tol = tol;
        init();
    }

    public String name() {
        return drop > 0 ? "Krylov + ILUT" : "Krylov on old LU";
    }

    private final LuOrder luOrder = new LuOrder();

    void factorBase(Sparse a0, Assembly asm) {
        try {
            m = luOrder.factor(net, tree, asm, a0, dropNow);
            // dropping lost a pivot: keep more of the factorization; none at all means no unique state
            while (m.fallbacks > 0 && dropNow > MIN_DROP) {
                dropNow = Math.max(MIN_DROP, dropNow / 100);
                m = luOrder.factor(net, tree, asm, a0, dropNow);
            }
            if (m.fallbacks > 0) throw new SingularMatrix(m.fallbacks + " pivots missing");
        } catch (SingularMatrix e) {
            throw new SingularNetwork("the network has no unique static state (" + e.getMessage() + ")");
        }
    }

    private static final double MIN_DROP = 1e-12;

    private void precondition(double[] r, double[] out) {
        System.arraycopy(r, 0, out, 0, n * w);
        double[] head = Arrays.copyOf(r, n0 * w);
        m.solve(head);
        System.arraycopy(head, 0, out, 0, n0 * w);
    }

    private Gmres.Result gmres(double[] rhs, double[] guess, int maxIter) {
        return Gmres.solve(this::mulCurrent, this::precondition, rhs, guess, n * w, cx, tol, 60, maxIter, this::absMulCurrent);
    }

    void solveFresh() {
        x = new double[n * w];
        if (drop == 0) {
            precondition(b, x);
            baseIterations = 0;
            stats.solves++;
        } else {
            Gmres.Result r = gmres(b, x, 2000);
            stats.iterations += r.iterations;
            baseIterations = r.iterations;
            if (!r.converged) {
                // the incomplete factorization is too coarse here: keep more of it
                if (dropNow > MIN_DROP) {
                    dropNow = Math.max(MIN_DROP, dropNow / 10);
                    fresh();
                    return;
                }
                throw new SingularNetwork("GMRES with ILUT does not converge (" + r.residual + "): no unique static state?");
            }
        }
        value = valuesFromSlots(x);
    }

    void solveCurrent() {
        x = Arrays.copyOf(x, n * w);
        int allowed = drop == 0 ? iterLimit : Math.max(baseIterations + iterLimit, 2 * baseIterations);
        Gmres.Result r = gmres(b, x, allowed);
        stats.iterations += r.iterations;
        if (!r.converged) {
            fresh();
            stats.factorizations++;
            return;
        }
        value = valuesFromSlots(x);
    }

    boolean solveSlots(double[] r, double[] xs) {
        Arrays.fill(xs, 0, n * w, 0.0);
        Gmres.Result res = gmres(r, xs, 400);
        stats.iterations += res.iterations;
        // near the rounding floor GMRES may stall a little above tol: that is good enough here
        if (res.converged || res.residual <= 1e-8) return true;
        // otherwise the caller factorizes anew; an incomplete factorization then keeps more
        if (drop > 0) dropNow = Math.max(MIN_DROP, dropNow / 10);
        return false;
    }

    public double[] values() {
        return value;
    }

    public void read(int e, double[] out) {
        for (int k = 0; k < w; k++) {
            out[k] = value[net.varU(e) * w + k];
            out[w + k] = value[net.varI(e) * w + k];
        }
    }
}
