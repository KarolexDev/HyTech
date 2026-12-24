package com.karolex.hydrodynamics.grid.api;

/** A block position, independent of the server's vector classes so that the grid code can be tested alone. */
public record BlockPos(int x, int y, int z) implements Comparable<BlockPos> {
    public BlockPos offset(Face f) {
        return new BlockPos(x + f.dx, y + f.dy, z + f.dz);
    }

    /** The chunk column (32 x 32) this block lies in, as the server packs it: see ChunkUtil.indexChunkFromBlock. */
    public int chunkX() {
        return x >> 5;
    }

    public int chunkZ() {
        return z >> 5;
    }

    @Override
    public int compareTo(BlockPos o) {
        if (y != o.y) return Integer.compare(y, o.y);
        if (x != o.x) return Integer.compare(x, o.x);
        return Integer.compare(z, o.z);
    }

    @Override
    public String toString() {
        return x + " " + y + " " + z;
    }
}
