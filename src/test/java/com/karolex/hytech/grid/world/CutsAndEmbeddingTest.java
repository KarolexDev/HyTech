package com.karolex.hytech.grid.world;

import static com.karolex.hytech.grid.api.ElementKind.BATTERY;
import static com.karolex.hytech.grid.api.ElementKind.CABLE;
import static com.karolex.hytech.grid.api.ElementKind.PIPE;
import static com.karolex.hytech.grid.api.ElementKind.PIPE_JUNCTION;
import static com.karolex.hytech.grid.api.ElementKind.WALL_SWITCH;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;

import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.ElementSpec;
import com.karolex.hytech.grid.api.Face;
import com.karolex.hytech.grid.api.GridEdit.Change;
import com.karolex.hytech.grid.api.Link;

/** Cut joints, wires inside blocks, wall switches and flanges in the block graph. */
class CutsAndEmbeddingTest {
    private final MemoryView view = new MemoryView();
    private final BlockGraph graph = new BlockGraph(view);
    private final FakeEngine engine = new FakeEngine(null);

    /** Hands a change to the engine and checks that both agree and that regrouping and saving change nothing. */
    private Change push(Change c) {
        engine.submit(c);
        assertEquals(new HashSet<>(graph.elements()), new HashSet<>(engine.elements.values()));
        assertEquals(new HashSet<>(graph.links()), engine.links);
        try {
            BlockGraph back = BlockGraph.read(graph.write(), view);
            assertEquals(graph.elements(), back.elements());
            assertEquals(graph.links(), back.links());
            assertEquals(graph.embedded(), back.embedded());
            for (BlockPos p : graph.blocks()) {
                assertEquals(graph.wanted(p), back.wanted(p));
                for (Face f : Face.values()) assertEquals(graph.cut(p, f), back.cut(p, f));
            }
            Change again = back.regroup();
            assertTrue(BlockGraph.isEmpty(again), () -> "regrouping changes " + again);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        return c;
    }

    private void update(BlockPos... at) {
        push(graph.update(List.of(at)));
    }

    private void row(ElementKind kind, int x0, int x1) {
        List<BlockPos> all = new ArrayList<>();
        for (int x = x0; x <= x1; x++) {
            view.open(kind, p(x, 0, 0));
            all.add(p(x, 0, 0));
        }
        push(graph.update(all));
    }

    /** Puts the wire at `at` inside a block, as the world does. */
    private void embed(BlockPos at) {
        view.clear(at);
        push(graph.embed(at));
        update(at);
    }

    private boolean joined(BlockPos a, BlockPos b) {
        ElementSpec x = graph.elementAt(a), y = graph.elementAt(b);
        if (x == y) return true;
        for (Link l : graph.links(x.id())) if (l.a() == y.id() || l.b() == y.id()) return true;
        return false;
    }

    @Test
    void cuttingAndJoiningAgain() {
        row(PIPE, 0, 3);
        long before = graph.elementAt(p(0, 0, 0)).id();
        push(graph.setCut(p(1, 0, 0), EAST, true));
        assertTrue(graph.cut(p(1, 0, 0), EAST) && graph.cut(p(2, 0, 0), WEST), "both sides know it");
        assertEquals(2, graph.elementCount());
        assertEquals(0, graph.linkCount());
        assertEquals(WEST.bit, graph.wanted(p(1, 0, 0)));
        assertTrue(BlockGraph.isEmpty(graph.setCut(p(2, 0, 0), WEST, true)), "cut already");
        update(p(1, 0, 0), p(2, 0, 0));
        assertEquals(2, graph.elementCount(), "reading the world again does not mend it");
        push(graph.setCut(p(2, 0, 0), WEST, false));
        assertEquals(1, graph.elementCount());
        assertEquals(4, graph.elementAt(p(3, 0, 0)).blocks().size());
        assertTrue(graph.elementAt(p(0, 0, 0)).id() != before);
    }

    @Test
    void joiningAgainBeforeTheShapeIsRead() {
        view.chain(WIRE, p(0, 0, 0), EAST).chain(WIRE, p(1, 0, 0), WEST);
        update(p(0, 0, 0), p(1, 0, 0));
        push(graph.setCut(p(0, 0, 0), EAST, true));
        // the world shows the cut
        view.chain(WIRE, p(0, 0, 0)).chain(WIRE, p(1, 0, 0));
        update(p(0, 0, 0), p(1, 0, 0));
        assertFalse(joined(p(0, 0, 0), p(1, 0, 0)));
        push(graph.setCut(p(0, 0, 0), EAST, false));
        assertTrue(joined(p(0, 0, 0), p(1, 0, 0)));
    }

    @Test
    void jointsOfATee() {
        row(PIPE, 0, 2);
        view.open(PIPE, p(1, 1, 0));
        update(p(1, 1, 0));
        assertEquals(PIPE_JUNCTION, graph.elementAt(p(1, 0, 0)).kind());
        for (Face f : Face.values()) assertEquals(f == EAST || f == WEST || f == UP, graph.joint(p(1, 0, 0), f) != null, f.name());
        push(graph.setCut(p(1, 0, 0), UP, true));
        assertEquals(PIPE, graph.elementAt(p(1, 0, 0)).kind());
        assertEquals(3, graph.elementAt(p(1, 0, 0)).blocks().size());
        assertEquals(List.of(p(1, 1, 0)), graph.elementAt(p(1, 1, 0)).blocks());
        assertNotNull(graph.joint(p(1, 0, 0), UP), "a cut joint can still be found");
        push(graph.setCut(p(1, 1, 0), DOWN, false));
        assertEquals(PIPE_JUNCTION, graph.elementAt(p(1, 0, 0)).kind());
    }

    @Test
    void cuttingAWireOffItsDevice() {
        view.device(BATTERY, p(0, 0, 0), Orientation.NONE).open(WIRE, p(1, 0, 0)).open(WIRE, p(-1, 0, 0));
        update(p(0, 0, 0), p(1, 0, 0), p(-1, 0, 0));
        assertEquals(2, graph.linkCount());
        assertEquals(new BlockGraph.Joint(p(1, 0, 0), WEST), graph.joint(p(0, 0, 0), EAST), "seen from the wire");
        push(graph.setCut(p(0, 0, 0), EAST, true));
        assertEquals(1, graph.linkCount());
        assertEquals(0, graph.wanted(p(1, 0, 0)));
        // the battery goes and comes: nothing remembers the cut
        view.clear(p(0, 0, 0));
        update(p(0, 0, 0));
        view.device(BATTERY, p(0, 0, 0), Orientation.NONE);
        update(p(0, 0, 0));
        assertEquals(2, graph.linkCount());
    }

    @Test
    void newBlocksJoinACutPipeElsewhere() {
        row(PIPE, 0, 2);
        push(graph.setCut(p(1, 0, 0), EAST, true));
        view.open(PIPE, p(1, 0, 1));
        update(p(1, 0, 1));
        assertTrue(joined(p(1, 0, 0), p(1, 0, 1)));
        assertFalse(joined(p(1, 0, 0), p(2, 0, 0)), "only the cut joint stays cut");
        // taken up and put back: whole
        view.clear(p(2, 0, 0));
        update(p(2, 0, 0));
        view.open(PIPE, p(2, 0, 0));
        update(p(2, 0, 0));
        assertTrue(joined(p(1, 0, 0), p(2, 0, 0)));
        // another kind in its place, then a pipe again: whole too
        push(graph.setCut(p(1, 0, 0), EAST, true));
        view.open(WIRE, p(2, 0, 0));
        update(p(2, 0, 0));
        view.open(PIPE, p(2, 0, 0));
        update(p(2, 0, 0));
        assertTrue(joined(p(1, 0, 0), p(2, 0, 0)));
    }

    @Test
    void aWireInsideABlockStaysConnected() {
        row(WIRE, 0, 2);
        view.device(BATTERY, p(-1, 0, 0), Orientation.NONE);
        update(p(-1, 0, 0));
        ElementSpec whole = graph.elementAt(p(0, 0, 0));
        embed(p(1, 0, 0));
        assertTrue(graph.embedded(p(1, 0, 0)));
        assertEquals(whole, graph.elementAt(p(1, 0, 0)), "nothing changes for the network");
        // the shapes on both sides no longer reach out, since the server sees a block there
        view.chain(WIRE, p(0, 0, 0), WEST).chain(WIRE, p(2, 0, 0));
        update(p(0, 0, 0), p(2, 0, 0));
        assertEquals(whole, graph.elementAt(p(1, 0, 0)));
        assertEquals(WEST.bit | EAST.bit, graph.wanted(p(0, 0, 0)));
        // a new wire above the block joins the hidden one
        view.open(WIRE, p(1, 1, 0));
        update(p(1, 1, 0));
        assertEquals(ElementKind.WIRE_JUNCTION, graph.elementAt(p(1, 0, 0)).kind());
        assertTrue(joined(p(1, 1, 0), p(1, 0, 0)));
        // cuts work there too and stay when the wire comes back
        push(graph.setCut(p(1, 1, 0), DOWN, true));
        assertEquals(whole.blocks(), graph.elementAt(p(1, 0, 0)).blocks());
        view.open(WIRE, p(1, 0, 0)).open(WIRE, p(0, 0, 0)).open(WIRE, p(2, 0, 0));
        update(p(0, 0, 0), p(1, 0, 0), p(2, 0, 0));
        assertFalse(graph.embedded(p(1, 0, 0)));
        assertTrue(graph.cut(p(1, 0, 0), UP));
        assertEquals(whole.blocks(), graph.elementAt(p(1, 0, 0)).blocks());
    }

    @Test
    void aWireInsideABlockGoesOnlyWhenTold() {
        row(WIRE, 0, 2);
        embed(p(1, 0, 0));
        push(graph.rebuildAll(view.blocks.keySet()));
        assertEquals(1, graph.elementCount());
        push(graph.remove(p(1, 0, 0)));
        assertEquals(2, graph.elementCount());
        assertTrue(graph.embedded().isEmpty());
        assertTrue(BlockGraph.isEmpty(graph.embed(p(1, 0, 0))), "nothing there");
        row(PIPE, 5, 6);
        assertTrue(BlockGraph.isEmpty(graph.embed(p(5, 0, 0))), "pipes do not fit into blocks");
    }

    @Test
    void aWallSwitchOpensTheWireBehindIt() {
        for (int yaw = 0; yaw < 4; yaw++) {
            Orientation o = new Orientation(yaw, 0, 0);
            Face back = o.toWorld(NORTH);
            int y = 10 * yaw;
            BlockPos wire = p(0, y, 0), wall = wire.offset(back.opposite());
            Face along = back == EAST || back == WEST ? SOUTH : EAST;
            BlockPos a = wire.offset(along), b = wire.offset(along.opposite()), far = a.offset(along);
            for (BlockPos q : List.of(wire, a, b, far)) view.open(WIRE, q);
            update(wire, a, b, far);
            view.device(WALL_SWITCH, wall, o);
            update(wall);
            assertEquals(wire, graph.host(wall));
            assertNull(graph.elementAt(wall), "a switch is no element");
            assertTrue(joined(a, b), "nothing to switch without a block around the wire");
            embed(wire);
            assertTrue(graph.open(wire));
            assertFalse(joined(a, wire) || joined(b, wire));
            assertEquals(2, graph.elementAt(a).blocks().size());
            assertEquals(3, Integer.bitCount(graph.wanted(wire)) + Integer.bitCount(graph.wanted(far)), "the arms stay");
            view.look(wall, "On");
            update(wall);
            assertEquals(4, graph.elementAt(a).blocks().size());
            view.look(wall, "Off");
            update(wall);
            assertFalse(joined(a, wire));
            view.clear(wall);
            update(wall);
            assertEquals(4, graph.elementAt(a).blocks().size(), "without the switch the wire is whole");
        }
    }

    @Test
    void everySecondJointHasAFlange() {
        row(PIPE, -2, 5);
        // joints after an even x have one: between -2|-1, 0|1, 2|3, 4|5; the ends are no straight pipes
        for (int x = -1; x <= 4; x++) {
            int want = (Math.floorMod(x, 2) == 0 ? EAST.bit : WEST.bit) | (x == -1 ? WEST.bit : 0) | (x == 4 ? EAST.bit : 0);
            assertEquals(want, graph.flanges(p(x, 0, 0)), "at " + x);
        }
        assertEquals(-1, graph.flanges(p(5, 0, 0)), "an end is no straight pipe");
        // another block next to it: flanges on both sides of that joint
        BlockView.Info i = view.blocks.get(p(2, 0, 0));
        view.blocks.put(p(2, 0, 0), new BlockView.Info(PIPE, Map.of("r", 0.5), i.connections(), null, null, null, "HyTech_Pipe_Gold"));
        update(p(2, 0, 0));
        assertEquals(WEST.bit | EAST.bit, graph.flanges(p(1, 0, 0)));
        assertEquals(WEST.bit | EAST.bit, graph.flanges(p(2, 0, 0)));
        // a branch at 3: the pipe before it closes with a flange
        view.open(PIPE, p(3, 1, 0));
        update(p(3, 1, 0));
        assertEquals(-1, graph.flanges(p(3, 0, 0)));
        for (int y = 0; y < 5; y++) view.open(PIPE, p(20, y, 0));
        update(p(20, 0, 0), p(20, 1, 0), p(20, 2, 0), p(20, 3, 0), p(20, 4, 0));
        assertEquals(UP.bit, graph.flanges(p(20, 2, 0)));
        assertEquals(DOWN.bit | UP.bit, graph.flanges(p(20, 1, 0)) | UP.bit);
    }

    @Test
    void randomCutsAndEmbeddedWires() {
        Random rnd = new Random(17);
        int cuts = 0, hidden = 0;
        for (int i = 0; i < 1200; i++) {
            BlockPos at = p(rnd.nextInt(4), rnd.nextInt(3), rnd.nextInt(4));
            Set<BlockPos> near = new TreeSet<>(List.of(at));
            for (Face f : Face.values()) near.add(at.offset(f));
            switch (rnd.nextInt(6)) {
                case 0 -> view.open(rnd.nextInt(3) == 0 ? CABLE : WIRE, at);
                case 1 -> view.device(rnd.nextBoolean() ? BATTERY : WALL_SWITCH, at, Orientation.ofIndex(rnd.nextInt(4))).look(at, rnd.nextBoolean() ? "On" : "Off");
                case 2 -> view.clear(at);
                case 3 -> {
                    if (graph.embedded(at)) push(graph.remove(at));
                }
                case 4 -> {
                    int turn = rnd.nextInt(6);
                    for (int k = 0; k < 6; k++) {
                        Face f = Face.values()[(turn + k) % 6];
                        if (graph.joint(at, f) == null) continue;
                        push(graph.setCut(at, f, !graph.cut(at, f)));
                        cuts++;
                        break;
                    }
                }
                default -> {
                    if (graph.contains(at) && !graph.embedded(at)) {
                        push(graph.embed(at));
                        if (graph.embedded(at)) {
                            view.clear(at);
                            hidden++;
                        }
                    }
                }
            }
            push(graph.update(near));
        }
        assertTrue(cuts > 30 && hidden > 30, cuts + " cuts, " + hidden + " embedded");
    }
}
