package com.karolex.hydrodynamics.grid.world;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.ParticleUtil;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.karolex.hydrodynamics.grid.api.BlockPos;
import com.karolex.hydrodynamics.grid.api.Domain;
import com.karolex.hydrodynamics.grid.api.ElementSpec;
import com.karolex.hydrodynamics.grid.api.Ids;
import com.karolex.hydrodynamics.grid.api.WorldAction;

/**
 * Shows leaking pipes: particle systems that live a few seconds and are sent again as long as the leak lasts, its chunk
 * is loaded and a player is near. Of many leaks the ones nearest to players are shown, a few per chunk.
 */
final class Leaks {
    /** Seconds between two showings; the particle systems live that long. */
    static final double PERIOD = 4;
    static final int PER_CHUNK = 4, PER_WORLD = 32;
    static final double REACH = 48;

    record Leak(long element, BlockPos at, int level) {
    }

    private final WorldGrid grid;
    private final Map<Long, Leak> leaks = new HashMap<>();
    private double wait;
    private int round;

    Leaks(WorldGrid grid) {
        this.grid = grid;
    }

    void set(WorldAction.Leak l) {
        Leak old = leaks.get(l.element());
        if (l.level() <= 0) {
            leaks.remove(l.element());
            return;
        }
        Leak now = new Leak(l.element(), l.at(), l.level());
        leaks.put(l.element(), now);
        if (!grid.view.loaded(l.at())) return;
        if (old == null || l.level() > old.level()) grid.actions().sound(Ids.SFX_CREAK, l.at());
        if (near(l.at(), players()) < REACH) show(now, grid.world.getEntityStore().getStore());
    }

    int size() {
        return leaks.size();
    }

    void tick(double dt, Store<EntityStore> entities) {
        wait -= dt;
        if (wait > 0 || leaks.isEmpty()) return;
        wait = PERIOD;
        round++;
        leaks.values().removeIf(l -> {
            ElementSpec e = grid.graph().element(l.element());
            return e == null || e.kind().domain != Domain.WATER;
        });
        List<Leak> loaded = new ArrayList<>();
        for (Leak l : leaks.values()) if (grid.view.loaded(l.at())) loaded.add(l);
        for (Leak l : choose(loaded, players())) {
            show(l, entities);
            if (l.level() == 1 && Math.floorMod(round + l.element(), 5) == 0) grid.actions().sound(Ids.SFX_CREAK, l.at());
        }
    }

    private void show(Leak l, Store<EntityStore> entities) {
        String system = switch (l.level()) {
            case 1 -> Ids.LEAK_DRIP;
            case 2 -> Ids.LEAK_SPRAY;
            default -> Ids.LEAK_POUR;
        };
        ParticleUtil.spawnParticleEffect(system, WorldActions.centre(l.at()), entities);
        if (l.level() >= 2) grid.actions().soundOnce(Ids.SFX_LEAK, l.at());
    }

    private List<double[]> players() {
        List<double[]> out = new ArrayList<>();
        for (PlayerRef p : grid.world.getPlayerRefs()) {
            var pos = p.getTransform().getPosition();
            out.add(new double[]{pos.x, pos.y, pos.z});
        }
        return out;
    }

    /** The distance from a block to the nearest player. */
    private static double near(BlockPos p, List<double[]> players) {
        double best = Double.POSITIVE_INFINITY;
        for (double[] q : players)
            best = Math.min(best, Math.sqrt(Math.pow(q[0] - p.x() - 0.5, 2) + Math.pow(q[1] - p.y() - 0.5, 2) + Math.pow(q[2] - p.z() - 0.5, 2)));
        return best;
    }

    /** The leaks to show: near a player, the nearest first, at most {@link #PER_CHUNK} in a chunk and {@link #PER_WORLD} in all. */
    static List<Leak> choose(Collection<Leak> leaks, List<double[]> players) {
        List<Leak> sorted = new ArrayList<>(leaks);
        sorted.removeIf(l -> near(l.at(), players) > REACH);
        sorted.sort(Comparator.comparingDouble((Leak l) -> near(l.at(), players)).thenComparingLong(Leak::element));
        Map<Long, Integer> count = new HashMap<>();
        List<Leak> out = new ArrayList<>();
        for (Leak l : sorted) {
            if (out.size() == PER_WORLD) break;
            if (count.merge(((long) l.at().chunkX() << 32) ^ (l.at().chunkZ() & 0xFFFFFFFFL), 1, Integer::sum) <= PER_CHUNK) out.add(l);
        }
        return out;
    }
}
