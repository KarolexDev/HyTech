package com.karolex.hytech.grid.sim;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.ElementSpec;
import com.karolex.hytech.grid.api.EngineStats;
import com.karolex.hytech.grid.api.GridEdit;
import com.karolex.hytech.grid.api.Link;
import com.karolex.hytech.grid.api.Reading;
import com.karolex.hytech.grid.api.WorldAction;
import com.karolex.hytech.grid.api.WorldSink;

/**
 * The engine's model, single-threaded and with explicit time: elements, links and their islands.
 * {@link SimEngine} runs it on its thread with the real clock; tests drive it directly.
 *
 * Time only moves forward: {@link #advance} processes every event up to t, {@link #apply} applies
 * edits at t (after advancing), {@link #read} evaluates the closed form at t without changing the
 * stored state.
 */
final class Sim {
    private static final System.Logger LOG = System.getLogger("hytech-grid");

    final String world;
    private final WorldSink sink;
    final Map<Long, Part> parts = new LinkedHashMap<>();
    final Map<Link, LinkObj> links = new LinkedHashMap<>();
    private final Map<Long, List<LinkObj>> linksOf = new HashMap<>();
    final Set<Island> islands = new LinkedHashSet<>();
    final Meters meters = new Meters(this);
    double now;
    long events, solves, factorizations, segments;
    double lastSolveMillis;

    Sim(String world, WorldSink sink, double start) {
        this.world = world;
        this.sink = sink;
        this.now = start;
    }

    void emit(WorldAction a) {
        try {
            sink.accept(a);
        } catch (Throwable e) {
            LOG.log(System.Logger.Level.WARNING, "hytech grid " + world + ": world sink failed", e);
        }
    }

    // ------------------------------------------------------------------ time
    /** The earliest event of any island, or the end of a forgotten multimeter's connection. */
    double nextEvent() {
        double t = meters.next();
        for (Island i : islands) t = Math.min(t, i.next);
        return t;
    }

    /** Processes every event up to time t, in time order. */
    void advance(double t) {
        while (true) {
            Island first = null;
            for (Island i : islands) if (i.next <= t && (first == null || i.next < first.next)) first = i;
            double end = meters.next();
            if (end <= t && (first == null || end <= first.next)) {
                now = Math.max(now, end);
                meters.expire(end);
                continue;
            }
            if (first == null) break;
            double te = first.next;
            now = Math.max(now, te);
            first.event(te);
            events++;
        }
        now = Math.max(now, t);
    }

    // ------------------------------------------------------------------ edits
    /** Applies the edits at time t, in order, then settles every island they touched once. */
    void apply(List<GridEdit> edits, double t) {
        advance(t);
        Set<Island> dirty = new LinkedHashSet<>();
        List<Object[]> shocks = new ArrayList<>();
        for (GridEdit e : edits) {
            try {
                switch (e) {
                    case GridEdit.Change c -> change(c, t, dirty);
                    case GridEdit.SetParam s -> {
                        Part p = parts.get(s.element());
                        if (p == null || p.isl == null || !matters(p, s.key(), s.value())) break;
                        open(p.isl, t, dirty);
                        p.setParam(s.key(), s.value());
                        p.isl.seg = null;
                    }
                    case GridEdit.AddFuel f -> {
                        Part p = parts.get(f.element());
                        if (p == null || p.isl == null || p.burnt || !(f.seconds() > 0)) break;
                        open(p.isl, t, dirty);
                        if (p.addFuel(f.seconds(), t)) p.isl.seg = null;
                    }
                    case GridEdit.Touch k -> {
                        Part p = parts.get(k.element());
                        if (p == null || p.isl == null || k.port() < 0 || k.port() >= p.ports.size() || k.ohms() <= 0) break;
                        if (p.ports.get(k.port()).conductor().domain != com.karolex.hytech.grid.api.Domain.ELECTRIC) break;
                        open(p.isl, t, dirty);
                        Part.Touch tt = new Part.Touch(k.port(), k.ohms(), t + Math.max(0, k.seconds()), k.player());
                        p.touches.add(tt);
                        p.addBody(tt);
                        p.isl.seg = null;
                        shocks.add(new Object[]{p, tt});
                    }
                    case GridEdit.Measure m -> meters.measure(m, t, dirty);
                    case GridEdit.StopMeasure m -> meters.stop(m.player(), t, dirty);
                }
            } catch (RuntimeException ex) {
                LOG.log(System.Logger.Level.ERROR, "hytech grid " + world + ": edit failed: " + e, ex);
            }
        }
        for (Island i : dirty) if (islands.contains(i)) i.plan(t);
        for (Object[] s : shocks) shock((Part) s[0], (Part.Touch) s[1]);
    }

    /** Smallest change of a source's drive worth a new solution. */
    static final double DRIVE_STEP = 1e-3;

    /** Whether a parameter edit changes anything: the world repeats values, and sends drives all the time. */
    private static boolean matters(Part p, String key, double value) {
        if (!Double.isFinite(value)) return false;
        Double old = p.params.getOrDefault(key, p.kind.defaults().get(key));
        if (old == null) return true;
        return key.equals("drive") ? Math.abs(value - old) >= DRIVE_STEP : value != old;
    }

    private static void open(Island i, double t, Set<Island> dirty) {
        if (dirty.add(i)) i.rebase(t);
    }

    private void shock(Part p, Part.Touch k) {
        Island i = p.isl;
        if (i == null || i.lastZ == null || parts.get(p.id) != p || p.portNode.length <= k.port) return;
        int j = p.portNode[k.port], im = i.potIm(j);
        double volts = i.lastZ[i.potVar(j)];
        if (im >= 0) volts = Math.hypot(volts, i.lastZ[im]);
        if (Double.isNaN(volts)) return;
        double damage = Math.round(Math.min(200, 0.2 * Math.abs(volts)) * 2) / 2.0;
        if (damage < 0.5) return;
        emit(new WorldAction.Shock(k.player, p.ports.get(k.port).block(), volts, volts / k.ohms, damage));
    }

    private static Link key(Link l) {
        if (l.a() < l.b() || (l.a() == l.b() && l.portA() <= l.portB())) return l;
        return new Link(l.b(), l.portB(), l.a(), l.portA());
    }

    /** Adds and removes elements and links; the islands it touched are in `dirty`, to be planned. */
    void change(GridEdit.Change c, double t, Set<Island> dirty) {
        meters.drop(c.removed(), t, dirty);
        Set<Island> hit = new LinkedHashSet<>();
        for (long id : c.removed()) addIsland(hit, parts.get(id));
        for (Link l : c.linksRemoved()) {
            addIsland(hit, parts.get(l.a()));
            addIsland(hit, parts.get(l.b()));
        }
        for (Link l : c.linksAdded()) {
            addIsland(hit, parts.get(l.a()));
            addIsland(hit, parts.get(l.b()));
        }
        for (Island i : hit) i.rebase(t);
        Map<BlockPos, Part.Content> content = new HashMap<>();
        Map<BlockPos, Part> devices = new HashMap<>();
        for (long id : c.removed()) {
            Part p = parts.remove(id);
            if (p == null) continue;
            if (p.kind.shape == ElementKind.Shape.DEVICE && !p.blocks.isEmpty()) devices.put(p.blocks.get(0), p);
            if (!p.burnt) p.spread(content);
            List<LinkObj> ls = linksOf.remove(id);
            if (ls != null) for (LinkObj l : new ArrayList<>(ls)) removeLink(l);
        }
        for (Link l : c.linksRemoved()) {
            LinkObj o = links.get(key(l));
            if (o != null) removeLink(o);
        }
        List<Part> added = new ArrayList<>();
        for (ElementSpec s : c.added()) {
            if (parts.containsKey(s.id())) {
                LOG.log(System.Logger.Level.WARNING, "hytech grid {0}: element {1} added twice", world, s.id());
                continue;
            }
            Part p = Parts.create(s);
            p.collect(content);
            Part before = p.blocks.isEmpty() ? null : devices.get(p.blocks.get(0));
            if (before != null && before.kind == p.kind) p.inherit(before);
            parts.put(p.id, p);
            added.add(p);
        }
        for (Link l : c.linksAdded()) addLink(l);
        regroup(hit, added, t, dirty);
    }

    private static void addIsland(Set<Island> hit, Part p) {
        if (p != null && p.isl != null) hit.add(p.isl);
    }

    void addLink(Link l) {
        Part a = parts.get(l.a()), b = parts.get(l.b());
        if (a == null || b == null || l.portA() < 0 || l.portA() >= a.ports.size() || l.portB() < 0
                || l.portB() >= b.ports.size()) return;
        if (a.ports.get(l.portA()).conductor() != b.ports.get(l.portB()).conductor()) return;
        if (a == b && l.portA() == l.portB()) return;
        Link k = key(l);
        if (links.containsKey(k)) return;
        LinkObj o = new LinkObj(k, k.a() == a.id ? a : b, k.a() == a.id ? b : a);
        links.put(k, o);
        linksOf.computeIfAbsent(a.id, x -> new ArrayList<>()).add(o);
        if (b != a) linksOf.computeIfAbsent(b.id, x -> new ArrayList<>()).add(o);
    }

    private void removeLink(LinkObj o) {
        links.remove(o.link);
        List<LinkObj> la = linksOf.get(o.a.id), lb = linksOf.get(o.b.id);
        if (la != null) la.remove(o);
        if (lb != null) lb.remove(o);
    }

    /** Rebuilds the islands of `hit` and of the added elements as connected components. */
    void regroup(Set<Island> hit, List<Part> added, double t, Set<Island> dirty) {
        Set<Part> pool = new LinkedHashSet<>();
        for (Island i : hit) {
            for (Part p : i.parts) if (parts.get(p.id) == p) pool.add(p);
            islands.remove(i);
            dirty.remove(i);
            i.close();
        }
        pool.addAll(added);
        while (!pool.isEmpty()) {
            Part start = pool.iterator().next();
            List<Part> comp = new ArrayList<>();
            Set<LinkObj> compLinks = new LinkedHashSet<>();
            ArrayDeque<Part> queue = new ArrayDeque<>();
            queue.add(start);
            pool.remove(start);
            while (!queue.isEmpty()) {
                Part p = queue.poll();
                comp.add(p);
                for (LinkObj l : linksOf.getOrDefault(p.id, List.of())) {
                    compLinks.add(l);
                    Part q = l.a == p ? l.b : l.a;
                    if (pool.remove(q)) queue.add(q);
                }
            }
            Island isl = new Island(this);
            isl.build(comp, new ArrayList<>(compLinks), t);
            islands.add(isl);
            dirty.add(isl);
        }
    }

    // ------------------------------------------------------------------ queries
    Reading read(long id, double t) {
        advance(t);
        Part p = parts.get(id);
        if (p == null || p.isl == null) return null;
        Island i = p.isl;
        double[][] x = new double[1][];
        double[] z;
        try {
            z = i.solutionAt(t, x);
        } catch (RuntimeException e) {
            z = i.lastZ;
        }
        if (z == null) return null;
        return p.read(Island.view(z, x[0]), t);
    }

    EngineStats stats(int pending) {
        int nodes = 0, edges = 0, states = 0;
        for (Island i : islands) {
            nodes += i.net.nodeCount();
            edges += i.net.edgeCount();
            states += i.states.size();
        }
        return new EngineStats(parts.size(), links.size(), nodes, edges, states, now, events, solves, lastSolveMillis,
                pending, "patched LU, " + islands.size() + " islands");
    }

    /** Sends the look of every element that is not at its base look, and every leak. */
    void resendLooks() {
        for (Part p : parts.values()) if (p.isl != null) p.resend();
    }

    // ------------------------------------------------------------------ restoring
    /** Rebuilds the model from saved elements (with their states), links and clock. */
    void restore(List<Part> saved, List<Link> savedLinks, Map<Long, Double> baseTime) {
        for (Part p : saved) parts.put(p.id, p);
        for (Link l : savedLinks) addLink(l);
        Set<Island> dirty = new LinkedHashSet<>();
        regroup(new LinkedHashSet<>(), new ArrayList<>(saved), now, dirty);
        for (Island i : dirty) {
            double t0 = now;
            for (Part p : i.parts) t0 = Math.min(t0, baseTime.getOrDefault(p.id, now));
            i.t0 = t0;
            i.plan(t0);
        }
        advance(now);
    }
}
