package com.karolex.hydrodynamics.grid.world;

import static com.karolex.hydrodynamics.grid.api.Face.DOWN;
import static com.karolex.hydrodynamics.grid.api.Face.EAST;
import static com.karolex.hydrodynamics.grid.api.Face.NORTH;
import static com.karolex.hydrodynamics.grid.api.Face.SOUTH;
import static com.karolex.hydrodynamics.grid.api.Face.UP;
import static com.karolex.hydrodynamics.grid.api.Face.WEST;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import com.karolex.hydrodynamics.grid.api.Face;

class OrientationTest {
    @Test
    void indexRoundTrip() {
        for (int i = 0; i < 64; i++) assertEquals(i, Orientation.ofIndex(i).index());
        assertEquals(new Orientation(1, 2, 3), Orientation.ofIndex(1 + 4 * 2 + 16 * 3));
    }

    @Test
    void yawTurnsTheModel() {
        Orientation yaw90 = new Orientation(1, 0, 0);
        assertEquals(SOUTH, yaw90.toWorld(WEST));
        assertEquals(NORTH, yaw90.toWorld(EAST));
        assertEquals(WEST, yaw90.toWorld(NORTH));
        assertEquals(EAST, yaw90.toWorld(SOUTH));
        assertEquals(UP, yaw90.toWorld(UP));
        Orientation yaw180 = new Orientation(2, 0, 0);
        assertEquals(EAST, yaw180.toWorld(WEST));
        assertEquals(SOUTH, yaw180.toWorld(NORTH));
        assertEquals(NORTH, new Orientation(3, 0, 0).toWorld(WEST));
    }

    @Test
    void pitchAndRoll() {
        assertEquals(UP, new Orientation(0, 1, 0).toWorld(NORTH));
        assertEquals(SOUTH, new Orientation(0, 1, 0).toWorld(UP));
        assertEquals(UP, new Orientation(0, 0, 1).toWorld(EAST));
        assertEquals(WEST, new Orientation(0, 0, 1).toWorld(UP));
        // roll first, then pitch, then yaw
        assertEquals(UP, new Orientation(1, 1, 0).toWorld(NORTH));
        assertEquals(NORTH, new Orientation(1, 1, 0).toWorld(EAST));
        assertEquals(DOWN, Orientation.NONE.toWorld(DOWN));
    }

    @Test
    void toLocalUndoesToWorld() {
        for (int i = 0; i < 64; i++) {
            Orientation o = Orientation.ofIndex(i);
            for (Face f : Face.values()) assertEquals(f, o.toLocal(o.toWorld(f)), o + " " + f);
        }
    }
}
