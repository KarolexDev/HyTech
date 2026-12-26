package com.karolex.hytech.grid.world;

import java.util.ArrayList;
import java.util.List;

import org.joml.Vector3d;
import org.joml.Vector3dc;

import com.hypixel.hytale.assetstore.map.AssetMapWithIndexes;
import com.hypixel.hytale.builtin.beam.AttachedBeam;
import com.hypixel.hytale.builtin.beam.BeamComponent;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.builtin.beam.asset.Beam;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.karolex.hytech.grid.api.Ids;

/**
 * A lead of the multimeter: the pin's model and a chain of the client's beams from it to the player's hand, sagging. The last
 * beam ends at the hand's node, so the client keeps it there between two updates.
 */
final class MeterLead {
    /** Points of the chain before the hand; the first is the end of the pin's handle. */
    static final int BEADS = 18;
    /** Points the curve is worked out with. */
    private static final int FINE = 60;
    /** Length of a pin with its handle; how far a bead must move to be sent (m). */
    private static final double HANDLE = 0.25, STILL = 0.01;
    /** Width of a beam; the band on its texture is an eighth of it. */
    private static final float SCALE = 0.2f;
    static final String HAND = "R-Attachment";

    private final Vector3dc start, out;
    /** The pin, then the beads from the pin to the hand. */
    private final List<Ref<EntityStore>> entities = new ArrayList<>();

    /** Puts the pin at `tip`, its handle pointing along `out`, and hangs the lead to the player. */
    MeterLead(Store<EntityStore> store, boolean red, Vector3dc tip, Vector3dc out, Ref<EntityStore> player, Vector3dc hand) {
        int beam = beam(red);
        Vector3d direction = new Vector3d(out).normalize();
        this.out = direction;
        start = new Vector3d(direction).mul(HANDLE).add(tip);
        entities.add(Displays.model(store, tip, Rotation3f.lookAt(direction), red ? Ids.PIN_RED : Ids.PIN_BLACK, 1));
        List<Vector3d> path = path(start, direction, hand);
        Ref<EntityStore> next = player;
        for (int i = BEADS - 1; i >= 0; i--) {
            next = BeamComponent.spawn(store, path.get(i), AttachedBeam.toEntity(beam, SCALE, null, next, next == player ? HAND : null));
            entities.add(1, next);
        }
    }

    static int beam(boolean red) {
        String id = red ? Ids.LEAD_RED : Ids.LEAD_BLACK;
        int beam = Beam.getAssetMap().getIndex(id);
        if (beam == AssetMapWithIndexes.NOT_FOUND) throw new IllegalStateException("no beam " + id);
        return beam;
    }

    /**
     * The beads of a lead: it leaves the pin along its handle (`out`) and arrives at `end` from below. Where it bends more, the
     * beads are closer.
     */
    static List<Vector3d> path(Vector3dc from, Vector3dc out, Vector3dc end) {
        double d = from.distance(end);
        Vector3d a = new Vector3d(out).mul(0.3 + 0.1 * d).add(from), b = new Vector3d(end).sub(0, 0.1 + 0.25 * d, 0);
        List<Vector3d> fine = new ArrayList<>();
        for (int i = 0; i <= FINE; i++) {
            double t = (double) i / FINE, u = 1 - t;
            fine.add(new Vector3d(from).mul(u * u * u).add(new Vector3d(a).mul(3 * u * u * t)).add(new Vector3d(b).mul(3 * u * t * t)).add(new Vector3d(end).mul(t * t * t)));
        }
        double length = 0;
        for (int i = 0; i < FINE; i++) length += fine.get(i).distance(fine.get(i + 1));
        double[] at = new double[FINE + 1]; // how far each point is, by length and by bend
        for (int i = 0; i < FINE; i++)
            at[i + 1] = at[i] + fine.get(i).distance(fine.get(i + 1)) / Math.max(length, 1e-9) + 0.24 * (bend(fine, i) + bend(fine, i + 1));
        List<Vector3d> beads = new ArrayList<>();
        for (int i = 0, k = 0; i < BEADS; i++) {
            double want = at[FINE] * i / (BEADS - 1);
            while (k < FINE - 1 && at[k + 1] < want) k++;
            double part = at[k + 1] > at[k] ? Math.min(1, (want - at[k]) / (at[k + 1] - at[k])) : 0;
            beads.add(new Vector3d(fine.get(k)).lerp(fine.get(k + 1), part));
        }
        return beads;
    }

    /** The angle (rad) at a point of a line, 0 at its ends. */
    private static double bend(List<Vector3d> line, int i) {
        if (i <= 0 || i >= line.size() - 1) return 0;
        double a = new Vector3d(line.get(i)).sub(line.get(i - 1)).angle(new Vector3d(line.get(i + 1)).sub(line.get(i)));
        return Double.isNaN(a) ? 0 : a;
    }

    /**
     * Where the lower end of the held meter can be; only the client knows. First as the player sees it: ahead, a little to the
     * right and low, whichever way one looks. Then as others and the camera behind see it: at the end of the arm, before the chest.
     */
    static List<Vector3d> hands(Vector3dc eye, Vector3dc look) {
        double h = Math.hypot(look.x(), look.z()), x = h < 1e-6 ? 0 : look.x() / h, z = h < 1e-6 ? -1 : look.z() / h;
        Vector3d ahead = new Vector3d(look).normalize(), right = new Vector3d(-z, 0, x), down = new Vector3d(ahead).cross(right);
        double arm = 0.35 * Math.asin(Math.clamp(ahead.y, -1, 1)) - 0.5;
        return List.of(new Vector3d(eye).add(ahead.mul(0.7)).add(new Vector3d(right).mul(0.18)).add(down.mul(0.36)),
                new Vector3d(eye).add(new Vector3d(right).mul(0.3)).add(0.6 * Math.cos(arm) * x, 0.6 * Math.sin(arm) - 0.35, 0.6 * Math.cos(arm) * z));
    }

    /**
     * Where the lead hangs before it rises to the hand: well below both {@link #hands}, so the last piece goes steeply up to
     * either of them and shows no corner.
     */
    static Vector3d rest(Vector3dc eye, Vector3dc look) {
        List<Vector3d> h = hands(eye, look);
        Vector3d a = h.get(0), b = h.get(1);
        return new Vector3d((a.x + b.x) / 2, Math.min(a.y, b.y) - 0.7, (a.z + b.z) / 2);
    }

    /** Lets the lead follow the hand; false if a part of it is gone. */
    boolean move(Store<EntityStore> store, Vector3dc hand) {
        for (Ref<EntityStore> r : entities) if (!r.isValid()) return false;
        List<Vector3d> path = path(start, out, hand);
        for (int i = 1; i < BEADS; i++) {
            TransformComponent t = store.getComponent(entities.get(i + 1), TransformComponent.getComponentType());
            if (t != null && path.get(i).distance(t.getPosition()) > STILL) t.setPosition(path.get(i));
        }
        return true;
    }

    void remove(Store<EntityStore> store) {
        for (Ref<EntityStore> r : entities) if (r.isValid()) store.removeEntity(r, RemoveReason.REMOVE);
    }
}
