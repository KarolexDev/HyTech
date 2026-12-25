package com.karolex.hydrodynamics.grid.api;

import java.util.List;
import java.util.UUID;

/**
 * What the engine asks of the world. The engine hands actions to its {@link WorldSink} on the engine
 * thread; the sink runs them on the world thread. Blocks may lie in unloaded chunks: Explode,
 * BurnOut and Burst load them first; SetLook on an unloaded block is applied when convenient
 * (it may be dropped: the engine sends the current look again when asked, see GridEngine).
 */
public sealed interface WorldAction {
    /** An overload: blow up the element at `center` with the given power (an ExplosionConfig radius scale). */
    record Explode(long element, List<BlockPos> blocks, BlockPos center, float power, String reason) implements WorldAction {
    }

    /** An overload: the element's blocks are destroyed with smoke and a sizzle (a bulb instead takes the look Burnt). */
    record BurnOut(long element, List<BlockPos> blocks, String reason) implements WorldAction {
    }

    /** Too much pressure: the pipe or tank blocks break with a splash. */
    record Burst(long element, List<BlockPos> blocks, String reason) implements WorldAction {
    }

    /**
     * Too much pressure in a pipe: the one block `at` tears open. The world swaps it for its ruptured block
     * (id + {@link Ids#RUPTURED}), whose element (parameter ruptured = 1) lets the water out until it is mended.
     */
    record Rupture(long element, BlockPos at, String reason) implements WorldAction {
    }

    /**
     * A pipe near its burst pressure, sent when the level changes: 0 = tight again, 1 = drips (from 80 %), 2 = a
     * spraying leak that loses water (from 92 %), 3 = a torn block pouring out. `at` is where to show it.
     */
    record Leak(long element, BlockPos at, int level) implements WorldAction {
    }

    /** Set the block state (look) of all the element's blocks, e.g. a bulb's brightness or a tripped breaker. */
    record SetLook(long element, List<BlockPos> blocks, String look) implements WorldAction {
    }

    /** A player touched a live wire: volts across the body, amps through it, damage in health points. */
    record Shock(UUID player, BlockPos at, double volts, double amps, double damage) implements WorldAction {
    }

    /** A short message for a player (null: everyone near `at`), e.g. "RCD tripped". */
    record Notify(UUID player, BlockPos at, String text) implements WorldAction {
    }
}
