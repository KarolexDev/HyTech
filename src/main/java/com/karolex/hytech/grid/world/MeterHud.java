package com.karolex.hytech.grid.world;

import com.hypixel.hytale.server.core.entity.entities.player.hud.CustomUIHud;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;

/** The multimeter's display in the corner of the screen. */
final class MeterHud extends CustomUIHud {
    static final String KEY = "HyTechMultimeter";
    private static final int SCALE = 5;
    private static final String DOCUMENT = """
            Group {
              Anchor: (Right: 40, Bottom: 150, Width: 270, Height: 170);
              Background: #d9962b;

              Group {
                Anchor: (Left: 10, Top: 10, Width: 250, Height: 150);
                Background: #1b1b20;

                Group #MeterDisplay {
                  Anchor: (Left: 10, Top: 10, Width: 230, Height: 130);
                }
              }
            }
            """;

    private MeterFace face;

    MeterHud(PlayerRef player, MeterFace face) {
        super(player, KEY);
        this.face = face;
    }

    @Override
    protected void build(UICommandBuilder commands) {
        commands.appendInline(null, DOCUMENT);
        commands.appendInline("#MeterDisplay", face.document(SCALE));
    }

    /** Sends the display if it has changed. */
    void show(MeterFace now) {
        if (now.equals(face)) return;
        face = now;
        UICommandBuilder commands = new UICommandBuilder();
        commands.clear("#MeterDisplay");
        commands.appendInline("#MeterDisplay", now.document(SCALE));
        update(false, commands);
    }
}
