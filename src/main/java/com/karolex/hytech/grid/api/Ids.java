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
    public static final String PRESSURE_SOURCE = "HyTech_Pressure_Source";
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
    public static final String VOLTMETER = "HyTech_Voltmeter";
    public static final String PRESSURE_GAUGE = "HyTech_Pressure_Gauge";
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

    /** Boiler, and the switch and button for the side of a block with a wire inside. */
    public static final String BOILER = "HyTech_Boiler";
    public static final String WALL_SWITCH = "HyTech_Wall_Switch";
    public static final String WALL_BUTTON = "HyTech_Wall_Button";
    /** Pipe sizes: the parameter size = 0 (thin), 1 (medium, default), 2 (large). The medium ones are {@link #PIPE} and its metals. */
    public static final String PIPE_THIN = "HyTech_Pipe_Thin";
    public static final String PIPE_LARGE = "HyTech_Pipe_Large";

    // ------------------------------------------------------------------ items
    /** Fuel for the combustion generator (a prototype). */
    public static final String GASOLINE = "HyTech_Gasoline_Canister";
    /** Handheld reel: use on a pole, then on the next one, to hang a line. */
    public static final String LINE_REEL = "HyTech_Line_Reel";
    /** Handheld multimeter; its Primary and Secondary interaction is {@link #PROBE}. Its states are the dial's positions. */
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
    /** Root interaction of the multimeter (Primary: black pin, Secondary: red pin), and the interaction that follows where no block is hit. */
    public static final String PROBE = "HyTech_Probe";
    public static final String PROBE_AIR = "HyTech_Probe_Air";
    /** Root interactions of the wrench (turn or, sneaking, take up a device), cutters (cut a wire or cable) and analyzer. */
    public static final String WRENCH_USE = "HyTech_Wrench_Use";
    public static final String CUT = "HyTech_Cut";
    public static final String ANALYZE = "HyTech_Analyze";
    /** Root interaction of the line reel (its Secondary). */
    /** A right click on a wire or cable with a full block in the hand: the block goes around it. */
    public static final String EMBED = "HyTech_Embed";
    /** The use key on any block with a wire or cable in the hand: the wire goes into that block. */
    public static final String INSERT = "HyTech_Insert";
    public static final String HANG_LINE = "HyTech_Hang_Line";
    /** The beam a line is drawn with (Server/Entity/Beams/<id>.json). */
    public static final String LINE_BEAM = "HyTech_Line";
    /** The beams of the multimeter's leads and the models of its pins; the effects that put a sign on its display begin with {@link #METER_SIGN}. */
    public static final String LEAD_BLACK = "HyTech_Lead_Black", LEAD_RED = "HyTech_Lead_Red";
    public static final String PIN_BLACK = "HyTech_Meter_Pin_Black", PIN_RED = "HyTech_Meter_Pin_Red";
    public static final String METER_SIGN = "HyTech_Meter_";
    /** The beam the bars of its digits are drawn with, and the model of a display on its own. */
    public static final String METER_INK = "HyTech_Ink";
    public static final String METER_SCREEN = "HyTech_Screen";
    /** Particle systems of leaks, by level, and of a pipe tearing open (Server/Particles/HyTech/<id>.particlesystem). */
    public static final String LEAK_DRIP = "HyTech_Leak_Drip";
    public static final String LEAK_SPRAY = "HyTech_Leak_Spray";
    public static final String LEAK_POUR = "HyTech_Leak_Pour";
    public static final String RUPTURE_BURST = "HyTech_Rupture_Burst";
    /** The debug command: /hytech inspect, /hytech stats. */
    public static final String COMMAND = "hytech";

    // ------------------------------------------------------------------ sound events (Server/Audio/SoundEvents/HyTech/<id>.json)
    /** Loops, used as AmbientSoundEventId of looks. */
    public static final String SFX_PUMP = "SFX_HyTech_Pump_Loop";
    public static final String SFX_BUZZ = "SFX_HyTech_Electric_Buzz_Loop";
    public static final String SFX_SIREN = "SFX_HyTech_Siren_Loop";
    public static final String SFX_WIND_TURBINE = "SFX_HyTech_Wind_Turbine_Loop";
    public static final String SFX_WATER_WHEEL = "SFX_HyTech_Water_Wheel_Loop";
    public static final String SFX_TESLA = "SFX_HyTech_Tesla_Loop";
    public static final String SFX_CRANK = "SFX_HyTech_Crank_Loop";
    public static final String SFX_WATER_LOW = "SFX_HyTech_Water_Flow_Low_Loop";
    public static final String SFX_WATER_HIGH = "SFX_HyTech_Water_Flow_High_Loop";
    /** The hums of generators, by size, and of an engine: each is a family of events, one per pitch step ("_00" .. "_24"), played by entities. */
    public static final String SFX_HUM_SMALL = "SFX_HyTech_Hum_Small";
    public static final String SFX_HUM_MEDIUM = "SFX_HyTech_Hum_Medium";
    public static final String SFX_HUM_LARGE = "SFX_HyTech_Hum_Large";
    public static final String SFX_HUM_ENGINE = "SFX_HyTech_Hum_Engine";
    /** The buzz near high voltage, played by entities. */
    public static final String SFX_TRANSFORMER = "SFX_HyTech_Transformer_Loop";
    public static final String SFX_HIGH_VOLTAGE = "SFX_HyTech_High_Voltage_Loop";
    /** One-shots; SFX_CLICK is one step of a dial. */
    public static final String SFX_ZAP = "SFX_HyTech_Zap";
    public static final String SFX_BURNOUT = "SFX_HyTech_Burnout";
    public static final String SFX_BURST = "SFX_HyTech_Burst";
    public static final String SFX_LEAK = "SFX_HyTech_Leak";
    public static final String SFX_CREAK = "SFX_HyTech_Pipe_Creak";
    public static final String SFX_VALVE = "SFX_HyTech_Valve_Turn";
    public static final String SFX_CLICK = "SFX_HyTech_Switch_Click";
    public static final String SFX_SWITCH_ON = "SFX_HyTech_Switch_On";
    public static final String SFX_SWITCH_OFF = "SFX_HyTech_Switch_Off";
    public static final String SFX_BUTTON_ON = "SFX_HyTech_Button_On";
    public static final String SFX_BUTTON_OFF = "SFX_HyTech_Button_Off";
    public static final String SFX_BREAKER_ON = "SFX_HyTech_Breaker_On";
    public static final String SFX_BREAKER_OFF = "SFX_HyTech_Breaker_Off";
    public static final String SFX_TRIP = "SFX_HyTech_Breaker_Trip";
    public static final String SFX_WRENCH = "SFX_HyTech_Wrench";
    public static final String SFX_CUT = "SFX_HyTech_Cut";
    public static final String SFX_REFUEL = "SFX_HyTech_Refuel";
    public static final String SFX_PROBE = "SFX_HyTech_Multimeter_Beep";
}
