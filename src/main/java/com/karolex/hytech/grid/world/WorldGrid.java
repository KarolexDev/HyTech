package com.karolex.hytech.grid.world;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.universe.world.World;
import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.ElementSpec;
import com.karolex.hytech.grid.api.Face;
import com.karolex.hytech.grid.api.Ids;
import com.karolex.hytech.grid.api.GridEngineFactory;
import com.karolex.hytech.grid.api.WorldAction;

/**
 * The networks of one running world: its block graph and engine ({@link GridCore}), the blocks
 * waiting to be re-read, the players' multimeters and the engine's actions. Everything but
 * {@link #accept} runs on the world thread.
 * <p>
 * Block events only mark positions; one task per batch re-reads them later in the same tick, after
 * placement has settled the connected-block shapes of the block and its neighbours.
 */
final class WorldGrid {
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    final World world;
    final WorldBlocks view;
    final GridCore core;
    final Multimeters meters = new Multimeters(this);
    final Surroundings surroundings = new Surroundings(this);
    final LineVisuals lines = new LineVisuals(this);
    final Leaks leaks = new Leaks(this);
    final Shapes shapes = new Shapes(this);
    final Embedding embedding = new Embedding(this);
    final Spin spin = new Spin(this);
    final Dials dials = new Dials(this);
    final Instruments instruments = new Instruments(this);
    final MachineSounds sounds = new MachineSounds(this);
    /** Blocks a player steps through whose looks went up last time (see {@link Dispatch#step}). */
    final Map<BlockPos, Boolean> cycles = new HashMap<>();
    /** The pressed push buttons and when they spring back (ns). */
    private final Map<BlockPos, Long> pressed = new HashMap<>();
    private static final long PRESS = 1_000_000_000L;
    /** The pole where each player's next line starts. */
    final Map<UUID, BlockPos> lineStarts = new HashMap<>();
    /** The open oscilloscope screens. */
    final Map<UUID, ScopePage> scopes = new HashMap<>();
    /** The open machine windows, and the machines that are just taking fuel (see {@link Supplies.Desk}). */
    final Map<UUID, MachinePage> machines = new HashMap<>();
    final Set<Long> busy = ConcurrentHashMap.newKeySet();
    private final WorldActions actions;
    private final Map<BlockPos, Boolean> dirty = new LinkedHashMap<>();
    private boolean scheduled;
    private boolean resend;
    private byte[] savedGraph;

    WorldGrid(World world, HyTechGridResource saved) {
        this.world = world;
        this.view = new WorldBlocks(world);
        BlockGraph graph = null;
        if (saved.graph != null) {
            try {
                graph = BlockGraph.read(saved.graph, view);
            } catch (IOException | RuntimeException e) {
                LOGGER.atWarning().log("Saved networks of %s are unreadable (%s); rebuilding them as chunks load", world.getName(), e);
            }
        }
        boolean restored = graph != null;
        if (graph == null) graph = new BlockGraph(view);
        this.core = new GridCore(world.getName(), graph, restored ? saved.engine : null, restored && saved.synced,
                message -> LOGGER.atWarning().log("%s", message));
        this.actions = new WorldActions(this);
        this.savedGraph = restored ? saved.graph : null;
    }

    BlockGraph graph() {
        return core.graph();
    }

    WorldActions actions() {
        return actions;
    }

    void start(GridEngineFactory engines) {
        core.start(engines, this::accept);
    }

    /** An action from the engine (engine thread): run it on the world thread. */
    void accept(WorldAction action) {
        run(() -> actions.perform(action));
    }

    /** Runs a task on the world thread; dropped when the world no longer takes tasks. */
    boolean run(Runnable task) {
        try {
            world.execute(() -> {
                try {
                    task.run();
                } catch (Throwable t) {
                    LOGGER.atWarning().withCause(t).log("Network task in %s failed", world.getName());
                }
            });
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** A block of ours changed at `pos` (and its neighbours' connections may have too). */
    void mark(BlockPos pos, boolean neighbours) {
        dirty.merge(pos, neighbours, Boolean::logicalOr);
        schedule();
    }

    /** A chunk section came in: re-read what the graph knows there, and let the engine resend its looks. */
    void sectionLoaded(int sx, int sy, int sz) {
        List<BlockPos> known = graph().blocksInSection(sx, sy, sz);
        if (known.isEmpty()) return;
        for (BlockPos p : known) dirty.merge(p, true, Boolean::logicalOr);
        resend = true;
        schedule();
    }

    /** Re-read every known block (on start: anything may have changed since the save). */
    void markAll() {
        for (BlockPos p : new ArrayList<>(graph().blocks())) dirty.merge(p, false, Boolean::logicalOr);
        resend = true;
        schedule();
    }

    private void schedule() {
        if (scheduled) return;
        scheduled = run(this::flush);
    }

    /** Re-reads the marked blocks: one change for the whole batch. */
    void flush() {
        scheduled = false;
        embedding.settle();
        if (dirty.isEmpty() && !resend) return;
        Set<BlockPos> todo = new LinkedHashSet<>();
        for (Map.Entry<BlockPos, Boolean> e : dirty.entrySet()) {
            todo.add(e.getKey());
            if (e.getValue()) for (Face f : Face.values()) todo.add(e.getKey().offset(f));
        }
        dirty.clear();
        try {
            core.update(todo);
            shapes.fix(todo);
            for (BlockPos p : todo) {
                spin.seen(p);
                instruments.seen(p);
                press(p);
                if (!graph().contains(p)) cycles.remove(p);
            }
        } catch (RuntimeException e) {
            LOGGER.atWarning().withCause(e).log("Updating the networks of %s failed", world.getName());
        }
        showLines();
        if (resend) {
            resend = false;
            core.resendLooks();
        }
    }

    /** A push button that is pressed springs back after a second. */
    void press(BlockPos p) {
        BlockView.Info info = graph().info(p);
        if (info != null && info.kind() == ElementKind.WALL_SWITCH && info.params().getOrDefault("button", 0.0) > 0.5 && info.look().equals("On"))
            pressed.putIfAbsent(p, System.nanoTime() + PRESS);
    }

    /** Four times a second: buttons spring back, wires inside blocks are looked after. */
    void quick() {
        if (!pressed.isEmpty() || !embedding.idle() || !instruments.idle())
            run(() -> {
                release();
                instruments.count();
                embedding.tick();
            });
    }

    private void release() {
        long now = System.nanoTime();
        for (Map.Entry<BlockPos, Long> e : List.copyOf(pressed.entrySet())) {
            BlockPos p = e.getKey();
            if (now - e.getValue() < 0 || !view.loaded(p)) continue;
            pressed.remove(p);
            BlockView.Info info = view.at(p);
            if (info == null || info.kind() != ElementKind.WALL_SWITCH || !actions.setState(p, info.kind(), "Off")) continue;
            core.update(List.of(p));
            actions.sound(MachineSounds.click(info.kind(), info.params(), "Off"), p);
        }
    }

    /** Draws the lines anew where they changed, in a task of its own (entities come and go only between ticks). */
    void showLines() {
        if (!lines.idle()) run(lines::refresh);
    }

    /** Opens the screen of the oscilloscope at `pos` for a player; in a task of its own. */
    void openScope(Ref<EntityStore> who, PlayerRef player, BlockPos pos) {
        Store<EntityStore> store = world.getEntityStore().getStore();
        Player p = who.isValid() ? store.getComponent(who, Player.getComponentType()) : null;
        if (p == null) return;
        ScopePage page = new ScopePage(this, player, pos);
        // opening it dismisses the page before, which takes itself off the list
        p.getPageManager().openCustomPage(who, store, page);
        scopes.put(player.getUuid(), page);
        page.poll();
    }

    /** Opens the window of the machine at `pos` for a player; in a task of its own. */
    void openMachine(Ref<EntityStore> who, PlayerRef player, BlockPos pos, ElementKind kind) {
        Store<EntityStore> store = world.getEntityStore().getStore();
        Player p = who.isValid() ? store.getComponent(who, Player.getComponentType()) : null;
        ElementSpec spec = graph().elementAt(pos);
        if (p == null || spec == null || spec.kind() != kind) return;
        MachinePage page = new MachinePage(this, player, pos, kind);
        p.getPageManager().openCustomPage(who, store, page);
        machines.put(player.getUuid(), page);
        page.poll();
    }

    void pollMachines() {
        for (Map.Entry<UUID, MachinePage> e : List.copyOf(machines.entrySet())) if (!e.getValue().poll()) machines.remove(e.getKey(), e.getValue());
    }

    /** Writes what to save into the resource; off the world thread it keeps the last graph it wrote. */
    void store(HyTechGridResource r) {
        store(r, world.isInThread());
    }

    private void store(HyTechGridResource r, boolean fresh) {
        if (fresh) {
            try {
                savedGraph = graph().write();
            } catch (RuntimeException e) {
                LOGGER.atWarning().withCause(e).log("Writing the networks of %s failed", world.getName());
            }
        }
        GridCore.Saved s = core.saved();
        r.graph = savedGraph;
        r.engine = s.snapshot();
        r.synced = s.synced() && savedGraph != null;
    }

    /** Stops the engine and leaves the final state in the resource. */
    void close(HyTechGridResource r) {
        flush();
        core.close();
        store(r, true);
    }
}
