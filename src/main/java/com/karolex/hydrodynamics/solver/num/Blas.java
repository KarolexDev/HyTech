package com.karolex.hydrodynamics.solver.num;

/**
 * The few dense kernels the blocked factorizations need, real and complex (interleaved), column-major.
 * Offsets and leading dimensions count entries, not doubles. The inner loops run down columns, so
 * that the JIT can vectorize the real ones; dot products keep four independent sums.
 */
final class Blas {
    private Blas() {}

    /** Rows per pass: a panel of this many rows and 32 columns stays in the L2 cache. */
    private static final int RB = 512;

    /**
     * C(m x n) += alpha * A(m x k) * op(B), op(B) = B (k x n) or, with bh, B^H for B given as n x k.
     * C must not overlap A or B.
     */
    static void gemm(int m, int n, int k, double alpha, double[] A, int ao, int lda,
                     double[] B, int bo, int ldb, boolean bh, double[] C, int co, int ldc, boolean cx) {
        if (m <= 0 || n <= 0 || k <= 0) return;
        if (cx) {
            gemmComplex(m, n, k, alpha, A, ao, lda, B, bo, ldb, bh, C, co, ldc);
            return;
        }
        for (int r0 = 0; r0 < m; r0 += RB) {
            int len = Math.min(RB, m - r0);
            for (int j = 0; j < n; j++) {
                int c0 = co + j * ldc + r0;
                int l = 0;
                for (; l + 3 < k; l += 4) {
                    double b0, b1, b2, b3;
                    if (bh) {
                        int q = bo + j + l * ldb;
                        b0 = B[q];
                        b1 = B[q + ldb];
                        b2 = B[q + 2 * ldb];
                        b3 = B[q + 3 * ldb];
                    } else {
                        int q = bo + l + j * ldb;
                        b0 = B[q];
                        b1 = B[q + 1];
                        b2 = B[q + 2];
                        b3 = B[q + 3];
                    }
                    if (b0 == 0 && b1 == 0 && b2 == 0 && b3 == 0) continue;
                    b0 *= alpha;
                    b1 *= alpha;
                    b2 *= alpha;
                    b3 *= alpha;
                    int a0 = ao + l * lda + r0, a1 = a0 + lda, a2 = a1 + lda, a3 = a2 + lda;
                    for (int r = 0; r < len; r++)
                        C[c0 + r] += A[a0 + r] * b0 + A[a1 + r] * b1 + A[a2 + r] * b2 + A[a3 + r] * b3;
                }
                for (; l < k; l++) {
                    double b0 = bh ? B[bo + j + l * ldb] : B[bo + l + j * ldb];
                    if (b0 == 0) continue;
                    b0 *= alpha;
                    int a0 = ao + l * lda + r0;
                    for (int r = 0; r < len; r++) C[c0 + r] += A[a0 + r] * b0;
                }
            }
        }
    }

    private static void gemmComplex(int m, int n, int k, double alpha, double[] A, int ao, int lda,
                                    double[] B, int bo, int ldb, boolean bh, double[] C, int co, int ldc) {
        for (int r0 = 0; r0 < m; r0 += RB) {
            int len = Math.min(RB, m - r0);
            for (int j = 0; j < n; j++) {
                int c0 = 2 * (co + j * ldc + r0);
                int l = 0;
                for (; l + 1 < k; l += 2) {
                    int q0 = bh ? bo + j + l * ldb : bo + l + j * ldb;
                    int q1 = bh ? q0 + ldb : q0 + 1;
                    double br0 = B[2 * q0], bi0 = B[2 * q0 + 1], br1 = B[2 * q1], bi1 = B[2 * q1 + 1];
                    if (bh) {
                        bi0 = -bi0;
                        bi1 = -bi1;
                    }
                    if (br0 == 0 && bi0 == 0 && br1 == 0 && bi1 == 0) continue;
                    br0 *= alpha;
                    bi0 *= alpha;
                    br1 *= alpha;
                    bi1 *= alpha;
                    int a0 = 2 * (ao + l * lda + r0), a1 = a0 + 2 * lda;
                    for (int r = 0; r < 2 * len; r += 2) {
                        double xr = A[a0 + r], xi = A[a0 + r + 1], yr = A[a1 + r], yi = A[a1 + r + 1];
                        C[c0 + r] += xr * br0 - xi * bi0 + yr * br1 - yi * bi1;
                        C[c0 + r + 1] += xr * bi0 + xi * br0 + yr * bi1 + yi * br1;
                    }
                }
                for (; l < k; l++) {
                    int q0 = bh ? bo + j + l * ldb : bo + l + j * ldb;
                    double br0 = B[2 * q0], bi0 = bh ? -B[2 * q0 + 1] : B[2 * q0 + 1];
                    if (br0 == 0 && bi0 == 0) continue;
                    br0 *= alpha;
                    bi0 *= alpha;
                    int a0 = 2 * (ao + l * lda + r0);
                    for (int r = 0; r < 2 * len; r += 2) {
                        double xr = A[a0 + r], xi = A[a0 + r + 1];
                        C[c0 + r] += xr * br0 - xi * bi0;
                        C[c0 + r + 1] += xr * bi0 + xi * br0;
                    }
                }
            }
        }
    }

    /**
     * out[oo + q] = s * sum_r conj(A(r, q)) * v(r) for q < ncols, r < len; s = (sr, si). A starts at
     * entry ao (row 0 of column 0), v at entry vo.
     */
    static void dotsH(int len, int ncols, double sr, double si, double[] A, int ao, int lda,
                      double[] v, int vo, double[] out, int oo, boolean cx) {
        if (!cx) {
            int q = 0;
            for (; q + 3 < ncols; q += 4) {
                int a0 = ao + q * lda, a1 = a0 + lda, a2 = a1 + lda, a3 = a2 + lda;
                double s0 = 0, s1 = 0, s2 = 0, s3 = 0;
                for (int r = 0; r < len; r++) {
                    double x = v[vo + r];
                    s0 += A[a0 + r] * x;
                    s1 += A[a1 + r] * x;
                    s2 += A[a2 + r] * x;
                    s3 += A[a3 + r] * x;
                }
                out[oo + q] = sr * s0;
                out[oo + q + 1] = sr * s1;
                out[oo + q + 2] = sr * s2;
                out[oo + q + 3] = sr * s3;
            }
            for (; q < ncols; q++) {
                int a0 = ao + q * lda;
                double s0 = 0, s1 = 0;
                int r = 0;
                for (; r + 1 < len; r += 2) {
                    s0 += A[a0 + r] * v[vo + r];
                    s1 += A[a0 + r + 1] * v[vo + r + 1];
                }
                if (r < len) s0 += A[a0 + r] * v[vo + r];
                out[oo + q] = sr * (s0 + s1);
            }
            return;
        }
        int q = 0;
        for (; q + 1 < ncols; q += 2) {
            int a0 = 2 * (ao + q * lda), a1 = a0 + 2 * lda, v0 = 2 * vo;
            double p0 = 0, p1 = 0, p2 = 0, p3 = 0;
            for (int r = 0; r < 2 * len; r += 2) {
                double xr = v[v0 + r], xi = v[v0 + r + 1];
                double ar = A[a0 + r], ai = A[a0 + r + 1], br = A[a1 + r], bi = A[a1 + r + 1];
                p0 += ar * xr + ai * xi;
                p1 += ar * xi - ai * xr;
                p2 += br * xr + bi * xi;
                p3 += br * xi - bi * xr;
            }
            out[2 * (oo + q)] = sr * p0 - si * p1;
            out[2 * (oo + q) + 1] = sr * p1 + si * p0;
            out[2 * (oo + q + 1)] = sr * p2 - si * p3;
            out[2 * (oo + q + 1) + 1] = sr * p3 + si * p2;
        }
        for (; q < ncols; q++) {
            int a0 = 2 * (ao + q * lda), v0 = 2 * vo;
            double p0 = 0, p1 = 0;
            for (int r = 0; r < 2 * len; r += 2) {
                double xr = v[v0 + r], xi = v[v0 + r + 1], ar = A[a0 + r], ai = A[a0 + r + 1];
                p0 += ar * xr + ai * xi;
                p1 += ar * xi - ai * xr;
            }
            out[2 * (oo + q)] = sr * p0 - si * p1;
            out[2 * (oo + q) + 1] = sr * p1 + si * p0;
        }
    }
}
