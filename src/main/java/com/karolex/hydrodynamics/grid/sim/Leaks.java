package com.karolex.hydrodynamics.grid.sim;

import java.util.Map;

import com.karolex.hydrodynamics.grid.api.BlockPos;
import com.karolex.hydrodynamics.grid.api.WorldAction;
import com.karolex.hydrodynamics.solver.model.GridLaws.Outfall;

/**
 * What too much pressure does to a pipe. With P the pressure head H - y at a place (y = the floor) and
 * B = burstHead:
 *
 * <pre>
 *     Q_out = max(P - 0.92 B, 0) / {@link #R_LEAK}     whole pipe: it sprays from 92 % on,
 *     Q_out = max(P, 0) / {@link #R_TORN}              torn: the water pours out at the floor.
 * </pre>
 *
 * Both are continuous and piecewise linear ({@link Outfall}); a dry piece needs no node, so a pipe
 * under normal pressure costs nothing. A run leaks at each of its ends (the pressure is linear between
 * them, so the highest is at an end), a junction in its center, a column at its bottom. Above B the block with
 * the highest pressure tears: one {@link WorldAction.Rupture}, and that place stays torn until the world
 * replaces the element. An element with the parameter ruptured = 1 is torn from the start and
 * sends none.
 *
 * Stored: torn (0, or the place + 1) and the leak level the world shows; neither is a quantity of the
 * network. The level (1 from 80 %, 2 from 92 %) falls back 2 % of B lower than it rose; 3 = a torn
 * place with water coming out.
 */
final class Leaks {
    static final double DRIP = 0.80, SPRAY = 0.92, BACK = 0.02;
    /** m per L/s: at 60 m of burst head a pipe end sprays up to 9.6 L/s before it tears. */
    static final double R_LEAK = 0.5;
    /** m per L/s, as a drain. */
    static final double R_TORN = 0.02;
    /** A torn place counts as pouring from this head above its floor (1 L/s), and as dry below a tenth of it. */
    private static final double POUR = 0.02;

    private final Part p;
    /** Where torn and level are in {@link Part#st}. */
    private final int torn, level;
    /** burstHead, and whether any place lets water out now. */
    private double burst = Part.INF;
    private int flowing;
    private int[] at = new int[0], pot = new int[0], out = new int[0];
    private BlockPos[] block = new BlockPos[0];

    Leaks(Part p, int firstState) {
        this.p = p;
        torn = firstState;
        level = firstState + 1;
    }

    /** The places by junction and block, once per build. */
    void build(int[] junctions, BlockPos[] blocks) {
        at = junctions;
        block = blocks;
        pot = new int[at.length];
        out = new int[at.length];
        java.util.Arrays.fill(out, -1);
        flowing = 0;
        burst = p.p("burstHead");
        for (int k = 0; k < at.length; k++) {
            pot[k] = p.isl.potVar(at[k]);
            if (!p.probes.contains(pot[k])) p.probes.add(pot[k]);
        }
        if (p.st[torn] > at.length) p.st[torn] = 0;
        if (p.p("ruptured") > 0.5) p.st[torn] = 1;
    }

    /** The burst pressure or a law's parameter changed. */
    void refresh() {
        for (int k = 0; k < out.length; k++) dry(k);
        burst = p.p("burstHead");
    }

    private boolean isTorn() {
        return p.st[torn] > 0;
    }

    private int place() {
        return (int) p.st[torn] - 1;
    }

    /** The head above which place k lets water out. */
    private double sill(int k) {
        return isTorn() ? k == place() ? p.yLow : Part.INF : p.yLow + SPRAY * burst;
    }

    private void dry(int k) {
        if (out[k] < 0) return;
        p.isl.net.removeNode(out[k]);
        p.inside.remove(out[k]);
        out[k] = -1;
        flowing--;
    }

    boolean fixPieces(View v) {
        boolean ch = false;
        for (int k = 0; k < at.length; k++) {
            double over = v.v(pot[k]) - sill(k);
            if (out[k] >= 0 && over < -Part.EPS_H) {
                dry(k);
                ch = true;
            } else if (out[k] < 0 && over > Part.EPS_H) {
                out[k] = p.node(new Outfall(sill(k), isTorn() ? R_TORN : R_LEAK, true));
                p.isl.net.connect(at[k], out[k]);
                flowing++;
                ch = true;
            }
        }
        return ch;
    }

    /** The place with the highest pressure. */
    private int worst(View v) {
        if (isTorn()) return place();
        int w = 0;
        for (int k = 1; k < at.length; k++) if (v.v(pot[k]) > v.v(pot[w])) w = k;
        return w;
    }

    /** The highest pressure head (at the torn place, if there is one). */
    private double pressure(View v) {
        if (isTorn()) return v.v(pot[place()]) - p.yLow;
        double h = v.v(pot[0]);
        for (int k = 1; k < at.length; k++) h = Math.max(h, v.v(pot[k]));
        return h - p.yLow;
    }

    double margin(View v) {
        if (at.length == 0) return Part.INF;
        double P = pressure(v), B = burst;
        int l = (int) p.st[level];
        if (l == 0 && flowing == 0 && !isTorn()) return DRIP * B - P + 2 * Part.EPS_H; // nearly always
        double m = Part.INF;
        for (int k = 0; k < at.length; k++) {
            double over = v.v(pot[k]) - sill(k);
            m = Math.min(m, (out[k] >= 0 ? over : -over) + Part.EPS_H);
        }
        if (isTorn()) return Math.min(m, l == 3 ? P - POUR / 10 : POUR - P);
        m = Math.min(m, B - P);
        if (l == 3) return -1;
        if (l < 2) m = Math.min(m, (l == 0 ? DRIP : SPRAY) * B - P + 2 * Part.EPS_H);
        if (l > 0) m = Math.min(m, P - ((l == 1 ? DRIP : SPRAY) - BACK) * B);
        return m;
    }

    double overPressure(View v) {
        return at.length == 0 || isTorn() ? 0 : pressure(v) / burst;
    }

    void tear(View v) {
        int w = worst(v);
        for (int k = 0; k < out.length; k++) dry(k);
        p.st[torn] = w + 1;
        p.isl.sim.emit(new WorldAction.Rupture(p.id, block[w], "pressure above " + burst + " m"));
    }

    /** Tells the world when the level changed. */
    void show(View v) {
        if (at.length == 0) return;
        double P = pressure(v), B = burst;
        int was = (int) p.st[level], l = was;
        if (isTorn()) {
            if (l != 3) l = P > POUR ? 3 : 0;
            else if (P < POUR / 10) l = 0;
        } else {
            if (l == 3) l = 0;
            if (P > SPRAY * B) l = 2;
            else if (P > DRIP * B) l = Math.max(l, 1);
            if (l == 2 && P < (SPRAY - BACK) * B) l = 1;
            if (l == 1 && P < (DRIP - BACK) * B) l = 0;
        }
        if (l == was) return;
        p.st[level] = l;
        p.isl.sim.emit(new WorldAction.Leak(p.id, block[worst(v)], l));
    }

    /** After a load: the leak the world has to show again. */
    void resend() {
        if (at.length == 0 || p.st[level] < 1) return;
        BlockPos b = block[isTorn() ? place() : 0];
        if (!isTorn() && p.isl.lastZ != null) {
            double[] z = p.isl.lastZ;
            int w = 0;
            for (int k = 1; k < at.length; k++) if (z[pot[k]] > z[pot[w]]) w = k;
            b = block[w];
        }
        p.isl.sim.emit(new WorldAction.Leak(p.id, b, (int) p.st[level]));
    }

    /** "leak": the water lost, L/s. */
    void values(View v, Map<String, Double> m) {
        double q = 0;
        for (int k = 0; k < at.length; k++)
            if (out[k] >= 0) q += Math.max(0, v.v(pot[k]) - sill(k)) / (isTorn() ? R_TORN : R_LEAK);
        if (q > 0) m.put("leak", q);
    }
}
