package com.karolex.hytech.grid.world;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.joml.Vector3d;
import org.joml.Vector3dc;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.universe.world.SetBlockSettings;
import com.hypixel.hytale.server.core.universe.world.chunk.BlockOperations;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.util.FillerBlockUtil;
import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.Face;

/**
 * Wires and cables inside solid blocks. A full opaque block placed into a wire's cell takes the wire in: the graph
 * keeps it ({@link BlockGraph#embed}) and it stays connected. Breaking that block brings the wire back; if something
 * else that is not full stands there, the wire falls out. On every side where the wire leaves the block one sees it: a ring
 * where it goes on outside, else a short piece with bare ends; these are entities ({@link Displays}).
 */
final class Embedding {
    static final float INTERVAL = 0.25f;
    /** The game repeats a held click after 0.28 s; what comes sooner than this (ns) belongs to the click before. */
    static final long ECHO = 400_000_000L;
    private static final int CLEAR = SetBlockSettings.NO_SEND_PARTICLES | SetBlockSettings.NO_SEND_AUDIO | SetBlockSettings.NO_DROP_ITEMS
            | SetBlockSettings.NO_UPDATE_NEIGHBOR_CONNECTIONS;

    /** What the pieces at one block are made from. */
    private record Stubs(String block, List<End> ends) {
    }

    /** A side on which a wire shows; free: it ends there, or goes on into a device. */
    private record End(Face face, boolean free) {
    }

    private record Stub(Vector3dc at, Face face, String model) implements Displays.Piece {
        @Override
        public Ref<EntityStore> spawn(Store<EntityStore> store) {
            return Displays.model(store, at, Rotation3f.lookAt(new Vector3d(face.dx, face.dy, face.dz)), model, 1);
        }
    }

    private final WorldGrid grid;
    /** Cells whose wire made room for a block that is being placed. */
    private final Set<BlockPos> placing = new HashSet<>();
    final Displays<BlockPos> stubs;
    /** When each player last put a block around a wire with a click (ns). */
    private final Map<Ref<EntityStore>, Long> clicks = new HashMap<>();

    Embedding(WorldGrid grid) {
        this.grid = grid;
        stubs = new Displays<>(grid);
    }

    /** Someone places `item` at `p`: a wire there makes room if the block can hold it. */
    void place(BlockPos p, ItemStack item) {
        String key = ItemStack.isEmpty(item) ? null : item.getBlockKey();
        if (key == null || !WorldBlocks.host(BlockType.getAssetMap().getAsset(key))) return;
        grid.flush();
        BlockView.Info info = grid.view.at(p);
        if (info == null || info.kind() != ElementKind.WIRE && info.kind() != ElementKind.CABLE || !grid.graph().contains(p)) return;
        set(p, BlockType.EMPTY_ID, BlockType.EMPTY, 0, CLEAR);
        placing.add(p);
        grid.mark(p, true);
    }

    /** Puts the block of `item` around the wire at `p`, as a right click does; returns why it cannot, or null. */
    String around(BlockPos p, ItemStack item) {
        String key = ItemStack.isEmpty(item) ? null : item.getBlockKey();
        BlockType host = key == null ? null : BlockType.getAssetMap().getAsset(key);
        if (!WorldBlocks.host(host)) return "Only full, solid blocks can hold a wire";
        place(p, item);
        if (!placing.contains(p)) return "There is no wire to put this around";
        set(p, BlockType.getAssetMap().getIndex(key), host, 0, SetBlockSettings.PERFORM_BLOCK_UPDATE);
        settle();
        return null;
    }

    /** Puts a wire or cable into the full block at `p`; returns why it cannot, or null. */
    String into(BlockPos p, ItemStack wire) {
        String key = ItemStack.isEmpty(wire) ? null : wire.getBlockKey();
        BlockType what = key == null ? null : BlockType.getAssetMap().getAsset(key), host = grid.view.blockType(p);
        if (what == null || !WorldBlocks.host(host)) return "Only full, solid blocks can hold a wire";
        grid.flush();
        if (grid.graph().embedded(p)) return "There is a wire in this block already";
        if (host.getBlockEntity() != null) return "This block has no room for a wire";
        BlockSection blocks = grid.view.blocks(grid.view.section(p.x(), p.y(), p.z()));
        int id = blocks.get(p.x(), p.y(), p.z()), rotation = blocks.getRotationIndex(p.x(), p.y(), p.z());
        set(p, BlockType.EMPTY_ID, BlockType.EMPTY, 0, CLEAR);
        set(p, BlockType.getAssetMap().getIndex(key), what, 0, CLEAR);
        grid.core.update(List.of(p));
        boolean known = grid.graph().contains(p);
        set(p, BlockType.EMPTY_ID, BlockType.EMPTY, 0, CLEAR);
        set(p, id, host, rotation, CLEAR);
        if (known) {
            placing.add(p);
            settle();
        }
        grid.mark(p, true);
        return known ? null : "The wire found no hold here";
    }

    private void set(BlockPos p, int id, BlockType type, int rotation, int settings) {
        BlockOperations.setBlock(grid.world.getChunkStore(), grid.view.section(p.x(), p.y(), p.z()), p.x(), p.y(), p.z(), id, type, rotation,
                FillerBlockUtil.NO_FILLER, settings);
    }

    /** Before the graph reads the world again: what became of the cells that made room. */
    void settle() {
        if (placing.isEmpty()) return;
        List<BlockPos> all = List.copyOf(placing);
        placing.clear();
        for (BlockPos p : all) check(p);
    }

    /** Looks after all wires inside blocks; in a task of its own. */
    void tick() {
        for (BlockPos p : List.copyOf(grid.graph().embedded())) check(p);
        refresh();
    }

    boolean idle() {
        return stubs.isEmpty() && grid.graph().embedded().isEmpty();
    }

    /** The wire known at `p` goes on inside the block there, comes back into an empty cell, or falls out. */
    private void check(BlockPos p) {
        BlockGraph graph = grid.graph();
        BlockView.Info wire = graph.info(p);
        Ref<ChunkStore> section = grid.view.section(p.x(), p.y(), p.z());
        BlockSection blocks = section == null ? null : grid.view.blocks(section);
        if (wire == null || blocks == null) return;
        int id = blocks.get(p.x(), p.y(), p.z());
        if (id != BlockType.EMPTY_ID && WorldBlocks.host(BlockType.getAssetMap().getAsset(id))) {
            grid.core.embed(p);
            return;
        }
        BlockView.Info now = grid.view.at(p);
        boolean back = now != null && now.kind() == wire.kind() || id == BlockType.EMPTY_ID && grid.shapes.put(p, wire.block());
        if (!back) {
            grid.actions().dropBlock(p, wire.block());
            grid.core.remove(p);
        }
        grid.mark(p, true);
    }

    // ------------------------------------------------------------------ the ends that stick out

    void refresh() {
        for (BlockPos p : stubs.keys()) if (!grid.graph().embedded(p)) stubs.hide(p);
        for (BlockPos p : grid.graph().embedded()) {
            if (!grid.view.loaded(p)) continue;
            Stubs s = new Stubs(grid.graph().info(p).block(), ends(p));
            stubs.show(p, s, () -> pieces(p, s));
        }
    }

    /** The sides on which the wire inside the block at `p` shows. */
    private List<End> ends(BlockPos p) {
        int bits = grid.graph().wanted(p);
        List<End> out = new ArrayList<>();
        for (Face f : Face.values()) {
            boolean end = Integer.bitCount(bits) == 1 && bits == f.opposite().bit, goes = (bits & f.bit) != 0;
            if (!goes && !end || full(p.offset(f))) continue;
            out.add(new End(f, !goes || !line(p.offset(f))));
        }
        if (bits == 0) for (Face f : List.of(Face.UP, Face.NORTH, Face.SOUTH, Face.WEST, Face.EAST, Face.DOWN)) if (out.isEmpty() && !full(p.offset(f)) && !line(p.offset(f))) out.add(new End(f, true));
        return out;
    }

    /** Whether nothing can be seen there: a full block, or a cell that is not loaded. */
    private boolean full(BlockPos n) {
        BlockType type = grid.view.blockType(n);
        return type == null || WorldBlocks.host(type);
    }

    /** Whether a wire or cable outside goes on from the block's face. */
    private boolean line(BlockPos n) {
        BlockView.Info info = grid.graph().info(n);
        return info != null && (info.kind() == ElementKind.WIRE || info.kind() == ElementKind.CABLE);
    }

    /** The model of a wire's end (tools/hytech/cables.py), or of the ring where a wire goes in. */
    static String model(String block, boolean free) {
        return "HyTech_" + (free ? "End" : "Ring") + block.substring("HyTech".length());
    }

    private static List<Stub> pieces(BlockPos p, Stubs s) {
        List<Stub> out = new ArrayList<>();
        for (End e : s.ends)
            out.add(new Stub(new Vector3d(p.x() + 0.5 + 0.5 * e.face.dx, p.y() + 0.5 + 0.5 * e.face.dy, p.z() + 0.5 + 0.5 * e.face.dz), e.face, model(s.block, e.free)));
        return out;
    }

    // ------------------------------------------------------------------ one click, one block

    /** A player put a block around a wire by clicking on the wire. */
    void clicked(Ref<EntityStore> who) {
        if (who == null) return;
        clicks.keySet().removeIf(r -> !r.isValid());
        clicks.put(who, System.nanoTime());
    }

    /**
     * Whether a player who places a block has only not let go of the button since a click on a wire: the game repeats the
     * click, and the next block would go beside the one that was just put around the wire.
     */
    boolean echo(Ref<EntityStore> who) {
        Long last = clicks.get(who);
        long now = System.nanoTime();
        if (last == null || now - last > ECHO) return false;
        clicks.put(who, now);
        return true;
    }
}
