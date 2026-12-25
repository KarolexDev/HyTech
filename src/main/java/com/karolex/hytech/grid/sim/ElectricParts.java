package com.karolex.hytech.grid.sim;

import java.util.List;
import java.util.Map;

import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.Conductor;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.ElementSpec;
import com.karolex.hytech.grid.api.WorldAction;
import com.karolex.hytech.solver.model.GridLaws.Bridge;
import com.karolex.hytech.solver.model.GridLaws.Conduction;
import com.karolex.hytech.solver.model.GridLaws.Converter;
import com.karolex.hytech.solver.model.GridLaws.Earth;
import com.karolex.hytech.solver.model.GridLaws.Emf;
import com.karolex.hytech.solver.model.GridLaws.Drives;
import com.karolex.hytech.solver.model.GridLaws.Flow;
import com.karolex.hytech.solver.model.GridLaws.PolyBridge;
import com.karolex.hytech.solver.model.GridLaws.PolyEmf;
import com.karolex.hytech.solver.model.Law;
import com.karolex.hytech.solver.model.Laws.Resistor;
import com.karolex.hytech.solver.model.Laws.Switch;
import com.karolex.hytech.solver.num.IntList;

/**
 * The electric elements. U in V (RMS on AC islands), I in A, R in Ohm, P in W, charge in A s.
 * On networks with phase angles U and I are phasors: the laws hold for the real and the imaginary parts, and
 * limits, trips and looks go by the magnitudes (see {@link Part}).
 */
final class ElectricParts {
    private ElectricParts() {
    }

    /** A closed contact (CONTACT Ohm) or an open one. */
    static Law contact(boolean closed) {
        return closed ? new Resistor(Part.CONTACT) : new Switch(false);
    }

    /** Every electric conductor. */
    static final Conductor[] ELECTRIC = {Conductor.WIRE, Conductor.CABLE_A, Conductor.CABLE_B, Conductor.CABLE_L2, Conductor.CABLE_L3};

    /** Joins the ports of each conductor (wire, or cable a, b, l2, l3) among themselves. */
    static void byConductor(Part p, Island.Joiner j) {
        for (Conductor c : ELECTRIC) {
            int first = -1;
            for (int i = 0; i < p.ports.size(); i++) {
                if (p.ports.get(i).conductor() != c) continue;
                if (first < 0) first = i;
                else j.join(p, first, i);
            }
        }
    }

    /** Elements whose resistors burn out above maxCurrent. */
    abstract static class Conductors extends Part {
        Cur[] curs = new Cur[0];
        private double maxCurrent;

        Conductors(ElementSpec s) {
            super(s, 0);
        }

        void watch(int[] laws) {
            Cur[] c = java.util.Arrays.copyOf(curs, curs.length + laws.length);
            for (int i = 0; i < laws.length; i++) c[curs.length + i] = cur(laws[i], 0);
            curs = c;
            maxCurrent = p("maxCurrent");
        }

        @Override
        void refresh() {
            maxCurrent = p("maxCurrent");
        }

        double maxI(View v) {
            double m = 0;
            for (Cur c : curs) m = Math.max(m, c.mag(v));
            return m;
        }

        @Override
        public double margin(View v) {
            return burnt || curs.length == 0 ? INF : maxCurrent - maxI(v);
        }

        @Override
        public void monitor(IntList vars) {
            if (!burnt) vars.addAll(probes);
        }

        @Override
        boolean limits(View v, double t) {
            if (burnt || curs.length == 0 || maxI(v) <= maxCurrent) return false;
            burn("current above " + maxCurrent + " A", t);
            return true;
        }

        @Override
        void values(View v, Map<String, Double> m) {
            if (!burnt) m.put("current", maxI(v));
        }
    }

    /**
     * WIRE (n blocks): U_1 - U_2 = n r I. CABLE: the same for each of its conductors (2 to 4).
     * Burns out above maxCurrent.
     */
    static final class Wire extends Conductors {
        Wire(ElementSpec s) {
            super(s);
        }

        @Override
        void buildInside() {
            curs = new Cur[0];
            double R = p("r") * Math.max(1, blocks.size());
            for (Conductor c : ELECTRIC)
                watch(WaterParts.chain(this, c, R));
        }

        @Override
        void conduct(Island.Joiner j) {
            byConductor(this, j);
        }
    }

    /**
     * WIRE_JUNCTION, CABLE_JUNCTION: per conductor a center node (Kirchhoff) joined to each port by
     * r / 2. Burns out above maxCurrent in a leg.
     */
    static final class Junction extends Conductors {
        Junction(ElementSpec s) {
            super(s);
        }

        @Override
        void buildInside() {
            curs = new Cur[0];
            for (Conductor c : ELECTRIC)
                watch(WaterParts.star(this, c, p("r") / 2));
        }

        @Override
        void conduct(Island.Joiner j) {
            byConductor(this, j);
        }
    }

    /** SPLITTER: cable a to wire "a" and cable b to wire "b", each through r. Burns out above maxCurrent. */
    static final class Splitter extends Conductors {
        private int ca, cb, wa, wb;

        Splitter(ElementSpec s) {
            super(s);
        }

        @Override
        void buildInside() {
            curs = new Cur[0];
            ca = port("a", Conductor.CABLE_A, 0);
            cb = port("b", Conductor.CABLE_B, 0);
            wa = port("a", Conductor.WIRE, 0);
            wb = port("b", Conductor.WIRE, 1);
            int la = between(new Resistor(p("r")), at(ca), at(wa));
            int lb = between(new Resistor(p("r")), at(cb), at(wb));
            watch(new int[]{la, lb});
        }

        @Override
        void conduct(Island.Joiner j) {
            j.join(this, ca, wa);
            j.join(this, cb, wb);
        }
    }

    /** GROUND: every side's terminal to earth through r: U - r I_in = 0. */
    static final class Ground extends Part {
        Ground(ElementSpec s) {
            super(s, 0);
        }

        @Override
        void buildInside() {
            for (int i = 0; i < ports.size(); i++)
                if (twin(i) < 0) on(new Earth(0, p("r")), portNode[i]);
        }

        @Override
        void refresh() {
            for (int i = 0; i < inside.size; i++) setLaw(inside.get(i), new Earth(0, p("r")));
        }
    }

    /**
     * RESISTOR: U_a - U_b = ohms I (terminals "a" and "b", each a wire or a pole of a cable); explodes above maxPower. BULB, SIREN, TESLA_COIL: the same with
     * looks by P = U I, and they burn out above maxPower (a bulb takes the look Burnt). Bulb: Off
     * below 1 % of ratedPower, else L1 .. L15 with the level round(15 P / ratedPower). The others: On
     * from half their ratedPower.
     */
    static final class Load extends Part {
        private int law = -1;
        private Cur i, u1, u2;
        private int band;
        private double[] bands = {};

        Load(ElementSpec s) {
            super(s, 0);
        }

        /** The powers at which the look changes. */
        private double[] bounds() {
            return switch (kind) {
                case BULB -> {
                    double[] b = new double[15];
                    b[0] = 0.01 * p("ratedPower");
                    for (int n = 2; n <= 15; n++) b[n - 1] = (n - 0.5) / 15 * p("ratedPower");
                    yield b;
                }
                case SIREN, TESLA_COIL -> new double[]{0.5 * p("ratedPower")};
                default -> new double[0];
            };
        }

        @Override
        void buildInside() {
            int ja = at(port("a", Conductor.WIRE, 0)), jb = at(port("b", Conductor.WIRE, 1));
            law = between(new Resistor(p("ohms")), ja, jb);
            u1 = vol(ja);
            u2 = vol(jb);
            i = cur(law, 0);
            bands = bounds();
        }

        @Override
        void refresh() {
            setLaw(law, new Resistor(p("ohms")));
            bands = bounds();
        }

        /** A burnt bulb stays burnt when it is turned; the others are gone by then. */
        @Override
        void inherit(Part old) {
            super.inherit(old);
            burnt = kind == ElementKind.BULB && old.burnt;
        }

        double power(View v) {
            return burnt ? 0 : power(v, u1, u2, i);
        }

        @Override
        public double margin(View v) {
            if (burnt) return INF;
            double P = Math.abs(power(v)), m = p("maxPower") - P;
            return bands.length == 0 ? m : Math.min(m, bandMargin(P, band, bands, 1e-6 * p("ratedPower")));
        }

        @Override
        public void monitor(IntList vars) {
            if (!burnt) vars.addAll(probes);
        }

        @Override
        boolean limits(View v, double t) {
            if (burnt || Math.abs(power(v)) <= p("maxPower")) return false;
            burn("power above " + p("maxPower") + " W", t);
            return true;
        }

        @Override
        void looks(View v, double t) {
            if (bands.length == 0 || burnt) return;
            band = band(Math.abs(power(v)), bands);
            want = kind.looks.get(band);
        }

        @Override
        void values(View v, Map<String, Double> m) {
            m.put("power", power(v));
            if (burnt) return;
            m.put("current", i.shown(v));
            m.put("volts", shownVolts(v, u1, u2));
        }
    }

    /**
     * SWITCH (on), BREAKER and FUSE (closed): a closed contact (CONTACT Ohm) or open (I = 0). A
     * breaker trips (look Tripped) and a fuse blows (look Blown) when |I| exceeds tripCurrent, before
     * any overload at the same moment burns something.
     *
     * The contact lies between the terminals "1" and "2" (a wire, or the pole A of a cable); the neutral of a cable,
     * role "n" on both ends, is one terminal and passes straight through. Phases L2 and L3, if the device has
     * them ("1L2", "2L2", ...), get contacts of their own that move together.
     */
    static final class Contact extends Part {
        /** One contact, or one per phase of a cable, all moving together; their first ports on both sides. */
        private int[] laws = new int[0], from = new int[0], to = new int[0];
        private Cur[] is = new Cur[0];

        Contact(ElementSpec s) {
            super(s, 0);
            showState();
        }

        /** A switch's look is the player's. */
        private void showState() {
            if (kind != ElementKind.SWITCH) want = kind.looks.get(closed() ? 0 : 1);
        }

        /** A blown fuse stays blown when it is turned (a breaker's look carries its state). */
        @Override
        void inherit(Part old) {
            super.inherit(old);
            if (kind == ElementKind.FUSE) params.put("closed", old.p("closed"));
            showState();
        }

        boolean closed() {
            return p(kind == ElementKind.SWITCH ? "on" : "closed") > 0.5;
        }

        @Override
        void buildInside() {
            find();
            laws = new int[from.length];
            is = new Cur[from.length];
            for (int k = 0; k < laws.length; k++) {
                laws[k] = between(contact(closed()), at(from[k]), at(to[k]));
                is[k] = cur(laws[k], 0);
            }
        }

        private void find() {
            int n = 1;
            from = new int[3];
            to = new int[3];
            from[0] = port("1", Conductor.WIRE, 0);
            to[0] = port("2", Conductor.WIRE, 1);
            if (from[0] < 0) from[0] = phase("1", 1);
            if (to[0] < 0) to[0] = phase("2", 1);
            for (int k = 2; k <= 3; k++) {
                int a = phase("1", k), b = phase("2", k);
                if (a < 0 && b < 0) continue;
                from[n] = a;
                to[n++] = b;
            }
            from = java.util.Arrays.copyOf(from, n);
            to = java.util.Arrays.copyOf(to, n);
        }

        /** The largest current through a contact. */
        private double amps(View v) {
            double m = 0;
            for (Cur c : is) m = Math.max(m, c.mag(v));
            return m;
        }

        @Override
        void refresh() {
            for (int l : laws) setLaw(l, contact(closed()));
            showState();
        }

        @Override
        public double margin(View v) {
            if (burnt || kind == ElementKind.SWITCH || !closed()) return INF;
            return p("tripCurrent") - amps(v);
        }

        @Override
        public void monitor(IntList vars) {
            if (!burnt) vars.addAll(probes);
        }

        @Override
        boolean trips(View v, double t) {
            if (burnt || kind == ElementKind.SWITCH || !closed() || amps(v) <= p("tripCurrent")) return false;
            params.put("closed", 0.0);
            refresh();
            isl.sim.emit(new WorldAction.Notify(null, center(), kind == ElementKind.FUSE ? "Fuse blown" : "Breaker tripped"));
            return true;
        }

        @Override
        void conduct(Island.Joiner j) {
            if (closed()) couple(j);
        }

        @Override
        void couple(Island.Joiner j) {
            find();
            for (int k = 0; k < from.length; k++) if (from[k] >= 0 && to[k] >= 0) j.join(this, from[k], to[k]);
        }

        @Override
        void values(View v, Map<String, Double> m) {
            m.put(kind == ElementKind.SWITCH ? "on" : "closed", closed() ? 1.0 : 0.0);
            if (kind != ElementKind.SWITCH) m.put("tripCurrent", p("tripCurrent"));
            if (!burnt) m.put("current", amps(v));
        }
    }

    /**
     * RCD on a cable: a contact per conductor, from "inA" (or "inL1"), "inL2", "inL3", "inB" (or "inN") to the
     * "out" of the same name, closed together. The currents in through all conductors add up to zero, at any load
     * and with any phases; it trips (opens all, look Tripped) when the magnitude of their sum |I_1 + I_2 + I_3
     * + I_N|, the current that leaves the cable elsewhere, exceeds tripImbalance.
     */
    static final class Rcd extends Part {
        private static final int[] ORDER = {1, 0, 2, 3};
        private int[] laws = new int[0], in = new int[0], out = new int[0];
        private Cur[] is = new Cur[0];

        Rcd(ElementSpec s) {
            super(s, 0);
            want = closed() ? "Closed" : "Tripped";
        }

        boolean closed() {
            return p("closed") > 0.5;
        }

        private int end(String side, int k, int nth) {
            int i = phase(side, k);
            return i >= 0 || k > 1 ? i : port(side + (k == 1 ? "A" : "B"), k == 1 ? Conductor.CABLE_A : Conductor.CABLE_B, nth);
        }

        private void find() {
            int n = 0;
            in = new int[4];
            out = new int[4];
            for (int k : ORDER) {
                int a = end("in", k, 0), b = end("out", k, 1);
                if (a < 0 && b < 0) continue;
                in[n] = a;
                out[n++] = b;
            }
            in = java.util.Arrays.copyOf(in, n);
            out = java.util.Arrays.copyOf(out, n);
        }

        @Override
        void buildInside() {
            find();
            laws = new int[in.length];
            is = new Cur[in.length];
            for (int k = 0; k < laws.length; k++) {
                laws[k] = between(contact(closed()), at(in[k]), at(out[k]));
                is[k] = cur(laws[k], 0);
            }
        }

        @Override
        void refresh() {
            for (int l : laws) setLaw(l, contact(closed()));
            want = closed() ? "Closed" : "Tripped";
        }

        double imbalance(View v) {
            double re = 0, im = 0;
            for (Cur c : is) {
                re += c.of(v);
                im += c.im(v);
            }
            return Math.hypot(re, im);
        }

        @Override
        public double margin(View v) {
            return burnt || !closed() ? INF : p("tripImbalance") - imbalance(v);
        }

        @Override
        public void monitor(IntList vars) {
            if (!burnt) vars.addAll(probes);
        }

        @Override
        boolean trips(View v, double t) {
            if (burnt || !closed() || imbalance(v) <= p("tripImbalance")) return false;
            params.put("closed", 0.0);
            refresh();
            isl.sim.emit(new WorldAction.Notify(null, center(), "RCD tripped"));
            return true;
        }

        @Override
        void conduct(Island.Joiner j) {
            if (closed()) couple(j);
        }

        @Override
        void couple(Island.Joiner j) {
            find();
            for (int k = 0; k < in.length; k++) if (in[k] >= 0 && out[k] >= 0) j.join(this, in[k], out[k]);
        }

        @Override
        void values(View v, Map<String, Double> m) {
            m.put("closed", closed() ? 1.0 : 0.0);
            m.put("tripImbalance", p("tripImbalance"));
            if (!burnt) m.put("imbalance", imbalance(v));
        }
    }

    /**
     * Sources: a law from the terminal "lo" (its edge 1) to "hi" (edge 2). DC ones: minus to plus; they
     * burn out (or explode) after 2 s on an AC island. AC machines: b to a, so that U_a - U_b > 0
     * with a = L1; all AC of one island adds up in phase. The AC test sources too, if they have a cable face; with
     * wires only (as they were built before) they drive from a to b, which matters to nobody but their neighbours.
     */
    abstract static class Source extends Part implements Island.ElectricLike {
        final boolean acKind;
        int law = -1;
        Cur i1, uLo, uHi;
        /** The phases of a machine on a network with phase angles; else null, and the two-pole `law` holds. */
        Star star;

        Source(ElementSpec s, int states) {
            super(s, states);
            acKind = switch (kind) {
                case WIND_TURBINE, WATER_WHEEL, COMBUSTION_GENERATOR, AC_VOLTAGE_SOURCE, AC_CURRENT_SOURCE -> true;
                default -> false;
            };
        }

        private int lo() {
            int n = phase("", 0);
            if (machine() && n >= 0) return n;
            return switch (kind) {
                case WIND_TURBINE, WATER_WHEEL, COMBUSTION_GENERATOR -> port("b", Conductor.CABLE_B, 0);
                case AC_VOLTAGE_SOURCE, AC_CURRENT_SOURCE -> cabled() ? port("b", Conductor.WIRE, 1) : port("a", Conductor.WIRE, 0);
                default -> port("minus", Conductor.WIRE, 0);
            };
        }

        private boolean cabled() {
            for (var q : ports) if (q.conductor() != Conductor.WIRE) return true;
            return false;
        }

        /** An AC machine on a cable: "a" or "L1" ... "L3" against "b" or "N". */
        final boolean machine() {
            return kind == ElementKind.WIND_TURBINE || kind == ElementKind.WATER_WHEEL || kind == ElementKind.COMBUSTION_GENERATOR;
        }

        private int hi() {
            int a = phase("", 1);
            if (machine() && a >= 0) return a;
            return switch (kind) {
                case WIND_TURBINE, WATER_WHEEL, COMBUSTION_GENERATOR -> port("a", Conductor.CABLE_A, 0);
                case AC_VOLTAGE_SOURCE, AC_CURRENT_SOURCE -> cabled() ? port("a", Conductor.WIRE, 0) : port("b", Conductor.WIRE, 1);
                default -> port("plus", Conductor.WIRE, 1);
            };
        }

        /** The law between "lo" (edge 1) and "hi" (edge 2). */
        abstract Law law();

        @Override
        void buildInside() {
            int jl = at(lo()), jh = at(hi());
            law = between(law(), jl, jh);
            i1 = cur(law, 0);
            uLo = vol(jl);
            uHi = vol(jh);
        }

        @Override
        void refresh() {
            setLaw(law, law());
        }

        /** The current delivered: out through "hi", in through "lo". */
        double current(View v) {
            return burnt ? 0 : i1.of(v);
        }

        /** |I| (the largest phase current of a machine). */
        double amps(View v) {
            return burnt ? 0 : star != null ? star.maxAmps(v) : i1.mag(v);
        }

        double voltage(View v) {
            return uHi.of(v) - uLo.of(v);
        }

        @Override
        boolean burnsOnAc() {
            return !acKind;
        }

        @Override
        public int electricPort() {
            return hi();
        }

        @Override
        public boolean running() {
            return acKind;
        }

        @Override
        public double power(View v) {
            return burnt ? 0 : star != null ? -star.power(v) : power(v, uHi, uLo, i1);
        }

        @Override
        public double frequency(View v) {
            return acKind && !burnt && running() ? p("freq") : 0;
        }

        @Override
        public void monitor(IntList vars) {
            if (!burnt) vars.addAll(probes);
        }

        @Override
        void values(View v, Map<String, Double> m) {
            if (burnt) return;
            m.put("power", power(v));
            m.put("current", star != null ? star.maxAmps(v) : i1.shown(v));
            m.put("volts", star != null ? star.meanVolts(v) : shownVolts(v, uHi, uLo));
            if (acKind) m.put("frequency", frequency(v));
        }

        /** Burns the source above maxCurrent. */
        final boolean currentLimit(View v, double t) {
            if (burnt || amps(v) <= p("maxCurrent")) return false;
            burn("current above " + p("maxCurrent") + " A", t);
            return true;
        }
    }

    /** VOLTAGE_SOURCE, AC_VOLTAGE_SOURCE: U_hi - U_lo = volts - rInternal I; burns out above maxCurrent. */
    static final class VoltageSource extends Source {
        VoltageSource(ElementSpec s) {
            super(s, 0);
        }

        @Override
        Law law() {
            return new Emf(p("volts"), p("rInternal"));
        }

        @Override
        public double margin(View v) {
            return burnt ? INF : p("maxCurrent") - amps(v);
        }

        @Override
        boolean limits(View v, double t) {
            return currentLimit(v, t);
        }
    }

    /**
     * CURRENT_SOURCE, AC_CURRENT_SOURCE: I = amps out through "hi" while |U| <= maxVolts; beyond, it holds
     * U = +-maxVolts (behind 1 mOhm). Pieces CURRENT, HOLD_POS (left when I >= amps), HOLD_NEG
     * (left when I <= amps). On a network with phase angles the compliance is that of the voltage in phase
     * with its current, and it gives no current out of phase.
     */
    static final class CurrentSource extends Source {
        /** Pieces: the current, or the compliance held at +maxVolts or -maxVolts. */
        enum Mode { CURRENT, HOLD_POS, HOLD_NEG }

        private Mode mode = Mode.CURRENT;

        CurrentSource(ElementSpec s) {
            super(s, 0);
        }

        @Override
        Law quadrature(Law l) {
            return new Flow(0);
        }

        @Override
        Law law() {
            return switch (mode) {
                case CURRENT -> new Flow(p("amps"));
                case HOLD_POS -> new Emf(p("maxVolts"), 1e-3);
                case HOLD_NEG -> new Emf(-p("maxVolts"), 1e-3);
            };
        }

        private double pieceMargin(View v) {
            return switch (mode) {
                case CURRENT -> Math.min(p("maxVolts") - voltage(v), voltage(v) + p("maxVolts")) + EPS_V;
                case HOLD_POS -> p("amps") - current(v) + EPS_I;
                case HOLD_NEG -> current(v) - p("amps") + EPS_I;
            };
        }

        @Override
        public boolean fixPieces(View v) {
            if (burnt || pieceMargin(v) >= 0) return false;
            mode = mode != Mode.CURRENT ? Mode.CURRENT : voltage(v) > 0 ? Mode.HOLD_POS : Mode.HOLD_NEG;
            change(law, law());
            return true;
        }

        @Override
        public double margin(View v) {
            return burnt ? INF : pieceMargin(v);
        }
    }

    /**
     * SOLAR_PANEL, THERMAL_GENERATOR, WIND_TURBINE, WATER_WHEEL (driven by the world: `drive`), HAND_CRANK
     * and COMBUSTION_GENERATOR (driven at full while they have run time): an EMF E = volts * drive behind
     * rInternal that gives current but never takes any back. Pieces ON: U = E - rInternal I, I >= 0;
     * OFF: I = 0, U >= E. The DC ones pass current at E = 0 like a bypass diode, so that a shaded panel
     * does not cut its string; the AC ones are open below a drive of 0.01 and do not make their island
     * AC then. So a weaker AC machine beside a stronger one idles instead of being driven by it.
     * COMBUSTION_GENERATOR explodes when E I exceeds maxPower.
     *
     * An AC machine on a network with phase angles is a {@link PolyEmf}: `phases` EMFs E at 0, -120, +120 degrees,
     * each behind rInternal; it gives torque but takes none: overrun by a stronger grid it idles at the grid's
     * voltage. While only L1 of three phases has a cable it is the one-phase machine above.
     *
     * The stored quantity of the fuelled ones is the engine time at which the run time ends (0: none):
     * it passes whatever the load, so a timer is all it needs. While a COMBUSTION_GENERATOR is switched off (`on`) it
     * is minus the run time left.
     */
    static final class Driven extends Source {
        private static final double[] TURNS = {0.05, 0.35, 0.7}, HEAT = {0.05};
        /** AC machines are open below this drive. */
        private static final double IDLE = 0.01;
        private final boolean fuelled;
        private boolean on;

        Driven(ElementSpec s) {
            super(s, s.kind() == ElementKind.HAND_CRANK || s.kind() == ElementKind.COMBUSTION_GENERATOR ? 1 : 0);
            fuelled = st.length == 1;
        }

        @Override
        int stateCount() {
            return 0; // not a quantity of the network
        }

        /** Whether it is switched on (kinds without a switch are). */
        private boolean switchedOn() {
            return kind != ElementKind.COMBUSTION_GENERATOR || p("on") > 0.5;
        }

        /** The run time left at time t. */
        private double left(double t) {
            return st[0] > 0 ? Math.max(0, st[0] - t) : -st[0];
        }

        private void setLeft(double seconds, double t) {
            st[0] = seconds <= 0 ? 0 : switchedOn() ? t + seconds : -seconds;
        }

        @Override
        void refresh() {
            if (fuelled && st[0] != 0 && st[0] > 0 != switchedOn()) setLeft(left(isl.t0), isl.t0);
            super.refresh();
        }

        private double drive() {
            return fuelled ? (st[0] > 0 ? 1 : 0) : Math.max(0, Math.min(1, p("drive")));
        }

        private double emf() {
            return p("volts") * drive();
        }

        /** An AC machine at rest: open. */
        private boolean idle() {
            return acKind && drive() < IDLE;
        }

        @Override
        Law law() {
            if (star != null)
                return new PolyEmf(star.n, emf(), p("rInternal"), idle() ? Drives.OPEN : on ? Drives.DRIVING : Drives.FREE);
            return on && !idle() ? new Emf(emf(), p("rInternal")) : new Switch(false);
        }

        @Override
        boolean polyphase() {
            return machine() && !burnt && phases() > 1 && (isLinked(phase("", 2)) || isLinked(phase("", 3)));
        }

        /** The first electric port, of whatever phase. */
        @Override
        public int electricPort() {
            return machine() ? ports.isEmpty() ? -1 : 0 : super.electricPort();
        }

        @Override
        void buildInside() {
            star = machine() && phasor != null && phasor.length > 0 && phasor[0] ? Star.machine(this) : null;
            if (star == null) {
                super.buildInside();
                return;
            }
            law = node(law());
            star.connect(law);
        }

        /** The current in phase with the EMF, all phases together. */
        @Override
        double current(View v) {
            return burnt || star == null ? super.current(v) : star.torque(v);
        }

        @Override
        void openPhases(View v, double[] pot, double[] potIm) {
            if (!burnt && star == null && machine() && !idle()) Star.open(this, emf(), pot, potIm);
        }

        @Override
        int base(int port) {
            return !burnt && star == null && machine() && !idle() ? Star.base(this, port) : port;
        }

        @Override
        public boolean running() {
            return acKind && !idle();
        }

        @Override
        public double frequency(View v) {
            return super.frequency(v) * drive();
        }

        private double pieceMargin(View v) {
            if (idle()) return INF;
            return on ? current(v) + EPS_I
                    : (star != null ? star.emf(v, p("rInternal")) : voltage(v)) - emf() + EPS_V;
        }

        @Override
        public boolean fixPieces(View v) {
            if (burnt || pieceMargin(v) >= 0) return false;
            on = !on;
            change(law, law());
            return true;
        }

        private double limit() {
            return kind == ElementKind.COMBUSTION_GENERATOR ? p("maxPower") : INF;
        }

        @Override
        public double margin(View v) {
            return burnt ? INF : Math.min(pieceMargin(v), limit() - emf() * current(v));
        }

        @Override
        boolean limits(View v, double t) {
            if (burnt || emf() * current(v) <= limit()) return false;
            burn("power above " + limit() + " W", t);
            return true;
        }

        @Override
        void looks(View v, double t) {
            if (burnt || kind.looks.isEmpty()) return;
            double[] bounds = switch (kind) {
                case WIND_TURBINE, WATER_WHEEL -> TURNS;
                default -> HEAT;
            };
            want = kind.looks.get(band(drive(), bounds));
        }

        @Override
        boolean addFuel(double seconds, double t) {
            if (!fuelled) return false;
            boolean was = st[0] > 0;
            setLeft(Math.min(left(t) + seconds, p("maxFuel")), t);
            if (was == st[0] > 0) return false;
            refresh();
            return true;
        }

        @Override
        double timer() {
            return fuelled && !burnt && st[0] > 0 ? Math.min(super.timer(), st[0]) : super.timer();
        }

        @Override
        boolean timers(double t) {
            boolean changed = super.timers(t);
            if (!fuelled || burnt || st[0] <= 0 || st[0] > t) return changed;
            st[0] = 0;
            refresh();
            return true;
        }

        /** The run time and the drive belong to the place, not to the ports. */
        @Override
        void inherit(Part old) {
            super.inherit(old);
            if (kind == ElementKind.COMBUSTION_GENERATOR) params.put("on", old.p("on")); // stopped stays stopped
            if (fuelled) setLeft(((Driven) old).left(old.isl.t0), old.isl.t0);
            else params.put("drive", old.p("drive"));
        }

        @Override
        void values(View v, double t, Map<String, Double> m) {
            super.values(v, t, m);
            if (fuelled) {
                m.put("fuel", left(t));
                m.put("maxFuel", p("maxFuel"));
                m.put("on", switchedOn() ? 1.0 : 0.0);
            } else {
                m.put("drive", drive());
            }
            if (machine()) m.put("phases", (double) phases());
            m.put("emf", emf());
        }
    }

    /**
     * CAPACITOR: an EMF E = q / farads behind rInternal, from "minus" to "plus"; dq/dt = the charging
     * current. The charge may have either sign. Burns out when |E| exceeds maxVolts.
     */
    static final class Capacitor extends Source {
        Capacitor(ElementSpec s) {
            super(s, 1);
        }

        @Override
        Law law() {
            return new Emf(0, p("rInternal"));
        }

        @Override
        void states(List<StateDef> out) {
            out.add(new StateDef(this, 0, law, 1, new int[]{i1.var()}, new double[]{-i1.sign()}));
        }

        @Override
        double alpha(int i) {
            return 1 / p("farads");
        }

        private double emf(View v) {
            return x(v, 0) / p("farads");
        }

        @Override
        public double margin(View v) {
            return burnt ? INF : p("maxVolts") - Math.abs(emf(v));
        }

        @Override
        boolean limits(View v, double t) {
            if (margin(v) >= 0) return false;
            burn("voltage above " + p("maxVolts") + " V", t);
            return true;
        }

        @Override
        void values(View v, Map<String, Double> m) {
            super.values(v, m);
            m.put("charge", burnt ? 0 : x(v, 0));
            m.put("emf", burnt ? 0 : emf(v));
        }

        @Override
        void spread(Map<BlockPos, Content> m) {
            spreadCharge(this, m);
        }

        @Override
        boolean collect(Map<BlockPos, Content> m) {
            return collectCharge(this, m);
        }
    }

    /** The charge st[0], in equal parts over the blocks. */
    static void spreadCharge(Part p, Map<BlockPos, Part.Content> m) {
        for (BlockPos b : p.blocks) m.computeIfAbsent(b, k -> new Part.Content()).charge += p.st[0] / p.blocks.size();
    }

    static boolean collectCharge(Part p, Map<BlockPos, Part.Content> m) {
        boolean any = false;
        double q = 0;
        for (BlockPos b : p.blocks) {
            Part.Content c = m.get(b);
            if (c != null) {
                q += c.charge;
                any = true;
            }
        }
        if (any) p.st[0] = q;
        return any;
    }

    /**
     * BATTERY: an EMF E(q) = emptyVolts + (fullVolts - emptyVolts) q / capacity behind rInternal,
     * from "minus" to "plus"; the charge q is the stored quantity, dq/dt = the charging current.
     * Pieces: NORMAL; EMPTY_ON (q <= 0, charging) and EMPTY_OFF (q <= 0, open while it would
     * discharge); FULL_ON (q >= capacity, discharging) and FULL_OFF (open while it would charge).
     * Explodes above maxCurrent.
     */
    static final class Battery extends Source {
        /** The pieces listed above: _ON conducts away from the bound, _OFF is open. */
        enum Mode { NORMAL, EMPTY_ON, EMPTY_OFF, FULL_ON, FULL_OFF }

        private Mode mode = Mode.NORMAL;

        Battery(ElementSpec s) {
            super(s, 1);
            st[0] = p("soc") * p("capacity");
        }

        private boolean conducting() {
            return mode != Mode.EMPTY_OFF && mode != Mode.FULL_OFF;
        }

        @Override
        Law law() {
            return conducting() ? new Emf(0, p("rInternal")) : new Switch(false);
        }

        @Override
        void states(List<StateDef> out) {
            out.add(new StateDef(this, 0, conducting() ? law : -1, 1, new int[]{i1.var()}, new double[]{-i1.sign()}));
        }

        @Override
        double alpha(int i) {
            return (p("fullVolts") - p("emptyVolts")) / p("capacity");
        }

        @Override
        double beta(int i) {
            return p("emptyVolts");
        }

        private double emf(double q) {
            return alpha(0) * q + beta(0);
        }

        private double pieceMargin(View v) {
            double q = x(v, 0), cap = p("capacity");
            return switch (mode) {
                case NORMAL -> Math.min(q + EPS_X, cap - q + EPS_X);
                case EMPTY_ON -> Math.min(EPS_X - q, -current(v) + EPS_I);
                case EMPTY_OFF -> Math.min(EPS_X - q, emf(q) - voltage(v) + EPS_V);
                case FULL_ON -> Math.min(q - cap + EPS_X, current(v) + EPS_I);
                case FULL_OFF -> Math.min(q - cap + EPS_X, voltage(v) - emf(q) + EPS_V);
            };
        }

        @Override
        public boolean fixPieces(View v) {
            if (burnt || pieceMargin(v) >= 0) return false;
            double q = x(v, 0), cap = p("capacity");
            boolean was = conducting();
            if (q > 0 && q < cap) {
                mode = Mode.NORMAL;
            } else if (q <= 0) {
                boolean charging = was ? current(v) < 0 : voltage(v) > emf(q);
                mode = charging ? Mode.EMPTY_ON : Mode.EMPTY_OFF;
            } else {
                boolean discharging = was ? current(v) > 0 : voltage(v) < emf(q);
                mode = discharging ? Mode.FULL_ON : Mode.FULL_OFF;
            }
            if (was != conducting()) change(law, law());
            return true;
        }

        @Override
        public double margin(View v) {
            if (burnt) return INF;
            return Math.min(pieceMargin(v), p("maxCurrent") - amps(v));
        }

        @Override
        boolean limits(View v, double t) {
            return currentLimit(v, t);
        }

        @Override
        void values(View v, Map<String, Double> m) {
            super.values(v, m);
            double q = burnt ? st[0] : x(v, 0), cap = p("capacity");
            double c = Math.max(0, Math.min(cap, q));
            m.put("charge", c);
            m.put("soc", c / cap);
            m.put("capacity", cap);
            m.put("emf", emf(c));
        }

        @Override
        void spread(Map<BlockPos, Content> m) {
            spreadCharge(this, m);
        }

        @Override
        boolean collect(Map<BlockPos, Content> m) {
            return collectCharge(this, m);
        }
    }

    /**
     * RECTIFIER: from the AC cable (acA or acL1, acL2, acL3 against acB or acN) to the DC cable (plus = a, minus =
     * b) behind r: U_dc = |U_ac| - r I, I >= 0. Burns out above maxCurrent.
     *
     * With one phase a {@link Bridge} (pieces FORWARD, REVERSE, OFF). With several phases or phase angles |U_ac| is the
     * root of the sum of the |U_k|^2, U_k the phase voltages against the neutral: 230 V three-phase gives sqrt(3)
     * 230 = 398 V, the line voltage, as one phase gives 230 V. The phases share the current in proportion to
     * their voltages, so a balanced grid stays balanced with no neutral current, and lost phases just lower
     * U_dc. Pieces ON (the law's expansion at a direction, {@link PolyBridge}) and OFF.
     */
    static final class Rectifier extends Part {
        private int law = -1;
        private Cur i3, uA, uB, uP, uM;
        private Conduction state = Conduction.OFF;
        private Star star;
        private final Star.Direction dir = new Star.Direction();
        private boolean on;
        private double g;

        Rectifier(ElementSpec s) {
            super(s, 0);
        }

        private int ac(int k) {
            int i = phase("ac", k);
            return i >= 0 ? i : k == 1 ? port("acA", Conductor.CABLE_A, 0) : port("acB", Conductor.CABLE_B, 0);
        }

        private Law law() {
            return star == null ? new Bridge(p("r"), state)
                    : new PolyBridge(star.n, p("r"), on ? dir.c : new double[star.m], g, Star.LEAK, on);
        }

        @Override
        void buildInside() {
            int jp = at(port("plus", Conductor.CABLE_A, 1)), jm = at(port("minus", Conductor.CABLE_B, 1));
            star = Star.load(this, "ac", ac(0));
            state = Conduction.OFF;
            on = false;
            law = node(law());
            if (star != null) {
                star.connect(law);
            } else {
                int ja = at(ac(1)), jb = at(ac(0));
                isl.net.connect(ja, law);
                isl.net.connect(jb, law);
                uA = vol(ja);
                uB = vol(jb);
            }
            int e = isl.net.degree(law);
            isl.net.connect(jp, law);
            isl.net.connect(jm, law);
            i3 = cur(law, e);
            uP = vol(jp);
            uM = vol(jm);
        }

        @Override
        void refresh() {
            setLaw(law, law());
        }

        double current(View v) {
            return burnt ? 0 : -i3.of(v);
        }

        private double dc(View v) {
            return uP.of(v) - uM.of(v);
        }

        private double pieceMargin(View v) {
            if (star != null) {
                double[] u = star.volts(v);
                return on ? Math.min(current(v) + EPS_I, dir.margin(u)) : dc(v) - Star.norm(u) + EPS_V;
            }
            if (state != Conduction.OFF) return current(v) + EPS_I;
            return dc(v) - Math.abs(uA.of(v) - uB.of(v)) + EPS_V;
        }

        @Override
        public boolean fixPieces(View v) {
            if (burnt) return false;
            if (star != null) {
                double[] u = star.volts(v);
                if (pieceMargin(v) >= 0 && !(on && dir.stale(u))) return false;
                if (on && current(v) < -EPS_I) {
                    on = false;
                } else {
                    double I = on ? current(v) : 0.1 * Star.norm(u) / p("r");
                    on = true;
                    dir.take(u);
                    g = Math.max(Star.LEAK, I / Math.max(1e-6, Star.norm(u)));
                }
            } else {
                if (pieceMargin(v) >= 0) return false;
                state = state != Conduction.OFF ? Conduction.OFF
                        : uA.of(v) - uB.of(v) > 0 ? Conduction.FORWARD : Conduction.REVERSE;
            }
            isl.net.setLaw(law, law());
            return true;
        }

        @Override
        void looks(View v, double t) {
            dir.settled();
        }

        @Override
        public double margin(View v) {
            return burnt ? INF : Math.min(pieceMargin(v), p("maxCurrent") - Math.abs(current(v)));
        }

        @Override
        public void monitor(IntList vars) {
            if (!burnt) vars.addAll(probes);
        }

        @Override
        boolean limits(View v, double t) {
            if (burnt || Math.abs(current(v)) <= p("maxCurrent")) return false;
            burn("current above " + p("maxCurrent") + " A", t);
            return true;
        }

        @Override
        void conduct(Island.Joiner j) {
            j.join(this, port("plus", Conductor.CABLE_A, 1), port("minus", Conductor.CABLE_B, 1));
            for (int k = 1; k <= 3; k++) j.join(this, k == 1 ? ac(1) : phase("ac", k), ac(0));
        }

        @Override
        void values(View v, Map<String, Double> m) {
            if (burnt) return;
            m.put("current", current(v));
            m.put("power", dc(v) * current(v));
        }
    }

    /**
     * TRANSFORMER: per phase a {@link Converter} from (priA, priB) to (secA, secB), or (priL1, priN) and so on (the
     * neutrals are common: star to star): U_sec = U_pri / ratio - r I_sec, I_pri = I_sec / ratio. It works
     * while its island is AC (its two sides count as one, with one frequency) and is open otherwise. Burns out
     * above maxCurrent in a secondary phase.
     */
    static final class Transformer extends Part {
        private int[] laws = new int[0];
        private Cur[] is, u1, u3;
        private Cur u2, u4;

        Transformer(ElementSpec s) {
            super(s, 0);
        }

        private Law law() {
            return new Converter(1 / p("ratio"), p("r"), ac);
        }

        @Override
        void buildInside() {
            int[] a = new int[3], b = new int[3];
            int n = 0;
            for (int k = 1; k <= 3; k++) {
                int i = phase("pri", k), o = phase("sec", k);
                if (isLinked(i) || isLinked(o)) {
                    a[n] = i;
                    b[n++] = o;
                }
            }
            if (n == 0) {
                a[0] = port("priA", Conductor.CABLE_A, 0);
                b[0] = port("secA", Conductor.CABLE_A, 1);
                n = 1;
            }
            int pn = phase("pri", 0), sn = phase("sec", 0);
            int jp = at(pn >= 0 ? pn : port("priB", Conductor.CABLE_B, 0)), js = at(sn >= 0 ? sn : port("secB", Conductor.CABLE_B, 1));
            laws = new int[n];
            is = new Cur[n];
            u1 = new Cur[n];
            u3 = new Cur[n];
            for (int k = 0; k < n; k++) {
                int ja = at(a[k]), jb = at(b[k]);
                laws[k] = on(law(), ja, jp, jb, js);
                is[k] = cur(laws[k], 2);
                u1[k] = vol(ja);
                u3[k] = vol(jb);
            }
            u2 = vol(jp);
            u4 = vol(js);
        }

        @Override
        void refresh() {
            for (int l : laws) setLaw(l, law());
        }

        @Override
        boolean acChanged() {
            boolean ch = false;
            for (int l : laws) ch |= setLaw(l, law());
            return ch;
        }

        private double amps(View v) {
            double m = 0;
            if (!burnt) for (Cur c : is) m = Math.max(m, c.mag(v));
            return m;
        }

        @Override
        public double margin(View v) {
            return burnt ? INF : p("maxCurrent") - amps(v);
        }

        @Override
        public void monitor(IntList vars) {
            if (!burnt) vars.addAll(probes);
        }

        @Override
        boolean limits(View v, double t) {
            if (margin(v) >= 0) return false;
            burn("current above " + p("maxCurrent") + " A", t);
            return true;
        }

        @Override
        void values(View v, Map<String, Double> m) {
            if (burnt) return;
            double P = 0;
            for (int k = 0; k < is.length; k++) P -= power(v, u3[k], u4, is[k]);
            m.put("primaryVolts", shownVolts(v, u1[0], u2));
            m.put("volts", shownVolts(v, u3[0], u4));
            double I = is.length > 1 || is[0].imVar() >= 0 ? amps(v) : -is[0].of(v);
            m.put("current", I);
            m.put("primaryCurrent", I / p("ratio"));
            m.put("power", P);
            m.put("ratio", p("ratio"));
        }
    }

    /**
     * INVERTER: a {@link Converter} from the DC cable (plus, minus) to the AC cable (acA, acB):
     * U_ac = gain U_dc - r I_ac, I_dc = gain I_ac, while I_ac >= 0; off (no current) while
     * U_ac >= gain U_dc, so also with the DC reversed. Its AC side is always an AC island, its DC side is
     * not part of it. Burns out above maxCurrent on the AC side.
     */
    static final class Inverter extends Part implements Island.ElectricLike {
        private int law = -1, lawIm = -1, plus, minus, acA, acB;
        private Cur i3, u1, u2, u3, u4;
        private boolean on;

        Inverter(ElementSpec s) {
            super(s, 0);
        }

        private Law law() {
            return new Converter(p("gain"), p("r"), on);
        }

        /** Out of phase it is a bare resistance r, or open. */
        private Law quadrature() {
            return on ? new Resistor(p("r")) : new Switch(false);
        }

        @Override
        void buildInside() {
            plus = port("plus", Conductor.CABLE_A, 0);
            minus = port("minus", Conductor.CABLE_B, 0);
            acA = port("acA", Conductor.CABLE_A, 1);
            acB = port("acB", Conductor.CABLE_B, 1);
            int[] j = {at(plus), at(minus), at(acA), at(acB)};
            law = node(law());
            for (int k : j) isl.net.connect(k, law);
            int a = isl.im(j[2]), b = isl.im(j[3]);
            lawIm = -1;
            if (a >= 0 && b >= 0) {
                lawIm = node(quadrature());
                isl.net.connect(b, lawIm);
                isl.net.connect(lawIm, a);
            }
            i3 = cur(law, 2, lawIm, 1);
            u1 = vol(j[0]);
            u2 = vol(j[1]);
            u3 = vol(j[2]);
            u4 = vol(j[3]);
        }

        @Override
        void refresh() {
            setLaw(law, law());
            setLaw(lawIm, quadrature());
        }

        private double current(View v) {
            return burnt ? 0 : -i3.of(v);
        }

        private double pieceMargin(View v) {
            return on ? current(v) + EPS_I : u3.of(v) - u4.of(v) - p("gain") * (u1.of(v) - u2.of(v)) + EPS_V;
        }

        @Override
        public boolean fixPieces(View v) {
            if (burnt || pieceMargin(v) >= 0) return false;
            on = !on;
            change(law, law());
            if (lawIm >= 0) change(lawIm, quadrature());
            return true;
        }

        @Override
        public double margin(View v) {
            return burnt ? INF : Math.min(pieceMargin(v), p("maxCurrent") - i3.mag(v));
        }

        @Override
        public void monitor(IntList vars) {
            if (!burnt) vars.addAll(probes);
        }

        @Override
        boolean limits(View v, double t) {
            if (burnt || i3.mag(v) <= p("maxCurrent")) return false;
            burn("current above " + p("maxCurrent") + " A", t);
            return true;
        }

        @Override
        void conduct(Island.Joiner j) {
            j.join(this, plus, minus);
            j.join(this, acA, acB);
        }

        @Override
        public int electricPort() {
            return acA;
        }

        @Override
        public double power(View v) {
            return burnt ? 0 : -power(v, u3, u4, i3);
        }

        @Override
        public double frequency(View v) {
            return burnt ? 0 : p("freq");
        }

        @Override
        void values(View v, Map<String, Double> m) {
            if (burnt) return;
            m.put("dcVolts", u1.of(v) - u2.of(v));
            m.put("volts", shownVolts(v, u3, u4));
            m.put("current", i3.imVar() < 0 ? current(v) : i3.mag(v));
            m.put("power", power(v));
            m.put("frequency", frequency(v));
        }
    }

    /**
     * DIODE from "anode" to "cathode": U_a - U_c = r I while I >= 0 (on); off, I = 0, while
     * U_a <= U_c. On an AC island it blocks altogether (RMS values know no half waves; use a
     * rectifier), and it does not carry AC from one side to the other. Burns out above maxCurrent.
     */
    static final class Diode extends Part {
        private int law = -1, ua, uc;
        private Cur i;
        private boolean on;

        Diode(ElementSpec s) {
            super(s, 0);
        }

        private Law law() {
            return on && !ac ? new Resistor(p("r")) : new Switch(false);
        }

        @Override
        void buildInside() {
            int ja = at(port("anode", Conductor.WIRE, 0)), jc = at(port("cathode", Conductor.WIRE, 1));
            law = between(law(), ja, jc);
            i = cur(law, 0);
            ua = pot(ja);
            uc = pot(jc);
        }

        @Override
        void refresh() {
            setLaw(law, law());
        }

        @Override
        boolean acChanged() {
            return setLaw(law, law());
        }

        private double pieceMargin(View v) {
            if (ac) return INF;
            return on ? i.of(v) + EPS_I : v.v(uc) - v.v(ua) + EPS_V;
        }

        @Override
        public boolean fixPieces(View v) {
            if (burnt || pieceMargin(v) >= 0) return false;
            on = !on;
            change(law, law());
            return true;
        }

        @Override
        public double margin(View v) {
            return burnt ? INF : Math.min(pieceMargin(v), p("maxCurrent") - i.of(v));
        }

        @Override
        public void monitor(IntList vars) {
            if (!burnt) vars.addAll(probes);
        }

        @Override
        boolean limits(View v, double t) {
            if (burnt || i.of(v) <= p("maxCurrent")) return false;
            burn("current above " + p("maxCurrent") + " A", t);
            return true;
        }

        @Override
        void conduct(Island.Joiner j) {
        }

        @Override
        void values(View v, Map<String, Double> m) {
            if (burnt) return;
            m.put("on", on && !ac ? 1.0 : 0.0);
            m.put("current", i.of(v));
            m.put("volts", v.v(ua) - v.v(uc));
        }
    }

    /**
     * A contact moved by a measured quantity with hysteresis (relay, float switch). It moves on a
     * settled solution, and then rests for {@link #DWELL} s at least: a relay that cuts its own coil
     * buzzes at 1 / DWELL moves per second instead of stopping the clock.
     *
     * Stored: closed (0 or 1) and the time until which it rests; neither is a quantity of the network.
     */
    abstract static class Actuated extends Part {
        static final double DWELL = 0.1;
        private int contact = -1;
        private Cur i;
        /** It should move, but still rests. */
        private boolean waiting;

        Actuated(ElementSpec s) {
            super(s, 2);
        }

        @Override
        int stateCount() {
            return 0;
        }

        final boolean closed() {
            return st[0] > 0.5;
        }

        @Override
        abstract void couple(Island.Joiner j);

        /** How far the measured quantity is from moving the contact; negative: it should move. */
        abstract double hold(View v);

        final void buildContact(int a, int b) {
            contact = between(contact(closed()), at(a), at(b));
            i = cur(contact, 0);
        }

        @Override
        public double margin(View v) {
            return burnt || waiting ? INF : hold(v);
        }

        @Override
        public void monitor(IntList vars) {
            if (!burnt) vars.addAll(probes);
        }

        @Override
        boolean limits(View v, double t) {
            waiting = false;
            if (burnt || hold(v) >= 0) return false;
            if (t < st[1] - 1e-9) {
                waiting = true;
                return false;
            }
            st[0] = closed() ? 0 : 1;
            st[1] = t + DWELL;
            setLaw(contact, contact(closed()));
            return true;
        }

        @Override
        double timer() {
            return waiting ? Math.min(super.timer(), st[1]) : super.timer();
        }

        @Override
        void looks(View v, double t) {
            if (!burnt) want = kind.looks.get(closed() ? 1 : 0);
        }

        @Override
        void inherit(Part old) {
            super.inherit(old);
            st = old.st.clone();
        }

        @Override
        void values(View v, Map<String, Double> m) {
            m.put("closed", closed() ? 1.0 : 0.0);
            if (!burnt) m.put("current", i.mag(v));
        }
    }

    /**
     * RELAY: the coil is a resistor coilOhms between its NORTH and SOUTH ends; the contact between WEST
     * and EAST closes when |I_coil| exceeds pullCurrent and opens below half of it.
     */
    static final class Relay extends Actuated {
        private int coil = -1;
        private Cur ic;

        Relay(ElementSpec s) {
            super(s);
        }

        @Override
        void buildInside() {
            buildContact(terminal("contact", 0), terminal("contact", 1));
            coil = between(new Resistor(p("coilOhms")), at(terminal("coil", 0)), at(terminal("coil", 1)));
            ic = cur(coil, 0);
        }

        @Override
        void refresh() {
            setLaw(coil, new Resistor(p("coilOhms")));
        }

        @Override
        double hold(View v) {
            double I = ic.mag(v), pull = p("pullCurrent");
            return closed() ? I - pull / 2 : pull - I;
        }

        @Override
        void conduct(Island.Joiner j) {
            j.join(this, terminal("coil", 0), terminal("coil", 1));
            if (closed()) j.join(this, terminal("contact", 0), terminal("contact", 1));
        }

        @Override
        void couple(Island.Joiner j) {
            j.join(this, terminal("coil", 0), terminal("coil", 1));
            j.join(this, terminal("contact", 0), terminal("contact", 1));
        }

        @Override
        void values(View v, Map<String, Double> m) {
            super.values(v, m);
            if (!burnt) m.put("coilCurrent", ic.mag(v));
        }
    }

    /**
     * FLOAT_SWITCH: the contact closes when the head of the water below its floor y rises above y, and
     * opens again below y - 0.1. The head is read inside the neighbour, because the link's crest
     * shows nothing of water below the opening; no water flows.
     */
    static final class FloatSwitch extends Actuated {
        static final double FALL = 0.1;
        /** The potentials of the water below. */
        private final IntList heads = new IntList();

        FloatSwitch(ElementSpec s) {
            super(s);
        }

        @Override
        void buildInside() {
            heads.clear();
            buildContact(port("", Conductor.WIRE, 0), port("", Conductor.WIRE, 1));
        }

        @Override
        void linked(int port, int other) {
            if (ports.get(port).conductor() == Conductor.WATER && !burnt) heads.add(pot(other));
        }

        private double head(View v) {
            double h = Double.NEGATIVE_INFINITY;
            for (int k = 0; k < heads.size; k++) h = Math.max(h, v.v(heads.get(k)));
            return h;
        }

        @Override
        double hold(View v) {
            double H = head(v);
            return closed() ? H - (yLow - FALL) : yLow + EPS_H - H;
        }

        @Override
        void conduct(Island.Joiner j) {
            if (closed()) couple(j);
        }

        @Override
        void couple(Island.Joiner j) {
            j.join(this, port("", Conductor.WIRE, 0), port("", Conductor.WIRE, 1));
        }

        @Override
        void values(View v, Map<String, Double> m) {
            super.values(v, m);
            if (!burnt && heads.size > 0) m.put("head", head(v));
        }
    }

    /**
     * LINE between two poles: per conductor U_1 - U_2 = r length I, from "1L1" to "2L1" and so on. Burns out above
     * maxCurrent.
     */
    static final class Line extends Conductors {
        Line(ElementSpec s) {
            super(s);
        }

        @Override
        void buildInside() {
            curs = new Cur[0];
            for (int k = 0; k <= 3; k++) {
                int a = phase("1", k), b = phase("2", k);
                if (a >= 0 && b >= 0) watch(new int[]{between(new Resistor(p("r") * Math.max(0.1, p("length"))), at(a), at(b))});
            }
        }

        @Override
        void conduct(Island.Joiner j) {
            for (int k = 0; k <= 3; k++) j.join(this, phase("1", k), phase("2", k));
        }
    }

    /** POLE: every conductor is one terminal, at its foot and in its lines; nothing between them. A WALL_SWITCH has no ports at all. */
    static final class Pole extends Part {
        Pole(ElementSpec s) {
            super(s, 0);
        }

        @Override
        void buildInside() {
        }

        @Override
        void conduct(Island.Joiner j) {
        }
    }

    /**
     * DISTRIBUTOR: per conductor (role L1, L2, L3, N) a center joined to the terminal on each face by r / 2.
     * Burns out above maxCurrent in a leg.
     */
    static final class Distributor extends Conductors {
        Distributor(ElementSpec s) {
            super(s);
        }

        private IntList faces(int k) {
            IntList l = new IntList();
            for (int i = phase("", k); i >= 0 && i < ports.size(); i++)
                if (ports.get(i).role().equalsIgnoreCase(k == 0 ? "N" : "L" + k) && twin(i) < 0) l.add(i);
            return l;
        }

        @Override
        void buildInside() {
            curs = new Cur[0];
            for (int k = 0; k <= 3; k++) {
                IntList f = faces(k);
                if (f.size == 0) continue;
                int center = wireJunction(phasor != null && phasor[f.get(0)], inside);
                int[] legs = new int[f.size];
                for (int i = 0; i < legs.length; i++) legs[i] = between(new Resistor(p("r") / 2), portNode[f.get(i)], center);
                watch(legs);
            }
        }

        @Override
        void conduct(Island.Joiner j) {
            for (int k = 0; k <= 3; k++) {
                IntList f = faces(k);
                for (int i = 1; i < f.size; i++) j.join(this, f.get(0), f.get(i));
            }
        }
    }

    /**
     * METER: a player's multimeter in the circuit ({@link Meters}), + at its port 0. For amps a resistor of 0.01 Ohm whose
     * fuse blows above 10 A, before any other protection; for ohms a test source of {@link #TEST} V behind 100 kOhm,
     * which drives its current out through +.
     */
    static final class Probe extends Part {
        static final double SHUNT = 0.01, FUSE = 10, TEST = 1, R_TEST = 1e5;
        private final boolean ohms;
        private int law = -1;
        private Cur minus, plus;
        boolean blown;

        Probe(ElementSpec s) {
            super(s, 0);
            ohms = p("ohms") > 0.5;
        }

        private Law law() {
            return ohms ? new Emf(TEST, R_TEST) : blown ? new Switch(false) : new Resistor(SHUNT);
        }

        @Override
        void buildInside() {
            law = between(law(), portNode[1], portNode[0]);
            minus = cur(law, 0);
            plus = cur(law, 1);
        }

        /** The current through the meter from + to -. */
        Cur amps() {
            return plus;
        }

        /** What the test source alone does to the network, per volt of it. */
        double[] test() {
            return isl.response(new int[]{law}, 1, 1);
        }

        /** The test current out through + in a solution. */
        double testAmps(View v) {
            return minus.of(v);
        }

        @Override
        public double margin(View v) {
            return ohms || blown ? INF : FUSE - plus.mag(v);
        }

        @Override
        public void monitor(IntList vars) {
            vars.addAll(probes);
        }

        @Override
        boolean trips(View v, double t) {
            if (margin(v) >= 0) return false;
            blown = true;
            change(law, law());
            return true;
        }

        @Override
        void conduct(Island.Joiner j) {
            if (!ohms && !blown) couple(j);
        }

        @Override
        void couple(Island.Joiner j) {
            j.join(this, 0, 1);
        }
    }

    /**
     * OSCILLOSCOPE in a cable: r per conductor from "inL1" to "outL1" and so on. Values per phase x = L1, L2, L3 that
     * it has: "ux" the voltage of x against N on the "in" side, "ix" the current from "in" to "out"; on AC both
     * RMS magnitudes, with "uxPhase" and "ixPhase" their angles in degrees (-180 to 180); on DC the plain values with
     * their signs (phase 0). "iN" is the neutral's current. Burns out above maxCurrent.
     */
    static final class Scope extends Conductors {
        private final Cur[] u = new Cur[4], i = new Cur[4];

        Scope(ElementSpec s) {
            super(s);
        }

        @Override
        void buildInside() {
            curs = new Cur[0];
            for (int k = 0; k <= 3; k++) {
                u[k] = i[k] = null;
                int a = phase("in", k), b = phase("out", k);
                if (a < 0 || b < 0) continue;
                int law = between(new Resistor(p("r")), at(a), at(b));
                watch(new int[]{law});
                i[k] = curs[curs.length - 1];
                u[k] = vol(at(a));
            }
        }

        @Override
        void conduct(Island.Joiner j) {
            for (int k = 0; k <= 3; k++) j.join(this, phase("in", k), phase("out", k));
        }

        @Override
        void values(View v, Map<String, Double> m) {
            super.values(v, m);
            if (burnt) return;
            for (int k = 1; k <= 3; k++) {
                if (u[k] == null) continue;
                double re = u[k].of(v), im = u[k].im(v);
                if (u[0] != null) {
                    re -= u[0].of(v);
                    im -= u[0].im(v);
                }
                show(m, "uL" + k, re, im);
                show(m, "iL" + k, i[k].of(v), i[k].im(v));
            }
            if (i[0] != null) show(m, "iN", i[0].of(v), i[0].im(v));
        }

        private void show(Map<String, Double> m, String key, double re, double im) {
            m.put(key, ac ? Math.hypot(re, im) : re);
            m.put(key + "Phase", ac && Math.hypot(re, im) > 1e-6 ? Math.toDegrees(Math.atan2(im, re)) : 0);
        }
    }
}
