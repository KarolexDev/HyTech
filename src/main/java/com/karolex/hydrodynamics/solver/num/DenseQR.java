package com.karolex.hydrodynamics.solver.num;

/**
 * Householder QR with column pivoting (as LAPACK's geqp3): A P = Q R, column-major, real or
 * complex. The reflectors are kept below the diagonal, R on and above it. H_i = I - tau_i v_i v_i^H
 * with v_i(0) = 1, and Q = H_0 H_1 ... H_{k-1}.
 */
public final class DenseQR {
    public final int m, n, steps;
    public final boolean cx;
    private final int w;
    public final double[] a;
    public final double[] tau;
    public final int[] perm;

    /** Factorizes the m x n matrix a in place (a is taken over). */
    public DenseQR(double[] a, int m, int n, boolean cx) {
        this.m = m;
        this.n = n;
        this.cx = cx;
        this.w = cx ? 2 : 1;
        this.a = a;
        this.steps = Math.min(m, n);
        this.tau = new double[Math.max(steps, 1) * w];
        this.perm = new int[n];
        for (int j = 0; j < n; j++) perm[j] = j;
        double[] vn1 = new double[n], vn2 = new double[n];
        for (int j = 0; j < n; j++) {
            vn1[j] = norm(j, 0);
            vn2[j] = vn1[j];
        }
        int j = 0;
        if (Math.min(m, n) >= CROSS) {
            double[] f = new double[n * NB * w];
            double[] pan = new double[m * NB * w];
            int top = steps - CROSS / 2;
            while (j < top) j += panel(j, Math.min(NB, top - j), vn1, vn2, f, pan);
        }
        unblocked(j, vn1, vn2);
    }

    /** Block size, and the size below which the factorization and Q^H B stay unblocked. */
    static final int NB = 32, CROSS = 96;
    private static final double TOL3Z = Math.sqrt(Math.ulp(1.0));

    /** Steps from..steps-1, one reflector at a time (LAPACK laqp2). */
    private void unblocked(int from, double[] vn1, double[] vn2) {
        double tol3z = TOL3Z;
        for (int i = from; i < steps; i++) {
            int pvt = i;
            for (int j = i + 1; j < n; j++) if (vn1[j] > vn1[pvt]) pvt = j;
            if (pvt != i) {
                int ci = i * m * w, cp = pvt * m * w;
                for (int r = 0; r < m * w; r++) {
                    double t = a[ci + r];
                    a[ci + r] = a[cp + r];
                    a[cp + r] = t;
                }
                int t = perm[i];
                perm[i] = perm[pvt];
                perm[pvt] = t;
                vn1[pvt] = vn1[i];
                vn2[pvt] = vn2[i];
            }
            reflector(i);
            applyStep(i, a, m, i + 1, n);
            for (int j = i + 1; j < n; j++) {
                if (vn1[j] == 0) continue;
                double aij = cx ? Math.hypot(a[2 * (i + j * m)], a[2 * (i + j * m) + 1]) : Math.abs(a[i + j * m]);
                double temp = 1 - (aij / vn1[j]) * (aij / vn1[j]);
                temp = Math.max(temp, 0);
                double temp2 = temp * (vn1[j] / vn2[j]) * (vn1[j] / vn2[j]);
                if (temp2 <= tol3z) {
                    vn1[j] = norm(j, i + 1);
                    vn2[j] = vn1[j];
                } else {
                    vn1[j] *= Math.sqrt(temp);
                }
            }
        }
    }

    /**
     * Up to nb steps from column j with delayed updates (LAPACK laqps): the columns right of the
     * panel see each reflector only through F, A(rk, :) and the pivot column, and are brought up to
     * date at the end with one product. Returns the number of steps taken: fewer than nb when a
     * column norm has to be computed anew.
     */
    private int panel(int j, int nb, double[] vn1, double[] vn2, double[] f, double[] pan) {
        int lastrk = Math.min(m, n);
        IntList again = new IntList();
        double[] aux = new double[nb * w];
        double[] row = new double[n * w];
        int k = 0;
        while (k < nb && again.size == 0) {
            int c = j + k;
            int pvt = c;
            for (int q = c + 1; q < n; q++) if (vn1[q] > vn1[pvt]) pvt = q;
            if (pvt != c) {
                int ci = c * m * w, cp = pvt * m * w;
                for (int r = 0; r < m * w; r++) {
                    double t = a[ci + r];
                    a[ci + r] = a[cp + r];
                    a[cp + r] = t;
                }
                for (int l = 0; l < k; l++)
                    for (int s = 0; s < w; s++) {
                        double t = f[(c + l * n) * w + s];
                        f[(c + l * n) * w + s] = f[(pvt + l * n) * w + s];
                        f[(pvt + l * n) * w + s] = t;
                    }
                int t = perm[c];
                perm[c] = perm[pvt];
                perm[pvt] = t;
                vn1[pvt] = vn1[c];
                vn2[pvt] = vn2[c];
            }
            int len = m - c;
            // the earlier reflectors of this panel, applied to the pivot column: A(c:, c) -= A(c:, j:c) F(c, 0:k)^H
            if (k > 0) {
                copyPanel(pan, c, j, k);
                Blas.gemm(len, 1, k, -1, pan, 0, len, f, c, n, true, a, c + c * m, m, cx);
            }
            reflector(c);
            double akr = a[(c + c * m) * w], aki = cx ? a[(c + c * m) * w + 1] : 0;
            a[(c + c * m) * w] = 1;
            if (cx) a[(c + c * m) * w + 1] = 0;
            double tr = tau[c * w], ti = cx ? tau[c * w + 1] : 0;
            // F(c+1:n, k) = tau A(c:, c+1:n)^H v
            Blas.dotsH(len, n - c - 1, tr, ti, a, c + (c + 1) * m, m, a, c + c * m, f, c + 1 + k * n, cx);
            for (int q = j; q <= c; q++) {
                f[(q + k * n) * w] = 0;
                if (cx) f[(q + k * n) * w + 1] = 0;
            }
            // F(c+1:n, k) -= tau F(c+1:n, 0:k) A(c:, j:c)^H v
            if (k > 0) {
                Blas.dotsH(len, k, -tr, -ti, a, c + j * m, m, a, c + c * m, aux, 0, cx);
                Blas.gemm(n - c - 1, 1, k, 1, f, c + 1, n, aux, 0, k, false, f, c + 1 + k * n, n, cx);
            }
            // row c of the columns to the right: A(c, c+1:n) -= A(c, j:c+1) F(c+1:n, 0:k+1)^H
            if (c + 1 < n) {
                for (int l = 0; l <= k; l++) {
                    aux[l * w] = a[(c + (j + l) * m) * w];
                    if (cx) aux[l * w + 1] = -a[(c + (j + l) * m) * w + 1];      // conj, so that row = conj(F conj(x))
                }
                java.util.Arrays.fill(row, 0, (n - c - 1) * w, 0.0);
                Blas.gemm(n - c - 1, 1, k + 1, 1, f, c + 1, n, aux, 0, k + 1, false, row, 0, n, cx);
                for (int q = c + 1; q < n; q++) {
                    a[(c + q * m) * w] -= row[(q - c - 1) * w];
                    if (cx) a[(c + q * m) * w + 1] += row[(q - c - 1) * w + 1];
                }
            }
            if (c < lastrk - 1) {
                for (int q = c + 1; q < n; q++) {
                    if (vn1[q] == 0) continue;
                    double aij = cx ? Math.hypot(a[2 * (c + q * m)], a[2 * (c + q * m) + 1]) : Math.abs(a[c + q * m]);
                    double temp = aij / vn1[q];
                    temp = Math.max(0, (1 + temp) * (1 - temp));
                    double temp2 = temp * (vn1[q] / vn2[q]) * (vn1[q] / vn2[q]);
                    if (temp2 <= TOL3Z) again.add(q);
                    else vn1[q] *= Math.sqrt(temp);
                }
            }
            a[(c + c * m) * w] = akr;
            if (cx) a[(c + c * m) * w + 1] = aki;
            k++;
        }
        int rk = j + k;          // first row not yet up to date in the columns right of the panel
        if (k < Math.min(n - j, m - j) && rk < m) {
            copyPanel(pan, rk, j, k);
            Blas.gemm(m - rk, n - j - k, k, -1, pan, 0, m - rk, f, j + k, n, true, a, rk + (j + k) * m, m, cx);
        }
        for (int i = 0; i < again.size; i++) {
            int q = again.get(i);
            vn1[q] = norm(q, rk);
            vn2[q] = vn1[q];
        }
        return k;
    }

    /** pan := A(r0:m, j:j+k), contiguous with leading dimension m - r0. */
    private void copyPanel(double[] pan, int r0, int j, int k) {
        int len = m - r0;
        for (int l = 0; l < k; l++) System.arraycopy(a, (r0 + (j + l) * m) * w, pan, l * len * w, len * w);
    }

    private double norm(int j, int from) {
        double s = 0, scale = 0;
        int base = j * m;
        for (int r = from; r < m; r++) {
            if (cx) {
                scale = Math.max(scale, Math.max(Math.abs(a[2 * (base + r)]), Math.abs(a[2 * (base + r) + 1])));
            } else {
                scale = Math.max(scale, Math.abs(a[base + r]));
            }
        }
        if (scale == 0) return 0;
        for (int r = from; r < m; r++) {
            if (cx) {
                double x = a[2 * (base + r)] / scale, y = a[2 * (base + r) + 1] / scale;
                s += x * x + y * y;
            } else {
                double x = a[base + r] / scale;
                s += x * x;
            }
        }
        return scale * Math.sqrt(s);
    }

    /** Builds reflector i from column i, rows i..m-1 (LAPACK larfg). */
    private void reflector(int i) {
        int d = i + i * m;
        double xnorm = norm(i, i + 1);
        if (cx) {
            double ar = a[2 * d], ai = a[2 * d + 1];
            if (xnorm == 0 && ai == 0) {
                tau[2 * i] = 0;
                tau[2 * i + 1] = 0;
                return;
            }
            double beta = -Math.copySign(Math.sqrt(ar * ar + ai * ai + xnorm * xnorm), ar);
            tau[2 * i] = (beta - ar) / beta;
            tau[2 * i + 1] = -ai / beta;
            double dr = ar - beta, di = ai, dd = dr * dr + di * di;
            double sr = dr / dd, si = -di / dd;
            for (int r = i + 1; r < m; r++) {
                int u = 2 * (r + i * m);
                double xr = a[u], xi = a[u + 1];
                a[u] = xr * sr - xi * si;
                a[u + 1] = xr * si + xi * sr;
            }
            a[2 * d] = beta;
            a[2 * d + 1] = 0;
        } else {
            double alpha = a[d];
            if (xnorm == 0) {
                tau[i] = 0;
                return;
            }
            double beta = -Math.copySign(Math.hypot(alpha, xnorm), alpha);
            tau[i] = (beta - alpha) / beta;
            double s = 1 / (alpha - beta);
            for (int r = i + 1; r < m; r++) a[r + i * m] *= s;
            a[d] = beta;
        }
    }

    /** Applies H_i^H to columns c0..c1-1 of b (m rows used, leading dimension ldb). */
    private void applyStep(int i, double[] b, int ldb, int c0, int c1) {
        if (cx) {
            double tr = tau[2 * i], ti = -tau[2 * i + 1];      // conj(tau)
            if (tr == 0 && ti == 0) return;
            int vbase = i * m;
            for (int c = c0; c < c1; c++) {
                int bb = c * ldb;
                double dr = b[2 * (bb + i)], di = b[2 * (bb + i) + 1];
                for (int r = i + 1; r < m; r++) {
                    double vr = a[2 * (vbase + r)], vi = a[2 * (vbase + r) + 1];
                    double xr = b[2 * (bb + r)], xi = b[2 * (bb + r) + 1];
                    dr += vr * xr + vi * xi;
                    di += vr * xi - vi * xr;
                }
                double fr = tr * dr - ti * di, fi = tr * di + ti * dr;
                b[2 * (bb + i)] -= fr;
                b[2 * (bb + i) + 1] -= fi;
                for (int r = i + 1; r < m; r++) {
                    double vr = a[2 * (vbase + r)], vi = a[2 * (vbase + r) + 1];
                    b[2 * (bb + r)] -= vr * fr - vi * fi;
                    b[2 * (bb + r) + 1] -= vr * fi + vi * fr;
                }
            }
        } else {
            double t = tau[i];
            if (t == 0) return;
            int vbase = i * m;
            int c = c0;
            for (; c + 3 < c1; c += 4) {
                int p0 = c * ldb, p1 = p0 + ldb, p2 = p1 + ldb, p3 = p2 + ldb;
                double s0 = b[p0 + i], s1 = b[p1 + i], s2 = b[p2 + i], s3 = b[p3 + i];
                for (int r = i + 1; r < m; r++) {
                    double v = a[vbase + r];
                    s0 += v * b[p0 + r];
                    s1 += v * b[p1 + r];
                    s2 += v * b[p2 + r];
                    s3 += v * b[p3 + r];
                }
                double f0 = t * s0, f1 = t * s1, f2 = t * s2, f3 = t * s3;
                b[p0 + i] -= f0;
                b[p1 + i] -= f1;
                b[p2 + i] -= f2;
                b[p3 + i] -= f3;
                for (int r = i + 1; r < m; r++) {
                    double v = a[vbase + r];
                    b[p0 + r] -= v * f0;
                    b[p1 + r] -= v * f1;
                    b[p2 + r] -= v * f2;
                    b[p3 + r] -= v * f3;
                }
            }
            for (; c < c1; c++) {
                int bb = c * ldb;
                double dot = b[bb + i];
                for (int r = i + 1; r < m; r++) dot += a[vbase + r] * b[bb + r];
                double f = t * dot;
                b[bb + i] -= f;
                for (int r = i + 1; r < m; r++) b[bb + r] -= a[vbase + r] * f;
            }
        }
    }

    /**
     * B := Q^H B for the first `ncols` columns of B (m rows, leading dimension ldb). Many columns go
     * by blocks of reflectors, H_j ... H_{j+31} = I - V T V^H (LAPACK larft and larfb).
     */
    public void applyQH(double[] b, int ldb, int ncols) {
        if (ncols < 16 || steps < NB) {
            for (int i = 0; i < steps; i++) applyStep(i, b, ldb, 0, ncols);
            return;
        }
        double[] v = new double[m * NB * w], vh = new double[m * NB * w];
        double[] t = new double[NB * NB * w], wk = new double[NB * ncols * w], w2 = new double[NB * ncols * w];
        for (int j = 0; j < steps; j += NB) {
            int kb = Math.min(NB, steps - j), mm = m - j;
            for (int l = 0; l < kb; l++) {
                int vo = l * mm * w;
                java.util.Arrays.fill(v, vo, vo + l * w, 0.0);
                v[vo + l * w] = 1;
                if (cx) v[vo + l * w + 1] = 0;
                System.arraycopy(a, (j + l + 1 + (j + l) * m) * w, v, vo + (l + 1) * w, (mm - l - 1) * w);
            }
            java.util.Arrays.fill(t, 0.0);
            for (int i = 0; i < kb; i++) {
                double tr = tau[(j + i) * w], ti = cx ? tau[(j + i) * w + 1] : 0;
                if (i > 0) {
                    Blas.dotsH(mm - i, i, -tr, -ti, v, i, mm, v, i + i * mm, t, i * NB, cx);
                    for (int r = 0; r < i; r++) {
                        double sr = 0, si = 0;
                        for (int l = r; l < i; l++) {
                            int p = (r + l * NB) * w, q = (l + i * NB) * w;
                            if (cx) {
                                sr += t[p] * t[q] - t[p + 1] * t[q + 1];
                                si += t[p] * t[q + 1] + t[p + 1] * t[q];
                            } else {
                                sr += t[p] * t[q];
                            }
                        }
                        t[(r + i * NB) * w] = sr;
                        if (cx) t[(r + i * NB) * w + 1] = si;
                    }
                }
                t[(i + i * NB) * w] = tr;
                if (cx) t[(i + i * NB) * w + 1] = ti;
            }
            for (int i = 0; i < kb; i++)
                for (int r = 0; r < mm; r++) {
                    vh[(i + r * kb) * w] = v[(r + i * mm) * w];
                    if (cx) vh[(i + r * kb) * w + 1] = -v[(r + i * mm) * w + 1];
                }
            java.util.Arrays.fill(wk, 0, kb * ncols * w, 0.0);
            Blas.gemm(kb, ncols, mm, 1, vh, 0, kb, b, j, ldb, false, wk, 0, kb, cx);
            // W2 = T^H W
            for (int c = 0; c < ncols; c++)
                for (int i = 0; i < kb; i++) {
                    double sr = 0, si = 0;
                    for (int l = 0; l <= i; l++) {
                        int p = (l + i * NB) * w, q = (l + c * kb) * w;
                        if (cx) {
                            sr += t[p] * wk[q] + t[p + 1] * wk[q + 1];
                            si += t[p] * wk[q + 1] - t[p + 1] * wk[q];
                        } else {
                            sr += t[p] * wk[q];
                        }
                    }
                    w2[(i + c * kb) * w] = sr;
                    if (cx) w2[(i + c * kb) * w + 1] = si;
                }
            Blas.gemm(mm, ncols, kb, -1, v, 0, mm, w2, 0, kb, false, b, j, ldb, cx);
        }
    }

    /**
     * B(0:r, :) := R(0:r, 0:r)^{-1} B(0:r, :) for `ncols` columns of B (B starts at entry bo, leading
     * dimension ldb): back substitution, four columns at a time.
     */
    public void solveR(double[] b, int bo, int ldb, int ncols, int r) {
        if (!cx) {
            int c = 0;
            for (; c + 3 < ncols; c += 4) {
                int b0 = bo + c * ldb, b1 = b0 + ldb, b2 = b1 + ldb, b3 = b2 + ldb;
                for (int i = r - 1; i >= 0; i--) {
                    int ac = i * m;
                    double d = a[ac + i];
                    double x0 = b[b0 + i] / d, x1 = b[b1 + i] / d, x2 = b[b2 + i] / d, x3 = b[b3 + i] / d;
                    b[b0 + i] = x0;
                    b[b1 + i] = x1;
                    b[b2 + i] = x2;
                    b[b3 + i] = x3;
                    for (int q = 0; q < i; q++) {
                        double rq = a[ac + q];
                        b[b0 + q] -= rq * x0;
                        b[b1 + q] -= rq * x1;
                        b[b2 + q] -= rq * x2;
                        b[b3 + q] -= rq * x3;
                    }
                }
            }
            for (; c < ncols; c++) {
                int b0 = bo + c * ldb;
                for (int i = r - 1; i >= 0; i--) {
                    int ac = i * m;
                    double x0 = b[b0 + i] / a[ac + i];
                    b[b0 + i] = x0;
                    if (x0 == 0) continue;
                    for (int q = 0; q < i; q++) b[b0 + q] -= a[ac + q] * x0;
                }
            }
            return;
        }
        for (int c = 0; c < ncols; c++) {
            int b0 = 2 * (bo + c * ldb);
            for (int i = r - 1; i >= 0; i--) {
                int ac = 2 * i * m;
                double dr = a[ac + 2 * i], di = a[ac + 2 * i + 1], dd = dr * dr + di * di;
                double yr = b[b0 + 2 * i], yi = b[b0 + 2 * i + 1];
                double xr = (yr * dr + yi * di) / dd, xi = (yi * dr - yr * di) / dd;
                b[b0 + 2 * i] = xr;
                b[b0 + 2 * i + 1] = xi;
                if (xr == 0 && xi == 0) continue;
                for (int q = 0; q < 2 * i; q += 2) {
                    double ar = a[ac + q], ai = a[ac + q + 1];
                    b[b0 + q] -= ar * xr - ai * xi;
                    b[b0 + q + 1] -= ar * xi + ai * xr;
                }
            }
        }
    }

    /** |R(j, j)|. */
    public double diagAbs(int j) {
        int d = j + j * m;
        return cx ? Math.hypot(a[2 * d], a[2 * d + 1]) : Math.abs(a[d]);
    }

    /** The inverse of the leading r x r block of R, column-major r x r. */
    public double[] rInverse(int r) {
        double[] t = new double[r * r * w];
        if (cx) {
            for (int j = 0; j < r; j++) {
                int jj = 2 * (j + j * m);
                double dr = a[jj], di = a[jj + 1], dd = dr * dr + di * di;
                t[2 * (j + j * r)] = dr / dd;
                t[2 * (j + j * r) + 1] = -di / dd;
                for (int i = j - 1; i >= 0; i--) {
                    double sr = 0, si = 0;
                    for (int l = i + 1; l <= j; l++) {
                        int il = 2 * (i + l * m), lj = 2 * (l + j * r);
                        double ar = a[il], ai = a[il + 1], br = t[lj], bi = t[lj + 1];
                        sr += ar * br - ai * bi;
                        si += ar * bi + ai * br;
                    }
                    int ii = 2 * (i + i * m);
                    double pr = a[ii], pi = a[ii + 1], pd = pr * pr + pi * pi;
                    // t(i,j) = -s / R(i,i)
                    t[2 * (i + j * r)] = -(sr * pr + si * pi) / pd;
                    t[2 * (i + j * r) + 1] = -(si * pr - sr * pi) / pd;
                }
            }
        } else {
            for (int j = 0; j < r; j++) {
                t[j + j * r] = 1 / a[j + j * m];
                for (int i = j - 1; i >= 0; i--) {
                    double s = 0;
                    for (int l = i + 1; l <= j; l++) s += a[i + l * m] * t[l + j * r];
                    t[i + j * r] = -s / a[i + i * m];
                }
            }
        }
        return t;
    }
}
