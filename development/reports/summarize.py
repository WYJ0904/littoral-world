"""Recompute package tables from game timings and resource samples."""
from pathlib import Path as P
import os,csv,json,math
os.chdir(P(__file__).resolve().parents[2])
BASE='Littoral-World-3.0-26.4.1-Fabric'
def collect(instance,run):
    root=P(f'lab/{instance}/versions/{BASE}/observations/{run}')
    data={r['scene']:r for r in csv.DictReader((root/'perf-summary.csv').open())}
    active=json.loads((root/'activity-summary.json').read_text())
    return root,data,active
def tab(root,data,active,names):
    out=['| 测窗 | 秒 | 平均 FPS | 1% Low | 帧间隔标准差 / P95 / 最大 ms | 刻耗时均值 / P95 / 最大 ms | 超 50 ms 的刻 |',
         '|---|---:|---:|---:|---:|---:|---:|']
    def fmt(k):return f'{float(row[k]):.2f}' if row.get(k) else '—'
    for k,title in names.items():
        row=data[k]
        assert row['width']=='1920' and row['height']=='1080' and row['game_mode']=='SURVIVAL'
        assert row['profile']=='2' and row['interrupted_loops']=='0'
        out.append(f"| {title} | {fmt('seconds')} | {fmt('fps')} | {fmt('low_1pct_fps')} | {fmt('frame_ms_sd')} / {fmt('frame_ms_p95')} / {fmt('frame_ms_max')} | {fmt('tick_ms_mean')} / {fmt('tick_ms_p95')} / {fmt('tick_ms_max')} | {row['tick_over50']} / {row['ticks']} |")
    out+=['','| 测窗 | 游戏 CPU / 整机 % | 游戏 3D / 整卡 % | 进程专用显存均值 / 峰值 MiB | 整卡显存均值 / 峰值 MiB | 游戏工作集均值 / 峰值 MiB |',
        '|---|---:|---:|---:|---:|---:|']
    for k,title in names.items():
        row=data[k]
        out.append(f"| {title} | {fmt('cpu_process_pct_mean')} / {fmt('cpu_all_pct_mean')} | {fmt('gpu_process_3d_pct_mean')} / {fmt('gpu_all_pct_mean')} | {fmt('vram_process_MiB_mean')} / {fmt('vram_process_MiB_peak')} | {fmt('vram_all_MiB_mean')} / {fmt('vram_all_MiB_peak')} | {fmt('rss_MiB_mean')} / {fmt('rss_MiB_peak')} |")
    out+=['','| 测窗 | 新进入运动的格数 | 同时运动峰值 | 运动刻数 | 淹水列峰值 | 水和刚体同刻活动 |',
          '|---|---:|---:|---:|---:|---:|']
    for k,title in names.items():
        a=active[k]
        out.append(f"| {title} | {a['launch']} | {a['peakMoving']} | {(a['motion'] or {}).get('affectedTicks',0)} | {a['peakWet']} | {(a['overlap'] or {}).get('affectedTicks',0)} |")
    notes=[f"- {title}　{data[k]['warnings']}" for k,title in names.items() if data[k].get('warnings')]
    return '\n'.join(out+(['']+notes if notes else []))
if __name__=='__main__':
    for instance,run,names in [
      ('candidate2','benchmark',dict(survival='出生点静止',collapse='平台局部下落',tnt='四枚 TNT',compound='浮岛高处观察')),
      ('shoreline','release',dict(survival='出生点静止',tower='瞭望塔拆撑',tnt='四枚 TNT',nearshore='近岸复合灾害'))]:
        root,data,active=collect(instance,run)
        print(instance)
        report=tab(root,data,active,names)
        (root/'tables.md').write_text(report+'\n',encoding='utf-8')
        print(report)
