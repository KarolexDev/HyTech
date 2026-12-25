package com.karolex.hytech.grid.world;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.joml.Vector3d;
import org.joml.Vector3dc;

import com.hypixel.hytale.assetstore.map.AssetMapWithIndexes;
import com.hypixel.hytale.builtin.beam.AttachedBeam;
import com.hypixel.hytale.builtin.beam.BeamComponent;
import com.hypixel.hytale.builtin.beam.asset.Beam;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.Ids;

/**
 * Shows the graph's lines between poles: every conductor as a row of thin straight rods along {@link LinePath}. A rod
 * is a small model, made in many lengths (tools/hytech/line.py); the nearest one is scaled by a few percent to fit, so
 * all look equally thick. {@link #refresh} runs every few seconds and after changes (see {@link Displays}).
 */
final class LineVisuals {
    /** RODS: solid models. BEAMS: the client's beams, always turned to the viewer, two straight pieces per entity. */
    enum Style { RODS, BEAMS }

    static final Style LINE_STYLE = Style.RODS;

    /** Width of a beam; the dark band of its texture is about an eighth of that. */
    private static final float BEAM_SCALE = 0.3f;
    /** The rods' models are HyTech_Line_00, 01, ...: the first is this long (m), each next one longer by this factor. */
    static final double SHORTEST = 0.18, RATIO = 1.1;
    static final int LENGTHS = 31;
    /** How much longer than its piece of the path a rod is, so that no gap shows at the corners (m). */
    private static final double OVERLAP = 0.01;

    private record Rod(Vector3dc at, Rotation3f rotation, String model, float scale) implements Displays.Piece {
        @Override
        public Ref<EntityStore> spawn(Store<EntityStore> store) {
            return Displays.model(store, at, rotation, model, scale);
        }
    }

    /** A corner of the path and the corners before and after. */
    private record Beams(Vector3dc at, Vector3dc before, Vector3dc after) implements Displays.Piece {
        @Override
        public Ref<EntityStore> spawn(Store<EntityStore> store) {
            int beam = Beam.getAssetMap().getIndex(Ids.LINE_BEAM);
            if (beam == AssetMapWithIndexes.NOT_FOUND) throw new IllegalStateException("no beam " + Ids.LINE_BEAM);
            return BeamComponent.spawn(store, new Vector3d(at), AttachedBeam.toPosition(beam, BEAM_SCALE, null, new Vector3d(before)),
                    AttachedBeam.toPosition(beam, BEAM_SCALE, null, new Vector3d(after)));
        }
    }

    /** The two poles as they were when the line was drawn. */
    private record Poles(BlockView.Info a, BlockView.Info b) {
    }

    private final WorldGrid grid;
    private final Displays<BlockGraph.Line> drawn;
    /** Lines that burned: they leave no cable behind. */
    private final Set<BlockGraph.Line> burnt = new HashSet<>();

    LineVisuals(WorldGrid grid) {
        this.grid = grid;
        drawn = new Displays<>(grid);
    }

    void burnt(BlockGraph.Line line) {
        burnt.add(line);
    }

    boolean idle() {
        return drawn.isEmpty() && grid.graph().lines().isEmpty();
    }

    /** Brings the entities in line with the graph; on the world thread, in a task of its own. */
    void refresh() {
        Set<BlockGraph.Line> lines = new HashSet<>(grid.graph().lines());
        for (BlockGraph.Line l : drawn.keys()) {
            if (lines.contains(l)) continue;
            Poles from = (Poles) drawn.from(l);
            drawn.hide(l);
            if (!burnt.remove(l)) drop(l, from);
        }
        burnt.clear();
        for (BlockGraph.Line l : lines) {
            Poles from = new Poles(grid.graph().info(l.a()), grid.graph().info(l.b()));
            drawn.show(l, from, () -> pieces(l, from));
        }
    }

    private static List<Displays.Piece> pieces(BlockGraph.Line l, Poles poles) {
        List<LinePath.Point> from = LinePath.insulators(l.a(), poles.a, l.phases()), to = LinePath.insulators(l.b(), poles.b, l.phases());
        List<Displays.Piece> out = new ArrayList<>();
        for (int c = 0; c < from.size(); c++) {
            List<LinePath.Point> path = LinePath.sagging(from.get(c), to.get(c));
            if (LINE_STYLE == Style.RODS) for (int i = 1; i < path.size(); i++) out.add(rod(path.get(i - 1), path.get(i)));
            else for (int i = 1; i < path.size(); i += 2) out.add(new Beams(vector(path.get(i)), vector(path.get(i - 1)), vector(path.get(i + 1))));
        }
        return out;
    }

    private static Rod rod(LinePath.Point a, LinePath.Point b) {
        double length = a.distance(b) + OVERLAP;
        int n = nearest(length);
        return new Rod(new Vector3d((a.x() + b.x()) / 2, (a.y() + b.y()) / 2, (a.z() + b.z()) / 2),
                Rotation3f.lookAt(b.x() - a.x(), b.y() - a.y(), b.z() - a.z()), Ids.LINE_BEAM + String.format("_%02d", n), (float) (length / length(n)));
    }

    /** The rod model whose length (m) is nearest. */
    static int nearest(double length) {
        return (int) Math.clamp(Math.round(Math.log(length / SHORTEST) / Math.log(RATIO)), 0, LENGTHS - 1);
    }

    static double length(int model) {
        return SHORTEST * Math.pow(RATIO, model);
    }

    int standing() {
        return drawn.standing();
    }

    int made() {
        return drawn.made();
    }

    String state() {
        return drawn.state();
    }

    /** How much light cable a line of this length (m) takes. */
    static int cost(double length, int phases) {
        return (int) Math.ceil(length / 2) * (phases > 1 ? 2 : 1);
    }

    /** How much light cable a line between two poles takes. */
    static int cost(BlockGraph.Line l, BlockView.Info a, BlockView.Info b) {
        return cost(LinePath.insulators(l.a(), a, l.phases()).get(0).distance(LinePath.insulators(l.b(), b, l.phases()).get(0)), l.phases());
    }

    /** A line taken down gives its cable back at the pole that still stands (or stood last). */
    private void drop(BlockGraph.Line l, Poles poles) {
        BlockPos p = grid.graph().contains(l.a()) ? l.a() : l.b();
        grid.actions().drop(p, Ids.CABLE, cost(l, poles.a, poles.b));
    }

    private static Vector3d vector(LinePath.Point p) {
        return new Vector3d(p.x(), p.y(), p.z());
    }
}
