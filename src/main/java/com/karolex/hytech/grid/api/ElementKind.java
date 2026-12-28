package com.karolex.hytech.grid.api;

import java.util.List;
import java.util.Map;

/**
 * Every kind of network element: its block, how its blocks group, its ports, its looks (block
 * states) and its parameters with their defaults. This is the contract between the assets (block
 * JSON), the block graph and the engine.
 *
 * <h2>Blocks and grouping</h2>
 * A block of ours carries the {@code HyTech_Block} component ({@link Ids#COMPONENT}) with its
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
 * model as authored, unrotated) and turn with the block's rotation. A device may cover several
 * cells (its hitbox; the server fills them with filler blocks of the origin block). A port on face F
 * exists on every outside cell of that side, i.e. on every cell whose neighbour in direction F is not
 * part of the device: a pump two cells tall has a WEST port on each of its west cell faces. Water
 * ports have the elevation of their own cell. "every outside face" means all six sides; of those only
 * the ports that face a water port or pipe exist.</li>
 * </ul>
 * Several block ids may share a kind (colours, sizes, strengths): the block JSON's Kind and Params
 * decide. Ports of one device with the same conductor and the same non-empty role are one terminal;
 * ports without a role, and those of a relay, are one terminal per side.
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
            Map.of("r", 0.01, "burstHead", 60.0, "ruptured", 0.0), List.of()),
    /**
     * Vertical pipe run (with its end bends): a small tank from its lowest to its highest block,
     * level L = y_low + V / area, plus resistance n r. Pressurizes when full.
     */
    PIPE_COLUMN("PipeColumn", Domain.WATER, null, Shape.CHAIN, "chain ends",
            Map.of("r", 0.01, "area", 0.25, "burstHead", 60.0, "ruptured", 0.0), List.of()),
    /** Pipe block with three or more connections: Kirchhoff's law, plus resistance r / 2 per leg. */
    PIPE_JUNCTION("PipeJunction", Domain.WATER, null, Shape.CHAIN, "one per connection",
            Map.of("r", 0.01, "burstHead", 60.0, "ruptured", 0.0), List.of()),
    /**
     * Tank region: storage whose level follows the cross-section per block layer (area per block).
     * Closed: pressurizes when full; bursts when the pressure at its lowest layer exceeds burstHead.
     */
    TANK("Tank", Domain.WATER, Ids.TANK, Shape.REGION, "any face touching a water port",
            Map.of("area", 1.0, "burstHead", 15.0), List.of()),
    /**
     * Inline valve: resistance r / open; closed is no flow. The looks are steps of a quarter of the flow, not of the opening: the
     * openings make the flow about 3/4, 1/2 and 1/4 in a line of 20 pipe blocks as wide as the valve that ends in a drain.
     */
    VALVE("Valve", Domain.WATER, Ids.VALVE, Shape.DEVICE, "WEST, EAST: water (vertical = 1: DOWN, UP)",
            Map.of("r", 0.01, "open", 1.0, "vertical", 0.0), List.of("Open", "Q3", "Half", "Q1", "Closed"), "open", 1.0, 0.107, 0.0385, 0.0132, 0.0),
    /**
     * Pump: raises the head from port "in" to port "out" by `head` when on, behind resistance r.
     * It cannot suck air: no flow while the head at "in" is below the inlet.
     */
    PUMP("Pump", Domain.WATER, Ids.PUMP, Shape.DEVICE, "WEST: water \"in\", EAST: water \"out\"",
            Map.of("head", 6.0, "r", 0.02, "on", 0.0), List.of("Off", "On"), "on", 0.0, 1.0),
    /** Spring: a fixed head y + 1 + head (y = the block's floor) behind resistance r. */
    SPRING("Spring", Domain.WATER, Ids.SPRING, Shape.DEVICE, "all six faces: water",
            Map.of("head", 3.0, "r", 0.005), List.of("H3", "H6", "H1"), "head", 3.0, 6.0, 1.0),
    /** Constant pressure: the head y + 0.5 + head (y = the block's floor) behind resistance r, whatever flows. */
    PRESSURE_SOURCE("PressureSource", Domain.WATER, Ids.PRESSURE_SOURCE, Shape.DEVICE, "all faces but DOWN: water",
            Map.of("head", 10.0, "r", 0.001), List.of("H10", "H50", "H200", "H2"), "head", 10.0, 50.0, 200.0, 2.0),
    /** Drain: free outflow at the block's floor: Q = max(H - y, 0) / r. */
    DRAIN("Drain", Domain.WATER, Ids.DRAIN, Shape.DEVICE, "all faces but DOWN: water",
            Map.of("r", 0.02), List.of()),
    /** Pressure gauge: an inline one-block pipe whose reading is the pressure rho g (H - y - 0.5) in kPa. */
    GAUGE("Gauge", Domain.WATER, Ids.GAUGE, Shape.DEVICE, "WEST, EAST: water",
            Map.of("r", 0.01, "burstHead", 60.0, "ruptured", 0.0), List.of()),
    /** Fixed-size tank (its cells are the volume): like TANK, but never merges. */
    VAT("Vat", Domain.WATER, Ids.VAT, Shape.DEVICE, "every outside face: water",
            Map.of("area", 1.0, "burstHead", 15.0), List.of()),
    /** Endless reservoir: its water surface stays at floor + fill * height, whatever flows in or out. */
    RESERVOIR("Reservoir", Domain.WATER, Ids.RESERVOIR, Shape.DEVICE, "every outside face: water",
            Map.of("fill", 0.95, "r", 0.005), List.of("Full", "Half", "Low"), "fill", 0.95, 0.5, 0.2),
    /** Fixed flow source: pushes `flow` L/s into the network while its head stays below y + maxHead; beyond, it holds that head. */
    FLOW_SOURCE("FlowSource", Domain.WATER, Ids.FLOW_SOURCE, Shape.DEVICE, "all faces but DOWN: water",
            Map.of("flow", 5.0, "maxHead", 30.0), List.of("Q5", "Q20", "Q50", "Q1"), "flow", 5.0, 20.0, 50.0, 1.0),
    /** Check valve: water passes from "in" to "out" only. */
    CHECK_VALVE("CheckValve", Domain.WATER, Ids.CHECK_VALVE, Shape.DEVICE, "WEST: water \"in\", EAST: water \"out\"",
            Map.of("r", 0.01), List.of()),
    /**
     * Electric pump, the generator in reverse: water side raises the head from "in" to "out" by
     * headPerAmp |I|, electric side takes rWinding I plus the matching back-voltage, so that the
     * hydraulic power comes from the cable. AC or DC. Look On above 1 W. Burns out above maxPower.
     */
    ELECTRIC_PUMP("ElectricPump", Domain.WATER, Ids.ELECTRIC_PUMP, Shape.DEVICE,
            "WEST: water \"in\", EAST: water \"out\", NORTH, SOUTH, UP: cable \"a\" (CABLE_A) and \"b\" (CABLE_B)",
            Map.of("headPerAmp", 4.0, "r", 0.02, "rWinding", 8.0, "maxPower", 5000.0, "phases", 1.0), List.of("Off", "On")),
    /**
     * Float switch: a wire contact that closes when the water below it (port DOWN, head only, no flow)
     * rises above its floor, and opens again when it falls 0.1 m below.
     */
    FLOAT_SWITCH("FloatSwitch", Domain.ELECTRIC, Ids.FLOAT_SWITCH, Shape.DEVICE, "WEST, EAST: wire, DOWN: water \"sense\"",
            Map.of(), List.of("Open", "Closed")),
    /**
     * Boiler: a closed vessel of `volume` L between two water ports, like a vat of one block that also has a temperature.
     * While it is `on` and has run time (fuel, see HAND_CRANK) it heats its water with `heat` W; it loses `loss` W/K to the
     * surroundings at 23 degrees C; water flowing in arrives at 15 degrees C, water flowing out takes its heat along and is
     * not tracked further. It stops heating at 100 degrees C and when it is less than a tenth full (dry-run protection);
     * no steam yet. Stored: volume, temperature, run time. Values: "volume", "level", "temperature" (degrees C), "fuel"
     * (s), "maxFuel", "on", "burning", "power" (W into the water), "pressure". Look On while it burns.
     */
    BOILER("Boiler", Domain.WATER, Ids.BOILER, Shape.DEVICE, "WEST, EAST: water",
            Map.of("area", 1.0, "volume", 800.0, "burstHead", 40.0, "heat", 200000.0, "loss", 40.0, "maxFuel", 1200.0, "on", 1.0), List.of("Off", "On")),
    /**
     * Water turbine with generator. Water side, from "in" to "out": inductor `inertia` (the rotor)
     * and resistance r + friction. Electric side: EMF = emfPerFlow Q behind rInternal, RMS AC of
     * frequency f = freqPerFlow Q; the load acts back on the water as head emfPerFlow I (a gyrator).
     * Looks by frequency: Off below 1 Hz, Slow below 30 Hz, Normal below 70 Hz, else Fast.
     */
    GENERATOR("Generator", Domain.WATER, Ids.GENERATOR, Shape.DEVICE,
            "WEST: water \"in\", EAST: water \"out\", NORTH, SOUTH, UP: cable \"a\" (CABLE_A) and \"b\" (CABLE_B)",
            Map.of("inertia", 3.0, "r", 0.05, "friction", 0.02, "emfPerFlow", 6.0, "freqPerFlow", 2.5,
                    "rInternal", 0.5, "maxPower", 5000.0, "burstHead", 40.0, "phases", 1.0),
            List.of("Off", "Slow", "Normal", "Fast")),

    // ------------------------------------------------------------------ electric
    /** Bare wire chain: resistance n r. Touching it connects the player's body to earth. */
    WIRE("Wire", Domain.ELECTRIC, Ids.WIRE, Shape.CHAIN, "chain ends",
            Map.of("r", 0.01, "maxCurrent", 40.0), List.of()),
    /** Wire block with three or more connections. */
    WIRE_JUNCTION("WireJunction", Domain.ELECTRIC, null, Shape.CHAIN, "one per connection",
            Map.of("r", 0.01, "maxCurrent", 40.0), List.of()),
    /** Insulated cable chain: two conductors a and b, each resistance n r. */
    CABLE("Cable", Domain.ELECTRIC, Ids.CABLE, Shape.CHAIN, "chain ends, each \"a\" (CABLE_A) and \"b\" (CABLE_B); phases 2, 3: also \"l2\", \"l3\"",
            Map.of("r", 0.01, "maxCurrent", 40.0, "phases", 1.0), List.of()),
    /** Cable block with three or more connections: the a's join, the b's join. */
    CABLE_JUNCTION("CableJunction", Domain.ELECTRIC, null, Shape.CHAIN, "a and b (l2, l3) per connection",
            Map.of("r", 0.01, "maxCurrent", 40.0, "phases", 1.0), List.of()),
    /** Splits a cable into two wires: cable a to wire "a", cable b to wire "b". */
    SPLITTER("Splitter", Domain.ELECTRIC, Ids.SPLITTER, Shape.DEVICE,
            "WEST: cable \"a\" (CABLE_A) and \"b\" (CABLE_B), NORTH: wire \"a\", SOUTH: wire \"b\"",
            Map.of("r", 0.001, "maxCurrent", 40.0), List.of()),
    /** Resistor; explodes above maxPower. */
    RESISTOR("Resistor", Domain.ELECTRIC, Ids.RESISTOR, Shape.DEVICE, "WEST, EAST: wire",
            Map.of("ohms", 10.0, "maxPower", 100.0), List.of("R10", "R100", "R1000", "R1"), "ohms", 10.0, 100.0, 1000.0, 1.0),
    /**
     * Light bulb: a resistor. Its light level is proportional to its power: look L<n> with
     * n = round(15 P / ratedPower) between 1 and 15 (Off below 1 % of ratedPower); burns out (look
     * Burnt, no current) above maxPower.
     */
    BULB("Bulb", Domain.ELECTRIC, Ids.BULB, Shape.DEVICE, "WEST, EAST: wire",
            Map.of("ohms", 10.0, "ratedPower", 15.0, "maxPower", 40.0),
            List.of("Off", "L1", "L2", "L3", "L4", "L5", "L6", "L7", "L8", "L9", "L10", "L11", "L12", "L13", "L14", "L15", "Burnt")),
    /** Siren: a resistor that sounds (look On) from half its ratedPower; burns out above maxPower. */
    SIREN("Siren", Domain.ELECTRIC, Ids.SIREN, Shape.DEVICE, "WEST, EAST: wire",
            Map.of("ohms", 20.0, "ratedPower", 7.0, "maxPower", 100.0), List.of("Off", "On")),
    /** Tesla coil: a resistor; from half its ratedPower (look On) it strikes creatures near it. Burns out above maxPower. */
    TESLA_COIL("TeslaCoil", Domain.ELECTRIC, Ids.TESLA_COIL, Shape.DEVICE, "WEST, EAST: wire",
            Map.of("ohms", 100.0, "ratedPower", 500.0, "maxPower", 2500.0), List.of("Off", "On")),
    /** Diode: current passes from WEST (anode) to EAST (cathode) only, through r. Burns out above maxCurrent. */
    DIODE("Diode", Domain.ELECTRIC, Ids.DIODE, Shape.DEVICE, "WEST: wire \"anode\", EAST: wire \"cathode\"",
            Map.of("r", 0.02, "maxCurrent", 30.0), List.of()),
    /** Fuse: opens for good (look Blown) above tripCurrent; a player repairs it (SetParam closed 1). */
    FUSE("Fuse", Domain.ELECTRIC, Ids.FUSE, Shape.DEVICE, "WEST, EAST: wire",
            Map.of("tripCurrent", 10.0, "closed", 1.0), List.of("Closed", "Blown")),
    /**
     * Relay: the coil (NORTH, SOUTH, a resistor coilOhms) closes the contact (WEST, EAST) when its
     * current rises above pullCurrent; the contact opens again below half of it.
     */
    RELAY("Relay", Domain.ELECTRIC, Ids.RELAY, Shape.DEVICE, "WEST, EAST: wire \"contact\", NORTH, SOUTH: wire \"coil\"",
            Map.of("coilOhms", 100.0, "pullCurrent", 0.08), List.of("Open", "Closed")),
    /** Capacitor: U = charge / farads behind rInternal, from "minus" to "plus" (either sign). Burns out above maxVolts. */
    CAPACITOR("Capacitor", Domain.ELECTRIC, Ids.CAPACITOR, Shape.DEVICE, "WEST: wire \"minus\", EAST: wire \"plus\"",
            Map.of("farads", 5.0, "rInternal", 0.5, "maxVolts", 300.0), List.of()),
    /**
     * Driven DC source: EMF volts * drive behind rInternal, from "minus" to "plus"; it never takes
     * current back (a diode). The world sets drive (0..1): the light on a solar panel.
     */
    SOLAR_PANEL("SolarPanel", Domain.ELECTRIC, Ids.SOLAR_PANEL, Shape.DEVICE, "WEST: wire \"minus\", EAST: wire \"plus\"",
            Map.of("volts", 6.0, "rInternal", 0.4, "drive", 0.0), List.of()),
    /** Driven DC source like SOLAR_PANEL; drive = the heat around it (lava, fire). Look On from drive 0.05. */
    THERMAL_GENERATOR("ThermalGenerator", Domain.ELECTRIC, Ids.THERMAL_GENERATOR, Shape.DEVICE,
            "WEST: wire \"minus\", EAST: wire \"plus\"",
            Map.of("volts", 24.0, "rInternal", 0.5, "drive", 0.0), List.of("Off", "On")),
    /**
     * Driven AC source: RMS EMF volts * drive behind rInternal, frequency freq * drive; drive = the
     * wind. Looks by drive: Off below 0.05, Slow below 0.35, Normal below 0.7, else Fast.
     */
    WIND_TURBINE("WindTurbine", Domain.ELECTRIC, Ids.WIND_TURBINE, Shape.DEVICE,
            "WEST, EAST, NORTH, SOUTH: cable \"a\" (CABLE_A) and \"b\" (CABLE_B)",
            Map.of("volts", 60.0, "rInternal", 0.4, "freq", 50.0, "drive", 0.0, "phases", 1.0), List.of("Off", "Slow", "Normal", "Fast")),
    /** Driven AC source like WIND_TURBINE; drive = the water around the wheel. */
    WATER_WHEEL("WaterWheel", Domain.ELECTRIC, Ids.WATER_WHEEL, Shape.DEVICE,
            "NORTH, SOUTH: cable \"a\" (CABLE_A) and \"b\" (CABLE_B)",
            Map.of("volts", 30.0, "rInternal", 0.4, "freq", 20.0, "drive", 0.0, "phases", 1.0), List.of("Off", "Slow", "Normal", "Fast")),
    /**
     * Hand crank: a DC source (with diode, like SOLAR_PANEL) of full `volts` while it has run time;
     * {@link GridEdit.AddFuel} adds seconds, up to maxFuel. The run time is a stored quantity. Look On while running.
     */
    HAND_CRANK("HandCrank", Domain.ELECTRIC, Ids.HAND_CRANK, Shape.DEVICE, "WEST: wire \"minus\", EAST: wire \"plus\"",
            Map.of("volts", 12.0, "rInternal", 1.0, "maxFuel", 1.5), List.of("Off", "On")),
    /** Fuel-burning generator: an AC source while it is `on` (the player's start/stop) and has run time (see HAND_CRANK), whatever the load. Explodes above maxPower. */
    COMBUSTION_GENERATOR("CombustionGenerator", Domain.ELECTRIC, Ids.COMBUSTION_GENERATOR, Shape.DEVICE,
            "WEST, EAST, NORTH, SOUTH: cable \"a\" (CABLE_A) and \"b\" (CABLE_B)",
            Map.of("volts", 120.0, "rInternal", 0.3, "freq", 50.0, "maxFuel", 1200.0, "maxPower", 6000.0, "phases", 1.0, "on", 1.0), List.of("Off", "On")),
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
    /** AC voltage source: RMS volts at freq Hz between "a" and "b" behind rInternal; burns out above maxCurrent. */
    AC_VOLTAGE_SOURCE("AcVoltageSource", Domain.ELECTRIC, Ids.AC_VOLTAGE_SOURCE, Shape.DEVICE, "WEST: wire \"a\", EAST: wire \"b\"",
            Map.of("volts", 24.0, "rInternal", 0.05, "maxCurrent", 60.0, "freq", 50.0),
            List.of("V24", "V120", "V230", "V12"), "volts", 24.0, 120.0, 230.0, 12.0),
    /** AC current source: like CURRENT_SOURCE with RMS amps at freq Hz, out of "b" and back into "a". */
    AC_CURRENT_SOURCE("AcCurrentSource", Domain.ELECTRIC, Ids.AC_CURRENT_SOURCE, Shape.DEVICE, "WEST: wire \"a\", EAST: wire \"b\"",
            Map.of("amps", 1.0, "maxVolts", 250.0, "freq", 50.0), List.of("A1", "A5", "A10", "A0p1"), "amps", 1.0, 5.0, 10.0, 0.1),
    /**
     * Transformer (AC only): U_primary = ratio U_secondary, I_secondary = ratio I_primary, behind r on
     * the secondary. The sides are separate AC islands of one frequency; without AC it is open. Burns out
     * above maxCurrent on the secondary.
     */
    TRANSFORMER("Transformer", Domain.ELECTRIC, Ids.TRANSFORMER, Shape.DEVICE,
            "WEST: cable \"priA\" (CABLE_A) and \"priB\" (CABLE_B), EAST: cable \"secA\" (CABLE_A) and \"secB\" (CABLE_B)",
            Map.of("ratio", 10.0, "r", 0.05, "maxCurrent", 60.0, "phases", 1.0), List.of("N10", "N5", "N2"), "ratio", 10.0, 5.0, 2.0),
    /**
     * Inverter: the DC cable's voltage appears times `gain` as RMS AC of freq Hz on the AC cable; power
     * goes from DC to AC only. Its AC side makes an AC island. Burns out above maxCurrent on the AC side.
     */
    INVERTER("Inverter", Domain.ELECTRIC, Ids.INVERTER, Shape.DEVICE,
            "WEST: DC cable \"plus\" (CABLE_A) and \"minus\" (CABLE_B), EAST: AC cable \"acA\" (CABLE_A) and \"acB\" (CABLE_B)",
            Map.of("gain", 10.0, "r", 0.1, "maxCurrent", 30.0, "freq", 50.0), List.of()),
    /**
     * Rectifier: the AC cable's RMS voltage appears on the DC cable, plus = a, minus = b; current
     * flows from AC to DC only. Burns out above maxCurrent.
     */
    RECTIFIER("Rectifier", Domain.ELECTRIC, Ids.RECTIFIER, Shape.DEVICE,
            "WEST: AC cable \"acA\" (CABLE_A) and \"acB\" (CABLE_B), EAST: DC cable \"plus\" (CABLE_A) and \"minus\" (CABLE_B)",
            Map.of("r", 0.1, "maxCurrent", 30.0, "phases", 1.0), List.of()),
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
            Map.of("r", 1.0), List.of()),

    // ------------------------------------------------------------------ redesign
    /**
     * Oscilloscope: plugged onto a cable with its back, it carries no current. Shows the voltage of every phase and the
     * current of the cable it sits on ({@code grid.world.Instruments}). Its own screen shows a moving wave (look Wave) while
     * there is an AC voltage, else a flat line.
     */
    OSCILLOSCOPE("Oscilloscope", Domain.ELECTRIC, Ids.OSCILLOSCOPE, Shape.DEVICE,
            "NORTH: cable \"inL1\", \"inL2\", \"inL3\", \"inN\"",
            Map.of("phases", 3.0), List.of("Line", "Wave")),
    /**
     * An instrument of a measuring wall, plugged onto a cable like the oscilloscope. "shows": what it measures, "full": the end
     * of its scale in the smallest range, "set": the chosen phase, the limit of a signal panel or the count of an energy meter.
     */
    INSTRUMENT("Instrument", Domain.ELECTRIC, Ids.VOLTMETER, Shape.DEVICE,
            "NORTH: cable \"inL1\", \"inL2\", \"inL3\", \"inN\"",
            Map.of("shows", 1.0, "full", 50.0, "range", 10.0, "set", 0.0, "phases", 3.0), List.of("X10", "X1", "X100", "X1000"), "range", 10.0, 1.0, 100.0, 1000.0),
    /** The same for water, plugged onto a pipe; no water flows through it. */
    WATER_INSTRUMENT("WaterInstrument", Domain.WATER, Ids.PRESSURE_GAUGE, Shape.DEVICE, "NORTH: water",
            Map.of("shows", 8.0, "full", 100.0, "range", 10.0), List.of("X10", "X1", "X100"), "range", 10.0, 1.0, 100.0),
    /** Distribution box: a 3-phase cable (WEST, EAST) and one 1-phase cable per phase: NORTH L1, UP L2, SOUTH L3. */
    DISTRIBUTOR("Distributor", Domain.ELECTRIC, Ids.DISTRIBUTOR, Shape.DEVICE,
            "WEST, EAST: 3-phase cable, NORTH: L1 and N, UP: L2 and N, SOUTH: L3 and N",
            Map.of("r", 0.0001, "maxCurrent", 800.0, "phases", 3.0), List.of()),
    /** Electricity pole: cable ports at its foot, line ports at its top (one terminal per conductor). phases 1 or 3. */
    POLE("Pole", Domain.ELECTRIC, Ids.POLE, Shape.DEVICE, "WEST, EAST, NORTH, SOUTH of its lowest cell: cable; its lines",
            Map.of("phases", 1.0), List.of()),
    /** A line hung between two poles: resistance r per m and conductor. It has no blocks; its ports are its ends. */
    LINE("Line", Domain.ELECTRIC, null, Shape.CHAIN, "both ends: \"1L1\" ... \"1N\", \"2L1\" ... \"2N\"",
            Map.of("r", 0.0005, "length", 1.0, "phases", 1.0, "maxCurrent", 800.0), List.of()),
    /**
     * Switch or push button on the side of a block with a wire or cable inside ({@link Ids#WALL_SWITCH}): no ports of its
     * own; the block graph cuts the embedded wire open while it is Off. button = 1: springs back to Off after a second.
     */
    WALL_SWITCH("WallSwitch", Domain.ELECTRIC, Ids.WALL_SWITCH, Shape.DEVICE, "none", Map.of("on", 0.0, "button", 0.0), List.of("Off", "On"), "on", 0.0, 1.0),
    /**
     * A handheld multimeter between two ports of other elements (see {@link GridEdit.Measure}). Never in the block graph,
     * never saved.
     */
    METER("Meter", Domain.ELECTRIC, null, Shape.DEVICE, "none", Map.of(), List.of());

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
