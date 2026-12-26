package com.karolex.hytech.grid.world;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.Conductor;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.ElementSpec;
import com.karolex.hytech.grid.api.PortSpec;
import com.karolex.hytech.grid.api.Reading;

/**
 * What the networks turn into heat, worked out from the engine's readings; nothing here acts back on them. What enters an
 * element at its ports and does not come out again is heat: U I on the electric side, rho g H Q on the water side. Only the
 * boiler has a temperature of its own; the water elsewhere counts as {@link #AROUND}.
 */
public final class Heat {
    private Heat() {
    }

    /** The temperature of everything but boilers (degrees C); heat of a litre of water (J per K). */
    static final double AROUND = 23, LITRE = 4186;
    /** W per m of head and L/s. */
    private static final double G = 9.81;
    private static final int HOTTEST = 3;

    /** The heat one element makes (W); NaN if it cannot be told. */
    public static double of(ElementSpec spec, Reading r) {
        if (r == null) return Double.NaN;
        if (r.burnt()) return 0;
        Map<String, Double> v = r.values();
        return switch (spec.kind()) {
            // stores: what flows in stays there; the boiler's losses have their own line
            case TANK, VAT, RESERVOIR, SPRING, PRESSURE_SOURCE, FLOW_SOURCE, DRAIN, BOILER, FLOAT_SWITCH, WALL_SWITCH, METER -> Double.NaN;
            // sources: only the inner resistance is known to heat
            case BATTERY, CAPACITOR, SOLAR_PANEL, THERMAL_GENERATOR, HAND_CRANK, WIND_TURBINE, WATER_WHEEL, COMBUSTION_GENERATOR,
                    VOLTAGE_SOURCE, AC_VOLTAGE_SOURCE -> inner(spec, v);
            case CURRENT_SOURCE, AC_CURRENT_SOURCE -> Double.NaN;
            case PUMP -> v.containsKey("flow") ? G * spec.param("r") * v.get("flow") * v.get("flow") : Double.NaN;
            default -> entering(spec, r);
        };
    }

    private static double inner(ElementSpec spec, Map<String, Double> v) {
        double i = v.getOrDefault("current", 0.0);
        return spec.param("rInternal") * i * i * PortLayout.phases(spec.kind(), spec.params());
    }

    /** The power that enters at the ports, less what leaves. */
    private static double entering(ElementSpec spec, Reading r) {
        double w = 0, water = 0, through = 0;
        for (PortSpec p : spec.ports()) {
            int i = p.index();
            if (i >= r.potential().length || i >= r.flow().length) continue;
            double u = r.potential()[i], q = r.flow()[i];
            if (Double.isNaN(u) || Double.isNaN(q)) continue;
            if (p.conductor() == Conductor.WATER) {
                w += G * u * q;
                water += q;
                through = Math.max(through, Math.abs(q));
            } else w += u * q + at(r.potentialIm(), i) * at(r.flowIm(), i);
        }
        // a pipe that is just filling takes water in: then the sum would count heights
        return Math.abs(water) > 0.02 * through ? Double.NaN : Math.max(0, w);
    }

    private static double at(double[] a, int i) {
        return a == null || i >= a.length ? 0 : a[i];
    }

    /** One block's heat, for a player who looks at it. */
    public static List<String> block(ElementSpec spec, Reading r) {
        List<String> out = new ArrayList<>();
        String name = spec.kind().id;
        if (r == null) return List.of(name + ": no reading");
        if (spec.kind() == ElementKind.BOILER) {
            Map<String, Double> v = r.values();
            double t = v.getOrDefault("temperature", AROUND), litres = v.getOrDefault("volume", 0.0), in = v.getOrDefault("power", 0.0);
            double lost = spec.param("loss") * (t - AROUND);
            out.add("Boiler: " + Readouts.num(t) + " \u00b0C, " + Readouts.num(litres) + " L of water");
            out.add("  heat from the fire " + watts(in) + ", lost to the air " + watts(lost));
            out.add("  stored above " + Readouts.num(AROUND) + " \u00b0C: " + MachineView.unit(litres * LITRE * (t - AROUND), "J"));
            if (in - lost > 1 && litres > 0) out.add("  boils in " + MachineView.time((100 - t) * litres * LITRE / (in - lost)) + ", if no water flows");
            return out;
        }
        double w = of(spec, r);
        int blocks = spec.blocks().size();
        if (Double.isNaN(w)) out.add(name + ": makes no heat that is worked out");
        else out.add(name + ": turns " + watts(w) + " into " + (light(spec.kind()) ? "light and heat" : "heat")
                + (blocks > 1 && spec.kind().shape == ElementKind.Shape.CHAIN ? ", " + watts(w / blocks) + " per block" : ""));
        Double p = r.values().get("power");
        if (p != null && !Double.isNaN(w) && Math.abs(p) > 1e-3 && (spec.kind() == ElementKind.TRANSFORMER || spec.kind() == ElementKind.GENERATOR || spec.kind() == ElementKind.ELECTRIC_PUMP)) {
            double other = Math.abs(p);
            // an electric pump's power is what it takes, the others' what they give
            double part = spec.kind() == ElementKind.ELECTRIC_PUMP ? (other - w) / other : other / (other + w);
            if (part >= 0 && part <= 1) out.add("  efficiency " + Readouts.num(100 * part) + " %");
        }
        if (spec.kind().domain == com.karolex.hytech.grid.api.Domain.WATER) out.add("  water in it: " + Readouts.num(AROUND) + " \u00b0C (fixed, not worked out)");
        return out;
    }

    /** Where a whole network makes heat; `readings` in the order of `net`, null where there is none. */
    public static List<String> network(List<ElementSpec> net, List<Reading> readings) {
        Map<ElementKind, Double> byKind = new EnumMap<>(ElementKind.class);
        record Part(ElementSpec spec, double watts) {
        }
        List<Part> parts = new ArrayList<>();
        List<String> boilers = new ArrayList<>();
        double water = 0, electric = 0;
        for (int i = 0; i < net.size(); i++) {
            ElementSpec e = net.get(i);
            if (e.kind() == ElementKind.BOILER) {
                block(e, readings.get(i)).forEach(boilers::add);
                continue;
            }
            double w = of(e, readings.get(i));
            if (Double.isNaN(w)) continue;
            if (e.kind().domain == com.karolex.hytech.grid.api.Domain.WATER) water += w;
            else electric += w;
            byKind.merge(e.kind(), w, Double::sum);
            parts.add(new Part(e, w));
        }
        List<String> out = new ArrayList<>();
        out.add("Heat of this network: " + watts(water + electric) + " (" + watts(water) + " in water machines and pipes, " + watts(electric) + " in electric parts)");
        StringBuilder kinds = new StringBuilder();
        byKind.entrySet().stream().filter(e -> e.getValue() >= 0.01).sorted(Map.Entry.<ElementKind, Double>comparingByValue().reversed())
                .forEach(e -> kinds.append(kinds.isEmpty() ? "  " : ", ").append(e.getKey().id).append(' ').append(watts(e.getValue())));
        if (!kinds.isEmpty()) out.add(kinds.toString());
        parts.sort(Comparator.comparingDouble((Part p) -> p.watts()).reversed());
        for (Part p : parts.subList(0, Math.min(HOTTEST, parts.size()))) {
            if (p.watts() < 0.01) break;
            BlockPos at = p.spec().blocks().get(0);
            out.add("  most: " + p.spec().kind().id + " at " + at.x() + " " + at.y() + " " + at.z() + ", " + watts(p.watts()));
        }
        out.addAll(boilers);
        out.add("Water outside boilers counts as " + Readouts.num(AROUND) + " \u00b0C; it is not worked out");
        return out;
    }

    private static boolean light(ElementKind kind) {
        return kind == ElementKind.BULB || kind == ElementKind.TESLA_COIL;
    }

    private static String watts(double w) {
        return MachineView.unit(w, "W");
    }
}
