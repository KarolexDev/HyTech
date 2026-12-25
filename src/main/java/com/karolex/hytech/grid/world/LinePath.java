package com.karolex.hytech.grid.world;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.karolex.hytech.grid.api.Face;

/**
 * Where the conductors of a line run: from insulator to insulator, sagging like a parabola, drawn as straight pieces.
 * <p>
 * A pole's block parameters say where its insulators are, in m: lineHeight above the floor of its origin cell (default:
 * just below the top of its highest cell), lineSpread between neighbouring conductors along the model's x axis (default
 * 0.35), lineX and lineZ from the centre of the origin cell to the middle of the row (default 0). The conductors
 * L1, L2, L3, N follow each other from west to east.
 */
final class LinePath {
    /** Sag in the middle, as a share of the distance. */
    static final double SAG = 0.045;

    record Point(double x, double y, double z) {
        double distance(Point o) {
            return Math.sqrt((x - o.x) * (x - o.x) + (y - o.y) * (y - o.y) + (z - o.z) * (z - o.z));
        }
    }

    private LinePath() {
    }

    /** The insulator of each conductor of a pole with its origin at `at`. */
    static List<Point> insulators(com.karolex.hytech.grid.api.BlockPos at, BlockView.Info pole, int phases) {
        int top = 0;
        for (var c : pole.cells()) top = Math.max(top, c.y());
        Map<String, Double> p = pole.params();
        double y = at.y() + p.getOrDefault("lineHeight", top + 0.9), spread = p.getOrDefault("lineSpread", 0.35);
        double x0 = p.getOrDefault("lineX", 0.0), z0 = p.getOrDefault("lineZ", 0.0);
        Face ex = pole.orientation().toWorld(Face.EAST), ez = pole.orientation().toWorld(Face.SOUTH);
        List<Point> out = new ArrayList<>();
        for (int i = 0; i <= phases; i++) {
            double x = x0 + (i - phases / 2.0) * spread;
            out.add(new Point(at.x() + 0.5 + x * ex.dx + z0 * ez.dx, y, at.z() + 0.5 + x * ex.dz + z0 * ez.dz));
        }
        return out;
    }

    /** Pieces are about this long (m), the outermost ones longer and the middle ones shorter by {@link #FINER}. */
    private static final double PIECE = 2.3, FINER = 0.3;

    /** The corners of the pieces between two points: an even number of pieces, shorter towards the middle, none much over 3 m. */
    static List<Point> sagging(Point a, Point b) {
        double d = a.distance(b);
        int half = Math.max(d < 4 ? 2 : 3, (int) Math.ceil(d / 2 / PIECE));
        List<Point> out = new ArrayList<>();
        for (int i = 0; i <= 2 * half; i++) {
            double u = Math.min(i, 2 * half - i) / (double) half, near = u * (1 + FINER * (1 - u)) / 2, t = i <= half ? near : 1 - near;
            out.add(new Point(a.x + t * (b.x - a.x), a.y + t * (b.y - a.y) - 4 * SAG * d * t * (1 - t), a.z + t * (b.z - a.z)));
        }
        return out;
    }
}
