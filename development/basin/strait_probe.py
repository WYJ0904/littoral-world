"""Read only the named QA Overworld region. Decode target columns locally, no level IO."""
from pathlib import Path
from hashlib import sha256
from functools import lru_cache
from collections import deque, Counter
from itertools import groupby
import struct, zlib

root = Path(__file__).resolve().parents[2]
region = root/'lab/candidate2/versions/Littoral-World-3.0-26.4.1-Fabric/saves/Strait/dimensions/minecraft/overworld/region/r.5.-7.mca'
out = Path(__file__).resolve().parent
raw = region.read_bytes()

class Reader:
    def __init__(self,data): self.b=data; self.p=0
    def take(self,f):
        r=struct.unpack_from('>'+f,self.b,self.p)
        self.p+=struct.calcsize('>'+f)
        return r
    def s(self):
        n=self.take('H')[0]
        b=self.b[self.p:self.p+n]
        self.p+=n
        return b.decode('utf-8','replace')
    def parse(self,t):
        if 1<=t<=6:return self.take('bhiqfd'[t-1])[0]
        if t==7:
            n=self.take('i')[0]; self.p+=n
            return None
        if t==8:return self.s()
        if t==9:
            tid,n=self.take('Bi')
            return [self.parse(tid) for _ in range(n)]
        if t==10:
            r={}
            while (kind:=self.take('B')[0])!=0:
                k=self.s();r[k]=self.parse(kind)
            return r
        if t in (11,12):return self.take(str(self.take('i')[0])+('I' if t==11 else 'Q'))
        raise ValueError(t)

def nbt(cx,cz):
    assert cx//32==5 and cz//32==-7
    pos=(struct.unpack_from('>I',raw,4*((cx&31)+(cz&31)*32))[0]>>8)*4096
    if not pos: return None
    n,kind=struct.unpack_from('>IB',raw,pos)
    assert kind==2
    r=Reader(zlib.decompress(raw[pos+5:pos+4+n]))
    assert r.take('B')==(10,) and not r.s()
    data=r.parse(10)
    assert r.p==len(r.b) and data['xPos']==cx and data['zPos']==cz
    return data

def field(words,i,bits):
    count=64//bits
    return (words[i//count] >> (bits*(i%count))) & ((1<<bits)-1)

@lru_cache(None)
def chunk(cx,cz):
    d=nbt(cx,cz)
    if not d: return None
    blocks={}
    for sec in d['sections']:
        b=sec.get('block_states')
        if not b: continue
        names=[]
        for v in b['palette']:
            name=(v if isinstance(v,str) else v.get('id',v.get(''))).removeprefix('minecraft:')
            props=v.get('properties',{}) if isinstance(v,dict) else {}
            if name=='water': name+=':'+props.get('level','0')
            names.append(name)
        if names==['air']:continue
        bits=max(4,(len(names)-1).bit_length())
        blocks[sec['Y']]=(names,b.get('data'),bits)
    return blocks,d['Heightmaps'],d['yPos']*16,d['status']

def block(x,y,z):
    c=chunk(x>>4,z>>4)
    if c is None: return None
    b=c[0].get(y>>4)
    if b is None: return 'air'
    names,data,bits=b
    if len(names)==1:return names[0]
    return names[field(data,(y&15)*256+(z&15)*16+(x&15),bits)]

def height(x,z,m='MOTION_BLOCKING_NO_LEAVES'):
    c=chunk(x>>4,z>>4)
    if c is None:return None
    return c[2]+field(c[1][m],(z&15)*16+(x&15),9)

AIR={'air','cave_air','void_air'}
source=(2889,-3246)
probe=(2898,-3226)
port=(2904,-3240)

def column(p):
    x,z=p
    ys=range(44,245)
    segments=[]
    for mat,vals in groupby(ys,key=lambda y:block(x,y,z)):
        a=list(vals)
        segments.append(f'{a[0]}..{a[-1]} {mat}')
    print(p,{m:height(x,z,m) for m in chunk(x>>4,z>>4)[1]},' | '.join(segments))

if __name__=='__main__':
    print('Read-only SHA256',sha256(raw).hexdigest())
    hdr=nbt(181,-202)
    print('DataVersion',hdr['DataVersion'],hdr['status'],hdr.keys(),hdr.get('Heightmaps',{}).keys())
    for p in (probe,port,source,(2890,-3226),(2897,-3226),(2899,-3226),(2898,-3227),(2898,-3225)): column(p)

    # The six-connected solid component including the observed sand cap.
    todo=deque([(probe[0],215,probe[1])])
    seen=set(todo); shape={}; kinds=Counter(); lower=500; upper=-64; solid=0
    while todo:
        x,y,z=todo.popleft()
        material=block(x,y,z)
        assert material is not None and chunk(x>>4,z>>4)[3]=='minecraft:full',('unknown',x,y,z)
        if material in AIR or material.startswith(('water:', 'lava')):continue
        if y<100:raise ValueError(('low attachment',x,y,z))
        lower=min(lower,y);upper=max(upper,y)
        solid+=1
        shape[(x,z)]=min(shape.get((x,z),512),y)
        kinds[material]+=1
        for d in ((x+1,y,z),(x-1,y,z),(x,y+1,z),(x,y-1,z),(x,y,z+1),(x,y,z-1)):
            if d not in seen:seen.add(d);todo.append(d)
    xs=[k[0] for k in shape];zs=[k[1] for k in shape]
    print('Solid component blocks',solid,'columns',len(shape),'x',min(xs),max(xs),'y',lower,upper,'z',min(zs),max(zs),'kinds',kinds)
    gaps=[]
    for (x,z),base in shape.items():
        for y in range(base-1,-65,-1):
            if block(x,y,z) not in AIR:
                gaps.append((base-y-1,x,y,z,block(x,y,z)))
                break
    print('Min/max vertical gap',min(gaps),max(gaps))
    def route(test):
        parent={source:None}
        q=deque([source])
        while q:
            x,z=q.popleft()
            for p in ((x+1,z),(x,z+1),(x-1,z),(x,z-1)):
                if not (2820<=p[0]<=2960 and -3300<=p[1]<=-3160): continue
                if p not in parent and test(*p):
                    parent[p]=(x,z)
                    q.append(p)
        return parent
    def report(label,parent,goal):
        underneath=shape.keys() & parent.keys()
        print(label,'reached',len(parent),'underneath',len(underneath),'goal',goal,'goal reached',goal in parent)
        if not underneath: return
        if goal not in parent: goal=min(underneath,key=lambda p:(p[0]-goal[0])**2+(p[1]-goal[1])**2)
        path=[goal]
        while parent[path[-1]] is not None: path.append(parent[path[-1]])
        path.reverse()
        print('steps',len(path)-1,'high columns along path',sum(1 for p in path if p in shape),'path',path)
        print('end profile:');column(goal)
    wet=route(lambda x,z: block(x,62,z)=='water:0' and all(block(x,y,z) in AIR for y in (63,64,65)))
    report('strict level-0 water y62 headroom=3',wet,probe)
    air=route(lambda x,z: all(block(x,y,z) in AIR for y in (64,65,66)))
    report('air at y64..66',air,probe)
    air2=route(lambda x,z: all(block(x,y,z) in AIR for y in (64,65,66,67)))
    report('air at y64..67',air2,(2899,-3226))
    print('post-run SHA256 unchanged',sha256(region.read_bytes()).digest()==sha256(raw).digest())
    # Only height, occupancy and water labels are retained in the temporary offline fixture.
    full={'sand','sandstone','stone','grass_block','dirt','andesite','polished_andesite',
          'stripped_spruce_log','spruce_log','spruce_planks','oak_log','birch_log','stone_bricks',
          'cyan_wool','white_wool','red_wool','deepslate_tiles','cyan_terracotta','acacia_planks',
          'coal_ore','iron_ore','copper_ore','snow_block','gravel'}
    def label(b):
        if b in AIR:return 0
        if b in full:return 1
        if b=='water:0':return 2
        if b=='short_grass':return 4
        return 3 # unknown partial blocks and flowing liquids are sealed in the harness
    fixture=out/'strait-columns.bin'
    with fixture.open('wb') as f:
        for cx in range(177,184):
            for cz in range(-206,-199):
                col=chunk(cx,cz)
                assert col[3]=='minecraft:full'
                empty=sum((1<<(y-3)) for y in range(3,8) if y not in col[0])
                for x in range(cx*16,cx*16+16):
                    for z in range(cz*16,cz*16+16):
                        top=height(x,z)-1
                        f.write(struct.pack('>iihBB',x,z,top,empty,label(block(x,top,z))))
                        f.write(bytes(label(block(x,y,z)) for y in range(51,119)))
    print('limited-mask fixture columns',fixture.stat().st_size//80,'sha256',sha256(fixture.read_bytes()).hexdigest())
