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
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.ElementSpec;
import com.karolex.hytech.grid.api.Face;
import com.karolex.hytech.grid.api.GridQuery;
import com.karolex.hytech.grid.api.Link;
import com.karolex.hytech.grid.api.PortSpec;

/**
 * Every visible gauge shows what is measured: needles turn, floats rise, signal lamps light up, and a fitting stands where
 * a wire, cable or pipe is connected ({@link DialFace}). Each part is a small entity of its own ({@link Displays}), so the
 * block keeps its state and a turning machine its rotation. They stand only near players.
 */
final class Dials {
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();
    static final float INTERVAL = 0.05f;
    /** Rounds between two looks for blocks near players, and between two questions to the engine for one block. */
    private static final int LOOK = 10, ASK = 5;
    /** Parts appear nearer than this and go farther away than the second one (m); values are asked for within the third. */
    static final double NEAR = 40, FAR = 46, READ = 24;
    /** A needle closes this share of the gap in a second (as a rate). */
    private static final double RATE = 7;
    /** Most a needle moves per round: it passes the vertical in small steps, where the client turns the wrong way round. */
    private static final double MOVE = 0.06;
    /** Smallest step that is sent, as a part of the scale. */
    private static final double STEP = 0.002;
    /** No more parts than this stand at once. */
    static final int MOST = 1500;

    /** Needles are made anew at each step instead of being turned, for clients that do not turn standing entities. */
    static volatile boolean anew;

    private static final class Part {
        final DialFace face;
        double target, shown, sent = -1;
        boolean visible;
        Ref<EntityStore> entity;

        Part(DialFace face) {
            this.face = face;
        }
    }

    private static final class Block {
        final BlockView.Info info;
        final List<Part> parts = new ArrayList<>();
        long element = -1;
        boolean fresh = true, asked;
        double distance;

        Block(BlockView.Info info) {
            this.info = info;
            for (DialFace f : DialFace.ALL.get(info.block())) parts.add(new Part(f));
        }
    }

    private final WorldGrid grid;
    private final Map<BlockPos, Block> blocks = new HashMap<>();
    private int round, standing;
    /** Models the server does not know; everything else is still shown. */
    private final Set<String> missing = new HashSet<>();

    Dials(WorldGrid grid) {
        this.grid = grid;
    }

    /** Places looked at without a player (for the self test). */
    final List<Vector3d> watching = new ArrayList<>();

    /** One round, in a task of its own. */
    void tick() {
        if (DialFace.ALL.isEmpty()) return;
        round++;
        if (round % LOOK == 1) look();
        double close = 1 - Math.exp(-RATE * INTERVAL);
        for (Map.Entry<BlockPos, Block> e : blocks.entrySet()) {
            BlockPos at = e.getKey();
            Block b = e.getValue();
            if ((b.fresh || b.distance < READ && Math.floorMod(round + at.hashCode(), ASK) == 0) && !b.asked) ask(at, b);
            for (Part p : b.parts) {
                if (Math.abs(p.target - p.shown) > 1e-4) p.shown += Math.clamp((p.target - p.shown) * close, -MOVE, MOVE);
                show(at, b, p);
            }
        }
    }

    /** Looks which blocks with such parts are near a player. */
    private void look() {
        List<Vector3d> players = new ArrayList<>();
        for (PlayerRef p : grid.world.getPlayerRefs()) players.add(new Vector3d(p.getTransform().getPosition()));
        players.addAll(watching);
        look(players);
    }

    void look(List<Vector3d> eyes) {
        Map<BlockPos, Double> near = new HashMap<>();
        BlockGraph graph = grid.graph();
        for (Vector3d eye : eyes)
            for (int x = section(eye.x - FAR); x <= section(eye.x + FAR); x++)
                for (int y = section(eye.y - FAR); y <= section(eye.y + FAR); y++)
                    for (int z = section(eye.z - FAR); z <= section(eye.z + FAR); z++)
                        for (BlockPos p : graph.blocksInSection(x, y, z)) {
                            BlockView.Info info = graph.info(p);
                            if (info == null || !DialFace.ALL.containsKey(info.block())) continue;
                            double d = eye.distance(p.x() + 0.5, p.y() + 0.5, p.z() + 0.5);
                            if (d < (blocks.containsKey(p) ? FAR : NEAR) && grid.view.loaded(p)) near.merge(p, d, Math::min);
                        }
        for (BlockPos p : new ArrayList<>(blocks.keySet())) {
            Block b = blocks.get(p);
            if (near.containsKey(p) && same(b.info, graph.info(p))) continue;
            clear(b);
            blocks.remove(p);
        }
        for (Map.Entry<BlockPos, Double> e : near.entrySet()) {
            Block b = blocks.computeIfAbsent(e.getKey(), p -> new Block(graph.info(p)));
            b.distance = e.getValue();
            fittings(e.getKey(), b);
        }
    }

    private static int section(double v) {
        return (int) Math.floor(v) >> 5;
    }

    /** The same block in the same place; another state does not matter. */
    private static boolean same(BlockView.Info a, BlockView.Info b) {
        return b != null && a.block().equals(b.block()) && a.orientation().equals(b.orientation());
    }

    /** Which sides have a pipe, wire or cable connected. */
    private void fittings(BlockPos at, Block b) {
        if (b.parts.stream().noneMatch(p -> p.face.type() == DialFace.Type.FITTING)) return;
        ElementSpec spec = grid.graph().elementAt(at);
        Set<String> linked = spec == null ? Set.of() : linked(spec);
        for (Part p : b.parts) if (p.face.type() == DialFace.Type.FITTING) p.visible = linked.contains(cell(at, b.info.orientation(), p.face.at()) + " " + b.info.orientation().toWorld(p.face.side()) + p.face.key());
    }

    /** The cell of a block that a place in its model lies in. */
    private static BlockPos cell(BlockPos at, Orientation o, Vector3dc place) {
        Vector3d w = DialFace.world(at, o, place);
        return new BlockPos((int) Math.floor(w.x), (int) Math.floor(w.y), (int) Math.floor(w.z));
    }

    /** The connected sides of each cell, with the kind of fitting (the key of a {@link DialFace}): cell + " NORTHcable". */
    private Set<String> linked(ElementSpec spec) {
        Set<Integer> ports = new HashSet<>();
        for (Link l : grid.graph().links(spec.id())) {
            if (l.a() == spec.id()) ports.add(l.portA());
            if (l.b() == spec.id()) ports.add(l.portB());
        }
        Set<String> out = new HashSet<>();
        for (PortSpec p : spec.ports()) if (ports.contains(p.index()))
            out.add(p.block() + " " + p.face() + switch (p.conductor()) {
                case WATER -> "pipe";
                case WIRE -> "wire";
                default -> "cable";
            });
        return out;
    }

    private void ask(BlockPos at, Block b) {
        if (b.parts.stream().allMatch(p -> p.face.type() == DialFace.Type.FITTING)) return;
        ElementSpec spec = grid.graph().elementAt(at);
        if (spec == null) return;
        b.asked = true;
        grid.core.query(new GridQuery.Element(spec.id())).whenComplete((r, t) -> {
            if (!grid.run(() -> {
                b.asked = false;
                if (t != null) return;
                for (Part p : b.parts) {
                    if (p.face.type() == DialFace.Type.FITTING) continue;
                    double v = DialFace.value(spec, r, p.face.key());
                    if (p.face.type() == DialFace.Type.LAMP) p.visible = p.face.lit(v);
                    else p.target = p.face.part(spec, v);
                    if (b.fresh) p.shown = p.target;
                }
                b.fresh = false;
            })) b.asked = false;
        });
    }

    // ------------------------------------------------------------------ the entities

    private void show(BlockPos at, Block b, Part p) {
        boolean moves = p.face.type() == DialFace.Type.NEEDLE || p.face.type() == DialFace.Type.FLOAT;
        boolean want = moves ? !b.fresh : p.visible;
        boolean there = p.entity != null && p.entity.isValid();
        if (!want) {
            if (there) remove(p);
            return;
        }
        if (there && (!moves || Math.abs(p.shown - p.sent) < STEP)) return;
        Vector3d place = DialFace.world(at, b.info.orientation(), p.face.type() == DialFace.Type.FLOAT ? p.face.place(p.shown) : p.face.at());
        Vector3d ahead = DialFace.turned(b.info.orientation(), p.face.ahead(p.shown));
        Rotation3f rotation = Rotation3f.lookAt(ahead);
        if (there && !anew) {
            TransformComponent t = store().getComponent(p.entity, TransformComponent.getComponentType());
            if (t != null) {
                t.setPosition(place);
                t.setRotation(rotation);
                HeadRotation head = store().getComponent(p.entity, HeadRotation.getComponentType());
                if (head != null) head.setRotation(rotation);
            }
        } else {
            if (there) remove(p);
            if (standing >= MOST || missing.contains(p.face.model()) || !Displays.ticking(grid, place)) return;
            try {
                p.entity = Displays.model(store(), place, rotation, p.face.model(), 1);
                standing++;
            } catch (RuntimeException | LinkageError e) {
                if (missing.add(p.face.model())) LOGGER.atWarning().withCause(e).log("%s is not shown in %s", p.face.model(), grid.world.getName());
                return;
            }
        }
        p.sent = p.shown;
    }

    private void clear(Block b) {
        for (Part p : b.parts) if (p.entity != null) remove(p);
    }

    private void remove(Part p) {
        if (p.entity.isValid()) store().removeEntity(p.entity, RemoveReason.REMOVE);
        p.entity = null;
        p.sent = -1;
        standing--;
    }

    private Store<EntityStore> store() {
        return grid.world.getEntityStore().getStore();
    }

    /** What stands now, by kind (for the self test). */
    Map<DialFace.Type, Integer> count(BlockPos at) {
        Map<DialFace.Type, Integer> out = new HashMap<>();
        Block b = blocks.get(at);
        if (b != null) for (Part p : b.parts) if (p.entity != null && p.entity.isValid()) out.merge(p.face.type(), 1, Integer::sum);
        return out;
    }

    /** Where the first needle or float of a block stands on its scale, NaN if there is none (for the self test). */
    double shown(BlockPos at) {
        Block b = blocks.get(at);
        if (b != null) for (Part p : b.parts) if (p.face.type() == DialFace.Type.NEEDLE || p.face.type() == DialFace.Type.FLOAT) return p.shown;
        return Double.NaN;
    }
}
