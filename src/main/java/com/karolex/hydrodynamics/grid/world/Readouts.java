package com.karolex.hydrodynamics.grid.world;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.IntPredicate;

import com.karolex.hydrodynamics.grid.api.BlockPos;
import com.karolex.hydrodynamics.grid.api.Domain;
import com.karolex.hydrodynamics.grid.api.ElementKind;
import com.karolex.hydrodynamics.grid.api.ElementSpec;
import com.karolex.hydrodynamics.grid.api.EngineStats;
import com.karolex.hydrodynamics.grid.api.Link;
import com.karolex.hydrodynamics.grid.api.PortSpec;
import com.karolex.hydrodynamics.grid.api.Reading;

/** The texts players see: readings, probe results, the debug command's output. */
public final class Readouts {
    /** kPa per m of water head (rho g). */
    public static final double KPA_PER_M = 9.81;

    private Readouts() {
    }

    /** A number with about three significant digits (more above 1000): 1234, 120, 23.4, 1.25, 0.12, 0.012. */
    public static String num(double v) {
        if (Double.isNaN(v)) return "-";
        if (Double.isInfinite(v)) return v > 0 ? "inf" : "-inf";
        double a = Math.abs(v);
        String s;
        if (a < 0.0005) return "0";
        if (a >= 100) s = String.format(Locale.ROOT, "%.0f", v);
        else if (a >= 10) s = String.format(Locale.ROOT, "%.1f", v);
        else if (a >= 0.1) s = String.format(Locale.ROOT, "%.2f", v);
        else s = String.format(Locale.ROOT, "%.3f", v);
        return s.matches("-0(\\.0*)?") ? s.substring(1) : s;
    }

    /** The port of `spec` closest to block `target` (ports on the block itself first). */
    public static int nearestPort(ElementSpec spec, BlockPos target) {
        int best = -1;
        long bestD = Long.MAX_VALUE;
        for (PortSpec p : spec.ports()) {
            long dx = p.block().x() - target.x(), dy = p.block().y() - target.y(), dz = p.block().z() - target.z();
            long d = dx * dx + dy * dy + dz * dz;
            if (d < bestD) {
                bestD = d;
                best = p.index();
            }
        }
        return best;
    }

    public static boolean ac(Reading r) {
        Double ac = r.values().get("ac");
        return ac != null && ac > 0.5;
    }

    private static double value(Reading r, String key) {
        Double v = r.values().get(key);
        return v == null ? Double.NaN : v;
    }

    private static double at(double[] a, int i) {
        return a != null && i >= 0 && i < a.length ? a[i] : Double.NaN;
    }

    private static double sum(double[] a) {
        double s = 0;
        if (a != null) for (double v : a) s += v;
        return s;
    }

    /** Gauge pressure (kPa) of head `head` at the centre of block row `y`; zero when dry. */
    public static double pressure(double head, int y) {
        return Math.max(0, KPA_PER_M * (head - y - 0.5));
    }

    // ------------------------------------------------------------------ use

    public static String gauge(ElementSpec spec, Reading r) {
        double p = value(r, "pressure");
        if (Double.isNaN(p)) p = pressure(at(r.potential(), 0), spec.blocks().get(0).y());
        return "Pressure " + num(p) + " kPa, flow " + num(Math.abs(at(r.flow(), 0))) + " L/s";
    }

    public static String tank(Reading r) {
        return "Tank: level " + num(value(r, "level")) + " m, " + num(value(r, "volume")) + " L";
    }

    public static String shock(double volts, double amps) {
        return "Zap! " + num(volts) + " V, " + num(amps) + " A";
    }

    /** The new look after the player's use, e.g. "Valve: Half". */
    public static String cycled(ElementKind kind, String look) {
        return kind.id + ": " + look;
    }

    /** A short reading of any element. */
    public static String reading(ElementSpec spec, Reading r) {
        String name = spec.kind().id;
        if (r.burnt()) return name + ": burnt out";
        double p0 = at(r.potential(), 0), q0 = at(r.flow(), 0);
        return switch (spec.kind()) {
            case TANK -> tank(r);
            case GAUGE -> gauge(spec, r);
            case BULB -> name + ": " + num(value(r, "power")) + " W";
            case BATTERY -> name + ": " + num(Math.abs(at(r.potential(), 1) - p0)) + " V, "
                    + num(100 * value(r, "soc")) + " % charged, " + num(Math.abs(q0)) + " A";
            case GENERATOR -> name + ": " + num(value(r, "frequency")) + " Hz, " + num(value(r, "power")) + " W";
            case DRAIN -> name + ": " + num(Math.max(0, sum(r.flow()))) + " L/s out";
            case GROUND -> name + ": " + num(Math.abs(sum(r.flow()))) + " A to earth";
            default -> spec.kind().domain == Domain.WATER
                    ? name + ": head " + num(p0) + " m, flow " + num(Math.abs(q0)) + " L/s"
                    : name + ": " + (ac(r) ? "~" : "") + num(p0) + " V, " + num(Math.abs(q0)) + " A";
        };
    }

    // ------------------------------------------------------------------ probe

    /** The value two-point mode compares: U to earth, or head. */
    public static double probeValue(Reading r, int port) {
        return at(r.potential(), port);
    }

    /** One probe reading at port `port` of an element, taken on block row `y`. */
    public static String probe(ElementSpec spec, Reading r, int port, int y) {
        double u = at(r.potential(), port), q = Math.abs(at(r.flow(), port));
        if (spec.kind().domain == Domain.WATER)
            return "Head " + num(u) + " m, " + num(pressure(u, y)) + " kPa, " + num(q) + " L/s";
        String s = (ac(r) ? "~" : "") + num(u) + " V, " + num(q) + " A";
        if (ac(r)) s += ", " + num(value(r, "frequency")) + " Hz";
        return s;
    }

    public static String probeDifference(Domain domain, double here, double reference) {
        String unit = domain == Domain.WATER ? " m" : " V";
        String what = domain == Domain.WATER ? "Head difference " : "Voltage ";
        return what + num(here - reference) + unit + " (here " + num(here) + unit + ", reference " + num(reference) + unit + ")";
    }

    public static String probeStored(Domain domain, double value) {
        return "Reference set: " + num(value) + (domain == Domain.WATER ? " m" : " V");
    }

    // ------------------------------------------------------------------ debug command

    public static List<String> inspect(ElementSpec spec, List<Link> links, IntPredicate sealed, Reading r) {
        List<String> out = new ArrayList<>();
        out.add("Element " + spec.id() + ": " + spec.kind().id + ", " + spec.blocks().size() + " block(s), params " + spec.params());
        for (PortSpec p : spec.ports()) {
            StringBuilder sb = new StringBuilder("  port ").append(p.index()).append(": ").append(p.conductor())
                    .append(' ').append(p.face()).append(" of ").append(p.block());
            if (!Double.isNaN(p.elevation())) sb.append(", elevation ").append(num(p.elevation()));
            if (!p.role().isEmpty()) sb.append(", \"").append(p.role()).append('"');
            if (sealed.test(p.index())) sb.append(", sealed");
            List<String> to = new ArrayList<>();
            for (Link l : links) {
                if (l.a() == spec.id() && l.portA() == p.index()) to.add(l.b() + "/" + l.portB());
                else if (l.b() == spec.id() && l.portB() == p.index()) to.add(l.a() + "/" + l.portA());
            }
            sb.append(to.isEmpty() ? ", closed" : ", linked to " + String.join(", ", to));
            out.add(sb.toString());
        }
        if (r != null) out.addAll(readingLines(r));
        return out;
    }

    /** Everything a reading holds, one line per port and value. */
    public static List<String> readingLines(Reading r) {
        List<String> out = new ArrayList<>();
        out.add("Reading at t = " + num(r.time()) + " s" + (r.burnt() ? " (burnt)" : ""));
        int n = Math.max(r.potential() == null ? 0 : r.potential().length, r.flow() == null ? 0 : r.flow().length);
        for (int i = 0; i < n; i++)
            out.add("  port " + i + ": potential " + num(at(r.potential(), i)) + ", inflow " + num(at(r.flow(), i)));
        for (Map.Entry<String, Double> e : new TreeMap<>(r.values()).entrySet())
            out.add("  " + e.getKey() + " = " + num(e.getValue()));
        return out;
    }

    public static List<String> stats(EngineStats s, int blocks, int elements, int links) {
        List<String> out = new ArrayList<>();
        out.add("Graph: " + blocks + " blocks, " + elements + " elements, " + links + " links");
        if (s != null) {
            out.add("Engine: " + s.elements() + " elements, " + s.links() + " links, " + s.nodes() + " nodes, " + s.edges()
                    + " edges, " + s.states() + " states");
            out.add("  time " + num(s.time()) + " s, " + s.events() + " events, " + s.solves() + " solves, last solve "
                    + num(s.lastSolveMillis()) + " ms, " + s.pendingEdits() + " pending edits, method " + s.method());
        }
        return out;
    }
}
