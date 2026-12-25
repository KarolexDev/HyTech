"""Style samples, the machines every new block is compared with: python tools/hytech/samples.py OUT.png"""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from hytech.kit import contact_sheet  # noqa: E402
from hytech.water import generator_medium, pump  # noqa: E402

if __name__ == '__main__':
    cells = []
    for f, look in ((pump, 'On'), (generator_medium, 'Normal')):
        m = f()[look]
        m.sheet.build()
        p = [(m, m.sheet.image, (0, 0, 0), 0)]
        cells += [p, (p, 35)]
    contact_sheet(sys.argv[1], cells, 620, 2)
