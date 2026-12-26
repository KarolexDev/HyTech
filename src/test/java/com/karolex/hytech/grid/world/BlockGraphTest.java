package com.karolex.hytech.grid.world;

import static com.karolex.hytech.grid.api.ElementKind.CABLE;
import static com.karolex.hytech.grid.api.ElementKind.PIPE;
import static com.karolex.hytech.grid.api.ElementKind.PIPE_COLUMN;
import static com.karolex.hytech.grid.api.ElementKind.PIPE_JUNCTION;
import static com.karolex.hytech.grid.api.ElementKind.TANK;
import static com.karolex.hytech.grid.api.ElementKind.WIRE;
import static com.karolex.hytech.grid.api.Face.DOWN;
import static com.karolex.hytech.grid.api.Face.EAST;
import static com.karolex.hytech.grid.api.Face.NORTH;
import static com.karolex.hytech.grid.api.Face.SOUTH;
import static com.karolex.hytech.grid.api.Face.UP;
import static com.karolex.hytech.grid.api.Face.WEST;
import static com.karolex.hytech.grid.world.MemoryView.p;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.Conductor;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.ElementSpec;
import com.karolex.hytech.grid.api.Face;
import com.karolex.hytech.grid.api.GridEdit;
import com.karolex.hytech.grid.api.GridEdit.Change;
import com.karolex.hytech.grid.api.Link;
import com.karolex.hytech.grid.api.PortSpec;

class BlockGraphTest {
    private final MemoryView view = new MemoryView();
    private final BlockGraph graph = new BlockGraph(view);
    /** Mirrors the engine: every change is applied to it and checked for consistency. */
    private final FakeEngine engine = new FakeEngine(null);

    private Change place(BlockPos pos) {
        return push(graph.place(pos));
    }

    private Change remove(BlockPos pos) {
        view.clear(pos);
        return push(graph.remove(pos));
    }

    private Change update(BlockPos... pos) {
        return push(graph.update(List.of(pos)));
    }

    private Change push(Change c) {
        engine.submit(c);
        assertMirrors();
        return c;
    }

    /** The engine's elements and links equal the graph's, and a rebuild from scratch gives the same grouping. */
    private void assertMirrors() {
        assertEquals(new HashSet<>(graph.elements()), new HashSet<>(engine.elements.values()));
        assertEquals(new HashSet<>(graph.links()), engine.links);
        assertEquals(graph.linkCount(), engine.links.size());
        BlockGraph fresh = new BlockGraph(pos -> view.blocks.get(pos));
        fresh.rebuildAll(view.blocks.keySet());
        for (BlockGraph.Line l : graph.lines()) fresh.hang(l.a(), l.b(), l.phases());
        for (BlockPos b : graph.blocks()) for (Face f : Face.values()) if (graph.phase(b, f) != 1) fresh.setPhase(b, f, graph.phase(b, f));
        assertEquals(shapes(fresh), shapes(graph));
    }

    /** Elements without ids, links as pairs of (block, face) ports: what must not depend on history. */
    private static Set<String> shapes(BlockGraph g) {
        Set<String> out = new HashSet<>();
        for (ElementSpec s : g.elements()) out.add(s.kind() + " " + s.blocks() + " " + s.ports() + " " + s.params());
        for (Link l : g.links()) {
            PortSpec a = g.element(l.a()).ports().get(l.portA()), b = g.element(l.b()).ports().get(l.portB());
            String x = a.block() + "/" + a.face() + "/" + a.conductor(), y = b.block() + "/" + b.face() + "/" + b.conductor();
            out.add(x.compareTo(y) < 0 ? x + "-" + y : y + "-" + x);
        }
        return out;
    }

    private void pipes(int y, int z, int x0, int x1) {
        for (int x = x0; x <= x1; x++) view.open(PIPE, p(x, y, z));
    }

    private ElementSpec at(int x, int y, int z) {
        ElementSpec s = graph.elementAt(p(x, y, z));
        assertNotNull(s, "no element at " + x + " " + y + " " + z);
        return s;
    }

    private static PortSpec port(ElementSpec s, int i) {
        return s.ports().get(i);
    }

    private static List<BlockPos> row(int y, int z, int x0, int x1) {
        List<BlockPos> out = new ArrayList<>();
        for (int x = x0; x <= x1; x++) out.add(p(x, y, z));
        return out;
    }

    // ------------------------------------------------------------------ chains

    @Test
    void lonePipeHasTwoSealedEnds() {
        view.open(PIPE, p(0, 0, 0));
        Change c = place(p(0, 0, 0));
        assertEquals(1, c.added().size());
        ElementSpec s = c.added().get(0);
        assertEquals(PIPE, s.kind());
        assertEquals(1, s.id());
        assertEquals(WEST, port(s, 0).face());
        assertEquals(EAST, port(s, 1).face());
        assertTrue(graph.sealed(s.id(), 0) && graph.sealed(s.id(), 1));
        assertEquals(0.25, port(s, 0).elevation());
        assertEquals(Conductor.WATER, port(s, 0).conductor());
    }

    @Test
    void extendPipeChain() {
        view.open(PIPE, p(0, 0, 0));
        place(p(0, 0, 0));
        view.open(PIPE, p(1, 0, 0));
        Change c = place(p(1, 0, 0));
        assertEquals(List.of(1L), c.removed());
        assertEquals(1, c.added().size());
        assertEquals(row(0, 0, 0, 1), c.added().get(0).blocks());
        assertEquals(2, c.added().get(0).id());

        view.open(PIPE, p(2, 0, 0));
        c = place(p(2, 0, 0));
        assertEquals(List.of(2L), c.removed());
        ElementSpec s = c.added().get(0);
        assertEquals(row(0, 0, 0, 2), s.blocks());
        assertEquals(p(0, 0, 0), port(s, 0).block());
        assertEquals(WEST, port(s, 0).face());
        assertEquals(p(2, 0, 0), port(s, 1).block());
        assertEquals(EAST, port(s, 1).face());
        assertEquals(1, graph.elementCount());
    }

    @Test
    void joinTwoChains() {
        pipes(0, 0, 0, 1);
        pipes(0, 0, 3, 4);
        graph.rebuildAll(view.blocks.keySet());
        engine.submit(graph.full());
        assertEquals(2, graph.elementCount());
        long a = at(0, 0, 0).id(), b = at(3, 0, 0).id();

        view.open(PIPE, p(2, 0, 0));
        Change c = place(p(2, 0, 0));
        assertEquals(Set.of(a, b), new HashSet<>(c.removed()));
        assertEquals(1, c.added().size());
        assertEquals(row(0, 0, 0, 4), c.added().get(0).blocks());
    }

    @Test
    void splitByRemovingTheMiddle() {
        pipes(0, 0, 0, 4);
        graph.rebuildAll(view.blocks.keySet());
        engine.submit(graph.full());
        long id = at(0, 0, 0).id();

        Change c = remove(p(2, 0, 0));
        assertEquals(List.of(id), c.removed());
        assertEquals(2, c.added().size());
        assertEquals(row(0, 0, 0, 1), c.added().get(0).blocks());
        assertEquals(row(0, 0, 3, 4), c.added().get(1).blocks());
        assertTrue(c.added().get(0).id() > id && c.added().get(1).id() > c.added().get(0).id());
        assertTrue(c.linksAdded().isEmpty());
        assertFalse(graph.contains(p(2, 0, 0)));
    }

    @Test
    void horizontalBendStaysAPipe() {
        view.open(PIPE, p(0, 0, 0)).open(PIPE, p(1, 0, 0)).open(PIPE, p(1, 0, 1));
        Change c = update(p(0, 0, 0), p(1, 0, 0), p(1, 0, 1));
        assertEquals(1, c.added().size());
        ElementSpec s = c.added().get(0);
        assertEquals(PIPE, s.kind());
        assertEquals(List.of(p(0, 0, 0), p(1, 0, 0), p(1, 0, 1)), s.blocks());
        assertEquals(WEST, port(s, 0).face());
        assertEquals(SOUTH, port(s, 1).face());
        assertEquals(p(1, 0, 1), port(s, 1).block());
    }

    @Test
    void verticalRunBecomesAColumnWithItsBends() {
        // a pipe along x at y = 0, up three blocks at x = 1, on along x at y = 2
        view.open(PIPE, p(-1, 0, 0)).open(PIPE, p(0, 0, 0)).open(PIPE, p(1, 0, 0)).open(PIPE, p(1, 1, 0))
                .open(PIPE, p(1, 2, 0)).open(PIPE, p(2, 2, 0)).open(PIPE, p(3, 2, 0));
        update(view.blocks.keySet().toArray(new BlockPos[0]));
        assertEquals(3, graph.elementCount());

        ElementSpec low = at(0, 0, 0), column = at(1, 1, 0), high = at(2, 2, 0);
        assertEquals(PIPE, low.kind());
        assertEquals(row(0, 0, -1, 0), low.blocks());
        assertEquals(PIPE_COLUMN, column.kind());
        assertEquals(List.of(p(1, 0, 0), p(1, 1, 0), p(1, 2, 0)), column.blocks());
        assertEquals(PIPE, high.kind());

        // the column's ends are its bends' side openings
        assertEquals(p(1, 0, 0), port(column, 0).block());
        assertEquals(WEST, port(column, 0).face());
        assertEquals(0.25, port(column, 0).elevation());
        assertEquals(p(1, 2, 0), port(column, 1).block());
        assertEquals(EAST, port(column, 1).face());
        assertEquals(2.25, port(column, 1).elevation());

        List<Link> links = graph.links(column.id());
        assertEquals(2, links.size());
        assertTrue(links.contains(new Link(low.id(), 1, column.id(), 0)));
        assertTrue(links.contains(new Link(column.id(), 1, high.id(), 0)));
    }

    @Test
    void straightColumnHasSealedTopAndBottom() {
        view.open(PIPE, p(0, 0, 0)).open(PIPE, p(0, 1, 0)).open(PIPE, p(0, 2, 0));
        update(p(0, 0, 0), p(0, 1, 0), p(0, 2, 0));
        ElementSpec s = at(0, 1, 0);
        assertEquals(PIPE_COLUMN, s.kind());
        assertEquals(DOWN, port(s, 0).face());
        assertEquals(0.0, port(s, 0).elevation());
        assertEquals(UP, port(s, 1).face());
        assertEquals(3.0, port(s, 1).elevation());
        assertTrue(graph.sealed(s.id(), 0) && graph.sealed(s.id(), 1));
    }

    @Test
    void teeMakesAJunction() {
        pipes(0, 0, 0, 2);
        view.open(PIPE, p(1, 0, 1));
        update(view.blocks.keySet().toArray(new BlockPos[0]));
        assertEquals(4, graph.elementCount());
        ElementSpec j = at(1, 0, 0);
        assertEquals(PIPE_JUNCTION, j.kind());
        assertEquals(List.of(WEST, EAST, SOUTH), j.ports().stream().map(PortSpec::face).toList());
        assertEquals(3, graph.links(j.id()).size());
        assertEquals(3, graph.linkCount());

        // removing the branch turns the junction back into one chain
        Change c = remove(p(1, 0, 1));
        assertEquals(1, c.added().size());
        assertEquals(row(0, 0, 0, 2), c.added().get(0).blocks());
        assertEquals(1, graph.elementCount());
    }

    @Test
    void chainShapesDecideConnections() {
        // side by side, but the second pipe's shape does not face the first
        view.chain(PIPE, p(0, 0, 0), EAST).chain(PIPE, p(1, 0, 0), NORTH, SOUTH);
        update(p(0, 0, 0), p(1, 0, 0));
        assertEquals(2, graph.elementCount());
        assertEquals(0, graph.linkCount());

        view.chain(PIPE, p(1, 0, 0), WEST, SOUTH);
        Change c = update(p(1, 0, 0));
        assertEquals(1, graph.elementCount());
        assertEquals(2, c.removed().size());
        ElementSpec s = c.added().get(0);
        // both ends are sealed, opposite their inner faces
        assertEquals(WEST, port(s, 0).face());
        assertEquals(EAST, port(s, 1).face());
        assertEquals(p(1, 0, 0), port(s, 1).block());
        assertTrue(graph.sealed(s.id(), 0) && graph.sealed(s.id(), 1));
    }

    @Test
    void ringHasTwoSealedPorts() {
        view.open(PIPE, p(0, 0, 0)).open(PIPE, p(1, 0, 0)).open(PIPE, p(0, 0, 1)).open(PIPE, p(1, 0, 1));
        update(view.blocks.keySet().toArray(new BlockPos[0]));
        assertEquals(1, graph.elementCount());
        ElementSpec s = at(0, 0, 0);
        assertEquals(4, s.blocks().size());
        assertEquals(2, s.ports().size());
        assertTrue(graph.sealed(s.id(), 0) && graph.sealed(s.id(), 1));
    }

    @Test
    void wiresAndPipesDoNotJoin() {
        view.open(PIPE, p(0, 0, 0)).open(WIRE, p(1, 0, 0));
        update(p(0, 0, 0), p(1, 0, 0));
        assertEquals(2, graph.elementCount());
        assertEquals(0, graph.linkCount());
        assertEquals(Conductor.WIRE, port(at(1, 0, 0), 0).conductor());
        assertTrue(Double.isNaN(port(at(1, 0, 0), 0).elevation()));
    }

    // ------------------------------------------------------------------ tanks

    @Test
    void tanksMergeAndSplitWithPortsAtThePipes() {
        view.block(TANK, p(0, 0, 0)).block(TANK, p(1, 0, 0)).block(TANK, p(3, 0, 0)).block(TANK, p(4, 0, 0));
        view.open(PIPE, p(-1, 0, 0));       // into the west side
        view.open(PIPE, p(1, 1, 0));        // from above
        view.open(PIPE, p(4, 0, 1));        // into the south side of the other tank
        update(view.blocks.keySet().toArray(new BlockPos[0]));
        assertEquals(5, graph.elementCount());
        long west = at(0, 0, 0).id(), east = at(3, 0, 0).id();
        long pipeW = at(-1, 0, 0).id(), pipeUp = at(1, 1, 0).id(), pipeS = at(4, 0, 1).id();

        ElementSpec t = at(0, 0, 0);
        assertEquals(TANK, t.kind());
        assertEquals(List.of(p(0, 0, 0), p(1, 0, 0)), t.blocks());
        assertEquals(2, t.ports().size());
        assertEquals(p(0, 0, 0), port(t, 0).block());
        assertEquals(WEST, port(t, 0).face());
        assertEquals(0.25, port(t, 0).elevation());
        assertEquals(p(1, 0, 0), port(t, 1).block());
        assertEquals(UP, port(t, 1).face());
        assertEquals(1.0, port(t, 1).elevation());
        assertEquals(PIPE_COLUMN, at(1, 1, 0).kind());

        view.block(TANK, p(2, 0, 0));
        Change c = place(p(2, 0, 0));
        assertEquals(Set.of(west, east), new HashSet<>(c.removed()));
        assertEquals(1, c.added().size());
        ElementSpec merged = c.added().get(0);
        assertEquals(row(0, 0, 0, 4), merged.blocks());
        assertEquals(3, merged.ports().size());
        assertEquals(SOUTH, port(merged, 2).face());
        assertEquals(3, c.linksAdded().size());
        // the pipes keep their ids
        assertEquals(pipeW, at(-1, 0, 0).id());
        assertEquals(pipeUp, at(1, 1, 0).id());
        assertEquals(pipeS, at(4, 0, 1).id());

        c = remove(p(2, 0, 0));
        assertEquals(List.of(merged.id()), c.removed());
        assertEquals(2, c.added().size());
        assertEquals(2, c.added().get(0).ports().size());
        assertEquals(1, c.added().get(1).ports().size());
    }

    @Test
    void tankGetsAPortFromADevice() {
        view.block(TANK, p(0, 0, 0)).device(ElementKind.VALVE, p(1, 0, 0), Orientation.NONE);
        update(p(0, 0, 0), p(1, 0, 0));
        ElementSpec t = at(0, 0, 0);
        assertEquals(1, t.ports().size());
        assertEquals(EAST, port(t, 0).face());
        assertEquals(1, graph.linkCount());
        assertEquals(new Link(t.id(), 0, at(1, 0, 0).id(), 0), graph.links().get(0));
    }

    // ------------------------------------------------------------------ devices

    @Test
    void deviceRotation() {
        view.device(ElementKind.VALVE, p(0, 0, 0), new Orientation(1, 0, 0));
        view.open(PIPE, p(0, 0, 1)).open(PIPE, p(0, 0, -1)).open(PIPE, p(-1, 0, 0));
        update(view.blocks.keySet().toArray(new BlockPos[0]));
        ElementSpec v = at(0, 0, 0);
        // local west turns south, local east turns north
        assertEquals(SOUTH, port(v, 0).face());
        assertEquals(NORTH, port(v, 1).face());
        assertEquals(2, graph.links(v.id()).size());
        // the pipe at the valve's side does not connect
        assertTrue(graph.links(at(-1, 0, 0).id()).isEmpty());
        assertTrue(graph.sealed(at(-1, 0, 0).id(), 0));

        // turning the valve back relinks: the side pipe keeps its id and gets linked
        long side = at(-1, 0, 0).id();
        view.device(ElementKind.VALVE, p(0, 0, 0), Orientation.NONE);
        Change c = update(p(0, 0, 0));
        assertTrue(c.removed().contains(v.id()));
        assertEquals(side, at(-1, 0, 0).id());
        assertEquals(1, graph.links(side).size());
        assertEquals(EAST, port(at(0, 0, 0), 1).face());
    }

    @Test
    void cableHasTwoPortsPerEnd() {
        view.open(CABLE, p(0, 0, 0)).open(CABLE, p(1, 0, 0));
        view.device(ElementKind.SPLITTER, p(2, 0, 0), Orientation.NONE);
        view.open(WIRE, p(2, 0, -1)).open(WIRE, p(2, 0, 1));
        update(view.blocks.keySet().toArray(new BlockPos[0]));
        ElementSpec cable = at(0, 0, 0), splitter = at(2, 0, 0);
        assertEquals(CABLE, cable.kind());
        assertEquals(4, cable.ports().size());
        assertEquals(List.of(Conductor.CABLE_A, Conductor.CABLE_B, Conductor.CABLE_A, Conductor.CABLE_B),
                cable.ports().stream().map(PortSpec::conductor).toList());
        assertEquals(List.of("a", "b", "a", "b"), cable.ports().stream().map(PortSpec::role).toList());
        assertEquals(EAST, port(cable, 2).face());
        assertTrue(graph.sealed(cable.id(), 0) && graph.sealed(cable.id(), 1));

        List<Link> links = graph.links(splitter.id());
        assertEquals(4, links.size());
        assertTrue(links.contains(new Link(cable.id(), 2, splitter.id(), 0)));
        assertTrue(links.contains(new Link(cable.id(), 3, splitter.id(), 1)));
        // the north wire's ports are in face order: NORTH (sealed), SOUTH (to the splitter)
        ElementSpec north = at(2, 0, -1);
        assertEquals(SOUTH, port(north, 1).face());
        assertTrue(links.contains(new Link(north.id(), 1, splitter.id(), 2)));
    }

    @Test
    void cablesDoNotTakeWires() {
        view.open(CABLE, p(0, 0, 0)).device(ElementKind.RESISTOR, p(1, 0, 0), Orientation.NONE);
        update(p(0, 0, 0), p(1, 0, 0));
        assertEquals(0, graph.linkCount());
    }

    @Test
    void placementNextToADevice() {
        view.device(ElementKind.VALVE, p(0, 0, 0), Orientation.NONE);
        place(p(0, 0, 0));
        long valve = at(0, 0, 0).id();

        view.open(PIPE, p(1, 0, 0));
        Change c = place(p(1, 0, 0));
        assertTrue(c.removed().isEmpty());
        assertEquals(1, c.added().size());
        ElementSpec pipe = c.added().get(0);
        assertEquals(WEST, port(pipe, 0).face());
        assertFalse(graph.sealed(pipe.id(), 0));
        assertEquals(List.of(new Link(valve, 1, pipe.id(), 0)), c.linksAdded());

        // a pipe at the valve's side changes nothing for the valve
        view.open(PIPE, p(0, 0, 1));
        c = place(p(0, 0, 1));
        assertTrue(c.removed().isEmpty());
        assertTrue(c.linksAdded().isEmpty());
    }

    @Test
    void deviceNextToAPipeKeepsThePipe() {
        view.open(PIPE, p(1, 0, 0));
        place(p(1, 0, 0));
        long pipe = at(1, 0, 0).id();

        view.device(ElementKind.PUMP, p(0, 0, 0), Orientation.NONE);
        Change c = place(p(0, 0, 0));
        assertTrue(c.removed().isEmpty());
        assertEquals(1, c.added().size());
        assertEquals(pipe, at(1, 0, 0).id());
        assertFalse(graph.sealed(pipe, 0));
        assertEquals(1, c.linksAdded().size());
    }

    @Test
    void removalOfADevice() {
        view.open(PIPE, p(-1, 0, 0)).device(ElementKind.VALVE, p(0, 0, 0), Orientation.NONE).open(PIPE, p(1, 0, 0));
        update(view.blocks.keySet().toArray(new BlockPos[0]));
        long valve = at(0, 0, 0).id(), west = at(-1, 0, 0).id(), east = at(1, 0, 0).id();
        assertEquals(2, graph.linkCount());

        Change c = remove(p(0, 0, 0));
        assertEquals(List.of(valve), c.removed());
        assertTrue(c.added().isEmpty());
        assertEquals(west, at(-1, 0, 0).id());
        assertEquals(east, at(1, 0, 0).id());
        assertEquals(0, graph.linkCount());
        assertTrue(graph.sealed(east, 0));
        assertNull(graph.elementAt(p(0, 0, 0)));
    }

    @Test
    void lookSetsTheCycledParameter() {
        view.device(ElementKind.VALVE, p(0, 0, 0), Orientation.NONE).look(p(0, 0, 0), "Half");
        place(p(0, 0, 0));
        assertEquals(0.0385, at(0, 0, 0).param("open"));

        // a new look keeps the element and changes nothing for the engine (it gets a SetParam)
        view.look(p(0, 0, 0), "Closed");
        Change c = graph.update(p(0, 0, 0));
        assertTrue(BlockGraph.isEmpty(c));
        List<GridEdit.SetParam> edits = graph.takeParamEdits();
        assertEquals(List.of(new GridEdit.SetParam(at(0, 0, 0).id(), "open", 0.0)), edits);
        assertTrue(graph.takeParamEdits().isEmpty());
        edits.forEach(engine::submit);
        assertMirrors();
        assertEquals(0.0, at(0, 0, 0).param("open"));
        assertEquals(1, graph.elementCount());

        view.params(p(0, 0, 0), Map.of("resistance", 2.0));
        c = update(p(0, 0, 0));
        assertEquals(1, c.removed().size());
        assertEquals(2.0, c.added().get(0).param("resistance"));
    }

    // ------------------------------------------------------------------ devices of several cells

    /** Every link of the element, as the other element's id. */
    private Set<Long> partners(long id) {
        Set<Long> out = new HashSet<>();
        for (Link l : graph.links(id)) out.add(l.a() == id ? l.b() : l.a());
        return out;
    }

    @Test
    void aLongPumpHasItsPortsAtItsEnds() {
        // two cells along x, turned by 90 degrees: local east is world north
        for (Orientation o : new Orientation[]{Orientation.NONE, new Orientation(1, 0, 0)}) {
            BlockPos at = p(10, 0, 10);
            Face out = o.toWorld(EAST), in = o.toWorld(WEST);
            BlockPos second = at.offset(out), after = second.offset(out), before = at.offset(in);
            view.device(ElementKind.PUMP, at, o, 2, 1, 1).open(PIPE, before).open(PIPE, after);
            update(at, before, after);
            ElementSpec pump = graph.elementAt(at);
            assertEquals(List.of(at), pump.blocks());
            assertEquals(List.of("in", "out"), pump.ports().stream().map(PortSpec::role).toList());
            assertEquals(at, port(pump, 0).block());
            assertEquals(second, port(pump, 1).block());
            assertEquals(out, port(pump, 1).face());
            assertEquals(pump, graph.elementAt(second), "its second cell is the pump");
            assertEquals(at, graph.originOf(second));
            assertFalse(graph.contains(second));
            assertEquals(Set.of(graph.elementAt(before).id(), graph.elementAt(after).id()), partners(pump.id()));

            // broken: both pipes are free again, though only the origin and its neighbours are read
            view.clear(at);
            Change c = update(at);
            assertTrue(c.removed().contains(pump.id()));
            assertEquals(0, graph.linkCount());
            assertNull(graph.elementAt(second));
            for (BlockPos b : List.of(before, after)) {
                view.clear(b);
                update(b);
            }
        }
    }

    @Test
    void everyCellOfASideTakesAPipe() {
        // a pump 1 x 2 x 1: pipes on both rows of its inlet side
        view.device(ElementKind.PUMP, p(0, 0, 0), Orientation.NONE, 1, 2, 1).open(PIPE, p(-1, 0, 0)).open(PIPE, p(-1, 1, 1));
        view.chain(PIPE, p(-1, 0, 0), EAST).chain(PIPE, p(-1, 1, 0), EAST);
        update(view.blocks.keySet().toArray(new BlockPos[0]));
        ElementSpec pump = at(0, 1, 0);
        assertEquals(4, pump.ports().size());
        assertEquals(List.of("in", "in", "out", "out"), pump.ports().stream().map(PortSpec::role).toList());
        assertEquals(List.of(0.25, 1.25, 0.25, 1.25), pump.ports().stream().map(PortSpec::elevation).toList());
        assertEquals(Set.of(at(-1, 0, 0).id(), at(-1, 1, 0).id()), partners(pump.id()));
    }

    @Test
    void aDeviceThatGrowsRelinksAroundAllItsCells() {
        view.device(ElementKind.VALVE, p(0, 0, 0), Orientation.NONE).open(PIPE, p(2, 0, 0));
        update(p(0, 0, 0), p(2, 0, 0));
        long pipe = at(2, 0, 0).id();
        assertEquals(0, graph.linkCount());
        view.device(ElementKind.VALVE, p(0, 0, 0), Orientation.NONE, 2, 1, 1);
        update(p(0, 0, 0));
        assertEquals(1, graph.links(pipe).size());
        assertFalse(graph.sealed(pipe, 0));
        view.device(ElementKind.VALVE, p(0, 0, 0), Orientation.NONE);
        update(p(1, 0, 0));
        assertEquals(0, graph.linkCount(), "re-reading any known cell re-reads the device");
    }

    @Test
    void vatsLinkToPipesTanksAndEachOther() {
        view.device(ElementKind.VAT, p(0, 0, 0), Orientation.NONE, 2, 2, 2);
        update(p(0, 0, 0));
        assertEquals(8, at(1, 1, 1).blocks().size());
        assertEquals(p(0, 0, 0), at(1, 1, 1).blocks().get(0));
        assertTrue(at(0, 0, 0).ports().isEmpty(), "no ports without neighbours");

        view.open(PIPE, p(-1, 1, 1));
        update(p(-1, 1, 1));
        ElementSpec vat = at(0, 0, 0);
        assertEquals(1, vat.ports().size());
        assertEquals(p(0, 1, 1), port(vat, 0).block());
        assertEquals(1.25, port(vat, 0).elevation());
        assertEquals(Set.of(at(-1, 1, 1).id()), partners(vat.id()));

        // a second vat: four touching faces; a tank block on top of the first: one
        view.device(ElementKind.VAT, p(2, 0, 0), Orientation.NONE, 2, 2, 2).block(TANK, p(0, 2, 0));
        update(p(2, 0, 0), p(0, 2, 0));
        vat = at(0, 0, 0);
        assertEquals(6, vat.ports().size());
        assertEquals(4, graph.links(at(2, 0, 0).id()).size());
        assertEquals(Set.of(at(-1, 1, 1).id(), at(2, 0, 0).id(), at(0, 2, 0).id()), partners(vat.id()));
        assertEquals(1, at(0, 2, 0).ports().size());

        // a reservoir under the tank's side and a wire beside the vat: water only where water is
        view.device(ElementKind.RESERVOIR, p(0, 2, 1), Orientation.NONE).open(WIRE, p(0, 0, -1));
        update(p(0, 2, 1), p(0, 0, -1));
        assertEquals(Set.of(at(0, 0, 0).id(), at(0, 2, 0).id()), partners(at(0, 2, 1).id()));

        view.clear(p(2, 0, 0));
        update(p(2, 0, 0));
        assertEquals(3, at(0, 0, 0).ports().size());
    }

    @Test
    void differentMaterialsLinkInsteadOfMerging() {
        for (int x = 0; x < 4; x++) view.open(WIRE, p(x, 0, 0));
        view.params(p(2, 0, 0), Map.of("r", 0.5)).params(p(3, 0, 0), Map.of("r", 0.5));
        view.block(TANK, p(0, 5, 0)).block(TANK, p(1, 5, 0)).params(p(1, 5, 0), Map.of("burstHead", 40.0));
        update(view.blocks.keySet().toArray(new BlockPos[0]));
        ElementSpec copper = at(0, 0, 0), iron = at(3, 0, 0);
        assertEquals(row(0, 0, 0, 1), copper.blocks());
        assertEquals(row(0, 0, 2, 3), iron.blocks());
        assertEquals(0.5, iron.param("r"));
        assertEquals(1, graph.links(copper.id()).size());
        assertEquals(Set.of(iron.id()), partners(copper.id()));
        assertEquals(Set.of(at(1, 5, 0).id()), partners(at(0, 5, 0).id()));

        view.params(p(2, 0, 0), Map.of()).params(p(3, 0, 0), Map.of());
        update(p(2, 0, 0), p(3, 0, 0));
        assertEquals(row(0, 0, 0, 3), at(0, 0, 0).blocks());
    }

    @Test
    void multiCellBlocksSurviveSaving() throws IOException {
        view.device(ElementKind.VAT, p(0, 0, 0), new Orientation(1, 0, 0), 2, 1, 3).open(PIPE, p(-1, 0, 0));
        view.device(ElementKind.GENERATOR, p(5, 0, 0), new Orientation(2, 0, 0), 2, 1, 1);
        update(view.blocks.keySet().toArray(new BlockPos[0]));
        BlockGraph back = BlockGraph.read(graph.write(), view);
        assertEquals(graph.elements(), back.elements());
        assertEquals(graph.links(), back.links());
        for (BlockPos b : view.blocks.keySet()) {
            assertEquals(graph.info(b), back.info(b));
            for (BlockPos c : view.cells(b)) assertEquals(b, back.originOf(c));
        }
        assertTrue(BlockGraph.isEmpty(back.rebuildAll(view.blocks.keySet())));
    }

    @Test
    void readsVersionOne() throws IOException {
        // one closed valve as version 1 wrote it: no cells
        var bytes = new java.io.ByteArrayOutputStream();
        var out = new java.io.DataOutputStream(bytes);
        out.writeInt(0x48594752);
        out.writeInt(1);
        out.writeLong(8);
        out.writeInt(1);
        for (int i : new int[]{3, 4, 5}) out.writeInt(i);
        out.writeUTF("Valve");
        out.writeByte(0);
        out.writeByte(0);
        out.writeUTF("Closed");
        out.writeInt(0);
        out.writeLong(7);
        out.writeInt(1);
        out.writeLong(7);
        out.writeUTF("Valve");
        out.writeInt(1);
        out.writeUTF("open");
        out.writeDouble(0);
        out.writeInt(0);
        out.writeInt(1);
        for (int i : new int[]{3, 4, 5}) out.writeInt(i);
        out.writeInt(2);
        for (Face f : new Face[]{WEST, EAST}) {
            out.writeByte(Conductor.WATER.ordinal());
            for (int i : new int[]{3, 4, 5}) out.writeInt(i);
            out.writeByte(f.ordinal());
            out.writeDouble(4.25);
            out.writeUTF("");
            out.writeBoolean(false);
        }
        out.writeInt(0);
        view.device(ElementKind.VALVE, p(3, 4, 5), Orientation.NONE).look(p(3, 4, 5), "Closed");
        BlockGraph g = BlockGraph.read(bytes.toByteArray(), view);
        assertEquals(List.of(p(0, 0, 0)), g.info(p(3, 4, 5)).cells());
        assertEquals(7, g.elementAt(p(3, 4, 5)).id());
        assertTrue(BlockGraph.isEmpty(g.rebuildAll(List.of())), "nothing changes when the world is read again");
        // the block has grown to two cells in the new version of the mod
        view.device(ElementKind.VALVE, p(3, 4, 5), Orientation.NONE, 2, 1, 1);
        assertEquals(List.of(7L), g.update(p(3, 4, 5)).removed());
        assertEquals(p(4, 4, 5), g.elementAt(p(4, 4, 5)).ports().get(1).block());
    }

    // ------------------------------------------------------------------ cables with several phases

    private void cable(int phases, BlockPos... at) {
        for (BlockPos b : at) view.open(CABLE, b).params(b, Map.of("phases", (double) phases));
    }

    /** The other element's roles, by our port's role, at the links of `s` through face `f`. */
    private Map<String, String> roles(ElementSpec s, Face f) {
        Map<String, String> out = new java.util.TreeMap<>();
        for (Link l : graph.links(s.id())) {
            boolean first = l.a() == s.id();
            PortSpec mine = port(s, first ? l.portA() : l.portB());
            PortSpec theirs = port(graph.element(first ? l.b() : l.a()), first ? l.portB() : l.portA());
            if (mine.face() == f) out.put(mine.role(), theirs.role());
        }
        return out;
    }

    @Test
    void lampsConnectFromBelow() {
        view.device(ElementKind.BULB, p(0, 1, 0), Orientation.NONE).open(CABLE, p(0, 0, 0));
        view.device(ElementKind.BULB, p(4, 1, 0), Orientation.NONE).open(WIRE, p(4, 0, 0)).open(WIRE, p(5, 1, 0));
        view.device(ElementKind.RESISTOR, p(8, 1, 0), Orientation.NONE).open(CABLE, p(8, 0, 0));
        update(view.blocks.keySet().toArray(new BlockPos[0]));
        assertEquals(Map.of("a", "a", "b", "b"), roles(at(0, 1, 0), Face.DOWN), "a cable feeds both poles");
        assertEquals(Map.of("a", ""), roles(at(4, 1, 0), Face.DOWN));
        assertEquals(Map.of("b", ""), roles(at(4, 1, 0), EAST), "a wire below and one to the east make a circuit");
        assertEquals(Map.of(), roles(at(8, 1, 0), Face.DOWN), "only lamps have it");
    }

    @Test
    void wireAndCableOnTheSameDevice() {
        view.device(ElementKind.BULB, p(0, 0, 0), Orientation.NONE).open(WIRE, p(-1, 0, 0)).open(CABLE, p(0, 0, -1));
        view.device(ElementKind.BATTERY, p(5, 0, 0), Orientation.NONE).open(WIRE, p(6, 0, 0)).open(CABLE, p(5, 0, -1));
        update(view.blocks.keySet().toArray(new BlockPos[0]));
        ElementSpec bulb = at(0, 0, 0), battery = at(5, 0, 0);
        assertEquals(List.of("a", "b", "a", "b", "a", "a", "b"), bulb.ports().stream().map(PortSpec::role).toList());
        assertEquals(Map.of("a", ""), roles(bulb, WEST));
        assertEquals(Map.of("a", "a", "b", "b"), roles(bulb, NORTH));
        assertEquals(Map.of("plus", ""), roles(battery, EAST));
        assertEquals(Map.of("plus", "a", "minus", "b"), roles(battery, NORTH), "cable a is plus");

        // a switch takes a wire on one side and a cable on the other; b passes straight through it
        view.open(CABLE, p(0, 9, 0)).device(ElementKind.SWITCH, p(1, 9, 0), Orientation.NONE).open(WIRE, p(2, 9, 0)).open(CABLE, p(5, 9, 0))
                .device(ElementKind.SWITCH, p(6, 9, 0), Orientation.NONE).open(CABLE, p(7, 9, 0));
        update(view.blocks.keySet().toArray(new BlockPos[0]));
        assertEquals(Map.of("1", "a", "n", "b"), roles(at(1, 9, 0), WEST));
        assertEquals(Map.of("2", ""), roles(at(1, 9, 0), EAST));
        assertEquals(Map.of("1", "a", "n", "b"), roles(at(6, 9, 0), WEST));
        assertEquals(Map.of("2", "a", "n", "b"), roles(at(6, 9, 0), EAST));
    }

    @Test
    void cablesJoinOnlyWithAsManyPhases() {
        cable(1, p(0, 0, 0), p(1, 0, 0));
        cable(3, p(2, 0, 0), p(3, 0, 0));
        cable(2, p(4, 0, 0), p(4, 0, 1), p(5, 0, 0), p(6, 0, 0));
        view.chain(CABLE, p(5, 0, 0), WEST, EAST).params(p(5, 0, 0), Map.of("phases", 2.0));
        update(view.blocks.keySet().toArray(new BlockPos[0]));
        assertEquals(3, graph.elementCount());
        assertEquals(0, graph.linkCount());
        assertEquals(List.of("a", "l2", "l3", "b", "a", "l2", "l3", "b"), at(2, 0, 0).ports().stream().map(PortSpec::role).toList());
        assertEquals(List.of(Conductor.CABLE_A, Conductor.CABLE_L2, Conductor.CABLE_B),
                at(4, 0, 0).ports().stream().limit(3).map(PortSpec::conductor).toList());

        cable(3, p(2, 0, 1), p(2, 0, -1));
        update(p(2, 0, 1), p(2, 0, -1));
        ElementSpec j = at(2, 0, 0);
        assertEquals(ElementKind.CABLE_JUNCTION, j.kind());
        assertEquals(12, j.ports().size());
        assertEquals(12, graph.links(j.id()).size());
    }

    @Test
    void aThreePhaseFaceFitsTheCableThatTouchesIt() {
        for (Orientation o : new Orientation[]{Orientation.NONE, new Orientation(1, 0, 0)}) {
            BlockPos g = p(0, 0, 0);
            Face north = o.toWorld(NORTH), south = o.toWorld(SOUTH), west = o.toWorld(WEST), east = o.toWorld(EAST);
            view.device(ElementKind.COMBUSTION_GENERATOR, g, o).params(g, Map.of("phases", 3.0));
            update(g);
            assertEquals(16, at(0, 0, 0).ports().size(), "nothing touches it: all conductors everywhere");
            cable(1, g.offset(north), g.offset(west));
            cable(2, g.offset(south));
            cable(3, g.offset(east));
            update(g.offset(north), g.offset(south), g.offset(east), g.offset(west));
            assertEquals(Map.of("L1", "a", "N", "b"), roles(at(0, 0, 0), north));
            assertEquals(Map.of("L1", "a", "L2", "l2", "N", "b"), roles(at(0, 0, 0), south));
            assertEquals(Map.of("L1", "a", "L2", "l2", "L3", "l3", "N", "b"), roles(at(0, 0, 0), east));
            assertEquals(3, graph.phases(g, north));
            assertEquals(1, graph.touching(g, north));
            assertEquals(1, graph.phase(g, north));

            push(graph.setPhase(g, north, 2));
            push(graph.setPhase(g, south, 3));
            assertEquals(Map.of("L2", "a", "N", "b"), roles(at(0, 0, 0), north));
            assertEquals(Map.of("L1", "a", "N", "b"), roles(at(0, 0, 0), west), "each face has its own phase");
            assertEquals(Map.of("L3", "a", "L1", "l2", "N", "b"), roles(at(0, 0, 0), south));
            assertEquals(2.0, at(0, 0, 0).param("phaseNorth"), "named by the device's own north");
            long id = at(0, 0, 0).id();
            assertTrue(BlockGraph.isEmpty(update(g)));
            assertEquals(id, at(0, 0, 0).id());

            // without its cables it offers everything again; broken and placed anew, the choice is gone
            view.clear(g.offset(south));
            update(g.offset(south));
            assertEquals(4, at(0, 0, 0).ports().stream().filter(q -> q.face() == south).count());
            view.clear(g);
            update(g);
            view.device(ElementKind.COMBUSTION_GENERATOR, g, o).params(g, Map.of("phases", 3.0));
            update(g);
            assertEquals(1, graph.phase(g, north));
            for (BlockPos b : List.copyOf(view.blocks.keySet())) {
                view.clear(b);
                update(b);
            }
        }
    }

    /** The linked ports of the element at `at` towards the one at `other`. */
    private java.util.Set<String> joined(BlockPos at, BlockPos other) {
        ElementSpec a = graph.elementAt(at), b = graph.elementAt(other);
        java.util.Set<String> out = new java.util.TreeSet<>();
        for (Link l : graph.links(a.id())) {
            int port = l.a() == a.id() && l.b() == b.id() ? l.portA() : l.b() == a.id() && l.a() == b.id() ? l.portB() : -1;
            if (port >= 0) out.add(a.ports().get(port).conductor() + " " + a.ports().get(port).role());
        }
        return out;
    }

    /** The networks of the self test's phases mode, with the joints it expects on a server. */
    @Test
    void theSelfTestsNetworksJoinAsItExpects() {
        view.device(ElementKind.BATTERY, p(4, 0, 3), Orientation.NONE).open(ElementKind.WIRE, p(5, 0, 3))
                .device(ElementKind.BULB, p(6, 0, 3), Orientation.NONE).device(ElementKind.GROUND, p(3, 0, 3), Orientation.NONE)
                .device(ElementKind.GROUND, p(7, 0, 3), Orientation.NONE).device(ElementKind.BULB, p(10, 0, 3), Orientation.NONE);
        for (int x = 4; x <= 10; x++) cable(1, p(x, 0, 2));
        view.device(ElementKind.GENERATOR, p(8, 0, 12), Orientation.NONE, 4, 2, 2).params(p(8, 0, 12), Map.of("phases", 3.0));
        cable(3, p(11, 0, 14));
        cable(3, p(11, 0, 15));
        cable(1, p(10, 0, 14));
        for (int x = 11; x <= 13; x++) cable(1, p(x, 0, 11));
        view.device(ElementKind.BULB, p(13, 0, 12), Orientation.NONE).device(ElementKind.FLOW_SOURCE, p(7, 0, 12), Orientation.NONE)
                .device(ElementKind.DRAIN, p(12, 0, 12), Orientation.NONE);
        update(view.blocks.keySet().toArray(new BlockPos[0]));
        graph.setPhase(p(11, 0, 12), NORTH, 2);

        assertEquals(java.util.Set.of("WIRE plus"), joined(p(4, 0, 3), p(5, 0, 3)));
        assertEquals(java.util.Set.of("CABLE_A plus", "CABLE_B minus"), joined(p(4, 0, 3), p(4, 0, 2)));
        assertEquals(java.util.Set.of("WIRE a"), joined(p(6, 0, 3), p(5, 0, 3)));
        assertEquals(java.util.Set.of("CABLE_A a", "CABLE_B b"), joined(p(6, 0, 3), p(6, 0, 2)));
        assertEquals(java.util.Set.of("CABLE_A a", "CABLE_B b"), joined(p(10, 0, 3), p(10, 0, 2)));
        assertEquals(java.util.Set.of("CABLE_A L1", "CABLE_L2 L2", "CABLE_L3 L3", "CABLE_B N"), joined(p(8, 0, 12), p(11, 0, 14)));
        assertEquals(java.util.Set.of("CABLE_A L1", "CABLE_B N"), joined(p(8, 0, 12), p(10, 0, 14)));
        assertEquals(java.util.Set.of("CABLE_A L2", "CABLE_B N"), joined(p(8, 0, 12), p(11, 0, 11)));
        assertEquals(java.util.Set.of("CABLE_A a", "CABLE_B b"), joined(p(13, 0, 12), p(13, 0, 11)));
        assertEquals(java.util.Set.of(), joined(p(11, 0, 14), p(10, 0, 14)));
        assertEquals(java.util.Set.of("WATER in"), joined(p(8, 0, 12), p(7, 0, 12)));
        assertEquals(java.util.Set.of("WATER out"), joined(p(8, 0, 12), p(12, 0, 12)));
    }

    @Test
    void theWrenchFindsTheFaceToChange() {
        view.device(ElementKind.GENERATOR, p(0, 0, 0), Orientation.NONE, 4, 2, 2).params(p(0, 0, 0), Map.of("phases", 3.0));
        cable(1, p(3, 0, -1));
        cable(3, p(2, 0, 2));
        update(view.blocks.keySet().toArray(new BlockPos[0]));
        BlockGraph.PhaseFace f = new BlockGraph.PhaseFace(p(3, 0, 0), NORTH, 3, 1);
        assertEquals(f, graph.phaseFace(p(0, 1, 0), NORTH), "from any cell of that side");
        assertEquals(f, graph.phaseFace(p(3, 0, -1), null), "and from the cable itself");
        assertNull(graph.phaseFace(p(2, 0, 1), SOUTH), "a 3-phase cable has them all");
        assertNull(graph.phaseFace(p(2, 0, 2), null));
        assertNull(graph.phaseFace(p(0, 0, 0), WEST));
        assertNull(graph.phaseFace(p(0, 0, 0), null));
        assertNull(graph.phaseFace(p(9, 9, 9), NORTH));
    }

    @Test
    void noPhaseChoiceWhereThereIsNone() {
        view.device(ElementKind.GENERATOR, p(0, 0, 0), Orientation.NONE, 2, 1, 1).device(ElementKind.DISTRIBUTOR, p(5, 0, 0), Orientation.NONE);
        cable(1, p(5, 0, -1), p(5, 1, 0), p(5, 0, 1));
        cable(3, p(4, 0, 0));
        update(view.blocks.keySet().toArray(new BlockPos[0]));
        assertEquals(0, graph.phases(p(0, 0, 0), NORTH), "a single phase");
        assertEquals(0, graph.phases(p(0, 0, 0), WEST), "water");
        assertEquals(0, graph.phases(p(5, 0, 0), NORTH), "a fixed one");
        assertEquals(3, graph.phases(p(5, 0, 0), WEST));
        assertEquals(0, graph.phases(p(9, 9, 9), WEST));
        assertTrue(BlockGraph.isEmpty(push(graph.setPhase(p(5, 0, 0), NORTH, 2))));
        ElementSpec d = at(5, 0, 0);
        assertEquals(Map.of("L1", "a", "N", "b"), roles(d, NORTH));
        assertEquals(Map.of("L2", "a", "N", "b"), roles(d, UP));
        assertEquals(Map.of("L3", "a", "N", "b"), roles(d, SOUTH));
        assertEquals(4, roles(d, WEST).size());
    }

    @Test
    void devicesFaceToFaceFitEachOther() {
        view.device(ElementKind.TRANSFORMER, p(0, 0, 0), Orientation.NONE).params(p(0, 0, 0), Map.of("phases", 3.0)).device(ElementKind.RCD, p(1, 0, 0), Orientation.NONE)
                .device(ElementKind.TRANSFORMER, p(5, 0, 0), Orientation.NONE).params(p(5, 0, 0), Map.of("phases", 3.0)).device(ElementKind.DISTRIBUTOR, p(6, 0, 0), Orientation.NONE);
        update(view.blocks.keySet().toArray(new BlockPos[0]));
        assertEquals(Map.of("secL1", "inA", "secN", "inB"), roles(at(0, 0, 0), EAST));
        push(graph.setPhase(p(0, 0, 0), EAST, 3));
        assertEquals(Map.of("secL3", "inA", "secN", "inB"), roles(at(0, 0, 0), EAST));
        assertEquals(Map.of("secL1", "L1", "secL2", "L2", "secL3", "L3", "secN", "N"), roles(at(5, 0, 0), EAST));
    }

    @Test
    void largeDevicesHaveTheirPortsBelow() {
        // small: cables on both cells and on top
        view.device(ElementKind.GENERATOR, p(0, 0, 0), Orientation.NONE, 2, 1, 1);
        // large, turned: x (the flow) becomes world north
        Orientation o = new Orientation(1, 0, 0);
        view.device(ElementKind.GENERATOR, p(20, 0, 20), o, 7, 3, 3).params(p(20, 0, 20), Map.of("phases", 3.0));
        view.device(ElementKind.GENERATOR, p(0, 0, 20), Orientation.NONE, 4, 2, 2).params(p(0, 0, 20), Map.of("phases", 3.0));
        view.device(ElementKind.POLE, p(40, 0, 0), Orientation.NONE, 1, 5, 1);
        update(view.blocks.keySet().toArray(new BlockPos[0]));
        assertEquals(2 + 6 * 2, at(0, 0, 0).ports().size());

        ElementSpec large = at(20, 0, 20);
        assertEquals(6 + 2 * 3 * 4, large.ports().size(), "3 cells of each end, cables on 3 cells of each side");
        for (PortSpec q : large.ports()) {
            assertEquals(0, q.block().y());
            if (q.conductor() == Conductor.WATER) assertEquals(q.role().equals("in") ? 20 : 14, q.block().z());
            else assertTrue(q.block().z() <= 16, "the east half is at the outlet");
        }
        ElementSpec medium = at(0, 0, 20);
        assertEquals(4 + 2 * 2 * 4, medium.ports().size());
        assertTrue(medium.ports().stream().allMatch(q -> q.block().y() == 0 && q.face() != UP));

        // pipes and cables beside the upper layers or the west half connect to nothing
        view.open(PIPE, p(-1, 1, 20)).open(PIPE, p(-1, 0, 21)).open(CABLE, p(0, 0, 19)).open(CABLE, p(3, 0, 19));
        update(p(-1, 1, 20), p(-1, 0, 21), p(0, 0, 19), p(3, 0, 19));
        assertEquals(0, graph.links(at(-1, 1, 20).id()).size());
        assertEquals(1, graph.links(at(-1, 0, 21).id()).size());
        assertEquals(0, graph.links(at(0, 0, 19).id()).size());
        assertEquals(2, graph.links(at(3, 0, 19).id()).size());
        assertEquals(8, at(40, 3, 0).ports().size());
        assertTrue(at(40, 3, 0).ports().stream().allMatch(q -> q.block().equals(p(40, 0, 0))));
    }

    @Test
    void anUprightValveOpensDownAndUp() {
        view.device(ElementKind.VALVE, p(0, 1, 0), new Orientation(1, 0, 0)).params(p(0, 1, 0), Map.of("vertical", 1.0)).look(p(0, 1, 0), "Half");
        view.open(PIPE, p(0, 0, 0)).open(PIPE, p(0, 2, 0)).open(PIPE, p(-1, 1, 0)).open(PIPE, p(0, 1, 1));
        update(view.blocks.keySet().toArray(new BlockPos[0]));
        ElementSpec v = at(0, 1, 0);
        assertEquals(List.of(Face.DOWN, UP), v.ports().stream().map(PortSpec::face).toList());
        assertEquals(List.of(1.0, 2.0), v.ports().stream().map(PortSpec::elevation).toList());
        assertEquals(Set.of(at(0, 0, 0).id(), at(0, 2, 0).id()), partners(v.id()));
        assertEquals(PIPE_COLUMN, at(0, 0, 0).kind());
        assertEquals(0.0385, v.param("open"));

        view.params(p(0, 1, 0), Map.of());
        update(p(0, 1, 0));
        assertEquals(Set.of(at(0, 1, 1).id()), partners(at(0, 1, 0).id()), "a flat one turned by 90 degrees opens north and south");
    }

    // ------------------------------------------------------------------ ruptures

    @Test
    void aTornPipeMergesWithNothing() {
        pipes(0, 0, 0, 6);
        update(view.blocks.keySet().toArray(new BlockPos[0]));
        assertEquals(1, graph.elementCount());
        for (int x : new int[]{3, 4}) {
            view.params(p(x, 0, 0), Map.of("ruptured", 1.0));
            update(p(x, 0, 0));
        }
        assertEquals(4, graph.elementCount(), "not even with another torn one");
        assertEquals(3, graph.linkCount());
        assertEquals(1.0, at(3, 0, 0).param("ruptured"));
        assertEquals(List.of(p(3, 0, 0)), at(3, 0, 0).blocks());
        assertEquals(0.0, at(2, 0, 0).param("ruptured"));

        for (int x : new int[]{3, 4}) view.params(p(x, 0, 0), Map.of());
        update(p(3, 0, 0), p(4, 0, 0));
        assertEquals(row(0, 0, 0, 6), at(0, 0, 0).blocks());
    }

    // ------------------------------------------------------------------ lines

    private BlockPos pole(int x, int z, int phases, Orientation o) {
        BlockPos b = p(x, 0, z);
        view.device(ElementKind.POLE, b, o, 1, 4, 1).params(b, Map.of("phases", (double) phases));
        update(b);
        return b;
    }

    @Test
    void linesHangBetweenPoles() throws IOException {
        BlockPos a = pole(0, 0, 3, Orientation.NONE), b = pole(20, 0, 3, new Orientation(1, 0, 0)), c = pole(20, 20, 3, Orientation.NONE);
        cable(3, p(-1, 0, 0));
        update(p(-1, 0, 0));
        assertNull(graph.cannotHang(a, b, 3));
        Change add = push(graph.hang(p(0, 3, 0), b, 3));
        assertEquals(1, add.added().stream().filter(s -> s.kind() == ElementKind.LINE).count());
        BlockGraph.Line ab = graph.lines().get(0);
        ElementSpec line = graph.element(ab);
        assertTrue(line.blocks().isEmpty());
        assertEquals(20.0, line.param("length"));
        assertEquals(3.0, line.param("phases"));
        assertEquals(List.of("1L1", "1L2", "1L3", "1N", "2L1", "2L2", "2L3", "2N"), line.ports().stream().map(PortSpec::role).toList());
        assertEquals(8, graph.links(line.id()).size());
        for (Link l : graph.links(line.id())) {
            boolean first = l.a() == line.id();
            PortSpec mine = port(line, first ? l.portA() : l.portB()), theirs = port(graph.element(first ? l.b() : l.a()), first ? l.portB() : l.portA());
            assertEquals(mine.role().substring(1), theirs.role());
            assertEquals(mine.block(), theirs.block());
            assertEquals(mine.conductor(), theirs.conductor());
            assertEquals(UP, theirs.face());
        }

        // a second line at b, whose pole sorts before the first line's: the first keeps its element
        push(graph.hang(c, b, 3));
        BlockPos d = pole(20, -20, 3, Orientation.NONE);
        push(graph.hang(b, d, 3));
        assertEquals(line.id(), graph.element(ab).id());
        assertEquals(3, graph.lines(p(20, 2, 0)).size());
        assertEquals(12, graph.links(at(20, 0, 0).id()).size());
        assertEquals(Set.of(at(0, 0, 0).id(), at(20, 0, 0).id()), partners(line.id()));

        // a cable at the foot changes the pole's ports and leaves the lines
        cable(1, p(21, 0, 0));
        update(p(21, 0, 0));
        assertEquals(line.id(), graph.element(ab).id());
        assertEquals(14, graph.links(at(20, 0, 0).id()).size());

        BlockGraph back = BlockGraph.read(graph.write(), view);
        assertFalse(back.outdated());
        assertEquals(graph.lines(), back.lines());
        assertEquals(graph.elements(), back.elements());
        assertEquals(graph.links(), back.links());
        assertTrue(BlockGraph.isEmpty(back.rebuildAll(view.blocks.keySet())));
        assertTrue(BlockGraph.isEmpty(back.regroup()));
        view.clear(d);
        Change gone = back.remove(d);
        assertEquals(2, back.lines().size());
        assertEquals(3, gone.removed().size(), "the pole, its line and the other pole's ports");
        update(d);

        // breaking a pole drops its lines, taking lines down keeps the poles
        view.clear(b);
        Change r = update(b);
        assertTrue(graph.lines().isEmpty());
        assertTrue(r.removed().contains(line.id()));
        assertNull(graph.element(ab));
        assertEquals(16, at(20, 0, 20).ports().size());
        view.device(ElementKind.POLE, b, Orientation.NONE, 1, 4, 1).params(b, Map.of("phases", 3.0));
        update(b);
        push(graph.hang(a, b, 3));
        push(graph.hang(b, c, 3));
        push(graph.unhang(p(0, 2, 0)));
        assertEquals(1, graph.lines().size());
        assertEquals(0, graph.lines(a).size());

        // a pole that comes back with other phases loses them; one that only turns does not
        view.device(ElementKind.POLE, c, new Orientation(1, 0, 0), 1, 4, 1).params(c, Map.of("phases", 3.0));
        update(c);
        assertEquals(1, graph.lines().size());
        view.params(c, Map.of("phases", 1.0));
        update(c);
        assertEquals(0, graph.lines().size());
        assertEquals(0, engine.elements.values().stream().filter(s -> s.kind() == ElementKind.LINE).count());
    }

    @Test
    void whereNoLineCanHang() {
        BlockPos a = pole(0, 0, 1, Orientation.NONE), b = pole(10, 0, 3, Orientation.NONE), c = pole(33, 0, 1, Orientation.NONE), d = pole(32, 5, 1, Orientation.NONE);
        BlockPos e = pole(32, 0, 1, Orientation.NONE);
        view.open(PIPE, p(3, 0, 0));
        update(p(3, 0, 0));
        assertTrue(graph.cannotHang(a, b, 1).contains("3-phase"));
        assertTrue(graph.cannotHang(a, c, 3).contains("1-phase"));
        assertTrue(graph.cannotHang(a, c, 1).startsWith("Too far"));
        assertTrue(graph.cannotHang(a, d, 1).startsWith("Too far"));
        assertTrue(graph.cannotHang(a, a, 1).contains("second"));
        assertTrue(graph.cannotHang(a, p(3, 0, 0), 1).contains("poles"));
        assertTrue(graph.cannotHang(a, p(3, 9, 0), 1).contains("poles"));
        assertNull(graph.cannotHang(a, e, 1), "32 blocks are allowed");
        push(graph.hang(a, e, 1));
        assertTrue(graph.cannotHang(e, a, 1).contains("already"));
        assertTrue(BlockGraph.isEmpty(push(graph.hang(e, a, 1))));
        assertEquals(4, graph.links(graph.element(graph.lines().get(0)).id()).size());
    }

    @Test
    void aMachineWithBigPortsHasOneWaterPortPerSide() {
        view.device(ElementKind.GENERATOR, p(0, 0, 0), new Orientation(1, 0, 0), 7, 3, 3).params(p(0, 0, 0), Map.of("bigPort", 1.0, "phases", 3.0));
        view.device(ElementKind.VAT, p(20, 0, 0), Orientation.NONE, 3, 3, 3).params(p(20, 0, 0), Map.of("bigPort", 1.0));
        for (int x = 19; x <= 23; x++) for (int z = -1; z <= 3; z++) for (int y = 0; y <= 3; y++)
            if (view.covering(p(x, y, z)) == null) view.open(PIPE, p(x, y, z));
        update(view.blocks.keySet().toArray(BlockPos[]::new));
        List<PortSpec> water = graph.elementAt(p(0, 0, 0)).ports().stream().filter(q -> q.conductor() == Conductor.WATER).toList();
        assertEquals(2, water.size());
        Orientation o = new Orientation(1, 0, 0);
        Face in = o.toWorld(WEST), side = o.toWorld(SOUTH);
        assertEquals(p(side.dx, 0, side.dz), water.get(0).block(), "the middle of the lowest row");
        assertEquals(in, water.get(0).face());
        assertEquals(Set.of(p(20, 0, 1), p(22, 0, 1), p(21, 0, 0), p(21, 0, 2)),
                new HashSet<>(graph.elementAt(p(20, 0, 0)).ports().stream().map(PortSpec::block).toList()));
        assertEquals(4, graph.elementAt(p(20, 0, 0)).ports().size());
    }

    @Test
    void chosenPhasesSurviveSaving() throws IOException {
        view.device(ElementKind.COMBUSTION_GENERATOR, p(0, 0, 0), Orientation.NONE).params(p(0, 0, 0), Map.of("phases", 3.0));
        cable(1, p(0, 0, -1));
        update(p(0, 0, 0), p(0, 0, -1));
        push(graph.setPhase(p(0, 0, 0), NORTH, 3));
        BlockGraph back = BlockGraph.read(graph.write(), view);
        assertEquals(3, back.phase(p(0, 0, 0), NORTH));
        assertEquals(graph.elements(), back.elements());
        assertTrue(BlockGraph.isEmpty(back.rebuildAll(view.blocks.keySet())));
    }

    @Test
    void anOldSaveIsRegrouped() throws IOException {
        // a bulb as version 2 wrote it: two wire ports without roles
        var bytes = new java.io.ByteArrayOutputStream();
        var out = new java.io.DataOutputStream(bytes);
        out.writeInt(0x48594752);
        out.writeInt(2);
        out.writeLong(5);
        out.writeInt(1);
        for (int i : new int[]{0, 0, 0}) out.writeInt(i);
        out.writeUTF("Bulb");
        out.writeByte(0);
        out.writeByte(0);
        out.writeUTF("L3");
        out.writeInt(0);
        out.writeInt(1);
        for (int i : new int[]{0, 0, 0}) out.writeInt(i);
        out.writeLong(4);
        out.writeInt(1);
        out.writeLong(4);
        out.writeUTF("Bulb");
        out.writeInt(0);
        out.writeInt(0);
        out.writeInt(1);
        for (int i : new int[]{0, 0, 0}) out.writeInt(i);
        out.writeInt(2);
        for (Face f : new Face[]{WEST, EAST}) {
            out.writeByte(Conductor.WIRE.ordinal());
            for (int i : new int[]{0, 0, 0}) out.writeInt(i);
            out.writeByte(f.ordinal());
            out.writeDouble(Double.NaN);
            out.writeUTF("");
            out.writeBoolean(false);
        }
        out.writeInt(0);
        view.device(ElementKind.BULB, p(0, 0, 0), Orientation.NONE).look(p(0, 0, 0), "L3");
        BlockGraph g = BlockGraph.read(bytes.toByteArray(), view);
        assertTrue(g.outdated());

        // the engine resumes the old elements and gets the new ones as a change
        FakeEngine.Factory engines = new FakeEngine.Factory();
        GridCore core = new GridCore("w", g, new byte[]{1}, true, m -> { });
        assertTrue(core.start((world, restore, sink) -> {
            FakeEngine e = (FakeEngine) engines.start(world, restore, sink);
            e.elements.put(4L, g.element(4));
            return e;
        }, a -> { }));
        assertFalse(g.outdated());
        assertEquals(7, g.elementAt(p(0, 0, 0)).ports().size());
        assertEquals(new HashSet<>(g.elements()), new HashSet<>(engines.started.get(0).elements.values()));
    }

    // ------------------------------------------------------------------ general

    @Test
    void noSpuriousChanges() {
        pipes(0, 0, 0, 3);
        view.device(ElementKind.VALVE, p(4, 0, 0), Orientation.NONE);
        pipes(0, 0, 5, 6);
        update(view.blocks.keySet().toArray(new BlockPos[0]));
        int edits = engine.edits.size();

        assertTrue(BlockGraph.isEmpty(update(p(2, 0, 0))));
        assertTrue(BlockGraph.isEmpty(update(p(4, 0, 0), p(5, 0, 0))));
        assertTrue(BlockGraph.isEmpty(graph.place(p(9, 9, 9))));
        assertTrue(BlockGraph.isEmpty(graph.remove(p(9, 9, 9))));
        assertTrue(BlockGraph.isEmpty(graph.rebuildAll(view.blocks.keySet())));
        assertEquals(edits + 2, engine.edits.size());

        // a pipe placed far away touches nothing else
        view.open(PIPE, p(20, 0, 0));
        Change c = place(p(20, 0, 0));
        assertTrue(c.removed().isEmpty());
        assertEquals(1, c.added().size());
    }

    @Test
    void unloadedBlocksStayKnown() {
        pipes(0, 0, 30, 33);   // crosses from chunk 0 into chunk 1
        update(view.blocks.keySet().toArray(new BlockPos[0]));
        assertEquals(1, graph.elementCount());
        view.unloadedChunks.add(MemoryView.chunk(1, 0));
        assertTrue(BlockGraph.isEmpty(update(p(32, 0, 0), p(33, 0, 0))));
        assertTrue(BlockGraph.isEmpty(graph.rebuildAll(List.of())));
        assertEquals(4, graph.blockCount());
        assertEquals(List.of(p(32, 0, 0), p(33, 0, 0)), graph.blocksInSection(1, 0, 0));
    }

    @Test
    void idsAreNeverReused() {
        view.open(PIPE, p(0, 0, 0));
        place(p(0, 0, 0));
        remove(p(0, 0, 0));
        view.open(PIPE, p(0, 0, 0));
        Change c = place(p(0, 0, 0));
        assertEquals(2, c.added().get(0).id());
        assertEquals(3, graph.nextId());
    }

    @Test
    void roundTripSerialization() throws IOException {
        pipes(0, 0, 0, 3);
        view.open(PIPE, p(1, 0, 1));
        view.device(ElementKind.VALVE, p(4, 0, 0), Orientation.NONE).look(p(4, 0, 0), "Half");
        view.block(TANK, p(5, 0, 0)).block(TANK, p(5, 1, 0));
        view.open(CABLE, p(0, 5, 0)).device(ElementKind.SPLITTER, p(1, 5, 0), new Orientation(2, 0, 0));
        update(view.blocks.keySet().toArray(new BlockPos[0]));

        byte[] bytes = graph.write();
        BlockGraph back = BlockGraph.read(bytes, view);
        assertEquals(graph.elements(), back.elements());
        assertEquals(graph.links(), back.links());
        assertEquals(graph.nextId(), back.nextId());
        assertEquals(graph.blocks(), back.blocks());
        assertEquals(graph.linkCount(), back.linkCount());
        for (BlockPos p : graph.blocks()) assertEquals(graph.info(p), back.info(p));
        for (ElementSpec s : graph.elements())
            for (PortSpec p : s.ports()) assertEquals(graph.sealed(s.id(), p.index()), back.sealed(s.id(), p.index()));
        assertTrue(BlockGraph.isEmpty(back.rebuildAll(view.blocks.keySet())));
        assertEquals(List.of(bytes.length), List.of(back.write().length));

        // the read graph goes on where the old one stopped
        view.open(PIPE, p(-1, 0, 0));
        Change c = back.place(p(-1, 0, 0));
        assertEquals(graph.nextId(), c.added().get(0).id());

        assertThrows(IOException.class, () -> BlockGraph.read(new byte[]{1, 2, 3, 4, 0, 0, 0, 1}, view));
    }

    @Test
    void derivedKindsReadAsTheirBlocks() {
        assertEquals(PIPE, BlockGraph.blockKind(PIPE_COLUMN));
        assertEquals(WIRE, BlockGraph.blockKind(ElementKind.WIRE_JUNCTION));
        assertEquals(CABLE, BlockGraph.blockKind(ElementKind.CABLE_JUNCTION));
        assertEquals(TANK, BlockGraph.blockKind(TANK));
    }

    @Test
    void everyDeviceHasItsPortsInTheKindsOrder() {
        for (ElementKind k : ElementKind.values()) {
            if (k.shape != ElementKind.Shape.DEVICE || k == ElementKind.WALL_SWITCH || k == ElementKind.METER) continue; // these have none
            List<PortLayout.LocalPort> ports = PortLayout.of(k);
            assertFalse(ports.isEmpty(), k.id);
            Set<String> seen = new HashSet<>();
            for (PortLayout.LocalPort lp : ports)
                assertTrue(seen.add(lp.face() + "/" + lp.conductor()), k.id + " has two " + lp);
            for (int n = 1; n <= 3; n++) {
                Set<Object> faces = new HashSet<>();
                for (PortLayout.LocalPort lp : PortLayout.of(k, n))
                    assertTrue(faces.add(lp.face() + "/" + lp.conductor()), k.id + " with " + n + " phases has two " + lp);
            }
        }
        assertTrue(PortLayout.of(ElementKind.WALL_SWITCH).isEmpty() && PortLayout.of(ElementKind.METER).isEmpty());
        assertEquals(6, PortLayout.of(ElementKind.SPRING).size());
        assertEquals(5, PortLayout.of(ElementKind.GROUND).size());
        assertFalse(PortLayout.of(ElementKind.DRAIN).stream().anyMatch(lp -> lp.face() == Face.DOWN));
    }
}
