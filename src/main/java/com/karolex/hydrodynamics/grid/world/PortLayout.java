package com.karolex.hydrodynamics.grid.world;

import static com.karolex.hydrodynamics.grid.api.Conductor.CABLE_A;
import static com.karolex.hydrodynamics.grid.api.Conductor.CABLE_B;
import static com.karolex.hydrodynamics.grid.api.Conductor.WATER;
import static com.karolex.hydrodynamics.grid.api.Conductor.WIRE;
import static com.karolex.hydrodynamics.grid.api.Face.DOWN;
import static com.karolex.hydrodynamics.grid.api.Face.EAST;
import static com.karolex.hydrodynamics.grid.api.Face.NORTH;
import static com.karolex.hydrodynamics.grid.api.Face.SOUTH;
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
            case PUMP -> List.of(p(WEST, WATER, "in"), p(EAST, WATER, "out"));
            case SPRING -> all(WATER, false);
            case DRAIN -> all(WATER, true);
            case GENERATOR -> List.of(p(WEST, WATER, "in"), p(EAST, WATER, "out"),
                    p(NORTH, CABLE_A, "a"), p(NORTH, CABLE_B, "b"));
            case SPLITTER -> List.of(p(WEST, CABLE_A, "a"), p(WEST, CABLE_B, "b"),
                    p(NORTH, WIRE, "a"), p(SOUTH, WIRE, "b"));
            case RESISTOR, BULB, BREAKER, SWITCH -> List.of(p(WEST, WIRE, ""), p(EAST, WIRE, ""));
            case BATTERY, VOLTAGE_SOURCE, CURRENT_SOURCE -> List.of(p(WEST, WIRE, "minus"), p(EAST, WIRE, "plus"));
            case RECTIFIER -> List.of(p(WEST, CABLE_A, "acA"), p(WEST, CABLE_B, "acB"),
                    p(EAST, CABLE_A, "plus"), p(EAST, CABLE_B, "minus"));
            case RCD -> List.of(p(WEST, CABLE_A, "inA"), p(WEST, CABLE_B, "inB"),
                    p(EAST, CABLE_A, "outA"), p(EAST, CABLE_B, "outB"));
            case GROUND -> all(WIRE, true);
            default -> List.of();
        };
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
