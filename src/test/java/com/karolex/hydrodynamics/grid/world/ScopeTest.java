package com.karolex.hydrodynamics.grid.world;

import static com.karolex.hydrodynamics.grid.world.MemoryView.p;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.karolex.hydrodynamics.grid.api.ElementKind;
import com.karolex.hydrodynamics.grid.api.ElementSpec;
import com.karolex.hydrodynamics.grid.api.PortSpec;
import com.karolex.hydrodynamics.grid.api.Reading;

class ScopeTest {
    private static final double NONE = Double.NaN;

    /** A balanced 230 V system with 10 A lagging by 30 degrees. */
    private static Scope.Sample threePhase(double t) {
        double[] ur = new double[3], ui = new double[3], ir = new double[3], ii = new double[3];
        for (int k = 0; k < 3; k++) {
            double a = -k * 2 * Math.PI / 3, b = a - Math.PI / 6;
            ur[k] = 230 * Math.cos(a);
            ui[k] = 230 * Math.sin(a);
            ir[k] = 10 * Math.cos(b);
            ii[k] = 10 * Math.sin(b);
        }
        return new Scope.Sample(t, true, 50, ur, ui, ir, ii);
    }

    private static Scope.Sample dc(double t, double volts) {
        return new Scope.Sample(t, false, 0, new double[]{volts, NONE, NONE}, new double[3], new double[]{volts / 10, NONE, NONE}, new double[3]);
    }

    @Test
    void acComesFromThePhasors() {
        Scope s = new Scope();
        s.add(threePhase(1));
        double peak = 230 * Math.sqrt(2);
        assertEquals(0, s.value(0, 0), 1e-9);
        assertEquals(peak, s.value(0, 0.005), 1e-9);
        assertEquals(peak, s.value(1, 0.005 + 0.02 / 3), 1e-9, "L2 follows a third of a period later");
        assertEquals(0, s.value(0, 0.0123) + s.value(1, 0.0123) + s.value(2, 0.0123), 1e-9);
        assertEquals(0.005, s.secondsPerDivision(), "two periods and a half");
        assertEquals(100, s.perDivision());
        assertEquals("5.00 ms / div,  100 V / div,  50.0 Hz", s.scales());
        assertEquals("230 V RMS,  peak 325 V,  -120\u00b0", s.reading(1));
        s.press("Amps");
        assertEquals("10.0 A RMS,  peak 14.1 A,  -30\u00b0", s.reading(2), "behind its own voltage");
        assertEquals(5, s.perDivision());
    }

    @Test
    void barsFollowTheTrace() {
        Scope s = new Scope();
        assertTrue(s.bars().isEmpty());
        s.add(threePhase(1));
        List<Scope.Bar> bars = s.bars();
        for (int k = 0; k < 3; k++) {
            int phase = k, x = 0;
            int low = Scope.HEIGHT, high = 0, last = -1, bottom = -1;
            for (Scope.Bar b : bars) {
                if (b.phase() != phase) continue;
                assertEquals(x, b.left(), "no gaps");
                x += b.width();
                if (last >= 0) assertTrue(b.top() <= bottom && b.top() + b.height() >= last, "each bar touches the one before");
                last = b.top();
                bottom = b.top() + b.height();
                low = Math.min(low, b.top());
                high = Math.max(high, bottom);
            }
            assertEquals(Scope.WIDTH, x);
            // 325 V at 100 V per 40 pixels around the middle
            assertEquals(160 - 130, low, 3);
            assertEquals(160 + 130, high, 3);
        }
        assertTrue(bars.size() <= 3 * Scope.WIDTH / Scope.STEP);
        String document = Scope.document(bars);
        assertEquals(document.chars().filter(c -> c == '{').count(), document.chars().filter(c -> c == '}').count());
        assertEquals(bars.size() + 1, document.split("Group", -1).length - 1);

        // the same signal later gives the same picture: nothing to send
        s.add(threePhase(2));
        assertEquals(bars, s.bars());
    }

    @Test
    void dcIsRecorded() {
        Scope s = new Scope();
        for (int i = 0; i <= 80; i++) s.add(dc(i * 0.25, i < 60 ? 0 : 12)); // 20 s, the step 5 s ago
        assertEquals(1, s.secondsPerDivision());
        assertEquals(0, s.value(0, 4));
        assertEquals(12, s.value(0, 6));
        assertTrue(Double.isNaN(s.value(1, 6)));
        assertEquals(5, s.perDivision());
        assertEquals("12.0 V", s.reading(0));
        assertEquals("-", s.reading(1));
        assertEquals(6, s.bars().size(), "level, a quarter second of rise in four columns, level");
        assertTrue(s.scales().endsWith("DC"));

        // a short recording fills the screen from the right
        Scope t = new Scope();
        for (int i = 0; i <= 8; i++) t.add(dc(i * 0.25, 5));
        assertEquals(1, t.bars().size());
        assertTrue(t.bars().get(0).left() >= 510 && t.bars().get(0).left() <= 515);
        assertEquals(Scope.WIDTH, t.bars().get(0).left() + t.bars().get(0).width());
    }

    @Test
    void settings() {
        Scope s = new Scope();
        for (String b : List.of("Faster", "Slower", "Finer", "Coarser", "Auto", "Hold", "Hold", "nonsense")) s.press(b); // no signal yet
        s.press("Auto");
        s.add(threePhase(1));
        s.press("Slower");
        assertEquals(0.01, s.secondsPerDivision());
        s.press("Faster");
        s.press("Faster");
        assertEquals(0.002, s.secondsPerDivision());
        for (int i = 0; i < 20; i++) s.press("Slower");
        assertEquals(1, s.secondsPerDivision());
        s.press("Finer");
        assertEquals(50, s.perDivision());
        for (Scope.Bar b : s.bars()) assertTrue(b.top() >= 0 && b.top() + b.height() <= Scope.HEIGHT, "cut off at the edge");
        for (double v : new double[]{100, 200, 500, 1000}) {
            s.press("Coarser");
            assertEquals(v, s.perDivision(), 1e-9);
        }
        for (double v : new double[]{500, 200, 100}) {
            s.press("Finer");
            assertEquals(v, s.perDivision(), 1e-9);
        }
        s.press("Hold");
        assertTrue(s.held());
        s.add(dc(2, 5));
        assertTrue(s.scales().endsWith("held") && s.scales().contains("Hz"));
        s.press("Hold");
        s.add(dc(3, 5));
        assertFalse(s.held());
        s.press("Auto");
        assertEquals(2, s.perDivision());
    }

    @Test
    void measuresBetweenPhaseAndNeutral() {
        MemoryView view = new MemoryView().device(ElementKind.OSCILLOSCOPE, p(0, 0, 0), Orientation.NONE);
        BlockGraph g = new BlockGraph(view);
        g.place(p(0, 0, 0));
        ElementSpec spec = g.elementAt(p(0, 0, 0));
        int n = spec.ports().size();
        double[] u = new double[n], ui = new double[n], i = new double[n], ii = new double[n];
        for (PortSpec q : spec.ports()) {
            boolean in = q.role().startsWith("in");
            if (q.role().endsWith("N")) u[q.index()] = 3;
            if (q.role().endsWith("L1")) u[q.index()] = 233;
            if (q.role().endsWith("L2")) ui[q.index()] = 100;
            if (q.role().endsWith("L2")) ii[q.index()] = in ? 7 : -7;
        }
        Scope.Sample s = Scope.measure(spec, new Reading(1, ElementKind.OSCILLOSCOPE, 5, u, i, Map.of("ac", 1.0, "frequency", 50.0), false, ui, ii));
        assertEquals(230, s.uRe()[0]);
        assertEquals(-3, s.uRe()[1]);
        assertEquals(100, s.uIm()[1]);
        assertEquals(7, s.iIm()[1]);
        assertTrue(s.ac());

        // a 1-phase cable on both sides, on phase 2: there is only that trace
        view.open(ElementKind.CABLE, p(-1, 0, 0)).open(ElementKind.CABLE, p(1, 0, 0));
        g.update(List.of(p(-1, 0, 0), p(1, 0, 0)));
        g.setPhase(p(0, 0, 0), com.karolex.hydrodynamics.grid.api.Face.WEST, 2);
        g.setPhase(p(0, 0, 0), com.karolex.hydrodynamics.grid.api.Face.EAST, 2);
        spec = g.elementAt(p(0, 0, 0));
        s = Scope.measure(spec, new Reading(1, ElementKind.OSCILLOSCOPE, 5, new double[]{12, 0, 12, 0}, new double[]{-2, 2, 2, -2}, Map.of(), false));
        assertTrue(Double.isNaN(s.uRe()[0]) && Double.isNaN(s.uRe()[2]));
        assertEquals(12, s.uRe()[1]);
        assertEquals(-2, s.iRe()[1]);
    }
}
