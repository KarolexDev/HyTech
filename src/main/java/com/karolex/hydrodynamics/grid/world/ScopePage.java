package com.karolex.hydrodynamics.grid.world;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.packets.interface_.CustomPageLifetime;
import com.hypixel.hytale.protocol.packets.interface_.CustomUIEventBindingType;
import com.hypixel.hytale.server.core.entity.entities.player.pages.InteractiveCustomUIPage;
import com.hypixel.hytale.server.core.ui.builder.EventData;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.karolex.hydrodynamics.grid.api.BlockPos;
import com.karolex.hydrodynamics.grid.api.ElementKind;
import com.karolex.hydrodynamics.grid.api.ElementSpec;
import com.karolex.hydrodynamics.grid.api.GridQuery;

/**
 * The oscilloscope's screen for one player. While it is open the grid polls it ({@link #poll}); only what changed is
 * sent, so a steady picture costs nothing. The client loses clicks while an update is on its way, one more reason.
 */
final class ScopePage extends InteractiveCustomUIPage<ScopePage.Press> {
    /** Seconds between two looks at the engine. */
    static final float INTERVAL = 0.25f;
    private static final String DOCUMENT = "Pages/Hydrodynamics/Oscilloscope.ui";
    private static final List<String> BUTTONS = List.of("Volts", "Amps", "Faster", "Slower", "Finer", "Coarser", "Auto", "Hold");

    /** A button pressed. */
    public static final class Press {
        static final BuilderCodec<Press> CODEC = BuilderCodec.builder(Press.class, Press::new)
                .append(new KeyedCodec<>("Button", Codec.STRING), (p, v) -> p.button = v, p -> p.button).add()
                .build();
        private String button = "";
    }

    private final WorldGrid grid;
    private final BlockPos pos;
    private final Scope scope = new Scope();
    /** What the client shows, by selector. */
    private final Map<String, String> shown = new HashMap<>();
    private boolean asked;

    ScopePage(WorldGrid grid, PlayerRef player, BlockPos pos) {
        super(player, CustomPageLifetime.CanDismiss, Press.CODEC);
        this.grid = grid;
        this.pos = pos;
    }

    @Override
    public void build(Ref<EntityStore> ref, UICommandBuilder commands, UIEventBuilder events, Store<EntityStore> store) {
        commands.append(DOCUMENT);
        for (String b : BUTTONS)
            events.addEventBinding(CustomUIEventBindingType.Activating, "#" + b, EventData.of("Button", b), false);
        shown.clear();
        write(commands);
    }

    @Override
    public void handleDataEvent(Ref<EntityStore> ref, Store<EntityStore> store, Press data) {
        scope.press(data.button == null ? "" : data.button);
        update();
    }

    @Override
    public void onDismiss(Ref<EntityStore> ref, Store<EntityStore> store) {
        grid.scopes.remove(playerRef.getUuid(), this);
    }

    /** Asks the engine for the next sample; false if the player is gone. */
    boolean poll() {
        Ref<EntityStore> ref = playerRef.getReference();
        if (ref == null || !ref.isValid()) return false;
        ElementSpec spec = grid.graph().elementAt(pos);
        if (asked || scope.held() || spec == null || spec.kind() != ElementKind.OSCILLOSCOPE) return true;
        asked = true;
        grid.core.query(new GridQuery.Element(spec.id())).whenComplete((r, t) -> {
            boolean runs = grid.run(() -> {
                asked = false;
                if (r == null || grid.scopes.get(playerRef.getUuid()) != this) return;
                scope.add(Scope.measure(spec, r));
                update();
            });
            if (!runs) asked = false;
        });
        return true;
    }

    private void update() {
        UICommandBuilder commands = new UICommandBuilder();
        if (write(commands)) sendUpdate(commands, false);
    }

    /** The commands that bring the client up to date; false if there are none. */
    private boolean write(UICommandBuilder commands) {
        boolean any = false;
        String traces = Scope.document(scope.bars());
        if (!traces.equals(shown.put("#Traces", traces))) {
            commands.clear("#Traces");
            commands.appendInline("#Traces", traces);
            any = true;
        }
        any |= text(commands, "#Scales", scope.scales());
        for (int k = 0; k < 3; k++) any |= text(commands, "#Reading" + (k + 1), scope.reading(k));
        any |= text(commands, "#Quantity", scope.amps() ? "Current" : "Voltage to N");
        any |= text(commands, "#Hold", scope.held() ? "Run" : "Hold");
        return any;
    }

    private boolean text(UICommandBuilder commands, String id, String text) {
        if (text.equals(shown.put(id, text))) return false;
        commands.set(id + ".Text", text);
        return true;
    }
}
