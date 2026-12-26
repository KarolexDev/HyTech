package com.karolex.hytech.grid.world;

import org.joml.Vector3i;

import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.Archetype;
import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.HierarchyScope;
import com.hypixel.hytale.component.system.RefSystem;
import com.hypixel.hytale.component.system.StoreSystem;
import com.hypixel.hytale.component.system.DelayedSystem;
import com.hypixel.hytale.component.system.EntityEventSystem;
import com.hypixel.hytale.server.core.event.events.ecs.PlaceBlockEvent;
import com.hypixel.hytale.server.core.modules.block.BlockModule;
import com.hypixel.hytale.server.core.universe.world.chunk.section.ChunkSection;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkGrid;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.karolex.hytech.grid.api.BlockPos;

/** The ECS systems that tie the networks to the world's lifecycle. */
final class GridSystems {
    private GridSystems() {
    }

    private static boolean mainGrid(CommandBuffer<ChunkStore> buffer, Ref<ChunkStore> section) {
        ChunkGrid grid = ChunkGrid.getParentChunkGrid(buffer, section);
        return grid == null || grid.isMainChunkGrid();
    }

    /**
     * Our block entities coming and going. Placing, breaking and every connected-shape change remove
     * and add the block entity (REMOVE / SPAWN), so the reason does not tell them apart: each marks
     * the position and its neighbours, to be re-read from the world. LOAD marks the block alone;
     * UNLOAD is ignored (the graph keeps unloaded blocks).
     */
    static final class Blocks extends RefSystem<ChunkStore> {
        private final Query<ChunkStore> query = Query.and(HyTechBlock.type(), BlockModule.BlockStateInfo.getComponentType());

        @Override
        public Query<ChunkStore> getQuery() {
            return query;
        }

        @Override
        public HierarchyScope getHierarchyScope() {
            return HierarchyScope.ALL;
        }

        @Override
        public void onEntityAdded(Ref<ChunkStore> ref, AddReason reason, Store<ChunkStore> store, CommandBuffer<ChunkStore> buffer) {
            changed(ref, store, buffer, reason != AddReason.LOAD);
        }

        @Override
        public void onEntityRemove(Ref<ChunkStore> ref, RemoveReason reason, Store<ChunkStore> store, CommandBuffer<ChunkStore> buffer) {
            if (reason != RemoveReason.UNLOAD) changed(ref, store, buffer, true);
        }

        private static void changed(Ref<ChunkStore> ref, Store<ChunkStore> store, CommandBuffer<ChunkStore> buffer, boolean neighbours) {
            BlockModule.BlockStateInfo info = buffer.getComponent(ref, BlockModule.BlockStateInfo.getComponentType());
            if (info == null) return;
            Ref<ChunkStore> section = info.getSectionRef();
            if (section == null || !section.isValid() || !mainGrid(buffer, section)) return;
            Vector3i pos = new Vector3i();
            if (!info.fillWorldPos(buffer, pos)) return;
            GridWorld.blockChanged(store.getExternalData().getWorld(), new BlockPos(pos.x, pos.y, pos.z), neighbours);
        }
    }

    /** Block entities saved under the mod's old name get today's component. */
    static final class OldBlocks extends RefSystem<ChunkStore> {
        @Override
        public Query<ChunkStore> getQuery() {
            return OldNames.OldBlock.type;
        }

        @Override
        public HierarchyScope getHierarchyScope() {
            return HierarchyScope.ALL;
        }

        @Override
        public void onEntityAdded(Ref<ChunkStore> ref, AddReason reason, Store<ChunkStore> store, CommandBuffer<ChunkStore> buffer) {
            buffer.removeComponent(ref, OldNames.OldBlock.type);
            buffer.putComponent(ref, HyTechBlock.type(), new HyTechBlock());
        }

        @Override
        public void onEntityRemove(Ref<ChunkStore> ref, RemoveReason reason, Store<ChunkStore> store, CommandBuffer<ChunkStore> buffer) {
        }
    }

    /** Chunk sections coming in: what the graph knows there may have changed while they were away. */
    static final class Sections extends RefSystem<ChunkStore> {
        @Override
        public Query<ChunkStore> getQuery() {
            return ChunkSection.getComponentType();
        }

        @Override
        public HierarchyScope getHierarchyScope() {
            return HierarchyScope.ALL;
        }

        @Override
        public void onEntityAdded(Ref<ChunkStore> ref, AddReason reason, Store<ChunkStore> store, CommandBuffer<ChunkStore> buffer) {
            if (!mainGrid(buffer, ref)) return;
            ChunkSection s = buffer.getComponent(ref, ChunkSection.getComponentType());
            BlockSection blocks = buffer.getComponent(ref, BlockSection.getComponentType());
            if (s != null && blocks != null && OldNames.convert(blocks) > 0) s.markNeedsSaving();
            if (s != null) GridWorld.sectionLoaded(store.getExternalData().getWorld(), s.getX(), s.getY(), s.getZ());
        }

        @Override
        public void onEntityRemove(Ref<ChunkStore> ref, RemoveReason reason, Store<ChunkStore> store, CommandBuffer<ChunkStore> buffer) {
        }
    }

    /** Light, wind, water and heat around the generators, and Tesla coils. */
    static final class Around extends DelayedSystem<EntityStore> {
        Around() {
            super(Surroundings.INTERVAL);
        }

        @Override
        public void delayedTick(float dt, int systemIndex, Store<EntityStore> store) {
            WorldGrid grid = GridWorld.grid(store.getExternalData().getWorld());
            if (grid == null) return;
            grid.surroundings.tick(dt, store);
            grid.leaks.tick(dt, store);
            grid.showLines();
        }
    }

    /** Push buttons spring back, and wires inside blocks are looked after. */
    static final class Quick extends DelayedSystem<EntityStore> {
        Quick() {
            super(Embedding.INTERVAL);
        }

        @Override
        public void delayedTick(float dt, int systemIndex, Store<EntityStore> store) {
            WorldGrid grid = GridWorld.grid(store.getExternalData().getWorld());
            if (grid != null) grid.quick();
        }
    }

    /** The machines turn. */
    static final class Spinning extends DelayedSystem<EntityStore> {
        Spinning() {
            super(Spin.INTERVAL);
        }

        @Override
        public void delayedTick(float dt, int systemIndex, Store<EntityStore> store) {
            WorldGrid grid = GridWorld.grid(store.getExternalData().getWorld());
            if (grid != null && !grid.spin.idle()) grid.run(grid.spin::tick);
        }
    }

    /** Needles, floats, signal lamps and fittings. */
    static final class Showing extends DelayedSystem<EntityStore> {
        Showing() {
            super(Dials.INTERVAL);
        }

        @Override
        public void delayedTick(float dt, int systemIndex, Store<EntityStore> store) {
            WorldGrid grid = GridWorld.grid(store.getExternalData().getWorld());
            if (grid != null) grid.run(grid.dials::tick);
        }
    }

    /** Machines hum, high voltage buzzes. */
    static final class Sounds extends DelayedSystem<EntityStore> {
        Sounds() {
            super(MachineSounds.INTERVAL);
        }

        @Override
        public void delayedTick(float dt, int systemIndex, Store<EntityStore> store) {
            WorldGrid grid = GridWorld.grid(store.getExternalData().getWorld());
            if (grid != null) grid.run(grid.sounds::tick);
        }
    }

    /** Someone places a block: a wire in its place may go inside it. */
    static final class Placing extends EntityEventSystem<EntityStore, PlaceBlockEvent> {
        Placing() {
            super(PlaceBlockEvent.class);
        }

        @Override
        public Query<EntityStore> getQuery() {
            return Archetype.empty();
        }

        @Override
        public void handle(int index, ArchetypeChunk<EntityStore> chunk, Store<EntityStore> store, CommandBuffer<EntityStore> buffer, PlaceBlockEvent event) {
            WorldGrid grid = event.getChunkGrid().isMainChunkGrid() ? GridWorld.grid(store.getExternalData().getWorld()) : null;
            Vector3i at = event.getTargetBlock();
            if (grid == null) return;
            if (grid.embedding.echo(chunk.getReferenceTo(index))) event.setCancelled(true);
            else grid.embedding.place(new BlockPos(at.x, at.y, at.z), event.getItemInHand());
        }
    }

    /** Multimeters show their values, and their leads follow the players. */
    static final class Meters extends DelayedSystem<EntityStore> {
        Meters() {
            super(Multimeters.INTERVAL);
        }

        @Override
        public void delayedTick(float dt, int systemIndex, Store<EntityStore> store) {
            WorldGrid grid = GridWorld.grid(store.getExternalData().getWorld());
            if (grid != null) grid.meters.tick();
        }
    }

    /** The open oscilloscope screens look at the engine. */
    static final class Scopes extends DelayedSystem<EntityStore> {
        Scopes() {
            super(ScopePage.INTERVAL);
        }

        @Override
        public void delayedTick(float dt, int systemIndex, Store<EntityStore> store) {
            WorldGrid grid = GridWorld.grid(store.getExternalData().getWorld());
            if (grid != null && !grid.scopes.isEmpty()) grid.scopes.values().removeIf(page -> !page.poll());
            if (grid != null && !grid.machines.isEmpty()) grid.pollMachines();
        }
    }

    /** A world's entity store: its resources are loaded when this is added; it saves them after this is removed. */
    static final class Worlds extends StoreSystem<EntityStore> {
        @Override
        public void onSystemAddedToStore(Store<EntityStore> store) {
            GridWorld.open(store);
        }

        @Override
        public void onSystemRemovedFromStore(Store<EntityStore> store) {
            GridWorld.close(store);
        }
    }
}
