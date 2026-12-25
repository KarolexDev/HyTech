package com.karolex.hytech.grid.world;

import static com.karolex.hytech.grid.world.MemoryView.p;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.Face;

/** Lines, leaks and torn blocks as far as they need no server. */
class VisualsTest {
    private static BlockView.Info pole(Orientation o, Map<String, Double> params) {
        MemoryView v = new MemoryView().device(ElementKind.POLE, p(0, 0, 0), o, 1, 5, 1);
        return v.params(p(0, 0, 0), params).at(p(0, 0, 0));
    }

    @Test
    void insulatorsStandInARowAcrossThePole() {
        List<LinePath.Point> row = LinePath.insulators(p(10, 60, 20), pole(Orientation.NONE, Map.of()), 3);
        assertEquals(4, row.size());
        for (LinePath.Point q : row) {
            assertEquals(64.9, q.y(), 1e-9);
            assertEquals(20.5, q.z(), 1e-9);
        }
        assertEquals(10.5, (row.get(0).x() + row.get(3).x()) / 2, 1e-9);
        assertEquals(0.35, row.get(1).x() - row.get(0).x(), 1e-9);

        // turned a quarter: the row runs along z; the block's parameters move and widen it
        row = LinePath.insulators(p(10, 60, 20), pole(new Orientation(1, 0, 0), Map.of("lineHeight", 4.5, "lineSpread", 0.6, "lineX", 0.2)), 1);
        assertEquals(64.5, row.get(0).y(), 1e-9);
        assertEquals(10.5, row.get(0).x(), 1e-9);
        assertEquals(0.6, Math.abs(row.get(1).z() - row.get(0).z()), 1e-9);
        assertEquals(20.5 - 0.2, (row.get(1).z() + row.get(0).z()) / 2, 1e-9, "local east is world north");
    }

    @Test
    void linesSag() {
        LinePath.Point a = new LinePath.Point(0, 70, 0), b = new LinePath.Point(32, 74, 0);
        List<LinePath.Point> path = LinePath.sagging(a, b);
        assertEquals(17, path.size());
        assertEquals(a, path.get(0));
        assertEquals(0, path.get(16).distance(b), 1e-9);
        assertEquals(72 - LinePath.SAG * a.distance(b), path.get(8).y(), 1e-9);
        for (int i = 1; i < 16; i++) {
            LinePath.Point before = path.get(i - 1), after = path.get(i + 1);
            double t = (path.get(i).x() - before.x()) / (after.x() - before.x());
            assertTrue(path.get(i).y() < before.y() + t * (after.y() - before.y()), "it hangs");
        }
        for (int i = 1; i < 8; i++) assertTrue(path.get(i + 1).x() - path.get(i).x() < path.get(i).x() - path.get(i - 1).x(), "finer towards the middle");
        assertEquals(5, LinePath.sagging(a, new LinePath.Point(3, 70, 0)).size());
    }

    @Test
    void everyPieceOfALineHasAFittingRod() {
        for (double d = 1; d <= 34; d += 0.37) {
            List<LinePath.Point> path = LinePath.sagging(new LinePath.Point(0, 70, 0), new LinePath.Point(d, 72, 0));
            assertEquals(1, path.size() % 2, "an even number of pieces");
            for (int i = 1; i < path.size(); i++) {
                double length = path.get(i).distance(path.get(i - 1));
                assertEquals(1, length / LineVisuals.length(LineVisuals.nearest(length)), 0.051, "a line of " + d + " m, piece " + i);
            }
        }
        assertEquals(1, LineVisuals.cost(2, 1));
        assertEquals(6, LineVisuals.cost(5.1, 3));
    }

    @Test
    void machinesSpeedUpAndSlowDownInTwoOrThreeSeconds() {
        for (double[] way : new double[][]{{0, 2}, {2, 0}, {0, 4}, {4, 0}}) {
            double v = way[0], t = 0;
            while (v != way[1]) {
                double next = Spin.approach(v, way[1], 0.05);
                assertTrue(Math.abs(next - v) <= 0.08 * 4, "no jump");
                v = next;
                t += 0.05;
                assertTrue(t < 4, "it arrives");
            }
            assertTrue(t > 1.5, "from " + way[0] + " to " + way[1] + " in " + t + " s");
        }
    }

    @Test
    void theArmUnderTheCrosshair() {
        List<Face> t = List.of(Face.EAST, Face.WEST, Face.UP);
        assertEquals(Face.UP, Aim.nearest(p(3, 4, 5), new Vector3d(3.55, 4.9, 5.4), t));
        assertEquals(Face.WEST, Aim.nearest(p(3, 4, 5), new Vector3d(3.1, 4.6, 5.4), t));
        assertEquals(Face.WEST, Aim.along(p(3, 4, 5), new Vector3d(3.2, 5, 9), new Vector3d(0, -0.5 / 3.5, -1), t));
        assertEquals(Face.UP, Aim.along(p(3, 4, 5), new Vector3d(3.5, 4.9, 9), new Vector3d(0, 0, -1), t));
        assertTrue(Aim.on(p(3, 4, 5), new Vector3d(3, 5, 5.5)) && !Aim.on(p(3, 4, 5), new Vector3d(0.5, 0.5, 0.5)));
    }

    @Test
    void theShapeThatFits() {
        Shapes.Look both = new Shapes.Look(1, 0, 3, 3), a = new Shapes.Look(2, 0, 3, 1), turned = new Shapes.Look(1, 2, 3, 3), none = new Shapes.Look(3, 0, 12, 12);
        List<Shapes.Look> looks = List.of(both, a, turned, none);
        assertEquals(a, Shapes.look(looks, 1, 0, 3, 1));
        assertEquals(turned, Shapes.look(looks, 1, 2, 3, 3), "what fits stays");
        assertEquals(both, Shapes.look(looks, 9, 0, 3, 0), "no state without flanges: the one with both");
        assertNull(Shapes.look(looks, 1, 0, 5, -1));
        assertEquals(Face.WEST.bit, Shapes.flanges("A", Orientation.NONE, Face.WEST.bit | Face.EAST.bit));
        assertEquals(Face.EAST.bit, Shapes.flanges("a", new Orientation(2, 0, 0), Face.WEST.bit | Face.EAST.bit));
        assertEquals(Face.UP.bit, Shapes.flanges("B", Orientation.NONE, Face.UP.bit | Face.DOWN.bit));
        assertEquals("HyTech_Pipe_Iron", Dispatch.base("*HyTech_Pipe_Iron_State_Definitions_IflatA"));
        assertEquals("HyTech_Pipe", Dispatch.base("HyTech_Pipe"));
    }

    @Test
    void onlyAFewLeaksAreShown() {
        List<Leaks.Leak> leaks = new ArrayList<>();
        for (int i = 0; i < 10; i++) leaks.add(new Leaks.Leak(i + 1, p(i, 0, 0), 2));
        leaks.add(new Leaks.Leak(50, p(40, 0, 0), 1));
        leaks.add(new Leaks.Leak(51, p(200, 0, 0), 3));
        assertTrue(Leaks.choose(leaks, List.of()).isEmpty(), "nobody is there");
        List<Leaks.Leak> shown = Leaks.choose(leaks, List.of(new double[]{9.5, 0.5, 0.5}));
        assertEquals(List.of(10L, 9L, 8L, 7L, 50L), shown.stream().map(Leaks.Leak::element).toList());
        for (int c = 0; c < 20; c++) for (int i = 0; i < 4; i++) leaks.add(new Leaks.Leak(100 + 10 * c + i, p(i, 0, 32 * (c % 2) - 32 * (c / 2 % 2)), 1));
        List<double[]> crowd = new ArrayList<>();
        for (int c = 0; c < 20; c++) {
            leaks.add(new Leaks.Leak(1000 + c, p(32 * c, 0, 320), 1));
            leaks.add(new Leaks.Leak(2000 + c, p(32 * c, 0, 352), 1));
            crowd.add(new double[]{32 * c, 0, 340});
        }
        assertEquals(Leaks.PER_WORLD, Leaks.choose(leaks, crowd).size());
    }

    @Test
    void tornBlocksKeepTheirShape() {
        assertEquals("HyTech_Pipe_Ruptured", Dispatch.swapped("HyTech_Pipe", true));
        assertEquals("*HyTech_Pipe_Steel_Ruptured_State_Definitions_IFlat", Dispatch.swapped("*HyTech_Pipe_Steel_State_Definitions_IFlat", true));
        assertEquals("*HyTech_Pipe_State_Definitions_XTflat", Dispatch.swapped("*HyTech_Pipe_Ruptured_State_Definitions_XTflat", false));
        assertEquals("HyTech_Pipe", Dispatch.swapped("HyTech_Pipe_Ruptured", false));
        assertEquals("HyTech_Pipe", Dispatch.swapped("HyTech_Pipe", false));
    }
}
