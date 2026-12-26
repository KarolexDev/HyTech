package com.karolex.hytech.grid.sim;

import static com.karolex.hytech.grid.sim.Rig.params;
import static com.karolex.hytech.grid.sim.Rig.water;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.Face;

/** The valve's steps of a quarter of the flow, and the source of constant pressure. */
class Round4WaterTest {
    /** Ten pipe blocks from x on, one element as in the game. */
    private static long pipe(Rig g, int x) {
        List<BlockPos> blocks = new ArrayList<>();
        for (int i = 0; i < 10; i++) blocks.add(new BlockPos(x + i, 0, 0));
        return g.add(ElementKind.PIPE, params(), blocks, water(x, 0, 0, Face.WEST), water(x + 9, 0, 0, Face.EAST));
    }

    /** The flow through a level line of 20 pipe blocks with a valve in it. */
    private static double line(double open) {
        Rig g = new Rig();
        long s = g.add(ElementKind.PRESSURE_SOURCE, params("head", 10), new BlockPos(0, 0, 0), water(0, 0, 0, Face.EAST));
        long a = pipe(g, 1), b = pipe(g, 12);
        long v = g.add(ElementKind.VALVE, params("open", open), new BlockPos(11, 0, 0), water(11, 0, 0, Face.WEST), water(11, 0, 0, Face.EAST));
        long d = g.add(ElementKind.DRAIN, params(), new BlockPos(22, 0, 0), water(22, 0, 0, Face.WEST));
        g.link(s, 0, a, 0);
        g.link(a, 1, v, 0);
        g.link(v, 1, b, 0);
        g.link(b, 1, d, 0);
        g.commit(0);
        return g.value(d, "flow", 30);
    }

    @Test
    void theValveStepsAreQuartersOfTheFlow() {
        List<String> looks = ElementKind.VALVE.looks;
        assertEquals(List.of("Open", "Q3", "Half", "Q1", "Closed"), looks);
        double full = line(1);
        double[] part = {1, 0.75, 0.5, 0.25, 0};
        for (int i = 0; i < 5; i++) assertEquals(part[i], line(ElementKind.VALVE.lookValue(looks.get(i))) / full, 0.02, looks.get(i));
    }

    @Test
    void thePressureSourceKeepsItsPressureWhateverFlows() {
        for (double r : new double[]{0.02, 0.2, 2}) {
            Rig g = new Rig();
            long s = g.add(ElementKind.PRESSURE_SOURCE, params("head", 25), new BlockPos(0, 4, 0), water(0, 4, 0, Face.EAST));
            long d = g.add(ElementKind.DRAIN, params("r", r), new BlockPos(1, 4, 0), water(1, 4, 0, Face.WEST));
            g.link(s, 0, d, 0);
            g.commit(0);
            double q = g.value(d, "flow", 1);
            assertEquals(25.5 / (0.001 + LinkObj.R + r), q, 0.001 * q);
            // what leaves the source: the pressure at its middle, less its own small resistance
            assertEquals(4 + 0.5 + 25 - 0.001 * q, g.read(s, 1).potential()[0], 0.01);
        }
    }

    @Test
    void aClosedLineFeelsTheFullPressure() {
        Rig g = new Rig();
        long s = g.add(ElementKind.PRESSURE_SOURCE, params("head", 20), new BlockPos(0, 0, 0), water(0, 0, 0, Face.EAST));
        long m = g.add(ElementKind.GAUGE, params(), new BlockPos(1, 0, 0), water(1, 0, 0, Face.WEST), water(1, 0, 0, Face.EAST));
        g.link(s, 0, m, 0);
        g.commit(0);
        assertEquals(20 * 9.81, g.value(m, "pressure", 5), 1);
    }
}
