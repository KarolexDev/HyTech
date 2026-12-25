"""Style samples: python tools/hydro/samples.py OUT.png"""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from hydro.kit import Model, Sheet, contact_sheet  # noqa: E402
from hydro.paint import fins, over, plate, shell, smooth  # noqa: E402
from hydro.parts import cable_socket, cylinder, flange, lamp  # noqa: E402


def pump(on=True):
    s = Sheet('Pump')
    m = Model('Pump', s)
    flange(m, 'W', neck=4)
    flange(m, 'E', at=(32, 16, 0), neck=4)
    cylinder(m, 'Volute', 'x', (0, 16, 0), 13, -7, 8, v=0.6, cap=plate('iron', 0.5, False), n=8)
    cylinder(m, 'Motor', 'x', (0, 16, 0), 10.5, 8, 36, paint=fins('char', 0.46, 4, True), cap=smooth('char', 0.42), n=8)
    cylinder(m, 'Band', 'x', (0, 16, 0), 11.5, 32, 38, ramp='safety', v=0.55, cap=smooth('safety', 0.52), n=8)
    m.box('Box', (12, 26, -6), (26, 31, 6), plate('iron', 0.55, True, margin=1))
    lamp(m, (17, 31, -1), (21, 32, 1), 'lime', on)
    for x in (-3, 24):
        m.box('Foot', (x, 0, -9), (x + 6, 7, 9), plate('char', 0.42, False), key='Foot')
    return s, m


def turbine():
    s = Sheet('Turbine_Medium', max_width=384)
    m = Model('Turbine_Medium', s)
    Z = 16
    m.box('Condenser', (-12, 3, -11), (60, 30, 43), {'top': plate('iron', 0.55, False), 'all': plate('iron', 0.52, True, True, margin=3)})
    m.box('Bed', (60, 3, -8), (108, 24, 40), plate('char', 0.45, True, True, margin=3))
    m.box('Sole', (-14, 0, -13), (110, 3, 45), plate('char', 0.36, False))
    for z in (0, 32):
        flange(m, 'W', at=(0, 16, z))
        flange(m, 'E', at=(96, 16, z))
    cylinder(m, 'High', 'x', (0, 42, Z), 13, -8, 12, v=0.56, n=12)
    cylinder(m, 'Mid', 'x', (0, 42, Z), 17, 12, 28, v=0.6, n=12)
    cylinder(m, 'Low', 'x', (0, 42, Z), 21, 28, 50, v=0.64, n=12)
    m.box('Joint_a', (-10, 40.5, Z - 17), (12, 43.5, Z + 17), plate('iron', 0.42, False))
    m.box('Joint_b', (12, 40.5, Z - 21), (28, 43.5, Z + 21), plate('iron', 0.42, False))
    m.box('Joint_c', (28, 40.5, Z - 25), (52, 43.5, Z + 25), plate('iron', 0.42, False))
    m.box('Guard', (50, 30, Z - 9), (62, 51, Z + 9), {'all': plate('safety', 0.56, True, margin=2)})
    cylinder(m, 'Stator', 'x', (0, 42, Z), 18, 65, 100, paint=fins('char', 0.48, 5, True, 0.1), cap=plate('char', 0.42, False), n=12)
    cylinder(m, 'Shield_a', 'x', (0, 42, Z), 19.5, 62, 67, v=0.5, n=12)
    cylinder(m, 'Shield_b', 'x', (0, 42, Z), 19.5, 98, 104, v=0.5, n=12)
    cylinder(m, 'Stripe', 'x', (0, 42, Z), 18.6, 79, 86, ramp='safety', v=0.55, cap=smooth('safety', 0.5), n=12)
    for x in (66, 93):
        m.box('Saddle', (x, 23, Z - 15), (x + 8, 32, Z + 15), plate('char', 0.4, False), key='Saddle')
    m.box('Exciter', (104, 34, Z - 8), (110, 50, Z + 8), plate('char', 0.42, True))
    for x in (64, 96):
        for z, side in ((32, 'S'), (0, 'N')):
            cable_socket(m, side, at=(x, 16, z), inner=6, colours=('L1', 'L2', 'L3', 'N'))
    lamp(m, (80, 19, 40), (84, 21, 40.6), 'lime')
    return s, m


if __name__ == '__main__':
    cells = []
    for f in (pump, turbine):
        s, m = f()
        s.build()
        p = [(m, s.image, (0, 0, 0), 0)]
        cells += [p, (p, 35)]
    contact_sheet(sys.argv[1], cells, 620, 2)
