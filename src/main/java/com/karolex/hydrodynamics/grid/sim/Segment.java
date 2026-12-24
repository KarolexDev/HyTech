package com.karolex.hydrodynamics.grid.sim;

import java.util.Arrays;

import com.karolex.hydrodynamics.solver.num.Expm;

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
 * first step where a margin turns negative down to 2^K0 s, about 1 ms.
 */
final class Segment {
    static final int KMIN = -16, K0 = -10, KMAX = 44;
    /** How far ahead one search looks (s); at its end the island starts a new segment. */
    static final double HORIZON = 3600;
    /** Below this rate (per s) of every stored quantity the island is at rest. */
    static final double REST = 1e-9;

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
            int m = mon.length;
            System.arraycopy(c0, 0, val, 0, m);
            for (int i = 0; i < n; i++) {
                double xi = y[i];
                if (xi == 0) continue;
                int off = i * m;
                for (int k = 0; k < m; k++) val[k] += cx[off + k] * xi;
            }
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

    /** The largest rate of the stored quantities at y. */
    private double rate(double[] y) {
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
        double[] y = Arrays.copyOf(x0, w), yn = new double[w];
        y[n] = 1;
        Sample s = new Sample();
        double tau = 0;
        int k = K0, steps = 0, calm = 0;
        while (true) {
            double h = Math.scalb(1.0, k);
            if (tau + h > horizon) {
                while (k > K0 && tau + Math.scalb(1.0, k) > horizon) k--;
                h = Math.scalb(1.0, k);
                if (tau + h > horizon) return new Hit(tau, Arrays.copyOf(y, n), false, false);
            }
            Expm.mulVec(phi(k), w, y, yn);
            s.set(yn);
            if (tau + h > minTau && isl.margin(s) < 0) return bisect(tau, y, k, minTau, isl, s);
            tau += h;
            double[] t = y;
            y = yn;
            yn = t;
            if (rate(y) < REST) {
                if (++calm >= 2) return new Hit(tau, Arrays.copyOf(y, n), false, true);
            } else {
                calm = 0;
            }
            if (++steps >= 8 && Math.scalb(1.0, k + 1) <= Math.max(0.5, tau / 8)) {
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
