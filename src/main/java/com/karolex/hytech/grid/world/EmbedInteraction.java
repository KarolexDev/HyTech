package com.karolex.hytech.grid.world;

import org.joml.Vector3i;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.GameMode;
import com.hypixel.hytale.protocol.InteractionState;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.protocol.WaitForDataFrom;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.entity.InteractionContext;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.modules.interaction.interaction.CooldownHandler;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.client.SimpleBlockInteraction;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkGrid;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.Ids;

/**
 * Wires into blocks, decided by the server: the game's own placing puts a block into a wire's cell only if that block
 * says so (PlaceInEmptyBlocks), which stone and planks do not. Our own blocks are placed without asking the block that
 * was clicked (tools/hytech/emit.py), so {@link Around} never gets in their way.
 */
public abstract class EmbedInteraction extends SimpleBlockInteraction {
    /** A right click on a wire or cable ({@link Ids#EMBED}): the full block in the hand goes around it. */
    public static final class Around extends EmbedInteraction {
        public static final BuilderCodec<Around> CODEC = BuilderCodec.builder(Around.class, Around::new, SimpleBlockInteraction.CODEC).build();

        @Override
        protected boolean apply(WorldGrid grid, PlayerRef player, InteractionContext context, CommandBuffer<EntityStore> buffer, BlockPos at) {
            return around(grid, player, context, buffer, at);
        }
    }

    /** The use key on a block with a wire or cable in the hand ({@link Ids#INSERT}): it goes into that block. */
    public static final class Into extends EmbedInteraction {
        public static final BuilderCodec<Into> CODEC = BuilderCodec.builder(Into.class, Into::new, SimpleBlockInteraction.CODEC).build();

        @Override
        protected boolean apply(WorldGrid grid, PlayerRef player, InteractionContext context, CommandBuffer<EntityStore> buffer, BlockPos at) {
            return done(grid, player, context, buffer, at, grid.embedding.into(at, context.getHeldItem()), "The wire is inside the block now");
        }
    }

    /** The client waits for the answer: a guess of its own would show a second block for a moment. */
    @Override
    public WaitForDataFrom getWaitForDataFrom() {
        return WaitForDataFrom.Server;
    }

    protected abstract boolean apply(WorldGrid grid, PlayerRef player, InteractionContext context, CommandBuffer<EntityStore> buffer, BlockPos at);

    static boolean holdsHost(ItemStack held) {
        String key = ItemStack.isEmpty(held) ? null : held.getBlockKey();
        return key != null && WorldBlocks.host(BlockType.getAssetMap().getAsset(key));
    }

    static boolean around(WorldGrid grid, PlayerRef player, InteractionContext context, CommandBuffer<EntityStore> buffer, BlockPos at) {
        ItemStack held = context.getHeldItem();
        if (!holdsHost(held)) return false; // lamps, torches and the like are placed beside the wire as usual
        if (grid.embedding.echo(context.getOwningEntity())) return true;
        grid.embedding.clicked(context.getOwningEntity());
        return done(grid, player, context, buffer, at, grid.embedding.around(at, held), null);
    }

    /** Says why it failed, or takes one item out of the hand (not in creative mode). */
    private static boolean done(WorldGrid grid, PlayerRef player, InteractionContext context, CommandBuffer<EntityStore> buffer, BlockPos at,
                                String why, String said) {
        String text = why == null ? said : why;
        if (text != null) player.sendMessage(Message.raw(text));
        if (why != null) return false;
        Ref<EntityStore> who = context.getOwningEntity();
        Player p = who == null || !who.isValid() ? null : buffer.getComponent(who, Player.getComponentType());
        if (context.getHeldItemContainer() != null && (p == null || p.getGameMode() != GameMode.Creative))
            context.getHeldItemContainer().removeItemStackFromSlot(context.getHeldItemSlot(), context.getHeldItem(), 1);
        grid.actions().sound(Ids.SFX_CLICK, at);
        return true;
    }

    @Override
    protected void interactWithBlock(World world, CommandBuffer<EntityStore> buffer, InteractionType type, InteractionContext context,
                                     ItemStack itemInHand, ChunkGrid chunkGrid, Vector3i target, CooldownHandler cooldownHandler) {
        WorldGrid grid = GridWorld.grid(world);
        PlayerRef player = HyTechUseInteraction.player(context, buffer);
        if (grid == null || player == null || !chunkGrid.isMainChunkGrid()
                || !apply(grid, player, context, buffer, new BlockPos(target.x, target.y, target.z)))
            context.getState().state = InteractionState.Failed;
    }

    @Override
    protected void simulateInteractWithBlock(InteractionType type, InteractionContext context, ItemStack itemInHand, World world,
                                             ChunkGrid chunkGrid, Vector3i target) {
    }
}
