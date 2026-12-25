package com.karolex.hydrodynamics.grid.world;

import static com.karolex.hydrodynamics.grid.world.MemoryView.p;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.karolex.hydrodynamics.grid.api.ElementKind;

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
        assertEquals(9, path.size());
        assertEquals(a, path.get(0));
        assertEquals(0, path.get(8).distance(b), 1e-9);
        assertEquals(72 - LinePath.SAG * a.distance(b), path.get(4).y(), 1e-9);
        for (int i = 1; i < 8; i++)
            assertTrue(path.get(i).y() < (path.get(i - 1).y() + path.get(i + 1).y()) / 2, "it hangs");
        assertEquals(5, LinePath.sagging(a, new LinePath.Point(3, 70, 0)).size());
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
        assertEquals("Hydro_Pipe_Ruptured", Dispatch.swapped("Hydro_Pipe", true));
        assertEquals("*Hydro_Pipe_Steel_Ruptured_State_Definitions_IFlat", Dispatch.swapped("*Hydro_Pipe_Steel_State_Definitions_IFlat", true));
        assertEquals("*Hydro_Pipe_State_Definitions_XTflat", Dispatch.swapped("*Hydro_Pipe_Ruptured_State_Definitions_XTflat", false));
        assertEquals("Hydro_Pipe", Dispatch.swapped("Hydro_Pipe_Ruptured", false));
        assertEquals("Hydro_Pipe", Dispatch.swapped("Hydro_Pipe", false));
    }
}
