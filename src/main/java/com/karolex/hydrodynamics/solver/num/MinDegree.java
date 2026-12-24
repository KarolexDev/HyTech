package com.karolex.hydrodynamics.solver.num;

import java.util.Arrays;

/**
 * A column order for sparse LU: approximate minimum degree (Amestoy, Davis and Duff) on the
 * quotient graph of A^T A, in which every row of A starts as an element joining its columns (the
 * model of COLAMD). With this order the fill of L and U under any row pivoting stays within the
 * Cholesky factor of A^T A (George and Ng), so the LU may pivot by magnitude alone.
 *
 * Kept simple: approximate degrees with the |L_e \ L_p| counts, element absorption, no
 * supervariables and no aggressive absorption.
 */
public final class MinDegree {
    private MinDegree() {
    }

    public static int[] columns(Sparse a) {
        int m = a.rows, n = a.cols;
        // rows as elements: their columns
        Sparse t = a.transpose();                  // CSR: ptr over rows, idx = columns
        int E = m + n;
        int[][] le = new int[E][];
        int[] leLen = new int[E];
        boolean[] eAlive = new boolean[E];
        for (int r = 0; r < m; r++) {
            le[r] = Arrays.copyOfRange(t.idx, t.ptr[r], t.ptr[r + 1]);
            leLen[r] = le[r].length;
            eAlive[r] = le[r].length > 0;
        }
        IntList[] ev = new IntList[n], av = new IntList[n];
        for (int j = 0; j < n; j++) {
            ev[j] = new IntList(a.ptr[j + 1] - a.ptr[j] + 1);
            av[j] = new IntList(2);
            for (int p = a.ptr[j]; p < a.ptr[j + 1]; p++) ev[j].add(a.idx[p]);
        }
        boolean[] done = new boolean[n];
        int[] mark = new int[n];
        int stamp = 0;
        int[] deg = new int[n];
        // initial degrees: exact
        for (int j = 0; j < n; j++) {
            stamp++;
            mark[j] = stamp;
            int d = 0;
            for (int q = 0; q < ev[j].size; q++) {
                int r = ev[j].get(q);
                for (int c : le[r]) if (mark[c] != stamp) {
                    mark[c] = stamp;
                    d++;
                }
            }
            deg[j] = d;
        }
        // degree buckets
        int[] head = new int[n + 1], next = new int[n], prev = new int[n];
        Arrays.fill(head, -1);
        for (int j = 0; j < n; j++) insert(j, deg[j], head, next, prev);
        int minDeg = 0;
        int[] order = new int[n];
        int[] w = new int[E];
        Arrays.fill(w, -1);
        int[] lp = new int[n];
        int[] touched = new int[E];
        for (int k = 0; k < n; k++) {
            while (head[minDeg] < 0) minDeg++;
            int p = head[minDeg];
            remove(p, deg[p], head, next, prev);
            order[k] = p;
            done[p] = true;
            // L_p: variables adjacent to p, directly or through its elements
            stamp++;
            mark[p] = stamp;
            int len = 0;
            for (int q = 0; q < av[p].size; q++) {
                int j = av[p].get(q);
                if (!done[j] && mark[j] != stamp) {
                    mark[j] = stamp;
                    lp[len++] = j;
                }
            }
            for (int q = 0; q < ev[p].size; q++) {
                int e = ev[p].get(q);
                if (!eAlive[e]) continue;
                int[] l = le[e];
                for (int x = 0; x < leLen[e]; x++) {
                    int j = l[x];
                    if (!done[j] && mark[j] != stamp) {
                        mark[j] = stamp;
                        lp[len++] = j;
                    }
                }
                eAlive[e] = false;                 // absorbed into the new element
                le[e] = null;
            }
            int ep = m + p;
            le[ep] = Arrays.copyOf(lp, len);
            leLen[ep] = len;
            eAlive[ep] = len > 0;
            av[p] = null;
            ev[p] = null;
            // update the variables of L_p: element lists, pruned adjacency
            for (int x = 0; x < len; x++) {
                int i = lp[x];
                IntList ei = ev[i];
                int keep = 0;
                for (int q = 0; q < ei.size; q++) {
                    int e = ei.get(q);
                    if (eAlive[e]) ei.a[keep++] = e;
                }
                ei.size = keep;
                ei.add(ep);
                IntList ai = av[i];
                keep = 0;
                for (int q = 0; q < ai.size; q++) {
                    int j = ai.get(q);
                    if (!done[j] && mark[j] != stamp) ai.a[keep++] = j;
                }
                ai.size = keep;
            }
            // |L_e \ L_p| for the other elements of the variables of L_p
            int nt = 0;
            for (int x = 0; x < len; x++) {
                IntList ei = ev[lp[x]];
                for (int q = 0; q < ei.size; q++) {
                    int e = ei.get(q);
                    if (e == ep) continue;
                    if (w[e] < 0) {
                        // prune eliminated variables from L_e, then count
                        int[] l = le[e];
                        int keep = 0;
                        for (int y = 0; y < leLen[e]; y++) if (!done[l[y]]) l[keep++] = l[y];
                        leLen[e] = keep;
                        w[e] = keep;
                        touched[nt++] = e;
                    }
                    w[e]--;
                }
            }
            // approximate degrees
            for (int x = 0; x < len; x++) {
                int i = lp[x];
                IntList ei = ev[i];
                long d = av[i].size + (len - 1);
                int keep = 0;
                for (int q = 0; q < ei.size; q++) {
                    int e = ei.get(q);
                    if (e != ep && w[e] == 0) {
                        eAlive[e] = false;         // L_e inside L_p: absorbed
                        le[e] = null;
                        continue;
                    }
                    if (e != ep) d += w[e];
                    ei.a[keep++] = e;
                }
                ei.size = keep;
                int nd = (int) Math.min(d, Math.min(n - k - 2, (long) deg[i] + len));
                nd = Math.max(nd, 0);
                remove(i, deg[i], head, next, prev);
                deg[i] = nd;
                insert(i, nd, head, next, prev);
                if (nd < minDeg) minDeg = nd;
            }
            for (int q = 0; q < nt; q++) w[touched[q]] = -1;
        }
        return order;
    }

    private static void insert(int j, int d, int[] head, int[] next, int[] prev) {
        next[j] = head[d];
        prev[j] = -1;
        if (head[d] >= 0) prev[head[d]] = j;
        head[d] = j;
    }

    private static void remove(int j, int d, int[] head, int[] next, int[] prev) {
        if (prev[j] >= 0) next[prev[j]] = next[j];
        else head[d] = next[j];
        if (next[j] >= 0) prev[next[j]] = prev[j];
    }
}
