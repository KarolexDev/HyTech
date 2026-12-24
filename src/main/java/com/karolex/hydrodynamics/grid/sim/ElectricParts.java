package com.karolex.hydrodynamics.grid.sim;

import java.util.List;
import java.util.Map;

import com.karolex.hydrodynamics.grid.api.BlockPos;
import com.karolex.hydrodynamics.grid.api.Conductor;
import com.karolex.hydrodynamics.grid.api.ElementKind;
import com.karolex.hydrodynamics.grid.api.ElementSpec;
import com.karolex.hydrodynamics.grid.api.WorldAction;
import com.karolex.hydrodynamics.solver.model.GridLaws.Bridge;
import com.karolex.hydrodynamics.solver.model.GridLaws.Conduction;
import com.karolex.hydrodynamics.solver.model.GridLaws.Earth;
import com.karolex.hydrodynamics.solver.model.GridLaws.Emf;
import com.karolex.hydrodynamics.solver.model.GridLaws.Flow;
import com.karolex.hydrodynamics.solver.model.Law;
import com.karolex.hydrodynamics.solver.model.Laws.Resistor;
import com.karolex.hydrodynamics.solver.model.Laws.Switch;
import com.karolex.hydrodynamics.solver.num.IntList;

/** The electric elements. U in V (RMS on AC islands), I in A, R in Ohm, P in W, charge in A s. */
final class ElectricParts {
    private ElectricParts() {
    }

    /** A closed contact (CONTACT Ohm) or an open one. */
    static Law contact(boolean closed) {
        return closed ? new Resistor(Part.CONTACT) : new Switch(false);
    }

    /** Joins the ports of each conductor (wire, cable a, cable b) among themselves. */
    static void byConductor(Part p, Island.Joiner j) {
        for (Conductor c : new Conductor[]{Conductor.WIRE, Conductor.CABLE_A, Conductor.CABLE_B}) {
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

        Conductors(ElementSpec s) {
            super(s, 0);
        }

        void watch(int[] laws) {
            Cur[] c = java.util.Arrays.copyOf(curs, curs.length + laws.length);
            for (int i = 0; i < laws.length; i++) c[curs.length + i] = cur(laws[i], 0);
            curs = c;
        }

        double maxI(View v) {
            double m = 0;
            for (Cur c : curs) m = Math.max(m, Math.abs(c.of(v)));
            return m;
        }

        @Override
        public double margin(View v) {
            return burnt || curs.length == 0 ? INF : p("maxCurrent") - maxI(v);
        }

        @Override
        public void monitor(IntList vars) {
            if (!burnt) vars.addAll(probes);
        }

        @Override
        boolean limits(View v, double t) {
            if (burnt || curs.length == 0 || maxI(v) <= p("maxCurrent")) return false;
            burn("current above " + p("maxCurrent") + " A", t);
            return true;
        }

        @Override
        void values(View v, Map<String, Double> m) {
            if (!burnt) m.put("current", maxI(v));
        }
    }

    /**
     * WIRE (n blocks): U_1 - U_2 = n r I. CABLE: the same for conductor a and for conductor b.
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
            for (Conductor c : new Conductor[]{Conductor.WIRE, Conductor.CABLE_A, Conductor.CABLE_B})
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
            for (Conductor c : new Conductor[]{Conductor.WIRE, Conductor.CABLE_A, Conductor.CABLE_B})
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

    /** GROUND: every port to earth through r: U - r I_in = 0. */
    static final class Ground extends Part {
        Ground(ElementSpec s) {
            super(s, 0);
        }

        @Override
        void buildInside() {
            for (int i = 0; i < ports.size(); i++) {
                int n = node(new Earth(0, p("r")));
                isl.net.connect(portNode[i], n);
            }
        }

        @Override
        void refresh() {
            for (int i = 0; i < inside.size; i++) setLaw(inside.get(i), new Earth(0, p("r")));
        }
    }

    /**
     * RESISTOR: U_1 - U_2 = ohms I; explodes above maxPower. BULB: the same; looks by P = U I:
     * Off below 5 % of ratedPower, Dim below 40 %, On below 100 %, else Bright; burns out above
     * maxPower (look Burnt, no current).
     */
    static final class Load extends Part {
        private int law = -1, u1, u2;
        private Cur i;
        private int band;

        Load(ElementSpec s) {
            super(s, 0);
        }

        private double[] bands() {
            double r = p("ratedPower");
            return new double[]{0.05 * r, 0.4 * r, r};
        }

        @Override
        void buildInside() {
            law = between(new Resistor(p("ohms")), at(port("", Conductor.WIRE, 0)), at(port("", Conductor.WIRE, 1)));
            u1 = u(law, 0);
            u2 = u(law, 1);
            i = cur(law, 0);
        }

        @Override
        void refresh() {
            setLaw(law, new Resistor(p("ohms")));
        }

        double power(View v) {
            return burnt ? 0 : (v.v(u1) - v.v(u2)) * i.of(v);
        }

        @Override
        public double margin(View v) {
            if (burnt) return INF;
            double P = Math.abs(power(v)), m = p("maxPower") - P;
            if (kind == ElementKind.BULB) m = Math.min(m, bandMargin(P, band, bands(), 1e-6 * p("ratedPower")));
            return m;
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
            if (kind != ElementKind.BULB || burnt) return;
            band = band(Math.abs(power(v)), bands());
            want = kind.looks.get(band);
        }

        @Override
        void values(View v, Map<String, Double> m) {
            m.put("power", power(v));
        }
    }

    /**
     * SWITCH (on) and BREAKER (closed): a closed contact (CONTACT Ohm) or open (I = 0). A breaker
     * trips (opens, look Tripped) when |I| exceeds tripCurrent.
     */
    static final class Contact extends Part {
        private int law = -1;
        private Cur i;

        Contact(ElementSpec s) {
            super(s, 0);
            if (kind == ElementKind.BREAKER) want = closed() ? "Closed" : "Tripped";
        }

        boolean closed() {
            return p(kind == ElementKind.SWITCH ? "on" : "closed") > 0.5;
        }

        @Override
        void buildInside() {
            law = between(contact(closed()), at(port("", Conductor.WIRE, 0)), at(port("", Conductor.WIRE, 1)));
            i = cur(law, 0);
        }

        @Override
        void refresh() {
            setLaw(law, contact(closed()));
            if (kind == ElementKind.BREAKER) want = closed() ? "Closed" : "Tripped";
        }

        @Override
        public double margin(View v) {
            if (burnt || kind != ElementKind.BREAKER || !closed()) return INF;
            return p("tripCurrent") - Math.abs(i.of(v));
        }

        @Override
        public void monitor(IntList vars) {
            if (!burnt) vars.addAll(probes);
        }

        @Override
        boolean limits(View v, double t) {
            if (burnt || kind != ElementKind.BREAKER || !closed() || Math.abs(i.of(v)) <= p("tripCurrent")) return false;
            params.put("closed", 0.0);
            refresh();
            isl.sim.emit(new WorldAction.Notify(null, center(), "Breaker tripped"));
            return true;
        }

        @Override
        void conduct(Island.Joiner j) {
            if (closed()) super.conduct(j);
        }

        @Override
        void values(View v, Map<String, Double> m) {
            m.put(kind == ElementKind.SWITCH ? "on" : "closed", closed() ? 1.0 : 0.0);
            if (!burnt) m.put("current", Math.abs(i.of(v)));
        }
    }

    /**
     * RCD on a cable: contacts inA-outA and inB-outB, closed together. With I_a, I_b the currents
     * in through inA and inB (out through a and back through b gives I_b = -I_a), it trips (opens
     * both, look Tripped) when |I_a + I_b|, the current that leaves the cable elsewhere, exceeds
     * tripImbalance.
     */
    static final class Rcd extends Part {
        private int la = -1, lb = -1, inA, inB, outA, outB;
        private Cur ia, ib;

        Rcd(ElementSpec s) {
            super(s, 0);
            want = closed() ? "Closed" : "Tripped";
        }

        boolean closed() {
            return p("closed") > 0.5;
        }

        @Override
        void buildInside() {
            inA = port("inA", Conductor.CABLE_A, 0);
            inB = port("inB", Conductor.CABLE_B, 0);
            outA = port("outA", Conductor.CABLE_A, 1);
            outB = port("outB", Conductor.CABLE_B, 1);
            la = between(contact(closed()), at(inA), at(outA));
            lb = between(contact(closed()), at(inB), at(outB));
            ia = cur(la, 0);
            ib = cur(lb, 0);
        }

        @Override
        void refresh() {
            setLaw(la, contact(closed()));
            setLaw(lb, contact(closed()));
            want = closed() ? "Closed" : "Tripped";
        }

        double imbalance(View v) {
            return Math.abs(ia.of(v) + ib.of(v));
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
        boolean limits(View v, double t) {
            if (burnt || !closed() || imbalance(v) <= p("tripImbalance")) return false;
            params.put("closed", 0.0);
            refresh();
            isl.sim.emit(new WorldAction.Notify(null, center(), "RCD tripped"));
            return true;
        }

        @Override
        void conduct(Island.Joiner j) {
            if (!closed()) return;
            j.join(this, inA, outA);
            j.join(this, inB, outB);
        }

        @Override
        void values(View v, Map<String, Double> m) {
            m.put("closed", closed() ? 1.0 : 0.0);
            if (!burnt) m.put("imbalance", imbalance(v));
        }
    }

    /** Sources: burn out (or explode) on an AC island after 2 s, and above maxCurrent. */
    abstract static class Source extends Part {
        int law = -1, uMinus, uPlus;
        Cur i1;

        Source(ElementSpec s, int states) {
            super(s, states);
        }

        /** The law between "minus" (edge 1) and "plus" (edge 2). */
        abstract Law law();

        @Override
        void buildInside() {
            int jm = at(port("minus", Conductor.WIRE, 0)), jp = at(port("plus", Conductor.WIRE, 1));
            law = between(law(), jm, jp);
            i1 = cur(law, 0);
            uMinus = pot(jm);
            uPlus = pot(jp);
        }

        @Override
        void refresh() {
            setLaw(law, law());
        }

        /** The current delivered: out through "plus", in through "minus". */
        double current(View v) {
            return burnt ? 0 : i1.of(v);
        }

        double voltage(View v) {
            return v.v(uPlus) - v.v(uMinus);
        }

        @Override
        boolean burnsOnAc() {
            return true;
        }

        @Override
        public void monitor(IntList vars) {
            if (!burnt) vars.addAll(probes);
        }

        @Override
        void values(View v, Map<String, Double> m) {
            if (burnt) return;
            m.put("power", voltage(v) * current(v));
            m.put("current", current(v));
        }
    }

    /** VOLTAGE_SOURCE: U_plus - U_minus = volts - rInternal I; burns out above maxCurrent. */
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
            return burnt ? INF : p("maxCurrent") - Math.abs(current(v));
        }

        @Override
        boolean limits(View v, double t) {
            if (burnt || Math.abs(current(v)) <= p("maxCurrent")) return false;
            burn("current above " + p("maxCurrent") + " A", t);
            return true;
        }
    }

    /**
     * CURRENT_SOURCE: I = amps out through "plus" while |U| <= maxVolts; beyond, it holds
     * U = +-maxVolts (behind 1 mOhm). Pieces CURRENT, HOLD_POS (left when I <= amps), HOLD_NEG
     * (left when I >= amps).
     */
    static final class CurrentSource extends Source {
        /** Pieces: the current, or the compliance held at +maxVolts or -maxVolts. */
        enum Mode { CURRENT, HOLD_POS, HOLD_NEG }

        private Mode mode = Mode.CURRENT;

        CurrentSource(ElementSpec s) {
            super(s, 0);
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
            isl.net.setLaw(law, law());
            return true;
        }

        @Override
        public double margin(View v) {
            return burnt ? INF : pieceMargin(v);
        }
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
            if (was != conducting()) isl.net.setLaw(law, law());
            return true;
        }

        @Override
        public double margin(View v) {
            if (burnt) return INF;
            return Math.min(pieceMargin(v), p("maxCurrent") - Math.abs(current(v)));
        }

        @Override
        boolean limits(View v, double t) {
            if (burnt || Math.abs(current(v)) <= p("maxCurrent")) return false;
            burn("current above " + p("maxCurrent") + " A", t);
            return true;
        }

        @Override
        void values(View v, Map<String, Double> m) {
            super.values(v, m);
            double q = burnt ? st[0] : x(v, 0), cap = p("capacity");
            double c = Math.max(0, Math.min(cap, q));
            m.put("charge", c);
            m.put("soc", c / cap);
            m.put("emf", emf(c));
        }

        @Override
        void spread(Map<BlockPos, Content> m) {
            for (BlockPos b : blocks) m.computeIfAbsent(b, k -> new Content()).charge += st[0] / blocks.size();
        }

        @Override
        boolean collect(Map<BlockPos, Content> m) {
            boolean any = false;
            double q = 0;
            for (BlockPos b : blocks) {
                Content c = m.get(b);
                if (c != null) {
                    q += c.charge;
                    any = true;
                }
            }
            if (any) st[0] = q;
            return any;
        }
    }

    /**
     * RECTIFIER: a {@link Bridge} from the AC cable (acA, acB) to the DC cable (plus = a,
     * minus = b) behind r: U_dc = |U_ac| - r I, I >= 0 (pieces FORWARD, REVERSE, OFF). Burns out
     * above maxCurrent.
     */
    static final class Rectifier extends Part {
        private int law = -1, uA, uB, uP, uM, acA, acB, plus, minus;
        private Cur i3;
        private Conduction state = Conduction.OFF;

        Rectifier(ElementSpec s) {
            super(s, 0);
        }

        @Override
        void buildInside() {
            acA = port("acA", Conductor.CABLE_A, 0);
            acB = port("acB", Conductor.CABLE_B, 0);
            plus = port("plus", Conductor.CABLE_A, 1);
            minus = port("minus", Conductor.CABLE_B, 1);
            int ja = at(acA), jb = at(acB), jp = at(plus), jm = at(minus);
            law = node(new Bridge(p("r"), state));
            for (int j : new int[]{ja, jb, jp, jm}) isl.net.connect(j, law);
            i3 = cur(law, 2);
            uA = pot(ja);
            uB = pot(jb);
            uP = pot(jp);
            uM = pot(jm);
        }

        @Override
        void refresh() {
            setLaw(law, new Bridge(p("r"), state));
        }

        double current(View v) {
            return burnt ? 0 : -i3.of(v);
        }

        private double pieceMargin(View v) {
            if (state != Conduction.OFF) return current(v) + EPS_I;
            double u = v.v(uA) - v.v(uB), dc = v.v(uP) - v.v(uM);
            return dc - Math.abs(u) + EPS_V;
        }

        @Override
        public boolean fixPieces(View v) {
            if (burnt || pieceMargin(v) >= 0) return false;
            state = state != Conduction.OFF ? Conduction.OFF
                    : v.v(uA) - v.v(uB) > 0 ? Conduction.FORWARD : Conduction.REVERSE;
            isl.net.setLaw(law, new Bridge(p("r"), state));
            return true;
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
            j.join(this, acA, acB);
            j.join(this, plus, minus);
        }

        @Override
        void values(View v, Map<String, Double> m) {
            if (burnt) return;
            m.put("current", current(v));
            m.put("power", (v.v(uP) - v.v(uM)) * current(v));
        }
    }
}
