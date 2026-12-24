package com.karolex.hydrodynamics.grid.api;

import java.util.List;
import java.util.Map;

/**
 * Every kind of network element: its block, how its blocks group, its ports, its looks (block
 * states) and its parameters with their defaults. This is the contract between the assets (block
 * JSON), the block graph and the engine.
 *
 * <h2>Blocks and grouping</h2>
 * A block of ours carries the {@code Hydro_Block} component ({@link Ids#COMPONENT}) with its
 * {@code Kind} (the {@link #id} of a kind below whose {@link #block} is set) and optional
 * {@code Params} overriding the defaults. The block graph groups blocks into elements:
 * <ul>
 * <li>CHAIN blocks (pipe, wire, cable) use a connected-block template; a block's connections are
 * its shape's face tags, rotated (as in v1's BlockUtil.readFromWorld). Blocks with exactly two
 * connections merge with such neighbours of the same block into chains. A pipe chain is split by
 * direction: blocks whose two connections are both horizontal form a {@link #PIPE} (all at one
 * height), blocks with a vertical connection form a {@link #PIPE_COLUMN} (a vertical run with
 * its end bends). A block with three or more connections is a junction element of its own.
 * Wire and cable chains do not care about direction.</li>
 * <li>REGION blocks (tank) merge with every face neighbour of the same block.</li>
 * <li>DEVICE blocks are one element each. Their ports are given in the block's local frame (the
 * model as authored, unrotated) and turn with the block's rotation.</li>
 * </ul>
 *
 * <h2>Ports and links</h2>
 * Two ports link when their blocks touch through the faces named by the ports and their
 * {@link Conductor}s match. A cable face is two ports (CABLE_A and CABLE_B) on the same face.
 * A port with no partner is closed: no water passes, no current flows. Water ports have an
 * elevation ({@link Face#elevation}); on every water link the engine applies the crest law
 * Q = (max(H1, h) - max(H2, h)) / R with h the link's elevation.
 *
 * <h2>Looks</h2>
 * {@link #looks} are the block's state names in the block JSON ({@code State.Definitions}),
 * first = the block's base state (the server calls it "default"). Looks with a parameter
 * ({@link #lookParam}) are cycled by the player's use, in list order, and set that parameter; the
 * others are set by the engine through {@link WorldAction.SetLook}.
 *
 * <h2>Units</h2>
 * Head and lengths in m, flow in L/s, water resistance in m per L/s, area in m^2 (1 m^2 per m of
 * height = 1000 L), U in V, I in A, R in Ohm, power in W, charge in A s, time in s.
 */
public enum ElementKind {
    // ------------------------------------------------------------------ water
    /** Horizontal pipe chain: a resistor n r between its two end ports. Bursts above burstHead of pressure (H - y). */
    PIPE("Pipe", Domain.WATER, Ids.PIPE, Shape.CHAIN, "chain ends",
            Map.of("r", 0.01, "burstHead", 60.0), List.of()),
    /**
     * Vertical pipe run (with its end bends): a small tank from its lowest to its highest block,
     * level L = y_low + V / area, plus resistance n r. Pressurizes when full.
     */
    PIPE_COLUMN("PipeColumn", Domain.WATER, null, Shape.CHAIN, "chain ends",
            Map.of("r", 0.01, "area", 0.25, "burstHead", 60.0), List.of()),
    /** Pipe block with three or more connections: Kirchhoff's law, plus resistance r / 2 per leg. */
    PIPE_JUNCTION("PipeJunction", Domain.WATER, null, Shape.CHAIN, "one per connection",
            Map.of("r", 0.01, "burstHead", 60.0), List.of()),
    /**
     * Tank region: storage whose level follows the cross-section per block layer (area per block).
     * Closed: pressurizes when full; bursts when the pressure at its lowest layer exceeds burstHead.
     */
    TANK("Tank", Domain.WATER, Ids.TANK, Shape.REGION, "any face touching a water port",
            Map.of("area", 1.0, "burstHead", 15.0), List.of()),
    /** Inline valve: resistance r / open (open = 1, 0.1, 0); closed is no flow. */
    VALVE("Valve", Domain.WATER, Ids.VALVE, Shape.DEVICE, "WEST, EAST: water",
            Map.of("r", 0.01, "open", 1.0), List.of("Open", "Half", "Closed"), "open", 1.0, 0.1, 0.0),
    /**
     * Pump: raises the head from port "in" to port "out" by `head` when on, behind resistance r.
     * It cannot suck air: no flow while the head at "in" is below the inlet.
     */
    PUMP("Pump", Domain.WATER, Ids.PUMP, Shape.DEVICE, "WEST: water \"in\", EAST: water \"out\"",
            Map.of("head", 6.0, "r", 0.02, "on", 0.0), List.of("Off", "On"), "on", 0.0, 1.0),
    /** Spring: a fixed head y + 1 + head (y = the block's floor) behind resistance r. */
    SPRING("Spring", Domain.WATER, Ids.SPRING, Shape.DEVICE, "all six faces: water",
            Map.of("head", 3.0, "r", 0.005), List.of("H3", "H6", "H1"), "head", 3.0, 6.0, 1.0),
    /** Drain: free outflow at the block's floor: Q = max(H - y, 0) / r. */
    DRAIN("Drain", Domain.WATER, Ids.DRAIN, Shape.DEVICE, "all faces but DOWN: water",
            Map.of("r", 0.02), List.of()),
    /** Pressure gauge: an inline one-block pipe whose reading is the pressure rho g (H - y - 0.5) in kPa. */
    GAUGE("Gauge", Domain.WATER, Ids.GAUGE, Shape.DEVICE, "WEST, EAST: water",
            Map.of("r", 0.01, "burstHead", 60.0), List.of()),
    /**
     * Water turbine with generator. Water side, from "in" to "out": inductor `inertia` (the rotor)
     * and resistance r + friction. Electric side: EMF = emfPerFlow Q behind rInternal, RMS AC of
     * frequency f = freqPerFlow Q; the load acts back on the water as head emfPerFlow I (a gyrator).
     * Looks by frequency: Off below 1 Hz, Slow below 30 Hz, Normal below 70 Hz, else Fast.
     */
    GENERATOR("Generator", Domain.WATER, Ids.GENERATOR, Shape.DEVICE,
            "WEST: water \"in\", EAST: water \"out\", NORTH: cable \"a\" (CABLE_A) and \"b\" (CABLE_B)",
            Map.of("inertia", 3.0, "r", 0.05, "friction", 0.02, "emfPerFlow", 6.0, "freqPerFlow", 2.5,
                    "rInternal", 0.5, "maxPower", 5000.0),
            List.of("Off", "Slow", "Normal", "Fast")),

    // ------------------------------------------------------------------ electric
    /** Bare wire chain: resistance n r. Touching it connects the player's body to earth. */
    WIRE("Wire", Domain.ELECTRIC, Ids.WIRE, Shape.CHAIN, "chain ends",
            Map.of("r", 0.01, "maxCurrent", 40.0), List.of()),
    /** Wire block with three or more connections. */
    WIRE_JUNCTION("WireJunction", Domain.ELECTRIC, null, Shape.CHAIN, "one per connection",
            Map.of("r", 0.01, "maxCurrent", 40.0), List.of()),
    /** Insulated cable chain: two conductors a and b, each resistance n r. */
    CABLE("Cable", Domain.ELECTRIC, Ids.CABLE, Shape.CHAIN, "chain ends, each \"a\" (CABLE_A) and \"b\" (CABLE_B)",
            Map.of("r", 0.01, "maxCurrent", 40.0), List.of()),
    /** Cable block with three or more connections: the a's join, the b's join. */
    CABLE_JUNCTION("CableJunction", Domain.ELECTRIC, null, Shape.CHAIN, "a and b per connection",
            Map.of("r", 0.01, "maxCurrent", 40.0), List.of()),
    /** Splits a cable into two wires: cable a to wire "a", cable b to wire "b". */
    SPLITTER("Splitter", Domain.ELECTRIC, Ids.SPLITTER, Shape.DEVICE,
            "WEST: cable \"a\" (CABLE_A) and \"b\" (CABLE_B), NORTH: wire \"a\", SOUTH: wire \"b\"",
            Map.of("r", 0.001, "maxCurrent", 40.0), List.of()),
    /** Resistor; explodes above maxPower. */
    RESISTOR("Resistor", Domain.ELECTRIC, Ids.RESISTOR, Shape.DEVICE, "WEST, EAST: wire",
            Map.of("ohms", 10.0, "maxPower", 100.0), List.of("R10", "R100", "R1000", "R1"), "ohms", 10.0, 100.0, 1000.0, 1.0),
    /**
     * Light bulb: a resistor. Looks by power P: Off below 5 % of ratedPower, Dim below 40 %, On below
     * 100 %, else Bright; burns out (look Burnt, no current) above maxPower.
     */
    BULB("Bulb", Domain.ELECTRIC, Ids.BULB, Shape.DEVICE, "WEST, EAST: wire",
            Map.of("ohms", 240.0, "ratedPower", 60.0, "maxPower", 150.0), List.of("Off", "Dim", "On", "Bright", "Burnt")),
    /**
     * Battery (DC): U = emptyVolts + (fullVolts - emptyVolts) charge / capacity behind rInternal,
     * from "minus" to "plus". Empty: it only charges; full: it only discharges. Explodes above
     * maxCurrent. `soc` is the charge it is placed with, as a fraction.
     */
    BATTERY("Battery", Domain.ELECTRIC, Ids.BATTERY, Shape.DEVICE, "WEST: wire \"minus\", EAST: wire \"plus\"",
            Map.of("emptyVolts", 11.0, "fullVolts", 13.0, "capacity", 36000.0, "rInternal", 0.05,
                    "maxCurrent", 60.0, "soc", 0.8), List.of()),
    /** Constant voltage source (DC): volts from "minus" to "plus" behind rInternal; burns out above maxCurrent. */
    VOLTAGE_SOURCE("VoltageSource", Domain.ELECTRIC, Ids.VOLTAGE_SOURCE, Shape.DEVICE,
            "WEST: wire \"minus\", EAST: wire \"plus\"",
            Map.of("volts", 24.0, "rInternal", 0.05, "maxCurrent", 60.0),
            List.of("V24", "V120", "V230", "V12"), "volts", 24.0, 120.0, 230.0, 12.0),
    /**
     * Constant current source (DC): drives `amps` out of "plus" and back into "minus", as long as
     * the voltage it needs stays below maxVolts (its compliance); beyond, it holds maxVolts.
     */
    CURRENT_SOURCE("CurrentSource", Domain.ELECTRIC, Ids.CURRENT_SOURCE, Shape.DEVICE,
            "WEST: wire \"minus\", EAST: wire \"plus\"",
            Map.of("amps", 1.0, "maxVolts", 250.0), List.of("A1", "A5", "A10", "A0p1"), "amps", 1.0, 5.0, 10.0, 0.1),
    /**
     * Rectifier: the AC cable's RMS voltage appears on the DC cable, plus = a, minus = b; current
     * flows from AC to DC only. Burns out above maxCurrent.
     */
    RECTIFIER("Rectifier", Domain.ELECTRIC, Ids.RECTIFIER, Shape.DEVICE,
            "WEST: AC cable \"acA\" (CABLE_A) and \"acB\" (CABLE_B), EAST: DC cable \"plus\" (CABLE_A) and \"minus\" (CABLE_B)",
            Map.of("r", 0.1, "maxCurrent", 30.0), List.of()),
    /** Circuit breaker: trips (opens) when the current exceeds tripCurrent; use closes or opens it. */
    BREAKER("Breaker", Domain.ELECTRIC, Ids.BREAKER, Shape.DEVICE, "WEST, EAST: wire",
            Map.of("tripCurrent", 16.0, "closed", 1.0), List.of("Closed", "Tripped"), "closed", 1.0, 0.0),
    /**
     * Residual current device on a cable: trips (opens a and b) when the current out through a and
     * the current back through b differ by more than tripImbalance; use closes or opens it.
     */
    RCD("Rcd", Domain.ELECTRIC, Ids.RCD, Shape.DEVICE,
            "WEST: cable \"inA\" (CABLE_A) and \"inB\" (CABLE_B), EAST: cable \"outA\" (CABLE_A) and \"outB\" (CABLE_B)",
            Map.of("tripImbalance", 0.03, "closed", 1.0), List.of("Closed", "Tripped"), "closed", 1.0, 0.0),
    /** Manual switch. */
    SWITCH("Switch", Domain.ELECTRIC, Ids.SWITCH, Shape.DEVICE, "WEST, EAST: wire",
            Map.of("on", 0.0), List.of("Off", "On"), "on", 0.0, 1.0),
    /** Grounding rod: every port goes to earth (potential 0) through r. */
    GROUND("Ground", Domain.ELECTRIC, Ids.GROUND, Shape.DEVICE, "all faces but DOWN: wire",
            Map.of("r", 1.0), List.of());

    /** How blocks of this kind group into elements. */
    public enum Shape { CHAIN, REGION, DEVICE }

    /** The `Kind` string in the block JSON and in messages. */
    public final String id;
    public final Domain domain;
    /** The block (item) id, or null for kinds the block graph derives from another kind's blocks. */
    public final String block;
    public final Shape shape;
    /** The ports, in words: faces in the local frame, conductor, role in quotes. */
    public final String ports;
    private final Map<String, Double> defaults;
    public final List<String> looks;
    /** The parameter the player's use cycles through with the looks, or null. */
    public final String lookParam;
    private final double[] lookValues;

    ElementKind(String id, Domain domain, String block, Shape shape, String ports, Map<String, Double> defaults,
                List<String> looks) {
        this(id, domain, block, shape, ports, defaults, looks, null);
    }

    ElementKind(String id, Domain domain, String block, Shape shape, String ports, Map<String, Double> defaults,
                List<String> looks, String lookParam, double... lookValues) {
        this.id = id;
        this.domain = domain;
        this.block = block;
        this.shape = shape;
        this.ports = ports;
        this.defaults = defaults;
        this.looks = looks;
        this.lookParam = lookParam;
        this.lookValues = lookValues;
        if (lookParam != null && lookValues.length != looks.size())
            throw new IllegalStateException(id + ": one value per look");
    }

    public Map<String, Double> defaults() {
        return defaults;
    }

    public double defaultParam(String key) {
        Double v = defaults.get(key);
        if (v == null) throw new IllegalArgumentException(id + " has no parameter " + key);
        return v;
    }

    /** The value of {@link #lookParam} for a look ("default" = the first look). */
    public double lookValue(String look) {
        if (lookParam == null) throw new IllegalStateException(id + " has no cycled look");
        int i = "default".equals(look) ? 0 : looks.indexOf(look);
        if (i < 0) throw new IllegalArgumentException(id + " has no look " + look);
        return lookValues[i];
    }

    /** The look after `look` when the player uses the block. */
    public String nextLook(String look) {
        int i = "default".equals(look) ? 0 : looks.indexOf(look);
        return looks.get((i + 1) % looks.size());
    }

    public static ElementKind fromId(String id) {
        for (ElementKind k : values()) if (k.id.equalsIgnoreCase(id)) return k;
        throw new IllegalArgumentException("unknown element kind " + id);
    }
}
