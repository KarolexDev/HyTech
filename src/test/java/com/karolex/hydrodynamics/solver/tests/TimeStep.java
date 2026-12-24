package com.karolex.hydrodynamics.solver.tests;

import java.util.Arrays;

import com.karolex.hydrodynamics.solver.model.Assembly;
import com.karolex.hydrodynamics.solver.model.Block;
import com.karolex.hydrodynamics.solver.model.Network;
import com.karolex.hydrodynamics.solver.model.NonlinearLaw;
import com.karolex.hydrodynamics.solver.num.Sparse;
import com.karolex.hydrodynamics.solver.num.SparseLU;

/**
 * Backward Euler for A0 z + A1 z' + N(z) = b(t), only to check the static methods: from z0 at t0,
 * `steps` steps to t1, Newton in every step (one step for linear networks). Vectors in the column
 * order of the assembly made at construction.
 */
final class TimeStep {
    final Network net;
    final Assembly asm;
    final int n, H;
    final double omega;
    final double[][] B;       // complex rhs per harmonic 0..H
    final boolean[] nlRow;
    final int[] nlNodes;

    TimeStep(Network net, double omega, int H) {
        this.net = net;
        this.asm = new Assembly(net);
        this.n = asm.n;
        this.omega = omega;
        this.H = H;
        B = new double[H + 1][];
        for (int h = 0; h <= H; h++) B[h] = asm.rhs(h, true);
        nlRow = new boolean[n];
        int cnt = 0;
        int[] nodes = new int[net.nodeIds()];
        for (int v = 0; v < net.nodeIds(); v++) {
            if (!net.alive(v) || asm.rowStart[v] < 0 || !(net.law(v) instanceof NonlinearLaw l)) continue;
            for (int r : l.nlRows()) nlRow[asm.rowStart[v] + r] = true;
            nodes[cnt++] = v;
        }
        nlNodes = Arrays.copyOf(nodes, cnt);
    }

    double[] b(double t) {
        double[] out = new double[n];
        for (int h = 0; h <= H; h++) {
            double c = Math.cos(h * omega * t), s = Math.sin(h * omega * t);
            for (int i = 0; i < n; i++) out[i] += B[h][2 * i] * c - B[h][2 * i + 1] * s;
        }
        return out;
    }

    /** Residual and Jacobian of one step: A0 z + A1 (z - zp) / dt + N(z) - b. */
    private Sparse step(double[] z, double[] zp, double dt, double[] bt, double[] F) {
        Sparse.Builder jb = new Sparse.Builder(n, n, false, asm.a0.nnz() + asm.a1.nnz() + 16);
        Arrays.fill(F, 0);
        for (int j = 0; j < n; j++) {
            for (int p = asm.a0.ptr[j]; p < asm.a0.ptr[j + 1]; p++) {
                int i = asm.a0.idx[p];
                if (nlRow[i]) continue;
                F[i] += asm.a0.val[p] * z[j];
                jb.add(i, j, asm.a0.val[p]);
            }
            for (int p = asm.a1.ptr[j]; p < asm.a1.ptr[j + 1]; p++) {
                int i = asm.a1.idx[p];
                if (nlRow[i]) continue;
                F[i] += asm.a1.val[p] * (z[j] - zp[j]) / dt;
                jb.add(i, j, asm.a1.val[p] / dt);
            }
        }
        for (int i = 0; i < n; i++) if (!nlRow[i]) F[i] -= bt[i];
        for (int v : nlNodes) {
            NonlinearLaw l = (NonlinearLaw) net.law(v);
            Block bl = net.block(v);
            double[] zl = new double[bl.cols];
            for (int c = 0; c < bl.cols; c++) zl[c] = z[asm.varCol[bl.var[c]]];
            int[] rows = l.nlRows();
            double[] g = new double[rows.length], dg = new double[rows.length * bl.cols];
            l.eval(zl, g, dg);
            for (int r = 0; r < rows.length; r++) {
                int row = asm.rowStart[v] + rows[r];
                F[row] = g[r];
                for (int c = 0; c < bl.cols; c++) if (dg[r * bl.cols + c] != 0) jb.add(row, asm.varCol[bl.var[c]], dg[r * bl.cols + c]);
            }
        }
        return jb.build();
    }

    double[] run(double[] z0, double t0, double t1, int steps) {
        double dt = (t1 - t0) / steps;
        double[] z = z0.clone(), F = new double[n];
        SparseLU lin = null;
        for (int k = 1; k <= steps; k++) {
            double[] zp = z.clone();
            double[] bt = b(t0 + k * dt);
            for (int it = 0; it < 50; it++) {
                Sparse J = step(z, zp, dt, bt, F);
                double fn = 0;
                for (double f : F) fn = Math.max(fn, Math.abs(f));
                if (fn < 1e-13 && it > 0) break;
                SparseLU lu = nlNodes.length == 0 ? (lin != null ? lin : (lin = SparseLU.factor(J, null, null))) : SparseLU.factor(J, null, null);
                double[] d = F.clone();
                lu.solve(d);
                for (int i = 0; i < n; i++) z[i] -= d[i];
                if (nlNodes.length == 0) break;
            }
        }
        return z;
    }

    /** Richardson: 2 z(dt/2) - z(dt), second order. */
    double[] runRichardson(double[] z0, double t0, double t1, int steps) {
        double[] a = run(z0, t0, t1, steps), b = run(z0, t0, t1, 2 * steps);
        double[] out = new double[n];
        for (int i = 0; i < n; i++) out[i] = 2 * b[i] - a[i];
        return out;
    }
}
