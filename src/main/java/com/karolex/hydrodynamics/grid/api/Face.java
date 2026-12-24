package com.karolex.hydrodynamics.grid.api;

/** The six faces of a block, in the order and with the bits of v1's BlockUtil. North is -Z. */
public enum Face {
    WEST(-1, 0, 0, 1),
    EAST(1, 0, 0, 2),
    DOWN(0, -1, 0, 4),
    UP(0, 1, 0, 8),
    NORTH(0, 0, -1, 16),
    SOUTH(0, 0, 1, 32);

    public final int dx, dy, dz, bit;

    Face(int dx, int dy, int dz, int bit) {
        this.dx = dx;
        this.dy = dy;
        this.dz = dz;
        this.bit = bit;
    }

    public Face opposite() {
        return values()[ordinal() ^ 1];
    }

    public boolean vertical() {
        return dy != 0;
    }

    public static Face of(int dx, int dy, int dz) {
        for (Face f : values()) if (f.dx == dx && f.dy == dy && f.dz == dz) return f;
        throw new IllegalArgumentException("not a unit offset: " + dx + "," + dy + "," + dz);
    }

    /**
     * The elevation (m) of a water opening on this face of the block whose lowest corner is at y:
     * the bottom of the pipe opening. DOWN: y; UP: y + 1; sides: y + SIDE_OPENING.
     */
    public double elevation(int y) {
        return switch (this) {
            case DOWN -> y;
            case UP -> y + 1;
            default -> y + SIDE_OPENING;
        };
    }

    /** Height of a side opening's bottom above the block's floor (the pipe's inner radius is about 0.25 m). */
    public static final double SIDE_OPENING = 0.25;
}
