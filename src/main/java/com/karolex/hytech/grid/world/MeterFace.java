package com.karolex.hytech.grid.world;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.karolex.hytech.grid.api.GridEdit.MeterMode;
import com.karolex.hytech.grid.api.Reading;

/**
 * What stands on the multimeter's display: four places (a digit, a letter or a blank), the place the decimal point follows (-1:
 * none), the sign, and the prefix of the unit (blank, m, k or M). tools/hytech/items.py has the same places on the model.
 */
record MeterFace(MeterMode mode, String places, int point, boolean minus, char prefix) {
    /** Width and height of a digit and of the display in the overlay (pixels of the model's display). */
    private static final int WIDTH = 46, HEIGHT = 26;
    /** Bars of a digit, 7 x 13 pixels: name, left, top, width, height. */
    private static final int[][] BARS = {{'a', 1, 0, 5, 2}, {'g', 1, 6, 5, 1}, {'d', 1, 11, 5, 2}, {'f', 0, 1, 2, 5}, {'b', 5, 1, 2, 5}, {'e', 0, 7, 2, 5}, {'c', 5, 7, 2, 5}};
    private static final String SHAPES = "0abcdef 1bc 2abged 3abgcd 4fgbc 5afgcd 6afgedc 7abc 8abcdefg 9gfabcd Lfed Fafge Ufedcb Eafged -g ";
    private static final String INK = "#1b1b20", GLASS = "#a2d6bb";

    /** The pins hang in the air, or the engine says nothing. */
    static MeterFace open(MeterMode mode) {
        return new MeterFace(mode, "----", -1, false, ' ');
    }

    /** Out of range. */
    static MeterFace over(MeterMode mode) {
        return new MeterFace(mode, " 0L ", -1, false, ' ');
    }

    /** The fuse is gone ("FUSE"; the 5 is its S). */
    static MeterFace fuse(MeterMode mode) {
        return new MeterFace(mode, "FU5E", -1, false, ' ');
    }

    /** A value in V, A, Hz or Ohm with four digits, e.g. 230.1 V, 12.34 kV, 250.0 mA. */
    static MeterFace of(MeterMode mode, double value) {
        double a = Math.abs(value);
        if (Double.isNaN(a) || a >= 9.9995e9) return over(mode);
        char prefix = ' ';
        boolean amps = mode == MeterMode.DC_AMPS || mode == MeterMode.AC_AMPS;
        if (amps && a < 0.99995) {
            prefix = 'm';
            a *= 1e3;
        } else {
            if (a >= (mode == MeterMode.OHMS ? 999.95 : 9999.5)) {
                prefix = 'k';
                a /= 1e3;
            }
            if (prefix == 'k' && a >= 999.95) {
                prefix = 'M';
                a /= 1e3;
            }
        }
        int decimals = a < 9.9995 ? 3 : a < 99.995 ? 2 : a < 999.95 ? 1 : 0;
        String text = String.format(Locale.ROOT, "%." + decimals + "f", a);
        String places = text.replace(".", "");
        if (places.length() != 4) return over(mode);
        return new MeterFace(mode, places, decimals == 0 ? -1 : 3 - decimals, value < 0 && !places.equals("0000"), prefix);
    }

    /** What the display shows for a reading of the engine. */
    static MeterFace of(MeterMode mode, Reading r) {
        return r.values().getOrDefault("over", 0.0) > 0.5 ? over(mode) : of(mode, r.values().getOrDefault("value", Double.NaN));
    }

    /** "DC", "AC" or nothing. */
    String current() {
        return switch (mode) {
            case DC_VOLTS, DC_AMPS -> "DC";
            case AC_VOLTS, AC_AMPS -> "AC";
            case HERTZ, OHMS -> "";
        };
    }

    /** The unit with its prefix (the client's fonts have no ohm sign). */
    String unit() {
        return (prefix == ' ' ? "" : prefix) + switch (mode) {
            case DC_VOLTS, AC_VOLTS -> "V";
            case DC_AMPS, AC_AMPS -> "A";
            case HERTZ -> "Hz";
            case OHMS -> "Ohm";
        };
    }

    /** The display as text, e.g. "-230.4 V". */
    String text() {
        StringBuilder s = new StringBuilder(places);
        if (point >= 0) s.insert(point + 1, '.');
        return (minus ? "-" : "") + s.toString().trim() + " " + unit();
    }

    /** The names of the plates that show this on the held model ({@link com.karolex.hytech.grid.api.Ids#METER_SIGN} + name are entity effects). */
    List<String> signs() {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < places.length(); i++) {
            char c = places.charAt(i);
            if (c != ' ') out.add(i + "_" + (c == '-' ? "Dash" : c));
        }
        if (point >= 0) out.add("Point" + point);
        if (minus) out.add("Minus");
        if (prefix != ' ') out.add("Prefix_" + (prefix == 'm' ? "Milli" : prefix == 'k' ? "Kilo" : "Mega"));
        return out;
    }

    /** The display as an interface document, `scale` screen pixels per pixel. */
    String document(int scale) {
        StringBuilder s = new StringBuilder(1024);
        s.append("Group { Anchor: (Left: 0, Top: 0, Width: ").append(WIDTH * scale).append(", Height: ").append(HEIGHT * scale)
                .append("); Background: ").append(GLASS).append(";");
        for (int i = 0; i < places.length(); i++) {
            int at = SHAPES.indexOf(places.charAt(i));
            if (places.charAt(i) == ' ') continue;
            String bars = SHAPES.substring(at + 1, SHAPES.indexOf(' ', at));
            for (int[] b : BARS) if (bars.indexOf(b[0]) >= 0) bar(s, scale, 6 + 10 * i + b[1], 3 + b[2], b[3], b[4]);
        }
        if (point >= 0) bar(s, scale, 14 + 10 * point, 14, 2, 2);
        if (minus) bar(s, scale, 1, 9, 4, 1);
        label(s, scale, 3, 16, current(), "Start");
        label(s, scale, 21, 22, unit(), "End");
        return s.append(" }").toString();
    }

    private static void bar(StringBuilder s, int k, int x, int y, int w, int h) {
        s.append(" Group { Anchor: (Left: ").append(k * x).append(", Top: ").append(k * y).append(", Width: ").append(k * w)
                .append(", Height: ").append(k * h).append("); Background: ").append(INK).append("; }");
    }

    private static void label(StringBuilder s, int k, int x, int w, String text, String align) {
        s.append(" Label { Anchor: (Left: ").append(k * x).append(", Top: ").append(k * 17).append(", Width: ").append(k * w)
                .append(", Height: ").append(k * 8).append("); Style: (FontSize: ").append(k * 6).append(", TextColor: ").append(INK)
                .append(", RenderBold: true, HorizontalAlignment: ").append(align).append("); Text: \"").append(text).append("\"; }");
    }
}
