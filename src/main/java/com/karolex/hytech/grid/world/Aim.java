package com.karolex.hytech.grid.world;

import java.util.Collection;

import org.joml.Vector3d;
import org.joml.Vector3dc;

import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.Face;

/** Which arm of a pipe or wire a player means. */
final class Aim {
    /** A point this far outside the cell is no hit on it. */
    private static final double SLACK = 0.1;

    private Aim() {
    }

    /** Whether `hit` lies on the cell (the client's word is not taken for it). */
    static boolean on(BlockPos cell, Vector3dc hit) {
        return Math.abs(hit.x() - cell.x() - 0.5) <= 0.5 + SLACK && Math.abs(hit.y() - cell.y() - 0.5) <= 0.5 + SLACK
                && Math.abs(hit.z() - cell.z() - 0.5) <= 0.5 + SLACK;
    }

    /** The face among `arms` whose arm lies nearest to the point hit; null without arms. */
    static Face nearest(BlockPos cell, Vector3dc hit, Collection<Face> arms) {
        Face best = null;
        double most = Double.NEGATIVE_INFINITY;
        for (Face f : arms) {
            double d = (hit.x() - cell.x() - 0.5) * f.dx + (hit.y() - cell.y() - 0.5) * f.dy + (hit.z() - cell.z() - 0.5) * f.dz;
            if (d > most) {
                most = d;
                best = f;
            }
        }
        return best;
    }

    /** The face among `arms` whose arm a look from `eye` along `direction` passes closest to; null without arms. */
    static Face along(BlockPos cell, Vector3dc eye, Vector3dc direction, Collection<Face> arms) {
        Face best = null;
        double least = Double.POSITIVE_INFINITY;
        Vector3d ray = new Vector3d(direction).normalize();
        for (Face f : arms) {
            double d = Double.POSITIVE_INFINITY;
            for (double t = 0.1; t <= 0.5; t += 0.05) {
                Vector3d p = new Vector3d(cell.x() + 0.5 + t * f.dx, cell.y() + 0.5 + t * f.dy, cell.z() + 0.5 + t * f.dz).sub(eye);
                d = Math.min(d, p.sub(new Vector3d(ray).mul(Math.max(0, p.dot(ray)))).length());
            }
            if (d < least) {
                least = d;
                best = f;
            }
        }
        return best;
    }
}
