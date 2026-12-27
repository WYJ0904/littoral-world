"""Isolated installation acceptance. Copy only the local fixtures. Never modify user version folders."""
from pathlib import Path as P
from collections import OrderedDict
import hashlib,json,os,subprocess,shutil,sys,tempfile,zipfile
SRC=P(__file__).resolve().parents[1]
sys.path.insert(0,str(SRC))
import build
ID='Littoral-World-3.0-26.4.1-Fabric'
def sha(p):return hashlib.sha256(p.read_bytes()).hexdigest()
def files(root):return {p.relative_to(root).as_posix():sha(p) for p in root.rglob('*') if p.is_file()}
def call(exe,root,verb,rc=0,extra=()):
    env=dict(os.environ)
    for key in ('LW_JAVA_HOME','JAVA_HOME'):env.pop(key,None)
    p=subprocess.run([exe,verb,'--root',root,'--base',build.VER.name,*extra],env=env,capture_output=True,timeout=180)
    msg=p.stdout.decode('utf-8','replace').strip().replace('\r','').replace(str(root),'<private-host>')
    if p.returncode!=rc:raise AssertionError((verb,rc,p.returncode,msg,p.stderr[:250]))
    return msg
def run(exe,root,report,keep=True):
    assert root.resolve().is_relative_to(SRC.parent.resolve()) and not root.exists()
    assert exe.is_file()
    root=root.resolve()
    host=root/'versions'/build.VER.name
    target=root/'versions'/ID
    events=OrderedDict()
    def check(name,test,info=''):
        if not test:raise AssertionError(name)
        events[name]={'passed':True,'detail':info}
        print('PASS',name,flush=True)
    def invoke(verb,rc=0,*arg):
        return call(exe,root,verb,rc,arg)
    def cp(a,b):
        b.parent.mkdir(parents=True,exist_ok=True)
        shutil.copyfile(a,b)
    for ext in ('.json','.jar'):cp(build.VER/(build.VER.name+ext),host/(build.VER.name+ext))
    for f in build.mods().values():cp(f,host/'mods'/f.name)
    for key in ['libraries/net/fabricmc/fabric-loader/0.20.1/fabric-loader-0.20.1.jar','assets/indexes/36.json']:
        cp(build.MC/key,root/key)
    for f in ('bin/javaw.exe','release'):cp(build.JDK.parent/f,root/'runtime/java-runtime-epsilon'/f)
    for file in ['config/user.ini','options.txt','saves/Routine/sentinel.txt','PCL/Setup.ini','shaderpacks/existing.txt']:
        p=host/file;p.parent.mkdir(parents=True,exist_ok=True);p.write_text('keep me\n',encoding='utf-8')
    prior=root/'versions'/'Littoral-World-2.5-26.4.1-Fabric'/'saves'/'Personal'
    prior.mkdir(parents=True)
    (prior/'sentinel.txt').write_text("2.5 unchanged")
    original=files(host)
    before_prior=files(prior)
    check('valid_local_base','通过' in invoke('check'))
    for key in ('clientVersion','loader','java','client_jar','iris'):
        if key in ('clientVersion','loader'):
            f=host/(host.name+'.json');data=f.read_bytes()
            bad=data.replace(b'26.4.1',b'26.4.0') if key=='clientVersion' else data.replace(b'fabric-loader:0.20.1',b'fabric-loader:0.19.1')
        elif key=='java':
            f=root/'runtime/java-runtime-epsilon/release';data=f.read_bytes();bad=b'JAVA_VERSION="22.0.1"\n'
        elif key=='client_jar':
            f=host/(host.name+'.jar');data=f.read_bytes();bad=data[:100]
        else:
            f=next((host/'mods').glob('iris*.jar'));data=f.read_bytes();bad=data+b'broken'
        f.write_bytes(bad)
        try:
            msg=invoke('install',2)
            check('reject_'+key,not target.exists(),msg)
        finally:f.write_bytes(data)
    f=host/(host.name+'.json');data=f.read_bytes()
    for key in ('fixed_game_directory','auto_open','extra_jvm','inheritance','jar_override','other_library'):
        bad=json.loads(data)
        if key=='fixed_game_directory':
            opts=bad['arguments']['game']
            opts[opts.index('--gameDir')+1]=str(host)
        if key=='auto_open':bad['arguments']['game']+=['--quickPlaySingleplayer','Routine']
        if key=='extra_jvm':bad['arguments']['jvm'].append('-Dfabric.addMods=other')
        if key=='inheritance':bad['inheritsFrom']='older'
        if key=='jar_override':bad['jar']='older'
        if key=='other_library':bad['libraries'].append(dict(name="test:unsupported:1"))
        f.write_text(json.dumps(bad))
        try:check('reject_'+key,bool(invoke('install',2)) and not target.exists())
        finally:f.write_bytes(data)
    target.mkdir()
    mark=target/'foreign.txt';mark.write_text('foreign instance')
    check('protect_foreign',bool(invoke('install',2)) and bool(invoke('uninstall',2)) and files(target)=={'foreign.txt':sha(mark)})
    mark.unlink();target.rmdir()
    message=invoke('install')
    check('fresh',target.is_dir() and not list(root.glob('Littoral-Staging-*')),message)
    check('pcl_isolation','VersionArgumentIndieV2:True' in (target/'PCL/Setup.ini').read_text())
    isolation=target/'PCL/Setup.ini'
    original_iso=isolation.read_bytes()
    for i,bad in enumerate((None,b'VersionArgumentIndieV2:False\n',original_iso+b'VersionArgumentIndieV2:False\n')):
        if bad is None:isolation.unlink()
        else:isolation.write_bytes(bad)
        snapshot=files(target)
        check('reject_bad_isolation_'+str(i),bool(invoke('verify',2)) and bool(invoke('profile',2)) and files(target)==snapshot)
    isolation.write_bytes(b'Ignored:False\n VersionArgumentIndieV2 : true \n')
    check('allow_pcl_extra_preferences',bool(invoke('verify')))
    isolation.write_bytes(original_iso)
    check('no_source_save',not (target/'saves/Routine').exists() and not (target/'config/user.ini').exists())
    check('no_lab',not list((target/'saves').iterdir()) and all(not (target/k).exists() for k in ['mods/survey.jar','client.args','go','.test-sentinel']))
    check('exact_local_game',sha(target/(ID+'.jar'))==sha(host/(host.name+'.jar')))
    cfg=json.loads((target/(ID+'.json')).read_text('utf-8'))
    base=json.loads((host/(host.name+'.json')).read_text('utf-8-sig'));base['id']=ID
    check('launch_metadata',base==cfg)
    with zipfile.ZipFile(next((target/'mods').glob('Littoral-World-3.0.0.jar'))) as a,zipfile.ZipFile(next(build.OUTPUT.glob('Littoral-World-3.0.0.jar'))) as b:
        check('terra_assembled_locally',set(a.namelist())==set(b.namelist()) and all(a.read(n)==b.read(n) or n.endswith('.json') and json.loads(a.read(n))==json.loads(b.read(n)) for n in b.namelist()))
    installed=files(target)
    check('repeat_does_not_merge',bool(invoke('install',2)) and files(target)==installed)
    own=target/'mods/Littoral-World-3.0.0.jar';data=own.read_bytes();own.write_bytes(data+b'changed')
    check('reject_changed_binary',bool(invoke('verify',2)) and bool(invoke('profile',2,'--profile','high')) and own.read_bytes()==data+b'changed')
    own.write_bytes(data)
    checks=target/'.lw-files.json';reference=checks.read_bytes()
    altered=json.loads(reference)
    stem='mods/'+own.name
    with zipfile.ZipFile(own) as zin:
        with zipfile.ZipFile(own.with_suffix('.temp'),'w',zipfile.ZIP_DEFLATED) as zout:
            for info in zin.infolist():
                item=zin.read(info)
                if info.filename=='fabric.mod.json':item+=b' '
                zout.writestr(info,item)
    own.with_suffix('.temp').replace(own)
    altered[stem]=sha(own)
    checks.write_text(json.dumps(altered))
    check('reject_modified_core_and_list',bool(invoke('verify',2)))
    own.write_bytes(data)
    del altered[stem];checks.write_text(json.dumps(altered))
    check('reject_incomplete_list',bool(invoke('verify',2)))
    checks.write_bytes(reference)
    extra=target/'mods/extra.jar';extra.write_bytes(b'conflict')
    check('reject_extra_mod',bool(invoke('verify',2)) and extra.read_bytes()==b'conflict');extra.unlink()
    options=target/'options.txt';text=options.read_text(encoding='utf-8')
    text=text.replace('simulationDistance:5','simulationDistance:7').replace('128x.zip"]','128x.zip","file/place-after.zip"]')
    options.write_text(text+'mouseSensitivity:0.47\nfov:-0.1\n',encoding='utf-8')
    cfg=target/'config/littoral-world.properties'
    current=cfg.read_text()
    check('safe_default', 'hazard=2' in current and 'maxBodies=192' in current and 'allowDamage' not in current)
    cfg.write_text(current.replace("physics=2","physics=1").replace("radius=48","radius=32").replace("maxBodies=192","maxBodies=112").replace("fluids=2","fluids=3").replace("hazard=2","hazard=3").replace("strength=75","strength=90"))
    (target/'saves/QA-keep').mkdir()
    (target/'saves/QA-keep/sentinel').write_bytes(b'expected local data')
    old=files(target/'saves')
    before=files(target)
    check('invalid_profile_no_write',bool(invoke('profile',2,'--profile','invalid')) and files(target)==before)
    for i in ('performance','high','balanced'):
        response=invoke('profile',0,'--profile',i)
        settings=options.read_text('utf-8')
        order=json.loads(next(row[14:] for row in settings.splitlines() if row.startswith("resourcePacks:")))
        check('unchanged_order_'+i,order[-1]=='file/place-after.zip' and order[-2].startswith('file/Surface-') and 'simulationDistance:7' in settings)
        check('apply_'+i,('mouseSensitivity:0.47' in settings and 'fov:-0.1' in settings and
              all(v in cfg.read_text().splitlines() for v in ('physics=1','radius=32','maxBodies=112','fluids=3','hazard=3','strength=90','profile='+str(('performance','balanced','high').index(i)+1))) and
              ('Surface-2.5-'+('64' if i=='performance' else '128')+'x.zip') in settings and
              'renderDistance:'+{'performance':'9','balanced':'12','high':'15'}[i] in settings),response)
    check('backups',len(list((target/'.lw-backups').glob('*/options.txt')))==3)
    check('unchanged_world_after_switch',files(target/'saves')==old)
    check('verify_after_switch',bool(invoke('verify')))
    before=files(target)
    msg=invoke('uninstall')
    saved=next((root/'LittoralWorld-Backups').glob(ID+'-*'))
    check('safe_uninstall',not target.exists() and files(saved)==before,msg)
    check('base_unchanged',original==files(host) and files(prior)==before_prior)
    if keep:
        invoke('install')
        check('clean_reinstall',not files(target/'saves') and files(saved)==before and before_prior==files(prior))
        affected=target/'mods'
        preserved=target/'mods-preserved-for-qa'
        assert affected.resolve().parent==target.resolve() and preserved.resolve().parent==target.resolve()
        affected.rename(preserved)
        incomplete=files(target)
        check('missing_mods_rejected',bool(invoke('verify',2)))
        invoke('uninstall')
        later=next(q for q in (root/'LittoralWorld-Backups').glob(ID+'-*') if q!=saved)
        check('missing_mods_safe_backup',not target.exists() and files(later)==incomplete and files(saved)==before)
        invoke('install')
        check('verified_after_recovery',bool(invoke('verify')) and original==files(host) and before_prior==files(prior))
        (root/'.qa-install').write_text('disposable installer validation only')
    report.write_text(json.dumps(dict(setup_sha256=sha(exe),steps=events),indent=2,ensure_ascii=False),encoding='utf-8')
if __name__=='__main__':run(*map(P,sys.argv[1:4]))

