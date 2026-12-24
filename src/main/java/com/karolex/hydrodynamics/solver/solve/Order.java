package com.karolex.hydrodynamics.solver.solve;

import com.karolex.hydrodynamics.solver.model.Network;
import com.karolex.hydrodynamics.solver.regions.Region;
import com.karolex.hydrodynamics.solver.regions.Tree;

/**
 * The elimination order of the regions for a sparse LU: columns by the region where their variable
 * is eliminated (children before parents: a nested dissection), rows preferred by the leaf of their
 * node. So LU and regions eliminate in the same order.
 */
public final class Order {
    private Order() {
    }

    public static int[] columns(Network net, Tree tree, int[] colVar) {
        int n = colVar.length;
        int[] order = new int[n];
        if (tree == null) {
            for (int i = 0; i < n; i++) order[i] = i;
            return order;
        }
        int R = tree.regions.length;
        int[] key = new int[n];
        int[] count = new int[R + 1];
        for (int c = 0; c < n; c++) {
            Region r = tree.ownerOfVar(net, colVar[c]);
            key[c] = r.index;
            count[r.index + 1]++;
        }
        for (int i = 0; i < R; i++) count[i + 1] += count[i];
        for (int c = 0; c < n; c++) order[count[key[c]]++] = c;
        return order;
    }

    public static int[] rows(Network net, Tree tree, int[] rowNode) {
        int[] pref = new int[rowNode.length];
        if (tree == null) return pref;
        for (int r = 0; r < rowNode.length; r++) pref[r] = tree.leaf(rowNode[r]).index;
        return pref;
    }
}
