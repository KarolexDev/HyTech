package com.karolex.hytech.grid.world;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import org.joml.Vector3d;
import org.joml.Vector3dc;

import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.Conductor;
import com.karolex.hytech.grid.api.Domain;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.ElementSpec;
import com.karolex.hytech.grid.api.Face;
import com.karolex.hytech.grid.api.PortSpec;

/**
 * A pin of the multimeter on a wire, a conductor of a cable or a terminal of a device: the cell and point touched, and the
 * conductor. The element is looked up again each time ({@link #contact}), because the graph replaces elements all the time.
 */
record MeterPin(BlockPos cell, Vector3dc point, Conductor conductor) {
    /** A port of an element of the graph. */
    record Contact(ElementSpec spec, PortSpec port) {
        boolean same(Contact o) {
            return o != null && spec.id() == o.spec.id() && port.index() == o.port.index();
        }
    }

    /** What a pin at `point` on `cell` can touch: the conductors at the nearest terminal, phases first and the neutral last. */
    static List<Contact> contacts(ElementSpec spec, Vector3dc point) {
        if (spec == null) return List.of();
        PortSpec nearest = null;
        double least = Double.POSITIVE_INFINITY;
        for (PortSpec p : spec.ports()) {
            if (p.conductor().domain != Domain.ELECTRIC) continue;
            double d = new Vector3d(p.block().x() + 0.5 + 0.5 * p.face().dx, p.block().y() + 0.5 + 0.5 * p.face().dy, p.block().z() + 0.5 + 0.5 * p.face().dz)
                    .distanceSquared(point);
            if (d < least - 1e-9) {
                least = d;
                nearest = p;
            }
        }
        List<Contact> out = new ArrayList<>();
        if (nearest == null) return out;
        for (PortSpec p : spec.ports())
            if (p.conductor().domain == Domain.ELECTRIC && p.block().equals(nearest.block()) && p.face() == nearest.face()) out.add(new Contact(spec, p));
        out.sort(Comparator.comparingInt(c -> rank(c.port.conductor())));
        return out;
    }

    private static int rank(Conductor c) {
        return switch (c) {
            case CABLE_L2 -> 1;
            case CABLE_L3 -> 2;
            case CABLE_B -> 3;
            default -> 0;
        };
    }

    /**
     * The contact a click means. The red pin takes the first live conductor, the black one the neutral; measuring amps, both
     * take the same conductor (`other` is the other pin's). A click where the pin already is (`before`) moves it to the next
     * conductor. Never the port the other pin is on, unless there is no other. Null without contacts.
     */
    static Contact choose(List<Contact> contacts, boolean red, boolean amps, Contact before, Contact other) {
        if (contacts.isEmpty()) return null;
        int n = contacts.size(), first = red ? 0 : n - 1;
        for (int i = 0; i < n; i++) if (amps && other != null && contacts.get(i).port.conductor() == other.port.conductor()) first = i;
        for (int i = 0; i < n; i++) if (contacts.get(i).same(before)) first = (i + 1) % n;
        for (int i = 0; i < n; i++) if (!contacts.get((first + i) % n).same(other)) return contacts.get((first + i) % n);
        return contacts.get(first);
    }

    /** What the pin touches now, or null if it hangs in the air. */
    Contact contact(BlockGraph graph) {
        for (Contact c : contacts(graph.elementAt(cell), point)) if (c.port.conductor() == conductor) return c;
        return null;
    }

    /** The contact's name in chat, e.g. "Cable, yellow/L2" or "Battery, plus, east side". */
    static String name(Contact c, boolean ac) {
        ElementKind kind = BlockGraph.blockKind(c.spec.kind());
        PortSpec p = c.port;
        String s = kind.id;
        if (p.conductor() != Conductor.WIRE) s += ", " + Readouts.conductor(p, ac);
        else if (!p.role().isEmpty()) s += ", " + p.role();
        return kind.shape == ElementKind.Shape.DEVICE ? s + ", " + p.face().name().toLowerCase(Locale.ROOT) + " side" : s;
    }

    /** The middle of a clicked face, for clients that do not say where they hit. */
    static Vector3d middle(BlockPos cell, Face face) {
        double r = face == null ? 0 : 0.5;
        return new Vector3d(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5).add(face == null ? 0 : r * face.dx, face == null ? 0 : r * face.dy, face == null ? 0 : r * face.dz);
    }
}
