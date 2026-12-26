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
    static final int BEADS = 14;
    /** Length of a pin with its handle; how far a bead must move to be sent (m). */
    private static final double HANDLE = 0.25, STILL = 0.01;
    /** Width of a beam; the band on its texture is an eighth of it. */
    private static final float SCALE = 0.2f;
    private static final String HAND = "R-Attachment";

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
     * The beads of a lead: it leaves the pin along its handle (`out`) and hangs straight down from the meter. So if the hand is
     * not quite where {@link #hand} thinks, the last piece only becomes a little longer or shorter and shows no corner.
     */
    static List<Vector3d> path(Vector3dc from, Vector3dc out, Vector3dc hand) {
        List<Vector3d> beads = new ArrayList<>();
        double d = from.distance(hand);
        Vector3d a = new Vector3d(out).mul(0.05 + 0.15 * d).add(from), b = new Vector3d(hand).sub(0, 0.15 + 0.2 * d, 0);
        for (int i = 0; i < BEADS; i++) {
            double t = 0.76 * i / (BEADS - 1), u = 1 - t; // the last piece is the longest
            beads.add(new Vector3d(from).mul(u * u * u).add(new Vector3d(a).mul(3 * u * u * t)).add(new Vector3d(b).mul(3 * u * t * t)).add(new Vector3d(hand).mul(t * t * t)));
        }
        return beads;
    }

    /** About where the lower end of the held meter is, as its player sees it: ahead, a little to the right and low, whichever way one looks. */
    static Vector3d hand(Vector3dc eye, Vector3dc look) {
        double h = Math.hypot(look.x(), look.z()), x = h < 1e-6 ? 0 : look.x() / h, z = h < 1e-6 ? -1 : look.z() / h;
        Vector3d ahead = new Vector3d(look).normalize(), right = new Vector3d(-z, 0, x), down = new Vector3d(ahead).cross(right);
        return new Vector3d(eye).add(ahead.mul(0.7)).add(right.mul(0.18)).add(down.mul(0.36));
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
