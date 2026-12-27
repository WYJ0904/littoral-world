"""Construct a redistributable, self-contained offline setup EXE. Windows .NET Framework 4.8."""
from pathlib import Path as P
import os,sys,hashlib,json,zipfile,subprocess
HERE=P(__file__).resolve().parent
SRC=HERE.parent
BIN=SRC/'build'
APP='Littoral-World-3.0-Setup.exe'
SHA=lambda b:hashlib.sha256(b).hexdigest()
NAMES=['performance','balanced','high']
def profile(i,balanced):
    key=NAMES[i];shader=['LOW','MEDIUM','HIGH'][i]
    view=[9,12,15][i];sim=5;res=[64,balanced,128][i]
    rows=(SRC/'Littoral/shaders/shaders.properties').read_text().splitlines()
    spec=dict(x.split('=') for x in next(r for r in rows if r.startswith('profile.'+shader+'=')).split('=',1)[1].split())
    return {
        'options.txt':{'renderDistance':str(view),'simulationDistance':str(sim),'particles':'1' if i==0 else '0',
                       'mipmapLevels':'4','resourcePacks':json.dumps(['vanilla',f'file/Surface-2.5-{res}x.zip'],separators=(',',':'))},
        'config/iris.properties':dict(enableShaders='true',shaderPack='Littoral-World-3.0.zip',maxShadowRenderDistance='32'),
        'shaderpacks/Littoral-World-3.0.zip.txt':spec,
        'config/littoral-world.properties':dict(profile=str(i+1),hazard='2',physics='2',radius='48',
            maxBodies='192',chance='15',strength='75',resolution=str(res),shader=str(i+1),fluids='2',weather=str(i+1),difficulty='2',severity='65'),
        'config/littoral-flow.properties':dict(radius='40',maxUpdatesPerTick='240',maxActiveCells='1536',maxQueuedCells='768',maxWakesPerTick='96',maxContactsPerTick='512',maxBoatSamplesPerTick='96',idleTicks='120'),
        'config/littoral-physics.properties':dict(eventRadius='12',maxChainDistance='24',maxScanPerEvent='8192',maxBodiesPerEvent='96',
            maxScanPerTick='2048',maxBodiesPerTick='24',maxQueuedEvents='12',maxBlastsPerTick='2')
    }
def package(output,balanced=128):
    output.mkdir(exist_ok=True,parents=True)
    assets=SRC/'Surface'/'build'
    contents={
        'root/shaderpacks/Littoral-World-3.0.zip':(BIN/'Littoral-World-3.0.zip').read_bytes(),
        'world-core.bin':(BIN/'world-core.bin').read_bytes()
    }
    for i,k in enumerate(NAMES):
        contents['profiles/'+k+'.json']=json.dumps(profile(i,balanced),ensure_ascii=False,indent=2).encode()
    for res in [64,128]:
        name=f'Surface-2.5-{res}x.zip'
        contents['root/resourcepacks/'+name]=(assets/name).read_bytes()
    payload=BIN/'payload.zip'
    sums={k:SHA(data) for k,data in sorted(contents.items())}
    contents['manifest.json']=json.dumps(sums,sort_keys=True,ensure_ascii=False,indent=2).encode()
    with zipfile.ZipFile(payload,'w') as z:
        for name,data in sorted(contents.items()):
            z.writestr(zipfile.ZipInfo(name),data,compress_type=zipfile.ZIP_DEFLATED,compresslevel=6)
    csc=P(os.environ['WINDIR'])/'Microsoft.NET/Framework64/v4.0.30319/csc.exe'
    exe=output/APP
    subprocess.run([str(csc),'/nologo','/optimize+','/codepage:65001','/target:winexe','/platform:x64','/win32manifest:'+str(HERE/'app.manifest'),
                    '/r:System.Web.Extensions.dll','/r:System.Windows.Forms.dll','/r:System.IO.Compression.dll','/r:System.IO.Compression.FileSystem.dll',
                    '/r:System.Drawing.dll','/r:System.Management.dll','/out:'+str(exe),'/resource:'+str(payload)+',Littoral.zip',
                    *map(str,sorted(HERE.glob('*.cs')))],check=True)
    h=SHA(exe.read_bytes())
    for f,args in [('Install.cmd','install --notify'),('Manage.cmd',''),('Uninstall.cmd','uninstall --notify')]:
        lines=['@echo off','setlocal','pushd "%~dp0" || exit /b 2',
               f'"%SystemRoot%\\System32\\WindowsPowerShell\\v1.0\\powershell.exe" -NoLogo -NonInteractive -NoProfile -Command "if ((Get-FileHash -Algorithm SHA256 -LiteralPath \'{APP}\' -ErrorAction Stop).Hash -ne \'{h}\') {{exit 1}}"',
               'if errorlevel 1 (echo SHA256 verification failed. Please extract the complete installer. & pause & popd & exit /b 3)',
               *(['"%SystemRoot%\\System32\\choice.exe" /C YN /M "Move this instance and its saves to a reversible local backup?"','if not "%errorlevel%"=="1" (popd & exit /b 1)'] if f=='Uninstall.cmd' else []),
               f'start "" /wait "%~dp0{APP}" {args}','set "result=%errorlevel%"','popd','exit /b %result%']
        (output/f).write_bytes(('\r\n'.join(lines)+'\r\n').encode('ascii'))
    print(h,exe,len(sums),'files',exe.stat().st_size)
if __name__=='__main__':
    package(P(sys.argv[1]).resolve())

