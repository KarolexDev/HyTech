package com.karolex.hydrodynamics.grid.world;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.joml.Vector3i;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.math.vector.Vector3iUtil;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.modules.time.WorldTimeResource;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.RotationTuple;
import com.hypixel.hytale.server.core.universe.world.SetBlockSettings;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.BlockOperations;
import com.hypixel.hytale.server.core.universe.world.chunk.WorldChunk;
import com.hypixel.hytale.server.core.universe.world.chunk.section.ChunkSection;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.connectedblocks.ConnectedBlocksUtil;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkGrid;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import com.hypixel.hytale.server.core.universe.world.storage.GetChunkFlags;
import com.hypixel.hytale.server.core.util.FillerBlockUtil;
import com.karolex.hydrodynamics.grid.api.BlockPos;
import com.karolex.hydrodynamics.grid.api.ElementKind;
import com.karolex.hydrodynamics.grid.api.ElementSpec;
import com.karolex.hydrodynamics.grid.api.Face;
import com.karolex.hydrodynamics.grid.api.EngineStats;
import com.karolex.hydrodynamics.grid.api.GridEdit;
import com.karolex.hydrodynamics.grid.api.GridQuery;
import com.karolex.hydrodynamics.grid.api.Ids;
import com.karolex.hydrodynamics.grid.api.Link;
import com.karolex.hydrodynamics.grid.api.Reading;

/**
 * {@code /hydro selftest <mode>}: builds small networks in the air at {@link #ORIGIN} the way a
 * player places and breaks blocks (set the block, then update the connected shapes around it), and
 * after each step checks that the block graph holds exactly the expected elements and links, that
 * the engine holds the same elements, and a few readings. Modes:
 * <ul>
 * <li>run: build, check, change, break, and remove everything again;</li>
 * <li>build: build and check, and leave it standing (to check it again after a restart);</li>
 * <li>blocks: place every block of the mod once, check its element, its cells and all its looks, and
 * remove it; then a few small circuits (lamp light, colours, mixed pipes, long machines, the wrench);</li>
 * <li>verify: check what build left;</li>
 * <li>clear: remove it.</li>
 * </ul>
 * It refuses to build where anything stands, and removes only our blocks.
 */
final class SelfTest {
    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();
    /** Every test block lies in one chunk section: x 7..13, y 200..202, z 8..16. */
    static final BlockPos ORIGIN = new BlockPos(8, 200, 8);
    /** Time for block entities, connected shapes and the graph's flush to follow a change. */
    private static final long SETTLE_MS = 500;

    // the layout, relative to ORIGIN
    private static final BlockPos SPRING = p(-1, 0, 0), VALVE = p(2, 0, 0);
    private static final List<BlockPos> PIPE_A = List.of(p(0, 0, 0), p(1, 0, 0)), PIPE_B = List.of(p(3, 0, 0));
    private static final List<BlockPos> TANK = List.of(p(4, 0, 0), p(5, 0, 0), p(4, 1, 0), p(5, 1, 0));
    private static final List<BlockPos> COLUMN = List.of(p(0, 0, 3), p(0, 1, 3), p(0, 2, 3));
    private static final BlockPos BATTERY = p(0, 0, 6), RESISTOR = p(2, 0, 6);
    private static final List<BlockPos> WIRE_A = List.of(p(1, 0, 6));
    private static final List<BlockPos> WIRE_B = List.of(p(3, 0, 6), p(3, 0, 7), p(3, 0, 8), p(2, 0, 8), p(1, 0, 8),
            p(0, 0, 8), p(-1, 0, 8), p(-1, 0, 7), p(-1, 0, 6));
    /** The area that must be empty before building (the layout and one block around it). */
    private static final int[] FREE = {-2, 6, -1, 3, -1, 9};

    private record Expect(ElementKind kind, List<BlockPos> blocks) {
    }

    private record Outcome(List<String> fails, List<String> notes) {
        static final Outcome OK = new Outcome(List.of(), List.of());

        static Outcome fail(String s) {
            return new Outcome(List.of(s), List.of());
        }

        static Outcome note(String s) {
            return new Outcome(List.of(), List.of(s));
        }

        Outcome plus(Outcome o) {
            List<String> f = new ArrayList<>(fails), n = new ArrayList<>(notes);
            f.addAll(o.fails);
            n.addAll(o.notes);
            return new Outcome(f, n);
        }
    }

    private final World world;
    private final WorldGrid grid;
    private final Consumer<String> out;
    private CompletableFuture<Void> chain;
    private int passed, failed, before = -1;
    /** The test chunk's column and section while the test holds them in memory (world thread). */
    private WorldChunk heldColumn;
    private ChunkSection heldSection;

    private SelfTest(World world, WorldGrid grid, Consumer<String> out) {
        this.world = world;
        this.grid = grid;
        this.out = out;
    }

    /** Starts a self-test on `world`; `out` receives the report lines (from any thread). */
    static void start(World world, String mode, Consumer<String> out) {
        WorldGrid grid = GridWorld.grid(world);
        if (grid == null) {
            out.accept("selftest: no networks in " + world.getName());
            return;
        }
        SelfTest t = new SelfTest(world, grid, line -> {
            LOGGER.atInfo().log("[selftest] %s", line);
            out.accept(line);
        });
        t.out.accept("selftest " + mode + " in " + world.getName() + " at " + ORIGIN.x() + " " + ORIGIN.y() + " " + ORIGIN.z());
        // load the test chunk and hold it: without a player near, the server unloads it within seconds
        t.chain = t.load();
        switch (mode.toLowerCase(Locale.ROOT)) {
            case "run" -> t.run();
            case "build" -> t.build();
            case "blocks" -> t.blocks();
            case "verify" -> t.verify();
            case "clear" -> t.clear();
            default -> {
                t.out.accept("selftest: unknown mode " + mode + " (run, blocks, build, verify, clear)");
                return;
            }
        }
        t.chain.whenComplete((v, e) -> {
            t.onWorld(() -> {
                t.release();
                return null;
            });
            if (e != null) t.out.accept("selftest stopped: " + rootMessage(e));
            t.out.accept("selftest " + mode + " done: " + t.passed + " passed, " + t.failed + " failed");
        });
    }

    // ------------------------------------------------------------------ the scenarios

    private void run() {
        precheck();
        step("pipe chain: two pipes form one element", () -> place(Ids.PIPE, PIPE_A),
                () -> expect(List.of(new Expect(ElementKind.PIPE, PIPE_A)), 0));
        step("water line: spring, valve, pipe and a 2x2 tank join the chain", this::placeWater,
                () -> expect(water(), 4));
        step("water flows into the tank", () -> { }, 2000,
                () -> range(TANK.get(0), "volume", 20, 1e9, "tank"));
        step("closing the valve stops the flow", () -> look(VALVE, ElementKind.VALVE, "Closed"),
                () -> param(VALVE, "open", 0).thenCompose(o -> change(TANK.get(0), "volume", 1500, -0.5, 0.5, "tank").thenApply(o::plus)));
        step("opening the valve starts it again", () -> look(VALVE, ElementKind.VALVE, "Open"),
                () -> param(VALVE, "open", 1).thenCompose(o -> change(TANK.get(0), "volume", 1000, 10, 1e9, "tank").thenApply(o::plus)));
        step("breaking a pipe splits the chain and stops the flow", () -> remove(List.of(PIPE_A.get(1))),
                () -> expect(List.of(new Expect(ElementKind.SPRING, List.of(SPRING)), new Expect(ElementKind.PIPE, List.of(PIPE_A.get(0))),
                        new Expect(ElementKind.VALVE, List.of(VALVE)), new Expect(ElementKind.PIPE, PIPE_B),
                        new Expect(ElementKind.TANK, TANK)), 3)
                        .thenCompose(o -> change(TANK.get(0), "volume", 1500, -0.5, 0.5, "tank").thenApply(o::plus)));
        step("placing it again joins the chain", () -> place(Ids.PIPE, List.of(PIPE_A.get(1))),
                () -> expect(water(), 4).thenCompose(o -> change(TANK.get(0), "volume", 1000, 10, 1e9, "tank").thenApply(o::plus)));
        step("the network runs on while its chunk is unloaded", this::release, () -> unloaded()
                .thenCompose(o -> onWorld(() -> grid.graph().blockCount()).thenCompose(n -> change(TANK.get(0), "volume", 1000, 10, 1e9, "tank (chunk unloaded)")
                        .thenCompose(c -> onWorld(() -> grid.graph().blockCount() == n ? o.plus(c)
                                : o.plus(c).plus(Outcome.fail("the graph lost blocks while the chunk was away: " + n + " -> " + grid.graph().blockCount())))))));
        chain = chain.thenCompose(v -> load());
        step("loading the chunk again keeps the networks", () -> { }, () -> expect(water(), 4));
        step("breaking a tank block shrinks the tank", () -> remove(List.of(TANK.get(3))),
                () -> expect(replace(water(), ElementKind.TANK, TANK.subList(0, 3)), 4));
        step("placing it again", () -> place(Ids.TANK, List.of(TANK.get(3))), () -> expect(water(), 4));
        step("rising pipe: a vertical run is a column", () -> place(Ids.PIPE, COLUMN),
                () -> expect(concat(water(), column()), 4));
        step("electric loop: battery, wire, resistor, wire back", this::placeElectric,
                () -> expect(concat(water(), column(), electric()), 8)
                        .thenCompose(o -> range(RESISTOR, "current", 1.15, 1.35, "resistor R10").thenApply(o::plus)));
        step("resistor set to 100 Ohm", () -> look(RESISTOR, ElementKind.RESISTOR, "R100"),
                () -> param(RESISTOR, "ohms", 100).thenCompose(o -> range(RESISTOR, "current", 0.11, 0.14, "resistor R100").thenApply(o::plus)));
        step("breaking the resistor opens the loop", () -> remove(List.of(RESISTOR)),
                () -> expect(concat(water(), column(), List.of(new Expect(ElementKind.BATTERY, List.of(BATTERY)),
                        new Expect(ElementKind.WIRE, WIRE_A), new Expect(ElementKind.WIRE, WIRE_B))), 6)
                        .thenCompose(o -> range(WIRE_A.get(0), "current", -1e-3, 1e-3, "wire").thenApply(o::plus)));
        removeAll();
    }

    private void build() {
        precheck();
        step("build: water line, rising pipe and electric loop", () -> {
            place(Ids.PIPE, PIPE_A);
            placeWater();
            place(Ids.PIPE, COLUMN);
            placeElectric();
        }, () -> expect(concat(water(), column(), electric()), 8));
        step("build: water flows and current runs", () -> { }, 2000,
                () -> range(TANK.get(0), "volume", 20, 1e9, "tank").thenCompose(o -> range(RESISTOR, "current", 1.15, 1.35, "resistor").thenApply(o::plus)));
    }

    private void verify() {
        step("verify: the networks are there", () -> { },
                () -> expect(concat(water(), column(), electric()), 8)
                        .thenCompose(o -> range(TANK.get(0), "volume", 20, 1e9, "tank").thenApply(o::plus))
                        .thenCompose(o -> change(TANK.get(0), "volume", 1000, 10, 1e9, "tank").thenApply(o::plus))
                        .thenCompose(o -> range(RESISTOR, "current", 1.15, 1.35, "resistor").thenApply(o::plus))
                        .thenCompose(o -> range(BATTERY, "soc", 0.1, 0.8, "battery").thenApply(o::plus)));
    }

    // ------------------------------------------------------------------ every block

    /** Spots for one batch of blocks: 5 apart, all in the test section. */
    private static final int SPOTS = 6, APART = 5;

    private static BlockPos spot(int i) {
        return new BlockPos(1 + APART * (i % SPOTS), 200, 1 + APART * (i / SPOTS));
    }

    private void blocks() {
        chain = chain.thenCompose(v -> onWorld(() -> {
            grid.flush();
            before = grid.graph().elementCount();
            BlockSection s = blockSection(ORIGIN);
            for (int x = 0; x < 32; x++)
                for (int z = 0; z < 32; z++)
                    for (int y = 199; y < 210; y++)
                        if (s.get(x, y, z) != BlockType.EMPTY_ID)
                            throw new IllegalStateException("the test area is not empty at " + x + " " + y + " " + z);
            return null;
        }));
        List<String> ids = new ArrayList<>();
        for (String id : BlockType.getAssetMap().getAssetMap().keySet())
            if (!id.startsWith("*") && WorldBlocks.hydro(BlockType.getAssetMap().getAsset(id)) != null) ids.add(id);
        ids.sort(null);
        out.accept(ids.size() + " blocks: " + String.join(", ", ids));
        int per = SPOTS * SPOTS;
        for (int from = 0; from < ids.size(); from += per) {
            List<String> batch = ids.subList(from, Math.min(ids.size(), from + per));
            String name = "blocks " + (from + 1) + " to " + (from + batch.size());
            step(name + ": placed, each is one element", () -> {
                for (int i = 0; i < batch.size(); i++) put(batch.get(i), spot(i));
            }, () -> onWorld(() -> placed(batch)));
            step(name + ": every look can be shown", () -> { }, () -> onWorld(() -> looks(batch)));
            step(name + ": removed without a trace", () -> {
                for (int i = 0; i < batch.size(); i++) take(spot(i));
            }, () -> onWorld(() -> {
                grid.flush();
                Outcome o = Outcome.OK;
                BlockSection s = blockSection(ORIGIN);
                for (int x = 0; x < 32; x++)
                    for (int z = 0; z < 32; z++)
                        for (int y = 199; y < 210; y++)
                            if (s.get(x, y, z) != BlockType.EMPTY_ID) o = o.plus(Outcome.fail("something stays at " + x + " " + y + " " + z));
                int now = grid.graph().elementCount();
                return now == before ? o : o.plus(Outcome.fail(now + " elements, " + before + " before"));
            }));
        }
        circuits();
    }

    private Outcome placed(List<String> batch) {
        grid.flush();
        Outcome o = Outcome.OK;
        int large = 0;
        for (int i = 0; i < batch.size(); i++) {
            BlockPos at = spot(i);
            BlockView.Info info = grid.view.at(at);
            if (info == null) {
                o = o.plus(Outcome.fail(batch.get(i) + ": not in the world"));
                continue;
            }
            ElementSpec e = grid.graph().elementAt(at);
            if (e == null || BlockGraph.blockKind(e.kind()) != info.kind()) {
                o = o.plus(Outcome.fail(batch.get(i) + ": element " + (e == null ? "missing" : e.kind()) + ", block " + info.kind()));
                continue;
            }
            if (info.cells().size() > 1) large++;
            for (BlockPos c : info.cells()) {
                BlockPos a = Surroundings.add(at, c);
                if (blockSection(ORIGIN).get(a.x(), a.y(), a.z()) == BlockType.EMPTY_ID)
                    o = o.plus(Outcome.fail(batch.get(i) + ": cell " + c + " is empty"));
                else if (grid.graph().elementAt(a) != e) o = o.plus(Outcome.fail(batch.get(i) + ": cell " + c + " is not part of its element"));
            }
        }
        return o.plus(Outcome.note(batch.size() + " blocks, " + large + " of several cells"));
    }

    private Outcome looks(List<String> batch) {
        Outcome o = Outcome.OK;
        int n = 0;
        for (int i = 0; i < batch.size(); i++) {
            BlockPos at = spot(i);
            BlockView.Info info = grid.view.at(at);
            if (info == null || info.kind().shape != ElementKind.Shape.DEVICE) continue;
            List<String> looks = new ArrayList<>(info.kind().looks);
            if (!looks.isEmpty()) looks.add(looks.get(0));
            for (String look : looks) {
                n++;
                boolean set = grid.actions().setState(at, info.kind(), look);
                BlockView.Info now = grid.view.at(at);
                if (!set || now == null || !Dispatch.lookName(now.kind(), now.look()).equals(look))
                    o = o.plus(Outcome.fail(batch.get(i) + ": look " + look + (now == null ? " removed it" : " shows " + now.look())));
                else if (!now.cells().equals(info.cells())) o = o.plus(Outcome.fail(batch.get(i) + ": look " + look + " changes its cells"));
            }
        }
        return o.plus(Outcome.note(n + " looks"));
    }

    /** Puts a block at a world position as a player would. */
    private void put(String id, BlockPos at) {
        BlockType type = BlockType.getAssetMap().getAsset(id);
        if (type == null) throw new IllegalStateException("unknown block " + id);
        set(at, BlockType.getAssetMap().getIndex(id), type);
    }

    private void take(BlockPos at) {
        if (grid.view.at(at) != null) set(at, BlockType.getAssetMap().getIndex(BlockType.EMPTY_KEY), BlockType.EMPTY);
    }

    /** A row of blocks to the east; each starts where the one before ends. Returns their positions. */
    private List<BlockPos> row(BlockPos from, String... ids) {
        List<BlockPos> at = new ArrayList<>();
        BlockPos p = from;
        for (String id : ids) {
            put(id, p);
            at.add(p);
            int length = 1;
            BlockView.Info info = grid.view.at(p);
            if (info != null) for (BlockPos c : info.cells()) length = Math.max(length, c.x() + 1);
            p = new BlockPos(p.x() + length, p.y(), p.z());
        }
        return at;
    }

    private final List<List<BlockPos>> rows = new ArrayList<>();

    private WorldTimeResource time() {
        return world.getEntityStore().getStore().getResource(WorldTimeResource.getResourceType());
    }

    /** The two lamps of {@link #circuits}: each shows a light level, and the block above it is lit. */
    private Outcome lamps() {
        Outcome o = Outcome.OK;
        for (int r = 0; r < 2; r++) {
            BlockPos lamp = rows.get(r).get(3);
            String look = Dispatch.lookName(ElementKind.BULB, grid.view.at(lamp).look());
            // the global light waits for all neighbouring chunks, which the test does not load
            BlockSection section = blockSection(lamp);
            int light = section.getLocalLight().getBlockLightIntensity(lamp.x() & 31, (lamp.y() + 1) & 31, lamp.z() & 31);
            o = o.plus(look.startsWith("L") ? Outcome.note("lamp shows " + look) : Outcome.fail("lamp shows " + look));
            o = o.plus(light > 0 ? Outcome.note("light above it " + light)
                    : Outcome.fail("no light above the lamp (calculated: " + section.hasLocalLight() + ")"));
        }
        return o;
    }

    private void circuits() {
        String wire = Ids.WIRE;
        step("a lamp on 24 V, a turned machine and mixed pipes are built", () -> {
            rows.clear();
            // rows end in a grounding rod on both sides: closed through the earth
            rows.add(row(new BlockPos(2, 200, 2), Ids.GROUND, Ids.BATTERY, wire, Ids.BULB, Ids.GROUND));
            rows.add(row(new BlockPos(2, 200, 6), Ids.GROUND, Ids.AC_VOLTAGE_SOURCE, wire + "_Red", "Hydro_Floodlight", wire + "_Blue", Ids.GROUND));
            rows.add(row(new BlockPos(2, 200, 10), Ids.SPRING, Ids.PIPE, Ids.PIPE + "_Copper", Ids.PUMP, Ids.PIPE + "_Gold", Ids.VAT, Ids.DRAIN));
            rows.add(row(new BlockPos(2, 200, 14), wire + "_Red", wire + "_Blue", wire, wire + "_Red"));
            rows.add(row(new BlockPos(2, 200, 18), Ids.GROUND, Ids.SOLAR_PANEL, Ids.SOLAR_PANEL, wire, Ids.GROUND));
            rows.add(row(new BlockPos(2, 200, 22), Ids.GROUND, Ids.HAND_CRANK, Ids.RESISTOR, Ids.GROUND));
        }, 4500, () -> onWorld(() -> {
            grid.flush();
            Outcome o = Outcome.OK;
            o = o.plus(linked(0, 4)).plus(linked(1, 5)).plus(linked(2, 6)).plus(linked(3, 2)).plus(linked(4, 4)).plus(linked(5, 3));
            // The server's light thread can sleep on a section that changed while it was being lit, until another
            // section changes. In a played world the neighbours see to that; here only one chunk is loaded.
            ChunkSection section = heldSection;
            world.getChunkLighting().addToQueue(world.getChunkStore(), section.getX(), section.getY() + 1, section.getZ());
            return o;
        }).thenComposeAsync(o -> onWorld(() -> o.plus(lamps())), CompletableFuture.delayedExecutor(500, TimeUnit.MILLISECONDS))
);
        Instant[] was = new Instant[1];
        step("the solar panels work at noon", () -> {
            was[0] = time().getGameTime();
            time().setDayTime(0.5, world, world.getEntityStore().getStore());
        }, 4500, () -> onWorld(() -> rows.get(4).get(1)).thenCompose(at -> reading(at, "drive", 0.4, 1)));
        step("the solar panels rest at midnight", () -> time().setDayTime(0, world, world.getEntityStore().getStore()), 4500,
                () -> onWorld(() -> {
                    time().setGameTime(was[0], world, world.getEntityStore().getStore());
                    return rows.get(4).get(1);
                }).thenCompose(at -> reading(at, "drive", 0, 0.01)));
        step("the crank drives the resistor", () -> grid.core.submit(new GridEdit.AddFuel(grid.graph().elementAt(rows.get(5).get(1)).id(), 5)),
                () -> reading(rows.get(5).get(2), "power", 1, 1e4));
        step("the wrench turns a pump out of its pipe", () -> {
            if (!grid.actions().turn(rows.get(2).get(3))) throw new IllegalStateException("cannot turn it");
        }, () -> onWorld(() -> {
            grid.flush();
            return linked(2, 4);
        }));
        step("the circuits are removed", () -> {
            for (List<BlockPos> r : rows) for (BlockPos p : r) take(p);
        }, () -> onWorld(() -> {
            grid.flush();
            int now = grid.graph().elementCount();
            return now == before ? Outcome.OK : Outcome.fail(now + " elements, " + before + " before");
        }));
    }

    /** The links between neighbouring blocks of a row. */
    private Outcome linked(int row, int want) {
        List<BlockPos> r = rows.get(row);
        int n = 0;
        StringBuilder names = new StringBuilder();
        for (int i = 0; i < r.size(); i++) {
            ElementSpec a = grid.graph().elementAt(r.get(i));
            names.append(a == null ? "?" : a.kind().id);
            if (i + 1 == r.size()) break;
            ElementSpec b = grid.graph().elementAt(r.get(i + 1));
            boolean joined = a != null && b != null && (a == b
                    || grid.graph().links(a.id()).stream().anyMatch(l -> l.a() == b.id() || l.b() == b.id()));
            names.append(joined ? "-" : " | ");
            if (joined) n++;
        }
        return n == want ? Outcome.note(names.toString()) : Outcome.fail(names + ": " + n + " joints, expected " + want);
    }

    private CompletableFuture<Outcome> reading(BlockPos at, String key, double lo, double hi) {
        return range(rel(at), key, lo, hi, grid.view.at(at).kind().id);
    }

    private void clear() {
        removeAll();
    }

    private void removeAll() {
        step("removing everything leaves no element behind", () -> {
            List<BlockPos> all = concat(List.of(SPRING, VALVE, BATTERY, RESISTOR), PIPE_A, PIPE_B, TANK, COLUMN, WIRE_A, WIRE_B);
            remove(all);
        }, () -> expect(List.of(), 0).thenCompose(o -> onWorld(() -> {
            int now = grid.graph().elementCount();
            if (before < 0) return o.plus(Outcome.note(now + " elements in the world"));
            return now == before ? o.plus(Outcome.note("back to " + now + " elements"))
                    : o.plus(Outcome.fail(now + " elements in the world, " + before + " before the test"));
        })));
    }

    private void placeWater() {
        place(Ids.SPRING, List.of(SPRING));
        place(Ids.VALVE, List.of(VALVE));
        place(Ids.PIPE, PIPE_B);
        place(Ids.TANK, TANK);
    }

    private void placeElectric() {
        place(Ids.BATTERY, List.of(BATTERY));
        place(Ids.WIRE, WIRE_A);
        place(Ids.RESISTOR, List.of(RESISTOR));
        place(Ids.WIRE, WIRE_B);
    }

    private static List<Expect> water() {
        return List.of(new Expect(ElementKind.SPRING, List.of(SPRING)), new Expect(ElementKind.PIPE, PIPE_A),
                new Expect(ElementKind.VALVE, List.of(VALVE)), new Expect(ElementKind.PIPE, PIPE_B),
                new Expect(ElementKind.TANK, TANK));
    }

    private static List<Expect> column() {
        return List.of(new Expect(ElementKind.PIPE_COLUMN, COLUMN));
    }

    private static List<Expect> electric() {
        return List.of(new Expect(ElementKind.BATTERY, List.of(BATTERY)), new Expect(ElementKind.WIRE, WIRE_A),
                new Expect(ElementKind.RESISTOR, List.of(RESISTOR)), new Expect(ElementKind.WIRE, WIRE_B));
    }

    private static List<Expect> replace(List<Expect> list, ElementKind kind, List<BlockPos> blocks) {
        List<Expect> r = new ArrayList<>();
        for (Expect e : list) r.add(e.kind == kind ? new Expect(kind, blocks) : e);
        return r;
    }

    @SafeVarargs
    private static <T> List<T> concat(List<T>... lists) {
        List<T> r = new ArrayList<>();
        for (List<T> l : lists) r.addAll(l);
        return r;
    }

    // ------------------------------------------------------------------ steps

    private void step(String name, Runnable act, Supplier<CompletableFuture<Outcome>> check) {
        step(name, act, 0, check);
    }

    /** Acts on the world thread, waits for the world to follow (plus `extraMs`), then checks. */
    private void step(String name, Runnable act, long extraMs, Supplier<CompletableFuture<Outcome>> check) {
        // a step's own failure is reported and the next step goes on; a failed precheck or chunk load
        // before it skips every later step, so nothing is built where it should not be
        chain = chain.thenCompose(start -> onWorld(() -> {
                    ensureTicking();
                    act.run();
                    return null;
                })
                .thenCompose(v -> delay(SETTLE_MS + extraMs))
                .thenCompose(v -> check.get())
                .handle((o, e) -> {
                    if (e != null) o = Outcome.fail(rootMessage(e));
                    report(name, o);
                    return null;
                }));
    }

    /** Records the element count and refuses to build where anything stands. */
    private void precheck() {
        chain = chain.thenCompose(v -> onWorld(() -> {
            grid.flush();
            before = grid.graph().elementCount();
            BlockSection s = blockSection(abs(p(0, 0, 0)));
            for (int x = FREE[0]; x <= FREE[1]; x++)
                for (int y = FREE[2]; y <= FREE[3]; y++)
                    for (int z = FREE[4]; z <= FREE[5]; z++) {
                        BlockPos a = abs(p(x, y, z));
                        if (s.get(a.x(), a.y(), a.z()) != BlockType.EMPTY_ID)
                            throw new IllegalStateException("the test area is not empty at " + a + " (run '/hydro selftest clear' after a build)");
                    }
            return null;
        }));
    }

    private void report(String name, Outcome o) {
        String notes = o.notes.isEmpty() ? "" : " (" + String.join("; ", o.notes) + ")";
        if (o.fails.isEmpty()) {
            passed++;
            out.accept("PASS " + name + notes);
        } else {
            failed++;
            out.accept("FAIL " + name + notes);
            for (String f : o.fails) out.accept("     - " + f);
        }
    }

    // ------------------------------------------------------------------ checks

    /** Element data the graph check hands to the engine check. */
    private record Seen(Outcome outcome, Map<Long, ElementKind> ids, int elements, int links) {
    }

    /**
     * The graph holds exactly `expected` in the test area (kind and blocks) with `links` links
     * touching them, and the engine holds the same elements, with the graph's element and link
     * counts.
     */
    private CompletableFuture<Outcome> expect(List<Expect> expected, int links) {
        return onWorld(() -> {
            grid.flush();
            BlockGraph g = grid.graph();
            Outcome o = Outcome.OK;
            Map<Long, ElementKind> ids = new HashMap<>();
            for (Expect e : expected) {
                ElementSpec s = g.elementAt(abs(e.blocks.get(0)));
                if (s == null) {
                    o = o.plus(Outcome.fail(e.kind + " at " + e.blocks.get(0) + ": no element in the graph"));
                    continue;
                }
                ids.put(s.id(), s.kind());
                if (s.kind() != e.kind) o = o.plus(Outcome.fail("at " + e.blocks.get(0) + ": " + s.kind() + ", expected " + e.kind));
                Set<BlockPos> want = new TreeSet<>(e.blocks), got = new TreeSet<>();
                for (BlockPos b : s.blocks()) got.add(rel(b));
                if (!got.equals(want)) o = o.plus(Outcome.fail(e.kind + " blocks " + got + ", expected " + want));
            }
            for (ElementSpec s : g.elements()) {
                if (ids.containsKey(s.id()) || s.blocks().stream().noneMatch(SelfTest::inArea)) continue;
                Set<BlockPos> got = new TreeSet<>();
                for (BlockPos b : s.blocks()) got.add(rel(b));
                o = o.plus(Outcome.fail("unexpected " + s.kind() + " " + got));
            }
            List<String> seen = new ArrayList<>();
            for (Link k : g.links())
                if (ids.containsKey(k.a()) || ids.containsKey(k.b()))
                    seen.add(name(g, k.a()) + "#" + k.portA() + "-" + name(g, k.b()) + "#" + k.portB());
            if (seen.size() != links) o = o.plus(Outcome.fail(seen.size() + " links, expected " + links + ": " + seen));
            if (!o.fails.isEmpty()) for (String line : dump()) o = o.plus(Outcome.fail("world " + line));
            return new Seen(o, ids, g.elementCount(), g.linkCount());
        }).thenCompose(this::engine);
    }

    /** What the world holds at every layout position: block id, rotation, faces read, graph element. */
    private List<String> dump() {
        List<String> lines = new ArrayList<>();
        for (BlockPos rel : concat(List.of(SPRING, VALVE, BATTERY, RESISTOR), PIPE_A, PIPE_B, TANK, COLUMN, WIRE_A, WIRE_B)) {
            BlockPos a = abs(rel);
            BlockSection s = blockSection(a);
            int id = s.get(a.x(), a.y(), a.z());
            if (id == BlockType.EMPTY_ID) continue;
            BlockType type = BlockType.getAssetMap().getAsset(id);
            BlockView.Info info = grid.view.at(a);
            StringBuilder faces = new StringBuilder();
            if (info != null) for (Face f : Face.values()) if ((info.connections() & f.bit) != 0) faces.append(f.name().charAt(0));
            ElementSpec e = grid.graph().elementAt(a);
            lines.add(rel + ": " + (type == null ? "?" + id : type.getId()) + " rot " + s.getRotationIndex(a.x(), a.y(), a.z())
                    + (info == null ? " (not ours)" : " faces " + faces + " look " + info.look())
                    + " graph " + (e == null ? "-" : e.kind().id + "#" + e.id()));
        }
        return lines;
    }

    private static String name(BlockGraph g, long id) {
        ElementSpec s = g.element(id);
        return s == null ? "?" + id : s.kind().id + "@" + rel(s.blocks().get(0));
    }

    /** The engine holds the graph's element and link counts, and each expected element. */
    private CompletableFuture<Outcome> engine(Seen seen) {
        CompletableFuture<Outcome> stats = grid.core.query(new GridQuery.Stats()).handle((EngineStats s, Throwable t) -> {
            if (t != null) return Outcome.fail("engine stats: " + rootMessage(t));
            Outcome o = Outcome.note("engine " + s.elements() + " elements, " + s.links() + " links; graph " + seen.elements + ", " + seen.links);
            if (s.elements() != seen.elements) o = o.plus(Outcome.fail("engine holds " + s.elements() + " elements, the graph " + seen.elements));
            if (s.links() != seen.links) o = o.plus(Outcome.fail("engine holds " + s.links() + " links, the graph " + seen.links));
            return o;
        });
        List<CompletableFuture<Outcome>> parts = new ArrayList<>();
        parts.add(stats);
        for (Map.Entry<Long, ElementKind> e : seen.ids.entrySet())
            parts.add(grid.core.query(new GridQuery.Element(e.getKey())).handle((Reading r, Throwable t) -> {
                if (t != null) return Outcome.fail("engine has no element " + e.getValue() + " #" + e.getKey() + ": " + rootMessage(t));
                if (r.kind() != e.getValue()) return Outcome.fail("engine element #" + e.getKey() + " is " + r.kind() + ", the graph's " + e.getValue());
                if (r.burnt()) return Outcome.fail(e.getValue() + " #" + e.getKey() + " is burnt");
                return Outcome.OK;
            }));
        return CompletableFuture.allOf(parts.toArray(CompletableFuture[]::new)).thenApply(v -> {
            Outcome o = seen.outcome;
            for (CompletableFuture<Outcome> f : parts) o = o.plus(f.join());
            return o;
        });
    }

    /** The graph's parameter `key` of the element at `rel` is `value`. */
    private CompletableFuture<Outcome> param(BlockPos rel, String key, double value) {
        return onWorld(() -> {
            grid.flush();
            ElementSpec s = grid.graph().elementAt(abs(rel));
            if (s == null) return Outcome.fail("no element at " + rel);
            double v = s.param(key);
            return v == value ? Outcome.note(key + " = " + fmt(v)) : Outcome.fail(s.kind() + " " + key + " = " + fmt(v) + ", expected " + fmt(value));
        });
    }

    /** The reading `key` of the element at `rel` lies in [lo, hi] (currents and flows by magnitude). */
    private CompletableFuture<Outcome> range(BlockPos rel, String key, double lo, double hi, String what) {
        return value(rel, key).thenApply(v -> {
            double x = lo >= 0 && (key.equals("current") || key.equals("flow")) ? Math.abs(v) : v;
            String text = what + " " + key + " " + fmt(v);
            return x >= lo && x <= hi ? Outcome.note(text) : Outcome.fail(text + ", expected " + range(lo, hi));
        });
    }

    /** The reading `key` at `rel` changes by an amount in [lo, hi] within `ms`. */
    private CompletableFuture<Outcome> change(BlockPos rel, String key, long ms, double lo, double hi, String what) {
        return value(rel, key).thenCompose(a -> delay(ms).thenCompose(v -> value(rel, key)).thenApply(b -> {
            double d = b - a;
            String text = what + " " + key + " " + fmt(a) + " -> " + fmt(b) + " in " + ms + " ms";
            return d >= lo && d <= hi ? Outcome.note(text) : Outcome.fail(text + ", change expected " + range(lo, hi));
        }));
    }

    private CompletableFuture<Double> value(BlockPos rel, String key) {
        return onWorld(() -> {
            grid.flush();
            ElementSpec s = grid.graph().elementAt(abs(rel));
            if (s == null) throw new IllegalStateException("no element at " + rel);
            return s.id();
        }).thenCompose(id -> grid.core.query(new GridQuery.Element(id))).thenApply(r -> {
            Double v = r.values().get(key);
            if (v == null) throw new IllegalStateException(r.kind() + " has no reading " + key + " (has " + r.values().keySet() + ")");
            return v;
        });
    }

    // ------------------------------------------------------------------ blocks, as a player places and breaks them

    private void place(String blockId, List<BlockPos> rels) {
        BlockType type = BlockType.getAssetMap().getAsset(blockId);
        if (type == null) throw new IllegalStateException("unknown block " + blockId);
        int id = BlockType.getAssetMap().getIndex(blockId);
        for (BlockPos rel : rels) set(abs(rel), id, type);
    }

    /** Removes our blocks at `rels`; anything else stays. */
    private void remove(List<BlockPos> rels) {
        for (BlockPos rel : rels) {
            BlockPos a = abs(rel);
            // ours = the block type carries our component (shape and state variants have other ids, like "*Hydro_Pipe_...")
            BlockType now = BlockType.getAssetMap().getAsset(blockSection(a).get(a.x(), a.y(), a.z()));
            if (WorldBlocks.hydro(now) == null) continue;
            set(a, BlockType.getAssetMap().getIndex(BlockType.EMPTY_KEY), BlockType.EMPTY);
        }
    }

    private void set(BlockPos a, int id, BlockType type) {
        Ref<ChunkStore> ref = section(a);
        Store<ChunkStore> store = world.getChunkStore().getStore();
        ChunkGrid chunks = ChunkGrid.getParentChunkGrid(store, ref);
        BlockSection blocks = store.getComponent(ref, BlockSection.getComponentType());
        if (chunks == null || blocks == null) throw new IllegalStateException("no chunk at " + a);
        BlockOperations.setBlock(chunks, ref, a.x(), a.y(), a.z(), id, type, RotationTuple.NONE_INDEX, FillerBlockUtil.NO_FILLER, SetBlockSettings.NONE);
        ConnectedBlocksUtil.setConnectedBlockAndNotifyNeighbors(chunks, id, RotationTuple.NONE, Vector3iUtil.ZERO,
                new Vector3i(a.x(), a.y(), a.z()), ref, blocks);
    }

    /** Switches the block's look as the use interaction does. */
    private void look(BlockPos rel, ElementKind kind, String look) {
        BlockPos a = abs(rel);
        if (!grid.actions().setState(a, kind, look)) throw new IllegalStateException("cannot set " + kind + " at " + rel + " to " + look);
        grid.core.update(List.of(a));
    }

    private Ref<ChunkStore> section(BlockPos a) {
        Ref<ChunkStore> ref = world.getChunkStore().getChunkSectionReferenceAtBlock(a.x(), a.y(), a.z());
        if (ref == null || !ref.isValid()) throw new IllegalStateException("chunk at " + a + " is not loaded");
        return ref;
    }

    private BlockSection blockSection(BlockPos a) {
        BlockSection s = world.getChunkStore().getStore().getComponent(section(a), BlockSection.getComponentType());
        if (s == null) throw new IllegalStateException("no block section at " + a);
        return s;
    }

    // ------------------------------------------------------------------ the test chunk

    /** Loads the test chunk and holds its column and section in memory. */
    private CompletableFuture<Void> load() {
        return world.getChunkStore().getChunkSectionReferenceAtBlockAsync(ORIGIN.x(), ORIGIN.y(), ORIGIN.z(), GetChunkFlags.SET_TICKING)
                .thenComposeAsync(ref -> {
                    if (ref == null || !ref.isValid()) throw new IllegalStateException("the test chunk did not load");
                    hold(ref);
                    return CompletableFuture.completedFuture((Void) null);
                }, world);
    }

    private void hold(Ref<ChunkStore> ref) {
        release();
        Store<ChunkStore> store = world.getChunkStore().getStore();
        ChunkSection section = store.getComponent(ref, ChunkSection.getComponentType());
        if (section == null) throw new IllegalStateException("the test chunk has no section");
        Ref<ChunkStore> columnRef = section.getChunkColumnReference();
        WorldChunk column = columnRef == null || !columnRef.isValid() ? null : store.getComponent(columnRef, WorldChunk.getComponentType());
        if (column == null) throw new IllegalStateException("the test chunk has no column");
        column.addKeepLoaded();
        section.addKeepLoaded();
        heldColumn = column;
        heldSection = section;
    }

    /**
     * Makes the loaded test section tick again (world thread). Far from every player the server
     * marks sections non-ticking, and there a block change creates no block entity, so our block
     * systems would not hear of it; a player only ever changes blocks in ticking sections.
     */
    private void ensureTicking() {
        world.getChunkStore().getChunkSectionReferenceAtBlockAsync(ORIGIN.x(), ORIGIN.y(), ORIGIN.z(), GetChunkFlags.SET_TICKING);
    }

    /** Lets the test chunk go (world thread). */
    private void release() {
        if (heldColumn != null) heldColumn.removeKeepLoaded();
        if (heldSection != null) heldSection.removeKeepLoaded();
        heldColumn = null;
        heldSection = null;
    }

    /** Waits up to 30 s until the server has unloaded the test chunk. */
    private CompletableFuture<Outcome> unloaded() {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        long start = System.nanoTime();
        return waitUnloaded(deadline).thenApply(gone -> gone
                ? Outcome.note("chunk unloaded after " + (System.nanoTime() - start) / 1_000_000 + " ms")
                : Outcome.fail("the chunk stayed loaded for 30 s"));
    }

    private CompletableFuture<Boolean> waitUnloaded(long deadline) {
        return onWorld(() -> {
            Ref<ChunkStore> ref = world.getChunkStore().getChunkSectionReferenceAtBlock(ORIGIN.x(), ORIGIN.y(), ORIGIN.z());
            return ref == null || !ref.isValid();
        }).thenCompose(gone -> gone || System.nanoTime() > deadline ? CompletableFuture.completedFuture(gone)
                : delay(500).thenCompose(v -> waitUnloaded(deadline)));
    }

    // ------------------------------------------------------------------ helpers

    private <T> CompletableFuture<T> onWorld(Supplier<T> task) {
        return CompletableFuture.supplyAsync(task, world);
    }

    private CompletableFuture<Void> delay(long ms) {
        return CompletableFuture.runAsync(() -> { }, CompletableFuture.delayedExecutor(ms, TimeUnit.MILLISECONDS, world));
    }

    private static BlockPos p(int x, int y, int z) {
        return new BlockPos(x, y, z);
    }

    private static BlockPos abs(BlockPos rel) {
        return new BlockPos(ORIGIN.x() + rel.x(), ORIGIN.y() + rel.y(), ORIGIN.z() + rel.z());
    }

    private static BlockPos rel(BlockPos abs) {
        return new BlockPos(abs.x() - ORIGIN.x(), abs.y() - ORIGIN.y(), abs.z() - ORIGIN.z());
    }

    private static boolean inArea(BlockPos abs) {
        BlockPos r = rel(abs);
        return r.x() >= FREE[0] && r.x() <= FREE[1] && r.y() >= FREE[2] && r.y() <= FREE[3] && r.z() >= FREE[4] && r.z() <= FREE[5];
    }

    private static String fmt(double v) {
        return String.format(Locale.ROOT, "%.4g", v);
    }

    private static String range(double lo, double hi) {
        return fmt(lo) + ".." + (hi >= 1e9 ? "" : fmt(hi));
    }

    private static String rootMessage(Throwable t) {
        while (t.getCause() != null && t.getCause() != t) t = t.getCause();
        return t.getClass().getSimpleName() + ": " + t.getMessage();
    }
}
