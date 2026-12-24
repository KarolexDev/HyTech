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

    // ------------------------------------------------------------------ items
    /** Handheld multimeter; its Secondary interaction is {@link #PROBE}. */
    public static final String MULTIMETER = "Hydro_Multimeter";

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
    /** The debug command: /hydro inspect, /hydro stats. */
    public static final String COMMAND = "hydro";

    // ------------------------------------------------------------------ sound events (Server/Audio/SoundEvents/Hydrodynamics/<id>.json)
    /** Loops, used as AmbientSoundEventId of looks. */
    public static final String SFX_GENERATOR_SLOW = "SFX_Hydro_Generator_Slow_Loop";
    public static final String SFX_GENERATOR_NORMAL = "SFX_Hydro_Generator_Normal_Loop";
    public static final String SFX_GENERATOR_FAST = "SFX_Hydro_Generator_Fast_Loop";
    public static final String SFX_PUMP = "SFX_Hydro_Pump_Loop";
    public static final String SFX_BUZZ = "SFX_Hydro_Electric_Buzz_Loop";
    public static final String SFX_WATER_LOW = "SFX_Hydro_Water_Flow_Low_Loop";
    public static final String SFX_WATER_HIGH = "SFX_Hydro_Water_Flow_High_Loop";
    /** One-shots. */
    public static final String SFX_ZAP = "SFX_Hydro_Zap";
    public static final String SFX_BURNOUT = "SFX_Hydro_Burnout";
    public static final String SFX_BURST = "SFX_Hydro_Burst";
    public static final String SFX_VALVE = "SFX_Hydro_Valve_Turn";
    public static final String SFX_CLICK = "SFX_Hydro_Switch_Click";
    public static final String SFX_TRIP = "SFX_Hydro_Breaker_Trip";
    public static final String SFX_PROBE = "SFX_Hydro_Multimeter_Beep";
}
