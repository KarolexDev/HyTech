package com.karolex.hydrodynamics.grid.world;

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

import com.karolex.hydrodynamics.grid.api.BlockPos;
import com.karolex.hydrodynamics.grid.api.Conductor;
import com.karolex.hydrodynamics.grid.api.ElementKind;
import com.karolex.hydrodynamics.grid.api.ElementKind.Shape;
import com.karolex.hydrodynamics.grid.api.ElementSpec;
import com.karolex.hydrodynamics.grid.api.Face;
import com.karolex.hydrodynamics.grid.api.GridEdit;
import com.karolex.hydrodynamics.grid.api.GridEdit.Change;
import com.karolex.hydrodynamics.grid.api.Link;
import com.karolex.hydrodynamics.grid.api.PortSpec;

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
 * ports on; vats and reservoirs, like tanks, only where a water port or pipe faces them.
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

    private static final class Block {
        BlockView.Info info;
        long element;

        Block(BlockView.Info info) {
            this.info = info;
        }
    }

    private record Element(ElementSpec spec, boolean[] sealed, Map<String, Double> base) {
    }

    private record PortKey(BlockPos block, Face face, Conductor conductor) {
    }

    private record PortRef(long element, int index, boolean sealed) {
    }

    private record Draft(Conductor conductor, BlockPos block, Face face, String role, boolean sealed) {
    }

    /** A regrouped element before it gets an id. */
    private record Group(ElementKind kind, List<BlockPos> blocks, List<PortSpec> ports, boolean[] sealed,
                         Map<String, Double> base, Map<String, Double> params, BlockPos first) {
    }

    private final BlockView view;
    private final Map<BlockPos, Block> blocks = new HashMap<>();
    /** The cells of multi-cell devices other than their origins, with the origin. */
    private final Map<BlockPos, BlockPos> filler = new HashMap<>();
    private final Map<Long, Element> elements = new HashMap<>();
    private final Map<PortKey, PortRef> ports = new HashMap<>();
    private final Map<Long, Set<Link>> links = new HashMap<>();
    private final Map<Long, Set<BlockPos>> sections = new HashMap<>();
    private final List<GridEdit.SetParam> paramEdits = new ArrayList<>();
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
        return apply(next);
    }

    /** Forgets a block that was broken, whatever the view says. */
    public Change remove(BlockPos pos) {
        Map<BlockPos, BlockView.Info> next = new HashMap<>();
        next.put(pos, null);
        return apply(next);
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
        return apply(next);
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
        List<Group> groups = new ArrayList<>();
        Set<BlockPos> grouped = new HashSet<>();
        List<BlockPos> all = new ArrayList<>(blocks.keySet());
        Collections.sort(all);
        for (BlockPos p : all) {
            if (grouped.contains(p)) continue;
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

    // ------------------------------------------------------------------ regrouping

    private Change apply(Map<BlockPos, BlockView.Info> next) {
        Set<Long> oldIds = new HashSet<>();
        List<BlockPos> relook = new ArrayList<>();
        List<BlockPos> dirty = store(next, oldIds, relook);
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
            if (grouped.contains(p)) continue;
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
                if (b == null) continue;
                if (b.element != 0) oldIds.add(b.element);
                blocks.remove(p);
                unindex(p);
                uncover(p, b.info, dirty);
                continue;
            }
            BlockView.Info info = normalize(e.getValue());
            if (b == null) {
                blocks.put(p, new Block(info));
                index(p);
                cover(p, info, dirty);
            } else {
                if (!sameBlock(b.info, info)) {
                    uncover(p, b.info, dirty);
                    cover(p, info, dirty);
                } else if (!b.info.look().equals(info.look())) relook.add(p);
                b.info = info;
            }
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
                elements.put(id, new Element(spec, g.sealed(), g.base()));
                for (PortSpec p : spec.ports()) ports.put(key(p), new PortRef(id, p.index(), g.sealed()[p.index()]));
            }
            if (reseal) resealed.add(id);
        }

        List<Long> removed = new ArrayList<>();
        for (long id : oldIds) if (!kept.contains(id) && elements.containsKey(id)) removed.add(id);
        Collections.sort(removed);
        for (long id : removed) drop(id);

        List<ElementSpec> added = new ArrayList<>();
        for (Group g : fresh) {
            long id = nextId++;
            ElementSpec spec = new ElementSpec(id, g.kind(), g.params(), g.blocks(), g.ports());
            elements.put(id, new Element(spec, g.sealed(), g.base()));
            for (PortSpec p : g.ports()) ports.put(key(p), new PortRef(id, p.index(), g.sealed()[p.index()]));
            for (BlockPos p : g.blocks()) {
                Block b = blocks.get(p);
                if (b != null) b.element = id;
            }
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
        Map<String, Double> params = withLook(e.spec().kind(), e.base(), blocks.get(e.spec().blocks().get(0)).info.look());
        if (params.equals(e.spec().params())) return;
        paramEdits(id, e.spec().params(), params);
        ElementSpec s = e.spec();
        elements.put(id, new Element(new ElementSpec(id, s.kind(), params, s.blocks(), s.ports()), e.sealed(), e.base()));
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

    private static Map<String, Double> withLook(ElementKind kind, Map<String, Double> base, String look) {
        if (kind.lookParam == null || !("default".equals(look) || kind.looks.contains(look))) return base;
        TreeMap<String, Double> out = new TreeMap<>(base);
        out.put(kind.lookParam, kind.lookValue(look));
        return Collections.unmodifiableMap(out);
    }

    private static PortKey key(PortSpec p) {
        return new PortKey(p.block(), p.face(), p.conductor());
    }

    private void drop(long id) {
        Element e = elements.remove(id);
        for (PortSpec p : e.spec().ports()) ports.remove(key(p));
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
            for (PortSpec p : e.spec().ports()) {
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

    private Group device(BlockPos p, BlockView.Info info) {
        List<BlockPos> cells = new ArrayList<>();
        for (BlockPos o : info.cells()) cells.add(cell(p, o));
        Set<BlockPos> own = new HashSet<>(cells);
        boolean everyCell = PortLayout.everyCell(info.kind());
        List<Draft> drafts = new ArrayList<>();
        for (PortLayout.LocalPort lp : PortLayout.of(info.kind())) {
            Face f = info.orientation().toWorld(lp.face());
            for (BlockPos c : cells) {
                BlockPos n = c.offset(f);
                if (own.contains(n) || (everyCell && !waterPortFacing(n, f.opposite()))) continue;
                drafts.add(new Draft(lp.conductor(), c, f, lp.role(), false));
            }
        }
        // origin first; the volume of a vat follows from its cells, other devices are their origin
        List<BlockPos> members = new ArrayList<>();
        members.add(p);
        if (everyCell) for (BlockPos c : cells) if (!c.equals(p)) members.add(c);
        return build(info.kind(), p, members, drafts);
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
                for (PortLayout.LocalPort lp : PortLayout.of(info.kind()))
                    if (lp.conductor() == Conductor.WATER && info.orientation().toWorld(lp.face()) == face) yield true;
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

    private static void end(List<Draft> drafts, ElementKind kind, BlockPos b, Face f, boolean sealed) {
        switch (kind) {
            case PIPE -> drafts.add(new Draft(Conductor.WATER, b, f, "", sealed));
            case CABLE -> {
                drafts.add(new Draft(Conductor.CABLE_A, b, f, "a", sealed));
                drafts.add(new Draft(Conductor.CABLE_B, b, f, "b", sealed));
            }
            default -> drafts.add(new Draft(Conductor.WIRE, b, f, "", sealed));
        }
    }

    private Group build(ElementKind kind, List<BlockPos> members, List<Draft> drafts) {
        return build(kind, Collections.min(members), members, drafts);
    }

    /** An element whose parameters and look are those of the block at `first`. */
    private Group build(ElementKind kind, BlockPos first, List<BlockPos> members, List<Draft> drafts) {
        List<PortSpec> specs = new ArrayList<>(drafts.size());
        boolean[] sealed = new boolean[drafts.size()];
        for (int i = 0; i < drafts.size(); i++) {
            Draft d = drafts.get(i);
            double elevation = d.conductor() == Conductor.WATER ? d.face().elevation(d.block().y()) : Double.NaN;
            specs.add(new PortSpec(i, d.conductor(), d.block(), d.face(), elevation, d.role()));
            sealed[i] = d.sealed();
        }
        BlockView.Info info = blocks.get(first).info;
        Map<String, Double> base = Collections.unmodifiableMap(new TreeMap<>(info.params()));
        Map<String, Double> params = withLook(kind, base, info.look());
        return new Group(kind, List.copyOf(members), List.copyOf(specs), sealed, base, params, first);
    }

    /** Whether chain block `p` connects through face `f` (see the class comment). */
    private boolean connects(BlockPos p, Face f) {
        Block b = blocks.get(p);
        if (b == null || b.info.kind().shape != Shape.CHAIN || (b.info.connections() & f.bit) == 0) return false;
        Block n = solid(p.offset(f));
        if (n == null) return false;
        ElementKind mine = b.info.kind(), theirs = n.info.kind();
        return switch (theirs.shape) {
            case CHAIN -> theirs == mine && (n.info.connections() & f.opposite().bit) != 0;
            case REGION -> mine == ElementKind.PIPE && theirs == ElementKind.TANK;
            case DEVICE -> {
                for (PortLayout.LocalPort lp : PortLayout.of(theirs))
                    if (n.info.orientation().toWorld(lp.face()) == f.opposite() && carries(mine, lp.conductor())) yield true;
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
        if (!sameMaterial(nb.info, blocks.get(p).info) || degree(p) > 2 || degree(n) > 2) return false;
        ElementKind c = classOf(p);
        return c == classOf(n) && (c != ElementKind.PIPE_COLUMN || f.vertical());
    }

    private static boolean carries(ElementKind chain, Conductor c) {
        return switch (chain) {
            case PIPE -> c == Conductor.WATER;
            case CABLE -> c == Conductor.CABLE_A || c == Conductor.CABLE_B;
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
            case CHAIN -> new BlockView.Info(k, in.params(), in.connections() & 63, Orientation.NONE, in.look());
            case REGION -> new BlockView.Info(k, in.params(), 0, Orientation.NONE, in.look());
            case DEVICE -> new BlockView.Info(k, in.params(), 0, in.orientation(), in.look(),
                    new ArrayList<>(new TreeSet<>(in.cells())));
        };
    }

    /** Equal for the grouping; the look alone changes nothing. */
    private static boolean sameBlock(BlockView.Info a, BlockView.Info b) {
        return a.kind() == b.kind() && a.params().equals(b.params()) && a.connections() == b.connections()
                && a.orientation().equals(b.orientation()) && a.cells().equals(b.cells());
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
    /** Version 2 added the cells of each block; version 1 had only one-cell blocks. */
    private static final int VERSION = 2;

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
            Block b = new Block(normalize(new BlockView.Info(kind, params, connections, o, look, cells)));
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
            g.elements.put(id, new Element(spec, sealed, base));
            for (PortSpec p : specs) g.ports.put(key(p), new PortRef(id, p.index(), sealed[p.index()]));
            if (id >= g.nextId) throw new IOException("element id " + id + " not below the counter " + g.nextId);
        }
        int nLinks = in.readInt();
        for (int i = 0; i < nLinks; i++) {
            Link l = new Link(in.readLong(), in.readInt(), in.readLong(), in.readInt());
            if (!g.elements.containsKey(l.a()) || !g.elements.containsKey(l.b())) throw new IOException("link to a missing element: " + l);
            g.addLink(l);
        }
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
