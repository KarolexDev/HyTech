package com.karolex.hytech.grid.world;

import static com.karolex.hytech.grid.world.MemoryView.p;
import static org.junit.jupiter.api.Assertions.*;

import java.util.*;

import org.junit.jupiter.api.*;

import com.karolex.hytech.grid.api.*;
import com.karolex.hytech.grid.sim.SimEngineFactory;

/** The networks of /hytech selftest phases on the real engine; wires and cables, a turbine, a line. */
class MergedNetworksTest {
    private final MemoryView view = new MemoryView();
    private final BlockGraph graph = new BlockGraph(view);
    private final List<WorldAction> actions = Collections.synchronizedList(new ArrayList<>());
    private final GridCore core = new GridCore("it", graph, null, false, x -> { });

    @AfterEach
    void stop() {
        core.close();
    }

    private void cable(int phases, BlockPos at) {
        view.open(ElementKind.CABLE, at).params(at, Map.of("phases", (double) phases));
    }

    private Reading read(BlockPos at) throws Exception {
        return core.query(new GridQuery.Element(graph.elementAt(at).id())).get();
    }

    @Test
    void networks() throws Exception {
        assertTrue(core.start(new SimEngineFactory(), actions::add));
        view.device(ElementKind.BATTERY, p(4, 0, 3), Orientation.NONE).open(ElementKind.WIRE, p(5, 0, 3))
                .device(ElementKind.BULB, p(6, 0, 3), Orientation.NONE).device(ElementKind.GROUND, p(3, 0, 3), Orientation.NONE)
                .device(ElementKind.GROUND, p(7, 0, 3), Orientation.NONE).device(ElementKind.BULB, p(10, 0, 3), Orientation.NONE);
        for (int x = 4; x <= 10; x++) cable(1, p(x, 0, 2));
        view.device(ElementKind.GENERATOR, p(8, 0, 12), Orientation.NONE, 4, 2, 2).params(p(8, 0, 12), Map.of("phases", 3.0));
        cable(3, p(11, 0, 14));
        cable(3, p(11, 0, 15));
        cable(3, p(12, 0, 15));
        view.device(ElementKind.OSCILLOSCOPE, p(12, 0, 16), Orientation.NONE).params(p(12, 0, 16), Map.of("phases", 3.0));
        cable(3, p(13, 0, 15));
        view.device(ElementKind.POLE, p(14, 0, 15), Orientation.NONE, 1, 5, 1).params(p(14, 0, 15), Map.of("phases", 3.0));
        view.device(ElementKind.POLE, p(24, 0, 15), Orientation.NONE, 1, 5, 1).params(p(24, 0, 15), Map.of("phases", 3.0));
        cable(3, p(25, 0, 15));
        view.device(ElementKind.DISTRIBUTOR, p(26, 0, 15), Orientation.NONE).params(p(26, 0, 15), Map.of("phases", 3.0));
        cable(1, p(26, 0, 16));
        cable(1, p(26, 0, 17));
        view.device(ElementKind.BULB, p(26, 0, 18), Orientation.NONE);
        cable(1, p(10, 0, 14));
        for (int x = 11; x <= 13; x++) cable(1, p(x, 0, 11));
        view.device(ElementKind.BULB, p(13, 0, 12), Orientation.NONE).device(ElementKind.FLOW_SOURCE, p(7, 0, 12), Orientation.NONE)
                .device(ElementKind.DRAIN, p(12, 0, 12), Orientation.NONE);
        core.update(view.blocks.keySet());
        core.setPhase(p(11, 0, 12), Face.NORTH, 2);
        assertNull(graph.cannotHang(p(14, 0, 15), p(24, 0, 15), 3));
        core.hang(p(14, 0, 15), p(24, 0, 15), 3);
        Thread.sleep(2500);
        for (BlockPos lamp : List.of(p(6, 0, 3), p(10, 0, 3))) assertEquals(15.2, read(lamp).values().get("power"), 0.5, "by wire and by cable");
        ElementSpec plugged = graph.elementAt(p(12, 0, 16));
        Scope.Sample scope = Instruments.tap(plugged, read(p(12, 0, 16)), graph.links(plugged.id()), graph.elementAt(p(12, 0, 15)), read(p(12, 0, 15)));
        double[] angle = {0, -120, 120};
        for (int i = 0; i < 3; i++) {
            assertEquals(30, Math.hypot(scope.uRe()[i], scope.uIm()[i]), 0.1); // 5 L/s x 6 V per L/s, no load: the lamps burnt out
            assertEquals(angle[i], Math.toDegrees(Math.atan2(scope.uIm()[i], scope.uRe()[i])), 0.1);
        }
        assertEquals(12.5, scope.frequency(), 0.1);
        assertEquals(12.5, read(p(26, 0, 15)).values().get("frequency"), 0.1, "over the line");
        for (BlockPos lamp : List.of(p(13, 0, 12), p(26, 0, 18))) // far too much voltage for them, on L2 at the turbine and on L3 behind the line
            assertTrue(actions.stream().anyMatch(a -> a instanceof WorldAction.BurnOut b && b.blocks().contains(lamp)), "burnt " + lamp);
        assertEquals(List.of("Wave"), actions.stream().filter(a -> a instanceof WorldAction.SetLook l && l.blocks().contains(p(12, 0, 16))).map(a -> ((WorldAction.SetLook) a).look()).toList(),
                "its own screen, once");
        Scope s = new Scope();
        s.add(scope);
        assertFalse(s.bars().isEmpty());
    }
}
