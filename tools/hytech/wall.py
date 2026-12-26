"""The measuring wall: instruments whose fronts fill the block, so that they join to a board without gaps. Behind the front a smaller
case with the one plug on its back (parts.port, side N). Fronts have no border of their own and no wear at the edges.
Ranges: the looks X10 (first), X1, X100, X1000; the needle is one for all, the numbers are painted per look. See Instruments.java."""
import math

import numpy as np

from .electric import AC3, DENSE, sheet, trace
from .emit import CIRCUIT, COPPER, IRON, device
from .kit import Model
from .paint import light, smooth
from .parts import Panel, hull, port, terminal  # noqa: F401

BACK, FACE = -9, 10                 # the case reaches from BACK to FACE, the front from there to the block's edge
RANGES = {'X10': 10, 'X1': 1, 'X100': 100, 'X1000': 1000}


def board(c):
    """The front's enamel: the same up to its edges, so that a wall of them looks like one sheet."""
    c.fill('beige', 0.6).brush(0.025, 13)
    c.worn = None


def case(m, bid, plug='cable', front=board):
    """The front and the case behind it. Returns the panel to put things on."""
    m.box('Front', (-16, 0, FACE), (16, 32, 15.4), {'front': front, 'back': smooth('char', 0.4), 'all': smooth('beige', 0.5)}, ao=False)
    m.box('Case', (-11, 5, BACK), (11, 27, FACE + 0.2), {'front': None, 'all': smooth('char', 0.42)})
    if plug:
        port(bid, 'N', plug, inner=-BACK, colours=AC3)
    return Panel(m, bid, 'S', (0, 0, 15.4))


def scaled(full, unit, k):
    """The end of the scale in range k with a handy unit: (what a value of 1 is on the scale, unit)."""
    top = full * k
    if unit == 'kPa':
        return (0.001, 'MPa') if top >= 1000 else (1, unit)
    return (0.001, 'k' + unit) if top >= 1000 and unit in 'VAW' else (1, unit)


def meter(bid, name, desc, shows, key, full, unit, kind='Instrument', ranges=RANGES, small=(), **kw):
    """A large round instrument. small: more little dials below it, as (key, x)."""
    sh, models = sheet(bid[7:], 'Wall'), {}
    looks = ranges or dict.fromkeys(RANGES if kind == 'Instrument' else list(RANGES)[:3], 1)
    for look, k in looks.items():
        m = models[look] = Model(f'{bid[7:]}_{look}', sh)
        p = case(m, bid, 'pipe' if kind == 'WaterInstrument' else 'cable')
        shown, u = scaled(full, unit, k)
        p.dial(0, 17.2, 12.4, key, full, u, param='range' if ranges else None, shown=shown * k, **kw)
    device(bid, kind, name, desc, models, [(IRON, 1), (COPPER, 1), (CIRCUIT, 1)], params={'shows': shows, 'full': full}, icon='X10')


def three():
    """Three small voltmeters, one per phase, with a coloured mark each."""
    bid = 'HyTech_Phase_Panel'
    sh, models = sheet('Phase_Panel', 'Wall'), {}
    for look, k in RANGES.items():
        m = models[look] = Model(f'Phase_Panel_{look}', sh)
        p = case(m, bid)
        shown, u = scaled(50, 'V', k)
        for i, (x, y, c) in enumerate(((-7.7, 23.2, 'valve'), (7.7, 23.2, 'safety'), (0, 9, 'green'))):
            p.dial(x, y, 7, f'uL{i + 1}', 50, u, param='range', shown=shown * k, numbers=False)
            p.box('Mark', (x - 1.6, y - 9.3, -0.2), (x + 1.6, y - 7.6, 0.6), smooth(c, 0.5), key=f'Mark{i}')
    device(bid, 'Instrument', 'Three-Phase Panel', 'Plug its back onto a three-phase cable: three voltmeters show L1, L2 and L3 against neutral. Use it to choose the range.', models,
           [(IRON, 1), (COPPER, 2), (CIRCUIT, 1)], params={'shows': 7, 'full': 50}, icon='X10')


def energy():
    """An energy meter with five little dials, one per digit, as the meters of the time had."""
    bid = 'HyTech_Energy_Meter'
    sh, models = sheet('Energy_Meter', 'Wall'), {}
    for look in RANGES:
        if models:
            models[look] = m
            continue
        m = models[look] = Model('Energy_Meter', sh)
        p = case(m, bid)
        for i, (x, y) in enumerate(((10.6, 21), (5.3, 12.4), (0, 21), (-5.3, 12.4), (-10.6, 21))):
            p.dial(x, y, 4.6, f'digit{i}', 10, '', sweep=(0, 360), marks=list(range(10)), numbers=False, rim='valve' if i == 0 else 'char')
        p.text(0, 4.6, 'KWH')
    device(bid, 'Instrument', 'Energy Meter', 'Plug its back onto a cable: it counts the kilowatt hours that go through. Read its dials from the left, thousands first; the red one shows tenths. Its window sets it back to zero.',
           models, [(IRON, 1), (COPPER, 2), (CIRCUIT, 1)], params={'shows': 6}, icon='X10')


def signal():
    bid = 'HyTech_Signal_Panel'
    sh, models = sheet('Signal_Panel', 'Wall'), {}
    for look in RANGES:
        if models:
            models[look] = m
            continue
        m = models[look] = Model('Signal_Panel', sh)
        p = case(m, bid)
        p.round('Collar', 0, 16, 9, -0.4, 1.2, 'char', 0.36)
        p.lamp(0, 16, 'red', 'signal', r=6.4, z=1)
    device(bid, 'Instrument', 'Signal Panel', 'Plug its back onto a cable: the lamp lights from a limit on that you set in its window, for volts, amps, watts or hertz.', models,
           [(IRON, 1), (COPPER, 1), (CIRCUIT, 1)], params={'shows': 10}, icon='X10')


def oscilloscope():
    """The screen fills most of the front; a row of knobs below it."""
    bid = 'HyTech_Oscilloscope'
    m = Model('Oscilloscope', sheet('Oscilloscope', 'Wall'))
    p = case(m, bid)

    def tube(c):
        c.fill('green', 0.12)
        c.worn = None
        for k in range(1, 10):
            c.v[:, k * c.w // 10] += 0.09 if k == 5 else 0.045
        for k in range(1, 7):
            c.v[k * c.h // 7, :] += 0.05
        n = c.w // DENSE
        trace([c.h / DENSE / 2 - 0.5 - 5 * math.sin(2 * math.pi * i / (n / 2)) for i in range(n + 1)], v=0.86)(c)
        c.light()
    p.box('Bezel', (-13.4, 9, -0.2), (13.4, 29.4, 1.6), smooth('char', 0.34))
    p.box('Screen', (-11.6, 10.8, 1), (11.6, 27.6, 1.9), {'front': tube, 'all': None}, shade='fullbright', dense=DENSE, ao=False)
    for x, a in ((-10, 40), (-3.4, -30), (3.4, -80), (10, 20)):
        p.knob(x, 4.6, 2.2, angle=a)
    device(bid, 'Oscilloscope', 'Oscilloscope', 'Plug its back onto a cable and use it to see the voltage and current of every conductor over time.', m, [(IRON, 2), (COPPER, 1), (CIRCUIT, 1)])


def blank():
    bid = 'HyTech_Wall_Panel'
    m = Model('Wall_Panel', sheet('Wall_Panel', 'Wall'))
    case(m, bid, None)
    device(bid, 'Panel', 'Blank Wall Panel', 'Fills the gaps of a measuring wall.', m, [(IRON, 1)], out=2)


def define():
    meter('HyTech_Voltmeter', 'Voltmeter', 'Plug its back onto a cable: it shows the voltage between a phase and neutral, or plus and minus. Use it to choose the phase and the range.', 1, 'volts', 50, 'V')
    meter('HyTech_Ammeter', 'Amperemeter', 'Plug its back onto a cable: it shows the current of the cable behind it. Use it to choose the phase and the range.', 2, 'current', 1, 'A')
    meter('HyTech_Wattmeter', 'Wattmeter', 'Plug its back onto a cable: it shows the power that goes through the cable behind it, all phases together. Use it to choose the range.', 3, 'power', 1000, 'W')
    meter('HyTech_Frequency_Meter', 'Frequency Meter', 'Plug its back onto a cable: it shows the frequency. The mark at the top is 50 hertz.', 4, 'frequency', 100, 'Hz', ranges=None)
    meter('HyTech_Power_Factor_Meter', 'Power Factor Meter', 'Plug its back onto a cable: it shows which part of volts times amps is real power (cos phi).', 5, 'cosphi', 1, '', ranges=None)
    meter('HyTech_Pressure_Gauge', 'Wall Pressure Gauge', 'Plug its back onto a pipe: it shows the pressure there. Use it to choose the range.', 8, 'pressure', 100, 'kPa', 'WaterInstrument', {k: v for k, v in RANGES.items() if v < 1000})
    meter('HyTech_Flow_Meter', 'Flow Meter', 'Plug its back onto a pipe: it shows how much water flows through the pipe behind it. Use it to choose the range.', 9, 'flow', 10, 'L/s', 'WaterInstrument', {k: v for k, v in RANGES.items() if v < 1000})
    three()
    energy()
    signal()
    oscilloscope()
    blank()
