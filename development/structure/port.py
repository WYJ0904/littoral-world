"""Inspect the isolated StreamC region read-only. Map block names, no block-entity or player data."""
from pathlib import Path
from collections import Counter
import csv, io, struct, zlib
here=Path(__file__).resolve().parent
sample=here.parent.parent/'lab/StreamC'
obs=sample/'observations/tide/hydro-shore'
base=sample/'saves/Sound/dimensions/minecraft/overworld/region'

def chunk(cx,cz):
    f=base/f'r.{cx//32}.{cz//32}.mca'
    with f.open("rb") as h:
        h.seek(4*((cx%32)+(cz%32)*32))
        offset=int.from_bytes(h.read(3))*4096
        assert offset
        h.seek(offset)
        n=int.from_bytes(h.read(4))
        assert h.read(1)==b'\x02'
        data=io.BytesIO(zlib.decompress(h.read(n-1)))
    def size(w):return int.from_bytes(data.read(w))
    def string():return data.read(size(2)).decode("utf8",errors="replace")
    def read(t):
        if 1<=t<=6:
            w=(1,2,4,8,4,8)[t-1]
            return int.from_bytes(data.read(w),signed=True)
        if t==7:return data.read(size(4))
        if t==8:return string()
        if t==9:
            s=size(1)
            return [read(s) for _ in range(size(4))]
        if t==10:
            out={}
            while (s:=size(1)):
                name=string()
                out[name]=read(s)
            return out
        if t==11:return data.read(4*size(4))
        if t==12:
            count=size(4)
            return struct.unpack(f'>{count}Q',data.read(8*count))
        raise ValueError(t)
    assert size(1)==10 and string()==''
    root=read(10)
    assert root['xPos']==cx and root['zPos']==cz
    for sec in root['sections']:
        if sec["Y"] not in (3,4,5):continue
        block=sec['block_states']
        palette=block['palette']
        bits=max(4,(len(palette)-1).bit_length())
        per=64//bits
        mask=(1<<bits)-1
        for i in range(4096):
            x,y,z=cx*16+i%16,sec['Y']*16+i//256,cz*16+i//16%16
            if abs(x-520)>48 or abs(z+2440)>48 or y<52 or y>86:continue
            ix=(block['data'][i//per]>>(bits*(i%per)))&mask if len(palette)>1 else 0
            s=palette[ix]
            name=(s if isinstance(s,str) else s.get('id',s.get(''))).removeprefix('minecraft:')
            if name.endswith('stairs') and isinstance(s,dict) and s.get('properties',{}).get('waterlogged')=='true':
                name='wet_'+name
            if name!='air':yield (x,y,z),name

world={}
for x in range((520-48)//16,(520+48)//16+1):
    for z in range((-2440-48)//16,(-2440+48)//16+1):world.update(chunk(x,z))
final=list(csv.DictReader((obs/'recheck-2035.csv').open()))
def pos(r):return int(r['x']),int(r['y']),int(r['z'])
print('Rechecked states confirmed',sum(world.get(pos(r),'air')==r['recheck'] for r in final),'/',len(final))
for r in final:
    if r['initial']=='air':world.pop(pos(r),None)
    else:world[pos(r)]=r['initial']
for r in csv.DictReader((obs/'changes.csv').open()):
    if r['initial']=='air':world.pop(pos(r),None)
    else:world[pos(r)]=r['initial']
roofs={'deepslate_tile_stairs','acacia_stairs','deepslate_tiles'}
print('Roof baseline',Counter(v for v in world.values() if v in roofs))
print('Upper shell by strip',Counter((y-63,v) for (x,y,z),v in world.items() if v in roofs))
print('Ground locations')
for z in range(-2445,-2415):
    row=''.join({'stone_bricks':'#','spruce_planks':'+','andesite':'=', 'polished_andesite':'='}.get(world.get((x,63,z)),'.') for x in range(490,551))
    print(z,row)
print('Doors',sorted((x,y,z) for (x,y,z),v in world.items() if v=='spruce_door' and y==64))
with (here/'port-baseline.csv').open('w') as f:
    for (x,y,z),v in world.items():
        if abs(x-520)<=34 and abs(z+2440)<=32 and y>=59:
            f.write(f'{x-520},{y-63},{z+2440},{v}\n')
with (here/'port-changes.csv').open('w') as f:
    for r in csv.DictReader((obs/'changes.csv').open()):
        x,y,z=pos(r)
        if abs(x-520)<=34 and abs(z+2440)<=32 and y>=59:
            f.write(f'{x-520},{y-63},{z+2440},{r["actual"]},{r["observedTick"]},{r["group"]}\n')
with (obs/'frames.csv').open() as f:
    mean={r['tick']:round(float(r['serverMeanMs'])*1e6) for r in csv.DictReader(f)}
with (obs/'entities.csv').open() as src,(here/'port-view.csv').open('w') as f:
    for r in csv.DictReader(src):
        if r['species']=='player' and r['tick'] in mean:
            f.write(f"{r['tick']},{float(r['x'])-520},{float(r['y'])-63},{float(r['z'])+2440},{mean[r['tick']]}\n")
