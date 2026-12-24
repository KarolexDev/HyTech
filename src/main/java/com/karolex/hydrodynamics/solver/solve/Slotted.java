package com.karolex.hydrodynamics.solver.solve;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import com.karolex.hydrodynamics.solver.model.Assembly;
import com.karolex.hydrodynamics.solver.model.Block;
import com.karolex.hydrodynamics.solver.model.Law;
import com.karolex.hydrodynamics.solver.model.Network;
import com.karolex.hydrodynamics.solver.model.SingularNetwork;
import com.karolex.hydrodynamics.solver.num.IntList;
import com.karolex.hydrodynamics.solver.num.Sparse;
import com.karolex.hydrodynamics.solver.regions.Tree;

/**
 * The system in slots, shared by the methods that keep one factorized system and treat changes as
 * replaced rows (port of netsolve/patched.py):
 *
 *     A = A0' + E_S D       (E_S picks the rows S, D holds their differences).
 *
 * Variables and relations live in slots, so that the system keeps its shape when parts are added
 * or removed. A variable keeps its column for good (ids are never reused). A removed variable is
 * pinned to zero by a row of its own, in a row slot that a removed relation left free. Added
 * variables and relations get new slots; the factorized system A0' treats them as the identity.
 * When S has more than `limit` rows, the system is assembled and factorized anew.
 *
 * Subclasses decide how to factorize (the base) and how to solve with A.
 */
abstract class Slotted implements Solver {
    final Network net;
    final Tree tree;
    final Point p;
    final boolean cx;
    final int w;
    final int limit;

    int n0, n;
    int[] bp, bi;            // base rows (CSR over column slots), n0 rows
    double[] bx;
    int[] col = new int[0];            // variable id -> column slot, or -1
    IntList varAt = new IntList();     // column slot -> variable id
    int[][] slotOf = new int[0][];     // node -> the slots of its rows, in law order
    boolean[] pinned = new boolean[0]; // by variable id
    final HashMap<Integer, Row> cur = new HashMap<>();
    double[] b = new double[0];        // right-hand side by slot
    final IntList order = new IntList();               // S, in the order of the columns of Z
    final HashMap<Integer, Integer> where = new HashMap<>();
    final LinkedHashSet<Integer> pending = new LinkedHashSet<>();
    private final LinkedHashSet<Integer> touched = new LinkedHashSet<>();
    private final HashSet<Integer> dead = new HashSet<>();
    private int known;
    Stats stats = new Stats();
    Assembly baseAsm;

    /** A row over column slots, with its right-hand side. */
    static final class Row {
        final int[] c;
        final double[] v;
        final double rr, ri;

        Row(int[] c, double[] v, double rr, double ri) {
            this.c = c;
            this.v = v;
            this.rr = rr;
            this.ri = ri;
        }
    }

    Slotted(Network net, Tree tree, Point p, int limit) {
        net.check();
        this.net = net;
        this.tree = tree;
        this.p = p;
        this.cx = p.complex();
        this.w = cx ? 2 : 1;
        this.limit = limit;
    }

    /** Subclasses call this at the end of their constructor. */
    final void init() {
        net.addListener(this);
        fresh();
        stats.factorizations = 1;
    }

    // ------------------------------------------------------------------ what subclasses provide
    /** Factorize the base system A0 (n0 x n0, assembled now). */
    abstract void factorBase(Sparse a0, Assembly asm);

    /** Solve right after factorizing: S is empty. */
    abstract void solveFresh();

    /** Solve after an update that did not refactorize. */
    abstract void solveCurrent();

    /** Solve A xs = r over slots; false if an iterative solve did not reach its tolerance. */
    abstract boolean solveSlots(double[] r, double[] xs);

    /** Column `from` of Z moves to `to` (a slot left S). */
    void moveZ(int from, int to) {
    }

    // ------------------------------------------------------------------ factorizing anew
    final void fresh() {
        Assembly asm = new Assembly(net);
        baseAsm = asm;
        n0 = n = asm.n;
        int nv = net.nvars();
        col = new int[nv];
        Arrays.fill(col, -1);
        varAt = new IntList(n);
        for (int c = 0; c < n; c++) {
            col[asm.colVar[c]] = c;
            varAt.add(asm.colVar[c]);
        }
        pinned = new boolean[nv];
        slotOf = new int[net.nodeIds()][];
        for (int v = 0; v < net.nodeIds(); v++) {
            if (asm.rowStart[v] < 0) continue;
            int m = net.degree(v) + net.law(v).extras();
            slotOf[v] = new int[m];
            for (int i = 0; i < m; i++) slotOf[v][i] = asm.rowStart[v] + i;
        }
        Sparse a = asm.at(p.sre, p.sim);
        Sparse t = a.transpose();
        bp = t.ptr;
        bi = t.idx;
        bx = t.val;
        b = asm.rhs(p.h, cx);
        cur.clear();
        order.clear();
        where.clear();
        pending.clear();
        known = nv;
        factorBase(a, asm);
        solveFresh();
    }

    // ------------------------------------------------------------------ rows and slots
    final int[] baseCols(int slot) {
        if (slot < n0) return Arrays.copyOfRange(bi, bp[slot], bp[slot + 1]);
        return new int[]{slot};
    }

    final double[] baseVals(int slot) {
        if (slot < n0) return Arrays.copyOfRange(bx, bp[slot] * w, bp[slot + 1] * w);
        double[] one = new double[w];
        one[0] = 1;
        return one;
    }

    private boolean sameAsBase(int slot, int[] c, double[] v) {
        if (slot < n0) {
            int a = bp[slot], len = bp[slot + 1] - a;
            if (len != c.length) return false;
            for (int i = 0; i < len; i++) if (bi[a + i] != c[i]) return false;
            for (int i = 0; i < len * w; i++) if (bx[a * w + i] != v[i]) return false;
            return true;
        }
        if (c.length != 1 || c[0] != slot || v[0] != 1) return false;
        return w == 1 || v[1] == 0;
    }

    private boolean sameContent(int slot, Row row) {
        Row r = cur.get(slot);
        if (r == null) return sameAsBase(slot, row.c, row.v);
        return Arrays.equals(r.c, row.c) && Arrays.equals(r.v, row.v);
    }

    private void setRhs(int slot, Row row) {
        b[slot * w] = row.rr;
        if (cx) b[slot * w + 1] = row.ri;
    }

    private void set(int slot, Row row) {
        if (sameAsBase(slot, row.c, row.v)) {
            if (cur.remove(slot) != null) drop(slot);
        } else {
            if (!cur.containsKey(slot)) {
                where.put(slot, order.size);
                order.add(slot);
                pending.add(slot);
            }
            cur.put(slot, row);
        }
        setRhs(slot, row);
    }

    /** Remove the slot from S; the last slot of S takes its place. */
    private void drop(int slot) {
        int i = where.remove(slot);
        pending.remove(slot);
        int last = order.pop();
        if (last != slot) {
            order.set(i, last);
            where.put(last, i);
            if (!pending.contains(last)) moveZ(order.size, i);
        }
    }

    /** The node's relations now, over column slots. */
    private Row[] rowsOf(int node) {
        Block bl = net.block(node);
        double[] re = new double[bl.rows], im = new double[bl.rows];
        net.rhs(node, p.h, re, im);
        Row[] out = new Row[bl.rows];
        int[] cs = new int[bl.cols];
        double[] vs = new double[bl.cols * w];
        for (int r = 0; r < bl.rows; r++) {
            int k = 0;
            for (int c = 0; c < bl.cols; c++) {
                double a0 = bl.a0[r * bl.cols + c], a1 = bl.a1[r * bl.cols + c];
                double vr = a0 + p.sre * a1, vi = p.sim * a1;
                if (vr == 0 && vi == 0) continue;
                int slot = col[bl.var[c]];
                // insertion by slot
                int j = k;
                while (j > 0 && cs[j - 1] > slot) {
                    cs[j] = cs[j - 1];
                    for (int t = 0; t < w; t++) vs[j * w + t] = vs[(j - 1) * w + t];
                    j--;
                }
                cs[j] = slot;
                vs[j * w] = vr;
                if (cx) vs[j * w + 1] = vi;
                k++;
            }
            out[r] = new Row(Arrays.copyOf(cs, k), Arrays.copyOf(vs, k * w), re[r], cx ? im[r] : 0);
        }
        return out;
    }

    private void growSlots(int count) {
        n += count;
        b = Arrays.copyOf(b, n * w);
    }

    // ------------------------------------------------------------------ changes
    public final void update() {
        stats = new Stats();
        if (touched.isEmpty() && dead.isEmpty()) return;
        int nv = net.nvars();
        if (col.length < nv) {
            int old = col.length;
            col = Arrays.copyOf(col, nv);
            Arrays.fill(col, old, nv, -1);
            pinned = Arrays.copyOf(pinned, nv);
        }
        for (int v = known; v < nv; v++) {
            if (!dead.contains(v)) {
                col[v] = varAt.size;
                varAt.add(v);
            }
        }
        known = nv;
        if (slotOf.length < net.nodeIds()) slotOf = Arrays.copyOf(slotOf, Math.max(net.nodeIds(), 2 * slotOf.length));
        IntList free = new IntList();
        List<Object[]> place = new ArrayList<>();
        for (int node : touched) {
            int[] old = slotOf[node];
            slotOf[node] = null;
            if (!net.alive(node) || !net.hasRows(node)) {
                if (old != null) for (int s : old) free.add(s);
                continue;
            }
            Row[] rows = rowsOf(node);
            IntList left = old == null ? new IntList() : IntList.of(old);
            int[] mine = new int[rows.length];
            Arrays.fill(mine, -1);
            IntList unplaced = new IntList();
            for (int i = 0; i < rows.length; i++) {
                int hit = -1;
                for (int t = 0; t < left.size; t++) {
                    if (sameContent(left.get(t), rows[i])) {
                        hit = left.removeAt(t);
                        break;
                    }
                }
                if (hit < 0) {
                    unplaced.add(i);
                } else {
                    mine[i] = hit;
                    setRhs(hit, rows[i]);
                }
            }
            for (int u = 0; u < unplaced.size; u++) {
                int i = unplaced.get(u);
                if (left.size > 0) {
                    int s = left.removeAt(0);
                    set(s, rows[i]);
                    mine[i] = s;
                } else {
                    place.add(new Object[]{node, i, rows[i]});
                }
            }
            for (int t = 0; t < left.size; t++) free.add(left.get(t));
            slotOf[node] = mine;
        }
        IntList pins = new IntList();
        for (int v : dead) if (col[v] >= 0 && !pinned[v]) pins.add(v);
        pins.sort();
        int needed = place.size() + pins.size;
        if (needed > free.size) {
            int first = n;
            growSlots(needed - free.size);
            for (int s = first; s < n; s++) free.add(s);
        }
        for (Object[] pl : place) {
            int s = free.pop();
            set(s, (Row) pl[2]);
            slotOf[(Integer) pl[0]][(Integer) pl[1]] = s;
        }
        for (int i = 0; i < pins.size; i++) {
            int v = pins.get(i);
            int s = free.pop();
            double[] one = new double[w];
            one[0] = 1;
            set(s, new Row(new int[]{col[v]}, one, 0, 0));
            pinned[v] = true;
        }
        touched.clear();
        dead.clear();
        if (free.size > 0 || n != varAt.size)
            throw new SingularNetwork(n + " relations for " + varAt.size + " variables");
        if (cur.size() > limit) {
            fresh();
            stats.factorizations++;
            return;
        }
        solveCurrent();
    }

    // ------------------------------------------------------------------ helpers for subclasses
    /** D row of a slot in S: (columns, values) of A - A0' (duplicates allowed). */
    final Row dRow(int slot) {
        Row r = cur.get(slot);
        int[] bc = baseCols(slot);
        double[] bv = baseVals(slot);
        int[] c = new int[r.c.length + bc.length];
        double[] v = new double[c.length * w];
        System.arraycopy(r.c, 0, c, 0, r.c.length);
        System.arraycopy(r.v, 0, v, 0, r.v.length);
        for (int i = 0; i < bc.length; i++) {
            c[r.c.length + i] = bc[i];
            for (int t = 0; t < w; t++) v[(r.c.length + i) * w + t] = -bv[i * w + t];
        }
        return new Row(c, v, 0, 0);
    }

    /** y = A x over slots (the current system). */
    final void mulCurrent(double[] x, double[] y) {
        if (cx) {
            for (int i = 0; i < n0; i++) {
                double sr = 0, si = 0;
                for (int q = bp[i]; q < bp[i + 1]; q++) {
                    int c = bi[q];
                    double ar = bx[2 * q], ai = bx[2 * q + 1], xr = x[2 * c], xi = x[2 * c + 1];
                    sr += ar * xr - ai * xi;
                    si += ar * xi + ai * xr;
                }
                y[2 * i] = sr;
                y[2 * i + 1] = si;
            }
            for (int i = 2 * n0; i < 2 * n; i++) y[i] = x[i];
            for (Map.Entry<Integer, Row> e : cur.entrySet()) {
                Row r = e.getValue();
                double sr = 0, si = 0;
                for (int q = 0; q < r.c.length; q++) {
                    int c = r.c[q];
                    double ar = r.v[2 * q], ai = r.v[2 * q + 1], xr = x[2 * c], xi = x[2 * c + 1];
                    sr += ar * xr - ai * xi;
                    si += ar * xi + ai * xr;
                }
                y[2 * e.getKey()] = sr;
                y[2 * e.getKey() + 1] = si;
            }
        } else {
            for (int i = 0; i < n0; i++) {
                double s = 0;
                for (int q = bp[i]; q < bp[i + 1]; q++) s += bx[q] * x[bi[q]];
                y[i] = s;
            }
            for (int i = n0; i < n; i++) y[i] = x[i];
            for (Map.Entry<Integer, Row> e : cur.entrySet()) {
                Row r = e.getValue();
                double s = 0;
                for (int q = 0; q < r.c.length; q++) s += r.v[q] * x[r.c[q]];
                y[e.getKey()] = s;
            }
        }
    }

    /** y = |A| |x| over slots, a magnitude per entry (complex: in the real part, 0 in the imaginary). */
    final void absMulCurrent(double[] x, double[] y) {
        if (cx) {
            for (int i = 0; i < n0; i++) {
                double s = 0;
                for (int q = bp[i]; q < bp[i + 1]; q++) {
                    int c = bi[q];
                    s += Math.sqrt(bx[2 * q] * bx[2 * q] + bx[2 * q + 1] * bx[2 * q + 1])
                            * Math.sqrt(x[2 * c] * x[2 * c] + x[2 * c + 1] * x[2 * c + 1]);
                }
                y[2 * i] = s;
                y[2 * i + 1] = 0;
            }
            for (int i = n0; i < n; i++) {
                y[2 * i] = Math.sqrt(x[2 * i] * x[2 * i] + x[2 * i + 1] * x[2 * i + 1]);
                y[2 * i + 1] = 0;
            }
            for (Map.Entry<Integer, Row> e : cur.entrySet()) {
                Row r = e.getValue();
                double s = 0;
                for (int q = 0; q < r.c.length; q++) {
                    int c = r.c[q];
                    s += Math.sqrt(r.v[2 * q] * r.v[2 * q] + r.v[2 * q + 1] * r.v[2 * q + 1])
                            * Math.sqrt(x[2 * c] * x[2 * c] + x[2 * c + 1] * x[2 * c + 1]);
                }
                y[2 * e.getKey()] = s;
                y[2 * e.getKey() + 1] = 0;
            }
        } else {
            for (int i = 0; i < n0; i++) {
                double s = 0;
                for (int q = bp[i]; q < bp[i + 1]; q++) s += Math.abs(bx[q] * x[bi[q]]);
                y[i] = s;
            }
            for (int i = n0; i < n; i++) y[i] = Math.abs(x[i]);
            for (Map.Entry<Integer, Row> e : cur.entrySet()) {
                Row r = e.getValue();
                double s = 0;
                for (int q = 0; q < r.c.length; q++) s += Math.abs(r.v[q] * x[r.c[q]]);
                y[e.getKey()] = s;
            }
        }
    }

    /** Values by variable id from a solution over slots; NaN for pinned and dead variables. */
    final double[] valuesFromSlots(double[] xs) {
        double[] out = new double[net.nvars() * w];
        Arrays.fill(out, Double.NaN);
        for (int c = 0; c < varAt.size; c++) {
            int v = varAt.get(c);
            if (pinned[v] || !net.varAlive(v)) continue;
            out[v * w] = xs[c * w];
            if (cx) out[v * w + 1] = xs[c * w + 1];
        }
        return out;
    }

    /** Canonical right-hand side -> slots. */
    final double[] toSlots(double[] rhs) {
        double[] r = new double[n * w];
        int[] rs = net.rowStart();
        for (int v = 0; v < net.nodeIds(); v++) {
            if (rs[v] < 0) continue;
            int[] sl = slotOf[v];
            for (int i = 0; i < sl.length; i++) {
                r[sl[i] * w] = rhs[(rs[v] + i) * w];
                if (cx) r[sl[i] * w + 1] = rhs[(rs[v] + i) * w + 1];
            }
        }
        return r;
    }

    public final void solve(double[] rhs, double[] x) {
        for (int attempt = 0; ; attempt++) {
            double[] xs = new double[n * w];
            if (solveSlots(toSlots(rhs), xs)) {
                double[] v = valuesFromSlots(xs);
                System.arraycopy(v, 0, x, 0, v.length);
                return;
            }
            // the stored factorization no longer preconditions this system well: factorize it anew
            if (attempt == 3) throw new IllegalStateException("GMRES does not converge, even on a fresh factorization");
            fresh();
            stats.factorizations++;
        }
    }

    public final boolean complex() {
        return cx;
    }

    public final Stats stats() {
        return stats;
    }

    public final void close() {
        net.removeListener(this);
    }

    // ------------------------------------------------------------------ edits
    public void lawChanged(int node, Law old, int oldX) {
        if (net.varX(node) != oldX && oldX >= 0) for (int i = 0; i < old.extras(); i++) dead.add(oldX + i);
        touched.add(node);
    }

    public void nodeAdded(int node, int near) {
        touched.add(node);
    }

    public void edgeAdded(int e) {
        touched.add(net.tail(e));
        touched.add(net.head(e));
    }

    public void edgeRemoving(int e) {
        touched.add(net.tail(e));
        touched.add(net.head(e));
        dead.add(net.varU(e));
        dead.add(net.varI(e));
    }

    public void nodeRemoving(int node) {
        int x = net.varX(node);
        for (int i = 0; i < net.law(node).extras(); i++) dead.add(x + i);
        touched.add(node);
    }
}
