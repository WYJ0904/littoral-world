from src.build import *
def runtime():
    d=SRC.parent/'development'/'cp'
    d.mkdir(exist_ok=True,parents=True)
    m=mods()
    libs=[*dependencies(),*m.values()]
    with zipfile.ZipFile(m['fabric-api']) as z:
        for key in z.namelist():
            if key.startswith('META-INF/jars/') and key.endswith('.jar'):
                f=d/Path(key).name
                if not f.exists():f.write_bytes(z.read(key))
                libs.append(f)
    cp=os.pathsep.join(map(str,libs))
    (d/'cp.txt').write_text(cp,encoding='utf-8')
    write_args(d/'compile.args',['-proc:none','--release','25','-encoding','UTF-8','-cp',cp])
    with zipfile.ZipFile(GAME) as z:
        settings=json.loads(z.read('data/minecraft/worldgen/noise_settings/overworld.json'))
        for k in ['continents','erosion','temperature','vegetation','final_density']:
            print(k,repr(settings['noise_router'].get(k))[:300])
        print([k for k in z.namelist() if k.startswith('data/minecraft/worldgen/density_function/overworld/') and k.split('/')[-1] in ['temperature.json','vegetation.json','continents.json','erosion.json']])
        print('world presets',[k for k in z.namelist() if 'worldgen/world_preset/' in k])
if __name__=='__main__':runtime()
