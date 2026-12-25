package com.karolex.hytech.grid.world;

import org.joml.Vector3d;
import org.joml.Vector3i;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.protocol.SoundCategory;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.entity.movement.MovementStatesComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.modules.interaction.interaction.CooldownHandler;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.SimpleInstantInteraction;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.client.SimpleBlockInteraction;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.SoundUtil;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkGrid;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.util.TargetUtil;
import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.Domain;
import com.karolex.hytech.grid.api.ElementSpec;
import com.karolex.hytech.grid.api.Face;
import com.karolex.hytech.grid.api.GridEdit.MeterMode;
import com.karolex.hytech.grid.api.GridQuery;
import com.karolex.hytech.grid.api.Ids;

/**
 * The multimeter ({@link Ids#PROBE}) used on a block: left click puts the black pin there, right click the red one; on water
 * blocks it tells head, pressure and flow. Crouching, wherever one clicks: right turns the dial, left takes the pins off.
 */
public final class HyTechProbeInteraction extends SimpleBlockInteraction {
    public static final BuilderCodec<HyTechProbeInteraction> CODEC =
            BuilderCodec.builder(HyTechProbeInteraction.class, HyTechProbeInteraction::new, SimpleBlockInteraction.CODEC).build();

    /** The same where no block was hit ({@link Ids#PROBE_AIR}): only the crouching clicks do something. */
    public static final class Air extends SimpleInstantInteraction {
        public static final BuilderCodec<Air> CODEC = BuilderCodec.builder(Air.class, Air::new, SimpleInstantInteraction.CODEC).build();

        @Override
        protected void firstRun(InteractionType type, InteractionContext context, CooldownHandler cooldownHandler) {
            CommandBuffer<EntityStore> buffer = context.getCommandBuffer();
            WorldGrid grid = buffer == null ? null : GridWorld.grid(buffer.getExternalData().getWorld());
            if (grid != null && sneaking(context, buffer)) dial(grid, type, context, buffer);
        }
    }

    @Override
    protected void interactWithBlock(World world, CommandBuffer<EntityStore> buffer, InteractionType type, InteractionContext context,
                                     ItemStack itemInHand, ChunkGrid chunkGrid, Vector3i target, CooldownHandler cooldownHandler) {
        WorldGrid grid = GridWorld.grid(world);
        PlayerRef player = HyTechUseInteraction.player(context, buffer);
        MeterMode mode = Multimeters.mode(itemInHand);
        if (grid == null || player == null || mode == null) return;
        if (sneaking(context, buffer)) {
            dial(grid, type, context, buffer);
            return;
        }
        BlockPos pos = new BlockPos(target.x, target.y, target.z);
        if (!chunkGrid.isMainChunkGrid()) return;
        grid.flush();
        ElementSpec spec = grid.graph().elementAt(pos);
        if (spec == null) return;
        boolean red = type == InteractionType.Secondary;
        if (spec.kind().domain == Domain.WATER && spec.ports().stream().noneMatch(p -> p.conductor().domain == Domain.ELECTRIC)) {
            int port = Readouts.nearestPort(spec, pos);
            if (port < 0) return;
            grid.core.query(new GridQuery.Element(spec.id())).whenComplete((r, t) -> grid.run(() ->
                    player.sendMessage(Message.raw(t != null ? "No reading: networks are not running" : Readouts.probe(spec, r, port, pos.y())))));
        } else {
            BlockPos cell = ToolInteraction.cell(context, pos);
            Face face = ToolInteraction.face(context);
            Vector3d hit = ToolInteraction.point(context);
            Vector3d point = hit != null && Aim.on(cell, hit) ? hit : MeterPin.middle(cell, face);
            // the handle leans from the surface towards the player
            Vector3d out = new Vector3d(TargetUtil.getLook(context.getOwningEntity(), buffer).getPosition()).sub(point).normalize();
            if (face != null) out.add(face.dx, face.dy, face.dz);
            if (out.lengthSquared() < 1e-6) out.set(0, 1, 0);
            grid.run(() -> {
                if (!grid.meters.touch(player, mode, red, cell, point, out)) player.sendMessage(Message.raw("Nothing to measure here"));
            });
        }
        click(player, Ids.SFX_PROBE);
    }

    /** Crouching: right click turns the dial, left click takes the pins off. */
    private static void dial(WorldGrid grid, InteractionType type, InteractionContext context, CommandBuffer<EntityStore> buffer) {
        PlayerRef player = HyTechUseInteraction.player(context, buffer);
        ItemStack held = context.getHeldItem();
        if (player == null || Multimeters.mode(held) == null) return;
        if (type == InteractionType.Secondary) {
            if (context.getHeldItemContainer() == null) return;
            ItemStack turned = Multimeters.turned(held);
            context.getHeldItemContainer().setItemStackForSlot(context.getHeldItemSlot(), turned);
            context.setHeldItem(turned);
        } else {
            Ref<EntityStore> who = context.getOwningEntity();
            grid.run(() -> {
                if (who != null && who.isValid()) grid.meters.takeOff(player, who, held);
            });
        }
        click(player, Ids.SFX_CLICK);
    }

    private static void click(PlayerRef player, String sound) {
        int i = WorldActions.soundIndex(sound);
        if (i != 0) SoundUtil.playSoundEvent2dToPlayer(player, i, SoundCategory.SFX);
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
