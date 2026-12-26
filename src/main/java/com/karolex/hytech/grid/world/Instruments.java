package com.karolex.hytech.grid.world;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.Conductor;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.ElementSpec;
import com.karolex.hytech.grid.api.GridQuery;
import com.karolex.hytech.grid.api.Link;
import com.karolex.hytech.grid.api.PortSpec;
import com.karolex.hytech.grid.api.Reading;

/**
 * The instruments of a measuring wall and the oscilloscope. They are plugged onto a cable or pipe with their back and carry no
 * current themselves: voltage and pressure are those at the plug, current, power and flow those of what the plug sits on, as with
 * a clamp meter. What an instrument shows is its parameter "shows", "full" the end of its scale in the smallest range.
 */
final class Instruments {
    enum Shows {
        VOLTS(1, "Voltage", "volts", "V"), AMPS(2, "Current", "current", "A"), WATTS(3, "Power", "power", "W"), HERTZ(4, "Frequency", "frequency", "Hz"),
        COSPHI(5, "Power factor", "cosphi", ""), ENERGY(6, "Energy", "energy", "kWh"), PHASES(7, "Voltage", "volts", "V"), PRESSURE(8, "Pressure", "pressure", "kPa"),
        FLOW(9, "Flow", "flow", "L/s"), SIGNAL(10, "Limit", "signal", "");

        final int code;
        final String title, key, unit;

        Shows(int code, String title, String key, String unit) {
            this.code = code;
            this.title = title;
            this.key = key;
            this.unit = unit;
        }

        /** Whether the player chooses the end of the scale. */
        boolean ranged() {
            return this != HERTZ && this != COSPHI && this != ENERGY && this != SIGNAL;
        }

        /** Whether it reads one phase, which the player chooses. */
        boolean phased() {
            return this == VOLTS || this == AMPS;
        }
    }

    /** What a signal panel compares with its limit, by the look it is set to: X1, X10, X100, X1000. */
    private static final Shows[] WATCHED = {Shows.VOLTS, Shows.AMPS, Shows.WATTS, Shows.HERTZ};
    /** Seconds between two readings of an energy meter. */
    private static final double EVERY = 1;

    private record Last(double time, double power) {
    }

    private final WorldGrid grid;
    /** The energy meters and their last reading (null: none yet). */
    private final Map<BlockPos, Last> counting = new HashMap<>();
    private long next = System.nanoTime();

    Instruments(WorldGrid grid) {
        this.grid = grid;
    }

    static boolean is(ElementKind kind) {
        return kind == ElementKind.INSTRUMENT || kind == ElementKind.WATER_INSTRUMENT;
    }

    static Shows shows(ElementSpec spec) {
        int code = (int) Math.round(spec.param("shows"));
        for (Shows s : Shows.values()) if (s.code == code) return s;
        return Shows.VOLTS;
    }

    static Shows watched(ElementSpec spec) {
        return WATCHED[Math.clamp(Math.round(Math.log10(Math.max(1, spec.param("range")))), 0, WATCHED.length - 1)];
    }

    /** The end of the scale in a range. */
    static double full(ElementSpec spec, double range) {
        return spec.param("full") * range;
    }

    // ------------------------------------------------------------------ reading

    /** The reading of an element; that of an instrument together with what it is plugged onto. On the world thread. */
    CompletableFuture<Reading> read(ElementSpec spec) {
        CompletableFuture<Reading> own = grid.core.query(new GridQuery.Element(spec.id()));
        if (!is(spec.kind())) return own;
        List<Link> links = List.copyOf(grid.graph().links(spec.id()));
        ElementSpec behind = behind(spec, links);
        if (behind == null) return own.thenApply(r -> values(spec, r, links, null, null));
        return own.thenCombine(grid.core.query(new GridQuery.Element(behind.id())), (r, b) -> values(spec, r, links, behind, b));
    }

    /** One moment of the cable behind an oscilloscope. On the world thread. */
    CompletableFuture<Scope.Sample> sample(ElementSpec spec) {
        CompletableFuture<Reading> own = grid.core.query(new GridQuery.Element(spec.id()));
        List<Link> links = List.copyOf(grid.graph().links(spec.id()));
        ElementSpec behind = behind(spec, links);
        if (behind == null) return own.thenApply(r -> tap(spec, r, links, null, null));
        return own.thenCombine(grid.core.query(new GridQuery.Element(behind.id())), (r, b) -> tap(spec, r, links, behind, b));
    }

    private ElementSpec behind(ElementSpec spec, Collection<Link> links) {
        for (Link l : links) return grid.graph().element(l.a() == spec.id() ? l.b() : l.a());
        return null;
    }

    /** The port of the other element that each linked port of this one touches. */
    private static Map<Integer, Integer> joints(ElementSpec spec, Collection<Link> links, ElementSpec behind) {
        Map<Integer, Integer> out = new HashMap<>();
        if (behind != null) for (Link l : links) {
            if (l.a() == spec.id() && l.b() == behind.id()) out.put(l.portA(), l.portB());
            if (l.b() == spec.id() && l.a() == behind.id()) out.put(l.portB(), l.portA());
        }
        return out;
    }

    /** The voltage of each phase against the neutral at the plug, and the currents of the cable it sits on; NaN: no such conductor. */
    static Scope.Sample tap(ElementSpec spec, Reading own, Collection<Link> links, ElementSpec behind, Reading b) {
        Map<Integer, Integer> joints = joints(spec, links, behind);
        double[][] x = new double[4][3];
        for (double[] row : x) java.util.Arrays.fill(row, Double.NaN);
        int[] mine = new int[4];
        for (int k = 0; k < 4; k++) mine[k] = port(spec, k == 0 ? "inN" : "inL" + k);
        boolean neutral = joints.containsKey(mine[0]);
        List<PortSpec> arm = arm(behind, b, joints);
        for (int k = 1; k < 4; k++) {
            Integer other = joints.get(mine[k]);
            if (other == null || own.burnt()) continue;
            x[0][k - 1] = at(own.potential(), mine[k]) - (neutral ? at(own.potential(), mine[0]) : 0);
            x[1][k - 1] = at(own.potentialIm(), mine[k]) - (neutral ? at(own.potentialIm(), mine[0]) : 0);
            x[2][k - 1] = x[3][k - 1] = 0;
            Conductor c = behind.ports().get(other).conductor();
            for (PortSpec p : arm) if (p.conductor() == c) {
                x[2][k - 1] = at(b.flow(), p.index());
                x[3][k - 1] = at(b.flowIm(), p.index());
            }
        }
        return new Scope.Sample(own.time(), Readouts.ac(own), own.values().getOrDefault("frequency", 0.0), x[0], x[1], x[2], x[3]);
    }

    /** The ports of that side of the element behind through which the most current flows: at a joint, what comes in is what goes on. */
    private static List<PortSpec> arm(ElementSpec behind, Reading b, Map<Integer, Integer> joints) {
        if (behind == null || b == null || b.burnt() || joints.isEmpty()) return List.of();
        PortSpec plug = behind.ports().get(joints.values().iterator().next());
        boolean split = behind.kind() == ElementKind.TRANSFORMER || behind.kind() == ElementKind.INVERTER || behind.kind() == ElementKind.RECTIFIER;
        Map<String, List<PortSpec>> arms = new HashMap<>();
        for (PortSpec p : behind.ports()) {
            if (joints.containsValue(p.index()) || p.conductor() == Conductor.WIRE || (p.conductor() == Conductor.WATER) != (plug.conductor() == Conductor.WATER)) continue;
            if (split && (p.role().isEmpty() || p.role().charAt(0) != plug.role().charAt(0))) continue;
            arms.computeIfAbsent(p.block() + " " + p.face() + (p.face() == null ? p.index() : ""), k -> new ArrayList<>()).add(p);
        }
        List<PortSpec> best = List.of();
        double most = -1;
        for (List<PortSpec> a : arms.values()) {
            double sum = 0;
            for (PortSpec p : a) sum += Math.pow(at(b.flow(), p.index()), 2) + Math.pow(at(b.flowIm(), p.index()), 2);
            if (sum > most) {
                most = sum;
                best = a;
            }
        }
        return best;
    }

    /** The reading of an instrument with its values: "volts" and "current" of its phase, "power" and "cosphi" of all together. */
    static Reading values(ElementSpec spec, Reading own, Collection<Link> links, ElementSpec behind, Reading b) {
        Map<String, Double> v = new HashMap<>(own.values());
        Map<Integer, Integer> joints = joints(spec, links, behind);
        if (spec.kind() == ElementKind.WATER_INSTRUMENT) {
            v.put("pressure", 0.0);
            v.put("flow", 0.0);
            for (int other : joints.values()) {
                v.put("pressure", b == null || b.burnt() ? 0 : Math.max(0, Readouts.pressure(at(b.potential(), other), spec.blocks().get(0).y())));
                double flow = 0;
                for (PortSpec p : arm(behind, b, joints)) flow = Math.max(flow, Math.abs(at(b.flow(), p.index())));
                v.put("flow", flow);
            }
        } else {
            Scope.Sample s = tap(spec, own, links, behind, b);
            double p = 0, apparent = 0;
            int chosen = (int) Math.clamp(Math.round(spec.param("set")), 1, 3) - 1;
            for (int k = 0; k < 3; k++) if (Double.isNaN(s.uRe()[chosen]) && !Double.isNaN(s.uRe()[k])) chosen = k;
            for (int k = 0; k < 3; k++) {
                if (Double.isNaN(s.uRe()[k])) continue;
                double u = Math.hypot(s.uRe()[k], s.uIm()[k]), i = Math.hypot(s.iRe()[k], s.iIm()[k]);
                p += s.uRe()[k] * s.iRe()[k] + s.uIm()[k] * s.iIm()[k];
                apparent += u * i;
                v.put("uL" + (k + 1), u);
                v.put("iL" + (k + 1), i);
            }
            for (int k = 1; k <= 3; k++) v.putIfAbsent("uL" + k, 0.0);
            v.put("volts", v.get("uL" + (chosen + 1)));
            v.put("current", v.getOrDefault("iL" + (chosen + 1), 0.0));
            v.put("power", Math.abs(p));
            v.put("cosphi", apparent < 1e-6 ? 0 : Math.min(1, Math.abs(p) / apparent));
            if (!s.ac()) v.put("frequency", 0.0);
            if (shows(spec) == Shows.ENERGY) for (int k = 0; k < 5; k++) // one little dial per digit: from 0 to 9 and round again
                v.put("digit" + k, spec.param("set") / Math.pow(10, k - 1) % 10);
            if (shows(spec) == Shows.ENERGY) v.put("energy", spec.param("set"));
            if (shows(spec) == Shows.SIGNAL) {
                double limit = spec.param("set");
                v.put("watched", v.getOrDefault(watched(spec).key, 0.0));
                v.put("signal", limit > 0 && v.get("watched") >= limit ? 1.0 : 0.0);
            }
        }
        return new Reading(own.id(), own.kind(), own.time(), own.potential(), own.flow(), v, own.burnt(), own.potentialIm(), own.flowIm());
    }

    private static double at(double[] a, int i) {
        return a == null || i < 0 || i >= a.length ? 0 : a[i];
    }

    private static int port(ElementSpec spec, String role) {
        for (PortSpec p : spec.ports()) if (p.role().equals(role)) return p.index();
        return -1;
    }

    // ------------------------------------------------------------------ energy

    /** A block was read anew: an energy meter counts from now on, or no longer. */
    void seen(BlockPos at) {
        BlockView.Info info = grid.graph().info(at);
        if (info != null && info.kind() == ElementKind.INSTRUMENT && info.params().getOrDefault("shows", 0.0) == Shows.ENERGY.code) counting.putIfAbsent(at, new Last(Double.NaN, 0));
        else counting.remove(at);
    }

    boolean idle() {
        return counting.isEmpty();
    }

    /** Adds what flowed since the last look to every energy meter, once a second. */
    void count() {
        long now = System.nanoTime();
        if (now - next < 0) return;
        next = now + (long) (EVERY * 1e9);
        for (BlockPos at : counting.keySet()) {
            ElementSpec spec = grid.graph().elementAt(at);
            if (spec == null) continue;
            read(spec).whenComplete((r, t) -> {
                if (t == null) grid.run(() -> counted(at, r));
            });
        }
    }

    private void counted(BlockPos at, Reading r) {
        Last last = counting.get(at);
        ElementSpec spec = grid.graph().elementAt(at);
        if (last == null || spec == null || spec.kind() != ElementKind.INSTRUMENT) return;
        double power = r.values().getOrDefault("power", 0.0), more = energy(last.time, last.power, r.time(), power);
        counting.put(at, new Last(r.time(), power));
        if (more > 0) grid.core.setSetting(at, spec.param("set") + more);
    }

    /** The energy (kWh) between two looks at the power (W); nothing after a gap in time. */
    static double energy(double from, double before, double to, double now) {
        double dt = to - from;
        return dt > 0 && dt < 10 * EVERY ? (before + now) / 2 * dt / 3.6e6 : 0;
    }
}
