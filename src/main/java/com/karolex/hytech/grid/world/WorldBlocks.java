package com.karolex.hytech.grid.world;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.joml.Vector3i;
import org.joml.Vector3ic;

import com.hypixel.hytale.component.Holder;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.math.shape.Box;
import com.hypixel.hytale.protocol.BlockMaterial;
import com.hypixel.hytale.protocol.DrawType;
import com.hypixel.hytale.protocol.Opacity;
import com.hypixel.hytale.server.core.asset.type.blockhitbox.BlockBoundingBoxes;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.RotationTuple;
import com.hypixel.hytale.server.core.asset.type.buildertool.config.BlockTypeListAsset;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.connectedblocks.ConnectedBlockRuleSet;
import com.hypixel.hytale.server.core.universe.world.connectedblocks.ConnectedBlockShape;
import com.hypixel.hytale.server.core.universe.world.connectedblocks.CustomConnectedBlockTemplateAsset;
import com.hypixel.hytale.server.core.universe.world.connectedblocks.CustomTemplateConnectedBlockRuleSet;
import com.hypixel.hytale.server.core.universe.world.connectedblocks.config.ConnectedBlockFaceTags;
import com.hypixel.hytale.server.core.universe.world.connectedblocks.config.PatternedConnectedBlockRuleSet;
import com.hypixel.hytale.server.core.universe.world.connectedblocks.config.PatternedConnectedBlockRuleSetAsset;
import com.hypixel.hytale.server.core.universe.world.connectedblocks.config.shape.ConnectedBlockShapeConfig;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import com.hypixel.hytale.server.core.util.FillerBlockUtil;
import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.Face;

/**
 * The block graph's view of one world: our blocks read from the chunk sections (world thread only).
 * A block is ours when its block type's block entity template carries {@link HyTechBlock}. Chain
 * blocks are ready to connect on all six faces: which ones do follows from {@link #joins}, the ports
 * around and the cuts, and {@link Shapes} shows it.
 */
public final class WorldBlocks implements BlockView {
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();
    private static final int ALL_FACES = 63;
    private static final String UNCONNECTED = "Disconnected";
    private static final Set<String> WARNED = ConcurrentHashMap.newKeySet();
    private static final Field TEMPLATE_SHAPES = templateShapes();

    private final World world;

    public WorldBlocks(World world) {
        this.world = world;
    }

    public World world() {
        return world;
    }

    /** The section of a block, or null if it is not loaded. */
    Ref<ChunkStore> section(int x, int y, int z) {
        Ref<ChunkStore> ref = world.getChunkStore().getChunkSectionReferenceAtBlock(x, y, z);
        return ref != null && ref.isValid() ? ref : null;
    }

    BlockSection blocks(Ref<ChunkStore> section) {
        return world.getChunkStore().getStore().getComponent(section, BlockSection.getComponentType());
    }

    @Override
    public boolean loaded(BlockPos pos) {
        Ref<ChunkStore> s = section(pos.x(), pos.y(), pos.z());
        return s != null && blocks(s) != null;
    }

    /** The block type at `pos`, or null if not loaded. */
    BlockType blockType(BlockPos pos) {
        Ref<ChunkStore> s = section(pos.x(), pos.y(), pos.z());
        BlockSection b = s == null ? null : blocks(s);
        return b == null ? null : BlockType.getAssetMap().getAsset(b.get(pos.x(), pos.y(), pos.z()));
    }

    @Override
    public Info at(BlockPos pos) {
        Ref<ChunkStore> s = section(pos.x(), pos.y(), pos.z());
        BlockSection section = s == null ? null : blocks(s);
        if (section == null) return null;
        int x = pos.x(), y = pos.y(), z = pos.z();
        int id = section.get(x, y, z);
        if (id == BlockType.EMPTY_ID || section.getFiller(x, y, z) != 0) return null;
        BlockType type = BlockType.getAssetMap().getAsset(id);
        HyTechBlock hytech = hytech(type);
        if (hytech == null) return null;
        ElementKind kind = kind(hytech, type);
        if (kind == null) return null;
        int rotation = section.getRotationIndex(x, y, z);
        // chain and tank states are connected shapes, not looks
        String state = kind.shape == ElementKind.Shape.DEVICE ? type.getStateForBlock(type) : null;
        return new Info(kind, hytech.params, kind.shape == ElementKind.Shape.CHAIN ? ALL_FACES : 0, Orientation.ofIndex(rotation),
                Dispatch.look(kind, state), kind.shape == ElementKind.Shape.DEVICE ? cells(id, rotation) : null, Dispatch.base(type.getId()));
    }

    /** The faces on which the block at `pos` shows an arm; 0 if nothing of ours is loaded there. */
    int shown(BlockPos pos) {
        Ref<ChunkStore> s = section(pos.x(), pos.y(), pos.z());
        BlockSection section = s == null ? null : blocks(s);
        if (section == null) return 0;
        int id = section.get(pos.x(), pos.y(), pos.z());
        BlockType type = BlockType.getAssetMap().getAsset(id);
        return hytech(type) == null ? 0 : connections(type, id, section.getRotationIndex(pos.x(), pos.y(), pos.z()));
    }

    /** By the lists the server's connected shapes use, one per block: "HyTech_Wire_Red_Joins". */
    @Override
    public boolean joins(Info a, Info b) {
        return a.block().equals(b.block()) || lists(a.block(), b.block()) && lists(b.block(), a.block());
    }

    private static boolean lists(String block, String other) {
        BlockTypeListAsset list = BlockTypeListAsset.getAssetMap().getAsset(block + "_Joins");
        return list == null || other.isEmpty() || list.getBlockTypeKeys().contains(other);
    }

    /** Every cell a block covers (the server fills them by its hitbox), as offsets from its origin; null for one cell. */
    static List<BlockPos> cells(int id, int rotation) {
        BlockBoundingBoxes.RotatedVariantBoxes boxes = FillerBlockUtil.multiCellFootprint(id, rotation);
        if (boxes == null) return null;
        List<BlockPos> out = new ArrayList<>();
        out.add(new BlockPos(0, 0, 0));
        FillerBlockUtil.forEachFillerBlock(boxes, (x, y, z) -> {
            if (x != 0 || y != 0 || z != 0) out.add(new BlockPos(x, y, z));
        });
        return out;
    }

    /** Our component on a block type, or null. */
    static HyTechBlock hytech(BlockType type) {
        if (type == null || HyTechBlock.type() == null) return null;
        Holder<ChunkStore> template = type.getBlockEntity();
        return template == null ? null : template.getComponent(HyTechBlock.type());
    }

    /** The element kind a block type of ours stands for, or null if it names none we know. */
    static ElementKind kind(HyTechBlock hytech, BlockType type) {
        try {
            ElementKind k = hytech.elementKind();
            if (k.block != null) return k;
        } catch (IllegalArgumentException ignored) {
            // reported below
        }
        if (WARNED.add(type.getId()))
            LOGGER.atWarning().log("Block %s has HyTech_Block kind '%s', which is no block kind", type.getId(), hytech.kind);
        return null;
    }

    /** World faces of a chain block's connected shape. */
    @SuppressWarnings("deprecation")
    static int connections(BlockType type, int id, int rotation) {
        ConnectedBlockRuleSet rules = type.getConnectedBlockRuleSet();
        RotationTuple turn = RotationTuple.get(rotation);
        int bits = 0;
        boolean found = false;
        if (rules instanceof PatternedConnectedBlockRuleSet patterned) {
            PatternedConnectedBlockRuleSetAsset asset = patterned.getRuleSetAsset();
            String shapeId = patterned.getShapeIdForBlockType(id);
            ConnectedBlockShapeConfig shape = asset == null || shapeId == null || asset.getShapes() == null ? null : asset.getShapes().get(shapeId);
            if (shape != null && shape.getFaceTags() != null) {
                found = true;
                RotationTuple relative = shape.getRelativeRotation();
                for (Map.Entry<Vector3ic, ? extends Set<String>> e : shape.getFaceTags().getBlockFaceTags().entrySet()) {
                    if (e.getValue() == null || e.getValue().isEmpty()) continue;
                    Vector3i v = new Vector3i(e.getKey());
                    if (relative != null) relative.applyRotationTo(v);
                    turn.applyRotationTo(v);
                    bits |= bit(v);
                }
            }
        } else if (rules instanceof CustomTemplateConnectedBlockRuleSet template) {
            Map<String, ConnectedBlockShape> shapes = templateShapes(template.getShapeTemplateAsset());
            if (shapes != null) {
                for (String name : template.getShapesForBlockType(id)) {
                    if (name.equals(UNCONNECTED)) {
                        // tagged on all faces to attract neighbours, but this block has found none it joins
                        found = true;
                        continue;
                    }
                    ConnectedBlockShape shape = shapes.get(name);
                    ConnectedBlockFaceTags tags = shape == null ? null : shape.getFaceTags();
                    if (tags == null) continue;
                    found = true;
                    for (Map.Entry<Vector3ic, ? extends Set<String>> e : tags.getBlockFaceTags().entrySet()) {
                        if (e.getValue() == null || e.getValue().isEmpty()) continue;
                        Vector3i v = new Vector3i(e.getKey());
                        turn.applyRotationTo(v);
                        bits |= bit(v);
                    }
                }
            }
        }
        return found ? bits : ALL_FACES;
    }

    private static int bit(Vector3i v) {
        try {
            return Face.of(v.x, v.y, v.z).bit;
        } catch (IllegalArgumentException e) {
            return 0;
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, ConnectedBlockShape> templateShapes(CustomConnectedBlockTemplateAsset asset) {
        if (asset == null || TEMPLATE_SHAPES == null) return null;
        try {
            return (Map<String, ConnectedBlockShape>) TEMPLATE_SHAPES.get(asset);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    /** The template's shapes have no getter (yet): read the field, as v1 did. */
    private static Field templateShapes() {
        try {
            Field f = CustomConnectedBlockTemplateAsset.class.getDeclaredField("connectedBlockShapes");
            f.setAccessible(true);
            return f;
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOGGER.atWarning().log("Cannot read connected-block template shapes (%s); pipes connect on all faces", e);
            return null;
        }
    }

    /** Whether a block type fills its cell and hides what is in it: it can hold a wire. */
    static boolean host(BlockType type) {
        if (type == null || type.isUnknown() || type.getMaterial() != BlockMaterial.Solid || type.getOpacity() != Opacity.Solid || hytech(type) != null)
            return false;
        if (type.getDrawType() != DrawType.Cube && type.getDrawType() != DrawType.CubeWithModel) return false;
        BlockBoundingBoxes box = BlockBoundingBoxes.getAssetMap().getAsset(type.getHitboxTypeIndex());
        Box b = box == null || box.protrudesUnitBox() || box.get(0).hasDetailBoxes() ? null : box.get(0).getBoundingBox();
        return b != null && b.min.equals(Box.UNIT.min) && b.max.equals(Box.UNIT.max);
    }

    /** Our block positions in one loaded section (for /hytech rebuild). */
    Set<BlockPos> scan(int sx, int sy, int sz) {
        Set<BlockPos> out = new HashSet<>();
        Ref<ChunkStore> s = section(sx << 5, sy << 5, sz << 5);
        BlockSection section = s == null ? null : blocks(s);
        if (section == null) return out;
        Map<Integer, Boolean> ours = new HashMap<>();
        for (int x = 0; x < 32; x++)
            for (int y = 0; y < 32; y++)
                for (int z = 0; z < 32; z++) {
                    int wx = (sx << 5) + x, wy = (sy << 5) + y, wz = (sz << 5) + z;
                    int id = section.get(wx, wy, wz);
                    if (id == BlockType.EMPTY_ID) continue;
                    if (ours.computeIfAbsent(id, i -> hytech(BlockType.getAssetMap().getAsset(i)) != null))
                        out.add(new BlockPos(wx, wy, wz));
                }
        return out;
    }
}
