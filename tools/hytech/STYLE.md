# Style guide

A power station of about 1960: well built, used every day, looked after. Heavy cast and bolted machines, beside them beige enamelled boards with dials, lamps and switches. Industrial, never steampunk; chunky, softly painted and calm like Hytale, never photo-real, never noisy.

Look at these four before drawing anything: medium turbine and large vat (`water.py`), voltage source (`electric.py`), large battery (`power.py`).

## Rules

1. **One outline first.** From ten blocks away a machine is one clear shape (dome, drum, cabinet, wheel). Only then details.
2. **Three sizes of detail.** Large body; medium parts (flanges, hatches, boards, ribs); small parts (dials, bolts, lamps). Small ones stand in groups where one would operate the machine; the areas between stay calm.
3. **Everything has a job.** Pipes lead somewhere, louvres sit over hot things, eyes where a crane would lift, handles where one grips. Nothing is mere decoration.
4. **Size shows in the detail.** Small devices are laboratory instruments (one good dial, a knob). Medium ones are workshop machines. Large ones are parts of a power station: ladders, railings, several boards, manholes. A large machine is never a small one scaled up.
5. **Things move.** Every dial, lamp, level and charge bar shows the real value (`parts.Panel`, `dials.py`). Never paint a needle, a lit lamp or a level that stands still.
6. **Tops count.** Players look down on most blocks: never a flat empty top.

## Colours with a meaning

| Ramp | For |
|---|---|
| `iron` (exactly the pipes' blue) | everything that holds water, and nothing electrical |
| `beige` (use `enamel()`) | electrical cabinets, boards, generator housings |
| `char`, `bakelite` | bases, frames, motors, fins, knobs, handles, plugs |
| `safety` | only moving parts, warnings, railings, lifting eyes; no yellow stripes for beauty |
| `steel`, `brass`, `copper` (0.42, dark) | bolts and shafts; name plates and cocks; bus bars |
| `ceramic` | dials and insulators |
| `valve`, green, amber | hand wheels, relief valves, signal lamps |

Conductors have the same colours everywhere (`parts.WIRE`): red L1 / plus, yellow L2, green L3, blue N / minus.

## Tools (`parts.py`, `paint.py`, `dials.py`)

- `Panel(m, block_id, side, at)`: draw on a wall in the reader's x, y, z. `box round dial lamp bar toggle knob text grille bolts handle`. Boards: `enamel('beige', 0.62, frame=True)` about 2 deep, dials in a row, lamps in a column, one brass name plate, at most one knob. Give one Panel at one place its own `name`.
- Dials: `p.dial(x, y, r, key, top, 'V', z=…, zone=(0.9, 1), curve=0.5 for wide ranges, marks=…)`. The dial needs no numbers below r = 7 (`numbers=False`); the unit is enough. Keys (`DialFace.value`): `volts current power load strain frequency pressure flow head headIn headOut fill soc fuel temperature running burnt`, or any other key of the block's reading. `load` = part of maxPower, `strain` = part of maxCurrent, `pressure` in kPa.
- Lamps: green = it runs (`running`, or `load`/`current` above a trifle), amber = near its limit (0.8 to 0.95 of `load`/`strain`), red = over it or burnt.
- `port(block, side, kind, inner, colours=, pole=)`: a flange, socket or terminal that appears only while something is connected. For small devices whose sides all do the same. Machines with different ports (in/out, plus/minus) keep `flange`, `cable_socket`, `terminal`, so that one sees where things go.
- `outlet(m, block, side, at, inner, colours)`: cable entry of a machine with several equal ones: a flat cover, the socket appears with the cable.
- `cylinder` (8 facets up to r = 10, then 12), `disc(rings=…)` for its ends, `conduit`, `eye`, `ladder`, `railing`; in `water.py` `level_gauge`, `relief_valve`, `dome`, `hatch`, `vessel`, `grating`, `hazard`.
- Paint: `plate smooth shell enamel fins rows screen disc`. Low contrast, one thin edge. Letters: `letters.py`. Only dials, plates and signs have two pixels per unit (`dense=2`).
- Wear is added by `Canvas.scuff`: scratches near the floor, at edges and where hands work (`c.touched(x, y, r)`); dents as large as the sheet allows. Never paint wear by hand; `c.worn = None` keeps a face clean. Parts that repeat need different keys, else they show the same scratches.

## Technical rules

- 32 units per block, west = -x, east = +x, front = +z. Ports always in the middle of the cell's face. Flange 18 x 18 x 4, neck 14 x 14; large machines have one `big_flange` per side (31 x 31 x 4) in the middle cell of the lowest row, with size 2 and bigPort 1.
- Faces never lie in the same plane (offset at least 0.1), else they flicker. Parts touch or overlap; nothing floats.
- Hitbox: one box around the machine and its ports (`hull`), or two stacked ones, the upper within the lower. No ledge below the outline.
- Turning parts: one model for all speeds, one animation of one turn per second (`spinning`), Off = the same at speed 0.
- Sources that take any value have one model for all looks; the dial shows the value.
- Models under about 120 boxes, large machines under 230; a cylinder of 12 facets counts 6, 255 is the game's limit (a flat box is cheaper than eight bolts: use `rows()` for rivets on calm walls).

## Check

Draw every block from the front, the back and above with `look.py`-style pictures (`build.py MODULE --preview DIR --dry`), look at the picture, fix, repeat. Then `check.py`, `zfight.py`, `gaps.py` (pipes), `cablecheck.py`, `colours.py`.
