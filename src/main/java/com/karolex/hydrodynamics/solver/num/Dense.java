package com.karolex.hydrodynamics.solver.num;

/** Small dense kernels on column-major arrays, real (w = 1) or complex interleaved (w = 2). */
public final class Dense {
    private Dense() {
    }

    /**
     * C = A B with A m x k (leading dimension lda, offset aoff in entries), B k x n (ldb, boff),
     * C m x n (ldc, coff).
     */
    public static void mul(double[] A, int aoff, int lda, double[] B, int boff, int ldb,
                           double[] C, int coff, int ldc, int m, int k, int n, boolean cx) {
        if (cx) {
            for (int j = 0; j < n; j++) {
                int cj = coff + j * ldc;
                for (int i = 0; i < m; i++) {
                    C[2 * (cj + i)] = 0;
                    C[2 * (cj + i) + 1] = 0;
                }
                for (int l = 0; l < k; l++) {
                    int bl = 2 * (boff + l + j * ldb);
                    double br = B[bl], bi = B[bl + 1];
                    if (br == 0 && bi == 0) continue;
                    int al = aoff + l * lda;
                    for (int i = 0; i < m; i++) {
                        double ar = A[2 * (al + i)], ai = A[2 * (al + i) + 1];
                        C[2 * (cj + i)] += ar * br - ai * bi;
                        C[2 * (cj + i) + 1] += ar * bi + ai * br;
                    }
                }
            }
        } else {
            for (int j = 0; j < n; j++) {
                int cj = coff + j * ldc;
                for (int i = 0; i < m; i++) C[cj + i] = 0;
                for (int l = 0; l < k; l++) {
                    double b = B[boff + l + j * ldb];
                    if (b == 0) continue;
                    int al = aoff + l * lda;
                    for (int i = 0; i < m; i++) C[cj + i] += A[al + i] * b;
                }
            }
        }
    }

    /** y = alpha A x + beta y, A m x n (lda, aoff); x and y contiguous vectors with offsets. */
    public static void mulVec(double[] A, int aoff, int lda, int m, int n, double[] x, int xoff,
                              double[] y, int yoff, double alpha, double beta, boolean cx) {
        if (cx) {
            for (int i = 0; i < m; i++) {
                y[2 * (yoff + i)] *= beta;
                y[2 * (yoff + i) + 1] *= beta;
            }
            for (int j = 0; j < n; j++) {
                double xr = alpha * x[2 * (xoff + j)], xi = alpha * x[2 * (xoff + j) + 1];
                if (xr == 0 && xi == 0) continue;
                int aj = aoff + j * lda;
                for (int i = 0; i < m; i++) {
                    double ar = A[2 * (aj + i)], ai = A[2 * (aj + i) + 1];
                    y[2 * (yoff + i)] += ar * xr - ai * xi;
                    y[2 * (yoff + i) + 1] += ar * xi + ai * xr;
                }
            }
        } else {
            for (int i = 0; i < m; i++) y[yoff + i] *= beta;
            for (int j = 0; j < n; j++) {
                double xj = alpha * x[xoff + j];
                if (xj == 0) continue;
                int aj = aoff + j * lda;
                for (int i = 0; i < m; i++) y[yoff + i] += A[aj + i] * xj;
            }
        }
    }

    /** Largest absolute value of the first `count` entries. */
    public static double maxAbs(double[] x, int count, boolean cx) {
        double s = 0;
        if (cx) {
            for (int i = 0; i < count; i++) s = Math.max(s, Math.hypot(x[2 * i], x[2 * i + 1]));
        } else {
            for (int i = 0; i < count; i++) s = Math.max(s, Math.abs(x[i]));
        }
        return s;
    }

    /** Euclidean norm of the first `len` doubles (a complex vector of len/2 entries has the same norm). */
    public static double norm(double[] x, int len) {
        double s = 0;
        for (int i = 0; i < len; i++) s += x[i] * x[i];
        return Math.sqrt(s);
    }
}
