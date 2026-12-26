package com.karolex.hytech.grid.world;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.Ids;

/** What the player's use does, apart from the world calls. */
public final class Dispatch {
    private Dispatch() {
    }

    /** What using a block of a kind does. */
    public enum Use {
        /** Cycle to the next look and set the look's parameter. */
        CYCLE,
        /** Show pressure and flow. */
        GAUGE,
        /** Touch the bare wire: the engine answers with a shock. */
        TOUCH,
        /** Open the machine's window. */
        WINDOW,
        /** Show level and volume. */
        TANK,
        /** Put the held fuel in; without fuel in hand, start or stop. */
        FUEL,
        /** Turn the hand crank. */
        CRANK,
        /** Mend a blown fuse with a held wire, or show a reading. */
        FUSE,
        /** Open the oscilloscope's screen. */
        SCOPE,
        /** Show a short reading. */
        READ
    }

    /**
     * What using a block does. Machines and sources open their window, and sneaking acts on them directly; valves and
     * breakers act directly, and sneaking opens the window.
     */
    public static Use use(ElementKind kind, boolean sneaking) {
        boolean window = switch (kind) {
            case VALVE, BREAKER, RCD -> sneaking;
            case SWITCH, WALL_SWITCH -> false;
            case COMBUSTION_GENERATOR, BOILER, BATTERY, GENERATOR, ELECTRIC_PUMP, TANK, VAT, FUSE -> !sneaking;
            default -> kind.lookParam != null && !sneaking;
        };
        return window ? Use.WINDOW : use(kind);
    }

    /** What using a block does directly, without a window. */
    public static Use use(ElementKind kind) {
        if (Instruments.is(kind)) return Use.READ;
        if (kind.lookParam != null) return Use.CYCLE;
        return switch (kind) {
            case GAUGE -> Use.GAUGE;
            case WIRE, WIRE_JUNCTION -> Use.TOUCH;
            case TANK, VAT -> Use.TANK;
            case COMBUSTION_GENERATOR, BOILER -> Use.FUEL;
            case HAND_CRANK -> Use.CRANK;
            case FUSE -> Use.FUSE;
            case OSCILLOSCOPE -> Use.SCOPE;
            default -> Use.READ;
        };
    }

    /** The block state that shows `look`: the kind's first look is the base state, "default". */
    public static String stateName(ElementKind kind, String look) {
        return kind.looks.isEmpty() || kind.looks.get(0).equals(look) ? "default" : look;
    }

    /** The look a block state shows: the base state is the kind's first look. */
    public static String lookName(ElementKind kind, String state) {
        return state == null || "default".equals(state) ? (kind.looks.isEmpty() ? "default" : kind.looks.get(0)) : look(kind, state);
    }

    /** A second state of a look, shown when it was reached from below: a valve's handle turns there from the other side. */
    static final String UP = "Up";

    /** The look of a state name without {@link #UP}; the base state stays "default". */
    static String look(ElementKind kind, String state) {
        if (state == null) return "default";
        String look = state.endsWith(UP) ? state.substring(0, state.length() - UP.length()) : state;
        return kind.looks.contains(look) ? look : state;
    }

    /** One step of a player through a kind's looks; `up` is the way it went, and goes on next time. */
    public record Step(String look, boolean up) {
    }

    /** The look next to `look` by value: up to the highest and down again. A block with two looks toggles. */
    public static Step step(ElementKind kind, String look, boolean up) {
        List<String> sorted = new ArrayList<>(kind.looks);
        sorted.sort(Comparator.comparingDouble(kind::lookValue));
        int i = Math.max(0, sorted.indexOf(lookName(kind, look))), last = sorted.size() - 1;
        boolean rise = i == 0 || up && i < last;
        return new Step(sorted.get(Math.clamp(rise ? i + 1 : i - 1, 0, last)), rise);
    }

    /** The values a source can be set to besides its looks, and the steps of its window's buttons. */
    public record Range(double low, double high, List<Double> steps) {
        /** The value a step away, within the range and without rounding dust. */
        public double moved(double value, double step) {
            return Math.clamp(Math.rint((value + step) * 1000) / 1000, low, high);
        }
    }

    private static final Range METRES = new Range(0, 1000, List.of(0.1, 1.0, 10.0, 100.0)), LITRES = new Range(0, 1000, List.of(0.1, 1.0, 10.0, 100.0)),
            VOLTS = new Range(0, 10000, List.of(1.0, 10.0, 100.0)), AMPS = new Range(0, 1000, List.of(0.1, 1.0, 10.0)),
            RATIO = new Range(0.01, 1000, List.of(0.1, 1.0, 10.0)),
            LIMIT = new Range(0, 1e6, List.of(1.0, 10.0, 100.0));

    /** What a source can be set to, null for all other kinds: their looks are their only settings. */
    public static Range range(ElementKind kind) {
        return switch (kind) {
            case PRESSURE_SOURCE -> METRES;
            case FLOW_SOURCE -> LITRES;
            case VOLTAGE_SOURCE, AC_VOLTAGE_SOURCE -> VOLTS;
            case CURRENT_SOURCE, AC_CURRENT_SOURCE -> AMPS;
            case TRANSFORMER -> RATIO;
            case INSTRUMENT -> LIMIT;
            default -> null;
        };
    }

    private static final String STATES = "_State_Definitions_";

    /** A block id without its state: "*HyTech_Wire_State_Definitions_Lup" is a HyTech_Wire. */
    static String base(String id) {
        int end = id.indexOf(STATES);
        return end < 0 ? id : id.substring(id.startsWith("*") ? 1 : 0, end);
    }

    /** The id of the torn (or whole) block for a block id, in the same shape: "*HyTech_Pipe_State_Definitions_IFlat" and the like. */
    static String swapped(String id, boolean torn) {
        int end = id.indexOf(STATES);
        String base = end < 0 ? id : id.substring(0, end), state = end < 0 ? "" : id.substring(end);
        if (base.endsWith(Ids.RUPTURED) == torn) return id;
        return (torn ? base + Ids.RUPTURED : base.substring(0, base.length() - Ids.RUPTURED.length())) + state;
    }

    /** Run time one turn of the hand crank gives (s): as much as it can hold, so it stops soon after the last turn. */
    public static final double CRANK_SECONDS = 1.5;
    /** Run time per unit of fuel quality (s): the items a furnace burns, by the game's own fuel values. */
    public static final double FUEL_SECONDS = 20;

    /** The touched body: the player's resistance to earth (Ohm) and how long the touch lasts (s). */
    public static final double TOUCH_OHMS = 1000, TOUCH_SECONDS = 1;
}
