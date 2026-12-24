package com.karolex.hydrodynamics.grid.world;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.joml.Vector3d;

import com.hypixel.hytale.builtin.weather.resources.WeatherResource;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.asset.type.fluid.Fluid;
import com.hypixel.hytale.server.core.asset.type.weather.config.Weather;
import com.hypixel.hytale.server.core.modules.time.WorldTimeResource;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.chunk.section.ChunkLightData;
import com.hypixel.hytale.server.core.universe.world.chunk.section.EnvironmentSection;
import com.hypixel.hytale.server.core.universe.world.chunk.section.FluidSection;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.karolex.hydrodynamics.grid.api.BlockPos;
import com.karolex.hydrodynamics.grid.api.ElementKind;
import com.karolex.hydrodynamics.grid.api.ElementSpec;
import com.karolex.hydrodynamics.grid.api.Face;
import com.karolex.hydrodynamics.grid.api.GridEdit;

/**
 * What the world does to the networks: every {@link #INTERVAL} seconds it measures the light on solar
 * panels, the wind at wind turbines, the water at water wheels and the heat at thermal generators, and
 * sends each as the element's `drive` (0..1). Also lets running Tesla coils strike. In unloaded chunks a
 * device keeps its last surroundings, but sun and weather go on.
 */
final class Surroundings {
    static final float INTERVAL = 2;
    /** Lamps count this much of sunlight on a panel, so that a lamp cannot feed the panel that feeds it. */
    static final double LAMP_SHARE = 0.4;
    /** How far a running Tesla coil strikes (blocks). */
    static final double TESLA_REACH = 5;
    private static final double RESEND = 0.005;
    /** Every so many rounds each drive is sent again, changed or not (a rebuilt element starts at 0). */
    private static final int REFRESH = 5;

    /** What does not change with the time of day: open sky and lamp light at the block, or a finished drive. */
    private record Seen(double sky, double lamp, double fixed, double weather) {
    }

    private final WorldGrid grid;
    private final Map<Long, Seen> seen = new HashMap<>();
    private final Map<Long, Double> sent = new HashMap<>();
    private double clock;
    private int round;

    Surroundings(WorldGrid grid) {
        this.grid = grid;
    }

    static boolean driven(ElementKind k) {
        return switch (k) {
            case SOLAR_PANEL, WIND_TURBINE, WATER_WHEEL, THERMAL_GENERATOR -> true;
            default -> false;
        };
    }

    void tick(float dt, Store<EntityStore> entities) {
        clock += dt;
        boolean refresh = ++round % REFRESH == 0;
        WorldTimeResource time = entities.getResource(WorldTimeResource.getResourceType());
        double sun = time == null ? 1 : time.getSunlightFactor();
        List<ElementSpec> elements = grid.graph().elements();
        for (ElementSpec e : elements) {
            if (e.kind() == ElementKind.TESLA_COIL) {
                strike(e, entities);
                continue;
            }
            if (!driven(e.kind())) continue;
            double drive = drive(e, sun, entities);
            Double last = sent.get(e.id());
            if (!refresh && last != null && Math.abs(last - drive) < RESEND) continue;
            sent.put(e.id(), drive);
            grid.core.submit(new GridEdit.SetParam(e.id(), "drive", drive));
        }
        if (refresh) {
            sent.keySet().removeIf(id -> grid.graph().element(id) == null);
            seen.keySet().removeIf(id -> grid.graph().element(id) == null);
        }
    }

    private double drive(ElementSpec e, double sun, Store<EntityStore> entities) {
        BlockPos origin = e.blocks().get(0);
        BlockView.Info info = grid.view.at(origin);
        if (info != null && info.kind() == e.kind()) {
            Seen now = switch (e.kind()) {
                case SOLAR_PANEL -> light(origin, info.cells(), entities);
                case WIND_TURBINE -> wind(origin, info.cells(), entities);
                case WATER_WHEEL -> new Seen(0, 0, wheel(origin, info.cells()), 0);
                default -> new Seen(0, 0, heat(origin, info.cells()), 0);
            };
            if (now != null) seen.put(e.id(), now);
        }
        Seen s = seen.get(e.id());
        if (s == null) return sent.getOrDefault(e.id(), e.params().getOrDefault("drive", 0.0));
        return switch (e.kind()) {
            case SOLAR_PANEL -> solar(s.sky, s.lamp, sun, s.weather);
            case WIND_TURBINE -> wind(s.sky, origin.y() + s.fixed, s.weather, clock, origin.x(), origin.z());
            default -> s.fixed;
        };
    }

    // ------------------------------------------------------------------ rules (no world needed)

    /** Light level (0..1) on a panel: sky light times the sun, dimmed by the weather, or the lamps around it. */
    static double solar(double sky, double lamp, double sun, double storm) {
        return Math.clamp(Math.max(sky * sun * (1 - 0.5 * storm), LAMP_SHARE * lamp), 0, 1);
    }

    /** Wind (0..1): more with height and storm, none indoors; it swells and falls over minutes, everywhere a little differently. */
    static double wind(double sky, double y, double storm, double t, int x, int z) {
        double height = Math.clamp((y - 90) / 110, 0, 1);
        double place = (x * 0.013 + z * 0.017);
        double gust = 0.5 * Math.sin(t / 47 + place) + 0.3 * Math.sin(t / 19 + 2 * place) + 0.2 * Math.sin(t / 7.3 + 5 * place);
        double w = 0.3 + 0.4 * height + 0.35 * storm + 0.15 * gust;
        return Math.clamp(w, 0, 1) * Math.clamp(sky, 0, 1);
    }

    /** Dimming and wind of a weather, by its id: 0 fair .. 1 storm. */
    static double storm(String weather) {
        if (weather == null) return 0;
        String w = weather.toLowerCase(Locale.ROOT);
        if (w.contains("storm") || w.contains("blizzard")) return 1;
        if (w.contains("rain") || w.contains("snow")) return 0.6;
        if (w.contains("wind")) return 0.5;
        if (w.contains("cloud") || w.contains("fog")) return 0.3;
        return 0;
    }

    // ------------------------------------------------------------------ measuring

    private Seen light(BlockPos origin, List<BlockPos> cells, Store<EntityStore> entities) {
        double sky = 0, lamp = 0;
        int n = 0;
        for (BlockPos c : cells) {
            if (cells.contains(c.offset(Face.UP))) continue;
            BlockPos p = add(origin, c).offset(Face.UP);
            ChunkLightData light = light(p);
            if (light == null) continue;
            sky += light.getSkyLight(p.x() & 31, p.y() & 31, p.z() & 31) / 15.0;
            lamp += light.getBlockLightIntensity(p.x() & 31, p.y() & 31, p.z() & 31) / 15.0;
            n++;
        }
        return n == 0 ? null : new Seen(sky / n, lamp / n, 0, storm(origin, entities));
    }

    private Seen wind(BlockPos origin, List<BlockPos> cells, Store<EntityStore> entities) {
        int top = 0;
        for (BlockPos c : cells) top = Math.max(top, c.y());
        BlockPos hub = new BlockPos(origin.x(), origin.y() + top, origin.z());
        double sky = 0;
        int n = 0;
        // open sky around the hub: the cells beside it and above it
        for (Face f : Face.values()) {
            if (f == Face.DOWN) continue;
            BlockPos p = hub.offset(f);
            ChunkLightData light = light(p);
            if (light == null) continue;
            sky += light.getSkyLight(p.x() & 31, p.y() & 31, p.z() & 31) / 15.0;
            n++;
        }
        return n == 0 ? null : new Seen(sky / n, 0, top, storm(origin, entities));
    }

    /** The light at `p`: with the neighbouring sections' lamps once those are loaded, null while not calculated. */
    private ChunkLightData light(BlockPos p) {
        Ref<ChunkStore> s = grid.view.section(p.x(), p.y(), p.z());
        BlockSection b = s == null ? null : grid.view.blocks(s);
        if (b == null) return null;
        return b.hasGlobalLight() ? b.getGlobalLight() : b.hasLocalLight() ? b.getLocalLight() : null;
    }

    private double storm(BlockPos p, Store<EntityStore> entities) {
        WeatherResource weather = entities.getResource(WeatherResource.getResourceType());
        Ref<ChunkStore> s = grid.view.section(p.x(), p.y(), p.z());
        if (weather == null || s == null) return 0;
        EnvironmentSection env = grid.world.getChunkStore().getStore().getComponent(s, EnvironmentSection.getComponentType());
        if (env == null) return 0;
        Weather w = Weather.getAssetMap().getAsset(weather.getEffectiveWeatherIndex(env.get(p.x(), p.y(), p.z())));
        return w == null ? 0 : storm(w.getId());
    }

    /** Water in and right around the wheel's lower half: flowing water counts four times as much as still water. */
    private double wheel(BlockPos origin, List<BlockPos> cells) {
        int top = 0;
        for (BlockPos c : cells) top = Math.max(top, c.y());
        double sum = 0;
        for (BlockPos p : around(origin, cells)) {
            if (p.y() - origin.y() > top / 2) continue;
            Fluid f = fluid(p);
            if (f == null || !f.getId().startsWith("Water")) continue;
            sum += f.getId().endsWith("Source") ? 0.05 : 0.2;
        }
        return Math.min(1, sum);
    }

    /** Lava and fire touching the generator; water beside it cools the other plate and helps. */
    private double heat(BlockPos origin, List<BlockPos> cells) {
        double hot = 0, cold = 0;
        for (BlockPos p : around(origin, cells)) {
            Fluid f = fluid(p);
            String id = f == null ? "" : f.getId();
            if (id.startsWith("Lava")) hot += 0.4;
            else if (id.startsWith("Fire")) hot += 0.25;
            else if (id.startsWith("Water")) cold += 0.1;
            else {
                BlockType b = grid.view.blockType(p);
                String block = b == null ? "" : b.getId();
                if (block.contains("Campfire") || block.contains("Brazier") || block.contains("Furnace") && block.contains("Processing")) hot += 0.25;
            }
        }
        return hot == 0 ? 0 : Math.min(1, hot + Math.min(0.3, cold));
    }

    private Fluid fluid(BlockPos p) {
        Ref<ChunkStore> s = grid.view.section(p.x(), p.y(), p.z());
        if (s == null) return null;
        FluidSection f = grid.world.getChunkStore().getStore().getComponent(s, FluidSection.getComponentType());
        if (f == null || f.getFluidId(p.x(), p.y(), p.z()) == Fluid.EMPTY_ID) return null;
        return f.getFluid(p.x(), p.y(), p.z());
    }

    /** The cells of a block and every cell that touches one. */
    private static Iterable<BlockPos> around(BlockPos origin, List<BlockPos> cells) {
        java.util.Set<BlockPos> out = new java.util.LinkedHashSet<>();
        for (BlockPos c : cells) {
            BlockPos p = add(origin, c);
            out.add(p);
            for (Face f : Face.values()) out.add(p.offset(f));
        }
        return out;
    }

    static BlockPos add(BlockPos a, BlockPos b) {
        return new BlockPos(a.x() + b.x(), a.y() + b.y(), a.z() + b.z());
    }

    // ------------------------------------------------------------------ Tesla coils

    private void strike(ElementSpec e, Store<EntityStore> entities) {
        BlockPos origin = e.blocks().get(0);
        BlockView.Info info = grid.view.at(origin);
        if (info == null || info.kind() != ElementKind.TESLA_COIL || !"On".equals(info.look())) return;
        int top = 0;
        for (BlockPos c : info.cells()) top = Math.max(top, c.y());
        grid.actions().strike(new Vector3d(origin.x() + 0.5, origin.y() + top + 0.5, origin.z() + 0.5), TESLA_REACH, entities);
    }
}
