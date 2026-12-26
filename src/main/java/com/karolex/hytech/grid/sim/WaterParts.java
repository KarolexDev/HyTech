package com.karolex.hytech.grid.sim;

import java.util.List;
import java.util.Map;

import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.Conductor;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.ElementSpec;
import com.karolex.hytech.grid.api.PortSpec;
import com.karolex.hytech.solver.model.GridLaws.Crest;
import com.karolex.hytech.solver.model.GridLaws.Earth;
import com.karolex.hytech.solver.model.GridLaws.Emf;
import com.karolex.hytech.solver.model.GridLaws.Flow;
import com.karolex.hytech.solver.model.GridLaws.Motor;
import com.karolex.hytech.solver.model.GridLaws.Outfall;
import com.karolex.hytech.solver.model.GridLaws.PolyGyrator;
import com.karolex.hytech.solver.model.GridLaws.PolyMotor;
import com.karolex.hytech.solver.model.GridLaws.ScaledGyrator;
import com.karolex.hytech.solver.model.GridLaws.Side;
import com.karolex.hytech.solver.model.GridLaws.Turn;
import com.karolex.hytech.solver.model.Law;
import com.karolex.hytech.solver.model.Laws.FixedPotential;
import com.karolex.hytech.solver.model.Laws.Resistor;
import com.karolex.hytech.solver.model.Laws.Source;
import com.karolex.hytech.solver.model.Laws.Switch;
import com.karolex.hytech.solver.num.IntList;

/**
 * The water elements (and the generator, which couples water to a cable). Units: head H in m,
 * flow Q in L/s, volume V in L, area in m^2 (1 m^2 per m of height = 1000 L).
 */
final class WaterParts {
    private WaterParts() {
    }

    /** Stiff storage above the top of a full column or tank: litres per m of head (an area of 1e-3 m^2). */
    static final double STIFF = 1.0;

    /** Pressure in kPa of a head above an elevation, never negative. */
    static double kPa(double head) {
        return Part.G * Math.max(0, head);
    }

    /** The first port of every terminal of one conductor. */
    private static IntList terminals(Part p, Conductor c) {
        IntList idx = new IntList();
        for (int i = 0; i < p.ports.size(); i++) if (p.ports.get(i).conductor() == c && p.twin(i) < 0) idx.add(i);
        return idx;
    }

    /** Joins the terminals of one conductor: two by resistance R, more by a star of R/2 legs. Returns the resistor nodes. */
    static int[] chain(Part p, Conductor c, double R) {
        IntList idx = terminals(p, c);
        if (idx.size < 2) return new int[0];
        if (idx.size == 2) return new int[]{p.between(new Resistor(R), p.portNode[idx.get(0)], p.portNode[idx.get(1)])};
        return star(p, c, R / 2);
    }

    /** Joins the terminals of one conductor through a center junction, `leg` each. Returns the legs. */
    static int[] star(Part p, Conductor c, double leg) {
        IntList idx = terminals(p, c);
        if (idx.size == 0) return new int[0];
        int center = c == Conductor.WATER ? p.junction(p.yLow, p.inside)
                : p.wireJunction(p.phasor != null && p.phasor[idx.get(0)], p.inside);
        int[] out = new int[idx.size];
        for (int k = 0; k < idx.size; k++) out[k] = p.between(new Resistor(leg), p.portNode[idx.get(k)], center);
        return out;
    }

    /** The water terminals' potentials, watched. */
    static int[] pots(Part p) {
        IntList idx = terminals(p, Conductor.WATER);
        int[] v = new int[idx.size];
        for (int i = 0; i < v.length; i++) v[i] = p.pot(p.portNode[idx.get(i)]);
        return v;
    }

    static double mean(View v, int[] vars) {
        double s = 0;
        for (int x : vars) s += v.v(x);
        return vars.length == 0 ? 0 : s / vars.length;
    }

    static double max(View v, int[] vars) {
        double s = Double.NEGATIVE_INFINITY;
        for (int x : vars) s = Math.max(s, v.v(x));
        return s;
    }

    // ------------------------------------------------------------------ pipes
    /**
     * PIPE (n blocks) and GAUGE (one block): a resistor between the two ends,
     *
     *     H_1 - H_2 = R Q,   R = n r.
     *
     * It leaks and tears by the pressure head H - y at its ends (y = the floor): {@link Leaks}. A ruptured
     * block is open to the air in its middle.
     */
    static final class Pipe extends Part {
        private int[] laws = new int[0], potV = new int[0];
        private final Leaks leaks = new Leaks(this, 0);

        Pipe(ElementSpec s) {
            super(s, 2);
        }

        @Override
        int stateCount() {
            return 0; // no quantities of the network
        }

        double resistance() {
            return kind == ElementKind.GAUGE ? p("r") : p("r") * Math.max(1, blocks.size());
        }

        @Override
        void buildInside() {
            potV = pots(this);
            IntList ends = terminals(this, Conductor.WATER);
            if (p("ruptured") > 0.5) {
                laws = star(this, Conductor.WATER, resistance() / 2);
                int middle = laws.length > 0 ? isl.net.other(isl.net.port(laws[0], 1), laws[0]) : junction(yLow, inside);
                leaks.build(new int[]{middle}, new BlockPos[]{center()});
                return;
            }
            laws = chain(this, Conductor.WATER, resistance());
            int[] at = new int[ends.size];
            BlockPos[] block = new BlockPos[ends.size];
            for (int k = 0; k < at.length; k++) {
                at[k] = portNode[ends.get(k)];
                block[k] = ports.get(ends.get(k)).block();
            }
            leaks.build(at, block);
        }

        @Override
        void refresh() {
            double R = resistance();
            if (laws.length == 1 && p("ruptured") < 0.5) setLaw(laws[0], new Resistor(R));
            else for (int l : laws) setLaw(l, new Resistor(R / 2));
            leaks.refresh();
        }

        @Override
        boolean fixLeaks(View v) {
            return !burnt && leaks.fixPieces(v);
        }

        @Override
        public double margin(View v) {
            return burnt ? INF : leaks.margin(v);
        }

        @Override
        double overPressure(View v) {
            return burnt ? 0 : leaks.overPressure(v);
        }

        @Override
        void tear(View v, double t) {
            leaks.tear(v);
        }

        @Override
        void looks(View v, double t) {
            if (!burnt) leaks.show(v);
        }

        @Override
        void resend() {
            if (!burnt) leaks.resend();
        }

        @Override
        public void monitor(IntList vars) {
            if (!burnt) vars.addAll(probes);
        }

        @Override
        void values(View v, Map<String, Double> m) {
            m.put("pressure", kPa(mean(v, potV) - yLow - 0.5));
            if (!burnt) leaks.values(v, m);
        }
    }

    /**
     * PIPE_JUNCTION: Kirchhoff's law in a center node, joined to every port by r / 2:
     * H_port - H_center = (r / 2) Q_port, sum of Q_port = 0. It leaks and tears by the
     * pressure in its center ({@link Leaks}).
     */
    static final class PipeJunction extends Part {
        private int[] potV = new int[0];
        private final Leaks leaks = new Leaks(this, 0);

        PipeJunction(ElementSpec s) {
            super(s, 2);
        }

        @Override
        int stateCount() {
            return 0; // no quantities of the network
        }

        @Override
        void buildInside() {
            int[] legs = star(this, Conductor.WATER, p("r") / 2);
            potV = pots(this);
            int middle = legs.length > 0 ? isl.net.other(isl.net.port(legs[0], 1), legs[0]) : junction(yLow, inside);
            leaks.build(new int[]{middle}, new BlockPos[]{center()});
        }

        @Override
        void refresh() {
            for (int i = 0; i < inside.size; i++) {
                int n = inside.get(i);
                if (isl.net.alive(n) && isl.net.law(n) instanceof Resistor) setLaw(n, new Resistor(p("r") / 2));
            }
            leaks.refresh();
        }

        @Override
        boolean fixLeaks(View v) {
            return !burnt && leaks.fixPieces(v);
        }

        @Override
        public double margin(View v) {
            return burnt ? INF : leaks.margin(v);
        }

        @Override
        double overPressure(View v) {
            return burnt ? 0 : leaks.overPressure(v);
        }

        @Override
        void tear(View v, double t) {
            leaks.tear(v);
        }

        @Override
        void looks(View v, double t) {
            if (!burnt) leaks.show(v);
        }

        @Override
        void resend() {
            if (!burnt) leaks.resend();
        }

        @Override
        public void monitor(IntList vars) {
            if (!burnt) vars.addAll(probes);
        }

        @Override
        void values(View v, Map<String, Double> m) {
            m.put("pressure", kPa(mean(v, potV) - yLow - 0.5));
            if (!burnt) leaks.values(v, m);
        }
    }

    /**
     * Storage whose level follows a piecewise linear law L(V), with a stiff piece above the top:
     * the store is a fixed head L(V) = alpha V + beta on the current piece (layer), and
     * dV/dt = the flow into it.
     */
    abstract static class Store extends Part {
        int fp = -1, fpEdge = -1, potS = -1, piece;
        /** Litres per m of each layer and the volume at each layer's bottom (K + 1 entries). */
        double[] cap = new double[0], vAt = new double[0];

        /** `more`: stored values after the volume that are no quantities of the network. */
        Store(ElementSpec s, int more) {
            super(s, 1 + more);
        }

        @Override
        int stateCount() {
            return burnt ? 0 : 1;
        }

        int layers() {
            return cap.length;
        }

        double vTop() {
            return vAt[layers()];
        }

        double top() {
            return yLow + layers();
        }

        /** The store's node: a fixed head on junction j. */
        void store(int j) {
            fp = node(new FixedPotential(0));
            fpEdge = isl.net.connect(j, fp);
            potS = pot(j);
        }

        @Override
        void states(List<StateDef> out) {
            out.add(new StateDef(this, 0, fp, 0, new int[]{isl.net.varI(fpEdge)}, new double[]{isl.net.sign(fp, fpEdge)}));
        }

        @Override
        double alpha(int i) {
            return piece < layers() ? 1 / cap[piece] : 1 / STIFF;
        }

        @Override
        double beta(int i) {
            if (piece < layers()) return yLow + piece - vAt[piece] / cap[piece];
            return top() - vTop() / STIFF;
        }

        /** One junction for all ports, leaking to the lowest of them; each link's crest does the rest. */
        final int shared() {
            double target = yLow;
            for (PortSpec p : ports) if (!Double.isNaN(p.elevation())) target = Math.min(target, p.elevation());
            int j = junction(target, outside);
            java.util.Arrays.fill(portNode, j);
            return j;
        }

        double level(double V) {
            return alpha(0) * V + beta(0);
        }

        private int pieceOf(double V) {
            int p = 0;
            while (p < layers() && V >= vAt[p + 1]) p++;
            return p;
        }

        final double pieceMargin(double V) {
            double m = INF;
            if (piece > 0) m = V - vAt[piece] + EPS_X;
            if (piece < layers()) m = Math.min(m, vAt[piece + 1] - V + EPS_X);
            return m;
        }

        @Override
        public boolean fixPieces(View v) {
            if (burnt) return false;
            double V = x(v, 0);
            if (pieceMargin(V) >= 0) return false;
            piece = pieceOf(V);
            return true;
        }

        @Override
        public double margin(View v) {
            if (burnt) return INF;
            return Math.min(pieceMargin(x(v, 0)), p("burstHead") - (v.v(potS) - yLow));
        }

        @Override
        public void monitor(IntList vars) {
            if (!burnt) vars.add(potS);
        }

        @Override
        boolean limits(View v, double t) {
            if (burnt || v.v(potS) - yLow <= p("burstHead")) return false;
            burst("pressure above " + p("burstHead") + " m");
            return true;
        }

        @Override
        void values(View v, Map<String, Double> m) {
            double V = burnt ? st[0] : x(v, 0);
            double L = burnt ? yLow : level(V);
            m.put("level", L);
            m.put("volume", V);
            m.put("capacity", vTop());
            m.put("fill", vTop() > 0 ? Math.max(0, Math.min(1, V / vTop())) : 0);
            m.put("pressure", kPa(L - yLow));
        }

        @Override
        boolean collect(Map<BlockPos, Content> m) {
            boolean[] any = new boolean[1];
            double V = collectWater(m, any);
            if (any[0]) st[0] = V;
            return any[0];
        }
    }

    /**
     * PIPE_COLUMN: a vertical run as a small tank from its lowest block's floor y_low to its top
     * y_high + 1, with resistance n r / 2 from each port to the store:
     *
     *     L = y_low + V / (1000 area)            (V <= V_full),
     *     L = y_high + 1 + (V - V_full) / STIFF  (full: pressurized),
     *     H_port - L = (n r / 2) Q_port,  dV/dt = sum of Q_port.
     *
     * It leaks and tears at its lowest block by L - y_low ({@link Leaks}).
     */
    static final class Column extends Store {
        private final Leaks leaks = new Leaks(this, 1);

        Column(ElementSpec s) {
            super(s, 2);
            int k = yHigh + 1 - yLow;
            cap = new double[]{1000 * p("area")};
            vAt = new double[]{0, 1000 * p("area") * k};
        }

        @Override
        double top() {
            return yHigh + 1;
        }

        @Override
        double alpha(int i) {
            return piece == 0 ? 1 / cap[0] : 1 / STIFF;
        }

        @Override
        double beta(int i) {
            return piece == 0 ? yLow : top() - vTop() / STIFF;
        }

        @Override
        void buildInside() {
            int center = junction(yLow, inside);
            store(center);
            double R = p("r") * Math.max(1, blocks.size()) / 2;
            for (int i = 0; i < ports.size(); i++) between(new Resistor(R), portNode[i], center);
            BlockPos low = center();
            for (BlockPos b : blocks) if (b.y() < low.y()) low = b;
            leaks.build(new int[]{center}, new BlockPos[]{low});
        }

        @Override
        void refresh() {
            double R = p("r") * Math.max(1, blocks.size()) / 2;
            for (int i = 0; i < inside.size; i++) {
                int n = inside.get(i);
                if (isl.net.alive(n) && isl.net.law(n) instanceof Resistor) setLaw(n, new Resistor(R));
            }
            double c = 1000 * p("area");
            cap = new double[]{c};
            vAt = new double[]{0, c * (yHigh + 1 - yLow)};
            leaks.refresh();
        }

        @Override
        boolean fixLeaks(View v) {
            return !burnt && leaks.fixPieces(v);
        }

        @Override
        public double margin(View v) {
            return burnt ? INF : Math.min(pieceMargin(x(v, 0)), leaks.margin(v));
        }

        @Override
        double overPressure(View v) {
            return burnt ? 0 : leaks.overPressure(v);
        }

        @Override
        void tear(View v, double t) {
            leaks.tear(v);
        }

        @Override
        void looks(View v, double t) {
            if (!burnt) leaks.show(v);
        }

        @Override
        void resend() {
            if (!burnt) leaks.resend();
        }

        @Override
        boolean limits(View v, double t) {
            return false; // it tears instead of bursting
        }

        @Override
        void values(View v, Map<String, Double> m) {
            super.values(v, m);
            if (!burnt) leaks.values(v, m);
        }

        @Override
        void spread(Map<BlockPos, Content> m) {
            spreadWater(m, st[0], cap[0]);
        }
    }

    /**
     * TANK: a region of blocks; layer y holds n_y blocks, cross-section A_y = area n_y. The level is
     * piecewise linear in the volume, one piece per layer and a stiff one above the top:
     *
     *     L = y + (V - V_y) / (1000 A_y)   on layer y (V_y = the volume below it),
     *     L = y_top + (V - V_top) / STIFF  above (closed: pressurized),
     *     dV/dt = sum of the flows in through the ports.
     *
     * All ports share the tank's node; each link's crest decides whether water passes. Bursts when
     * L - y_low exceeds burstHead. VAT: the same, with the look Fill0 .. Fill4 by fifths of the volume.
     */
    static final class Tank extends Store {
        private static final double[] FIFTHS = {0.2, 0.4, 0.6, 0.8};
        private int jT = -1, fifth;

        Tank(ElementSpec s) {
            super(s, 0);
            layout();
        }

        private void layout() {
            int k = yHigh + 1 - yLow;
            int[] count = new int[k];
            for (BlockPos b : blocks) count[b.y() - yLow]++;
            cap = new double[k];
            vAt = new double[k + 1];
            for (int i = 0; i < k; i++) {
                cap[i] = 1000 * p("area") * Math.max(count[i], 1e-3);
                vAt[i + 1] = vAt[i] + cap[i];
            }
        }

        @Override
        void buildPorts() {
            jT = shared();
        }

        @Override
        void buildInside() {
            store(jT);
        }

        @Override
        void refresh() {
            layout();
        }

        @Override
        public double margin(View v) {
            double m = super.margin(v);
            return burnt || kind != ElementKind.VAT ? m : Math.min(m, bandMargin(x(v, 0) / vTop(), fifth, FIFTHS, 1e-6));
        }

        @Override
        void looks(View v, double t) {
            if (burnt || kind != ElementKind.VAT) return;
            fifth = band(x(v, 0) / vTop(), FIFTHS);
            want = kind.looks.get(fifth);
        }

        @Override
        void spread(Map<BlockPos, Content> m) {
            spreadWater(m, st[0], 1000 * p("area"));
        }
    }

    /**
     * BOILER: a vessel like a one-layer tank (V up to `volume` on `area`, then the stiff piece) whose water, well mixed,
     * has a temperature T. With C the heat capacity of a litre and Q_in, Q_out the flows through the ports,
     *
     *     C V dT/dt = C Q_in (15 - T) + heat - loss (T - 23),
     *
     * heat being 0 unless it burns: it is on, has run time, is at least a tenth full, and its thermostat
     * calls for heat (off at 100 degrees, on again at 95). Nothing in the network depends on T, so T is no quantity of
     * the network: {@link #follow} integrates it along the island's closed form when somebody asks, and
     * the next move of the thermostat is a timer.
     *
     * Stored: volume; T and the run time left, both at the island's base time; 1 while the thermostat is off.
     */
    static final class Boiler extends Store {
        /** Heat capacity of water, J per L and K. */
        static final double C = 4186;
        static final double INLET = 15, AMBIENT = 23, HOT = 100, COOL = 95, DRY = 0.1;
        /** Change of the flows in one step of the integration, in vessel volumes. */
        private static final double STEP = 1e-5;
        private int j = -1;
        private boolean wet;
        private IntList flows = new IntList();
        private double[] signs = new double[0];
        /** Seconds after the base time at which {@link #follow} met its target; the time of the thermostat's next move. */
        private double met = INF, moveAt = INF;

        Boiler(ElementSpec s) {
            super(s, 3);
            st[1] = AMBIENT;
            layout();
        }

        private void layout() {
            cap = new double[]{1000 * p("area")};
            vAt = new double[]{0, p("volume")};
        }

        @Override
        double top() {
            return yLow + vTop() / cap[0];
        }

        @Override
        void buildPorts() {
            j = shared();
        }

        @Override
        void buildInside() {
            store(j);
        }

        @Override
        void refresh() {
            layout();
        }

        private boolean burning() {
            return !burnt && wet && p("on") > 0.5 && st[2] > 0 && st[3] < 0.5;
        }

        // -------------------------------------------------------------- temperature
        /**
         * T at `tau` seconds after the base time. Every step takes the flows as constant with the volumes exact at
         * its ends; then V is linear in time and, with s the integral of dt / V, dT/ds = a - b T has a closed
         * form that conserves the heat. Sets {@link #met} to the time at which T reaches `target`, if it
         * does (NaN: no target); once the water rests it looks ahead without limit.
         */
        private double follow(double tau, double target) {
            met = INF;
            double T = st[1];
            Segment s = isl == null ? null : isl.seg;
            if (burnt || s == null || !(tau > 0)) return T;
            double k = p("loss") / C, heat = burning() ? p("heat") / C : 0;
            double[] y = java.util.Arrays.copyOf(isl.x0, s.w), y1 = new double[s.w];
            y[s.n] = 1;
            double done = 0;
            int e = Segment.K0;
            double[] q = through(s, y);
            while (done < tau) {
                boolean rest = s.rate(y) < Segment.REST;
                double h = tau - done, V = Math.max(1e-6, y[slot]), V1 = V;
                double[] q1 = q;
                if (!rest) {
                    while (e > Segment.KMIN && Math.scalb(1.0, e) > h) e--;
                    if (Math.scalb(1.0, e) > h) break; // finer than the clock of the closed form
                    double change;
                    while (true) {
                        h = Math.scalb(1.0, e);
                        com.karolex.hytech.solver.num.Expm.mulVec(s.phi(e), s.w, y, y1);
                        q1 = through(s, y1);
                        change = (Math.abs(q1[0] - q[0]) + Math.abs(q1[1] - q[1])) * h / Math.max(1, V);
                        if (change <= STEP || e <= Segment.K0) break;
                        e--;
                    }
                    V1 = Math.max(1e-6, y1[slot]);
                    if (change < STEP / 8 && 2 * h <= Math.max(0.5, done / 4)) e++;
                }
                double d = (V1 - V) / h, in = q[1] + q1[1] == 0 ? Math.max(0, d) : (q[0] + q1[0]) / 2;
                double a = in * INLET + heat + k * AMBIENT, b = in + k;
                double T1 = T + (a - b * T) * grow(-b, d == 0 ? h / V : Math.log1p(d * h / V) / d);
                if (!Double.isNaN(target)) {
                    double x = (target - T) / (a - b * T), S = b == 0 ? x : -Math.log1p(-b * x) / b;
                    double at = S >= 0 ? d == 0 ? V * S : V * Math.expm1(d * S) / d : INF;
                    if (at <= h || rest && at < INF) {
                        met = done + at;
                        return target;
                    }
                }
                T = T1;
                if (rest) break;
                done += h;
                double[] was = y;
                y = y1;
                y1 = was;
                q = q1;
            }
            return T;
        }

        /** The integral of exp(c s) from 0 to s. */
        private static double grow(double c, double s) {
            return c == 0 ? s : Math.expm1(c * s) / c;
        }

        /** The flows {in, out} through the ports. */
        private double[] through(Segment s, double[] y) {
            double[] q = new double[2];
            for (int k = 0; k < flows.size; k++) {
                double f = signs[k] * s.value(flows.get(k), y);
                q[f > 0 ? 0 : 1] += Math.abs(f);
            }
            return q;
        }

        /** The base time moves on by tau: T and the run time follow. */
        void pass(double tau) {
            double T = follow(tau, Double.NaN);
            st[2] = left(tau);
            st[1] = T;
        }

        private double left(double tau) {
            double s = isl != null && isl.seg != null && burning() ? st[2] - tau : st[2];
            return s < 1e-9 ? 0 : s;
        }

        // -------------------------------------------------------------- events
        @Override
        double timer() {
            moveAt = INF;
            double t = super.timer();
            if (burnt) return t;
            boolean fire = burning();
            if (fire || st[3] > 0.5) {
                follow(Segment.HORIZON, fire ? HOT : COOL);
                moveAt = isl.t0 + met;
            }
            if (fire) t = Math.min(t, isl.t0 + st[2]);
            return Math.min(t, moveAt);
        }

        @Override
        boolean timers(double t) {
            if (t >= moveAt) st[3] = 1 - st[3];
            moveAt = INF;
            return super.timers(t);
        }

        private double wetMargin(double V) {
            double m = V - DRY * vTop();
            return (wet ? m : -m) + EPS_X;
        }

        @Override
        public boolean fixPieces(View v) {
            boolean ch = super.fixPieces(v);
            if (burnt || wetMargin(x(v, 0)) >= 0) return ch;
            wet = !wet;
            return true;
        }

        @Override
        public double margin(View v) {
            return burnt ? INF : Math.min(super.margin(v), wetMargin(x(v, 0)));
        }

        @Override
        public void monitor(IntList vars) {
            super.monitor(vars);
            flows = new IntList();
            signs = new double[ports.size()];
            if (burnt) return;
            for (int i = 0; i < signs.length; i++) {
                if (linkEdge[i] < 0) continue;
                signs[flows.size] = isl.net.sign(portNode[i], linkEdge[i]);
                flows.add(isl.net.varI(linkEdge[i]));
            }
            vars.addAll(flows);
        }

        @Override
        void looks(View v, double t) {
            if (!burnt) want = burning() ? "On" : "Off";
        }

        @Override
        boolean addFuel(double seconds, double t) {
            st[2] = Math.min(st[2] + seconds, p("maxFuel"));
            return false;
        }

        @Override
        void inherit(Part old) {
            super.inherit(old);
            System.arraycopy(old.st, 1, st, 1, 3);
            params.put("on", old.p("on"));
        }

        @Override
        void spread(Map<BlockPos, Content> m) {
            spreadWater(m, st[0], vTop());
        }

        @Override
        void values(View v, double t, Map<String, Double> m) {
            super.values(v, t, m);
            boolean fire = burning();
            m.put("temperature", follow(t - isl.t0, Double.NaN));
            m.put("fuel", left(t - isl.t0));
            m.put("maxFuel", p("maxFuel"));
            m.put("on", p("on"));
            m.put("burning", fire ? 1.0 : 0.0);
            m.put("power", fire ? p("heat") : 0);
        }
    }

    /** VALVE: H_1 - H_2 = (r / open) Q; closed (open = 0): Q = 0. */
    static final class Valve extends Part {
        private int law = -1;
        private Cur q, u1, u2;

        Valve(ElementSpec s) {
            super(s, 0);
        }

        private Law law() {
            double open = p("open");
            return open > 0 ? new Resistor(p("r") / open) : new Switch(false);
        }

        @Override
        void buildInside() {
            int a = at(port("", Conductor.WATER, 0)), b = at(port("", Conductor.WATER, 1));
            law = between(law(), a, b);
            q = cur(law, 0);
            u1 = new Cur(isl.potVar(a), 1, -1, 0);
            u2 = new Cur(isl.potVar(b), 1, -1, 0);
        }

        @Override
        void refresh() {
            setLaw(law, law());
        }

        @Override
        void values(View v, Map<String, Double> m) {
            m.put("open", p("open"));
            m.put("flow", q.of(v));
            m.put("drop", u1.of(v) - u2.of(v));
        }
    }

    /**
     * PUMP, from "in" to "out": a crest at the inlet's elevation h (the pump cannot suck air), then
     * the head `head` (when on; off: none) behind resistance r:
     *
     *     Q = (max(H_in, h) - max(H_m, h)) / r,   H_out = H_m + on head,
     *
     * H_m being the head inside the pump. Both pumping (H_in >= h) and backflow through the
     * stopped or overpowered pump follow the crest's pieces; a dry inlet passes nothing.
     */
    static final class Pump extends Part {
        private int crest = -1, emf = -1, u1, u2;
        private double h;
        private Side side = Side.NONE;

        Pump(ElementSpec s) {
            super(s, 0);
        }

        private double head() {
            return p("on") > 0.5 ? p("head") : 0;
        }

        @Override
        void buildInside() {
            int in = port("in", Conductor.WATER, 0), out = port("out", Conductor.WATER, 1);
            h = in >= 0 ? ports.get(in).elevation() : yLow + 0.25;
            int jin = at(in), jout = at(out);
            crest = node(new Crest(h, p("r"), side));
            isl.net.connect(jin, crest);
            emf = node(new Emf(head(), 0));
            isl.net.connect(crest, emf);
            isl.net.connect(emf, jout);
            u1 = u(crest, 0);
            u2 = u(crest, 1);
        }

        @Override
        void refresh() {
            setLaw(emf, new Emf(head(), 0));
            setLaw(crest, new Crest(h, p("r"), side));
        }

        @Override
        public boolean fixPieces(View v) {
            if (burnt) return false;
            double H1 = v.v(u1), H2 = v.v(u2);
            if (LinkObj.margin(side, H1, H2, h) >= 0) return false;
            side = Side.of(H1, H2, h);
            isl.net.setLaw(crest, new Crest(h, p("r"), side));
            return true;
        }

        @Override
        public double margin(View v) {
            return burnt ? INF : LinkObj.margin(side, v.v(u1), v.v(u2), h);
        }

        @Override
        public void monitor(IntList vars) {
            if (!burnt) vars.addAll(probes);
        }

        @Override
        void values(View v, Map<String, Double> m) {
            m.put("on", p("on"));
            double Q = Crest.flow(v.v(u1), v.v(u2), h, p("r"));
            m.put("flow", Q);
            m.put("head", head());
            m.put("power", G * head() * Q);
        }
    }

    /** SPRING, PRESSURE_SOURCE: every port on one node, a fixed head y + 1 + head (y + 0.5 + head) behind r: H - R Q_in = that. */
    static final class Spring extends Part {
        private int j = -1, src = -1, srcEdge = -1;

        Spring(ElementSpec s) {
            super(s, 0);
        }

        private Law law() {
            return new Earth(yLow + (spec().kind() == ElementKind.SPRING ? 1 : 0.5) + p("head"), p("r"));
        }

        @Override
        void buildPorts() {
            j = junction(yLow, outside);
            java.util.Arrays.fill(portNode, j);
        }

        @Override
        void buildInside() {
            src = node(law());
            srcEdge = isl.net.connect(j, src);
        }

        @Override
        void refresh() {
            setLaw(src, law());
        }

        @Override
        void values(View v, Map<String, Double> m) {
            m.put("head", p("head"));
            if (spec().kind() == ElementKind.PRESSURE_SOURCE) m.put("pressure", G * p("head"));
            if (!burnt) m.put("flow", -isl.net.sign(src, srcEdge) * v.v(isl.net.varI(srcEdge)));
        }
    }

    /**
     * RESERVOIR: every port on one node, the fixed head y + fill * height (height = its layers of
     * cells) behind r; each link's crest lets water out only below the surface.
     */
    static final class Reservoir extends Part {
        private int j = -1, src = -1, srcEdge = -1;

        Reservoir(ElementSpec s) {
            super(s, 0);
        }

        private double level() {
            return yLow + p("fill") * (yHigh + 1 - yLow);
        }

        @Override
        void buildPorts() {
            j = junction(yLow, outside);
            java.util.Arrays.fill(portNode, j);
        }

        @Override
        void buildInside() {
            src = node(new Earth(level(), p("r")));
            srcEdge = isl.net.connect(j, src);
        }

        @Override
        void refresh() {
            setLaw(src, new Earth(level(), p("r")));
        }

        @Override
        void values(View v, Map<String, Double> m) {
            m.put("fill", p("fill"));
            m.put("level", level());
            if (!burnt) m.put("flow", -isl.net.sign(src, srcEdge) * v.v(isl.net.varI(srcEdge)));
        }
    }

    /**
     * FLOW_SOURCE: every port on one node; pieces FLOW: Q_out = flow while H <= y + maxHead; HOLD:
     * H = y + maxHead (behind 1 mm per L/s) while 0 <= Q_out <= flow; STOP: Q_out = 0 while others
     * hold the head above that (it takes no water back).
     */
    static final class FlowSource extends Part {
        /** The pieces listed above. */
        enum Mode { FLOW, HOLD, STOP }

        private static final double R = 1e-3;
        private int j = -1, src = -1, potJ = -1;
        private Cur in;
        private Mode mode = Mode.FLOW;

        FlowSource(ElementSpec s) {
            super(s, 0);
        }

        private double cap() {
            return yLow + p("maxHead");
        }

        private Law law() {
            return switch (mode) {
                case FLOW -> new Source(p("flow"));
                case HOLD -> new Earth(cap(), R);
                case STOP -> new Source(0);
            };
        }

        @Override
        void buildPorts() {
            j = junction(yLow, outside);
            java.util.Arrays.fill(portNode, j);
        }

        @Override
        void buildInside() {
            src = node(law());
            isl.net.connect(j, src);
            in = cur(src, 0);
            potJ = pot(j);
        }

        @Override
        void refresh() {
            setLaw(src, law());
        }

        private double flow(View v) {
            return burnt ? 0 : -in.of(v);
        }

        @Override
        public boolean fixPieces(View v) {
            if (margin(v) >= 0) return false;
            mode = switch (mode) {
                case FLOW, STOP -> Mode.HOLD;
                case HOLD -> flow(v) > p("flow") ? Mode.FLOW : Mode.STOP;
            };
            isl.net.setLaw(src, law());
            return true;
        }

        @Override
        public double margin(View v) {
            if (burnt) return INF;
            return switch (mode) {
                case FLOW -> cap() - v.v(potJ) + EPS_H;
                case HOLD -> Math.min(p("flow") - flow(v), flow(v)) + EPS_I;
                case STOP -> v.v(potJ) - cap() + EPS_H;
            };
        }

        @Override
        public void monitor(IntList vars) {
            if (!burnt) vars.addAll(probes);
        }

        @Override
        void values(View v, Map<String, Double> m) {
            m.put("flow", flow(v));
            m.put("head", v.v(isl.potVar(j)));
        }
    }

    /** CHECK_VALVE: H_in - H_out = r Q while Q >= 0 (open); shut, Q = 0, while H_in <= H_out. */
    static final class CheckValve extends Part {
        private int law = -1, uin, uout;
        private Cur q;
        private boolean open;

        CheckValve(ElementSpec s) {
            super(s, 0);
        }

        private Law law() {
            return open ? new Resistor(p("r")) : new Switch(false);
        }

        @Override
        void buildInside() {
            int jin = at(port("in", Conductor.WATER, 0)), jout = at(port("out", Conductor.WATER, 1));
            law = between(law(), jin, jout);
            q = cur(law, 0);
            uin = pot(jin);
            uout = pot(jout);
        }

        @Override
        void refresh() {
            setLaw(law, law());
        }

        @Override
        public boolean fixPieces(View v) {
            if (margin(v) >= 0) return false;
            open = !open;
            isl.net.setLaw(law, law());
            return true;
        }

        @Override
        public double margin(View v) {
            if (burnt) return INF;
            return open ? q.of(v) + EPS_I : v.v(uout) - v.v(uin) + EPS_H;
        }

        @Override
        public void monitor(IntList vars) {
            if (!burnt) vars.addAll(probes);
        }

        @Override
        void values(View v, Map<String, Double> m) {
            m.put("open", open ? 1.0 : 0.0);
            if (!burnt) m.put("flow", q.of(v));
        }
    }

    /**
     * ELECTRIC_PUMP: a crest at the inlet's elevation h that lets water in only (it cannot suck air,
     * and a check valve keeps water from running back), then a {@link Motor} on the cable:
     *
     *     Q = (H_in - max(H_m, h)) / r >= 0,   H_out = H_m + headPerAmp |I|,
     *     U_a - U_b = rWinding I + sign(I) 9.81 headPerAmp Q.
     *
     * Water that others push through it generates nothing (piece IDLE). Look On above 1 W; burns
     * out above maxPower.
     *
     * With `phases` = 3 every phase has a winding of its own and headPerAmp counts per phase, so that a balanced
     * current I in each lifts by 3 headPerAmp I. The law ({@link PolyMotor}) goes by |i| = the root of the sum of
     * the |I_k|^2 with k = sqrt(3) headPerAmp; phases without voltage take no current, it then runs weaker on
     * the others.
     */
    static final class ElectricPump extends Part {
        private int crest = -1, motor = -1, u1, u2;
        private Cur q, i, ua, ub;
        /** With several phases or phase angles; else null, and ua, ub, i, turn hold. */
        private Star star;
        private final Star.Direction dir = new Star.Direction();
        private boolean on;
        private double z;
        private double h;
        private Side side = Side.NONE;
        private Turn turn = Turn.IDLE;
        private boolean lit, motorNext;

        ElectricPump(ElementSpec s) {
            super(s, 0);
        }

        /** The head per |i|. */
        private double lift() {
            return p("headPerAmp") * Math.sqrt(phases());
        }

        private Law motor() {
            if (star == null) return new Motor(lift(), G, p("rWinding"), turn);
            return new PolyMotor(star.n, lift(), G, p("rWinding"), on ? dir.c : new double[star.m], z, Star.LEAK, on);
        }

        @Override
        void buildInside() {
            int in = port("in", Conductor.WATER, 0);
            h = in >= 0 ? ports.get(in).elevation() : yLow + 0.25;
            int jin = at(in, true), jout = at(port("out", Conductor.WATER, 1), true);
            int pa = phase("", 1), pb = phase("", 0);
            star = Star.load(this, "", pb);
            on = false;
            turn = Turn.IDLE;
            crest = node(new Crest(h, p("r"), side));
            isl.net.connect(jin, crest);
            motor = node(motor());
            isl.net.connect(crest, motor);
            isl.net.connect(motor, jout);
            u1 = u(crest, 0);
            u2 = u(crest, 1);
            q = cur(crest, 0);
            if (star != null) {
                star.connect(motor);
                return;
            }
            int ja = at(pa >= 0 ? pa : port("a", Conductor.CABLE_A, 0), false);
            int jb = at(pb >= 0 ? pb : port("b", Conductor.CABLE_B, 0), false);
            isl.net.connect(ja, motor);
            isl.net.connect(jb, motor);
            i = cur(motor, 2);
            ua = vol(ja);
            ub = vol(jb);
        }

        @Override
        void refresh() {
            setLaw(crest, new Crest(h, p("r"), side));
            setLaw(motor, motor());
        }

        private double volts(View v) {
            return ua.of(v) - ub.of(v);
        }

        private double power(View v) {
            return burnt ? 0 : star != null ? star.power(v) : volts(v) * i.of(v);
        }

        /** The currents of the windings (without the input's leakage). */
        private double[] windings(View v) {
            double[] a = star.amps(v), b = star.volts(v);
            for (int k = 0; k < a.length; k++) a[k] -= Star.LEAK * b[k];
            return a;
        }

        /** The voltage the flow asks for before current flows (0 while the crest's piece is wrong and the flow runs back). */
        private double back(View v) {
            return G * lift() * Math.max(0, q.of(v));
        }

        private double waterMargin(View v) {
            double H1 = v.v(u1), H2 = v.v(u2);
            return EPS_H + switch (side) {
                case BOTH -> Math.min(H1 - H2, Math.min(H1, H2) - h);
                case FROM_1 -> Math.min(H1 - h, h - H2);
                default -> Math.max(h - H1, H2 - H1);
            };
        }

        private double motorMargin(View v) {
            if (star != null) {
                if (!on) return back(v) - Star.norm(star.volts(v)) + EPS_V;
                double[] w = windings(v);
                return Math.min(Star.dot(w, dir.c) + EPS_I, dir.margin(w));
            }
            return switch (turn) {
                case FORWARD -> i.of(v) + EPS_I;
                case REVERSE -> EPS_I - i.of(v);
                case IDLE -> back(v) - Math.abs(volts(v)) + EPS_V;
            };
        }

        /**
         * One piece at a time and only to a neighbouring one, the water and the motor taking turns: the
         * two sides are coupled so strongly that changing both at once can go round in circles.
         */
        @Override
        public boolean fixPieces(View v) {
            if (burnt) return false;
            boolean electric = motorMargin(v) < 0 || star != null && on && dir.stale(windings(v));
            motorNext = !motorNext;
            if (waterMargin(v) < 0 && !(electric && !motorNext)) {
                double H1 = v.v(u1), H2 = v.v(u2);
                side = switch (side) {
                    case BOTH -> H1 < h || H1 < H2 ? Side.NONE : Side.FROM_1;
                    case FROM_1 -> H1 < h ? Side.NONE : Side.BOTH;
                    default -> H2 >= h ? Side.BOTH : Side.FROM_1;
                };
                isl.net.setLaw(crest, new Crest(h, p("r"), side));
                return true;
            }
            if (!electric) return false;
            if (star != null) {
                fixStar(v);
                isl.net.setLaw(motor, motor());
                return true;
            }
            double u = volts(v), e = back(v);
            turn = turn != Turn.IDLE && Math.abs(u) <= e + EPS_V ? Turn.IDLE : u > 0 ? Turn.FORWARD : Turn.REVERSE;
            isl.net.setLaw(motor, motor());
            return true;
        }

        /** The motor starts, stops, or its currents have turned: the next expansion of the law. */
        private void fixStar(View v) {
            double e = back(v);
            if (!on) {
                double[] u = star.volts(v);
                on = true;
                dir.take(u);
                z = Math.max(0, Math.min(1e6, e * p("rWinding") / Math.max(1e-6, Star.norm(u) - e)));
                return;
            }
            double[] w = windings(v);
            if (Star.dot(w, dir.c) < -EPS_I) {
                on = false;
                return;
            }
            dir.take(w);
            z = Math.max(0, Math.min(1e6, e / Math.max(1e-9, Star.norm(w))));
        }

        @Override
        public double margin(View v) {
            if (burnt) return INF;
            double P = power(v);
            double m = Math.min(waterMargin(v), motorMargin(v));
            return Math.min(m, Math.min(p("maxPower") - P, (lit ? P - 1 : 1 - P) + 1e-6));
        }

        @Override
        public void monitor(IntList vars) {
            if (!burnt) vars.addAll(probes);
        }

        @Override
        boolean limits(View v, double t) {
            if (burnt || power(v) <= p("maxPower")) return false;
            burn("power above " + p("maxPower") + " W", t);
            return true;
        }

        @Override
        void looks(View v, double t) {
            if (burnt) return;
            dir.settled();
            lit = power(v) > 1;
            want = lit ? "On" : "Off";
        }

        @Override
        void values(View v, Map<String, Double> m) {
            if (burnt) return;
            m.put("flow", q.of(v));
            m.put("head", lift() * (star != null ? Star.norm(windings(v)) : Math.abs(i.of(v))));
            m.put("volts", star != null ? star.meanVolts(v) : volts(v));
            m.put("current", star != null ? star.maxAmps(v) : i.of(v));
            m.put("power", power(v));
            m.put("maxPower", p("maxPower"));
            m.put("on", lit ? 1.0 : 0.0);
            m.put("phases", (double) phases());
        }
    }

    /**
     * DRAIN: every port on one node, free outflow at the floor y: Q_out = max(H - y, 0) / r
     * ({@link Outfall}; pieces flowing and dry).
     */
    static final class Drain extends Part {
        private int j = -1, out = -1, outEdge = -1, potJ = -1;
        private boolean flowing;

        Drain(ElementSpec s) {
            super(s, 0);
        }

        @Override
        void buildPorts() {
            j = junction(yLow, outside);
            java.util.Arrays.fill(portNode, j);
        }

        @Override
        void buildInside() {
            out = node(new Outfall(yLow, p("r"), flowing));
            outEdge = isl.net.connect(j, out);
            potJ = pot(j);
        }

        @Override
        void refresh() {
            setLaw(out, new Outfall(yLow, p("r"), flowing));
        }

        @Override
        public boolean fixPieces(View v) {
            if (burnt) return false;
            if (margin(v) >= 0) return false;
            flowing = v.v(potJ) >= yLow;
            isl.net.setLaw(out, new Outfall(yLow, p("r"), flowing));
            return true;
        }

        @Override
        public double margin(View v) {
            if (burnt) return INF;
            double H = v.v(potJ);
            return flowing ? H - yLow + EPS_H : yLow - H + EPS_H;
        }

        @Override
        public void monitor(IntList vars) {
            if (!burnt) vars.add(potJ);
        }

        @Override
        void values(View v, Map<String, Double> m) {
            if (!burnt) m.put("flow", isl.net.sign(out, outEdge) * v.v(isl.net.varI(outEdge)));
        }
    }

    /**
     * GENERATOR: a water turbine driving a generator.
     *
     * Water path from "in" to "out": the rotor as water inertia L = `inertia` (L dQ/dt = the head
     * across it; its flow Q is the stored quantity), resistance r + friction, and the generator:
     * a {@link ScaledGyrator} with
     *
     *     E = U_a - U_b = emfPerFlow Q,   dH = (emfPerFlow / 9.81) I,
     *
     * I being the current out through "a" (behind rInternal) and back in through "b", dH the head
     * the load takes from the water. Water power 9.81 dH Q equals electric power E I. A freewheel
     * from "out" back to "in" (an ideal one-way contact) lets the rotor overrun the water: when the
     * supply stops, the rotor's flow circulates inside and decays with L / (r + friction + load).
     *
     * With `phases` = 3 the machine has three windings with the EMF emfPerFlow Q at 0, -120 and +120 degrees, each
     * behind rInternal, from "N" to "L1", "L2", "L3"; dH = (emfPerFlow / 9.81) times the sum of the currents in
     * phase with their EMF ({@link PolyGyrator}), so that the water gives what the phases take together. While
     * only L1 has a cable this is the one-phase machine.
     *
     * Frequency f = freqPerFlow |Q|. Looks by f: Off below 1 Hz, Slow below 30, Normal below 70,
     * else Fast. Explodes above maxPower (|E I|); its casing bursts when the pressure head H - y at its inlet or outlet
     * exceeds burstHead.
     */
    static final class Generator extends Part implements Island.ElectricLike {
        private static final double[] BANDS = {1, 30, 70};
        private int flow = -1, gyr = -1, res = -1, rint = -1, diode = -1, uin, uout, a, b;
        private Cur diodeI, gyrI3;
        private Star star;
        private boolean freewheel;
        private int band;

        Generator(ElementSpec s) {
            super(s, 1);
        }

        private double ke() {
            return p("emfPerFlow");
        }

        @Override
        void buildInside() {
            int in = port("in", Conductor.WATER, 0), out = port("out", Conductor.WATER, 1);
            a = phase("", 1);
            b = phase("", 0);
            if (a < 0) a = port("a", Conductor.CABLE_A, 0);
            if (b < 0) b = port("b", Conductor.CABLE_B, 0);
            star = phasor != null && electricPort() >= 0 && phasor[electricPort()] ? Star.machine(this) : null;
            int jin = at(in, true), jout = at(out, true);
            var net = isl.net;
            flow = node(new Flow(0));
            net.connect(jin, flow);
            res = node(new Resistor(p("r") + p("friction")));
            net.connect(flow, res);
            gyr = node(gyrator());
            net.connect(res, gyr);
            net.connect(gyr, jout);
            if (star != null) {
                star.connect(gyr);
            } else {
                rint = node(new Resistor(p("rInternal")));
                net.connect(gyr, rint);
                net.connect(gyr, at(b, false));
                net.connect(rint, at(a, false));
                gyrI3 = cur(gyr, 2);
            }
            diode = between(freewheel ? new Resistor(CONTACT) : new Switch(false), jout, jin);
            uin = pot(jin);
            uout = pot(jout);
            diodeI = cur(diode, 0);
        }

        @Override
        void refresh() {
            setLaw(res, new Resistor(p("r") + p("friction")));
            setLaw(gyr, gyrator());
            if (star == null) setLaw(rint, new Resistor(p("rInternal")));
        }

        @Override
        void states(List<StateDef> out) {
            var net = isl.net;
            double L = p("inertia");
            int e1 = net.port(flow, 0), e2 = net.port(flow, 1);
            out.add(new StateDef(this, 0, flow, 1, new int[]{net.varU(e1), net.varU(e2)}, new double[]{1 / L, -1 / L}));
        }

        /** The higher pressure head of its two sides. */
        private double pressure(View v) {
            return Math.max(v.v(uin), v.v(uout)) - yLow;
        }

        private Law gyrator() {
            return star != null ? new PolyGyrator(star.n, ke(), G, p("rInternal")) : new ScaledGyrator(ke(), G);
        }

        @Override
        boolean polyphase() {
            return !burnt && phases() > 1 && (isLinked(phase("", 2)) || isLinked(phase("", 3)));
        }

        /** The first electric port, of whatever phase. */
        @Override
        public int electricPort() {
            for (int i = 0; i < ports.size(); i++) if (ports.get(i).conductor() != Conductor.WATER) return i;
            return -1;
        }

        /** The current out through "a", or the sum of all phases' currents in phase with their EMF. */
        private double current(View v) {
            return star != null ? star.torque(v) : -gyrI3.of(v);
        }

        @Override
        void openPhases(View v, double[] pot, double[] potIm) {
            if (!burnt && star == null) Star.open(this, ke() * x(v, 0), pot, potIm);
        }

        @Override
        int base(int port) {
            return !burnt && star == null ? Star.base(this, port) : port;
        }

        @Override
        public double power(View v) {
            if (burnt) return 0;
            return ke() * x(v, 0) * current(v);
        }

        @Override
        public double frequency(View v) {
            return burnt ? 0 : p("freqPerFlow") * Math.abs(x(v, 0));
        }

        @Override
        public boolean fixPieces(View v) {
            if (burnt) return false;
            boolean ok = freewheel ? diodeI.of(v) >= -EPS_I : v.v(uout) - v.v(uin) <= EPS_H;
            if (ok) return false;
            freewheel = !freewheel;
            isl.net.setLaw(diode, freewheel ? new Resistor(CONTACT) : new Switch(false));
            return true;
        }

        @Override
        public double margin(View v) {
            if (burnt) return INF;
            double m = freewheel ? diodeI.of(v) + EPS_I : v.v(uin) - v.v(uout) + EPS_H;
            m = Math.min(m, p("maxPower") - Math.abs(power(v)));
            m = Math.min(m, p("burstHead") - pressure(v));
            return Math.min(m, bandMargin(frequency(v), band, BANDS, 1e-6));
        }

        @Override
        public void monitor(IntList vars) {
            if (!burnt) vars.addAll(probes);
        }

        @Override
        boolean limits(View v, double t) {
            if (burnt) return false;
            if (pressure(v) > p("burstHead")) {
                burst("pressure above " + p("burstHead") + " m");
                return true;
            }
            if (Math.abs(power(v)) <= p("maxPower")) return false;
            burn("power above " + p("maxPower") + " W", t);
            return true;
        }

        @Override
        void looks(View v, double t) {
            if (burnt) return;
            band = band(frequency(v), BANDS);
            want = kind.looks.get(band);
        }

        @Override
        void values(View v, Map<String, Double> m) {
            double q = burnt ? 0 : x(v, 0);
            m.put("omega", q);
            m.put("frequency", frequency(v));
            m.put("emf", ke() * q);
            m.put("power", power(v));
            m.put("maxPower", p("maxPower"));
            m.put("phases", (double) phases());
            if (burnt) return;
            m.put("flow", q);
            m.put("headIn", v.v(uin) - yLow);
            m.put("headOut", v.v(uout) - yLow);
            m.put("volts", star != null ? star.meanVolts(v) : ke() * q - p("rInternal") * current(v));
            m.put("current", star != null ? star.maxAmps(v) : current(v));
        }

        @Override
        void spread(Map<BlockPos, Content> m) {
            for (BlockPos bl : blocks) m.computeIfAbsent(bl, k -> new Content()).rotor += st[0] / blocks.size();
        }

        @Override
        boolean collect(Map<BlockPos, Content> m) {
            boolean any = false;
            double q = 0;
            for (BlockPos bl : blocks) {
                Content c = m.get(bl);
                if (c != null) {
                    q += c.rotor;
                    any = true;
                }
            }
            if (any) st[0] = q;
            return any;
        }
    }
}
