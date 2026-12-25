package com.karolex.hytech.grid.sim;

import java.util.Arrays;

import com.karolex.hytech.solver.num.Expm;

/**
 * The closed form of an island between two events. With the pieces fixed the network is linear,
 * and its n stored quantities obey x' = A x + b. With y = (x, 1) and the augmented generator
 * M = [[A, b], [0, 0]],
 *
 *     y(t0 + tau) = exp(M tau) y(t0),
 *
 * which holds for singular A (conserved quantities, constant drift) and for stiff A alike. The
 * exponentials come as a ladder Phi_k = exp(M 2^k) for k >= KMIN: Phi_KMIN by scaling and
 * squaring, every next one as the square of the one before, computed when first needed. The
 * value at any tau is a product of rungs (tau rounded to 2^KMIN s).
 *
 * The watched solver variables are affine in x as well: w = c0 + C x. The event search samples the
 * margins of all guards on the ladder (steps of 2^K0 s at first, growing with tau) and bisects the
 * first step where a margin turns negative down to 2^K0 s, about 1 ms. The watched values of a run
 * of up to {@link #BATCH} samples at one step size come from one pass over C.
 */
final class Segment {
    static final int KMIN = -16, K0 = -10, KMAX = 44;
    /** How far ahead one search looks (s); at its end the island starts a new segment. */
    static final double HORIZON = 3600;
    /** Below this rate (per s) of every stored quantity the island is at rest. */
    static final double REST = 1e-9;
    /** Samples evaluated together, and the watched variables per block of that pass. */
    private static final int BATCH = 8, BLOCK = 256;

    final int n, w;
    final double[] gen;
    final int[] mon;
    final double[] c0, cx;
    final int[] index;
    private final double[][] phi = new double[KMAX - KMIN + 1][];

    /** The result of a search: the event (tau, state), or none up to tau (rest: none ever). */
    record Hit(double tau, double[] x, boolean found, boolean rest) {
    }

    Segment(int n, double[] gen, int[] mon, double[] c0, double[] cx, int nvars) {
        this.n = n;
        this.w = n + 1;
        this.gen = gen;
        this.mon = mon;
        this.c0 = c0;
        this.cx = cx;
        index = new int[nvars];
        Arrays.fill(index, -1);
        for (int k = 0; k < mon.length; k++) index[mon[k]] = k;
    }

    double[] phi(int k) {
        int i = k - KMIN;
        if (phi[i] == null) phi[i] = k == KMIN ? Expm.of(gen, w, Math.scalb(1.0, KMIN)) : Expm.mul(phi(k - 1), phi(k - 1), w);
        return phi[i];
    }

    /** The rungs computed so far (for the statistics). */
    int rungs() {
        int c = 0;
        for (double[] p : phi) if (p != null) c++;
        return c;
    }

    /** x(t0 + tau) from x0. */
    double[] at(double[] x0, double tau) {
        double[] y = Arrays.copyOf(x0, w), t = new double[w];
        y[n] = 1;
        long q = Math.round(tau / Math.scalb(1.0, KMIN));
        for (int j = 0; q != 0 && j <= KMAX - KMIN; j++, q >>>= 1) {
            if ((q & 1) == 0) continue;
            Expm.mulVec(phi(KMIN + j), w, y, t);
            double[] s = y;
            y = t;
            t = s;
        }
        return Arrays.copyOf(y, n);
    }

    /** The watched variables and the states at one sample. */
    final class Sample implements View {
        final double[] y = new double[w];
        final double[] val = new double[mon.length];

        void set(double[] yy) {
            System.arraycopy(yy, 0, y, 0, w);
            values(new Sample[]{this}, 1);
        }

        @Override
        public double v(int var) {
            int k = var < index.length ? index[var] : -1;
            if (k < 0) throw new IllegalStateException("variable " + var + " is not watched");
            return val[k];
        }

        @Override
        public double x(int slot) {
            return y[slot];
        }
    }

    /** The watched values of samples b[0..cnt) from their states: val = c0 + C y, blockwise. */
    private void values(Sample[] b, int cnt) {
        int m = mon.length;
        for (int s = 0; s < cnt; s++) System.arraycopy(c0, 0, b[s].val, 0, m);
        for (int k0 = 0; k0 < m; k0 += BLOCK) {
            int k1 = Math.min(m, k0 + BLOCK);
            for (int i = 0; i < n; i++) {
                int off = i * m;
                for (int s = 0; s < cnt; s++) {
                    double xi = b[s].y[i];
                    if (xi == 0) continue;
                    double[] v = b[s].val;
                    for (int k = k0; k < k1; k++) v[k] += cx[off + k] * xi;
                }
            }
        }
    }

    /** A watched variable at the states y (with their closing 1). */
    double value(int var, double[] y) {
        int k = index[var];
        double s = c0[k];
        for (int i = 0; i < n; i++) s += cx[k + i * mon.length] * y[i];
        return s;
    }

    /** The largest rate of the stored quantities at y. */
    double rate(double[] y) {
        double r = 0;
        for (int i = 0; i < n; i++) {
            double s = 0;
            for (int j = 0; j < w; j++) s += gen[i + j * w] * y[j];
            r = Math.max(r, Math.abs(s));
        }
        return r;
    }

    /**
     * The first time in (minTau, horizon] at which a margin of the island turns negative, to
     * 2^K0 s; or none up to the last sample before the horizon; or none at all once the island
     * rests.
     */
    Hit search(double[] x0, double horizon, double minTau, Island isl) {
        double[] y = Arrays.copyOf(x0, w);
        y[n] = 1;
        Sample[] b = new Sample[BATCH];
        for (int j = 0; j < BATCH; j++) b[j] = new Sample();
        double tau = 0;
        int k = K0, steps = 0, calm = 0;
        while (true) {
            double h = Math.scalb(1.0, k);
            if (tau + h > horizon) {
                while (k > K0 && tau + Math.scalb(1.0, k) > horizon) k--;
                h = Math.scalb(1.0, k);
                if (tau + h > horizon) return new Hit(tau, Arrays.copyOf(y, n), false, false);
            }
            // the run of steps of size h: up to BATCH, inside the horizon, ending where the step grows
            int cnt = 0;
            boolean grow = false;
            double[] from = y;
            while (cnt < BATCH) {
                Expm.mulVec(phi(k), w, from, b[cnt].y);
                from = b[cnt++].y;
                double tj = tau + cnt * h;
                if (steps + cnt >= 8 && Math.scalb(1.0, k + 1) <= Math.max(0.5, tj / 8)) {
                    grow = true;
                    break;
                }
                if (tj + h > horizon) break;
            }
            values(b, cnt);
            for (int j = 0; j < cnt; j++) {
                double[] before = j == 0 ? y : b[j - 1].y;
                if (tau + h > minTau && isl.margin(b[j]) < 0) return bisect(tau, before, k, minTau, isl, new Sample());
                tau += h;
                if (rate(b[j].y) < REST) {
                    if (++calm >= 2) return new Hit(tau, Arrays.copyOf(b[j].y, n), false, true);
                } else {
                    calm = 0;
                }
            }
            y = b[cnt - 1].y.clone();
            steps += cnt;
            if (grow) {
                k++;
                steps = 0;
            }
        }
    }

    private Hit bisect(double lo, double[] ylo, int k, double minTau, Island isl, Sample s) {
        double[] y = ylo.clone(), ym = new double[w];
        for (int j = k - 1; j >= K0; j--) {
            Expm.mulVec(phi(j), w, y, ym);
            s.set(ym);
            double mid = lo + Math.scalb(1.0, j);
            if (mid > minTau && isl.margin(s) < 0) continue;
            lo = mid;
            double[] t = y;
            y = ym;
            ym = t;
        }
        Expm.mulVec(phi(K0), w, y, ym);
        return new Hit(lo + Math.scalb(1.0, K0), Arrays.copyOf(ym, n), true, false);
    }
}
