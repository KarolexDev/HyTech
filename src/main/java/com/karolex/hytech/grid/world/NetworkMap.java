package com.karolex.hytech.grid.world;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongFunction;

import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.ElementSpec;
import com.karolex.hytech.grid.api.Link;
import com.karolex.hytech.grid.api.Reading;

/**
 * The analyzer's drawing of a network as lines of text: a trunk down the left edge from the block looked at, every branch
 * indented beside it. Pieces of the same line in a row are one entry ("Wire x12"), devices have numbers and their values
 * stand in the legend below. Where the network closes a loop, both ends bear the same mark ("#1").
 */
final class NetworkMap {
    /** The characters of the drawing. The client's chat fonts lack the box characters, so PLAIN is what players get first. */
    enum Glyphs {
        PLAIN("\u2022\u00a0", "|-", "|\u00a0"), BOXES("\u25cf\u3000", "\u251c\u2500", "\u2502\u3000");

        final String trunk, branch, bar;

        Glyphs(String trunk, String branch, String bar) {
            this.trunk = trunk;
            this.branch = branch;
            this.bar = bar;
        }
    }

    /** Lines of the drawing and of the legend; characters per line; the deepest branch in a branch. */
    static final int LINES = 24, LEGEND = 12, WIDTH = 50, DEPTH = 8;

    private static final class Node {
        final ElementSpec spec;
        final Reading reading;
        final List<Node> next = new ArrayList<>();
        final Set<Integer> marks = new LinkedHashSet<>();
        Node from;
        /** Parts in the tree from here on. */
        int size = 1;
        String name;

        Node(ElementSpec spec, Reading reading) {
            this.spec = spec;
            this.reading = reading;
        }

        boolean line() {
            return spec.kind().shape == ElementKind.Shape.CHAIN;
        }
    }

    private final Glyphs glyphs;
    private final Map<Long, Node> nodes = new HashMap<>();
    private final List<String> out = new ArrayList<>();
    private final List<Node> legend = new ArrayList<>();
    private final Map<ElementKind, Integer> numbers = new HashMap<>();
    /** Loop marks by the element where the loop begins. */
    private final Map<Node, Integer> loops = new HashMap<>();
    private int drawn;

    private NetworkMap(Glyphs glyphs) {
        this.glyphs = glyphs;
    }

    /** The drawing and the legend of `net` (the first one is where it starts); `readings` in the same order, null where there is none. */
    static List<String> draw(List<ElementSpec> net, LongFunction<List<Link>> links, List<Reading> readings, Glyphs glyphs) {
        NetworkMap map = new NetworkMap(glyphs);
        for (int i = 0; i < net.size(); i++) map.nodes.put(net.get(i).id(), new Node(net.get(i), readings.get(i)));
        if (net.isEmpty()) return map.out;
        Node start = map.nodes.get(net.get(0).id());
        map.grow(start, links);
        map.trunk(start, "", glyphs.trunk, 0);
        if (map.drawn < net.size()) map.out.add("... and " + (net.size() - map.drawn) + " more parts");
        map.legend();
        return map.out;
    }

    /** Walks the network depth first: what is not a branch of the tree then closes a loop to a part further up. */
    private void grow(Node start, LongFunction<List<Link>> links) {
        Map<Node, List<Node>> open = new HashMap<>();
        List<Node> order = new ArrayList<>();
        Node at = start;
        open.put(start, neighbours(start, links));
        order.add(start);
        while (at != null) {
            List<Node> todo = open.get(at);
            if (todo.isEmpty()) {
                at = at.from;
                continue;
            }
            Node n = todo.remove(0);
            if (n == at.from || n == at) continue;
            if (!open.containsKey(n)) {
                n.from = at;
                at.next.add(n);
                open.put(n, neighbours(n, links));
                order.add(n);
                at = n;
            } else if (above(n, at)) {
                int mark = loops.computeIfAbsent(n, k -> loops.size() + 1);
                n.marks.add(mark);
                at.marks.add(mark);
            }
        }
        for (int i = order.size() - 1; i > 0; i--) order.get(i).from.size += order.get(i).size;
        for (Node n : order) n.next.sort(Comparator.comparingInt(k -> k.size));
    }

    private static boolean above(Node n, Node of) {
        for (Node k = of.from; k != null; k = k.from) if (k == n) return true;
        return false;
    }

    private List<Node> neighbours(Node n, LongFunction<List<Link>> links) {
        Set<Node> all = new LinkedHashSet<>();
        for (Link l : links.apply(n.spec.id())) {
            Node o = nodes.get(l.a() == n.spec.id() ? l.b() : l.a());
            if (o != null) all.add(o);
        }
        return new ArrayList<>(all);
    }

    /** Draws from `n` on: a line per straight run, small branches beside it, the largest one straight on. */
    private void trunk(Node n, String indent, String first, int depth) {
        String lead = indent + first, rest = first.equals(glyphs.branch) ? indent + glyphs.bar : indent;
        while (n != null) {
            if (out.size() >= LINES) return;
            List<Node> run = new ArrayList<>(List.of(n));
            while (n.next.size() == 1) run.add(n = n.next.get(0));
            run(run, lead, rest);
            for (int i = 0; i + 1 < n.next.size(); i++) {
                if (depth < DEPTH) trunk(n.next.get(i), rest, glyphs.branch, depth + 1);
                else if (out.size() < LINES) out.add(rest + glyphs.branch + "... " + n.next.get(i).size + " parts");
            }
            n = n.next.isEmpty() ? null : n.next.get(n.next.size() - 1);
            lead = rest + glyphs.trunk;
        }
    }

    /** Writes a straight run, on as many lines as it takes. */
    private void run(List<Node> run, String lead, String rest) {
        StringBuilder line = new StringBuilder(lead);
        boolean empty = true;
        for (int i = 0; i < run.size(); ) {
            Node n = run.get(i);
            int end = i + 1;
            if (n.line())
                while (end < run.size() && run.get(end).line() && kind(run.get(end)) == kind(n) && run.get(end - 1).marks.isEmpty()) end++;
            String text = entry(run.subList(i, end));
            if (!empty && line.length() + 3 + text.length() > WIDTH) {
                out.add(line.toString());
                if (out.size() >= LINES) return;
                line = new StringBuilder(rest + glyphs.bar);
                empty = true;
                text = "- " + text;
            }
            line.append(empty ? "" : " - ").append(text);
            empty = false;
            drawn += end - i;
            for (Node k : run.subList(i, end)) if (k.name != null) legend.add(k);
            i = end;
        }
        out.add(line.toString());
    }

    private static ElementKind kind(Node n) {
        return BlockGraph.blockKind(n.spec.kind());
    }

    private String entry(List<Node> same) {
        Node n = same.get(0);
        StringBuilder s = new StringBuilder(kind(n).id);
        if (n.spec.kind() == ElementKind.LINE) {
            s.append(' ').append(Readouts.num(n.spec.param("length"))).append(" m");
        } else if (n.line()) {
            int blocks = 0;
            for (Node k : same) blocks += k.spec.blocks().size();
            if (blocks > 1) s.append(" x").append(blocks);
        } else {
            n.name = s.append(' ').append(numbers.merge(kind(n), 1, Integer::sum)).toString();
        }
        for (Node k : same) for (int m : k.marks) s.append(" #").append(m);
        return s.toString();
    }

    private void legend() {
        if (!loops.isEmpty()) out.add("Parts with the same # are joined: a loop");
        int shown = Math.min(LEGEND, legend.size());
        for (Node n : legend.subList(0, shown)) {
            String text = n.reading == null ? "no reading" : Readouts.reading(n.spec, n.reading), own = n.spec.kind().id + ": ";
            out.add(n.name + ": " + (text.startsWith(own) ? text.substring(own.length()) : text));
        }
        if (shown < legend.size()) out.add("... and the values of " + (legend.size() - shown) + " more");
    }
}
