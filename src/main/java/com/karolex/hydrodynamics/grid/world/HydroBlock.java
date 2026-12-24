package com.karolex.hydrodynamics.grid.world;

import java.util.HashMap;
import java.util.Map;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.codec.codecs.map.MapCodec;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import com.karolex.hydrodynamics.grid.api.ElementKind;
import com.karolex.hydrodynamics.grid.api.Ids;

/**
 * The component on every block of ours ({@link Ids#COMPONENT}), from the block JSON:
 *
 * <pre>
 * "BlockType": { "BlockEntity": { "Components": { "Hydro_Block": { "Kind": "Valve", "Params": { "r": 0.01 } } } } }
 * </pre>
 *
 * `Kind` is an {@link ElementKind#id}; `Params` overrides the kind's defaults.
 */
public final class HydroBlock implements Component<ChunkStore> {
    public static final BuilderCodec<HydroBlock> CODEC = BuilderCodec.builder(HydroBlock.class, HydroBlock::new)
            .append(new KeyedCodec<>("Kind", Codec.STRING), (c, v) -> c.kind = v, c -> c.kind).add()
            .append(new KeyedCodec<>("Params", new MapCodec<>(Codec.DOUBLE, HashMap::new)),
                    (c, v) -> c.params = v == null ? new HashMap<>() : new HashMap<>(v), c -> c.params).add()
            .build();

    private static ComponentType<ChunkStore, HydroBlock> type;

    public String kind = "";
    public Map<String, Double> params = new HashMap<>();

    public HydroBlock() {
    }

    public HydroBlock(String kind, Map<String, Double> params) {
        this.kind = kind;
        this.params = new HashMap<>(params);
    }

    public ElementKind elementKind() {
        return ElementKind.fromId(kind);
    }

    @Override
    public HydroBlock clone() {
        return new HydroBlock(kind, params);
    }

    public static ComponentType<ChunkStore, HydroBlock> type() {
        return type;
    }

    /** Called once by the plugin's setup. */
    public static void setType(ComponentType<ChunkStore, HydroBlock> t) {
        type = t;
    }
}
