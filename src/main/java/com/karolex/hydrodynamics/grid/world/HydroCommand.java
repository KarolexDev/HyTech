package com.karolex.hydrodynamics.grid.world;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.joml.Vector3i;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractCommandCollection;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractWorldCommand;
import com.hypixel.hytale.server.core.command.system.arguments.system.RequiredArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.server.core.permissions.provider.HytalePermissionsProvider;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.section.ChunkSection;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkGrid;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.util.TargetUtil;
import com.karolex.hydrodynamics.grid.api.BlockPos;
import com.karolex.hydrodynamics.grid.api.ElementSpec;
import com.karolex.hydrodynamics.grid.api.EngineStats;
import com.karolex.hydrodynamics.grid.api.GridQuery;
import com.karolex.hydrodynamics.grid.api.Ids;

/** The debug command {@code /hydro} ({@link Ids#COMMAND}): inspect, stats, rebuild, selftest. */
final class HydroCommand extends AbstractCommandCollection {
    HydroCommand() {
        super(Ids.COMMAND, "Hydrodynamics networks: inspect, stats, rebuild, selftest");
        setPermissionGroups(HytalePermissionsProvider.GROUP_BUILDER);
        addSubCommand(new Inspect());
        addSubCommand(new Stats());
        addSubCommand(new Rebuild());
        addSubCommand(new SelfTestCommand());
    }

    private static void send(PlayerRef player, List<String> lines) {
        for (String line : lines) player.sendMessage(Message.raw(line));
    }

    private static WorldGrid grid(PlayerRef player, World world) {
        WorldGrid g = GridWorld.grid(world);
        if (g == null) player.sendMessage(Message.raw("No networks in this world"));
        return g;
    }

    /** The targeted block's element, its ports and links, and the engine's reading. */
    static final class Inspect extends AbstractPlayerCommand {
        Inspect() {
            super("inspect", "Show the network element of the block you look at");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef player, World world) {
            WorldGrid grid = grid(player, world);
            if (grid == null) return;
            Vector3i target = TargetUtil.getTargetBlock(ref, 10, store);
            if (target == null) {
                player.sendMessage(Message.raw("Look at a block"));
                return;
            }
            grid.flush();
            BlockPos pos = new BlockPos(target.x, target.y, target.z);
            ElementSpec spec = grid.graph().elementAt(pos);
            if (spec == null) {
                player.sendMessage(Message.raw("No network block at " + pos));
                return;
            }
            long id = spec.id();
            send(player, Readouts.inspect(spec, grid.graph().links(id), i -> grid.graph().sealed(id, i), null));
            grid.core.query(new GridQuery.Element(id)).whenComplete((r, t) -> grid.run(() -> {
                if (t != null) player.sendMessage(Message.raw("No reading: " + t.getMessage()));
                else send(player, Readouts.readingLines(r));
            }));
        }
    }

    /** Graph and engine sizes. */
    static final class Stats extends AbstractPlayerCommand {
        Stats() {
            super("stats", "Show the size of this world's networks and the engine's counters");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef player, World world) {
            WorldGrid grid = grid(player, world);
            if (grid == null) return;
            BlockGraph g = grid.graph();
            int blocks = g.blockCount(), elements = g.elementCount(), links = g.linkCount();
            grid.core.query(new GridQuery.Stats()).whenComplete((EngineStats s, Throwable t) -> grid.run(() -> {
                send(player, Readouts.stats(s, blocks, elements, links));
                if (t != null) player.sendMessage(Message.raw("Engine: not running"));
            }));
        }
    }

    /** Regroups everything from the loaded chunks. */
    static final class Rebuild extends AbstractPlayerCommand {
        Rebuild() {
            super("rebuild", "Rebuild this world's networks from the loaded chunks");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef player, World world) {
            WorldGrid grid = grid(player, world);
            if (grid == null) return;
            grid.flush();
            Store<ChunkStore> chunks = world.getChunkStore().getStore();
            List<int[]> sections = new ArrayList<>();
            chunks.forEachChunk(ChunkSection.getComponentType(), (chunk, buffer) -> {
                for (int i = 0; i < chunk.size(); i++) {
                    ChunkGrid parent = ChunkGrid.getParentChunkGrid(buffer, chunk.getReferenceTo(i));
                    if (parent != null && !parent.isMainChunkGrid()) continue;
                    ChunkSection s = chunk.getComponent(i, ChunkSection.getComponentType());
                    if (s != null) sections.add(new int[]{s.getX(), s.getY(), s.getZ()});
                }
            });
            Set<BlockPos> found = new LinkedHashSet<>();
            for (int[] s : sections) found.addAll(grid.view.scan(s[0], s[1], s[2]));
            int before = grid.graph().elementCount();
            var change = grid.core.rebuildAll(found);
            player.sendMessage(Message.raw("Rebuilt from " + sections.size() + " loaded sections: " + found.size() + " blocks found, "
                    + before + " -> " + grid.graph().elementCount() + " elements (" + change.removed().size() + " removed, "
                    + change.added().size() + " added, " + change.linksAdded().size() + " links added, "
                    + change.linksRemoved().size() + " removed)"));
            int unloaded = grid.graph().blockCount() - (int) grid.graph().blocks().stream().filter(grid.view::loaded).count();
            if (unloaded > 0)
                player.sendMessage(Message.raw(unloaded + " known blocks lie in unloaded chunks and keep their last known state"));
        }
    }

    /** Builds, checks and removes small test networks ({@link SelfTest}); works from the console too. */
    static final class SelfTestCommand extends AbstractWorldCommand {
        private final RequiredArg<String> mode = withRequiredArg("mode", "run, blocks, build, verify or clear", ArgTypes.STRING);

        SelfTestCommand() {
            super("selftest", "Build, check and remove small test networks in the air at 8 200 8 (run, blocks, phases, build, verify, clear)");
        }

        @Override
        protected void execute(CommandContext context, World world, Store<EntityStore> store) {
            SelfTest.start(world, context.get(mode), line -> context.sendMessage(Message.raw(line)));
        }
    }
}
