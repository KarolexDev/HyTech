"""Pictures of single blocks, nothing is written but the picture: python tools/hytech/look.py MODULE OUT.png ID[:LOOK][+SIDES],... [size] [yaw,yaw...] ["function(),..."]

LOOK: a state of the block; SIDES: where something is connected (W E N S U D), shows the fittings of parts.port. The functions define only
some blocks of the module, which is faster. A yaw may have a pitch: -35/70 looks from above. Example: look.py water a.png HyTech_Vat_Large:Fill3,HyTech_Flow_Source:+WU 500 -35,150"""
import sys, importlib
sys.path.insert(0, 'tools')  # run it from the repository's folder
from hytech import emit, kit, dials
mod=importlib.import_module('hytech.'+sys.argv[1]); 
want=sys.argv[3].split(','); size=int(sys.argv[4]) if len(sys.argv)>4 else 420
fs=sys.argv[6].split(',') if len(sys.argv)>6 else None
if fs: [eval('mod.'+f, {'mod':mod}) if '(' in f else getattr(mod,f)() for f in fs]
else: mod.define()
yaws=[tuple(map(float,y.split('/'))) if '/' in y else float(y) for y in (sys.argv[5] if len(sys.argv)>5 else '-45,135').split(',')]
cells=[]
for s in emit.SPECS:
    n,_,look=s['id'].partition(':')
    for w in want:
        i,_,l=w.partition(":"); l,_,sd=l.partition("+")
        if i!=s['id']: continue
        ms=s.get('models') or s.get('model') or s.get('shapes')
        for m in (ms.values() if isinstance(ms,dict) else [ms]):
            if isinstance(m,kit.Model) and m.sheet.image is None: m.sheet.build()
        cells+=[(emit.parts(s,l or None,sd),y) for y in yaws]
kit.contact_sheet(sys.argv[2],cells,size,min(4,len(cells)))
