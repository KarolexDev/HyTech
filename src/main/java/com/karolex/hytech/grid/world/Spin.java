package com.karolex.hytech.grid.world;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.joml.Vector3d;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.modules.blockanimation.BlockAnimationModule;
import com.hypixel.hytale.server.core.modules.blockanimation.BlockAnimationSection;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.ElementSpec;
import com.karolex.hytech.grid.api.GridQuery;
import com.karolex.hytech.grid.api.Reading;

/**
 * Turns the machines as fast as they really run, and lets them speed up and slow down over two or three seconds. A
 * running machine stays in one block state, since a new state would start its animation again; it goes to Off only once
 * it stands still. A speed of 1 is one turn per second.
 */
final class Spin {
    static final float INTERVAL = 0.05f;
    /** The shown speed closes this share of the gap in a second (as a rate), and at least so many turns/s every second. */
    private static final double RATE = 1.4, LEAST = 0.25;
    static final double MAX = 4;
    /** A crank has little to swing: it gets going and stops so many times faster. */
    private static final double HAND = 5;
    /** Players farther away see machines at the speed they had. */
    private static final double NEAR = 80;
    /** Every so many rounds a machine's readings are asked for. */
    private static final int ASK = 8;

    private static final class Rotor {
        final ElementKind kind;
        double shown, sent = -1, target;
        boolean on;
        String look;

        Rotor(ElementKind kind) {
            this.kind = kind;
        }
    }

    private final WorldGrid grid;
    private final Map<BlockPos, Rotor> rotors = new HashMap<>();
    /** The next change of each section's list of speeds that the clients take for new. */
    private final Map<BlockPos, Long> sent = new HashMap<>();
    private long last;
    private int round;

    Spin(WorldGrid grid) {
        this.grid = grid;
    }

    static boolean spins(ElementKind k) {
        return switch (k) {
            case GENERATOR, WIND_TURBINE, WATER_WHEEL, HAND_CRANK, COMBUSTION_GENERATOR, PUMP, ELECTRIC_PUMP -> true;
            default -> false;
        };
    }

    boolean idle() {
        return rotors.isEmpty();
    }

    /** The speed (turns per second) at which the machine with its origin at `at` is shown now; 0 if it stands. */
    double speed(BlockPos at) {
        Rotor r = rotors.get(at);
        return r == null ? 0 : r.shown;
    }

    /** The origins of all machines that turn or slow down. */
    Set<BlockPos> machines() {
        return rotors.keySet();
    }

    /** The block state that shows every running speed of a kind. */
    private static String running(ElementKind kind) {
        return kind.looks.contains("Normal") ? "Normal" : "On";
    }

    private static boolean runs(ElementKind kind, String look) {
        return look.equals(running(kind)) || look.equals("Slow") || look.equals("Fast");
    }

    /**
     * A machine should show `look`: returns the look to set now, or null to leave the block as it is because it still
     * slows down (it gets Off later).
     */
    String look(BlockPos at, BlockView.Info info, String look) {
        ElementKind kind = info.kind();
        if (!spins(kind)) return look;
        Rotor r = rotors.get(at);
        if (runs(kind, look)) {
            if (!animated(at, running(kind))) return look;
            if (r == null) {
                rotors.put(at, r = new Rotor(kind));
                // already turning: a world that was loaded again, else it starts from rest
                if (runs(kind, info.look())) r.shown = shown(at);
                send(at, r);
            }
            if (!r.on || !look.equals(r.look)) r.target = guess(look);
            r.on = true;
            r.look = look;
            return running(kind);
        }
        if (r == null) return look;
        // a look the player sets goes into the network at once, so it cannot wait
        if (!look.equals("Off") || kind.lookParam != null || r.shown == 0) {
            stop(at);
            return look;
        }
        r.on = false;
        r.target = 0;
        return null;
    }

    /** A block was read again: a machine that runs already joins in. */
    void seen(BlockPos at) {
        BlockView.Info info = grid.graph().info(at);
        if (info == null || !spins(info.kind()) || rotors.containsKey(at)) return;
        if (runs(info.kind(), info.look())) look(at, info, info.look());
        else if (sent.containsKey(section(at))) speed(at, 0); // the clients may still know the speed of a block that stood here
    }

    /** One step of all machines, in a task of its own. */
    void tick() {
        long now = System.nanoTime();
        double dt = Math.min(0.25, last == 0 ? INTERVAL : (now - last) / 1e9);
        last = now;
        round++;
        List<Vector3d> players = new ArrayList<>();
        for (PlayerRef p : grid.world.getPlayerRefs()) players.add(p.getTransform().getPosition());
        for (Map.Entry<BlockPos, Rotor> e : List.copyOf(rotors.entrySet())) {
            BlockPos at = e.getKey();
            Rotor r = e.getValue();
            BlockView.Info info = grid.graph().info(at);
            if (info == null || info.kind() != r.kind) {
                rotors.remove(at);
                continue;
            }
            if (!grid.view.loaded(at)) continue;
            boolean near = players.stream().anyMatch(p -> p.distanceSquared(at.x() + 0.5, at.y() + 0.5, at.z() + 0.5) < NEAR * NEAR);
            if (near && r.on && Math.floorMod(round + at.hashCode(), ASK) == 0) ask(at, r, info);
            if (near || !r.on) r.shown = near ? approach(r.shown, r.target, r.kind == ElementKind.HAND_CRANK ? HAND * dt : dt) : 0;
            if (!r.on && r.shown == 0) {
                if (grid.actions().setState(at, r.kind, "Off")) grid.core.update(List.of(at));
                stop(at);
            } else if (Math.abs(r.shown - r.sent) > Math.max(0.01, 0.03 * r.sent) || r.shown == r.target && r.sent != r.shown) send(at, r);
        }
    }

    private void ask(BlockPos at, Rotor r, BlockView.Info info) {
        ElementSpec spec = grid.graph().elementAt(at);
        if (spec == null) return;
        int top = 0;
        for (BlockPos c : info.cells()) top = Math.max(top, c.y());
        int height = top + 1;
        grid.core.query(new GridQuery.Element(spec.id())).whenComplete((Reading v, Throwable t) -> grid.run(() -> {
            if (v != null && r.on) r.target = target(spec, v.values(), r.look, height);
        }));
    }

    /** The speed for a look alone, until there is a reading. */
    private static double guess(String look) {
        return switch (look) {
            case "Slow" -> 0.5;
            case "Fast" -> 3;
            default -> 1.5;
        };
    }

    /** The speed (turns per second) a running machine should show; `height` is its number of cells upwards. */
    static double target(ElementSpec spec, Map<String, Double> now, String look, int height) {
        double drive = now.getOrDefault("drive", 0.5);
        double v = switch (spec.kind()) {
            case GENERATOR, COMBUSTION_GENERATOR -> now.containsKey("frequency") ? Math.abs(now.get("frequency")) / 25 : guess(look);
            case WIND_TURBINE -> (0.15 + 0.85 * drive) * (height < 4 ? 2 : 1);
            case WATER_WHEEL -> 0.1 + 0.5 * drive;
            case ELECTRIC_PUMP -> 0.6 + 2.4 * Math.sqrt(Math.min(1, Math.abs(now.getOrDefault("power", 0.0)) / Math.max(1, spec.param("maxPower"))));
            case PUMP -> 2;
            default -> 1;
        };
        return Math.clamp(v, 0.1, MAX);
    }

    /** The shown speed `dt` seconds later. */
    static double approach(double shown, double target, double dt) {
        double step = Math.max((1 - Math.exp(-RATE * dt)) * Math.abs(target - shown), LEAST * dt);
        return Math.abs(target - shown) <= step ? target : shown + Math.signum(target - shown) * step;
    }

    // ------------------------------------------------------------------ the server's animations

    private boolean animated(BlockPos at, String state) {
        BlockType type = grid.view.blockType(at), running = type == null ? null : type.getBlockForState(state);
        return running != null && running.getCustomModelAnimation() != null && BlockAnimationModule.get() != null;
    }

    private double shown(BlockPos at) {
        return BlockAnimationModule.get().getBlockAnimationSpeedOverride(grid.world.getChunkStore(), at.x(), at.y(), at.z()).orElse(0);
    }

    /** The speed the server tells new clients for a block, -1 if it has none (for the self test). */
    double told(BlockPos at) {
        return BlockAnimationModule.get().getBlockAnimationSpeedOverride(grid.world.getChunkStore(), at.x(), at.y(), at.z()).orElse(-1);
    }

    /** How often the speeds near a block have changed (for the self test). */
    long changes(BlockPos at) {
        BlockAnimationSection list = list(at);
        return list == null ? -1 : list.getRevision();
    }

    private void send(BlockPos at, Rotor r) {
        // speed 0 would freeze it: a machine that starts creeps at first
        if (speed(at, Math.max(0.02, r.shown))) r.sent = r.shown;
    }

    /**
     * Sets the speed at which the clients show a block. The server forgets its list of a section when a block goes that was
     * the last on it, without a word to the clients: they keep the old speed for whatever stands there next, and a new list
     * counts its changes from 0 again, which looks out of date to them. So a speed is set to 0, never cleared, and a new list
     * goes on counting where the last one ended.
     */
    private boolean speed(BlockPos at, double v) {
        BlockAnimationModule module = BlockAnimationModule.get();
        if (module == null || !module.setBlockAnimationSpeed(grid.world.getChunkStore(), at.x(), at.y(), at.z(), (float) v)) return false;
        BlockAnimationSection list = list(at);
        if (list == null) return true;
        long last = sent.getOrDefault(section(at), 0L);
        int i = ChunkUtil.indexBlock(at.x(), at.y(), at.z());
        while (list.getRevision() < last) {
            list.setSpeed(i, (float) v + 1);
            list.setSpeed(i, (float) v);
        }
        sent.put(section(at), list.getRevision() + 1);
        return true;
    }

    private BlockAnimationSection list(BlockPos at) {
        Ref<ChunkStore> section = grid.view.section(at.x(), at.y(), at.z());
        return section == null ? null : section.getStore().getComponent(section, BlockAnimationSection.getComponentType());
    }

    private static BlockPos section(BlockPos at) {
        return new BlockPos(at.x() >> 5, at.y() >> 5, at.z() >> 5);
    }

    private void stop(BlockPos at) {
        rotors.remove(at);
        speed(at, 0);
    }
}
