"""Small installer check in an isolated staging root. No game or launcher is started."""
from src.build import *
import sys
ROOT=SRC.parent
os.chdir(ROOT)
base=ROOT/'lab'/'installcheck'
name='Littoral-World-3.0-26.4.1-Fabric'
target=base/'versions'/name
ref=base/'versions'/VER.name
exe=ROOT/'dist'/'Littoral-World-3.0-Setup.exe'
def cp(source,dest):
    dest.parent.mkdir(parents=True,exist_ok=True)
    shutil.copyfile(source,dest)
def run(*args,rc=0):
    proc=subprocess.run([exe,*args,'--root',base,'--base',VER.name],capture_output=True,timeout=90)
    txt=proc.stdout.decode('utf-8').strip().replace('\r','').replace(str(base),'isolated-root')
    print(args,proc.returncode,txt,flush=True)
    assert proc.returncode==rc
def verify():
    assert (target/'PCL/Setup.ini').read_text().strip()=='VersionArgumentIndieV2:True'
    assert not list((target/'saves').iterdir())
    with zipfile.ZipFile(target/'mods/Littoral-World-3.0.0.jar') as a,zipfile.ZipFile(OUTPUT/'Littoral-World-3.0.0.jar') as b:
        assert set(a.namelist())==set(b.namelist())
        for key in a.namelist():
            assert a.read(key)==b.read(key) or key.endswith('.json') and json.loads(a.read(key))==json.loads(b.read(key)),key
        print('Game JAR entries verified',len(a.namelist()))
    assert (target/'config/littoral-world.properties').read_text().splitlines().count('profile=2')==1
    assert (target/'config/iris.properties').read_text().find('shaderPack=Littoral-World-3.0.zip')>=0
    assert sorted(f.name for f in (target/'mods').glob('*.jar'))==['Littoral-World-3.0.0.jar','fabric-api.jar','iris.jar','sodium.jar']
    assert (target/'options.txt').read_text().find('file/Surface-2.5-128x.zip')>=0
if __name__=='__main__':
    assert base.resolve()==base and not base.exists()
    for ext in ('.jar','.json'):cp(VER/(VER.name+ext),ref/(VER.name+ext))
    for f in mods().values():cp(f,ref/'mods'/f.name)
    for key in ['libraries/net/fabricmc/fabric-loader/0.20.1/fabric-loader-0.20.1.jar','assets/indexes/36.json']:cp(MC/key,base/key)
    for key in ('bin/javaw.exe','release'):cp(JDK.parent/key,base/'runtime/java-runtime-epsilon'/key)
    run('install');verify()
    run('install',rc=2)
    run('profile','--profile','performance')
    assert 'maxBodies=192' in (target/'config/littoral-world.properties').read_text()
    assert 'Surface-2.5-64x' in (target/'options.txt').read_text()
    run('profile','--profile','high')
    assert 'Surface-2.5-128x' in (target/'options.txt').read_text()
    run('profile','--profile','balanced')
    run('verify');verify()
    print('OK',hashlib.sha256(exe.read_bytes()).hexdigest())
