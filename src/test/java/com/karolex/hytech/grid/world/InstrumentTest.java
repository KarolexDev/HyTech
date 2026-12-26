package com.karolex.hytech.grid.world;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.ElementSpec;
import com.karolex.hytech.grid.api.GridQuery;
import com.karolex.hytech.grid.api.Link;
import com.karolex.hytech.grid.api.Reading;
import com.karolex.hytech.grid.sim.SimEngineFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The instruments of the measuring wall on real networks. Their backs look north, so each stands south of what it measures. */
class InstrumentTest {
    private final MemoryView view = new MemoryView();
    private final BlockGraph graph = new BlockGraph(view);
    private final GridCore core = new GridCore("instruments", graph, null, false, m -> { });

    @BeforeEach
    void start() {
        core.start(new SimEngineFactory(), a -> { });
    }

    @AfterEach
    void stop() {
        core.close();
    }

    private static BlockPos p(int x, int y, int z) {
        return new BlockPos(x, y, z);
    }

    private BlockPos put(ElementKind kind, BlockPos at, Object... params) {
        view.device(kind, at, Orientation.NONE);
        Map<String, Double> m = new java.util.HashMap<>();
        for (int i = 0; i < params.length; i += 2) m.put((String) params[i], ((Number) params[i + 1]).doubleValue());
        view.params(at, m);
        return at;
    }

    private void cable(BlockPos at, int phases) {
        view.open(ElementKind.CABLE, at).params(at, Map.of("phases", (double) phases));
    }

    private Reading query(ElementSpec spec) throws Exception {
        return core.query(new GridQuery.Element(spec.id())).get();
    }

    private Reading read(BlockPos at) throws Exception {
        ElementSpec spec = graph.elementAt(at), behind = null;
        List<Link> links = new ArrayList<>(graph.links(spec.id()));
        for (Link l : links) behind = graph.element(l.a() == spec.id() ? l.b() : l.a());
        return Instruments.values(spec, query(spec), links, behind, behind == null ? null : query(behind));
    }

    @Test
    void readsTheCableBehindIt() throws Exception {
        // 230 V AC, a cable of three blocks, a resistor of 100 Ohm (cables at their backs, north)
        put(ElementKind.AC_VOLTAGE_SOURCE, p(0, 0, 1));
        for (int x = 0; x <= 4; x++) cable(p(x, 0, 0), 1);
        put(ElementKind.RESISTOR, p(4, 0, 1), "maxPower", 1e6);
        view.look(p(4, 0, 1), "R100");
        BlockPos volts = put(ElementKind.INSTRUMENT, p(2, 0, 1)), count = put(ElementKind.INSTRUMENT, p(3, 0, 1), "shows", 6);
        core.update(view.blocks.keySet());
        core.setSetting(p(0, 0, 1), 230);
        Thread.sleep(300);
        Map<String, Double> v = read(volts).values();
        double amps = query(graph.elementAt(p(4, 0, 1))).values().get("current");
        assertEquals(2.3, amps, 0.1);
        assertEquals(230, v.get("volts"), 5);
        assertEquals(amps, v.get("current"), 1e-3, "all the current of the cable, though none flows through the instrument");
        assertEquals(v.get("volts") * v.get("current"), v.get("power"), 1e-3);
        assertEquals(1, v.get("cosphi"), 1e-6);
        assertEquals(50, v.get("frequency"), 1e-6);
        assertEquals(amps, read(count).values().get("current"), 1e-3);
        // the needle of a voltmeter stands where the reading says, in each of its ranges
        ElementSpec spec = graph.elementAt(volts);
        DialFace face = DialFace.of(com.google.gson.JsonParser.parseString(
                "{\"type\":\"NEEDLE\",\"model\":\"x\",\"at\":[0,0,0],\"side\":\"SOUTH\",\"key\":\"volts\",\"max\":50,\"param\":\"range\"}").getAsJsonObject());
        assertEquals(v.get("volts") / 500, face.part(spec, DialFace.value(spec, read(volts), "volts")), 1e-9);
        // the count of an energy meter is kept beside its range and saved with the graph
        core.setSetting(count, 1234.5);
        Map<String, Double> c = read(count).values();
        assertEquals(1234.5, c.get("energy"));
        assertEquals(5, c.get("digit0"), 1e-9, "tenths");
        assertEquals(1.2345, c.get("digit4"), 1e-9, "thousands");
        view.look(count, "X100");
        core.update(List.of(count));
        assertEquals(1234.5, graph.elementAt(count).param("set"));
        assertEquals(100, graph.elementAt(count).param("range"));
        assertEquals(1234.5, BlockGraph.read(graph.write(), view).elementAt(count).param("set"));
    }

    @Test
    void readsEachPhase() throws Exception {
        put(ElementKind.COMBUSTION_GENERATOR, p(0, 0, 0), "phases", 3, "volts", 230);
        for (int x = 1; x <= 4; x++) cable(p(x, 0, 0), 3);
        put(ElementKind.DISTRIBUTOR, p(5, 0, 0), "phases", 3);
        cable(p(5, 0, 1), 1);
        put(ElementKind.RESISTOR, p(5, 0, 2), "ohms", 50, "maxPower", 1e6);
        BlockPos at = put(ElementKind.INSTRUMENT, p(3, 0, 1), "shows", 2), signal = put(ElementKind.INSTRUMENT, p(2, 0, 1), "shows", 10);
        core.update(view.blocks.keySet());
        core.submit(new com.karolex.hytech.grid.api.GridEdit.AddFuel(graph.elementAt(p(0, 0, 0)).id(), 1000));
        Thread.sleep(600);
        Map<String, Double> v = read(at).values();
        assertTrue(v.get("uL1") > 100 && v.get("uL2") > 100 && v.get("uL3") > 100, v.toString());
        assertEquals(0, v.get("iL1"), 1e-3);
        assertTrue(v.get("iL3") > 2, "the lamp of L3: " + v);
        assertEquals(v.get("iL1"), v.get("current"));
        core.setSetting(at, 3);
        assertEquals(v.get("iL3"), read(at).values().get("current"), 0.05);
        assertEquals(0, read(signal).values().get("signal"), "no limit, no light");
        view.look(signal, "X1");
        core.update(List.of(signal));
        core.setSetting(signal, 100);
        assertEquals(1, read(signal).values().get("signal"), read(signal).values().toString());
        core.setSetting(signal, 10000);
        assertEquals(0, read(signal).values().get("signal"));
    }

    @Test
    void readsThePipeBehindIt() throws Exception {
        put(ElementKind.FLOW_SOURCE, p(0, 0, 0), "flow", 5);
        for (int x = 1; x <= 4; x++) view.open(ElementKind.PIPE, p(x, 0, 0));
        put(ElementKind.DRAIN, p(5, 0, 0), "r", 1);
        BlockPos at = put(ElementKind.WATER_INSTRUMENT, p(3, 0, 1)), alone = put(ElementKind.WATER_INSTRUMENT, p(9, 0, 1));
        core.update(view.blocks.keySet());
        Thread.sleep(800);
        Map<String, Double> v = read(at).values();
        assertEquals(5, v.get("flow"), 0.05);
        assertTrue(v.get("pressure") > 0, v.toString());
        assertEquals(0, read(alone).values().get("flow"));
        // and nothing is lost through it
        assertEquals(5, Math.abs(query(graph.elementAt(p(5, 0, 0))).flow()[0]), 0.05);
    }

    @Test
    void energyAddsUp() {
        assertEquals(1, Instruments.energy(0, 3.6e6, 1, 3.6e6), 1e-12);
        assertEquals(0.5, Instruments.energy(0, 0, 1, 3.6e6), 1e-12);
        assertEquals(0, Instruments.energy(Double.NaN, 5, 1, 5));
        assertEquals(0, Instruments.energy(0, 1000, 500, 1000), "a gap in time");
    }
}
