package com.karolex.hytech.grid.world;

import static com.karolex.hytech.grid.world.MemoryView.p;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.ElementSpec;
import com.karolex.hytech.grid.api.EngineStats;
import com.karolex.hytech.grid.api.Link;
import com.karolex.hytech.grid.api.Reading;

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
    }

    private static ElementSpec cable(int phases) {
        BlockGraph g = new BlockGraph(new MemoryView().open(ElementKind.CABLE, p(0, 0, 0)).params(p(0, 0, 0), Map.of("phases", (double) phases)));
        g.place(p(0, 0, 0));
        return g.elementAt(p(0, 0, 0));
    }

    @Test
    void cablesShowEveryConductorByColour() {
        double h = 230 * Math.sqrt(3) / 2;
        Reading r = new Reading(1, ElementKind.CABLE, 0, new double[]{230, -115, -115, 0, 230, -115, -115, 0},
                new double[]{2, -1, -1, 0, -2, 1, 1, 0}, Map.of("ac", 1.0, "frequency", 50.0), false,
                new double[]{0, -h, h, 0, 0, -h, h, 0}, new double[8]);
        assertEquals("red/L1 ~230 V at 0\u00b0, 2.00 A at 0\u00b0; yellow/L2 ~230 V at -120\u00b0, 1.00 A at 180\u00b0; "
                + "green/L3 ~230 V at 120\u00b0, 1.00 A at 180\u00b0; blue/N ~0 V, 0 A, 50.0 Hz", Readouts.probe(cable(3), r, 0, 0));
        assertTrue(Readouts.reading(cable(3), r).startsWith("Cable: red/L1 ~230 V"));
        Reading dc = new Reading(1, ElementKind.CABLE, 0, new double[]{12, -12, 12, -12}, new double[]{1, -1, -1, 1}, Map.of(), false);
        assertEquals("Cable: red/plus 12.0 V, 1.00 A; blue/minus -12.0 V, 1.00 A", Readouts.reading(cable(1), dc));
        assertEquals("180\u00b0", Readouts.degrees(-Math.PI));
        assertEquals("-179\u00b0", Readouts.degrees(Math.toRadians(181)));
    }

    @Test
    void splittersNameTheirSides() {
        ElementSpec s = spec(ElementKind.SPLITTER);
        Reading r = new Reading(1, ElementKind.SPLITTER, 0, new double[]{12, 0, 12, 0}, new double[]{1, -1, -1, 1}, Map.of(), false);
        assertEquals("Splitter: north red/plus 12.0 V, 1.00 A; south blue/minus 0 V, 1.00 A", Readouts.reading(s, r));
        ElementSpec d = spec(ElementKind.DISTRIBUTOR);
        int n = d.ports().size();
        String text = Readouts.reading(d, new Reading(1, ElementKind.DISTRIBUTOR, 0, new double[n], new double[n], Map.of(), false));
        assertEquals("Distributor: north red/L1 0 V, 0 A; up yellow/L2 0 V, 0 A; south green/L3 0 V, 0 A; each with blue/N", text);
        assertEquals("phase L2 (yellow)", Readouts.phases(2, 1, 3));
        assertEquals("phases L3 (green) and L1 (red)", Readouts.phases(3, 2, 3));
    }

    @Test
    void theCableOfATwoPoleDeviceCountsToo() {
        // the wires are idle, the cable on the back carries the current
        ElementSpec bulb = spec(ElementKind.BULB);
        Reading r = new Reading(1, ElementKind.BULB, 0, new double[]{12, 0, 12, 0}, new double[]{0, 0, 1.2, -1.2}, Map.of(), false);
        assertEquals("12.0 V, 1.20 A", Readouts.probe(bulb, r, 0, 5));
        assertEquals("red/plus 12.0 V, 1.20 A; blue/minus 0 V, 1.20 A", Readouts.probe(bulb, r, 2, 5));
        r = new Reading(1, ElementKind.BULB, 0, new double[]{12, 0, 12, 0}, new double[]{0.5, -0.5, 1.2, -1.2}, Map.of(), false);
        assertEquals("12.0 V, 1.70 A", Readouts.probe(bulb, r, 0, 5), "both feed the terminal");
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
    void useDecisions() {
        assertEquals(Dispatch.Use.CYCLE, Dispatch.use(ElementKind.VALVE));
        assertEquals(Dispatch.Use.CYCLE, Dispatch.use(ElementKind.BREAKER));
        assertEquals(Dispatch.Use.GAUGE, Dispatch.use(ElementKind.GAUGE));
        assertEquals(Dispatch.Use.TOUCH, Dispatch.use(ElementKind.WIRE));
        assertEquals(Dispatch.Use.TOUCH, Dispatch.use(ElementKind.WIRE_JUNCTION));
        assertEquals(Dispatch.Use.TANK, Dispatch.use(ElementKind.TANK));
        assertEquals(Dispatch.Use.READ, Dispatch.use(ElementKind.BULB));
        assertEquals(Dispatch.Use.READ, Dispatch.use(ElementKind.CABLE));
        assertEquals(Dispatch.Use.WINDOW, Dispatch.use(ElementKind.INSTRUMENT, false));
        assertEquals(Dispatch.Use.READ, Dispatch.use(ElementKind.WATER_INSTRUMENT, true));
        assertEquals(Dispatch.Use.SCOPE, Dispatch.use(ElementKind.OSCILLOSCOPE));
        for (boolean sneaking : new boolean[]{false, true}) assertEquals(Dispatch.Use.SCOPE, Dispatch.use(ElementKind.OSCILLOSCOPE, sneaking), "never its look");
        assertEquals("Line", Dispatch.lookName(ElementKind.OSCILLOSCOPE, null), "one placed before it had looks");
        assertEquals("default", Dispatch.stateName(ElementKind.OSCILLOSCOPE, "Line"));

        assertEquals("default", Dispatch.stateName(ElementKind.VALVE, "Open"));
        assertEquals("Half", Dispatch.stateName(ElementKind.VALVE, "Half"));
        assertEquals("Open", Dispatch.lookName(ElementKind.VALVE, "default"));
        assertEquals("Closed", Dispatch.lookName(ElementKind.VALVE, "Closed"));
        assertEquals("Half", Dispatch.lookName(ElementKind.VALVE, "HalfUp"));
        assertEquals("default", Dispatch.look(ElementKind.VALVE, null));

        // a valve goes from open to closed and back in single steps
        List<String> seen = new ArrayList<>();
        Dispatch.Step s = new Dispatch.Step("default", true);
        for (int i = 0; i < 9; i++) seen.add((s = Dispatch.step(ElementKind.VALVE, s.look(), s.up())).look());
        assertEquals(List.of("Q3", "Half", "Q1", "Closed", "Q1", "Half", "Q3", "Open", "Q3"), seen);
        for (ElementKind k : ElementKind.values()) {
            if (k.lookParam == null) continue;
            List<String> sorted = new ArrayList<>(k.looks);
            sorted.sort(java.util.Comparator.comparingDouble(k::lookValue));
            for (String look : k.looks)
                for (boolean up : new boolean[]{true, false}) {
                    Dispatch.Step next = Dispatch.step(k, look, up);
                    assertEquals(1, Math.abs(sorted.indexOf(next.look()) - sorted.indexOf(look)), k + " from " + look);
                    assertEquals(next.up(), sorted.indexOf(next.look()) > sorted.indexOf(look));
                }
        }
    }
}
