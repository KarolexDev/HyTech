package com.karolex.hytech.grid.world;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.GameMode;
import com.hypixel.hytale.protocol.ItemResourceType;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.inventory.container.ItemContainer;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.ElementSpec;
import com.karolex.hytech.grid.api.GridEdit;
import com.karolex.hytech.grid.api.GridQuery;
import com.karolex.hytech.grid.api.Ids;
import com.karolex.hytech.grid.api.Reading;

/**
 * Fuel for machines and wire for blown fuses, out of a player's inventory. An item is taken only once the engine has said
 * that the machine still stands and has room for all of it, and a machine serves one request at a time: two quick clicks,
 * or two players, never pay twice for the same room.
 */
final class Supplies {
    /** Run time a gasoline canister gives (s). */
    static final double GASOLINE_SECONDS = 600;

    private Supplies() {
    }

    /** Items in one slot; `worth` is the run time of one of them (s). */
    record Stack(int slot, String id, int count, double worth) {
    }

    /** Where the items come from. */
    interface Purse {
        /** The slots holding items that are worth something. */
        List<Stack> stacks();

        /** Takes n of the items of a slot: all of them, or none and false. */
        boolean take(Stack from, int n);
    }

    /** What went into a machine. */
    record Put(int items, double seconds) {
    }

    /** The run time an item gives a machine of this kind; 0 if it does not burn it. */
    static double seconds(ElementKind kind, String id, double furnaceQuality) {
        if (Ids.GASOLINE.equals(id)) return kind == ElementKind.COMBUSTION_GENERATOR ? GASOLINE_SECONDS : 0;
        return (kind == ElementKind.COMBUSTION_GENERATOR || kind == ElementKind.BOILER) && furnaceQuality > 0 ? furnaceQuality * Dispatch.FUEL_SECONDS : 0;
    }

    static double seconds(ElementKind kind, ItemStack item) {
        return ItemStack.isEmpty(item) ? 0 : seconds(kind, item.getItemId(), quality(item));
    }

    /** The item's fuel value, 0 if a furnace would not burn it. */
    private static double quality(ItemStack item) {
        if (item.getItem().getResourceTypes() != null)
            for (ItemResourceType t : item.getItem().getResourceTypes()) if ("Fuel".equals(t.id)) return item.getItem().getFuelQuality();
        return 0;
    }

    /** Whether an item mends a fuse: a wire of any colour. */
    static boolean wire(String id) {
        return id.equals(Ids.WIRE) || id.startsWith(Ids.WIRE + "_") && !id.equals(Ids.WIRE_CUTTERS);
    }

    /** How many items of `worth` s fit wholly; one larger than the tank goes into the empty tank. */
    static int room(double fuel, double max, double worth) {
        if (!(worth > 0) || !(fuel <= max)) return 0;
        return worth > max ? (fuel <= 0 ? 1 : 0) : (int) Math.floor((max - fuel) / worth + 1e-9);
    }

    /** Takes fuel that fits: one item, or as many as possible (`all`); `id`: only this item, or null for the best first. */
    static Put put(Purse purse, String id, boolean all, double fuel, double max) {
        int items = 0;
        double added = 0;
        List<Stack> stacks = new ArrayList<>(purse.stacks());
        stacks.sort(Comparator.comparingDouble(s -> -s.worth()));
        for (Stack s : stacks) {
            if (id != null && !id.equals(s.id())) continue;
            int n = Math.min(all ? s.count() : 1, room(fuel + added, max, s.worth()));
            if (n <= 0 || !purse.take(s, n)) continue;
            items += n;
            added += n * s.worth();
            if (!all) break;
        }
        return new Put(items, added);
    }

    /** The items by id with their numbers, the best first. */
    static Map<String, Integer> kinds(Purse purse) {
        List<Stack> stacks = new ArrayList<>(purse.stacks());
        stacks.sort(Comparator.comparingDouble((Stack s) -> -s.worth()).thenComparing(Stack::id));
        Map<String, Integer> out = new LinkedHashMap<>();
        for (Stack s : stacks) out.merge(s.id(), s.count(), Integer::sum);
        return out;
    }

    /** One request to a machine: the core, the machines busy with one, the world thread, and what to tell the player. */
    record Desk(GridCore core, Set<Long> busy, Predicate<Runnable> world, BlockPos pos, Consumer<String> say) {
        /** Reads the machine and hands it over on the world thread, if it still stands and works. */
        private void read(BiConsumer<ElementSpec, Reading> then) {
            ElementSpec spec = core.graph().elementAt(pos);
            if (spec == null || !busy.add(spec.id())) return;
            core.query(new GridQuery.Element(spec.id())).whenComplete((r, t) -> {
                boolean runs = world.test(() -> {
                    try {
                        ElementSpec now = core.graph().elementAt(pos);
                        if (now == null || now.id() != spec.id()) return;
                        if (t != null || r == null || !core.running()) say.accept("Networks are not running");
                        else if (r.burnt()) say.accept("It is burnt out");
                        else then.accept(now, r);
                    } finally {
                        busy.remove(spec.id());
                    }
                });
                if (!runs) busy.remove(spec.id());
            });
        }

        /** Puts fuel in; see {@link Supplies#put}. `done` runs when something went in. */
        void fuel(Supplier<Purse> purse, String id, boolean all, Runnable done) {
            read((spec, r) -> {
                Purse from = purse.get();
                if (from == null) return;
                double fuel = r.values().getOrDefault("fuel", Double.NaN), max = r.values().getOrDefault("maxFuel", spec.param("maxFuel"));
                Put put = Supplies.put(from, id, all, fuel, max);
                if (put.items() > 0) {
                    core.submit(new GridEdit.AddFuel(spec.id(), put.seconds()));
                    say.accept("Fuel for " + MachineView.time(put.seconds()) + " added");
                    done.run();
                } else {
                    boolean has = from.stacks().stream().anyMatch(s -> id == null || id.equals(s.id()));
                    say.accept(has ? "There is no room for more fuel" : "You have no fuel for it");
                }
            });
        }

        /** Mends a blown fuse with one wire. */
        void mend(Supplier<Purse> purse, Runnable done) {
            read((spec, r) -> {
                Purse from = purse.get();
                if (from == null || r.values().getOrDefault("closed", 1.0) > 0.5) return;
                for (Stack s : from.stacks()) {
                    if (!from.take(s, 1)) continue;
                    core.submit(new GridEdit.SetParam(spec.id(), "closed", 1));
                    say.accept("Fuse mended");
                    done.run();
                    return;
                }
                say.accept("It takes a wire to mend it");
            });
        }

        /** Starts or stops a machine that has the parameter `on`. */
        void toggle(Consumer<Boolean> done) {
            read((spec, r) -> {
                boolean on = !(r.values().getOrDefault("on", 0.0) > 0.5);
                core.submit(new GridEdit.SetParam(spec.id(), "on", on ? 1 : 0));
                done.accept(on);
            });
        }
    }

    /** A player's hotbar, storage and backpack: what serves the machine `kind`. In creative mode nothing is used up. */
    static final class Pockets implements Purse {
        private final ItemContainer items;
        private final ElementKind kind;
        private final boolean free;

        private Pockets(ItemContainer items, ElementKind kind, boolean free) {
            this.items = items;
            this.kind = kind;
            this.free = free;
        }

        /** Null if the player is gone. */
        static Pockets of(PlayerRef player, ElementKind kind) {
            Ref<EntityStore> ref = player.getReference();
            if (ref == null || !ref.isValid()) return null;
            Store<EntityStore> store = ref.getStore();
            Player p = store.getComponent(ref, Player.getComponentType());
            return p == null ? null : new Pockets(InventoryComponent.getCombined(store, ref, InventoryComponent.HOTBAR_FIRST), kind, p.getGameMode() == GameMode.Creative);
        }

        @Override
        public List<Stack> stacks() {
            List<Stack> out = new ArrayList<>();
            for (short i = 0; i < items.getCapacity(); i++) {
                ItemStack s = items.getItemStack(i);
                if (ItemStack.isEmpty(s)) continue;
                double worth = kind == ElementKind.FUSE ? (wire(s.getItemId()) ? 1 : 0) : seconds(kind, s);
                if (worth > 0) out.add(new Stack(i, s.getItemId(), s.getQuantity(), worth));
            }
            return out;
        }

        @Override
        public boolean take(Stack from, int n) {
            ItemStack s = items.getItemStack((short) from.slot());
            if (ItemStack.isEmpty(s) || !s.getItemId().equals(from.id()) || s.getQuantity() < n) return false;
            return free || items.removeItemStackFromSlot((short) from.slot(), s, n).succeeded();
        }
    }
}
