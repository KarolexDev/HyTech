package com.karolex.hydrodynamics.grid.world;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.karolex.hydrodynamics.grid.api.Conductor;
import com.karolex.hydrodynamics.grid.api.ElementSpec;
import com.karolex.hydrodynamics.grid.api.PortSpec;
import com.karolex.hydrodynamics.grid.api.Reading;

/**
 * What an oscilloscope shows, without its page: samples of the engine, the settings, and from both the traces as small
 * bars and the texts. AC is drawn from the phasors as steady sine waves, x(t) = sqrt(2) |X| sin(2 pi f t + arg X) from
 * t = 0 at the left edge; DC as a recording that runs from right to left.
 */
final class Scope {
    /** The screen in pixels, its divisions and the width of one bar. */
    static final int WIDTH = 640, HEIGHT = 320, ACROSS = 10, UP = 8, STEP = 5;
    private static final int THICK = 3;
    /** Seconds per division: AC, then DC. */
    static final double[] AC_TIMES = {5e-4, 1e-3, 2e-3, 5e-3, 1e-2, 2e-2, 5e-2, 0.1, 0.2, 0.5, 1};
    static final double[] DC_TIMES = {0.5, 1, 2, 5, 10, 30};
    private static final int KEEP = 1400;
    /** Traces L1, L2, L3: red, yellow, green. */
    private static final String[] COLOURS = {"#e8564c", "#f0c040", "#58c46c"};

    /** The three phases at one moment: voltage to N and current, real and imaginary part (RMS); NaN: no such conductor. */
    record Sample(double time, boolean ac, double frequency, double[] uRe, double[] uIm, double[] iRe, double[] iIm) {
    }

    /** A filled rectangle of trace `phase` (0 to 2) on the screen. */
    record Bar(int phase, int left, int top, int width, int height) {
    }

    private final List<Sample> record = new ArrayList<>();
    private boolean amps, hold;
    /** Index into AC_TIMES or DC_TIMES, -1: automatic. */
    private int acTime = -1, dcTime = 1;
    /** Units per division, 0: automatic. */
    private double scale;

    // ------------------------------------------------------------------ samples

    /** The sample in an oscilloscope's reading; the side of the device with more linked conductors does not matter: both carry the same. */
    static Sample measure(ElementSpec spec, Reading r) {
        double[] uRe = none(), uIm = none(), iRe = none(), iIm = none();
        for (String side : new String[]{"in", "out"}) {
            int n = port(spec, side + "N");
            for (int k = 0; k < 3; k++) {
                int p = port(spec, side + "L" + (k + 1));
                if (p < 0 || !Double.isNaN(uRe[k]) && Math.hypot(iRe[k], iIm[k]) >= Math.hypot(at(r.flow(), p), at(r.flowIm(), p))) continue;
                uRe[k] = at(r.potential(), p) - (n < 0 ? 0 : at(r.potential(), n));
                uIm[k] = at(r.potentialIm(), p) - (n < 0 ? 0 : at(r.potentialIm(), n));
                double sign = side.equals("in") ? 1 : -1;
                iRe[k] = sign * at(r.flow(), p);
                iIm[k] = sign * at(r.flowIm(), p);
            }
        }
        return new Sample(r.time(), Readouts.ac(r), r.values().getOrDefault("frequency", 0.0), uRe, uIm, iRe, iIm);
    }

    private static double[] none() {
        return new double[]{Double.NaN, Double.NaN, Double.NaN};
    }

    private static double at(double[] a, int i) {
        return a == null || i >= a.length ? 0 : a[i];
    }

    private static int port(ElementSpec spec, String role) {
        for (PortSpec p : spec.ports()) if (p.conductor() != Conductor.WATER && p.role().equals(role)) return p.index();
        return -1;
    }

    /** Takes a sample; while the picture is held it is thrown away. */
    void add(Sample s) {
        if (hold) return;
        Sample last = last();
        if (last != null && (last.ac() != s.ac() || s.time() < last.time())) record.clear();
        else if (last != null && s.time() == last.time()) record.removeLast();
        if (s.ac()) record.clear();
        record.add(s);
        if (record.size() > KEEP) record.removeFirst();
    }

    private Sample last() {
        return record.isEmpty() ? null : record.getLast();
    }

    // ------------------------------------------------------------------ settings

    void press(String button) {
        switch (button) {
            case "Volts" -> pick(false);
            case "Amps" -> pick(true);
            case "Hold" -> hold = !hold;
            case "Faster" -> time(-1);
            case "Slower" -> time(1);
            case "Finer" -> scale = next(perDivision(), -1);
            case "Coarser" -> scale = next(perDivision(), 1);
            case "Auto" -> {
                scale = 0;
                acTime = -1;
                dcTime = 1;
            }
            default -> { }
        }
    }

    private void pick(boolean current) {
        if (amps != current) scale = 0;
        amps = current;
    }

    private void time(int by) {
        if (ac()) acTime = Math.clamp(acIndex() + by, 0, AC_TIMES.length - 1);
        else dcTime = Math.clamp(dcTime + by, 0, DC_TIMES.length - 1);
    }

    boolean held() {
        return hold;
    }

    boolean amps() {
        return amps;
    }

    private boolean ac() {
        return last() != null && last().ac();
    }

    /** The AC time step: chosen, or the shortest that shows two periods. */
    private int acIndex() {
        if (acTime >= 0) return acTime;
        double f = last().frequency();
        int i = 0;
        while (i < AC_TIMES.length - 1 && AC_TIMES[i] * ACROSS * f < 1.999) i++;
        return i;
    }

    double secondsPerDivision() {
        return ac() ? AC_TIMES[acIndex()] : DC_TIMES[dcTime];
    }

    /** Volts or amperes per division: chosen, or the smallest step that keeps every trace on the screen. */
    double perDivision() {
        if (scale > 0) return scale;
        double top = 0;
        if (last() != null) {
            double from = last().time() - ACROSS * secondsPerDivision();
            for (Sample s : record)
                if (s.ac() || s.time() >= from) for (int k = 0; k < 3; k++) {
                    double a = rms(s, k) * (s.ac() ? Math.sqrt(2) : 1);
                    if (a > top) top = a;
                }
        }
        return top < 1e-4 ? 1 : step(top / (UP / 2.0 - 0.3), true);
    }

    /** The 1-2-5 step at or above (else at or below) `v`. */
    private static double step(double v, boolean up) {
        double ten = Math.pow(10, Math.floor(Math.log10(v) + 1e-9));
        double[] steps = {1, 2, 5, 10};
        if (up) {
            for (double s : steps) if (s * ten >= v * (1 - 1e-9)) return s * ten;
            return 10 * ten;
        }
        for (int i = steps.length - 1; i >= 0; i--) if (steps[i] * ten <= v * (1 + 1e-9)) return steps[i] * ten;
        return ten;
    }

    private static double next(double v, int by) {
        return Math.clamp(by > 0 ? step(v * 1.5, true) : step(v / 1.5, false), 1e-3, 1e5);
    }

    // ------------------------------------------------------------------ drawing

    private double re(Sample s, int k) {
        return (amps ? s.iRe() : s.uRe())[k];
    }

    private double im(Sample s, int k) {
        return (amps ? s.iIm() : s.uIm())[k];
    }

    private double rms(Sample s, int k) {
        return Math.hypot(re(s, k), im(s, k));
    }

    /** The value of trace k at `t` seconds from the left edge, NaN where there is none. */
    double value(int k, double t) {
        Sample l = last();
        if (l == null) return Double.NaN;
        if (l.ac()) return Math.sqrt(2) * rms(l, k) * Math.sin(2 * Math.PI * l.frequency() * t + Math.atan2(im(l, k), re(l, k)));
        double at = l.time() - ACROSS * secondsPerDivision() + t;
        if (at < record.getFirst().time()) return Double.NaN;
        int lo = 0, hi = record.size() - 1;
        while (hi - lo > 1) {
            int m = (lo + hi) >>> 1;
            if (record.get(m).time() <= at) lo = m;
            else hi = m;
        }
        Sample a = record.get(lo), b = record.get(hi);
        double w = b.time() > a.time() ? Math.clamp((at - a.time()) / (b.time() - a.time()), 0, 1) : 1;
        return re(a, k) + w * (re(b, k) - re(a, k));
    }

    /** All traces as bars: one per screen step, from its value to the next one; level stretches are one bar. */
    List<Bar> bars() {
        List<Bar> out = new ArrayList<>();
        int columns = WIDTH / STEP;
        double seconds = ACROSS * secondsPerDivision(), unit = perDivision();
        for (int k = 2; k >= 0; k--) { // L1 on top
            int[] y = new int[columns + 1];
            for (int i = 0; i <= columns; i++) {
                double v = value(k, seconds * i / columns);
                y[i] = Double.isNaN(v) ? -1 : (int) Math.clamp(Math.round(HEIGHT / 2.0 - v / unit * HEIGHT / UP - THICK / 2.0), 0, HEIGHT - THICK);
            }
            int from = 0;
            for (int i = 0; i < columns; i++) {
                if (y[i] < 0 || y[i + 1] < 0) {
                    from = i + 1;
                    continue;
                }
                boolean level = y[i] == y[i + 1];
                if (level && i + 1 < columns && y[i + 2] == y[i]) continue;
                if (!level) from = i;
                out.add(new Bar(k, from * STEP, Math.min(y[i], y[i + 1]), (i + 1 - from) * STEP, Math.abs(y[i] - y[i + 1]) + THICK));
                from = i + 1;
            }
        }
        return out;
    }

    /** One group with a small coloured group per bar. */
    static String document(List<Bar> bars) {
        StringBuilder sb = new StringBuilder(64 + 80 * bars.size());
        sb.append("Group { Anchor: (Left: 0, Top: 0, Width: ").append(WIDTH).append(", Height: ").append(HEIGHT).append(");");
        for (Bar b : bars)
            sb.append(" Group { Anchor: (Left: ").append(b.left()).append(", Top: ").append(b.top()).append(", Width: ").append(b.width())
                    .append(", Height: ").append(b.height()).append("); Background: ").append(COLOURS[b.phase()]).append("; }");
        return sb.append(" }").toString();
    }
    // ------------------------------------------------------------------ texts

    /** The scales, e.g. "5 ms / div, 100 V / div, 50.0 Hz". */
    String scales() {
        if (last() == null) return "No signal";
        double t = secondsPerDivision();
        return (t < 1 && ac() ? Readouts.num(1000 * t) + " ms" : Readouts.num(t) + " s") + " / div,  "
                + Readouts.num(perDivision()) + (amps ? " A" : " V") + " / div,  " + (ac() ? Readouts.num(last().frequency()) + " Hz" : "DC")
                + (hold ? ",  held" : "");
    }

    /** RMS, peak and phase angle of trace k: a voltage's angle to L1, a current's lag behind its own voltage. */
    String reading(int k) {
        Sample s = last();
        if (s == null || Double.isNaN(re(s, k))) return "-";
        String unit = amps ? " A" : " V";
        if (!s.ac()) return Readouts.num(re(s, k)) + unit;
        String out = Readouts.num(rms(s, k)) + unit + " RMS,  peak " + Readouts.num(Math.sqrt(2) * rms(s, k)) + unit;
        double[] ref = amps ? new double[]{s.uRe()[k], s.uIm()[k]} : new double[]{s.uRe()[0], s.uIm()[0]};
        if (rms(s, k) < 1e-6 || !(Math.hypot(ref[0], ref[1]) > 1e-6)) return out;
        return out + ",  " + Readouts.degrees(Math.atan2(im(s, k), re(s, k)) - Math.atan2(ref[1], ref[0]));
    }

    @Override
    public String toString() {
        return scales() + " " + Arrays.asList(reading(0), reading(1), reading(2));
    }
}
