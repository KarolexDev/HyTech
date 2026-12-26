package com.karolex.hytech.grid.world;

import static com.karolex.hytech.grid.world.MemoryView.p;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.ElementSpec;
import com.karolex.hytech.grid.api.GridQuery;
import com.karolex.hytech.grid.api.Reading;
import com.karolex.hytech.grid.sim.SimEngineFactory;

/** The heat view, and sources set to values of their own, on the real engine. */
class HeatTest {
    private final MemoryView view = new MemoryView();
    private final BlockGraph graph = new BlockGraph(view);
    private final GridCore core = new GridCore("heat", graph, null, false, s -> { });

    @AfterEach
    void stop() {
        core.close();
    }

    private Reading read(ElementSpec e) throws Exception {
        return core.query(new GridQuery.Element(e.id())).get();
    }

    @Test
    void whatTheBatteryGivesBecomesHeat() throws Exception {
        assertTrue(core.start(new SimEngineFactory(), a -> { }));
        view.device(ElementKind.GROUND, p(0, 0, 0), Orientation.NONE).device(ElementKind.BATTERY, p(1, 0, 0), Orientation.NONE).open(ElementKind.WIRE, p(2, 0, 0))
                .open(ElementKind.WIRE, p(3, 0, 0)).device(ElementKind.RESISTOR, p(4, 0, 0), Orientation.NONE).device(ElementKind.GROUND, p(5, 0, 0), Orientation.NONE);
        core.update(view.blocks.keySet());
        double heat = 0, given = 0;
        List<ElementSpec> net = new ArrayList<>(graph.elements());
        List<Reading> all = new ArrayList<>();
        for (ElementSpec e : net) {
            Reading r = read(e);
            all.add(r);
            double w = Heat.of(e, r);
            if (!Double.isNaN(w)) heat += w;
            if (e.kind() == ElementKind.BATTERY) given = Math.abs(r.values().get("power")) + w; // at its terminals, and what it loses itself
        }
        assertTrue(given > 1, "current flows");
        // the small resistances of the joints between blocks belong to no block
        assertEquals(given, heat, 0.02 * given);
        assertTrue(Heat.network(net, all).get(0).startsWith("Heat of this network"));
    }

    @Test
    void aSourceKeepsAValueOfItsOwn() throws Exception {
        assertTrue(core.start(new SimEngineFactory(), a -> { }));
        view.device(ElementKind.PRESSURE_SOURCE, p(0, 0, 0), Orientation.NONE).device(ElementKind.GAUGE, p(1, 0, 0), Orientation.NONE);
        core.update(view.blocks.keySet());
        core.setSetting(p(0, 0, 0), 33);
        assertEquals(33, graph.elementAt(p(0, 0, 0)).param("head"));
        assertEquals(33 * 9.81, read(graph.elementAt(p(1, 0, 0))).values().get("pressure"), 2);
        core.setSetting(p(0, 0, 0), 1e9);
        assertEquals(1000, graph.elementAt(p(0, 0, 0)).param("head"), "not above its range");
        core.setSetting(p(0, 0, 0), 12.5);
        BlockGraph other = BlockGraph.read(graph.write(), view);
        assertEquals(12.5, other.elementAt(p(0, 0, 0)).param("head"), "saved with the world");
        core.setSetting(p(0, 0, 0), Double.NaN);
        assertEquals(10, graph.elementAt(p(0, 0, 0)).param("head"), "back to its look");
    }
}
