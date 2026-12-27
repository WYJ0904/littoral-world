"""Surface 2.5 • authored, periodic relief fields. No asset inputs."""
import io
import json
import sys
import zipfile
import zlib
from pathlib import Path

import numpy as np
from PIL import Image
from scipy.ndimage import gaussian_filter, map_coordinates
from scipy.spatial import cKDTree

N = 256
Y, X = np.indices((N,N), dtype=float) + .5
TAU = 2*np.pi
BASE = "assets/minecraft/"
VARY = dict(stone=5, cobblestone=4, dirt=4, grass_block=5, sand=3, gravel=3,
            oak_planks=5, spruce_planks=4, birch_planks=3, dark_oak_planks=3,
            stone_bricks=3, bricks=3)
names = []
packs = {}


def begin(key):
    global rng
    rng = np.random.default_rng(zlib.crc32(key.encode()))


def variants(name):
    for i in range(VARY.get(name,1)):
        yield name if i==0 else f"surface/{name}_{i}"


def sat(v):
    return np.clip(v,0.,1.)


def ease(v):
    t = sat(v)
    return t*t*(3-2*t)


def color(code):
    return np.asarray(list(bytes.fromhex(code)), dtype=float)


def shade(base, light, tint=0.):
    return color(base) + light[...,None] + tint


def mix(a,b,t):
    if np.ndim(a)>2 or np.ndim(b)>2:
        t = t[...,None]
    return a+(b-a)*t


def field(k,l=None,u=X,v=Y):
    l = l or k
    samples = rng.normal(size=(l,k))
    a = map_coordinates(samples,[v*l/N,u*k/N],order=3,mode="grid-wrap")
    return (a-a.mean())/(a.std()+1e-8)


def smooth(a,sigma):
    return gaussian_filter(a,sigma,mode="wrap")


def wrapped(x):
    return (x+N/2)%N-N/2


def local(cx,cy,r,angle):
    # Small rotated stamp, including its wrapped neighbour on each side.
    d = int(r)+2
    yy,xx = np.mgrid[-d:d+1,-d:d+1]
    ix = (yy+int(cy))%N, (xx+int(cx))%N
    dx = xx+.5-(cx%1)
    dy = yy+.5-(cy%1)
    c,s = np.cos(angle), np.sin(angle)
    return ix,dx*c+dy*s,dy*c-dx*s


def encode(im):
    b = io.BytesIO()
    Image.fromarray(np.clip(im+.5,0,255).astype("uint8")).save(b,format="PNG",compress_level=5)
    return b.getvalue()


def write(z,path,data):
    info = zipfile.ZipInfo(path,(2026,12,26,0,0,0))
    if isinstance(data,dict):
        data = json.dumps(data,ensure_ascii=False,separators=(',',':')).encode()
    z.writestr(info,data)


def reduce(a,size):
    factor = N//size
    return a.reshape(size,factor,size,factor,*a.shape[2:]).mean((1,3))


def emit(name,rgb,height,rough,f0=10,porosity=34,alpha=None):
    """Relief units are 1/128 block. Retain RGB beyond the alpha cutout."""
    assert name not in names and np.isfinite(rgb).all() and np.isfinite(height).all()
    names.append(name)
    h = smooth(height,.85)
    ao = 1-.54*sat(.29*(smooth(h,3)-h)+.155*(smooth(h,10)-h))
    # AO is stored separately. The albedo carries only inherent pigmentation.
    h -= np.percentile(h,99.98)
    rough = np.broadcast_to(rough,h.shape)
    f0 = np.broadcast_to(f0,h.shape)
    porosity = np.broadcast_to(porosity,h.shape)
    for size,z in packs.items():
        depth = reduce(h,size)
        # Central differences at the actual output resolution to avoid
        # preserving subpixel sparkle. Positive texture Y points down.
        def slope(axis):
            return (np.roll(depth,1,axis)-np.roll(depth,-1,axis))*size/256
        u,v = slope(1),slope(0)
        scale = 127.5/np.sqrt(1+u*u+v*v)
        n = np.dstack([127.5+u*scale,127.5+v*scale,255*reduce(ao,size),
                       np.maximum(1,255+depth*255/32)])
        # A filtered metal id is never a valid dielectric reflectance.
        metal = f0>=230
        fraction = reduce(metal,size)
        conductor = reduce(f0*metal,size)/np.maximum(fraction,1e-6)
        dielectric = reduce(f0*(~metal),size)/np.maximum(1-fraction,1e-6)
        reflectance = np.where(fraction>=.5,conductor,dielectric)
        spec = np.dstack([255*(1-np.sqrt(np.clip(reduce(rough,size),.04,.95))),
                          reflectance,reduce(porosity,size),depth*0+255])
        mask = 255+depth*0 if alpha is None else np.where(reduce(alpha,size)>=.5,255,0)
        albedo = np.dstack([reduce(rgb,size),mask])
        for suffix,a in [("",albedo),("_n",n),("_s",spec)]:
            write(z,BASE+"textures/block/"+name+suffix+".png",encode(a))


def turf(side=False):
    # Fans grow out from a common sheath. Flow is continuous between fans.
    # Blade luminance varies from shaded base through folded rib to tip.
    breeze = field(3)
    flow = field(4)
    bed = field(10,12)
    val = 5*bed-4+3*field(32)
    lift = .16*bed
    count = 300 if side else 1150
    reach = np.zeros_like(X)
    for _ in range(count):
        cx,cy = rng.uniform(0,N,2)
        if side:
            cy = rng.uniform(-10,36)
        sample = int(cy)%N,int(cx)
        wind = breeze[sample]
        theta = (np.pi/2+.14*wind) if side else (.48*flow[sample]+.39*wind+.62+rng.normal(0,.38))
        tone = rng.normal(0,5)+4*bed[sample]
        blades = 3 if side else int(rng.choice([1,2,3],p=[.57,.34,.09]))
        for j in range(blades):
            angle = theta+(j-(blades-1)/2)*rng.uniform(.21,.42)
            length = rng.uniform(8,22) if not side else rng.uniform(11,22)
            width = rng.uniform(1.9,3.8)
            ix,u,v = local(cx,cy,length+2,angle)
            t = sat(u/length)
            bend = (wind*.08+rng.normal(0,.075))*length*t*t
            q = (v-bend)/(width*(1-.86*t**1.6))
            opacity = ease((1-np.abs(q))*2.8)*ease(u/2)*ease((length-u)*.76)
            rib = np.exp(-np.abs(q)*6)
            light = tone+rng.normal(0,6)+25*t-9+6*ridge(q)+6*rib
            val[ix] = mix(val[ix],light,opacity)
            lift[ix] = mix(lift[ix],.12+.21*t+.13*ridge(q)+.07*rib,opacity)
            if side:
                reach[ix] = np.maximum(reach[ix],opacity)
    val += 4.2*breeze+2*field(62)
    val -= val.mean() if not side else val[Y<45].mean()
    h = lift+.145*bed+.15*breeze
    if side:
        mask = np.maximum(ease((36-Y)*.5),reach*(Y<72))
        return shade("9b9b9b",val),h,mask
    return shade("939393",val),h,None


def ridge(q):
    return 1-np.minimum(1,np.abs(q))


def pebbles(count,radius,elongation=.72):
    # Shallow chipped lenses, each with a planar facet and a rounded shoulder.
    value,relief,occupied = (np.zeros_like(X) for _ in range(3))
    for _ in range(count):
        cx,cy = rng.uniform(0,N,2)
        r = rng.uniform(*radius)
        ix,u,v = local(cx,cy,r*1.3,rng.uniform(0,TAU))
        p = u/r
        q = v/(r*rng.uniform(elongation*.65,elongation*1.15))
        d = np.maximum(np.hypot(p,q),abs(.67*p+q)*rng.uniform(.83,1.16))
        m = ease((1-d)*3)
        facet = .34*p-.28*q
        a = rng.uniform(-1,1)+facet
        value[ix] = mix(value[ix],a,m)
        relief[ix] = mix(relief[ix],.42+.57*(1-d)+facet*.44,m)
        occupied[ix] = np.maximum(occupied[ix],m)
    return value,relief,occupied


def earth(key,coarse=False):
    begin(key)
    strata = .46*field(5,10,X,Y+8*field(4))+.61*field(7)
    crumb = field(21,24)
    loam = np.tanh(crumb+.33*field(48))
    grains,bead,_ = pebbles(2300,(.9,3.4))
    chips,lift,mask = pebbles(143 if coarse else 48,(2.4,8.5 if coarse else 5.7))
    light = 6*strata+8*loam+4*field(69)+15*grains
    base = shade("77583f" if coarse else "856344",light)
    stone = shade("867c6b",chips*23+3*strata)
    rgb = mix(base,stone,.72*smooth(mask,.63))
    h = .23*strata+.24*loam+.24*bead+.64*lift+.08*field(84)
    return rgb,h,.81-.16*mask+.042*strata


def ground():
    soils = []
    for key in variants("dirt"):
        material = earth(key)
        soils.append(material)
        emit(key,*material,porosity=55)
    emit("coarse_dirt",*earth("coarse_dirt",True),porosity=54)
    for i,key in enumerate(variants("grass_block")):
        begin(key)
        top,h,_ = turf()
        side,hs,mask = turf(True)
        emit(key+"_top",top,h,.69-.115*h,porosity=45)
        rgb,d,r = soils[i%len(soils)]
        # Under the tinted overlay keep a neutral dark backing. Never paint
        # yellow into the fringe where cutout coverage changes at distance.
        liner = shade("67685f",.48*(side[...,0]-155))
        safe = ease((smooth(mask,2.1)-.35)*2)
        emit(key+"_side",mix(rgb,liner,safe),mix(d,hs,safe),r,porosity=51)
        emit(key+"_side_overlay",side,hs,.7-.12*hs,porosity=44,alpha=mask)
    for key in variants("sand"):
        begin(key)
        swell = field(4,9,X,Y+4*field(5))
        grains,h,_ = pebbles(1350,(1,3.6))
        quartz = field(77)
        emit(key,shade("dbcfa3",4*swell+5*quartz+14*grains),.17*swell+.23*h+.08*quartz,
             .78-.17*h,porosity=56)
    for key in variants("gravel"):
        begin(key)
        grit,bead,_ = pebbles(1800,(1.3,4.7))
        stone,lift,mask = pebbles(543,(3,10.6))
        a = shade("7c7776",grit*18+5*field(36))
        b = shade("8a8685",stone*29+3*field(54),stone[...,None]*[4,.2,-3])
        emit(key,mix(a,b,mask),.38*bead+1.12*lift+.13*field(18),.81-.23*mask,porosity=46)


def fissure():
    # Branches inherit their opening from their parent segment and taper
    # towards their free ends. Tangential steps keep the break connected.
    depth = np.zeros_like(X)
    def trace(cx,cy,angle,count,width,branch=False):
        turn = angle
        for i in range(count):
            turn = .68*turn+.32*angle+rng.normal(0,.39)
            length = rng.uniform(4.8,15)
            scale = width*(.34+.66*np.sin(np.pi*(i+.5)/count))
            ix,u,v = local(cx,cy,length+4,turn)
            d = np.hypot(v,u-np.clip(u,0,length))
            depth[ix] = np.maximum(depth[ix],ease(1-d/(scale+.44))*min(1,scale))
            cx += length*np.cos(turn)
            cy += length*np.sin(turn)
            if not branch and i in (count//3, count*2//3):
                trace(cx,cy,turn+rng.choice([-1,1])*1.02,count//3,width*.59,True)
    # Fade broken ends before crossing into a differently rotated neighbour.
    direction = rng.uniform(0,TAU)
    for angle in (direction,direction+rng.uniform(.73,1.36)):
        anchor = rng.uniform(.35,.65,2)*N-61*np.array([np.cos(angle),np.sin(angle)])
        trace(*anchor,angle,int(rng.integers(10,16)),rng.uniform(1.76,2.48))
    frame = N/2-np.maximum(abs(X-N/2),abs(Y-N/2))
    depth *= ease(frame/18)
    return depth


def facets(k,stretch=1):
    # Clipped crystal planes. The field is periodic on both axes.
    lattice = (np.indices((k,k*stretch)).reshape(2,-1).T+rng.uniform(.06,.94,(k*k*stretch,2)))
    uv = np.stack([X+.88*field(19),Y+.88*field(19)],-1)
    dims = np.array([k,k*stretch])
    d,ids = cKDTree(lattice,boxsize=dims).query((uv/N*dims)%dims,k=2)
    index = ids[...,0]
    return d[...,1]-d[...,0],d[...,0],rng.uniform(-1,1,len(lattice))[index]


def rock(key,base,kind):
    begin(key)
    axis = .5*field(5,9,X,Y+9*field(4))+.67*field(6)
    matrix = field(17,19,X,Y+1.12*field(26))
    shelf = np.tanh(1.6*axis+.34*matrix)
    fine = field(85)
    grain = field(39)
    mica = ease((grain+.54*fine-1.36)*1.8)
    coal = ease((-grain-.45*fine-1.39)*1.8)
    cut = fissure()
    lip = sat(smooth(cut,2.9)*2-cut)
    split = .76 if kind=='stone' else .49
    light = 6*shelf+4.5*matrix+3*fine+11*mica-12*coal+11*lip-64*cut*split
    h = .27*shelf+.19*matrix+.08*fine+.14*mica-.15*coal-1.38*cut+.23*lip
    rough = .665-.19*mica+.065*coal+.12*cut-.05*shelf
    if kind in ('andesite','granite','diorite'):
        _,_,t = facets(31)
        contrast = dict(andesite=12,granite=17,diorite=24)[kind]
        t = smooth(t,.93)
        light += contrast*t+8*mica-9*coal
        h += .19*t
        rough -= .09*t
    if kind=='deepslate':
        band = np.tanh(field(4,18,X,Y+2.48*matrix)*1.9)
        light += 8*band
        h += .42*band
    rgb = shade(base,light,(shelf+mica)[...,None]*[1,.4,-.9])
    return rgb,h,rough


def stones():
    for key in variants("stone"):
        material = rock(key,"7e7e7e","stone")
        emit(key,*material,porosity=36)
    for name,base in dict(andesite="888889",granite="956756",diorite="bdbcbd",
                          deepslate="505053",deepslate_top="575759").items():
        emit(name,*rock(name,base,name),porosity=39)
    for key in variants("cobblestone"):
        begin(key)
        # Half-bond, rounded, unequally sized stones with pitted shoulders.
        warp = field(6)
        u = X+6.5*warp+1.46*field(26)
        v = Y+5.43*field(5)+1.25*field(26)
        row = np.floor(v/64).astype(int)%4
        u += np.array([4,34,-6,28])[row]
        j = row*4+np.floor(u/64).astype(int)%4
        p,q = abs(u%64-32),abs(v%64-32)
        exponent = rng.uniform(2.45,5.25,16)[j]
        rim = 31-(p**exponent+q**exponent)**(1/exponent)
        face = ease((rim+1)/6)
        roll = ease((rim+.5)/13)
        tone = rng.normal(0,9,16)[j]
        mottling = field(17)
        grains = field(73)
        light = mix(-46+5*grains,6+tone+7*mottling+4*grains,face)
        h = 2.1*roll+.17*mottling+.1*grains+.01*tone
        emit(key,shade("807f80",light),h,.81-.22*roll+.06*mottling,porosity=56-19*face)


def masonry():
    for name,base,rows in [('bricks','92584a',4),('stone_bricks','818181',2),
                           ('deepslate_bricks','4e4e50',2),('smooth_stone','a3a3a3',1)]:
        for key in variants(name):
            begin(key)
            clay = name=="bricks"
            polished = rows==1
            n = min(2,rows)
            warp = .56*field(26)+.34*field(58) if not polished else 0
            v = (Y+warp)*rows/N
            u = (X+warp)*n/N+.5*(np.floor(v)%2 if not polished else 0)
            idx = (np.floor(v)%rows*n+np.floor(u)%n).astype(int)
            p,q = abs(u%1-.5)*N/n,abs(v%1-.5)*N/rows
            dx,dy = N/n*.5-p,N/rows*.5-q
            rim = np.minimum(dx,dy)-.65*sat((5-abs(dx-dy))/5)
            pore = field(68)
            body = field(8,19)
            kiln = field(4)
            flake = ease((-pore*.58-body-.65)*1.7)*ease((8-rim)*.25)
            rim -= (0 if polished else 2.61)*flake
            face = ease((rim-(1.83 if clay else 1.45))/2.1)
            slope = ease((rim-1.12)/(4.6 if polished else 6.3))
            tint = (rng.uniform(-12,12,rows*n)[idx] if not polished else 0)
            light = tint+(.45 if polished else 1)*(6*body+4*pore+4*kiln)+7*4*slope*(1-slope)
            if clay:
                light += 3.3*field(14,56)-14*ease((-pore-1.36)*2.3)
            grout = shade("9c8b7c" if clay else ("646464" if polished else "363638"),4*pore+6*body)
            rgb = mix(grout,shade(base,light),face)
            h = 1.68*slope+(.14*body+.081*pore-.25*flake)*(.3 if polished else 1)
            rough = mix(.85,.32 if polished else .62,slope)+.04*body
            emit(key,rgb,h,rough,porosity=mix(57,13 if polished else 38,face))


WOODS = {
    'oak':      ('aa8954','6d5533','b19056',1.0),
    'spruce':   ('765834','3b2611','745a34',.8),
    'birch':    ('c3b27d','d9d7d2','c5b076',.72),
    'dark_oak': ('462e17','3c2f1a','493924',.62)
}


def boards(key,sap,strength):
    begin(key)
    row = np.floor(Y/64).astype(int)
    # Each stave is sawn through a different part of the heartwood. Arched
    # latewood contours are cross sections of irregular concentric cones.
    phase = Y+1.93*field(3,7)+.42*field(7,16)
    knots = np.zeros_like(X)
    for i in range(4):
        off = wrapped(X-rng.uniform(0,N))
        dy = wrapped(Y-(64*i+rng.uniform(20,44)))
        radius = np.hypot(off/rng.uniform(18,31),dy/rng.uniform(6,11))
        phase += dy*1.56*np.exp(-radius**2*.63)
        if i%2:
            knots += ease((1.04-radius)*2.27)*(.71+.24*np.cos(16*radius))
        else:
            phase += 9*np.exp(-(off/46)**2-(dy/19)**2)
    ring = phase*.115+.146*field(3,15,X,phase)
    growth = ease((np.cos(TAU*ring)+.16)*1.25)
    late = np.exp(-((ring%1-.6)/.107)**2)
    fibre = field(8,85,X,phase)
    vessels = ease((-field(18,97,X,phase)-.95)*2.33)*(.35+.65*growth)
    splits = ease((-field(4,19)-.62)*1.4)*late
    light = (7*growth-10*late+4.56*fibre-13*vessels-19*splits-43*knots)
    height = .09*growth-.14*late+.075*fibre-.18*vessels-.33*splits-.39*knots
    ends = (rng.uniform(.08,.28,4)+[0,.51,.025,.51])[row]
    rim = np.minimum(abs(wrapped(X+N*ends)),32-abs(Y-64*row-32))
    chipped = ease((-field(34)-.85)*2.7)*ease((6-rim)*.3)
    joint = ease((rim-.34-.93*chipped)/3.64)
    shoulder = 4*joint*(1-joint)
    shift = rng.uniform(-8,8,4)
    light += 3*field(3,7)
    tones = light+shift[row]-shift.mean()+6*shoulder
    base = shade(sap,strength*tones)
    rgb = base*(.43+.57*joint[...,None])
    rough = .5-.075*growth+.11*vessels+.19*(1-joint)+.055*knots
    emit(key,rgb,height+1.67*joint-.28*chipped,rough,porosity=41+9*vessels)
    return light.T,height.T


def woods():
    for name,(sap,bark,peeled,strength) in WOODS.items():
        for i,key in enumerate(variants(name+'_planks')):
            grain,h = boards(key,sap,strength)
            if i==0:
                emit('stripped_'+name+'_log',shade(peeled,grain*strength),h,.61-.14*h-.002*grain,porosity=44)
        begin(name)
        # Fluted bark interrupted by transverse separations and papery scars.
        # Use elongated, displaced plates. Give each plate its own long
        # cleft, with a chipped rim lighter than the cork underneath.
        count = 14 if name=='oak' else 19
        lane = X+2.03*field(4,5)+.61*field(12,10)+.68*field(33)+.38*field(68)
        dims = np.array([count,3])
        nodes = np.indices(dims).reshape(2,-1).T+rng.uniform(.05,.95,(count*3,2))
        uv = np.stack([lane,Y+1.7*field(21)],-1)
        d,idx = cKDTree(nodes,boxsize=dims).query((uv/N*dims)%dims,k=2)
        gap = d[...,1]-d[...,0]
        plates = rng.uniform(-1,1,count*3)[idx[...,0]]
        curl = ease(gap*4.5)
        wear = ease(.65+.52*field(13,9))
        seam = ease(1-gap*5.6)*(.14+.86*wear)
        shoulder = ease(1-abs(gap-.21)*7.4)
        cut = ease((-field(26,4,lane,Y)-.79)*2.8)*ease((field(6)+.6)*1.33)
        fibre = field(63,11,lane,Y)
        lift = ease((-fibre-1.09)*2.3)
        skin = 10*plates+7*curl-34*seam+8*shoulder*wear-27*cut+5*fibre-12*lift+2.5
        height = .2*plates+.49*curl-.71*seam+.17*shoulder-.63*cut+.085*fibre-.18*lift
        if name=='birch':
            flecks = ease((-field(6,41,X,Y+.76*field(8))-1.43)*3.6)
            skin = 7*field(4,29)+10-134*flecks+3*field(40)
            height = .12*plates-.41*flecks+.1*field(4,38)
        body = shade(bark,skin*strength)
        emit(name+'_log',body,height,.77-.099*curl+.043*fibre,porosity=51)
        # Eccentric pith, undulating contours and one tapering radial check.
        dx,dy = X-rng.uniform(114,140),Y-rng.uniform(114,140)
        radius = (.57*np.hypot(dx,dy)+.43*(dx**4+dy**4)**.25)
        cycle = (radius+1.57*field(6))*.092+.19*field(3)
        rings = np.exp(-((cycle%1-.48)/.139)**2)
        check = ease((dx-28)/45)*ease((1.56-abs(dy-.44*dx-1.7*field(15)))*1.5)
        band = ease((np.maximum(abs(X-128),abs(Y-128))+2.35*field(9)-106)/3)
        level = 4-17*rings-36*check+3.5*field(61)-8*np.exp(-radius/31)
        face = shade(peeled,level*strength)
        relief = -.18*rings-.58*check+.058*field(49)
        emit(name+'_log_top',mix(face,body,band),mix(relief,height*.55,band),.57+.11*rings,porosity=44)


def metals():
    # A broad rolled shoulder and a shallow second score border a field of
    # fine parallel brushing. Abrasion varies gloss more than pigmentation.
    for name,base,code,rough in [('iron_block','e1e1e1',230,.235),
                                  ('gold_block','f9d442',231,.152),
                                  ('copper_block','c56f53',234,.267),
                                  ('cut_copper','c97257',234,.29)]:
        begin(name)
        span = 128 if name=='cut_copper' else 256
        rim = span/2-np.maximum(abs(X%span-span/2),abs(Y%span-span/2))
        roll = ease((rim-1)/7)
        bead = np.exp(-((rim-8.6)/2.05)**2)
        score = np.exp(-((rim-12.1)/1.66)**2)
        brushed = field(4,106)
        scratch = ease((-field(5,103,X,Y+.25*X)-1.97)*2.5)
        cloud = field(3)
        light = 1.92*brushed+3.41*cloud-4*scratch-39*(1-roll)+11*bead-13*score
        height = .008*brushed+.83*roll+.082*bead-.147*score-.024*scratch
        r = rough+.017*brushed+.023*cloud+.074*scratch-.061*bead+.113*score
        emit(name,shade(base,light),height,r,f0=code,porosity=2)


def finish():
    # Inherit all geometry, tint indices, particle behaviour and UV transforms.
    for size,z in packs.items():
        for name in VARY:
            models = []
            for key in variants(name):
                if key!=name:
                    if name=='grass_block':
                        textures = {slot:'minecraft:block/'+key+'_'+suffix
                                    for slot,suffix in [('top','top'),('side','side'),('overlay','side_overlay')]}
                        parent = 'minecraft:block/grass_block'
                    else:
                        textures = {'all':'minecraft:block/'+key}
                        parent = 'minecraft:block/cube_all'
                    write(z,BASE+'models/block/'+key+'.json',dict(parent=parent,textures=textures))
                angles = [0] if name.endswith(('_planks','bricks')) else [0,90,180,270]
                for angle in angles:
                    models.append(dict(model='minecraft:block/'+key,y=angle))
            state = {'':models}
            if name=='grass_block':
                state = {'snowy=false':models,'snowy=true':{'model':'minecraft:block/grass_block_snow'}}
            write(z,BASE+'blockstates/'+name+'.json',{'variants':state})
        icon = shade("263636",X*0)
        for j,c in enumerate(["9cb599","e5c791","ba8058"]):
            plane = abs(X-128)+1.7*abs(Y-128-(j-1)*45)
            icon = mix(icon,shade(c,X*0),ease((102-plane)/3))
        write(z,"pack.png",encode(reduce(icon,128)))
        write(z,"pack.mcmeta",{'pack':dict(min_format=[104,0],max_format=[104,0],
              description=f"Surface 2.5  /  {size}x  /  Littoral World • labPBR")})
        write(z,BASE+"optifine/texture.properties",b"format=lab-pbr/1.3\n")
        z.close()


if __name__=="__main__":
    dest = Path(sys.argv[1] if len(sys.argv)>1 else "build")
    dest.mkdir(exist_ok=True,parents=True)
    for size in [128,64]:
        packs[size] = zipfile.ZipFile(dest/f"Surface-2.5-{size}x.zip","w")
    for group in (ground,stones,masonry,woods,metals):
        group()
        print(group.__name__,len(names),flush=True)
    finish()
    (dest/"textures.txt").write_text("\n".join(sorted(names))+"\n")

