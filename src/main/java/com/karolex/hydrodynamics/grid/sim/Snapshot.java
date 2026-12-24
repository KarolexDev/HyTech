package com.karolex.hydrodynamics.grid.sim;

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

import com.karolex.hydrodynamics.grid.api.BlockPos;
import com.karolex.hydrodynamics.grid.api.Conductor;
import com.karolex.hydrodynamics.grid.api.ElementKind;
import com.karolex.hydrodynamics.grid.api.ElementSpec;
import com.karolex.hydrodynamics.grid.api.Face;
import com.karolex.hydrodynamics.grid.api.Link;
import com.karolex.hydrodynamics.grid.api.PortSpec;

/**
 * The engine's saved state, version 1 (DataOutputStream, big-endian):
 *
 * <pre>
 * int magic "HGRD", short version, double clock,
 * int elements, each: long id, utf kind, int params {utf key, double value},
 *     int blocks {int x, y, z}, int ports {utf conductor, int x, y, z, utf face, double elevation, utf role},
 *     boolean burnt, double base time, int states {double}, utf look ("" = base), double acSince,
 * int links, each: long a, int portA, long b, int portB.
 * </pre>
 *
 * States are those at the element's island base time; on restore every island resumes from its
 * base time and catches up to the clock by its closed form.
 */
final class Snapshot {
    private Snapshot() {
    }

    static final int MAGIC = 0x48475244;
    static final short VERSION = 1;

    /** A restored model: elements (with states), links, base times, clock. */
    record Saved(double clock, List<Part> parts, List<Link> links, Map<Long, Double> base) {
    }

    static byte[] write(Sim sim) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(4096);
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeInt(MAGIC);
            out.writeShort(VERSION);
            out.writeDouble(sim.now);
            out.writeInt(sim.parts.size());
            for (Part p : sim.parts.values()) {
                out.writeLong(p.id);
                out.writeUTF(p.kind.id);
                out.writeInt(p.params.size());
                for (Map.Entry<String, Double> e : p.params.entrySet()) {
                    out.writeUTF(e.getKey());
                    out.writeDouble(e.getValue());
                }
                out.writeInt(p.blocks.size());
                for (BlockPos b : p.blocks) pos(out, b);
                out.writeInt(p.ports.size());
                for (PortSpec s : p.ports) {
                    out.writeUTF(s.conductor().name());
                    pos(out, s.block());
                    out.writeUTF(s.face().name());
                    out.writeDouble(s.elevation());
                    out.writeUTF(s.role() == null ? "" : s.role());
                }
                out.writeBoolean(p.burnt);
                out.writeDouble(p.isl != null ? p.isl.t0 : sim.now);
                out.writeInt(p.st.length);
                for (double v : p.st) out.writeDouble(v);
                out.writeUTF(p.sent == null ? "" : p.sent);
                out.writeDouble(p.acSince);
            }
            out.writeInt(sim.links.size());
            for (Link l : sim.links.keySet()) {
                out.writeLong(l.a());
                out.writeInt(l.portA());
                out.writeLong(l.b());
                out.writeInt(l.portB());
            }
            out.flush();
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void pos(DataOutputStream out, BlockPos b) throws IOException {
        out.writeInt(b.x());
        out.writeInt(b.y());
        out.writeInt(b.z());
    }

    private static BlockPos pos(DataInputStream in) throws IOException {
        return new BlockPos(in.readInt(), in.readInt(), in.readInt());
    }

    static Saved read(byte[] data) {
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
            if (in.readInt() != MAGIC) throw new IllegalArgumentException("not a grid snapshot");
            short version = in.readShort();
            if (version != VERSION) throw new IllegalArgumentException("unknown snapshot version " + version);
            double clock = in.readDouble();
            int n = in.readInt();
            List<Part> parts = new ArrayList<>(n);
            Map<Long, Double> base = new HashMap<>();
            for (int i = 0; i < n; i++) {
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
                Part p = Parts.create(new ElementSpec(id, kind, params, blocks, ports));
                p.burnt = in.readBoolean();
                base.put(id, in.readDouble());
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
            for (int i = 0; i < nl; i++) links.add(new Link(in.readLong(), in.readInt(), in.readLong(), in.readInt()));
            return new Saved(clock, parts, links, base);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
