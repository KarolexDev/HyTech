package com.karolex.hydrodynamics.solver.model;

import java.util.Arrays;

/**
 * The value of a driver over the basis (theory, Section 2): a DC part and phasors at harmonics h of
 * the base frequency, x(t) = dc + Re sum_h X_h e^{i h w t}.
 */
public final class Drive {
    public final double dc;
    private final double[] re, im;      // index h >= 1

    public Drive(double dc) {
        this(dc, new double[1], new double[1]);
    }

    private Drive(double dc, double[] re, double[] im) {
        this.dc = dc;
        this.re = re;
        this.im = im;
    }

    /** The same drive with the phasor at harmonic h set. */
    public Drive with(int h, double r, double i) {
        if (h < 1) throw new IllegalArgumentException("harmonic " + h);
        int len = Math.max(re.length, h + 1);
        double[] nr = Arrays.copyOf(re, len), ni = Arrays.copyOf(im, len);
        nr[h] = r;
        ni[h] = i;
        return new Drive(dc, nr, ni);
    }

    /** Amplitude and phase in degrees. */
    public Drive polar(int h, double amplitude, double degrees) {
        double a = Math.toRadians(degrees);
        return with(h, amplitude * Math.cos(a), amplitude * Math.sin(a));
    }

    public Drive scaled(double f) {
        double[] nr = re.clone(), ni = im.clone();
        for (int h = 0; h < nr.length; h++) {
            nr[h] *= f;
            ni[h] *= f;
        }
        return new Drive(dc * f, nr, ni);
    }

    public double re(int h) {
        if (h == 0) return dc;
        return h < re.length ? re[h] : 0.0;
    }

    public double im(int h) {
        return h > 0 && h < im.length ? im[h] : 0.0;
    }

    /** The highest harmonic with a nonzero phasor. */
    public int highest() {
        for (int h = re.length - 1; h >= 1; h--) if (re[h] != 0 || im[h] != 0) return h;
        return 0;
    }

    /** The value at time t for base angular frequency w. */
    public double at(double t, double w) {
        double v = dc;
        for (int h = 1; h < re.length; h++) v += re[h] * Math.cos(h * w * t) - im[h] * Math.sin(h * w * t);
        return v;
    }

    @Override
    public String toString() {
        StringBuilder s = new StringBuilder("Drive(" + dc);
        for (int h = 1; h < re.length; h++) if (re[h] != 0 || im[h] != 0) s.append(", h").append(h).append('=').append(re[h]).append(im[h] >= 0 ? "+" : "").append(im[h]).append('i');
        return s.append(')').toString();
    }
}
