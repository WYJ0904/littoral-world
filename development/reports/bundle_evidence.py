"""Select labelled observations. The source log and full worlds stay in private lab directories."""
import re, json, hashlib, shutil, csv, os
from pathlib import Path as P
W=P(__file__).resolve().parents[2]
os.chdir(W)
id3='Littoral-World-3.0-26.4.1-Fabric'
OUT=P('evidence')
OUT.mkdir(exist_ok=True)
def sha(p):return hashlib.sha256(p.read_bytes()).hexdigest()
def write(name,text):
    f=OUT/name
    f.parent.mkdir(exist_ok=True,parents=True)
    f.write_text(text,encoding='utf-8',newline='\n')
def copy(name,src):
    f=OUT/name
    f.parent.mkdir(exist_ok=True,parents=True)
    shutil.copyfile(src,f)

cases={
   'A':'Stream30/observations/run01',
   'B':'StreamB/observations/livecheck',
   'C':'StreamC/observations/tide',
   'D':'StreamD/observations/delta',
   'E':'StreamE/observations/events',
   'F':'StreamF/observations/drift',
   'G':'StreamG/observations/vessel',
   'H':'StreamH/observations/underpass',
   'I':'StreamI/observations/immersion',
   'J':'StreamJ/observations/crosssea',
   'K':'StreamJ/observations/crest',
   'P1':f'candidate2/versions/{id3}/observations/benchmark',
   'P2':f'shoreline/versions/{id3}/observations/release',
}
signatures={}
for case,relative in cases.items():
    path=P('lab')/relative
    assert (path/'exit.txt').read_text().strip()=='0',path
    meta=json.loads((path/'setup.json').read_bytes())
    signatures[case]={'label':meta['tag'],'private_world':meta['save'],'width':meta['width'],'height':meta['height'],
        'game_exit':0,'log_sha256':sha(path/'client.log'),'inputs_sha256':meta['sha256']}
    lines=[]
    for row in (path/'client.log').read_text('utf-8',errors='replace').splitlines():
        if any(pat in row for pat in ('[RigidQA]','[TransitQA]','[HydroQA]','[RollQA]','[LW-PERF]','Applied settings Config','Manual trigger #','Natural trigger #',
                                      'Safe drain age=','compound ended age=','flood ended age=','Using shaderpack:','Profile:LOW','Profile:MEDIUM','Profile:HIGH','moved wrongly','Could not save settings','LW30QA淹死了')):
            if re.search(r'\bPULSE stage=|\[RigidQA\] \w+ t=\d+ created=0',row):continue
        elif '[LW3QA]' in row and re.search(r'\b(WORLD|FRESH_RANDOM|NEW_UI|JOIN|PRESS|SURVEY_DONE|VISIT|BOAT_TEST|BOAT_STATUS|RIDER|CARGO|ACTUAL_COAST|WAVE_TEST|JET_TEST|BRIGADIER|STORM_AUDIT|BAND|CFG Config|AFTER|read-only fixture|SWIM_INPUT|SWIM_ENTRY|RENDER|SAVE_AND_LEAVE|REOPEN|EXIT|SERVER_TEST_FAIL|LAB_FAIL|TIME_LIMIT|CHECK_IMAGE|QA HIGH|QA WATER|released fixture)\b',row):pass
        else:continue
        if 'Users\\' in row or 'accessToken' in row:continue
        lines.append(row)
    write(case+'/events.txt','\n'.join(lines)+'\n')
    if case in ('P1','P2'):
        for file in path.iterdir():
            if file.name in ['sensors.csv','hardware.json','perf-report.md','audit.txt','tables.md'] or file.name.startswith(('activity-','perf-')):copy(case+'/'+file.name,file)
        continue
    for f in ['boat-client.csv','boat-server.csv','weather-cells-surge.csv','step-cross.csv','poses-cross.csv']:
        if (path/f).is_file():copy(case+'/'+f,path/f)
    for hydro in path.glob('hydro-*'):
        for f in hydro.iterdir():
            if f.name in ['frames.csv','outcomes.csv','final.csv','events.csv'] or f.name.startswith('recheck-'):copy(case+'/'+hydro.name+'/'+f.name,f)
    if case=='I':
        f=path/'hydro-safety/entities.csv'
        subset=[line for line in f.read_text(encoding='utf-8').splitlines() if line.startswith('tick,') or ',player,' in line]
        write('I/hydro-safety/player.csv','\n'.join(subset)+'\n')
    if case=='D':
        f=path/'hydro-breach/gauges.csv'
        subset=[line for line in f.read_text(encoding='utf-8').splitlines() if line.startswith('tick,') or any(','+v+',' in line for v in ['up','gap','down','left','right','tail'])]
        write('D/hydro-breach/barrier.csv','\n'.join(subset)+'\n')
for f in [P('development/rigidqa/river-output.txt'),P('development/hydroqa/reports/delta.md')]:
    if f.exists():copy(('E/' if f.name=='river-output.txt' else 'D/')+f.name,f)
for f in P('development/hydroqa/reports').glob('delta-*'):
    if f.suffix in ('.csv','.json'):copy('D/'+f.name,f)
for f in [P('development/shoreline.json'),P('development/shoreline-source.json'),P('development/candidate2-source.json')]:
    copy('build/'+f.name,f)
write('inputs.json',json.dumps(signatures,indent=2,ensure_ascii=False)+'\n')
write('README.md',"""# 核对方法

A 到 K 记录功能验证，P1 与 P2 记录两轮安装版采样。各目录的 events.txt 为从独立测试日志按标签选取的原行，原始文件哈希和构建输入见 inputs.json。完整客户端日志、个人文件、测试世界和第三方组件均不分发。各轮版本及失败解释以主包的《测试与性能》为准。

- A 为初期单柱、双撑、超载、单 TNT、苦力怕和平台，并记录河道溢流。角色溺亡导致这个旧构建的事件中断，其空白重载表没有验证价值。
- B 在运动第 2 刻保存，重开核对状态。额外的四 TNT 施工曾因射线被邻格挡住中止。
- C 为首个完整海岸风暴潮与正常重进。
- D 为堤坝与驾驶验证，坝面记录可与前后水深及法向流速对照。驾驶旧版本曾有短暂位置纠偏。
- E 包括跨区块悬臂、七格沙、四枚 TNT、自然天气、原版和自定义命令。原检查的失败行保留，river-output.txt 为退出后检查超出原观测框的两件物品的复算。
- F 使用全维度已加载物品账目、四 TNT 和木材真实转交。海岸脉冲、物质去向、最终损伤及逐点重进检查分表记录。
- G 验证画质切换、锁文件时撤销权限、动态船身和两种航行环境。写入设置失败是专门的故障注入。
- H 使用 P1 正常退出后的随机世界副本复查高空浮岛的水床，另验 89 格瞭望塔与危险横浪。它不是新随机种子。
- I 验证了纯临时洪水层中的冲刺游泳与空气值。玩家所在行可查 hydro-safety/player.csv。\n- J 的短时原版雷雨在采样前已退去，未发现符合条件的高浪位置，未生成箱船。K 在同一私有测试世界中以明确的秒单位复查。\n- P1 使用初次性能候选。平台只局部失稳，复合灾害从高空取样，未触发周边刚体。
- P2 由最终安装器生成，塔体失撑、连锁炸药与近岸复合灾害各有自己的时窗。

每个 perf-场景.csv 记录成功提交时间、客户端循环和集成服务器刻的纳秒时刻，配套 JSON 记录运行参数及单调时钟锚点。activity 文件中的 rigidObjects 是运动方块成员数，一个组件可由多格组成。额外系统计数器集中在 sensors.csv。测试模组、观测点和汇总程序可在 Source.zip 查看。完整游戏世界的内容、轨迹和性能会随种子与机器状态而变化。
""")
print('selected',len(cases),'runs',sum(1 for f in OUT.rglob('*') if f.is_file()),'files')
