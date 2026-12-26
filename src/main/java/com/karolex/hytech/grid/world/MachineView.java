package com.karolex.hytech.grid.world;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.ElementSpec;
import com.karolex.hytech.grid.api.Reading;

/**
 * What the window of a machine shows ({@link MachinePage}), without the page itself. A kind has the same bars, rows,
 * settings and buttons whatever its reading: what a reading lacks is shown as "-".
 *
 * @param tone    the colour of `status`
 * @param choices the settings to choose from, by value; empty if there are none
 * @param button  the text of the button (start, stop, mend), or null if there is none
 * @param usable  whether the button does something now
 * @param fuelled whether it takes fuel
 * @param burning whether it burns fuel now
 */
record MachineView(String status, String tone, List<Bar> bars, List<Row> rows, List<Choice> choices, String button, boolean usable,
                   boolean fuelled, boolean burning) {
    static final String GREY = "#a8b2be", GREEN = "#58c46c", AMBER = "#f0b428", RED = "#e8564c", BLUE = "#4aa3e0", ORANGE = "#e8702a";
    /** Below this fill (a tenth) the boiler does not heat. */
    private static final double DRY = 0.1;

    /** A level between 0 and 1. */
    record Bar(String name, double part, String text, String colour) {
    }

    record Row(String name, String text) {
    }

    record Choice(String look, String text, boolean chosen) {
    }

    /** @param r the reading, or null if there is none */
    static MachineView of(ElementSpec spec, String look, Reading r) {
        return new Builder(spec, look, r).view();
    }

    /** The looks a player chooses from, by value. */
    static List<String> sorted(ElementKind kind) {
        List<String> out = new ArrayList<>(kind.lookParam == null ? List.of() : kind.looks);
        out.sort(Comparator.comparingDouble(kind::lookValue));
        return out;
    }

    /** What a setting is called on its button, e.g. "230 V". */
    static String setting(ElementKind kind, String look) {
        double v = kind.lookValue(look);
        return switch (kind) {
            case VALVE -> switch (look) {
                case "Q3" -> "75 %";
                case "Half" -> "50 %";
                case "Q1" -> "25 %";
                case "Closed" -> "0 %";
                default -> "100 %";
            };
            case SPRING, PRESSURE_SOURCE -> plain(v) + " m";
            case RESERVOIR -> plain(100 * v) + " %";
            case FLOW_SOURCE -> plain(v) + " L/s";
            case RESISTOR -> plain(v) + " Ohm";
            case VOLTAGE_SOURCE, AC_VOLTAGE_SOURCE -> plain(v) + " V";
            case CURRENT_SOURCE, AC_CURRENT_SOURCE -> plain(v) + " A";
            case TRANSFORMER -> plain(v) + " : 1";
            case BREAKER, RCD -> v > 0.5 ? "Closed" : "Open";
            default -> look;
        };
    }

    /** The value a source is set to, with its unit; null for kinds that have only their looks. */
    static String set(ElementSpec spec) {
        ElementKind kind = spec.kind();
        if (MachinePage.range(spec) == null) return null;
        double v = value(spec);
        return switch (kind) {
            case INSTRUMENT -> v > 0 ? "light from " + number(v) + " " + Instruments.watched(spec).unit + " on" : "nothing: choose a limit";
            case PRESSURE_SOURCE -> number(v) + " m = " + Readouts.num(Readouts.KPA_PER_M * v) + " kPa";
            case FLOW_SOURCE -> number(v) + " L/s";
            case VOLTAGE_SOURCE, AC_VOLTAGE_SOURCE -> number(v) + " V";
            case TRANSFORMER -> v >= 1 ? number(v) + " : 1 (down)" : "1 : " + Readouts.num(1 / v) + " (up)";
            default -> number(v) + " A";
        };
    }

    /** The number a player can change. */
    static double value(ElementSpec spec) {
        return spec.param(spec.kind() == ElementKind.INSTRUMENT ? "set" : spec.kind().lookParam);
    }

    /** What a range of an instrument is called: the end of its scale, or what a signal panel watches. */
    private static String range(ElementSpec spec, String look) {
        double range = spec.kind().lookValue(look);
        Instruments.Shows s = Instruments.shows(spec);
        if (s == Instruments.Shows.SIGNAL) return switch ((int) range) {
            case 1 -> "Volts";
            case 10 -> "Amps";
            case 100 -> "Watts";
            default -> "Hertz";
        };
        double full = Instruments.full(spec, range);
        return full >= 1e6 ? plain(full / 1e6) + " M" + s.unit : full >= 1e3 ? plain(full / 1e3) + (s.unit.startsWith("k") ? " M" + s.unit.substring(1) : " k" + s.unit) : plain(full) + " " + s.unit;
    }

    /** All digits of a setting: "12.5", "230". */
    static String number(double v) {
        return v == Math.rint(v) ? Long.toString((long) v) : java.math.BigDecimal.valueOf(v).stripTrailingZeros().toPlainString();
    }

    /** The line at the bottom: what works without the window. */
    static String hint(ElementKind kind) {
        if (Instruments.is(kind)) return "Plug its back onto a cable or pipe";
        if (kind == ElementKind.COMBUSTION_GENERATOR || kind == ElementKind.BOILER) return "Without the window: sneak and use it to add the fuel you hold, or to switch it";
        if (kind == ElementKind.FUSE) return "Without the window: use a wire on the blown fuse";
        if (kind.lookParam == null) return "";
        return Dispatch.use(kind, false) == Dispatch.Use.WINDOW ? "Without the window: sneak and use it for the next setting" : "Without the window: use it without sneaking";
    }

    private static String plain(double v) {
        return v == Math.rint(v) ? Long.toString((long) v) : Readouts.num(v);
    }

    /** A time in the two largest units: "18 s", "3 min 20 s". */
    static String time(double seconds) {
        if (Double.isNaN(seconds)) return "-";
        long s = Math.round(Math.max(0, seconds));
        return s < 60 ? s + " s" : s / 60 + " min " + s % 60 + " s";
    }

    /** A value with its unit, in thousands or millions where that is shorter: "230 V", "12.5 kW". */
    static String unit(double v, String unit) {
        if (Double.isNaN(v)) return "-";
        double a = Math.abs(v);
        return a >= 1e6 ? Readouts.num(v / 1e6) + " M" + unit : a >= 1e4 ? Readouts.num(v / 1e3) + " k" + unit : Readouts.num(v) + " " + unit;
    }

    private static final class Builder {
        private final ElementSpec spec;
        private final ElementKind kind;
        private final String look;
        private final Reading r;
        private final List<Bar> bars = new ArrayList<>();
        private final List<Row> rows = new ArrayList<>();
        private String status = "", tone = GREY, button;
        private boolean usable, fuelled;

        Builder(ElementSpec spec, String look, Reading r) {
            this.spec = spec;
            this.kind = spec.kind();
            this.look = look;
            this.r = r;
        }

        private double get(String key) {
            Double v = r == null ? null : r.values().get(key);
            return v == null ? Double.NaN : v;
        }

        private boolean on(String key) {
            return get(key) > 0.5;
        }

        private void status(String text, String colour) {
            status = text;
            tone = colour;
        }

        private void row(String name, String key, String unit) {
            rows.add(new Row(name, unit(get(key), unit)));
        }

        /** The same without the sign, which only tells the direction. */
        private void size(String name, String key, String unit) {
            rows.add(new Row(name, unit(Math.abs(get(key)), unit)));
        }

        private void bar(String name, double part, String text, String colour) {
            bars.add(new Bar(name, Double.isNaN(part) ? 0 : Math.clamp(part, 0, 1), text, colour));
        }

        private void volts(String name, String key) {
            String text = unit(Math.abs(get(key)), "V");
            rows.add(new Row(name, r != null && Readouts.ac(r) && !text.equals("-") ? "~" + text : text));
        }

        private void load() {
            double p = Math.abs(get("power")), max = spec.param("maxPower");
            bar("Power", p / max, unit(p, "W"), p > 0.9 * max ? RED : AMBER);
        }

        private void fuel() {
            double left = get("fuel"), max = get("maxFuel");
            bar("Fuel", left / max, time(left), ORANGE);
            fuelled = true;
        }

        private void water(String name) {
            bar(name, get("fill"), unit(get("volume"), "L"), BLUE);
        }

        /** A value on the scale of an instrument. */
        private void scale(Instruments.Shows s, String name, String key) {
            double v = Math.abs(get(key));
            String text = s == Instruments.Shows.COSPHI ? Double.isNaN(v) ? "-" : Readouts.num(v) : unit(v, s.unit);
            bar(name, v / (s.ranged() ? Instruments.full(spec, spec.param("range")) : spec.param("full")), text, AMBER);
        }

        private void phases() {
            rows.add(new Row("Phases", Readouts.num(get("phases"))));
        }

        MachineView view() {
            boolean ready = r != null && !r.burnt();
            switch (kind) {
                case COMBUSTION_GENERATOR -> {
                    fuel();
                    load();
                    volts("Voltage", "volts");
                    size("Current", "current", "A");
                    volts("Without load", "emf");
                    row("Frequency", "frequency", "Hz");
                    phases();
                    boolean on = on("on");
                    if (!on) status("Stopped", GREY);
                    else if (get("fuel") > 0) status("Running", GREEN);
                    else status("No fuel", AMBER);
                    button = on ? "Stop" : "Start";
                    usable = ready;
                }
                case BOILER -> {
                    fuel();
                    water("Water");
                    double t = get("temperature");
                    bar("Temperature", t / 100, Double.isNaN(t) ? "-" : Readouts.num(t) + " \u00b0C", RED);
                    row("Capacity", "capacity", "L");
                    row("Pressure", "pressure", "kPa");
                    row("Heating", "power", "W");
                    row("Water level", "level", "m");
                    boolean on = on("on");
                    if (!on) status("Switched off", GREY);
                    else if (on("burning")) status("Heating", GREEN);
                    else if (get("fill") < DRY) status("Too little water", AMBER);
                    else if (!(get("fuel") > 0)) status("No fuel", AMBER);
                    else status("Hot", GREEN);
                    button = on ? "Switch off" : "Switch on";
                    usable = ready;
                }
                case BATTERY -> {
                    double soc = get("soc"), p = get("power");
                    bar("Charge", soc, Double.isNaN(soc) ? "-" : Readouts.num(100 * soc) + " %", soc < 0.15 ? RED : GREEN);
                    volts("Voltage", "volts");
                    size("Current", "current", "A");
                    size("Power", "power", "W");
                    rows.add(new Row("Stored", unit(get("charge") / 3600, "Ah")));
                    rows.add(new Row("Capacity", unit(get("capacity") / 3600, "Ah")));
                    if (p > 0.05) status("Discharging", AMBER);
                    else if (p < -0.05) status("Charging", GREEN);
                    else status("Idle", GREY);
                }
                case TANK, VAT -> {
                    water("Water");
                    row("Capacity", "capacity", "L");
                    row("Water level", "level", "m");
                    row("Pressure", "pressure", "kPa");
                    double fill = get("fill");
                    if (fill > 0.999) status("Full", GREEN);
                    else if (fill < 0.001) status("Empty", GREY);
                }
                case PUMP -> {
                    size("Flow", "flow", "L/s");
                    row("Lifts by", "head", "m");
                    size("Power", "power", "W");
                    running(on("on"));
                }
                case ELECTRIC_PUMP -> {
                    load();
                    size("Flow", "flow", "L/s");
                    row("Lifts by", "head", "m");
                    volts("Voltage", "volts");
                    size("Current", "current", "A");
                    phases();
                    running(on("on"));
                }
                case GENERATOR -> {
                    load();
                    size("Flow", "flow", "L/s");
                    row("Frequency", "frequency", "Hz");
                    row("Head in", "headIn", "m");
                    row("Head out", "headOut", "m");
                    volts("Voltage", "volts");
                    size("Current", "current", "A");
                    volts("Without load", "emf");
                    phases();
                    running(get("frequency") >= 1);
                }
                case TRANSFORMER -> {
                    volts("Voltage in", "primaryVolts");
                    volts("Voltage out", "volts");
                    size("Current in", "primaryCurrent", "A");
                    size("Current out", "current", "A");
                    size("Power", "power", "W");
                }
                case INSTRUMENT, WATER_INSTRUMENT -> {
                    Instruments.Shows s = Instruments.shows(spec);
                    if (s == Instruments.Shows.PHASES) for (int k = 1; k <= 3; k++) scale(s, "L" + k, "uL" + k);
                    else if (s == Instruments.Shows.ENERGY) row(s.title, s.key, s.unit);
                    else if (s == Instruments.Shows.SIGNAL) row("Now", "watched", Instruments.watched(spec).unit);
                    else scale(s, s.title, s.key);
                    if (s == Instruments.Shows.ENERGY) row("Power", "power", "W");
                    if (s.phased()) {
                        button = "Phase L" + (int) Math.max(1, spec.param("set")) + " (next)";
                        usable = ready;
                    }
                    if (s == Instruments.Shows.ENERGY) {
                        button = "Back to zero";
                        usable = ready;
                    }
                    if (s == Instruments.Shows.SIGNAL) status(on("signal") ? "Lit" : "Dark", on("signal") ? RED : GREY);
                }
                case SPRING -> row("Gives", "flow", "L/s");
                case RESERVOIR -> {
                    row("Gives", "flow", "L/s");
                    row("Water level", "level", "m");
                }
                case PRESSURE_SOURCE -> {
                    row("Pressure", "pressure", "kPa");
                    row("Gives", "flow", "L/s");
                }
                case FLOW_SOURCE -> {
                    row("Gives", "flow", "L/s");
                    row("Head", "head", "m");
                }
                case VALVE -> {
                    size("Flow", "flow", "L/s");
                    size("Head lost", "drop", "m");
                }
                case RESISTOR -> {
                    load();
                    volts("Voltage", "volts");
                    size("Current", "current", "A");
                }
                case VOLTAGE_SOURCE, CURRENT_SOURCE, AC_VOLTAGE_SOURCE, AC_CURRENT_SOURCE -> {
                    volts("Voltage", "volts");
                    size("Current", "current", "A");
                    size("Power", "power", "W");
                    if (kind == ElementKind.AC_VOLTAGE_SOURCE || kind == ElementKind.AC_CURRENT_SOURCE) row("Frequency", "frequency", "Hz");
                }
                case BREAKER, FUSE -> {
                    size("Current", "current", "A");
                    row(kind == ElementKind.FUSE ? "Blows above" : "Trips above", "tripCurrent", "A");
                    boolean closed = on("closed");
                    status(closed ? "Closed" : kind == ElementKind.FUSE ? "Blown" : "Open", closed ? GREEN : RED);
                    if (kind == ElementKind.FUSE) {
                        button = "Mend (1 wire)";
                        usable = ready && !closed;
                    }
                }
                case RCD -> {
                    rows.add(new Row("Leak", unit(1000 * Math.abs(get("imbalance")), "mA")));
                    rows.add(new Row("Trips above", unit(1000 * get("tripImbalance"), "mA")));
                    status(on("closed") ? "Closed" : "Open", on("closed") ? GREEN : RED);
                }
                default -> {
                }
            }
            if (r == null) status("No reading", GREY);
            else if (r.burnt()) status("Burnt out", RED);
            List<Choice> choices = new ArrayList<>();
            String now = kind.lookParam == null ? "" : Dispatch.lookName(kind, look);
            boolean preset = kind.lookParam == null || kind.lookValue(now) == spec.param(kind.lookParam);
            boolean instrument = Instruments.is(kind);
            if (!instrument || Instruments.shows(spec).ranged() || Instruments.shows(spec) == Instruments.Shows.SIGNAL)
                for (String l : sorted(kind)) choices.add(new Choice(l, instrument ? range(spec, l) : setting(kind, l), preset && l.equals(now)));
            return new MachineView(status, tone, List.copyOf(bars), List.copyOf(rows), List.copyOf(choices), button, usable, fuelled,
                    ready && (kind == ElementKind.COMBUSTION_GENERATOR ? on("on") && get("fuel") > 0 : on("burning")));
        }

        private void running(boolean on) {
            status(on ? "Running" : "Off", on ? GREEN : GREY);
        }
    }
}
