package com.karolex.hydrodynamics.solver.num;

/** Dense LU with partial pivoting, column-major, real or complex (interleaved). */
public final class DenseLU {
    public final int n;
    public final boolean cx;
    private final double[] a;
    private final int[] piv;

    /** Factorizes a copy of the n x n matrix a. */
    public DenseLU(double[] a, int n, boolean cx) {
        this.n = n;
        this.cx = cx;
        int w = cx ? 2 : 1;
        this.a = java.util.Arrays.copyOf(a, n * n * w);
        this.piv = new int[n];
        double[] m = this.a;
        double scale = 0;
        for (int i = 0; i < n * n; i++) scale = Math.max(scale, cx ? Math.hypot(m[2 * i], m[2 * i + 1]) : Math.abs(m[i]));
        double tiny = 1e-300 + scale * 1e-300;
        for (int k = 0; k < n; k++) {
            int p = k;
            double best = -1;
            for (int i = k; i < n; i++) {
                double v = cx ? Math.hypot(m[2 * (i + k * n)], m[2 * (i + k * n) + 1]) : Math.abs(m[i + k * n]);
                if (v > best) {
                    best = v;
                    p = i;
                }
            }
            if (best <= tiny) throw new SingularMatrix("dense LU: no pivot at step " + k + " of " + n);
            piv[k] = p;
            if (p != k) {
                for (int j = 0; j < n; j++) {
                    for (int c = 0; c < w; c++) {
                        int u = (k + j * n) * w + c, v = (p + j * n) * w + c;
                        double t = m[u];
                        m[u] = m[v];
                        m[v] = t;
                    }
                }
            }
            if (cx) {
                double pr = m[2 * (k + k * n)], pi = m[2 * (k + k * n) + 1], d = pr * pr + pi * pi;
                double ir = pr / d, ii = -pi / d;
                for (int i = k + 1; i < n; i++) {
                    int u = 2 * (i + k * n);
                    double xr = m[u], xi = m[u + 1];
                    m[u] = xr * ir - xi * ii;
                    m[u + 1] = xr * ii + xi * ir;
                }
                for (int j = k + 1; j < n; j++) {
                    int kj = 2 * (k + j * n);
                    double br = m[kj], bi = m[kj + 1];
                    if (br == 0 && bi == 0) continue;
                    for (int i = k + 1; i < n; i++) {
                        int ik = 2 * (i + k * n), ij = 2 * (i + j * n);
                        double lr = m[ik], li = m[ik + 1];
                        m[ij] -= lr * br - li * bi;
                        m[ij + 1] -= lr * bi + li * br;
                    }
                }
            } else {
                double pv = m[k + k * n];
                for (int i = k + 1; i < n; i++) m[i + k * n] /= pv;
                for (int j = k + 1; j < n; j++) {
                    double b = m[k + j * n];
                    if (b == 0) continue;
                    int cj = j * n, ck = k * n;
                    for (int i = k + 1; i < n; i++) m[i + cj] -= m[i + ck] * b;
                }
            }
        }
    }

    /** Solves A X = B in place; B is n x nrhs, column-major. */
    public void solve(double[] b, int nrhs) {
        double[] m = a;
        for (int r = 0; r < nrhs; r++) {
            int off = r * n;
            if (cx) {
                for (int k = 0; k < n; k++) {
                    int p = piv[k];
                    if (p != k) {
                        for (int c = 0; c < 2; c++) {
                            double t = b[2 * (off + k) + c];
                            b[2 * (off + k) + c] = b[2 * (off + p) + c];
                            b[2 * (off + p) + c] = t;
                        }
                    }
                }
                for (int k = 0; k < n; k++) {
                    double yr = b[2 * (off + k)], yi = b[2 * (off + k) + 1];
                    if (yr == 0 && yi == 0) continue;
                    for (int i = k + 1; i < n; i++) {
                        int ik = 2 * (i + k * n);
                        double lr = m[ik], li = m[ik + 1];
                        b[2 * (off + i)] -= lr * yr - li * yi;
                        b[2 * (off + i) + 1] -= lr * yi + li * yr;
                    }
                }
                for (int k = n - 1; k >= 0; k--) {
                    int kk = 2 * (k + k * n);
                    double dr = m[kk], di = m[kk + 1], d = dr * dr + di * di;
                    double y0r = b[2 * (off + k)], y0i = b[2 * (off + k) + 1];
                    double yr = (y0r * dr + y0i * di) / d, yi = (y0i * dr - y0r * di) / d;
                    b[2 * (off + k)] = yr;
                    b[2 * (off + k) + 1] = yi;
                    for (int i = 0; i < k; i++) {
                        int ik = 2 * (i + k * n);
                        double ur = m[ik], uim = m[ik + 1];
                        b[2 * (off + i)] -= ur * yr - uim * yi;
                        b[2 * (off + i) + 1] -= ur * yi + uim * yr;
                    }
                }
            } else {
                for (int k = 0; k < n; k++) {
                    int p = piv[k];
                    if (p != k) {
                        double t = b[off + k];
                        b[off + k] = b[off + p];
                        b[off + p] = t;
                    }
                }
                for (int k = 0; k < n; k++) {
                    double y = b[off + k];
                    if (y == 0) continue;
                    for (int i = k + 1; i < n; i++) b[off + i] -= m[i + k * n] * y;
                }
                for (int k = n - 1; k >= 0; k--) {
                    double y = b[off + k] / m[k + k * n];
                    b[off + k] = y;
                    if (y == 0) continue;
                    for (int i = 0; i < k; i++) b[off + i] -= m[i + k * n] * y;
                }
            }
        }
    }
}
