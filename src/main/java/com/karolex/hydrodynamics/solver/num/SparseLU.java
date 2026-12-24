package com.karolex.hydrodynamics.solver.num;

import java.util.Arrays;

/**
 * Sparse LU factorization, left-looking (Gilbert and Peierls), with threshold partial pivoting:
 * L U = P A Q.
 *
 * Columns are taken in a given order (here the order of the regions, a nested dissection). In each
 * column, the rows whose value is at least {@code thresh} times the largest are acceptable pivots;
 * among them the one with the smallest preference number wins (rows of the deepest region first),
 * ties by size. With {@code drop > 0} entries smaller than drop times the largest entry of the
 * column of A are left out: an incomplete factorization (ILUT) for preconditioning.
 */
public final class SparseLU {
    public final int n;
    public final boolean cx;
    private final int w;
    private int[] lp, li, up, ui;
    private double[] lx, ux, ud;
    private int[] pinv, q;
    private int lnz, unz, freeRow;
    /** Incomplete only: pivots that dropping left tiny (or missing); 0 means the pattern held. */
    public int fallbacks;

    public static SparseLU factor(Sparse a, int[] colOrder, int[] rowPref, double thresh, double drop) {
        return new SparseLU(a, colOrder, rowPref, thresh, drop);
    }

    public static SparseLU factor(Sparse a, int[] colOrder, int[] rowPref) {
        return new SparseLU(a, colOrder, rowPref, 0.1, 0.0);
    }

    /** As {@link #factor}, but gives up (null) once the clock passes `deadline` (System.nanoTime). */
    public static SparseLU factorWithin(Sparse a, int[] colOrder, int[] rowPref, double thresh, double drop, long deadline) {
        try {
            return new SparseLU(a, colOrder, rowPref, thresh, drop, deadline);
        } catch (Late e) {
            return null;
        }
    }

    private static final class Late extends RuntimeException {
        Late() {
            super(null, null, false, false);
        }
    }

    public int nnz() {
        return lnz + unz + n;
    }

    private SparseLU(Sparse a, int[] colOrder, int[] rowPref, double thresh, double drop) {
        this(a, colOrder, rowPref, thresh, drop, 0);
    }

    private SparseLU(Sparse a, int[] colOrder, int[] rowPref, double thresh, double drop, long deadline) {
        if (a.rows != a.cols) throw new IllegalArgumentException("not square: " + a.rows + " x " + a.cols);
        n = a.cols;
        cx = a.cx;
        w = cx ? 2 : 1;
        q = new int[n];
        for (int k = 0; k < n; k++) q[k] = colOrder == null ? k : colOrder[k];
        int cap = Math.max(2 * a.nnz(), 4 * n) + 16;
        lp = new int[n + 1];
        up = new int[n + 1];
        li = new int[cap];
        lx = new double[cap * w];
        ui = new int[cap];
        ux = new double[cap * w];
        ud = new double[n * w];
        pinv = new int[n];
        Arrays.fill(pinv, -1);
        double[] x = new double[n * w];
        int[] xi = new int[n];
        int[] pstack = new int[n];
        int[] mark = new int[n];
        boolean ilu = drop > 0;
        for (int k = 0; k < n; k++) {
            if (deadline != 0 && (k & 63) == 0 && System.nanoTime() > deadline) throw new Late();
            lp[k] = lnz;
            up[k] = unz;
            if (lnz + n > li.length) {
                int c = Math.max(2 * li.length, lnz + n);
                li = Arrays.copyOf(li, c);
                lx = Arrays.copyOf(lx, c * w);
            }
            if (unz + n > ui.length) {
                int c = Math.max(2 * ui.length, unz + n);
                ui = Arrays.copyOf(ui, c);
                ux = Arrays.copyOf(ux, c * w);
            }
            int col = q[k];
            int stamp = k + 1;
            int top = n;
            for (int p = a.ptr[col]; p < a.ptr[col + 1]; p++) {
                int i = a.idx[p];
                if (mark[i] != stamp) top = dfs(i, top, xi, pstack, mark, stamp);
            }
            double anorm = 0;
            for (int p = a.ptr[col]; p < a.ptr[col + 1]; p++) {
                int i = a.idx[p];
                if (cx) {
                    x[2 * i] += a.val[2 * p];
                    x[2 * i + 1] += a.val[2 * p + 1];
                    anorm = Math.max(anorm, Math.hypot(a.val[2 * p], a.val[2 * p + 1]));
                } else {
                    x[i] += a.val[p];
                    anorm = Math.max(anorm, Math.abs(a.val[p]));
                }
            }
            double dropAt = drop * anorm;
            // the solve with the finished columns of L, in topological order
            if (cx) {
                for (int t = top; t < n; t++) {
                    int i = xi[t];
                    int s = pinv[i];
                    if (s < 0) continue;
                    double xr = x[2 * i], xim = x[2 * i + 1];
                    if (xr == 0 && xim == 0) continue;
                    if (ilu && Math.hypot(xr, xim) < dropAt) {
                        x[2 * i] = 0;
                        x[2 * i + 1] = 0;
                        continue;
                    }
                    ui[unz] = s;
                    ux[2 * unz] = xr;
                    ux[2 * unz + 1] = xim;
                    unz++;
                    for (int p = lp[s]; p < lp[s + 1]; p++) {
                        int r = 2 * li[p];
                        double vr = lx[2 * p], vi = lx[2 * p + 1];
                        x[r] -= vr * xr - vi * xim;
                        x[r + 1] -= vr * xim + vi * xr;
                    }
                }
            } else {
                for (int t = top; t < n; t++) {
                    int i = xi[t];
                    int s = pinv[i];
                    if (s < 0) continue;
                    double xv = x[i];
                    if (xv == 0) continue;
                    if (ilu && Math.abs(xv) < dropAt) {
                        x[i] = 0;
                        continue;
                    }
                    ui[unz] = s;
                    ux[unz] = xv;
                    unz++;
                    for (int p = lp[s]; p < lp[s + 1]; p++) x[li[p]] -= lx[p] * xv;
                }
            }
            // the pivot
            double amax = 0;
            for (int t = top; t < n; t++) {
                int i = xi[t];
                if (pinv[i] < 0) amax = Math.max(amax, abs(x, i));
            }
            int ipiv = -1;
            if (amax > 0) {
                double limit = thresh * amax, best = -1;
                int bestPref = Integer.MAX_VALUE;
                for (int t = top; t < n; t++) {
                    int i = xi[t];
                    if (pinv[i] >= 0) continue;
                    double v = abs(x, i);
                    if (v < limit) continue;
                    int pref = rowPref == null ? 0 : rowPref[i];
                    if (pref < bestPref || (pref == bestPref && v > best)) {
                        bestPref = pref;
                        best = v;
                        ipiv = i;
                    }
                }
            } else if (ilu) {
                // everything was dropped: take any free row of the pattern with a tiny pivot
                for (int t = top; t < n && ipiv < 0; t++) if (pinv[xi[t]] < 0) ipiv = xi[t];
                if (ipiv >= 0) {
                    double tiny = Math.max(dropAt, 1e-300);
                    x[ipiv * w] = tiny;
                    if (cx) x[ipiv * w + 1] = 0;
                    fallbacks++;
                }
            }
            if (ipiv < 0 && ilu) {
                // dropping left no free row in the pattern: any free row, with a tiny pivot
                for (int t = top; t < n; t++) {
                    x[xi[t] * w] = 0;
                    if (cx) x[xi[t] * w + 1] = 0;
                }
                while (pinv[freeRow] >= 0) freeRow++;
                pinv[freeRow] = k;
                ud[k * w] = Math.max(dropAt, 1e-300);
                if (cx) ud[k * w + 1] = 0;
                fallbacks++;
                continue;
            }
            if (ipiv < 0) {
                for (int t = top; t < n; t++) {
                    x[xi[t] * w] = 0;
                    if (cx) x[xi[t] * w + 1] = 0;
                }
                throw new SingularMatrix("no pivot in column " + col + " (step " + k + " of " + n + ")");
            }
            pinv[ipiv] = k;
            if (cx) {
                double pr = x[2 * ipiv], pi = x[2 * ipiv + 1];
                ud[2 * k] = pr;
                ud[2 * k + 1] = pi;
                double d = pr * pr + pi * pi;
                double ir = pr / d, ii = -pi / d;
                for (int t = top; t < n; t++) {
                    int i = xi[t];
                    if (pinv[i] < 0) {
                        double xr = x[2 * i], xim = x[2 * i + 1];
                        if ((xr != 0 || xim != 0) && !(ilu && Math.hypot(xr, xim) < dropAt)) {
                            li[lnz] = i;
                            lx[2 * lnz] = xr * ir - xim * ii;
                            lx[2 * lnz + 1] = xr * ii + xim * ir;
                            lnz++;
                        }
                    }
                    x[2 * i] = 0;
                    x[2 * i + 1] = 0;
                }
            } else {
                double pv = x[ipiv];
                ud[k] = pv;
                for (int t = top; t < n; t++) {
                    int i = xi[t];
                    if (pinv[i] < 0) {
                        double xv = x[i];
                        if (xv != 0 && !(ilu && Math.abs(xv) < dropAt)) {
                            li[lnz] = i;
                            lx[lnz] = xv / pv;
                            lnz++;
                        }
                    }
                    x[i] = 0;
                }
            }
        }
        lp[n] = lnz;
        up[n] = unz;
        for (int p = 0; p < lnz; p++) li[p] = pinv[li[p]];
        li = Arrays.copyOf(li, lnz);
        lx = Arrays.copyOf(lx, lnz * w);
        ui = Arrays.copyOf(ui, unz);
        ux = Arrays.copyOf(ux, unz * w);
    }

    private double abs(double[] x, int i) {
        return cx ? Math.hypot(x[2 * i], x[2 * i + 1]) : Math.abs(x[i]);
    }

    /** Depth-first search in the graph of the finished columns of L (rows still in original numbering). */
    private int dfs(int j, int top, int[] xi, int[] pstack, int[] mark, int stamp) {
        int head = 0;
        xi[0] = j;
        while (head >= 0) {
            j = xi[head];
            int jnew = pinv[j];
            if (mark[j] != stamp) {
                mark[j] = stamp;
                pstack[head] = jnew < 0 ? 0 : lp[jnew];
            }
            boolean done = true;
            int p2 = jnew < 0 ? 0 : lp[jnew + 1];
            for (int p = pstack[head]; p < p2; p++) {
                int i = li[p];
                if (mark[i] == stamp) continue;
                pstack[head] = p + 1;
                xi[++head] = i;
                done = false;
                break;
            }
            if (done) {
                head--;
                xi[--top] = j;
            }
        }
        return top;
    }

    /** Solves A x = b in place: b is indexed by the rows of A on entry, by its columns on exit. */
    public void solve(double[] b) {
        double[] y = new double[n * w];
        solve(b, y);
    }

    /** As {@link #solve(double[])}, with a work array of length n w. */
    public void solve(double[] b, double[] y) {
        if (cx) {
            for (int i = 0; i < n; i++) {
                y[2 * pinv[i]] = b[2 * i];
                y[2 * pinv[i] + 1] = b[2 * i + 1];
            }
            for (int k = 0; k < n; k++) {
                double yr = y[2 * k], yi = y[2 * k + 1];
                if (yr == 0 && yi == 0) continue;
                for (int p = lp[k]; p < lp[k + 1]; p++) {
                    int r = 2 * li[p];
                    double vr = lx[2 * p], vi = lx[2 * p + 1];
                    y[r] -= vr * yr - vi * yi;
                    y[r + 1] -= vr * yi + vi * yr;
                }
            }
            for (int k = n - 1; k >= 0; k--) {
                double dr = ud[2 * k], di = ud[2 * k + 1], d = dr * dr + di * di;
                double yr0 = y[2 * k], yi0 = y[2 * k + 1];
                double yr = (yr0 * dr + yi0 * di) / d, yi = (yi0 * dr - yr0 * di) / d;
                y[2 * k] = yr;
                y[2 * k + 1] = yi;
                if (yr == 0 && yi == 0) continue;
                for (int p = up[k]; p < up[k + 1]; p++) {
                    int r = 2 * ui[p];
                    double vr = ux[2 * p], vi = ux[2 * p + 1];
                    y[r] -= vr * yr - vi * yi;
                    y[r + 1] -= vr * yi + vi * yr;
                }
            }
            for (int k = 0; k < n; k++) {
                b[2 * q[k]] = y[2 * k];
                b[2 * q[k] + 1] = y[2 * k + 1];
            }
        } else {
            for (int i = 0; i < n; i++) y[pinv[i]] = b[i];
            for (int k = 0; k < n; k++) {
                double yk = y[k];
                if (yk == 0) continue;
                for (int p = lp[k]; p < lp[k + 1]; p++) y[li[p]] -= lx[p] * yk;
            }
            for (int k = n - 1; k >= 0; k--) {
                double yk = y[k] / ud[k];
                y[k] = yk;
                if (yk == 0) continue;
                for (int p = up[k]; p < up[k + 1]; p++) y[ui[p]] -= ux[p] * yk;
            }
            for (int k = 0; k < n; k++) b[q[k]] = y[k];
        }
    }
}
