package com.karolex.hytech.grid.world;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.universe.world.SetBlockSettings;
import com.hypixel.hytale.server.core.universe.world.chunk.BlockOperations;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.connectedblocks.CustomTemplateConnectedBlockRuleSet;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import com.hypixel.hytale.server.core.util.FillerBlockUtil;
import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.Face;

/**
 * Shows every pipe, wire and cable in the shape the block graph wants. The server picks connected shapes by itself when
 * blocks come and go, but knows nothing of cuts, of wires inside other blocks and of which joints carry a flange. A
 * block that shows the wrong shape is set to the right one without telling its neighbours, so nothing answers and the
 * next look finds it right. A shape the block does not have stays as the server chose it.
 */
final class Shapes {
    private static final int SET = SetBlockSettings.NO_SEND_PARTICLES | SetBlockSettings.NO_SEND_AUDIO | SetBlockSettings.NO_DROP_ITEMS
            | SetBlockSettings.NO_UPDATE_NEIGHBOR_CONNECTIONS;

    /** One block state in one rotation: its arms and, for a straight pipe, its flanges, as world faces. */
    record Look(int id, int rotation, int arms, int flanges) {
    }

    private final WorldGrid grid;
    /** The looks of each block by its id without state. */
    private final Map<String, List<Look>> looks = new HashMap<>();

    Shapes(WorldGrid grid) {
        this.grid = grid;
    }

    /** Corrects the chain blocks at these positions and those whose flanges depend on them. */
    void fix(Collection<BlockPos> changed) {
        BlockGraph graph = grid.graph();
        Set<BlockPos> todo = new LinkedHashSet<>(changed);
        for (BlockPos p : changed)
            for (Face f : Face.values()) {
                BlockPos n = p.offset(f);
                BlockView.Info info = graph.info(n);
                if (info == null || info.kind().shape != ElementKind.Shape.CHAIN) continue;
                todo.add(n);
                if (info.kind() == ElementKind.PIPE) todo.add(n.offset(f));
            }
        for (BlockPos p : todo) fix(p);
    }

    private void fix(BlockPos p) {
        BlockGraph graph = grid.graph();
        BlockView.Info info = graph.info(p);
        if (info == null || info.kind().shape != ElementKind.Shape.CHAIN || graph.embedded(p)) return;
        Ref<ChunkStore> section = grid.view.section(p.x(), p.y(), p.z());
        BlockSection blocks = section == null ? null : grid.view.blocks(section);
        if (blocks == null) return;
        int id = blocks.get(p.x(), p.y(), p.z()), rotation = blocks.getRotationIndex(p.x(), p.y(), p.z());
        BlockType type = BlockType.getAssetMap().getAsset(id);
        if (type == null || !Dispatch.base(type.getId()).equals(info.block())) return; // changed since it was read
        Look want = look(looks(info.block()), id, rotation, graph.wanted(p), graph.flanges(p));
        if (want == null || want.id == id && want.rotation == rotation) return;
        BlockOperations.setBlock(grid.world.getChunkStore(), section, p.x(), p.y(), p.z(), want.id, BlockType.getAssetMap().getAsset(want.id),
                want.rotation, FillerBlockUtil.NO_FILLER, SET);
    }

    /** Puts the wire or cable `block` at `p` in the shape the graph wants there; false if that is impossible. */
    boolean put(BlockPos p, String block) {
        Ref<ChunkStore> section = grid.view.section(p.x(), p.y(), p.z());
        Look want = look(looks(block), -1, 0, grid.graph().wanted(p), -1);
        int id = want != null ? want.id : BlockType.getAssetMap().getIndex(block);
        BlockType type = BlockType.getAssetMap().getAsset(id);
        if (section == null || type == null || type.isUnknown()) return false;
        BlockOperations.setBlock(grid.world.getChunkStore(), section, p.x(), p.y(), p.z(), id, type, want == null ? 0 : want.rotation,
                FillerBlockUtil.NO_FILLER, SET);
        return true;
    }

    /**
     * The look with these arms and flanges (-1: no straight pipe). The one shown now stays if it fits, whatever its
     * rotation. Without a look with the right flanges, any with the right arms does; null if there is none.
     */
    static Look look(List<Look> looks, int id, int rotation, int arms, int flanges) {
        Look best = null;
        int most = -1;
        for (Look l : looks) {
            if (l.arms != arms) continue;
            boolean shown = l.id == id && l.rotation == rotation;
            int score = (flanges < 0 || l.flanges == flanges ? 4 : l.flanges == l.arms ? 2 : 0) + (shown ? 1 : 0);
            if (score > most) {
                most = score;
                best = l;
            }
        }
        return best;
    }

    /** The looks of a chain block by its id without state; empty if it has no connected shapes. */
    List<Look> looks(String block) {
        return looks.computeIfAbsent(block, Shapes::read);
    }

    private static List<Look> read(String block) {
        BlockType base = BlockType.getAssetMap().getAsset(block);
        List<Look> out = new ArrayList<>();
        if (base == null || !(base.getConnectedBlockRuleSet() instanceof CustomTemplateConnectedBlockRuleSet rules)
                || rules.getShapeNameToBlockPatternMap() == null) return out;
        for (var shape : rules.getShapeNameToBlockPatternMap().values()) {
            Map<Integer, String> states = new HashMap<>();
            for (Integer id : shape.getResolvedKeys()) {
                BlockType type = id == null ? null : BlockType.getAssetMap().getAsset(id);
                if (type != null && !type.isUnknown() && Dispatch.base(type.getId()).equals(block)) states.put(id, type.getId());
            }
            String plain = states.values().stream().min(Comparator.comparingInt(String::length)).orElse("");
            for (Map.Entry<Integer, String> e : states.entrySet())
                for (int yaw = 0; yaw < 4; yaw++) {
                    Orientation o = new Orientation(yaw, 0, 0);
                    int arms = WorldBlocks.connections(BlockType.getAssetMap().getAsset(e.getKey()), e.getKey(), o.index());
                    out.add(new Look(e.getKey(), o.index(), arms, flanges(e.getValue().substring(plain.length()), o, arms)));
                }
        }
        // the same choice on every start
        out.sort(Comparator.comparing((Look l) -> BlockType.getAssetMap().getAsset(l.id).getId()).thenComparingInt(Look::rotation));
        return out;
    }

    /** The flanges of a straight pipe's state by the letter after the shape's name: "" both, A west or bottom, B east or top, N none. */
    static int flanges(String letter, Orientation o, int arms) {
        boolean vertical = (arms & (Face.UP.bit | Face.DOWN.bit)) != 0;
        return switch (letter.toUpperCase(Locale.ROOT)) {
            case "A" -> vertical ? Face.DOWN.bit : o.toWorld(Face.WEST).bit;
            case "B" -> vertical ? Face.UP.bit : o.toWorld(Face.EAST).bit;
            case "N" -> 0;
            default -> arms;
        };
    }
}
