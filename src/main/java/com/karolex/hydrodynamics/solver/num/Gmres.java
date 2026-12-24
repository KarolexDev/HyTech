package com.karolex.hydrodynamics.solver.num;

/**
 * Flexible restarted GMRES with a right preconditioner (FGMRES), real or complex. The
 * preconditioner may change from step to step (an inner iteration, say), because the preconditioned
 * vectors are kept.
 */
public final class Gmres {
    private Gmres() {
    }

    /** y = Op(x); x and y have the length given to {@link #solve}. */
    public interface Op {
        void apply(double[] x, double[] y);
    }

    public static final class Result {
        public int iterations;
        public double residual;      // final residual norm, relative to |b|
        public boolean converged;
    }

    /**
     * The rounding floor: with |A| given, {@link #solve} also stops when
     * |b - A x| <= FLOOR | |A| |x| + |b| |. Forming b - A x alone errs by a few eps (|A| |x| + |b|)
     * in each row, so no solver gets below this; an ill-conditioned system, whose relative residual
     * stays near eps cond(A), would otherwise spend every iteration there.
     */
    public static double FLOOR = 1e-14;

    /**
     * Solves A x = b, starting from x. Vectors hold `len` doubles; with cx they are complex
     * (interleaved), len/2 entries. Stops when |b - A x| <= tol |b|.
     */
    public static Result solve(Op A, Op M, double[] b, double[] x, int len, boolean cx,
                               double tol, int restart, int maxIter) {
        return solve(A, M, b, x, len, cx, tol, restart, maxIter, null);
    }

    /**
     * As above; with absA (y = |A| |x|, a magnitude per entry: complex entries put it in the real
     * part and 0 in the imaginary part) it also stops at the rounding floor, see {@link #FLOOR}.
     */
    public static Result solve(Op A, Op M, double[] b, double[] x, int len, boolean cx,
                               double tol, int restart, int maxIter, Op absA) {
        Result res = new Result();
        double bnorm = Dense.norm(b, len);
        if (bnorm == 0) {
            java.util.Arrays.fill(x, 0, len, 0.0);
            res.converged = true;
            return res;
        }
        int mr = Math.max(1, restart);
        double[][] V = new double[mr + 1][];
        double[][] Z = new double[mr][];
        double[] hr = new double[(mr + 1) * mr], hi = new double[(mr + 1) * mr];
        double[] cs = new double[mr], snr = new double[mr], sni = new double[mr];
        double[] gr = new double[mr + 1], gi = new double[mr + 1];
        double[] r = new double[len], w = new double[len];
        double target = tol * bnorm;
        double[] absx = absA == null ? null : new double[len];
        boolean zero = true;
        for (int i = 0; i < len && zero; i++) zero = x[i] == 0;
        if (absA != null && !zero) target = Math.max(target, floor(absA, x, b, absx, len, cx));
        A.apply(x, w);
        for (int i = 0; i < len; i++) r[i] = b[i] - w[i];
        double beta = Dense.norm(r, len);
        int iter = 0;
        while (true) {
            res.residual = beta / bnorm;
            if (beta <= target) {
                res.converged = true;
                break;
            }
            if (iter >= maxIter) break;
            if (V[0] == null) V[0] = new double[len];
            for (int i = 0; i < len; i++) V[0][i] = r[i] / beta;
            java.util.Arrays.fill(gr, 0);
            java.util.Arrays.fill(gi, 0);
            gr[0] = beta;
            int j = 0;
            boolean stop = false;
            for (; j < mr && !stop; j++) {
                if (Z[j] == null) Z[j] = new double[len];
                if (M == null) System.arraycopy(V[j], 0, Z[j], 0, len);
                else M.apply(V[j], Z[j]);
                // from a zero start, beta M^-1 v0 is the first estimate of x for the floor
                if (absA != null && j == 0 && zero) {
                    for (int i = 0; i < len; i++) w[i] = beta * Z[0][i];
                    target = Math.max(tol * bnorm, floor(absA, w, b, absx, len, cx));
                    zero = false;
                }
                A.apply(Z[j], w);
                for (int i = 0; i <= j; i++) {
                    // h = <V_i, w> = V_i^H w
                    double dr = 0, di = 0;
                    double[] vi = V[i];
                    if (cx) {
                        for (int t = 0; t < len; t += 2) {
                            dr += vi[t] * w[t] + vi[t + 1] * w[t + 1];
                            di += vi[t] * w[t + 1] - vi[t + 1] * w[t];
                        }
                        for (int t = 0; t < len; t += 2) {
                            w[t] -= dr * vi[t] - di * vi[t + 1];
                            w[t + 1] -= dr * vi[t + 1] + di * vi[t];
                        }
                    } else {
                        for (int t = 0; t < len; t++) dr += vi[t] * w[t];
                        for (int t = 0; t < len; t++) w[t] -= dr * vi[t];
                    }
                    hr[i + j * (mr + 1)] = dr;
                    hi[i + j * (mr + 1)] = di;
                }
                double hn = Dense.norm(w, len);
                hr[j + 1 + j * (mr + 1)] = hn;
                hi[j + 1 + j * (mr + 1)] = 0;
                if (V[j + 1] == null) V[j + 1] = new double[len];
                if (hn > 0) for (int t = 0; t < len; t++) V[j + 1][t] = w[t] / hn;
                // earlier rotations on column j
                for (int i = 0; i < j; i++) {
                    int a = i + j * (mr + 1), bq = i + 1 + j * (mr + 1);
                    double xr = hr[a], xi = hi[a], yr = hr[bq], yi = hi[bq];
                    double sr = snr[i], si = sni[i], c = cs[i];
                    // (x, y) -> (c x + s y, -conj(s) x + c y)
                    hr[a] = c * xr + sr * yr - si * yi;
                    hi[a] = c * xi + sr * yi + si * yr;
                    hr[bq] = -(sr * xr + si * xi) + c * yr;
                    hi[bq] = -(sr * xi - si * xr) + c * yi;
                }
                // new rotation to zero h(j+1, j)
                int a = j + j * (mr + 1), bq = j + 1 + j * (mr + 1);
                double xr = hr[a], xi = hi[a], yr = hr[bq], yi = hi[bq];
                double ax = Math.hypot(xr, xi), ay = Math.hypot(yr, yi);
                double c, sr, si, rr, ri;
                if (ax == 0) {
                    c = 0;
                    sr = 1;
                    si = 0;
                    rr = yr;
                    ri = yi;
                } else {
                    double t = Math.hypot(ax, ay);
                    c = ax / t;
                    double ur = xr / ax, ui = xi / ax;       // x / |x|
                    sr = (ur * yr + ui * yi) / t;              // (x/|x|) conj(y) / t
                    si = (ui * yr - ur * yi) / t;
                    rr = ur * t;
                    ri = ui * t;
                }
                cs[j] = c;
                snr[j] = sr;
                sni[j] = si;
                hr[a] = rr;
                hi[a] = ri;
                hr[bq] = 0;
                hi[bq] = 0;
                double g0r = gr[j], g0i = gi[j];
                gr[j] = c * g0r;
                gi[j] = c * g0i;
                gr[j + 1] = -(sr * g0r + si * g0i);
                gi[j + 1] = -(sr * g0i - si * g0r);
                iter++;
                double rnorm = Math.hypot(gr[j + 1], gi[j + 1]);
                if (rnorm <= target || iter >= maxIter || hn == 0) stop = true;
            }
            // solve the triangular system and update x
            int k = j;
            double[] yr = new double[k], yi = new double[k];
            for (int i = k - 1; i >= 0; i--) {
                double sr = gr[i], si = gi[i];
                for (int l = i + 1; l < k; l++) {
                    int p = i + l * (mr + 1);
                    sr -= hr[p] * yr[l] - hi[p] * yi[l];
                    si -= hr[p] * yi[l] + hi[p] * yr[l];
                }
                int p = i + i * (mr + 1);
                double dr = hr[p], di = hi[p], dd = dr * dr + di * di;
                if (dd == 0) {
                    yr[i] = 0;
                    yi[i] = 0;
                } else {
                    yr[i] = (sr * dr + si * di) / dd;
                    yi[i] = (si * dr - sr * di) / dd;
                }
            }
            for (int i = 0; i < k; i++) {
                double[] zi = Z[i];
                if (cx) {
                    for (int t = 0; t < len; t += 2) {
                        x[t] += yr[i] * zi[t] - yi[i] * zi[t + 1];
                        x[t + 1] += yr[i] * zi[t + 1] + yi[i] * zi[t];
                    }
                } else {
                    for (int t = 0; t < len; t++) x[t] += yr[i] * zi[t];
                }
            }
            A.apply(x, w);
            for (int i = 0; i < len; i++) r[i] = b[i] - w[i];
            beta = Dense.norm(r, len);
            if (absA != null) target = Math.max(tol * bnorm, floor(absA, x, b, absx, len, cx));
        }
        res.iterations = iter;
        return res;
    }

    /** FLOOR | |A| |x| + |b| |, with ax as work space. */
    private static double floor(Op absA, double[] x, double[] b, double[] ax, int len, boolean cx) {
        absA.apply(x, ax);
        double s = 0;
        if (cx) {
            for (int i = 0; i < len; i += 2) {
                double v = ax[i] + Math.sqrt(b[i] * b[i] + b[i + 1] * b[i + 1]);
                s += v * v;
            }
        } else {
            for (int i = 0; i < len; i++) {
                double v = ax[i] + Math.abs(b[i]);
                s += v * v;
            }
        }
        return FLOOR * Math.sqrt(s);
    }
}
