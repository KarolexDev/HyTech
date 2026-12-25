package com.karolex.hydrodynamics.grid.world;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.joml.Vector3d;

import com.hypixel.hytale.assetstore.map.AssetMapWithIndexes;
import com.hypixel.hytale.builtin.beam.AttachedBeam;
import com.hypixel.hytale.builtin.beam.BeamComponent;
import com.hypixel.hytale.builtin.beam.asset.Beam;
import com.hypixel.hytale.component.AddReason;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.modules.entity.item.ItemComponent;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.karolex.hydrodynamics.grid.api.BlockPos;
import com.karolex.hydrodynamics.grid.api.Ids;

/**
 * Shows the graph's lines as beams. The server never saves beam entities and drops them with their chunk section, so
 * {@link #refresh} compares what is there with the graph every few seconds and puts back what is missing where the
 * world is loaded. Each entity stands on a corner of the line and holds the two straight pieces that meet there.
 */
final class LineVisuals {
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();
    /** Width of the beam; the dark band of its texture is about an eighth of that. */
    private static final float SCALE = 0.3f;

    /** One entity: its corner and the corners before and after. */
    private record Corner(LinePath.Point at, LinePath.Point before, LinePath.Point after) {
    }

    /** What is shown of one line, with what it was made from. */
    private record Drawn(BlockView.Info a, BlockView.Info b, List<Corner> corners, List<Ref<EntityStore>> entities) {
    }

    private final WorldGrid grid;
    private final Map<BlockGraph.Line, Drawn> drawn = new HashMap<>();
    /** Lines that burned: they leave no reel behind. */
    private final Set<BlockGraph.Line> burnt = new HashSet<>();
    private boolean failed;

    LineVisuals(WorldGrid grid) {
        this.grid = grid;
    }

    void burnt(BlockGraph.Line line) {
        burnt.add(line);
    }

    boolean idle() {
        return drawn.isEmpty() && grid.graph().lines().isEmpty();
    }

    /** Brings the beams in line with the graph; on the world thread, in a task of its own. */
    void refresh() {
        Store<EntityStore> store = grid.world.getEntityStore().getStore();
        List<BlockGraph.Line> lines = grid.graph().lines();
        for (BlockGraph.Line l : new ArrayList<>(drawn.keySet())) {
            if (lines.contains(l)) continue;
            Drawn d = drawn.remove(l);
            clear(d, store);
            if (!burnt.remove(l)) drop(l, d, store);
        }
        burnt.clear();
        for (BlockGraph.Line l : lines) {
            BlockView.Info a = grid.graph().info(l.a()), b = grid.graph().info(l.b());
            Drawn d = drawn.get(l);
            if (d != null && !(d.a.equals(a) && d.b.equals(b))) {
                clear(d, store);
                d = null;
            }
            if (d == null) drawn.put(l, d = plan(l, a, b));
            for (int i = 0; i < d.corners.size(); i++) {
                Ref<EntityStore> ref = d.entities.get(i);
                if ((ref == null || !ref.isValid()) && ticking(d.corners.get(i).at)) d.entities.set(i, spawn(d.corners.get(i), store));
            }
        }
    }

    private static Drawn plan(BlockGraph.Line l, BlockView.Info a, BlockView.Info b) {
        List<LinePath.Point> from = LinePath.insulators(l.a(), a, l.phases()), to = LinePath.insulators(l.b(), b, l.phases());
        List<Corner> corners = new ArrayList<>();
        List<Ref<EntityStore>> entities = new ArrayList<>();
        for (int c = 0; c < from.size(); c++) {
            List<LinePath.Point> path = LinePath.sagging(from.get(c), to.get(c));
            for (int i = 1; i < path.size(); i += 2) {
                corners.add(new Corner(path.get(i), path.get(i - 1), path.get(i + 1)));
                entities.add(null);
            }
        }
        return new Drawn(a, b, corners, entities);
    }

    /** Whether an entity can live at `p`: in a section that is loaded and ticks. */
    private boolean ticking(LinePath.Point p) {
        Ref<ChunkStore> s = grid.view.section((int) Math.floor(p.x()), (int) Math.floor(p.y()), (int) Math.floor(p.z()));
        return s != null && !grid.world.getChunkStore().getStore().getArchetype(s).contains(ChunkStore.REGISTRY.getNonTickingComponentType());
    }

    private Ref<EntityStore> spawn(Corner c, Store<EntityStore> store) {
        if (failed) return null;
        try {
            int beam = Beam.getAssetMap().getIndex(Ids.LINE_BEAM);
            if (beam == AssetMapWithIndexes.NOT_FOUND) throw new IllegalStateException("no beam " + Ids.LINE_BEAM);
            return BeamComponent.spawn(store, vector(c.at), AttachedBeam.toPosition(beam, SCALE, null, vector(c.before)),
                    AttachedBeam.toPosition(beam, SCALE, null, vector(c.after)));
        } catch (RuntimeException | LinkageError e) {
            failed = true;
            LOGGER.atWarning().withCause(e).log("Lines between poles stay invisible in %s", grid.world.getName());
            return null;
        }
    }

    /** How many beam entities stand in the world now (for the self test). */
    int standing() {
        int n = 0;
        for (Drawn d : drawn.values()) for (Ref<EntityStore> r : d.entities) if (r != null && r.isValid()) n++;
        return n;
    }

    /** How many beam entities were made, whether they still stand or went with a sleeping section (for the self test). */
    int made() {
        int n = 0;
        for (Drawn d : drawn.values()) for (Ref<EntityStore> r : d.entities) if (r != null) n++;
        return n;
    }

    /** Why there may be none: for each line its corners, how many of them lie in ticking sections, and how many entities were made. */
    String state() {
        StringBuilder s = new StringBuilder(failed ? "spawning failed; " : "").append(drawn.size()).append(" drawn");
        for (Drawn d : drawn.values()) {
            int ticking = 0, made = 0;
            for (Corner c : d.corners) if (ticking(c.at)) ticking++;
            for (Ref<EntityStore> r : d.entities) if (r != null) made++;
            s.append(", ").append(d.corners.size()).append(" corners, ").append(ticking).append(" ticking, ").append(made).append(" made");
        }
        return s.toString();
    }

    private static void clear(Drawn d, Store<EntityStore> store) {
        for (Ref<EntityStore> r : d.entities) if (r != null && r.isValid()) store.removeEntity(r, RemoveReason.REMOVE);
    }

    /** A line taken down falls as a reel at the pole that still stands (or stood last). */
    private void drop(BlockGraph.Line l, Drawn d, Store<EntityStore> store) {
        BlockPos p = grid.graph().contains(l.a()) ? l.a() : l.b();
        if (!grid.view.loaded(p)) return;
        try {
            var item = ItemComponent.generateItemDrop(store, new ItemStack(l.phases() == 3 ? Ids.LINE_REEL_3P : Ids.LINE_REEL, 1),
                    new Vector3d(p.x() + 0.5, p.y() + 0.5, p.z() - 0.3), new Rotation3f(), 0, 1, 0);
            if (item != null) store.addEntity(item, AddReason.SPAWN);
        } catch (RuntimeException e) {
            LOGGER.atWarning().withCause(e).log("Dropping a line reel failed");
        }
    }

    private static Vector3d vector(LinePath.Point p) {
        return new Vector3d(p.x(), p.y(), p.z());
    }
}
