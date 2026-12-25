package com.karolex.hydrodynamics.grid.world;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import org.joml.Vector3i;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.BlockPosition;
import com.hypixel.hytale.protocol.InteractionState;
import com.hypixel.hytale.protocol.InteractionSyncData;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.modules.interaction.interaction.CooldownHandler;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.client.SimpleBlockInteraction;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkGrid;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.karolex.hydrodynamics.grid.api.BlockPos;
import com.karolex.hydrodynamics.grid.api.Domain;
import com.karolex.hydrodynamics.grid.api.ElementKind;
import com.karolex.hydrodynamics.grid.api.ElementSpec;
import com.karolex.hydrodynamics.grid.api.Face;
import com.karolex.hydrodynamics.grid.api.GridQuery;
import com.karolex.hydrodynamics.grid.api.Ids;
import com.karolex.hydrodynamics.grid.api.Link;
import com.karolex.hydrodynamics.grid.api.Reading;

/** The handheld tools: wrench, wire cutters and grid analyzer, used on one of our blocks. */
public abstract class ToolInteraction extends SimpleBlockInteraction {
    /** The analyzer looks at no more elements than this. */
    private static final int MAX_ELEMENTS = 2000;

    /** The block clicked, and who clicked it. */
    protected record Hit(WorldGrid grid, BlockPos pos, BlockView.Info info, PlayerRef player, Ref<EntityStore> who, boolean sneaking,
               ItemStack held, CommandBuffer<EntityStore> buffer, InteractionContext context, BlockPos cell, Face face) {
        void say(String text) {
            player.sendMessage(Message.raw(text));
        }
    }

    protected abstract boolean apply(Hit hit);

    @Override
    protected void interactWithBlock(World world, CommandBuffer<EntityStore> buffer, InteractionType type, InteractionContext context,
                                     ItemStack itemInHand, ChunkGrid chunkGrid, Vector3i target, CooldownHandler cooldownHandler) {
        WorldGrid grid = GridWorld.grid(world);
        BlockPos pos = new BlockPos(target.x, target.y, target.z);
        BlockView.Info info = grid == null || !chunkGrid.isMainChunkGrid() ? null : grid.view.at(pos);
        PlayerRef player = HydroUseInteraction.player(context, buffer);
        if (info == null || player == null) {
            context.getState().state = InteractionState.Failed;
            return;
        }
        grid.flush();
        Hit hit = new Hit(grid, pos, info, player, context.getOwningEntity(), HydroProbeInteraction.sneaking(context, buffer), itemInHand, buffer, context, cell(context, pos), face(context));
        if (!apply(hit)) context.getState().state = InteractionState.Failed;
    }

    /** The cell of the block that was clicked. */
    private static BlockPos cell(InteractionContext context, BlockPos origin) {
        BlockPosition raw = context.getTargetBlockRawInChunkGrid();
        return raw == null ? origin : new BlockPos(raw.x, raw.y, raw.z);
    }

    /** The side that was clicked, or null if the client did not say. */
    private static Face face(InteractionContext context) {
        InteractionSyncData client = context.getClientState();
        return client == null || client.blockFace == null ? null : switch (client.blockFace) {
            case Up -> Face.UP;
            case Down -> Face.DOWN;
            case North -> Face.NORTH;
            case South -> Face.SOUTH;
            case East -> Face.EAST;
            case West -> Face.WEST;
            case None -> null;
        };
    }

    @Override
    protected void simulateInteractWithBlock(InteractionType type, InteractionContext context, ItemStack itemInHand, World world,
                                             ChunkGrid chunkGrid, Vector3i target) {
    }

    /**
     * Mends a torn pipe, moves a cable with fewer phases to the next phase of a 3-phase face, or turns a device a quarter
     * turn; sneaking, takes the block up as an item.
     */
    public static final class Wrench extends ToolInteraction {
        public static final BuilderCodec<Wrench> CODEC = BuilderCodec.builder(Wrench.class, Wrench::new, SimpleBlockInteraction.CODEC).build();

        @Override
        protected boolean apply(Hit hit) {
            WorldActions actions = hit.grid().actions();
            if (hit.sneaking()) {
                actions.takeUp(hit.pos(), hit.who(), hit.held(), hit.buffer());
            } else if (hit.info().params().getOrDefault("ruptured", 0.0) > 0.5) {
                if (!actions.mend(hit.pos())) return false;
                hit.say("The pipe is whole again");
            } else if (nextPhase(hit)) {
                // done
            } else if (hit.info().kind().shape != ElementKind.Shape.DEVICE) {
                hit.say("Pipes, wires and tanks turn by themselves. Sneak and use the wrench to take one up");
                return false;
            } else if (!actions.turn(hit.pos())) {
                hit.say("No room to turn it");
                return false;
            }
            actions.sound(Ids.SFX_WRENCH, hit.pos());
            return true;
        }
    }

    /** Moves the cable at the clicked side to the next phase; false if there is nothing to choose. */
    private static boolean nextPhase(Hit hit) {
        BlockGraph graph = hit.grid().graph();
        BlockGraph.PhaseFace f = graph.phaseFace(hit.cell(), hit.face());
        if (f == null) return false;
        int next = graph.phase(f.cell(), f.face()) % f.phases() + 1;
        hit.grid().core.setPhase(f.cell(), f.face(), next);
        hit.say("This cable now carries " + Readouts.phases(next, f.cable(), f.phases()));
        return true;
    }

    /** Cuts a wire or cable without a shock, and takes it up; at a pole, takes down its lines. */
    public static final class Cutters extends ToolInteraction {
        public static final BuilderCodec<Cutters> CODEC = BuilderCodec.builder(Cutters.class, Cutters::new, SimpleBlockInteraction.CODEC).build();

        @Override
        protected boolean apply(Hit hit) {
            ElementKind k = hit.info().kind();
            if (k == ElementKind.POLE) {
                if (hit.grid().actions().unhang(hit.pos(), hit)) return true;
                hit.say("No line hangs here");
                return false;
            }
            if (k.domain != Domain.ELECTRIC || k.shape != ElementKind.Shape.CHAIN) {
                hit.say("The cutters cut wires and cables only");
                return false;
            }
            hit.grid().actions().takeUp(hit.pos(), hit.who(), hit.held(), hit.buffer());
            hit.grid().actions().sound(Ids.SFX_CUT, hit.pos());
            return true;
        }
    }

    /** Sums up the whole network a block belongs to. */
    public static final class Analyzer extends ToolInteraction {
        public static final BuilderCodec<Analyzer> CODEC = BuilderCodec.builder(Analyzer.class, Analyzer::new, SimpleBlockInteraction.CODEC).build();

        @Override
        protected boolean apply(Hit hit) {
            WorldGrid grid = hit.grid();
            ElementSpec start = grid.graph().elementAt(hit.pos());
            if (start == null) return false;
            List<ElementSpec> net = network(grid.graph(), start, MAX_ELEMENTS);
            List<CompletableFuture<Reading>> asked = new ArrayList<>();
            for (ElementSpec e : net) asked.add(grid.core.query(new GridQuery.Element(e.id())).exceptionally(t -> null));
            CompletableFuture.allOf(asked.toArray(CompletableFuture[]::new)).whenComplete((v, t) -> {
                List<Reading> readings = new ArrayList<>();
                for (CompletableFuture<Reading> f : asked) readings.add(f.join());
                List<String> lines = Readouts.network(net, readings);
                grid.run(() -> lines.forEach(hit::say));
            });
            grid.actions().sound(Ids.SFX_PROBE, hit.pos());
            return true;
        }
    }

    /** Every element linked to `start`, itself first. */
    static List<ElementSpec> network(BlockGraph graph, ElementSpec start, int max) {
        Set<Long> seen = new LinkedHashSet<>(List.of(start.id()));
        Deque<Long> open = new ArrayDeque<>(seen);
        while (!open.isEmpty() && seen.size() < max) {
            long id = open.poll();
            for (Link l : graph.links(id)) {
                long other = l.a() == id ? l.b() : l.a();
                if (seen.add(other)) open.add(other);
            }
        }
        List<ElementSpec> out = new ArrayList<>();
        for (long id : seen) if (graph.element(id) != null) out.add(graph.element(id));
        return out;
    }
}
