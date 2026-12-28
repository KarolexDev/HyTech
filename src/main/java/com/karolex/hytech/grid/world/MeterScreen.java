package com.karolex.hytech.grid.world;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.joml.Vector3dc;
import org.joml.Vector3f;

import com.hypixel.hytale.assetstore.map.AssetMapWithIndexes;
import com.hypixel.hytale.builtin.beam.AttachedBeam;
import com.hypixel.hytale.builtin.beam.BeamComponent;
import com.hypixel.hytale.builtin.beam.asset.Beam;
import com.hypixel.hytale.builtin.mounts.MountedComponent;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.protocol.MovementControllerType;
import com.hypixel.hytale.server.core.asset.type.entityeffect.config.EntityEffect;
import com.hypixel.hytale.server.core.asset.type.model.config.Model;
import com.hypixel.hytale.server.core.asset.type.model.config.ModelAsset;
import com.hypixel.hytale.server.core.asset.type.model.config.ModelAttachment;
import com.hypixel.hytale.server.core.entity.effect.EffectControllerComponent;
import com.hypixel.hytale.server.core.modules.entity.component.ModelComponent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.karolex.hytech.grid.api.Ids;

/**
 * Ways to put the value on the held multimeter. In first person the client draws the arm on its own, not where the player's hand
 * is in the world, so whatever is only tied to the hand floats beside the meter; right in both views is only what belongs to the
 * player's model, {@link Kind#PLATES}. The client takes the meter out again whenever that changes, so it changes seldom.
 */
final class MeterScreen {
    enum Kind {
        /** Each bar of a digit is a short beam between two points of the hand; right in third person only. */
        BEAMS("1"),
        /** An entity of its own on the hand, with the digits as its attachments. */
        MOUNTED("2"),
        /** The digits attached to the player, see {@link Settled}. */
        PLATES("3");

        final String id;

        Kind(String id) {
            this.id = id;
        }
    }

    /**
     * Where the display is in the space of the hand's node (units of the model, 64 to a block): its left upper corner as one
     * reads it, and its front; two pixels are one unit. The same place as tools/hytech/items.py, plate_on.
     */
    private static final float LEFT = 11.5f, TOP = 46.5f, FRONT = -6.45f, UNIT = 1 / 64f, PIXEL = 0.5f;
    /** A seat no real passenger of a player takes. */
    private static final int SEAT = 4859;
    private static final String PLATE = "Items/HyTech/Multimeter/Reading/";

    /** The entity of {@link Kind#MOUNTED}, or null. */
    private Ref<EntityStore> entity;

    /** Shows a face in one of the ways and takes the others away. */
    void show(Store<EntityStore> store, Ref<EntityStore> who, Vector3dc at, Kind kind, MeterFace face) {
        beams(store, who, kind == Kind.BEAMS ? face : null);
        plates(store, who, kind == Kind.PLATES ? face.signs() : List.of());
        if (kind == Kind.MOUNTED) mounted(store, who, at, face);
        else drop(store);
    }

    void hide(Store<EntityStore> store, Ref<EntityStore> who) {
        drop(store);
        if (who != null && who.isValid()) clear(store, who);
    }

    /** Takes everything off a player that may be left on them. */
    static void clear(Store<EntityStore> store, Ref<EntityStore> who) {
        beams(store, who, null);
        plates(store, who, List.of());
    }

    // ------------------------------------------------------------------ beams

    static int ink() {
        int i = Beam.getAssetMap().getIndex(Ids.METER_INK);
        if (i == AssetMapWithIndexes.NOT_FOUND) throw new IllegalStateException("no beam " + Ids.METER_INK);
        return i;
    }

    /** Leaves exactly the bars of this face on the player's hand (null: none), and beams of others alone. */
    private static void beams(Store<EntityStore> store, Ref<EntityStore> who, MeterFace face) {
        BeamComponent all = store.getComponent(who, BeamComponent.getComponentType());
        if (all == null && face == null) return;
        int ink = ink();
        List<AttachedBeam> now = new ArrayList<>();
        boolean had = false;
        if (all != null) for (AttachedBeam b : all.getBeams()) {
            if (b.beamIndex() == ink) had = true;
            else now.add(b);
        }
        if (!had && face == null) return;
        if (face != null) for (MeterFace.Bar b : face.bars())
            now.add(AttachedBeam.toEntity(ink, b.width() * PIXEL * UNIT, MeterLead.HAND, place(b.x0(), b.y0()), who, MeterLead.HAND, place(b.x1(), b.y1())));
        if (all != null) all.set(now);
        else store.addComponent(who, BeamComponent.getComponentType(), new BeamComponent(now.toArray(AttachedBeam[]::new)));
    }

    /** A point of the display (pixels from its left upper corner) in the space of the hand's node (m). */
    static Vector3f place(float x, float y) {
        return new Vector3f(LEFT - x * PIXEL, TOP - y * PIXEL, FRONT).mul(UNIT);
    }

    // ------------------------------------------------------------------ an entity of its own

    private void mounted(Store<EntityStore> store, Ref<EntityStore> who, Vector3dc at, MeterFace face) {
        if (entity == null || !entity.isValid()) {
            entity = Displays.model(store, at, new Rotation3f(), Ids.METER_SCREEN, 1);
            store.addComponent(entity, MountedComponent.getComponentType(),
                    MountedComponent.forEntity(who, SEAT, MeterLead.HAND, new Vector3f(), MovementControllerType.Passenger));
        }
        ModelAsset asset = ModelAsset.getAssetMap().getAsset(Ids.METER_SCREEN);
        ModelAttachment[] digits = face.signs().stream().map(n -> new ModelAttachment(PLATE + n + ".blockymodel", PLATE + n + ".png", null, null, 1))
                .toArray(ModelAttachment[]::new);
        Model model = Model.createStaticScaledModel(asset, 1);
        store.putComponent(entity, ModelComponent.getComponentType(), new ModelComponent(model.withAttachments(digits, model.getConditionalAttachmentIds())));
    }

    /** Keeps the entity near its player, so that whoever sees one gets the other. */
    void follow(Store<EntityStore> store, Vector3dc at) {
        if (entity == null || !entity.isValid()) return;
        TransformComponent t = store.getComponent(entity, TransformComponent.getComponentType());
        if (t != null && t.getPosition().distance(at) > 0.5) t.setPosition(new org.joml.Vector3d(at));
    }

    private void drop(Store<EntityStore> store) {
        if (entity != null && entity.isValid()) store.removeEntity(entity, RemoveReason.REMOVE);
        entity = null;
    }

    Ref<EntityStore> entity() {
        return entity;
    }

    // ------------------------------------------------------------------ plates on the player

    /** Leaves exactly these plates on the held model's display: each is an entity effect that attaches a small model to the hand. */
    private static void plates(Store<EntityStore> store, Ref<EntityStore> who, List<String> names) {
        EffectControllerComponent effects = store.getComponent(who, EffectControllerComponent.getComponentType());
        if (effects == null) return;
        Set<Integer> want = new HashSet<>();
        for (String name : names) {
            int i = EntityEffect.getAssetMap().getIndex(Ids.METER_SIGN + name);
            if (i != AssetMapWithIndexes.NOT_FOUND) want.add(i);
        }
        for (int i : effects.getActiveEffects().keySet().toIntArray()) {
            EntityEffect e = EntityEffect.getAssetMap().getAsset(i);
            if (e != null && e.getId().startsWith(Ids.METER_SIGN) && !want.contains(i)) effects.removeEffect(who, i, store);
        }
        for (int i : want) if (!effects.hasEffect(i)) effects.addInfiniteEffect(who, i, EntityEffect.getAssetMap().getAsset(i), store);
    }

    /** Lets a value through only when it has settled somewhere else, since each change of the plates moves the player's hand. */
    static final class Settled {
        /** How long (ns) a value must stay, how far (as a part of it) it may move meanwhile, and how far from the shown one it must be. */
        private static final long STAY = 1_000_000_000L;
        private static final double STILL = 0.01, OTHER = 0.02;
        /** A value that never comes to rest is shown at least this often (ns). */
        private static final long LONGEST = 5_000_000_000L;
        private MeterFace shown, next;
        private long since, off;

        /** The face to show now (ns). */
        MeterFace pass(MeterFace now, long time) {
            if (shown == null || shown.mode() != now.mode()) {
                next = null;
                return shown = now;
            }
            if (near(shown, now, OTHER)) {
                next = null;
                return shown;
            }
            if (next == null) off = time;
            if (next == null || !near(next, now, STILL)) {
                next = now;
                since = time;
            }
            if (time - since >= STAY || time - off >= LONGEST) {
                next = null;
                shown = now;
            }
            return shown;
        }

        private static boolean near(MeterFace a, MeterFace b, double part) {
            if (a.equals(b)) return true;
            double x = a.number(), y = b.number();
            return Math.abs(x - y) <= part * Math.max(Math.abs(x), Math.abs(y)); // false if either is no number
        }
    }
}
