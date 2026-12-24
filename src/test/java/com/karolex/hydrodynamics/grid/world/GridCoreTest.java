package com.karolex.hydrodynamics.grid.world;

import static com.karolex.hydrodynamics.grid.world.MemoryView.p;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;

import org.junit.jupiter.api.Test;

import com.karolex.hydrodynamics.grid.api.ElementKind;
import com.karolex.hydrodynamics.grid.api.GridEdit;
import com.karolex.hydrodynamics.grid.api.GridQuery;
import com.karolex.hydrodynamics.grid.api.Reading;

class GridCoreTest {
    private final MemoryView view = new MemoryView();
    private final BlockGraph graph = new BlockGraph(view);
    private final FakeEngine.Factory factory = new FakeEngine.Factory();
    private final List<String> log = new ArrayList<>();
    private long now = 0;

    private GridCore core(byte[] snapshot, boolean synced) {
        return new GridCore("w", graph, snapshot, synced, log::add, () -> now);
    }

    private void twoPipes() {
        view.open(ElementKind.PIPE, p(0, 0, 0)).open(ElementKind.PIPE, p(1, 0, 0));
        graph.update(List.of(p(0, 0, 0), p(1, 0, 0)));
    }

    @Test
    void freshEngineGetsTheWholeGraph() {
        twoPipes();
        GridCore core = core(null, false);
        assertTrue(core.start(factory, a -> { }));
        FakeEngine e = factory.started.get(0);
        assertNull(e.restored);
        assertEquals(1, e.edits.size());
        assertEquals(graph.full(), e.edits.get(0));
        assertTrue(core.running());
    }

    @Test
    void syncedSnapshotResumes() {
        twoPipes();
        byte[] snap = "s".getBytes(StandardCharsets.UTF_8);
        GridCore core = core(snap, true);
        core.start(factory, a -> { });
        FakeEngine e = factory.started.get(0);
        assertSame(snap, e.restored);
        assertTrue(e.edits.isEmpty());
    }

    @Test
    void unsyncedSnapshotIsDropped() {
        twoPipes();
        GridCore core = core("s".getBytes(StandardCharsets.UTF_8), false);
        core.start(factory, a -> { });
        assertNull(factory.started.get(0).restored);
        assertEquals(1, factory.started.get(0).edits.size());
    }

    @Test
    void failedStartKeepsTheWorldGoing() throws Exception {
        factory.fail = true;
        GridCore core = core("s".getBytes(StandardCharsets.UTF_8), true);
        assertFalse(core.start(factory, a -> { }));
        assertFalse(core.running());
        assertEquals(1, log.size());

        // the graph goes on without an engine
        view.open(ElementKind.PIPE, p(0, 0, 0));
        assertEquals(1, core.place(p(0, 0, 0)).added().size());
        assertThrows(ExecutionException.class, () -> core.query(new GridQuery.Stats()).get());
        assertFalse(core.saved().synced());

        // the next start fills a fresh engine from the graph
        factory.fail = false;
        assertTrue(core.start(factory, a -> { }));
        FakeEngine e = factory.started.get(0);
        assertNull(e.restored);
        assertEquals(1, e.elements.size());
    }

    @Test
    void brokenEngineIsDropped() {
        GridCore core = core(null, false);
        core.start(factory, a -> { });
        FakeEngine e = factory.started.get(0);
        e.failSubmit = true;
        view.open(ElementKind.PIPE, p(0, 0, 0));
        core.place(p(0, 0, 0));
        assertFalse(core.running());
        assertTrue(e.closed);
        assertFalse(core.saved().synced());
    }

    @Test
    void changesGoToTheEngine() throws Exception {
        GridCore core = core(null, false);
        core.start(factory, a -> { });
        FakeEngine e = factory.started.get(0);
        view.open(ElementKind.PIPE, p(0, 0, 0));
        core.place(p(0, 0, 0));
        assertEquals(1, e.elements.size());
        assertTrue(BlockGraph.isEmpty(core.update(List.of(p(0, 0, 0)))));
        assertEquals(1, e.edits.size());   // the empty change is not sent
        core.submit(new GridEdit.SetParam(1, "r", 2));
        assertEquals(2, e.edits.size());
        Reading r = core.query(new GridQuery.Element(1)).get();
        assertEquals(1, r.id());
        core.resendLooks();
        assertEquals(1, e.resends);
    }

    @Test
    void lookChangesSendTheirParameter() {
        GridCore core = core(null, false);
        core.start(factory, a -> { });
        FakeEngine e = factory.started.get(0);
        view.device(ElementKind.SWITCH, p(0, 0, 0), Orientation.NONE);
        core.place(p(0, 0, 0));
        assertEquals(0.0, e.elements.get(1L).param("on"));
        view.look(p(0, 0, 0), "On");
        assertTrue(BlockGraph.isEmpty(core.update(List.of(p(0, 0, 0)))));
        assertEquals(new GridEdit.SetParam(1, "on", 1.0), e.edits.get(e.edits.size() - 1));
        assertEquals(1.0, e.elements.get(1L).param("on"));
    }

    @Test
    void snapshotsRightAfterAChangeAreNotTrusted() {
        GridCore core = core(null, false);
        core.start(factory, a -> { });
        assertTrue(core.saved().synced());
        view.open(ElementKind.PIPE, p(0, 0, 0));
        now = 1_000;
        core.place(p(0, 0, 0));
        assertFalse(core.saved().synced());
        now += GridCore.SETTLE_NANOS + 1;
        GridCore.Saved s = core.saved();
        assertTrue(s.synced());
        assertArrayEquals("elements=1".getBytes(StandardCharsets.UTF_8), s.snapshot());
    }

    @Test
    void closeKeepsTheLastSnapshot() {
        twoPipes();
        GridCore core = core(null, false);
        core.start(factory, a -> { });
        now += GridCore.SETTLE_NANOS + 1;
        core.close();
        assertTrue(factory.started.get(0).closed);
        assertFalse(core.running());
        GridCore.Saved s = core.saved();
        assertTrue(s.synced());
        assertArrayEquals("elements=1".getBytes(StandardCharsets.UTF_8), s.snapshot());
    }
}
