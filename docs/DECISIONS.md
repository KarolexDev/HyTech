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
37. **Machine windows:** using a machine, tank or source opens its window. Sneaking and using it acts directly: sources, pumps, resistors and transformers go to the next setting; generator set and boiler take the fuel in your hand, or start and stop if you hold none.
38. **Valves, breakers and RCDs** still act directly; sneaking opens their window. Switches, buttons, float switches and the hand crank have none.
39. **Fuel** goes in by clicking the item in the window, not by dragging it into a slot. Only fuel that fits wholly is taken. A gasoline canister runs the generator set for 10 minutes; the boiler does not burn gasoline.
40. **Old worlds** are converted when a chunk loads: blocks and saved networks keep working under the new names. Items in inventories and chests are not converted; old ones, and old three-phase line reels, become unknown items.
41. **"Steep pipes"** was read as steel pipes. Thin and large pipes exist in steel only for now.
42. **Your friend** is credited without a name in CREDITS.md. Tell me the name if it should be there.
43. **Large machines** (large turbine, large pumps, large vat) have one large flange per side in the middle of the lowest row. Pipes at other places of such machines no longer connect.
44. **Flanges** sit on every second joint of a straight run, and always at bends, branches, ends, valves and machines.
45. **Valves** have five positions: 100, 75, 50, 25 and 0 % of the flow, tuned for a line of about 20 pipe blocks (changed in round 4).
46. **Disconnecting:** wire cutters on a wire or cable, wrench on a pipe; the same click joins again. Sneaking takes the block up instead.
47. **Wires inside blocks:** only full, solid, opaque blocks that are not ours. If the cell is changed to anything else, the wire drops.
48. **One line reel.** A line costs one light cable per 2 m, twice that for 2 or 3 phases, and is given back when it is taken down.
49. **Hanging lines** are thin rods now instead of beams. If they look like steps in the game, LineVisuals.LINE_STYLE = BEAMS brings the beams back.
50. **Multimeter display:** see 104 (changed in rounds 5 and 6). The game applies only one appearance rule per item, so digits by player stats are impossible.
51. **Multimeter fuse:** blows above 10 A and costs one wire to replace (sneak + left click). The old two-point mode is gone.
52. **Analyzer drawing** uses plain characters by default, because the game's chat fonts have no box characters prepared. "/hytech analyzer boxes" switches to Unicode lines.
53. **Boiler:** burns until 100 degrees and starts again at 95; a full tank of fuel almost heats 800 L from 23 to 100 degrees.
54. **Hum of generators:** 25 pitch steps, half as steep as in reality, so that slow and fast machines both stay audible. Turbines, wind turbines, water wheels and generator sets hum; pumps and the hand crank keep their old sounds.
55. **Buzzing** starts at 1000 V, within 8 blocks, at most three places at once.
56. **Status lamps on turbines** are back as parts of their own (round 4): green runs, amber near the limit, red over it. The rotation stays smooth.
57. **Large battery:** its ten charge lamps show the real charge (changed in round 4).
58. **Large electric pump** got weaker values (0.15 m/A, 0.4 Ohm), so that the large turbine can drive it.
59. **Hitboxes** are one simple box per machine, two where the shape needs it.
60. **Style:** solid industrial machines with worn paint (until round 5: a power station of about 1960). Steel blue means water, beige enamel means electrical cabinets and boards, black bakelite the small parts, yellow only warnings and moving parts. The rules are in tools/hytech/STYLE.md.
61. **Moving gauges** are small separate entities that exist only within about 24 blocks of a player. The fallback from the plan (needles as block animations) was not built, because the entities work on the server.
62. **Fittings on demand:** lamps, poles, water sources and other small devices show a flange, socket or terminal only on sides where something is connected. Devices with different connections (plus and minus, in and out) keep theirs.
63. **Lamps from below:** a cable under a lamp feeds both poles; a single wire under it is the first pole and needs a second wire to the east.
64. **Pressure and flow source:** both take any value in their window. The flow source holds 30 m at most, because 50 m would burst small turbines.
65. **Putting a block around a wire** works in three ways: place it there, aim at the wire and press the use key with the block in your hand, or sneak and use a wire on a full block.
66. **Heat view:** water in pipes is shown as "23 °C (fixed)", because it is not calculated.
67. **Sources with a dial** have one model for every value; the needle shows it. The scale is stretched at its lower end, so that 5 V and 1000 V are both readable.
68. **Wires and cables float** if the block under them is taken away. Before, the server removed them like plants.
69. **Large machines hide unused cable entries:** a flat cover shows where a cable may go; the socket appears with the cable. Turbines, pumps, the generator set and the water wheel work this way.
70. **Tank:** bolted plates pressed with a cross, like an old municipal water tank. The edges now also close at inner corners; tools/hytech/tankcheck.py looks for holes in 304 shapes.
71. **Wind turbines and the water wheel** have no overload limit. Their amber and red lamps go by the current at which more load only pulls the voltage down.
72. **Number plates** on poles are gone again (round 5).

## Round 5 (2026-12-26)

73. **Number of boxes:** each block size has a limit (24, 40, 60, 90, 130), taken from what the game's own blocks use. `check.py` reports every block above it. Gauges are not counted.
74. **Gauges** stay only on voltage and current sources, the boiler, water sources, the pipe gauge, the diesel generator (2), the medium and large vat (2) and the measuring wall, always on one side only.
75. **Multimeter display:** see 104 (changed in round 6).
76. **Hand crank:** one turn lasts 1.5 s and does not add up. Use it about once a second to keep it turning; it gives the same voltage and current however often one uses it.
77. **Placing a block around a wire** needs a new click each time, so that a held button does not place a second block.
78. **Vats** come in 2x2x2, 3x3x3 and 5x5x5 blocks and hold 1000 litres per block. Old vats have other sizes: break them before the update and place them again.
79. **Transformers** take any ratio from 0.01 to 1000 in their window; sneaking and using goes through 10, 5 and 2.
80. **Measuring wall:** the instruments are plugged onto a cable or pipe with their back. Ammeters and wattmeters measure the cable behind them like a clamp meter, so nothing has to be cut open.
81. **Energy meter:** five small pointer dials like on old meters instead of rolls of digits, because needles can move and digits would need a model for each number.
82. **Oscilloscope:** its cable joins at the back now. Place old ones again.
83. **Colour of steel:** all blue surfaces carry the pipe's own texture. `colours.py` compares their brightness and tint with the pipe.
84. **Wear:** paint comes off down to the metal, mostly on edges, at the floor and on yellow and red parts.
85. **Street lamp** is four blocks tall and needs one more free block above it.
86. **Louder machines:** turbines and generators are 10 dB louder, transformers hum quietly.
87. **Diesel generator:** the long base stays with two gauges, load and fuel. The closed top of round 3 is back, but beige with dark posts, because blue means water.
88. **Breaker and RCD** have one lamp: green while closed, red when tripped. The lever of the switch covers the sign (I or O) that is not true.
89. **Transformers** no longer show their ratio on the outside; their window does.
90. **Water sources:** the one gauge sits in the front's upper right corner. A large pipe on the front covers it; connect large pipes at another side to keep it visible.
91. **Small pole** is a wooden post with a cross-arm; its insulators stand a little farther apart (24 instead of 20 units). Lines end at the new places by themselves.
92. **Wall instruments** change the unit in large ranges (MW, MPa, m3/s), because "1000" does not fit on the dial.
93. **Tools:** multimeter and analyzer have a yellow rubber cover, a black face and white print. Wrench and cutters have the same yellow grips.
94. **Drain:** no gauge any more; use it or measure it to read its flow.
95. **Softer wear** (replaces 84): worn paint is a soft yellowish grey along edges, at the foot and where hands work, no longer bare metal in single pixels. Dents and the blue metal stay. `wear.py` measures that no worn pixel stands out.
96. **Water sources** have no gauges and no handles (replaces 90, changes 74). They carry a large drop: plus = wellhead, arrow up = pressure source, double arrow = flow source. The drain belongs to them and has a minus. Use or measure a block to read its value.
97. **Drain:** as wide as the sources, so that large pipes fit on every side; open above, with a grid over dark water.
98. **Boiler:** one large thermometer. Its window shows fuel and pressure.
99. **Small water turbine:** no guard, no joint, no side ducts. The coupling turns openly, and the water runs below the motor. Its cable entries show only when a cable is connected.
100. **Vats:** gauges are smaller (large 8.4 instead of 12, medium 6 instead of 7). New: a drain cock at the foot of all three, a manhole and an overflow pipe on the medium and the large one. They are only decoration.
101. **Medium valve:** the square hand wheel stands on its corner again, so the bar is its diagonal.
102. **Oscilloscope:** its screen shows a wave that runs from right to left while there is AC, else a flat line. The wave starts at 1 V and stops below 0.5 V, so that it does not flicker. It is a symbol with a fixed height and speed (one wave in 1.5 s); the window shows the real curves.
103. **Solar panels:** a plain steel post per cell and a flat junction box on the panel's back; no terminals. A cable appears from that box to every side where something is connected: red plus (east), blue minus (west), black cable (back). The ports are where they were.
104. **Multimeter display:** the old digits (display 3) are the default again. In first person the game draws your arm on its own, so digits that only hang on the hand (displays 1 and 2) float beside the meter; the old digits belong to the player's model. Each change moves the hand once, so they change only when a value has been steady for 1 s and differs by more than 2 %, and at the latest after 5 s if it never comes to rest. "/hytech meter display 1|2|3" stays until display 3 is confirmed in the game.
