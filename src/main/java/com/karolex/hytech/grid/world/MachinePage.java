package com.karolex.hytech.grid.world;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.packets.interface_.CustomPageLifetime;
import com.hypixel.hytale.protocol.packets.interface_.CustomUIEventBindingType;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.entities.player.pages.InteractiveCustomUIPage;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.ui.Anchor;
import com.hypixel.hytale.server.core.ui.Value;
import com.hypixel.hytale.server.core.ui.builder.EventData;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.karolex.hytech.grid.api.BlockPos;
import com.karolex.hytech.grid.api.ElementKind;
import com.karolex.hytech.grid.api.ElementSpec;
import com.karolex.hytech.grid.api.GridQuery;
import com.karolex.hytech.grid.api.Ids;
import com.karolex.hytech.grid.api.Reading;

/**
 * The window of one machine for one player: values, settings, fuel, start and stop ({@link MachineView} says what). The
 * grid polls it while it is open ({@link #poll}); only what changed is sent, because the client loses clicks while an
 * update is on its way. It closes when the machine goes or the player walks away.
 * <p>
 * Fuel goes in by clicking the item: a page of ours cannot hold a slot of the game's own item windows.
 */
final class MachinePage extends InteractiveCustomUIPage<MachinePage.Press> {
    private static final String FOLDER = "Pages/HyTech/";
    /** Width of a full bar in MachineBar.ui, and the most fuels shown side by side. */
    private static final int BAR = 220, SLOTS = 6;
    /** How far a player may move away from where the window was opened (m), and how long a message stays (ns). */
    private static final double LEASH = 4;
    private static final long NOTE = 5_000_000_000L;

    /** A button pressed. */
    public static final class Press {
        static final BuilderCodec<Press> CODEC = BuilderCodec.builder(Press.class, Press::new)
                .append(new KeyedCodec<>("Button", Codec.STRING), (p, v) -> p.button = v, p -> p.button).add()
                .append(new KeyedCodec<>("Of", Codec.STRING), (p, v) -> p.of = v, p -> p.of).add()
                .append(new KeyedCodec<>("@Typed", Codec.DOUBLE), (p, v) -> p.typed = v, p -> p.typed).add()
                .build();
        private String button = "", of = "";
        private Double typed;
    }

    private final WorldGrid grid;
    private final BlockPos pos;
    private final ElementKind kind;
    private final Supplies.Desk desk;
    /** What the client shows, by selector. */
    private final Map<String, String> shown = new HashMap<>();
    private List<String> slots = List.of();
    private double reach = Double.NaN;
    private boolean asked, skip;
    private String note = "";
    private long noteEnds = System.nanoTime();

    MachinePage(WorldGrid grid, PlayerRef player, BlockPos pos, ElementKind kind) {
        super(player, CustomPageLifetime.CanDismiss, Press.CODEC);
        this.grid = grid;
        this.pos = pos;
        this.kind = kind;
        this.desk = new Supplies.Desk(grid.core, grid.busy, grid::run, pos, this::say);
    }

    @Override
    public void build(Ref<EntityStore> ref, UICommandBuilder commands, UIEventBuilder events, Store<EntityStore> store) {
        shown.clear();
        slots = List.of();
        ElementSpec spec = grid.graph().elementAt(pos);
        if (spec == null || spec.kind() != kind) return;
        BlockView.Info info = grid.graph().info(pos);
        layout(MachineView.of(spec, look(), null), range(spec), commands, events);
        if (info == null || info.block().isEmpty()) commands.set("#Title.Text", kind.id);
        else commands.set("#Title.TextSpans", Message.translation("server.items." + info.block() + ".name"));
        if (range(spec) != null) commands.set("#Typed.Value", MachineView.value(spec));
        write(MachineView.of(spec, look(), null), commands, events);
    }

    /** What a player can set to any number: the value of a source, the limit of a signal panel. */
    static Dispatch.Range range(ElementSpec spec) {
        return spec.kind() == ElementKind.INSTRUMENT && Instruments.shows(spec) != Instruments.Shows.SIGNAL ? null : Dispatch.range(spec.kind());
    }

    /** Adds the parts this kind has; they stay the same while the window is open. */
    static void layout(MachineView view, Dispatch.Range range, UICommandBuilder commands, UIEventBuilder events) {
        commands.append(FOLDER + "Machine.ui");
        int height = 125 + 30 * view.bars().size() + 24 * ((view.rows().size() + 1) / 2);
        for (int i = 0; i < view.bars().size(); i++) {
            commands.append("#Bars", FOLDER + "MachineBar.ui");
            commands.set("#Bars[" + i + "] #Name.Text", view.bars().get(i).name());
            commands.set("#Bars[" + i + "] #Fill.Background", view.bars().get(i).colour());
        }
        for (int i = 0; i < view.rows().size(); i++) {
            commands.append(i % 2 == 0 ? "#Left" : "#Right", FOLDER + "MachineRow.ui");
            commands.set(row(i) + " #Name.Text", view.rows().get(i).name());
        }
        if (!view.choices().isEmpty()) {
            height += 82;
            commands.append("#Sections", FOLDER + "MachineChoices.ui");
            for (int i = 0; i < view.choices().size(); i++) {
                String at = "#Choices[" + i + "]";
                commands.append("#Choices", FOLDER + "MachineChoice.ui");
                commands.set(at + " #Pick.Text", view.choices().get(i).text());
                press(events, at + " #Pick", "Look", view.choices().get(i).look());
            }
            if (range != null) {
                height += 118;
                commands.append("#Sections", FOLDER + "MachineSteps.ui");
                List<Double> steps = new ArrayList<>();
                for (double s : range.steps().reversed()) steps.add(-s);
                steps.addAll(range.steps());
                for (int i = 0; i < steps.size(); i++) {
                    commands.append("#Steps", FOLDER + "MachineStep.ui");
                    commands.set("#Steps[" + i + "] #Pick.Text", (steps.get(i) > 0 ? "+" : "-") + MachineView.number(Math.abs(steps.get(i))));
                    press(events, "#Steps[" + i + "] #Pick", "Step", Double.toString(steps.get(i)));
                }
                events.addEventBinding(CustomUIEventBindingType.Activating, "#Enter", EventData.of("Button", "Type").append("@Typed", "#Typed.Value"), false);
            }
        }
        if (view.fuelled()) {
            height += 110;
            commands.append("#Sections", FOLDER + "MachineFuel.ui");
            commands.append("#Flame", FOLDER + "MachineFlame.ui");
        }
        if (view.button() != null) {
            height += 44;
            commands.append("#Sections", FOLDER + "MachineButtons.ui");
            commands.append("#Buttons", FOLDER + "MachineButton.ui");
            press(events, "#Buttons[0] #Press", "Main", "");
            if (view.fuelled()) {
                commands.append("#Buttons", FOLDER + "MachineButton.ui");
                commands.set("#Buttons[1] #Press.Text", "Fill up");
                press(events, "#Buttons[1] #Press", "Fill", "");
            }
        }
        Anchor place = new Anchor();
        place.setHeight(Value.of(height));
        commands.setObject("#Place.Anchor", place);
    }

    private static String row(int i) {
        return (i % 2 == 0 ? "#Left[" : "#Right[") + i / 2 + "]";
    }

    private static void press(UIEventBuilder events, String selector, String button, String of) {
        events.addEventBinding(CustomUIEventBindingType.Activating, selector, EventData.of("Button", button).append("Of", of), false);
    }

    @Override
    public void handleDataEvent(Ref<EntityStore> ref, Store<EntityStore> store, Press data) {
        ElementSpec spec = grid.graph().elementAt(pos);
        if (spec == null || spec.kind() != kind || !near(ref, store)) {
            leave();
            return;
        }
        String of = data.of == null ? "" : data.of;
        switch (data.button == null ? "" : data.button) {
            case "Look" -> grid.run(() -> choose(of));
            case "Step" -> grid.run(() -> step(of));
            case "Type" -> {
                Double typed = data.typed;
                if (typed != null && Double.isFinite(typed)) grid.run(() -> type(typed));
            }
            case "Fuel" -> fuel(of, false);
            case "Fill" -> fuel(null, true);
            case "Main" -> {
                if (kind == ElementKind.INSTRUMENT) grid.run(() -> turn(spec));
                else if (kind == ElementKind.FUSE) desk.mend(this::pockets, () -> click(Ids.SFX_CLICK));
                else if (kind == ElementKind.COMBUSTION_GENERATOR || kind == ElementKind.BOILER) desk.toggle(on -> click(on ? Ids.SFX_SWITCH_ON : Ids.SFX_SWITCH_OFF));
            }
            default -> {
            }
        }
    }

    private void fuel(String id, boolean all) {
        if (kind == ElementKind.COMBUSTION_GENERATOR || kind == ElementKind.BOILER) desk.fuel(this::pockets, id, all, () -> click(Ids.SFX_REFUEL));
    }

    private Supplies.Pockets pockets() {
        return Supplies.Pockets.of(playerRef, kind);
    }

    /** Sets the look a player picked. */
    private void choose(String look) {
        BlockView.Info info = grid.view.at(pos);
        if (info == null || info.kind() != kind || kind.lookParam == null || !kind.looks.contains(look)) return;
        String now = Dispatch.lookName(kind, info.look());
        if (Dispatch.range(kind) != null && kind != ElementKind.INSTRUMENT) grid.core.setSetting(pos, Double.NaN);
        if (!look.equals(now))
            HyTechUseInteraction.set(grid, grid.world.getEntityStore().getStore(), pos, info, look, kind.lookValue(look) > kind.lookValue(now));
        soon();
    }

    /** The button of an instrument: the next phase, or back to zero. */
    private void turn(ElementSpec spec) {
        if (Instruments.shows(spec) == Instruments.Shows.ENERGY) grid.core.setSetting(pos, 0);
        else grid.core.setSetting(pos, Math.max(1, spec.param("set")) % 3 + 1);
        click(Ids.SFX_CLICK);
    }

    /** Moves a source's value by a step of one of the buttons. */
    private void step(String by) {
        ElementSpec spec = grid.graph().elementAt(pos);
        if (spec == null || spec.kind() != kind || range(spec) == null) return;
        Dispatch.Range range = range(spec);
        double step;
        try {
            step = Double.parseDouble(by);
        } catch (NumberFormatException e) {
            return;
        }
        if (range.steps().contains(Math.abs(step))) {
            grid.core.setSetting(pos, range.moved(MachineView.value(spec), step));
            click(Ids.SFX_CLICK);
        }
    }

    /** Sets a source to the number a player typed. */
    private void type(double value) {
        ElementSpec spec = grid.graph().elementAt(pos);
        if (spec == null || spec.kind() != kind || range(spec) == null) return;
        Dispatch.Range range = range(spec);
        grid.core.setSetting(pos, range.moved(value, 0));
        if (value < range.low() || value > range.high()) say("It takes " + MachineView.number(range.low()) + " to " + MachineView.number(range.high()));
        click(Ids.SFX_CLICK);
    }

    private void click(String sound) {
        grid.actions().sound(sound, pos);
        soon();
    }

    /** Shows the effect of a click at once. */
    private void soon() {
        skip = false;
        poll();
    }

    private void say(String text) {
        note = text;
        noteEnds = System.nanoTime() + NOTE;
        soon();
    }

    @Override
    public void onDismiss(Ref<EntityStore> ref, Store<EntityStore> store) {
        grid.machines.remove(playerRef.getUuid(), this);
    }

    /** Asks the engine for new values, every second time it is called; false once the window is done with. */
    boolean poll() {
        Ref<EntityStore> ref = playerRef.getReference();
        if (ref == null || !ref.isValid()) return false;
        ElementSpec spec = grid.graph().elementAt(pos);
        if (spec == null || spec.kind() != kind || !near(ref, ref.getStore())) {
            leave();
            return true;
        }
        skip = !skip;
        if (asked || !skip) return true;
        asked = true;
        grid.instruments.read(spec).whenComplete((r, t) -> {
            boolean runs = grid.run(() -> {
                asked = false;
                if (grid.machines.get(playerRef.getUuid()) == this) show(t == null ? r : null);
            });
            if (!runs) asked = false;
        });
        return true;
    }

    /** Whether the player is about where they opened the window. */
    private boolean near(Ref<EntityStore> ref, Store<EntityStore> store) {
        TransformComponent at = store.getComponent(ref, TransformComponent.getComponentType());
        if (at == null) return true;
        double d = at.getPosition().distance(pos.x() + 0.5, pos.y() + 0.5, pos.z() + 0.5);
        if (Double.isNaN(reach)) reach = d;
        return d <= reach + LEASH;
    }

    /** Closes the window, in a task of its own, if the player still has it open. */
    private void leave() {
        grid.run(() -> {
            grid.machines.remove(playerRef.getUuid(), this);
            Ref<EntityStore> ref = playerRef.getReference();
            Player p = ref == null || !ref.isValid() ? null : ref.getStore().getComponent(ref, Player.getComponentType());
            if (p != null && p.getPageManager().getCustomPage() == this) close();
        });
    }

    private String look() {
        BlockView.Info info = grid.graph().info(pos);
        return info == null ? "default" : info.look();
    }

    private void show(Reading r) {
        ElementSpec spec = grid.graph().elementAt(pos);
        if (spec == null || spec.kind() != kind) return;
        UICommandBuilder commands = new UICommandBuilder();
        UIEventBuilder events = new UIEventBuilder();
        if (write(MachineView.of(spec, look(), r), commands, events)) sendUpdate(commands, events, false);
    }

    /** The commands that bring the client up to date; false if there are none. */
    private boolean write(MachineView view, UICommandBuilder commands, UIEventBuilder events) {
        boolean any = text(commands, "#Status.Text", view.status()) | text(commands, "#Status.Style.TextColor", view.tone());
        for (int i = 0; i < view.bars().size(); i++) {
            MachineView.Bar b = view.bars().get(i);
            String at = "#Bars[" + i + "]";
            any |= text(commands, at + " #Value.Text", b.text());
            any |= text(commands, at + " #Fill.Background", b.colour());
            int width = Math.max(1, (int) Math.round(BAR * b.part()));
            if (changed(at + " #Fill.Anchor", Integer.toString(width))) {
                Anchor a = new Anchor();
                a.setLeft(Value.of(0));
                a.setTop(Value.of(0));
                a.setWidth(Value.of(width));
                a.setHeight(Value.of(18));
                commands.setObject(at + " #Fill.Anchor", a);
                any = true;
            }
        }
        for (int i = 0; i < view.rows().size(); i++) any |= text(commands, row(i) + " #Value.Text", view.rows().get(i).text());
        for (int i = 0; i < view.choices().size(); i++)
            any |= text(commands, "#Choices[" + i + "] #Mark.Background", view.choices().get(i).chosen() ? "#f0b428" : "#2b3038");
        ElementSpec spec = grid.graph().elementAt(pos);
        if (spec != null && MachineView.set(spec) != null) any |= text(commands, "#Set.Text", "Set to " + MachineView.set(spec));
        if (view.button() != null) {
            any |= text(commands, "#Buttons[0] #Press.Text", view.button());
            any |= flag(commands, "#Buttons[0] #Press.Disabled", !view.usable());
        }
        if (view.fuelled()) {
            any |= flag(commands, "#Lit.Visible", view.burning());
            Supplies.Pockets pockets = pockets();
            any |= slots(pockets == null ? Map.of() : Supplies.kinds(pockets), commands, events);
        }
        return any | text(commands, "#Note.Text", System.nanoTime() - noteEnds < 0 ? note : MachineView.hint(kind));
    }

    /** One slot per kind of fuel the player carries. */
    private boolean slots(Map<String, Integer> fuels, UICommandBuilder commands, UIEventBuilder events) {
        List<String> ids = new ArrayList<>(fuels.keySet());
        if (ids.size() > SLOTS) ids = ids.subList(0, SLOTS);
        boolean any = text(commands, "#Hint.Text", ids.isEmpty() ? "You carry no fuel for it" : "Click a fuel to put one in");
        if (!ids.equals(slots)) {
            slots = List.copyOf(ids);
            commands.clear("#Slots");
            shown.keySet().removeIf(k -> k.startsWith("#Slots["));
            for (int i = 0; i < ids.size(); i++) {
                String at = "#Slots[" + i + "]";
                commands.append("#Slots", FOLDER + "MachineSlot.ui");
                commands.set(at + " #Item.ItemId", ids.get(i));
                press(events, at + " #Put", "Fuel", ids.get(i));
            }
            any = true;
        }
        for (int i = 0; i < ids.size(); i++) any |= text(commands, "#Slots[" + i + "] #Count.Text", Integer.toString(fuels.get(ids.get(i))));
        return any;
    }

    private boolean changed(String selector, String value) {
        return !Objects.equals(value, shown.put(selector, value));
    }

    private boolean text(UICommandBuilder commands, String selector, String text) {
        if (!changed(selector, text)) return false;
        commands.set(selector, text);
        return true;
    }

    private boolean flag(UICommandBuilder commands, String selector, boolean on) {
        if (!changed(selector, Boolean.toString(on))) return false;
        commands.set(selector, on);
        return true;
    }
}
