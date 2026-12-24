package com.karolex.hydrodynamics.grid.sim;

import com.karolex.hydrodynamics.grid.api.ElementSpec;

/** The element of each kind. */
final class Parts {
    private Parts() {
    }

    static Part create(ElementSpec s) {
        return switch (s.kind()) {
            case PIPE, GAUGE -> new WaterParts.Pipe(s);
            case PIPE_COLUMN -> new WaterParts.Column(s);
            case PIPE_JUNCTION -> new WaterParts.PipeJunction(s);
            case TANK -> new WaterParts.Tank(s);
            case VALVE -> new WaterParts.Valve(s);
            case PUMP -> new WaterParts.Pump(s);
            case SPRING -> new WaterParts.Spring(s);
            case DRAIN -> new WaterParts.Drain(s);
            case GENERATOR -> new WaterParts.Generator(s);
            case WIRE, CABLE -> new ElectricParts.Wire(s);
            case WIRE_JUNCTION, CABLE_JUNCTION -> new ElectricParts.Junction(s);
            case SPLITTER -> new ElectricParts.Splitter(s);
            case RESISTOR, BULB -> new ElectricParts.Load(s);
            case BATTERY -> new ElectricParts.Battery(s);
            case VOLTAGE_SOURCE -> new ElectricParts.VoltageSource(s);
            case CURRENT_SOURCE -> new ElectricParts.CurrentSource(s);
            case RECTIFIER -> new ElectricParts.Rectifier(s);
            case BREAKER, SWITCH -> new ElectricParts.Contact(s);
            case RCD -> new ElectricParts.Rcd(s);
            case GROUND -> new ElectricParts.Ground(s);
        };
    }
}
