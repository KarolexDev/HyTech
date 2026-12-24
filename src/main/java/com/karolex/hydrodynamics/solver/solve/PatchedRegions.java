package com.karolex.hydrodynamics.solver.solve;

import java.util.Arrays;

import com.karolex.hydrodynamics.solver.model.Assembly;
import com.karolex.hydrodynamics.solver.model.Network;
import com.karolex.hydrodynamics.solver.model.SingularNetwork;
import com.karolex.hydrodynamics.solver.num.DenseLU;
import com.karolex.hydrodynamics.solver.num.IntList;
import com.karolex.hydrodynamics.solver.num.SingularMatrix;
import com.karolex.hydrodynamics.solver.num.Sparse;
import com.karolex.hydrodynamics.solver.regions.Tree;

/**
 * Woodbury with the nested regions as the base instead of a sparse LU (low-rank updates of the
 * upper regions):
 *
 *     x = y - Z (I + D Z)^-1 D y = y0 + A0'^-1 (db - E_S w),   w = (I + D Z)^-1 D y.
 *
 * A column of Z is a right-hand side on one row: it climbs only the path from that row's leaf to
 * the top, and its values come down only where D needs them (the few variables of the changed
 * rows). The correction is one more such solve, read lazily or swept. So a change costs a few path
 * solves instead of eliminating the path again; beyond `limit` changed rows, the regions above the
 * changes are eliminated again and the patch starts empty.
 */
public final class PatchedRegions extends Slotted {
    private final Regions hier;
    private int[] slotLeaf, slotRow, baseColVar, baseRowStart;
    private double[] b0, bFor;
    private Regions.Field fb, fx;
    private Regions.Field[] zf = new Regions.Field[0];
    private double[] xApp = new double[0], wv = new double[0];
    private DenseLU cap;

    public PatchedRegions(Network net, Tree tree, Point p, int limit) {
        super(net, tree, p, limit);
        hier = new Regions(net, tree, p, 0, true);
        init();
    }

    public String name() {
        return "patched regions";
    }

    void factorBase(Sparse a0, Assembly asm) {
        hier.update();
        stats.reduced += hier.stats().reduced;
        baseRowStart = asm.rowStart.clone();
        baseColVar = asm.colVar.clone();
        slotLeaf = new int[n0];
        slotRow = new int[n0];
        for (int s = 0; s < n0; s++) {
            int node = asm.rowNode[s];
            slotLeaf[s] = tree.leaf(node).index;
            slotRow[s] = hier.nodeRow(node) + (s - asm.rowStart[node]);
        }
    }

    void solveFresh() {
        b0 = b.clone();
        bFor = b0;
        fb = null;
        fx = null;
        zf = new Regions.Field[limit + 8];
        cap = null;
        xApp = new double[0];
        wv = new double[0];
    }

    /** A right-hand side of base slots and values: entries (leaf, row, value) for a Field. */
    private Regions.Field field(IntList slots, double[] vals) {
        if (slots.size == 0) return null;
        int[] leaf = new int[slots.size], row = new int[slots.size];
        for (int t = 0; t < slots.size; t++) {
            leaf[t] = slotLeaf[slots.get(t)];
            row[t] = slotRow[slots.get(t)];
        }
        stats.solves++;
        return hier.field(leaf, row, vals);
    }

    private double y(int c, int k) {
        if (c >= n0) return b[c * w + k];
        int var = baseColVar[c];
        double v = hier.readVar(var, k);
        if (fb != null) v += fb.get(var, k);
        return v;
    }

    private double z(int j, int c, int k) {
        int s = order.get(j);
        if (s < n0) return c < n0 ? zf[j].get(baseColVar[c], k) : 0;
        return c == s && k == 0 ? 1 : 0;
    }

    void moveZ(int from, int to) {
        zf[to] = zf[from];
        zf[from] = null;
    }

    void solveCurrent() {
        int k = order.size;
        stats.rows = k;
        if (!Arrays.equals(b, bFor)) {
            IntList ds = new IntList();
            double[] dv = new double[n0 * w];
            int cnt = 0;
            for (int s = 0; s < n0; s++) {
                double dr = b[s * w] - b0[s * w], di = cx ? b[s * w + 1] - b0[s * w + 1] : 0;
                if (dr != 0 || di != 0) {
                    ds.add(s);
                    dv[cnt * w] = dr;
                    if (cx) dv[cnt * w + 1] = di;
                    cnt++;
                }
            }
            fb = field(ds, Arrays.copyOf(dv, cnt * w));
            bFor = b.clone();
        }
        if (zf.length < k) zf = Arrays.copyOf(zf, 2 * k);
        for (int slot : pending) {
            int i = where.get(slot);
            if (slot < n0) {
                double[] one = new double[w];
                one[0] = 1;
                zf[i] = field(IntList.of(slot), one);
            } else {
                zf[i] = null;
            }
        }
        pending.clear();
        wv = new double[k * w];
        if (k > 0) {
            double[] dz = new double[k * k * w];
            for (int i = 0; i < k; i++) {
                Row d = dRow(order.get(i));
                for (int q = 0; q < d.c.length; q++) {
                    int c = d.c[q];
                    if (cx) {
                        double vr = d.v[2 * q], vi = d.v[2 * q + 1];
                        double yr = y(c, 0), yi = y(c, 1);
                        wv[2 * i] += vr * yr - vi * yi;
                        wv[2 * i + 1] += vr * yi + vi * yr;
                        for (int j = 0; j < k; j++) {
                            double zr = z(j, c, 0), zi = z(j, c, 1);
                            dz[2 * (i + j * k)] += vr * zr - vi * zi;
                            dz[2 * (i + j * k) + 1] += vr * zi + vi * zr;
                        }
                    } else {
                        double v = d.v[q];
                        wv[i] += v * y(c, 0);
                        for (int j = 0; j < k; j++) dz[i + j * k] += v * z(j, c, 0);
                    }
                }
            }
            for (int i = 0; i < k; i++) dz[(i + i * k) * w] += 1;
            try {
                cap = new DenseLU(dz, k, cx);
            } catch (SingularMatrix e) {
                throw new SingularNetwork("the changed network has no unique static state");
            }
            cap.solve(wv, 1);
        } else {
            cap = null;
        }
        // the correction: db - E_S w on the base slots, w alone on the added ones
        IntList cs = new IntList();
        double[] cvals = new double[(n0 + k) * w];
        int cnt = 0;
        int[] at = new int[n0];
        Arrays.fill(at, -1);
        for (int s = 0; s < n0; s++) {
            double dr = b[s * w] - b0[s * w], di = cx ? b[s * w + 1] - b0[s * w + 1] : 0;
            if (dr != 0 || di != 0) {
                at[s] = cnt;
                cs.add(s);
                cvals[cnt * w] = dr;
                if (cx) cvals[cnt * w + 1] = di;
                cnt++;
            }
        }
        for (int j = 0; j < k; j++) {
            int s = order.get(j);
            if (s >= n0) continue;
            if (at[s] < 0) {
                at[s] = cnt;
                cs.add(s);
                cnt++;
            }
            for (int t = 0; t < w; t++) cvals[at[s] * w + t] -= wv[j * w + t];
        }
        fx = field(cs, Arrays.copyOf(cvals, cnt * w));
        xApp = new double[(n - n0) * w];
        for (int c = n0; c < n; c++) {
            for (int t = 0; t < w; t++) xApp[(c - n0) * w + t] = b[c * w + t];
            Integer j = where.get(c);
            if (j != null) for (int t = 0; t < w; t++) xApp[(c - n0) * w + t] -= wv[j * w + t];
        }
    }

    private double val(int var, int k) {
        int c = var < col.length ? col[var] : -1;
        if (c < 0 || pinned[var]) return Double.NaN;
        if (c >= n0) return xApp[(c - n0) * w + k];
        double v = hier.readVar(var, k);
        if (fx != null) v += fx.get(var, k);
        return v;
    }

    public void read(int e, double[] out) {
        int u = net.varU(e);
        for (int k = 0; k < w; k++) {
            out[k] = val(u, k);
            out[w + k] = val(u + 1, k);
        }
    }

    public double[] values() {
        double[] hv = hier.values();
        if (fx != null) fx.sweep();
        double[] out = new double[net.nvars() * w];
        Arrays.fill(out, Double.NaN);
        for (int c = 0; c < varAt.size; c++) {
            int v = varAt.get(c);
            if (pinned[v] || !net.varAlive(v)) continue;
            for (int k = 0; k < w; k++) {
                out[v * w + k] = c >= n0 ? xApp[(c - n0) * w + k] : hv[v * w + k] + (fx != null ? fx.get(v, k) : 0);
            }
        }
        return out;
    }

    boolean solveSlots(double[] r, double[] xs) {
        Regions.Field fy = hier.field(Arrays.copyOf(r, n0 * w), baseRowStart);
        fy.sweep();
        int k = order.size;
        double[] yy = new double[n * w];
        for (int c = 0; c < n; c++) {
            for (int t = 0; t < w; t++) yy[c * w + t] = c < n0 ? fy.get(baseColVar[c], t) : r[c * w + t];
        }
        if (k == 0) {
            System.arraycopy(yy, 0, xs, 0, n * w);
            return true;
        }
        double[] dy = new double[k * w];
        for (int i = 0; i < k; i++) {
            Row d = dRow(order.get(i));
            for (int q = 0; q < d.c.length; q++) {
                int c = d.c[q];
                if (cx) {
                    double vr = d.v[2 * q], vi = d.v[2 * q + 1];
                    dy[2 * i] += vr * yy[2 * c] - vi * yy[2 * c + 1];
                    dy[2 * i + 1] += vr * yy[2 * c + 1] + vi * yy[2 * c];
                } else {
                    dy[i] += d.v[q] * yy[c];
                }
            }
        }
        cap.solve(dy, 1);
        IntList cs = new IntList();
        double[] cv = new double[k * w];
        int cnt = 0;
        for (int j = 0; j < k; j++) {
            int s = order.get(j);
            if (s >= n0) continue;
            cs.add(s);
            for (int t = 0; t < w; t++) cv[cnt * w + t] = -dy[j * w + t];
            cnt++;
        }
        Regions.Field fc = cnt == 0 ? null : hier.field(slotLeafOf(cs), slotRowOf(cs), Arrays.copyOf(cv, cnt * w));
        if (fc != null) fc.sweep();
        for (int c = 0; c < n; c++) {
            for (int t = 0; t < w; t++) {
                double v = yy[c * w + t];
                if (c < n0) {
                    if (fc != null) v += fc.get(baseColVar[c], t);
                } else {
                    Integer j = where.get(c);
                    if (j != null) v -= dy[j * w + t];
                }
                xs[c * w + t] = v;
            }
        }
        return true;
    }

    private int[] slotLeafOf(IntList s) {
        int[] out = new int[s.size];
        for (int i = 0; i < s.size; i++) out[i] = slotLeaf[s.get(i)];
        return out;
    }

    private int[] slotRowOf(IntList s) {
        int[] out = new int[s.size];
        for (int i = 0; i < s.size; i++) out[i] = slotRow[s.get(i)];
        return out;
    }
}
