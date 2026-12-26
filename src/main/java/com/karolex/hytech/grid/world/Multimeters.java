package com.karolex.hytech.grid.world;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.UnaryOperator;

import org.joml.Vector3d;
import org.joml.Vector3dc;

import com.hypixel.hytale.assetstore.map.AssetMapWithIndexes;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.protocol.GameMode;
import com.hypixel.hytale.protocol.SoundCategory;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.asset.type.entityeffect.config.EntityEffect;
import com.hypixel.hytale.server.core.asset.type.item.config.Item;
import com.hypixel.hytale.server.core.entity.effect.EffectControllerComponent;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.SoundUtil;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.util.TargetUtil;
import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.GridEdit;
import com.karolex.hytech.grid.api.GridEdit.MeterMode;
import com.karolex.hytech.grid.api.GridQuery;
import com.karolex.hytech.grid.api.Ids;
import com.karolex.hytech.grid.api.Reading;

/**
 * The multimeters the players of a world hold: their pins, leads and displays. The dial's position is the item's state, a
 * blown fuse its metadata. Everything runs on the world thread in tasks of its own, because entities come and go.
 */
final class Multimeters {
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();
    /** Seconds between two steps of the leads; every so many steps the players' hands and the engine are looked at. */
    static final float INTERVAL = 0.05f;
    private static final int LOOK = 5;
    /** The leads are this long (m). */
    static final double REACH = 12;
    private static final String BLOWN = "HyTechFuseBlown";
    /** What a blown fuse is replaced with. */
    private static final String FUSE_WIRE = Ids.WIRE;

    /**
     * How the value is shown. The client takes the held meter out again whenever a model is attached to the player or taken off,
     * so {@link #MODEL} jerks at each change of a digit; which of the others stays calm only a look at the game can tell.
     */
    enum Display {
        /** Particles fixed to the meter's screen. */
        PARTICLES("1", "P_"),
        /** Plates attached to the hand, at most twice a second. */
        MODEL("2", ""),
        /** An overlay of the interface. */
        OVERLAY("3", null);

        final String id;
        /** What the names of its effects begin with after {@link Ids#METER_SIGN}; null: no effects. */
        final String signs;

        Display(String id, String signs) {
            this.id = id;
            this.signs = signs;
        }
    }

    /** What players chose; the others see {@link #USUAL}. */
    private static final Map<UUID, Display> CHOICE = new ConcurrentHashMap<>();
    static final Display USUAL = Display.PARTICLES;
    /** Least time (ns) between two changes of the display. */
    private static final long CALM = 450_000_000L;

    private static final class Session {
        final PlayerRef player;
        MeterMode mode;
        /** Black, red. */
        final MeterPin[] pins = new MeterPin[2];
        final Vector3dc[] out = new Vector3dc[2];
        /** Where the pins' tips are drawn. */
        final Vector3dc[] tip = new Vector3dc[2];
        final MeterLead[] leads = new MeterLead[2];
        /** What the engine was told last, or null. */
        GridEdit.Measure sent;
        boolean asked;
        MeterFace face, shown;
        Display how;
        long since;
        MeterHud hud;

        Session(PlayerRef player) {
            this.player = player;
        }

        void say(String text) {
            player.sendMessage(Message.raw(text));
        }
    }

    private final WorldGrid grid;
    private final Map<UUID, Session> sessions = new HashMap<>();
    /** Players without a meter in the hand whose display has been cleared (effects are saved with a player). */
    private final Set<UUID> cleared = new HashSet<>();
    private int steps;
    private boolean failed;

    Multimeters(WorldGrid grid) {
        this.grid = grid;
    }

    // ------------------------------------------------------------------ the item

    /** The dial's position of a multimeter, or null for anything else. */
    static MeterMode mode(ItemStack held) {
        if (ItemStack.isEmpty(held)) return null;
        if (held.getItemId().equals(Ids.MULTIMETER)) return MeterMode.DC_VOLTS;
        Item item = Item.getAssetMap().getAsset(Ids.MULTIMETER);
        String state = item == null ? null : item.getStateForItem(held.getItemId());
        return mode(state);
    }

    /** The dial's position in the name of a state: "OHMS", or "OHMS_Red" while the meter holds only its red pin. */
    static MeterMode mode(String state) {
        if (state != null) for (MeterMode m : MeterMode.values()) if (state.startsWith(m.name())) return m;
        return null;
    }

    /** The name of the state with the dial there and the pins that are not in use clipped to its sides. */
    static String state(MeterMode mode, boolean black, boolean red) {
        return mode.name() + (black ? red ? "" : "_Black" : red ? "_Red" : "_None");
    }

    /** The item id of a multimeter with its dial there and these pins on it, or null if there is none. */
    static String id(MeterMode mode, boolean black, boolean red) {
        Item item = Item.getAssetMap().getAsset(Ids.MULTIMETER);
        String state = state(mode, black, red);
        return state.equals(MeterMode.DC_VOLTS.name()) ? Ids.MULTIMETER : item == null ? null : item.getItemIdForState(state);
    }

    static String id(MeterMode mode) {
        return id(mode, true, true);
    }

    /** The multimeter with only these pins on it; the same stack if nothing changes. */
    static ItemStack holding(ItemStack held, boolean black, boolean red) {
        MeterMode mode = mode(held);
        String id = mode == null ? null : id(mode, black, red);
        return id == null || id.equals(held.getItemId()) ? held : new ItemStack(id, 1, held.getMetadata());
    }

    private static boolean blown(ItemStack held) {
        return Boolean.TRUE.equals(held.getFromMetadataOrNull(BLOWN, Codec.BOOLEAN));
    }

    /** The multimeter with its dial one position further. */
    static ItemStack turned(ItemStack held) {
        MeterMode[] all = MeterMode.values();
        Item item = Item.getAssetMap().getAsset(Ids.MULTIMETER);
        String state = item == null ? null : item.getStateForItem(held.getItemId());
        boolean none = state != null && state.endsWith("_None");
        String id = id(all[(mode(held).ordinal() + 1) % all.length], !none && (state == null || !state.endsWith("_Red")), !none && (state == null || !state.endsWith("_Black")));
        return id == null ? held : new ItemStack(id, 1, held.getMetadata());
    }

    /** Changes the multimeter in a player's hand, if it is still one. */
    private static void change(ComponentAccessor<EntityStore> entities, Ref<EntityStore> who, UnaryOperator<ItemStack> how) {
        InventoryComponent.Hotbar bar = entities.getComponent(who, InventoryComponent.Hotbar.getComponentType());
        ItemStack held = bar == null ? null : bar.getActiveItem();
        if (mode(held) != null) bar.getInventory().setItemStackForSlot(bar.getActiveSlot(), how.apply(held));
    }

    /** A meter that was put away has its pins again. */
    private static void pinsBack(ComponentAccessor<EntityStore> entities, Ref<EntityStore> who) {
        InventoryComponent.Hotbar bar = entities.getComponent(who, InventoryComponent.Hotbar.getComponentType());
        if (bar == null) return;
        for (short i = 0; i < bar.getInventory().getCapacity(); i++) {
            ItemStack held = bar.getInventory().getItemStack(i);
            if (mode(held) != null && holding(held, true, true) != held) bar.getInventory().setItemStackForSlot(i, holding(held, true, true));
        }
    }

    /** Chooses how a player sees the value; returns what was chosen, or null if there is no such display. */
    static Display choose(UUID player, String id) {
        for (Display d : Display.values()) if (d.id.equalsIgnoreCase(id)) {
            CHOICE.put(player, d);
            return d;
        }
        return null;
    }

    // ------------------------------------------------------------------ what the player does

    private Session session(PlayerRef player) {
        cleared.remove(player.getUuid());
        return sessions.computeIfAbsent(player.getUuid(), u -> new Session(player));
    }

    /** Puts a pin on a contact near `pin`; false if there is none. */
    boolean touch(PlayerRef player, MeterMode mode, boolean red, BlockPos cell, Vector3dc point, Vector3dc out) {
        List<MeterPin.Contact> contacts = MeterPin.contacts(grid.graph().elementAt(cell), point);
        Session s = session(player);
        int i = red ? 1 : 0;
        MeterPin.Contact before = s.pins[i] == null || !s.pins[i].cell().equals(cell) ? null : s.pins[i].contact(grid.graph());
        MeterPin.Contact other = s.pins[1 - i] == null ? null : s.pins[1 - i].contact(grid.graph());
        boolean amps = mode == MeterMode.DC_AMPS || mode == MeterMode.AC_AMPS;
        MeterPin.Contact c = MeterPin.choose(contacts, red, amps, before, other);
        if (c == null) return false;
        s.pins[i] = new MeterPin(cell, point, c.port().conductor());
        s.out[i] = out;
        BlockView.Info info = grid.graph().info(cell);
        boolean buried = info == null || grid.graph().embedded(cell);
        s.tip[i] = buried ? point : MeterPin.tip(cell, info.kind(), info.params(), grid.graph().wanted(cell), c.port(), point);
        drop(s, i);
        MeterPin.Contact next = MeterPin.choose(contacts, red, amps, c, other);
        grid.core.query(new GridQuery.Element(c.spec().id())).handle((r, t) -> r != null && Readouts.ac(r)).thenAccept(ac -> grid.run(() ->
                s.say((red ? "Red pin (+): " : "Black pin (-): ") + MeterPin.name(c, ac)
                        + (next.same(c) ? "" : ". Click again for " + Readouts.conductor(next.port(), ac)))));
        return true;
    }

    /** Takes both pins off; if the fuse is blown, puts a piece of wire from the inventory in its place. */
    void takeOff(PlayerRef player, Ref<EntityStore> who, ItemStack held) {
        Session s = session(player);
        boolean had = s.pins[0] != null || s.pins[1] != null;
        s.pins[0] = s.pins[1] = null;
        disconnect(s);
        Store<EntityStore> store = store();
        for (int i = 0; i < 2; i++) drop(s, i);
        if (blown(held)) {
            Player p = store.getComponent(who, Player.getComponentType());
            boolean free = p != null && p.getGameMode() == GameMode.Creative;
            if (free || InventoryComponent.getCombined(store, who, InventoryComponent.HOTBAR_FIRST).removeItemStack(new ItemStack(FUSE_WIRE, 1)).succeeded()) {
                change(store, who, m -> m.withMetadata(BLOWN, Codec.BOOLEAN, null));
                s.say("New fuse put in");
            } else s.say("The fuse is blown. You need 1 Copper Wire for a new one");
        } else if (had) s.say("Pins off");
    }

    // ------------------------------------------------------------------ time

    /** Every {@link #INTERVAL}: the leads follow, and now and then the hands and the engine are looked at. */
    void tick() {
        boolean look = steps++ % LOOK == 0;
        if (look || !sessions.isEmpty()) grid.run(() -> {
            Store<EntityStore> store = store();
            if (look) hands(store);
            for (Session s : sessions.values()) leads(s, store);
        });
    }

    /** Looks into every player's hand. */
    private void hands(Store<EntityStore> store) {
        Set<UUID> here = new HashSet<>();
        for (PlayerRef player : List.copyOf(grid.world.getPlayerRefs())) {
            Ref<EntityStore> who = player.getReference();
            if (who == null || !who.isValid()) continue;
            UUID id = player.getUuid();
            here.add(id);
            ItemStack held = InventoryComponent.getItemInHand(store, who);
            MeterMode mode = mode(held);
            if (mode == null) {
                end(sessions.remove(id), store);
                if (cleared.add(id)) {
                    clear(player, who, store);
                    pinsBack(store, who);
                }
                continue;
            }
            Session s = session(player);
            s.mode = mode;
            measure(s, who, held, store);
            // a pin that stands somewhere is not on the meter
            if (holding(held, s.pins[0] == null, s.pins[1] == null) != held) change(store, who, m -> holding(m, s.pins[0] == null, s.pins[1] == null));
            display(s, who, store);
        }
        for (UUID id : new ArrayList<>(sessions.keySet())) if (!here.contains(id)) end(sessions.remove(id), store);
        cleared.retainAll(here);
    }

    private void end(Session s, Store<EntityStore> store) {
        if (s == null) return;
        disconnect(s);
        for (int i = 0; i < 2; i++) drop(s, i);
    }

    private void disconnect(Session s) {
        if (s.sent != null) grid.core.submit(new GridEdit.StopMeasure(s.player.getUuid()));
        s.sent = null;
        s.face = null;
    }

    /** Checks the pins, keeps the engine informed and asks for the value. */
    private void measure(Session s, Ref<EntityStore> who, ItemStack held, Store<EntityStore> store) {
        Vector3dc eye = TargetUtil.getLook(who, store).getPosition();
        MeterPin.Contact[] at = new MeterPin.Contact[2];
        for (int i = 0; i < 2; i++) {
            if (s.pins[i] == null) continue;
            boolean far = s.pins[i].point().distance(eye) > REACH;
            at[i] = far ? null : s.pins[i].contact(grid.graph());
            if (at[i] != null) continue;
            s.pins[i] = null;
            drop(s, i);
            s.say((i == 1 ? "The red" : "The black") + (far ? " lead is too short, its pin came off" : " pin lost its hold"));
        }
        boolean amps = s.mode == MeterMode.DC_AMPS || s.mode == MeterMode.AC_AMPS, blown = blown(held);
        if (amps && blown) {
            disconnect(s);
            s.face = MeterFace.fuse(s.mode);
            return;
        }
        if (at[0] == null || at[1] == null) {
            disconnect(s);
            return;
        }
        GridEdit.Measure to = new GridEdit.Measure(s.player.getUuid(), s.mode, at[1].spec().id(), at[1].port().index(),
                at[0].spec().id(), at[0].port().index(), !blown);
        if (!to.equals(s.sent)) {
            grid.core.submit(to);
            if (s.sent == null || s.sent.mode() != to.mode()) s.face = null;
            s.sent = to;
        }
        if (s.asked) return;
        s.asked = true;
        grid.core.query(new GridQuery.Meter(s.player.getUuid())).whenComplete((r, t) -> {
            if (!grid.run(() -> answer(s, to, r))) s.asked = false;
        });
    }

    private void answer(Session s, GridEdit.Measure to, Reading r) {
        s.asked = false;
        if (!to.equals(s.sent)) return;
        if (r == null) s.face = null;
        else if (r.values().getOrDefault("connected", 0.0) < 0.5) s.sent = null; // connect again at the next look
        else {
            s.face = MeterFace.of(to.mode(), r);
            boolean amps = to.mode() == MeterMode.DC_AMPS || to.mode() == MeterMode.AC_AMPS;
            Ref<EntityStore> who = s.player.getReference();
            if (!amps || !to.fuse() || r.values().getOrDefault("blown", 0.0) < 0.5 || who == null || !who.isValid()) return;
            change(store(), who, m -> m.withMetadata(BLOWN, Codec.BOOLEAN, true));
            s.face = MeterFace.fuse(to.mode());
            int zap = WorldActions.soundIndex(Ids.SFX_ZAP);
            if (zap != 0) SoundUtil.playSoundEvent2dToPlayer(s.player, zap, SoundCategory.SFX);
            s.say("The meter's fuse blew: it takes 10 A. Crouch and left click puts a new one in, for 1 Copper Wire");
        }
    }

    // ------------------------------------------------------------------ the display

    private void display(Session s, Ref<EntityStore> who, Store<EntityStore> store) {
        MeterFace face = s.face == null || s.face.mode() != s.mode ? MeterFace.open(s.mode) : s.face;
        Display how = CHOICE.getOrDefault(s.player.getUuid(), USUAL);
        long now = System.nanoTime();
        if (how == s.how && (face.equals(s.shown) || now - s.since < CALM && s.shown != null && face.mode() == s.shown.mode())) return;
        s.how = how;
        s.shown = face;
        s.since = now;
        signs(who, store, how.signs == null ? List.of() : face.signs().stream().map(n -> how.signs + n).toList());
        Player p = store.getComponent(who, Player.getComponentType());
        if (p == null) return;
        if (how.signs != null) {
            p.getHudManager().removeCustomHud(s.player, MeterHud.KEY);
            s.hud = null;
        } else if (s.hud == null || p.getHudManager().getCustomHud(MeterHud.KEY) != s.hud) {
            p.getHudManager().addCustomHud(s.player, s.hud = new MeterHud(s.player, face));
        } else s.hud.show(face);
    }

    private static void clear(PlayerRef player, Ref<EntityStore> who, Store<EntityStore> store) {
        signs(who, store, List.of());
        Player p = store.getComponent(who, Player.getComponentType());
        if (p != null) p.getHudManager().removeCustomHud(player, MeterHud.KEY);
    }

    /** Leaves exactly these plates on the held model's display: each is an entity effect that attaches a small model to the hand. */
    private static void signs(Ref<EntityStore> who, Store<EntityStore> store, List<String> names) {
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

    // ------------------------------------------------------------------ the leads

    private void leads(Session s, Store<EntityStore> store) {
        Ref<EntityStore> who = s.player.getReference();
        if (failed || who == null || !who.isValid() || s.pins[0] == null && s.pins[1] == null) return;
        var look = TargetUtil.getLook(who, store);
        Vector3d hand = MeterLead.hand(look.getPosition(), look.getDirection());
        for (int i = 0; i < 2; i++) {
            if (s.pins[i] == null || s.leads[i] != null && s.leads[i].move(store, hand)) continue;
            drop(s, i);
            try {
                s.leads[i] = new MeterLead(store, i == 1, s.tip[i], s.out[i], who, hand);
            } catch (RuntimeException | LinkageError e) {
                failed = true;
                LOGGER.atWarning().withCause(e).log("The multimeter's leads are missing in %s", grid.world.getName());
                return;
            }
        }
    }

    private void drop(Session s, int i) {
        if (s.leads[i] != null) s.leads[i].remove(store());
        s.leads[i] = null;
    }

    private Store<EntityStore> store() {
        return grid.world.getEntityStore().getStore();
    }
}
