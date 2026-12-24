package com.karolex.hydrodynamics.solver.model;

import java.util.Arrays;

import com.karolex.hydrodynamics.solver.num.Sparse;

/**
 * All relations of the network in one sparse system (A0 + s A1) z = c: rows in the canonical order
 * of {@link Network#rowStart()}, columns the variables in use, in increasing id.
 */
public final class Assembly {
    public final Network net;
    public final int n;
    public final int[] rowStart, rowNode, colVar, varCol;
    public final Sparse a0, a1;

    public Assembly(Network net) {
        this.net = net;
        net.check();
        int[] rs = net.rowStart();
        rowStart = Arrays.copyOf(rs, net.nodeIds());
        int rows = net.rowCount();
        rowNode = new int[rows];
        int nv = net.nvars();
        boolean[] used = new boolean[nv];
        Block[] blocks = new Block[net.nodeIds()];
        int nnz = 0;
        for (int v = 0; v < net.nodeIds(); v++) {
            if (rowStart[v] < 0) continue;
            Block b = net.block(v);
            blocks[v] = b;
            for (int r = 0; r < b.rows; r++) rowNode[rowStart[v] + r] = v;
            for (int c = 0; c < b.cols; c++) used[b.var[c]] = true;
            nnz += b.rows * b.cols;
        }
        int count = 0;
        for (int i = 0; i < nv; i++) if (used[i]) count++;
        if (count != rows) throw new SingularNetwork(rows + " relations for " + count + " variables");
        n = rows;
        colVar = new int[n];
        varCol = new int[nv];
        Arrays.fill(varCol, -1);
        int c = 0;
        for (int i = 0; i < nv; i++) {
            if (used[i]) {
                colVar[c] = i;
                varCol[i] = c++;
            }
        }
        Sparse.Builder b0 = new Sparse.Builder(n, n, false, nnz / 2), b1 = new Sparse.Builder(n, n, false, 16);
        for (int v = 0; v < blocks.length; v++) {
            Block b = blocks[v];
            if (b == null) continue;
            int r0 = rowStart[v];
            for (int r = 0; r < b.rows; r++) {
                for (int k = 0; k < b.cols; k++) {
                    double x0 = b.a0[r * b.cols + k], x1 = b.a1[r * b.cols + k];
                    if (x0 != 0) b0.add(r0 + r, varCol[b.var[k]], x0);
                    if (x1 != 0) b1.add(r0 + r, varCol[b.var[k]], x1);
                }
            }
        }
        a0 = b0.build();
        a1 = b1.build();
    }

    /** A0 + s A1, real if s is real. */
    public Sparse at(double sre, double sim) {
        boolean cx = sim != 0;
        Sparse.Builder b = new Sparse.Builder(n, n, cx, a0.nnz() + a1.nnz());
        for (int j = 0; j < n; j++) {
            for (int p = a0.ptr[j]; p < a0.ptr[j + 1]; p++) b.add(a0.idx[p], j, a0.val[p]);
            if (sre != 0 || sim != 0)
                for (int p = a1.ptr[j]; p < a1.ptr[j + 1]; p++) b.add(a1.idx[p], j, sre * a1.val[p], sim * a1.val[p]);
        }
        return b.build();
    }

    /** The right-hand side at harmonic h, width 1 (real) or 2 (complex, interleaved). */
    public double[] rhs(int h, boolean cx) {
        return rhs(net, h, cx);
    }

    /** The canonical right-hand side of the network as it is now. */
    public static double[] rhs(Network net, int h, boolean cx) {
        int[] rs = net.rowStart();
        int rows = net.rowCount();
        int w = cx ? 2 : 1;
        double[] out = new double[rows * w];
        double[] re = new double[8], im = new double[8];
        for (int v = 0; v < net.nodeIds(); v++) {
            if (rs[v] < 0 || !net.law(v).drives()) continue;
            int m = net.degree(v) + net.law(v).extras();
            if (re.length < m) {
                re = new double[m];
                im = new double[m];
            }
            double[] r = Arrays.copyOf(re, m), i = Arrays.copyOf(im, m);
            net.rhs(v, h, r, i);
            for (int k = 0; k < m; k++) {
                out[(rs[v] + k) * w] = r[k];
                if (cx) out[(rs[v] + k) * w + 1] = i[k];
                else if (i[k] != 0) throw new IllegalArgumentException("complex drive in a real system");
            }
        }
        return out;
    }
}
