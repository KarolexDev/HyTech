package com.karolex.hytech.grid.world;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.joml.Vector3d;
import org.joml.Vector3dc;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.ElementSpec;
import com.karolex.hytech.grid.api.GridQuery;
import com.karolex.hytech.grid.api.Ids;
import com.karolex.hytech.grid.api.Reading;

/**
 * What machines sound like: the click of a setting, the hum of generators at the pitch of their speed, and the buzz near
 * high voltage and transformers.
 * <p>
 * Hum and buzz are loops on entities that show nothing, only near players. The client cannot bend a loop that plays, so
 * every semitone is a sound event of its own: a new one fades in on a new entity, then the entity before it goes. An
 * entity takes its sound along when it is removed, or when its chunk or the player goes.
 */
final class MachineSounds {
    static final float INTERVAL = 0.1f;
    /** Pitch steps of a hum, a semitone each; the middle one is the sound as recorded, for one turn per second. */
    static final int STEPS = 25;
    /** Semitones per doubling of the speed: half of what is natural, so that all speeds fit into the two octaves there are. */
    private static final double BEND = 6;
    /** How far (semitones) the pitch may be off before the next step is taken. */
    private static final double SLACK = 0.7;
    /** Slower machines (turns per second) are silent. */
    private static final double SILENT = 0.05;
    /** How long (s) the sound before stays while the next one fades in, and the least time between two steps. */
    static final double OVERLAP = 0.4;
    /** At most so many hums and buzzes per player. */
    static final int HUMS = 6, BUZZES = 3;
    /** From this voltage (V) between two conductors on it buzzes, until it falls below the second one. */
    static final double HIGH = 1000, LOW = 900;
    /** A transformer hums from this AC voltage (V) on. */
    static final double ALIVE = 5;
    private static final double BUZZ_REACH = 14, BUZZ_APART = 3;
    /** Every so many rounds the live parts near the players are looked for and measured; at most so many elements. */
    private static final int SEARCH = 10, MEASURED = 40;
    /** A sound that plays counts as nearer by this much (m), and may be farther away by this much. */
    private static final double STAY = 2;

    /** A hum: its events' id without the step, and how far it is heard (MaxDistance in tools/sounds). */
    enum Hum {
        SMALL(Ids.SFX_HUM_SMALL, 22), MEDIUM(Ids.SFX_HUM_MEDIUM, 32), LARGE(Ids.SFX_HUM_LARGE, 48), ENGINE(Ids.SFX_HUM_ENGINE, 40);

        final String id;
        final double reach;

        Hum(String id, double reach) {
            this.id = id;
            this.reach = reach;
        }

        String event(int step) {
            return String.format("%s_%02d", id, step);
        }
    }

    /** Where something sounds and how far it is heard. */
    record Spot(Vector3dc at, double reach) {
    }

    /** A place on a live part: a point of a line, or a pole or transformer (point 0). */
    private record Place(long element, int point, String event) {
    }

    /** One loop: whose, and which. */
    private record Loop(Object source, String event) {
    }

    private record Emitter(Vector3dc at, String event) implements Displays.Piece {
        @Override
        public Ref<EntityStore> spawn(Store<EntityStore> store) {
            return Displays.sound(store, at, WorldActions.soundIndex(event));
        }
    }

    /** A hum that plays now, and since when (ns). */
    private record Playing(Spot spot, String event, int step, long since) {
    }

    private final WorldGrid grid;
    private final Displays<Loop> loops;
    private final Map<BlockPos, Playing> hums = new HashMap<>();
    private final Map<Loop, Long> leaving = new HashMap<>();
    private final Map<Place, Spot> places = new HashMap<>();
    private final Map<Long, Boolean> live = new HashMap<>();
    private Set<Place> buzzing = Set.of();
    private int round;

    MachineSounds(WorldGrid grid) {
        this.grid = grid;
        loops = new Displays<>(grid);
    }

    /** One step of all sounds, in a task of its own (entities come and go only between ticks). */
    void tick() {
        List<Vector3d> players = new ArrayList<>();
        for (PlayerRef p : grid.world.getPlayerRefs()) players.add(p.getTransform().getPosition());
        if (players.isEmpty() && loops.isEmpty()) return;
        long now = System.nanoTime();
        leaving.entrySet().removeIf(e -> {
            if (now - e.getValue() < 0) return false;
            loops.hide(e.getKey());
            return true;
        });
        hum(players, now);
        if (round++ % SEARCH == 0) search(players);
        buzz(players);
    }

    // ------------------------------------------------------------------ clicks

    /** The sound of a player's hand on a block that now shows `look`. */
    static String click(ElementKind kind, Map<String, Double> params, String look) {
        boolean on = kind.lookParam != null && kind.lookValue(look) > 0.5;
        return switch (kind) {
            case VALVE, SPRING, RESERVOIR, PRESSURE_SOURCE, FLOW_SOURCE -> Ids.SFX_VALVE;
            case BREAKER, RCD -> on ? Ids.SFX_BREAKER_ON : Ids.SFX_BREAKER_OFF;
            case WALL_SWITCH -> params.getOrDefault("button", 0.0) > 0.5 ? on ? Ids.SFX_BUTTON_ON : Ids.SFX_BUTTON_OFF
                    : on ? Ids.SFX_SWITCH_ON : Ids.SFX_SWITCH_OFF;
            case SWITCH, PUMP -> on ? Ids.SFX_SWITCH_ON : Ids.SFX_SWITCH_OFF;
            default -> Ids.SFX_CLICK;
        };
    }

    // ------------------------------------------------------------------ hums

    /** The hum of a machine of `cells` cells, or null if it has none. */
    static Hum hum(ElementKind kind, int cells) {
        return switch (kind) {
            case GENERATOR -> cells <= 4 ? Hum.SMALL : cells <= 24 ? Hum.MEDIUM : Hum.LARGE;
            case WIND_TURBINE, WATER_WHEEL -> Hum.SMALL;
            case COMBUSTION_GENERATOR -> Hum.ENGINE;
            default -> null;
        };
    }

    /** The pitch step for a speed (turns per second); `playing` is the step that plays, or -1. */
    static int step(double speed, int playing) {
        double middle = (STEPS - 1) / 2.0, exact = Math.clamp(middle + BEND * Math.log(speed) / Math.log(2), 0, STEPS - 1);
        return playing >= 0 && Math.abs(exact - playing) <= SLACK ? playing : (int) Math.round(exact);
    }

    private void hum(List<Vector3d> players, long now) {
        Map<BlockPos, Spot> spots = new HashMap<>();
        Map<BlockPos, Hum> kinds = new HashMap<>();
        for (BlockPos at : grid.spin.machines()) {
            BlockView.Info info = grid.graph().info(at);
            Hum hum = info == null ? null : hum(info.kind(), info.cells().size());
            if (hum == null || grid.spin.speed(at) < SILENT || !grid.view.loaded(at)) continue;
            kinds.put(at, hum);
            spots.put(at, new Spot(middle(at, info), hum.reach));
        }
        Set<BlockPos> heard = nearest(players, spots, hums.keySet(), HUMS, 0);
        for (BlockPos at : List.copyOf(hums.keySet())) if (!heard.contains(at)) loops.hide(loop(at, hums.remove(at)));
        for (BlockPos at : heard) {
            Playing p = hums.get(at);
            Hum hum = kinds.get(at);
            int step = step(grid.spin.speed(at), p == null ? -1 : p.step);
            String event = hum.event(step);
            if (p == null || !event.equals(p.event) && now - p.since > OVERLAP * 1e9) {
                if (p != null) leaving.put(loop(at, p), now + (long) (OVERLAP * 1e9));
                hums.put(at, p = new Playing(spots.get(at), event, step, now));
                leaving.remove(loop(at, p));
            }
            show(loop(at, p), p.spot);
        }
    }

    private static Loop loop(BlockPos at, Playing p) {
        return new Loop(at, p.event);
    }

    private void show(Loop loop, Spot spot) {
        loops.show(loop, loop, () -> List.of(new Emitter(spot.at, loop.event)));
    }

    /** The middle of a machine; of a wind turbine, its top. */
    private static Vector3d middle(BlockPos at, BlockView.Info info) {
        Vector3d low = new Vector3d(Double.MAX_VALUE), high = new Vector3d(-Double.MAX_VALUE);
        for (BlockPos c : info.cells()) {
            low.min(new Vector3d(c.x(), c.y(), c.z()));
            high.max(new Vector3d(c.x() + 1, c.y() + 1, c.z() + 1));
        }
        double y = info.kind() == ElementKind.WIND_TURBINE ? high.y - 0.5 : (low.y + high.y) / 2;
        return new Vector3d(at.x() + (low.x + high.x) / 2, at.y() + y, at.z() + (low.z + high.z) / 2);
    }

    // ------------------------------------------------------------------ high voltage

    /** Finds the poles, lines and transformers near the players and asks for their voltages. */
    private void search(List<Vector3d> players) {
        places.clear();
        BlockGraph graph = grid.graph();
        for (BlockGraph.Line l : graph.lines()) {
            ElementSpec e = graph.element(l);
            BlockView.Info a = graph.info(l.a()), b = graph.info(l.b());
            if (e == null || a == null || b == null || !near(players, l)) continue;
            List<LinePath.Point> from = LinePath.insulators(l.a(), a, l.phases()), to = LinePath.insulators(l.b(), b, l.phases());
            List<LinePath.Point> path = LinePath.sagging(from.get(l.phases() / 2), to.get(l.phases() / 2));
            for (int i = 0; i < path.size(); i++) place(players, e, i, new Vector3d(path.get(i).x(), path.get(i).y(), path.get(i).z()));
        }
        Set<BlockPos> sections = new HashSet<>();
        for (Vector3d p : players)
            // a pole's block is its foot, up to 8 below what is heard
            for (int x = section(p.x - BUZZ_REACH); x <= section(p.x + BUZZ_REACH); x++)
                for (int y = section(p.y - 2 * BUZZ_REACH); y <= section(p.y + BUZZ_REACH); y++)
                    for (int z = section(p.z - BUZZ_REACH); z <= section(p.z + BUZZ_REACH); z++) sections.add(new BlockPos(x, y, z));
        for (BlockPos s : sections)
            for (BlockPos at : graph.blocksInSection(s.x(), s.y(), s.z())) {
                BlockView.Info info = graph.info(at);
                if (info == null || info.kind() != ElementKind.POLE && info.kind() != ElementKind.TRANSFORMER || !grid.view.loaded(at)) continue;
                ElementSpec e = graph.elementAt(at);
                Vector3d middle = middle(at, info);
                if (info.kind() == ElementKind.POLE) middle.y = LinePath.insulators(at, info, 1).get(0).y();
                if (e != null) place(players, e, 0, middle);
            }
        Map<Long, Double> distance = new LinkedHashMap<>();
        places.forEach((p, s) -> distance.merge(p.element, players.stream().mapToDouble(q -> q.distance(s.at)).min().orElse(0), Math::min));
        live.keySet().retainAll(distance.keySet());
        distance.entrySet().stream().sorted(Map.Entry.comparingByValue()).limit(MEASURED).map(e -> graph.element(e.getKey())).forEach(this::measure);
    }

    private void place(List<Vector3d> players, ElementSpec e, int point, Vector3d at) {
        double reach = BUZZ_REACH + STAY;
        if (players.stream().anyMatch(p -> p.distanceSquared(at) < reach * reach)) places.put(new Place(e.id(), point, e.kind() == ElementKind.TRANSFORMER ? Ids.SFX_TRANSFORMER : Ids.SFX_HIGH_VOLTAGE), new Spot(at, BUZZ_REACH));
    }

    private void measure(ElementSpec spec) {
        if (spec == null) return;
        grid.core.query(new GridQuery.Element(spec.id())).whenComplete((Reading r, Throwable t) -> grid.run(() -> {
            if (r == null) live.remove(spec.id());
            else live.compute(spec.id(), (id, was) -> spec.kind() == ElementKind.TRANSFORMER ? Readouts.ac(r) && volts(spec, r) >= ALIVE
                    : volts(spec, r) >= (Boolean.TRUE.equals(was) ? LOW : HIGH));
        }));
    }

    private void buzz(List<Vector3d> players) {
        Set<Place> heard = new HashSet<>();
        for (String event : List.of(Ids.SFX_HIGH_VOLTAGE, Ids.SFX_TRANSFORMER)) {
            Map<Place, Spot> spots = new HashMap<>();
            places.forEach((p, s) -> {
                if (p.event.equals(event) && live.getOrDefault(p.element, false)) spots.put(p, s);
            });
            Set<Place> near = nearest(players, spots, buzzing, BUZZES, BUZZ_APART);
            for (Place p : near) show(new Loop(p, event), spots.get(p));
            heard.addAll(near);
        }
        for (Place p : buzzing) if (!heard.contains(p)) loops.hide(new Loop(p, p.event));
        buzzing = heard;
    }

    /** The highest voltage (V, RMS on AC) between two conductors on the same side of an element. */
    static double volts(ElementSpec spec, Reading r) {
        double most = 0;
        int n = Math.min(spec.ports().size(), r.potential().length);
        for (int i = 0; i < n; i++)
            for (int j = 0; j < i; j++) {
                if (side(spec, i) != side(spec, j)) continue;
                double v = Math.hypot(r.potential()[i] - r.potential()[j], im(r, i) - im(r, j));
                if (v > most) most = v;
            }
        return most;
    }

    private static double im(Reading r, int port) {
        return r.potentialIm() != null && port < r.potentialIm().length ? r.potentialIm()[port] : 0;
    }

    /** The sides of a transformer are networks of their own, and the ends of a line differ by its losses; a pole has one side. */
    private static char side(ElementSpec spec, int port) {
        String role = spec.ports().get(port).role();
        return spec.kind() == ElementKind.POLE || role.isEmpty() ? ' ' : role.charAt(0);
    }

    private static int section(double v) {
        return (int) Math.floor(v) >> 5;
    }

    /** Whether a player may be near enough to hear a line: inside the box around it. */
    private static boolean near(List<Vector3d> players, BlockGraph.Line l) {
        double reach = BUZZ_REACH + STAY + 1, sag = BlockGraph.MAX_SPAN * LinePath.SAG;
        return players.stream().anyMatch(p -> p.x > Math.min(l.a().x(), l.b().x()) - reach && p.x < Math.max(l.a().x(), l.b().x()) + reach
                && p.z > Math.min(l.a().z(), l.b().z()) - reach && p.z < Math.max(l.a().z(), l.b().z()) + reach
                && p.y > Math.min(l.a().y(), l.b().y()) - reach - sag && p.y < Math.max(l.a().y(), l.b().y()) + reach + BUZZ_REACH);
    }

    // ------------------------------------------------------------------ choice

    /**
     * What is heard: for every player the nearest `most` of the spots within their reach, those less than `apart` from a
     * nearer one left out. What plays already stays a little longer, so that two spots equally far away do not take turns.
     */
    static <K> Set<K> nearest(List<? extends Vector3dc> players, Map<K, Spot> spots, Set<K> playing, int most, double apart) {
        record Near<K>(K key, Vector3dc at, double distance) {
        }
        Set<K> out = new HashSet<>();
        for (Vector3dc p : players) {
            List<Near<K>> near = new ArrayList<>();
            spots.forEach((k, s) -> {
                double d = p.distance(s.at) - (playing.contains(k) ? STAY : 0);
                if (d < s.reach) near.add(new Near<>(k, s.at, d));
            });
            near.sort(Comparator.comparingDouble(Near::distance));
            List<Vector3dc> taken = new ArrayList<>();
            for (Near<K> n : near) {
                if (taken.size() == most) break;
                if (taken.stream().anyMatch(t -> t.distance(n.at) < apart)) continue;
                taken.add(n.at);
                out.add(n.key);
            }
        }
        return out;
    }
}
