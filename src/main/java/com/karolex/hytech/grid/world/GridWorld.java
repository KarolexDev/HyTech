package com.karolex.hytech.grid.world;

import java.util.LinkedHashMap;
import java.util.Map;

import org.joml.Vector3i;

import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.RotationTuple;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.Interaction;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.Face;
import com.karolex.hytech.grid.api.GridEngineFactory;
import com.karolex.hytech.grid.api.Ids;

/**
 * The world side of the networks: block lifecycle, block graph, saving, interactions, commands.
 * One {@link WorldGrid} per running world, opened with its entity store and closed with it.
 */
public final class GridWorld {
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();
    private static final Map<World, WorldGrid> GRIDS = new LinkedHashMap<>();
    /** Block events of worlds whose grid is not open yet. */
    private static final Map<World, Map<BlockPos, Boolean>> PENDING = new LinkedHashMap<>();
    private static GridEngineFactory engines;

    private GridWorld() {
    }

    /** Registers systems, resources, interactions and commands; called from the plugin's setup. */
    public static void install(JavaPlugin plugin, GridEngineFactory engines) {
        GridWorld.engines = engines;
        checkOrientation();
        HyTechGridResource.setType(plugin.getEntityStoreRegistry().registerResource(HyTechGridResource.class, Ids.RESOURCE, HyTechGridResource.CODEC));
        OldNames.install(plugin);
        plugin.getChunkStoreRegistry().registerSystem(new GridSystems.OldBlocks());
        plugin.getChunkStoreRegistry().registerSystem(new GridSystems.Blocks());
        plugin.getChunkStoreRegistry().registerSystem(new GridSystems.Sections());
        plugin.getEntityStoreRegistry().registerSystem(new GridSystems.Worlds());
        plugin.getEntityStoreRegistry().registerSystem(new GridSystems.Around());
        plugin.getEntityStoreRegistry().registerSystem(new GridSystems.Quick());
        plugin.getEntityStoreRegistry().registerSystem(new GridSystems.Spinning());
        plugin.getEntityStoreRegistry().registerSystem(new GridSystems.Showing());
        plugin.getEntityStoreRegistry().registerSystem(new GridSystems.Sounds());
        plugin.getEntityStoreRegistry().registerSystem(new GridSystems.Placing());
        plugin.getEntityStoreRegistry().registerSystem(new GridSystems.Scopes());
        plugin.getEntityStoreRegistry().registerSystem(new GridSystems.Meters());
        plugin.getCodecRegistry(Interaction.CODEC).register(Ids.USE, HyTechUseInteraction.class, HyTechUseInteraction.CODEC);
        plugin.getCodecRegistry(Interaction.CODEC).register(Ids.PROBE, HyTechProbeInteraction.class, HyTechProbeInteraction.CODEC);
        plugin.getCodecRegistry(Interaction.CODEC).register(Ids.PROBE_AIR, HyTechProbeInteraction.Air.class, HyTechProbeInteraction.Air.CODEC);
        plugin.getCodecRegistry(Interaction.CODEC).register(Ids.WRENCH_USE, ToolInteraction.Wrench.class, ToolInteraction.Wrench.CODEC);
        plugin.getCodecRegistry(Interaction.CODEC).register(Ids.CUT, ToolInteraction.Cutters.class, ToolInteraction.Cutters.CODEC);
        plugin.getCodecRegistry(Interaction.CODEC).register(Ids.ANALYZE, ToolInteraction.Analyzer.class, ToolInteraction.Analyzer.CODEC);
        plugin.getCodecRegistry(Interaction.CODEC).register(Ids.HANG_LINE, LineInteraction.class, LineInteraction.CODEC);
        plugin.getCodecRegistry(Interaction.CODEC).register(Ids.EMBED, EmbedInteraction.Around.class, EmbedInteraction.Around.CODEC);
        plugin.getCodecRegistry(Interaction.CODEC).register(Ids.INSERT, EmbedInteraction.Into.class, EmbedInteraction.Into.CODEC);
        plugin.getCommandRegistry().registerCommand(new HyTechCommand());
    }

    /** The open grid of a world, or null. */
    static synchronized WorldGrid grid(World world) {
        return GRIDS.get(world);
    }

    static synchronized void blockChanged(World world, BlockPos pos, boolean neighbours) {
        WorldGrid g = GRIDS.get(world);
        if (g != null) g.mark(pos, neighbours);
        else PENDING.computeIfAbsent(world, w -> new LinkedHashMap<>()).merge(pos, neighbours, Boolean::logicalOr);
    }

    static synchronized void sectionLoaded(World world, int sx, int sy, int sz) {
        WorldGrid g = GRIDS.get(world);
        if (g != null) g.sectionLoaded(sx, sy, sz);
    }

    /** Opens a world's grid from its saved resource and starts its engine (on the world thread). */
    static void open(Store<EntityStore> store) {
        World world = store.getExternalData().getWorld();
        if (!world.isInThread()) {
            try {
                world.execute(() -> open(store));
                return;
            } catch (RuntimeException e) {
                // not running yet: open here
            }
        }
        HyTechGridResource saved = store.getResource(HyTechGridResource.type());
        OldNames.takeOver(saved, store.getResource(OldNames.OldGrid.type));
        WorldGrid g;
        Map<BlockPos, Boolean> pending;
        synchronized (GridWorld.class) {
            if (GRIDS.containsKey(world)) return;
            g = new WorldGrid(world, saved);
            saved.live = g;
            GRIDS.put(world, g);
            pending = PENDING.remove(world);
        }
        g.start(engines);
        g.markAll();
        if (pending != null) for (Map.Entry<BlockPos, Boolean> e : pending.entrySet()) g.mark(e.getKey(), e.getValue());
        LOGGER.atInfo().log("Networks of %s: %d blocks, %d elements, engine %s", world.getName(), g.graph().blockCount(),
                g.graph().elementCount(), g.core.running() ? "running" : "not running");
    }

    /** Stops a world's engine and leaves graph and snapshot in its resource for the final save. */
    static void close(Store<EntityStore> store) {
        World world = store.getExternalData().getWorld();
        WorldGrid g;
        synchronized (GridWorld.class) {
            g = GRIDS.remove(world);
            PENDING.remove(world);
        }
        if (g == null) return;
        HyTechGridResource r = store.getResource(HyTechGridResource.type());
        try {
            g.close(r);
        } catch (RuntimeException e) {
            LOGGER.atWarning().withCause(e).log("Closing the networks of %s failed", world.getName());
        } finally {
            r.live = null;
        }
    }

    /** Orientation must turn faces exactly like the server's RotationTuple; a mismatch is logged. */
    private static void checkOrientation() {
        try {
            for (int i = 0; i < 64; i++) {
                RotationTuple t = RotationTuple.get(i);
                Orientation o = Orientation.ofIndex(i);
                for (Face f : Face.values()) {
                    Vector3i v = new Vector3i(f.dx, f.dy, f.dz);
                    t.applyRotationTo(v);
                    if (Face.of(v.x, v.y, v.z) != o.toWorld(f)) {
                        LOGGER.atWarning().log("Orientation %d turns %s to %s, the server to %s,%s,%s", i, f, o.toWorld(f), v.x, v.y, v.z);
                        return;
                    }
                }
            }
        } catch (RuntimeException | LinkageError e) {
            LOGGER.atWarning().log("Could not check rotations against the server: %s", e);
        }
    }
}
