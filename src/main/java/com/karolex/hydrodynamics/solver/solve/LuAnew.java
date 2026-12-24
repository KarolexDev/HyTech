package com.karolex.hydrodynamics.solver.solve;

import java.util.Arrays;

import com.karolex.hydrodynamics.solver.model.Assembly;
import com.karolex.hydrodynamics.solver.model.Law;
import com.karolex.hydrodynamics.solver.model.Network;
import com.karolex.hydrodynamics.solver.model.SingularNetwork;
import com.karolex.hydrodynamics.solver.num.SingularMatrix;
import com.karolex.hydrodynamics.solver.num.Sparse;
import com.karolex.hydrodynamics.solver.num.SparseLU;
import com.karolex.hydrodynamics.solver.regions.Tree;

/** Solving anew: after any change, assemble and factorize the whole system (sparse LU). */
public final class LuAnew implements Solver {
    private final Network net;
    private final Tree tree;
    private final Point p;
    private final int w;
    private boolean dirty = true;
    private Assembly asm;
    private SparseLU lu;
    private double[] value;
    private Stats stats = new Stats();

    public LuAnew(Network net, Tree tree, Point p) {
        this.net = net;
        this.tree = tree;
        this.p = p;
        this.w = p.complex() ? 2 : 1;
        net.addListener(this);
        update();
    }

    public String name() {
        return "LU anew";
    }

    public boolean complex() {
        return w == 2;
    }

    private final LuOrder luOrder = new LuOrder();

    public void update() {
        stats = new Stats();
        if (!dirty) return;
        asm = new Assembly(net);
        Sparse a = asm.at(p.sre, p.sim);
        try {
            lu = luOrder.factor(net, tree, asm, a, 0);
        } catch (SingularMatrix e) {
            throw new SingularNetwork("the network has no unique static state (" + e.getMessage() + ")");
        }
        double[] b = asm.rhs(p.h, w == 2);
        lu.solve(b);
        value = scatter(b, new double[net.nvars() * w]);
        stats.factorizations = 1;
        stats.solves = 1;
        dirty = false;
    }

    private double[] scatter(double[] x, double[] out) {
        Arrays.fill(out, Double.NaN);
        for (int c = 0; c < asm.n; c++) for (int k = 0; k < w; k++) out[asm.colVar[c] * w + k] = x[c * w + k];
        return out;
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
        lu.solve(b);
        scatter(b, x);
    }

    public int factorNonzeros() {
        return lu.nnz();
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
