package com.karolex.hytech.grid.api;

/**
 * Asset and registry ids shared by the Java code and the asset pack. A block id is also its item
 * id (Server/Item/Items/&lt;id&gt;.json), its name key (server.items.&lt;id&gt;.name in
 * Server/Languages/en-US/server.lang) and its icon (Icons/ItemsGenerated/&lt;id&gt;.png).
 */
public final class Ids {
    private Ids() {
    }

    // ------------------------------------------------------------------ blocks
    public static final String PIPE = "HyTech_Pipe";
    public static final String TANK = "HyTech_Tank";
    public static final String VALVE = "HyTech_Valve";
    public static final String PUMP = "HyTech_Pump";
    public static final String SPRING = "HyTech_Spring";
    public static final String DRAIN = "HyTech_Drain";
    public static final String GAUGE = "HyTech_Gauge";
    public static final String GENERATOR = "HyTech_Generator";
    public static final String WIRE = "HyTech_Wire";
    public static final String CABLE = "HyTech_Cable";
    public static final String SPLITTER = "HyTech_Cable_Splitter";
    public static final String RESISTOR = "HyTech_Resistor";
    public static final String BULB = "HyTech_Bulb";
    public static final String BATTERY = "HyTech_Battery";
    public static final String VOLTAGE_SOURCE = "HyTech_Voltage_Source";
    public static final String CURRENT_SOURCE = "HyTech_Current_Source";
    public static final String RECTIFIER = "HyTech_Rectifier";
    public static final String BREAKER = "HyTech_Breaker";
    public static final String RCD = "HyTech_Rcd";
    public static final String SWITCH = "HyTech_Switch";
    public static final String GROUND = "HyTech_Ground";
    public static final String VAT = "HyTech_Vat_Small";
    public static final String RESERVOIR = "HyTech_Reservoir";
    public static final String FLOW_SOURCE = "HyTech_Flow_Source";
    public static final String CHECK_VALVE = "HyTech_Check_Valve";
    public static final String ELECTRIC_PUMP = "HyTech_Electric_Pump";
    public static final String FLOAT_SWITCH = "HyTech_Float_Switch";
    public static final String SIREN = "HyTech_Siren";
    public static final String TESLA_COIL = "HyTech_Tesla_Coil";
    public static final String DIODE = "HyTech_Diode";
    public static final String FUSE = "HyTech_Fuse";
    public static final String RELAY = "HyTech_Relay";
    public static final String CAPACITOR = "HyTech_Capacitor";
    public static final String SOLAR_PANEL = "HyTech_Solar_Panel";
    public static final String THERMAL_GENERATOR = "HyTech_Thermal_Generator";
    public static final String WIND_TURBINE = "HyTech_Wind_Turbine";
    public static final String WATER_WHEEL = "HyTech_Water_Wheel";
    public static final String HAND_CRANK = "HyTech_Hand_Crank";
    public static final String COMBUSTION_GENERATOR = "HyTech_Combustion_Generator";
    public static final String AC_VOLTAGE_SOURCE = "HyTech_Ac_Voltage_Source";
    public static final String AC_CURRENT_SOURCE = "HyTech_Ac_Current_Source";
    public static final String TRANSFORMER = "HyTech_Transformer";
    public static final String INVERTER = "HyTech_Inverter";

    /** Kinds of the redesign. Variants (tiers, metals, colours) have ids of their own and share a kind. */
    public static final String OSCILLOSCOPE = "HyTech_Oscilloscope";
    public static final String DISTRIBUTOR = "HyTech_Distributor";
    public static final String POLE = "HyTech_Pole_Small";
    /** Cables with more phases: kind Cable with the parameter phases = 2 or 3. */
    public static final String CABLE_2P = "HyTech_Cable_2P";
    public static final String CABLE_3P = "HyTech_Cable_3P";
    /** Water turbine tiers (kind Generator); the small one is {@link #GENERATOR}. */
    public static final String GENERATOR_MEDIUM = "HyTech_Generator_Medium";
    public static final String GENERATOR_LARGE = "HyTech_Generator_Large";
    /** A torn pipe has the id of the whole one with this ending, the same shapes, and the parameter ruptured = 1. */
    public static final String RUPTURED = "_Ruptured";

    // ------------------------------------------------------------------ items
    /** Handheld reels: use on a pole, then on the next one, to hang a line (1 phase + N, or 3 phases + N). */
    public static final String LINE_REEL = "HyTech_Line_Reel";
    public static final String LINE_REEL_3P = "HyTech_Line_Reel_3P";
    /** Handheld multimeter; its Secondary interaction is {@link #PROBE}. */
    public static final String MULTIMETER = "HyTech_Multimeter";
    /** Handheld tools; their Secondary interactions are {@link #WRENCH_USE}, {@link #CUT} and {@link #ANALYZE}. */
    public static final String WRENCH = "HyTech_Wrench";
    public static final String WIRE_CUTTERS = "HyTech_Wire_Cutters";
    public static final String ANALYZER = "HyTech_Analyzer";
    /** Hand armour: no shock while worn. */
    public static final String RUBBER_GLOVES = "HyTech_Rubber_Gloves";

    // ------------------------------------------------------------------ components, resources, interactions
    /** The ChunkStore component on every block of ours: {"Kind": "...", "Params": {...}} under BlockType.BlockEntity.Components. */
    public static final String COMPONENT = "HyTech_Block";
    /** The EntityStore resource holding the saved networks of a world. */
    public static final String RESOURCE = "HyTech_Grid";
    /**
     * Root interaction for using any of our blocks (Interactions.Use in the block's item JSON):
     * cycles looks, reads gauges, touches wires.
     */
    public static final String USE = "HyTech_Use";
    /** Root interaction of the multimeter (its Secondary). */
    public static final String PROBE = "HyTech_Probe";
    /** Root interactions of the wrench (turn or, sneaking, take up a device), cutters (cut a wire or cable) and analyzer. */
    public static final String WRENCH_USE = "HyTech_Wrench_Use";
    public static final String CUT = "HyTech_Cut";
    public static final String ANALYZE = "HyTech_Analyze";
    /** Root interaction of the line reels (their Secondary). */
    public static final String HANG_LINE = "HyTech_Hang_Line";
    /** The beam a line is drawn with (Server/Entity/Beams/<id>.json). */
    public static final String LINE_BEAM = "HyTech_Line";
    /** Particle systems of leaks, by level, and of a pipe tearing open (Server/Particles/HyTech/<id>.particlesystem). */
    public static final String LEAK_DRIP = "HyTech_Leak_Drip";
    public static final String LEAK_SPRAY = "HyTech_Leak_Spray";
    public static final String LEAK_POUR = "HyTech_Leak_Pour";
    public static final String RUPTURE_BURST = "HyTech_Rupture_Burst";
    /** The debug command: /hytech inspect, /hytech stats. */
    public static final String COMMAND = "hytech";

    // ------------------------------------------------------------------ sound events (Server/Audio/SoundEvents/HyTech/<id>.json)
    /** Loops, used as AmbientSoundEventId of looks. */
    public static final String SFX_GENERATOR_SLOW = "SFX_HyTech_Generator_Slow_Loop";
    public static final String SFX_GENERATOR_NORMAL = "SFX_HyTech_Generator_Normal_Loop";
    public static final String SFX_GENERATOR_FAST = "SFX_HyTech_Generator_Fast_Loop";
    public static final String SFX_PUMP = "SFX_HyTech_Pump_Loop";
    public static final String SFX_BUZZ = "SFX_HyTech_Electric_Buzz_Loop";
    public static final String SFX_SIREN = "SFX_HyTech_Siren_Loop";
    public static final String SFX_WIND_TURBINE = "SFX_HyTech_Wind_Turbine_Loop";
    public static final String SFX_WATER_WHEEL = "SFX_HyTech_Water_Wheel_Loop";
    public static final String SFX_ENGINE = "SFX_HyTech_Engine_Loop";
    public static final String SFX_TESLA = "SFX_HyTech_Tesla_Loop";
    public static final String SFX_CRANK = "SFX_HyTech_Crank_Loop";
    public static final String SFX_WATER_LOW = "SFX_HyTech_Water_Flow_Low_Loop";
    public static final String SFX_WATER_HIGH = "SFX_HyTech_Water_Flow_High_Loop";
    /** One-shots. */
    public static final String SFX_ZAP = "SFX_HyTech_Zap";
    public static final String SFX_BURNOUT = "SFX_HyTech_Burnout";
    public static final String SFX_BURST = "SFX_HyTech_Burst";
    public static final String SFX_LEAK = "SFX_HyTech_Leak";
    public static final String SFX_CREAK = "SFX_HyTech_Pipe_Creak";
    public static final String SFX_VALVE = "SFX_HyTech_Valve_Turn";
    public static final String SFX_CLICK = "SFX_HyTech_Switch_Click";
    public static final String SFX_TRIP = "SFX_HyTech_Breaker_Trip";
    public static final String SFX_WRENCH = "SFX_HyTech_Wrench";
    public static final String SFX_CUT = "SFX_HyTech_Cut";
    public static final String SFX_REFUEL = "SFX_HyTech_Refuel";
    public static final String SFX_PROBE = "SFX_HyTech_Multimeter_Beep";
}
