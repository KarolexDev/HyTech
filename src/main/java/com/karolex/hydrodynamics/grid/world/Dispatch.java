package com.karolex.hydrodynamics.grid.world;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import com.karolex.hydrodynamics.grid.api.BlockPos;
import com.karolex.hydrodynamics.grid.api.Domain;
import com.karolex.hydrodynamics.grid.api.ElementKind;
import com.karolex.hydrodynamics.grid.api.Ids;

/** What the player's use and the multimeter's probe do, apart from the world calls. */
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
        /** Show level and volume. */
        TANK,
        /** Put the held fuel in, or show a reading. */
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

    public static Use use(ElementKind kind) {
        if (kind.lookParam != null) return Use.CYCLE;
        return switch (kind) {
            case GAUGE -> Use.GAUGE;
            case WIRE, WIRE_JUNCTION -> Use.TOUCH;
            case TANK, VAT -> Use.TANK;
            case COMBUSTION_GENERATOR -> Use.FUEL;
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
        return state == null || "default".equals(state) ? (kind.looks.isEmpty() ? "default" : kind.looks.get(0)) : state;
    }

    private static final String STATES = "_State_Definitions_";

    /** The id of the torn (or whole) block for a block id, in the same shape: "*Hydro_Pipe_State_Definitions_IFlat" and the like. */
    static String swapped(String id, boolean torn) {
        int end = id.indexOf(STATES);
        String base = end < 0 ? id : id.substring(0, end), state = end < 0 ? "" : id.substring(end);
        if (base.endsWith(Ids.RUPTURED) == torn) return id;
        return (torn ? base + Ids.RUPTURED : base.substring(0, base.length() - Ids.RUPTURED.length())) + state;
    }

    /** Run time one turn of the hand crank gives (s). */
    public static final double CRANK_SECONDS = 5;
    /** Run time per unit of fuel quality (s): the items a furnace burns, by the game's own fuel values. */
    public static final double FUEL_SECONDS = 20;

    /** The touched body: the player's resistance to earth (Ohm) and how long the touch lasts (s). */
    public static final double TOUCH_OHMS = 1000, TOUCH_SECONDS = 1;

    /** A stored reference point of two-point mode. */
    public record Reference(BlockPos pos, long element, int port, Domain domain, double value, double im) {
        public Reference(BlockPos pos, long element, int port, Domain domain, double value) {
            this(pos, element, port, domain, value, 0);
        }
    }

    /** The probe's steps in two-point mode. */
    public enum Probe {
        /** Sneak + use without a reference: store one. */
        STORE,
        /** Sneak + use with a reference: clear it. */
        CLEAR,
        /** Use without a reference: a plain reading. */
        MEASURE,
        /** Use with a reference: the difference to it. */
        DIFFERENCE
    }

    /** The two-point references of the players of one world. */
    public static final class ProbeMemory {
        private final Map<UUID, Reference> refs = new HashMap<>();

        public Probe step(UUID player, boolean sneaking) {
            boolean has = refs.containsKey(player);
            if (sneaking) return has ? Probe.CLEAR : Probe.STORE;
            return has ? Probe.DIFFERENCE : Probe.MEASURE;
        }

        public void store(UUID player, Reference ref) {
            refs.put(player, ref);
        }

        public void clear(UUID player) {
            refs.remove(player);
        }

        public Reference get(UUID player) {
            return refs.get(player);
        }
    }
}
