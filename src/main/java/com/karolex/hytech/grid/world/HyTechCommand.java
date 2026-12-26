package com.karolex.hytech.grid.world;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;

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
import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.ElementSpec;
import com.karolex.hytech.grid.api.EngineStats;
import com.karolex.hytech.grid.api.GridQuery;
import com.karolex.hytech.grid.api.Ids;

/** The debug command {@code /hytech} ({@link Ids#COMMAND}): inspect, heat, stats, rebuild, selftest, meter, analyzer. */
final class HyTechCommand extends AbstractCommandCollection {
    HyTechCommand() {
        super(Ids.COMMAND, "HyTech networks: inspect, heat, stats, rebuild, selftest, meter, dials, analyzer");
        setPermissionGroups(HytalePermissionsProvider.GROUP_BUILDER);
        addSubCommand(new Inspect());
        addSubCommand(new HeatView());
        addSubCommand(new Stats());
        addSubCommand(new Rebuild());
        addSubCommand(new SelfTestCommand());
        addSubCommand(new Meter());
        addSubCommand(new Choice("dials", "How needles move, for everybody: turned smoothly, or made anew in steps if they stand still in your game", "steps", "smooth", (player, steps) -> Dials.anew = steps));
        addSubCommand(new Choice("analyzer", "What the analyzer draws with: box characters, or plain ones if boxes do not show", "boxes", "plain", (player, boxes) -> {
            if (boxes) ToolInteraction.Analyzer.BOXES.add(player);
            else ToolInteraction.Analyzer.BOXES.remove(player);
        }));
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

    /** Where the network of the targeted block makes heat. */
    static final class HeatView extends AbstractPlayerCommand {
        HeatView() {
            super("heat", "Show what the block you look at and its network turn into heat");
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef player, World world) {
            WorldGrid grid = grid(player, world);
            if (grid == null) return;
            Vector3i target = TargetUtil.getTargetBlock(ref, 10, store);
            grid.flush();
            ElementSpec spec = target == null ? null : grid.graph().elementAt(new BlockPos(target.x, target.y, target.z));
            if (spec == null) player.sendMessage(Message.raw("Look at a pipe, a cable or a machine"));
            else ToolInteraction.Analyzer.look(grid, spec, player, true);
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

    /** How the multimeter shows its value. */
    static final class Meter extends AbstractCommandCollection {
        Meter() {
            super("meter", "Settings of the multimeter");
            addSubCommand(new Shown());
        }

        static final class Shown extends AbstractPlayerCommand {
            private static final String VALUES = "1 (digits drawn as beams), 2 (a display of its own on the hand) or 3 (digits attached to you, seldom updated)";
            private final RequiredArg<String> value = withRequiredArg("value", VALUES, ArgTypes.STRING);

            Shown() {
                super("display", "How the multimeter shows its value to you, until the server stops");
            }

            @Override
            protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef player, World world) {
                MeterScreen.Kind d = Multimeters.choose(player.getUuid(), context.get(value));
                player.sendMessage(Message.raw(d == null ? "Say " + VALUES : "Multimeter display " + d.id));
            }
        }
    }

    /** A setting of the player with two values, until the server stops. */
    static final class Choice extends AbstractPlayerCommand {
        private final RequiredArg<String> value;
        private final String on, off;
        private final BiConsumer<UUID, Boolean> set;

        Choice(String name, String what, String on, String off, BiConsumer<UUID, Boolean> set) {
            super(name, what);
            this.on = on;
            this.off = off;
            this.set = set;
            value = withRequiredArg("value", on + " or " + off, ArgTypes.STRING);
        }

        @Override
        protected void execute(CommandContext context, Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef player, World world) {
            String v = context.get(value);
            boolean known = v.equalsIgnoreCase(on) || v.equalsIgnoreCase(off);
            if (known) set.accept(player.getUuid(), v.equalsIgnoreCase(on));
            player.sendMessage(Message.raw(known ? getName() + ": " + v : "Say " + on + " or " + off));
        }
    }

    /** Builds, checks and removes small test networks ({@link SelfTest}); works from the console too. */
    static final class SelfTestCommand extends AbstractWorldCommand {
        private final RequiredArg<String> mode = withRequiredArg("mode", "run, blocks, build, verify or clear", ArgTypes.STRING);

        SelfTestCommand() {
            super("selftest", "Build, check and remove small test networks in the air at 8 200 8 (run, blocks, phases, joints, meter, build, verify, clear)");
        }

        @Override
        protected void execute(CommandContext context, World world, Store<EntityStore> store) {
            SelfTest.start(world, context.get(mode), line -> context.sendMessage(Message.raw(line)));
        }
    }
}
