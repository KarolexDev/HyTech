package com.karolex.hydrodynamics.solver.tests;

import java.util.Random;

import com.karolex.hydrodynamics.solver.num.DenseLU;
import com.karolex.hydrodynamics.solver.num.DenseQR;
import com.karolex.hydrodynamics.solver.num.Eigen;
import com.karolex.hydrodynamics.solver.num.Gmres;
import com.karolex.hydrodynamics.solver.num.SingularMatrix;
import com.karolex.hydrodynamics.solver.num.Sparse;
import com.karolex.hydrodynamics.solver.num.SparseLU;

/** The numerical kernels against dense LU and against their definitions. */
public final class NumTest {
    /** A random sparse matrix with a few entries per column, made nonsingular by a permuted diagonal. */
    static Sparse randomSparse(int n, boolean cx, long seed, int perCol) {
        Random rng = new Random(seed);
        Sparse.Builder b = new Sparse.Builder(n, n, cx, n * (perCol + 1));
        int[] perm = new int[n];
        for (int i = 0; i < n; i++) perm[i] = i;
        for (int i = n - 1; i > 0; i--) {
            int j = rng.nextInt(i + 1), t = perm[i];
            perm[i] = perm[j];
            perm[j] = t;
        }
        for (int j = 0; j < n; j++) {
            b.add(perm[j], j, 2 + rng.nextDouble(), cx ? rng.nextDouble() : 0);
            for (int k = 0; k < perCol; k++) b.add(rng.nextInt(n), j, rng.nextGaussian(), cx ? rng.nextGaussian() : 0);
        }
        return b.build();
    }

    static double[] dense(Sparse a) {
        int w = a.cx ? 2 : 1;
        double[] d = new double[a.rows * a.cols * w];
        for (int j = 0; j < a.cols; j++)
            for (int p = a.ptr[j]; p < a.ptr[j + 1]; p++)
                for (int c = 0; c < w; c++) d[(a.idx[p] + j * a.rows) * w + c] += a.val[p * w + c];
        return d;
    }

    static double[] randomVec(int len, long seed) {
        Random rng = new Random(seed);
        double[] v = new double[len];
        for (int i = 0; i < len; i++) v[i] = rng.nextGaussian();
        return v;
    }

    static double maxDiff(double[] a, double[] b) {
        double m = 0;
        for (int i = 0; i < a.length; i++) m = Math.max(m, Math.abs(a[i] - b[i]));
        return m;
    }

    public static void testSparseLuMatchesDense() {
        for (boolean cx : new boolean[]{false, true}) {
            for (int seed = 0; seed < 4; seed++) {
                int n = 60 + 20 * seed, w = cx ? 2 : 1;
                Sparse a = randomSparse(n, cx, seed, 3);
                double[] b = randomVec(n * w, 100 + seed);
                double[] x1 = b.clone();
                int[] order = new int[n];
                for (int i = 0; i < n; i++) order[i] = n - 1 - i;
                SparseLU.factor(a, order, null).solve(x1);
                double[] x2 = b.clone();
                new DenseLU(dense(a), n, cx).solve(x2, 1);
                T.small(maxDiff(x1, x2), 1e-9, "sparse against dense LU, cx=" + cx + " seed " + seed);
                double[] r = new double[n * w];
                a.mul(x1, r, w);
                T.small(maxDiff(r, b), 1e-9, "residual");
            }
        }
    }

    public static void testSingularIsRefused() {
        Sparse.Builder b = new Sparse.Builder(3, 3, false, 4);
        b.add(0, 0, 1);
        b.add(1, 1, 1);
        b.add(2, 0, 1);
        Sparse a = b.build();
        T.raises(SingularMatrix.class, () -> SparseLU.factor(a, null, null), "zero column");
    }

    public static void testIlutPreconditionsGmres() {
        for (boolean cx : new boolean[]{false, true}) {
            int n = 400, w = cx ? 2 : 1;
            Sparse a = randomSparse(n, cx, 7, 2);
            SparseLU ilu = SparseLU.factor(a, null, null, 0.1, 1e-2);
            double[] b = randomVec(n * w, 3);
            double[] x = new double[n * w];
            Gmres.Result res = Gmres.solve((u, y) -> a.mul(u, y, w), (u, y) -> {
                System.arraycopy(u, 0, y, 0, n * w);
                ilu.solve(y);
            }, b, x, n * w, cx, 1e-12, 50, 500);
            T.check(res.converged, "converged, cx=" + cx + ": " + res.residual);
            double[] ref = b.clone();
            SparseLU.factor(a, null, null).solve(ref);
            T.small(maxDiff(x, ref), 1e-8, "ILUT + GMRES against LU");
            T.check(ilu.nnz() <= SparseLU.factor(a, null, null).nnz(), "ILUT is not larger");
        }
    }

    public static void testGmresPlain() {
        for (boolean cx : new boolean[]{false, true}) {
            int n = 50, w = cx ? 2 : 1;
            Sparse a = randomSparse(n, cx, 11, 2);
            double[] b = randomVec(n * w, 5), x = new double[n * w];
            Gmres.Result res = Gmres.solve((u, y) -> a.mul(u, y, w), null, b, x, n * w, cx, 1e-12, 60, 200);
            T.check(res.converged, "converged");
            double[] r = new double[n * w];
            a.mul(x, r, w);
            T.small(maxDiff(r, b), 1e-9, "residual, cx=" + cx);
        }
    }

    public static void testQrWithPivoting() {
        for (boolean cx : new boolean[]{false, true}) {
            int m = 30, n = 12, w = cx ? 2 : 1;
            double[] a = randomVec(m * n * w, 21);
            double[] keep = a.clone();
            DenseQR qr = new DenseQR(a, m, n, cx);
            // Q^H applied to A P must give R
            double[] ap = new double[m * n * w];
            for (int j = 0; j < n; j++) System.arraycopy(keep, qr.perm[j] * m * w, ap, j * m * w, m * w);
            qr.applyQH(ap, m, n);
            for (int j = 0; j < n; j++) {
                for (int i = 0; i < m; i++) {
                    for (int c = 0; c < w; c++) {
                        double expect = i <= j ? qr.a[(i + j * m) * w + c] : 0;
                        T.near(ap[(i + j * m) * w + c], expect, 1e-12, "Q^H A P = R at " + i + "," + j);
                    }
                }
            }
            for (int j = 1; j < n; j++) T.check(qr.diagAbs(j) <= qr.diagAbs(j - 1) * (1 + 1e-12), "pivoting orders |R(j,j)|");
            double[] rinv = qr.rInverse(n);
            // R * Rinv = I
            for (int i = 0; i < n; i++) {
                for (int j = 0; j < n; j++) {
                    double sr = 0, si = 0;
                    for (int l = 0; l < n; l++) {
                        double rr = l >= i ? qr.a[(i + l * m) * w] : 0, ri = cx && l >= i ? qr.a[(i + l * m) * w + 1] : 0;
                        double tr = rinv[(l + j * n) * w], ti = cx ? rinv[(l + j * n) * w + 1] : 0;
                        sr += rr * tr - ri * ti;
                        si += rr * ti + ri * tr;
                    }
                    T.near(sr, i == j ? 1 : 0, 1e-10, "R Rinv real");
                    T.near(si, 0, 1e-10, "R Rinv imag");
                }
            }
        }
    }

    /** The blocked paths (panels of 32 with delayed updates, block reflectors, back substitution). */
    public static void testBlockedQr() {
        int[][] shapes = {{200, 150}, {130, 250}, {420, 300}, {300, 300}};
        for (boolean cx : new boolean[]{false, true}) {
            for (int si = 0; si < shapes.length; si++) {
                int m = shapes[si][0], n = shapes[si][1], w = cx ? 2 : 1;
                double[] a = randomVec(m * n * w, 31 + si);
                // graded columns, and on one shape dependent ones: both make the norms downdate badly
                for (int j = 0; j < n; j++) {
                    double s = Math.pow(10, -8.0 * ((j * 7) % n) / n);
                    for (int q = j * m * w; q < (j + 1) * m * w; q++) a[q] *= s;
                }
                if (si == 0)
                    for (int j = 100; j < n; j++)
                        for (int q = 0; q < m * w; q++) a[j * m * w + q] = a[(j - 100) * m * w + q] - 0.5 * a[(j - 99) * m * w + q];
                double[] keep = a.clone();
                DenseQR qr = new DenseQR(a, m, n, cx);
                double big = qr.diagAbs(0);
                double[] ap = new double[m * n * w];
                for (int j = 0; j < n; j++) System.arraycopy(keep, qr.perm[j] * m * w, ap, j * m * w, m * w);
                double[] one = ap.clone();
                qr.applyQH(ap, m, n);
                double worst = 0;
                for (int j = 0; j < n; j++)
                    for (int i = 0; i < m; i++)
                        for (int c = 0; c < w; c++) {
                            double expect = i <= j ? qr.a[(i + j * m) * w + c] : 0;
                            worst = Math.max(worst, Math.abs(ap[(i + j * m) * w + c] - expect));
                        }
                T.small(worst / big, 1e-12, "Q^H A P = R, " + m + "x" + n + " cx=" + cx);
                // block reflectors agree with one reflector at a time (one column is applied unblocked)
                for (int j = 0; j < 5; j++) {
                    double[] col = java.util.Arrays.copyOfRange(one, j * m * w, (j + 1) * m * w);
                    qr.applyQH(col, m, 1);
                    double d = 0;
                    for (int q = 0; q < m * w; q++) d = Math.max(d, Math.abs(col[q] - ap[j * m * w + q]));
                    T.small(d / big, 1e-13, "blocked and unblocked Q^H agree");
                }
                for (int j = 1; j < qr.steps; j++)
                    T.check(qr.diagAbs(j) <= qr.diagAbs(j - 1) * (1 + 1e-6) + 1e-14 * big, "pivoting orders |R(j,j)| at " + j);
                if (si == 0) T.check(qr.diagAbs(100) < 1e-12 * big, "rank 100 found: " + qr.diagAbs(100) / big);
                // back substitution: R(0:r,0:r) x = b for nine columns
                int r = si == 0 ? 100 : qr.steps, nc = 9;
                double[] b = randomVec(r * nc * w, 7), x = b.clone();
                qr.solveR(x, 0, r, nc, r);
                double res = 0, nb = 0;
                for (int c = 0; c < nc; c++)
                    for (int i = 0; i < r; i++) {
                        double sr = 0, sim = 0;
                        for (int l = i; l < r; l++) {
                            double rr = qr.a[(i + l * m) * w], ri = cx ? qr.a[(i + l * m) * w + 1] : 0;
                            double xr = x[(l + c * r) * w], xi = cx ? x[(l + c * r) * w + 1] : 0;
                            sr += rr * xr - ri * xi;
                            sim += rr * xi + ri * xr;
                        }
                        res = Math.max(res, Math.hypot(sr - b[(i + c * r) * w], cx ? sim - b[(i + c * r) * w + 1] : 0));
                    }
                for (int q = 0; q < x.length; q++) nb = Math.max(nb, Math.abs(x[q]));
                T.small(res / (big * nb), 1e-13, "R x = b, " + m + "x" + n + " cx=" + cx);
            }
        }
    }

    public static void testRankIsFound() {
        int m = 10, n = 6;
        double[] a = randomVec(m * n, 2);
        for (int i = 0; i < m; i++) a[i + 5 * m] = a[i] + 2 * a[i + m];       // column 5 depends on 0, 1
        DenseQR qr = new DenseQR(a, m, n, false);
        T.check(qr.diagAbs(5) < 1e-12 * qr.diagAbs(0), "rank 5: " + qr.diagAbs(5));
    }

    public static void testEigenOfHessenberg() {
        Random rng = new Random(4);
        // the last two: rows from 20 on scaled by 1e-13, a cluster of eigenvalues near 0 as in the
        // algebraic part of an Arnoldi matrix over the whole Krylov space
        int[] sizes = {1, 2, 5, 20, 40, 60, 200};
        for (int q = 0; q < sizes.length; q++) {
            int m = sizes[q];
            boolean cluster = q >= 5;
            double[] h = new double[2 * m * m];
            for (int j = 0; j < m; j++)
                for (int i = 0; i <= Math.min(j + 1, m - 1); i++) h[2 * (i + j * m)] = rng.nextGaussian() * (cluster && i >= 20 ? 1e-13 : 1);
            Eigen e = new Eigen(h, m);
            for (int k = 0; k < m; k++) {
                double lr = e.values[2 * k], li = e.values[2 * k + 1];
                double res = 0;
                for (int i = 0; i < m; i++) {
                    double sr = 0, si = 0;
                    for (int j = 0; j < m; j++) {
                        double vr = e.vectors[2 * (j + k * m)], vi = e.vectors[2 * (j + k * m) + 1];
                        sr += h[2 * (i + j * m)] * vr;
                        si += h[2 * (i + j * m)] * vi;
                    }
                    double vr = e.vectors[2 * (i + k * m)], vi = e.vectors[2 * (i + k * m) + 1];
                    sr -= lr * vr - li * vi;
                    si -= lr * vi + li * vr;
                    res = Math.max(res, Math.hypot(sr, si));
                }
                T.small(res, 1e-9, "H v = lambda v, m=" + m + " k=" + k);
            }
        }
    }
}
