package com.karolex.hydrodynamics.grid.sim;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.karolex.hydrodynamics.grid.api.BlockPos;
import com.karolex.hydrodynamics.grid.api.Conductor;
import com.karolex.hydrodynamics.grid.api.ElementKind;
import com.karolex.hydrodynamics.grid.api.ElementSpec;
import com.karolex.hydrodynamics.grid.api.Face;
import com.karolex.hydrodynamics.grid.api.GridEdit;
import com.karolex.hydrodynamics.grid.api.Link;
import com.karolex.hydrodynamics.grid.api.PortSpec;
import com.karolex.hydrodynamics.grid.api.Reading;
import com.karolex.hydrodynamics.grid.api.WorldAction;

/** Builds networks for the tests and drives a {@link Sim} with explicit time. */
final class Rig {
    final List<WorldAction> actions = new ArrayList<>();
    final Sim sim = new Sim("test", actions::add, 0);
    private final List<ElementSpec> specs = new ArrayList<>();
    private final List<Link> links = new ArrayList<>();
    private long nextId = 1;

    /** A port: conductor, block, face, role; water ports get the face's elevation. */
    static PortSpec port(Conductor c, BlockPos b, Face f, String role) {
        return new PortSpec(0, c, b, f, c == Conductor.WATER ? f.elevation(b.y()) : Double.NaN, role);
    }

    static PortSpec water(int x, int y, int z, Face f, String role) {
        return port(Conductor.WATER, new BlockPos(x, y, z), f, role);
    }

    static PortSpec water(int x, int y, int z, Face f) {
        return water(x, y, z, f, "");
    }

    static PortSpec wire(int x, int y, int z, Face f, String role) {
        return port(Conductor.WIRE, new BlockPos(x, y, z), f, role);
    }

    static PortSpec cableA(int x, int y, int z, Face f, String role) {
        return port(Conductor.CABLE_A, new BlockPos(x, y, z), f, role);
    }

    static PortSpec cableB(int x, int y, int z, Face f, String role) {
        return port(Conductor.CABLE_B, new BlockPos(x, y, z), f, role);
    }

    static List<BlockPos> column(int x, int y0, int y1, int z) {
        List<BlockPos> b = new ArrayList<>();
        for (int y = y0; y <= y1; y++) b.add(new BlockPos(x, y, z));
        return b;
    }

    static Map<String, Double> params(Object... kv) {
        Map<String, Double> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], ((Number) kv[i + 1]).doubleValue());
        return m;
    }

    /** Queues an element; returns its id. */
    long add(ElementKind kind, Map<String, Double> params, List<BlockPos> blocks, PortSpec... ports) {
        long id = nextId++;
        List<PortSpec> ps = new ArrayList<>();
        for (int i = 0; i < ports.length; i++) {
            PortSpec p = ports[i];
            ps.add(new PortSpec(i, p.conductor(), p.block(), p.face(), p.elevation(), p.role()));
        }
        specs.add(new ElementSpec(id, kind, params, blocks, ps));
        return id;
    }

    long add(ElementKind kind, Map<String, Double> params, BlockPos block, PortSpec... ports) {
        return add(kind, params, List.of(block), ports);
    }

    void link(long a, int pa, long b, int pb) {
        links.add(new Link(a, pa, b, pb));
    }

    /** Applies the queued elements and links in one Change at time t. */
    void commit(double t) {
        sim.apply(List.of(take()), t);
    }

    /** The queued elements and links as one Change (the queue is emptied). */
    GridEdit.Change take() {
        GridEdit.Change c = new GridEdit.Change(List.of(), List.copyOf(specs), List.of(), List.copyOf(links));
        specs.clear();
        links.clear();
        return c;
    }

    void set(long id, String key, double value, double t) {
        sim.apply(List.of(new GridEdit.SetParam(id, key, value)), t);
    }

    void fuel(long id, double seconds, double t) {
        sim.apply(List.of(new GridEdit.AddFuel(id, seconds)), t);
    }

    void touch(long id, int port, double ohms, double seconds, UUID player, double t) {
        sim.apply(List.of(new GridEdit.Touch(id, port, player, ohms, seconds)), t);
    }

    /** Sets stored quantity i of an element at time t (tests only). */
    void state(long id, int i, double value, double t) {
        sim.advance(t);
        Part p = sim.parts.get(id);
        p.isl.rebase(t);
        p.st[i] = value;
        p.isl.seg = null;
        p.isl.plan(t);
    }

    Reading read(long id, double t) {
        return sim.read(id, t);
    }

    double value(long id, String key, double t) {
        Double v = read(id, t).values().get(key);
        if (v == null) throw new AssertionError("no value " + key + " for " + id);
        return v;
    }

    <T extends WorldAction> List<T> actions(Class<T> type) {
        List<T> out = new ArrayList<>();
        for (WorldAction a : actions) if (type.isInstance(a)) out.add(type.cast(a));
        return out;
    }

    /** The looks sent to an element, in order. */
    List<String> looks(long id) {
        List<String> out = new ArrayList<>();
        for (WorldAction.SetLook l : actions(WorldAction.SetLook.class)) if (l.element() == id) out.add(l.look());
        return out;
    }
}
