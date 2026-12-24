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
import com.karolex.hydrodynamics.solver.model.GridLaws.Converter;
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

    /** GROUND: every side's terminal to earth through r: U - r I_in = 0. */
    static final class Ground extends Part {
        Ground(ElementSpec s) {
            super(s, 0);
        }

        @Override
        void buildInside() {
            for (int i = 0; i < ports.size(); i++)
                if (twin(i) < 0) isl.net.connect(portNode[i], node(new Earth(0, p("r"))));
        }

        @Override
        void refresh() {
            for (int i = 0; i < inside.size; i++) setLaw(inside.get(i), new Earth(0, p("r")));
        }
    }

    /**
     * RESISTOR: U_1 - U_2 = ohms I; explodes above maxPower. BULB, SIREN, TESLA_COIL: the same with
     * looks by P = U I, and they burn out above maxPower (a bulb takes the look Burnt). Bulb: Off
     * below 1 % of ratedPower, else L1 .. L15 with the level round(15 P / ratedPower). The others: On
     * from half their ratedPower.
     */
    static final class Load extends Part {
        private int law = -1, u1, u2;
        private Cur i;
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
            law = between(new Resistor(p("ohms")), at(port("", Conductor.WIRE, 0)), at(port("", Conductor.WIRE, 1)));
            u1 = u(law, 0);
            u2 = u(law, 1);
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
            return burnt ? 0 : (v.v(u1) - v.v(u2)) * i.of(v);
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
            m.put("current", i.of(v));
            m.put("volts", v.v(u1) - v.v(u2));
        }
    }

    /**
     * SWITCH (on), BREAKER and FUSE (closed): a closed contact (CONTACT Ohm) or open (I = 0). A
     * breaker trips (look Tripped) and a fuse blows (look Blown) when |I| exceeds tripCurrent, before
     * any overload at the same moment burns something.
     */
    static final class Contact extends Part {
        private int law = -1;
        private Cur i;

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
            law = between(contact(closed()), at(port("", Conductor.WIRE, 0)), at(port("", Conductor.WIRE, 1)));
            i = cur(law, 0);
        }

        @Override
        void refresh() {
            setLaw(law, contact(closed()));
            showState();
        }

        @Override
        public double margin(View v) {
            if (burnt || kind == ElementKind.SWITCH || !closed()) return INF;
            return p("tripCurrent") - Math.abs(i.of(v));
        }

        @Override
        public void monitor(IntList vars) {
            if (!burnt) vars.addAll(probes);
        }

        @Override
        boolean trips(View v, double t) {
            if (burnt || kind == ElementKind.SWITCH || !closed() || Math.abs(i.of(v)) <= p("tripCurrent")) return false;
            params.put("closed", 0.0);
            refresh();
            isl.sim.emit(new WorldAction.Notify(null, center(), kind == ElementKind.FUSE ? "Fuse blown" : "Breaker tripped"));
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
        boolean trips(View v, double t) {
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

    /**
     * Sources: a law from the terminal "lo" (its edge 1) to "hi" (edge 2). DC ones: minus to plus; they
     * burn out (or explode) after 2 s on an AC island. AC ones: a to b on wires, b to a on cables (so
     * that U_a - U_b > 0, like the water generator); all AC of one island adds up in phase.
     */
    abstract static class Source extends Part implements Island.ElectricLike {
        final boolean acKind;
        int law = -1, uLo, uHi;
        Cur i1;

        Source(ElementSpec s, int states) {
            super(s, states);
            acKind = switch (kind) {
                case WIND_TURBINE, WATER_WHEEL, COMBUSTION_GENERATOR, AC_VOLTAGE_SOURCE, AC_CURRENT_SOURCE -> true;
                default -> false;
            };
        }

        private int lo() {
            return switch (kind) {
                case WIND_TURBINE, WATER_WHEEL, COMBUSTION_GENERATOR -> port("b", Conductor.CABLE_B, 0);
                case AC_VOLTAGE_SOURCE, AC_CURRENT_SOURCE -> port("a", Conductor.WIRE, 0);
                default -> port("minus", Conductor.WIRE, 0);
            };
        }

        private int hi() {
            return switch (kind) {
                case WIND_TURBINE, WATER_WHEEL, COMBUSTION_GENERATOR -> port("a", Conductor.CABLE_A, 0);
                case AC_VOLTAGE_SOURCE, AC_CURRENT_SOURCE -> port("b", Conductor.WIRE, 1);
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
            uLo = pot(jl);
            uHi = pot(jh);
        }

        @Override
        void refresh() {
            setLaw(law, law());
        }

        /** The current delivered: out through "hi", in through "lo". */
        double current(View v) {
            return burnt ? 0 : i1.of(v);
        }

        double voltage(View v) {
            return v.v(uHi) - v.v(uLo);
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
            return burnt ? 0 : voltage(v) * current(v);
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
            m.put("current", current(v));
            m.put("volts", voltage(v));
            if (acKind) m.put("frequency", frequency(v));
        }

        /** Burns the source above maxCurrent. */
        final boolean currentLimit(View v, double t) {
            if (burnt || Math.abs(current(v)) <= p("maxCurrent")) return false;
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
            return burnt ? INF : p("maxCurrent") - Math.abs(current(v));
        }

        @Override
        boolean limits(View v, double t) {
            return currentLimit(v, t);
        }
    }

    /**
     * CURRENT_SOURCE, AC_CURRENT_SOURCE: I = amps out through "hi" while |U| <= maxVolts; beyond, it holds
     * U = +-maxVolts (behind 1 mOhm). Pieces CURRENT, HOLD_POS (left when I >= amps), HOLD_NEG
     * (left when I <= amps).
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
     * SOLAR_PANEL, THERMAL_GENERATOR, WIND_TURBINE, WATER_WHEEL (driven by the world: `drive`), HAND_CRANK
     * and COMBUSTION_GENERATOR (driven at full while they have run time): an EMF E = volts * drive behind
     * rInternal that gives current but never takes any back. Pieces ON: U = E - rInternal I, I >= 0;
     * OFF: I = 0, U >= E. The DC ones pass current at E = 0 like a bypass diode, so that a shaded panel
     * does not cut its string; the AC ones are open below a drive of 0.01 and do not make their island
     * AC then. So a weaker AC machine beside a stronger one idles instead of being driven by it.
     * COMBUSTION_GENERATOR explodes when E I exceeds maxPower.
     *
     * The stored quantity of the fuelled ones is the engine time at which the run time ends (0: none):
     * it passes whatever the load, so a timer is all it needs.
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
            return on && !idle() ? new Emf(emf(), p("rInternal")) : new Switch(false);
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
            return on ? current(v) + EPS_I : voltage(v) - emf() + EPS_V;
        }

        @Override
        public boolean fixPieces(View v) {
            if (burnt || pieceMargin(v) >= 0) return false;
            on = !on;
            isl.net.setLaw(law, law());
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
            st[0] = Math.min((was ? st[0] : t) + seconds, t + p("maxFuel"));
            if (st[0] <= 0) st[0] = 0;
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
            if (fuelled) st[0] = old.st[0];
            else params.put("drive", old.p("drive"));
        }

        @Override
        void values(View v, double t, Map<String, Double> m) {
            super.values(v, t, m);
            if (fuelled) m.put("fuel", st[0] > 0 ? Math.max(0, st[0] - t) : 0);
            else m.put("drive", drive());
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
            return currentLimit(v, t);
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
            spreadCharge(this, m);
        }

        @Override
        boolean collect(Map<BlockPos, Content> m) {
            return collectCharge(this, m);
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

    /**
     * TRANSFORMER: a {@link Converter} from (priA, priB) to (secA, secB): U_sec = U_pri / ratio - r I_sec,
     * I_pri = I_sec / ratio. It works while its island is AC (its two sides count as one, with one
     * frequency) and is open otherwise. Burns out above maxCurrent on the secondary.
     */
    static final class Transformer extends Part {
        private int law = -1, u1, u2, u3, u4;
        private Cur i3;

        Transformer(ElementSpec s) {
            super(s, 0);
        }

        private Law law() {
            return new Converter(1 / p("ratio"), p("r"), ac);
        }

        @Override
        void buildInside() {
            int[] j = {at(port("priA", Conductor.CABLE_A, 0)), at(port("priB", Conductor.CABLE_B, 0)),
                    at(port("secA", Conductor.CABLE_A, 1)), at(port("secB", Conductor.CABLE_B, 1))};
            law = node(law());
            for (int k : j) isl.net.connect(k, law);
            i3 = cur(law, 2);
            u1 = pot(j[0]);
            u2 = pot(j[1]);
            u3 = pot(j[2]);
            u4 = pot(j[3]);
        }

        @Override
        void refresh() {
            setLaw(law, law());
        }

        @Override
        boolean acChanged() {
            return setLaw(law, law());
        }

        private double current(View v) {
            return burnt ? 0 : -i3.of(v);
        }

        @Override
        public double margin(View v) {
            return burnt ? INF : p("maxCurrent") - Math.abs(current(v));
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
            m.put("primaryVolts", v.v(u1) - v.v(u2));
            m.put("volts", v.v(u3) - v.v(u4));
            m.put("current", current(v));
            m.put("power", (v.v(u3) - v.v(u4)) * current(v));
        }
    }

    /**
     * INVERTER: a {@link Converter} from the DC cable (plus, minus) to the AC cable (acA, acB):
     * U_ac = gain U_dc - r I_ac, I_dc = gain I_ac, while I_ac >= 0; off (no current) while
     * U_ac >= gain U_dc, so also with the DC reversed. Its AC side is always an AC island, its DC side is
     * not part of it. Burns out above maxCurrent on the AC side.
     */
    static final class Inverter extends Part implements Island.ElectricLike {
        private int law = -1, plus, minus, acA, acB, u1, u2, u3, u4;
        private Cur i3;
        private boolean on;

        Inverter(ElementSpec s) {
            super(s, 0);
        }

        private Law law() {
            return new Converter(p("gain"), p("r"), on);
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
            i3 = cur(law, 2);
            u1 = pot(j[0]);
            u2 = pot(j[1]);
            u3 = pot(j[2]);
            u4 = pot(j[3]);
        }

        @Override
        void refresh() {
            setLaw(law, law());
        }

        private double current(View v) {
            return burnt ? 0 : -i3.of(v);
        }

        private double pieceMargin(View v) {
            return on ? current(v) + EPS_I : v.v(u3) - v.v(u4) - p("gain") * (v.v(u1) - v.v(u2)) + EPS_V;
        }

        @Override
        public boolean fixPieces(View v) {
            if (burnt || pieceMargin(v) >= 0) return false;
            on = !on;
            isl.net.setLaw(law, law());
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
            j.join(this, plus, minus);
            j.join(this, acA, acB);
        }

        @Override
        public int electricPort() {
            return acA;
        }

        @Override
        public double power(View v) {
            return burnt ? 0 : (v.v(u3) - v.v(u4)) * current(v);
        }

        @Override
        public double frequency(View v) {
            return burnt ? 0 : p("freq");
        }

        @Override
        void values(View v, Map<String, Double> m) {
            if (burnt) return;
            m.put("dcVolts", v.v(u1) - v.v(u2));
            m.put("volts", v.v(u3) - v.v(u4));
            m.put("current", current(v));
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
            isl.net.setLaw(law, law());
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
            if (!burnt) m.put("current", Math.abs(i.of(v)));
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
            double I = Math.abs(ic.of(v)), pull = p("pullCurrent");
            return closed() ? I - pull / 2 : pull - I;
        }

        @Override
        void conduct(Island.Joiner j) {
            j.join(this, terminal("coil", 0), terminal("coil", 1));
            if (closed()) j.join(this, terminal("contact", 0), terminal("contact", 1));
        }

        @Override
        void values(View v, Map<String, Double> m) {
            super.values(v, m);
            if (!burnt) m.put("coilCurrent", Math.abs(ic.of(v)));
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
            if (closed()) j.join(this, port("", Conductor.WIRE, 0), port("", Conductor.WIRE, 1));
        }

        @Override
        void values(View v, Map<String, Double> m) {
            super.values(v, m);
            if (!burnt && heads.size > 0) m.put("head", head(v));
        }
    }
}
