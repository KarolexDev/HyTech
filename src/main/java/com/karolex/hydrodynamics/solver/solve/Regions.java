package com.karolex.hydrodynamics.solver.solve;

import java.util.ArrayDeque;
import java.util.Arrays;

import com.karolex.hydrodynamics.solver.model.Block;
import com.karolex.hydrodynamics.solver.model.Law;
import com.karolex.hydrodynamics.solver.model.Network;
import com.karolex.hydrodynamics.solver.model.SingularNetwork;
import com.karolex.hydrodynamics.solver.num.Dense;
import com.karolex.hydrodynamics.solver.num.DenseQR;
import com.karolex.hydrodynamics.solver.num.IntList;
import com.karolex.hydrodynamics.solver.regions.Region;
import com.karolex.hydrodynamics.solver.regions.Tree;

/**
 * Solving with nested regions (theory, Section 4.2; port of netsolve/hierarchy.py).
 *
 * Upward, each region stacks the relations of its members (its nodes, or its children already
 * reduced to nodes), eliminates its interior and keeps one relation per boundary edge (Theorem 5).
 * At the top nothing is left on the boundary, and the top's interior is solved. Downward, each
 * region receives the values of its boundary variables and recovers its interior. After a change
 * only the regions above it are reduced again; on the way down a region is skipped if its boundary
 * values moved by no more than `tol` since it was last solved.
 *
 * With `lazy`, nothing is recovered after a change. Reading a value recovers only the regions on
 * the way from the top to the region that holds it. {@link #values()} recovers everything.
 *
 * Elimination uses a QR factorization with column pivoting of the interior columns, scaled to unit
 * length. If the boundary does not determine the whole interior, nothing outside the region can
 * (Theorem 5): the network has no unique static state, and the region that finds this is named.
 *
 * {@link Field} solves for other right-hand sides with the stored factors; a right-hand side on a
 * few rows climbs only the paths from their leaves, and values come down only where they are read.
 */
public final class Regions implements Solver {
    final Network net;
    final Tree tree;
    final Point p;
    final boolean cx;
    final int w;
    final double tol, rankTol;
    final boolean lazy;

    /**
     * What a region keeps after elimination: x_det = k - K x_rest with K = S R^-1 Q1^H A_rest and
     * k = S R^-1 Q1^H c, S = diag(sp) the column scaling in pivot order.
     */
    static final class Reduced {
        int rows, total, ni, nb, rowInParent = -1;
        int[] keys, keyRow, keyRows;     // layout: node ids (leaf) or child region indices
        int[] det, rest;
        DenseQR qr;
        double[] sp, K, k, M, c, seen;
    }

    final Reduced[] red;
    double[] value = new double[0];
    int[] ownerDepth = new int[0];
    int[] detRegion = new int[0], detPos = new int[0];
    int[] nodeRow = new int[0];
    private Block[] blocks = new Block[0];
    private final byte[] pending;
    private final IntList pendingList = new IntList();
    private final boolean[] dirty, check;
    private int[] mark = new int[0], posOf = new int[0];
    private int stamp;
    private Stats stats = new Stats();

    public Regions(Network net, Tree tree, Point p, double tol, boolean lazy) {
        this(net, tree, p, tol, 1e-11, lazy);
    }

    public Regions(Network net, Tree tree, Point p, double tol, double rankTol, boolean lazy) {
        net.check();
        this.net = net;
        this.tree = tree;
        this.p = p;
        this.cx = p.complex();
        this.w = cx ? 2 : 1;
        this.tol = tol;
        this.rankTol = rankTol;
        this.lazy = lazy;
        int R = tree.regions.length;
        red = new Reduced[R];
        pending = new byte[R];
        dirty = new boolean[R];
        check = new boolean[R];
        grow();
        Arrays.fill(ownerDepth, -1);
        for (int e = 0; e < net.edgeIds(); e++) if (net.edgeAlive(e)) ownerDepth[e] = tree.owner(net, e).depth;
        net.addListener(this);
        for (Region r : tree.regions) reduce(r);
        Arrays.fill(dirty, true);
        if (!lazy) sweep();
        stats.factorizations = 1;
    }

    public String name() {
        return lazy ? "regions (lazy)" : "regions";
    }

    public boolean complex() {
        return cx;
    }

    public Stats stats() {
        return stats;
    }

    private void grow() {
        int nv = net.nvars();
        if (value.length < nv * w) {
            int old = detRegion.length;
            int cap = Math.max(nv, 2 * old);
            value = Arrays.copyOf(value, cap * w);
            detRegion = Arrays.copyOf(detRegion, cap);
            detPos = Arrays.copyOf(detPos, cap);
            mark = Arrays.copyOf(mark, cap);
            posOf = Arrays.copyOf(posOf, cap);
            Arrays.fill(detRegion, old, cap, -1);
        }
        int ne = net.edgeIds();
        if (ownerDepth.length < ne) {
            int old = ownerDepth.length;
            ownerDepth = Arrays.copyOf(ownerDepth, Math.max(ne, 2 * old));
            Arrays.fill(ownerDepth, old, ownerDepth.length, -1);
        }
        int nn = net.nodeIds();
        if (nodeRow.length < nn) {
            int cap = Math.max(nn, 2 * nodeRow.length);
            nodeRow = Arrays.copyOf(nodeRow, cap);
            blocks = Arrays.copyOf(blocks, cap);
        }
    }

    private void mark(Region r, int kind) {
        int i = r.index;
        if (pending[i] == 0) pendingList.add(i);
        if (pending[i] < kind) pending[i] = (byte) kind;
    }

    private Block block(int node) {
        Block b = blocks[node];
        if (b == null) b = blocks[node] = net.block(node);
        return b;
    }

    // ------------------------------------------------------------------ upward: elimination
    private void reduce(Region r) {
        Reduced d = red[r.index];
        if (d == null) d = red[r.index] = new Reduced();
        int members = r.leaf() ? r.nodes.size : r.children.length;
        int[] keys = new int[members], keyRows = new int[members];
        int[][] cols = new int[members][];
        Object[] src = new Object[members];
        int count = 0, rows = 0;
        stamp++;
        IntList uniq = new IntList();
        for (int t = 0; t < members; t++) {
            int[] cs;
            int m;
            if (r.leaf()) {
                int node = r.nodes.get(t);
                if (!net.hasRows(node)) continue;
                Block b = block(node);
                cs = b.var;
                m = b.rows;
                keys[count] = node;
                src[count] = b;
            } else {
                Region child = r.children[t];
                Reduced cd = red[child.index];
                if (cd.rows == 0) continue;
                cs = cd.rest;
                m = cd.rows;
                keys[count] = child.index;
                src[count] = cd;
            }
            cols[count] = cs;
            keyRows[count] = m;
            rows += m;
            count++;
            for (int v : cs) {
                if (mark[v] != stamp) {
                    mark[v] = stamp;
                    uniq.add(v);
                }
            }
        }
        uniq.sort();
        int depth = r.depth;
        IntList interior = new IntList(), boundary = new IntList();
        for (int i = 0; i < uniq.size; i++) {
            int v = uniq.get(i);
            int e = net.varEdge(v);
            if (e < 0 || ownerDepth[e] >= depth) interior.add(v);
            else boundary.add(v);
        }
        int ni = interior.size, nb = boundary.size;
        for (int i = 0; i < ni; i++) posOf[interior.get(i)] = i;
        for (int i = 0; i < nb; i++) posOf[boundary.get(i)] = ni + i;
        if (rows - ni != nb / 2 || nb % 2 != 0)
            throw new IllegalStateException(r + ": " + rows + " relations for " + ni + " interior variables and "
                    + (nb / 2) + " boundary edges; a law brings the wrong number of relations");
        double[] A = new double[rows * ni * w];
        double[] B = new double[rows * (nb + 1) * w];      // [A_rest | c]
        int[] keyRow = new int[count];
        int row = 0;
        double[] re = new double[8], im = new double[8];
        for (int t = 0; t < count; t++) {
            keyRow[t] = row;
            int m = keyRows[t];
            int[] cs = cols[t];
            if (src[t] instanceof Block bl) {
                for (int rr = 0; rr < m; rr++) {
                    for (int cc = 0; cc < bl.cols; cc++) {
                        double a0 = bl.a0[rr * bl.cols + cc], a1 = bl.a1[rr * bl.cols + cc];
                        double vr = a0 + p.sre * a1, vi = p.sim * a1;
                        if (vr == 0 && vi == 0) continue;
                        put(A, B, rows, ni, row + rr, posOf[cs[cc]], vr, vi);
                    }
                }
                if (net.law(bl.node).drives()) {
                    if (re.length < m) {
                        re = new double[m];
                        im = new double[m];
                    }
                    double[] rr0 = Arrays.copyOf(re, m), ii0 = Arrays.copyOf(im, m);
                    net.rhs(bl.node, p.h, rr0, ii0);
                    for (int rr = 0; rr < m; rr++) {
                        B[(row + rr + nb * rows) * w] = rr0[rr];
                        if (cx) B[(row + rr + nb * rows) * w + 1] = ii0[rr];
                    }
                }
                nodeRow[bl.node] = row;
            } else {
                Reduced cd = (Reduced) src[t];
                cd.rowInParent = row;
                for (int cc = 0; cc < cs.length; cc++) {
                    int pc = posOf[cs[cc]];
                    for (int rr = 0; rr < m; rr++) {
                        int q = (rr + cc * m) * w;
                        double vr = cd.M[q], vi = cx ? cd.M[q + 1] : 0;
                        if (vr == 0 && vi == 0) continue;
                        put(A, B, rows, ni, row + rr, pc, vr, vi);
                    }
                }
                for (int rr = 0; rr < m; rr++) {
                    B[(row + rr + nb * rows) * w] = cd.c[rr * w];
                    if (cx) B[(row + rr + nb * rows) * w + 1] = cd.c[rr * w + 1];
                }
            }
            row += m;
        }
        double[] colNorm = new double[nb];
        for (int j = 0; j < nb; j++) colNorm[j] = Dense.norm(Arrays.copyOfRange(B, j * rows * w, (j + 1) * rows * w), rows * w);
        if (ni > 0) {
            double[] scale = new double[ni];
            for (int j = 0; j < ni; j++) {
                double nrm = Dense.norm(Arrays.copyOfRange(A, j * rows * w, (j + 1) * rows * w), rows * w);
                scale[j] = nrm > 0 ? 1 / nrm : 1;
                for (int q = j * rows * w; q < (j + 1) * rows * w; q++) A[q] *= scale[j];
            }
            DenseQR qr = new DenseQR(A, rows, ni, cx);
            double d0 = qr.steps > 0 ? qr.diagAbs(0) : 0;
            int rank = 0;
            if (d0 > 0) for (int j = 0; j < qr.steps; j++) if (qr.diagAbs(j) > rankTol * d0) rank++;
            if (rank < ni)
                throw new SingularNetwork(r + ": its boundary leaves " + (ni - rank) + " interior variables free, so the "
                        + "network has no unique static state (is every part tied to a fixed potential, does every loop "
                        + "pass a resistor? Theorems 3 and 5)");
            qr.applyQH(B, rows, nb + 1);
            qr.solveR(B, 0, rows, nb + 1, ni);
            double[] sp = new double[ni];
            for (int i = 0; i < ni; i++) sp[i] = scale[qr.perm[i]];
            d.K = new double[ni * nb * w];
            for (int j = 0; j < nb; j++)
                for (int i = 0; i < ni; i++)
                    for (int s = 0; s < w; s++) d.K[(i + j * ni) * w + s] = sp[i] * B[(i + j * rows) * w + s];
            d.k = new double[ni * w];
            for (int i = 0; i < ni; i++)
                for (int s = 0; s < w; s++) d.k[i * w + s] = sp[i] * B[(i + nb * rows) * w + s];
            d.sp = sp;
            d.qr = qr;
            d.det = new int[ni];
            for (int i = 0; i < ni; i++) d.det[i] = interior.get(qr.perm[i]);
        } else {
            d.det = new int[0];
            d.qr = null;
            d.sp = d.K = d.k = new double[0];
        }
        int mr = rows - ni;
        double[] M = new double[mr * nb * w];
        for (int j = 0; j < nb; j++) {
            System.arraycopy(B, (ni + j * rows) * w, M, j * mr * w, mr * w);
            double nrm = Dense.norm(Arrays.copyOfRange(M, j * mr * w, (j + 1) * mr * w), mr * w);
            if (nrm <= rankTol * colNorm[j]) Arrays.fill(M, j * mr * w, (j + 1) * mr * w, 0.0);
        }
        d.M = M;
        d.c = Arrays.copyOfRange(B, (ni + nb * rows) * w, (rows + nb * rows) * w);
        d.rest = boundary.toArray();
        d.rows = mr;
        d.total = rows;
        d.ni = ni;
        d.nb = nb;
        d.keys = Arrays.copyOf(keys, count);
        d.keyRow = keyRow;
        d.keyRows = Arrays.copyOf(keyRows, count);
        d.seen = null;
        for (int i = 0; i < ni; i++) {
            detRegion[d.det[i]] = r.index;
            detPos[d.det[i]] = i;
        }
        stats.reduced++;
    }

    private void put(double[] A, double[] B, int rows, int ni, int r, int c, double vr, double vi) {
        if (c < ni) {
            A[(r + c * rows) * w] += vr;
            if (cx) A[(r + c * rows) * w + 1] += vi;
        } else {
            B[(r + (c - ni) * rows) * w] += vr;
            if (cx) B[(r + (c - ni) * rows) * w + 1] += vi;
        }
    }

    /** Only right-hand sides changed (a driver): reuse the factorization. */
    private void refresh(Region r) {
        Reduced d = red[r.index];
        double[] c = new double[d.total * w];
        for (int t = 0; t < d.keys.length; t++) {
            int row = d.keyRow[t], m = d.keyRows[t];
            if (r.leaf()) {
                int node = d.keys[t];
                if (!net.law(node).drives()) continue;
                double[] re = new double[m], im = new double[m];
                net.rhs(node, p.h, re, im);
                for (int i = 0; i < m; i++) {
                    c[(row + i) * w] = re[i];
                    if (cx) c[(row + i) * w + 1] = im[i];
                }
            } else {
                System.arraycopy(red[d.keys[t]].c, 0, c, row * w, m * w);
            }
        }
        if (d.ni > 0) {
            interior(d, c, d.k);
        }
        d.c = Arrays.copyOfRange(c, d.ni * w, d.total * w);
        stats.refreshed++;
    }

    /** c := Q^H c, and out := S R^-1 (top of c): the interior values of a region for the right-hand side c. */
    void interior(Reduced d, double[] c, double[] out) {
        d.qr.applyQH(c, d.total, 1);
        d.qr.solveR(c, 0, d.total, 1, d.ni);
        for (int i = 0; i < d.ni; i++)
            for (int s = 0; s < w; s++) out[i * w + s] = d.sp[i] * c[i * w + s];
    }

    // ------------------------------------------------------------------ downward: recovery
    private double[] gather(int[] vars) {
        double[] x = new double[vars.length * w];
        for (int i = 0; i < vars.length; i++) {
            x[i * w] = value[vars[i] * w];
            if (cx) x[i * w + 1] = value[vars[i] * w + 1];
        }
        return x;
    }

    private void solve(Region r) {
        Reduced d = red[r.index];
        double[] x = gather(d.rest);
        if (d.ni > 0) {
            double[] xd = d.k.clone();
            if (d.nb > 0) Dense.mulVec(d.K, 0, d.ni, d.ni, d.nb, x, 0, xd, 0, -1, 1, cx);
            for (int i = 0; i < d.ni; i++) {
                value[d.det[i] * w] = xd[i * w];
                if (cx) value[d.det[i] * w + 1] = xd[i * w + 1];
            }
        }
        d.seen = x;
        dirty[r.index] = false;
        if (lazy) for (Region c : r.children) check[c.index] = true;
        stats.recovered++;
    }

    private boolean stale(Region r) {
        Reduced d = red[r.index];
        if (dirty[r.index] || d.seen == null) return true;
        if (d.nb == 0) return false;
        double m = 0;
        for (int i = 0; i < d.nb; i++) {
            int v = d.rest[i];
            if (cx) m = Math.max(m, Math.hypot(value[2 * v] - d.seen[2 * i], value[2 * v + 1] - d.seen[2 * i + 1]));
            else m = Math.max(m, Math.abs(value[v] - d.seen[i]));
        }
        return m > tol;
    }

    /** Recover, top down, every region whose boundary moved; skip the others with their subtree. */
    private void sweep() {
        int R = tree.regions.length;
        boolean[] need = new boolean[R];
        for (int i = 0; i < R; i++) {
            if (!dirty[i] && !check[i]) continue;
            for (Region a = tree.regions[i]; a != null && !need[a.index]; a = a.parent) need[a.index] = true;
        }
        ArrayDeque<Region> stack = new ArrayDeque<>();
        stack.push(tree.root);
        while (!stack.isEmpty()) {
            Region r = stack.pop();
            check[r.index] = false;
            if (stale(r)) {
                solve(r);
                for (Region c : r.children) stack.push(c);
            } else if (need[r.index]) {
                for (Region c : r.children) stack.push(c);
            }
        }
    }

    /** Recover the regions from the top down to `region`, where they are stale. */
    private void reach(Region region) {
        Region[] path = new Region[region.depth + 1];
        for (Region a = region; a != null; a = a.parent) path[a.depth] = a;
        for (Region a : path) {
            check[a.index] = false;
            if (stale(a)) solve(a);
        }
    }

    // ------------------------------------------------------------------ changes
    public void update() {
        stats = new Stats();
        if (pendingList.isEmpty()) return;
        int R = tree.regions.length;
        byte[] marks = new byte[R];
        IntList marked = new IntList();
        for (int t = 0; t < pendingList.size; t++) {
            int i = pendingList.get(t);
            int kind = pending[i];
            pending[i] = 0;
            for (Region a = tree.regions[i]; a != null; a = a.parent) {
                int j = a.index;
                if (marks[j] == 0) marked.add(j);
                if (kind == 2 || marks[j] == 2) marks[j] = 2;
                else marks[j] = 1;
            }
        }
        pendingList.clear();
        int maxDepth = 0;
        for (int t = 0; t < marked.size; t++) maxDepth = Math.max(maxDepth, tree.regions[marked.get(t)].depth);
        for (int dpt = maxDepth; dpt >= 0; dpt--) {
            for (int t = 0; t < marked.size; t++) {
                Region a = tree.regions[marked.get(t)];
                if (a.depth != dpt) continue;
                if (marks[a.index] == 2) reduce(a);
                else refresh(a);
                dirty[a.index] = true;
            }
        }
        if (!lazy) sweep();
    }

    public void lawChanged(int node, Law old, int oldX) {
        Law now = net.law(node);
        blocks[node] = null;
        boolean same = old.extras() == now.extras() && sameMatrix(old, now, net.degree(node));
        grow();
        mark(tree.leaf(node), same ? 1 : 2);
    }

    private boolean sameMatrix(Law a, Law b, int k) {
        if (a.legs() != b.legs() && (a.legs() >= 0 || b.legs() >= 0)) return false;
        int size = a.rows(k) * a.cols(k);
        double[] a0 = new double[size], a1 = new double[size], b0 = new double[size], b1 = new double[size];
        a.fill(k, a0, a1);
        b.fill(k, b0, b1);
        if (cx) return Arrays.equals(a0, b0) && Arrays.equals(a1, b1);
        for (int i = 0; i < size; i++) if (a0[i] + p.sre * a1[i] != b0[i] + p.sre * b1[i]) return false;
        return true;
    }

    public void nodeAdded(int node, int near) {
        grow();
        mark(tree.leaf(node), 2);
    }

    public void edgeAdded(int e) {
        grow();
        blocks[net.tail(e)] = null;
        blocks[net.head(e)] = null;
        ownerDepth[e] = tree.owner(net, e).depth;
        mark(tree.leaf(net.tail(e)), 2);
        mark(tree.leaf(net.head(e)), 2);
    }

    public void edgeRemoving(int e) {
        blocks[net.tail(e)] = null;
        blocks[net.head(e)] = null;
        mark(tree.leaf(net.tail(e)), 2);
        mark(tree.leaf(net.head(e)), 2);
    }

    public void nodeRemoving(int node) {
        blocks[node] = null;
        mark(tree.leaf(node), 2);
    }

    // ------------------------------------------------------------------ reading
    /** The value of one variable (index 0, and 1 for complex), recovering lazily what it needs. */
    double readVar(int var, int part) {
        int r = detRegion[var];
        if (r < 0) return Double.NaN;
        if (lazy) reach(tree.regions[r]);
        return value[var * w + part];
    }

    public void read(int e, double[] out) {
        int u = net.varU(e);
        if (lazy && detRegion[u] >= 0) reach(tree.regions[detRegion[u]]);
        for (int k = 0; k < w; k++) {
            out[k] = value[u * w + k];
            out[w + k] = value[(u + 1) * w + k];
        }
    }

    public double[] values() {
        if (lazy) sweep();
        int nv = net.nvars();
        double[] out = new double[nv * w];
        Arrays.fill(out, Double.NaN);
        for (int v = 0; v < nv; v++) {
            if (detRegion[v] < 0 || !net.varAlive(v)) continue;
            for (int k = 0; k < w; k++) out[v * w + k] = value[v * w + k];
        }
        return out;
    }

    public void solve(double[] rhs, double[] x) {
        Field f = new Field(rhs, net.rowStart());
        f.sweep();
        Arrays.fill(x, Double.NaN);
        int nv = net.nvars();
        for (int v = 0; v < nv; v++) {
            if (detRegion[v] < 0 || !net.varAlive(v)) continue;
            for (int k = 0; k < w; k++) x[v * w + k] = f.get(v, k);
        }
    }

    public void close() {
        net.removeListener(this);
    }

    /** The first row of a node within the stacked rows of its leaf (as of the last elimination). */
    int nodeRow(int node) {
        return nodeRow[node];
    }

    // ------------------------------------------------------------------ other right-hand sides
    /**
     * The solution for another right-hand side, with the stored factors. Upward it touches only the
     * regions above the leaves that hold right-hand sides; values are recovered on demand along
     * the paths to them (or everywhere with {@link #sweep()}).
     */
    public final class Field {
        private final double[][] kp;       // G Q1^H c per region, null where c is zero
        private final double[][] det;      // recovered interior values per region
        private final boolean[] done;
        int pathSolves;

        /** A dense right-hand side over canonical rows, with the row numbering rowStart. */
        Field(double[] rhs, int[] rowStart) {
            int R = tree.regions.length;
            kp = new double[R][];
            det = new double[R][];
            done = new boolean[R];
            double[][] cin = new double[R][];
            for (Region r : tree.regions) {
                if (!r.leaf()) continue;
                Reduced d = red[r.index];
                double[] c = new double[d.total * w];
                boolean any = false;
                for (int t = 0; t < d.keys.length; t++) {
                    int node = d.keys[t], rs = rowStart[node];
                    for (int i = 0; i < d.keyRows[t]; i++) {
                        for (int k = 0; k < w; k++) {
                            double v = rhs[(rs + i) * w + k];
                            c[(d.keyRow[t] + i) * w + k] = v;
                            any |= v != 0;
                        }
                    }
                }
                if (any) cin[r.index] = c;
            }
            up(cin);
        }

        /** A sparse right-hand side: entries (leaf region index, row in its stacked rows, value). */
        Field(int[] leaf, int[] row, double[] vals) {
            int R = tree.regions.length;
            kp = new double[R][];
            det = new double[R][];
            done = new boolean[R];
            double[][] cin = new double[R][];
            for (int t = 0; t < leaf.length; t++) {
                Reduced d = red[leaf[t]];
                if (cin[leaf[t]] == null) cin[leaf[t]] = new double[d.total * w];
                for (int k = 0; k < w; k++) cin[leaf[t]][row[t] * w + k] += vals[t * w + k];
            }
            up(cin);
        }

        private void up(double[][] cin) {
            int R = tree.regions.length;
            for (int i = 0; i < R; i++) {
                double[] c = cin[i];
                if (c == null) continue;
                Reduced d = red[i];
                pathSolves++;
                if (d.ni > 0) {
                    kp[i] = new double[d.ni * w];
                    interior(d, c, kp[i]);
                }
                Region parent = tree.regions[i].parent;
                if (parent != null && d.rows > 0) {
                    Reduced pd = red[parent.index];
                    if (cin[parent.index] == null) cin[parent.index] = new double[pd.total * w];
                    double[] pc = cin[parent.index];
                    for (int q = 0; q < d.rows * w; q++) pc[d.rowInParent * w + q] += c[d.ni * w + q];
                }
                cin[i] = null;
            }
        }

        private void ensure(int i) {
            if (done[i]) return;
            Region r = tree.regions[i];
            if (r.parent != null) ensure(r.parent.index);
            Reduced d = red[i];
            if (d.ni > 0) {
                double[] xd = kp[i] != null ? kp[i].clone() : new double[d.ni * w];
                if (d.nb > 0) {
                    double[] xr = new double[d.nb * w];
                    for (int t = 0; t < d.nb; t++) {
                        int v = d.rest[t];
                        double[] src = det[detRegion[v]];
                        for (int k = 0; k < w; k++) xr[t * w + k] = src[detPos[v] * w + k];
                    }
                    Dense.mulVec(d.K, 0, d.ni, d.ni, d.nb, xr, 0, xd, 0, -1, 1, cx);
                }
                det[i] = xd;
            }
            done[i] = true;
        }

        /** Part k (0 real, 1 imaginary) of the value of variable var. */
        public double get(int var, int k) {
            int r = detRegion[var];
            ensure(r);
            return det[r][detPos[var] * w + k];
        }

        /** Recover every region. */
        public void sweep() {
            for (int i = tree.regions.length - 1; i >= 0; i--) ensure(i);
        }
    }

    Field field(double[] rhs, int[] rowStart) {
        return new Field(rhs, rowStart);
    }

    Field field(int[] leaf, int[] row, double[] vals) {
        return new Field(leaf, row, vals);
    }
}
