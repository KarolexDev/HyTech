package com.karolex.hydrodynamics.grid.world;

import com.karolex.hydrodynamics.grid.api.Face;

/**
 * A block's rotation as the server stores it: quarter turns of yaw (about Y), pitch (about X) and
 * roll (about Z), packed like RotationTuple's index (yaw + 4 pitch + 16 roll). A local direction v
 * (the model as authored) points to the world direction Ry(yaw) Rx(pitch) Rz(roll) v, the order of
 * the server's Rotation.applyRotationTo. One quarter turn is Rz: (x, y, z) to (-y, x, z),
 * Rx: (x, -z, y), Ry: (z, y, -x); so yaw 1 turns local WEST to world SOUTH.
 */
public record Orientation(int yaw, int pitch, int roll) {
    public static final Orientation NONE = new Orientation(0, 0, 0);

    public Orientation {
        yaw &= 3;
        pitch &= 3;
        roll &= 3;
    }

    public static Orientation ofIndex(int index) {
        return new Orientation(index & 3, (index >> 2) & 3, (index >> 4) & 3);
    }

    public int index() {
        return yaw + 4 * pitch + 16 * roll;
    }

    /** The world face that the local face `local` points to. */
    public Face toWorld(Face local) {
        int x = local.dx, y = local.dy, z = local.dz, t;
        for (int i = 0; i < roll; i++) { t = x; x = -y; y = t; }
        for (int i = 0; i < pitch; i++) { t = y; y = -z; z = t; }
        for (int i = 0; i < yaw; i++) { t = x; x = z; z = -t; }
        return Face.of(x, y, z);
    }

    /** The local face that points to the world face `world`. */
    public Face toLocal(Face world) {
        int x = world.dx, y = world.dy, z = world.dz, t;
        for (int i = 0; i < 4 - yaw && yaw != 0; i++) { t = x; x = z; z = -t; }
        for (int i = 0; i < 4 - pitch && pitch != 0; i++) { t = y; y = -z; z = t; }
        for (int i = 0; i < 4 - roll && roll != 0; i++) { t = x; x = -y; y = t; }
        return Face.of(x, y, z);
    }
}
