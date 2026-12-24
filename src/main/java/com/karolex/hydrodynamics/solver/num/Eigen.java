package com.karolex.hydrodynamics.solver.num;

/**
 * Eigenvalues and right eigenvectors of a small complex upper Hessenberg matrix: shifted QR
 * iteration to the Schur form T = Z^H H Z, then back substitution in T. Meant for the few dozen
 * rows of an Arnoldi matrix.
 */
public final class Eigen {
    /** values: 2m doubles (complex); vectors: m x m complex column-major, columns of unit length. */
    public final double[] values, vectors;
    public final int m;

    public Eigen(double[] hessenberg, int m) {
        this.m = m;
        double[] t = java.util.Arrays.copyOf(hessenberg, 2 * m * m);
        double[] z = new double[2 * m * m];
        for (int i = 0; i < m; i++) z[2 * (i + i * m)] = 1;
        schur(t, z, m);
        values = new double[2 * m];
        for (int i = 0; i < m; i++) {
            values[2 * i] = t[2 * (i + i * m)];
            values[2 * i + 1] = t[2 * (i + i * m) + 1];
        }
        vectors = new double[2 * m * m];
        double norm = 0;
        for (int i = 0; i < m * m; i++) norm = Math.max(norm, Math.hypot(t[2 * i], t[2 * i + 1]));
        double small = Math.max(norm, 1e-300) * 1e-14;
        double[] y = new double[2 * m];
        for (int k = 0; k < m; k++) {
            java.util.Arrays.fill(y, 0);
            y[2 * k] = 1;
            double lr = values[2 * k], li = values[2 * k + 1];
            for (int i = k - 1; i >= 0; i--) {
                double sr = 0, si = 0;
                for (int j = i + 1; j <= k; j++) {
                    int ij = 2 * (i + j * m);
                    sr += t[ij] * y[2 * j] - t[ij + 1] * y[2 * j + 1];
                    si += t[ij] * y[2 * j + 1] + t[ij + 1] * y[2 * j];
                }
                double dr = t[2 * (i + i * m)] - lr, di = t[2 * (i + i * m) + 1] - li;
                if (Math.hypot(dr, di) < small) {
                    dr = small;
                    di = 0;
                }
                double dd = dr * dr + di * di;
                y[2 * i] = -(sr * dr + si * di) / dd;
                y[2 * i + 1] = -(si * dr - sr * di) / dd;
            }
            double s = 0;
            for (int r = 0; r < m; r++) {
                double vr = 0, vi = 0;
                for (int j = 0; j <= k; j++) {
                    int rj = 2 * (r + j * m);
                    vr += z[rj] * y[2 * j] - z[rj + 1] * y[2 * j + 1];
                    vi += z[rj] * y[2 * j + 1] + z[rj + 1] * y[2 * j];
                }
                vectors[2 * (r + k * m)] = vr;
                vectors[2 * (r + k * m) + 1] = vi;
                s += vr * vr + vi * vi;
            }
            s = Math.sqrt(s);
            if (s > 0) for (int r = 0; r < 2 * m; r++) vectors[2 * k * m + r] /= s;
        }
    }

    private static void schur(double[] h, double[] z, int m) {
        double eps = Math.ulp(1.0);
        // besides the usual test against the neighbouring diagonal, deflate below eps |H| (backward
        // stable): a cluster of eigenvalues near 0, such as the algebraic part of T, has tiny
        // diagonal entries and would never pass the relative test
        double hnorm = 0;
        for (int i = 0; i < m * m; i++) hnorm = Math.max(hnorm, Math.hypot(h[2 * i], h[2 * i + 1]));
        double floor = eps * hnorm;
        int hi = m - 1, iter = 0, total = 0;
        while (hi > 0) {
            int l = hi;
            while (l > 0) {
                int sub = 2 * (l + (l - 1) * m);
                double s = abs(h, l - 1, l - 1, m) + abs(h, l, l, m);
                if (s == 0) s = 1e-300;
                double a = Math.hypot(h[sub], h[sub + 1]);
                if (a <= eps * s || a <= floor) {
                    h[sub] = 0;
                    h[sub + 1] = 0;
                    break;
                }
                l--;
            }
            if (l == hi) {
                hi--;
                iter = 0;
                continue;
            }
            if (++total > 100 * m) throw new ArithmeticException("QR iteration does not converge");
            iter++;
            // Wilkinson shift from the trailing 2 x 2 block of the active window
            double ar = h[2 * (hi - 1 + (hi - 1) * m)], ai = h[2 * (hi - 1 + (hi - 1) * m) + 1];
            double br = h[2 * (hi - 1 + hi * m)], bi = h[2 * (hi - 1 + hi * m) + 1];
            double cr = h[2 * (hi + (hi - 1) * m)], ci = h[2 * (hi + (hi - 1) * m) + 1];
            double dr = h[2 * (hi + hi * m)], di = h[2 * (hi + hi * m) + 1];
            double mr, mi;
            if (iter % 11 == 10) {
                mr = dr + Math.hypot(cr, ci);           // exceptional shift
                mi = di;
            } else {
                double hr = (ar - dr) / 2, hii = (ai - di) / 2;
                double qr = hr * hr - hii * hii + (br * cr - bi * ci), qi = 2 * hr * hii + (br * ci + bi * cr);
                double sq = Math.sqrt(Math.hypot(qr, qi));
                double ang = Math.atan2(qi, qr) / 2;
                double sr = sq * Math.cos(ang), si = sq * Math.sin(ang);
                // the eigenvalue closer to d: d + (h -/+ sqrt)
                double m1r = dr + hr + sr, m1i = di + hii + si, m2r = dr + hr - sr, m2i = di + hii - si;
                if (Math.hypot(m1r - dr, m1i - di) < Math.hypot(m2r - dr, m2i - di)) {
                    mr = m1r;
                    mi = m1i;
                } else {
                    mr = m2r;
                    mi = m2i;
                }
            }
            for (int k = l; k <= hi; k++) {
                h[2 * (k + k * m)] -= mr;
                h[2 * (k + k * m) + 1] -= mi;
            }
            int steps = hi - l;
            double[] cs = new double[steps], snr = new double[steps], sni = new double[steps];
            for (int k = l; k < hi; k++) {
                int a = 2 * (k + k * m), b = 2 * (k + 1 + k * m);
                double xr = h[a], xi = h[a + 1], yr = h[b], yi = h[b + 1];
                double ax = Math.hypot(xr, xi), ay = Math.hypot(yr, yi), c, sr, si;
                if (ay == 0) {
                    c = 1;
                    sr = 0;
                    si = 0;
                } else if (ax == 0) {
                    c = 0;
                    sr = 1;
                    si = 0;
                } else {
                    double t = Math.hypot(ax, ay);
                    c = ax / t;
                    double ur = xr / ax, ui = xi / ax;
                    sr = (ur * yr + ui * yi) / t;
                    si = (ui * yr - ur * yi) / t;
                }
                cs[k - l] = c;
                snr[k - l] = sr;
                sni[k - l] = si;
                // rows k, k+1 <- G rows, G = [c s; -conj(s) c], over all columns k..m-1
                for (int j = k; j < m; j++) {
                    int p = 2 * (k + j * m), q = 2 * (k + 1 + j * m);
                    double pr = h[p], pi = h[p + 1], qr = h[q], qi = h[q + 1];
                    h[p] = c * pr + sr * qr - si * qi;
                    h[p + 1] = c * pi + sr * qi + si * qr;
                    h[q] = -(sr * pr + si * pi) + c * qr;
                    h[q + 1] = -(sr * pi - si * pr) + c * qi;
                }
            }
            for (int k = l; k < hi; k++) {
                double c = cs[k - l], sr = snr[k - l], si = sni[k - l];
                int rows = Math.min(k + 2, hi);
                // columns k, k+1 <- columns G^H, G^H = [c -s; conj(s) c]
                for (int r = 0; r <= rows; r++) rotateColumns(h, r, k, m, c, sr, si);
                for (int r = 0; r < m; r++) rotateColumns(z, r, k, m, c, sr, si);
            }
            for (int k = l; k <= hi; k++) {
                h[2 * (k + k * m)] += mr;
                h[2 * (k + k * m) + 1] += mi;
            }
        }
    }

    private static void rotateColumns(double[] h, int r, int k, int m, double c, double sr, double si) {
        int p = 2 * (r + k * m), q = 2 * (r + (k + 1) * m);
        double pr = h[p], pi = h[p + 1], qr = h[q], qi = h[q + 1];
        // new_p = p c + q conj(s); new_q = -p s + q c
        h[p] = pr * c + qr * sr + qi * si;
        h[p + 1] = pi * c + qi * sr - qr * si;
        h[q] = -(pr * sr - pi * si) + qr * c;
        h[q + 1] = -(pr * si + pi * sr) + qi * c;
    }

    private static double abs(double[] h, int i, int j, int m) {
        int p = 2 * (i + j * m);
        return Math.hypot(h[p], h[p + 1]);
    }
}
