package com.karolex.hytech.grid.api;

import java.util.List;
import java.util.UUID;

/** What the world thread tells the engine. Edits are applied in the order they are submitted. */
public sealed interface GridEdit {
    /**
     * One structural change, applied atomically: elements removed (with all their links), elements
     * added, links removed and added. Stored quantities (water volume, charge, shaft speed) move
     * with the blocks: an added element receives what the removed elements held in the blocks it
     * now contains; what was held in blocks no element contains any more is lost.
     */
    record Change(List<Long> removed, List<ElementSpec> added, List<Link> linksRemoved, List<Link> linksAdded)
            implements GridEdit {
    }

    /** A parameter changed by the player (valve, pump, switch, breaker, resistor, source setting). */
    record SetParam(long element, String key, double value) implements GridEdit {
    }

    /** Adds run time (s) to a HAND_CRANK or COMBUSTION_GENERATOR, up to its maxFuel. */
    record AddFuel(long element, double seconds) implements GridEdit {
    }

    /**
     * A player touches port `port` of element `element` (a bare wire) for `seconds`: a resistor of
     * `ohms` from that port to earth. The engine answers with {@link WorldAction.Shock}.
     */
    record Touch(long element, int port, UUID player, double ohms, double seconds) implements GridEdit {
    }

    /** What a multimeter measures; its dial has these positions in this order. */
    enum MeterMode { DC_VOLTS, AC_VOLTS, DC_AMPS, AC_AMPS, HERTZ, OHMS }

    /**
     * Connects the multimeter of `player` between two ports: + (red) at element a, - (black) at element b. It replaces the
     * connection the player's meter had. Volts and hertz: 10 MOhm. Amps: 0.01 Ohm in the circuit behind a 10 A fuse, which
     * blows for good (until the meter is connected with fuse = true again). Ohms: a small test current, and only between
     * dead ports, else out of range. The connection ends by itself when one of the elements goes, or 5 s after the last
     * {@link GridQuery.Meter} for it. The engine never saves it.
     */
    record Measure(UUID player, MeterMode mode, long a, int portA, long b, int portB, boolean fuse) implements GridEdit {
    }

    /** Takes a player's multimeter off. */
    record StopMeasure(UUID player) implements GridEdit {
    }
}
