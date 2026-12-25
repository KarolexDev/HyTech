package com.karolex.hydrodynamics.grid.world;

import java.util.UUID;

import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.client.SimpleBlockInteraction;
import com.karolex.hydrodynamics.grid.api.BlockPos;
import com.karolex.hydrodynamics.grid.api.Ids;

/**
 * A line reel ({@link Ids#HANG_LINE}) used on a pole: the first use remembers the pole, the second one hangs a line to
 * it. Sneaking takes the pole's lines down.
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
        int phases = hit.held() != null && hit.held().getItemId().startsWith(Ids.LINE_REEL_3P) ? 3 : 1;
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
        if (!HydroUseInteraction.takeOne(hit.context(), hit.buffer(), hit.held())) return false;
        grid.core.hang(from, pole, phases);
        grid.lineStarts.remove(who);
        grid.showLines();
        grid.actions().sound(Ids.SFX_CLICK, pole);
        hit.say("Line hung, " + Readouts.num(graph.element(new BlockGraph.Line(from, pole, phases)).param("length")) + " m");
        return true;
    }
}
