package com.karolex.hytech.grid.world;

import static com.karolex.hytech.grid.world.MemoryView.p;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import com.karolex.hytech.grid.api.Conductor;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.ElementSpec;
import com.karolex.hytech.grid.api.Face;
import com.karolex.hytech.grid.api.PortSpec;
import com.karolex.hytech.grid.api.Reading;

/** The choice of sounds, as far as it needs no server. */
class MachineSoundsTest {
    private static final Path EVENTS = Path.of("src/main/resources/Server/Audio/SoundEvents/HyTech");

    @Test
    void pitchFollowsTheSpeed() {
        assertEquals(12, MachineSounds.step(1, -1), "as recorded");
        assertEquals(18, MachineSounds.step(2, -1), "half an octave per doubling");
        assertEquals(6, MachineSounds.step(0.5, -1));
        assertEquals(MachineSounds.STEPS - 1, MachineSounds.step(Spin.MAX, -1));
        assertEquals(MachineSounds.STEPS - 1, MachineSounds.step(50, -1));
        assertEquals(0, MachineSounds.step(0.01, -1));
        int last = 0;
        for (double v = 0.05; v < 5; v *= 1.01) {
            int s = MachineSounds.step(v, last);
            assertTrue(s == last || s == last + 1, "no step is left out");
            last = s;
        }
        assertEquals(MachineSounds.STEPS - 1, last);
    }

    @Test
    void pitchDoesNotFlutter() {
        int s = MachineSounds.step(1.4, -1), changes = 0;
        for (int i = 0; i < 200; i++) {
            int next = MachineSounds.step(1.4 * (1 + 0.02 * Math.sin(i)), s);
            if (next != s) changes++;
            s = next;
        }
        assertTrue(changes <= 1, changes + " changes");
    }

    @Test
    void everyMachineHasItsHum() {
        assertEquals(MachineSounds.Hum.SMALL, MachineSounds.hum(ElementKind.GENERATOR, 2));
        assertEquals(MachineSounds.Hum.MEDIUM, MachineSounds.hum(ElementKind.GENERATOR, 16));
        assertEquals(MachineSounds.Hum.LARGE, MachineSounds.hum(ElementKind.GENERATOR, 63));
        assertEquals(MachineSounds.Hum.ENGINE, MachineSounds.hum(ElementKind.COMBUSTION_GENERATOR, 12));
        assertNull(MachineSounds.hum(ElementKind.PUMP, 1));
        for (MachineSounds.Hum h : MachineSounds.Hum.values())
            for (int i = 0; i < MachineSounds.STEPS; i++) assertTrue(Files.exists(EVENTS.resolve("Hum/" + h.event(i) + ".json")), h.event(i));
    }

    @Test
    void clicks() {
        Map<String, Double> none = Map.of(), button = Map.of("button", 1.0);
        for (ElementKind k : List.of(ElementKind.SWITCH, ElementKind.BREAKER, ElementKind.RCD, ElementKind.PUMP, ElementKind.WALL_SWITCH))
            assertNotEquals(MachineSounds.click(k, none, k.looks.get(0)), MachineSounds.click(k, none, k.looks.get(1)));
        assertNotEquals(MachineSounds.click(ElementKind.WALL_SWITCH, none, "On"), MachineSounds.click(ElementKind.WALL_SWITCH, button, "On"));
        assertNotEquals(MachineSounds.click(ElementKind.SWITCH, none, "On"), MachineSounds.click(ElementKind.BREAKER, none, "Closed"));
        for (ElementKind k : ElementKind.values())
            if (k.lookParam != null) for (String look : k.looks) assertTrue(Files.exists(EVENTS.resolve(MachineSounds.click(k, none, look) + ".json")), k + " " + look);
    }

    @Test
    void onlyTheNearestAreHeard() {
        Map<Integer, MachineSounds.Spot> spots = new HashMap<>();
        for (int i = 0; i < 20; i++) spots.put(i, new MachineSounds.Spot(new Vector3d(i, 0, 0), 8));
        Vector3d here = new Vector3d(0, 0, 0);
        assertEquals(Set.of(), MachineSounds.nearest(List.of(), spots, Set.of(), 3, 0));
        assertEquals(Set.of(0, 1, 2), MachineSounds.nearest(List.of(here), spots, Set.of(), 3, 0));
        assertEquals(Set.of(0, 3, 6), MachineSounds.nearest(List.of(here), spots, Set.of(), 5, 3), "apart, and none beyond its reach");
        assertEquals(Set.of(0, 1, 18, 19), MachineSounds.nearest(List.of(here, new Vector3d(19, 0, 0)), spots, Set.of(), 2, 0), "each player has their own");
        assertEquals(Set.of(), MachineSounds.nearest(List.of(new Vector3d(0, 50, 0)), spots, Set.of(), 3, 0));
    }

    @Test
    void whatPlaysStays() {
        Map<String, MachineSounds.Spot> spots = Map.of("a", new MachineSounds.Spot(new Vector3d(0, 0, 0), 8), "b", new MachineSounds.Spot(new Vector3d(10, 0, 0), 8));
        assertEquals(Set.of("b"), MachineSounds.nearest(List.of(new Vector3d(5.5, 0, 0)), spots, Set.of(), 1, 0));
        assertEquals(Set.of("a"), MachineSounds.nearest(List.of(new Vector3d(5.5, 0, 0)), spots, Set.of("a"), 1, 0));
        assertEquals(Set.of("b"), MachineSounds.nearest(List.of(new Vector3d(7, 0, 0)), spots, Set.of("a"), 1, 0));
        assertEquals(Set.of("a"), MachineSounds.nearest(List.of(new Vector3d(-9, 0, 0)), spots, Set.of("a"), 1, 0));
        assertEquals(Set.of(), MachineSounds.nearest(List.of(new Vector3d(-9, 0, 0)), spots, Set.of(), 1, 0));
    }

    private static double volts(ElementKind kind, List<String> roles, double[] re, double[] im) {
        List<PortSpec> ports = new ArrayList<>();
        for (String r : roles) ports.add(new PortSpec(ports.size(), Conductor.CABLE_A, p(0, 0, 0), Face.UP, Double.NaN, r));
        double[] none = new double[re.length];
        return MachineSounds.volts(new ElementSpec(1, kind, Map.of(), List.of(p(0, 0, 0)), ports), new Reading(1, kind, 0, re, none, Map.of(), false, im, none));
    }

    @Test
    void voltageBetweenConductors() {
        double[] flat = new double[4];
        assertEquals(1200, volts(ElementKind.TRANSFORMER, List.of("priA", "priB", "secA", "secB"), new double[]{600, -600, 5000, 4990}, flat), 1e-9, "not across the sides");
        assertEquals(1000, volts(ElementKind.LINE, List.of("1L1", "1N", "2L1", "2N"), new double[]{1000, 0, 950, 10}, flat), 1e-9);
        double h = Math.sqrt(3) / 2 * 1000;
        assertEquals(1000 * Math.sqrt(3), volts(ElementKind.POLE, List.of("L1", "L2", "L3", "N"), new double[]{1000, -500, -500, 0}, new double[]{0, -h, h, 0}), 1e-6, "between two phases");
        assertEquals(0, volts(ElementKind.POLE, List.of("L1", "N"), new double[]{Double.NaN, 0}, new double[2]), "no value, no buzz");
    }
}
