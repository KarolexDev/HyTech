package com.karolex.hydrodynamics.solver.num;

/**
 * The matrix exponential of a small dense matrix (column-major, real): scaling and squaring with
 * the [6/6] Pade approximant. With X = A t / 2^s and |X|_1 <= 1/2,
 *
 *     exp(X) ~ D(X)^-1 N(X),  N(X) = sum_k c_k X^k,  D(X) = N(-X),  c_0 = 1,
 *     c_k = c_(k-1) (q - k + 1) / (k (2q - k + 1)),  q = 6,
 *
 * whose relative error is below 1e-16; then exp(A t) = exp(X)^(2^s). Singular and stiff A are fine.
 */
public final class Expm {
    private Expm() {
    }

    private static final int Q = 6;
    private static final double[] C = new double[Q + 1];

    static {
        C[0] = 1;
        for (int k = 1; k <= Q; k++) C[k] = C[k - 1] * (Q - k + 1) / (k * (2.0 * Q - k + 1));
    }

    /** exp(A t) for the n x n matrix a (column-major). */
    public static double[] of(double[] a, int n, double t) {
        double norm = 0;
        for (int j = 0; j < n; j++) {
            double s = 0;
            for (int i = 0; i < n; i++) s += Math.abs(a[i + j * n]);
            norm = Math.max(norm, s);
        }
        norm *= Math.abs(t);
        int s = 0;
        if (norm > 0.5) s = Math.max(0, (int) Math.ceil(Math.log(norm / 0.5) / Math.log(2)));
        double f = t / Math.pow(2, s);
        double[] x = new double[n * n];
        for (int i = 0; i < n * n; i++) x[i] = a[i] * f;
        double[] num = new double[n * n], den = new double[n * n];
        for (int i = 0; i < n; i++) {
            num[i + i * n] = 1;
            den[i + i * n] = 1;
        }
        double[] p = x;
        for (int k = 1; k <= Q; k++) {
            if (k > 1) p = mul(p, x, n);
            double sign = (k & 1) == 0 ? 1 : -1;
            for (int i = 0; i < n * n; i++) {
                num[i] += C[k] * p[i];
                den[i] += sign * C[k] * p[i];
            }
        }
        new DenseLU(den, n, false).solve(num, n);
        double[] r = num;
        for (int i = 0; i < s; i++) r = mul(r, r, n);
        return r;
    }

    /** C = A B for n x n matrices (column-major). */
    public static double[] mul(double[] a, double[] b, int n) {
        double[] c = new double[n * n];
        for (int j = 0; j < n; j++) {
            int cj = j * n;
            for (int k = 0; k < n; k++) {
                double bkj = b[k + cj];
                if (bkj == 0) continue;
                int ck = k * n;
                for (int i = 0; i < n; i++) c[i + cj] += a[i + ck] * bkj;
            }
        }
        return c;
    }

    /** y = A x for an n x n matrix (column-major). */
    public static void mulVec(double[] a, int n, double[] x, double[] y) {
        java.util.Arrays.fill(y, 0, n, 0.0);
        for (int k = 0; k < n; k++) {
            double xk = x[k];
            if (xk == 0) continue;
            int ck = k * n;
            for (int i = 0; i < n; i++) y[i] += a[i + ck] * xk;
        }
    }
}
