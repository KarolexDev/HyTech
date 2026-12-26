package com.karolex.hytech.grid.world;

import static com.karolex.hytech.grid.world.MemoryView.p;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.ElementSpec;
import com.karolex.hytech.grid.api.GridQuery;
import com.karolex.hytech.grid.api.Ids;
import com.karolex.hytech.grid.api.Reading;
import com.karolex.hytech.grid.sim.SimEngineFactory;

/** The machine windows: what they show, and that fuel is neither lost nor doubled. */
class MachineTest {
    private static ElementSpec spec(ElementKind kind) {
        return new ElementSpec(1, kind, Map.of(), List.of(p(0, 0, 0)), List.of());
    }

    private static Reading reading(ElementKind kind, boolean burnt, Object... kv) {
        Map<String, Double> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], ((Number) kv[i + 1]).doubleValue());
        return new Reading(1, kind, 0, new double[0], new double[0], m, burnt);
    }

    private static MachineView view(ElementKind kind, String look, Object... kv) {
        return MachineView.of(spec(kind), look, reading(kind, false, kv));
    }

    private static boolean windowed(ElementKind k) {
        return Dispatch.use(k, false) == Dispatch.Use.WINDOW || Dispatch.use(k, true) == Dispatch.Use.WINDOW;
    }

    @Test
    void anyTransformerRatioStaysWithinItsRange() {
        Dispatch.Range r = Dispatch.range(ElementKind.TRANSFORMER);
        assertEquals(7.35, r.moved(7.25, 0.1), 0);
        assertEquals(0.01, r.moved(0.05, -1), 0);
        assertEquals(1000, r.moved(995, 10), 0);
        assertEquals(3.142, r.moved(3.14159, 0), 0);
    }

    // ------------------------------------------------------------------ which use does what

    @Test
    void quickActionsStayQuickAndSneakingDoesTheOther() {
        for (ElementKind k : List.of(ElementKind.VALVE, ElementKind.BREAKER, ElementKind.RCD)) {
            assertEquals(Dispatch.Use.CYCLE, Dispatch.use(k, false));
            assertEquals(Dispatch.Use.WINDOW, Dispatch.use(k, true));
        }
        for (ElementKind k : List.of(ElementKind.SWITCH, ElementKind.WALL_SWITCH))
            for (boolean s : new boolean[]{false, true}) assertEquals(Dispatch.Use.CYCLE, Dispatch.use(k, s));
        assertEquals(Dispatch.Use.CRANK, Dispatch.use(ElementKind.HAND_CRANK, false));
        assertEquals(Dispatch.Use.READ, Dispatch.use(ElementKind.FLOAT_SWITCH, false));
        assertEquals(Dispatch.Use.TOUCH, Dispatch.use(ElementKind.WIRE, false));
        for (ElementKind k : List.of(ElementKind.PUMP, ElementKind.VOLTAGE_SOURCE, ElementKind.AC_CURRENT_SOURCE, ElementKind.TRANSFORMER, ElementKind.SPRING)) {
            assertEquals(Dispatch.Use.WINDOW, Dispatch.use(k, false));
            assertEquals(Dispatch.Use.CYCLE, Dispatch.use(k, true));
        }
        for (ElementKind k : List.of(ElementKind.COMBUSTION_GENERATOR, ElementKind.BOILER)) {
            assertEquals(Dispatch.Use.WINDOW, Dispatch.use(k, false));
            assertEquals(Dispatch.Use.FUEL, Dispatch.use(k, true));
        }
    }

    // ------------------------------------------------------------------ what the window shows

    @Test
    void everyKindKeepsItsPartsWhateverTheReading() {
        int n = 0;
        for (ElementKind k : ElementKind.values()) {
            if (!windowed(k)) continue;
            n++;
            MachineView none = MachineView.of(spec(k), "default", null), empty = view(k, "default"), burnt = MachineView.of(spec(k), "default", reading(k, true));
            assertEquals("No reading", none.status());
            assertEquals("Burnt out", burnt.status());
            for (MachineView v : List.of(none, empty, burnt)) {
                assertFalse(v.rows().isEmpty() && v.bars().isEmpty(), k.id);
                assertEquals(none.bars().size(), v.bars().size(), k.id);
                assertEquals(none.rows().stream().map(MachineView.Row::name).toList(), v.rows().stream().map(MachineView.Row::name).toList(), k.id);
                for (MachineView.Row r : v.rows()) assertEquals("-", r.text(), k.id + " " + r.name());
                for (MachineView.Bar b : v.bars()) assertEquals(0, b.part(), k.id);
                assertEquals(none.button() == null, v.button() == null);
                assertFalse(v.burning());
                assertTrue(v.choices().size() <= 5, "more settings do not fit beside each other");
            }
            assertFalse(burnt.usable());
            assertFalse(none.usable());
        }
        assertEquals(24, n);
    }

    @Test
    void settingsAreSortedAndTheShownOneIsMarked() {
        MachineView v = view(ElementKind.VOLTAGE_SOURCE, "default");
        assertEquals(List.of("12 V", "24 V", "120 V", "230 V"), v.choices().stream().map(MachineView.Choice::text).toList());
        assertEquals(List.of("V24"), v.choices().stream().filter(MachineView.Choice::chosen).map(MachineView.Choice::look).toList());
        assertEquals(List.of("0 %", "25 %", "50 %", "75 %", "100 %"), view(ElementKind.VALVE, "HalfUp").choices().stream().map(MachineView.Choice::text).toList());
        assertEquals("0.10 A", MachineView.setting(ElementKind.CURRENT_SOURCE, "A0p1"));
        assertEquals("20 %", MachineView.setting(ElementKind.RESERVOIR, "Low"));
        assertEquals("Open", MachineView.setting(ElementKind.BREAKER, "Tripped"));
        assertTrue(view(ElementKind.BATTERY, "default").choices().isEmpty());
        for (ElementKind k : ElementKind.values())
            if (windowed(k) && k.lookParam != null) assertEquals(k.looks.size(), new HashSet<>(MachineView.sorted(k).stream().map(l -> MachineView.setting(k, l)).toList()).size(), k.id);
    }

    @Test
    void valuesAndStatus() {
        MachineView g = view(ElementKind.COMBUSTION_GENERATOR, "On", "on", 1, "fuel", 200, "maxFuel", 1200, "power", 5700, "volts", 118, "current", 48.2, "emf", 120, "frequency", 50,
                "phases", 3, "ac", 1);
        assertEquals("Running", g.status());
        assertEquals("Stop", g.button());
        assertTrue(g.usable() && g.fuelled() && g.burning());
        assertEquals("3 min 20 s", g.bars().get(0).text());
        assertEquals(200.0 / 1200, g.bars().get(0).part(), 1e-12);
        assertEquals("5700 W", g.bars().get(1).text());
        assertEquals(MachineView.RED, g.bars().get(1).colour(), "above nine tenths of what it bears");
        assertTrue(g.rows().contains(new MachineView.Row("Voltage", "~118 V")));
        assertEquals("No fuel", view(ElementKind.COMBUSTION_GENERATOR, "Off", "on", 1, "fuel", 0, "maxFuel", 1200).status());
        MachineView off = view(ElementKind.COMBUSTION_GENERATOR, "Off", "on", 0, "fuel", 100, "maxFuel", 1200);
        assertEquals("Stopped Start false", off.status() + " " + off.button() + " " + off.burning());

        assertEquals("Too little water", view(ElementKind.BOILER, "Off", "on", 1, "fuel", 100, "fill", 0.05).status());
        assertEquals("Hot", view(ElementKind.BOILER, "Off", "on", 1, "fuel", 100, "fill", 0.5, "temperature", 98).status());
        MachineView hot = view(ElementKind.BOILER, "On", "on", 1, "burning", 1, "fuel", 100, "fill", 0.5, "temperature", 60);
        assertTrue(hot.burning());
        assertEquals("60.0 \u00b0C", hot.bars().get(2).text());

        assertEquals("Charging", view(ElementKind.BATTERY, "default", "power", -20, "soc", 0.5).status());
        assertEquals("Discharging", view(ElementKind.BATTERY, "default", "power", 20, "soc", 0.5).status());
        assertTrue(view(ElementKind.BATTERY, "default", "capacity", 36000, "charge", 18000).rows().contains(new MachineView.Row("Stored", "5.00 Ah")));
        MachineView blown = view(ElementKind.FUSE, "Blown", "closed", 0, "tripCurrent", 10);
        assertEquals("Blown", blown.status());
        assertTrue(blown.usable());
        assertFalse(view(ElementKind.FUSE, "Closed", "closed", 1).usable());
        assertEquals("12.5 kW", MachineView.unit(12500, "W"));
        assertEquals("59 s", MachineView.time(59.4));
        assertEquals("1 min 0 s", MachineView.time(59.6));
    }

    // ------------------------------------------------------------------ the documents

    /** Every id the page writes to exists in the documents, and their brackets match. */
    @Test
    void documentsHoldWhatThePageNames() throws IOException {
        Path folder = Path.of("src/main/resources/Common/UI/Custom/Pages/HyTech");
        Set<String> ids = new HashSet<>();
        for (String name : List.of("Machine", "MachineBar", "MachineRow", "MachineChoices", "MachineChoice", "MachineFuel", "MachineSlot", "MachineFlame", "MachineButtons", "MachineButton", "MachineSteps", "MachineStep")) {
            String text = Files.readString(folder.resolve(name + ".ui")).replaceAll("//.*", "").replaceAll("\"[^\"]*\"", "");
            for (char[] b : new char[][]{{'{', '}'}, {'(', ')'}})
                assertEquals(text.chars().filter(c -> c == b[0]).count(), text.chars().filter(c -> c == b[1]).count(), name);
            Matcher m = Pattern.compile("\\w+ #(\\w+) \\{").matcher(text);
            while (m.find()) assertTrue(ids.add(m.group(1)) || List.of("Name", "Value", "Pick").contains(m.group(1)), m.group(1) + " twice");
        }
        String page = Files.readString(Path.of("src/main/java/com/karolex/hytech/grid/world/MachinePage.java"));
        Matcher m = Pattern.compile("[\" ]#([A-Z]\\w+)[\\[.\" ]").matcher(page);
        int n = 0;
        while (m.find()) {
            n++;
            assertTrue(ids.contains(m.group(1)), "#" + m.group(1));
        }
        assertTrue(n > 30);
    }

    // ------------------------------------------------------------------ fuel

    /** An inventory of a few slots; what it gives away is counted. */
    private static final class Bag implements Supplies.Purse {
        final List<Supplies.Stack> slots = new ArrayList<>();
        int taken;
        boolean stuck;

        Bag add(String id, int count, double worth) {
            slots.add(new Supplies.Stack(slots.size(), id, count, worth));
            return this;
        }

        int count() {
            return slots.stream().mapToInt(Supplies.Stack::count).sum();
        }

        @Override
        public List<Supplies.Stack> stacks() {
            return slots.stream().filter(s -> s.count() > 0).toList();
        }

        @Override
        public boolean take(Supplies.Stack from, int n) {
            Supplies.Stack s = slots.get(from.slot());
            if (stuck || s.count() < n) return false;
            slots.set(from.slot(), new Supplies.Stack(s.slot(), s.id(), s.count() - n, s.worth()));
            taken += n;
            return true;
        }
    }

    @Test
    void onlyWhatFitsIsTaken() {
        assertEquals(0, Supplies.room(1190, 1200, 20));
        assertEquals(1, Supplies.room(1180, 1200, 20));
        assertEquals(2, Supplies.room(0, 1200, 600));
        assertEquals(1, Supplies.room(0, 1200, 5000), "larger than the tank");
        assertEquals(0, Supplies.room(10, 1200, 5000));
        assertEquals(0, Supplies.room(Double.NaN, 1200, 20));
        assertEquals(0, Supplies.room(0, 1200, 0));

        Bag bag = new Bag().add("log", 64, 20).add(Ids.GASOLINE, 3, 600).add("log", 5, 20);
        assertEquals(new Supplies.Put(1, 20), Supplies.put(bag, "log", false, 0, 1200));
        assertEquals(68 + 3, bag.count());
        assertEquals(new Supplies.Put(1 + 29, 600 + 29 * 20), Supplies.put(bag, null, true, 20, 1200), "one canister, then logs");
        assertEquals(1200, 20 + 600 + 29 * 20);
        assertEquals(new Supplies.Put(0, 0), Supplies.put(bag, null, true, 1200, 1200));
        assertEquals(new Supplies.Put(0, 0), Supplies.put(bag, "stone", true, 0, 1200));
        assertEquals(31, bag.taken);
        bag.stuck = true;
        assertEquals(new Supplies.Put(0, 0), Supplies.put(bag, null, true, 0, 1200), "nothing taken, nothing given");
        assertEquals(Map.of("log", 39, Ids.GASOLINE, 2), Supplies.kinds(bag));
        assertEquals(List.of(Ids.GASOLINE, "log"), List.copyOf(Supplies.kinds(bag).keySet()));
    }

    @Test
    void whatBurnsWhere() {
        assertEquals(600, Supplies.seconds(ElementKind.COMBUSTION_GENERATOR, Ids.GASOLINE, 0));
        assertEquals(0, Supplies.seconds(ElementKind.BOILER, Ids.GASOLINE, 0));
        assertEquals(120, Supplies.seconds(ElementKind.BOILER, "Ingredient_Charcoal", 6));
        assertEquals(0, Supplies.seconds(ElementKind.BOILER, "Rock", 0));
        assertEquals(0, Supplies.seconds(ElementKind.HAND_CRANK, "Ingredient_Charcoal", 6));
        assertTrue(Supplies.wire(Ids.WIRE) && Supplies.wire("HyTech_Wire_Red"));
        assertFalse(Supplies.wire(Ids.WIRE_CUTTERS));
        assertFalse(Supplies.wire(""));
    }

    /** The real engine, and a world thread that runs its tasks when the test says so. */
    private static final class Shop implements AutoCloseable {
        final MemoryView view = new MemoryView();
        final GridCore core = new GridCore("shop", new BlockGraph(view), null, false, s -> { });
        final Set<Long> busy = ConcurrentHashMap.newKeySet();
        final ArrayDeque<Runnable> tasks = new ArrayDeque<>();
        final List<String> said = new ArrayList<>();
        final BlockPos at = p(0, 5, 0);
        final Supplies.Desk desk = new Supplies.Desk(core, busy, this::later, at, said::add);
        boolean gone;

        Shop(ElementKind kind) {
            assertTrue(core.start(new SimEngineFactory(), a -> { }));
            view.block(kind, at);
            core.place(at);
        }

        private synchronized boolean later(Runnable r) {
            if (gone) return false;
            tasks.add(r);
            return true;
        }

        private synchronized Runnable next() {
            return tasks.poll();
        }

        /** Runs the world thread until no machine is busy. */
        void settle() throws InterruptedException {
            for (long end = System.nanoTime() + 5_000_000_000L; !busy.isEmpty() && System.nanoTime() < end; ) {
                Runnable r = next();
                if (r == null) Thread.sleep(1);
                else r.run();
            }
            assertTrue(busy.isEmpty());
        }

        double value(String key) throws Exception {
            return core.query(new GridQuery.Element(core.graph().elementAt(at).id())).get(5, TimeUnit.SECONDS).values().get(key);
        }

        @Override
        public void close() {
            core.close();
        }
    }

    @Test
    void whatLeavesTheInventoryArrivesInTheMachine() throws Exception {
        for (ElementKind kind : List.of(ElementKind.COMBUSTION_GENERATOR, ElementKind.BOILER)) {
            try (Shop s = new Shop(kind)) {
                Bag bag = new Bag().add("log", 100, 20);
                s.desk.toggle(on -> assertFalse(on)); // stopped, so nothing burns while we count
                s.settle();
                assertEquals(0, s.value("on"));
                // two clicks at once: the second finds the machine busy
                s.desk.fuel(() -> bag, "log", true, () -> { });
                s.desk.fuel(() -> bag, "log", true, () -> { });
                s.settle();
                assertEquals(40, bag.count());
                assertEquals(1200, s.value("fuel"), 1e-6);
                s.desk.fuel(() -> bag, "log", false, () -> { });
                s.settle();
                assertEquals(40, bag.count());
                assertEquals(1200, s.value("fuel"), 1e-6);
                assertEquals(List.of("Fuel for 20 min 0 s added", "There is no room for more fuel"), s.said);
                s.desk.fuel(Bag::new, null, true, () -> { });
                s.settle();
                assertEquals("You have no fuel for it", s.said.get(2));
            }
        }
    }

    @Test
    void nothingIsTakenForAMachineThatIsGone() throws Exception {
        try (Shop s = new Shop(ElementKind.COMBUSTION_GENERATOR)) {
            Bag bag = new Bag().add("log", 10, 20);
            // broken between the click and the answer
            s.desk.fuel(() -> bag, null, true, () -> { });
            s.view.blocks.remove(s.at);
            s.core.remove(s.at);
            s.settle();
            // clicked after it was broken
            s.desk.fuel(() -> bag, null, true, () -> { });
            assertTrue(s.busy.isEmpty());
            // the player left
            s.view.block(ElementKind.COMBUSTION_GENERATOR, s.at);
            s.core.place(s.at);
            s.desk.fuel(() -> null, null, true, () -> { });
            s.settle();
            // the networks stopped
            s.core.close();
            s.desk.fuel(() -> bag, null, true, () -> { });
            s.settle();
            assertEquals(List.of("Networks are not running"), s.said);
            // the world takes no more tasks
            s.gone = true;
            s.desk.fuel(() -> bag, null, true, () -> { });
            assertTrue(s.busy.isEmpty());
            assertEquals(10, bag.count());
        }
    }

    @Test
    void oneWireMendsOneFuse() throws Exception {
        try (Shop s = new Shop(ElementKind.FUSE)) {
            Bag bag = new Bag().add(Ids.WIRE, 5, 1);
            s.desk.mend(() -> bag, () -> { });
            s.settle();
            assertEquals(5, bag.count(), "it is whole");
            s.core.submit(new com.karolex.hytech.grid.api.GridEdit.SetParam(s.core.graph().elementAt(s.at).id(), "closed", 0));
            s.desk.mend(Bag::new, () -> { });
            s.settle();
            for (int i = 0; i < 3; i++) s.desk.mend(() -> bag, () -> { });
            s.settle();
            assertEquals(4, bag.count());
            assertEquals(1, s.value("closed"));
            assertEquals(List.of("It takes a wire to mend it", "Fuse mended"), s.said);
        }
    }

    @Test
    void hints() {
        for (ElementKind k : ElementKind.values()) if (windowed(k)) assertNotNull(MachineView.hint(k));
        assertTrue(MachineView.hint(ElementKind.VALVE).endsWith("without sneaking"));
        assertTrue(MachineView.hint(ElementKind.PUMP).endsWith("next setting"));
        assertEquals("", MachineView.hint(ElementKind.BATTERY));
        assertNull(MachineView.of(spec(ElementKind.PUMP), "On", null).button());
    }
}
