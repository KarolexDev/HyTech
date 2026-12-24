package com.karolex.hydrodynamics.solver.regions;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.karolex.hydrodynamics.solver.model.Network;

/**
 * Nested regions (theory, Section 4.2). Finding good regions is a separate algorithm; this is the
 * stand-in of the Python version: recursive bisection by position, at the median of the wider axis.
 *
 * The tree follows the network's edits: added it as the network's first listener, a new node joins
 * the leaf of the node it is put near, a removed node leaves its leaf. The tree's shape never
 * changes.
 */
public final class Tree implements Network.Listener {
    public final Region root;
    /** All regions, children before parents; regions[i].index == i. */
    public final Region[] regions;
    private Region[] leafOf;

    private Tree(Region root, int nodeIds) {
        this.root = root;
        List<Region> order = new ArrayList<>();
        ArrayDeque<Region> stack = new ArrayDeque<>();
        stack.push(root);
        while (!stack.isEmpty()) {
            Region r = stack.pop();
            order.add(r);
            for (Region c : r.children) stack.push(c);
        }
        regions = new Region[order.size()];
        for (int i = 0; i < regions.length; i++) {
            regions[i] = order.get(regions.length - 1 - i);
            regions[i].index = i;
        }
        leafOf = new Region[Math.max(nodeIds, 16)];
        for (Region r : regions) for (int i = 0; i < r.nodes.size; i++) leafOf[r.nodes.get(i)] = r;
    }

    public Region leaf(int node) {
        return node < leafOf.length ? leafOf[node] : null;
    }

    public int depth() {
        int d = 0;
        for (Region r : regions) d = Math.max(d, r.depth);
        return d;
    }

    /** The smallest region that contains both. */
    public static Region lca(Region a, Region b) {
        while (a.depth > b.depth) a = a.parent;
        while (b.depth > a.depth) b = b.parent;
        while (a != b) {
            a = a.parent;
            b = b.parent;
        }
        return a;
    }

    /** The region that owns edge e: the smallest region holding both its ends. */
    public Region owner(Network net, int e) {
        return lca(leaf(net.tail(e)), leaf(net.head(e)));
    }

    /** The region where a variable is eliminated: its edge's owner, or its node's leaf. */
    public Region ownerOfVar(Network net, int var) {
        int e = net.varEdge(var);
        return e >= 0 ? owner(net, e) : leaf(net.varNode(var));
    }

    @Override
    public void nodeAdded(int node, int near) {
        if (near < 0 || leaf(near) == null) throw new IllegalArgumentException("a new node needs a node to be near");
        Region l = leafOf[near];
        if (node >= leafOf.length) leafOf = Arrays.copyOf(leafOf, Math.max(2 * leafOf.length, node + 1));
        l.nodes.add(node);
        leafOf[node] = l;
    }

    @Override
    public void nodeRemoved(int node) {
        Region l = leafOf[node];
        l.nodes.remove(node);
        leafOf[node] = null;
    }

    /** Regions by recursive bisection of the node positions; the tree is added as the first listener. */
    public static Tree bisect(Network net, int leafSize) {
        int count = 0;
        for (int v = 0; v < net.nodeIds(); v++) if (net.alive(v)) count++;
        int[] nodes = new int[count];
        count = 0;
        for (int v = 0; v < net.nodeIds(); v++) if (net.alive(v)) nodes[count++] = v;
        double[] xs = new double[nodes.length], ys = new double[nodes.length];
        for (int i = 0; i < nodes.length; i++) {
            xs[i] = net.x(nodes[i]);
            ys[i] = net.y(nodes[i]);
        }
        Region root = new Region(null);
        int[] idx = new int[nodes.length];
        for (int i = 0; i < idx.length; i++) idx[i] = i;
        ArrayDeque<Object[]> stack = new ArrayDeque<>();
        stack.push(new Object[]{root, 0, idx.length});
        while (!stack.isEmpty()) {
            Object[] top = stack.pop();
            Region r = (Region) top[0];
            int from = (Integer) top[1], to = (Integer) top[2];
            if (to - from <= leafSize) {
                for (int i = from; i < to; i++) r.nodes.add(nodes[idx[i]]);
                continue;
            }
            double minx = Double.MAX_VALUE, maxx = -Double.MAX_VALUE, miny = Double.MAX_VALUE, maxy = -Double.MAX_VALUE;
            for (int i = from; i < to; i++) {
                minx = Math.min(minx, xs[idx[i]]);
                maxx = Math.max(maxx, xs[idx[i]]);
                miny = Math.min(miny, ys[idx[i]]);
                maxy = Math.max(maxy, ys[idx[i]]);
            }
            double[] key = maxx - minx >= maxy - miny ? xs : ys;
            sortByKey(idx, from, to, key);
            int half = from + (to - from) / 2;
            Region a = new Region(r), b = new Region(r);
            r.children = new Region[]{a, b};
            stack.push(new Object[]{a, from, half});
            stack.push(new Object[]{b, half, to});
        }
        Tree t = new Tree(root, net.nodeIds());
        net.addListener(t);
        return t;
    }

    /** Stable sort of idx[from..to) by key[idx[i]] (merge sort). */
    static void sortByKey(int[] idx, int from, int to, double[] key) {
        int n = to - from;
        if (n < 2) return;
        int[] buf = new int[n];
        for (int width = 1; width < n; width *= 2) {
            for (int lo = 0; lo < n; lo += 2 * width) {
                int mid = Math.min(lo + width, n), hi = Math.min(lo + 2 * width, n);
                int i = lo, j = mid, k = lo;
                while (i < mid && j < hi) buf[k++] = key[idx[from + j]] < key[idx[from + i]] ? idx[from + j++] : idx[from + i++];
                while (i < mid) buf[k++] = idx[from + i++];
                while (j < hi) buf[k++] = idx[from + j++];
            }
            System.arraycopy(buf, 0, idx, from, n);
        }
    }
}
