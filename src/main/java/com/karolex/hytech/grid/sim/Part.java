package com.karolex.hytech.grid.sim;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.Conductor;
import com.karolex.hytech.grid.api.Domain;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.ElementSpec;
import com.karolex.hytech.grid.api.PortSpec;
import com.karolex.hytech.grid.api.Reading;
import com.karolex.hytech.grid.api.WorldAction;
import com.karolex.hytech.solver.model.GridLaws;
import com.karolex.hytech.solver.model.Law;
import com.karolex.hytech.solver.model.Network;
import com.karolex.hytech.solver.num.IntList;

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
 *
 * In a network with phase angles ({@link Island#zones}) every electric junction and law has a twin node
 * for the imaginary parts; {@link #between}, {@link #change} and {@link Cur} take care of it, so that
 * most elements are written once. Limits, trips and looks go by magnitude: |I| = sqrt(re^2 + im^2) is not
 * linear in the states, but no guard needs that. The event search ({@link Segment}) evaluates every
 * {@link #margin} on samples of the exact closed form and bisects where one turns negative, just as it
 * does for powers U I and for piecewise margins; the magnitude is as continuous as its two parts.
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
    int[] portNode = new int[0], linkEdge = new int[0], linkEdgeIm = new int[0];
    /** Ports with a link; ports in a network with phase angles (null: none). Set by {@link Island#zones}. */
    boolean[] linked = new boolean[0], phasor;
    final IntList inside = new IntList(), outside = new IntList(), probes = new IntList();
    /** The first state slot in the island (valid after the island collected its states). */
    int slot = -1;

    /** A body touching a port: a resistor of `ohms` to earth until `until`. */
    static final class Touch {
        final int port;
        final double ohms, until;
        final UUID player;
        int node = -1, nodeIm = -1;

        Touch(int port, double ohms, double until, UUID player) {
            this.port = port;
            this.ohms = ohms;
            this.until = until;
            this.player = player;
        }
    }

    /**
     * A watched quantity: a current into a node through one of its edges (sign times the edge's current
     * variable) or a potential; with its imaginary part where there is one (imVar >= 0).
     */
    record Cur(int var, double sign, int imVar, double imSign) {
        /** The value, on a network with phase angles its real part. */
        double of(View v) {
            return sign * v.v(var);
        }

        double im(View v) {
            return imVar < 0 ? 0 : imSign * v.v(imVar);
        }

        double mag(View v) {
            return imVar < 0 ? Math.abs(of(v)) : Math.hypot(of(v), im(v));
        }

        /** For readings: the plain value with its sign, or the magnitude of a phasor. */
        double shown(View v) {
            return imVar < 0 ? of(v) : mag(v);
        }
    }

    /** |Ua - Ub|. */
    static double volts(View v, Cur a, Cur b) {
        double re = a.of(v) - b.of(v);
        return a.imVar < 0 && b.imVar < 0 ? Math.abs(re) : Math.hypot(re, a.im(v) - b.im(v));
    }

    /** Ua - Ub, or its magnitude for phasors. */
    static double shownVolts(View v, Cur a, Cur b) {
        return a.imVar < 0 && b.imVar < 0 ? a.of(v) - b.of(v) : volts(v, a, b);
    }

    /** The power (Ua - Ub) I, for phasors Re((Ua - Ub) conj I). */
    static double power(View v, Cur a, Cur b, Cur i) {
        double p = (a.of(v) - b.of(v)) * i.of(v);
        return i.imVar < 0 ? p : p + (a.im(v) - b.im(v)) * i.im(v);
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
        linkEdgeIm = linkEdge.clone();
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
            else portNode[i] = p.conductor() == Conductor.WATER ? junction(p.elevation(), outside) : wireJunction(phasor != null && phasor[i], outside);
        }
    }

    /**
     * The first port of port i's terminal if that comes before i, else -1. Electric ports of a device with
     * the same role are one terminal, whatever their conductors (a wire on a pole and a cable with both), and
     * so are water ports with the same role. Only ports on the same face and of the same conductor are, when
     * they have no role, for a relay (whose coil and contact have two ends each) and for a distribution box
     * (it has resistance between its faces). A splitter has resistance between its cable and its wires, so
     * there the conductor counts. A pole's line ends ("1L1", "2L1") belong to its conductors ("L1").
     */
    final int twin(int i) {
        if (kind.shape != ElementKind.Shape.DEVICE) return -1;
        PortSpec p = ports.get(i);
        String role = terminalRole(p.role());
        boolean byFace = role.isEmpty() || kind == ElementKind.RELAY || kind == ElementKind.DISTRIBUTOR;
        boolean anyConductor = !byFace && kind != ElementKind.SPLITTER && p.conductor().domain == Domain.ELECTRIC;
        for (int k = 0; k < i; k++) {
            PortSpec q = ports.get(k);
            if (q.conductor() != p.conductor() && !(anyConductor && q.conductor().domain == Domain.ELECTRIC)) continue;
            if (byFace && q.face() != p.face()) continue;
            if (role.equalsIgnoreCase(terminalRole(q.role()))) return k;
        }
        return -1;
    }

    private String terminalRole(String r) {
        return kind == ElementKind.POLE && r.length() > 1 && (r.charAt(0) == '1' || r.charAt(0) == '2') ? r.substring(1) : r;
    }

    /** Whether something is linked to the terminal whose first port is `port`. */
    final boolean isLinked(int port) {
        if (port < 0) return false;
        for (int i = 0; i < linked.length; i++) if (linked[i] && (i == port || twin(i) == port)) return true;
        return false;
    }

    /** The parameter phases, 1 if the kind has none. */
    final int phases() {
        Double d = params.getOrDefault("phases", kind.defaults().get("phases"));
        return d == null ? 1 : Math.max(1, Math.min(3, (int) Math.round(d)));
    }

    /** A source with more than one phase angle on linked terminals. */
    boolean polyphase() {
        return false;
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
        t.node = body(portNode[t.port], t.ohms);
        int im = isl.im(portNode[t.port]);
        if (im >= 0) t.nodeIm = body(im, t.ohms);
    }

    private int body(int junction, double ohms) {
        int n = isl.net.addNode(new com.karolex.hytech.solver.model.GridLaws.Earth(0, ohms), 0, 0);
        isl.net.connect(junction, n);
        return n;
    }

    final void removeBody(Touch t) {
        if (t.node >= 0 && isl.net.alive(t.node)) isl.net.removeNode(t.node);
        if (t.nodeIm >= 0 && isl.net.alive(t.nodeIm)) isl.net.removeNode(t.nodeIm);
        t.node = t.nodeIm = -1;
    }

    // ------------------------------------------------------------------ helpers for the inside
    /** A water junction leaking to `target`. */
    final int junction(double target, IntList owner) {
        return isl.junction(target, LEAK_WATER, owner);
    }

    /** An electric junction leaking to earth; `phasor`: with a twin for the imaginary parts. */
    final int wireJunction(boolean phasor, IntList owner) {
        int j = isl.junction(0, LEAK_ELECTRIC, owner);
        isl.wires.add(j);
        if (phasor) isl.setIm(j, isl.junction(0, LEAK_ELECTRIC, owner));
        return j;
    }

    final int node(Law l) {
        int n = isl.net.addNode(l, 0, 0);
        inside.add(n);
        return n;
    }

    /** A two-edge law from a to b: a is its edge 1, b its edge 2; with a twin for the imaginary parts if both have one. */
    final int between(Law l, int a, int b) {
        return on(l, a, b);
    }

    /** A law on these junctions in order, with a twin ({@link #quadrature}) if all of them have one. */
    final int on(Law l, int... junctions) {
        int n = node(l);
        boolean twin = true;
        for (int k = 0; k < junctions.length; k++) {
            if (k == 0) isl.net.connect(junctions[k], n);
            else isl.net.connect(n, junctions[k]);
            twin &= isl.im(junctions[k]) >= 0;
        }
        if (!twin) return n;
        int m = node(quadrature(l));
        for (int k = 0; k < junctions.length; k++) {
            if (k == 0) isl.net.connect(isl.im(junctions[k]), m);
            else isl.net.connect(m, isl.im(junctions[k]));
        }
        isl.setIm(n, m);
        return n;
    }

    /** The law for the imaginary parts that goes with the law l of the real parts. */
    Law quadrature(Law l) {
        return GridLaws.quadrature(l);
    }

    /** Sets a node's law and its twin's; false if they are that already. */
    final boolean setLaw(int node, Law l) {
        if (node < 0 || !isl.net.alive(node)) return false;
        boolean changed = set(node, l);
        int m = isl.im(node);
        return m < 0 ? changed : set(m, quadrature(l)) | changed;
    }

    private boolean set(int node, Law l) {
        if (isl.net.law(node).describe().equals(l.describe())) return false;
        isl.net.setLaw(node, l);
        return true;
    }

    /** Switches a node (and its twin) to the law of another piece. */
    final void change(int node, Law l) {
        isl.net.setLaw(node, l);
        int m = isl.im(node);
        if (m >= 0) isl.net.setLaw(m, quadrature(l));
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
        int m = isl.im(node);
        return m < 0 ? cur(node, j, -1, 0) : cur(node, j, m, j);
    }

    /** The current into a node through its edge j, its imaginary part through edge jIm of nodeIm (-1: none). */
    final Cur cur(int node, int j, int nodeIm, int jIm) {
        int e = isl.net.port(node, j), f = nodeIm < 0 ? -1 : isl.net.port(nodeIm, jIm);
        Cur c = new Cur(isl.net.varI(e), isl.net.sign(node, e), f < 0 ? -1 : isl.net.varI(f), f < 0 ? 0 : isl.net.sign(nodeIm, f));
        watch(c);
        return c;
    }

    /** The potential of an electric junction, watched. */
    final Cur vol(int junction) {
        Cur c = new Cur(isl.potVar(junction), 1, isl.potIm(junction), 1);
        watch(c);
        return c;
    }

    private void watch(Cur c) {
        probes.add(c.var);
        if (c.imVar >= 0) probes.add(c.imVar);
    }

    /**
     * The first port of phase k (1 to 3; 0: the neutral) on one side of a device, or -1. Roles: side + "L1"
     * (or "A"), "L2", "L3" and "N" (or "B"): "a", "L2", "priA", "inL3", "acN".
     */
    final int phase(String side, int k) {
        String r = side + (k == 0 ? "N" : "L" + k), s = k == 0 ? side + "B" : k == 1 ? side + "A" : r;
        for (int i = 0; i < ports.size(); i++) {
            PortSpec p = ports.get(i);
            if (p.conductor().domain == Domain.ELECTRIC && (r.equalsIgnoreCase(p.role()) || s.equalsIgnoreCase(p.role()))) return i;
        }
        return -1;
    }

    /**
     * Index of the port with this role (an electric one of any conductor, if there is none of c), else the
     * first port of the nth terminal with the conductor among the ports without a role, else -1. An empty
     * role matches by position only.
     */
    final int port(String role, Conductor c, int nth) {
        if (!role.isEmpty()) {
            for (int i = 0; i < ports.size(); i++)
                if (role.equalsIgnoreCase(ports.get(i).role()) && ports.get(i).conductor() == c) return i;
            for (int i = 0; i < ports.size(); i++)
                if (role.equalsIgnoreCase(ports.get(i).role()) && c.domain == Domain.ELECTRIC
                        && ports.get(i).conductor().domain == Domain.ELECTRIC) return i;
        }
        int k = 0;
        for (int i = 0; i < ports.size(); i++) {
            if (ports.get(i).conductor() == c && (role.isEmpty() || ports.get(i).role().isEmpty()) && twin(i) < 0) {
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
        return port >= 0 ? portNode[port] : water ? junction(yLow, inside) : wireJunction(false, inside);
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

    /**
     * The pieces of a pipe's leaks, asked only once all other pieces agree with the solution: while a drain
     * or a crest still has the wrong piece, the pressures on the way there mean nothing.
     */
    boolean fixLeaks(View v) {
        return false;
    }

    /** The pressure of a pipe over its burst pressure (above 1 it tears). */
    double overPressure(View v) {
        return 0;
    }

    /** Tears the pipe open where the pressure is highest. */
    void tear(View v, double t) {
    }

    /** Sends again what the world shows of the element and may have forgotten (after a load). */
    void resend() {
        if (sent != null && !kind.looks.isEmpty() && !sent.equals(kind.looks.get(0)))
            isl.sim.emit(new WorldAction.SetLook(id, blocks, sent));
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

    /** Takes the element out of service: too much pressure, its blocks break with a splash. */
    final void burst(String reason) {
        if (burnt) return;
        burnt = true;
        removeInside();
        isl.sim.emit(new WorldAction.Burst(id, blocks, reason));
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

    /** The electric ports that belong to one network whatever its switches do (for the phase angles). */
    void couple(Island.Joiner j) {
        conduct(j);
    }

    // ------------------------------------------------------------------ readings
    final Reading read(View v, double t) {
        int n = ports.size();
        double[] pot = new double[n], flow = new double[n], potIm = new double[n], flowIm = new double[n];
        Network net = isl.net;
        for (int i = 0; i < n; i++) {
            pot[i] = v.v(isl.potVar(portNode[i]));
            int e = linkEdge[i];
            flow[i] = e >= 0 && net.edgeAlive(e) ? net.sign(portNode[i], e) * v.v(net.varI(e)) : 0;
            int im = ports.get(i).conductor() == Conductor.WATER ? -1 : isl.im(portNode[i]);
            if (im < 0) continue;
            potIm[i] = v.v(isl.potVar(im));
            e = linkEdgeIm[i];
            flowIm[i] = e >= 0 && net.edgeAlive(e) ? net.sign(im, e) * v.v(net.varI(e)) : 0;
        }
        openPhases(v, pot, potIm);
        Map<String, Double> m = new LinkedHashMap<>();
        values(v, t, m);
        if (electric()) {
            m.put("ac", ac ? 1.0 : 0.0);
            if (ac) m.putIfAbsent("frequency", isl.frequency(acRoot, v));
        }
        return new Reading(id, kind, t, pot, flow, Map.copyOf(m), burnt, potIm, flowIm);
    }

    /** A machine fills in the voltage of phases nobody is connected to, which the network leaves out. */
    void openPhases(View v, double[] pot, double[] potIm) {
    }

    /** The port whose junction carries the voltage that a reading shows at `port`. */
    int base(int port) {
        return port;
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
