package com.karolex.hytech.grid.sim;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.Conductor;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.ElementSpec;
import com.karolex.hytech.grid.api.Face;
import com.karolex.hytech.grid.api.GridEdit;
import com.karolex.hytech.grid.api.Link;
import com.karolex.hytech.grid.api.PortSpec;

/**
 * The engine's saved state, version 3 (DataOutputStream, big-endian):
 *
 * <pre>
 * int magic "HGRD", short version, double clock,
 * int elements, each: spec, boolean burnt, double base time, int states {double},
 *     utf look ("" = base), double acSince,
 * int links, each: link,
 * pending edits, each: byte 1 (Change: int removed {long}, int added {spec},
 *     int linksRemoved {link}, int linksAdded {link}), byte 2 (SetParam: long, utf key, double) or
 *     byte 3 (AddFuel: long, double; new in version 3, the only difference to version 2),
 * int number of pending edits.
 *
 * spec = long id, utf kind, int params {utf key, double value}, int blocks {int x, y, z},
 *        int ports {utf conductor, int x, y, z, utf face, double elevation, utf role}
 * link = long a, int portA, long b, int portB
 * </pre>
 *
 * States are those at the element's island base time; on restore every island resumes from its
 * base time and catches up to the clock by its closed form, then the pending edits apply in
 * order. Pending edits are those submitted before the snapshot was taken but not yet applied
 * when the state was written; their count comes last so that {@link #append} only adds bytes.
 */
final class Snapshot {
    private Snapshot() {
    }

    static final int MAGIC = 0x48475244;
    static final short VERSION = 3, OLDEST = 2;
    private static final byte CHANGE = 1, SET_PARAM = 2, ADD_FUEL = 3;

    /** A restored model: elements (with states), links, base times, clock, edits still to apply. */
    record Saved(double clock, List<Part> parts, List<Link> links, Map<Long, Double> base, List<GridEdit> pending) {
    }

    /** The state of the model without multimeters, with no pending edits. */
    static byte[] write(Sim sim) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(4096);
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeInt(MAGIC);
            out.writeShort(VERSION);
            out.writeDouble(sim.now);
            List<Part> parts = sim.parts.values().stream().filter(p -> p.kind != ElementKind.METER).toList();
            out.writeInt(parts.size());
            for (Part p : parts) {
                spec(out, p.id, p.kind, p.params, p.blocks, p.ports);
                out.writeBoolean(p.burnt);
                out.writeDouble(p.isl != null ? p.isl.t0 : sim.now);
                out.writeInt(p.st.length);
                for (double v : p.st) out.writeDouble(v);
                out.writeUTF(p.sent == null ? "" : p.sent);
                out.writeDouble(p.acSince);
            }
            List<LinkObj> links = sim.links.values().stream().filter(l -> l.a.kind != ElementKind.METER && l.b.kind != ElementKind.METER).toList();
            out.writeInt(links.size());
            for (LinkObj l : links) link(out, l.link);
            out.writeInt(0);
            out.flush();
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The snapshot with more pending edits after those it has (Touch edits are left out). */
    static byte[] append(byte[] snap, List<GridEdit> edits) {
        try {
            int end = snap.length - 4;
            int had = new DataInputStream(new ByteArrayInputStream(snap, end, 4)).readInt();
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(snap.length + 256 * edits.size());
            bytes.write(snap, 0, end);
            DataOutputStream out = new DataOutputStream(bytes);
            int n = had;
            for (GridEdit e : edits) {
                switch (e) {
                    case GridEdit.Change c -> {
                        out.writeByte(CHANGE);
                        out.writeInt(c.removed().size());
                        for (long id : c.removed()) out.writeLong(id);
                        out.writeInt(c.added().size());
                        for (ElementSpec s : c.added()) spec(out, s.id(), s.kind(), s.params(), s.blocks(), s.ports());
                        out.writeInt(c.linksRemoved().size());
                        for (Link l : c.linksRemoved()) link(out, l);
                        out.writeInt(c.linksAdded().size());
                        for (Link l : c.linksAdded()) link(out, l);
                        n++;
                    }
                    case GridEdit.SetParam s -> {
                        out.writeByte(SET_PARAM);
                        out.writeLong(s.element());
                        out.writeUTF(s.key());
                        out.writeDouble(s.value());
                        n++;
                    }
                    case GridEdit.AddFuel f -> {
                        out.writeByte(ADD_FUEL);
                        out.writeLong(f.element());
                        out.writeDouble(f.seconds());
                        n++;
                    }
                    case GridEdit.Touch t -> {
                        // a touch lasts seconds: not worth resuming
                    }
                    case GridEdit.Measure m -> {
                        // a multimeter is never saved
                    }
                    case GridEdit.StopMeasure m -> {
                    }
                }
            }
            out.writeInt(n);
            out.flush();
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static Saved read(byte[] data) {
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
            if (in.readInt() != MAGIC) throw new IllegalArgumentException("not a grid snapshot");
            short version = in.readShort();
            if (version < OLDEST || version > VERSION) throw new IllegalArgumentException("unknown snapshot version " + version);
            int pendingCount = new DataInputStream(new ByteArrayInputStream(data, data.length - 4, 4)).readInt();
            double clock = in.readDouble();
            int n = in.readInt();
            List<Part> parts = new ArrayList<>(n);
            Map<Long, Double> base = new HashMap<>();
            for (int i = 0; i < n; i++) {
                Part p = Parts.create(spec(in));
                p.burnt = in.readBoolean();
                base.put(p.id, in.readDouble());
                int ns = in.readInt();
                for (int k = 0; k < ns; k++) {
                    double v = in.readDouble();
                    if (k < p.st.length) p.st[k] = v;
                }
                String look = in.readUTF();
                p.sent = look.isEmpty() ? null : look;
                if (p.sent != null) p.want = p.sent;
                p.acSince = in.readDouble();
                parts.add(p);
            }
            int nl = in.readInt();
            List<Link> links = new ArrayList<>(nl);
            for (int i = 0; i < nl; i++) links.add(link(in));
            List<GridEdit> pending = new ArrayList<>(pendingCount);
            for (int i = 0; i < pendingCount; i++) {
                byte type = in.readByte();
                if (type == CHANGE) {
                    List<Long> removed = new ArrayList<>();
                    for (int k = in.readInt(); k > 0; k--) removed.add(in.readLong());
                    List<ElementSpec> added = new ArrayList<>();
                    for (int k = in.readInt(); k > 0; k--) added.add(spec(in));
                    List<Link> lr = new ArrayList<>(), la = new ArrayList<>();
                    for (int k = in.readInt(); k > 0; k--) lr.add(link(in));
                    for (int k = in.readInt(); k > 0; k--) la.add(link(in));
                    pending.add(new GridEdit.Change(removed, added, lr, la));
                } else if (type == SET_PARAM) {
                    pending.add(new GridEdit.SetParam(in.readLong(), in.readUTF(), in.readDouble()));
                } else if (type == ADD_FUEL) {
                    pending.add(new GridEdit.AddFuel(in.readLong(), in.readDouble()));
                } else {
                    throw new IllegalArgumentException("unknown pending edit " + type);
                }
            }
            if (in.readInt() != pendingCount) throw new IllegalArgumentException("snapshot length mismatch");
            return new Saved(clock, parts, links, base, pending);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void spec(DataOutputStream out, long id, ElementKind kind, Map<String, Double> params, List<BlockPos> blocks,
                             List<PortSpec> ports) throws IOException {
        out.writeLong(id);
        out.writeUTF(kind.id);
        out.writeInt(params.size());
        for (Map.Entry<String, Double> e : params.entrySet()) {
            out.writeUTF(e.getKey());
            out.writeDouble(e.getValue());
        }
        out.writeInt(blocks.size());
        for (BlockPos b : blocks) pos(out, b);
        out.writeInt(ports.size());
        for (PortSpec s : ports) {
            out.writeUTF(s.conductor().name());
            pos(out, s.block());
            out.writeUTF(s.face().name());
            out.writeDouble(s.elevation());
            out.writeUTF(s.role() == null ? "" : s.role());
        }
    }

    private static ElementSpec spec(DataInputStream in) throws IOException {
        long id = in.readLong();
        ElementKind kind = ElementKind.fromId(in.readUTF());
        int np = in.readInt();
        Map<String, Double> params = new HashMap<>();
        for (int k = 0; k < np; k++) params.put(in.readUTF(), in.readDouble());
        int nb = in.readInt();
        List<BlockPos> blocks = new ArrayList<>(nb);
        for (int k = 0; k < nb; k++) blocks.add(pos(in));
        int nports = in.readInt();
        List<PortSpec> ports = new ArrayList<>(nports);
        for (int k = 0; k < nports; k++) {
            Conductor c = Conductor.valueOf(in.readUTF());
            BlockPos b = pos(in);
            Face f = Face.valueOf(in.readUTF());
            double el = in.readDouble();
            ports.add(new PortSpec(k, c, b, f, el, in.readUTF()));
        }
        return new ElementSpec(id, kind, params, blocks, ports);
    }

    private static void link(DataOutputStream out, Link l) throws IOException {
        out.writeLong(l.a());
        out.writeInt(l.portA());
        out.writeLong(l.b());
        out.writeInt(l.portB());
    }

    private static Link link(DataInputStream in) throws IOException {
        return new Link(in.readLong(), in.readInt(), in.readLong(), in.readInt());
    }

    private static void pos(DataOutputStream out, BlockPos b) throws IOException {
        out.writeInt(b.x());
        out.writeInt(b.y());
        out.writeInt(b.z());
    }

    private static BlockPos pos(DataInputStream in) throws IOException {
        return new BlockPos(in.readInt(), in.readInt(), in.readInt());
    }
}
