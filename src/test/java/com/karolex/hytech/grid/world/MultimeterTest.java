package com.karolex.hytech.grid.world;

import static com.karolex.hytech.grid.world.MemoryView.p;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.Conductor;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.Face;
import com.karolex.hytech.grid.api.GridEdit;
import com.karolex.hytech.grid.api.GridEdit.MeterMode;
import com.karolex.hytech.grid.api.GridQuery;
import com.karolex.hytech.grid.api.Reading;
import com.karolex.hytech.grid.sim.SimEngineFactory;

/** The multimeter without a player: its display, where its pins go, and what it reads in a real circuit. */
class MultimeterTest {
    @Test
    void displayHasFourDigits() {
        assertEquals("230.1 V", MeterFace.of(MeterMode.AC_VOLTS, 230.14).text());
        assertEquals("-12.35 V", MeterFace.of(MeterMode.DC_VOLTS, -12.346).text());
        assertEquals("0.000 V", MeterFace.of(MeterMode.DC_VOLTS, -1e-5).text());
        assertEquals("10.00 V", MeterFace.of(MeterMode.DC_VOLTS, 9.99996).text());
        assertEquals("4000 V", MeterFace.of(MeterMode.DC_VOLTS, 4000).text());
        assertEquals("20.00 kV", MeterFace.of(MeterMode.AC_VOLTS, 20000).text());
        assertEquals("1.200 A", MeterFace.of(MeterMode.DC_AMPS, 1.2).text());
        assertEquals("250.0 mA", MeterFace.of(MeterMode.AC_AMPS, 0.25).text());
        assertEquals("1.000 A", MeterFace.of(MeterMode.AC_AMPS, 0.99999).text());
        assertEquals("50.00 Hz", MeterFace.of(MeterMode.HERTZ, 50).text());
        assertEquals("470.0 Ohm", MeterFace.of(MeterMode.OHMS, 470).text());
        assertEquals("1.000 kOhm", MeterFace.of(MeterMode.OHMS, 999.99).text());
        assertEquals("4.700 MOhm", MeterFace.of(MeterMode.OHMS, 4.7e6).text());
        assertEquals("0L Ohm", MeterFace.of(MeterMode.OHMS, Double.NaN).text());
        for (MeterMode m : MeterMode.values())
            for (double v = 1e-7; v < 1e8; v *= 1.0037) assertEquals(v, back(MeterFace.of(m, v)), Math.max(6e-4, v * 6e-4), m + " " + v);
    }

    private static double back(MeterFace f) {
        double v = Double.parseDouble(f.text().split(" ")[0]);
        return v * switch (f.prefix()) {
            case 'm' -> 1e-3;
            case 'k' -> 1e3;
            case 'M' -> 1e6;
            default -> 1;
        };
    }

    @Test
    void platesOnTheModel() {
        assertEquals(List.of("0_2", "1_3", "2_0", "3_4", "Point2", "Minus"), MeterFace.of(MeterMode.DC_VOLTS, -230.4).signs());
        assertEquals(List.of("0_2", "1_0", "2_0", "3_0", "Point1", "Prefix_Kilo"), MeterFace.of(MeterMode.AC_VOLTS, 20000).signs());
        assertEquals(List.of("1_0", "2_L"), MeterFace.over(MeterMode.OHMS).signs());
        assertEquals(List.of("0_F", "1_U", "2_5", "3_E"), MeterFace.fuse(MeterMode.DC_AMPS).signs());
        assertEquals("0_Dash", MeterFace.open(MeterMode.OHMS).signs().get(0));
        // every plate has its effect and its model
        List<String> all = new ArrayList<>(List.of("Point0", "Minus", "Prefix_Milli", "Prefix_Mega"));
        for (MeterFace f : List.of(MeterFace.of(MeterMode.DC_VOLTS, -230.4), MeterFace.of(MeterMode.AC_VOLTS, 20000), MeterFace.over(MeterMode.OHMS),
                MeterFace.fuse(MeterMode.DC_AMPS), MeterFace.open(MeterMode.OHMS))) all.addAll(f.signs());
        for (int i = 0; i < 4; i++) for (int d = 0; d < 10; d++) all.add(i + "_" + d);
        for (String s : all) {
            assertNotNull(getClass().getResource("/Server/Entity/Effects/HyTech/HyTech_Meter_" + s + ".json") != null
                    || new java.io.File("src/main/resources/Server/Entity/Effects/HyTech/HyTech_Meter_" + s + ".json").exists() ? s : null, s);
        }
        // 2: 5 bars, 3: 5, 0: 6, 4: 4, the point, the sign; all of them on the display
        List<MeterFace.Bar> bars = MeterFace.of(MeterMode.DC_VOLTS, -230.4).bars();
        assertEquals(5 + 5 + 6 + 4 + 2, bars.size());
        for (MeterFace f : List.of(MeterFace.of(MeterMode.DC_AMPS, -0.8888), MeterFace.of(MeterMode.OHMS, 88.88e6), MeterFace.of(MeterMode.OHMS, 8888))) {
            assertTrue(f.bars().size() <= 40);
            for (MeterFace.Bar b : f.bars()) for (float[] p : new float[][]{{b.x0(), b.y0()}, {b.x1(), b.y1()}})
                assertTrue(p[0] >= 0 && p[0] <= 46 && p[1] >= 0 && p[1] <= 26 && b.width() >= 1, b.toString());
        }
        assertEquals(-230.4, MeterFace.of(MeterMode.DC_VOLTS, -230.4).number(), 1e-9);
        assertEquals(20000, MeterFace.of(MeterMode.AC_VOLTS, 20000).number(), 1e-6);
        assertEquals(0.25, MeterFace.of(MeterMode.DC_AMPS, 0.25).number(), 1e-9);
        assertTrue(Double.isNaN(MeterFace.over(MeterMode.OHMS).number()));
    }

    /** The old digits move the player's hand, so they change only when the value has settled at another number. */
    @Test
    void platesChangeSeldom() {
        MeterScreen.Settled s = new MeterScreen.Settled();
        long ms = 1_000_000;
        MeterFace ten = MeterFace.of(MeterMode.DC_VOLTS, 10);
        assertEquals(ten, s.pass(ten, 0));
        int changes = 0;
        MeterFace last = ten;
        for (int i = 1; i < 60; i++) { // rises to 20 V in 5 s and then trembles a little
            MeterFace f = s.pass(MeterFace.of(MeterMode.DC_VOLTS, Math.min(20, 10 + i * 0.5) + 0.02 * (i % 3)), i * 250 * ms);
            if (!f.equals(last)) changes++;
            last = f;
        }
        assertEquals(1, changes);
        assertEquals(20, last.number(), 0.1);
        assertEquals(MeterFace.open(MeterMode.OHMS), s.pass(MeterFace.open(MeterMode.OHMS), 15000 * ms), "another position shows at once");
    }

    /** A battery that runs down never settles, but the display must not stay at its old value. */
    @Test
    void platesFollowADriftingValue() {
        MeterScreen.Settled s = new MeterScreen.Settled();
        long ms = 1_000_000;
        int changes = 0;
        MeterFace last = s.pass(MeterFace.of(MeterMode.DC_VOLTS, 100), 0);
        for (int i = 1; i <= 80; i++) { // 1.5 V in each quarter of a second, for 20 s
            double v = 100 + i * 1.5;
            MeterFace f = s.pass(MeterFace.of(MeterMode.DC_VOLTS, v), i * 250 * ms);
            if (!f.equals(last)) changes++;
            last = f;
            assertEquals(v, f.number(), 34, "never more than about 5 s old");
        }
        assertTrue(changes >= 3 && changes <= 5, changes + " changes");
    }

    private static MeterPin.Contact choose(List<MeterPin.Contact> c, boolean red, boolean amps, MeterPin.Contact before, MeterPin.Contact other) {
        return MeterPin.choose(c, red, amps, before, other);
    }

    @Test
    void pinsOnACable() {
        BlockGraph g = new BlockGraph(new MemoryView().open(ElementKind.CABLE, p(0, 0, 0)).params(p(0, 0, 0), Map.of("phases", 3.0)));
        g.place(p(0, 0, 0));
        List<MeterPin.Contact> c = MeterPin.contacts(g.elementAt(p(0, 0, 0)), new Vector3d(0.9, 0.5, 0.5));
        assertEquals(List.of(Conductor.CABLE_A, Conductor.CABLE_L2, Conductor.CABLE_L3, Conductor.CABLE_B), c.stream().map(k -> k.port().conductor()).toList());
        MeterPin.Contact black = choose(c, false, false, null, null), red = choose(c, true, false, null, black);
        assertEquals("Cable, blue/N", MeterPin.name(black, true));
        assertEquals("Cable, red/L1", MeterPin.name(red, true));
        // clicking again goes on, past the conductor of the other pin
        red = choose(c, true, false, red, black);
        assertEquals("Cable, yellow/L2", MeterPin.name(red, true));
        red = choose(c, true, false, red, black);
        assertEquals("Cable, green/L3", MeterPin.name(red, true));
        assertEquals("Cable, red/L1", MeterPin.name(choose(c, true, false, red, black), true));
        // for amps both pins take the same conductor, at the two ends of a cut
        g = new BlockGraph(new MemoryView().open(ElementKind.CABLE, p(5, 0, 0)).params(p(5, 0, 0), Map.of("phases", 3.0)));
        g.place(p(5, 0, 0));
        List<MeterPin.Contact> far = MeterPin.contacts(g.elementAt(p(5, 0, 0)), new Vector3d(5.1, 0.5, 0.5));
        assertEquals(Conductor.CABLE_L3, choose(far, false, true, null, c.get(2)).port().conductor());
        assertNull(choose(List.of(), true, false, null, null));
    }

    @Test
    void pinsOnADevice() {
        BlockGraph g = new BlockGraph(new MemoryView().device(ElementKind.BATTERY, p(0, 0, 0), Orientation.ofIndex(0)));
        g.place(p(0, 0, 0));
        List<MeterPin.Contact> plus = MeterPin.contacts(g.elementAt(p(0, 0, 0)), new Vector3d(0.95, 0.5, 0.5));
        assertEquals(1, plus.size());
        assertEquals("Battery, plus, east side", MeterPin.name(plus.get(0), false));
        assertEquals("minus", MeterPin.contacts(g.elementAt(p(0, 0, 0)), new Vector3d(0.05, 0.5, 0.5)).get(0).port().role());
        assertEquals(2, MeterPin.contacts(g.elementAt(p(0, 0, 0)), new Vector3d(0.5, 0.5, 0.02)).size());
        BlockGraph w = new BlockGraph(new MemoryView().device(ElementKind.VALVE, p(0, 0, 0), Orientation.ofIndex(0)));
        w.place(p(0, 0, 0));
        assertTrue(MeterPin.contacts(w.elementAt(p(0, 0, 0)), new Vector3d(0.5, 0.5, 0.5)).isEmpty());
        assertTrue(MeterPin.contacts(null, new Vector3d()).isEmpty());
    }

    /** Wherever the player looks and whichever hand the client draws, no two pieces of a lead meet in a corner. */
    @Test
    void leadsHangWithoutACorner() {
        Vector3d eye = new Vector3d(0, 1.6, 0);
        for (Vector3d pin : List.of(new Vector3d(0, 0.6, -2), new Vector3d(1.5, 0.5, -1), new Vector3d(0, 2.4, -2), new Vector3d(3, 0.5, -5), new Vector3d(0, 0.6, -9)))
            for (Vector3d out : List.of(new Vector3d(0, 1, 0), new Vector3d(0, 0, 1), new Vector3d(1, 0, 0)))
                for (int pitch = -89; pitch <= 89; pitch += 2) {
                    Vector3d look = new Vector3d(0, Math.sin(Math.toRadians(pitch)), -Math.cos(Math.toRadians(pitch)));
                    List<Vector3d> path = MeterLead.path(pin, out, MeterLead.rest(eye, look));
                    assertEquals(MeterLead.BEADS, path.size());
                    assertEquals(0, path.get(0).distance(pin), 1e-9);
                    for (Vector3d hand : MeterLead.hands(eye, look)) {
                        List<Vector3d> all = new ArrayList<>(path);
                        all.add(hand);
                        for (int i = 2; i < all.size(); i++) {
                            Vector3d a = new Vector3d(all.get(i - 1)).sub(all.get(i - 2)), b = new Vector3d(all.get(i)).sub(all.get(i - 1));
                            double angle = Math.toDegrees(a.angle(b));
                            assertTrue(angle < 45, "a corner of " + angle + " degrees at " + i + ", pitch " + pitch + ", pin " + pin + ", hand " + hand);
                        }
                    }
                }
        // looking north, the right hand is to the east
        for (Vector3d hand : MeterLead.hands(new Vector3d(), new Vector3d(0, 0, -1))) assertTrue(hand.x > 0.1 && hand.z < -0.2 && hand.y < 0, hand.toString());
    }

    @Test
    void pinsSitOnWhatTheyTouch() {
        Map<String, Double> plain = Map.of();
        int run = Face.WEST.bit | Face.EAST.bit;
        // the hitbox of a wire is much wider than the wire: a hit on its top, off the middle
        Vector3d tip = MeterPin.tip(p(3, 5, 0), ElementKind.WIRE, plain, run, null, new Vector3d(3.8, 5.66, 0.5));
        assertEquals(0, tip.distance(new Vector3d(3.8, 5.56, 0.5)), 1e-6, tip.toString());
        tip = MeterPin.tip(p(0, 0, 0), ElementKind.CABLE, plain, Face.UP.bit | Face.DOWN.bit, null, new Vector3d(0.7, 0.1, 0.5));
        assertEquals(0, tip.distance(new Vector3d(0.5 + 3.5 / 32, 0.1, 0.5)), 1e-6, tip.toString());
        // on a bend it takes the nearer arm
        tip = MeterPin.tip(p(0, 0, 0), ElementKind.WIRE, plain, Face.WEST.bit | Face.SOUTH.bit, null, new Vector3d(0.5, 0.66, 0.9));
        assertEquals(0, tip.distance(new Vector3d(0.5, 0.56, 0.9)), 1e-6, tip.toString());
        // on a device it is at the terminal, whatever part of the block was clicked
        BlockGraph g = new BlockGraph(new MemoryView().device(ElementKind.BATTERY, p(0, 0, 0), Orientation.ofIndex(0)));
        g.place(p(0, 0, 0));
        Vector3d hit = new Vector3d(0.9, 1, 0.5);
        tip = MeterPin.tip(p(0, 0, 0), ElementKind.BATTERY, plain, 0, MeterPin.contacts(g.elementAt(p(0, 0, 0)), hit).get(0).port(), hit);
        assertEquals(0, tip.distance(new Vector3d(0.97, 0.56, 0.5)), 1e-6, tip.toString());
    }

    /** Battery and resistor in a loop of wire: the meter reads it through the pins, also after a wire was put in anew. */
    @Test
    void measuresARealCircuit() throws Exception {
        MemoryView view = new MemoryView();
        List<String> log = new ArrayList<>();
        BlockGraph graph = new BlockGraph(view);
        GridCore core = new GridCore("meter", graph, null, false, log::add);
        core.start(new SimEngineFactory(), action -> { });
        try {
            BlockPos battery = p(1, 0, 0), resistor = p(1, 0, 2);
            view.device(ElementKind.BATTERY, battery, Orientation.ofIndex(0)).device(ElementKind.RESISTOR, resistor, Orientation.ofIndex(0));
            view.chain(ElementKind.WIRE, p(0, 0, 0), Face.EAST, Face.SOUTH).chain(ElementKind.WIRE, p(0, 0, 1), Face.NORTH, Face.SOUTH)
                    .chain(ElementKind.WIRE, p(0, 0, 2), Face.NORTH, Face.EAST).chain(ElementKind.WIRE, p(2, 0, 0), Face.WEST, Face.SOUTH)
                    .chain(ElementKind.WIRE, p(2, 0, 1), Face.NORTH, Face.SOUTH).chain(ElementKind.WIRE, p(2, 0, 2), Face.NORTH, Face.WEST);
            core.update(new ArrayList<>(view.blocks.keySet()));
            MeterPin red = pin(graph, p(2, 0, 1), 2.5, 1.0), black = pin(graph, p(0, 0, 1), 0.5, 1.0);
            MeterFace f = read(core, graph, MeterMode.DC_VOLTS, red, black);
            assertTrue(!f.minus() && f.unit().equals("V") && Double.parseDouble(f.text().split(" ")[0]) > 5, f.text());
            assertTrue(read(core, graph, MeterMode.DC_VOLTS, black, red).minus());
            assertEquals("0.000 V", read(core, graph, MeterMode.AC_VOLTS, red, black).text());
            assertEquals("0L Ohm", read(core, graph, MeterMode.OHMS, red, black).text());

            // open the loop at the battery and put the meter in it: the current of the resistor
            view.clear(p(2, 0, 0));
            core.update(List.of(p(2, 0, 0), p(2, 0, 1), battery));
            MeterPin plus = new MeterPin(battery, new Vector3d(1.95, 0.5, 0.5), Conductor.WIRE);
            f = read(core, graph, MeterMode.DC_AMPS, plus, red);
            assertTrue(!f.minus() && f.places().chars().anyMatch(c -> c > '0' && c <= '9'), f.text());

            // the wire is replaced: the pin finds the new element
            view.chain(ElementKind.WIRE, p(2, 0, 0), Face.WEST, Face.SOUTH);
            core.update(List.of(p(2, 0, 0), p(2, 0, 1), battery));
            assertTrue(Double.parseDouble(read(core, graph, MeterMode.DC_VOLTS, red, black).text().split(" ")[0]) > 5);
            assertTrue(log.isEmpty(), log.toString());
        } finally {
            core.close();
        }
    }

    private static MeterPin pin(BlockGraph graph, BlockPos cell, double x, double z) {
        MeterPin pin = new MeterPin(cell, new Vector3d(x, 0.5, z), Conductor.WIRE);
        assertNotNull(pin.contact(graph));
        return pin;
    }

    private static MeterFace read(GridCore core, BlockGraph graph, MeterMode mode, MeterPin red, MeterPin black) throws Exception {
        UUID player = new UUID(1, 2);
        MeterPin.Contact a = red.contact(graph), b = black.contact(graph);
        core.submit(new GridEdit.Measure(player, mode, a.spec().id(), a.port().index(), b.spec().id(), b.port().index(), true));
        Reading r = core.query(new GridQuery.Meter(player)).get(10, TimeUnit.SECONDS);
        assertEquals(1, r.values().get("connected"));
        return MeterFace.of(mode, r);
    }
}
