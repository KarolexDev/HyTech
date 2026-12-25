package com.karolex.hytech.grid.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.ElementSpec;
import com.karolex.hytech.grid.api.Link;
import com.karolex.hytech.grid.api.Reading;

/** The analyzer's drawings of known networks. */
class NetworkMapTest {
    private final List<ElementSpec> net = new ArrayList<>();
    private final List<Link> links = new ArrayList<>();

    private long add(ElementKind kind, int blocks) {
        long id = net.size() + 1;
        net.add(new ElementSpec(id, kind, kind.defaults(), IntStream.range(0, blocks).mapToObj(i -> new BlockPos(i, 0, (int) id)).toList(), List.of()));
        return id;
    }

    /** Joins the elements in a row. */
    private void row(long... ids) {
        for (int i = 1; i < ids.length; i++) links.add(new Link(ids[i - 1], 0, ids[i], 0));
    }

    private List<String> draw(NetworkMap.Glyphs glyphs) {
        List<Reading> none = new ArrayList<>(Arrays.asList(new Reading[net.size()]));
        return NetworkMap.draw(net, id -> links.stream().filter(l -> l.a() == id || l.b() == id).toList(), none, glyphs)
                .stream().map(s -> s.replace('\u00a0', ' ').replace('\u3000', ' ')).toList();
    }

    @Test
    void aLoopIsOneLineWithAMark() {
        long battery = add(ElementKind.BATTERY, 1), a = add(ElementKind.WIRE, 3), r = add(ElementKind.RESISTOR, 1), b = add(ElementKind.WIRE, 4);
        row(battery, a, r, b, battery);
        assertEquals(List.of("\u2022 Battery 1 #1 - Wire x3 - Resistor 1 - Wire x4 #1",
                "Parts with the same # are joined: a loop", "Battery 1: no reading", "Resistor 1: no reading"), draw(NetworkMap.Glyphs.PLAIN));
    }

    @Test
    void branchesStandBesideTheTrunk() {
        long spring = add(ElementKind.SPRING, 1), p = add(ElementKind.PIPE, 2), t = add(ElementKind.PIPE_JUNCTION, 1);
        long q = add(ElementKind.PIPE, 5), tank = add(ElementKind.TANK, 8), s = add(ElementKind.PIPE, 1), valve = add(ElementKind.VALVE, 1), drain = add(ElementKind.DRAIN, 1);
        row(spring, p, t, q, tank);
        row(t, s, valve, drain);
        List<String> plain = draw(NetworkMap.Glyphs.PLAIN).subList(0, 3);
        assertEquals(List.of("\u2022 Spring 1 - Pipe x3", "|-Pipe x5 - Tank 1", "\u2022 Pipe - Valve 1 - Drain 1"), plain);
        assertEquals(List.of("\u25cf Spring 1 - Pipe x3", "\u251c\u2500Pipe x5 - Tank 1", "\u25cf Pipe - Valve 1 - Drain 1"), draw(NetworkMap.Glyphs.BOXES).subList(0, 3));
    }

    @Test
    void branchesInBranchesAndTwoLoops() {
        long g = add(ElementKind.BATTERY, 1), j = add(ElementKind.WIRE_JUNCTION, 1), k = add(ElementKind.WIRE_JUNCTION, 1);
        long[] bulbs = new long[3];
        for (int i = 0; i < 3; i++) row(j, bulbs[i] = add(ElementKind.BULB, 1), k);
        row(g, j);
        row(k, g);
        List<String> out = draw(NetworkMap.Glyphs.PLAIN);
        String all = String.join("\n", out);
        // the battery and the first junction begin the loops, everything is drawn once
        assertTrue(out.get(0).startsWith("\u2022 Battery 1 #") && all.contains("#2") && !all.contains("#3"), all);
        for (int i = 1; i <= 3; i++) assertEquals(1, out.stream().filter(new Has("Bulb " + i, ": ")::in).count(), all);
        assertTrue(!all.contains("more parts"), all);
    }

    /** A drawn entry, not the one of the legend. */
    private record Has(String text, String not) {
        boolean in(String line) {
            return line.contains(text) && !line.contains(text + not);
        }
    }

    @Test
    void longRunsWrapAndLargeNetworksAreCutOff() {
        long before = add(ElementKind.WIRE, 1);
        for (int i = 0; i < 300; i++) {
            long lamp = add(ElementKind.BULB, 1), wire = add(ElementKind.WIRE, 2);
            row(before, lamp, wire);
            before = wire;
        }
        List<String> out = draw(NetworkMap.Glyphs.PLAIN);
        assertTrue(out.size() <= NetworkMap.LINES + NetworkMap.LEGEND + 3, out.size() + " lines");
        for (String l : out.subList(0, NetworkMap.LINES)) assertTrue(l.length() <= NetworkMap.WIDTH + 2, l);
        assertTrue(out.get(NetworkMap.LINES).matches("\\.\\.\\. and \\d+ more parts"), out.get(NetworkMap.LINES));
        assertTrue(out.get(out.size() - 1).startsWith("... and the values of "), out.get(out.size() - 1));
    }

    @Test
    void aGridOfWiresIsDrawnWhole() {
        int n = 40;
        long[][] at = new long[n][n];
        for (int x = 0; x < n; x++) for (int y = 0; y < n; y++) at[x][y] = add(ElementKind.WIRE_JUNCTION, 1);
        for (int x = 0; x < n; x++) for (int y = 0; y < n; y++) {
            if (x > 0) row(at[x - 1][y], at[x][y]);
            if (y > 0) row(at[x][y - 1], at[x][y]);
        }
        assertTrue(draw(NetworkMap.Glyphs.PLAIN).size() < NetworkMap.LINES + 5);
    }

    @Test
    void valuesStandInTheLegend() {
        long lamp = add(ElementKind.BULB, 1);
        Reading r = new Reading(lamp, ElementKind.BULB, 0, new double[0], new double[0], Map.of("power", 12.0), false);
        assertEquals(List.of("\u2022\u00a0Bulb 1", "Bulb 1: 12.0 W"), NetworkMap.draw(net, id -> List.of(), List.of(r), NetworkMap.Glyphs.PLAIN));
        assertEquals(List.of(), NetworkMap.draw(List.of(), id -> List.of(), List.of(), NetworkMap.Glyphs.PLAIN));
    }
}
