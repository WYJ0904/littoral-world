"""Private local integration runner. One isolated single-player client, no user saves."""
from src.build import *
import argparse,uuid,re,time
P=Path
BASE=SRC.parent
os.chdir(BASE)
p=argparse.ArgumentParser()
p.add_argument("instance")
p.add_argument("tag")
p.add_argument("save")
p.add_argument("--plan")
p.add_argument("--api",choices=['opengl','vulkan'],default='opengl')
p.add_argument("--view",type=int,default=9)
p.add_argument("--width",type=int,default=1280)
p.add_argument("--height",type=int,default=720)
p.add_argument("--fps",type=int,default=48)
p.add_argument("--preset",type=int,default=2)
p.add_argument("--staged",action='store_true')
p.add_argument("--replay",action='store_true')
p.add_argument("--record",action='store_true')
p.add_argument("--limit",type=int,default=300)
p.add_argument("--no-shader",action='store_true')
p.add_argument("--surface",choices=['64','128','none'],default='128')
p.add_argument("--parallax",type=int,default=0)
p.add_argument("--mcname",choices=["LW30QA"],default="LW30QA")
p.add_argument("--xmx",default="4608m")
args=p.parse_args()
host=BASE/'lab'/args.instance
game=host/'versions'/'Littoral-World-3.0-26.4.1-Fabric' if args.staged else host
assert re.fullmatch('[a-zA-Z0-9_-]{1,70}',args.instance) and 60<=args.limit<=1200
assert game.resolve()==game and (not args.staged or game.is_dir())
if args.staged:
    assert (host/'.qa-install').is_file() and (game/'.lw-owner.json').is_file()
    assert json.loads((game/'.lw-owner.json').read_text())['schema']=='lw30'
    for k in ('saves','observations'):assert not (game/k).exists() or not list((game/k).iterdir())
    assert args.width==1920 and args.height==1080 and args.view==12 and args.preset==2
if game.exists() and not args.staged and not (game/'.test-sentinel').is_file(): raise SystemExit('unrecognised folder')
if any(d.is_symlink() or getattr(d,'is_junction',lambda:False)() for d in [BASE/'lab',game,game/'saves',game/'mods',game/'config',game/'observations']):raise SystemExit('test links prohibited')
for key in (args.save,args.tag):assert re.fullmatch('[a-zA-Z0-9_-]+',key)
def existing_clients():
    cmd=r"""@(Get-CimInstance Win32_Process -Filter "Name='java.exe' OR Name='javaw.exe'" | Where-Object { $_.CommandLine -match 'KnotClient|client.args|run.args|net\.minecraft\.client|--gameDir' -or ($_.CommandLine -match '\.minecraft[/\\].*versions' -and $_.CommandLine -notmatch '[/\\]work[/\\]V3[/\\]development[/\\]') } | ForEach-Object ProcessId) -join ','"""
    return subprocess.check_output(['pwsh','-NoProfile','-Command',cmd],text=True).strip()
other=existing_clients()
if other:raise SystemExit('Other Minecraft client present: '+other)
folder=game/'observations'/args.tag
folder.mkdir(parents=True)
for sub in ['config','mods','resourcepacks','shaderpacks','saves']:(game/sub).mkdir(exist_ok=True)
(game/'.test-sentinel').write_text('disposable QA')
version='3.0'
world=f'Littoral-World-{version}.0.jar'
shader=f'Littoral-World-{version}.zip'
origin=OUTPUT
if not args.staged:
    for f in [*mods().values(),origin/world]:shutil.copyfile(f,game/'mods'/f.name)
    shutil.copyfile(origin/shader,game/'shaderpacks'/shader)
    for res in (64,128):
        f=SRC/'Surface/build'/f'Surface-2.5-{res}x.zip'
        shutil.copyfile(f,game/'resourcepacks'/f.name)
    if not (game/'options.txt').exists():
        packs=['vanilla']
        if args.surface!='none':
            packs.append('file/'+'Surface-2.5-'+args.surface+'x.zip')
        settings=dict(version=5141,enableVsync='false',fullscreen='false',pauseOnLostFocus='false',maxFps=args.fps,renderDistance=args.view,simulationDistance=5,resourcePacks=json.dumps(packs),incompatibleResourcePacks='[]',fov=0.0,soundCategory_master=0.0,soundCategory_music=0.0,soundCategory_record=0.0,tutorialStep='none',onboardAccessibility='false',joinedFirstServer='true',skipMultiplayerWarning='true',realmsNotifications='false',graphicsPreset='"custom"',preferredGraphicsBackend=json.dumps(args.api),mipmapLevels=4,lang='zh_cn',bobView='false',guiScale=3)
        (game/'options.txt').write_text(''.join(f'{k}:{v}\n' for k,v in settings.items()))
        (game/'config/iris.properties').write_text('enableShaders='+str(not args.no_shader).lower()+'\ndisableUpdateMessage=true\nshaderPack='+shader+'\nmaxShadowRenderDistance=32\n')
        prof=['','LOW','MEDIUM','HIGH'][args.preset]
        opts=next(r.split('=',1)[1] for r in (SRC/'Littoral/shaders/shaders.properties').read_text().splitlines() if r.startswith('profile.'+prof+'=')).replace(' ','\n')
        (game/'shaderpacks'/(shader+'.txt')).write_text(opts+'\nSURFACE_PARALLAX='+str(args.parallax)+'\n')
        (game/'config/littoral-world.properties').write_text('profile='+str(args.preset)+'\nresolution='+args.surface+'\nchance=0\n')
else:
    # Keep installed graphics. Only this empty sandbox skips onboarding and suppresses sound.
    f=game/'options.txt'
    with f.open('a',encoding='utf-8') as test:
        test.write('pauseOnLostFocus:false\nsoundCategory_master:0.0\nsoundCategory_music:0.0\nsoundCategory_record:0.0\ntutorialStep:none\nonboardAccessibility:false\njoinedFirstServer:true\nskipMultiplayerWarning:true\nrealmsNotifications:false\nguiScale:3\n')
    f=game/'config/littoral-world.properties'
    f.write_text(f.read_text().replace('chance=15','chance=0'))
    with (game/'config/iris.properties').open('a',encoding='utf-8') as test:test.write('disableUpdateMessage=true\n')
(folder/'options-start.txt').write_bytes((game/'options.txt').read_bytes())
(folder/'setup.json').write_text(json.dumps(dict(**vars(args),sha256={f.name:hashlib.sha256(f.read_bytes()).hexdigest() for ext in ('mods/*.jar','resourcepacks/*.zip','shaderpacks/*.zip') for f in game.glob(ext)}),indent=2))
if (game/'go').exists(): (game/'go').rename(folder/'previous-commands')
if args.plan:shutil.copyfile(args.plan,game/'go')
libraries=dependencies()
if args.staged and (game/(game.name+'.jar')).is_file():libraries[0]=game/(game.name+'.jar')
cp=os.pathsep.join(map(str,libraries))
write_args(game/'client.args',['-Xms768m','-Xmx'+args.xmx,'-XX:+UseG1GC','-XX:ActiveProcessorCount=9','--enable-native-access=ALL-UNNAMED','-Dfile.encoding=UTF-8','-Djava.net.preferIPv4Stack=true','-Dlw.replay='+str(args.replay and not args.record).lower(),'-Dlw.private='+str(BASE/'lab'),'-Dlw.guardSeconds='+str(args.limit),'-Dlw.tag='+args.tag,'-Dlw.save='+args.save,'-Dfabric.addMods='+str(OUTPUT/'survey.jar'),'-cp',cp,'net.fabricmc.loader.impl.launch.knot.KnotClient','--version','26.4.1','--gameDir',game,'--assetsDir',MC/'assets','--assetIndex',META['assetIndex']['id'],'--username',args.mcname,'--uuid',uuid.uuid5(uuid.NAMESPACE_URL,'lw-3-qa:'+args.mcname).hex,'--accessToken','0','--userType','legacy','--width',args.width,'--height',args.height])
with open(folder/'client.log','wb') as log:
    meta=game/'client.args'
    options=meta.read_text('utf-8')
    meta.write_text('"-Dlw.smoke=true"\n"-Dlw.disposable=true"\n'+options,encoding='utf-8')
    client=subprocess.Popen([JDK/'java.exe','@client.args'],cwd=game,stdout=log,stderr=subprocess.STDOUT,creationflags=subprocess.CREATE_NO_WINDOW)
    (game/'client.pid').write_text(str(client.pid))
    print('private client',client.pid,args.instance,args.tag,flush=True)
    monitor=None
    if args.record:
        monitor=subprocess.Popen([sys.executable,'-B',BASE/'development/perf/monitor.py',str(client.pid),folder],creationflags=subprocess.CREATE_NO_WINDOW)
    status=client.wait()
    if monitor is not None:
        print('monitor exit',monitor.wait(),flush=True)
    print('exit',status,flush=True)
    (folder/'exit.txt').write_text(str(status))
    sys.exit(int(status!=0))
