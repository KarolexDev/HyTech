package com.karolex.hydrodynamics.grid.world;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;

import com.karolex.hydrodynamics.grid.api.ElementSpec;
import com.karolex.hydrodynamics.grid.api.EngineStats;
import com.karolex.hydrodynamics.grid.api.GridEdit;
import com.karolex.hydrodynamics.grid.api.GridEngine;
import com.karolex.hydrodynamics.grid.api.GridEngineFactory;
import com.karolex.hydrodynamics.grid.api.GridQuery;
import com.karolex.hydrodynamics.grid.api.Link;
import com.karolex.hydrodynamics.grid.api.Reading;
import com.karolex.hydrodynamics.grid.api.WorldSink;

/** An engine that records edits, keeps the element and link sets they describe, and answers queries. */
final class FakeEngine implements GridEngine {
    final List<GridEdit> edits = new ArrayList<>();
    final Map<Long, ElementSpec> elements = new HashMap<>();
    final Set<Link> links = new HashSet<>();
    final byte[] restored;
    boolean closed;
    boolean failSubmit;
    int resends;

    FakeEngine(byte[] restored) {
        this.restored = restored;
    }

    @Override
    public void submit(GridEdit edit) {
        if (failSubmit) throw new IllegalStateException("broken");
        edits.add(edit);
        if (edit instanceof GridEdit.Change c) {
            for (long id : c.removed()) {
                if (elements.remove(id) == null) throw new AssertionError("removed unknown element " + id);
                links.removeIf(l -> l.a() == id || l.b() == id);
            }
            for (Link l : c.linksRemoved())
                if (!links.remove(l)) throw new AssertionError("removed unknown link " + l);
            for (ElementSpec s : c.added())
                if (elements.put(s.id(), s) != null) throw new AssertionError("added element twice " + s.id());
            for (Link l : c.linksAdded()) {
                if (!elements.containsKey(l.a()) || !elements.containsKey(l.b())) throw new AssertionError("dangling link " + l);
                if (!links.add(l)) throw new AssertionError("added link twice " + l);
            }
        } else if (edit instanceof GridEdit.SetParam sp) {
            ElementSpec s = elements.get(sp.element());
            if (s == null) return;
            Map<String, Double> params = new TreeMap<>(s.params());
            params.put(sp.key(), sp.value());
            elements.put(s.id(), new ElementSpec(s.id(), s.kind(), params, s.blocks(), s.ports()));
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public <R> CompletableFuture<R> query(GridQuery<R> query) {
        if (query instanceof GridQuery.Element e) {
            ElementSpec s = elements.get(e.id());
            if (s == null) return CompletableFuture.failedFuture(new IllegalArgumentException("no element " + e.id()));
            int n = s.ports().size();
            double[] potential = new double[n], flow = new double[n];
            for (int i = 0; i < n; i++) {
                potential[i] = 10 + i;
                flow[i] = i == 0 ? 1.5 : -1.5;
            }
            return CompletableFuture.completedFuture((R) new Reading(s.id(), s.kind(), 1, potential, flow, Map.of("level", 2.0), false));
        }
        return CompletableFuture.completedFuture((R) new EngineStats(elements.size(), links.size(), 0, 0, 0, 1, 0, 0, 0, 0, "fake"));
    }

    @Override
    public byte[] snapshot() {
        return ("elements=" + elements.size()).getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public void resendLooks() {
        resends++;
    }

    @Override
    public void close() {
        closed = true;
    }

    /** Starts fake engines and remembers them; can be told to fail. */
    static final class Factory implements GridEngineFactory {
        final List<FakeEngine> started = new ArrayList<>();
        boolean fail;

        @Override
        public GridEngine start(String world, byte[] restore, WorldSink sink) {
            if (fail) throw new UnsupportedOperationException("no engine");
            FakeEngine e = new FakeEngine(restore);
            started.add(e);
            return e;
        }
    }
}
