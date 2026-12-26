"""Boxes per block of a module without its gauges, straight from its code: python tools/hytech/count.py MODULE [part of an id]"""
import importlib
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from hytech import emit  # noqa: E402


def boxes(m):
    def walk(n, dial=False):
        dial = dial or n['name'].startswith('Dial')
        return (n['shape']['type'] != 'none' and not dial) + sum(walk(c, dial) for c in n.get('children', []))
    return sum(walk(n) for n in m.to_json()['nodes'])


if __name__ == '__main__':
    importlib.import_module('hytech.' + sys.argv[1]).define()
    for s in emit.SPECS:
        if s['type'] == 'device' and (len(sys.argv) < 3 or sys.argv[2] in s['id']):
            ms = s['models'].values() if isinstance(s['models'], dict) else [s['models']]
            x, y, z = s['size']
            most = next(v for c, v in ((1, 24), (2, 40), (8, 60), (27, 90), (10 ** 9, 130)) if x * y * z <= c)
            n = max(boxes(m) for m in {id(m): m for m in ms}.values())
            print(f"{s['id']:34} {n:4} of {most}{'   TOO MANY' if n > most else ''}")
