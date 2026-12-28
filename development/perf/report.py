"""Offline report for isolated QA windows. Standard-library Python 3.10+ on any OS."""
import argparse
import csv
import json
import math
from pathlib import Path
import re
from statistics import fmean, pstdev

NS = 1_000_000_000
MILLI = 1_000_000
SENSORS = ("rss_MiB", "private_commit_MiB", "ram_all_MiB", "vram_process_MiB", "vram_all_MiB",
           "gpu_process_3d_pct", "gpu_all_pct", "cpu_process_pct", "cpu_all_pct", "temp_C",
           "power_W", "read_ms")


def read_json(path):
    return json.loads(path.read_text("utf-8-sig"))


def read_csv(path):
    with path.open("r", encoding="utf-8-sig", newline="") as file:
        yield from csv.DictReader(file)


def times(values, prefix):
    """Measured durations in nanoseconds, nearest-rank percentiles and strict >50ms."""
    ms = sorted(v / MILLI for v in values)
    metrics = {
        "mean": fmean(ms) if ms else None, "sd": pstdev(ms) if ms else None,
        "p95": ms[math.ceil(len(ms) * .95) - 1] if ms else None,
        "p99": ms[math.ceil(len(ms) * .99) - 1] if ms else None,
        "max": ms[-1] if ms else None,
    }
    result = {f"{prefix}_ms_{k}": v for k, v in metrics.items()}
    above = sum(x > 50 for x in ms)
    result[f"{prefix}_over50"] = above if ms else None
    result[f"{prefix}_over50_pct"] = 100 * above / len(ms) if ms else None
    return result


def frames(stamps, duration):
    deltas = [b - a for a, b in zip(stamps, stamps[1:])]
    if deltas and min(deltas) <= 0:
        raise ValueError("submission times must be strictly increasing")
    n = (len(deltas) + 99) // 100
    slow = sorted(deltas, reverse=True)[:n]
    return dict(frames=len(stamps), frame_intervals=len(deltas), fps=len(stamps)*NS/duration,
                low_1pct_n=n, low_1pct_fps=NS/fmean(slow) if n else None,
                first_gap_ms=(stamps[0] if stamps else duration) / MILLI,
                final_gap_ms=(duration-stamps[-1]) / MILLI if stamps else None,
                **times(deltas, "frame"))


def ticks(rows, open_start, duration):
    execution, budgets, completed_ids = [], [], []
    busy, paused, previous_end = 0, 0, None
    for start, end, number, budget, is_paused in rows:
        if not (start < end <= duration and end >= 0 and budget > 0):
            raise ValueError("invalid tick timing or budget")
        if previous_end is not None and start < previous_end:
            raise ValueError("overlapping integrated ticks")
        previous_end = end
        busy += end - max(0, start)
        if is_paused:
            paused += 1
            continue
        completed_ids.append(number)
        if start >= 0:
            execution.append(end-start)
            budgets.append(budget)
    tail = None
    if open_start is not None:
        if open_start > duration or (previous_end is not None and open_start < previous_end):
            raise ValueError("invalid unfinished tick")
        tail = duration - max(0, open_start)
        busy += tail
    over = sum(dt > budget for dt, budget in zip(execution, budgets))
    return dict(ticks=len(execution), paused_ticks=paused, tps=len(completed_ids)*NS/duration,
                tick_sequence_gaps=sum(b != a + 1 for a, b in zip(completed_ids, completed_ids[1:])),
                tick_budget_ms=fmean(budgets)/MILLI if execution else None,
                tick_budget_pct=100*sum(execution)/sum(budgets) if execution else None,
                ticks_over_budget_pct=100*over/len(execution) if execution else None,
                tick_busy_pct=100*busy/duration,
                tick_tail_lower_ms=tail/MILLI if tail is not None else None, **times(execution, "tick"))


def events(path, meta, duration):
    submitted, loops, server, unfinished = [], [], [], None
    for r in read_csv(path):
        kind, t = r["kind"], int(r["start_ns"])
        if kind in ("present", "loop"):
            if not 0 <= t <= duration:
                raise ValueError(f"{path.name}: {kind} outside window")
            (submitted if kind == "present" else loops).append(t)
        elif kind == "tick" and r["paused"] in ("true", "false"):
            server.append((t, int(r["end_ns"]), int(r["tick"]), int(r["budget_ns"]), r["paused"] == "true"))
        elif kind == "open_tick" and unfinished is None:
            unfinished = t
        else:
            raise ValueError(f"{path.name}: invalid event {r}")
    counts = (len(submitted), len(loops), len(server), unfinished is not None)
    if counts != (meta["presents"], meta["loops"], meta["ticks"], meta["openTick"]):
        raise ValueError(f"{path.name}: incomplete CSV or wrong sidecar")
    if any(a >= b for a, b in zip(loops, loops[1:])):
        raise ValueError(f"{path.name}: loop timestamps out of order")
    return dict(loops=len(loops), loops_per_s=len(loops)*NS/duration,
                **frames(submitted, duration), **ticks(server, unfinished, duration))


def resources(rows, pid, start, end, interval_ms, warnings):
    selected = []
    for row in rows:
        stamp = int(row["epoch_ns"]) if row.get("epoch_ns") not in (None, "") else int(row["epoch_ms"]) * MILLI
        if int(row["pid"]) == pid and start <= stamp < end:
            selected.append((stamp, row))
    timestamps = [start, *(t for t, _ in selected), end]
    gaps = [b-a for a, b in zip(timestamps, timestamps[1:])]
    if min(gaps) < 0 or any(gap == 0 for gap in gaps[1:]):
        raise ValueError("sensor timestamps are out of order or duplicated")
    result = dict(samples=len(selected), max_sample_gap_ms=max(gaps)/MILLI)
    for key in SENSORS:
        vals = [float(r[key]) for _, r in selected if r.get(key) not in (None, "")]
        if any(not math.isfinite(v) or v < 0 for v in vals):
            raise ValueError(f"invalid counter value for {key}")
        result[key+"_n"] = len(vals)
        result[key+"_mean"] = fmean(vals) if vals else None
        result[key+"_peak"] = max(vals) if vals else None
    if not selected:
        warnings.append("没有同 PID、同时间窗的资源采样")
    else:
        if max(gaps) > interval_ms * MILLI * 2.5:
            warnings.append("资源采样间隔过长")
        for key in ("rss_MiB", "vram_process_MiB", "vram_all_MiB", "gpu_all_pct", "gpu_process_3d_pct"):
            if result[key+"_n"] != len(selected):
                warnings.append(f"{key} 计数器不完整")
    return result


def run_window(folder, sidecar, sensors, hardware, captures):
    meta = read_json(sidecar)
    scene, pid = meta["scene"], meta["pid"]
    if sidecar.stem != "perf-" + scene:
        raise ValueError(f"{sidecar.name}: wrong scene name")
    first, last = meta["begin"], meta["end"]
    duration = last["monoNs"] - first["monoNs"]
    if duration <= 0 or meta["dropped"]:
        raise ValueError(f"{scene}: invalid duration or dropped events")
    start, end = first["epochNs"], last["epochNs"]
    drift = (end-start-duration)/MILLI
    warnings = []
    if end <= start or abs(drift) > 50 or max(first["uncertaintyNs"], last["uncertaintyNs"]) > 20*MILLI:
        warnings.append("时钟漂移或锚点延迟过大，已停用资源对齐")
        sensors = []
    if hardware.get("pid", pid) != pid:
        warnings.append("硬件记录的 PID 不匹配，已停用资源对齐")
        sensors = []
    if captures is None:
        warnings.append("无客户端日志，无法核查截图指令")
    elif any(start <= t < end for t in captures):
        warnings.append("时间窗内发现 QA 截图或跟踪指令")
    before, after = meta["startSettings"], meta["endSettings"]
    if before != after:
        warnings.append("起止配置有变化，详见原始 JSON")
    if (before["width"], before["height"], before["config"]["profile"]) != (1920, 1080, 2):
        warnings.append("实际分辨率或预设偏离 1080p 均衡")
    if not before["shaderActive"]:
        warnings.append("未检测到活动的 Iris 光影")
    if before["vsync"] or before["activeFpsLimit"] < 260:
        warnings.append("检测到垂直同步或帧数限制")
    if scene == "survival" and before["gameMode"] != "SURVIVAL":
        warnings.append("生存场景模式不符")
    if hardware.get("gpu") and hardware["gpu"].casefold() not in before["gpu"].casefold():
        warnings.append("NVML 设备名与渲染器不匹配，请核对全卡统计")
    result = dict(run=folder.name, scene=scene, pid=pid, start_epoch_ns=start, end_epoch_ns=end,
                  seconds=duration/NS, clock_drift_ms=drift, interrupted_loops=meta["interruptedLoops"],
                  width=before["width"], height=before["height"], profile=before["config"]["profile"],
                  game_mode=before["gameMode"], active_fps_limit=before["activeFpsLimit"],
                  **events(sidecar.with_suffix(".csv"), meta, duration),
                  **resources(sensors, pid, start, max(start, end), hardware.get("interval_ms", 500), warnings))
    if result["interrupted_loops"] or result["paused_ticks"]:
        warnings.append("窗口包含暂停、界面或未处于世界的循环")
    if result["frames"] != result["loops"]:
        warnings.append("提交帧数与循环次数不等，帧统计仅采用提交")
    if not result["frames"]:
        warnings.append("未观测到提交，循环速率不可代替 FPS")
    if result["frame_intervals"] < 100:
        warnings.append("帧间隔少于 100 条，1% Low 样本有限")
    if not result["ticks"] or result["tick_sequence_gaps"]:
        warnings.append("完整 tick 缺失或序号不连续")
    if (result["tick_tail_lower_ms"] or 0) > 50:
        warnings.append("结束时仍有长 tick 在执行，耗时仅有下界")
    if max(result["first_gap_ms"], result["final_gap_ms"] or 0) > 50:
        warnings.append("边界到最近提交间隔超过 50 ms")
    return dict(metrics=result, warnings=warnings, marks=meta["marks"], startSettings=before, endSettings=after)


def run(folder):
    files = sorted(p for p in folder.glob("perf-*.json") if p.name != "perf-summary.json")
    if not files:
        raise ValueError(f"{folder}: no completed QA windows")
    orphaned = [p.name for p in folder.glob("perf-*.csv")
                if p.name != "perf-summary.csv" and not p.with_suffix(".json").is_file()]
    if orphaned:
        raise ValueError(f"{folder}: incomplete window(s) {orphaned}")
    hardware = read_json(folder/"hardware.json") if (folder/"hardware.json").is_file() else {}
    sensors = list(read_csv(folder/"sensors.csv")) if (folder/"sensors.csv").is_file() else []
    log = folder / "client.log"
    captures = None
    if log.is_file():
        pattern = re.compile(r"\[LW\w*QA\]\s+(\d+)\s+(?:RUN (?:shot|trace|capture|film|record)\b|CHECK_IMAGE\b)")
        with log.open("r", encoding="utf-8", errors="replace") as stream:
            captures = [int(m.group(1))*MILLI for line in stream if (m := pattern.search(line))]
    windows = [run_window(folder, f, sensors, hardware, captures) for f in files]
    windows.sort(key=lambda w: w["metrics"]["start_epoch_ns"])
    return dict(run=folder.name, hardware=hardware, windows=windows)


def display(val):
    if val is None:
        return "—"
    if isinstance(val, float):
        return f"{val:.2f}"
    return str(val).replace("|", r"\|")


def table(windows, headings, columns):
    rows = ["| " + " | ".join(headings) + " |", "|" + "---|" * len(headings)]
    for window in windows:
        values = window["metrics"]
        cells = [" / ".join(display(values[k]) for k in column.split()) for column in columns]
        rows.append("| " + " | ".join(cells) + " |")
    return rows + [""]


def markdown(runs):
    lines = ["# 游戏性能实测", "", "以下为隔离单人客户端的提交帧与集成服务器计时。"
             "全机资源与其他程序共享，帧提交不代表显示器扫描输出。", ""]
    for group in runs:
        windows, hw = group["windows"], group["hardware"]
        s = windows[0]["startSettings"]
        lines.extend([
            f"## {group['run']}", "",
            f"{hw.get('os', '系统未知')} · {hw.get('cpu', 'CPU 未记录')} · "
            f"{display(hw.get('logical_cpus'))} 逻辑核 · 系统物理内存 {display(hw.get('ram_total_MiB'))} MiB。",
            "",
            f"首个窗口使用 {s['gpu']} · {s['backend']} · {s['gpuDriver']}。"
            f"NVML 设备为 {hw.get('gpu', '未记录')}，驱动 {hw.get('driver', '未记录')}，"
            f"显存 {display(hw.get('vram_total_MiB'))} MiB。",
            "",
            f"Java {s['java']}，最大堆 {s['maxHeapMiB']} MiB，JVM 可见 {s['processors']} 个处理器。"
            f"首个窗口视距 {s['view']}，模拟距离 {s['simulation']}，"
            f"光影 {s.get('shaderPack', '未记录')}，资源包 {', '.join(s['resources'])}。", "",
        ])
        lines.extend(table(windows, ["场景", "模式", "宽 / 高", "预设编号", "帧率设置上限", "时长 s", "提交 / 循环", "完整间隔数"],
                           ["scene", "game_mode", "width height", "profile", "active_fps_limit", "seconds", "frames loops", "frame_intervals"]))
        lines.extend(["### 帧提交", ""])
        lines.extend(table(windows, ["场景", "平均 FPS", "1% Low", "平均 / 标准差 ms", "P95 / P99 ms", "最大 ms", ">50 ms 次数 / %"],
                           ["scene", "fps", "low_1pct_fps", "frame_ms_mean frame_ms_sd", "frame_ms_p95 frame_ms_p99",
                            "frame_ms_max", "frame_over50 frame_over50_pct"]))
        lines.extend(["### 集成服务器", ""])
        lines.extend(table(windows, ["场景", "完整 tick", "TPS", "平均 / P95 / P99 ms", "最大 ms", "预算 ms", "预算占用 %", "超预算 %", "执行占比 %", "尾部下界 ms"],
                           ["scene", "ticks", "tps", "tick_ms_mean tick_ms_p95 tick_ms_p99", "tick_ms_max", "tick_budget_ms",
                            "tick_budget_pct", "ticks_over_budget_pct", "tick_busy_pct", "tick_tail_lower_ms"]))
        lines.extend(["### 资源采样", "", "内存和显存以 MiB 计，利用率以百分比计。每组数值依次是样本均值和采样峰值。", ""])
        lines.extend(table(windows, ["场景", "采样数", "进程工作集", "进程专用显存", "全卡显存", "进程最忙 3D 引擎", "全卡 GPU", "进程 CPU", "全机 CPU"],
                           ["scene", "samples"] + [k+"_mean "+k+"_peak" for k in
                           ("rss_MiB", "vram_process_MiB", "vram_all_MiB", "gpu_process_3d_pct", "gpu_all_pct", "cpu_process_pct", "cpu_all_pct")]))
        for w in windows:
            name = w["metrics"]["scene"]
            if w["marks"]:
                marks = "，".join(f"{x['label']} +{x['elapsedNs']/NS:.3f} s" for x in w["marks"])
                lines.append(f"- {name} 的 QA 时间标记为 {marks}。")
            if w["warnings"]:
                lines.append(f"- **{name} 需复核**　" + "。".join(w["warnings"]) + "。")
        lines.append("")
    lines.extend([
        "## 统计方法", "",
        "- 每次成功调用 GpuSurface.present 后记录一次提交。平均 FPS 为提交次数除以单调时钟窗口秒数。"
        "runTick 返回仅供交叉核对。两端不完整间隔另存，帧时统计保留窗口内全部相邻提交间隔。",
        "- 1% Low 为最慢 1% 完整帧间隔的算术平均值取倒数，条数向上取整。"
        "波动为总体标准差，P95 和 P99 按最近秩法向上取整，卡顿计数严格大于 50 ms。",
        "- IntegratedServer.tickServer 入口至返回按墙钟计时，包含执行期间的阻塞，排除调用之间的等待。"
        "TPS 按窗口内完成的非暂停 tick 计。耗时与超预算比例只统计起止均在窗口内的非暂停 tick。",
        "- 预算占用为完整 tick 总耗时除以对应预算总和，可超过 100%。"
        "执行占比为 tick 调用与窗口重叠时间之和除以窗口时长，含边界片段及暂停调用。尾部下界指窗口结束时尚未完成的调用已在窗口内执行的时间。",
        "- Java 起止时钟锚点对齐同 PID 的系统采样，按采样中点落在左闭右开窗口内筛选。"
        "NVML 为整张显卡，PDH 为该进程跨适配器的专用显存与最忙单个 3D 引擎。CPU 按全机逻辑核容量归一。"
        "计数器有独立积分周期，瞬时尖峰可能漏采，空项不补零。",
        "- QA 时间标记代表脚本执行到该命令的时刻。具体破坏、实体数量及自然灾害是否实际发生，需与同轮场景日志核对。"
        "测量窗口不应进行截图、录制或编码，日志扫描只能识别已记录的 QA 指令。",
    ])
    return "\n".join(lines) + "\n"


def write(runs, out):
    out.mkdir(parents=True, exist_ok=True)
    with (out/"perf-summary.json").open("w", encoding="utf-8") as f:
        json.dump(runs, f, ensure_ascii=False, indent=2, allow_nan=False)
        f.write("\n")
    rows = [dict(w["metrics"], warnings=" | ".join(w["warnings"])) for g in runs for w in g["windows"]]
    with (out/"perf-summary.csv").open("w", encoding="utf-8-sig", newline="") as f:
        writer = csv.DictWriter(f, fieldnames=list(rows[0]))
        writer.writeheader()
        writer.writerows(rows)
    (out/"perf-report.md").write_text(markdown(runs), encoding="utf-8")
    return rows


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directories", nargs="+", type=Path)
    parser.add_argument("--out", type=Path, help="output folder (default first input)")
    args = parser.parse_args()
    summaries = [run(folder) for folder in args.directories]
    for row in write(summaries, args.out or args.directories[0]):
        print(f"{row['run']}/{row['scene']} FPS {display(row['fps'])}, "
              f"1% Low {display(row['low_1pct_fps'])}, MSPT {display(row['tick_ms_mean'])}, "
              f"{row['samples']} sensor samples")
        if row["warnings"]:
            print(row["warnings"])
