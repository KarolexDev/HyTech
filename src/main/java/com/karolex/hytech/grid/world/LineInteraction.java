package com.karolex.hytech.grid.world;

import java.util.UUID;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.protocol.GameMode;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.client.SimpleBlockInteraction;
import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.Ids;

/**
 * A line reel ({@link Ids#HANG_LINE}) used on a pole: the first use remembers the pole, the second one hangs a line to
 * it, with as many phases as the poles have, for light cable from the inventory. Sneaking takes the pole's lines down.
 */
public final class LineInteraction extends ToolInteraction {
    public static final BuilderCodec<LineInteraction> CODEC =
            BuilderCodec.builder(LineInteraction.class, LineInteraction::new, SimpleBlockInteraction.CODEC).build();

    @Override
    protected boolean apply(Hit hit) {
        WorldGrid grid = hit.grid();
        BlockGraph graph = grid.graph();
        UUID who = hit.player().getUuid();
        BlockPos pole = hit.pos();
        if (hit.sneaking()) {
            boolean started = grid.lineStarts.remove(who) != null;
            if (grid.actions().unhang(pole, hit)) return true;
            if (started) hit.say("Line let go");
            return started;
        }
        BlockView.Info here = graph.info(pole);
        int phases = here == null ? 1 : PortLayout.phases(here.kind(), here.params());
        BlockPos from = grid.lineStarts.get(who);
        if (from != null && !graph.contains(from)) from = null;
        if (from == null || from.equals(pole)) {
            String why = graph.cannotStart(pole, phases);
            if (why != null) {
                hit.say(why);
                return false;
            }
            if (from != null) {
                grid.lineStarts.remove(who);
                hit.say("Line let go");
                return true;
            }
            grid.lineStarts.put(who, pole);
            hit.say("The line starts here. Use the reel on another pole, at most " + BlockGraph.MAX_SPAN + " blocks away");
            grid.actions().sound(Ids.SFX_CLICK, pole);
            return true;
        }
        String why = graph.cannotHang(from, pole, phases);
        if (why != null) {
            hit.say(why);
            return false;
        }
        BlockGraph.Line line = new BlockGraph.Line(from, pole, phases);
        int cable = LineVisuals.cost(line, graph.info(line.a()), graph.info(line.b()));
        if (!take(hit, cable)) {
            hit.say("This line takes " + cable + " cables, you have too few");
            return false;
        }
        grid.core.hang(from, pole, phases);
        grid.lineStarts.remove(who);
        grid.showLines();
        grid.actions().sound(Ids.SFX_CLICK, pole);
        hit.say("Line hung, " + Readouts.num(graph.element(line).param("length")) + " m, " + cable + " cables");
        return true;
    }

    /** Takes light cable out of the player's inventory (players in creative mode keep it); false if there is too little. */
    private static boolean take(Hit hit, int cable) {
        Player player = hit.who() == null ? null : hit.buffer().getComponent(hit.who(), Player.getComponentType());
        if (player == null) return false;
        if (player.getGameMode() == GameMode.Creative) return true;
        return InventoryComponent.getCombined(hit.buffer(), hit.who(), InventoryComponent.HOTBAR_FIRST).removeItemStack(new ItemStack(Ids.CABLE, cable)).succeeded();
    }
}
