# Style guide

Realistic industrial machines, stylized for Hytale. Models: power plants, substations, pump rooms. Not steampunk, not Minecraft.

**Colours.** `iron` (the pipes' blue-grey steel) for housings and everything that carries water, `char` (charcoal) for motors, bases and electrics, one accent in `safety` yellow per machine, `valve` red only for valve wheels and emergency parts. `steel` for bare metal, `ceramic` / `white` for insulators, `copper` only where copper is really visible. No wood, no brass, no gold, no rivet rows, no visible gears.

**Conductors** have the same colours everywhere (`parts.WIRE`): red L1 / plus, yellow L2, green L3, blue N / minus.

**Paint.** Use `plate`, `smooth`, `shell`, `fins`, `mouth`, `screen` from `paint.py`. Low contrast: one thin edge, at most one inset line, soft broad strokes. No single bright or dark pixels, no dithering, no noise. A line of text or an icon only if the player needs it.

**Shape.** Few, large, clear volumes; the function must be readable at ten blocks. Every part has a function. At most one accent, one status light and the connections. Round things: `parts.cylinder` with 8 facets (radius up to about 10) or 12. Surfaces never lie in the same plane (offset them by at least 0.1): coplanar faces flicker. Parts touch or overlap; nothing floats.

**Connections.** `parts.flange`, `parts.cable_socket`, `parts.terminal`: always these, always centred on the cell face, so everything fits the pipes and cables. Flange 18 x 18 x 4, neck 14 x 14.

**Check.** Render every block from two sides (`build.py MODULE --preview DIR --dry`), look at the picture, compare it with the pump and the medium turbine in `samples.py`, and fix it until it belongs to the same family.
