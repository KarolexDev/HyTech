package com.karolex.hydrodynamics.solver.gen;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.SplittableRandom;
import java.util.TreeSet;

import com.karolex.hydrodynamics.solver.model.Drive;
import com.karolex.hydrodynamics.solver.model.Law;
import com.karolex.hydrodynamics.solver.model.Laws.Capacitor;
import com.karolex.hydrodynamics.solver.model.Laws.CoupledInductors;
import com.karolex.hydrodynamics.solver.model.Laws.FixedPotential;
import com.karolex.hydrodynamics.solver.model.Laws.Gyrator;
import com.karolex.hydrodynamics.solver.model.Laws.Inductor;
import com.karolex.hydrodynamics.solver.model.Laws.Junction;
import com.karolex.hydrodynamics.solver.model.Laws.Resistor;
import com.karolex.hydrodynamics.solver.model.Laws.Source;
import com.karolex.hydrodynamics.solver.model.Laws.Storage;
import com.karolex.hydrodynamics.solver.model.Laws.Switch;
import com.karolex.hydrodynamics.solver.model.Laws.Transformer;
import com.karolex.hydrodynamics.solver.model.Laws.VCCS;
import com.karolex.hydrodynamics.solver.model.Laws.VCVS;
import com.karolex.hydrodynamics.solver.model.Network;
import com.karolex.hydrodynamics.solver.model.Nonlinear.Diode;
import com.karolex.hydrodynamics.solver.model.Nonlinear.SaturatingInductor;
import com.karolex.hydrodynamics.solver.model.Nonlinear.TurbulentPipe;
import com.karolex.hydrodynamics.solver.model.Nonlinear.Varistor;
import com.karolex.hydrodynamics.solver.num.IntList;

/**
 * Reference networks for tests and benchmarks (port of netsolve/generators.py, theory Section 8).
 *
 * Most networks are junctions joined by line resistors, with a device at every junction: a
 * resistor R in parallel with a capacitor C, each to its own ground. Sources are fixed potentials
 * behind an internal resistance. The kinds differ in how the junctions are joined:
 *
 *     ring          a closed chain: two lines per junction
 *     radial        a tree of feeders
 *     meshed        a square grid
 *     small_world   a grid with a few long lines between random junctions
 *     clustered     dense clusters joined to their neighbours by a few lines
 *     local         every junction linked to its nearest junctions
 *     dense         every junction linked to random junctions
 *     mixed         a ring of substations with inductive lines and transformers feeding trees of
 *                   mixed devices; with `extras` every element kind (see {@link #mixed})
 *     hydraulic     a grid of turbulent pipes with pumps, tanks and valves (nonlinear throughout)
 *
 * Sources of the DC kinds drive E at DC, 0.1 E at 50 Hz and a little at 150 and 250 Hz; those of
 * `mixed` drive E at 50 Hz and a little at 150 and 250 Hz. With a share > 0, that share of the
 * junctions gets a nonlinear branch too: a varistor, a rectifier (a diode into an RC load) or a
 * saturating inductor behind a resistor, in turn (or only the laws `laws` names).
 *
 * The choices depend only on the seed, and a nonlinear share does not change the rest.
 */
public final class Networks {
    private Networks() {
    }

    /** The network and what the changes may touch. */
    public static final class Built {
        public final String kind;
        public final Network net = new Network();
        /** device resistor nodes; a device resistor's ground is the next node id */
        public final IntList devices = new IntList();
        public final IntList sources = new IntList();
        public final IntList junctions = new IntList();
        /** nodes whose parameter a value change may scale (mixed: every element kind) */
        public final IntList params = new IntList();
        public final HashMap<Integer, Law> original = new HashMap<>();
        public final IntList nonlinear = new IntList();
        /** the point of the single-point benchmark: 0 (DC) or j 2 pi 50 (mixed) */
        public double sim;
        /** the harmonic solved there */
        public int h;

        Built(String kind) {
            this.kind = kind;
        }

        public int nodes() {
            return net.nodeCount();
        }
    }

    public static final double OMEGA = 2 * Math.PI * 50;

    /** Which nonlinear branches to add: bits of VARISTOR, RECTIFIER, SATURATING. */
    public static final int VARISTOR = 1, RECTIFIER = 2, SATURATING = 4, ALL_LAWS = 7;

    /** Options shared by the kinds. */
    public static final class Options {
        public double share = 0;
        public int laws = ALL_LAWS;
        public long seed = 0;
        /** mixed: every element kind (false: as in Python) */
        public boolean extras = true;
        /** multiplies the AC part of every source (strong drives make the diodes switch hard) */
        public double ac = 1;

        public Options share(double s) {
            share = s;
            return this;
        }

        public Options laws(int l) {
            laws = l;
            return this;
        }

        public Options seed(long s) {
            seed = s;
            return this;
        }

        public Options extras(boolean e) {
            extras = e;
            return this;
        }

        public Options ac(double a) {
            ac = a;
            return this;
        }
    }

    public static final String[] KINDS = {"ring", "radial", "meshed", "small_world", "clustered", "local", "dense",
            "mixed", "hydraulic"};

    /** The benchmark sizes of each kind (as in benchmarks/compare.py; mixed: substations, depth). */
    public static int[][] sizes(String kind) {
        return switch (kind) {
            case "ring" -> new int[][]{{170}, {680}, {2700}, {10800}, {43200}};
            case "radial" -> new int[][]{{4}, {5}, {6}, {7}, {8}, {9}};
            case "meshed", "small_world", "hydraulic" -> new int[][]{{12}, {24}, {48}, {96}, {192}};
            case "clustered" -> new int[][]{{2}, {4}, {8}, {16}, {32}};
            case "local" -> new int[][]{{100}, {400}, {1600}, {6400}, {25600}};
            case "dense" -> new int[][]{{125}, {250}, {500}, {1000}, {2000}, {4000}};
            case "mixed" -> new int[][]{{4, 3}, {8, 3}, {16, 4}, {32, 5}, {64, 5}};
            default -> throw new IllegalArgumentException("unknown kind " + kind);
        };
    }

    /** A small network of the kind (tests, warm-up). */
    public static int[] small(String kind) {
        return switch (kind) {
            case "ring" -> new int[]{30};
            case "radial" -> new int[]{3};
            case "meshed", "small_world", "hydraulic" -> new int[]{6};
            case "clustered" -> new int[]{2};
            case "local" -> new int[]{30};
            case "dense" -> new int[]{40};
            case "mixed" -> new int[]{4, 2};
            default -> throw new IllegalArgumentException("unknown kind " + kind);
        };
    }

    public static Built make(String kind, int[] size, Options o) {
        Built b = switch (kind) {
            case "ring" -> ring(size[0], o);
            case "radial" -> radial(size[0], o);
            case "meshed" -> meshed(size[0], o);
            case "small_world" -> smallWorld(size[0], o);
            case "clustered" -> clustered(size[0], o);
            case "local" -> local(size[0], o);
            case "dense" -> dense(size[0], o);
            case "mixed" -> mixed(size[0], size[1], o);
            case "hydraulic" -> hydraulic(size[0], o);
            default -> throw new IllegalArgumentException("unknown kind " + kind);
        };
        if (!kind.equals("hydraulic")) addNonlinear(b, o);
        for (int i = 0; i < b.sources.size; i++) b.original.put(b.sources.get(i), b.net.law(b.sources.get(i)));
        for (int v = 0; v < b.net.nodeIds(); v++) if (b.net.alive(v) && b.net.law(v) instanceof com.karolex.hydrodynamics.solver.model.NonlinearLaw) b.nonlinear.add(v);
        b.net.check();
        return b;
    }

    public static Built make(String kind, int[] size) {
        return make(kind, size, new Options());
    }

    // ------------------------------------------------------------------ building blocks
    static double uniform(SplittableRandom rng, double a, double b) {
        return a + (b - a) * rng.nextDouble();
    }

    /** `count` distinct values of 0 .. n-1 (partial Fisher-Yates). */
    static int[] choice(SplittableRandom rng, int n, int count) {
        int[] all = new int[n];
        for (int i = 0; i < n; i++) all[i] = i;
        for (int i = 0; i < count; i++) {
            int j = i + rng.nextInt(n - i);
            int t = all[i];
            all[i] = all[j];
            all[j] = t;
        }
        return java.util.Arrays.copyOf(all, count);
    }

    /** A resistor node between nodes a and b, at their midpoint. */
    static int line(Network net, int a, int b, Law law) {
        int r = net.addNode(law, (net.x(a) + net.x(b)) / 2, (net.y(a) + net.y(b)) / 2);
        net.connect(a, r);
        net.connect(r, b);
        return r;
    }

    static int line(Network net, int a, int b, double R) {
        return line(net, a, b, new Resistor(R));
    }

    /** A two-leg element from the junction to a ground of its own; returns the element (its ground is the next node). */
    static int toGround(Network net, int junction, Law law, double dx, double dy) {
        double x = net.x(junction), y = net.y(junction);
        int n = net.addNode(law, x + dx, y + dy);
        int g = net.addNode(new FixedPotential(0), x + 2 * dx, y + 2 * dy);
        net.connect(junction, n);
        net.connect(n, g);
        return n;
    }

    /** R parallel C from the junction to ground; returns the resistor node. */
    static int device(Network net, int junction, double R, double C, double dx, double dy) {
        int r = toGround(net, junction, new Resistor(R), dx, dy);
        toGround(net, junction, new Capacitor(C), -dx, -dy);
        return r;
    }

    static Drive dcDrive(double E, double ac) {
        return new Drive(E).with(1, 0.1 * E * ac, 0).with(3, 0.02 * E * ac, 0).with(5, 0.01 * E * ac, 0);
    }

    static Drive acDrive(double E, double ac) {
        return new Drive(0).with(1, E, 0).with(3, 0.03 * E * ac, 0).with(5, 0.02 * E * ac, 0);
    }

    static int source(Network net, int junction, Drive E, double R, double dx, double dy) {
        int s = net.addNode(new FixedPotential(E), net.x(junction) + dx, net.y(junction) + dy);
        line(net, s, junction, R);
        return s;
    }

    static void finish(Built b, IntList junctions, double spacing, double R, double C, SplittableRandom rng) {
        for (int i = 0; i < junctions.size; i++) {
            double a = uniform(rng, 0, 2 * Math.PI);
            double dx = 0.15 * spacing * Math.cos(a), dy = 0.15 * spacing * Math.sin(a);
            b.devices.add(device(b.net, junctions.get(i), R, C, dx, dy));
        }
        b.params.addAll(b.devices);
    }

    // ------------------------------------------------------------------ the kinds
    public static Built ring(int m, Options o) {
        SplittableRandom rng = new SplittableRandom(o.seed);
        Built b = new Built("ring");
        Network net = b.net;
        double radius = m / (2 * Math.PI);
        for (int i = 0; i < m; i++) {
            double a = 2 * Math.PI * i / m;
            b.junctions.add(net.addNode(new Junction(), radius * Math.cos(a), radius * Math.sin(a)));
        }
        for (int i = 0; i < m; i++) line(net, b.junctions.get(i), b.junctions.get((i + 1) % m), 0.02);
        finish(b, b.junctions, 1.0, 100, 1e-3, rng);
        b.sources.add(source(net, b.junctions.get(0), dcDrive(1, o.ac), 0.02, 0.3, 0.3));
        return b;
    }

    public static Built radial(int depth, Options o) {
        SplittableRandom rng = new SplittableRandom(o.seed);
        Built b = new Built("radial");
        Network net = b.net;
        int branching = 3;
        double leaves = Math.pow(branching, depth);
        int root = net.addNode(new Junction(), (leaves - 1) / 2, 0);
        b.junctions.add(root);
        List<double[]> level = new ArrayList<>();
        level.add(new double[]{root, 0, leaves});
        for (int d = 1; d <= depth; d++) {
            List<double[]> next = new ArrayList<>();
            for (double[] pl : level) {
                double width = (pl[2] - pl[1]) / branching;
                for (int k = 0; k < branching; k++) {
                    double a = pl[1] + k * width;
                    int j = net.addNode(new Junction(), a + width / 2 - 0.5, -d * 3.0);
                    line(net, (int) pl[0], j, 0.02);
                    next.add(new double[]{j, a, a + width});
                    b.junctions.add(j);
                }
            }
            level = next;
        }
        finish(b, b.junctions, 1.0, 100, 1e-3, rng);
        b.sources.add(source(net, root, dcDrive(1, o.ac), 0.02, 0, 1));
        return b;
    }

    static int[][] grid(Network net, int m, double R, boolean turbulent) {
        int[][] g = new int[m][m];
        for (int y = 0; y < m; y++) for (int x = 0; x < m; x++) g[y][x] = net.addNode(new Junction(), x, y);
        for (int y = 0; y < m; y++) {
            for (int x = 0; x < m; x++) {
                if (x + 1 < m) line(net, g[y][x], g[y][x + 1], turbulent ? new TurbulentPipe(R, 1e-3) : new Resistor(R));
                if (y + 1 < m) line(net, g[y][x], g[y + 1][x], turbulent ? new TurbulentPipe(R, 1e-3) : new Resistor(R));
            }
        }
        return g;
    }

    static IntList spots(int m, int spacing, int[][] g) {
        IntList out = new IntList();
        int half = spacing / 2;
        for (int y = half; y < m; y += spacing) for (int x = half; x < m; x += spacing) out.add(g[y][x]);
        if (out.size == 0) out.add(g[m / 2][m / 2]);
        return out;
    }

    static IntList flat(int[][] g) {
        IntList out = new IntList();
        for (int[] row : g) for (int v : row) out.add(v);
        return out;
    }

    public static Built meshed(int m, Options o) {
        return meshed(m, 16, o);
    }

    public static Built meshed(int m, int spacing, Options o) {
        SplittableRandom rng = new SplittableRandom(o.seed);
        Built b = new Built("meshed");
        int[][] g = grid(b.net, m, 0.02, false);
        b.junctions.addAll(flat(g));
        finish(b, b.junctions, 1.0, 100, 1e-3, rng);
        IntList sp = spots(m, spacing, g);
        for (int i = 0; i < sp.size; i++) b.sources.add(source(b.net, sp.get(i), dcDrive(1, o.ac), 0.02, 0.3, 0.3));
        return b;
    }

    public static Built smallWorld(int m, Options o) {
        return smallWorld(m, 32, 16, o);
    }

    public static Built smallWorld(int m, int longEvery, int spacing, Options o) {
        SplittableRandom rng = new SplittableRandom(o.seed);
        Built b = new Built("small_world");
        Network net = b.net;
        int[][] g = grid(net, m, 0.02, false);
        IntList fl = flat(g);
        for (int t = 0; t < Math.max(1, m * m / longEvery); t++) {
            int[] ab = choice(rng, fl.size, 2);
            int a = fl.get(ab[0]), c = fl.get(ab[1]);
            double len = Math.hypot(net.x(a) - net.x(c), net.y(a) - net.y(c));
            line(net, a, c, 0.02 * Math.max(1, len));
        }
        b.junctions.addAll(fl);
        finish(b, fl, 1.0, 100, 1e-3, rng);
        IntList sp = spots(m, spacing, g);
        for (int i = 0; i < sp.size; i++) b.sources.add(source(net, sp.get(i), dcDrive(1, o.ac), 0.02, 0.3, 0.3));
        return b;
    }

    public static Built clustered(int side, Options o) {
        SplittableRandom rng = new SplittableRandom(o.seed);
        Built b = new Built("clustered");
        Network net = b.net;
        int size = 16, links = 4, bridges = 2;
        int[][][] cl = new int[side][side][];
        for (int cy = 0; cy < side; cy++) {
            for (int cx = 0; cx < side; cx++) {
                int[] mem = new int[size];
                for (int i = 0; i < size; i++)
                    mem[i] = net.addNode(new Junction(), 8.0 * cx + uniform(rng, -2.5, 2.5), 8.0 * cy + uniform(rng, -2.5, 2.5));
                TreeSet<Long> pairs = new TreeSet<>();
                for (int a = 0; a < size; a++) {
                    for (int c : choice(rng, size - 1, Math.min(links, size - 1))) {
                        int bb = c + (c >= a ? 1 : 0);
                        pairs.add((long) Math.min(a, bb) * size + Math.max(a, bb));
                    }
                }
                for (long pr : pairs) line(net, mem[(int) (pr / size)], mem[(int) (pr % size)], 0.02);
                cl[cy][cx] = mem;
                for (int v : mem) b.junctions.add(v);
            }
        }
        for (int cy = 0; cy < side; cy++) {
            for (int cx = 0; cx < side; cx++) {
                int[] mem = cl[cy][cx];
                int[][] others = {{cy, cx + 1}, {cy + 1, cx}};
                for (int[] ot : others) {
                    if (ot[0] >= side || ot[1] >= side) continue;
                    for (int t = 0; t < bridges; t++)
                        line(net, mem[rng.nextInt(size)], cl[ot[0]][ot[1]][rng.nextInt(size)], 0.02);
                }
                if (cy % 2 == 0 && cx % 2 == 0) b.sources.add(source(net, mem[0], dcDrive(1, o.ac), 0.02, 0.3, 0.3));
            }
        }
        finish(b, b.junctions, 1.0, 100, 1e-3, rng);
        return b;
    }

    /** Random places in a square of side sqrt(k). */
    static double[][] places(SplittableRandom rng, int k) {
        double[][] xy = new double[k][2];
        double side = Math.sqrt(k);
        for (int i = 0; i < k; i++) {
            xy[i][0] = uniform(rng, 0, side);
            xy[i][1] = uniform(rng, 0, side);
        }
        return xy;
    }

    public static Built local(int k, Options o) {
        SplittableRandom rng = new SplittableRandom(o.seed);
        Built b = new Built("local");
        Network net = b.net;
        int near = 10;
        double[][] xy = places(rng, k);
        int[] js = new int[k];
        for (int i = 0; i < k; i++) {
            js[i] = net.addNode(new Junction(), xy[i][0], xy[i][1]);
            b.junctions.add(js[i]);
        }
        TreeSet<Long> pairs = new TreeSet<>();
        int nn = Math.min(near, k - 1);
        for (int a = 0; a < k; a++) {
            // the `near` nearest by a bounded insertion list
            int[] best = new int[nn];
            double[] bd = new double[nn];
            int cnt = 0;
            for (int c = 0; c < k; c++) {
                if (c == a) continue;
                double d = (xy[c][0] - xy[a][0]) * (xy[c][0] - xy[a][0]) + (xy[c][1] - xy[a][1]) * (xy[c][1] - xy[a][1]);
                if (cnt == nn && d >= bd[nn - 1]) continue;
                int i = cnt < nn ? cnt++ : nn - 1;
                while (i > 0 && bd[i - 1] > d) {
                    bd[i] = bd[i - 1];
                    best[i] = best[i - 1];
                    i--;
                }
                bd[i] = d;
                best[i] = c;
            }
            for (int t = 0; t < cnt; t++) pairs.add((long) Math.min(a, best[t]) * k + Math.max(a, best[t]));
        }
        for (long pr : pairs) line(net, js[(int) (pr / k)], js[(int) (pr % k)], 0.02);
        finish(b, b.junctions, 1.0, 100, 1e-3, rng);
        b.sources.add(source(net, js[0], dcDrive(1, o.ac), 0.02, 0.3, 0.3));
        return b;
    }

    public static Built dense(int k, Options o) {
        SplittableRandom rng = new SplittableRandom(o.seed);
        Built b = new Built("dense");
        Network net = b.net;
        int links = 3;
        double[][] xy = places(rng, k);
        int[] js = new int[k];
        for (int i = 0; i < k; i++) {
            js[i] = net.addNode(new Junction(), xy[i][0], xy[i][1]);
            b.junctions.add(js[i]);
        }
        TreeSet<Long> pairs = new TreeSet<>();
        for (int a = 0; a < k; a++) {
            for (int c : choice(rng, k - 1, Math.min(links, k - 1))) {
                int bb = c + (c >= a ? 1 : 0);
                pairs.add((long) Math.min(a, bb) * k + Math.max(a, bb));
            }
        }
        for (long pr : pairs) line(net, js[(int) (pr / k)], js[(int) (pr % k)], 0.02);
        finish(b, b.junctions, 1.0, 100, 1e-3, rng);
        b.sources.add(source(net, js[0], dcDrive(1, o.ac), 0.02, 0.3, 0.3));
        return b;
    }

    /**
     * A ring of substations joined by lines with resistance and inductance, fed by sources at every
     * eighth substation; each substation steps down by 0.1 through a transformer into a tree of
     * feeders with a device at every junction: R parallel C (half), R in series with L (a motor),
     * storage, or a current source (a solar inverter, with harmonic currents). Solved at 50 Hz.
     *
     * With `extras` it holds every element kind: every 4th substation has coupled inductors (a
     * transformer with leakage) instead; breakers (switches) on the first feeders; a battery-fed
     * motor (transformer to a shaft with inertia and friction) driving a pump (gyrator) round a
     * cooling loop with a tank, at every 4th substation; an inverter that draws a current following
     * the voltage (VCCS) at every 4th; an amplifier stage (VCVS) with an RC load at substation 0.
     * In nonlinear variants the cooling pipes are turbulent.
     */
    public static Built mixed(int substations, int depth, Options o) {
        SplittableRandom rng = new SplittableRandom(o.seed);
        Built b = new Built("mixed");
        b.sim = OMEGA;
        b.h = 1;
        Network net = b.net;
        double E = 10, ratio = 0.1, radius = 6.0 * substations;
        int branching = 3;
        boolean ex = o.extras, turbulent = o.share > 0;
        int[] subs = new int[substations];
        for (int i = 0; i < substations; i++) {
            double a = 2 * Math.PI * i / substations;
            subs[i] = net.addNode(new Junction(), radius * Math.cos(a), radius * Math.sin(a));
        }
        for (int i = 0; i < substations; i++) {
            int a = subs[i], c = subs[(i + 1) % substations];
            int mid = net.addNode(new Junction(), (net.x(a) + net.x(c)) / 2, (net.y(a) + net.y(c)) / 2);
            b.params.add(line(net, a, mid, 0.05));
            int L = net.addNode(new Inductor(2e-4), (net.x(mid) + net.x(c)) / 2, (net.y(mid) + net.y(c)) / 2);
            net.connect(mid, L);
            net.connect(L, c);
            b.params.add(L);
            if (i % 8 == 0) b.sources.add(source(net, a, acDrive(E, o.ac), 0.05, 0, 0.5));
        }
        IntList roots = new IntList();
        List<IntList> firsts = new ArrayList<>();
        for (int i = 0; i < substations; i++) {
            int sub = subs[i];
            double a = 2 * Math.PI * i / substations;
            double ox = Math.cos(a), oy = Math.sin(a), sx = -oy, sy = ox;
            double px = net.x(sub), py = net.y(sub);
            boolean coupled = ex && i % 4 == 1;
            Law tl = coupled ? new CoupledInductors(1.0, ratio * ratio, 0.995 * ratio) : new Transformer(ratio);
            int T = net.addNode(tl, px + ox, py + oy);
            int gp = net.addNode(new FixedPotential(0), px + ox + 0.5 * sx, py + oy + 0.5 * sy);
            int gs = net.addNode(new FixedPotential(0), px + 1.5 * ox - 0.5 * sx, py + 1.5 * oy - 0.5 * sy);
            int root = net.addNode(new Junction(), px + 2 * ox, py + 2 * oy);
            net.connect(sub, T);
            net.connect(gp, T);
            net.connect(T, root);
            net.connect(gs, T);
            b.params.add(T);
            double width = 2 * Math.PI * radius / substations * 0.8;
            List<double[]> level = new ArrayList<>();
            level.add(new double[]{root, -0.5, 0.5});
            b.junctions.add(root);
            roots.add(root);
            IntList first = new IntList();
            for (int d = 1; d <= depth; d++) {
                List<double[]> next = new ArrayList<>();
                for (double[] pl : level) {
                    double w = (pl[2] - pl[1]) / branching;
                    for (int k = 0; k < branching; k++) {
                        double c = pl[1] + (k + 0.5) * w;
                        double dd = 2.0 + 3.0 * d;
                        int j = net.addNode(new Junction(), px + dd * ox + c * width * sx, py + dd * oy + c * width * sy);
                        int parent = (int) pl[0];
                        if (ex && d == 1) {
                            // a breaker after the line
                            int mid = net.addNode(new Junction(), (net.x(parent) + net.x(j)) / 2, (net.y(parent) + net.y(j)) / 2);
                            b.params.add(line(net, parent, mid, 0.02));
                            line(net, mid, j, new Switch(true));
                            first.add(j);
                        } else {
                            b.params.add(line(net, parent, j, 0.02));
                        }
                        next.add(new double[]{j, c - w / 2, c + w / 2});
                        b.junctions.add(j);
                    }
                }
                level = next;
            }
            firsts.add(first);
        }
        for (int t = 0; t < b.junctions.size; t++) {
            int j = b.junctions.get(t);
            double u = rng.nextDouble();
            int kind = u < 0.5 ? 0 : u < 0.7 ? 1 : u < 0.85 ? 2 : 3;
            double ang = uniform(rng, 0, 2 * Math.PI);
            double dx = 0.3 * Math.cos(ang), dy = 0.3 * Math.sin(ang);
            double x = net.x(j), y = net.y(j);
            if (kind == 0) {
                int d = device(net, j, 10, 1e-3, dx, dy);
                b.devices.add(d);
                b.params.add(d);
                b.params.add(d + 2);
            } else if (kind == 1) {
                int r = net.addNode(new Resistor(10), x + dx, y + dy);
                int g = net.addNode(new FixedPotential(0), x + 2 * dx, y + 2 * dy);
                net.connect(j, r);
                int mid = net.addNode(new Junction(), x + 1.5 * dx - 0.2 * dy, y + 1.5 * dy - 0.2 * dx);
                net.connect(r, mid);
                int ind = net.addNode(new Inductor(0.05), x + 1.8 * dx, y + 1.8 * dy);
                net.connect(mid, ind);
                net.connect(ind, g);
                b.params.add(r);
                b.params.add(ind);
            } else if (kind == 2) {
                int st = net.addNode(new Storage(0.5, 0), x + dx, y + dy);
                net.connect(j, st);
                b.params.add(st);
            } else {
                Drive J = ex ? new Drive(0).with(1, 0.02, 0).with(5, 0.003 * o.ac, 0).with(7, 0.002 * o.ac, 0) : new Drive(0).with(1, 0.02, 0);
                int sol = net.addNode(new Source(J), x + dx, y + dy);
                net.connect(sol, j);
            }
        }
        if (!ex) return b;
        for (int i = 0; i < substations; i++) {
            int root = roots.get(i);
            double x = net.x(root), y = net.y(root);
            if (i % 4 == 2) motorPump(b, root, x, y, turbulent);
            if (i % 4 == 3 && firsts.get(i).size > 0) {
                // an inverter at the root that draws g U(root) from the first feeder junction
                int v = net.addNode(new VCCS(0.05), x + 0.4, y - 0.4);
                int g1 = net.addNode(new FixedPotential(0), x + 0.6, y - 0.4);
                int g2 = net.addNode(new FixedPotential(0), x + 0.4, y - 0.6);
                net.connect(root, v);
                net.connect(g1, v);
                net.connect(g2, v);
                net.connect(firsts.get(i).get(0), v);
                b.params.add(v);
            }
            if (i == 0) {
                // an amplifier stage: senses the root, drives an RC load
                int v = net.addNode(new VCVS(2.0), x - 0.4, y + 0.4);
                int g1 = net.addNode(new FixedPotential(0), x - 0.6, y + 0.4);
                int g2 = net.addNode(new FixedPotential(0), x - 0.4, y + 0.6);
                int out = net.addNode(new Junction(), x - 0.8, y + 0.8);
                net.connect(root, v);
                net.connect(g1, v);
                net.connect(v, out);
                net.connect(g2, v);
                b.params.add(v);
                b.params.add(toGround(net, out, new Resistor(100), -0.2, 0.2));
                b.params.add(toGround(net, out, new Capacitor(1e-4), 0.2, -0.2));
            }
        }
        return b;
    }

    /**
     * A battery-fed DC motor at the junction (a transformer from volts to shaft speed), a shaft with
     * inertia and friction, a pump (gyrator from shaft speed to flow) round a loop of two pipes with
     * a tank between them, the loop held at a reservoir's pressure.
     */
    static void motorPump(Built b, int j, double x, double y, boolean turbulent) {
        Network net = b.net;
        int bat = net.addNode(new FixedPotential(new Drive(1.0)), x + 0.5, y + 0.8);
        b.params.add(line(net, bat, j, 1.0));
        int arm = net.addNode(new Resistor(0.5), x + 0.6, y + 0.2);
        net.connect(j, arm);
        int mot = net.addNode(new Transformer(2.0), x + 0.9, y + 0.2);
        int g1 = net.addNode(new FixedPotential(0), x + 0.9, y);
        int shaft = net.addNode(new Junction(), x + 1.2, y + 0.2);
        int g2 = net.addNode(new FixedPotential(0), x + 1.1, y);
        net.connect(arm, mot);
        net.connect(g1, mot);
        net.connect(mot, shaft);
        net.connect(g2, mot);
        b.params.add(arm);
        b.params.add(mot);
        int inertia = net.addNode(new Storage(0.1, 0), x + 1.2, y + 0.5);
        net.connect(shaft, inertia);
        b.params.add(inertia);
        b.params.add(toGround(net, shaft, new Resistor(5), 0.1, -0.3));
        int pump = net.addNode(new Gyrator(0.5), x + 1.5, y + 0.2);
        int g3 = net.addNode(new FixedPotential(0), x + 1.5, y);
        int pout = net.addNode(new Junction(), x + 1.8, y + 0.4);
        int pin = net.addNode(new Junction(), x + 1.8, y);
        net.connect(shaft, pump);
        net.connect(g3, pump);
        net.connect(pump, pout);
        net.connect(pin, pump);
        b.params.add(pump);
        int tank = net.addNode(new Junction(), x + 2.2, y + 0.2);
        Law p1 = turbulent ? new TurbulentPipe(2.0, 1e-3) : new Resistor(2.0);
        Law p2 = turbulent ? new TurbulentPipe(2.0, 1e-3) : new Resistor(2.0);
        b.params.add(line(net, pout, tank, p1));
        b.params.add(line(net, tank, pin, p2));
        int st = net.addNode(new Storage(2.0, 1.0), x + 2.4, y + 0.3);
        net.connect(tank, st);
        b.params.add(st);
        int res = net.addNode(new FixedPotential(1.0), x + 2.0, y - 0.3);
        b.params.add(line(net, res, pin, 0.1));
    }

    /**
     * A square grid of turbulent pipes (pressure as the potential, flow as the current). Every
     * junction has a valve to the drain (a resistor to a ground of its own: the changeable device),
     * every third a tank; pumps (fixed pressure behind a turbulent pipe, pulsing a little at 50 Hz)
     * are spread over the grid. All pipes are nonlinear.
     */
    public static Built hydraulic(int m, Options o) {
        SplittableRandom rng = new SplittableRandom(o.seed);
        Built b = new Built("hydraulic");
        Network net = b.net;
        int[][] g = grid(net, m, 0.05, true);
        b.junctions.addAll(flat(g));
        for (int i = 0; i < b.junctions.size; i++) {
            int j = b.junctions.get(i);
            double a = uniform(rng, 0, 2 * Math.PI);
            b.devices.add(toGround(net, j, new Resistor(20), 0.15 * Math.cos(a), 0.15 * Math.sin(a)));
            if (i % 3 == 0) {
                int st = net.addNode(new Storage(5, 2), net.x(j) - 0.15 * Math.cos(a), net.y(j) - 0.15 * Math.sin(a));
                net.connect(j, st);
                b.params.add(st);
            }
        }
        b.params.addAll(b.devices);
        IntList sp = spots(m, 8, g);
        for (int i = 0; i < sp.size; i++) {
            int j = sp.get(i);
            Drive P = new Drive(10).with(1, 0.5 * o.ac, 0);
            int s = net.addNode(new FixedPotential(P), net.x(j) + 0.3, net.y(j) + 0.3);
            line(net, s, j, new TurbulentPipe(0.01, 1e-3));
            b.sources.add(s);
        }
        return b;
    }

    // ------------------------------------------------------------------ nonlinear variants
    /** That share of the junctions gets a nonlinear branch to ground, the laws in turn. */
    static void addNonlinear(Built b, Options o) {
        if (o.share <= 0) return;
        SplittableRandom rng = new SplittableRandom(o.seed + 7);
        Network net = b.net;
        int[] laws = new int[Integer.bitCount(o.laws)];
        int c = 0;
        for (int bit = 1; bit <= 4; bit <<= 1) if ((o.laws & bit) != 0) laws[c++] = bit;
        int turn = 0;
        IntList js = b.junctions;
        for (int t = 0; t < js.size; t++) {
            if (rng.nextDouble() >= o.share) continue;
            int j = js.get(t);
            double a = uniform(rng, 0, 2 * Math.PI);
            double dx = 0.25 * Math.cos(a), dy = 0.25 * Math.sin(a);
            int law = laws[turn++ % laws.length];
            double x = net.x(j), y = net.y(j);
            if (law == VARISTOR) {
                toGround(net, j, new Varistor(1.0 / 200, 0.5 / 200), dx, dy);
            } else if (law == RECTIFIER) {
                int d = net.addNode(new Diode(1e-6, 0.05, 10), x + dx, y + dy);
                int load = net.addNode(new Junction(), x + 2 * dx, y + 2 * dy);
                net.connect(j, d);
                net.connect(d, load);
                device(net, load, 100, 1e-3, dy, -dx);
            } else {
                int r = net.addNode(new Resistor(50), x + dx, y + dy);
                int mid = net.addNode(new Junction(), x + 2 * dx, y + 2 * dy);
                net.connect(j, r);
                net.connect(r, mid);
                toGround(net, mid, new SaturatingInductor(0.05, 1e-3), dx, dy);
            }
        }
    }
}
