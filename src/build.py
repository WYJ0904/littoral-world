"""Offline Minecraft Java 26.4.1 build. All dependencies come from a local licensed instance."""
from pathlib import Path
import json, os, shutil, subprocess, sys, tempfile, zipfile, hashlib
SRC=Path(__file__).resolve().parent
OUTPUT=SRC/'build'
MC=Path(os.environ.get('MC_HOME',Path(os.environ['APPDATA'])/'.minecraft'))
PRIVATE=SRC.parent/'env'/'versions'/'26.4.1-Fabric 0.20.1'
VER=Path(os.environ.get('MC_INSTANCE',PRIVATE if PRIVATE.is_dir() else MC/'versions'/'26.4.1-Fabric 0.20.1'))
JDK=Path(os.environ.get('MC_JDK',MC/'runtime'/'java-runtime-epsilon'))/'bin'
GAME=VER/(VER.name+'.jar')
META=json.loads((VER/(VER.name+'.json')).read_text('utf-8-sig'))
def dependencies():
    jars=[GAME]
    for lib in META['libraries']:
        parts=lib['name'].split(':')
        if len(parts)>3 and parts[3]!='natives-windows': continue
        if parts[1]=='java-objc-bridge':continue
        group,name,v=parts[:3]
        binary=MC/'libraries'/group.replace('.','/')/name/v/('-'.join(parts[1:])+'.jar')
        if not binary.is_file(): raise FileNotFoundError(binary)
        jars.append(binary)
    return jars
def mods():
    versions={'fabric-api':'0.170.0+26.4.1','iris':'1.12.5+mc26.4.1','sodium':'0.9.4+mc26.4'}
    out={}
    for f in sorted((VER/'mods').glob('*.jar')):
        with zipfile.ZipFile(f) as z:
            if 'fabric.mod.json' not in z.namelist():continue
            m=json.loads(z.read('fabric.mod.json'))
            name=m['id']
            if name in versions:
                if name in out or versions[name]!=m['version']:raise ValueError(f)
                out[name]=f
    if out.keys()!=versions.keys():raise ValueError(versions.keys()-out.keys())
    return out
def write_args(path,args):
    path.write_text('\n'.join('"'+str(x).replace('\\','/')+'"' for x in args),encoding='utf-8')
def archive(path,trees):
    path.parent.mkdir(parents=True,exist_ok=True)
    files={}
    for tree in trees:
        for f in tree.rglob('*'):
            if f.is_file():
                name=f.relative_to(tree).as_posix()
                if name in files: raise ValueError(name)
                files[name]=f
    with zipfile.ZipFile(path,'w',zipfile.ZIP_DEFLATED,compresslevel=8) as z:
        for name,f in sorted(files.items()):
            z.writestr(zipfile.ZipInfo(name),f.read_bytes(),compress_type=zipfile.ZIP_DEFLATED,compresslevel=8)
    print(hashlib.sha256(path.read_bytes()).hexdigest(),path.name,flush=True)
def generate_worldgen(tree):
    """Keep the base router, worldgen dimensions and climate references local to the licensed installation."""
    with zipfile.ZipFile(GAME) as z:
        assert json.loads(z.read('version.json'))['id']=='26.4.1'
        preset=json.loads(z.read('data/minecraft/worldgen/world_preset/normal.json'))
        settings=json.loads(z.read('data/minecraft/worldgen/noise_settings/overworld.json'))
    for name in ('real','wonder'):
        preset['dimensions']['minecraft:overworld']['generator']['settings']='terra_relief:'+name
        link={k:settings['noise_router'][k] for k in ('continents','erosion','temperature','vegetation')}
        settings['noise_router']['final_density']={'type':'terra_relief:relief','base':'minecraft:overworld/final_density','wonder':name=='wonder',**link}
        for f,value in (('noise_settings',settings),('world_preset',preset)):
            dest=tree/'data/terra_relief/worldgen'/f/(name+'.json')
            dest.parent.mkdir(exist_ok=True,parents=True)
            dest.write_text(json.dumps(value,separators=(',',':')),encoding='utf-8')
def compile_module(folder,jar,extra=()):
    OUTPUT.mkdir(exist_ok=True)
    root=SRC/folder
    with tempfile.TemporaryDirectory(dir=OUTPUT) as scratch:
        tmp=Path(scratch)
        cp=dependencies()+list(extra)+[mods()['sodium']]
        with zipfile.ZipFile(mods()['fabric-api']) as z:
            for item in z.namelist():
                if item.startswith('META-INF/jars/') and item.endswith('.jar'):
                    f=tmp/Path(item).name
                    f.write_bytes(z.read(item))
                    cp.append(f)
        dest=tmp/'classes'
        dest.mkdir()
        args=['--release','25','-proc:none','-encoding','UTF-8','-d',dest,'-cp',os.pathsep.join(map(str,cp)),*sorted((root/'src').rglob('*.java'))]
        write_args(tmp/'javac.args',args)
        subprocess.run([JDK/'javac.exe','-J-Duser.language=en','-J-Dfile.encoding=UTF-8','@'+str(tmp/'javac.args')],check=True)
        if folder=='World':
            archive(OUTPUT/'world-core.bin',[dest,root/'resources'])
            generate_worldgen(dest)
        archive(OUTPUT/jar,[dest,root/'resources'])
if __name__=='__main__':
    if 'world' in sys.argv or len(sys.argv)==1:
        compile_module('World','Littoral-World-3.0.0.jar',[mods()['iris']])
    if 'shader' in sys.argv or len(sys.argv)==1:
        archive(OUTPUT/'Littoral-World-3.0.zip',[SRC/'Littoral'])
    if 'qa' in sys.argv:
        compile_module('QA','survey.jar',[OUTPUT/'Littoral-World-3.0.0.jar',mods()['iris']])

