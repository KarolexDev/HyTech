package com.karolex.hydrodynamics.solver.model;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.karolex.hydrodynamics.solver.num.IntList;

/**
 * The network (theory, Section 1.1): a directed multigraph. Edges carry U and I, nodes hold laws.
 *
 * Every edge e has two variables, U_e and I_e = U_e + 1; I_e flows from the edge's tail to its
 * head. Every node has the additional variables of its law. Node, edge and variable ids are never
 * reused, so solvers can keep arrays indexed by them. Every edit is announced to the listeners,
 * in the order they were added (the region tree first), so that any number of solvers can follow
 * one network.
 */
public final class Network {
    /** Receives every edit. Removals are announced before the data goes away. */
    public interface Listener {
        /** oldX: the node's first additional variable before the change (new ones if their number changed). */
        default void lawChanged(int node, Law old, int oldX) {
        }

        default void nodeAdded(int node, int near) {
        }

        default void edgeAdded(int edge) {
        }

        default void edgeRemoving(int edge) {
        }

        default void nodeRemoving(int node) {
        }

        default void nodeRemoved(int node) {
        }
    }

    private Law[] law = new Law[64];
    private IntList[] ports = new IntList[64];
    private double[] px = new double[64], py = new double[64];
    private int[] xFirst = new int[64];
    private int nodeIds, liveNodes;

    private int[] tail = new int[64], head = new int[64], varU = new int[64];
    private int edgeIds, liveEdges;

    /** variable id -> its edge (>= 0), or -(node + 1) for an additional variable */
    private final IntList varOwner = new IntList(1024);

    private final List<Listener> listeners = new ArrayList<>();
    private int version;
    private int rowsVersion = -1, rowCount;
    private int[] rowStart = new int[0];

    // ------------------------------------------------------------------ listeners
    public void addListener(Listener l) {
        listeners.add(l);
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    public int version() {
        return version;
    }

    // ------------------------------------------------------------------ editing
    public int addNode(Law l, double x, double y) {
        return addNode(l, x, y, -1);
    }

    /** A new node; `near` is a node whose region it joins (for solvers with regions), or -1. */
    public int addNode(Law l, double x, double y, int near) {
        int v = nodeIds++;
        if (v == law.length) {
            int c = 2 * v;
            law = Arrays.copyOf(law, c);
            ports = Arrays.copyOf(ports, c);
            px = Arrays.copyOf(px, c);
            py = Arrays.copyOf(py, c);
            xFirst = Arrays.copyOf(xFirst, c);
        }
        law[v] = l;
        ports[v] = new IntList(4);
        px[v] = x;
        py[v] = y;
        xFirst[v] = newVars(l.extras(), -(v + 1));
        liveNodes++;
        version++;
        for (Listener li : listeners) li.nodeAdded(v, near);
        return v;
    }

    private int newVars(int count, int owner) {
        int first = varOwner.size;
        for (int i = 0; i < count; i++) varOwner.add(owner);
        return count == 0 ? -1 : first;
    }

    /** A new edge from tail to head; it becomes the last edge of both nodes. */
    public int connect(int t, int h) {
        if (t == h) throw new IllegalArgumentException("an edge needs two different nodes");
        if (law[t] == null || law[h] == null) throw new IllegalArgumentException("no such node");
        int e = edgeIds++;
        if (e == tail.length) {
            int c = 2 * e;
            tail = Arrays.copyOf(tail, c);
            head = Arrays.copyOf(head, c);
            varU = Arrays.copyOf(varU, c);
        }
        tail[e] = t;
        head[e] = h;
        varU[e] = newVars(2, e);
        ports[t].add(e);
        ports[h].add(e);
        liveEdges++;
        version++;
        for (Listener li : listeners) li.edgeAdded(e);
        return e;
    }

    public void disconnect(int e) {
        if (tail[e] < 0) throw new IllegalArgumentException("edge " + e + " is gone");
        for (Listener li : listeners) li.edgeRemoving(e);
        ports[tail[e]].remove(e);
        ports[head[e]].remove(e);
        tail[e] = -1;
        head[e] = -1;
        liveEdges--;
        version++;
    }

    public void removeNode(int v) {
        IntList p = ports[v];
        while (p.size > 0) disconnect(p.get(p.size - 1));
        for (Listener li : listeners) li.nodeRemoving(v);
        law[v] = null;
        ports[v] = null;
        liveNodes--;
        version++;
        for (Listener li : listeners) li.nodeRemoved(v);
    }

    /** Replace a node's law. New additional variables are allocated if their number changes. */
    public void setLaw(int v, Law l) {
        Law old = law[v];
        int oldX = xFirst[v];
        if (l.extras() != old.extras()) xFirst[v] = newVars(l.extras(), -(v + 1));
        law[v] = l;
        version++;
        for (Listener li : listeners) li.lawChanged(v, old, oldX);
    }

    // ------------------------------------------------------------------ reading
    public int nodeIds() {
        return nodeIds;
    }

    public int edgeIds() {
        return edgeIds;
    }

    public int nvars() {
        return varOwner.size;
    }

    public int nodeCount() {
        return liveNodes;
    }

    public int edgeCount() {
        return liveEdges;
    }

    public boolean alive(int v) {
        return v >= 0 && v < nodeIds && law[v] != null;
    }

    public boolean edgeAlive(int e) {
        return e >= 0 && e < edgeIds && tail[e] >= 0;
    }

    public Law law(int v) {
        return law[v];
    }

    public int degree(int v) {
        return ports[v].size;
    }

    /** The j-th edge of node v. */
    public int port(int v, int j) {
        return ports[v].get(j);
    }

    public int[] ports(int v) {
        return ports[v].toArray();
    }

    /** +1 if the current of edge e enters node v (v is its head), -1 if it leaves (v is its tail). */
    public int sign(int v, int e) {
        return head[e] == v ? 1 : -1;
    }

    public int tail(int e) {
        return tail[e];
    }

    public int head(int e) {
        return head[e];
    }

    public int other(int e, int v) {
        return tail[e] == v ? head[e] : tail[e];
    }

    public int varU(int e) {
        return varU[e];
    }

    public int varI(int e) {
        return varU[e] + 1;
    }

    /** The first additional variable of node v (-1 if none); there are law(v).extras() of them. */
    public int varX(int v) {
        return xFirst[v];
    }

    /** The edge of a variable, or -1 for an additional variable. */
    public int varEdge(int var) {
        int o = varOwner.get(var);
        return o >= 0 ? o : -1;
    }

    /** The node of an additional variable, or -1 for an edge variable. */
    public int varNode(int var) {
        int o = varOwner.get(var);
        return o < 0 ? -(o + 1) : -1;
    }

    /** True if the variable belongs to a live edge or to a live node's current extras. */
    public boolean varAlive(int var) {
        int o = varOwner.get(var);
        if (o >= 0) return tail[o] >= 0;
        int v = -(o + 1);
        return law[v] != null && xFirst[v] >= 0 && var >= xFirst[v] && var < xFirst[v] + law[v].extras();
    }

    public double x(int v) {
        return px[v];
    }

    public double y(int v) {
        return py[v];
    }

    /** True if the node brings relations (it has edges or additional variables). */
    public boolean hasRows(int v) {
        return law[v] != null && (ports[v].size > 0 || law[v].extras() > 0);
    }

    public boolean isNonlinear() {
        for (int v = 0; v < nodeIds; v++) if (law[v] instanceof NonlinearLaw) return true;
        return false;
    }

    // ------------------------------------------------------------------ relations
    /** The node's relations in global variables. */
    public Block block(int v) {
        Law l = law[v];
        int k = ports[v].size, a = l.extras();
        int rows = k + a, cols = 2 * k + a;
        if (l.legs() >= 0 && l.legs() != k)
            throw new IllegalStateException("node " + v + ": " + l.describe() + " needs " + l.legs() + " edges, it has " + k);
        double[] a0 = new double[rows * cols], a1 = new double[rows * cols];
        l.fill(k, a0, a1);
        int[] var = new int[cols];
        for (int j = 0; j < k; j++) {
            int e = ports[v].get(j);
            var[j] = varU[e];
            var[k + j] = varU[e] + 1;
            if (head[e] != v) {
                for (int r = 0; r < rows; r++) {
                    a0[r * cols + k + j] = -a0[r * cols + k + j];
                    a1[r * cols + k + j] = -a1[r * cols + k + j];
                }
            }
        }
        for (int i = 0; i < a; i++) var[2 * k + i] = xFirst[v] + i;
        return new Block(v, rows, cols, var, a0, a1);
    }

    /** The node's right-hand side at harmonic h (re and im of length rows). */
    public void rhs(int v, int h, double[] re, double[] im) {
        Arrays.fill(re, 0.0);
        Arrays.fill(im, 0.0);
        law[v].rhs(ports[v].size, h, re, im);
    }

    /** Every law must fit the number of edges of its node (Theorem 1 then holds). */
    public void check() {
        for (int v = 0; v < nodeIds; v++) {
            if (law[v] == null) continue;
            int legs = law[v].legs();
            if (legs >= 0 && legs != ports[v].size)
                throw new IllegalStateException("node " + v + ": " + law[v].describe() + " needs " + legs
                        + " edges, it has " + ports[v].size);
        }
    }

    /**
     * The canonical numbering of relations: nodes in increasing id, each with its rows in law
     * order. rowStart[v] is the first row of node v, or -1 if it has none.
     */
    public int[] rowStart() {
        refreshRows();
        return rowStart;
    }

    public int rowCount() {
        refreshRows();
        return rowCount;
    }

    private void refreshRows() {
        if (rowsVersion == version) return;
        if (rowStart.length < nodeIds) rowStart = new int[Math.max(nodeIds, 2 * rowStart.length)];
        int r = 0;
        for (int v = 0; v < nodeIds; v++) {
            if (hasRows(v)) {
                rowStart[v] = r;
                r += ports[v].size + law[v].extras();
            } else {
                rowStart[v] = -1;
            }
        }
        for (int v = nodeIds; v < rowStart.length; v++) rowStart[v] = -1;
        rowCount = r;
        rowsVersion = version;
    }
}
