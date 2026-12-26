package com.karolex.hytech.grid.world;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.joml.Vector3d;
import org.joml.Vector3dc;

import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.asset.type.model.config.Model;
import com.hypixel.hytale.server.core.asset.type.model.config.ModelAsset;
import com.hypixel.hytale.server.core.entity.UUIDComponent;
import com.hypixel.hytale.server.core.entity.entities.BlockEntity;
import com.hypixel.hytale.server.core.modules.entity.component.AudioComponent;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.Intangible;
import com.hypixel.hytale.server.core.modules.entity.component.ModelComponent;
import com.hypixel.hytale.server.core.modules.entity.component.PropComponent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.tracker.NetworkId;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import it.unimi.dsi.fastutil.ints.IntArrayList;

/**
 * Entities that only show something of the graph, in groups by a key. The server never saves them and drops them with
 * their chunk section, so {@link #show} is called again and again: it makes a group anew only when what it was made
 * from has changed, and puts back what is missing where the world is loaded and ticks.
 */
final class Displays<K> {
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    /** One entity: where it stands and how to make it. */
    interface Piece {
        Vector3dc at();

        Ref<EntityStore> spawn(Store<EntityStore> store);
    }

    private record Group(Object from, List<? extends Piece> pieces, List<Ref<EntityStore>> entities) {
    }

    private final WorldGrid grid;
    private final Map<K, Group> groups = new HashMap<>();
    private boolean failed;

    Displays(WorldGrid grid) {
        this.grid = grid;
    }

    Set<K> keys() {
        return Set.copyOf(groups.keySet());
    }

    boolean isEmpty() {
        return groups.isEmpty();
    }

    /** What a group was made from, or null if there is none. */
    Object from(K key) {
        Group g = groups.get(key);
        return g == null ? null : g.from;
    }

    /** Shows a group; `from` is everything its pieces depend on. */
    void show(K key, Object from, Supplier<List<? extends Piece>> pieces) {
        Group g = groups.get(key);
        if (g == null || !g.from.equals(from)) {
            if (g != null) clear(g);
            List<? extends Piece> all = pieces.get();
            List<Ref<EntityStore>> none = new ArrayList<>();
            for (int i = 0; i < all.size(); i++) none.add(null);
            groups.put(key, g = new Group(from, all, none));
        }
        for (int i = 0; i < g.pieces.size(); i++) {
            Ref<EntityStore> ref = g.entities.get(i);
            if ((ref == null || !ref.isValid()) && ticking(g.pieces.get(i).at())) g.entities.set(i, spawn(g.pieces.get(i)));
        }
    }

    void hide(K key) {
        Group g = groups.remove(key);
        if (g != null) clear(g);
    }

    private void clear(Group g) {
        for (Ref<EntityStore> r : g.entities) if (r != null && r.isValid()) store().removeEntity(r, RemoveReason.REMOVE);
    }

    private Store<EntityStore> store() {
        return grid.world.getEntityStore().getStore();
    }

    /** Whether an entity can live at `p`: in a section that is loaded and ticks. */
    private boolean ticking(Vector3dc p) {
        return ticking(grid, p);
    }

    static boolean ticking(WorldGrid grid, Vector3dc p) {
        Ref<ChunkStore> s = grid.view.section((int) Math.floor(p.x()), (int) Math.floor(p.y()), (int) Math.floor(p.z()));
        return s != null && !grid.world.getChunkStore().getStore().getArchetype(s).contains(ChunkStore.REGISTRY.getNonTickingComponentType());
    }

    private Ref<EntityStore> spawn(Piece p) {
        if (failed) return null;
        try {
            return p.spawn(store());
        } catch (RuntimeException | LinkageError e) {
            failed = true;
            LOGGER.atWarning().withCause(e).log("Lines, wire ends or sounds are missing in %s", grid.world.getName());
            return null;
        }
    }

    /** An entity nobody can touch or push, with a model or block. */
    private static Ref<EntityStore> spawn(Store<EntityStore> store, Vector3dc at, Rotation3f rotation, Consumer<Holder<EntityStore>> body) {
        Holder<EntityStore> holder = store.getRegistry().newHolder();
        holder.addComponent(NetworkId.getComponentType(), new NetworkId(store.getExternalData().takeNextNetworkId()));
        holder.addComponent(TransformComponent.getComponentType(), new TransformComponent(new Vector3d(at), rotation));
        holder.addComponent(Intangible.getComponentType(), Intangible.INSTANCE);
        holder.ensureComponent(UUIDComponent.getComponentType());
        holder.ensureComponent(store.getRegistry().getNonSerializedComponentType());
        body.accept(holder);
        return store.addEntity(holder, AddReason.SPAWN);
    }

    /** A block as an entity, `at` its centre. */
    static Ref<EntityStore> block(Store<EntityStore> store, Vector3dc at, Rotation3f rotation, String block) {
        return spawn(store, at, rotation, h -> h.addComponent(BlockEntity.getComponentType(), new BlockEntity(block)));
    }

    /** A model as an entity, `at` its origin. */
    static Ref<EntityStore> model(Store<EntityStore> store, Vector3dc at, Rotation3f rotation, String model, float scale) {
        ModelAsset asset = ModelAsset.getAssetMap().getAsset(model);
        if (asset == null) throw new IllegalStateException("no model " + model);
        return spawn(store, at, rotation, h -> {
            h.addComponent(ModelComponent.getComponentType(), new ModelComponent(Model.createStaticScaledModel(asset, scale)));
            h.addComponent(HeadRotation.getComponentType(), new HeadRotation(rotation));
            h.addComponent(PropComponent.getComponentType(), PropComponent.get());
        });
    }

    /** A sound that loops as long as its entity stands; nothing to see. */
    static Ref<EntityStore> sound(Store<EntityStore> store, Vector3dc at, int event) {
        if (event == 0) throw new IllegalStateException("no such sound event");
        return spawn(store, at, new Rotation3f(), h -> h.addComponent(AudioComponent.getComponentType(), new AudioComponent(IntArrayList.of(event))));
    }

    /** How many entities stand in the world now (for the self test). */
    int standing() {
        int n = 0;
        for (Group g : groups.values()) for (Ref<EntityStore> r : g.entities) if (r != null && r.isValid()) n++;
        return n;
    }

    /** How many entities were made, whether they still stand or went with a sleeping section (for the self test). */
    int made() {
        int n = 0;
        for (Group g : groups.values()) for (Ref<EntityStore> r : g.entities) if (r != null) n++;
        return n;
    }

    /** Why there may be none (for the self test). */
    String state() {
        StringBuilder s = new StringBuilder(failed ? "spawning failed; " : "").append(groups.size()).append(" drawn");
        for (Group g : groups.values())
            s.append(", ").append(g.pieces.size()).append(" pieces, ").append(g.pieces.stream().filter(p -> ticking(p.at())).count()).append(" ticking, ")
                    .append(g.entities.stream().filter(r -> r != null).count()).append(" made");
        return s.toString();
    }
}
