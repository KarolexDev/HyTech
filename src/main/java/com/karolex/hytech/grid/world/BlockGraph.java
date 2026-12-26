package com.karolex.hytech.grid.world;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.Conductor;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.ElementKind.Shape;
import com.karolex.hytech.grid.api.ElementSpec;
import com.karolex.hytech.grid.api.Face;
import com.karolex.hytech.grid.api.GridEdit;
import com.karolex.hytech.grid.api.GridEdit.Change;
import com.karolex.hytech.grid.api.Link;
import com.karolex.hytech.grid.api.PortSpec;

/**
 * Our blocks, the network elements they group into, the elements' ports and the links between them,
 * following the rules of {@link ElementKind}. It knows the world only through a {@link BlockView}
 * and keeps what it last read of each block, so that blocks in unloaded chunks stay known.
 * <p>
 * Chain blocks connect on a face when their shape has that face and the neighbour answers: a chain
 * block of the same kind whose shape has the opposite face, a tank (for pipes), or a device with a
 * port of a matching conductor on that face. Blocks with at most two connections form chains (pipes
 * split into horizontal runs and vertical columns, which join only vertically); a block with three or
 * more is a junction. Blocks of different materials (parameters) do not merge, they link; the same
 * holds for tanks. Every chain has exactly two ends (each one port, or two for cables); an end
 * without a connection is a sealed port that never links.
 * <p>
 * A device may cover several cells. It is known by its origin; its other cells ({@link #originOf}) lead
 * there for every neighbour lookup. It has a port on every outside cell of each side its kind has
 * ports on ({@link PortLayout#has} has the exceptions for large ones); vats and reservoirs, like tanks, only where a
 * water port or pipe faces them. A face for a 2- or 3-phase cable fits itself to what touches it ({@link PortLayout#adapt});
 * the phase a 1-phase cable gets there is chosen per face ({@link #setPhase}) and kept with the block.
 * <p>
 * Cables join only cables with as many phases. Torn pipes (ruptured = 1) link, but never merge. A {@link Line} hangs
 * between two poles: an element without blocks, linked to line ports the poles have for it; it goes with either pole.
 * <p>
 * A joint can be {@link #setCut cut}: chain blocks remember the faces that connect no more. A wire or cable can lie
 * inside a solid block ({@link #embed}): the view shows nothing of it, and it connects to whatever it could join. A
 * {@link ElementKind#WALL_SWITCH} is no element; while it is off, the embedded wire behind it connects to nothing.
 * <p>
 * Every operation returns the one {@link Change} that takes an engine from the old graph to the new
 * one. Elements whose kind, blocks, ports and block parameters stay the same keep their id; ids come
 * from a counter that is saved and never reused.
 */
public final class BlockGraph {
    /** A change that changes nothing. */
    public static final Change EMPTY = new Change(List.of(), List.of(), List.of(), List.of());

    private static final Comparator<Link> LINK_ORDER = Comparator.comparingLong(Link::a).thenComparingInt(Link::portA)
            .thenComparingLong(Link::b).thenComparingInt(Link::portB);

    /** The farthest apart the tops of two poles with a line may be, in blocks. */
    public static final int MAX_SPAN = 32;

    private static final class Block {
        BlockView.Info info;
        long element;
        /** The lowest and highest cell in the local frame. */
        BlockPos low, high;
        /** The phase chosen for each local face (0: none chosen). */
        final int[] phase = new int[6];
        /** Chain blocks: the faces that are cut. A joint of two chain blocks is cut on both. */
        int cut;
        /** The value a player set in place of the look's one, NaN: none. */
        double setting = Double.NaN;

        Block(BlockView.Info info) {
            set(info);
        }

        void set(BlockView.Info info) {
            if (this.info != null && this.info.kind() != info.kind()) Arrays.fill(phase, 0);
            if (this.info != null && !this.info.look().equals(info.look()) && info.kind() != ElementKind.INSTRUMENT) setting = Double.NaN;
            this.info = info;
            low = high = new BlockPos(0, 0, 0);
            for (BlockPos o : info.cells()) {
                BlockPos c = local(info.orientation(), o);
                low = new BlockPos(Math.min(low.x(), c.x()), Math.min(low.y(), c.y()), Math.min(low.z(), c.z()));
                high = new BlockPos(Math.max(high.x(), c.x()), Math.max(high.y(), c.y()), Math.max(high.z(), c.z()));
            }
        }

        int phases() {
            return PortLayout.phases(info.kind(), info.params());
        }

        /** The phase (1 to 3) a cable with fewer phases gets on a local face. */
        int phaseOn(Face local) {
            int p = phase[local.ordinal()];
            return p > 0 ? p : (int) Math.max(1, Math.min(3, info.params().getOrDefault(PortLayout.phaseParam(local), 1.0)));
        }

        boolean ruptured() {
            return info.params().getOrDefault("ruptured", 0.0) > 0.5;
        }
    }

    /** A line hung between two poles, given by their origins in order. */
    public record Line(BlockPos a, BlockPos b, int phases) implements Comparable<Line> {
        public Line {
            if (a.compareTo(b) > 0) {
                BlockPos t = a;
                a = b;
                b = t;
            }
        }

        @Override
        public int compareTo(Line o) {
            int c = a.compareTo(o.a);
            return c != 0 ? c : b.compareTo(o.b);
        }
    }

    /** Ports from `lineFrom` on belong to lines: their links do not follow from touching faces. */
    private record Element(ElementSpec spec, boolean[] sealed, Map<String, Double> base, int lineFrom) {
    }

    private record PortKey(BlockPos block, Face face, Conductor conductor) {
    }

    private record PortRef(long element, int index, boolean sealed) {
    }

    private record Draft(Conductor conductor, BlockPos block, Face face, String role, boolean sealed) {
    }

    /** A regrouped element before it gets an id. */
    private record Group(ElementKind kind, List<BlockPos> blocks, List<PortSpec> ports, boolean[] sealed,
                         Map<String, Double> base, Map<String, Double> params, BlockPos first, int lineFrom) {
    }

    private final BlockView view;
    private final Map<BlockPos, Block> blocks = new HashMap<>();
    /** The cells of multi-cell devices other than their origins, with the origin. */
    private final Map<BlockPos, BlockPos> filler = new HashMap<>();
    private final Map<Long, Element> elements = new HashMap<>();
    private final Map<PortKey, PortRef> ports = new HashMap<>();
    private final Map<Long, Set<Link>> links = new HashMap<>();
    private final Map<Long, Set<BlockPos>> sections = new HashMap<>();
    /** The wires and cables inside other blocks. */
    private final Set<BlockPos> embedded = new HashSet<>();
    private final List<GridEdit.SetParam> paramEdits = new ArrayList<>();
    /** The lines with their elements, and the lines of each pole (never empty). */
    private final TreeMap<Line, Long> lines = new TreeMap<>();
    private final Map<BlockPos, TreeSet<Line>> hung = new HashMap<>();
    private boolean outdated;
    private long nextId = 1;
    private int linkCount;

    public BlockGraph(BlockView view) {
        this.view = view;
    }

    public BlockView view() {
        return view;
    }

    // ------------------------------------------------------------------ operations

    /** Reads a block that was placed (or loaded). Nothing happens if the view has no block of ours there. */
    public Change place(BlockPos pos) {
        BlockView.Info info = view.at(pos);
        if (info == null) return EMPTY;
        Map<BlockPos, BlockView.Info> next = new HashMap<>();
        next.put(pos, info);
        return apply(next, List.of());
    }

    /** Forgets a block that was broken, whatever the view says. */
    public Change remove(BlockPos pos) {
        embedded.remove(pos);
        Map<BlockPos, BlockView.Info> next = new HashMap<>();
        next.put(pos, null);
        return apply(next, List.of());
    }

    /** Re-reads a block: placed, removed or changed (a pipe whose shape changed). Unloaded blocks are skipped. */
    public Change update(BlockPos pos) {
        return update(List.of(pos));
    }

    /** Re-reads several blocks at once (for a cell of a known device: its origin) and returns one change for all. */
    public Change update(Collection<BlockPos> positions) {
        Map<BlockPos, BlockView.Info> next = new LinkedHashMap<>();
        for (BlockPos p : positions) {
            reread(p, next);
            BlockPos origin = filler.get(p);
            if (origin != null) reread(origin, next);
        }
        return apply(next, List.of());
    }

    private void reread(BlockPos p, Map<BlockPos, BlockView.Info> next) {
        if (next.containsKey(p) || !view.loaded(p)) return;
        BlockView.Info info = view.at(p);
        if (info != null || blocks.containsKey(p)) next.put(p, info);
    }

    /**
     * Regenerates everything, for repair: re-reads every known block whose chunk is loaded and every
     * candidate position, then regroups all blocks and relinks all ports. Unloaded blocks stay as known.
     */
    public Change rebuildAll(Iterable<BlockPos> candidates) {
        Map<BlockPos, BlockView.Info> next = new LinkedHashMap<>();
        for (BlockPos p : new ArrayList<>(blocks.keySet())) if (view.loaded(p)) next.put(p, view.at(p));
        for (BlockPos p : candidates) if (!next.containsKey(p) && view.loaded(p)) next.put(p, view.at(p));
        Set<Long> oldIds = new HashSet<>(elements.keySet());
        store(next, oldIds, new ArrayList<>());
        return regroupAll(oldIds);
    }

    /** Whether the graph was saved by an older version, whose elements may have other ports: {@link #regroup} it. */
    public boolean outdated() {
        return outdated;
    }

    /** Regroups all blocks as they are known, without reading the world. */
    public Change regroup() {
        return regroupAll(new HashSet<>(elements.keySet()));
    }

    private Change regroupAll(Set<Long> oldIds) {
        outdated = false;
        List<Group> groups = new ArrayList<>();
        Set<BlockPos> grouped = new HashSet<>();
        List<BlockPos> all = new ArrayList<>(blocks.keySet());
        Collections.sort(all);
        for (BlockPos p : all) {
            if (grouped.contains(p) || !grouping(p)) continue;
            Group g = group(p);
            grouped.addAll(g.blocks());
            groups.add(g);
        }
        return commit(oldIds, groups, true);
    }

    /** A change that adds the whole graph, for an engine that starts empty. */
    public Change full() {
        List<ElementSpec> specs = new ArrayList<>();
        for (Element e : elements.values()) specs.add(e.spec());
        specs.sort(Comparator.comparingLong(ElementSpec::id));
        return new Change(List.of(), specs, List.of(), links());
    }

    public static boolean isEmpty(Change c) {
        return c.removed().isEmpty() && c.added().isEmpty() && c.linksRemoved().isEmpty() && c.linksAdded().isEmpty();
    }

    // ------------------------------------------------------------------ queries

    public int blockCount() {
        return blocks.size();
    }

    public int elementCount() {
        return elements.size();
    }

    public int linkCount() {
        return linkCount;
    }

    public long nextId() {
        return nextId;
    }

    /** Whether a block of ours has its origin at `pos`. */
    public boolean contains(BlockPos pos) {
        return blocks.containsKey(pos);
    }

    /** The origin of the block of ours that covers `pos` (itself for one-cell blocks), or null. */
    public BlockPos originOf(BlockPos pos) {
        return blocks.containsKey(pos) ? pos : filler.get(pos);
    }

    /** The block covering `pos`, or null. */
    private Block solid(BlockPos pos) {
        Block b = blocks.get(pos);
        if (b != null) return b;
        BlockPos o = filler.get(pos);
        return o == null ? null : blocks.get(o);
    }

    /** What was last read of the block with its origin at `pos`, or null. */
    public BlockView.Info info(BlockPos pos) {
        Block b = blocks.get(pos);
        return b == null ? null : b.info;
    }

    /** The element covering `pos` (any cell of a device), or null. */
    public ElementSpec elementAt(BlockPos pos) {
        Block b = solid(pos);
        return b == null ? null : element(b.element);
    }

    public ElementSpec element(long id) {
        Element e = elements.get(id);
        return e == null ? null : e.spec();
    }

    /** All elements, by id. */
    public List<ElementSpec> elements() {
        return full().added();
    }

    /** Whether port `port` of element `id` is a sealed chain end (it never links). */
    public boolean sealed(long id, int port) {
        Element e = elements.get(id);
        return e != null && port >= 0 && port < e.sealed().length && e.sealed()[port];
    }

    /** The links of one element, in order. */
    public List<Link> links(long id) {
        List<Link> out = new ArrayList<>(links.getOrDefault(id, Set.of()));
        out.sort(LINK_ORDER);
        return out;
    }

    /** All links, in order. */
    public List<Link> links() {
        Set<Link> all = new HashSet<>();
        for (Set<Link> s : links.values()) all.addAll(s);
        List<Link> out = new ArrayList<>(all);
        out.sort(LINK_ORDER);
        return out;
    }

    /** The positions of all known blocks (devices: their origins). */
    public Set<BlockPos> blocks() {
        return Collections.unmodifiableSet(blocks.keySet());
    }

    /** The known blocks in one chunk section (32 x 32 x 32, section coordinates = block >> 5). */
    public List<BlockPos> blocksInSection(int sx, int sy, int sz) {
        Set<BlockPos> s = sections.get(sectionKey(sx, sy, sz));
        if (s == null) return List.of();
        List<BlockPos> out = new ArrayList<>(s);
        Collections.sort(out);
        return out;
    }

    // ------------------------------------------------------------------ lines

    /** All lines, in order. */
    public List<Line> lines() {
        return List.copyOf(lines.keySet());
    }

    /** The lines at the pole covering `pos`, in order. */
    public List<Line> lines(BlockPos pos) {
        BlockPos origin = originOf(pos);
        return origin == null ? List.of() : List.copyOf(hung.getOrDefault(origin, new TreeSet<>()));
    }

    /** The element of a line, or null. */
    public ElementSpec element(Line line) {
        Long id = lines.get(line);
        return id == null ? null : element(id);
    }

    /** The line with this element, or null. */
    public Line line(long element) {
        for (Map.Entry<Line, Long> e : lines.entrySet()) if (e.getValue() == element) return e.getKey();
        return null;
    }

    /** Why no line with this many phases can start at the block covering `pos`, or null if one can. */
    public String cannotStart(BlockPos pos, int phases) {
        BlockPos o = originOf(pos);
        if (o == null || blocks.get(o).info.kind() != ElementKind.POLE) return "A line hangs between two electricity poles";
        int n = blocks.get(o).phases();
        return n == phases ? null : "This pole takes " + n + "-phase lines, the other one " + phases + "-phase lines";
    }

    /** Why no line can hang between the poles covering these positions (a short message), or null if one can. */
    public String cannotHang(BlockPos p, BlockPos q, int phases) {
        BlockPos a = originOf(p), b = originOf(q);
        String why = cannotStart(p, phases);
        if (why == null) why = cannotStart(q, phases);
        if (why != null) return why;
        if (a.equals(b)) return "The line needs a second pole";
        if (lines.containsKey(new Line(a, b, phases))) return "A line hangs between these poles already";
        double d = span(a, b);
        if (d > MAX_SPAN) return "Too far: " + Readouts.num(d) + " blocks, a line reaches " + MAX_SPAN;
        return null;
    }

    /** Hangs a line between the poles covering two positions; nothing happens if {@link #cannotHang}. */
    public Change hang(BlockPos p, BlockPos q, int phases) {
        if (cannotHang(p, q, phases) != null) return EMPTY;
        Line l = new Line(originOf(p), originOf(q), phases);
        lines.put(l, 0L);
        hung.computeIfAbsent(l.a(), k -> new TreeSet<>()).add(l);
        hung.computeIfAbsent(l.b(), k -> new TreeSet<>()).add(l);
        return apply(Map.of(), List.of(l.a(), l.b()));
    }

    /** Takes down all lines at the pole covering `pos`. */
    public Change unhang(BlockPos pos) {
        BlockPos origin = originOf(pos);
        if (origin == null) return EMPTY;
        return unhang(lines(origin));
    }

    /** Takes down some lines. */
    public Change unhang(List<Line> down) {
        List<BlockPos> dirty = new ArrayList<>();
        Set<Long> oldIds = new HashSet<>();
        unhang(down, oldIds, dirty);
        return apply(Map.of(), dirty, oldIds);
    }

    private void unhang(List<Line> down, Set<Long> oldIds, List<BlockPos> dirty) {
        for (Line l : down) {
            if (!lines.containsKey(l)) continue;
            Long id = lines.remove(l);
            if (id != null && id != 0) oldIds.add(id);
            for (BlockPos o : List.of(l.a(), l.b())) {
                TreeSet<Line> at = hung.get(o);
                at.remove(l);
                if (at.isEmpty()) hung.remove(o);
                dirty.add(o);
            }
        }
    }

    /** The highest cell of a block: where a pole's lines hang. */
    public BlockPos top(BlockPos origin) {
        BlockPos best = null;
        for (BlockPos o : blocks.get(origin).info.cells()) {
            BlockPos c = cell(origin, o);
            if (best == null || c.y() > best.y() || c.y() == best.y() && c.compareTo(best) < 0) best = c;
        }
        return best;
    }

    private double span(BlockPos a, BlockPos b) {
        BlockPos p = top(a), q = top(b);
        double dx = p.x() - q.x(), dy = p.y() - q.y(), dz = p.z() - q.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** The element a line should have. */
    private ElementSpec lineSpec(long id, Line l) {
        List<PortSpec> specs = new ArrayList<>();
        for (int end = 1; end <= 2; end++) {
            BlockPos top = top(end == 1 ? l.a() : l.b());
            int phase = 0;
            for (Conductor c : PortLayout.conductors(l.phases()))
                specs.add(new PortSpec(specs.size(), c, top, Face.UP, Double.NaN, end + (c == Conductor.CABLE_B ? "N" : "L" + ++phase)));
        }
        TreeMap<String, Double> params = new TreeMap<>();
        params.put("length", Math.max(1, Math.round(100 * span(l.a(), l.b())) / 100.0));
        params.put("phases", (double) l.phases());
        return new ElementSpec(id, ElementKind.LINE, Collections.unmodifiableMap(params), List.of(), List.copyOf(specs));
    }

    // ------------------------------------------------------------------ phases

    /**
     * How many phases the cable face `world` of the device cell `pos` has; 0 if that is no face with a choice (no
     * device, no cable there, a single phase, or fixed phases as on a distributor's sides).
     */
    public int phases(BlockPos pos, Face world) {
        int n = 0;
        for (PortLayout.LocalPort lp : facing(pos, world)) if (cable(lp.conductor())) n++;
        return n > 2 ? n - 1 : 0;
    }

    /** The phases of the cable (or the device's cable face) that touches face `world` of `pos`, 0 if none does. */
    public int touching(BlockPos pos, Face world) {
        BlockPos n = pos.offset(world);
        Face f = world.opposite();
        Block b = solid(n);
        if (b == null) return 0;
        if (b.info.kind() == ElementKind.CABLE) return connects(n, f) ? b.phases() : 0;
        int cables = 0;
        for (PortLayout.LocalPort lp : facing(n, f)) if (cable(lp.conductor())) cables++;
        return Math.max(0, cables - 1);
    }

    /** The phase (1 to 3) that a 1-phase cable gets on face `world` of the device cell `pos`. */
    public int phase(BlockPos pos, Face world) {
        Block b = solid(pos);
        return b == null ? 1 : b.phaseOn(b.info.orientation().toLocal(world));
    }

    /** Chooses the phase that a 1-phase cable gets on a face; a 2-phase cable gets it and the next one. */
    public Change setPhase(BlockPos pos, Face world, int phase) {
        if (phases(pos, world) == 0) return EMPTY;
        BlockPos origin = originOf(pos);
        Block b = blocks.get(origin);
        Face local = b.info.orientation().toLocal(world);
        b.phase[local.ordinal()] = 0;
        if (b.phaseOn(local) != phase) b.phase[local.ordinal()] = Math.max(1, Math.min(3, phase));
        return apply(Map.of(), List.of(origin));
    }

    /** Sets a source to any value within its {@link Dispatch#range}; NaN: back to the value of its look. */
    public Change setSetting(BlockPos pos, double value) {
        BlockPos origin = originOf(pos);
        Block b = origin == null ? null : blocks.get(origin);
        Dispatch.Range range = b == null ? null : Dispatch.range(b.info.kind());
        if (range == null) return EMPTY;
        b.setting = Double.isNaN(value) ? Double.NaN : Math.clamp(value, range.low(), range.high());
        return apply(Map.of(), List.of(origin));
    }

    /** A device's cable face with a choice of phase and the cable (or device) with fewer phases that touches it. */
    public record PhaseFace(BlockPos cell, Face face, int phases, int cable) {
    }

    /**
     * The face whose phase a player chooses at face `face` (may be null) of the block at `pos`: that side of a device
     * where a cable with fewer phases touches it, or, at such a cable, the device's face it touches. Null if there is none.
     */
    public PhaseFace phaseFace(BlockPos pos, Face face) {
        BlockPos origin = originOf(pos);
        if (origin == null) return null;
        BlockView.Info info = blocks.get(origin).info;
        if (info.kind() == ElementKind.CABLE) {
            for (Face f : Face.values()) if (connects(origin, f)) {
                PhaseFace p = choice(origin.offset(f), f.opposite());
                if (p != null) return p;
            }
            return null;
        }
        if (info.kind().shape != Shape.DEVICE || face == null) return null;
        PhaseFace best = choice(pos, face);
        for (BlockPos o : info.cells()) if (best == null) best = choice(cell(origin, o), face);
        return best;
    }

    private PhaseFace choice(BlockPos cell, Face face) {
        int all = phases(cell, face), cable = all == 0 ? 0 : touching(cell, face);
        return cable > 0 && cable < all ? new PhaseFace(cell, face, all, cable) : null;
    }

    private static boolean cable(Conductor c) {
        return c != Conductor.WATER && c != Conductor.WIRE;
    }

    // ------------------------------------------------------------------ cuts

    /** One joint between a chain block and a neighbour, as seen from the chain block. */
    public record Joint(BlockPos pos, Face face) {
    }

    /** The joint through face `face` of `pos` if two blocks of ours would connect there, cut or not; else null. */
    public Joint joint(BlockPos pos, Face face) {
        if (joins(pos, face)) return new Joint(pos, face);
        BlockPos n = pos.offset(face);
        return joins(n, face.opposite()) ? new Joint(n, face.opposite()) : null;
    }

    public boolean cut(BlockPos pos, Face face) {
        Joint j = joint(pos, face);
        return j != null && (blocks.get(j.pos()).cut & j.face().bit) != 0;
    }

    /** Cuts the joint through a face, or joins it again; nothing happens where there is none. */
    public Change setCut(BlockPos pos, Face face, boolean cut) {
        Joint j = joint(pos, face);
        if (j == null || cut(pos, face) == cut) return EMPTY;
        BlockPos n = j.pos().offset(j.face());
        setCut(blocks.get(j.pos()), j.face(), cut);
        Block other = blocks.get(n);
        if (other != null && other.info.kind().shape == Shape.CHAIN) setCut(other, j.face().opposite(), cut);
        return apply(Map.of(), List.of(j.pos(), n));
    }

    private static void setCut(Block b, Face f, boolean cut) {
        b.cut = cut ? b.cut | f.bit : b.cut & ~f.bit;
        // the shape follows (see Shapes); until it is read again the joint counts as shown
        if (!cut) b.info = b.info.withConnections(b.info.connections() | f.bit);
    }

    /** A block is gone or another one now: nothing remembers cuts at its faces. */
    private void healAround(BlockPos origin, BlockView.Info info) {
        for (BlockPos o : info.cells())
            for (Face f : Face.values()) {
                Block n = blocks.get(cell(origin, o).offset(f));
                if (n != null) n.cut &= ~f.opposite().bit;
            }
    }

    // ------------------------------------------------------------------ shown shapes

    /** The faces on which chain block `pos` should show an arm: all it could join, but for the cut ones. */
    public int wanted(BlockPos pos) {
        Block b = blocks.get(pos);
        if (b == null || b.info.kind().shape != Shape.CHAIN) return 0;
        int bits = 0;
        for (Face f : Face.values()) if (joins(pos, f)) bits |= f.bit;
        return bits & ~b.cut;
    }

    /** The axis of a straight pipe, as its face towards the higher coordinate; null for every other block or shape. */
    private Face straight(BlockPos pos) {
        Block b = blocks.get(pos);
        if (b == null || b.info.kind() != ElementKind.PIPE) return null;
        int bits = wanted(pos);
        for (Face f : List.of(Face.EAST, Face.UP, Face.SOUTH)) if (bits == (f.bit | f.opposite().bit)) return f;
        return null;
    }

    /**
     * The ends of a straight pipe that carry a flange, as face bits; -1 if the block is no straight pipe. Every second
     * joint of a straight run has one, and every joint with anything but a straight pipe of the same block.
     */
    public int flanges(BlockPos pos) {
        Face high = straight(pos);
        if (high == null) return -1;
        int along = high == Face.EAST ? pos.x() : high == Face.UP ? pos.y() : pos.z(), bits = 0;
        for (Face f : List.of(high, high.opposite())) {
            BlockPos n = pos.offset(f);
            boolean even = ((f == high ? along : along - 1) & 1) == 0;
            if (even || straight(n) != high || !blocks.get(n).info.block().equals(blocks.get(pos).info.block())) bits |= f.bit;
        }
        return bits;
    }

    // ------------------------------------------------------------------ wires inside blocks

    /** Whether the wire or cable at `pos` lies inside another block. */
    public boolean embedded(BlockPos pos) {
        return embedded.contains(pos);
    }

    /** All wires and cables inside other blocks. */
    public Set<BlockPos> embedded() {
        return Collections.unmodifiableSet(embedded);
    }

    /** The known wire or cable at `pos` is inside a solid block from now on; it goes only by {@link #remove}. */
    public Change embed(BlockPos pos) {
        Block b = blocks.get(pos);
        if (b == null || b.info.kind() != ElementKind.WIRE && b.info.kind() != ElementKind.CABLE || !embedded.add(pos)) return EMPTY;
        return apply(Map.of(), List.of(pos));
    }

    /** The cell of the block a wall switch hangs on, or null if there is no wall switch at `pos`. */
    public BlockPos host(BlockPos pos) {
        Block b = blocks.get(pos);
        return b == null || b.info.kind() != ElementKind.WALL_SWITCH ? null : pos.offset(b.info.orientation().toWorld(Face.NORTH));
    }

    /** Whether a wall switch keeps the embedded wire at `pos` open. */
    public boolean open(BlockPos pos) {
        if (!embedded.contains(pos)) return false;
        for (Face f : Face.values()) {
            BlockPos n = pos.offset(f);
            if (pos.equals(host(n)) && !on(blocks.get(n).info)) return true;
        }
        return false;
    }

    private static boolean on(BlockView.Info info) {
        return info.look().equals("On");
    }

    // ------------------------------------------------------------------ regrouping

    /** Whether the block at `p` belongs to an element. */
    private boolean grouping(BlockPos p) {
        return blocks.get(p).info.kind() != ElementKind.WALL_SWITCH;
    }

    private Change apply(Map<BlockPos, BlockView.Info> next, List<BlockPos> also) {
        return apply(next, also, new HashSet<>());
    }

    /** Stores the new block infos and regroups around them and the positions `also`; `oldIds` are elements known to go. */
    private Change apply(Map<BlockPos, BlockView.Info> next, List<BlockPos> also, Set<Long> oldIds) {
        List<BlockPos> relook = new ArrayList<>();
        List<BlockPos> dirty = store(next, oldIds, relook);
        dirty.addAll(also);
        for (BlockPos p : relook) refreshParams(blocks.get(p).element);
        if (dirty.isEmpty()) return EMPTY;

        // every element within two steps of a changed block may change: its blocks' connections did
        for (BlockPos d : dirty)
            for (int dx = -2; dx <= 2; dx++)
                for (int dy = -2; dy <= 2; dy++)
                    for (int dz = -2; dz <= 2; dz++) {
                        if (Math.abs(dx) + Math.abs(dy) + Math.abs(dz) > 2) continue;
                        Block b = solid(new BlockPos(d.x() + dx, d.y() + dy, d.z() + dz));
                        if (b != null && b.element != 0) oldIds.add(b.element);
                    }

        Deque<BlockPos> todo = new ArrayDeque<>();
        Set<BlockPos> queued = new HashSet<>();
        for (long id : oldIds) enqueue(id, todo, queued);
        for (BlockPos d : dirty) if (blocks.containsKey(d) && queued.add(d)) todo.add(d);

        List<Group> groups = new ArrayList<>();
        Set<BlockPos> grouped = new HashSet<>();
        while (!todo.isEmpty()) {
            BlockPos p = todo.poll();
            if (grouped.contains(p) || !grouping(p)) continue;
            Group g = group(p);
            groups.add(g);
            for (BlockPos q : g.blocks()) {
                grouped.add(q);
                Block b = blocks.get(q);
                if (b == null) continue; // another cell of a device
                long id = b.element;
                // a group reaching into an element we did not plan to touch: regroup that one too
                if (id != 0 && oldIds.add(id)) enqueue(id, todo, queued);
            }
        }
        return commit(oldIds, groups, false);
    }

    /**
     * Writes new block infos (null = gone); returns the positions whose grouping may change (all cells
     * of a device, old and new) and adds those whose look alone changed to `relook`.
     */
    private List<BlockPos> store(Map<BlockPos, BlockView.Info> next, Set<Long> oldIds, List<BlockPos> relook) {
        List<BlockPos> dirty = new ArrayList<>();
        for (Map.Entry<BlockPos, BlockView.Info> e : next.entrySet()) {
            BlockPos p = e.getKey();
            Block b = blocks.get(p);
            if (e.getValue() == null) {
                if (b == null || embedded.contains(p)) continue;
                if (b.element != 0) oldIds.add(b.element);
                unhang(lines(p), oldIds, dirty);
                healAround(p, b.info);
                BlockPos host = host(p);
                if (host != null) dirty.add(host);
                blocks.remove(p);
                unindex(p);
                uncover(p, b.info, dirty);
                continue;
            }
            BlockView.Info info = normalize(e.getValue());
            if (embedded.remove(p)) dirty.add(p);
            boolean changed = b == null || !b.info.equals(info);
            if (b != null && b.info.kind() != info.kind()) {
                healAround(p, b.info);
                b.cut = 0;
            }
            if (b == null) {
                blocks.put(p, new Block(info));
                index(p);
                cover(p, info, dirty);
            } else {
                if (!sameBlock(b.info, info)) {
                    if (hung.containsKey(p) && (info.kind() != ElementKind.POLE || PortLayout.phases(info.kind(), info.params()) != b.phases()))
                        unhang(lines(p), oldIds, dirty);
                    uncover(p, b.info, dirty);
                    cover(p, info, dirty);
                } else if (!b.info.look().equals(info.look())) relook.add(p);
                if (changed && host(p) != null) dirty.add(host(p));
                b.set(info);
                if (b.element != 0 && !grouping(p)) {
                    oldIds.add(b.element);
                    b.element = 0;
                }
            }
            if (changed && host(p) != null) dirty.add(host(p));
        }
        return dirty;
    }

    /** Claims the cells of the block at `origin`. */
    private void cover(BlockPos origin, BlockView.Info info, List<BlockPos> dirty) {
        for (BlockPos o : info.cells()) {
            BlockPos c = cell(origin, o);
            if (!c.equals(origin)) filler.put(c, origin);
            dirty.add(c);
        }
    }

    private void uncover(BlockPos origin, BlockView.Info info, List<BlockPos> dirty) {
        for (BlockPos o : info.cells()) {
            BlockPos c = cell(origin, o);
            filler.remove(c, origin);
            dirty.add(c);
        }
    }

    private static BlockPos cell(BlockPos origin, BlockPos offset) {
        return new BlockPos(origin.x() + offset.x(), origin.y() + offset.y(), origin.z() + offset.z());
    }

    private void enqueue(long id, Deque<BlockPos> todo, Set<BlockPos> queued) {
        Element e = elements.get(id);
        if (e == null) return;
        for (BlockPos p : e.spec().blocks()) if (blocks.containsKey(p) && queued.add(p)) todo.add(p);
    }

    private Change commit(Set<Long> oldIds, List<Group> groups, boolean relinkAll) {
        groups.sort(Comparator.comparing(Group::first));
        Map<List<BlockPos>, Long> oldByBlocks = new HashMap<>();
        for (long id : oldIds) {
            Element e = elements.get(id);
            if (e != null) oldByBlocks.put(e.spec().blocks(), id);
        }
        Set<Long> kept = new HashSet<>();
        List<Long> resealed = new ArrayList<>();
        List<Group> fresh = new ArrayList<>();
        for (Group g : groups) {
            Long id = oldByBlocks.get(g.blocks());
            Element old = id == null ? null : elements.get(id);
            if (old == null || !same(old, g)) {
                fresh.add(g);
                continue;
            }
            // the engine cannot tell a sealed end from an unlinked one: only our links change
            kept.add(id);
            boolean reseal = !Arrays.equals(old.sealed(), g.sealed());
            if (reseal || !old.spec().params().equals(g.params())) {
                paramEdits(id, old.spec().params(), g.params());
                ElementSpec spec = new ElementSpec(id, g.kind(), g.params(), old.spec().blocks(), old.spec().ports());
                elements.put(id, new Element(spec, g.sealed(), g.base(), g.lineFrom()));
                for (PortSpec p : spec.ports().subList(0, g.lineFrom())) ports.put(key(p), new PortRef(id, p.index(), g.sealed()[p.index()]));
            }
            if (reseal) resealed.add(id);
        }

        TreeSet<Line> changed = new TreeSet<>();
        for (Group g : groups)
            for (Line l : hung.getOrDefault(g.first(), new TreeSet<>())) {
                long id = lines.get(l);
                if (id == 0) changed.add(l);
                else if (elements.get(id).spec().equals(lineSpec(id, l))) kept.add(id);
                else {
                    changed.add(l);
                    oldIds.add(id);
                }
            }

        List<Long> removed = new ArrayList<>();
        for (long id : oldIds) if (!kept.contains(id) && elements.containsKey(id)) removed.add(id);
        Collections.sort(removed);
        for (long id : removed) drop(id);

        List<ElementSpec> added = new ArrayList<>();
        for (Group g : fresh) {
            long id = nextId++;
            ElementSpec spec = new ElementSpec(id, g.kind(), g.params(), g.blocks(), g.ports());
            elements.put(id, new Element(spec, g.sealed(), g.base(), g.lineFrom()));
            for (PortSpec p : g.ports().subList(0, g.lineFrom())) ports.put(key(p), new PortRef(id, p.index(), g.sealed()[p.index()]));
            for (BlockPos p : g.blocks()) {
                Block b = blocks.get(p);
                if (b != null) b.element = id;
            }
            added.add(spec);
        }
        for (Line l : changed) {
            long id = nextId++;
            ElementSpec spec = lineSpec(id, l);
            elements.put(id, new Element(spec, new boolean[spec.ports().size()], spec.params(), 0));
            lines.put(l, id);
            added.add(spec);
        }

        List<Long> scope = new ArrayList<>();
        if (relinkAll) scope.addAll(elements.keySet());
        else {
            for (ElementSpec s : added) scope.add(s.id());
            scope.addAll(resealed);
        }
        List<Link> linksRemoved = new ArrayList<>(), linksAdded = new ArrayList<>();
        relink(scope, linksRemoved, linksAdded);
        return new Change(List.copyOf(removed), List.copyOf(added), List.copyOf(linksRemoved), List.copyOf(linksAdded));
    }

    private static boolean same(Element old, Group g) {
        return old.spec().kind() == g.kind() && old.spec().blocks().equals(g.blocks())
                && old.spec().ports().equals(g.ports()) && old.base().equals(g.base());
    }

    /** A device's look changed: its cycled parameter follows silently (the engine got a SetParam). */
    private void refreshParams(long id) {
        Element e = elements.get(id);
        if (e == null || e.spec().kind().lookParam == null) return;
        // a device's blocks start with its origin
        Map<String, Double> params = withLook(e.spec().kind(), e.base(), blocks.get(e.spec().blocks().get(0)));
        if (params.equals(e.spec().params())) return;
        paramEdits(id, e.spec().params(), params);
        ElementSpec s = e.spec();
        elements.put(id, new Element(new ElementSpec(id, s.kind(), params, s.blocks(), s.ports()), e.sealed(), e.base(), e.lineFrom()));
    }

    private void paramEdits(long id, Map<String, Double> old, Map<String, Double> now) {
        for (Map.Entry<String, Double> e : now.entrySet())
            if (!e.getValue().equals(old.get(e.getKey()))) paramEdits.add(new GridEdit.SetParam(id, e.getKey(), e.getValue()));
    }

    /**
     * The parameter changes of kept elements since the last call (a device's cycled look), which a
     * {@link Change} cannot carry: send them after the change.
     */
    public List<GridEdit.SetParam> takeParamEdits() {
        if (paramEdits.isEmpty()) return List.of();
        List<GridEdit.SetParam> out = List.copyOf(paramEdits);
        paramEdits.clear();
        return out;
    }

    private static Map<String, Double> withLook(ElementKind kind, Map<String, Double> base, Block block) {
        String look = block.info.look();
        if (kind.lookParam == null || !("default".equals(look) || kind.looks.contains(look))) return base;
        TreeMap<String, Double> out = new TreeMap<>(base);
        // an instrument's range is its look, and beside it the player sets something else
        boolean apart = kind == ElementKind.INSTRUMENT;
        out.put(kind.lookParam, Double.isNaN(block.setting) || apart ? kind.lookValue(look) : block.setting);
        if (apart && !Double.isNaN(block.setting)) out.put("set", block.setting);
        return Collections.unmodifiableMap(out);
    }

    private static PortKey key(PortSpec p) {
        return new PortKey(p.block(), p.face(), p.conductor());
    }

    private void drop(long id) {
        Element e = elements.remove(id);
        for (PortSpec p : e.spec().ports().subList(0, e.lineFrom())) ports.remove(key(p));
        Set<Link> mine = links.remove(id);
        if (mine == null) return;
        for (Link l : mine) {
            long other = l.a() == id ? l.b() : l.a();
            Set<Link> theirs = links.get(other);
            if (theirs != null) theirs.remove(l);
            linkCount--;
        }
    }

    /** Recomputes the links of the elements in `scope` and applies the difference. */
    private void relink(Collection<Long> scope, List<Link> removedOut, List<Link> addedOut) {
        Set<Link> want = new HashSet<>(), have = new HashSet<>();
        for (long id : scope) {
            Element e = elements.get(id);
            have.addAll(links.getOrDefault(id, Set.of()));
            if (e.spec().kind() == ElementKind.LINE) {
                BlockPos pole = originOf(e.spec().ports().get(0).block());
                for (Line l : hung.get(pole)) if (lines.get(l) == id) lineLinks(l, true, true, want);
            } else if (e.lineFrom() < e.spec().ports().size()) {
                BlockPos pole = e.spec().blocks().get(0);
                for (Line l : hung.get(pole)) lineLinks(l, pole.equals(l.a()), pole.equals(l.b()), want);
            }
            for (PortSpec p : e.spec().ports().subList(0, e.lineFrom())) {
                if (e.sealed()[p.index()]) continue;
                PortRef q = ports.get(new PortKey(p.block().offset(p.face()), p.face().opposite(), p.conductor()));
                if (q == null || q.sealed() || q.element() == id) continue;
                want.add(link(id, p.index(), q.element(), q.index()));
            }
        }
        for (Link l : have) if (!want.contains(l)) removedOut.add(l);
        for (Link l : want) if (!have.contains(l)) addedOut.add(l);
        removedOut.sort(LINK_ORDER);
        addedOut.sort(LINK_ORDER);
        for (Link l : removedOut) {
            links.get(l.a()).remove(l);
            links.get(l.b()).remove(l);
            linkCount--;
        }
        for (Link l : addedOut) addLink(l);
    }

    /** The links of a line at its first and second pole. */
    private void lineLinks(Line l, boolean first, boolean second, Set<Link> out) {
        int n = l.phases() + 1;
        for (int end = first ? 0 : 1; end < (second ? 2 : 1); end++) {
            BlockPos pole = end == 0 ? l.a() : l.b();
            Element e = elements.get(blocks.get(pole).element);
            int from = e.lineFrom() + n * hung.get(pole).headSet(l).size();
            for (int i = 0; i < n; i++) out.add(link(e.spec().id(), from + i, lines.get(l), end * n + i));
        }
    }

    private void addLink(Link l) {
        links.computeIfAbsent(l.a(), k -> new HashSet<>()).add(l);
        links.computeIfAbsent(l.b(), k -> new HashSet<>()).add(l);
        linkCount++;
    }

    private static Link link(long a, int pa, long b, int pb) {
        return a < b ? new Link(a, pa, b, pb) : new Link(b, pb, a, pa);
    }

    // ------------------------------------------------------------------ grouping rules

    private Group group(BlockPos p) {
        BlockView.Info info = blocks.get(p).info;
        ElementKind kind = info.kind();
        return switch (kind.shape) {
            case DEVICE -> device(p, info);
            case REGION -> region(p, info);
            case CHAIN -> degree(p) >= 3 ? junction(p, kind) : chain(p);
        };
    }

    /** A direction or cell offset of the world in the local frame of a block turned by `o`. */
    private static BlockPos local(Orientation o, BlockPos v) {
        if (v.x() == 0 && v.y() == 0 && v.z() == 0) return v;
        Face x = o.toWorld(Face.EAST), y = o.toWorld(Face.UP), z = o.toWorld(Face.SOUTH);
        return new BlockPos(v.x() * x.dx + v.y() * x.dy + v.z() * x.dz, v.x() * y.dx + v.y() * y.dy + v.z() * y.dz,
                v.x() * z.dx + v.y() * z.dy + v.z() * z.dz);
    }

    /** The ports of the device covering cell `c` that open to world face `f` there; empty for other blocks. */
    private List<PortLayout.LocalPort> facing(BlockPos c, Face f) {
        BlockPos origin = originOf(c);
        Block b = origin == null ? null : blocks.get(origin);
        if (b == null || b.info.kind().shape != Shape.DEVICE) return List.of();
        return facing(b, origin, c, f);
    }

    private static List<PortLayout.LocalPort> facing(Block b, BlockPos origin, BlockPos c, Face f) {
        List<PortLayout.LocalPort> out = new ArrayList<>();
        Face lf = b.info.orientation().toLocal(f);
        BlockPos at = null;
        for (PortLayout.LocalPort lp : PortLayout.of(b.info.kind(), b.info.params())) {
            if (lp.face() != lf) continue;
            if (at == null) at = local(b.info.orientation(), new BlockPos(c.x() - origin.x(), c.y() - origin.y(), c.z() - origin.z()));
            if (PortLayout.has(b.info.kind(), b.info.params(), lp, at, b.low, b.high)) out.add(lp);
        }
        return out;
    }

    /** The ports of a device cell on world face `f`, its cable conductors fitted to the cable that touches it. */
    private List<PortLayout.LocalPort> fitted(Block b, BlockPos origin, BlockPos c, Face f) {
        List<PortLayout.LocalPort> all = facing(b, origin, c, f), out = new ArrayList<>(), cables = new ArrayList<>();
        for (PortLayout.LocalPort lp : all) (cable(lp.conductor()) ? cables : out).add(lp);
        if (cables.size() <= 2) return all;
        out.addAll(PortLayout.adapt(cables, touching(c, f), b.phaseOn(b.info.orientation().toLocal(f))));
        return out;
    }

    private Group device(BlockPos p, BlockView.Info info) {
        Block block = blocks.get(p);
        List<BlockPos> cells = new ArrayList<>();
        for (BlockPos o : info.cells()) cells.add(cell(p, o));
        Set<BlockPos> own = new HashSet<>(cells);
        boolean everyCell = PortLayout.everyCell(info.kind());
        List<Draft> drafts = new ArrayList<>();
        Map<Face, Map<BlockPos, List<PortLayout.LocalPort>>> offered = new HashMap<>();
        for (PortLayout.LocalPort lp : PortLayout.of(info.kind(), info.params())) {
            Face f = info.orientation().toWorld(lp.face());
            for (BlockPos c : cells) {
                BlockPos n = c.offset(f);
                if (own.contains(n) || (everyCell && !waterPortFacing(n, f.opposite()))) continue;
                for (PortLayout.LocalPort q : offered.computeIfAbsent(f, k -> new HashMap<>()).computeIfAbsent(c, k -> fitted(block, p, k, f)))
                    if (q.conductor() == lp.conductor()) drafts.add(new Draft(q.conductor(), c, f, q.role(), false));
            }
        }
        int lineFrom = drafts.size();
        for (Line l : hung.getOrDefault(p, new TreeSet<>())) {
            int phase = 0;
            for (Conductor c : PortLayout.conductors(l.phases()))
                drafts.add(new Draft(c, top(p), Face.UP, c == Conductor.CABLE_B ? "N" : "L" + ++phase, false));
        }
        Map<String, Double> params = new TreeMap<>(info.params());
        for (Face f : Face.values()) if (block.phase[f.ordinal()] > 0) params.put(PortLayout.phaseParam(f), (double) block.phase[f.ordinal()]);
        // origin first; the volume of a vat follows from its cells, other devices are their origin
        List<BlockPos> members = new ArrayList<>();
        members.add(p);
        if (everyCell) for (BlockPos c : cells) if (!c.equals(p)) members.add(c);
        return build(info.kind(), p, members, drafts, params, lineFrom);
    }

    private Group region(BlockPos start, BlockView.Info info) {
        ElementKind kind = info.kind();
        Set<BlockPos> region = new HashSet<>();
        Deque<BlockPos> todo = new ArrayDeque<>();
        region.add(start);
        todo.add(start);
        while (!todo.isEmpty()) {
            BlockPos q = todo.poll();
            for (Face f : Face.values()) {
                BlockPos n = q.offset(f);
                Block b = blocks.get(n);
                if (b != null && sameMaterial(b.info, info) && region.add(n)) todo.add(n);
            }
        }
        List<BlockPos> sorted = new ArrayList<>(region);
        Collections.sort(sorted);
        List<Draft> drafts = new ArrayList<>();
        for (BlockPos t : sorted)
            for (Face f : Face.values()) {
                BlockPos n = t.offset(f);
                if (!region.contains(n) && waterPortFacing(n, f.opposite()))
                    drafts.add(new Draft(Conductor.WATER, t, f, "", false));
            }
        return build(kind, sorted, drafts);
    }

    /** Same kind of block and same parameters: chain and tank blocks merge only then. */
    private static boolean sameMaterial(BlockView.Info a, BlockView.Info b) {
        return a.kind() == b.kind() && a.params().equals(b.params());
    }

    /** Whether cell `n` has an open water port on its outside face `face` (tanks and vats: wherever one is asked for). */
    private boolean waterPortFacing(BlockPos n, Face face) {
        Block b = solid(n);
        if (b == null) return false;
        BlockView.Info info = b.info;
        return switch (info.kind().shape) {
            case CHAIN -> info.kind() == ElementKind.PIPE && connects(n, face);
            case DEVICE -> {
                for (PortLayout.LocalPort lp : facing(n, face)) if (lp.conductor() == Conductor.WATER) yield true;
                yield false;
            }
            case REGION -> true;
        };
    }

    private Group junction(BlockPos p, ElementKind kind) {
        List<Draft> drafts = new ArrayList<>();
        for (Face f : Face.values()) if (connects(p, f)) end(drafts, kind, p, f, false);
        return build(junctionOf(kind), List.of(p), drafts);
    }

    private Group chain(BlockPos start) {
        ElementKind kind = blocks.get(start).info.kind();
        Set<BlockPos> comp = new HashSet<>();
        Deque<BlockPos> todo = new ArrayDeque<>();
        comp.add(start);
        todo.add(start);
        while (!todo.isEmpty()) {
            BlockPos q = todo.poll();
            for (Face f : Face.values()) {
                if (!joinable(q, f)) continue;
                BlockPos n = q.offset(f);
                if (comp.add(n)) todo.add(n);
            }
        }

        // order as a path from its smaller end; a ring starts at its smallest block
        BlockPos first = null;
        for (BlockPos q : comp) {
            int joins = 0;
            for (Face f : Face.values()) if (joinable(q, f)) joins++;
            if (joins < 2 && (first == null || q.compareTo(first) < 0)) first = q;
        }
        boolean ring = first == null;
        if (ring) first = Collections.min(comp);
        List<BlockPos> seq = new ArrayList<>();
        Set<BlockPos> seen = new HashSet<>();
        for (BlockPos cur = first; cur != null; ) {
            seq.add(cur);
            seen.add(cur);
            BlockPos next = null;
            for (Face f : Face.values()) {
                if (!joinable(cur, f)) continue;
                BlockPos n = cur.offset(f);
                if (!seen.contains(n)) {
                    next = n;
                    break;
                }
            }
            cur = next;
        }

        List<Draft> drafts = new ArrayList<>();
        if (ring) {
            BlockPos b = seq.get(0);
            int n = 0;
            for (Face f : Face.values()) {
                if (connects(b, f)) continue;
                end(drafts, kind, b, f, true);
                if (++n == 2) break;
            }
        } else if (seq.size() == 1) {
            BlockPos b = seq.get(0);
            List<Face> out = new ArrayList<>();
            for (Face f : Face.values()) if (connects(b, f)) out.add(f);
            if (out.size() == 2) {
                end(drafts, kind, b, out.get(0), false);
                end(drafts, kind, b, out.get(1), false);
            } else if (out.size() == 1) {
                // in face order, so that the ports stay put when the connection comes or goes
                Face f = out.get(0), g = f.opposite();
                end(drafts, kind, b, f.ordinal() < g.ordinal() ? f : g, f.ordinal() > g.ordinal());
                end(drafts, kind, b, f.ordinal() < g.ordinal() ? g : f, f.ordinal() < g.ordinal());
            } else {
                end(drafts, kind, b, Face.WEST, true);
                end(drafts, kind, b, Face.EAST, true);
            }
        } else {
            chainEnd(drafts, kind, seq.get(0), seq.get(1));
            chainEnd(drafts, kind, seq.get(seq.size() - 1), seq.get(seq.size() - 2));
        }
        return build(classOf(start), seq, drafts);
    }

    private void chainEnd(List<Draft> drafts, ElementKind kind, BlockPos b, BlockPos inner) {
        Face in = Face.of(inner.x() - b.x(), inner.y() - b.y(), inner.z() - b.z());
        for (Face f : Face.values())
            if (f != in && connects(b, f)) {
                end(drafts, kind, b, f, false);
                return;
            }
        end(drafts, kind, b, in.opposite(), true);
    }

    private void end(List<Draft> drafts, ElementKind kind, BlockPos b, Face f, boolean sealed) {
        switch (kind) {
            case PIPE -> drafts.add(new Draft(Conductor.WATER, b, f, "", sealed));
            case CABLE -> {
                for (Conductor c : PortLayout.conductors(blocks.get(b).phases()))
                    drafts.add(new Draft(c, b, f, switch (c) {
                        case CABLE_A -> "a";
                        case CABLE_L2 -> "l2";
                        case CABLE_L3 -> "l3";
                        default -> "b";
                    }, sealed));
            }
            default -> drafts.add(new Draft(Conductor.WIRE, b, f, "", sealed));
        }
    }

    private Group build(ElementKind kind, List<BlockPos> members, List<Draft> drafts) {
        BlockPos first = Collections.min(members);
        return build(kind, first, members, drafts, blocks.get(first).info.params(), drafts.size());
    }

    /** An element with the look of the block at `first`; its ports from `lineFrom` on belong to lines. */
    private Group build(ElementKind kind, BlockPos first, List<BlockPos> members, List<Draft> drafts, Map<String, Double> own, int lineFrom) {
        List<PortSpec> specs = new ArrayList<>(drafts.size());
        boolean[] sealed = new boolean[drafts.size()];
        for (int i = 0; i < drafts.size(); i++) {
            Draft d = drafts.get(i);
            double elevation = d.conductor() == Conductor.WATER ? d.face().elevation(d.block().y()) : Double.NaN;
            specs.add(new PortSpec(i, d.conductor(), d.block(), d.face(), elevation, d.role()));
            sealed[i] = d.sealed();
        }
        Map<String, Double> base = Collections.unmodifiableMap(new TreeMap<>(own));
        Map<String, Double> params = withLook(kind, base, blocks.get(first));
        return new Group(kind, List.copyOf(members), List.copyOf(specs), sealed, base, params, first, lineFrom);
    }

    /** Whether chain block `p` connects through face `f` (see the class comment). */
    private boolean connects(BlockPos p, Face f) {
        BlockPos q = p.offset(f);
        if (!joins(p, f) || (blocks.get(p).cut & f.bit) != 0 || open(p) || open(q)) return false;
        Block n = blocks.get(q);
        boolean chain = n != null && n.info.kind().shape == Shape.CHAIN;
        // the shape of a block that cannot see an embedded neighbour may lack that arm
        if (embedded.contains(p) || embedded.contains(q)) return true;
        return (blocks.get(p).info.connections() & f.bit) != 0 && (!chain || (n.info.connections() & f.opposite().bit) != 0);
    }

    /** Whether chain block `p` could connect through face `f`: something answers there. Shapes and cuts do not matter. */
    private boolean joins(BlockPos p, Face f) {
        Block b = blocks.get(p);
        if (b == null || b.info.kind().shape != Shape.CHAIN) return false;
        Block n = solid(p.offset(f));
        if (n == null) return false;
        ElementKind mine = b.info.kind(), theirs = n.info.kind();
        return switch (theirs.shape) {
            case CHAIN -> theirs == mine && b.phases() == n.phases() && view.joins(b.info, n.info);
            case REGION -> mine == ElementKind.PIPE && theirs == ElementKind.TANK;
            case DEVICE -> {
                for (PortLayout.LocalPort lp : facing(p.offset(f), f.opposite())) if (carries(b, lp.conductor())) yield true;
                yield false;
            }
        };
    }

    private int degree(BlockPos p) {
        int n = 0;
        for (Face f : Face.values()) if (connects(p, f)) n++;
        return n;
    }

    /** The element kind of a chain block with at most two connections. */
    private ElementKind classOf(BlockPos p) {
        ElementKind kind = blocks.get(p).info.kind();
        if (kind != ElementKind.PIPE) return kind;
        for (Face f : Face.values()) if (f.vertical() && connects(p, f)) return ElementKind.PIPE_COLUMN;
        return ElementKind.PIPE;
    }

    private boolean joinable(BlockPos p, Face f) {
        if (!connects(p, f)) return false;
        BlockPos n = p.offset(f);
        Block nb = solid(n);
        Block b = blocks.get(p);
        if (!sameMaterial(nb.info, b.info) || b.ruptured() || degree(p) > 2 || degree(n) > 2) return false;
        ElementKind c = classOf(p);
        return c == classOf(n) && (c != ElementKind.PIPE_COLUMN || f.vertical());
    }

    private static boolean carries(Block chain, Conductor c) {
        return switch (chain.info.kind()) {
            case PIPE -> c == Conductor.WATER;
            case CABLE -> PortLayout.conductors(chain.phases()).contains(c);
            default -> c == Conductor.WIRE;
        };
    }

    private static ElementKind junctionOf(ElementKind kind) {
        return switch (kind) {
            case PIPE -> ElementKind.PIPE_JUNCTION;
            case CABLE -> ElementKind.CABLE_JUNCTION;
            default -> ElementKind.WIRE_JUNCTION;
        };
    }

    /** The kind a block of the given kind is read as: derived chain kinds fold back to their block's kind. */
    public static ElementKind blockKind(ElementKind kind) {
        return switch (kind) {
            case PIPE_COLUMN, PIPE_JUNCTION -> ElementKind.PIPE;
            case WIRE_JUNCTION -> ElementKind.WIRE;
            case CABLE_JUNCTION -> ElementKind.CABLE;
            default -> kind;
        };
    }

    private static BlockView.Info normalize(BlockView.Info in) {
        ElementKind k = blockKind(in.kind());
        return switch (k.shape) {
            case CHAIN -> new BlockView.Info(k, in.params(), in.connections() & 63, Orientation.NONE, in.look(), null, in.block());
            case REGION -> new BlockView.Info(k, in.params(), 0, Orientation.NONE, in.look(), null, in.block());
            case DEVICE -> new BlockView.Info(k, in.params(), 0, in.orientation(), in.look(),
                    new ArrayList<>(new TreeSet<>(in.cells())), in.block());
        };
    }

    /** Equal for the grouping; the look alone changes nothing. */
    private static boolean sameBlock(BlockView.Info a, BlockView.Info b) {
        return a.kind() == b.kind() && a.params().equals(b.params()) && a.connections() == b.connections()
                && a.orientation().equals(b.orientation()) && a.cells().equals(b.cells())
                && (a.block().equals(b.block()) || a.block().isEmpty() || b.block().isEmpty());
    }

    // ------------------------------------------------------------------ section index

    private static long sectionKey(int sx, int sy, int sz) {
        return ((sx & 0x1FFFFFL) << 42) | ((sy & 0x1FFFFFL) << 21) | (sz & 0x1FFFFFL);
    }

    private static long sectionOf(BlockPos p) {
        return sectionKey(p.x() >> 5, p.y() >> 5, p.z() >> 5);
    }

    private void index(BlockPos p) {
        sections.computeIfAbsent(sectionOf(p), k -> new HashSet<>()).add(p);
    }

    private void unindex(BlockPos p) {
        long key = sectionOf(p);
        Set<BlockPos> s = sections.get(key);
        if (s == null) return;
        s.remove(p);
        if (s.isEmpty()) sections.remove(key);
    }

    // ------------------------------------------------------------------ serialization

    private static final int MAGIC = 0x48594752; // "HYGR"
    /** Version 2 added the cells of each block (1: only one-cell blocks), 3 the phases chosen on faces and the lines, 4 cuts, embedded wires and block ids. */
    private static final int VERSION = 5;

    /** The whole graph (blocks, elements, ports, links, id counter) for saving. */
    public byte[] write() {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
            out.writeLong(nextId);
            List<BlockPos> order = new ArrayList<>(blocks.keySet());
            Collections.sort(order);
            out.writeInt(order.size());
            for (BlockPos p : order) {
                Block b = blocks.get(p);
                writePos(out, p);
                out.writeUTF(b.info.kind().id);
                out.writeByte(b.info.connections());
                out.writeByte(b.info.orientation().index());
                out.writeUTF(b.info.look());
                writeParams(out, b.info.params());
                out.writeInt(b.info.cells().size());
                for (BlockPos c : b.info.cells()) writePos(out, c);
                for (int phase : b.phase) out.writeByte(phase);
                out.writeByte(b.cut);
                out.writeDouble(b.setting);
                out.writeBoolean(embedded.contains(p));
                out.writeUTF(b.info.block());
                out.writeLong(b.element);
            }
            List<ElementSpec> specs = elements();
            out.writeInt(specs.size());
            for (ElementSpec s : specs) {
                Element e = elements.get(s.id());
                out.writeLong(s.id());
                out.writeUTF(s.kind().id);
                writeParams(out, s.params());
                writeParams(out, e.base());
                out.writeInt(s.blocks().size());
                for (BlockPos p : s.blocks()) writePos(out, p);
                out.writeInt(s.ports().size());
                for (PortSpec p : s.ports()) {
                    out.writeByte(p.conductor().ordinal());
                    writePos(out, p.block());
                    out.writeByte(p.face().ordinal());
                    out.writeDouble(p.elevation());
                    out.writeUTF(p.role());
                    out.writeBoolean(e.sealed()[p.index()]);
                }
            }
            List<Link> all = links();
            out.writeInt(all.size());
            for (Link l : all) {
                out.writeLong(l.a());
                out.writeInt(l.portA());
                out.writeLong(l.b());
                out.writeInt(l.portB());
            }
            out.writeInt(lines.size());
            for (Map.Entry<Line, Long> e : lines.entrySet()) {
                writePos(out, e.getKey().a());
                writePos(out, e.getKey().b());
                out.writeByte(e.getKey().phases());
                out.writeLong(e.getValue());
            }
            out.flush();
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Reads a graph written by {@link #write()}, now or by an older version. */
    public static BlockGraph read(byte[] data, BlockView view) throws IOException {
        BlockGraph g = new BlockGraph(view);
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
        if (in.readInt() != MAGIC) throw new IOException("not a block graph");
        int version = in.readInt();
        if (version < 1 || version > VERSION) throw new IOException("unknown block graph version " + version);
        g.nextId = in.readLong();
        int nBlocks = in.readInt();
        for (int i = 0; i < nBlocks; i++) {
            BlockPos p = readPos(in);
            ElementKind kind = kind(in.readUTF());
            int connections = in.readUnsignedByte();
            Orientation o = Orientation.ofIndex(in.readUnsignedByte());
            String look = in.readUTF();
            Map<String, Double> params = readParams(in);
            List<BlockPos> cells = new ArrayList<>();
            if (version >= 2) for (int j = in.readInt(); j > 0; j--) cells.add(readPos(in));
            int[] phase = new int[6];
            if (version >= 3) for (int j = 0; j < 6; j++) phase[j] = in.readUnsignedByte();
            int cut = version >= 4 ? in.readUnsignedByte() : 0;
            double setting = version >= 5 ? in.readDouble() : Double.NaN;
            if (version >= 4 && in.readBoolean()) g.embedded.add(p);
            Block b = new Block(normalize(new BlockView.Info(kind, params, connections, o, look, cells, version >= 4 ? in.readUTF() : "")));
            System.arraycopy(phase, 0, b.phase, 0, 6);
            b.cut = cut;
            b.setting = setting;
            b.element = in.readLong();
            for (BlockPos c : b.info.cells()) if (!cell(p, c).equals(p)) g.filler.put(cell(p, c), p);
            g.blocks.put(p, b);
            g.index(p);
        }
        int nElements = in.readInt();
        Conductor[] conductors = Conductor.values();
        Face[] faces = Face.values();
        for (int i = 0; i < nElements; i++) {
            long id = in.readLong();
            ElementKind kind = kind(in.readUTF());
            Map<String, Double> params = Collections.unmodifiableMap(new TreeMap<>(readParams(in)));
            Map<String, Double> base = Collections.unmodifiableMap(new TreeMap<>(readParams(in)));
            int nb = in.readInt();
            List<BlockPos> members = new ArrayList<>(nb);
            for (int j = 0; j < nb; j++) members.add(readPos(in));
            int np = in.readInt();
            List<PortSpec> specs = new ArrayList<>(np);
            boolean[] sealed = new boolean[np];
            for (int j = 0; j < np; j++) {
                Conductor c = conductors[in.readUnsignedByte()];
                BlockPos block = readPos(in);
                Face face = faces[in.readUnsignedByte()];
                double elevation = in.readDouble();
                String role = in.readUTF();
                sealed[j] = in.readBoolean();
                specs.add(new PortSpec(j, c, block, face, elevation, role));
            }
            ElementSpec spec = new ElementSpec(id, kind, params, List.copyOf(members), List.copyOf(specs));
            g.elements.put(id, new Element(spec, sealed, base, np));
            if (id >= g.nextId) throw new IOException("element id " + id + " not below the counter " + g.nextId);
        }
        int nLinks = in.readInt();
        for (int i = 0; i < nLinks; i++) {
            Link l = new Link(in.readLong(), in.readInt(), in.readLong(), in.readInt());
            if (!g.elements.containsKey(l.a()) || !g.elements.containsKey(l.b())) throw new IOException("link to a missing element: " + l);
            g.addLink(l);
        }
        if (version >= 3)
            for (int i = in.readInt(); i > 0; i--) {
                Line l = new Line(readPos(in), readPos(in), in.readUnsignedByte());
                long id = in.readLong();
                if (!g.elements.containsKey(id)) throw new IOException("line without an element: " + l);
                g.lines.put(l, id);
                for (BlockPos o : List.of(l.a(), l.b())) {
                    if (!g.blocks.containsKey(o)) throw new IOException("line without a pole: " + l);
                    g.hung.computeIfAbsent(o, k -> new TreeSet<>()).add(l);
                    g.elements.computeIfPresent(g.blocks.get(o).element, (k, e) -> new Element(e.spec(), e.sealed(), e.base(), e.lineFrom() - l.phases() - 1));
                }
                g.elements.computeIfPresent(id, (k, e) -> new Element(e.spec(), e.sealed(), e.base(), 0));
            }
        for (Element e : g.elements.values())
            for (PortSpec p : e.spec().ports().subList(0, e.lineFrom()))
                g.ports.put(key(p), new PortRef(e.spec().id(), p.index(), e.sealed()[p.index()]));
        g.outdated = version < VERSION;
        for (Map.Entry<BlockPos, Block> e : g.blocks.entrySet())
            if (e.getValue().element != 0 && !g.elements.containsKey(e.getValue().element))
                throw new IOException("block " + e.getKey() + " in a missing element");
        return g;
    }

    private static ElementKind kind(String id) throws IOException {
        try {
            return ElementKind.fromId(id);
        } catch (IllegalArgumentException e) {
            throw new IOException(e.getMessage());
        }
    }

    private static void writePos(DataOutputStream out, BlockPos p) throws IOException {
        out.writeInt(p.x());
        out.writeInt(p.y());
        out.writeInt(p.z());
    }

    private static BlockPos readPos(DataInputStream in) throws IOException {
        return new BlockPos(in.readInt(), in.readInt(), in.readInt());
    }

    private static void writeParams(DataOutputStream out, Map<String, Double> params) throws IOException {
        Map<String, Double> sorted = new TreeMap<>(params);
        out.writeInt(sorted.size());
        for (Map.Entry<String, Double> e : sorted.entrySet()) {
            out.writeUTF(e.getKey());
            out.writeDouble(e.getValue());
        }
    }

    private static Map<String, Double> readParams(DataInputStream in) throws IOException {
        int n = in.readInt();
        Map<String, Double> out = new TreeMap<>();
        for (int i = 0; i < n; i++) out.put(in.readUTF(), in.readDouble());
        return out;
    }
}
