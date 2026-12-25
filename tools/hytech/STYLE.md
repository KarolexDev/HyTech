# Style guide

Realistic industrial machines, stylized for Hytale. Models: power plants, substations, pump rooms. Not steampunk, not Minecraft.

**Colours.** `iron` (the pipes' blue-grey steel) for housings and everything that carries water, `char` (charcoal) for motors, bases and electrics, one accent in `safety` yellow per machine, `valve` red only for valve wheels and emergency parts. `steel` for bare metal, `ceramic` / `white` for insulators, `copper` only where copper is really visible. No wood, no brass, no gold, no rivet rows, no visible gears.

**Conductors** have the same colours everywhere (`parts.WIRE`): red L1 / plus, yellow L2, green L3, blue N / minus.

**Paint.** Use `plate`, `smooth`, `shell`, `fins`, `mouth`, `screen` from `paint.py`. Low contrast: one thin edge, at most one inset line, soft broad strokes. No single bright or dark pixels, no dithering, no noise. A line of text or an icon only if the player needs it.

**Wear.** The painter adds the last coat itself (`Canvas.scuff`): a few thin scratches, a shallow dent, edges rubbed lighter, the same for a block every time, as much as on the friend's pipes (`wear.py` measures it). It lies on faces painted with `plate`, `smooth` or `shell` in the metal ramps only. Never paint wear by hand; set `c.worn = None` to keep a face clean. Parts that repeat need different names, else they show the same scratches.

**Shape.** Few, large, clear volumes; the function must be readable at ten blocks. Every part has a function. At most one accent, one status light and the connections. Round things: `parts.cylinder` with 8 facets (radius up to about 10) or 12. Surfaces never lie in the same plane (offset them by at least 0.1): coplanar faces flicker. `Model.settle` moves forgotten ones apart by 0.06; `zfight.py` checks all written models and the joints between blocks. Parts touch or overlap; nothing floats.

**Connections.** `parts.flange`, `parts.cable_socket`, `parts.terminal`: always these, always centred on the cell face, so everything fits the pipes and cables. Flange 18 x 18 x 4, neck 14 x 14. The large machines have one `parts.big_flange` per side instead (31 x 31 x 4, for the large pipe, 28 thick), in the middle cell of the lowest row, and the parameters size 2 and bigPort 1.

**Hitboxes.** One box around the machine and its connections (`parts.hull`), or two stacked ones, the upper within the lower, without gap or overlap. The game can take a player up to the outline of all boxes together; a ledge below that outline is one to fall onto. So build the machine to fill its box: broad tops, no thin towers beside low decks. Slender things (poles, wind turbines, lamps) get one box as thick as their shaft.

**Turning parts.** One model for all speeds, one animation of exactly one turn per second at speed 1 (`parts.spinning`), Off is the same animation at speed 0. The server sets the speed.

**Signs.** `parts.warning` is the high-voltage triangle; signs and displays may have twice the pixels (`dense=2`), nothing else.

**Check.** Render every block from two sides (`build.py MODULE --preview DIR --dry`), look at the picture, compare it with the pump and the medium turbine in `samples.py`, and fix it until it belongs to the same family.
