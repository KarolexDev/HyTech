package com.karolex.hytech.grid.sim;

import com.karolex.hytech.grid.api.ElementSpec;

/** The element of each kind. */
final class Parts {
    private Parts() {
    }

    static Part create(ElementSpec s) {
        return switch (s.kind()) {
            case PIPE, GAUGE -> new WaterParts.Pipe(s);
            case PIPE_COLUMN -> new WaterParts.Column(s);
            case PIPE_JUNCTION -> new WaterParts.PipeJunction(s);
            case TANK, VAT -> new WaterParts.Tank(s);
            case VALVE -> new WaterParts.Valve(s);
            case PUMP -> new WaterParts.Pump(s);
            case SPRING, PRESSURE_SOURCE -> new WaterParts.Spring(s);
            case DRAIN -> new WaterParts.Drain(s);
            case GENERATOR -> new WaterParts.Generator(s);
            case RESERVOIR -> new WaterParts.Reservoir(s);
            case FLOW_SOURCE -> new WaterParts.FlowSource(s);
            case CHECK_VALVE -> new WaterParts.CheckValve(s);
            case ELECTRIC_PUMP -> new WaterParts.ElectricPump(s);
            case WIRE, CABLE -> new ElectricParts.Wire(s);
            case WIRE_JUNCTION, CABLE_JUNCTION -> new ElectricParts.Junction(s);
            case SPLITTER -> new ElectricParts.Splitter(s);
            case RESISTOR, BULB, SIREN, TESLA_COIL -> new ElectricParts.Load(s);
            case BATTERY -> new ElectricParts.Battery(s);
            case VOLTAGE_SOURCE, AC_VOLTAGE_SOURCE -> new ElectricParts.VoltageSource(s);
            case CURRENT_SOURCE, AC_CURRENT_SOURCE -> new ElectricParts.CurrentSource(s);
            case RECTIFIER -> new ElectricParts.Rectifier(s);
            case BREAKER, SWITCH, FUSE -> new ElectricParts.Contact(s);
            case DIODE -> new ElectricParts.Diode(s);
            case RELAY -> new ElectricParts.Relay(s);
            case FLOAT_SWITCH -> new ElectricParts.FloatSwitch(s);
            case CAPACITOR -> new ElectricParts.Capacitor(s);
            case SOLAR_PANEL, THERMAL_GENERATOR, WIND_TURBINE, WATER_WHEEL, HAND_CRANK, COMBUSTION_GENERATOR ->
                    new ElectricParts.Driven(s);
            case TRANSFORMER -> new ElectricParts.Transformer(s);
            case INVERTER -> new ElectricParts.Inverter(s);
            case RCD -> new ElectricParts.Rcd(s);
            case GROUND -> new ElectricParts.Ground(s);
            case DISTRIBUTOR -> new ElectricParts.Distributor(s);
            case POLE, WALL_SWITCH, INSTRUMENT, WATER_INSTRUMENT -> new ElectricParts.Pole(s);
            case OSCILLOSCOPE -> new ElectricParts.Oscilloscope(s);
            case LINE -> new ElectricParts.Line(s);
            case BOILER -> new WaterParts.Boiler(s);
            case METER -> new ElectricParts.Probe(s);
        };
    }
}
