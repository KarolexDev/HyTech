package com.karolex.hytech.grid.world;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.ElementSpec;
import com.karolex.hytech.grid.api.GridQuery;
import com.karolex.hytech.grid.api.Reading;
import com.karolex.hytech.grid.sim.SimEngineFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Every needle, float and lamp of every block shows a value that the engine really gives for it, and stands where that value says. */
class GaugeTest {
    private static final Path ITEMS = Path.of("src/main/resources/Server/Item/Items");

    @Test
    void everyGaugeHasItsReading() throws Exception {
        Map<String, List<DialFace>> all;
        try (java.io.InputStream in = Files.newInputStream(Path.of("src/main/resources/hytech/dials.json"))) {
            all = DialFace.read(in);
        }
        MemoryView view = new MemoryView();
        Map<BlockPos, String> blocks = new HashMap<>();
        int n = 0;
        for (String id : new TreeSet<>(all.keySet())) {
            JsonObject block = JsonParser.parseString(Files.readString(ITEMS.resolve(id + ".json"))).getAsJsonObject().getAsJsonObject("BlockType");
            JsonObject c = block.getAsJsonObject("BlockEntity").getAsJsonObject("Components").entrySet().iterator().next().getValue().getAsJsonObject();
            Map<String, Double> params = new HashMap<>();
            if (c.has("Params")) for (Map.Entry<String, JsonElement> e : c.getAsJsonObject("Params").entrySet()) params.put(e.getKey(), e.getValue().getAsDouble());
            ElementKind kind = ElementKind.fromId(c.get("Kind").getAsString());
            BlockPos at = new BlockPos(20 * n++, 0, 0);
            if (kind.shape == ElementKind.Shape.DEVICE) view.device(kind, at, Orientation.NONE);
            else view.open(kind, at);
            view.params(at, params);
            blocks.put(at, id);
            BlockPos behind = at.offset(com.karolex.hytech.grid.api.Face.NORTH);
            if (kind == ElementKind.INSTRUMENT) view.open(ElementKind.CABLE, behind).params(behind, Map.of("phases", 3.0));
            if (kind == ElementKind.WATER_INSTRUMENT) view.open(ElementKind.PIPE, behind);
        }
        BlockGraph graph = new BlockGraph(view);
        GridCore core = new GridCore("gauges", graph, null, false, m -> { });
        core.start(new SimEngineFactory(), a -> { });
        List<String> bad = new ArrayList<>();
        int gauges = 0;
        try {
            core.update(view.blocks.keySet());
            for (Map.Entry<BlockPos, String> e : blocks.entrySet()) {
                ElementSpec spec = graph.elementAt(e.getKey());
                Reading r = core.query(new GridQuery.Element(spec.id())).get();
                if (Instruments.is(spec.kind())) {
                    ElementSpec behind = graph.elementAt(e.getKey().offset(com.karolex.hytech.grid.api.Face.NORTH));
                    r = Instruments.values(spec, r, graph.links(spec.id()), behind, core.query(new GridQuery.Element(behind.id())).get());
                }
                for (DialFace f : all.get(e.getValue())) {
                    if (f.type() == DialFace.Type.FITTING) continue;
                    gauges++;
                    String needs = switch (f.key()) {
                        case "fill" -> r.values().containsKey("capacity") || spec.kind() == ElementKind.RESERVOIR ? null : "capacity";
                        case "load" -> "power";
                        case "strain" -> "current";
                        case "running" -> spec.kind() == ElementKind.GENERATOR ? "frequency" : r.values().containsKey("on") ? null : "drive";
                        case "burnt", "one" -> null;
                        case "pressure", "flow", "current" -> spec.kind() == ElementKind.GAUGE ? null : f.key();
                        default -> f.key();
                    };
                    if (needs != null && !r.values().containsKey(needs)) bad.add(e.getValue() + ": no \"" + needs + "\" for " + f.type() + " " + f.key() + " among " + new TreeSet<>(r.values().keySet()));
                    if (f.type() != DialFace.Type.NEEDLE) continue;
                    // the place on the scale for a few made-up values, as tools/hytech/dials.py paints the marks
                    double end = f.max() * (f.param() == null ? 1 : spec.param(f.param()));
                    for (double part : new double[]{0, 0.1, 0.5, 1}) {
                        Map<String, Double> made = new HashMap<>(r.values());
                        String key = switch (f.key()) {
                            case "load" -> "power";
                            case "strain" -> "current";
                            default -> f.key();
                        };
                        double unit = f.key().equals("load") ? spec.param("maxPower") : f.key().equals("strain") ? spec.param("maxCurrent") : f.key().equals("fuel") ? made.getOrDefault("maxFuel", 1.0) : 1;
                        made.put(key, part * end * unit);
                        Reading x = new Reading(r.id(), r.kind(), r.time(), r.potential(), r.flow(), made, false);
                        assertEquals(Math.pow(part, f.curve()), f.part(spec, DialFace.value(spec, x, f.key())), 1e-9, e.getValue() + " " + f.key());
                    }
                }
            }
        } finally {
            core.close();
        }
        assertTrue(gauges > 20, gauges + " gauges");
        assertTrue(bad.isEmpty(), String.join("\n", bad));
    }
}
