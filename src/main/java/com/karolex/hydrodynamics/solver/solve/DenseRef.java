package com.karolex.hydrodynamics.solver.solve;

import java.util.Arrays;

import com.karolex.hydrodynamics.solver.model.Assembly;
import com.karolex.hydrodynamics.solver.model.Law;
import com.karolex.hydrodynamics.solver.model.Network;
import com.karolex.hydrodynamics.solver.model.SingularNetwork;
import com.karolex.hydrodynamics.solver.num.DenseLU;
import com.karolex.hydrodynamics.solver.num.SingularMatrix;
import com.karolex.hydrodynamics.solver.num.Sparse;

/** The reference for the tests: the whole system as a dense matrix, LU with partial pivoting. */
public final class DenseRef implements Solver {
    private final Network net;
    private final Point p;
    private final int w;
    private boolean dirty = true;
    private Assembly asm;
    private DenseLU lu;
    private double[] value;
    private final Stats stats = new Stats();

    public DenseRef(Network net, Point p) {
        this.net = net;
        this.p = p;
        this.w = p.complex() ? 2 : 1;
        net.addListener(this);
        update();
    }

    public String name() {
        return "dense LU";
    }

    public boolean complex() {
        return w == 2;
    }

    public void update() {
        if (!dirty) return;
        asm = new Assembly(net);
        Sparse a = asm.at(p.sre, p.sim);
        int n = asm.n;
        double[] d = new double[n * n * w];
        for (int j = 0; j < n; j++)
            for (int q = a.ptr[j]; q < a.ptr[j + 1]; q++)
                for (int k = 0; k < w; k++) d[(a.idx[q] + j * n) * w + k] += a.val[q * w + k];
        try {
            lu = new DenseLU(d, n, w == 2);
        } catch (SingularMatrix e) {
            throw new SingularNetwork("dense LU: " + e.getMessage());
        }
        double[] b = asm.rhs(p.h, w == 2);
        lu.solve(b, 1);
        value = new double[net.nvars() * w];
        scatter(b, value);
        dirty = false;
    }

    private void scatter(double[] x, double[] out) {
        Arrays.fill(out, Double.NaN);
        for (int c = 0; c < asm.n; c++) for (int k = 0; k < w; k++) out[asm.colVar[c] * w + k] = x[c * w + k];
    }

    public Stats stats() {
        return stats;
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

    public void solve(double[] rhs, double[] x) {
        double[] b = Arrays.copyOf(rhs, asm.n * w);
        lu.solve(b, 1);
        scatter(b, x);
    }

    public void close() {
        net.removeListener(this);
    }

    public void lawChanged(int node, Law old, int oldX) {
        dirty = true;
    }

    public void nodeAdded(int node, int near) {
        dirty = true;
    }

    public void edgeAdded(int edge) {
        dirty = true;
    }

    public void edgeRemoving(int edge) {
        dirty = true;
    }

    public void nodeRemoving(int node) {
        dirty = true;
    }
}
