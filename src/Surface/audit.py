"""Offline checks for both Surface 2.5 archives. Optional 26.4.1 release metadata."""
import io
import json
from pathlib import Path
import sys
import zipfile

import numpy as np
from PIL import Image

root = Path(sys.argv[1]) if len(sys.argv)>1 else Path('build')
base = 'assets/minecraft/'
prefix = base+'textures/block/'
metals = dict(iron_block=230,gold_block=231,copper_block=234,cut_copper=234)


def check_models(z,keys):
    paths = [k for k in z.namelist() if k.startswith(base+'blockstates/')]
    assert len(paths)==12
    refs = set()
    for path in paths:
        block = Path(path).stem
        variants = json.loads(z.read(path))['variants']
        grass = block=='grass_block'
        if grass:
            assert variants['snowy=true']=={'model':'minecraft:block/grass_block_snow'}
        choices = variants['snowy=false' if grass else '']
        angles = [0] if block.endswith(('bricks','_planks')) else [0,90,180,270]
        models = set(m['model'] for m in choices)
        assert len(models)>=3 and 'minecraft:block/'+block in models
        signatures = set()
        for model in models:
            assert sorted(m['y'] for m in choices if m['model']==model)==angles
            key = model.removeprefix('minecraft:block/')
            albedo = key+('_top' if grass else '')
            signatures.add(z.read(prefix+albedo+'.png'))
            if key==block:
                continue
            data = json.loads(z.read(base+'models/block/'+key+'.json'))
            assert data['parent']==('minecraft:block/grass_block' if grass else 'minecraft:block/cube_all')
            expected = {'top':model+'_top','side':model+'_side','overlay':model+'_side_overlay'} if grass else {'all':model}
            assert data['textures']==expected
            refs.update(v.removeprefix('minecraft:block/') for v in expected.values())
        assert len(signatures)==len(models)
    assert refs=={k for k in keys if k.startswith('surface/')}


def check_game(game,keys,paths):
    with zipfile.ZipFile(game) as jar:
        version = json.loads(jar.read('version.json'))
        fmt = version['pack_version']
        assert version['id']=='26.4.1' and (fmt['resource_major'],fmt['resource_minor'])==(104,0)
        for k in keys:
            if '/' not in k:
                assert prefix+k+'.png' in jar.NameToInfo,k
        cube = json.loads(jar.read(base+'models/block/cube_all.json'))
        assert cube['textures']['particle']=='#all'
        for path in paths:
            if not path.startswith(base+'blockstates/'):
                continue
            states = json.loads(jar.read(path))['variants']
            model = json.loads(jar.read(base+'models/block/'+Path(path).name))
            if Path(path).stem=='grass_block':
                assert set(states)=={'snowy=true','snowy=false'}
                assert model['textures']['particle'].endswith('block/dirt')
                for e in model['elements']:
                    for f in e['faces'].values():
                        if f['texture'] in ('#top','#overlay'):
                            assert f['tintindex']==0
            else:
                assert list(states)==[''] and model['parent']=='minecraft:block/cube_all'
                assert model['textures']['all'].removeprefix('minecraft:block/') in keys


def audit(size):
    with zipfile.ZipFile(root/f'Surface-2.5-{size}x.zip') as z:
        paths = z.namelist()
        assert z.testzip() is None and len(paths)==len(set(paths))
        pack = json.loads(z.read('pack.mcmeta'))['pack']
        assert pack['min_format']==pack['max_format']==[104,0]
        assert '2.5' in pack['description'] and f'{size}x' in pack['description']
        assert z.read(base+'optifine/texture.properties').strip()==b'format=lab-pbr/1.3'
        keys = sorted(k[len(prefix):-4] for k in paths if k.startswith(prefix) and not k.endswith(('_n.png','_s.png')))
        assert len(keys)==79 and sum('/' not in k for k in keys)==38
        assert keys==(root/'textures.txt').read_text().splitlines()
        check_models(z,keys)
        if len(sys.argv)>2:
            check_game(sys.argv[2],keys,paths)
        for key in keys:
            a,n,s = [np.asarray(Image.open(io.BytesIO(z.read(prefix+key+suffix+'.png'))),dtype=float)
                     for suffix in ('','_n','_s')]
            assert all(im.shape==(size,size,4) for im in (a,n,s))
            assert np.max(np.linalg.norm(n[...,:2]/127.5-1,axis=2))<1.01
            assert n[...,3].min()>=128 and np.ptp(n[...,3])>0,key
            assert np.ptp(n[...,2])>0 and np.ptp(s[...,0])>0,key
            assert (s[...,1]==metals.get(key,10)).all(),key
            assert s[...,2].max()<=64 and s[...,3].min()==255
            if key.endswith('side_overlay'):
                assert .12<(a[...,3]>0).mean()<.28
            else:
                assert a[...,3].min()==255
            if 'grass_block' in key and key.endswith(('top','overlay')):
                assert (np.ptp(a[...,:3],axis=2)==0).all()
                avg = a[...,0][a[...,3]>0].mean()
                assert abs(avg-(147 if key.endswith('top') else 155))<5,(key,avg)
            if key.split('/')[-1].split('_')[0] in ('stone','dirt','sand','gravel') and 'bricks' not in key:
                for axis in (0,1):
                    d = abs(a-np.roll(a,1,axis))[...,:3].mean(2).mean(1-axis)
                    assert d[0]<2*d.mean(),(key,axis,d[0]/d.mean())
            if key in ['grass_block_top','stone','dirt','oak_log','iron_block','oak_planks','bricks']:
                print(size,key,'RGB',a[...,:3].mean((0,1)).round().astype(int),
                      'RG std',round(n[...,:2].std(),1),'height span',np.ptp(n[...,3]))
        return paths


if not __debug__:
    raise RuntimeError('Run without -O to enable checks')
assert audit(128)==audit(64)
print('PASS • 38 base textures + 41 variations, 79 matching triples per edition')
