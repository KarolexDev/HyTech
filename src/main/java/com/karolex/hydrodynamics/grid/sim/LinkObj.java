package com.karolex.hydrodynamics.grid.sim;

import com.karolex.hydrodynamics.grid.api.Conductor;
import com.karolex.hydrodynamics.grid.api.Link;
import com.karolex.hydrodynamics.solver.model.GridLaws.Crest;
import com.karolex.hydrodynamics.solver.model.GridLaws.Side;
import com.karolex.hydrodynamics.solver.model.Laws.Resistor;
import com.karolex.hydrodynamics.solver.num.IntList;

/**
 * A link between two port junctions. Electric: one ideal edge (or a contact resistance where ideal
 * edges would close a ring: the current around it would have no unique value). Water: a crest node between the
 * two junctions, Q = (max(H1, h) - max(H2, h)) / R with h the opening's elevation and R half a
 * pipe block ({@link Crest}); its piece follows the heads on both sides.
 */
final class LinkObj implements Unit {
    /** Resistance of a water link, m per L/s: half a pipe block. */
    static final double R = 0.005;

    final Link link;
    final Part a, b;
    final int pa, pb;
    final boolean water;
    final double h;
    Side side = Side.NONE;
    int crest = -1, edgeA = -1, edgeB = -1;
    private int uA = -1, uB = -1;
    private Island isl;

    LinkObj(Link link, Part a, Part b) {
        this.link = link;
        this.a = a;
        this.b = b;
        this.pa = link.portA();
        this.pb = link.portB();
        this.water = a.ports.get(pa).conductor() == Conductor.WATER;
        double ea = a.ports.get(pa).elevation(), eb = b.ports.get(pb).elevation();
        this.h = Double.isNaN(ea) ? eb : Double.isNaN(eb) ? ea : Math.max(ea, eb);
    }

    void build(Island isl) {
        this.isl = isl;
        int ja = a.portNode[pa], jb = b.portNode[pb];
        if (water) {
            crest = isl.net.addNode(new Crest(h, R, side), 0, 0);
            edgeA = isl.net.connect(ja, crest);
            edgeB = isl.net.connect(crest, jb);
        } else {
            int[] e = wire(ja, jb);
            edgeA = e[0];
            edgeB = e[1];
            int ia = isl.im(ja), ib = isl.im(jb);
            if (ia >= 0 && ib >= 0) {
                e = wire(ia, ib);
                a.linkEdgeIm[pa] = e[0];
                b.linkEdgeIm[pb] = e[1];
            }
        }
        a.linkEdge[pa] = edgeA;
        b.linkEdge[pb] = edgeB;
        uA = isl.potVar(ja);
        uB = isl.potVar(jb);
        a.linked(pa, jb);
        b.linked(pb, ja);
    }

    /** Joins two electric junctions; returns the edges at each (-1: they are one node). */
    private int[] wire(int ja, int jb) {
        if (ja == jb) return new int[]{-1, -1};
        if (isl.ideal(ja, jb)) {
            int e = isl.net.connect(ja, jb);
            return new int[]{e, e};
        }
        int contact = isl.net.addNode(new Resistor(Part.CONTACT), 0, 0);
        int ea = isl.net.connect(ja, contact);
        return new int[]{ea, isl.net.connect(contact, jb)};
    }

    /** The flow from a to b now. */
    double flow(View v) {
        if (edgeA < 0) return 0;
        return -isl.net.sign(a.portNode[pa], edgeA) * v.v(isl.net.varI(edgeA));
    }

    @Override
    public boolean fixPieces(View v) {
        if (!water) return false;
        double H1 = v.v(uA), H2 = v.v(uB);
        if (margin(side, H1, H2, h) >= 0) return false;
        side = Side.of(H1, H2, h);
        isl.net.setLaw(crest, new Crest(h, R, side));
        return true;
    }

    @Override
    public double margin(View v) {
        return water ? margin(side, v.v(uA), v.v(uB), h) : Double.POSITIVE_INFINITY;
    }

    @Override
    public void monitor(IntList vars) {
        if (!water) return;
        vars.add(uA);
        vars.add(uB);
    }

    /** How far heads H1, H2 are inside the piece `s` of a crest at h. */
    static double margin(Side s, double H1, double H2, double h) {
        double up1 = H1 - h + Part.EPS_H, dn1 = h - H1 + Part.EPS_H;
        double up2 = H2 - h + Part.EPS_H, dn2 = h - H2 + Part.EPS_H;
        return switch (s) {
            case BOTH -> Math.min(up1, up2);
            case FROM_1 -> Math.min(up1, dn2);
            case FROM_2 -> Math.min(up2, dn1);
            case NONE -> Math.min(dn1, dn2);
        };
    }
}
