"""Assemble only the V3 distribution, never a game installation or save."""
from pathlib import Path
from src.Installer.make import APP, NAMES, profile
from collections import Counter
import argparse, io, json, hashlib, os, zipfile, re

ROOT=Path(__file__).resolve().parent
os.chdir(ROOT)
DIST=ROOT/'dist'
BUILD=ROOT/'src/build'
ID='Littoral-World-3.0-26.4.1-Fabric'
MOD='Littoral-World-3.0.0.jar'
SHA=lambda data:hashlib.sha256(data).hexdigest()
TEXT=lambda s:s.encode('utf-8')
def read(data):
    return data if isinstance(data,bytes) else Path(data).read_bytes()

def archive(destination,contents):
    if len({k.casefold() for k in contents})!=len(contents):raise ValueError('duplicate member')
    tmp=destination.with_suffix('.assembling')
    with zipfile.ZipFile(tmp,'w',allowZip64=True) as z:
        for key,f in sorted(contents.items()):
            assert not (key.startswith('/') or '\\' in key or ':' in key or '..' in key.split('/'))
            kind=zipfile.ZIP_STORED if key.endswith(('.zip','.exe','.png','.bin')) else zipfile.ZIP_DEFLATED
            z.writestr(zipfile.ZipInfo(key),read(f),compress_type=kind,compresslevel=6)
    with zipfile.ZipFile(tmp) as z:
        assert z.testzip() is None
        assert Counter(z.namelist())==Counter(contents.keys())
        for k,v in contents.items():
            assert SHA(z.read(k))==SHA(read(v)),k
    os.replace(tmp,destination)
    print('checked',destination.name,len(contents),destination.stat().st_size,SHA(destination.read_bytes()),flush=True)

def source():
    files={'BUILD.md':'BUILD.md'}
    for directory in ('World','QA','Installer','Surface','Littoral'):
        for p in (Path('src')/directory).rglob('*'):
            if not p.is_file() or 'build' in p.parts or '__pycache__' in p.parts or p.name=='harbour.ico':continue
            assert p.suffix.lower() not in ('.exe','.jar','.dll','.class','.pyc','.zip','.nbt','.log','.mca','.dat','.args'),p
            files[p.as_posix()]=p
    for name in ('src/build.py','run.py','cp.py','check_install.py','release.py','Tools/build_cloud.py'):
        files[name]=name
    files['src/Surface/textures.txt']='src/Surface/build/textures.txt'
    for directory in ('plans','perf','rigid','render','hydroqa','basin','hydroview','immersion','runtime',
                      'blast','rigidqa','damage','structure','mechanics-review','flood-review'):
        folder=Path('development')/directory
        for f in folder.rglob('*'):
            if not f.is_file():continue
            if set(f.parts)&{'classes','__pycache__','original','experiment','optim','trial','riverclasses','check-rest','check-qa','logs','real','out','tmp'}:continue
            if f.suffix not in ('.java','.py','.ps1','.md') and not (directory=='plans' and f.suffix=='.txt'):continue
            if re.search(r'[a-zA-Z]:[\\/]Users[\\/]',f.read_text('utf-8-sig',errors='replace'),re.I):
                if directory=='plans':raise ValueError(f)
                continue
            files[f.as_posix()]=f
    for p in (Path('development')/'reports').iterdir():
        if p.is_file() and p.suffix in ('.py','.md'): files[p.as_posix()]=p
    for n in ('Bench.java','RangeProof.java','CacheProof.java'):
        p=Path('development/rigid/optim')/n
        files[p.as_posix()]=p
    for k in list(files):
        if not k.startswith('development/') or not k.endswith('.md'):continue
        def keep(m):
            link=m[2]
            if '://' in link or (Path(k).parent/link).as_posix() in files:return m[0]
            return m[1]+'（开发期记录，未附原文件）'
        files[k]=TEXT(re.sub(r'\[([^\]\n]+)\]\(([^)\n]+)\)',keep,read(files[k]).decode('utf-8-sig')))
    assert sum(n.startswith('src/World/src/') and n.endswith('.java') for n in files)>80
    archive(DIST/'Source.zip',files)

def check_payload(installer):
    marker=Path('development')/(installer+'.json')
    digest=SHA((DIST/APP).read_bytes())
    passed=json.loads(marker.read_text('utf-8'))
    assert (BUILD/'payload.zip').read_bytes() in (DIST/APP).read_bytes()
    tracked=json.loads((Path('development')/(installer+'-source.json')).read_text('utf-8'))
    assert tracked=={f.relative_to('src/World').as_posix():SHA(f.read_bytes()) for f in Path('src/World').rglob('*') if f.is_file()}
    assert passed['setup_sha256']==digest and all(v['passed'] for v in passed['steps'].values())
    assert len(passed['steps'])>=40
    assert all(digest in (DIST/k).read_text('ascii') for k in ('Install.cmd','Manage.cmd','Uninstall.cmd'))
    installed=ROOT/'lab'/installer/'versions'/ID
    assert (installed/'.lw-owner.json').is_file()
    assert sorted(f.name for f in (installed/'mods').glob('*.jar'))==[MOD,'fabric-api.jar','iris.jar','sodium.jar']
    with zipfile.ZipFile(BUILD/'payload.zip') as payload:
        manifest=json.loads(payload.read('manifest.json'))
        assert set(manifest)==set(payload.namelist())-{'manifest.json'} and len(manifest)==7
        for k,v in manifest.items():assert SHA(payload.read(k))==v,k
        assert payload.read('world-core.bin')==(BUILD/'world-core.bin').read_bytes()
        for i,n in enumerate(NAMES):
            data=payload.read('profiles/'+n+'.json')
            assert profile(i,128)==json.loads(data)
            (DIST/'Profiles').mkdir(exist_ok=True)
            (DIST/'Profiles'/(n+'.json')).write_bytes(data)
        for res,expected in [(64,'5d736fec462da91aee656c563507d68bde88b060c1bc6ce8ab821a4bf6fec9cd'),
                             (128,'3d12896b0183f037835351d4dc57bc1cec7ead03136de782994cd97268884868')]:
            assert SHA(payload.read('root/resourcepacks/Surface-2.5-%sx.zip'%res))==expected
        assert SHA(payload.read('root/shaderpacks/Littoral-World-3.0.zip'))=='e904f94739a10afb5a5ede5a05de86bb64891b96a550b7d7253c51ff7dfaf21a'
        with zipfile.ZipFile(io.BytesIO(payload.read('world-core.bin'))) as core,zipfile.ZipFile(installed/'mods'/MOD) as local:
            assert json.loads(core.read('fabric.mod.json'))['version']=='3.0.0'
            allowed=('assets/','data/','dynamics/','tempest/','littoral/','terra/','harbour/')
            for k in core.namelist():
                assert k.startswith(allowed) or k=='fabric.mod.json' or k.endswith('.mixins.json'),k
                assert k not in ('dynamics/Body.class','dynamics/mixin/FallingAccess.class')
                assert not k.lower().endswith(('.dll','.jar','.exe','.dat','.mca','.nbt')) and '/survey/' not in k
                assert core.read(k)==local.read(k),k
            derived={'data/terra_relief/worldgen/'+d+'/'+kind+'.json' for d in ['noise_settings','world_preset'] for kind in ['real','wonder']}
            assert not set(core.namelist())&derived and set(local.namelist())-set(core.namelist())==derived
            for k in ['tempest/hydro/Runoff.class','dynamics/rigid/RigidSolver.class','dynamics/BlastTransfer.class','dynamics/HydraulicLoad.class',
                      'dynamics/visual/RigidView.class','tempest/boats/BoatContacts.class','assets/tempest/shaders/core/flood.vsh']:
                assert k in core.namelist()
    return digest

def finish(folder,installer):
    out=folder.resolve()/'Littoral-World-3.0-Full.zip'
    if out.exists():raise FileExistsError(out)
    folder.mkdir(exist_ok=True,parents=True)
    if (folder/'Littoral-World-2.5-Full.zip').is_file():
        assert SHA((folder/'Littoral-World-2.5-Full.zip').read_bytes())=='40ab0564aa9b462c26e40b89827d165652707af1706b23b02629bec19da9cd96'
    setup=check_payload(installer)
    source()
    evidence={p.relative_to('evidence').as_posix():p for p in Path('evidence').rglob('*') if p.is_file()}
    assert len(evidence)>6
    assert all(p.suffix in ('.csv','.json','.md','.txt') for p in evidence.values())
    for p in evidence.values():
        if re.search(rb'[A-Za-z]:[\\/]+Users[\\/]+|--accessToken|\\\.minecraft\\|eyJhbGciOi',p.read_bytes(),re.I):raise ValueError(p)
    archive(DIST/'验证记录.zip',evidence)
    contents={n:DIST/n for n in [APP,'Install.cmd','Manage.cmd','Uninstall.cmd','Source.zip','验证记录.zip',
              '01 安装与设置.txt','天气指令.txt','测试与性能.md','变更记录.md','预算与依赖.md','已知限制.md']}
    contents.update({'Profiles/'+n+'.json':DIST/'Profiles'/(n+'.json') for n in NAMES})
    sums=''.join(SHA(read(contents[k]))+'  '+k+'\n' for k in sorted(contents))
    (DIST/'SHA256SUMS.txt').write_bytes(TEXT(sums))
    contents['SHA256SUMS.txt']=DIST/'SHA256SUMS.txt'
    archive(out,contents)
    print('installer',setup)

if __name__=='__main__':
    ap=argparse.ArgumentParser()
    ap.add_argument('test_install')
    ap.add_argument('destination',type=Path)
    a=ap.parse_args()
    finish(a.destination,a.test_install)
