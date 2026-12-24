package com.karolex.hydrodynamics.grid.world;

import java.util.Base64;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Resource;
import com.hypixel.hytale.component.ResourceType;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.karolex.hydrodynamics.grid.api.Ids;

/**
 * What a world saves of its networks ({@link Ids#RESOURCE}): the block graph, the engine's snapshot
 * and whether the two match. While the world runs, saving reads them fresh from its {@link WorldGrid}.
 */
public final class HydroGridResource implements Resource<EntityStore> {
    public static final BuilderCodec<HydroGridResource> CODEC = BuilderCodec.builder(HydroGridResource.class, HydroGridResource::new)
            .append(new KeyedCodec<>("Graph", Codec.STRING), (r, v) -> r.graph = decode(v), r -> encode(r.pull().graph)).add()
            .append(new KeyedCodec<>("Engine", Codec.STRING), (r, v) -> r.engine = decode(v), r -> encode(r.pull().engine)).add()
            .append(new KeyedCodec<>("Synced", Codec.BOOLEAN), (r, v) -> r.synced = v != null && v, r -> r.pull().synced).add()
            .build();

    private static ResourceType<EntityStore, HydroGridResource> type;

    /** The saved graph (or null). */
    byte[] graph;
    /** The saved engine snapshot (or null). */
    byte[] engine;
    /** Whether the snapshot matches the graph. */
    boolean synced;
    /** The running world's grid; saving reads from it. */
    transient volatile WorldGrid live;
    private transient long pulled = Long.MIN_VALUE;

    public HydroGridResource() {
    }

    /** Takes the live grid's current state, if there is one (once per save, not once per key). */
    private HydroGridResource pull() {
        WorldGrid g = live;
        long now = System.nanoTime();
        if (g != null && (pulled == Long.MIN_VALUE || now - pulled > 1_000_000_000L)) {
            g.store(this);
            pulled = now;
        }
        return this;
    }

    private static String encode(byte[] b) {
        return b == null ? "" : Base64.getEncoder().encodeToString(b);
    }

    private static byte[] decode(String s) {
        if (s == null || s.isEmpty()) return null;
        try {
            return Base64.getDecoder().decode(s);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    @Override
    public HydroGridResource clone() {
        HydroGridResource r = new HydroGridResource();
        pull();
        r.graph = graph == null ? null : graph.clone();
        r.engine = engine == null ? null : engine.clone();
        r.synced = synced;
        return r;
    }

    public static ResourceType<EntityStore, HydroGridResource> type() {
        return type;
    }

    static void setType(ResourceType<EntityStore, HydroGridResource> t) {
        type = t;
    }
}
