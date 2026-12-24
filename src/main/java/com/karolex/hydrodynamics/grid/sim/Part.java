package com.karolex.hydrodynamics.grid.sim;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.karolex.hydrodynamics.grid.api.BlockPos;
import com.karolex.hydrodynamics.grid.api.Conductor;
import com.karolex.hydrodynamics.grid.api.Domain;
import com.karolex.hydrodynamics.grid.api.ElementKind;
import com.karolex.hydrodynamics.grid.api.ElementSpec;
import com.karolex.hydrodynamics.grid.api.PortSpec;
import com.karolex.hydrodynamics.grid.api.Reading;
import com.karolex.hydrodynamics.grid.api.WorldAction;
import com.karolex.hydrodynamics.solver.model.Law;
import com.karolex.hydrodynamics.solver.model.Network;
import com.karolex.hydrodynamics.solver.num.IntList;

/**
 * One element in the solver: its nodes and laws, its stored quantities, pieces, limits and looks.
 *
 * Every port is a junction node with a tiny leak (water: to the port's elevation, electric: to
 * earth), so that every piece of every network has a unique solution. Links attach to these port
 * junctions. The laws between them are the element's inside; an element out of service (burnt)
 * keeps its port junctions and loses its inside: no flow, no current.
 *
 * A stored quantity (state) x enters the static network as a drive: a right-hand side
 * alpha x + beta on one row of one node (affine on the current piece). Its rate x' is a fixed
 * linear combination of solver variables.
 */
abstract class Part implements Unit {
    static final double INF = Double.POSITIVE_INFINITY;
    /** Watts per (m of head times L/s): rho g with 1 L = 1 kg. */
    static final double G = 9.81;
    /** Hysteresis of the guards: heads (m), volts, currents (A or L/s), stored quantities (L, A s). */
    static final double EPS_H = 1e-6, EPS_V = 1e-6, EPS_I = 1e-7, EPS_X = 1e-6;
    /**
     * Leakage of every node: water 1e-6 L/s per m to its elevation, electric 1e-8 S to earth (small
     * enough that a 230 V grid of a thousand nodes leaks a few mA past an RCD).
     */
    static final double LEAK_WATER = 1e6, LEAK_ELECTRIC = 1e8;
    /** Resistance of a closed contact (switch, breaker, RCD, freewheel), Ohm or m per L/s. */
    static final double CONTACT = 1e-4;
    /** Seconds between two looks of one element. */
    static final double LOOK_GAP = 0.25;

    final long id;
    final ElementKind kind;
    final Map<String, Double> params;
    final List<BlockPos> blocks;
    final List<PortSpec> ports;
    final int yLow, yHigh;

    boolean burnt;
    /** Stored quantities at the island's base time. */
    double[] st;
    /** The look last sent to the world; null: the base look. */
    String sent;
    double sentAt = -INF;
    /** The look the element should show (engine-owned looks only), or null. */
    String want;
    /** On an AC island since (s), NaN if not. */
    double acSince = Double.NaN;
    boolean ac;
    int acRoot = -1;
    final List<Touch> touches = new ArrayList<>();

    Island isl;
    int[] portNode = new int[0], linkEdge = new int[0];
    final IntList inside = new IntList(), outside = new IntList(), probes = new IntList();
    /** The first state slot in the island (valid after the island collected its states). */
    int slot = -1;

    /** A body touching a port: a resistor of `ohms` to earth until `until`. */
    static final class Touch {
        final int port;
        final double ohms, until;
        final UUID player;
        int node = -1;

        Touch(int port, double ohms, double until, UUID player) {
            this.port = port;
            this.ohms = ohms;
            this.until = until;
            this.player = player;
        }
    }

    /** A current into a node through one of its edges: sign times the edge's current variable. */
    record Cur(int var, double sign) {
        double of(View v) {
            return sign * v.v(var);
        }
    }

    /** One stored quantity: its drive (node and row, node -1 when the piece has none) and its rate. */
    record StateDef(Part part, int index, int node, int row, int[] vars, double[] coef) {
    }

    /** Stored quantities per block, while a Change moves them from removed to added elements. */
    static final class Content {
        double water, charge, rotor;
    }

    Part(ElementSpec s, int states) {
        id = s.id();
        kind = s.kind();
        params = new HashMap<>(s.params());
        blocks = List.copyOf(s.blocks());
        ports = List.copyOf(s.ports());
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (BlockPos b : blocks) {
            lo = Math.min(lo, b.y());
            hi = Math.max(hi, b.y());
        }
        if (blocks.isEmpty()) lo = hi = 0;
        yLow = lo;
        yHigh = hi;
        st = new double[states];
    }

    final double p(String key) {
        Double v = params.get(key);
        return v != null ? v : kind.defaultParam(key);
    }

    ElementSpec spec() {
        return new ElementSpec(id, kind, Map.copyOf(params), blocks, ports);
    }

    // ------------------------------------------------------------------ building
    final void build(Island b) {
        isl = b;
        inside.clear();
        outside.clear();
        probes.clear();
        int n = ports.size();
        portNode = new int[n];
        linkEdge = new int[n];
        java.util.Arrays.fill(linkEdge, -1);
        buildPorts();
        if (!burnt) buildInside();
        for (Touch t : touches) addBody(t);
    }

    /**
     * One junction per terminal, leaking to the elevation of its first port (water) or to earth.
     * Each port still has its own link edge, so that readings tell their flows apart.
     */
    void buildPorts() {
        for (int i = 0; i < ports.size(); i++) {
            PortSpec p = ports.get(i);
            int twin = twin(i);
            if (twin >= 0) portNode[i] = portNode[twin];
            else portNode[i] = p.conductor() == Conductor.WATER ? junction(p.elevation(), outside) : wireJunction(outside);
        }
    }

    /**
     * The first port of port i's terminal if that comes before i, else -1. Ports of a device with the
     * same conductor and role are one terminal; without a role, and for a relay (whose coil and contact
     * have two ends each), only those on the same face are.
     */
    final int twin(int i) {
        if (kind.shape != ElementKind.Shape.DEVICE) return -1;
        PortSpec p = ports.get(i);
        boolean byFace = p.role().isEmpty() || kind == ElementKind.RELAY;
        for (int k = 0; k < i; k++) {
            PortSpec q = ports.get(k);
            if (q.conductor() == p.conductor() && q.role().equalsIgnoreCase(p.role()) && (!byFace || q.face() == p.face())) return k;
        }
        return -1;
    }

    /** A link joins port `port` to the junction `other` of the neighbour (after the insides are built). */
    void linked(int port, int other) {
    }

    /** The laws between the port junctions. */
    abstract void buildInside();

    /** Re-applies the laws after a parameter changed. */
    void refresh() {
    }

    /** Adds run time at time t: whether the network changed. */
    boolean addFuel(double seconds, double t) {
        return false;
    }

    /**
     * Takes over from the element that stood in the same place (its ports changed, or it was turned):
     * the look the world shows; subclasses add what the block keeps. Stored quantities move by
     * {@link #collect}.
     */
    void inherit(Part old) {
        sent = old.sent;
        want = old.want;
        sentAt = old.sentAt;
    }

    final void setParam(String key, double value) {
        params.put(key, value);
        if (isl != null && !burnt) refresh();
    }

    /** Removes the inside: the element is out of service. */
    final void removeInside() {
        Network net = isl.net;
        for (int i = 0; i < inside.size; i++) if (net.alive(inside.get(i))) net.removeNode(inside.get(i));
        inside.clear();
        probes.clear();
    }

    final void addBody(Touch t) {
        if (t.port < 0 || t.port >= portNode.length) return;
        t.node = isl.net.addNode(new com.karolex.hydrodynamics.solver.model.GridLaws.Earth(0, t.ohms), 0, 0);
        isl.net.connect(portNode[t.port], t.node);
    }

    final void removeBody(Touch t) {
        if (t.node >= 0 && isl.net.alive(t.node)) isl.net.removeNode(t.node);
        t.node = -1;
    }

    // ------------------------------------------------------------------ helpers for the inside
    /** A water junction leaking to `target`. */
    final int junction(double target, IntList owner) {
        return isl.junction(target, LEAK_WATER, owner);
    }

    /** An electric junction leaking to earth. */
    final int wireJunction(IntList owner) {
        return isl.junction(0, LEAK_ELECTRIC, owner);
    }

    final int node(Law l) {
        int n = isl.net.addNode(l, 0, 0);
        inside.add(n);
        return n;
    }

    /** A two-edge law from a to b: a is its edge 1, b its edge 2. */
    final int between(Law l, int a, int b) {
        int n = node(l);
        isl.net.connect(a, n);
        isl.net.connect(n, b);
        return n;
    }

    /** Sets a node's law; false if it has that law already. */
    final boolean setLaw(int node, Law l) {
        if (node < 0 || !isl.net.alive(node) || isl.net.law(node).describe().equals(l.describe())) return false;
        isl.net.setLaw(node, l);
        return true;
    }

    /** The potential variable of a junction, watched by the guards. */
    final int pot(int junction) {
        int v = isl.potVar(junction);
        probes.add(v);
        return v;
    }

    /** U of a node's edge j, watched. */
    final int u(int node, int j) {
        int v = isl.net.varU(isl.net.port(node, j));
        probes.add(v);
        return v;
    }

    /** The current into a node through its edge j, watched. */
    final Cur cur(int node, int j) {
        int e = isl.net.port(node, j);
        Cur c = new Cur(isl.net.varI(e), isl.net.sign(node, e));
        probes.add(c.var);
        return c;
    }

    /**
     * Index of the port with this role (and conductor), else the first port of the nth terminal with
     * the conductor, else -1. An empty role matches by position only.
     */
    final int port(String role, Conductor c, int nth) {
        for (int i = 0; i < ports.size(); i++) {
            PortSpec p = ports.get(i);
            if (!role.isEmpty() && role.equalsIgnoreCase(p.role()) && (c == null || p.conductor() == c)) return i;
        }
        int k = 0;
        for (int i = 0; i < ports.size(); i++) {
            if ((c == null || ports.get(i).conductor() == c) && twin(i) < 0) {
                if (k++ == nth) return i;
            }
        }
        return -1;
    }

    /** The first port of the nth terminal with this role, or -1. */
    final int terminal(String role, int nth) {
        for (int i = 0, k = 0; i < ports.size(); i++)
            if (role.equalsIgnoreCase(ports.get(i).role()) && twin(i) < 0 && k++ == nth) return i;
        return -1;
    }

    /** The junction of port i, or a new inside junction when the element lacks the port. */
    final int at(int port) {
        return at(port, kind.domain == Domain.WATER);
    }

    final int at(int port, boolean water) {
        return port >= 0 ? portNode[port] : water ? junction(yLow, inside) : wireJunction(inside);
    }

    final BlockPos center() {
        return blocks.isEmpty() ? new BlockPos(0, 0, 0) : blocks.get(blocks.size() / 2);
    }

    final boolean electric() {
        return kind.domain == Domain.ELECTRIC || kind == ElementKind.GENERATOR || kind == ElementKind.ELECTRIC_PUMP;
    }

    // ------------------------------------------------------------------ states
    int stateCount() {
        return burnt ? 0 : st.length;
    }

    /** The states of the current piece, in order. */
    void states(List<StateDef> out) {
    }

    /** The drive of state i on the current piece: alpha x + beta. */
    double alpha(int i) {
        return 1;
    }

    double beta(int i) {
        return 0;
    }

    /** State i now: from the view while slots are valid. */
    final double x(View v, int i) {
        return v.x(slot + i);
    }

    // ------------------------------------------------------------------ limits, looks, timers
    /** Protection (breaker, RCD, fuse) on a settled solution, before any overload counts: true if it tripped. */
    boolean trips(View v, double t) {
        return false;
    }

    /** {@link #ac} was determined anew, before the solution: true if a law changed. */
    boolean acChanged() {
        return false;
    }

    /** Overloads and relays on a settled solution: true if the network changed. */
    boolean limits(View v, double t) {
        return false;
    }

    /** Sets {@link #want} from the solution. */
    void looks(View v, double t) {
    }

    /** The next time a timer of this element is due (look gap, touch end, AC rule), or INF. */
    double timer() {
        double t = INF;
        if (want != null && !want.equals(look())) t = sentAt + LOOK_GAP;
        for (Touch k : touches) t = Math.min(t, k.until);
        if (ac && !Double.isNaN(acSince) && burnsOnAc() && !burnt) t = Math.min(t, acSince + 2);
        return t;
    }

    /** Runs the timers due at t; true if the network changed. */
    boolean timers(double t) {
        boolean changed = false;
        sendLook(t);
        for (int i = touches.size() - 1; i >= 0; i--) {
            Touch k = touches.get(i);
            if (k.until <= t) {
                removeBody(k);
                touches.remove(i);
                changed = true;
            }
        }
        if (ac && !Double.isNaN(acSince) && burnsOnAc() && !burnt && t >= acSince + 2) {
            burn("DC source on an AC grid", t);
            changed = true;
        }
        return changed;
    }

    boolean burnsOnAc() {
        return false;
    }

    /** The look shown now: the last sent, or the base look. */
    final String look() {
        return sent != null ? sent : kind.looks.isEmpty() ? null : kind.looks.get(0);
    }

    /** Sends {@link #want} if it differs from the shown look and the gap allows. */
    final void sendLook(double t) {
        if (want == null || want.equals(look())) return;
        if (t < sentAt + LOOK_GAP - 1e-9) return;
        sent = want;
        sentAt = t;
        isl.sim.emit(new WorldAction.SetLook(id, blocks, want));
    }

    /** Takes the element out of service and tells the world. */
    final void burn(String reason, double t) {
        if (burnt) return;
        burnt = true;
        removeInside();
        WorldAction a = switch (kind) {
            // the power is the radius of the block damage, in blocks
            case RESISTOR, BATTERY -> new WorldAction.Explode(id, blocks, center(), 1f, reason);
            case GENERATOR, COMBUSTION_GENERATOR -> new WorldAction.Explode(id, blocks, center(), 2f, reason);
            case PIPE, PIPE_COLUMN, PIPE_JUNCTION, TANK, VAT, GAUGE -> new WorldAction.Burst(id, blocks, reason);
            default -> new WorldAction.BurnOut(id, blocks, reason);
        };
        isl.sim.emit(a);
        if (kind == ElementKind.BULB) {
            want = "Burnt";
            sentAt = -INF;
            sendLook(t);
        }
    }

    /** Joins the electric ports that conduct into each other (for the AC islands). */
    void conduct(Island.Joiner j) {
        int first = -1;
        for (int i = 0; i < ports.size(); i++) {
            if (ports.get(i).conductor().domain != Domain.ELECTRIC) continue;
            if (first < 0) first = i;
            else j.join(this, first, i);
        }
    }

    // ------------------------------------------------------------------ readings
    final Reading read(View v, double t) {
        int n = ports.size();
        double[] pot = new double[n], flow = new double[n];
        Network net = isl.net;
        for (int i = 0; i < n; i++) {
            pot[i] = v.v(isl.potVar(portNode[i]));
            int e = linkEdge[i];
            flow[i] = e >= 0 && net.edgeAlive(e) ? net.sign(portNode[i], e) * v.v(net.varI(e)) : 0;
        }
        Map<String, Double> m = new LinkedHashMap<>();
        values(v, t, m);
        if (electric()) {
            m.put("ac", ac ? 1.0 : 0.0);
            if (ac) m.putIfAbsent("frequency", isl.frequency(acRoot, v));
        }
        return new Reading(id, kind, t, pot, flow, Map.copyOf(m), burnt);
    }

    /** The kind's values for a reading at time t. */
    void values(View v, double t, Map<String, Double> m) {
        values(v, m);
    }

    /** The kind's values that do not depend on the clock. */
    void values(View v, Map<String, Double> m) {
    }

    // ------------------------------------------------------------------ moving stored quantities
    /** Spreads the stored quantities over the blocks. */
    void spread(Map<BlockPos, Content> m) {
    }

    /** Takes the stored quantities from the blocks; false if none of them held any. */
    boolean collect(Map<BlockPos, Content> m) {
        return false;
    }

    /** Water by layer, lower blocks first, `perBlock` litres per block and layer; the rest in the top layer. */
    final void spreadWater(Map<BlockPos, Content> m, double volume, double perBlock) {
        java.util.TreeMap<Integer, List<BlockPos>> layers = new java.util.TreeMap<>();
        for (BlockPos b : blocks) layers.computeIfAbsent(b.y(), k -> new ArrayList<>()).add(b);
        double left = Math.max(0, volume);
        List<BlockPos> top = null;
        for (List<BlockPos> layer : layers.values()) {
            top = layer;
            double each = Math.min(left / layer.size(), perBlock);
            for (BlockPos b : layer) m.computeIfAbsent(b, k -> new Content()).water += each;
            left -= each * layer.size();
        }
        if (top != null && left > 0) for (BlockPos b : top) m.get(b).water += left / top.size();
    }

    final double collectWater(Map<BlockPos, Content> m, boolean[] any) {
        double s = 0;
        for (BlockPos b : blocks) {
            Content c = m.get(b);
            if (c != null) {
                s += c.water;
                any[0] = true;
            }
        }
        return s;
    }

    // ------------------------------------------------------------------ bands
    /** The band of v: the first i with v < bounds[i], else bounds.length. */
    static int band(double v, double[] bounds) {
        int i = 0;
        while (i < bounds.length && v >= bounds[i]) i++;
        return i;
    }

    /** How far v is inside band b (with hysteresis eps). */
    static double bandMargin(double v, int b, double[] bounds, double eps) {
        double m = INF;
        if (b > 0) m = Math.min(m, v - bounds[b - 1] + eps);
        if (b < bounds.length) m = Math.min(m, bounds[b] - v + eps);
        return m;
    }

    @Override
    public String toString() {
        return kind.id + "#" + id;
    }
}
