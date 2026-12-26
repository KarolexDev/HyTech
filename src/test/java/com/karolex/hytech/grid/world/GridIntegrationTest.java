package com.karolex.hytech.grid.world;

import static com.karolex.hytech.grid.world.MemoryView.p;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.ElementSpec;
import com.karolex.hytech.grid.api.EngineStats;
import com.karolex.hytech.grid.api.Face;
import com.karolex.hytech.grid.api.GridEdit;
import com.karolex.hytech.grid.api.GridQuery;
import com.karolex.hytech.grid.api.Link;
import com.karolex.hytech.grid.api.PortSpec;
import com.karolex.hytech.grid.api.Reading;
import com.karolex.hytech.grid.api.WorldAction;
import com.karolex.hytech.grid.sim.SimEngineFactory;

/**
 * The block graph and the real engine together, without a server. Blocks are placed and broken as
 * in the world (the position and its neighbours are re-read), and after every change the engine
 * must hold exactly the graph's elements and links, and the graph must equal one rebuilt from
 * scratch from the same blocks.
 */
class GridIntegrationTest {
    private final MemoryView view = new MemoryView();
    private final BlockGraph graph = new BlockGraph(view);
    private final List<String> log = Collections.synchronizedList(new ArrayList<>());
    private final List<WorldAction> actions = Collections.synchronizedList(new ArrayList<>());
    private GridCore core;

    @BeforeEach
    void start() {
        core = new GridCore("it", graph, null, false, log::add);
        assertTrue(core.start(new SimEngineFactory(), actions::add));
    }

    @AfterEach
    void stop() {
        core.close();
    }

    /** The same after a device came or went at `pos`: the neighbours of all its cells are re-read. */
    private void changed(BlockPos pos, List<BlockPos> cells) {
        TreeSet<BlockPos> todo = new TreeSet<>();
        todo.add(pos);
        for (BlockPos c : cells) for (Face f : Face.values()) todo.add(c.offset(f));
        core.update(todo);
    }

    /** What the world does after a block changed at `pos`: re-read it and its neighbours. */
    private void changed(BlockPos pos) {
        List<BlockPos> todo = new ArrayList<>();
        todo.add(pos);
        for (Face f : Face.values()) todo.add(pos.offset(f));
        core.update(todo);
    }

    private <R> R ask(GridQuery<R> q) throws Exception {
        return core.query(q).get(10, TimeUnit.SECONDS);
    }

    private double value(BlockPos pos, String key) throws Exception {
        Reading r = ask(new GridQuery.Element(graph.elementAt(pos).id()));
        return r.values().get(key);
    }

    /** Engine and graph agree, and the graph equals one rebuilt from scratch. */
    private void check(String when) throws Exception {
        EngineStats s = ask(new GridQuery.Stats());
        assertEquals(graph.elementCount(), s.elements(), when + ": engine elements");
        assertEquals(graph.linkCount(), s.links(), when + ": engine links");
        for (ElementSpec e : graph.elements())
            assertEquals(e.kind(), ask(new GridQuery.Element(e.id())).kind(), when + ": engine kind of " + e.id());
        assertEquals(view.blocks.keySet(), graph.blocks(), when + ": blocks in the graph");
        BlockGraph fresh = new BlockGraph(view);
        fresh.update(new ArrayList<>(view.blocks.keySet()));
        for (BlockGraph.Line l : graph.lines()) fresh.hang(l.a(), l.b(), l.phases());
        for (BlockPos b : graph.blocks())
            for (Face f : Face.values()) if (graph.phase(b, f) != 1) for (BlockPos c : view.cells(b)) fresh.setPhase(c, f, graph.phase(b, f));
        for (BlockPos b : graph.blocks()) for (Face f : Face.values()) if (graph.cut(b, f)) fresh.setCut(b, f, true);
        assertEquals(shape(fresh), shape(graph), when + ": the graph differs from one rebuilt from scratch");
        assertTrue(log.isEmpty(), when + ": " + log);
    }

    /** The graph without ids: elements (kind, blocks, params, ports) and links between them. */
    private static Map<String, Integer> shape(BlockGraph g) {
        Map<String, Integer> m = new TreeMap<>();
        Map<Long, String> names = new HashMap<>();
        for (ElementSpec e : g.elements()) {
            String n = e.kind() + new TreeSet<>(e.blocks()).toString();
            names.put(e.id(), n);
            List<String> ports = e.ports().stream().map(GridIntegrationTest::port).sorted().toList();
            m.merge("element " + n + " " + new TreeMap<>(e.params()) + " " + ports, 1, Integer::sum);
        }
        for (Link k : g.links()) {
            String a = names.get(k.a()) + ":" + port(port(g.element(k.a()), k.portA()));
            String b = names.get(k.b()) + ":" + port(port(g.element(k.b()), k.portB()));
            m.merge("link " + (a.compareTo(b) < 0 ? a + " ~ " + b : b + " ~ " + a), 1, Integer::sum);
        }
        return m;
    }

    private static PortSpec port(ElementSpec e, int index) {
        return e.ports().stream().filter(q -> q.index() == index).findFirst().orElseThrow();
    }

    private static String port(PortSpec q) {
        return q.block() + "/" + q.face() + "/" + q.conductor() + "/" + q.elevation() + "/" + q.role();
    }

    @Test
    void theSelfTestLayoutWithoutAServer() throws Exception {
        // water line: spring, pipe, pipe, valve, pipe, 2x2 tank
        view.device(ElementKind.SPRING, p(-1, 0, 0), Orientation.NONE);
        view.open(ElementKind.PIPE, p(0, 0, 0)).open(ElementKind.PIPE, p(1, 0, 0));
        view.device(ElementKind.VALVE, p(2, 0, 0), Orientation.NONE);
        view.open(ElementKind.PIPE, p(3, 0, 0));
        for (BlockPos t : List.of(p(4, 0, 0), p(5, 0, 0), p(4, 1, 0), p(5, 1, 0))) view.block(ElementKind.TANK, t);
        for (BlockPos b : new ArrayList<>(view.blocks.keySet())) changed(b);
        check("water line");
        assertEquals(5, graph.elementCount());
        assertEquals(4, graph.linkCount());
        assertEquals(List.of(p(0, 0, 0), p(1, 0, 0)), new ArrayList<>(new TreeSet<>(graph.elementAt(p(0, 0, 0)).blocks())));
        assertEquals(4, graph.elementAt(p(5, 1, 0)).blocks().size());

        Thread.sleep(1000);
        double v1 = value(p(4, 0, 0), "volume");
        assertTrue(v1 > 20, "tank volume " + v1);

        view.look(p(2, 0, 0), "Closed");
        changed(p(2, 0, 0));
        check("valve closed");
        double a = value(p(4, 0, 0), "volume");
        Thread.sleep(500);
        double b = value(p(4, 0, 0), "volume");
        assertEquals(a, b, 0.5, "the tank fills with the valve closed");

        view.clear(p(1, 0, 0));
        changed(p(1, 0, 0));
        check("pipe broken");
        assertEquals(3, graph.linkCount());

        // rising pipe
        for (int y = 0; y < 3; y++) view.open(ElementKind.PIPE, p(0, y, 3));
        for (int y = 0; y < 3; y++) changed(p(0, y, 3));
        check("rising pipe");
        assertEquals(ElementKind.PIPE_COLUMN, graph.elementAt(p(0, 1, 3)).kind());

        // electric loop: battery, wire, resistor, wire back
        view.device(ElementKind.BATTERY, p(0, 0, 6), Orientation.NONE);
        view.open(ElementKind.WIRE, p(1, 0, 6));
        view.device(ElementKind.RESISTOR, p(2, 0, 6), Orientation.NONE);
        List<BlockPos> back = List.of(p(3, 0, 6), p(3, 0, 7), p(3, 0, 8), p(2, 0, 8), p(1, 0, 8), p(0, 0, 8), p(-1, 0, 8),
                p(-1, 0, 7), p(-1, 0, 6));
        for (BlockPos w : back) view.open(ElementKind.WIRE, w);
        for (BlockPos w : List.of(p(0, 0, 6), p(1, 0, 6), p(2, 0, 6))) changed(w);
        for (BlockPos w : back) changed(w);
        check("electric loop");
        assertEquals(back.size(), graph.elementAt(p(3, 0, 8)).blocks().size());
        double i = Math.abs(value(p(2, 0, 6), "current"));
        assertEquals(12.6 / 10.15, i, 0.02, "loop current");

        for (BlockPos x : new ArrayList<>(view.blocks.keySet())) {
            view.clear(x);
            changed(x);
        }
        check("all removed");
        assertEquals(0, graph.elementCount());
    }

    /** Whether the engine can build elements of this kind (it learns new kinds later than the graph). */
    private static boolean built(ElementKind k) throws Exception {
        BlockGraph g = new BlockGraph(new MemoryView().device(k, p(0, 0, 0), Orientation.NONE));
        try (GridCore c = new GridCore("probe", g, null, false, m -> { })) {
            c.start(new SimEngineFactory(), a -> { });
            c.place(p(0, 0, 0));
            return c.query(new GridQuery.Stats()).get(10, TimeUnit.SECONDS).elements() == 1;
        }
    }

    @Test
    void randomPlacingAndBreakingKeepsGraphAndEngineInStep() throws Exception {
        Random rnd = new Random(20261224);
        List<ElementKind> devices = new ArrayList<>();
        for (ElementKind k : ElementKind.values())
            if (k.block != null && k.shape == ElementKind.Shape.DEVICE && (k == ElementKind.WALL_SWITCH || built(k))) devices.add(k);
        assertTrue(devices.size() > 30, "kinds the engine knows: " + devices);
        Set<ElementKind> placed = new HashSet<>();
        int multi = 0, hung = 0, chosen = 0, cuts = 0;
        for (int op = 0; op < 1500; op++) {
            BlockPos pos = p(rnd.nextInt(7), rnd.nextInt(4), rnd.nextInt(7));
            BlockPos there = view.covering(pos);
            String what;
            if (op % 4 == 0) {
                // lines between poles, phases on faces
                List<BlockPos> poles = new ArrayList<>(new TreeSet<>(view.blocks.keySet()));
                poles.removeIf(q -> view.blocks.get(q).kind() != ElementKind.POLE);
                if (rnd.nextInt(6) == 0) core.unhang(pos);
                else if (poles.size() > 1) {
                    BlockPos a = poles.get(rnd.nextInt(poles.size())), b = poles.get(rnd.nextInt(poles.size()));
                    if (!BlockGraph.isEmpty(core.hang(a, b, PortLayout.phases(ElementKind.POLE, view.blocks.get(a).params())))) hung++;
                }
                for (int i = 0; i < 6 && there != null; i++)
                    if (!BlockGraph.isEmpty(core.setPhase(pos, Face.values()[i], 1 + rnd.nextInt(3)))) chosen++;
                for (int i = 0; i < 3; i++) {
                    Face face = Face.values()[rnd.nextInt(6)];
                    if (!BlockGraph.isEmpty(core.setCut(pos, face, !graph.cut(pos, face)))) cuts++;
                }
                check("op " + op + " (lines, phases and cuts)");
            }
            if (there != null && rnd.nextInt(3) > 0) {
                List<BlockPos> cells = view.cells(there);
                view.clear(there);
                changed(there, cells);
                check("op " + op + " (break " + there + ")");
                continue;
            }
            if (there != null && !(there.equals(pos) && view.cells(pos).size() == 1)) continue;
            if (rnd.nextInt(100) < 45) {
                // a device of several cells, where there is room
                ElementKind kind = rnd.nextInt(5) == 0 ? ElementKind.POLE : devices.get(rnd.nextInt(devices.size()));
                BlockView.Info old = view.blocks.remove(pos);
                view.device(kind, pos, Orientation.ofIndex(rnd.nextInt(4)), 1 + rnd.nextInt(3), 1 + rnd.nextInt(3), 1 + rnd.nextInt(2));
                if (rnd.nextInt(3) > 0) view.params(pos, Map.of("phases", 1.0 + rnd.nextInt(3)));
                List<BlockPos> cells = view.cells(pos);
                BlockView.Info mine = view.blocks.remove(pos);
                boolean room = cells.stream().allMatch(c -> view.covering(c) == null);
                if (room) view.blocks.put(pos, mine);
                else if (old != null) view.blocks.put(pos, old);
                if (!room) continue;
                multi++;
                placed.add(kind);
                changed(pos, cells);
                check("op " + op + " (place " + kind + " of " + cells.size() + " cells at " + pos + ")");
                for (BlockPos c : cells) assertEquals(graph.elementAt(pos), graph.elementAt(c), "every cell is the device");
                continue;
            }
            {
                int r = rnd.nextInt(100);
                ElementKind kind;
                if (r < 40) view.open(kind = ElementKind.PIPE, pos);
                else if (r < 55) view.block(kind = ElementKind.TANK, pos);
                else if (r < 70) view.open(kind = ElementKind.WIRE, pos);
                else if (r < 78) view.open(kind = ElementKind.CABLE, pos);
                else view.device(kind = devices.get(rnd.nextInt(devices.size())), pos, Orientation.ofIndex(rnd.nextInt(4)));
                // some chain and tank blocks of another material
                if (kind.shape != ElementKind.Shape.DEVICE && rnd.nextInt(3) == 0)
                    view.params(pos, kind == ElementKind.TANK ? Map.of("burstHead", 20.0) : Map.of("r", 0.03));
                else if (kind == ElementKind.PIPE && rnd.nextInt(5) == 0) view.params(pos, Map.of("ruptured", 1.0));
                else if (kind == ElementKind.CABLE || kind.shape == ElementKind.Shape.DEVICE && rnd.nextInt(2) == 0)
                    view.params(pos, Map.of("phases", 1.0 + rnd.nextInt(3)));
                placed.add(kind);
                what = "place " + kind + " at " + pos;
            }
            changed(pos);
            check("op " + op + " (" + what + ")");
            // the world drives and fuels what is there; the engine must take it in any state
            if (op % 5 == 0)
                for (ElementSpec e : graph.elements()) {
                    if (e.kind().defaults().containsKey("drive")) core.submit(new GridEdit.SetParam(e.id(), "drive", rnd.nextDouble()));
                    if (e.kind().defaults().containsKey("maxFuel")) core.submit(new GridEdit.AddFuel(e.id(), 0.05));
                }
        }
        assertTrue(multi > 50, "several-cell devices placed: " + multi);
        assertTrue(cuts > 10, cuts + " joints cut or joined");
        assertTrue(hung > 15 && chosen > 15, hung + " lines hung, " + chosen + " phases chosen");
        for (ElementKind k : devices) assertTrue(placed.contains(k), k + " was never placed");

        // the snapshot resumes into an engine that holds the same networks
        GridCore.Saved saved = core.saved();
        assertTrue(saved.synced());
        core.close();
        BlockGraph back = BlockGraph.read(graph.write(), view);
        assertEquals(graph.elements(), back.elements());
        assertEquals(graph.links(), back.links());
        assertEquals(graph.lines(), back.lines());
        assertTrue(BlockGraph.isEmpty(back.regroup()));
        core = new GridCore("it", graph, saved.snapshot(), true, log::add);
        assertTrue(core.start(new SimEngineFactory(), actions::add));
        check("after restoring the snapshot");
    }
}
