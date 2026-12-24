package com.karolex.hydrodynamics.solver.gen;

import java.util.HashMap;
import java.util.HashSet;
import java.util.SplittableRandom;

import com.karolex.hydrodynamics.solver.model.Law;
import com.karolex.hydrodynamics.solver.model.Laws.FixedPotential;
import com.karolex.hydrodynamics.solver.model.Laws.Junction;
import com.karolex.hydrodynamics.solver.model.Laws.Resistor;
import com.karolex.hydrodynamics.solver.model.Laws.Switch;
import com.karolex.hydrodynamics.solver.model.Network;
import com.karolex.hydrodynamics.solver.num.IntList;

/**
 * Changes of a built network (port of tests/edits.py and benchmarks/compare.py). The choices
 * depend only on the seed, so every method sees the same sequence:
 *
 *     value    a parameter doubles or halves (back and forth): a device resistance, and in mixed
 *              and hydraulic any element's parameter
 *     switch   a device resistor opens (a switch), or an open one closes again (100 ohm)
 *     remove   a device resistor and its ground are removed
 *     add      a resistor of 50 ohm and its ground are added at a random junction
 *     source   a source changes by 1 %, or back to its first value
 */
public final class Changes {
    public static final String[] KINDS = {"value", "switch", "remove", "add", "source"};

    private final Networks.Built b;
    private final SplittableRandom rng;
    private final HashSet<Integer> removed = new HashSet<>();
    private final HashMap<Integer, Integer> exponent = new HashMap<>();

    public Changes(Networks.Built b, long seed) {
        this.b = b;
        this.rng = new SplittableRandom(seed);
    }

    private int pick(IntList from, java.util.function.IntPredicate ok) {
        for (int tries = 0; tries < 1000; tries++) {
            int v = from.get(rng.nextInt(from.size));
            if (ok.test(v)) return v;
        }
        throw new IllegalStateException("nothing left to change");
    }

    private boolean device(int d) {
        return !removed.contains(d) && b.net.alive(d);
    }

    public void apply(String kind) {
        Network net = b.net;
        switch (kind) {
            case "value" -> {
                int d = pick(b.params, v -> {
                    if (removed.contains(v) || !net.alive(v)) return false;
                    Law l = net.law(v);
                    return !(l instanceof Switch) && !(l instanceof Junction) && !(l instanceof FixedPotential);
                });
                int e = exponent.getOrDefault(d, 0);
                double f = e <= 0 ? 2 : 0.5;
                exponent.put(d, e + (e <= 0 ? 1 : -1));
                net.setLaw(d, net.law(d).scaled(f));
            }
            case "switch" -> {
                int d = pick(b.devices, this::device);
                net.setLaw(d, net.law(d) instanceof Resistor ? new Switch(false) : new Resistor(100));
            }
            case "remove" -> {
                int d = pick(b.devices, this::device);
                net.removeNode(d);
                net.removeNode(d + 1);
                removed.add(d);
            }
            case "add" -> {
                int j = b.junctions.get(rng.nextInt(b.junctions.size));
                double x = net.x(j), y = net.y(j);
                int r = net.addNode(new Resistor(50), x + 0.1, y, j);
                int g = net.addNode(new FixedPotential(0), x + 0.2, y, j);
                net.connect(j, r);
                net.connect(r, g);
            }
            case "source" -> {
                int s = b.sources.get(rng.nextInt(b.sources.size));
                Law now = net.law(s), first = b.original.get(s);
                net.setLaw(s, now == first ? now.scaled(1.01) : first);
            }
            default -> throw new IllegalArgumentException("unknown change " + kind);
        }
    }
}
