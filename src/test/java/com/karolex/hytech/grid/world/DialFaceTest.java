package com.karolex.hytech.grid.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import com.google.gson.JsonParser;
import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.ElementSpec;
import com.karolex.hytech.grid.api.Face;
import com.karolex.hytech.grid.api.Reading;

/** Where needles, lamps, floats and fittings stand for a value. */
class DialFaceTest {
    private static ElementSpec spec(ElementKind kind) {
        return new ElementSpec(1, kind, Map.of(), List.of(new BlockPos(0, 0, 0)), List.of());
    }

    private static DialFace face(String json) {
        return DialFace.of(JsonParser.parseString(json).getAsJsonObject());
    }

    private static Reading reading(ElementKind kind, boolean burnt, Map<String, Double> values) {
        return new Reading(1, kind, 0, new double[0], new double[0], values, burnt);
    }

    private static void near(double x, double y, double z, Vector3d v) {
        assertEquals(0, new Vector3d(x, y, z).distance(v), 1e-9, v.toString());
    }

    @Test
    void aNeedleTurnsClockwiseAsTheReaderSeesIt() {
        String at = "{\"type\":\"NEEDLE\",\"model\":\"m\",\"at\":[0,16,14],\"from\":-90,\"until\":90,\"max\":100,\"side\":\"";
        // who looks at the south side looks north and has the east at the right hand
        DialFace south = face(at + "SOUTH\"}");
        near(-1, 0, 0, south.ahead(0));
        near(0, 1, 0, south.ahead(0.5));
        near(1, 0, 0, south.ahead(1));
        near(1, 0, 0, face(at + "NORTH\"}").ahead(0));
        near(0, 0, -1, face(at + "EAST\"}").ahead(1));
        near(0, 0, 1, face(at + "WEST\"}").ahead(1));
        // at 90 degrees to the east, the south side's dial is the east side's
        near(0, 0, -1, face(at + "SOUTH\",\"yaw\":90}").ahead(1));
    }

    @Test
    void theScaleHasItsEndsAndItsCurve() {
        DialFace f = face("{\"type\":\"NEEDLE\",\"model\":\"m\",\"at\":[0,0,0],\"side\":\"SOUTH\",\"max\":100,\"curve\":0.5}");
        ElementSpec s = spec(ElementKind.GAUGE);
        assertEquals(0, f.part(s, 0));
        assertEquals(0.5, f.part(s, 25), 1e-12);
        assertEquals(1, f.part(s, 4000));
        DialFace own = face("{\"type\":\"NEEDLE\",\"model\":\"m\",\"at\":[0,0,0],\"side\":\"SOUTH\",\"max\":2,\"param\":\"burstHead\"}");
        assertEquals(0.25, own.part(s, 30), 1e-12, "twice the 60 m at the end");
    }

    @Test
    void lampsAndFloats() {
        DialFace lamp = face("{\"type\":\"LAMP\",\"model\":\"m\",\"at\":[0,0,0],\"side\":\"UP\",\"key\":\"load\",\"lo\":0.9,\"hi\":1}");
        assertFalse(lamp.lit(0.89));
        assertTrue(lamp.lit(0.95));
        assertFalse(lamp.lit(1));
        DialFace f = face("{\"type\":\"FLOAT\",\"model\":\"m\",\"at\":[1,2,3],\"to\":[1,12,3],\"side\":\"SOUTH\"}");
        near(1, 7, 3, f.place(0.5));
    }

    @Test
    void valuesOfAReading() {
        ElementSpec b = spec(ElementKind.BATTERY);
        assertEquals(0.4, DialFace.value(b, reading(ElementKind.BATTERY, false, Map.of("soc", 0.4)), "soc"));
        assertEquals(12, DialFace.value(b, reading(ElementKind.BATTERY, false, Map.of("current", -12.0)), "current"), "never negative");
        assertEquals(0, DialFace.value(b, null, "soc"));
        assertEquals(1, DialFace.value(b, reading(ElementKind.BATTERY, true, Map.of()), "burnt"));
        assertEquals(0, DialFace.value(b, reading(ElementKind.BATTERY, false, Map.of("volts", Double.NaN)), "volts"));
    }

    @Test
    void placesTurnWithTheBlock() {
        BlockPos p = new BlockPos(10, 20, 30);
        near(10.5, 20.5, 31, DialFace.world(p, Orientation.NONE, new Vector3d(0, 16, 16)));
        for (int i = 0; i < 4; i++) {
            Orientation o = Orientation.ofIndex(i);
            Face out = o.toWorld(Face.SOUTH);
            near(10.5 + out.dx / 2.0, 20.5, 30.5 + out.dz / 2.0, DialFace.world(p, o, new Vector3d(0, 16, 16)));
        }
    }

    /** The list that the tools wrote: its models exist and its keys mean something. */
    @Test
    void theListIsWhole() throws IOException {
        Map<String, List<DialFace>> all;
        try (InputStream in = Files.newInputStream(Path.of("src/main/resources/hytech/dials.json"))) {
            all = DialFace.read(in);
        }
        assertFalse(all.isEmpty());
        all.forEach((id, faces) -> {
            assertTrue(Files.exists(Path.of("src/main/resources/Server/Item/Items/HyTech", id + ".json")) || Files.exists(Path.of("src/main/resources/Server/Item/Items", id + ".json")), id);
            for (DialFace f : faces) {
                assertTrue(Files.exists(Path.of("src/main/resources/Server/Models/HyTech", f.model() + ".json")), f.model());
                assertTrue(f.max() > 0 && f.lo() < f.hi(), id);
            }
        });
    }
}
