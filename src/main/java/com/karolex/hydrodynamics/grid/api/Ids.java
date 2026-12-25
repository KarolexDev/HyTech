package com.karolex.hydrodynamics.grid.api;

/**
 * Asset and registry ids shared by the Java code and the asset pack. A block id is also its item
 * id (Server/Item/Items/&lt;id&gt;.json), its name key (server.items.&lt;id&gt;.name in
 * Server/Languages/en-US/server.lang) and its icon (Icons/ItemsGenerated/&lt;id&gt;.png).
 */
public final class Ids {
    private Ids() {
    }

    // ------------------------------------------------------------------ blocks
    public static final String PIPE = "Hydro_Pipe";
    public static final String TANK = "Hydro_Tank";
    public static final String VALVE = "Hydro_Valve";
    public static final String PUMP = "Hydro_Pump";
    public static final String SPRING = "Hydro_Spring";
    public static final String DRAIN = "Hydro_Drain";
    public static final String GAUGE = "Hydro_Gauge";
    public static final String GENERATOR = "Hydro_Generator";
    public static final String WIRE = "Hydro_Wire";
    public static final String CABLE = "Hydro_Cable";
    public static final String SPLITTER = "Hydro_Cable_Splitter";
    public static final String RESISTOR = "Hydro_Resistor";
    public static final String BULB = "Hydro_Bulb";
    public static final String BATTERY = "Hydro_Battery";
    public static final String VOLTAGE_SOURCE = "Hydro_Voltage_Source";
    public static final String CURRENT_SOURCE = "Hydro_Current_Source";
    public static final String RECTIFIER = "Hydro_Rectifier";
    public static final String BREAKER = "Hydro_Breaker";
    public static final String RCD = "Hydro_Rcd";
    public static final String SWITCH = "Hydro_Switch";
    public static final String GROUND = "Hydro_Ground";
    public static final String VAT = "Hydro_Vat_Small";
    public static final String RESERVOIR = "Hydro_Reservoir";
    public static final String FLOW_SOURCE = "Hydro_Flow_Source";
    public static final String CHECK_VALVE = "Hydro_Check_Valve";
    public static final String ELECTRIC_PUMP = "Hydro_Electric_Pump";
    public static final String FLOAT_SWITCH = "Hydro_Float_Switch";
    public static final String SIREN = "Hydro_Siren";
    public static final String TESLA_COIL = "Hydro_Tesla_Coil";
    public static final String DIODE = "Hydro_Diode";
    public static final String FUSE = "Hydro_Fuse";
    public static final String RELAY = "Hydro_Relay";
    public static final String CAPACITOR = "Hydro_Capacitor";
    public static final String SOLAR_PANEL = "Hydro_Solar_Panel";
    public static final String THERMAL_GENERATOR = "Hydro_Thermal_Generator";
    public static final String WIND_TURBINE = "Hydro_Wind_Turbine";
    public static final String WATER_WHEEL = "Hydro_Water_Wheel";
    public static final String HAND_CRANK = "Hydro_Hand_Crank";
    public static final String COMBUSTION_GENERATOR = "Hydro_Combustion_Generator";
    public static final String AC_VOLTAGE_SOURCE = "Hydro_Ac_Voltage_Source";
    public static final String AC_CURRENT_SOURCE = "Hydro_Ac_Current_Source";
    public static final String TRANSFORMER = "Hydro_Transformer";
    public static final String INVERTER = "Hydro_Inverter";

    /** Kinds of the redesign. Variants (tiers, metals, colours) have ids of their own and share a kind. */
    public static final String OSCILLOSCOPE = "Hydro_Oscilloscope";
    public static final String DISTRIBUTOR = "Hydro_Distributor";
    public static final String POLE = "Hydro_Pole_Small";
    /** Cables with more phases: kind Cable with the parameter phases = 2 or 3. */
    public static final String CABLE_2P = "Hydro_Cable_2P";
    public static final String CABLE_3P = "Hydro_Cable_3P";
    /** Water turbine tiers (kind Generator); the small one is {@link #GENERATOR}. */
    public static final String GENERATOR_MEDIUM = "Hydro_Generator_Medium";
    public static final String GENERATOR_LARGE = "Hydro_Generator_Large";
    /** A torn pipe has the id of the whole one with this ending, the same shapes, and the parameter ruptured = 1. */
    public static final String RUPTURED = "_Ruptured";

    // ------------------------------------------------------------------ items
    /** Handheld reels: use on a pole, then on the next one, to hang a line (1 phase + N, or 3 phases + N). */
    public static final String LINE_REEL = "Hydro_Line_Reel";
    public static final String LINE_REEL_3P = "Hydro_Line_Reel_3P";
    /** Handheld multimeter; its Secondary interaction is {@link #PROBE}. */
    public static final String MULTIMETER = "Hydro_Multimeter";
    /** Handheld tools; their Secondary interactions are {@link #WRENCH_USE}, {@link #CUT} and {@link #ANALYZE}. */
    public static final String WRENCH = "Hydro_Wrench";
    public static final String WIRE_CUTTERS = "Hydro_Wire_Cutters";
    public static final String ANALYZER = "Hydro_Analyzer";
    /** Hand armour: no shock while worn. */
    public static final String RUBBER_GLOVES = "Hydro_Rubber_Gloves";

    // ------------------------------------------------------------------ components, resources, interactions
    /** The ChunkStore component on every block of ours: {"Kind": "...", "Params": {...}} under BlockType.BlockEntity.Components. */
    public static final String COMPONENT = "Hydro_Block";
    /** The EntityStore resource holding the saved networks of a world. */
    public static final String RESOURCE = "Hydro_Grid";
    /**
     * Root interaction for using any of our blocks (Interactions.Use in the block's item JSON):
     * cycles looks, reads gauges, touches wires.
     */
    public static final String USE = "Hydro_Use";
    /** Root interaction of the multimeter (its Secondary). */
    public static final String PROBE = "Hydro_Probe";
    /** Root interactions of the wrench (turn or, sneaking, take up a device), cutters (cut a wire or cable) and analyzer. */
    public static final String WRENCH_USE = "Hydro_Wrench_Use";
    public static final String CUT = "Hydro_Cut";
    public static final String ANALYZE = "Hydro_Analyze";
    /** Root interaction of the line reels (their Secondary). */
    public static final String HANG_LINE = "Hydro_Hang_Line";
    /** The beam a line is drawn with (Server/Entity/Beams/<id>.json). */
    public static final String LINE_BEAM = "Hydro_Line";
    /** Particle systems of leaks, by level, and of a pipe tearing open (Server/Particles/Hydrodynamics/<id>.particlesystem). */
    public static final String LEAK_DRIP = "Hydro_Leak_Drip";
    public static final String LEAK_SPRAY = "Hydro_Leak_Spray";
    public static final String LEAK_POUR = "Hydro_Leak_Pour";
    public static final String RUPTURE_BURST = "Hydro_Rupture_Burst";
    /** The debug command: /hydro inspect, /hydro stats. */
    public static final String COMMAND = "hydro";

    // ------------------------------------------------------------------ sound events (Server/Audio/SoundEvents/Hydrodynamics/<id>.json)
    /** Loops, used as AmbientSoundEventId of looks. */
    public static final String SFX_GENERATOR_SLOW = "SFX_Hydro_Generator_Slow_Loop";
    public static final String SFX_GENERATOR_NORMAL = "SFX_Hydro_Generator_Normal_Loop";
    public static final String SFX_GENERATOR_FAST = "SFX_Hydro_Generator_Fast_Loop";
    public static final String SFX_PUMP = "SFX_Hydro_Pump_Loop";
    public static final String SFX_BUZZ = "SFX_Hydro_Electric_Buzz_Loop";
    public static final String SFX_SIREN = "SFX_Hydro_Siren_Loop";
    public static final String SFX_WIND_TURBINE = "SFX_Hydro_Wind_Turbine_Loop";
    public static final String SFX_WATER_WHEEL = "SFX_Hydro_Water_Wheel_Loop";
    public static final String SFX_ENGINE = "SFX_Hydro_Engine_Loop";
    public static final String SFX_TESLA = "SFX_Hydro_Tesla_Loop";
    public static final String SFX_CRANK = "SFX_Hydro_Crank_Loop";
    public static final String SFX_WATER_LOW = "SFX_Hydro_Water_Flow_Low_Loop";
    public static final String SFX_WATER_HIGH = "SFX_Hydro_Water_Flow_High_Loop";
    /** One-shots. */
    public static final String SFX_ZAP = "SFX_Hydro_Zap";
    public static final String SFX_BURNOUT = "SFX_Hydro_Burnout";
    public static final String SFX_BURST = "SFX_Hydro_Burst";
    public static final String SFX_LEAK = "SFX_Hydro_Leak_Loop";
    public static final String SFX_CREAK = "SFX_Hydro_Pipe_Creak";
    public static final String SFX_VALVE = "SFX_Hydro_Valve_Turn";
    public static final String SFX_CLICK = "SFX_Hydro_Switch_Click";
    public static final String SFX_TRIP = "SFX_Hydro_Breaker_Trip";
    public static final String SFX_WRENCH = "SFX_Hydro_Wrench";
    public static final String SFX_CUT = "SFX_Hydro_Cut";
    public static final String SFX_REFUEL = "SFX_Hydro_Refuel";
    public static final String SFX_PROBE = "SFX_Hydro_Multimeter_Beep";
}
