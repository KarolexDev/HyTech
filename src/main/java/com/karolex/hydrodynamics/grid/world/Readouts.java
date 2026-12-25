package com.karolex.hydrodynamics.grid.world;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.IntPredicate;

import com.karolex.hydrodynamics.grid.api.BlockPos;
import com.karolex.hydrodynamics.grid.api.Conductor;
import com.karolex.hydrodynamics.grid.api.Domain;
import com.karolex.hydrodynamics.grid.api.ElementKind;
import com.karolex.hydrodynamics.grid.api.ElementSpec;
import com.karolex.hydrodynamics.grid.api.Face;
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

    /** The phases a cable gets from phase `first` on, e.g. "phase L2 (yellow)" or "phases L3 (green) and L1 (red)". */
    public static String phases(int first, int cable, int of) {
        String one = phase(first);
        return cable == 1 ? "phase " + one : "phases " + one + " and " + phase(first % of + 1);
    }

    private static String phase(int n) {
        return n == 1 ? "L1 (red)" : n == 2 ? "L2 (yellow)" : "L3 (green)";
    }

    /** An angle in whole degrees from -179 to 180. */
    public static String degrees(double radians) {
        long d = Math.floorMod(Math.round(Math.toDegrees(radians)) + 179, 360) - 179;
        return d + "\u00b0";
    }

    // ------------------------------------------------------------------ conductors

    /** Size of a port quantity: the RMS value of a phasor on AC, the signed value elsewhere. */
    private static double size(Reading r, double[] re, double[] im, int i) {
        return ac(r) ? Math.hypot(at(re, i), im == null || i >= im.length ? 0 : im[i]) : at(re, i);
    }

    private static boolean angles(Reading r) {
        if (!ac(r)) return false;
        for (double[] a : new double[][]{r.potentialIm(), r.flowIm()}) if (a != null) for (double v : a) if (Math.abs(v) > 1e-9) return true;
        return false;
    }

    /** ", 30 degrees" of a phasor worth an angle, else "". */
    private static String angle(Reading r, double[] re, double[] im, int i) {
        return angles(r) && size(r, re, im, i) > 1e-3 ? " at " + degrees(Math.atan2(at(im, i), at(re, i))) : "";
    }

    /** The current of a port's terminal, real or imaginary part: a device's wire and cable may share it. */
    private static double terminal(ElementSpec spec, double[] flow, int port) {
        PortSpec p = port < 0 ? null : spec.ports().get(port);
        if (p == null || flow == null) return at(flow, port);
        // kinds that pass a conductor on from face to face show what goes through the one face
        boolean own = p.role().isEmpty() || p.conductor() == Conductor.WATER || spec.kind().shape != ElementKind.Shape.DEVICE
                || spec.kind() == ElementKind.RELAY || spec.kind() == ElementKind.POLE || spec.kind() == ElementKind.DISTRIBUTOR
                || spec.kind() == ElementKind.SPLITTER || p.role().equals("n");
        if (own) return at(flow, port);
        double sum = 0;
        for (PortSpec q : spec.ports()) if (q.role().equals(p.role()) && q.conductor() != Conductor.WATER && q.index() < flow.length) sum += flow[q.index()];
        return sum;
    }

    private static double current(ElementSpec spec, Reading r, int port) {
        double re = terminal(spec, r.flow(), port);
        return ac(r) ? Math.hypot(re, terminal(spec, r.flowIm(), port)) : re;
    }

    /** Voltage to earth and current at a port, e.g. "~230 V at -120 degrees, 2.30 A at -150 degrees". */
    private static String electric(ElementSpec spec, Reading r, int port) {
        double amps = current(spec, r, port);
        String turned = !angles(r) || amps <= 1e-3 ? ""
                : " at " + degrees(Math.atan2(terminal(spec, r.flowIm(), port), terminal(spec, r.flow(), port)));
        return (ac(r) ? "~" : "") + num(size(r, r.potential(), r.potentialIm(), port)) + " V" + angle(r, r.potential(), r.potentialIm(), port)
                + ", " + num(Math.abs(amps)) + " A" + turned;
    }

    /** The colour and meaning of a conductor: "red/L1", "yellow/L2", "green/L3", "blue/N", on DC "red/plus", "blue/minus". */
    static String conductor(PortSpec p, boolean ac) {
        String role = p.role();
        boolean minus = p.conductor() == Conductor.CABLE_B || p.conductor() == Conductor.WIRE && role.equals("b");
        String colour = minus ? "blue" : switch (p.conductor()) {
            case CABLE_L2 -> "yellow";
            case CABLE_L3 -> "green";
            default -> "red";
        };
        for (String phase : new String[]{"L1", "L2", "L3"}) if (role.endsWith(phase)) return colour + "/" + phase;
        return colour + "/" + switch (p.conductor()) {
            case CABLE_L2 -> "L2";
            case CABLE_L3 -> "L3";
            default -> minus ? (ac ? "N" : "minus") : ac ? "L1" : "plus";
        };
    }

    /** Every conductor on the face of cable port `port`, e.g. "red/L1 ~230 V, 2.30 A; blue/N ~0 V, 2.30 A". */
    private static String conductors(ElementSpec spec, Reading r, int port) {
        PortSpec p = spec.ports().get(port);
        List<String> out = new ArrayList<>();
        for (PortSpec q : spec.ports())
            if (q.block().equals(p.block()) && q.face() == p.face() && q.conductor() != Conductor.WATER && q.conductor() != Conductor.WIRE)
                out.add(conductor(q, ac(r)) + " " + electric(spec, r, q.index()));
        return String.join("; ", out);
    }

    private static boolean isCable(ElementSpec spec, int port) {
        if (port < 0 || port >= spec.ports().size()) return false;
        Conductor c = spec.ports().get(port).conductor();
        return c != Conductor.WATER && c != Conductor.WIRE;
    }

    private static String side(Face f) {
        return f.name().toLowerCase(Locale.ROOT);
    }

    /** Which side of a splitter or distribution box carries which colour. */
    private static String sides(ElementSpec spec, Reading r) {
        List<String> out = new ArrayList<>();
        for (PortSpec p : spec.ports()) {
            long onFace = spec.ports().stream().filter(q -> q.face() == p.face()).count();
            if (spec.kind() == ElementKind.SPLITTER ? p.conductor() != Conductor.WIRE : p.conductor() != Conductor.CABLE_A || onFace > 2) continue;
            String what = spec.kind() == ElementKind.SPLITTER ? conductor(p, ac(r))
                    : p.role().equals("L1") ? "red/L1" : p.role().equals("L2") ? "yellow/L2" : "green/L3";
            out.add(side(p.face()) + " " + what + " " + electric(spec, r, p.index()));
        }
        return String.join("; ", out) + (spec.kind() == ElementKind.DISTRIBUTOR ? "; each with blue/N" : "");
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
        double p0 = size(r, r.potential(), r.potentialIm(), 0), q0 = spec.ports().isEmpty() ? 0 : current(spec, r, 0);
        return switch (spec.kind()) {
            case TANK -> tank(r);
            case CABLE, CABLE_JUNCTION, POLE, OSCILLOSCOPE -> name + ": " + conductors(spec, r, 0)
                    + (ac(r) ? "; " + num(value(r, "frequency")) + " Hz" : "");
            case SPLITTER, DISTRIBUTOR -> name + ": " + sides(spec, r);
            case GAUGE -> gauge(spec, r);
            case BULB -> name + ": " + num(value(r, "power")) + " W";
            case FLOW_SOURCE, CHECK_VALVE -> name + ": " + num(Math.abs(value(r, "flow"))) + " L/s";
            case ELECTRIC_PUMP -> name + ": lifts " + num(value(r, "flow")) + " L/s by " + num(value(r, "head")) + " m with "
                    + num(value(r, "power")) + " W";
            case TRANSFORMER -> name + ": " + num(value(r, "primaryVolts")) + " V to " + num(value(r, "volts")) + " V, " + num(value(r, "power")) + " W";
            case INVERTER -> name + ": " + num(value(r, "dcVolts")) + " V DC to ~" + num(value(r, "volts")) + " V, " + num(value(r, "power")) + " W";
            case VAT, RESERVOIR -> name + ": level " + num(value(r, "level")) + " m";
            case SOLAR_PANEL -> name + ": light " + num(100 * value(r, "drive")) + " %, " + volts(r) + num(Math.abs(q0)) + " A";
            case WIND_TURBINE -> name + ": wind " + num(100 * value(r, "drive")) + " %, " + volts(r) + num(Math.abs(value(r, "power"))) + " W";
            case WATER_WHEEL -> name + ": water " + num(100 * value(r, "drive")) + " %, " + volts(r) + num(Math.abs(value(r, "power"))) + " W";
            case THERMAL_GENERATOR -> name + ": heat " + num(100 * value(r, "drive")) + " %, " + volts(r) + num(Math.abs(q0)) + " A";
            case COMBUSTION_GENERATOR, HAND_CRANK -> name + ": runs for " + num(value(r, "fuel")) + " s, " + num(Math.abs(value(r, "power"))) + " W";
            case CAPACITOR -> name + ": " + num(value(r, "volts")) + " V, " + num(Math.abs(q0)) + " A";
            case BATTERY -> name + ": " + num(Math.abs(value(r, "volts"))) + " V, "
                    + num(100 * value(r, "soc")) + " % charged, " + num(Math.abs(q0)) + " A";
            case GENERATOR -> name + ": " + num(value(r, "frequency")) + " Hz, " + num(value(r, "power")) + " W";
            case DRAIN -> name + ": " + num(Math.max(0, sum(r.flow()))) + " L/s out";
            case GROUND -> name + ": " + num(Math.abs(sum(r.flow()))) + " A to earth";
            default -> spec.kind().domain == Domain.WATER
                    ? name + ": head " + num(p0) + " m, flow " + num(Math.abs(q0)) + " L/s"
                    : name + ": " + (ac(r) ? "~" : "") + num(r.values().containsKey("volts") ? Math.abs(value(r, "volts")) : p0) + " V"
                    + (r.values().containsKey("volts") ? " across it" : " to earth") + ", "
                    + num(Math.abs(r.values().getOrDefault("current", q0))) + " A";
        };
    }

    private static String volts(Reading r) {
        Double emf = r.values().get("emf");
        return emf == null ? "" : num(emf) + " V, ";
    }

    // ------------------------------------------------------------------ analyzer

    /** The whole network in a few lines; `readings` in the order of `net`, null where there is none. */
    public static List<String> network(List<ElementSpec> net, List<Reading> readings) {
        Map<String, Integer> count = new TreeMap<>();
        double made = 0, used = 0, water = 0, top = 0, frequency = Double.NaN;
        int blocks = 0, burnt = 0;
        for (int i = 0; i < net.size(); i++) {
            ElementSpec e = net.get(i);
            Reading r = readings.get(i);
            count.merge(e.kind().id, 1, Integer::sum);
            blocks += e.blocks().size();
            if (r == null) continue;
            if (r.burnt()) burnt++;
            water += r.values().getOrDefault("volume", 0.0);
            if (ac(r)) frequency = value(r, "frequency");
            double in = 0;
            for (PortSpec p : e.ports()) {
                if (p.conductor() == Conductor.WATER) continue;
                double u = at(r.potential(), p.index()), q = at(r.flow(), p.index());
                if (Double.isNaN(u) || Double.isNaN(q)) continue;
                top = Math.max(top, Math.abs(size(r, r.potential(), r.potentialIm(), p.index())));
                in += u * q;
                if (ac(r)) in += at(r.potentialIm(), p.index()) * at(r.flowIm(), p.index());
            }
            if (in > 0) used += in;
            else made -= in;
        }
        List<String> out = new ArrayList<>();
        out.add("Network: " + net.size() + " parts, " + blocks + " blocks" + (burnt > 0 ? ", " + burnt + " burnt out" : ""));
        List<String> parts = new ArrayList<>();
        count.forEach((k, n) -> parts.add(n + " " + k));
        out.add(String.join(", ", parts));
        if (made > 1e-3 || used > 1e-3 || top > 1e-3)
            out.add("Power " + num(made) + " W made, " + num(used) + " W used, up to " + num(top) + " V to earth"
                    + (Double.isNaN(frequency) ? "" : ", " + num(frequency) + " Hz"));
        if (water > 0) out.add("Water stored " + num(water) + " L");
        return out;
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
        String s = isCable(spec, port) ? conductors(spec, r, port) : electric(spec, r, port);
        if (ac(r)) s += ", " + num(value(r, "frequency")) + " Hz";
        return s;
    }

    public static String probeDifference(Domain domain, double here, double reference) {
        String unit = domain == Domain.WATER ? " m" : " V";
        String what = domain == Domain.WATER ? "Head difference " : "Voltage ";
        return what + num(here - reference) + unit + " (here " + num(here) + unit + ", reference " + num(reference) + unit + ")";
    }

    /** The same for two phasors (RMS volts): the voltage between two phases is no plain difference. */
    public static String probeDifference(double hereRe, double hereIm, double referenceRe, double referenceIm) {
        double re = hereRe - referenceRe, im = hereIm - referenceIm;
        return "Voltage ~" + num(Math.hypot(re, im)) + " V at " + degrees(Math.atan2(im, re)) + " (here " + phasor(hereRe, hereIm)
                + ", reference " + phasor(referenceRe, referenceIm) + ")";
    }

    static String phasor(double re, double im) {
        double u = Math.hypot(re, im);
        return "~" + num(u) + " V" + (u > 1e-3 ? " at " + degrees(Math.atan2(im, re)) : "");
    }

    /** The imaginary part that goes with {@link #probeValue}; 0 off AC. */
    public static double probeIm(Reading r, int port) {
        return ac(r) && r.potentialIm() != null && port < r.potentialIm().length ? r.potentialIm()[port] : 0;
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
