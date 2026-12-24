package com.karolex.hydrodynamics.solver.solve;

import java.util.Arrays;

import com.karolex.hydrodynamics.solver.model.Assembly;
import com.karolex.hydrodynamics.solver.model.Network;
import com.karolex.hydrodynamics.solver.model.SingularNetwork;
import com.karolex.hydrodynamics.solver.num.DenseLU;
import com.karolex.hydrodynamics.solver.num.SingularMatrix;
import com.karolex.hydrodynamics.solver.num.Sparse;
import com.karolex.hydrodynamics.solver.num.SparseLU;
import com.karolex.hydrodynamics.solver.regions.Tree;

/**
 * Sparse LU with low-rank corrections (Woodbury, the compensation method): after a change, a few
 * solves with the stored factors,
 *
 *     x = y - Z (I + D Z)^-1 D y,     y = A0'^-1 b,  Z = A0'^-1 E_S.
 *
 * Each row that joins S costs one solve (a column of Z); the rest is dense work of size |S|.
 */
public final class PatchedLu extends Slotted {
    private SparseLU lu;
    private double[] y, yFor, x, value;
    private double[][] zt = new double[0][];
    private DenseLU cap;

    public PatchedLu(Network net, Tree tree, Point p, int limit) {
        super(net, tree, p, limit);
        init();
    }

    public String name() {
        return "patched LU";
    }

    private final LuOrder luOrder = new LuOrder();

    void factorBase(Sparse a0, Assembly asm) {
        try {
            lu = luOrder.factor(net, tree, asm, a0, 0);
        } catch (SingularMatrix e) {
            throw new SingularNetwork("the network has no unique static state (" + e.getMessage() + ")");
        }
    }

    /** A0'^-1 r: the factors on the base slots, the identity on added ones. */
    private double[] baseSolve(double[] r) {
        double[] out = Arrays.copyOf(r, n * w);
        double[] head = Arrays.copyOf(r, n0 * w);
        lu.solve(head);
        System.arraycopy(head, 0, out, 0, n0 * w);
        return out;
    }

    void solveFresh() {
        y = baseSolve(b);
        yFor = b.clone();
        zt = new double[limit + 8][];
        cap = null;
        x = y.clone();
        value = valuesFromSlots(x);
        stats.solves++;
    }

    void moveZ(int from, int to) {
        zt[to] = zt[from];
        zt[from] = null;
    }

    void solveCurrent() {
        int k = order.size;
        stats.rows = k;
        if (zt.length < k) zt = Arrays.copyOf(zt, 2 * k);
        for (int slot : pending) {
            int i = where.get(slot);
            if (slot < n0) {
                double[] e = new double[n0 * w];
                e[slot * w] = 1;
                lu.solve(e);
                zt[i] = Arrays.copyOf(e, n * w);
                stats.solves++;
            } else {
                zt[i] = new double[n * w];
                zt[i][slot * w] = 1;
            }
        }
        pending.clear();
        for (int j = 0; j < k; j++) if (zt[j].length < n * w) zt[j] = Arrays.copyOf(zt[j], n * w);
        if (yFor.length != b.length || !Arrays.equals(b, yFor)) {
            y = baseSolve(b);
            yFor = b.clone();
            stats.solves++;
        }
        x = correct(y, true);
        value = valuesFromSlots(x);
    }

    /** y - Z (I + D Z)^-1 D y; with `factor`, (I + D Z) is formed and factorized first. */
    private double[] correct(double[] yy, boolean factor) {
        int k = order.size;
        if (k == 0) {
            if (factor) cap = null;
            return yy.clone();
        }
        double[] dy = new double[k * w];
        double[] dz = factor ? new double[k * k * w] : null;
        for (int i = 0; i < k; i++) {
            Row d = dRow(order.get(i));
            for (int q = 0; q < d.c.length; q++) {
                int c = d.c[q];
                if (cx) {
                    double vr = d.v[2 * q], vi = d.v[2 * q + 1];
                    dy[2 * i] += vr * yy[2 * c] - vi * yy[2 * c + 1];
                    dy[2 * i + 1] += vr * yy[2 * c + 1] + vi * yy[2 * c];
                    if (factor) {
                        for (int j = 0; j < k; j++) {
                            double zr = zt[j][2 * c], zi = zt[j][2 * c + 1];
                            dz[2 * (i + j * k)] += vr * zr - vi * zi;
                            dz[2 * (i + j * k) + 1] += vr * zi + vi * zr;
                        }
                    }
                } else {
                    double v = d.v[q];
                    dy[i] += v * yy[c];
                    if (factor) for (int j = 0; j < k; j++) dz[i + j * k] += v * zt[j][c];
                }
            }
        }
        if (factor) {
            for (int i = 0; i < k; i++) dz[(i + i * k) * w] += 1;
            try {
                cap = new DenseLU(dz, k, cx);
            } catch (SingularMatrix e) {
                throw new SingularNetwork("the changed network has no unique static state");
            }
        }
        cap.solve(dy, 1);
        double[] out = yy.clone();
        for (int j = 0; j < k; j++) {
            double[] z = zt[j];
            if (cx) {
                double wr = dy[2 * j], wi = dy[2 * j + 1];
                for (int t = 0; t < n; t++) {
                    out[2 * t] -= wr * z[2 * t] - wi * z[2 * t + 1];
                    out[2 * t + 1] -= wr * z[2 * t + 1] + wi * z[2 * t];
                }
            } else {
                double wv = dy[j];
                if (wv == 0) continue;
                for (int t = 0; t < n; t++) out[t] -= wv * z[t];
            }
        }
        return out;
    }

    boolean solveSlots(double[] r, double[] xs) {
        double[] out = correct(baseSolve(r), false);
        System.arraycopy(out, 0, xs, 0, n * w);
        return true;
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
