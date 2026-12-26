package com.karolex.hytech.grid.world;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

import org.joml.Vector3i;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.InteractionState;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.protocol.SoundCategory;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.modules.interaction.interaction.CooldownHandler;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.client.SimpleBlockInteraction;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.SoundUtil;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkGrid;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.ElementSpec;
import com.karolex.hytech.grid.api.GridEdit;
import com.karolex.hytech.grid.api.GridQuery;
import com.karolex.hytech.grid.api.Ids;
import com.karolex.hytech.grid.api.Reading;

/**
 * The player's use of one of our blocks ({@link Ids#USE}): cycle a setting (valve, pump, switch,
 * resistor, ...), read a gauge or tank, touch a bare wire,
 * fuel or crank a generator, mend a fuse, open a machine's window or an oscilloscope's screen, or get a short reading. See {@link Dispatch#use}.
 */
public final class HyTechUseInteraction extends SimpleBlockInteraction {
    public static final BuilderCodec<HyTechUseInteraction> CODEC =
            BuilderCodec.builder(HyTechUseInteraction.class, HyTechUseInteraction::new, SimpleBlockInteraction.CODEC).build();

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
        Dispatch.Use use = Dispatch.use(kind, HyTechProbeInteraction.sneaking(context, buffer));
        String held = ItemStack.isEmpty(itemInHand) ? "" : itemInHand.getItemId();
        if ((kind == ElementKind.WIRE || kind == ElementKind.CABLE) && EmbedInteraction.holdsHost(itemInHand)) {
            EmbedInteraction.around(grid, player, context, buffer, pos);
            return;
        }
        if (kind == ElementKind.FUSE && "Blown".equals(info.look()) && Supplies.wire(held)) use = Dispatch.Use.FUSE;
        Supplies.Desk desk = new Supplies.Desk(grid.core, grid.busy, grid::run, pos, text -> player.sendMessage(Message.raw(text)));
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
                if (Supplies.seconds(kind, itemInHand) > 0) {
                    desk.fuel(() -> Supplies.Pockets.of(player, kind), held, false, () -> grid.actions().sound(Ids.SFX_REFUEL, pos));
                } else {
                    desk.toggle(on -> {
                        grid.actions().sound(on ? Ids.SFX_SWITCH_ON : Ids.SFX_SWITCH_OFF, pos);
                        player.sendMessage(Message.raw(kind.id + ": " + (on ? "On" : "Off")));
                    });
                }
            }
            case CRANK -> {
                if (spec != null) grid.core.submit(new GridEdit.AddFuel(spec.id(), Dispatch.CRANK_SECONDS));
            }
            case FUSE -> {
                if (spec == null || !"Blown".equals(info.look())) {
                    answer(grid, player, spec, r -> Readouts.reading(spec, r));
                } else if (!Supplies.wire(held)) {
                    player.sendMessage(Message.raw("The fuse is blown: use it with a wire in your hand to mend it"));
                } else {
                    desk.mend(() -> Supplies.Pockets.of(player, kind), () -> grid.actions().sound(Ids.SFX_CLICK, pos));
                }
            }
            case SCOPE -> {
                Ref<EntityStore> who = context.getOwningEntity();
                if (spec != null && who != null) grid.run(() -> grid.openScope(who, player, pos));
            }
            case WINDOW -> {
                Ref<EntityStore> who = context.getOwningEntity();
                if (spec != null && who != null) grid.run(() -> grid.openMachine(who, player, pos, kind));
            }
            case READ -> answer(grid, player, spec, r -> Readouts.reading(spec, r));
        }
    }

    private static void cycle(WorldGrid grid, CommandBuffer<EntityStore> buffer, PlayerRef player, BlockPos pos, ElementKind kind,
                              String state) {
        BlockView.Info info = grid.graph().info(pos);
        if (info == null) return;
        Dispatch.Step step = Dispatch.step(kind, state, grid.cycles.getOrDefault(pos, true));
        String next = step.look();
        BlockPos host = grid.graph().host(pos);
        if (host != null && info.params().getOrDefault("button", 0.0) > 0.5 && next.equals("Off")) return; // it springs back by itself
        if (!set(grid, buffer, pos, info, next, step.up())) return;
        player.sendMessage(Message.raw(host != null && !grid.graph().embedded(host) ? "There is no wire inside the block behind it" : Readouts.cycled(kind, next)));
    }

    /** Shows the look a player chose, with its sound, and tells the engine; `up`: its value is higher than the last one's. */
    static boolean set(WorldGrid grid, ComponentAccessor<EntityStore> entities, BlockPos pos, BlockView.Info info, String next, boolean up) {
        ElementKind kind = info.kind();
        grid.spin.look(pos, info, next);
        if (!grid.actions().setState(pos, kind, next, up)) return false;
        grid.cycles.put(pos, up);
        // the graph reads the new look and sends its parameter to the engine
        grid.core.update(List.of(pos));
        // the only sound there is: setting the state plays nothing, and the blocks name no sound of their own
        int sound = WorldActions.soundIndex(MachineSounds.click(kind, info.params(), next));
        if (sound != 0) SoundUtil.playSoundEvent3d(sound, SoundCategory.SFX, pos.x() + 0.5, pos.y() + 0.5, pos.z() + 0.5, entities);
        grid.press(pos);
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
