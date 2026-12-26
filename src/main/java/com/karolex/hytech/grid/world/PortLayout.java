package com.karolex.hytech.grid.world;

import static com.karolex.hytech.grid.api.Conductor.CABLE_A;
import static com.karolex.hytech.grid.api.Conductor.CABLE_B;
import static com.karolex.hytech.grid.api.Conductor.CABLE_L2;
import static com.karolex.hytech.grid.api.Conductor.CABLE_L3;
import static com.karolex.hytech.grid.api.Conductor.WATER;
import static com.karolex.hytech.grid.api.Conductor.WIRE;
import static com.karolex.hytech.grid.api.Face.DOWN;
import static com.karolex.hytech.grid.api.Face.EAST;
import static com.karolex.hytech.grid.api.Face.NORTH;
import static com.karolex.hytech.grid.api.Face.SOUTH;
import static com.karolex.hytech.grid.api.Face.UP;
import static com.karolex.hytech.grid.api.Face.WEST;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.Conductor;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.Face;

/**
 * The ports of each device kind in the block's local frame (tools/hytech/emit.py PORTS has the same faces).
 * <p>
 * Electric ports of a device with the same role are one terminal, whatever their face and conductor: a two-pole
 * device takes a wire per pole or one cable with both. A device with the parameter phases = 2 or 3 offers all of a
 * 2- or 3-phase cable's conductors on its AC faces, with the roles prefix + "L1", "L2", "L3", "N"; {@link #adapt} fits
 * such a face to a cable with fewer phases.
 */
public final class PortLayout {
    private PortLayout() {
    }

    /** One port in the local frame. */
    public record LocalPort(Face face, Conductor conductor, String role) {
    }

    private static final List<Map<ElementKind, List<LocalPort>>> TABLES = List.of(table(1), table(2), table(3));

    private static Map<ElementKind, List<LocalPort>> table(int phases) {
        Map<ElementKind, List<LocalPort>> out = new EnumMap<>(ElementKind.class);
        for (ElementKind k : ElementKind.values()) out.put(k, List.copyOf(layout(k, phases)));
        return out;
    }

    /** The device's ports with its kind's own number of phases, in order; empty for chain and region kinds. */
    public static List<LocalPort> of(ElementKind kind) {
        return of(kind, phases(kind, Map.of()));
    }

    /** The device's ports in order (the order of {@code ElementSpec.ports}); empty for chain and region kinds. */
    public static List<LocalPort> of(ElementKind kind, int phases) {
        return TABLES.get(phases - 1).get(kind);
    }

    private static final List<LocalPort> UPRIGHT = List.of(p(DOWN, WATER, ""), p(UP, WATER, ""));

    /** The ports of a device with these block parameters: its phases, and vertical = 1 for a valve that opens down and up. */
    public static List<LocalPort> of(ElementKind kind, Map<String, Double> params) {
        if (kind == ElementKind.VALVE && params.getOrDefault("vertical", 0.0) > 0.5) return UPRIGHT;
        return of(kind, phases(kind, params));
    }

    /** The phases (1 to 3) of a block with these parameters. */
    public static int phases(ElementKind kind, Map<String, Double> params) {
        double n = params.getOrDefault("phases", kind.defaults().getOrDefault("phases", 1.0));
        return n >= 3 ? 3 : n >= 2 ? 2 : 1;
    }

    private static List<LocalPort> layout(ElementKind kind, int n) {
        return switch (kind) {
            case VALVE, GAUGE, BOILER -> List.of(p(WEST, WATER, ""), p(EAST, WATER, ""));
            case PUMP, CHECK_VALVE -> List.of(p(WEST, WATER, "in"), p(EAST, WATER, "out"));
            case SPRING -> all(WATER, false);
            case DRAIN, FLOW_SOURCE, PRESSURE_SOURCE -> all(WATER, true);
            case VAT, RESERVOIR -> all(WATER, false); // on all six sides, see everyCell
            case GENERATOR, ELECTRIC_PUMP -> cat(List.of(p(WEST, WATER, "in"), p(EAST, WATER, "out")),
                    ac(NORTH, n), ac(SOUTH, n), ac(UP, n));
            case WIND_TURBINE, COMBUSTION_GENERATOR -> cat(ac(WEST, n), ac(EAST, n), ac(NORTH, n), ac(SOUTH, n));
            case WATER_WHEEL -> cat(ac(NORTH, n), ac(SOUTH, n));
            case FLOAT_SWITCH -> List.of(p(WEST, WIRE, ""), p(EAST, WIRE, ""), p(DOWN, WATER, "sense"));
            case DIODE -> List.of(p(WEST, WIRE, "anode"), p(EAST, WIRE, "cathode"));
            case RELAY -> List.of(p(WEST, WIRE, "contact"), p(EAST, WIRE, "contact"), p(NORTH, WIRE, "coil"), p(SOUTH, WIRE, "coil"));
            case TRANSFORMER -> cat(ac(WEST, n, "pri", "priA", "priB"), ac(EAST, n, "sec", "secA", "secB"));
            case INVERTER -> cat(dc(WEST), ac(EAST, n, "ac", "acA", "acB"));
            case RECTIFIER -> cat(ac(WEST, n, "ac", "acA", "acB"), dc(EAST));
            case RCD -> cat(ac(WEST, n, "in", "inA", "inB"), ac(EAST, n, "out", "outA", "outB"));
            case SPLITTER -> List.of(p(WEST, CABLE_A, "a"), p(WEST, CABLE_B, "b"),
                    p(NORTH, WIRE, "a"), p(SOUTH, WIRE, "b"));
            case SWITCH, BREAKER, FUSE -> cat(series(WEST, "1", n), series(EAST, "2", n));
            // two poles: a wire on each, or one cable with both on the back
            case RESISTOR, SIREN, TESLA_COIL, AC_VOLTAGE_SOURCE, AC_CURRENT_SOURCE -> List.of(
                    p(WEST, WIRE, "a"), p(EAST, WIRE, "b"), p(NORTH, CABLE_A, "a"), p(NORTH, CABLE_B, "b"));
            // a lamp also from below, where the floor hides the cable; a single wire there is its first pole
            case BULB -> List.of(p(WEST, WIRE, "a"), p(EAST, WIRE, "b"), p(NORTH, CABLE_A, "a"), p(NORTH, CABLE_B, "b"),
                    p(DOWN, WIRE, "a"), p(DOWN, CABLE_A, "a"), p(DOWN, CABLE_B, "b"));
            case BATTERY, VOLTAGE_SOURCE, CURRENT_SOURCE, CAPACITOR, SOLAR_PANEL, THERMAL_GENERATOR, HAND_CRANK -> cat(
                    List.of(p(WEST, WIRE, "minus"), p(EAST, WIRE, "plus")), dc(NORTH));
            case GROUND -> all(WIRE, true);
            case OSCILLOSCOPE, INSTRUMENT -> phased(NORTH, "in", n);
            case WATER_INSTRUMENT -> List.of(p(NORTH, WATER, ""));
            case DISTRIBUTOR -> cat(phased(WEST, "", n), phased(EAST, "", n), List.of(
                    p(NORTH, CABLE_A, "L1"), p(NORTH, CABLE_B, "N"), p(UP, CABLE_A, "L2"), p(UP, CABLE_B, "N"),
                    p(SOUTH, CABLE_A, "L3"), p(SOUTH, CABLE_B, "N")));
            case POLE -> cat(phased(WEST, "", n), phased(EAST, "", n), phased(NORTH, "", n), phased(SOUTH, "", n));
            default -> List.of();
        };
    }

    /** Whether the kind has a water port on all six sides, wherever a water port or pipe faces it (like a tank). */
    public static boolean everyCell(ElementKind kind) {
        return kind == ElementKind.VAT || kind == ElementKind.RESERVOIR;
    }

    /**
     * Whether the port exists on a cell of a device, given in the local frame with the lowest and highest cell. Large
     * devices (three or more cells in one direction) have horizontal ports on their lowest layer only, all others their
     * electric ones; a generator or pump longer
     * than two cells has its cable ports on the east half of its length and none on top. A machine fed by large pipes
     * (bigPort = 1) has one water port per side, in the middle of its lowest row.
     */
    public static boolean has(ElementKind kind, Map<String, Double> params, LocalPort port, BlockPos cell, BlockPos low, BlockPos high) {
        if (port.conductor() == WATER && params.getOrDefault("bigPort", 0.0) > 0.5) {
            boolean x = port.face() == WEST || port.face() == EAST;
            int lo = x ? low.z() : low.x(), hi = x ? high.z() : high.x();
            return !port.face().vertical() && cell.y() == low.y() && (x ? cell.z() : cell.x()) == Math.floorDiv(lo + hi, 2);
        }
        if (everyCell(kind)) return true;
        int length = high.x() - low.x() + 1;
        boolean large = Math.max(length, Math.max(high.y() - low.y(), high.z() - low.z()) + 1) >= 3;
        if ((large || port.conductor() != WATER) && !port.face().vertical() && cell.y() != low.y()) return false;
        if ((kind == ElementKind.GENERATOR || kind == ElementKind.ELECTRIC_PUMP) && length > 2 && port.conductor() != WATER)
            return port.face() != UP && 2 * (cell.x() - low.x()) + 1 > length;
        return true;
    }

    /** The conductors of a cable with this many phases, in port order. */
    public static List<Conductor> conductors(int phases) {
        return switch (phases) {
            case 1 -> List.of(CABLE_A, CABLE_B);
            case 2 -> List.of(CABLE_A, CABLE_L2, CABLE_B);
            default -> List.of(CABLE_A, CABLE_L2, CABLE_L3, CABLE_B);
        };
    }

    /**
     * The ports one multi-phase face of a device offers to what touches it: all of them if that has as many phases (or
     * there is nothing: 0), else its conductors with the phases from `first` (1 to 3) on.
     *
     * @param face the ports of the face, all conductors of an {@link #conductors order}
     */
    public static List<LocalPort> adapt(List<LocalPort> face, int touching, int first) {
        int phases = face.size() - 1;
        if (phases < 2 || touching <= 0 || touching >= phases) return face;
        List<LocalPort> out = new ArrayList<>();
        for (int i = 0; i < touching; i++) out.add(p(face.get(i).face(), face.get(i).conductor(), face.get((first - 1 + i) % phases).role()));
        out.add(face.get(phases));
        return out;
    }

    /** The parameter that holds the phase chosen for a local face. */
    public static String phaseParam(Face local) {
        return "phase" + local.name().charAt(0) + local.name().substring(1).toLowerCase(java.util.Locale.ROOT);
    }

    private static List<LocalPort> phased(Face f, String prefix, int phases) {
        List<LocalPort> out = new ArrayList<>();
        int i = 0;
        for (Conductor c : conductors(phases)) out.add(p(f, c, prefix + (c == CABLE_B ? "N" : "L" + ++i)));
        return out;
    }

    private static List<LocalPort> ac(Face f, int phases) {
        return ac(f, phases, "", "a", "b");
    }

    /** An AC cable face: roles `a` and `b` with one phase, else prefix + "L1" ... "N". */
    private static List<LocalPort> ac(Face f, int phases, String prefix, String a, String b) {
        return phases > 1 ? phased(f, prefix, phases) : List.of(p(f, CABLE_A, a), p(f, CABLE_B, b));
    }

    private static List<LocalPort> dc(Face f) {
        return List.of(p(f, CABLE_A, "plus"), p(f, CABLE_B, "minus"));
    }

    /** One end of a device in the line: a wire or a cable whose b passes straight through. */
    private static List<LocalPort> series(Face f, String end, int phases) {
        if (phases == 1) return List.of(p(f, WIRE, end), p(f, CABLE_A, end), p(f, CABLE_B, "n"));
        List<LocalPort> out = new ArrayList<>(List.of(p(f, WIRE, end + "L1")));
        for (LocalPort q : phased(f, end, phases)) out.add(q.conductor() == CABLE_B ? p(f, CABLE_B, "n") : q);
        return out;
    }

    @SafeVarargs
    private static List<LocalPort> cat(List<LocalPort>... parts) {
        List<LocalPort> out = new ArrayList<>();
        for (List<LocalPort> l : parts) out.addAll(l);
        return out;
    }

    private static LocalPort p(Face face, Conductor conductor, String role) {
        return new LocalPort(face, conductor, role);
    }

    private static List<LocalPort> all(Conductor conductor, boolean butDown) {
        List<LocalPort> out = new ArrayList<>();
        for (Face f : Face.values()) if (!(butDown && f == DOWN)) out.add(p(f, conductor, ""));
        return out;
    }
}
