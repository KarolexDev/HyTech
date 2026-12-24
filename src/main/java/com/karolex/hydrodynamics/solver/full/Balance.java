package com.karolex.hydrodynamics.solver.full;

import java.util.Arrays;

import com.karolex.hydrodynamics.solver.model.Assembly;
import com.karolex.hydrodynamics.solver.model.Block;
import com.karolex.hydrodynamics.solver.model.Network;
import com.karolex.hydrodynamics.solver.model.NonlinearLaw;
import com.karolex.hydrodynamics.solver.num.Gmres;
import com.karolex.hydrodynamics.solver.solve.Solver;

/**
 * The forced part with nonlinear laws: harmonic balance (theory, Section 9), solved by Newton's
 * method with a Krylov solver for each step (Newton-Krylov).
 *
 * Unknowns are the harmonics 0..K of every variable, Z_h, packed as real numbers
 * [Z_0, Re Z_1, Im Z_1, ..., Re Z_K, Im Z_K] in the column order of an {@link Assembly}. Linear
 * rows read (A0 + i h w A1) Z_h = B_h. A nonlinear row g(z) = 0 reads G_h = 0, where G_h are the
 * Fourier coefficients of g(z(t)), taken from M = 4 (K + 1) samples over one period (exact for
 * cubic laws).
 *
 * Each Newton step solves J dZ = -F with flexible GMRES. J is applied without forming it: the
 * linear rows by one sparse product per harmonic, the nonlinear rows by sampling dz(t), multiplying
 * with the slope dg(t) and transforming back. The preconditioner is one solver instance per
 * harmonic (any method), whose nonlinear rows hold the slope averaged over the period, the
 * coefficient 0 of dg(t): it ignores only how the nonlinear rows couple the harmonics.
 *
 * Refreshing writes the current averaged slopes into the laws, so that every instance updates (a
 * value change of the nonlinear rows, which each method handles in its own way). When: before every
 * Newton step (EVERY), when the last GMRES needed more than `adaptiveLimit` iterations (ADAPTIVE),
 * or never (NEVER: the slopes stay as they were).
 */
public final class Balance {
    public enum Refresh { EVERY, ADAPTIVE, NEVER }

    final Network net;
    final double omega;
    public final int K, M;
    final Solver[] inst;
    public Refresh policy = Refresh.ADAPTIVE;
    public int adaptiveLimit = 10;
    public double tol = 1e-10;
    public int maxNewton = 60, restart = 60, maxInner = 400;

    // the work of the last solve
    public int newton, iterations, refreshes;
    public double residual;
    public long refreshNanos;
    public boolean converged;

    Assembly asm;
    int n, L;
    double[] u = new double[0], B;
    private int[] uVar = new int[0];
    private int lastIterations;
    private double bnorm;

    // nonlinear nodes
    private int nl;
    private int[] nlNode;
    private NonlinearLaw[] nlLaw;
    private int[][] nlRow, nlCol;
    private double[][] dgAt;              // per node: M samples x rows x cols
    private final double[] cosT, sinT;    // (K + 1) x M

    /** inst[h] is the instance at s = i h omega (h = 0..K). */
    public Balance(Network net, Solver[] inst, double omega, int K) {
        this.net = net;
        this.inst = inst;
        this.omega = omega;
        this.K = K;
        this.M = 4 * (K + 1);
        cosT = new double[(K + 1) * M];
        sinT = new double[(K + 1) * M];
        for (int h = 0; h <= K; h++) {
            for (int m = 0; m < M; m++) {
                double th = 2 * Math.PI * h * m / M;
                cosT[h * M + m] = Math.cos(th);
                sinT[h * M + m] = Math.sin(th);
            }
        }
    }

    int re(int h) {
        return h == 0 ? 0 : n * (2 * h - 1);
    }

    int im(int h) {
        return n * 2 * h;
    }

    // ------------------------------------------------------------------ setting up
    private void setUp() {
        Assembly old = asm;
        asm = new Assembly(net);
        n = asm.n;
        L = n * (2 * K + 1);
        // warm start by variable id
        double[] nu = new double[L];
        if (old != null) {
            int[] oldCol = new int[net.nvars()];
            Arrays.fill(oldCol, -1);
            for (int c = 0; c < uVar.length; c++) oldCol[uVar[c]] = c;
            int on = uVar.length;
            for (int c = 0; c < n; c++) {
                int oc = oldCol[asm.colVar[c]];
                if (oc < 0) continue;
                nu[c] = u[oc];
                for (int h = 1; h <= K; h++) {
                    nu[re(h) + c] = u[on * (2 * h - 1) + oc];
                    nu[im(h) + c] = u[on * 2 * h + oc];
                }
            }
        }
        u = nu;
        uVar = asm.colVar.clone();
        B = new double[L];
        System.arraycopy(asm.rhs(0, false), 0, B, 0, n);
        for (int h = 1; h <= K; h++) {
            double[] bh = asm.rhs(h, true);
            for (int i = 0; i < n; i++) {
                B[re(h) + i] = bh[2 * i];
                B[im(h) + i] = bh[2 * i + 1];
            }
        }
        bnorm = Math.max(Modes.norm(B), 1e-300);
        int count = 0;
        for (int v = 0; v < net.nodeIds(); v++) if (net.alive(v) && net.law(v) instanceof NonlinearLaw && asm.rowStart[v] >= 0) count++;
        nl = count;
        nlNode = new int[nl];
        nlLaw = new NonlinearLaw[nl];
        nlRow = new int[nl][];
        nlCol = new int[nl][];
        dgAt = new double[nl][];
        count = 0;
        for (int v = 0; v < net.nodeIds(); v++) {
            if (!net.alive(v) || !(net.law(v) instanceof NonlinearLaw law) || asm.rowStart[v] < 0) continue;
            Block b = net.block(v);
            int[] rows = law.nlRows();
            nlNode[count] = v;
            nlLaw[count] = law;
            nlRow[count] = new int[rows.length];
            for (int i = 0; i < rows.length; i++) nlRow[count][i] = asm.rowStart[v] + rows[i];
            nlCol[count] = new int[b.cols];
            for (int c = 0; c < b.cols; c++) nlCol[count][c] = asm.varCol[b.var[c]];
            dgAt[count] = new double[M * rows.length * b.cols];
            count++;
        }
    }

    // ------------------------------------------------------------------ residual and Jacobian
    /** The linear rows of all harmonics: out = A(i h w) x per harmonic (packed). */
    private void linear(double[] x, double[] out) {
        double[] t = new double[n];
        Arrays.fill(out, 0, L, 0.0);
        mulInto(asm.a0, x, 0, out, 0, 1);
        for (int h = 1; h <= K; h++) {
            int r = re(h), i = im(h);
            mulInto(asm.a0, x, r, out, r, 1);
            mulInto(asm.a1, x, i, out, r, -h * omega);
            mulInto(asm.a0, x, i, out, i, 1);
            mulInto(asm.a1, x, r, out, i, h * omega);
        }
    }

    /** out[off_out ..] += f A x[off_x ..] (real A, n x n). */
    private void mulInto(com.karolex.hydrodynamics.solver.num.Sparse A, double[] x, int ox, double[] out, int oo, double f) {
        for (int j = 0; j < n; j++) {
            double xj = f * x[ox + j];
            if (xj == 0) continue;
            for (int p = A.ptr[j]; p < A.ptr[j + 1]; p++) out[oo + A.idx[p]] += A.val[p] * xj;
        }
    }

    /** Local values of node k at sample m from packed x. */
    private void sample(double[] x, int k, int m, double[] z) {
        int[] cols = nlCol[k];
        for (int c = 0; c < cols.length; c++) {
            int col = cols[c];
            double v = x[col];
            for (int h = 1; h <= K; h++) v += x[re(h) + col] * cosT[h * M + m] - x[im(h) + col] * sinT[h * M + m];
            z[c] = v;
        }
    }

    /** F(x) into F; keeps the slopes dg(t) at x for the Jacobian. Returns |F|. */
    public double residual(double[] x, double[] F) {
        linear(x, F);
        for (int i = 0; i < L; i++) F[i] -= B[i];
        for (int k = 0; k < nl; k++) {
            NonlinearLaw law = nlLaw[k];
            int rows = nlRow[k].length, cols = nlCol[k].length;
            double[] z = new double[cols], g = new double[rows], dg = new double[rows * cols];
            double[] acc = new double[rows * (2 * K + 1)];
            for (int m = 0; m < M; m++) {
                sample(x, k, m, z);
                law.eval(z, g, dg);
                System.arraycopy(dg, 0, dgAt[k], m * rows * cols, rows * cols);
                for (int r = 0; r < rows; r++) {
                    acc[r] += g[r];
                    for (int h = 1; h <= K; h++) {
                        acc[r + rows * (2 * h - 1)] += g[r] * cosT[h * M + m];
                        acc[r + rows * 2 * h] -= g[r] * sinT[h * M + m];
                    }
                }
            }
            for (int r = 0; r < rows; r++) {
                int row = nlRow[k][r];
                F[row] = acc[r] / M;
                for (int h = 1; h <= K; h++) {
                    F[re(h) + row] = 2 * acc[r + rows * (2 * h - 1)] / M;
                    F[im(h) + row] = 2 * acc[r + rows * 2 * h] / M;
                }
            }
        }
        return Modes.norm(F);
    }

    /** J dx at the point of the last residual. */
    public void jacobian(double[] dx, double[] out) {
        linear(dx, out);
        for (int k = 0; k < nl; k++) {
            int rows = nlRow[k].length, cols = nlCol[k].length;
            double[] z = new double[cols];
            double[] acc = new double[rows * (2 * K + 1)];
            double[] dg = dgAt[k];
            for (int m = 0; m < M; m++) {
                sample(dx, k, m, z);
                for (int r = 0; r < rows; r++) {
                    double s = 0;
                    for (int c = 0; c < cols; c++) s += dg[(m * rows + r) * cols + c] * z[c];
                    acc[r] += s;
                    for (int h = 1; h <= K; h++) {
                        acc[r + rows * (2 * h - 1)] += s * cosT[h * M + m];
                        acc[r + rows * 2 * h] -= s * sinT[h * M + m];
                    }
                }
            }
            for (int r = 0; r < rows; r++) {
                int row = nlRow[k][r];
                out[row] = acc[r] / M;
                for (int h = 1; h <= K; h++) {
                    out[re(h) + row] = 2 * acc[r + rows * (2 * h - 1)] / M;
                    out[im(h) + row] = 2 * acc[r + rows * 2 * h] / M;
                }
            }
        }
    }

    /** One solve per harmonic with the instances. */
    void precondition(double[] r, double[] out) {
        double[] vars = new double[net.nvars()];
        inst[0].solve(Arrays.copyOf(r, n), vars);
        for (int c = 0; c < n; c++) {
            double v = vars[asm.colVar[c]];
            out[c] = Double.isNaN(v) ? 0 : v;
        }
        double[] rc = new double[2 * n], vc = new double[2 * net.nvars()];
        for (int h = 1; h <= K; h++) {
            for (int i = 0; i < n; i++) {
                rc[2 * i] = r[re(h) + i];
                rc[2 * i + 1] = r[im(h) + i];
            }
            inst[h].solve(rc, vc);
            for (int c = 0; c < n; c++) {
                int v = asm.colVar[c];
                double a = vc[2 * v], b = vc[2 * v + 1];
                out[re(h) + c] = Double.isNaN(a) ? 0 : a;
                out[im(h) + c] = Double.isNaN(b) ? 0 : b;
            }
        }
    }

    /** Writes the slopes averaged over the period (at the last residual's point) into the laws. */
    void refresh() {
        long t = System.nanoTime();
        for (int k = 0; k < nl; k++) {
            int rows = nlRow[k].length, cols = nlCol[k].length;
            double[] avg = new double[rows * cols];
            for (int m = 0; m < M; m++) for (int i = 0; i < rows * cols; i++) avg[i] += dgAt[k][m * rows * cols + i];
            for (int i = 0; i < avg.length; i++) avg[i] /= M;
            NonlinearLaw now = nlLaw[k].withSlope(avg);
            net.setLaw(nlNode[k], now);
            nlLaw[k] = now;
        }
        for (Solver s : inst) s.update();
        refreshes++;
        refreshNanos += System.nanoTime() - t;
    }

    // ------------------------------------------------------------------ Newton
    /** Solves for the current network, starting from the last solution (by variable id). */
    public void solve() {
        newton = iterations = refreshes = 0;
        refreshNanos = 0;
        setUp();
        double[] F = new double[L], Fn = new double[L], dx = new double[L], rhs = new double[L], un = new double[L];
        double fn = residual(u, F);
        double eta = 1e-2;
        converged = false;
        while (true) {
            if (fn <= tol * bnorm) {
                converged = true;
                break;
            }
            if (newton >= maxNewton) break;
            boolean doRefresh = switch (policy) {
                case EVERY -> true;
                case ADAPTIVE -> lastIterations > adaptiveLimit;
                case NEVER -> false;
            };
            if (doRefresh && nl > 0) {
                refresh();
                lastIterations = 0;
            }
            for (int i = 0; i < L; i++) rhs[i] = -F[i];
            Arrays.fill(dx, 0);
            double target = Math.max(eta, 0.5 * tol * bnorm / fn);
            Gmres.Result g = Gmres.solve(this::jacobian, this::precondition, rhs, dx, L, false, Math.min(target, 0.5), restart, maxInner);
            iterations += g.iterations;
            lastIterations = g.iterations;
            // backtracking on |F|
            double alpha = 1, fnew;
            while (true) {
                for (int i = 0; i < L; i++) un[i] = u[i] + alpha * dx[i];
                fnew = residual(un, Fn);
                if (fnew <= (1 - 1e-4 * alpha) * fn || alpha < 1.0 / 1024) break;
                alpha /= 2;
            }
            if (fnew > fn && alpha < 1.0 / 1024) {
                // no descent: the step was poor; refresh the slopes next time
                lastIterations = Integer.MAX_VALUE / 2;
            }
            double[] t = u;
            u = un;
            un = t;
            t = F;
            F = Fn;
            Fn = t;
            newton++;
            // Eisenstat-Walker, choice 2
            double ratio = fnew / fn;
            double next = 0.9 * ratio * ratio;
            if (0.9 * eta * eta > 0.1) next = Math.max(next, 0.9 * eta * eta);
            eta = Math.max(1e-10, Math.min(0.1, next));
            fn = fnew;
        }
        residual = fn / bnorm;
    }

    // ------------------------------------------------------------------ results
    /** Harmonic h of variable var (part 0 real, 1 imaginary); NaN if not in use. */
    public double value(int var, int h, int part) {
        int c = var < asm.varCol.length ? asm.varCol[var] : -1;
        if (c < 0) return Double.NaN;
        if (h == 0) return part == 0 ? u[c] : 0;
        return part == 0 ? u[re(h) + c] : u[im(h) + c];
    }

    /** The forced value of a variable at time t. */
    public double at(int var, double t) {
        int c = var < asm.varCol.length ? asm.varCol[var] : -1;
        if (c < 0) return Double.NaN;
        double v = u[c];
        for (int h = 1; h <= K; h++) v += u[re(h) + c] * Math.cos(h * omega * t) - u[im(h) + c] * Math.sin(h * omega * t);
        return v;
    }

    /** The packed solution (a copy) and its length. */
    public double[] solution() {
        return u.clone();
    }

    public int nonlinearNodes() {
        return nl;
    }

    public Assembly assembly() {
        return asm;
    }
}
