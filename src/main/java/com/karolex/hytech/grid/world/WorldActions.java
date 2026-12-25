package com.karolex.hytech.grid.world;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import org.bson.BsonArray;
import org.bson.BsonDocument;
import org.bson.BsonDouble;
import org.bson.BsonInt32;
import org.bson.BsonString;
import org.joml.Vector3d;
import org.joml.Vector3i;

import com.hypixel.hytale.assetstore.map.AssetMapWithIndexes;
import com.hypixel.hytale.codec.ExtraInfo;
import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.protocol.SoundCategory;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.asset.type.soundevent.config.SoundEvent;
import com.hypixel.hytale.server.core.entity.ExplosionConfig;
import com.hypixel.hytale.server.core.entity.ExplosionUtils;
import com.hypixel.hytale.server.core.modules.entity.damage.Damage;
import com.hypixel.hytale.server.core.modules.entity.item.ItemComponent;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageCause;
import com.hypixel.hytale.server.core.modules.entity.damage.DamageSystems;
import com.hypixel.hytale.server.core.modules.interaction.BlockHarvestUtils;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.client.ExplodeInteraction;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.ParticleUtil;
import com.hypixel.hytale.server.core.universe.world.SetBlockSettings;
import com.hypixel.hytale.server.core.universe.world.SoundUtil;
import com.hypixel.hytale.server.core.universe.world.chunk.BlockOperations;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.universe.world.storage.GetChunkFlags;
import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.Domain;
import com.karolex.hytech.grid.api.ElementKind;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.util.TargetUtil;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.math.vector.Vector3iUtil;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.RotationTuple;
import com.hypixel.hytale.server.core.universe.world.connectedblocks.ConnectedBlocksUtil;
import com.hypixel.hytale.server.core.util.FillerBlockUtil;
import com.karolex.hytech.grid.api.Face;
import com.karolex.hytech.grid.api.ElementSpec;
import com.karolex.hytech.grid.api.Ids;
import com.karolex.hytech.grid.api.WorldAction;

/**
 * Carries out the engine's {@link WorldAction}s on the world thread. Before a block changes it must
 * still be ours and of the element's kind; destroyed blocks are marked for the graph at once
 * (sections that do not tick fire no block events). Overloads in unloaded chunks load them first.
 */
final class WorldActions {
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();
    /** Players this close to `at` get messages without a player. */
    static final double NEAR = 24;
    private static final int REMOVE = SetBlockSettings.NO_DROP_ITEMS | SetBlockSettings.NO_SEND_AUDIO | SetBlockSettings.PERFORM_BLOCK_UPDATE;
    private static final String SHOCK_DEATH = "server.general.deathCause.environmental";
    private static final String SFX_EXPLOSION = "SFX_Goblin_Lobber_Bomb_Death";
    private static final Set<String> WARNED = new HashSet<>();

    private final WorldGrid grid;

    WorldActions(WorldGrid grid) {
        this.grid = grid;
    }

    void perform(WorldAction action) {
        switch (action) {
            case WorldAction.Explode e -> {
                List<BlockPos> at = new ArrayList<>(e.blocks());
                at.add(e.center());
                whenLoaded(at, () -> explode(e));
            }
            case WorldAction.BurnOut b -> {
                BlockGraph.Line line = grid.graph().line(b.element());
                if (line != null) burnLine(line, b.reason());
                else whenLoaded(b.blocks(), () -> burnOut(b));
            }
            case WorldAction.Burst b -> whenLoaded(b.blocks(), () -> burst(b));
            case WorldAction.Rupture r -> whenLoaded(List.of(r.at()), () -> rupture(r));
            case WorldAction.Leak l -> grid.leaks.set(l);
            case WorldAction.SetLook s -> setLook(s.element(), s.blocks(), s.look());
            case WorldAction.Shock s -> shock(s);
            case WorldAction.Notify n -> notify(n.player(), n.at(), n.text());
        }
    }

    // ------------------------------------------------------------------ actions

    private void explode(WorldAction.Explode e) {
        for (BlockPos p : e.blocks())
            if (grid.graph().embedded(p)) grid.core.remove(p);
            else if (ours(p, e.element()) != null) destroy(p);
        if (!grid.view.loaded(e.center())) return;
        Store<EntityStore> entities = entities();
        Vector3d center = new Vector3d(e.center().x() + 0.5, e.center().y() + 0.5, e.center().z() + 0.5);
        ExplosionConfig config = explosion(e.power());
        try {
            ExplosionUtils.performExplosion(ExplodeInteraction.DAMAGE_SOURCE_EXPLOSION, center, new Rotation3f(), config, null,
                    entities, grid.world.getChunkStore().getStore());
        } catch (RuntimeException ex) {
            LOGGER.atWarning().withCause(ex).log("Explosion at %s failed", e.center());
        }
        ParticleUtil.spawnParticleEffect(e.power() >= 2f ? "Explosion_Big" : "Explosion_Medium", center, entities);
        sound(SFX_EXPLOSION, e.center());
        // the blast may have taken more of our blocks
        int r = radius(e.power()) + 1;
        markAround(e.center(), r);
        notify(null, e.center(), e.reason());
    }

    private void burnOut(WorldAction.BurnOut b) {
        boolean any = false;
        for (BlockPos p : b.blocks()) {
            boolean embedded = grid.graph().embedded(p);
            BlockView.Info info = embedded ? grid.graph().info(p) : ours(p, b.element());
            if (info == null || info.kind().domain != Domain.ELECTRIC) continue;
            if (embedded) grid.core.remove(p);
            else if (info.kind().looks.contains("Burnt")) setState(p, info.kind(), "Burnt");
            else destroy(p);
            ParticleUtil.spawnParticleEffect("Smoke_Black", centre(p), entities());
            if (!any) sound(Ids.SFX_BURNOUT, p);
            any = true;
        }
        if (any && !b.blocks().isEmpty()) notify(null, b.blocks().get(0), b.reason());
    }

    private void burst(WorldAction.Burst b) {
        boolean any = false;
        for (BlockPos p : b.blocks()) {
            BlockView.Info info = ours(p, b.element());
            if (info == null || info.kind().domain != Domain.WATER) continue;
            destroy(p);
            ParticleUtil.spawnParticleEffect("Water_Can_Splash", centre(p), entities());
            if (!any) sound(Ids.SFX_BURST, p);
            any = true;
        }
        if (any && !b.blocks().isEmpty()) notify(null, b.blocks().get(0), b.reason());
    }

    /** A line that carried too much: it is gone, with sparks and smoke at both poles. */
    private void burnLine(BlockGraph.Line line, String reason) {
        grid.lines.burnt(line);
        List<BlockPos> tops = List.of(grid.graph().top(line.a()), grid.graph().top(line.b()));
        grid.core.unhang(List.of(line));
        grid.showLines();
        for (BlockPos p : tops) {
            if (!grid.view.loaded(p)) continue;
            ParticleUtil.spawnParticleEffect("Smoke_Black", centre(p), entities());
            sound(Ids.SFX_BURNOUT, p);
        }
        notify(null, tops.get(0), reason);
    }

    /** One pipe block tears open: it becomes its torn block with a burst of water; nothing else is harmed. */
    private void rupture(WorldAction.Rupture r) {
        BlockView.Info info = ours(r.at(), r.element());
        if (info == null || info.kind().domain != Domain.WATER || info.params().getOrDefault("ruptured", 0.0) > 0.5) return;
        if (!swap(r.at(), true)) destroy(r.at());
        ParticleUtil.spawnParticleEffect(Ids.RUPTURE_BURST, centre(r.at()), entities());
        sound(Ids.SFX_BURST, r.at());
        notify(null, r.at(), r.reason());
    }

    /** Makes a torn pipe whole again. */
    boolean mend(BlockPos p) {
        return swap(p, false);
    }

    /** Swaps a pipe for its torn or whole block with shape and rotation as they are; false if there is no such block. */
    private boolean swap(BlockPos p, boolean torn) {
        Ref<ChunkStore> section = grid.view.section(p.x(), p.y(), p.z());
        BlockSection blocks = section == null ? null : grid.view.blocks(section);
        BlockType type = grid.view.blockType(p);
        if (blocks == null || type == null) return false;
        String key = Dispatch.swapped(type.getId(), torn);
        int id = BlockType.getAssetMap().getIndex(key);
        BlockType next = id == AssetMapWithIndexes.NOT_FOUND ? null : BlockType.getAssetMap().getAsset(id);
        if (next == null || next.isUnknown()) {
            if (WARNED.add(key)) LOGGER.atWarning().log("There is no block %s", key);
            return false;
        }
        BlockOperations.setBlock(grid.world.getChunkStore(), section, p.x(), p.y(), p.z(), id, next,
                blocks.getRotationIndex(p.x(), p.y(), p.z()), FillerBlockUtil.NO_FILLER, SetBlockSettings.NO_SEND_PARTICLES
                        | SetBlockSettings.NO_SEND_AUDIO | SetBlockSettings.NO_DROP_ITEMS | SetBlockSettings.FORCE_CHANGED
                        | SetBlockSettings.NO_UPDATE_NEIGHBOR_CONNECTIONS);
        grid.mark(p, true);
        return true;
    }

    /** Takes down the lines of a pole for a player; false if it has none. */
    boolean unhang(BlockPos pole, ToolInteraction.Hit hit) {
        int n = grid.graph().lines(pole).size();
        if (n == 0) return false;
        grid.core.unhang(pole);
        grid.showLines();
        sound(Ids.SFX_CUT, pole);
        hit.say(n == 1 ? "Line taken down" : n + " lines taken down");
        return true;
    }

    private void setLook(long element, List<BlockPos> blocks, String look) {
        for (BlockPos p : blocks) {
            if (!grid.view.loaded(p)) continue;
            BlockView.Info info = ours(p, element);
            String show = info == null ? null : grid.spin.look(p, info, look);
            if (show == null || Dispatch.lookName(info.kind(), info.look()).equals(show) || !setState(p, info.kind(), show)) continue;
            grid.core.update(List.of(p));
            if ("Tripped".equals(look)) sound(Ids.SFX_TRIP, p);
        }
    }

    private void shock(WorldAction.Shock s) {
        PlayerRef player = player(s.player());
        if (player == null) return;
        Ref<EntityStore> ref = player.getReference();
        if (gloves(ref, entities())) {
            player.sendMessage(Message.raw("Your rubber gloves hold off " + Readouts.num(s.volts()) + " V"));
            return;
        }
        if (s.damage() > 0 && DamageCause.ENVIRONMENT != null) {
            try {
                DamageSystems.executeDamage(ref, entities(),
                        new Damage(new Damage.EnvironmentSource(SHOCK_DEATH), DamageCause.ENVIRONMENT, (float) s.damage()));
            } catch (RuntimeException e) {
                LOGGER.atWarning().withCause(e).log("Shock damage failed");
            }
        }
        Vector3d at = player.getTransform().getPosition();
        int idx = soundIndex(Ids.SFX_ZAP);
        if (idx != 0) SoundUtil.playSoundEvent3d(idx, SoundCategory.SFX, at.x, at.y + 1, at.z, entities());
        player.sendMessage(Message.raw(Readouts.shock(s.volts(), s.amps())));
    }

    /** Whether a creature wears our rubber gloves. */
    static boolean gloves(Ref<EntityStore> ref, ComponentAccessor<EntityStore> entities) {
        InventoryComponent.Armor armor = entities.getComponent(ref, InventoryComponent.Armor.getComponentType());
        if (armor == null || armor.getInventory() == null) return false;
        for (short i = 0; i < armor.getInventory().getCapacity(); i++) {
            ItemStack s = armor.getInventory().getItemStack(i);
            if (!ItemStack.isEmpty(s) && Ids.RUBBER_GLOVES.equals(s.getItemId())) return true;
        }
        return false;
    }

    /** A running Tesla coil: a spark hits every creature within `reach` that wears no rubber gloves. */
    void strike(Vector3d from, double reach, Store<EntityStore> entities) {
        if (DamageCause.ENVIRONMENT == null) return;
        boolean any = false;
        for (Ref<EntityStore> ref : List.copyOf(TargetUtil.getAllEntitiesInSphere(from, reach, entities))) {
            if (!ref.isValid() || entities.getComponent(ref, EntityStatMap.getComponentType()) == null || gloves(ref, entities)) continue;
            try {
                DamageSystems.executeDamage(ref, entities,
                        new Damage(new Damage.EnvironmentSource(SHOCK_DEATH), DamageCause.ENVIRONMENT, 6f));
                any = true;
            } catch (RuntimeException e) {
                LOGGER.atWarning().withCause(e).log("Tesla coil damage failed");
            }
        }
        if (!any) return;
        int zap = soundIndex(Ids.SFX_ZAP);
        if (zap != 0) SoundUtil.playSoundEvent3d(zap, SoundCategory.SFX, from.x, from.y, from.z, entities);
    }

    /** A message for one player, or (player null) for every player near `at`. */
    void notify(UUID player, BlockPos at, String text) {
        if (text == null || text.isBlank()) return;
        Message m = Message.raw(text);
        if (player != null) {
            PlayerRef p = Universe.get().getPlayer(player);
            if (p != null) p.sendMessage(m);
            return;
        }
        if (at == null) return;
        for (PlayerRef p : grid.world.getPlayerRefs()) {
            Vector3d pos = p.getTransform().getPosition();
            double dx = pos.x - at.x() - 0.5, dy = pos.y - at.y() - 0.5, dz = pos.z - at.z() - 0.5;
            if (dx * dx + dy * dy + dz * dz <= NEAR * NEAR) p.sendMessage(m);
        }
    }

    // ------------------------------------------------------------------ helpers

    /** Runs `task` once every section holding one of `blocks` is loaded (loading them if needed). */
    private void whenLoaded(List<BlockPos> blocks, Runnable task) {
        List<CompletableFuture<?>> loads = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (BlockPos p : blocks) {
            long key = ((long) (p.x() >> 5) & 0x1FFFFF) << 42 | ((long) (p.y() >> 5) & 0x1FFFFF) << 21 | ((long) (p.z() >> 5) & 0x1FFFFF);
            if (!seen.add(key) || grid.view.loaded(p)) continue;
            loads.add(grid.world.getChunkStore().getChunkSectionReferenceAtBlockAsync(p.x(), p.y(), p.z(),
                    GetChunkFlags.SET_TICKING | GetChunkFlags.NO_GENERATE));
        }
        if (loads.isEmpty()) {
            task.run();
            return;
        }
        CompletableFuture.allOf(loads.toArray(CompletableFuture[]::new))
                .whenComplete((v, t) -> grid.run(task));
    }

    /** Our block at `p` if it still belongs to the element's kind (or, the element gone, to the kind the graph knew). */
    private BlockView.Info ours(BlockPos p, long element) {
        BlockView.Info now = grid.view.at(p);
        if (now == null) return null;
        ElementSpec spec = grid.graph().element(element);
        BlockView.Info known = grid.graph().info(p);
        ElementKind want = spec != null ? BlockGraph.blockKind(spec.kind()) : known == null ? null : known.kind();
        return now.kind() == want ? now : null;
    }

    /** Breaks our block without drops; the graph re-reads it and its neighbours. */
    private void destroy(BlockPos p) {
        Ref<ChunkStore> section = grid.view.section(p.x(), p.y(), p.z());
        BlockSection blocks = section == null ? null : grid.view.blocks(section);
        if (blocks == null) return;
        BlockType type = BlockType.getAssetMap().getAsset(blocks.get(p.x(), p.y(), p.z()));
        try {
            BlockHarvestUtils.naturallyRemoveBlock(new Vector3i(p.x(), p.y(), p.z()), type, blocks.getFiller(p.x(), p.y(), p.z()),
                    0, null, null, REMOVE, section, entities(), grid.world.getChunkStore().getStore());
        } catch (RuntimeException e) {
            LOGGER.atWarning().withCause(e).log("Removing the block at %s failed", p);
        }
        grid.mark(p, true);
    }

    /** Breaks our block for a player: it drops as an item, as if mined. */
    void takeUp(BlockPos p, Ref<EntityStore> who, ItemStack held, CommandBuffer<EntityStore> buffer) {
        Ref<ChunkStore> section = grid.view.section(p.x(), p.y(), p.z());
        if (section == null) return;
        BlockType type = grid.view.blockType(p);
        String item = type == null || type.getItem() == null ? null : type.getItem().getId();
        BlockHarvestUtils.performBlockBreak(new Vector3i(p.x(), p.y(), p.z()), type, held, 1, item, null, SetBlockSettings.PERFORM_BLOCK_UPDATE,
                who, section, buffer, grid.world.getChunkStore().getStore());
        grid.mark(p, true);
    }

    /** Drops the item of a block of ours that is no longer in the world. */
    void dropBlock(BlockPos p, String block) {
        BlockType type = BlockType.getAssetMap().getAsset(block);
        if (type != null && type.getItem() != null) drop(p, type.getItem().getId(), 1);
    }

    /** Lets items fall at a block, if it is loaded. */
    void drop(BlockPos p, String item, int count) {
        if (!grid.view.loaded(p) || count <= 0) return;
        try {
            var holder = ItemComponent.generateItemDrop(entities(), new ItemStack(item, count),
                    new Vector3d(p.x() + 0.5, p.y() + 0.5, p.z() - 0.3), new Rotation3f(), 0, 1, 0);
            if (holder != null) entities().addEntity(holder, AddReason.SPAWN);
        } catch (RuntimeException e) {
            LOGGER.atWarning().withCause(e).log("Dropping %s failed", item);
        }
    }

    /** Turns a device a quarter turn about the vertical, if its cells are free; its look stays. */
    boolean turn(BlockPos p) {
        Ref<ChunkStore> section = grid.view.section(p.x(), p.y(), p.z());
        BlockSection blocks = section == null ? null : grid.view.blocks(section);
        BlockType type = grid.view.blockType(p);
        if (blocks == null || type == null) return false;
        Orientation o = Orientation.ofIndex(blocks.getRotationIndex(p.x(), p.y(), p.z()));
        int id = blocks.get(p.x(), p.y(), p.z());
        Set<BlockPos> own = cells(p, id, o.index());
        for (int i = 1; i < 4; i++) {
            int next = new Orientation(o.yaw() + i, o.pitch(), o.roll()).index();
            Set<BlockPos> need = cells(p, id, next);
            boolean free = true;
            for (BlockPos c : need) free &= own.contains(c) || empty(c);
            if (!free) continue;
            BlockOperations.setBlock(grid.world.getChunkStore(), section, p.x(), p.y(), p.z(), id, type, next, FillerBlockUtil.NO_FILLER,
                    SetBlockSettings.NO_SEND_PARTICLES | SetBlockSettings.FORCE_CHANGED | SetBlockSettings.PERFORM_BLOCK_UPDATE);
            for (BlockPos c : own) grid.mark(c, true);
            for (BlockPos c : need) grid.mark(c, true);
            // the pipes and wires on both sides find their new shapes
            for (BlockPos c : need) for (Face f : Face.values()) reshape(c.offset(f));
            for (BlockPos c : own) for (Face f : Face.values()) reshape(c.offset(f));
            return true;
        }
        return false;
    }

    private static Set<BlockPos> cells(BlockPos p, int id, int rotation) {
        Set<BlockPos> out = new LinkedHashSet<>();
        List<BlockPos> offsets = WorldBlocks.cells(id, rotation);
        if (offsets == null) out.add(p);
        else for (BlockPos c : offsets) out.add(Surroundings.add(p, c));
        return out;
    }

    private boolean empty(BlockPos p) {
        Ref<ChunkStore> s = grid.view.section(p.x(), p.y(), p.z());
        BlockSection b = s == null ? null : grid.view.blocks(s);
        return b != null && b.get(p.x(), p.y(), p.z()) == BlockType.EMPTY_ID;
    }

    /** Lets one of our pipes, wires or tanks choose its connected shape again. */
    private void reshape(BlockPos p) {
        BlockView.Info info = grid.view.at(p);
        if (info == null || info.kind().shape == ElementKind.Shape.DEVICE) return;
        Ref<ChunkStore> section = grid.view.section(p.x(), p.y(), p.z());
        BlockSection blocks = grid.view.blocks(section);
        ConnectedBlocksUtil.setConnectedBlockAndNotifyNeighbors(grid.world.getChunkStore(), blocks.get(p.x(), p.y(), p.z()),
                RotationTuple.get(blocks.getRotationIndex(p.x(), p.y(), p.z())), Vector3iUtil.ZERO, new Vector3i(p.x(), p.y(), p.z()), section, blocks);
        grid.mark(p, true);
    }

    /** Sets the block state that shows `look`; false if the block has no such state. */
    boolean setState(BlockPos p, ElementKind kind, String look) {
        return setState(p, kind, look, false);
    }

    /** The same; `up`: the look was reached from a lower one, which some blocks show in a state of its own. */
    boolean setState(BlockPos p, ElementKind kind, String look, boolean up) {
        Ref<ChunkStore> section = grid.view.section(p.x(), p.y(), p.z());
        BlockType type = grid.view.blockType(p);
        if (section == null || type == null) return false;
        // a look is its own state if the block defines one, else the first look is the base state
        String state = up && type.getBlockForState(look + Dispatch.UP) != null ? look + Dispatch.UP
                : type.getBlockForState(look) != null ? look : Dispatch.stateName(kind, look);
        String current = type.getStateForBlock(type);
        if (Objects.equals(current == null ? "default" : current, state)) return true;
        if (type.getBlockForState(state) == null) {
            if (WARNED.add(type.getId() + "/" + state))
                LOGGER.atWarning().log("Block %s has no state %s (look %s)", type.getId(), state, look);
            return false;
        }
        BlockOperations.setBlockInteractionState(grid.world.getChunkStore(), section, p.x(), p.y(), p.z(), type, state, false);
        return true;
    }

    private Store<EntityStore> entities() {
        return grid.world.getEntityStore().getStore();
    }

    /** An online player in this world, or null. */
    private PlayerRef player(UUID id) {
        if (id == null) return null;
        PlayerRef p = Universe.get().getPlayer(id);
        if (p == null) return null;
        Ref<EntityStore> ref = p.getReference();
        return ref != null && ref.isValid() && ref.getStore() == entities() ? p : null;
    }

    private void markAround(BlockPos c, int r) {
        Set<BlockPos> hit = new LinkedHashSet<>();
        for (int sx = (c.x() - r) >> 5; sx <= (c.x() + r) >> 5; sx++)
            for (int sy = (c.y() - r) >> 5; sy <= (c.y() + r) >> 5; sy++)
                for (int sz = (c.z() - r) >> 5; sz <= (c.z() + r) >> 5; sz++)
                    for (BlockPos p : grid.graph().blocksInSection(sx, sy, sz))
                        if (Math.abs(p.x() - c.x()) <= r && Math.abs(p.y() - c.y()) <= r && Math.abs(p.z() - c.z()) <= r) hit.add(p);
        for (BlockPos p : hit) grid.mark(p, true);
    }

    static Vector3d centre(BlockPos p) {
        return new Vector3d(p.x() + 0.5, p.y() + 0.5, p.z() + 0.5);
    }

    /** A sound event's index, or 0 if there is no such event. */
    static int soundIndex(String id) {
        int i = SoundEvent.getAssetMap().getIndex(id);
        return i == AssetMapWithIndexes.NOT_FOUND ? 0 : i;
    }

    void sound(String id, BlockPos p) {
        int idx = soundIndex(id);
        if (idx != 0) SoundUtil.playSoundEvent3d(idx, SoundCategory.SFX, p.x() + 0.5, p.y() + 0.5, p.z() + 0.5, entities());
    }

    /** Plays a sound that ends by itself; nothing could stop one that loops. */
    void soundOnce(String id, BlockPos p) {
        int idx = soundIndex(id);
        SoundEvent e = idx == 0 ? null : SoundEvent.getAssetMap().getAsset(idx);
        if (e == null) return;
        if (e.getLayers() != null) for (var layer : e.getLayers()) if (layer.isLooping()) return;
        sound(id, p);
    }

    static int radius(float power) {
        return Math.max(1, Math.min(8, Math.round(power)));
    }

    /** Like the vanilla generic explosion; `power` is the radius (blocks) in which it breaks blocks. */
    static ExplosionConfig explosion(float power) {
        float p = Math.max(0.1f, power);
        try {
            BsonArray specs = new BsonArray();
            for (String gather : List.of("SoftBlocks", "Soils", "Woods", "Rocks", "Benches"))
                specs.add(new BsonDocument("GatherType", new BsonString(gather)).append("Power", new BsonDouble(1.5 * p)));
            BsonDocument doc = new BsonDocument()
                    .append("BlockDamageRadius", new BsonInt32(radius(p)))
                    .append("BlockDropChance", new BsonDouble(0.4))
                    .append("EntityDamageRadius", new BsonDouble(Math.min(8, 1.5 + p)))
                    .append("EntityDamage", new BsonDouble(Math.min(60, 15 * p)))
                    .append("ItemTool", new BsonDocument("Specs", specs));
            return ExplosionConfig.CODEC.decode(doc, new ExtraInfo());
        } catch (RuntimeException e) {
            LOGGER.atWarning().withCause(e).log("Explosion config failed; using the defaults");
            return new ExplosionConfig();
        }
    }
}
