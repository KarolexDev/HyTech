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
        String doc = MeterFace.of(MeterMode.DC_VOLTS, -230.4).document(5);
        assertEquals(doc.chars().filter(c -> c == '{').count(), doc.chars().filter(c -> c == '}').count());
        // 2: 5 bars, 3: 5, 0: 6, 4: 4, the point, the sign, the glass
        assertEquals(5 + 5 + 6 + 4 + 3, doc.split("Group \\{", -1).length - 1);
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

    @Test
    void leadsSag() {
        List<Vector3d> path = MeterLead.path(new Vector3d(0, 1, 0), new Vector3d(6, 1, 0));
        assertEquals(1, path.get(0).y, 1e-9);
        assertTrue(path.get(3).y < 0.5 && path.get(3).x == 3, path.toString());
        // looking north, the right hand is to the east
        Vector3d hand = MeterLead.hand(new Vector3d(), new Vector3d(0, 0, -1));
        assertTrue(hand.x > 0.2 && hand.z < -0.2 && hand.y < 0, hand.toString());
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
