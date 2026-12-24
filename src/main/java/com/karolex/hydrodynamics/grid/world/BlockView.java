package com.karolex.hydrodynamics.grid.world;

import java.util.List;
import java.util.Map;

import com.karolex.hydrodynamics.grid.api.BlockPos;
import com.karolex.hydrodynamics.grid.api.ElementKind;

/** What the block graph needs to know about the world: our blocks, one position at a time. */
public interface BlockView {
    /** Our block at `pos`, or null if there is none (or its chunk is not loaded). */
    Info at(BlockPos pos);

    /** Whether the world can answer for `pos`; blocks in unloaded chunks keep their last known state. */
    default boolean loaded(BlockPos pos) {
        return true;
    }

    /**
     * One block of ours as read from the world.
     *
     * @param kind        the block's kind (PIPE, WIRE, CABLE for chain blocks)
     * @param params      parameters overriding the kind's defaults
     * @param connections chain blocks: the faces (bits of {@link com.karolex.hydrodynamics.grid.api.Face#bit})
     *                    of its connected shape, in the world frame
     * @param orientation devices: the block's rotation
     * @param look        the block state name, "default" for the base state
     * @param cells       devices: every cell the block covers, as world-frame offsets from its origin
     *                    (always with 0,0,0); just the origin for one-cell blocks
     */
    record Info(ElementKind kind, Map<String, Double> params, int connections, Orientation orientation, String look, List<BlockPos> cells) {
        public Info {
            params = params == null ? Map.of() : Map.copyOf(params);
            orientation = orientation == null ? Orientation.NONE : orientation;
            look = look == null ? "default" : look;
            cells = cells == null || cells.isEmpty() ? ORIGIN : List.copyOf(cells);
        }

        /** A one-cell block. */
        public Info(ElementKind kind, Map<String, Double> params, int connections, Orientation orientation, String look) {
            this(kind, params, connections, orientation, look, ORIGIN);
        }

        private static final List<BlockPos> ORIGIN = List.of(new BlockPos(0, 0, 0));
    }
}
