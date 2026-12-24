package com.karolex.hydrodynamics.grid.world;

import static com.karolex.hydrodynamics.grid.world.MemoryView.p;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.karolex.hydrodynamics.grid.api.Domain;
import com.karolex.hydrodynamics.grid.api.ElementKind;
import com.karolex.hydrodynamics.grid.api.ElementSpec;
import com.karolex.hydrodynamics.grid.api.EngineStats;
import com.karolex.hydrodynamics.grid.api.Link;
import com.karolex.hydrodynamics.grid.api.Reading;

class ReadoutsTest {
    @Test
    void numbersHaveAboutThreeDigits() {
        assertEquals("1234", Readouts.num(1234.4));
        assertEquals("120", Readouts.num(120));
        assertEquals("23.4", Readouts.num(23.44));
        assertEquals("1.25", Readouts.num(1.249));
        assertEquals("0.12", Readouts.num(0.12));
        assertEquals("0.012", Readouts.num(0.0123));
        assertEquals("0", Readouts.num(0));
        assertEquals("0", Readouts.num(-0.0001));
        assertEquals("-5.00", Readouts.num(-5));
        assertEquals("-", Readouts.num(Double.NaN));
    }

    @Test
    void shockText() {
        assertEquals("Zap! 120 V, 0.12 A", Readouts.shock(120, 0.12));
    }

    private static ElementSpec spec(ElementKind kind) {
        BlockGraph g = new BlockGraph(new MemoryView().device(kind, p(0, 5, 0), Orientation.NONE));
        g.place(p(0, 5, 0));
        return g.elementAt(p(0, 5, 0));
    }

    @Test
    void gaugeAndTank() {
        ElementSpec gauge = spec(ElementKind.GAUGE);
        Reading r = new Reading(1, ElementKind.GAUGE, 0, new double[]{8.0, 8.0}, new double[]{12.1, -12.1}, Map.of(), false);
        // head 8 m at the centre of row 5: 2.5 m of water
        assertEquals("Pressure 24.5 kPa, flow 12.1 L/s", Readouts.gauge(gauge, r));
        r = new Reading(1, ElementKind.GAUGE, 0, new double[]{8.0, 8.0}, new double[]{0, 0}, Map.of("pressure", 23.4), false);
        assertEquals("Pressure 23.4 kPa, flow 0 L/s", Readouts.gauge(gauge, r));
        Reading t = new Reading(2, ElementKind.TANK, 0, new double[0], new double[0], Map.of("level", 1.5, "volume", 1500.0), false);
        assertEquals("Tank: level 1.50 m, 1500 L", Readouts.tank(t));
    }

    @Test
    void probeShowsAc() {
        ElementSpec r = spec(ElementKind.RESISTOR);
        Reading dc = new Reading(1, ElementKind.RESISTOR, 0, new double[]{12, 0}, new double[]{1.2, -1.2}, Map.of(), false);
        assertEquals("12.0 V, 1.20 A", Readouts.probe(r, dc, 0, 5));
        Reading ac = new Reading(1, ElementKind.RESISTOR, 0, new double[]{230, 0}, new double[]{2.3, -2.3},
                Map.of("ac", 1.0, "frequency", 50.0), false);
        assertEquals("~230 V, 2.30 A, 50.0 Hz", Readouts.probe(r, ac, 0, 5));
        ElementSpec v = spec(ElementKind.VALVE);
        Reading w = new Reading(1, ElementKind.VALVE, 0, new double[]{7.5, 7.0}, new double[]{2, -2}, Map.of(), false);
        assertEquals("Head 7.50 m, 19.6 kPa, 2.00 L/s", Readouts.probe(v, w, 0, 5));
        assertEquals("Voltage 11.5 V (here 12.0 V, reference 0.50 V)", Readouts.probeDifference(Domain.ELECTRIC, 12, 0.5));
        assertEquals("Reference set: 3.00 m", Readouts.probeStored(Domain.WATER, 3));
    }

    @Test
    void nearestPortPrefersTheTouchedBlock() {
        MemoryView view = new MemoryView();
        for (int x = 0; x <= 5; x++) view.open(ElementKind.WIRE, p(x, 0, 0));
        BlockGraph g = new BlockGraph(view);
        g.rebuildAll(view.blocks.keySet());
        ElementSpec wire = g.elementAt(p(0, 0, 0));
        assertEquals(0, Readouts.nearestPort(wire, p(1, 0, 0)));
        assertEquals(1, Readouts.nearestPort(wire, p(4, 0, 0)));
    }

    @Test
    void readingsAndDebugText() {
        ElementSpec bulb = spec(ElementKind.BULB);
        Reading r = new Reading(1, ElementKind.BULB, 3, new double[]{120, 0}, new double[]{0.5, -0.5}, Map.of("power", 60.0), false);
        assertEquals("Bulb: 60.0 W", Readouts.reading(bulb, r));
        Reading burnt = new Reading(1, ElementKind.BULB, 3, new double[]{0, 0}, new double[]{0, 0}, Map.of(), true);
        assertEquals("Bulb: burnt out", Readouts.reading(bulb, burnt));

        List<String> lines = Readouts.inspect(bulb, List.of(new Link(bulb.id(), 1, 7, 0)), i -> false, r);
        assertTrue(lines.get(0).startsWith("Element 1: Bulb, 1 block(s)"));
        assertTrue(lines.get(1).endsWith("closed"), lines.get(1));
        assertTrue(lines.get(2).endsWith("linked to 7/0"), lines.get(2));
        assertTrue(lines.contains("  power = 60.0"));

        List<String> stats = Readouts.stats(new EngineStats(1, 0, 2, 1, 0, 5, 3, 4, 0.5, 0, "groups"), 3, 1, 0);
        assertEquals("Graph: 3 blocks, 1 elements, 0 links", stats.get(0));
        assertEquals(3, stats.size());
        assertEquals(1, Readouts.stats(null, 0, 0, 0).size());
    }

    @Test
    void useAndProbeDecisions() {
        assertEquals(Dispatch.Use.CYCLE, Dispatch.use(ElementKind.VALVE));
        assertEquals(Dispatch.Use.CYCLE, Dispatch.use(ElementKind.BREAKER));
        assertEquals(Dispatch.Use.GAUGE, Dispatch.use(ElementKind.GAUGE));
        assertEquals(Dispatch.Use.TOUCH, Dispatch.use(ElementKind.WIRE));
        assertEquals(Dispatch.Use.TOUCH, Dispatch.use(ElementKind.WIRE_JUNCTION));
        assertEquals(Dispatch.Use.TANK, Dispatch.use(ElementKind.TANK));
        assertEquals(Dispatch.Use.READ, Dispatch.use(ElementKind.BULB));
        assertEquals(Dispatch.Use.READ, Dispatch.use(ElementKind.CABLE));

        assertEquals("default", Dispatch.stateName(ElementKind.VALVE, "Open"));
        assertEquals("Half", Dispatch.stateName(ElementKind.VALVE, "Half"));
        assertEquals("Open", Dispatch.lookName(ElementKind.VALVE, "default"));
        assertEquals("Closed", Dispatch.lookName(ElementKind.VALVE, "Closed"));
        assertEquals("Half", ElementKind.VALVE.nextLook(Dispatch.lookName(ElementKind.VALVE, "default")));

        Dispatch.ProbeMemory m = new Dispatch.ProbeMemory();
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        assertEquals(Dispatch.Probe.MEASURE, m.step(a, false));
        assertEquals(Dispatch.Probe.STORE, m.step(a, true));
        m.store(a, new Dispatch.Reference(p(0, 0, 0), 1, 0, Domain.WATER, 3));
        assertEquals(Dispatch.Probe.DIFFERENCE, m.step(a, false));
        assertEquals(Dispatch.Probe.MEASURE, m.step(b, false));
        assertEquals(Dispatch.Probe.CLEAR, m.step(a, true));
        m.clear(a);
        assertEquals(Dispatch.Probe.MEASURE, m.step(a, false));
    }
}
