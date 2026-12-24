package com.karolex.hydrodynamics.grid.world;

import static com.karolex.hydrodynamics.grid.api.ElementKind.CABLE;
import static com.karolex.hydrodynamics.grid.api.ElementKind.PIPE;
import static com.karolex.hydrodynamics.grid.api.ElementKind.PIPE_COLUMN;
import static com.karolex.hydrodynamics.grid.api.ElementKind.PIPE_JUNCTION;
import static com.karolex.hydrodynamics.grid.api.ElementKind.TANK;
import static com.karolex.hydrodynamics.grid.api.ElementKind.WIRE;
import static com.karolex.hydrodynamics.grid.api.Face.DOWN;
import static com.karolex.hydrodynamics.grid.api.Face.EAST;
import static com.karolex.hydrodynamics.grid.api.Face.NORTH;
import static com.karolex.hydrodynamics.grid.api.Face.SOUTH;
import static com.karolex.hydrodynamics.grid.api.Face.UP;
import static com.karolex.hydrodynamics.grid.api.Face.WEST;
import static com.karolex.hydrodynamics.grid.world.MemoryView.p;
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

import com.karolex.hydrodynamics.grid.api.BlockPos;
import com.karolex.hydrodynamics.grid.api.Conductor;
import com.karolex.hydrodynamics.grid.api.ElementKind;
import com.karolex.hydrodynamics.grid.api.ElementSpec;
import com.karolex.hydrodynamics.grid.api.Face;
import com.karolex.hydrodynamics.grid.api.GridEdit;
import com.karolex.hydrodynamics.grid.api.GridEdit.Change;
import com.karolex.hydrodynamics.grid.api.Link;
import com.karolex.hydrodynamics.grid.api.PortSpec;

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
        assertEquals(0.1, at(0, 0, 0).param("open"));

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
            if (k.shape != ElementKind.Shape.DEVICE) continue;
            List<PortLayout.LocalPort> ports = PortLayout.of(k);
            assertFalse(ports.isEmpty(), k.id);
            Set<String> seen = new HashSet<>();
            for (PortLayout.LocalPort lp : ports)
                assertTrue(seen.add(lp.face() + "/" + lp.conductor()), k.id + " has two " + lp);
        }
        assertEquals(6, PortLayout.of(ElementKind.SPRING).size());
        assertEquals(5, PortLayout.of(ElementKind.GROUND).size());
        assertFalse(PortLayout.of(ElementKind.DRAIN).stream().anyMatch(lp -> lp.face() == Face.DOWN));
    }
}
