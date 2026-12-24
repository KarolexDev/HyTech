package com.karolex.hydrodynamics.grid.world;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.karolex.hydrodynamics.grid.api.BlockPos;
import com.karolex.hydrodynamics.grid.api.ElementKind;
import com.karolex.hydrodynamics.grid.api.Face;

/** A world of our blocks in memory; chain blocks connect towards every neighbour that could take them. */
final class MemoryView implements BlockView {
    final Map<BlockPos, Info> blocks = new HashMap<>();
    final Set<Long> unloadedChunks = new HashSet<>();

    @Override
    public Info at(BlockPos pos) {
        return loaded(pos) ? blocks.get(pos) : null;
    }

    @Override
    public boolean loaded(BlockPos pos) {
        return !unloadedChunks.contains(chunk(pos.chunkX(), pos.chunkZ()));
    }

    static long chunk(int cx, int cz) {
        return ((long) cx << 32) | (cz & 0xFFFFFFFFL);
    }

    static BlockPos p(int x, int y, int z) {
        return new BlockPos(x, y, z);
    }

    /** A chain block with the given connected faces. */
    MemoryView chain(ElementKind kind, BlockPos pos, Face... faces) {
        int bits = 0;
        for (Face f : faces) bits |= f.bit;
        blocks.put(pos, new Info(kind, Map.of(), bits, null, null));
        return this;
    }

    /** A chain block connected on all six faces (like the "Disconnected" shape's tags). */
    MemoryView open(ElementKind kind, BlockPos pos) {
        blocks.put(pos, new Info(kind, Map.of(), 63, null, null));
        return this;
    }

    MemoryView block(ElementKind kind, BlockPos pos) {
        blocks.put(pos, new Info(kind, Map.of(), 0, null, null));
        return this;
    }

    MemoryView device(ElementKind kind, BlockPos pos, Orientation o) {
        blocks.put(pos, new Info(kind, Map.of(), 0, o, null));
        return this;
    }

    /** A device of sx x sy x sz cells (in its local frame, from its origin towards +x, +y, +z), turned by `o`. */
    MemoryView device(ElementKind kind, BlockPos pos, Orientation o, int sx, int sy, int sz) {
        Face ex = o.toWorld(Face.EAST), ey = o.toWorld(Face.UP), ez = o.toWorld(Face.SOUTH);
        List<BlockPos> cells = new ArrayList<>();
        for (int i = 0; i < sx; i++)
            for (int j = 0; j < sy; j++)
                for (int k = 0; k < sz; k++)
                    cells.add(p(i * ex.dx + j * ey.dx + k * ez.dx, i * ex.dy + j * ey.dy + k * ez.dy, i * ex.dz + j * ey.dz + k * ez.dz));
        blocks.put(pos, new Info(kind, Map.of(), 0, o, null, cells));
        return this;
    }

    /** Every cell the block at `origin` covers. */
    List<BlockPos> cells(BlockPos origin) {
        List<BlockPos> out = new ArrayList<>();
        for (BlockPos c : blocks.get(origin).cells()) out.add(p(origin.x() + c.x(), origin.y() + c.y(), origin.z() + c.z()));
        return out;
    }

    /** The origin of the block covering `pos`, or null. */
    BlockPos covering(BlockPos pos) {
        for (BlockPos o : blocks.keySet()) if (cells(o).contains(pos)) return o;
        return null;
    }

    MemoryView look(BlockPos pos, String look) {
        Info i = blocks.get(pos);
        blocks.put(pos, new Info(i.kind(), i.params(), i.connections(), i.orientation(), look, i.cells()));
        return this;
    }

    MemoryView params(BlockPos pos, Map<String, Double> params) {
        Info i = blocks.get(pos);
        blocks.put(pos, new Info(i.kind(), params, i.connections(), i.orientation(), i.look(), i.cells()));
        return this;
    }

    MemoryView clear(BlockPos pos) {
        blocks.remove(pos);
        return this;
    }
}
