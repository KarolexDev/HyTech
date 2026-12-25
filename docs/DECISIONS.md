# Decisions made without asking (redesign, from 2026-12-25)

Each one is easy to undo; tell me the number if you want it changed.

1. **Water turbines keep running on water.** The new tiers look like power-plant turbine sets; steam follows if the thermodynamics move into the mod.
2. **Wire colours:** red = L1 / plus, yellow = L2, green = L3, blue = neutral / minus. (Real European L2 and L3 are black and grey, which are hard to see on dark steel.)
3. **Strong pipes:** reinforced pipe bursts at 180 m, high-pressure pipe at 500 m, so that the medium (120 m) and large (400 m) turbine can be fed with a margin.
4. **Pipe metals are muted**, so that they sit next to the blue-grey steel; gold is ochre, not shiny.
5. **Valve wheel:** your friend's square wheel, with spokes added (they could not be seen from the front) and kept inside its own block.
6. **Upright valve** is a block of its own (HyTech_Valve_Vertical).
7. **Hanging lines** are drawn as beams with a sag of 4.5 %. One reel per line; it drops again when you take the line down, but not when the line burns.
8. **Wrench and phases:** the wrench changes the phase only where a cable with fewer phases touches a three-phase device (or on that cable). Elsewhere it turns the device.
9. **Cables with different numbers of phases never join.** A one-phase device on a three-phase cable uses L1 (red).
10. **Oscilloscope:** voltages are measured against neutral. The angle of a voltage is relative to L1, that of a current relative to the voltage of its own phase.
11. **A device fed by a wire and a cable at once** shows the sum of both currents.
12. **Small turbine shrank** from 3x2x1 to 2x1x1 blocks. Turbines, pumps and tanks that already stand in your world must be placed again.
13. **Large machines that go with the large turbine** are new: a large pump and a large electric pump (3x2x1, motor on top).
14. **Spring** looks like a wellhead now; one to three blue bars show 1, 3 or 6 m.
15. **The growing tank has no sight glass**, because it has no fill states and a glass would show a wrong level. The vats keep theirs.
16. **Vats and reservoirs take pipes at every height**, though flanges are drawn only at the bottom.
17. **Colours of poles:** on DC sources minus (blue) is west, plus (red) east; on AC sources and loads L1 (red) is west and N (blue) east. The colours are drawn on the blocks.
18. **Switch, breaker, fuse** take a wire or a cable at the same spot, so they have one combined socket.
19. **New shapes:** the knife switch is a rotary switch now, the slide resistor a finned one with a display, the rectifier is solid-state (small violet light instead of an arc).
20. **Coloured bulbs** keep their colour at full brightness instead of turning white.
21. **Turbines can burst now** (40, 120 and 400 m of pressure). Old turbines in your world that stand under more than 40 m will burst.
22. **Turbine tiers (simulated):** small about 2 kW and 122 V, medium about 40 kW and 230 V, large about 380 kW and 225 V per phase, at the rated flow (21, 80, 237 L/s). Limits are 5, 50 and 500 kW.
23. **Full load on an unloaded, overspeeding medium or large turbine makes it explode.** That is realistic; close the valve first.
24. **Three-phase rectifier:** DC voltage = root of the sum of the squared phase voltages (3 x 230 V give 398 V).
25. **Three-phase pump that loses a phase** gets weaker but does not stop.
26. **Several generators on one grid** always run in step; a weaker one idles instead of being driven as a motor.
27. **Only the worst pipe block tears at a time.** The strong pipes got a much lower resistance, so that the large turbine's flow fits through.
28. **Thermodynamics stays a prototype** in Playground/thermo, as you asked. Its report recommends moving it into the mod in stages: warm water, steam up to 20 bar, vacuum and air as a world setting, steam turbine, ice last.
29. **Steam generator** is called Generator Set now: a housed unit with a radiator fan. It keeps its id and its 6 kW limit (all phases together).
30. **Poles:** small concrete pole (4 blocks, 1-phase), large lattice pole (6 blocks, 3-phase), wall bracket. The large pole stands on one block; its arm sticks out without a hitbox.
31. **Lines keep their colours:** each conductor runs between insulators of the same colour. If two poles face opposite ways, the lines cross; turn one pole to avoid it.
32. **Recipes** contain no wood, bronze parts or stone any more, mostly iron instead; only poles still need some rock.
33. **Coloured jackets** exist only for wires and one-phase cables; two- and three-phase cables are black with rings in the phase colours.
34. **Cable strengths:** light 40 A, heavy 150 A (medium turbine), power cable 1000 A (large turbine, three-phase only).
35. **A line reel** costs 8 cables and 1 iron.
36. **Tool recipes** changed a little, because the tools show no wood or leather any more.
