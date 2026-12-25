package com.karolex.hydrodynamics.grid.world;

import java.util.concurrent.CompletableFuture;

import org.joml.Vector3i;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.InteractionState;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.protocol.SoundCategory;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.entity.movement.MovementStatesComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.modules.interaction.interaction.CooldownHandler;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.client.SimpleBlockInteraction;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.SoundUtil;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkGrid;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.karolex.hydrodynamics.grid.api.BlockPos;
import com.karolex.hydrodynamics.grid.api.Domain;
import com.karolex.hydrodynamics.grid.api.ElementSpec;
import com.karolex.hydrodynamics.grid.api.GridQuery;
import com.karolex.hydrodynamics.grid.api.Ids;
import com.karolex.hydrodynamics.grid.api.Reading;

/**
 * The multimeter ({@link Ids#PROBE}): potential to earth and current (or head, pressure and flow) at
 * the port nearest the probed block. Sneak + use stores a reference; the next use shows the difference
 * to it; sneak + use again clears it.
 */
public final class HydroProbeInteraction extends SimpleBlockInteraction {
    public static final BuilderCodec<HydroProbeInteraction> CODEC =
            BuilderCodec.builder(HydroProbeInteraction.class, HydroProbeInteraction::new, SimpleBlockInteraction.CODEC).build();

    @Override
    protected void interactWithBlock(World world, CommandBuffer<EntityStore> buffer, InteractionType type, InteractionContext context,
                                     ItemStack itemInHand, ChunkGrid chunkGrid, Vector3i target, CooldownHandler cooldownHandler) {
        WorldGrid grid = GridWorld.grid(world);
        BlockPos pos = new BlockPos(target.x, target.y, target.z);
        PlayerRef player = HydroUseInteraction.player(context, buffer);
        if (grid == null || player == null || !chunkGrid.isMainChunkGrid() || grid.view.at(pos) == null) {
            context.getState().state = InteractionState.Failed;
            return;
        }
        grid.flush();
        ElementSpec spec = grid.graph().elementAt(pos);
        if (spec == null || spec.ports().isEmpty()) return;
        int port = Readouts.nearestPort(spec, pos);
        Domain domain = spec.kind().domain;
        int beep = WorldActions.soundIndex(Ids.SFX_PROBE);
        if (beep != 0) SoundUtil.playSoundEvent2dToPlayer(player, beep, SoundCategory.SFX);

        Dispatch.ProbeMemory memory = grid.probes;
        switch (memory.step(player.getUuid(), sneaking(context, buffer))) {
            case CLEAR -> {
                memory.clear(player.getUuid());
                player.sendMessage(Message.raw("Reference cleared"));
            }
            case STORE -> read(grid, player, spec.id(), r -> {
                double v = Readouts.probeValue(r, port);
                memory.store(player.getUuid(), new Dispatch.Reference(pos, spec.id(), port, domain, v, Readouts.probeIm(r, port)));
                return Readouts.ac(r) ? "Reference set: " + Readouts.phasor(v, Readouts.probeIm(r, port)) : Readouts.probeStored(domain, v);
            });
            case MEASURE -> read(grid, player, spec.id(), r -> Readouts.probe(spec, r, port, pos.y()));
            case DIFFERENCE -> {
                Dispatch.Reference ref = memory.get(player.getUuid());
                if (ref.domain() != domain) {
                    player.sendMessage(Message.raw("The reference is in the other kind of network"));
                    return;
                }
                CompletableFuture<Reading> here = grid.core.query(new GridQuery.Element(spec.id()));
                CompletableFuture<double[]> there = grid.core.query(new GridQuery.Element(ref.element()))
                        .thenApply(r -> new double[]{Readouts.probeValue(r, ref.port()), Readouts.probeIm(r, ref.port())})
                        .exceptionally(t -> new double[]{ref.value(), ref.im()});
                here.thenCombine(there, (r, v) -> Readouts.ac(r)
                                ? Readouts.probeDifference(Readouts.probeValue(r, port), Readouts.probeIm(r, port), v[0], v[1])
                                : Readouts.probeDifference(domain, Readouts.probeValue(r, port), v[0]))
                        .whenComplete((text, t) -> grid.run(() -> player.sendMessage(Message.raw(t != null ? "No reading: networks are not running" : text))));
            }
        }
    }

    private interface Text {
        String of(Reading r);
    }

    private static void read(WorldGrid grid, PlayerRef player, long element, Text text) {
        grid.core.query(new GridQuery.Element(element)).whenComplete((r, t) ->
                grid.run(() -> player.sendMessage(Message.raw(t != null ? "No reading: networks are not running" : text.of(r)))));
    }

    static boolean sneaking(InteractionContext context, CommandBuffer<EntityStore> buffer) {
        Ref<EntityStore> ref = context.getOwningEntity();
        if (ref == null) ref = context.getEntity();
        if (ref == null || !ref.isValid()) return false;
        MovementStatesComponent m = buffer.getComponent(ref, MovementStatesComponent.getComponentType());
        return m != null && m.getMovementStates() != null && m.getMovementStates().crouching;
    }

    @Override
    protected void simulateInteractWithBlock(InteractionType type, InteractionContext context, ItemStack itemInHand, World world,
                                             ChunkGrid chunkGrid, Vector3i target) {
    }
}
