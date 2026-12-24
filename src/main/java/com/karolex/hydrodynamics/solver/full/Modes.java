package com.karolex.hydrodynamics.solver.full;

import java.util.Arrays;

import com.karolex.hydrodynamics.solver.model.Assembly;
import com.karolex.hydrodynamics.solver.num.DenseLU;
import com.karolex.hydrodynamics.solver.num.Eigen;
import com.karolex.hydrodynamics.solver.num.SingularMatrix;
import com.karolex.hydrodynamics.solver.solve.Solver;

/**
 * The Laplace part (theory, Section 2.3): after a change, the network leaves the old state z(t0-)
 * for the new forced one. With A(s) = A0 + s A1 and Dz0 the mismatch of the state variables,
 *
 *     X(s) = (A0 + s A1)^-1 A1 Dz0 = (I + s T)^-1 T Dz0,     T = A0^-1 A1,
 *
 * so every eigenpair (lambda, v) of T is a mode e^{p t} with p = -1/lambda (lambda = 0 belongs to
 * no mode). The modes are found with a few static solves: Arnoldi on T from u = T Dz0, each step
 * one DC solve with the method under test. With T V = V H + ..., H = W Lambda W^-1 and g = W^-1 e1,
 *
 *     x(t) = sum_j beta (g_j / lambda_j) (V w_j) e^{p_j t},      beta = |u|,
 *
 * which matches the moments of X(s) at s = 0 and so finds the slow (dominant) modes first. Modes
 * whose largest value stays below `threshold` (relative to `scale`) are dropped. So are growing
 * modes (Re p > 0) whose Ritz pair has not converged: Ritz values near the algebraic lambda = 0 can
 * land on the wrong side of it, and a passive network has no growing modes; a converged one is kept.
 *
 * Vectors here are in the column order of an {@link Assembly}; mode vectors are complex.
 */
public final class Modes {
    public final int steps;              // Arnoldi steps taken
    public final double[] pole;          // complex, 2 per mode
    public final double[][] vec;         // c_j v_j per mode: 2 n doubles, column order
    public final int[] colVar;
    public final double t0;
    public final int dropped;
    public final int spurious;           // growing modes dropped as unconverged
    public final double ritzResidual;    // largest |h_{m+1,m} e_m^T w_j| beta |g_j/lambda_j| over kept modes

    private Modes(int steps, double[] pole, double[][] vec, int[] colVar, double t0, int dropped, int spurious, double ritz) {
        this.steps = steps;
        this.pole = pole;
        this.vec = vec;
        this.colVar = colVar;
        this.t0 = t0;
        this.dropped = dropped;
        this.spurious = spurious;
        this.ritzResidual = ritz;
    }

    public int count() {
        return vec.length;
    }

    /**
     * Eigenvalues below this fraction of the largest belong to no mode: lambda = 0 exactly for the
     * algebraic part, and Ritz values this small come from it (algebraic constraints on states give
     * impulses at t0, not modes). A mode 1e9 times faster than the slowest is over at once.
     */
    public static double INSTANT = 1e-9;

    /** A growing mode is kept only if its Ritz pair is converged: |T y - lambda y| <= CONVERGED |lambda| |y|. */
    public static double CONVERGED = 1e-6;

    public static Modes none(Assembly asm, double t0) {
        return new Modes(0, new double[0], new double[0][], asm.colVar, t0, 0, 0, 0);
    }

    /** T x for x in column order: one solve with the DC instance (canonical rows in, variables out). */
    static void applyT(Assembly asm, Solver dc, double[] x, double[] out, double[] rows, double[] vars) {
        asm.a1.mul(x, rows, 1);
        dc.solve(rows, vars);
        for (int c = 0; c < asm.n; c++) {
            double v = vars[asm.colVar[c]];
            out[c] = Double.isNaN(v) ? 0 : v;
        }
    }

    /**
     * The modes for the mismatch dz0 (column order) at time t0, with at most `maxSteps` Arnoldi
     * steps. `dc` is the DC instance of the current network, up to date.
     */
    public static Modes compute(Assembly asm, Solver dc, double[] dz0, double t0, int maxSteps, double threshold,
                                double scale) {
        int n = asm.n;
        double[] rows = new double[n], vars = new double[asm.net.nvars()];
        double[] u = new double[n];
        applyT(asm, dc, dz0, u, rows, vars);
        double beta = norm(u);
        if (beta == 0 || maxSteps == 0) return none(asm, t0);
        int mMax = Math.min(maxSteps, n);
        double[][] V = new double[mMax + 1][];
        double[] H = new double[(mMax + 1) * mMax];      // real, column-major, leading dimension mMax + 1
        V[0] = scale(u, 1 / beta);
        int m = 0;
        double last = 0;
        for (int k = 0; k < mMax; k++) {
            double[] w = new double[n];
            applyT(asm, dc, V[k], w, rows, vars);
            double wn0 = norm(w);
            for (int pass = 0; pass < 2; pass++) {
                for (int i = 0; i <= k; i++) {
                    double d = dot(V[i], w);
                    H[i + k * (mMax + 1)] += d;
                    for (int c = 0; c < n; c++) w[c] -= d * V[i][c];
                }
            }
            double h = norm(w);
            m = k + 1;
            H[k + 1 + k * (mMax + 1)] = h;
            last = h;
            if (h <= 1e-12 * Math.max(wn0, 1e-300)) {
                last = 0;
                break;
            }
            V[k + 1] = scale(w, 1 / h);
        }
        // eigenpairs of H (m x m)
        double[] hc = new double[2 * m * m];
        for (int j = 0; j < m; j++) for (int i = 0; i < m; i++) hc[2 * (i + j * m)] = H[i + j * (mMax + 1)];
        Eigen eig = new Eigen(hc, m);
        double[] W = eig.vectors.clone();
        double[] g = new double[2 * m];
        g[0] = 1;
        try {
            new DenseLU(W, m, true).solve(g, 1);
        } catch (SingularMatrix e) {
            // defective H (repeated eigenvalues): no eigenvector basis; give up on the modes
            return none(asm, t0);
        }
        double lmax = 0;
        for (int j = 0; j < m; j++) lmax = Math.max(lmax, Math.hypot(eig.values[2 * j], eig.values[2 * j + 1]));
        double[] poles = new double[2 * m];
        double[][] vecs = new double[m][];
        int kept = 0, dropped = 0, spurious = 0;
        double ritz = 0;
        for (int j = 0; j < m; j++) {
            double lr = eig.values[2 * j], li = eig.values[2 * j + 1];
            double l2 = lr * lr + li * li;
            if (Math.sqrt(l2) <= INSTANT * lmax) continue;        // lambda ~ 0: instantaneous, no mode
            if (lr < 0) {                                          // Re p = -lr / l2 > 0: a growing mode
                double wn = 0;
                for (int i = 0; i < m; i++) wn += W[2 * (i + j * m)] * W[2 * (i + j * m)] + W[2 * (i + j * m) + 1] * W[2 * (i + j * m) + 1];
                double em = Math.hypot(W[2 * (m - 1 + j * m)], W[2 * (m - 1 + j * m) + 1]);
                if (last * em > CONVERGED * Math.sqrt(l2) * Math.sqrt(wn)) {
                    spurious++;
                    continue;
                }
            }
            // a = beta g_j / lambda_j
            double gr = g[2 * j], gi = g[2 * j + 1];
            double ar = beta * (gr * lr + gi * li) / l2, ai = beta * (gi * lr - gr * li) / l2;
            double[] y = new double[2 * n];
            double ymax = 0;
            for (int c = 0; c < n; c++) {
                double sr = 0, si = 0;
                for (int i = 0; i < m; i++) {
                    double wr = W[2 * (i + j * m)], wi = W[2 * (i + j * m) + 1];
                    sr += V[i][c] * wr;
                    si += V[i][c] * wi;
                }
                y[2 * c] = ar * sr - ai * si;
                y[2 * c + 1] = ar * si + ai * sr;
                ymax = Math.max(ymax, Math.hypot(y[2 * c], y[2 * c + 1]));
            }
            if (ymax < threshold * scale) {
                dropped++;
                continue;
            }
            // p = -1 / lambda
            poles[2 * kept] = -lr / l2;
            poles[2 * kept + 1] = li / l2;
            vecs[kept++] = y;
            double em = Math.hypot(W[2 * (m - 1 + j * m)], W[2 * (m - 1 + j * m) + 1]);
            ritz = Math.max(ritz, last * em * Math.hypot(ar, ai));
        }
        return new Modes(m, Arrays.copyOf(poles, 2 * kept), Arrays.copyOf(vecs, kept), asm.colVar, t0, dropped, spurious, ritz);
    }

    /** out[var] += Re sum_j c_j v_j e^{p_j (t - t0)}, for variables in `colVar`. */
    public void addAt(double t, double[] out) {
        double dt = t - t0;
        for (int j = 0; j < vec.length; j++) {
            double e = Math.exp(pole[2 * j] * dt);
            double cr = e * Math.cos(pole[2 * j + 1] * dt), ci = e * Math.sin(pole[2 * j + 1] * dt);
            double[] y = vec[j];
            for (int c = 0; c < colVar.length; c++) out[colVar[c]] += y[2 * c] * cr - y[2 * c + 1] * ci;
        }
    }

    /** The Laplace transform X(s) of the modes (s complex), column order, complex. */
    public double[] transform(double sre, double sim) {
        double[] out = new double[2 * colVar.length];
        for (int j = 0; j < vec.length; j++) {
            // 1 / (s - p)
            double dr = sre - pole[2 * j], di = sim - pole[2 * j + 1], d = dr * dr + di * di;
            double qr = dr / d, qi = -di / d;
            double[] y = vec[j];
            for (int c = 0; c < colVar.length; c++) {
                out[2 * c] += y[2 * c] * qr - y[2 * c + 1] * qi;
                out[2 * c + 1] += y[2 * c] * qi + y[2 * c + 1] * qr;
            }
        }
        return out;
    }

    static double norm(double[] x) {
        double s = 0;
        for (double v : x) s += v * v;
        return Math.sqrt(s);
    }

    static double dot(double[] a, double[] b) {
        double s = 0;
        for (int i = 0; i < a.length; i++) s += a[i] * b[i];
        return s;
    }

    static double[] scale(double[] x, double f) {
        double[] y = new double[x.length];
        for (int i = 0; i < x.length; i++) y[i] = f * x[i];
        return y;
    }
}
