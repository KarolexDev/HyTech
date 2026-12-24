package com.karolex.hydrodynamics.solver.solve;

import com.karolex.hydrodynamics.solver.model.Assembly;
import com.karolex.hydrodynamics.solver.model.Network;
import com.karolex.hydrodynamics.solver.num.MinDegree;
import com.karolex.hydrodynamics.solver.num.Sparse;
import com.karolex.hydrodynamics.solver.num.SparseLU;
import com.karolex.hydrodynamics.solver.regions.Tree;

/**
 * The column order of the LU-based methods. Two candidates: the order of the regions (free, a
 * nested dissection along the network's geometry) and approximate minimum degree (as COLAMD;
 * {@link MinDegree}). At the first factorization both are tried, minimum degree first and the
 * regions' order with minimum degree's time as its deadline; the faster one is kept for every later
 * factorization. Rows pivot by magnitude (partial pivoting): with a column order computed for
 * A^T A, fill stays bounded whatever the rows, and growth stays small.
 */
final class LuOrder {
    private int choice = -1;            // -1 undecided, 0 regions, 1 minimum degree

    SparseLU factor(Network net, Tree tree, Assembly asm, Sparse a, double drop) {
        if (choice < 0) {
            long t0 = System.nanoTime();
            SparseLU md = SparseLU.factor(a, MinDegree.columns(a), null, 1.0, drop);
            long t1 = System.nanoTime();
            if (tree == null) {
                choice = 1;
                return md;
            }
            SparseLU rg = SparseLU.factorWithin(a, Order.columns(net, tree, asm.colVar), null, 1.0, drop, t1 + (t1 - t0));
            long t2 = System.nanoTime();
            if (rg != null && t2 - t1 < t1 - t0) {
                choice = 0;
                return rg;
            }
            choice = 1;
            return md;
        }
        int[] q = choice == 1 ? MinDegree.columns(a) : Order.columns(net, tree, asm.colVar);
        return SparseLU.factor(a, q, null, 1.0, drop);
    }

    String name() {
        return choice == 1 ? "minimum degree" : choice == 0 ? "regions" : "undecided";
    }
}
