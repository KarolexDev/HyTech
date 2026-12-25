package com.karolex.hydrodynamics.grid.world;

import static com.karolex.hydrodynamics.grid.api.Conductor.CABLE_A;
import static com.karolex.hydrodynamics.grid.api.Conductor.CABLE_B;
import static com.karolex.hydrodynamics.grid.api.Conductor.CABLE_L2;
import static com.karolex.hydrodynamics.grid.api.Conductor.CABLE_L3;
import static com.karolex.hydrodynamics.grid.api.Conductor.WATER;
import static com.karolex.hydrodynamics.grid.api.Conductor.WIRE;
import static com.karolex.hydrodynamics.grid.api.Face.DOWN;
import static com.karolex.hydrodynamics.grid.api.Face.EAST;
import static com.karolex.hydrodynamics.grid.api.Face.NORTH;
import static com.karolex.hydrodynamics.grid.api.Face.SOUTH;
import static com.karolex.hydrodynamics.grid.api.Face.UP;
import static com.karolex.hydrodynamics.grid.api.Face.UP;
import static com.karolex.hydrodynamics.grid.api.Face.WEST;

import java.util.ArrayList;
import java.util.List;

import com.karolex.hydrodynamics.grid.api.Conductor;
import com.karolex.hydrodynamics.grid.api.ElementKind;
import com.karolex.hydrodynamics.grid.api.Face;

/** The ports of each device kind in the block's local frame, as {@link ElementKind#ports} describes them. */
public final class PortLayout {
    private PortLayout() {
    }

    /** One port in the local frame. */
    public record LocalPort(Face face, Conductor conductor, String role) {
    }

    /** The device's ports in order (the order of {@code ElementSpec.ports}); empty for chain and region kinds. */
    public static List<LocalPort> of(ElementKind kind) {
        return switch (kind) {
            case VALVE, GAUGE -> List.of(p(WEST, WATER, ""), p(EAST, WATER, ""));
            case PUMP, CHECK_VALVE -> List.of(p(WEST, WATER, "in"), p(EAST, WATER, "out"));
            case SPRING -> all(WATER, false);
            case DRAIN, FLOW_SOURCE -> all(WATER, true);
            case VAT, RESERVOIR -> all(WATER, false); // on all six sides, see everyCell
            case GENERATOR, ELECTRIC_PUMP -> cat(List.of(p(WEST, WATER, "in"), p(EAST, WATER, "out")), cables(NORTH, SOUTH, UP));
            case WIND_TURBINE, COMBUSTION_GENERATOR -> cables(WEST, EAST, NORTH, SOUTH);
            case WATER_WHEEL -> cables(NORTH, SOUTH);
            case FLOAT_SWITCH -> List.of(p(WEST, WIRE, ""), p(EAST, WIRE, ""), p(DOWN, WATER, "sense"));
            case DIODE -> List.of(p(WEST, WIRE, "anode"), p(EAST, WIRE, "cathode"));
            case RELAY -> List.of(p(WEST, WIRE, "contact"), p(EAST, WIRE, "contact"), p(NORTH, WIRE, "coil"), p(SOUTH, WIRE, "coil"));
            case AC_VOLTAGE_SOURCE, AC_CURRENT_SOURCE -> List.of(p(WEST, WIRE, "a"), p(EAST, WIRE, "b"));
            case TRANSFORMER -> List.of(p(WEST, CABLE_A, "priA"), p(WEST, CABLE_B, "priB"),
                    p(EAST, CABLE_A, "secA"), p(EAST, CABLE_B, "secB"));
            case INVERTER -> List.of(p(WEST, CABLE_A, "plus"), p(WEST, CABLE_B, "minus"),
                    p(EAST, CABLE_A, "acA"), p(EAST, CABLE_B, "acB"));
            case SPLITTER -> List.of(p(WEST, CABLE_A, "a"), p(WEST, CABLE_B, "b"),
                    p(NORTH, WIRE, "a"), p(SOUTH, WIRE, "b"));
            case RESISTOR, BULB, BREAKER, SWITCH, FUSE, SIREN, TESLA_COIL -> List.of(p(WEST, WIRE, ""), p(EAST, WIRE, ""));
            case BATTERY, VOLTAGE_SOURCE, CURRENT_SOURCE, CAPACITOR, SOLAR_PANEL, THERMAL_GENERATOR, HAND_CRANK -> List.of(p(WEST, WIRE, "minus"), p(EAST, WIRE, "plus"));
            case RECTIFIER -> List.of(p(WEST, CABLE_A, "acA"), p(WEST, CABLE_B, "acB"),
                    p(EAST, CABLE_A, "plus"), p(EAST, CABLE_B, "minus"));
            case RCD -> List.of(p(WEST, CABLE_A, "inA"), p(WEST, CABLE_B, "inB"),
                    p(EAST, CABLE_A, "outA"), p(EAST, CABLE_B, "outB"));
            case GROUND -> all(WIRE, true);
            case OSCILLOSCOPE -> cat(threePhase(WEST, "in"), threePhase(EAST, "out"));
            case DISTRIBUTOR -> cat(cat(threePhase(WEST, ""), threePhase(EAST, "")), List.of(
                    p(NORTH, CABLE_A, "L1"), p(NORTH, CABLE_B, "N"), p(UP, CABLE_A, "L2"), p(UP, CABLE_B, "N"),
                    p(SOUTH, CABLE_A, "L3"), p(SOUTH, CABLE_B, "N")));
            case POLE -> cat(cat(threePhase(WEST, ""), threePhase(EAST, "")), cat(threePhase(NORTH, ""), threePhase(SOUTH, "")));
            default -> List.of();
        };
    }

    /** Whether the kind has a water port on all six sides, wherever a water port or pipe faces it (like a tank). */
    public static boolean everyCell(ElementKind kind) {
        return kind == ElementKind.VAT || kind == ElementKind.RESERVOIR;
    }

    /** The four conductors of a 3-phase cable on one face, with roles like "inL1". */
    private static List<LocalPort> threePhase(Face f, String prefix) {
        return List.of(p(f, CABLE_A, prefix + "L1"), p(f, CABLE_L2, prefix + "L2"), p(f, CABLE_L3, prefix + "L3"), p(f, CABLE_B, prefix + "N"));
    }

    private static List<LocalPort> cables(Face... faces) {
        List<LocalPort> out = new ArrayList<>();
        for (Face f : faces) {
            out.add(p(f, CABLE_A, "a"));
            out.add(p(f, CABLE_B, "b"));
        }
        return List.copyOf(out);
    }

    private static List<LocalPort> cat(List<LocalPort> a, List<LocalPort> b) {
        List<LocalPort> out = new ArrayList<>(a);
        out.addAll(b);
        return List.copyOf(out);
    }

    private static LocalPort p(Face face, Conductor conductor, String role) {
        return new LocalPort(face, conductor, role);
    }

    private static List<LocalPort> all(Conductor conductor, boolean butDown) {
        List<LocalPort> out = new ArrayList<>();
        for (Face f : Face.values()) if (!(butDown && f == DOWN)) out.add(p(f, conductor, ""));
        return List.copyOf(out);
    }
}
