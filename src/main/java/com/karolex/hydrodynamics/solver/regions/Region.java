package com.karolex.hydrodynamics.solver.regions;

import com.karolex.hydrodynamics.solver.num.IntList;

/** A region (theory, Section 4): a leaf holds nodes, an inner region holds two children. */
public final class Region {
    public final Region parent;
    public Region[] children = new Region[0];
    public final IntList nodes = new IntList(4);
    public final int depth;
    public int index = -1;

    Region(Region parent) {
        this.parent = parent;
        this.depth = parent == null ? 0 : parent.depth + 1;
    }

    public boolean leaf() {
        return children.length == 0;
    }

    @Override
    public String toString() {
        String kind = leaf() ? nodes.size + " nodes" : children.length + " children";
        return "region " + index + " (depth " + depth + ", " + kind + ")";
    }
}
