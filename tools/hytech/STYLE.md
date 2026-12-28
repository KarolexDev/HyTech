# Style guide

Solid industrial machines that people use every day: heavy frames, plain housings, worn paint. They stand beside Hytale's own blocks and must look as if they came from the same workshop: few chunky parts, one clear outline, the richness in the paint and not in the number of boxes.

Look at these before drawing anything: small water turbine and medium vat (`water.py`), large battery (`power.py`), street lamp (`electric.py`), voltmeter (`wall.py`). `git log` holds an older, much busier style: do not go back to it.

## Rules

1. **One outline first.** From ten blocks away a machine is one clear shape. A strong dark frame (posts, sole, head, end shields) around a calm coloured body does most of the work.
2. **Few boxes.** Gauges are not counted; `check.py` reports every block over its limit:

   | Cells of the block | Most boxes | Hytale's typical / largest | Round bodies |
   |---|---|---|---|
   | 1 | 24, better 8 to 16 | 4 / 10 | boxes; at most one octagon, the main body |
   | 2 | 40 | 7 / 22 | octagons |
   | 3 to 8 | 60 | 12 / 37 | octagons |
   | 9 to 27 | 90 | 18 / 45 | up to 12 sides |
   | more | 130 | - | up to 12 sides |

3. **Detail grows with the block.** A small block is blocky and has two or three parts one remembers. Only large machines have ladders, railings, hatches. A part thinner than 2 units belongs into the paint: bolts (`c.bolts`), louvres (`c.slots`, `fins`), seams (`c.seam`), small cables, hinges, labels.
4. **Everything has a job.** Pipes lead somewhere, slots sit over hot things, handles where one grips. No decoration, no dates, no invented labels.
5. **Gauges are rare** and stand on one side only: AC and DC voltage and current sources, boiler (1), pipe gauge, diesel generator (2), medium and large vat (2, small, low), the measuring wall. Nowhere else. They always show the real value; never paint a needle or a lit lamp that stands still.
6. **Lamps** are one lens in one ring (`Panel.lamp`), few of them, and only where they tell something (`running`, a limit, the charge).
7. **Signs instead of gauges** on creative blocks: water sources and the drain carry a large drop with a white sign in it (`water.signed`, painted with `c.sign`: soft edges at any size).
8. **Tops count.** Players look down on most blocks: never a flat empty top.

## Colours with a meaning

| Ramp | For |
|---|---|
| `iron` | everything that holds water, nothing electrical. The painter lays the pipes' own texture over it, so it always matches them |
| `beige` (use `enamel()`) | electrical housings and boards |
| `char`, `bakelite` | frames, soles, posts, end shields, motors, grips |
| `safety` | moving parts, guards, warnings, railings, grips of hatches; no yellow for beauty |
| `steel`, `brass`, `copper` (0.42, dark) | shafts; cocks; bus bars |
| `ceramic` | dials and insulators |
| `valve`, green, amber | hand wheels, relief valves, lamps |

Conductors have the same colours everywhere (`parts.WIRE`): red L1 / plus, yellow L2, green L3, blue N / minus.

## Wear

The painter adds it, never paint it by hand. The rule: one sees that a machine is used, but no single spot catches the eye.

- `rub()`: along edges, at the foot and where hands work (`c.touched(x, y, r)`) a yellowish grey shines softly through the coat; large sheets also have a few wide faded patches. Never bare metal in hard pixels, never a dark line around a spot. `RUBBED` says how much each colour shows.
- `scuff()`: dents up to about a third of a large sheet, faint strokes. Blue metal shows a little more of both than paint.
- Textures are smooth, as Hytale's are: no single pixels, except for bolts. `wear.py` fails if a worn pixel differs too much from its surroundings.
- `c.worn = None` keeps a face clean (dials, glass, lamps). Repeated parts need different keys, else all are worn alike.

## Tools (`parts.py`, `paint.py`, `dials.py`)

- `Panel(m, block_id, side, at)`: draw on a wall in the reader's x, y, z. `box round dial lamp bar toggle knob text grille bolts handle`. Give several Panels at one place their own `name`.
- Dials: `p.dial(x, y, r, key, top, 'V', z=..., zone=(0.9, 1), curve=0.5 for wide ranges, marks=...)`: a ring of voxels stands in front of the dial. Numbers only from r = 9 on. Best r is 6 or more: below 5 one cannot read them. Keys (`DialFace.value`): `volts current power load strain frequency pressure flow head headIn headOut fill soc fuel temperature running burnt`, or any other key of the block's reading.
- `port(block, side, kind, inner, colours=, pole=)`: a flange, socket or terminal that appears only while something is connected. For small devices whose sides all do the same. Machines with different ports (in/out, plus/minus) keep `flange`, `cable_socket`, `terminal`, so that one sees where things go.
- `lead(...)`: a cable that appears from a junction box to the side where something is connected (solar panels).
- `outlet(m, block, side, at, inner, colours)`: cable entry of a machine with several equal ones.
- `cylinder` counts half its sides in boxes (n = 8: 4). `disc(rings=...)` for its ends. In `water.py`: `vessel` (box with slanted corners, 6 boxes), `coupling`.
- Paint: `plate smooth shell enamel fins rows disc over`. Low contrast, one light upper edge. Letters: `letters.py`, sparingly.

## Technical rules

- 32 units per block, west = -x, east = +x, front = +z. Ports in the middle of the cell's face. Flange 18 x 18 x 4, neck 14 x 14; large machines have one `big_flange` per side (31 x 31 x 4) in the middle cell of the lowest row, with size 2 and bigPort 1.
- Faces never lie in the same plane (offset at least 0.1), else they flicker. Parts touch or overlap; nothing floats.
- Hitbox: one box around the machine and its ports (`hull`), or two stacked ones, the upper within the lower. No ledge below the outline.
- Turning parts: one model for all speeds, one animation of one turn per second (`spinning`), Off = the same at speed 0.
- Sources that take any value have one model for all looks; the dial shows the value.

## Check

Draw every block from the front, the back and above: `python tools/hytech/look.py MODULE OUT.png ID,ID:+WE 520 -35,145`. Look at the picture beside Hytale's own blocks of that size, fix, repeat. Then `check.py`, `zfight.py`, `gaps.py` (pipes), `cablecheck.py`, `colours.py`, `wear.py`.
