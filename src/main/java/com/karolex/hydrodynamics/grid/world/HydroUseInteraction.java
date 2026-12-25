package com.karolex.hydrodynamics.grid.world;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

import org.joml.Vector3i;

import com.hypixel.hytale.assetstore.map.AssetMapWithIndexes;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.InteractionState;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.protocol.SoundCategory;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.modules.interaction.interaction.CooldownHandler;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.client.SimpleBlockInteraction;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.SoundUtil;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkGrid;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.protocol.GameMode;
import com.hypixel.hytale.protocol.ItemResourceType;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.karolex.hydrodynamics.grid.api.BlockPos;
import com.karolex.hydrodynamics.grid.api.ElementKind;
import com.karolex.hydrodynamics.grid.api.ElementSpec;
import com.karolex.hydrodynamics.grid.api.GridEdit;
import com.karolex.hydrodynamics.grid.api.GridQuery;
import com.karolex.hydrodynamics.grid.api.Ids;
import com.karolex.hydrodynamics.grid.api.Reading;

/**
 * The player's use of one of our blocks ({@link Ids#USE}): cycle a setting (valve, pump, switch,
 * resistor, ...), read a gauge or tank, touch a bare wire,
 * fuel or crank a generator, mend a fuse, open an oscilloscope's screen, or get a short reading. See {@link Dispatch#use}.
 */
public final class HydroUseInteraction extends SimpleBlockInteraction {
    public static final BuilderCodec<HydroUseInteraction> CODEC =
            BuilderCodec.builder(HydroUseInteraction.class, HydroUseInteraction::new, SimpleBlockInteraction.CODEC).build();

    @Override
    protected void interactWithBlock(World world, CommandBuffer<EntityStore> buffer, InteractionType type, InteractionContext context,
                                     ItemStack itemInHand, ChunkGrid chunkGrid, Vector3i target, CooldownHandler cooldownHandler) {
        WorldGrid grid = GridWorld.grid(world);
        BlockPos pos = new BlockPos(target.x, target.y, target.z);
        BlockView.Info info = grid == null || !chunkGrid.isMainChunkGrid() ? null : grid.view.at(pos);
        PlayerRef player = player(context, buffer);
        if (info == null || player == null) {
            context.getState().state = InteractionState.Failed;
            return;
        }
        grid.flush();
        ElementSpec spec = grid.graph().elementAt(pos);
        ElementKind kind = info.kind();
        Dispatch.Use use = Dispatch.use(kind);
        if (use == Dispatch.Use.TOUCH && info.params().getOrDefault("insulated", 0.0) > 0.5) use = Dispatch.Use.READ;
        switch (use) {
            case CYCLE -> cycle(grid, buffer, player, pos, kind, info.look());
            case TOUCH -> {
                if (spec != null)
                    grid.core.submit(new GridEdit.Touch(spec.id(), Readouts.nearestPort(spec, pos), player.getUuid(),
                            Dispatch.TOUCH_OHMS, Dispatch.TOUCH_SECONDS));
            }
            case GAUGE -> answer(grid, player, spec, r -> Readouts.gauge(spec, r));
            case TANK -> answer(grid, player, spec, Readouts::tank);
            case FUEL -> {
                double quality = fuel(itemInHand);
                if (spec == null || quality <= 0) {
                    answer(grid, player, spec, r -> Readouts.reading(spec, r));
                } else {
                    if (!takeOne(context, buffer, itemInHand)) return;
                    double seconds = quality * Dispatch.FUEL_SECONDS;
                    grid.core.submit(new GridEdit.AddFuel(spec.id(), seconds));
                    grid.actions().sound(Ids.SFX_REFUEL, pos);
                    answer(grid, player, spec, r -> "Fuel for " + Readouts.num(seconds) + " s added. " + Readouts.reading(spec, r));
                }
            }
            case CRANK -> {
                if (spec != null) grid.core.submit(new GridEdit.AddFuel(spec.id(), Dispatch.CRANK_SECONDS));
            }
            case FUSE -> {
                if (spec == null || !"Blown".equals(info.look())) {
                    answer(grid, player, spec, r -> Readouts.reading(spec, r));
                } else if (ItemStack.isEmpty(itemInHand) || !itemInHand.getItemId().startsWith(Ids.WIRE)) {
                    player.sendMessage(Message.raw("The fuse is blown: use it with a wire in your hand to mend it"));
                } else if (takeOne(context, buffer, itemInHand)) {
                    grid.core.submit(new GridEdit.SetParam(spec.id(), "closed", 1));
                    grid.actions().sound(Ids.SFX_CLICK, pos);
                    player.sendMessage(Message.raw("Fuse mended"));
                }
            }
            case SCOPE -> {
                Ref<EntityStore> who = context.getOwningEntity();
                if (spec != null && who != null) grid.run(() -> grid.openScope(who, player, pos));
            }
            case READ -> answer(grid, player, spec, r -> Readouts.reading(spec, r));
        }
    }

    private static void cycle(WorldGrid grid, CommandBuffer<EntityStore> buffer, PlayerRef player, BlockPos pos, ElementKind kind,
                              String state) {
        String next = kind.nextLook(Dispatch.lookName(kind, state));
        if (!grid.actions().setState(pos, kind, next)) return;
        // the graph reads the new look and sends its parameter to the engine
        grid.core.update(List.of(pos));
        // setting the state directly plays nothing: play the new state's sound as the vanilla state change does
        BlockType now = grid.view.blockType(pos);
        int sound = now == null ? 0 : now.getInteractionSoundEventIndex();
        if (sound == 0 || sound == AssetMapWithIndexes.NOT_FOUND) sound = WorldActions.soundIndex(kind == ElementKind.VALVE || kind == ElementKind.SPRING ? Ids.SFX_VALVE : Ids.SFX_CLICK);
        if (sound != 0) SoundUtil.playSoundEvent3d(sound, SoundCategory.SFX, pos.x() + 0.5, pos.y() + 0.5, pos.z() + 0.5, buffer);
        player.sendMessage(Message.raw(Readouts.cycled(kind, next)));
    }

    /** The held item's fuel value, 0 if a furnace would not burn it. */
    private static double fuel(ItemStack held) {
        if (ItemStack.isEmpty(held) || held.getItem().getResourceTypes() == null) return 0;
        for (ItemResourceType t : held.getItem().getResourceTypes()) if ("Fuel".equals(t.id)) return held.getItem().getFuelQuality();
        return 0;
    }

    /** Takes one of the held items away (players in creative mode keep it); false if it is gone. */
    static boolean takeOne(InteractionContext context, CommandBuffer<EntityStore> buffer, ItemStack held) {
        Ref<EntityStore> ref = context.getOwningEntity();
        Player player = ref == null ? null : buffer.getComponent(ref, Player.getComponentType());
        if (player != null && player.getGameMode() == GameMode.Creative) return true;
        if (context.getHeldItemContainer() == null) return false;
        var taken = context.getHeldItemContainer().removeItemStackFromSlot(context.getHeldItemSlot(), held, 1);
        if (!taken.succeeded()) return false;
        context.setHeldItem(taken.getSlotAfter());
        return true;
    }

    /** Queries the element and sends the text to the player, on the world thread. */
    static void answer(WorldGrid grid, PlayerRef player, ElementSpec spec, Function<Reading, String> text) {
        if (spec == null) return;
        CompletableFuture<Reading> f = grid.core.query(new GridQuery.Element(spec.id()));
        f.whenComplete((r, t) -> grid.run(() -> player.sendMessage(Message.raw(t != null ? "No reading: networks are not running" : text.apply(r)))));
    }

    static PlayerRef player(InteractionContext context, CommandBuffer<EntityStore> buffer) {
        Ref<EntityStore> ref = context.getOwningEntity();
        if (ref == null) ref = context.getEntity();
        return ref == null || !ref.isValid() ? null : buffer.getComponent(ref, PlayerRef.getComponentType());
    }

    @Override
    protected void simulateInteractWithBlock(InteractionType type, InteractionContext context, ItemStack itemInHand, World world,
                                             ChunkGrid chunkGrid, Vector3i target) {
    }
}
