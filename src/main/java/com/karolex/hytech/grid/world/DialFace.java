package com.karolex.hytech.grid.world;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.joml.Vector3d;
import org.joml.Vector3dc;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.ElementSpec;
import com.karolex.hytech.grid.api.Face;
import com.karolex.hytech.grid.api.Reading;

/**
 * One moving or appearing part of a block's look, as tools/hytech/dials.py lists it in dials.json: a needle, a signal lamp,
 * a float in a level glass or a fitting for a wire, cable or pipe. Places are model units (32 per block) in the block's own
 * frame, from the middle of the floor of its first cell.
 *
 * @param at    the pivot of a needle, the middle of a lamp or fitting, the lowest place of a float
 * @param to    the highest place of a float
 * @param side  the side the part looks to (a fitting: on which something must be connected)
 * @param yaw   turns the part from its side towards the east, about the vertical (degrees)
 * @param from  the angle of a needle at zero, in degrees clockwise from straight up as the reader sees it; `until`: at `max`
 * @param key   the value shown, see {@link #value}; a fitting: pipe, cable or wire
 * @param max   the value at the end of the scale; times the element's parameter `param`, if there is one
 * @param curve the place on the scale is (value / max) to this power
 * @param lo    a lamp is lit from this value on, `hi`: up to this one
 */
record DialFace(Type type, String model, Vector3d at, Vector3d to, Face side, double yaw, double from, double until, String key, double max, String param,
                double curve, double lo, double hi) {
    enum Type { NEEDLE, LAMP, FLOAT, FITTING }

    /** The parts of each block, by its id without state. */
    static final Map<String, List<DialFace>> ALL = read();

    private static Map<String, List<DialFace>> read() {
        try (InputStream in = DialFace.class.getResourceAsStream("/hytech/dials.json")) {
            return in == null ? Map.of() : read(in);
        } catch (IOException e) {
            throw new IllegalStateException("dials.json is unreadable", e);
        }
    }

    static Map<String, List<DialFace>> read(InputStream in) {
        JsonObject all = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        Map<String, List<DialFace>> out = new HashMap<>();
        for (Map.Entry<String, JsonElement> e : all.entrySet()) {
            List<DialFace> faces = new ArrayList<>();
            for (JsonElement f : e.getValue().getAsJsonArray()) faces.add(of(f.getAsJsonObject()));
            out.put(e.getKey(), List.copyOf(faces));
        }
        return Map.copyOf(out);
    }

    static DialFace of(JsonObject o) {
        Vector3d at = point(o, "at");
        return new DialFace(Type.valueOf(o.get("type").getAsString()), o.get("model").getAsString(), at, o.has("to") ? point(o, "to") : at,
                Face.valueOf(o.get("side").getAsString()), number(o, "yaw", 0), number(o, "from", -120), number(o, "until", 120), o.has("key") ? o.get("key").getAsString() : "one",
                number(o, "max", 1), o.has("param") ? o.get("param").getAsString() : null, number(o, "curve", 1), number(o, "lo", 0.5), number(o, "hi", 1e30));
    }

    private static double number(JsonObject o, String key, double other) {
        return o.has(key) ? o.get(key).getAsDouble() : other;
    }

    private static Vector3d point(JsonObject o, String key) {
        JsonArray a = o.getAsJsonArray(key);
        return new Vector3d(a.get(0).getAsDouble(), a.get(1).getAsDouble(), a.get(2).getAsDouble());
    }

    /**
     * A value of an element, never negative: "fill", "soc", "fuel" and "load" are parts of the whole (0 to 1), "strain" is the
     * current as a part of the greatest one; "pressure" is in kPa at the block's middle; all others are the reading's own.
     */
    static double value(ElementSpec spec, Reading r, String key) {
        if (key.equals("one")) return 1;
        if (r == null || r.burnt()) return key.equals("burnt") && r != null ? 1 : 0;
        Map<String, Double> v = r.values();
        double x = switch (key) {
            case "burnt" -> 0;
            case "fill" -> v.containsKey("fill") ? v.get("fill") : v.containsKey("capacity") ? v.getOrDefault("volume", 0.0) / v.get("capacity") : spec.param("fill");
            case "fuel" -> v.getOrDefault("fuel", 0.0) / v.getOrDefault("maxFuel", 1.0);
            case "load" -> v.getOrDefault("power", 0.0) / spec.param("maxPower");
            case "strain" -> v.getOrDefault("current", 0.0) / spec.param("maxCurrent");
            case "pressure" -> v.containsKey("pressure") ? v.get("pressure")
                    : r.potential().length == 0 ? 0 : Readouts.pressure(r.potential()[0], spec.blocks().get(0).y());
            case "flow" -> v.containsKey("flow") ? v.get("flow") : r.flow().length == 0 ? 0 : r.flow()[0];
            case "volts" -> v.containsKey("volts") ? v.get("volts") : r.potential().length == 0 ? 0 : r.potential()[0];
            case "current" -> v.containsKey("current") ? v.get("current") : r.flow().length == 0 ? 0 : r.flow()[0];
            case "running" -> spec.kind() == ElementKind.GENERATOR ? v.getOrDefault("frequency", 0.0) >= 1 ? 1 : 0 : v.getOrDefault("on", v.getOrDefault("drive", 0.0));
            default -> v.getOrDefault(key, 0.0);
        };
        return Double.isFinite(x) ? Math.abs(x) : 0;
    }

    /** Where a value stands between the ends of the scale, 0 to 1. */
    double part(ElementSpec spec, double value) {
        double end = max * (param == null ? 1 : spec.param(param));
        return end > 0 ? Math.pow(Math.clamp(value / end, 0, 1), curve) : 0;
    }

    /** Whether a lamp is lit at this value. */
    boolean lit(double value) {
        return value >= lo && value < hi;
    }

    /** The direction a needle points in, in the frame of its side, at a place on the scale. */
    Vector3d direction(double part) {
        double a = Math.toRadians(from + (until - from) * part), right = Math.sin(a), up = Math.cos(a);
        return switch (side) {
            case SOUTH -> new Vector3d(right, up, 0);
            case NORTH -> new Vector3d(-right, up, 0);
            case EAST -> new Vector3d(0, up, -right);
            case WEST -> new Vector3d(0, up, right);
            case UP -> new Vector3d(right, 0, -up);
            case DOWN -> new Vector3d(right, 0, up);
        };
    }

    /** Where the front of the part's model looks: along the needle, out of the block for lamps and fittings. */
    Vector3d ahead(double part) {
        if (type == Type.FLOAT) return new Vector3d(0, 0, 1);
        return (type == Type.NEEDLE ? direction(part) : new Vector3d(side.dx, side.dy, side.dz)).rotateY(Math.toRadians(yaw));
    }

    /** Where a float hangs at a place on the scale. */
    Vector3d place(double part) {
        return new Vector3d(at).lerp(to, part);
    }

    /** A direction in the block's frame as the world sees it. */
    static Vector3d turned(Orientation o, Vector3dc v) {
        Face x = o.toWorld(Face.EAST), y = o.toWorld(Face.UP), z = o.toWorld(Face.SOUTH);
        return new Vector3d(v.x() * x.dx + v.y() * y.dx + v.z() * z.dx, v.x() * x.dy + v.y() * y.dy + v.z() * z.dy, v.x() * x.dz + v.y() * y.dz + v.z() * z.dz);
    }

    /** A place in model units of a block whose first cell is `at`, in the world. */
    static Vector3d world(BlockPos at, Orientation o, Vector3dc place) {
        // blocks turn about the middle of their first cell
        return turned(o, new Vector3d(place.x() / 32, place.y() / 32 - 0.5, place.z() / 32)).add(at.x() + 0.5, at.y() + 0.5, at.z() + 0.5);
    }
}
