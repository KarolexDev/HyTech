package com.karolex.hydrodynamics.solver.num;

import java.util.Arrays;

/**
 * A sparse matrix in compressed columns. Values are real (one double per entry) or complex (two
 * doubles per entry, real and imaginary part interleaved), as everywhere in this code.
 */
public final class Sparse {
    public final int rows, cols;
    public final boolean cx;
    public final int[] ptr, idx;
    public final double[] val;

    public Sparse(int rows, int cols, boolean cx, int[] ptr, int[] idx, double[] val) {
        this.rows = rows;
        this.cols = cols;
        this.cx = cx;
        this.ptr = ptr;
        this.idx = idx;
        this.val = val;
    }

    public int nnz() {
        return ptr[cols];
    }

    /**
     * y += alpha A x. Vectors have width w (1 real, 2 complex). A complex matrix or a complex alpha
     * needs w = 2.
     */
    public void mulAdd(double are, double aim, double[] x, double[] y, int w) {
        if (w == 1) {
            if (cx || aim != 0) throw new IllegalArgumentException("complex values need complex vectors");
            for (int j = 0; j < cols; j++) {
                double xj = are * x[j];
                if (xj == 0) continue;
                for (int p = ptr[j]; p < ptr[j + 1]; p++) y[idx[p]] += val[p] * xj;
            }
        } else if (!cx) {
            for (int j = 0; j < cols; j++) {
                double xr = x[2 * j], xi = x[2 * j + 1];
                double tr = are * xr - aim * xi, ti = are * xi + aim * xr;
                if (tr == 0 && ti == 0) continue;
                for (int p = ptr[j]; p < ptr[j + 1]; p++) {
                    int i = 2 * idx[p];
                    y[i] += val[p] * tr;
                    y[i + 1] += val[p] * ti;
                }
            }
        } else {
            for (int j = 0; j < cols; j++) {
                double xr = x[2 * j], xi = x[2 * j + 1];
                double tr = are * xr - aim * xi, ti = are * xi + aim * xr;
                if (tr == 0 && ti == 0) continue;
                for (int p = ptr[j]; p < ptr[j + 1]; p++) {
                    int i = 2 * idx[p];
                    double vr = val[2 * p], vi = val[2 * p + 1];
                    y[i] += vr * tr - vi * ti;
                    y[i + 1] += vr * ti + vi * tr;
                }
            }
        }
    }

    /** y = A x. */
    public void mul(double[] x, double[] y, int w) {
        Arrays.fill(y, 0, rows * w, 0.0);
        mulAdd(1, 0, x, y, w);
    }

    /** The same matrix with its rows in compressed form: (row pointers, column indices, values). */
    public Sparse transpose() {
        int w = cx ? 2 : 1;
        int[] tp = new int[rows + 1];
        for (int p = 0; p < nnz(); p++) tp[idx[p] + 1]++;
        for (int i = 0; i < rows; i++) tp[i + 1] += tp[i];
        int[] next = Arrays.copyOf(tp, rows);
        int[] ti = new int[nnz()];
        double[] tv = new double[nnz() * w];
        for (int j = 0; j < cols; j++) {
            for (int p = ptr[j]; p < ptr[j + 1]; p++) {
                int q = next[idx[p]]++;
                ti[q] = j;
                for (int c = 0; c < w; c++) tv[q * w + c] = val[p * w + c];
            }
        }
        return new Sparse(cols, rows, cx, tp, ti, tv);
    }

    /** Collects entries (duplicates are added) and builds the matrix. */
    public static final class Builder {
        final int rows, cols;
        final boolean cx;
        final int w;
        int[] r, c;
        double[] v;
        int size;

        public Builder(int rows, int cols, boolean cx, int capacity) {
            this.rows = rows;
            this.cols = cols;
            this.cx = cx;
            this.w = cx ? 2 : 1;
            int cap = Math.max(capacity, 16);
            r = new int[cap];
            c = new int[cap];
            v = new double[cap * w];
        }

        public void add(int i, int j, double re) {
            add(i, j, re, 0.0);
        }

        public void add(int i, int j, double re, double im) {
            if (re == 0 && im == 0) return;
            if (!cx && im != 0) throw new IllegalArgumentException("complex entry in a real matrix");
            if (size == r.length) {
                int cap = 2 * size;
                r = Arrays.copyOf(r, cap);
                c = Arrays.copyOf(c, cap);
                v = Arrays.copyOf(v, cap * w);
            }
            r[size] = i;
            c[size] = j;
            v[size * w] = re;
            if (cx) v[size * w + 1] = im;
            size++;
        }

        public Sparse build() {
            int[] ptr = new int[cols + 1];
            for (int k = 0; k < size; k++) ptr[c[k] + 1]++;
            for (int j = 0; j < cols; j++) ptr[j + 1] += ptr[j];
            int[] next = Arrays.copyOf(ptr, cols);
            int[] ri = new int[size];
            double[] vv = new double[size * w];
            for (int k = 0; k < size; k++) {
                int p = next[c[k]]++;
                ri[p] = r[k];
                vv[p * w] = v[k * w];
                if (cx) vv[p * w + 1] = v[k * w + 1];
            }
            int[] mark = new int[rows];
            Arrays.fill(mark, -1);
            int[] np = new int[cols + 1];
            int out = 0;
            for (int j = 0; j < cols; j++) {
                int start = out;
                for (int p = ptr[j]; p < ptr[j + 1]; p++) {
                    int i = ri[p];
                    if (mark[i] >= start) {
                        int q = mark[i];
                        vv[q * w] += vv[p * w];
                        if (cx) vv[q * w + 1] += vv[p * w + 1];
                    } else {
                        mark[i] = out;
                        ri[out] = i;
                        vv[out * w] = vv[p * w];
                        if (cx) vv[out * w + 1] = vv[p * w + 1];
                        out++;
                    }
                }
                np[j + 1] = out;
            }
            return new Sparse(rows, cols, cx, np, Arrays.copyOf(ri, out), Arrays.copyOf(vv, out * w));
        }
    }
}
