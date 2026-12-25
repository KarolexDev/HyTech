package com.karolex.hytech.grid.world;

import java.util.HashMap;
import java.util.Map;

import com.hypixel.hytale.assetstore.map.AssetMapWithIndexes;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Resource;
import com.hypixel.hytale.component.ResourceType;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;

/**
 * Worlds saved while the mod was called Hydrodynamics: its blocks "Hydro_...", its block component and its saved
 * networks. Each chunk section is brought up to date when it loads, before the networks look at it. The server's own
 * numbered block migrations are left alone, since the next game version claims the next number.
 */
final class OldNames {
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();
    private static final String OLD = "Hydro_", NEW = "HyTech_";
    /** Blocks that got another name since, by their id with the new prefix (without shape or state). */
    private static final Map<String, String> RENAMED = Map.of();

    private OldNames() {
    }

    static void install(JavaPlugin plugin) {
        OldBlock.type = plugin.getChunkStoreRegistry().registerComponent(OldBlock.class, "Hydro_Block", OldBlock.CODEC);
        OldGrid.type = plugin.getEntityStoreRegistry().registerResource(OldGrid.class, "Hydro_Grid", OldGrid.CODEC);
    }

    /** The id of a block (or of a shape or state of it) today; the same id if it never changed. */
    static String today(String id) {
        boolean variant = id.startsWith("*");
        String bare = variant ? id.substring(1) : id;
        if (bare.startsWith(OLD)) bare = NEW + bare.substring(OLD.length());
        else if (!bare.startsWith(NEW)) return id;
        int cut = bare.indexOf("_State_Definitions_");
        String block = cut < 0 ? bare : bare.substring(0, cut);
        return (variant ? "*" : "") + RENAMED.getOrDefault(block, block) + (cut < 0 ? "" : bare.substring(cut));
    }

    /** Puts today's blocks in the place of old ones, turned as they are; returns how many. */
    static int convert(BlockSection section) {
        Map<Integer, Integer> swaps = null;
        for (int id : section.values().toIntArray()) {
            BlockType type = BlockType.getAssetMap().getAsset(id);
            if (type == null || !type.isUnknown()) continue;
            String name = type.getId(), now = today(name);
            if (now.equals(name)) continue;
            int next = BlockType.getAssetMap().getIndex(now);
            if (next == AssetMapWithIndexes.NOT_FOUND) continue;
            if (swaps == null) swaps = new HashMap<>();
            swaps.put(id, next);
        }
        if (swaps == null) return 0;
        int n = 0;
        for (Map.Entry<Integer, Integer> e : swaps.entrySet()) {
            IntList at = new IntArrayList();
            section.find(IntList.of((int) e.getKey()), (int i) -> at.add(i));
            for (int i : at) section.set(i, e.getValue(), section.getRotationIndex(i), section.getFiller(i));
            n += at.size();
        }
        return n;
    }

    /** Takes over the networks saved under the old name, if there are none under the new one. */
    static void takeOver(HyTechGridResource saved, OldGrid old) {
        if (old == null || old.graph.isEmpty()) return;
        if (saved.graph == null) {
            saved.graph = HyTechGridResource.decode(old.graph);
            saved.engine = HyTechGridResource.decode(old.engine);
            saved.synced = old.synced;
            LOGGER.atInfo().log("Took over the networks saved by Hydrodynamics");
        }
        old.graph = old.engine = "";
    }

    /** The block component under its old id; {@link GridSystems.OldBlocks} replaces it. */
    static final class OldBlock implements Component<ChunkStore> {
        static final BuilderCodec<OldBlock> CODEC = BuilderCodec.builder(OldBlock.class, OldBlock::new).build();
        static ComponentType<ChunkStore, OldBlock> type;

        @Override
        public OldBlock clone() {
            return new OldBlock();
        }
    }

    /** The saved networks under their old id. */
    static final class OldGrid implements Resource<EntityStore> {
        static final BuilderCodec<OldGrid> CODEC = BuilderCodec.builder(OldGrid.class, OldGrid::new)
                .append(new KeyedCodec<>("Graph", Codec.STRING), (r, v) -> r.graph = v == null ? "" : v, r -> r.graph).add()
                .append(new KeyedCodec<>("Engine", Codec.STRING), (r, v) -> r.engine = v == null ? "" : v, r -> r.engine).add()
                .append(new KeyedCodec<>("Synced", Codec.BOOLEAN), (r, v) -> r.synced = v != null && v, r -> r.synced).add()
                .build();
        static ResourceType<EntityStore, OldGrid> type;
        String graph = "", engine = "";
        boolean synced;

        @Override
        public OldGrid clone() {
            OldGrid o = new OldGrid();
            o.graph = graph;
            o.engine = engine;
            o.synced = synced;
            return o;
        }
    }
}
