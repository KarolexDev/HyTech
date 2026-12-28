package com.karolex.hytech.grid.world;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.joml.Vector3d;
import org.joml.Vector3i;

import com.hypixel.hytale.builtin.beam.BeamComponent;
import com.hypixel.hytale.builtin.mounts.MountedComponent;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.math.vector.Vector3iUtil;
import com.hypixel.hytale.protocol.BlockRotation;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.asset.type.entityeffect.config.EntityEffect;
import com.hypixel.hytale.server.core.asset.type.model.config.ModelAsset;
import com.hypixel.hytale.server.core.event.events.ecs.PlaceBlockEvent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.modules.entity.component.ModelComponent;
import com.hypixel.hytale.server.core.inventory.container.SimpleItemContainer;
import com.hypixel.hytale.server.core.modules.interaction.BlockPlaceUtils;
import com.hypixel.hytale.server.core.modules.time.WorldTimeResource;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.RotationTuple;
import com.hypixel.hytale.server.core.universe.world.SetBlockSettings;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.BlockOperations;
import com.hypixel.hytale.server.core.universe.world.chunk.WorldChunk;
import com.hypixel.hytale.server.core.universe.world.chunk.section.ChunkSection;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.connectedblocks.ConnectedBlocksUtil;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkGrid;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.universe.world.storage.GetChunkFlags;
import com.hypixel.hytale.server.core.util.FillerBlockUtil;
import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.ElementSpec;
import com.karolex.hytech.grid.api.Face;
import com.karolex.hytech.grid.api.EngineStats;
import com.karolex.hytech.grid.api.GridEdit;
import com.karolex.hytech.grid.api.GridQuery;
import com.karolex.hytech.grid.api.Ids;
import com.karolex.hytech.grid.api.Link;
import com.karolex.hytech.grid.api.Reading;
import com.karolex.hytech.grid.api.WorldAction;

/**
 * {@code /hytech selftest <mode>}: builds small networks in the air at {@link #ORIGIN} the way a
 * player places and breaks blocks (set the block, then update the connected shapes around it), and
 * after each step checks that the block graph holds exactly the expected elements and links, that
 * the engine holds the same elements, and a few readings. Modes:
 * <ul>
 * <li>run: build, check, change, break, and remove everything again;</li>
 * <li>build: build and check, and leave it standing (to check it again after a restart);</li>
 * <li>blocks: place every block of the mod once, check its element, its cells and all its looks, and
 * remove it; then a few small circuits (lamp light, colours, mixed pipes, long machines, the wrench),
 * and what phases and joints do;</li>
 * <li>phases: a wire and a cable on one device, a 3-phase turbine, a line between two poles, a torn pipe;</li>
 * <li>joints: cut and joined pipes, flanges, a wire inside a block, its ends, a wall switch;</li>
 * <li>meter: the multimeter on a small circuit, all its models, plates and leads, the analyzer's drawing;</li>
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
            case "phases" -> {
                t.emptySection();
                t.phases();
            }
            case "joints" -> {
                t.emptySection();
                t.joints();
            }
            case "meter" -> {
                t.emptySection();
                t.meter();
            }
            case "verify" -> t.verify();
            case "world" -> t.everyBlock();
            case "clear" -> t.clear();
            default -> {
                t.out.accept("selftest: unknown mode " + mode + " (run, blocks, phases, joints, meter, build, verify, world, clear)");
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

    /** The free cells between two blocks of a batch, and the first layer above the test section. */
    private static final int GAP = 4, TOP = 224;

    private record Spot(String id, BlockPos at) {
    }

    /** Spreads the blocks over batches that fit into the test section, whatever their size. */
    private static List<List<Spot>> batches(List<String> ids) {
        List<List<Spot>> out = new ArrayList<>();
        List<Spot> batch = new ArrayList<>();
        int x = 1, z = 1, deep = 0;
        for (String id : ids) {
            List<BlockPos> cells = WorldBlocks.cells(BlockType.getAssetMap().getIndex(id), RotationTuple.NONE_INDEX);
            int[] low = {0, 0, 0}, high = {0, 0, 0};
            if (cells != null) for (BlockPos c : cells) {
                int[] a = {c.x(), c.y(), c.z()};
                for (int i = 0; i < 3; i++) {
                    low[i] = Math.min(low[i], a[i]);
                    high[i] = Math.max(high[i], a[i]);
                }
            }
            int wide = high[0] - low[0] + 1, far = high[2] - low[2] + 1;
            if (x + wide > 31) {
                x = 1;
                z += deep + GAP;
                deep = 0;
            }
            if (z + far > 31) {
                out.add(batch);
                batch = new ArrayList<>();
                x = z = 1;
                deep = 0;
            }
            batch.add(new Spot(id, new BlockPos(x - low[0], 200 - low[1], z - low[2])));
            x += wide + GAP;
            deep = Math.max(deep, far);
        }
        if (!batch.isEmpty()) out.add(batch);
        return out;
    }

    private void emptySection() {
        chain = chain.thenCompose(v -> onWorld(() -> {
            grid.flush();
            before = grid.graph().elementCount();
            BlockSection s = blockSection(ORIGIN);
            for (int x = 0; x < 32; x++)
                for (int z = 0; z < 32; z++)
                    for (int y = 199; y < TOP; y++)
                        if (s.get(x, y, z) != BlockType.EMPTY_ID)
                            throw new IllegalStateException("the test area is not empty at " + x + " " + y + " " + z);
            return null;
        }));
    }

    private void blocks() {
        emptySection();
        List<String> ids = new ArrayList<>();
        for (String id : BlockType.getAssetMap().getAssetMap().keySet())
            if (!id.startsWith("*") && WorldBlocks.hytech(BlockType.getAssetMap().getAsset(id)) != null) ids.add(id);
        ids.sort(null);
        out.accept(ids.size() + " blocks: " + String.join(", ", ids));
        int from = 0;
        for (List<Spot> batch : batches(ids)) {
            String name = "blocks " + (from + 1) + " to " + (from + batch.size());
            step(name + ": placed, each is one element", () -> {
                for (Spot s : batch) put(s.id, s.at);
            }, () -> onWorld(() -> placed(batch)));
            step(name + ": every look can be shown", () -> { }, () -> onWorld(() -> looks(batch)));
            step(name + ": every window has its values", () -> { }, () -> windows(batch));
            step(name + ": removed without a trace", () -> {
                for (Spot s : batch) take(s.at);
            }, () -> onWorld(() -> {
                grid.flush();
                Outcome o = Outcome.OK;
                BlockSection s = blockSection(ORIGIN);
                for (int x = 0; x < 32; x++)
                    for (int z = 0; z < 32; z++)
                        for (int y = 199; y < TOP; y++)
                            if (s.get(x, y, z) != BlockType.EMPTY_ID) o = o.plus(Outcome.fail("something stays at " + x + " " + y + " " + z));
                int now = grid.graph().elementCount();
                return now == before ? o : o.plus(Outcome.fail(now + " elements, " + before + " before"));
            }));
            from += batch.size();
        }
        circuits();
        phases();
        joints();
        meter();
    }

    private Outcome placed(List<Spot> batch) {
        grid.flush();
        Outcome o = Outcome.OK;
        int large = 0;
        for (int i = 0; i < batch.size(); i++) {
            BlockPos at = batch.get(i).at;
            BlockView.Info info = grid.view.at(at);
            if (info == null) {
                o = o.plus(Outcome.fail(batch.get(i).id + ": not in the world"));
                continue;
            }
            if (info.kind() == ElementKind.WALL_SWITCH) continue; // no element
            ElementSpec e = grid.graph().elementAt(at);
            if (e == null || BlockGraph.blockKind(e.kind()) != info.kind()) {
                o = o.plus(Outcome.fail(batch.get(i).id + ": element " + (e == null ? "missing" : e.kind()) + ", block " + info.kind()));
                continue;
            }
            if (info.cells().size() > 1) large++;
            for (BlockPos c : info.cells()) {
                BlockPos a = Surroundings.add(at, c);
                if (blockSection(ORIGIN).get(a.x(), a.y(), a.z()) == BlockType.EMPTY_ID)
                    o = o.plus(Outcome.fail(batch.get(i).id + ": cell " + c + " is empty"));
                else if (grid.graph().elementAt(a) != e) o = o.plus(Outcome.fail(batch.get(i).id + ": cell " + c + " is not part of its element"));
            }
        }
        return o.plus(Outcome.note(batch.size() + " blocks, " + large + " of several cells"));
    }

    private Outcome looks(List<Spot> batch) {
        Outcome o = Outcome.OK;
        int n = 0;
        for (int i = 0; i < batch.size(); i++) {
            BlockPos at = batch.get(i).at;
            BlockView.Info info = grid.view.at(at);
            if (info == null || info.kind().shape != ElementKind.Shape.DEVICE) continue;
            List<String> looks = new ArrayList<>(info.kind().looks);
            if (!looks.isEmpty()) looks.add(looks.get(0));
            for (String look : looks) {
                n++;
                boolean set = grid.actions().setState(at, info.kind(), look);
                BlockView.Info now = grid.view.at(at);
                if (!set || now == null || !Dispatch.lookName(now.kind(), now.look()).equals(look))
                    o = o.plus(Outcome.fail(batch.get(i).id + ": look " + look + (now == null ? " removed it" : " shows " + now.look())));
                else if (!now.cells().equals(info.cells())) o = o.plus(Outcome.fail(batch.get(i).id + ": look " + look + " changes its cells"));
            }
        }
        return o.plus(Outcome.note(n + " looks"));
    }

    /** The windows of the machines, without a player: their documents and texts can be made, and no value is missing. */
    private CompletableFuture<Outcome> windows(List<Spot> batch) {
        return onWorld(() -> {
            grid.flush();
            List<CompletableFuture<Outcome>> all = new ArrayList<>();
            for (Spot s : batch) {
                ElementSpec e = grid.graph().elementAt(s.at);
                if (e == null || Dispatch.use(e.kind(), false) != Dispatch.Use.WINDOW && Dispatch.use(e.kind(), true) != Dispatch.Use.WINDOW) continue;
                String look = grid.view.at(s.at).look();
                MachinePage.layout(MachineView.of(e, look, null), MachinePage.range(e), new UICommandBuilder(), new UIEventBuilder());
                all.add(grid.instruments.read(e).thenApply(r -> {
                    if (r == null) return Outcome.fail(s.id + ": no reading");
                    MachineView v = MachineView.of(e, look, r);
                    List<String> missing = new ArrayList<>();
                    for (MachineView.Row row : v.rows()) if (row.text().equals("-")) missing.add(row.name());
                    for (MachineView.Bar bar : v.bars()) if (bar.text().equals("-")) missing.add(bar.name());
                    return missing.isEmpty() ? Outcome.OK : Outcome.fail(s.id + ": no value for " + missing + " (has " + r.values().keySet() + ")");
                }));
            }
            return all;
        }).thenCompose(all -> CompletableFuture.allOf(all.toArray(CompletableFuture[]::new)).thenApply(v -> {
            Outcome o = Outcome.note(all.size() + " windows");
            for (CompletableFuture<Outcome> f : all) o = o.plus(f.join());
            return o;
        }));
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
            rows.add(row(new BlockPos(2, 200, 6), Ids.GROUND, Ids.AC_VOLTAGE_SOURCE, wire + "_Red", "HyTech_Floodlight", wire + "_Blue", Ids.GROUND));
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

    // ------------------------------------------------------------------ cables, phases, lines, ruptures

    /** What the steps of {@link #phases} have put up. */
    private final List<BlockPos> put = new ArrayList<>();

    private void add(String id, int x, int y, int z) {
        BlockPos at = new BlockPos(x, y, z);
        put(id, at);
        put.add(at);
    }

    /** The first block of a kind with this many phases, whatever its id. */
    private static String find(ElementKind kind, int phases) {
        List<String> ids = new ArrayList<>();
        for (Map.Entry<String, BlockType> e : BlockType.getAssetMap().getAssetMap().entrySet()) {
            HyTechBlock h = e.getKey().startsWith("*") ? null : WorldBlocks.hytech(e.getValue());
            if (h != null && kind.id.equals(h.kind) && PortLayout.phases(kind, h.params) == phases) ids.add(e.getKey());
        }
        if (ids.isEmpty()) throw new IllegalStateException("no block of kind " + kind.id + " with " + phases + " phase(s)");
        ids.sort(null);
        return ids.get(0);
    }

    /** The linked ports of the element at `at` on this side of it, as "conductor role", sorted. */
    private Set<String> joined(BlockPos at, BlockPos other) {
        ElementSpec a = grid.graph().elementAt(at), b = grid.graph().elementAt(other);
        Set<String> out = new TreeSet<>();
        if (a == null || b == null) return out;
        for (Link l : grid.graph().links(a.id())) {
            int port = l.a() == a.id() && l.b() == b.id() ? l.portA() : l.b() == a.id() && l.a() == b.id() ? l.portB() : -1;
            if (port >= 0) out.add(a.ports().get(port).conductor() + " " + a.ports().get(port).role());
        }
        return out;
    }

    private Outcome joined(String what, BlockPos at, BlockPos other, String... want) {
        Set<String> got = joined(at, other);
        return got.equals(new TreeSet<>(List.of(want))) ? Outcome.note(what + " " + got)
                : Outcome.fail(what + " " + got + ", expected " + List.of(want));
    }

    /** The voltages to N of a 3-phase cable are equal and a third of a turn apart, L1 before L2 before L3. */
    private CompletableFuture<Outcome> thirds(BlockPos cable) {
        return onWorld(() -> grid.graph().elementAt(cable)).thenCompose(e -> grid.core.query(new GridQuery.Element(e.id()))).thenApply(r -> {
            if (r.potentialIm() == null || r.potentialIm().length < 4) return Outcome.fail("the cable has no phasors");
            double[] size = new double[3], angle = new double[3];
            for (int k = 0; k < 3; k++) {
                double re = r.potential()[k] - r.potential()[3], im = r.potentialIm()[k] - r.potentialIm()[3];
                size[k] = Math.hypot(re, im);
                angle[k] = Math.toDegrees(Math.atan2(im, re));
            }
            String text = "L1 " + fmt(size[0]) + " V, L2 " + fmt(size[1]) + " V, L3 " + fmt(size[2]) + " V";
            Outcome o = size[0] > 1 && size[1] > 0.7 * size[0] && size[2] > 0.7 * size[0] ? Outcome.note(text) : Outcome.fail(text);
            for (int k = 1; k < 3; k++) {
                double step = Math.IEEEremainder(angle[k] - angle[k - 1], 360);
                String turn = "L" + (k + 1) + " " + fmt(step) + " degrees after L" + k;
                o = o.plus(Math.abs(step + 120) < 10 ? Outcome.note(turn) : Outcome.fail(turn + ", expected -120"));
            }
            return o;
        });
    }

    /** Loads every chunk with blocks of ours and compares the world with the saved networks; changes nothing. */
    private void everyBlock() {
        Map<BlockPos, ElementKind> known = new LinkedHashMap<>();
        step("every network block of this world is still there", () -> {
            for (BlockPos p : grid.graph().blocks()) if (!grid.graph().embedded(p)) known.put(p, grid.graph().info(p).kind());
            for (BlockPos p : known.keySet())
                world.getChunkStore().getChunkSectionReferenceAtBlockAsync(p.x(), p.y(), p.z(), GetChunkFlags.SET_TICKING);
        }, 4000, () -> onWorld(() -> {
            int same = 0;
            List<String> wrong = new ArrayList<>();
            for (Map.Entry<BlockPos, ElementKind> e : known.entrySet()) {
                BlockView.Info now = grid.view.at(e.getKey());
                if (now != null && now.kind() == e.getValue()) same++;
                else {
                    BlockType type = grid.view.blockType(e.getKey());
                    wrong.add(e.getKey() + ": " + (type == null ? "not loaded" : type.getId()) + ", expected " + e.getValue());
                }
            }
            Outcome o = Outcome.note(same + " of " + known.size() + " blocks, " + grid.graph().elementCount() + " elements");
            for (String w : wrong.subList(0, Math.min(8, wrong.size()))) o = o.plus(Outcome.fail(w));
            return o;
        }));
    }

    private void phases() {
        BlockPos battery = new BlockPos(4, 200, 3), wire = new BlockPos(5, 200, 3), lamp = new BlockPos(6, 200, 3);
        BlockPos second = new BlockPos(10, 200, 3), tee = new BlockPos(6, 200, 2);
        step("a wire and a cable work on the same battery and the same lamp", () -> {
            put.clear();
            add(Ids.GROUND, 3, 200, 3);
            add(Ids.BATTERY, 4, 200, 3);
            add(Ids.WIRE, 5, 200, 3);
            add(Ids.BULB, 6, 200, 3);
            add(Ids.GROUND, 7, 200, 3);
            for (int x = 4; x <= 10; x++) add(Ids.CABLE, x, 200, 2);
            add(Ids.BULB, 10, 200, 3); // on the cable alone
        }, 1500, () -> onWorld(() -> {
            grid.flush();
            return joined("battery to wire", battery, wire, "WIRE plus")
                    .plus(joined("battery to cable", battery, new BlockPos(4, 200, 2), "CABLE_A plus", "CABLE_B minus"))
                    .plus(joined("lamp to wire", lamp, wire, "WIRE a"))
                    .plus(joined("lamp to cable", lamp, tee, "CABLE_A a", "CABLE_B b"))
                    .plus(joined("second lamp to cable", second, new BlockPos(10, 200, 2), "CABLE_A a", "CABLE_B b"));
        }).thenCompose(o -> reading(lamp, "power", 0.5, 1e4).thenApply(o::plus))
                .thenCompose(o -> reading(second, "power", 0.5, 1e4).thenApply(o::plus)));

        // the turbine lies along x from 8 to 11; cables on the east half of its length
        BlockPos[] at = new BlockPos[5];
        step("a medium turbine feeds a 3-phase cable and two 1-phase cables", () -> {
            BlockPos origin = new BlockPos(8, 200, 12);
            add(Ids.GENERATOR + "_Medium", 8, 200, 12);
            int east = 8, north = 12, south = 12;
            for (BlockPos c : grid.view.at(origin).cells()) {
                east = Math.max(east, 8 + c.x());
                north = Math.min(north, 12 + c.z());
                south = Math.max(south, 12 + c.z());
            }
            String three = find(ElementKind.CABLE, 3);
            at[0] = origin;
            at[1] = new BlockPos(east, 200, south + 1);
            at[2] = new BlockPos(east - 1, 200, south + 1);
            at[3] = new BlockPos(east, 200, north - 1);
            at[4] = new BlockPos(east + 2, 200, north);
            add(three, east, 200, south + 1);
            add(three, east, 200, south + 2);
            add(Ids.CABLE, east - 1, 200, south + 1);
            for (int x = east; x <= east + 2; x++) add(Ids.CABLE, x, 200, north - 1);
            add(Ids.RESISTOR, east + 2, 200, north);
            grid.actions().setState(at[4], ElementKind.RESISTOR, "R1000"); // no turbine burns it
            add(Ids.FLOW_SOURCE, 7, 200, 12);
            add(Ids.DRAIN, east + 1, 200, 12);
            grid.flush();
            grid.core.setPhase(new BlockPos(east, 200, north), Face.NORTH, 2);
        }, 2500, () -> onWorld(() -> {
            grid.flush();
            return joined("3-phase cable", at[0], at[1], "CABLE_A L1", "CABLE_L2 L2", "CABLE_L3 L3", "CABLE_B N")
                    .plus(joined("1-phase cable", at[0], at[2], "CABLE_A L1", "CABLE_B N"))
                    .plus(joined("1-phase cable set to L2", at[0], at[3], "CABLE_A L2", "CABLE_B N"))
                    .plus(joined("resistor", at[4], new BlockPos(at[4].x(), 200, at[4].z() - 1), "CABLE_A a", "CABLE_B b"))
                    .plus(joined(at[1], at[2]).isEmpty() ? Outcome.OK : Outcome.fail("the cables of 3 and 1 phases join"));
        }).thenCompose(o -> thirds(at[1]).thenApply(o::plus))
                .thenCompose(o -> reading(at[4], "power", 0.1, 1e4).thenApply(o::plus)));

        BlockPos a = new BlockPos(3, 200, 22), b = new BlockPos(15, 200, 22);
        step("a line hangs between two poles", () -> {
            String pole = find(ElementKind.POLE, 3);
            add(pole, 3, 200, 22);
            add(pole, 15, 200, 22);
            grid.flush();
            String why = grid.graph().cannotHang(a, b, 3);
            if (why != null) throw new IllegalStateException(why);
            grid.core.hang(a, b, 3);
            grid.showLines();
        }, () -> onWorld(() -> {
            grid.flush();
            List<BlockGraph.Line> lines = grid.graph().lines(a);
            if (lines.size() != 1) return Outcome.fail(lines.size() + " lines at the pole, expected 1");
            ElementSpec e = grid.graph().element(lines.get(0));
            int links = grid.graph().links(e.id()).size(), pieces = grid.lines.standing();
            Outcome o = links == 8 ? Outcome.note("8 conductors joined over " + fmt(e.param("length")) + " m") : Outcome.fail(links + " links of the line, expected 8");
            // without a player the section may have fallen asleep since, and its pieces with it; refresh puts them back
            int made = grid.lines.made();
            return o.plus(made > 0 ? Outcome.note(made + " pieces made, " + pieces + " standing") : Outcome.fail("the line shows nothing: " + grid.lines.state()));
        }).thenCompose(o -> onWorld(() -> grid.graph().element(grid.graph().lines(a).get(0)).id())
                .thenCompose(id -> grid.core.query(new GridQuery.Element(id)))
                .thenApply(r -> o.plus(r.kind() == ElementKind.LINE ? Outcome.OK : Outcome.fail("the engine has a " + r.kind())))));
        step("the line goes with its pole", () -> {
            for (BlockGraph.Line l : grid.graph().lines(b)) grid.lines.burnt(l); // so that no cable drops
            take(b);
        }, () -> onWorld(() -> {
            grid.flush();
            int lines = grid.graph().lines(a).size(), pieces = grid.lines.standing();
            return lines == 0 && pieces == 0 ? Outcome.OK : Outcome.fail(lines + " lines and " + pieces + " pieces are left");
        }));

        BlockPos pipe = new BlockPos(20, 200, 28), torn = new BlockPos(21, 200, 28), end = new BlockPos(22, 200, 28);
        step("a pipe tears open in one block", () -> {
            for (int x = 20; x <= 22; x++) add(Ids.PIPE, x, 200, 28);
            grid.flush();
            grid.actions().perform(new WorldAction.Rupture(grid.graph().elementAt(torn).id(), torn, "Self test: a pipe tears"));
        }, () -> onWorld(() -> {
            grid.flush();
            BlockView.Info info = grid.view.at(torn);
            if (info == null) return Outcome.fail("the torn block is gone (is there a block " + Ids.PIPE + Ids.RUPTURED + "?)");
            BlockGraph g = grid.graph();
            Outcome o = info.params().getOrDefault("ruptured", 0.0) == 1 ? Outcome.OK : Outcome.fail("the block is whole");
            o = o.plus(Integer.bitCount(grid.view.shown(torn)) == 2 ? Outcome.OK : Outcome.fail("its shape has changed"));
            if (g.elementAt(torn) == g.elementAt(pipe)) o = o.plus(Outcome.fail("it still belongs to the pipe"));
            return o.plus(joined(torn, pipe).size() == 1 && joined(torn, end).size() == 1 ? Outcome.note("joined to both sides")
                    : Outcome.fail("not joined to both sides"));
        }));
        step("the wrench mends it", () -> {
            if (!grid.actions().mend(torn)) throw new IllegalStateException("cannot mend it");
        }, () -> onWorld(() -> {
            grid.flush();
            ElementSpec e = grid.graph().elementAt(torn);
            return e != null && e.blocks().size() == 3 ? Outcome.OK : Outcome.fail("the three blocks are not one pipe again: " + e);
        }));
        step("the phases tests are removed", () -> {
            for (BlockPos p : put) take(p);
        }, () -> onWorld(() -> {
            grid.flush();
            int now = grid.graph().elementCount();
            return now == before ? Outcome.OK : Outcome.fail(now + " elements, " + before + " before");
        }));
    }

    /** A full opaque block of the game that takes wires in. */
    private static final String HOST = "Rock_Stone";

    /** Every chain block of `at` shows the arms the graph wants, and straight pipes their flanges. */
    private Outcome shapes(BlockPos... at) {
        Outcome o = Outcome.OK;
        int straight = 0;
        for (BlockPos p : at) {
            int want = grid.graph().wanted(p), shown = grid.view.shown(p), flanges = grid.graph().flanges(p);
            if (shown != want) o = o.plus(Outcome.fail(p + " shows the faces " + faces(shown) + ", expected " + faces(want)));
            if (flanges < 0) continue;
            List<Shapes.Look> looks = grid.shapes.looks(grid.graph().info(p).block());
            if (looks.stream().noneMatch(l -> l.arms() == want && l.flanges() == 0)) return o.plus(Outcome.note("no states without flanges: not checked"));
            BlockSection s = blockSection(p);
            int id = s.get(p.x(), p.y(), p.z()), rotation = s.getRotationIndex(p.x(), p.y(), p.z());
            if (looks.stream().noneMatch(l -> l.id() == id && l.rotation() == rotation && l.flanges() == flanges))
                o = o.plus(Outcome.fail(p + " is " + grid.view.blockType(p).getId() + ", expected flanges " + faces(flanges)));
            straight++;
        }
        return straight == 0 ? o : o.plus(Outcome.note("flanges of " + straight + " straight pipes"));
    }

    private static String faces(int bits) {
        StringBuilder s = new StringBuilder();
        for (Face f : Face.values()) if ((bits & f.bit) != 0) s.append(f.name().charAt(0));
        return s.isEmpty() ? "none" : s.toString();
    }

    private void cut(BlockPos at, Face face, boolean cut) {
        grid.core.setCut(at, face, cut);
        grid.shapes.fix(List.of(at, at.offset(face)));
    }

    /** Places a full block into the cell of a wire as the server does for a player. */
    private void bury(BlockPos at) {
        BlockType host = BlockType.getAssetMap().getAsset(HOST);
        if (!WorldBlocks.host(host)) throw new IllegalStateException(HOST + " is no full block");
        grid.embedding.place(at, new ItemStack(HOST, 1));
        set(at, BlockType.getAssetMap().getIndex(HOST), host);
    }

    /** The whole way of a player's click: the server's own placing, with our listener in it. */
    private void click(BlockPos at) {
        var chunks = grid.world.getChunkStore().getStore();
        var entities = grid.world.getEntityStore().getStore();
        Ref<EntityStore> hand = Displays.block(entities, new Vector3d(at.x() + 0.5, at.y() + 3, at.z() + 0.5), new Rotation3f(0, 0, 0), HOST);
        try {
            if (!BlockPlaceUtils.placeBlock(hand, new ItemStack(HOST, 1), HOST, new SimpleItemContainer((short) 1), new Vector3i(0, 1, 0), new Vector3i(at.x(), at.y(), at.z()),
                    new BlockRotation(), (byte) 0, false, grid.view.section(at.x(), at.y(), at.z()), chunks, entities, false, false, false))
                throw new IllegalStateException("the server refuses the block at " + at);
        } finally {
            entities.removeEntity(hand, RemoveReason.REMOVE);
        }
    }

    private Outcome inside(BlockPos at) {
        BlockType there = grid.view.blockType(at);
        return !HOST.equals(there.getId()) ? Outcome.fail("the cell holds " + there.getId())
                : grid.graph().embedded(at) ? Outcome.OK : Outcome.fail("the graph lost the wire in it");
    }

    private void joints() {
        BlockPos[] pipes = new BlockPos[8];
        for (int i = 0; i < 8; i++) pipes[i] = new BlockPos(2 + i, 200, 4);
        BlockPos left = pipes[3], right = pipes[4], beside = new BlockPos(left.x(), 200, 5);
        step("a row of pipes has a flange at every second joint", () -> {
            put.clear();
            for (BlockPos p : pipes) add(Ids.PIPE, p.x(), p.y(), p.z());
        }, () -> onWorld(() -> {
            grid.flush();
            return shapes(pipes);
        }));
        step("a cut parts the pipe and shows", () -> cut(left, Face.EAST, true), () -> onWorld(() -> {
            grid.flush();
            return shapes(pipes).plus(grid.graph().elementAt(left) != grid.graph().elementAt(right) && joined(left, right).isEmpty() ? Outcome.OK
                    : Outcome.fail("still joined"));
        }));
        step("a new pipe beside it joins, the cut stays", () -> add(Ids.PIPE, beside.x(), beside.y(), beside.z()), () -> onWorld(() -> {
            grid.flush();
            // the cut end and the new pipe make one bend, so one element
            return shapes(pipes).plus(shapes(beside)).plus(grid.graph().elementAt(left) == grid.graph().elementAt(beside) ? Outcome.OK : Outcome.fail("the new pipe is not joined"))
                    .plus(grid.graph().cut(left, Face.EAST) ? Outcome.OK : Outcome.fail("the cut is gone"));
        }));
        step("the cut is mended", () -> cut(right, Face.WEST, false), () -> onWorld(() -> {
            grid.flush();
            return shapes(pipes).plus(joined(left, right).size() == 1 ? Outcome.OK : Outcome.fail("not joined again"));
        }));

        BlockPos near = new BlockPos(4, 200, 10), wire = new BlockPos(5, 200, 10), after = new BlockPos(6, 200, 10), lamp = new BlockPos(7, 200, 10);
        BlockPos wall = new BlockPos(5, 200, 11), end = new BlockPos(13, 200, 10);
        step("a stone takes the wire of a lamp in, and the lamp stays on", () -> {
            add(Ids.GROUND, 2, 200, 10);
            add(Ids.BATTERY, 3, 200, 10);
            for (BlockPos p : List.of(near, wire, after)) add(Ids.WIRE, p.x(), p.y(), p.z());
            add(Ids.BULB, 7, 200, 10);
            add(Ids.GROUND, 8, 200, 10);
            add(Ids.WIRE, 12, 200, 10);
            add(Ids.WIRE, 13, 200, 10);
            bury(wire);
            click(end);
        }, 1500, () -> onWorld(() -> {
            grid.flush();
            // without a player the section falls asleep, and only one that ticks shows pieces: wake it and draw at once
            ensureTicking();
            grid.embedding.refresh();
            int ends = grid.embedding.stubs.made();
            return inside(wire).plus(inside(end)).plus(shapes(near, after))
                    .plus(ends > 0 ? Outcome.note(ends + " wire ends stick out") : Outcome.fail("no wire end sticks out: " + grid.embedding.stubs.state()));
        }).thenCompose(o -> reading(lamp, "power", 0.5, 1e4).thenApply(o::plus)));
        boolean hasSwitch = BlockType.getAssetMap().getAsset(Ids.WALL_SWITCH) != null;
        if (!hasSwitch) out.accept("no block " + Ids.WALL_SWITCH + ": the wall switch is not tested");
        else {
            step("a wall switch on the stone turns the lamp off", () -> add(Ids.WALL_SWITCH, wall.x(), wall.y(), wall.z()), 1500, () -> onWorld(() -> {
                grid.flush();
                return wire.equals(grid.graph().host(wall)) ? Outcome.OK : Outcome.fail("it hangs on " + grid.graph().host(wall));
            }).thenCompose(o -> reading(lamp, "power", 0, 0.01).thenApply(o::plus)));
            step("and on again", () -> {
                if (!grid.actions().setState(wall, ElementKind.WALL_SWITCH, "On")) throw new IllegalStateException("cannot switch it");
                grid.core.update(List.of(wall)); // as a click does
            }, 1500, () -> reading(lamp, "power", 0.5, 1e4));
        }
        step("breaking the stones brings the wires back", () -> {
            for (BlockPos p : List.of(wire, end)) set(p, BlockType.EMPTY_ID, BlockType.EMPTY);
        }, 1000, () -> onWorld(() -> {
            grid.flush();
            Outcome o = shapes(near, wire, after, end);
            for (BlockPos p : List.of(wire, end))
                if (grid.view.at(p) == null || grid.graph().embedded(p)) o = o.plus(Outcome.fail("no wire at " + p + ": " + grid.view.blockType(p).getId()));
            int ends = grid.embedding.stubs.standing();
            return ends == 0 ? o : o.plus(Outcome.fail(ends + " wire ends are left"));
        }).thenCompose(o -> reading(lamp, "power", 0.5, 1e4).thenApply(o::plus)));
        BlockPos use = new BlockPos(5, 200, 13), into = new BlockPos(9, 200, 13);
        step("a click on a wire puts the block around it; a wire goes into a block that stands", () -> {
            add(Ids.WIRE, use.x(), use.y(), use.z());
            add(Ids.WIRE, 4, 200, 13);
            grid.flush();
            String why = grid.embedding.around(use, new ItemStack(HOST, 1));
            if (why != null) throw new IllegalStateException(why);
            BlockType host = BlockType.getAssetMap().getAsset(HOST);
            set(into, BlockType.getAssetMap().getIndex(HOST), host);
            add(Ids.WIRE, 8, 200, 13);
            put.add(into);
            grid.flush();
            why = grid.embedding.into(into, new ItemStack(Ids.WIRE, 1));
            if (why != null) throw new IllegalStateException(why);
        }, () -> onWorld(() -> {
            grid.flush();
            Outcome o = inside(use).plus(inside(into));
            BlockPos lone = new BlockPos(4, 200, 13), other = new BlockPos(8, 200, 13);
            if (grid.graph().elementAt(use) != grid.graph().elementAt(lone)) o = o.plus(Outcome.fail("the wire in " + use + " is parted: " + grid.graph().elementAt(use) + " / " + grid.graph().elementAt(lone) + ", shapes " + grid.graph().wanted(use) + " " + grid.graph().wanted(lone) + ", " + grid.graph().info(lone) + " in the world " + grid.view.blockType(lone).getId() + " and at 12: " + grid.view.blockType(new BlockPos(12, 200, 10)).getId()));
            if (grid.graph().elementAt(into) != grid.graph().elementAt(other)) o = o.plus(Outcome.fail("the wire in " + into + " is not joined"));
            String twice = grid.embedding.into(into, new ItemStack(Ids.WIRE, 1)), none = grid.embedding.around(new BlockPos(2, 200, 13), new ItemStack(HOST, 1));
            return twice != null && none != null ? o : o.plus(Outcome.fail("it does not refuse a second wire or an empty cell"));
        }));
        step("breaking these blocks brings their wires back too", () -> {
            for (BlockPos p : List.of(use, into)) set(p, BlockType.EMPTY_ID, BlockType.EMPTY);
        }, 1000, () -> onWorld(() -> {
            grid.flush();
            return shapes(use, into);
        }));
        clicks();
        crank();
        needles();
        step("the joints tests are removed", () -> {
            for (BlockPos p : put) take(p);
        }, () -> onWorld(() -> {
            grid.flush();
            int now = grid.graph().elementCount();
            return now == before ? Outcome.OK : Outcome.fail(now + " elements, " + before + " before");
        }));
    }

    /** One click on a wire places one block, also while the button stays pressed. */
    private void clicks() {
        step("one click places one block", () -> { }, () -> onWorld(() -> {
            ensureTicking();
            Store<EntityStore> store = grid.world.getEntityStore().getStore();
            Ref<EntityStore> who = Displays.model(store, new Vector3d(5.5, 202, 10.5), new Rotation3f(), Ids.PIN_RED, 1);
            try {
                ChunkGrid main = ChunkGrid.getParentChunkGrid(world.getChunkStore().getStore(), section(new BlockPos(5, 203, 10)));
                boolean[] refused = new boolean[2];
                for (int i = 0; i < 2; i++) {
                    if (i == 1) grid.embedding.clicked(who);
                    PlaceBlockEvent e = new PlaceBlockEvent(main, new ItemStack(HOST, 1), new Vector3i(5, 203, 10), RotationTuple.NONE);
                    store.invoke(who, e);
                    refused[i] = e.isCancelled();
                }
                return !refused[0] && refused[1] ? Outcome.OK : Outcome.fail("refused before the click on the wire: " + refused[0] + ", after it: " + refused[1]);
            } finally {
                store.removeEntity(who, RemoveReason.REMOVE);
            }
        }));
    }

    /** What the clients are told about a machine that was broken while it turned. */
    private void crank() {
        BlockPos at = new BlockPos(12, 200, 13);
        long[] changes = new long[1];
        Runnable use = () -> grid.core.submit(new GridEdit.AddFuel(grid.graph().elementAt(at).id(), Dispatch.CRANK_SECONDS));
        step("a hand crank turns", () -> {
            add(Ids.HAND_CRANK, at.x(), at.y(), at.z());
            grid.flush();
            use.run();
        }, 500, () -> onWorld(() -> grid.spin.told(at) > 0 ? Outcome.note("speed " + grid.spin.told(at)) : Outcome.fail("speed " + grid.spin.told(at))));
        step("it stops when nobody turns it on", () -> { }, 3000, () -> onWorld(() -> grid.spin.told(at) == 0 ? Outcome.OK : Outcome.fail("speed " + grid.spin.told(at))));
        step("it turns again", use, 500, () -> onWorld(() -> {
            changes[0] = grid.spin.changes(at);
            return grid.spin.told(at) > 0 ? Outcome.OK : Outcome.fail("speed " + grid.spin.told(at));
        }));
        step("it breaks while it turns", () -> take(at), 1000, () -> onWorld(() -> grid.spin.speed(at) == 0 ? Outcome.OK : Outcome.fail("speed " + grid.spin.speed(at))));
        step("placed again, it stands still", () -> add(Ids.HAND_CRANK, at.x(), at.y(), at.z()), 1000, () -> onWorld(() -> {
            String text = "speed " + grid.spin.told(at) + ", change " + grid.spin.changes(at) + " after " + changes[0];
            return grid.spin.told(at) == 0 && grid.spin.changes(at) > changes[0] ? Outcome.note(text) : Outcome.fail(text);
        }));
    }

    /** Needles follow the pressure, and fittings show where something is connected. */
    private void needles() {
        BlockPos source = new BlockPos(3, 200, 7), gauge = new BlockPos(4, 200, 7), drain = new BlockPos(3, 200, 8);
        BlockPos seen = new BlockPos(4, 200, 8);
        double[] first = new double[1];
        step("needles stand at the pressure", () -> {
            add(Ids.PRESSURE_SOURCE, 3, 200, 7);
            add(Ids.GAUGE, 4, 200, 7);
            grid.dials.watching.add(new Vector3d(seen.x(), seen.y(), seen.z()));
            grid.core.setSetting(source, 5);
        }, 4000, () -> onWorld(() -> {
            ensureTicking();
            grid.dials.tick();
            first[0] = grid.dials.shown(gauge);
            Map<DialFace.Type, Integer> parts = grid.dials.count(source);
            String text = "gauge " + first[0] + ", parts " + parts + ", " + grid.dials.count(gauge);
            return first[0] > 0 && grid.dials.count(gauge).getOrDefault(DialFace.Type.NEEDLE, 0) == 1 && parts.getOrDefault(DialFace.Type.FITTING, 0) == 1
                    ? Outcome.note(text) : Outcome.fail(text);
        }));
        step("they follow when it changes, and a new pipe gets its flange", () -> {
            grid.core.setSetting(source, 40);
            add(Ids.DRAIN, 3, 200, 8);
        }, 4000, () -> onWorld(() -> {
            ensureTicking();
            grid.dials.tick();
            double now = grid.dials.shown(gauge);
            int fittings = grid.dials.count(source).getOrDefault(DialFace.Type.FITTING, 0);
            String text = "gauge " + now + ", " + fittings + " flanges";
            return now > 1.5 * first[0] && fittings == 2 ? Outcome.note(text) : Outcome.fail(text);
        }));
        BlockPos lamp = new BlockPos(5, 201, 8);
        step("a lamp gets its fitting for a wire from below, and only that one", () -> {
            add(Ids.WIRE, 5, 200, 8);
            add(Ids.BULB, 5, 201, 8);
        }, 3000, () -> onWorld(() -> {
            ensureTicking();
            grid.dials.tick();
            int fittings = grid.dials.count(lamp).getOrDefault(DialFace.Type.FITTING, 0);
            return fittings == 1 ? Outcome.OK : Outcome.fail(fittings + " fittings");
        }));
        BlockPos panel = new BlockPos(3, 203, 4), wire = new BlockPos(4, 203, 4);
        step("a solar panel has no cable while nothing is connected", () -> add(Ids.SOLAR_PANEL, 3, 203, 4), 2000, () -> leads(panel, 0));
        step("it gets one where a wire is laid", () -> add(Ids.WIRE, 4, 203, 4), 3000, () -> leads(panel, 1));
        step("and loses it with the wire", () -> take(wire), 3000, () -> leads(panel, 0));
        step("200 needles in motion cost little time", () -> {
            for (int i = 0; i < 200; i++) add(Ids.GAUGE, 8 + i % 10, 200 + i / 100, 2 + i / 10 % 10);
            add(Ids.PRESSURE_SOURCE, 7, 200, 2);
        }, 4000, () -> onWorld(() -> {
            ensureTicking();
            long start = System.nanoTime();
            for (int i = 0; i < 100; i++) grid.dials.tick();
            double ms = (System.nanoTime() - start) / 1e8;
            int shown = 0;
            for (int i = 0; i < 200; i++) shown += grid.dials.count(new BlockPos(8 + i % 10, 200 + i / 100, 2 + i / 10 % 10)).getOrDefault(DialFace.Type.NEEDLE, 0);
            String text = String.format(java.util.Locale.ROOT, "%d needles, %.2f ms per tick", shown, ms);
            return shown == 200 && ms < 2 ? Outcome.note(text) : Outcome.fail(text);
        }));
        step("without anyone near they are gone", () -> grid.dials.watching.clear(), 2000, () -> onWorld(() -> {
            int left = grid.dials.count(source).size() + grid.dials.count(gauge).size();
            return left == 0 ? Outcome.OK : Outcome.fail(left + " are left");
        }));
    }

    private CompletableFuture<Outcome> leads(BlockPos at, int wanted) {
        return onWorld(() -> {
            ensureTicking();
            grid.dials.tick();
            int fittings = grid.dials.count(at).getOrDefault(DialFace.Type.FITTING, 0);
            return fittings == wanted ? Outcome.OK : Outcome.fail(fittings + " cables");
        });
    }

    /** The multimeter without a player: what it needs in the game's assets, what it reads, and the analyzer's drawing. */
    private void meter() {
        step("the multimeter has its six positions, its plates and its leads", () -> put.clear(), () -> onWorld(() -> {
            List<String> missing = new ArrayList<>();
            ItemStack held = new ItemStack(Ids.MULTIMETER, 1);
            for (GridEdit.MeterMode m : GridEdit.MeterMode.values()) {
                if (Multimeters.mode(held) != m) missing.add("position " + m);
                for (int pins = 0; pins < 4; pins++) {
                    ItemStack some = Multimeters.holding(held, (pins & 1) != 0, (pins & 2) != 0);
                    if (Multimeters.mode(some) != m || pins != 3 && some.getItemId().equals(held.getItemId())) missing.add("pins " + pins + " at " + m);
                    if (!Multimeters.holding(some, true, true).getItemId().equals(held.getItemId())) missing.add("pins back at " + m);
                }
                held = Multimeters.turned(held);
            }
            if (!Ids.MULTIMETER.equals(held.getItemId())) missing.add("the way back to the first position");
            Set<String> plates = new TreeSet<>(MeterFace.fuse(GridEdit.MeterMode.DC_AMPS).signs());
            plates.addAll(MeterFace.over(GridEdit.MeterMode.OHMS).signs());
            plates.addAll(MeterFace.open(GridEdit.MeterMode.OHMS).signs());
            for (double v : new double[]{-1.111, 22.22, 333.3, 4444, 5555e3, 0.6666, 77777, 8.888, 99.99, 0})
                for (GridEdit.MeterMode m : List.of(GridEdit.MeterMode.DC_AMPS, GridEdit.MeterMode.OHMS)) plates.addAll(MeterFace.of(m, v).signs());
            for (String s : plates) if (EntityEffect.getAssetMap().getAsset(Ids.METER_SIGN + s) == null) missing.add("plate " + s);
            for (String pin : List.of(Ids.PIN_BLACK, Ids.PIN_RED)) if (ModelAsset.getAssetMap().getAsset(pin) == null) missing.add(pin);
            MeterLead.beam(true);
            MeterLead.beam(false);
            return missing.isEmpty() ? Outcome.note(plates.size() + " plates") : Outcome.fail("missing: " + missing);
        }));
        step("each way to show the value works on a stand-in and leaves nothing behind", () -> { }, () -> onWorld(() -> {
            ensureTicking();
            Store<EntityStore> store = grid.world.getEntityStore().getStore();
            Vector3d at = new Vector3d(5.5, 203, 10.5);
            Ref<EntityStore> who = Displays.model(store, at, new Rotation3f(), Ids.PIN_RED, 1);
            MeterScreen screen = new MeterScreen();
            List<String> bad = new ArrayList<>();
            try {
                for (MeterScreen.Kind k : MeterScreen.Kind.values()) for (double v : new double[]{230.4, 1.234}) {
                    MeterFace f = MeterFace.of(GridEdit.MeterMode.DC_VOLTS, v);
                    Object model = store.getComponent(who, ModelComponent.getComponentType());
                    screen.show(store, who, at, k, f);
                    BeamComponent beams = store.getComponent(who, BeamComponent.getComponentType());
                    int bars = beams == null ? 0 : beams.getBeams().size();
                    if (bars != (k == MeterScreen.Kind.BEAMS ? f.bars().size() : 0)) bad.add(k + ": " + bars + " bars");
                    boolean own = screen.entity() != null && screen.entity().isValid();
                    if (own != (k == MeterScreen.Kind.MOUNTED)) bad.add(k + ": display of its own " + own);
                    if (own && store.getComponent(screen.entity(), ModelComponent.getComponentType()).getModel().getAttachments().length != f.signs().size()) bad.add(k + ": digits");
                    if (own && store.getComponent(screen.entity(), MountedComponent.getComponentType()) == null) bad.add(k + ": not on the hand");
                    if (store.getComponent(who, ModelComponent.getComponentType()) != model) bad.add(k + ": the holder's model changed");
                }
                screen.show(store, who, at, MeterScreen.Kind.MOUNTED, MeterFace.open(GridEdit.MeterMode.OHMS));
                Ref<EntityStore> last = screen.entity();
                screen.show(store, who, at, MeterScreen.Kind.BEAMS, MeterFace.open(GridEdit.MeterMode.OHMS));
                screen.hide(store, who);
                if (last.isValid()) bad.add("the display stays");
                if (!store.getComponent(who, BeamComponent.getComponentType()).isEmpty()) bad.add("bars stay");
                return bad.isEmpty() ? Outcome.OK : Outcome.fail(String.join(", ", bad));
            } finally {
                store.removeEntity(who, RemoveReason.REMOVE);
            }
        }));
        BlockPos battery = new BlockPos(3, 200, 10), near = new BlockPos(4, 200, 10), wire = new BlockPos(5, 200, 10), after = new BlockPos(6, 200, 10),
                end = new BlockPos(8, 200, 10);
        step("it reads the volts of a lamp, and no ohms while there is power", () -> {
            add(Ids.GROUND, 2, 200, 10);
            add(Ids.BATTERY, 3, 200, 10);
            for (BlockPos p : List.of(near, wire, after)) add(Ids.WIRE, p.x(), p.y(), p.z());
            add(Ids.BULB, 7, 200, 10);
            add(Ids.GROUND, 8, 200, 10);
        }, () -> measured(GridEdit.MeterMode.DC_VOLTS, wire, end, false, 5, 50)
                .thenCompose(o -> measured(GridEdit.MeterMode.AC_VOLTS, wire, end, false, 0, 0.01).thenApply(o::plus))
                .thenCompose(o -> measured(GridEdit.MeterMode.OHMS, wire, end, true, 0, 0).thenApply(o::plus)));
        step("the analyzer draws it", () -> { }, () -> onWorld(() -> {
            BlockGraph g = grid.graph();
            List<ElementSpec> net = ToolInteraction.network(g, g.elementAt(battery), 100);
            return net;
        }).thenApply(net -> {
            List<Reading> none = new ArrayList<>(Collections.nCopies(net.size(), null));
            String all = String.join(" / ", NetworkMap.draw(net, grid.graph()::links, none, NetworkMap.Glyphs.PLAIN));
            return all.contains("Battery 1") && all.contains("Wire x3 - Bulb 1") ? Outcome.note(all) : Outcome.fail(all);
        }));
        step("in place of a wire it reads the current", () -> take(wire),
                () -> measured(GridEdit.MeterMode.DC_AMPS, near, after, false, 0.01, 10));
        step("the meter tests are removed", () -> {
            grid.core.submit(new GridEdit.StopMeasure(TESTER));
            for (BlockPos p : put) take(p);
        }, () -> onWorld(() -> {
            grid.flush();
            int now = grid.graph().elementCount();
            return now == before ? Outcome.OK : Outcome.fail(now + " elements, " + before + " before");
        }));
    }

    private static final UUID TESTER = new UUID(0x4859L, 0x54454348L);

    /** Puts the red pin of a multimeter at one block and the black one at another and compares what it shows. */
    private CompletableFuture<Outcome> measured(GridEdit.MeterMode mode, BlockPos red, BlockPos black, boolean over, double lo, double hi) {
        return onWorld(() -> {
            grid.flush();
            MeterPin.Contact a = MeterPin.contacts(grid.graph().elementAt(red), MeterPin.middle(red, null)).get(0);
            MeterPin.Contact b = MeterPin.contacts(grid.graph().elementAt(black), MeterPin.middle(black, null)).get(0);
            grid.core.submit(new GridEdit.Measure(TESTER, mode, a.spec().id(), a.port().index(), b.spec().id(), b.port().index(), true));
            return null;
        }).thenCompose(v -> grid.core.query(new GridQuery.Meter(TESTER))).thenApply(r -> {
            String text = mode + " " + MeterFace.of(mode, r).text();
            double x = r.values().get("value");
            boolean ok = r.values().get("connected") > 0.5 && r.values().get("over") > 0.5 == over && (over || x >= lo && x <= hi);
            return ok ? Outcome.note(text) : Outcome.fail(text + ", expected " + (over ? "0L" : lo + " to " + hi) + " (" + r.values() + ")");
        });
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
        return onWorld(() -> grid.view.at(at).kind().id).thenCompose(name -> range(rel(at), key, lo, hi, name));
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
                            throw new IllegalStateException("the test area is not empty at " + a + " (run '/hytech selftest clear' after a build)");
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
            if (info != null) for (Face f : Face.values()) if ((grid.view.shown(a) & f.bit) != 0) faces.append(f.name().charAt(0));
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
            // ours = the block type carries our component (shape and state variants have other ids, like "*HyTech_Pipe_...")
            BlockType now = BlockType.getAssetMap().getAsset(blockSection(a).get(a.x(), a.y(), a.z()));
            if (WorldBlocks.hytech(now) == null) continue;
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
